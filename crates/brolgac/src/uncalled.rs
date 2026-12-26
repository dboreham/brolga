//! Which functions nothing refers to once the optimizer has run.
//!
//! Reachability follows the calls the source makes, so a method it keeps can lose every caller
//! to inlining. [`find`] walks the optimized program from everything that names a function and
//! returns the ones it never comes to. Lowering leaves those out and marks each with a
//! `jrt.uncalled_method`. [`verify`] then reads the lowered program and panics if anything still
//! names one.
//!
//! This is not a second answer to what can run, which [`crate::reach`] has settled. An inlined
//! method still runs. The question here is which functions the object file has to define, and
//! the walk takes each call's target from the classification lowering uses
//! ([`crate::lowering::calls`]).
//!
//! What names a function:
//!
//! | Reference | Where codegen emits it |
//! | --- | --- |
//! | A call | `jrt.call`, in Java functions and in the C `main` |
//! | A devirtualized call's proof check | `jrt.dispatch_check` |
//! | A vtable or itable entry | each laid-out class's `ClassMeta` |
//! | A class initializer run at first use | its `jrt.class_init_record` |
//! | A function the C `main` hands the runtime | [`Registration`] |
//!
//! A `jrt.enum_label` reaches its enum's `values()` through the registration. A stack trace names
//! an inlined method from its frame chain, which needs no function.
//!
//! Both passes are linear in the size of the program and its tables.

use std::{collections::BTreeSet, fmt};

use brolga_frontend::{
    ProgramMetadata,
    java_dialect::{
        JavaDispatchCheckOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp, JavaInvokeStaticOp,
        JavaInvokeVirtualOp,
    },
    mangle_method_symbol,
};
use pliron::{
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    class_init::{self, ClassInitPlan},
    jrt_dialect::{
        JrtCallOp, JrtClassInitRecordOp, JrtDispatchCheckOp, JrtEnumLabelOp, JrtUncalledMethodOp,
    },
    layout::{ClassLayout, Layouts},
    lowering::calls::{
        CallTarget, CallableFuncs, classify_interface, classify_special, classify_static,
        classify_virtual,
    },
    opt::domtree::DomTree,
    reach, shutdown, tasks, upcalls,
};

/// Why the C `main` takes a function's address.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Registration {
    ShutdownRunner,
    TaskRunner,
    Callbacks,
    ClassInitHelper,
    EnumValues,
}

impl fmt::Display for Registration {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::ShutdownRunner => "the shutdown hook runner registration",
            Self::TaskRunner => "the task runner registration",
            Self::Callbacks => "the registration of callbacks from C",
            Self::ClassInitHelper => "the class initialization helper registration",
            Self::EnumValues => "the enum values registration",
        })
    }
}

/// The symbol of the enum `class`'s `values()`.
fn values_symbol(class: &str) -> String {
    mangle_method_symbol(class, "values", &format!("()[L{class};"))
}

/// Every function the C `main` hands the runtime, when the program defines it. The class
/// initialization helpers count whether or not any class has a record.
fn registrations(layout: Layouts<'_>) -> Vec<(String, Registration)> {
    let runners = [
        (
            shutdown::RUNNER_SYMBOL.clone(),
            Registration::ShutdownRunner,
        ),
        (tasks::RUNNER_SYMBOL.clone(), Registration::TaskRunner),
        (upcalls::RUN_SYMBOL.clone(), Registration::Callbacks),
    ];
    let helpers = class_init::HELPERS.iter().map(|(name, descriptor)| {
        (
            mangle_method_symbol(class_init::HELPER_CLASS, name, descriptor),
            Registration::ClassInitHelper,
        )
    });
    let values = layout
        .laid_out()
        .filter(|class| class.is_enum)
        .map(|class| (values_symbol(&class.class_name), Registration::EnumValues));
    runners.into_iter().chain(helpers).chain(values).collect()
}

/// The methods `class`'s tables name, each with whether the table is an itable.
fn table_entries(class: &ClassLayout) -> impl Iterator<Item = (&str, bool)> {
    let vtable = class
        .vtable
        .iter()
        .filter(|entry| !entry.is_runtime)
        .filter_map(|entry| Some((entry.impl_symbol.as_deref()?, false)));
    let itables = class
        .itables
        .iter()
        .flat_map(|table| table.methods.iter().flatten())
        .filter(|(_, is_runtime)| !is_runtime)
        .map(|(symbol, _)| (symbol.as_str(), true));
    vtable.chain(itables)
}

/// The functions kept so far, and those whose bodies are still to be read.
struct Walk<'a> {
    funcs: &'a FxHashMap<String, FuncOp>,
    kept: FxHashSet<&'a str>,
    pending: Vec<FuncOp>,
}

impl Walk<'_> {
    /// Keeps the function `symbol`, if the program has one.
    fn keep(&mut self, symbol: &str) {
        if let Some((symbol, &func)) = self.funcs.get_key_value(symbol)
            && self.kept.insert(symbol)
        {
            self.pending.push(func);
        }
    }
}

/// The functions of `module`, by symbol, that nothing refers to from the program's startup or
/// from a table. `defined` is the set lowering classifies calls against, and `layout` has every
/// class whose tables are emitted.
pub(crate) fn find(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    defined: &FxHashSet<String>,
    plan: &ClassInitPlan,
) -> BTreeSet<String> {
    let funcs = class_init::functions_by_symbol(ctx, module);
    let mut walk = Walk {
        funcs: &funcs,
        kept: FxHashSet::default(),
        pending: Vec::new(),
    };

    // What the C `main` calls, directly or through a class initialization record.
    for symbol in reach::runtime_called_methods(metadata) {
        walk.keep(&symbol);
    }
    walk.keep(&tasks::MAIN_ENDED_SYMBOL);
    for symbol in &plan.pure_clinits {
        walk.keep(symbol);
    }
    for class in &plan.lazy {
        let info = metadata.get(class).expect("a lazy class has metadata");
        if let Some(clinit) = &info.clinit_symbol {
            walk.keep(clinit);
        }
    }
    for (symbol, _) in registrations(layout) {
        walk.keep(&symbol);
    }
    // A call through a table can select any entry, so every entry counts.
    for class in layout.laid_out() {
        for (symbol, _) in table_entries(class) {
            walk.keep(symbol);
        }
    }

    let removed = FxHashSet::default();
    let callable = CallableFuncs {
        defined,
        removed: &removed,
    };
    while let Some(func) = walk.pending.pop() {
        // These are the blocks lowering emits.
        for &block in &DomTree::build(ctx, func).rpo {
            for op in block.deref(ctx).iter(ctx) {
                if let Some(symbol) = referenced(ctx, op, metadata, layout, &callable) {
                    walk.keep(&symbol);
                }
            }
        }
    }
    let kept = walk.kept;
    funcs
        .keys()
        .filter(|symbol| !kept.contains(symbol.as_str()))
        .cloned()
        .collect()
}

/// The method whose function `op` names, once lowered.
fn referenced(
    ctx: &Context,
    op: Ptr<Operation>,
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    funcs: &CallableFuncs<'_>,
) -> Option<String> {
    let target = if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
        let (owner, name) = (call.owner(ctx), call.name(ctx));
        classify_static(metadata, funcs, &owner, &name, &call.descriptor(ctx))
    } else if let Some(call) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
        let (owner, name) = (call.owner(ctx), call.name(ctx));
        classify_special(metadata, funcs, &owner, &name, &call.descriptor(ctx))
    } else if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
        let (owner, name) = (call.owner(ctx), call.name(ctx));
        let descriptor = call.descriptor(ctx);
        classify_virtual(metadata, layout, funcs, &owner, &name, &descriptor)
    } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
        let (owner, name) = (call.owner(ctx), call.name(ctx));
        let descriptor = call.descriptor(ctx);
        classify_interface(metadata, layout, funcs, &owner, &name, &descriptor)
    } else {
        let check = Operation::get_op::<JavaDispatchCheckOp>(op, ctx)?;
        return Some(dispatch_target(metadata, &check.call(ctx)));
    };
    match target {
        CallTarget::Direct(symbol) => Some(symbol),
        _ => None,
    }
}

/// The symbol of the method a devirtualized call's check compares a table entry with.
fn dispatch_target(
    metadata: &ProgramMetadata,
    call: &brolga_frontend::java_dialect::DispatchCall,
) -> String {
    let (target, name, descriptor) = (&call.target, &call.name, &call.descriptor);
    metadata
        .special_call_target(target, name, descriptor)
        .unwrap_or_else(|| {
            panic!("devirtualized to {target}.{name}{descriptor}, which does not resolve")
        })
        .method
        .symbol
        .clone()
}

/// Panics if anything in the lowered `module`, the tables of `layout` or the startup
/// registrations names a function that a `jrt.uncalled_method` says is not compiled.
pub(crate) fn verify(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
) {
    let top_ops: Vec<Ptr<Operation>> = module.get_body(ctx, 0).deref(ctx).iter(ctx).collect();
    let uncalled: FxHashSet<String> = top_ops
        .iter()
        .filter_map(|&op| Operation::get_op::<JrtUncalledMethodOp>(op, ctx))
        .map(|op| op.symbol(ctx))
        .collect();
    if uncalled.is_empty() {
        return;
    }
    let mut broken: BTreeSet<String> = BTreeSet::new();
    let mut names = |symbol: &str, referrer: &dyn fmt::Display| {
        if uncalled.contains(symbol) {
            broken.insert(format!("{referrer} names `{symbol}`"));
        }
    };
    for &op in &top_ops {
        if let Some(record) = Operation::get_op::<JrtClassInitRecordOp>(op, ctx) {
            if let Some(clinit) = record.clinit(ctx) {
                let class = record.class_name(ctx);
                names(
                    &clinit,
                    &format_args!("the initialization record of {class}"),
                );
            }
        } else if let Some(func) = Operation::get_op::<FuncOp>(op, ctx) {
            let caller = func.get_symbol_name(ctx).to_string();
            for block in func.get_region(ctx).deref(ctx).iter(ctx) {
                for op in block.deref(ctx).iter(ctx) {
                    if let Some(call) = Operation::get_op::<JrtCallOp>(op, ctx) {
                        names(&call.symbol(ctx), &format_args!("a call in `{caller}`"));
                    } else if let Some(check) = Operation::get_op::<JrtDispatchCheckOp>(op, ctx) {
                        names(
                            &dispatch_target(metadata, &check.call(ctx)),
                            &format_args!("a dispatch check in `{caller}`"),
                        );
                    } else if let Some(label) = Operation::get_op::<JrtEnumLabelOp>(op, ctx) {
                        names(
                            &values_symbol(&label.class_name(ctx)),
                            &format_args!("a switch label in `{caller}`"),
                        );
                    }
                }
            }
        }
    }
    for class in layout.laid_out() {
        for (symbol, itable) in table_entries(class) {
            let table = if itable { "itable" } else { "vtable" };
            let class = &class.class_name;
            names(symbol, &format_args!("the {table} of {class}"));
        }
    }
    for (symbol, registration) in registrations(layout) {
        names(&symbol, &registration);
    }
    assert!(
        broken.is_empty(),
        "a function that is not compiled is still referred to:\n{}",
        broken.into_iter().collect::<Vec<_>>().join("\n")
    );
}
