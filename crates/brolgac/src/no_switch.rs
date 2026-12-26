//! Which methods cannot switch tasks, in a program with threads.
//!
//! The scheduler runs another task only when the running one blocks or yields. A method cannot
//! switch when nothing it runs can reach such a point: no monitor entry, no runtime function
//! listed as [`MaySwitch::Yes`], and no method, dispatch target, runtime callback or class
//! initialization that reaches one. Across a call to such a method, no other task writes
//! anything.
//!
//! A task that `exit` stops never returns from the call it is in, so that is not a switch. A
//! signal poll is one: in a program that can register a shutdown hook, every function of program
//! code polls as it begins, so each switches by itself. So does a wait for input, output or time
//! in such a program, which lets the other tasks run during the shutdown. Polls are placed
//! after inlining, but program code inlined into a library function was a call to program code
//! before, so the library function switches through that call.
//!
//! Class initialization switches in one way of its own: a task waits for a class another task is
//! initializing. The other task can only be suspended then if it switched inside that
//! initialization. So a guard switches only when some `<clinit>` or failure helper it can run
//! does.
//!
//! The analysis builds one graph, with a node for each function, dispatch slot, runtime function
//! and class initialization, and walks it backwards once from the nodes that switch themselves.
//! Each node is expanded once, so the work is linear in the program's ops, plus dispatch slots
//! times instantiated classes, plus classes times their initialization predecessors.
//!
//! Every `java` op is classified as a call, a switch, or neither. An unclassified op panics, so
//! a new op cannot default to "cannot switch".

use std::{collections::BTreeMap, sync::LazyLock};

use brolga_frontend::{
    MethodId, ProgramMetadata, is_library_class,
    java_dialect::{
        JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBrOp, JavaCCallOp,
        JavaCastProofCheckOp, JavaCatchExceptionOp, JavaCheckCastOp, JavaCheckExceptionOp,
        JavaCheckReceiverOp, JavaClearExceptionOp, JavaCondBrOp, JavaConstClassOp,
        JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp, JavaConstNullOp,
        JavaConstPrimitiveClassOp, JavaConstStringOp, JavaDispatchCheckOp, JavaEnumLabelOp,
        JavaFieldFactCheckOp, JavaFieldValueFactCheckOp, JavaGetFieldOp, JavaGetStaticOp,
        JavaICmpOp, JavaInitClassCheckOp, JavaInitClassOp, JavaInstanceOfFoldCheckOp,
        JavaInstanceOfOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp, JavaInvokeStaticOp,
        JavaInvokeVirtualOp, JavaLoadCheckOp, JavaLocalLoadOp, JavaLocalStoreOp,
        JavaMonitorEnterOp, JavaMonitorExitOp, JavaMultiNewArrayOp, JavaNativeLoadOp,
        JavaNativeStoreOp, JavaNewArrayOp, JavaNewOp, JavaNonnullFoldCheckOp,
        JavaNonnullReturnCheckOp, JavaNullCheckOp, JavaParamFactCheckOp, JavaPollSignalOp,
        JavaProgramEntryOp, JavaPutFieldOp, JavaPutStaticOp, JavaRefCmpOp, JavaReturnOp,
        JavaSwitchOp, JavaThrowOp, JavaUnaryOp, JavaUnwindReturnOp, JavaUpcastOp, JavaViewLoadOp,
        JavaViewStoreOp,
    },
    mangle_method_symbol,
};
use brolga_rt::MaySwitch;
use pliron::{
    builtin::{
        attributes::UnitAttr,
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    identifier::Identifier,
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    class_init,
    layout::ProgramLayout,
    lowering::calls::{
        CallTarget, CallableFuncs, classify_interface, classify_special, classify_static,
        classify_virtual,
    },
    reach::Reachability,
    throws::{DispatchResolver, DispatchTargets},
};

/// Built once, because lowering looks every function up in every build.
static CANNOT_SWITCH: LazyLock<Identifier> = LazyLock::new(|| {
    "java_cannot_switch"
        .try_into()
        .expect("the attribute name is an identifier")
});

/// Whether `func` is marked as unable to switch tasks.
pub(crate) fn cannot_switch(ctx: &Context, func: FuncOp) -> bool {
    func.get_operation()
        .deref(ctx)
        .attributes
        .get::<UnitAttr>(&CANNOT_SWITCH)
        .is_some()
}

/// Marks `func` as unable to switch tasks.
pub(crate) fn mark_cannot_switch(ctx: &Context, func: FuncOp) {
    func.get_operation()
        .deref_mut(ctx)
        .attributes
        .set(CANNOT_SWITCH.clone(), UnitAttr::new());
}

/// Something whose running can switch tasks.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
enum Node {
    /// A compiled function, by its position in the module.
    Function(usize),
    /// A runtime function and the Java code it calls back into.
    Runtime(&'static str),
    VTable {
        receiver: String,
        slot: usize,
    },
    ITable {
        interface: String,
        interface_id: u32,
        slot: usize,
    },
    /// The initialization a guard of this lazy class runs or waits for.
    ClassInit(String),
}

#[derive(Default)]
struct Graph {
    nodes: Vec<Node>,
    ids: FxHashMap<Node, usize>,
    /// The nodes with an edge to each node.
    callers: Vec<Vec<usize>>,
    /// Nodes that can switch: first the ones that do so themselves, then what reaches them.
    switching: Vec<bool>,
    worklist: Vec<usize>,
}

impl Graph {
    fn node(&mut self, node: Node) -> usize {
        if let Some(&id) = self.ids.get(&node) {
            return id;
        }
        let id = self.nodes.len();
        self.ids.insert(node.clone(), id);
        self.nodes.push(node);
        self.callers.push(Vec::new());
        self.switching.push(false);
        id
    }

    fn edge(&mut self, from: usize, to: Node) {
        let to = self.node(to);
        self.callers[to].push(from);
    }

    fn switches(&mut self, node: usize) {
        if !std::mem::replace(&mut self.switching[node], true) {
            self.worklist.push(node);
        }
    }

    /// Marks every node that reaches a switching one.
    fn propagate(&mut self) {
        while let Some(node) = self.worklist.pop() {
            for i in 0..self.callers[node].len() {
                self.switches(self.callers[node][i]);
            }
        }
    }
}

struct Analysis<'a> {
    ctx: &'a Context,
    metadata: &'a ProgramMetadata,
    /// The method of each function, in a program that polls for signals; empty otherwise.
    polling: &'a FxHashMap<String, MethodId>,
    /// Whether the program can register a hook, so its waits for input, output and time switch
    /// ([`brolga_rt::shutdown::SWITCHING_WAITS`]).
    waits_switch: bool,
    reach: &'a Reachability,
    funcs: Vec<FuncOp>,
    sym_to_id: &'a FxHashMap<String, usize>,
    callable: CallableFuncs<'a>,
    resolver: DispatchResolver<'a>,
    graph: Graph,
}

/// What one op runs.
enum Runs {
    /// The op switches by itself, or nothing is known of what it runs.
    Switch,
    /// The code of these nodes, if any.
    Nodes(Vec<Node>),
}

/// Marks every function of `module`, pruned to what `reach` reaches, that cannot switch tasks.
pub(crate) fn mark(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    func_methods: &FxHashMap<String, MethodId>,
    layout: &ProgramLayout,
    reach: &Reachability,
) {
    with_analysis(
        ctx,
        module,
        metadata,
        func_methods,
        layout,
        reach,
        |analysis| {
            for (id, &func) in analysis.funcs.iter().enumerate() {
                if !analysis.graph.switching[id] {
                    mark_cannot_switch(ctx, func);
                }
            }
        },
    );
}

/// The calls of each function of `module` that can switch tasks, by the function's symbol, each
/// named by what it calls, in order of name.
pub(crate) fn switching_calls(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    func_methods: &FxHashMap<String, MethodId>,
    layout: &ProgramLayout,
    reach: &Reachability,
) -> BTreeMap<String, Vec<String>> {
    with_analysis(
        ctx,
        module,
        metadata,
        func_methods,
        layout,
        reach,
        |analysis| {
            let graph = &analysis.graph;
            let mut found = BTreeMap::new();
            for &func in &analysis.funcs {
                let mut calls = Vec::new();
                if analysis.polls_itself(func) {
                    calls.push("the signal poll as it begins".to_owned());
                }
                for block in func.get_region(ctx).deref(ctx).iter(ctx) {
                    for op in block.deref(ctx).iter(ctx) {
                        let switches = !never_switches(ctx, op)
                            && match analysis.runs(op) {
                                Runs::Switch => true,
                                Runs::Nodes(nodes) => {
                                    nodes.iter().any(|n| graph.switching[graph.ids[n]])
                                }
                            };
                        if switches {
                            calls.push(call_name(ctx, op));
                        }
                    }
                }
                calls.sort();
                found.insert(func.get_symbol_name(ctx).to_string(), calls);
            }
            found
        },
    )
}

/// What the op `op`, which can switch, calls.
fn call_name(ctx: &Context, op: Ptr<Operation>) -> String {
    if let Some((owner, name, _)) = crate::perf::callee(ctx, op) {
        format!("{owner}.{name}")
    } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
        format!("initialization of {}", guard.class_name(ctx))
    } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(op, ctx) {
        format!("constants of {}", label.class_name(ctx))
    } else {
        Operation::get_opid(op, ctx).to_string()
    }
}

/// Gives `read` the finished graph of `module`.
fn with_analysis<R>(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    func_methods: &FxHashMap<String, MethodId>,
    layout: &ProgramLayout,
    reach: &Reachability,
    read: impl FnOnce(&Analysis<'_>) -> R,
) -> R {
    let mut funcs = Vec::new();
    let mut sym_to_id = FxHashMap::default();
    let mut defined = FxHashSet::default();
    for op in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        if let Some(func) = Operation::get_op::<FuncOp>(op, ctx) {
            let symbol = func.get_symbol_name(ctx).to_string();
            sym_to_id.insert(symbol.clone(), funcs.len());
            defined.insert(symbol);
            funcs.push(func);
        }
    }
    let removed: FxHashSet<String> = FxHashSet::default();
    let no_methods = FxHashMap::default();
    let waits_switch = defined.contains(crate::shutdown::RUNNER_SYMBOL.as_str());
    let polling = if waits_switch {
        func_methods
    } else {
        &no_methods
    };
    let mut instantiated: Vec<String> = reach.instantiated.iter().cloned().collect();
    instantiated.sort_unstable();
    let layouts = layout.view(metadata);
    let count = funcs.len();
    let mut analysis = Analysis {
        ctx,
        metadata,
        polling,
        waits_switch,
        reach,
        funcs,
        sym_to_id: &sym_to_id,
        callable: CallableFuncs {
            defined: &defined,
            removed: &removed,
        },
        resolver: DispatchResolver::new(metadata, layouts, &instantiated, &sym_to_id),
        graph: Graph::default(),
    };
    for id in 0..count {
        analysis.graph.node(Node::Function(id));
    }
    // Expanding a node can add more, each of which is expanded in turn.
    let mut next = 0;
    while next < analysis.graph.nodes.len() {
        analysis.expand(next);
        next += 1;
    }
    analysis.graph.propagate();
    read(&analysis)
}

impl Analysis<'_> {
    fn expand(&mut self, id: usize) {
        match self.graph.nodes[id].clone() {
            Node::Function(func) => self.function(id, self.funcs[func]),
            Node::Runtime(symbol) => self.runtime(id, symbol),
            Node::VTable { receiver, slot } => {
                let targets = self.resolver.resolve_vtable(&receiver, slot);
                self.targets(id, targets);
            }
            Node::ITable {
                interface,
                interface_id,
                slot,
            } => {
                let targets = self.resolver.resolve_itable(&interface, interface_id, slot);
                self.targets(id, targets);
            }
            Node::ClassInit(class) => self.class_init(id, &class),
        }
    }

    fn function(&mut self, id: usize, func: FuncOp) {
        let ctx = self.ctx;
        if self.polls_itself(func) {
            self.graph.switches(id);
        }
        for block in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in block.deref(ctx).iter(ctx) {
                if never_switches(ctx, op) {
                    continue;
                }
                match self.runs(op) {
                    Runs::Switch => self.graph.switches(id),
                    Runs::Nodes(nodes) => {
                        for node in nodes {
                            self.graph.edge(id, node);
                        }
                    }
                }
            }
        }
    }

    /// Whether `func` polls for signals as it begins: it is program code, in a program that
    /// polls.
    fn polls_itself(&self, func: FuncOp) -> bool {
        self.polling
            .get(func.get_symbol_name(self.ctx).to_string().as_str())
            .is_some_and(|method| !is_library_class(&method.class))
    }

    /// What `op` runs, for an op that is not in [`never_switches`].
    fn runs(&self, op: Ptr<Operation>) -> Runs {
        let (ctx, metadata) = (self.ctx, self.metadata);
        let layouts = self.resolver.layouts;
        let target = if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
            let (owner, name) = (call.owner(ctx), call.name(ctx));
            classify_static(
                metadata,
                &self.callable,
                &owner,
                &name,
                &call.descriptor(ctx),
            )
        } else if let Some(call) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
            let (owner, name) = (call.owner(ctx), call.name(ctx));
            classify_special(
                metadata,
                &self.callable,
                &owner,
                &name,
                &call.descriptor(ctx),
            )
        } else if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
            let (owner, name) = (call.owner(ctx), call.name(ctx));
            let descriptor = call.descriptor(ctx);
            classify_virtual(
                metadata,
                layouts,
                &self.callable,
                &owner,
                &name,
                &descriptor,
            )
        } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
            let (owner, name) = (call.owner(ctx), call.name(ctx));
            let descriptor = call.descriptor(ctx);
            classify_interface(
                metadata,
                layouts,
                &self.callable,
                &owner,
                &name,
                &descriptor,
            )
        } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
            return Runs::Nodes(vec![self.guard(guard.class_name(ctx))]);
        } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(op, ctx) {
            return Runs::Nodes(self.enum_values(&label.class_name(ctx)));
        } else if Operation::is_op::<JavaMonitorEnterOp>(op, ctx) {
            // Another task may hold the monitor.
            return Runs::Switch;
        } else if Operation::is_op::<JavaPollSignalOp>(op, ctx) {
            // The hooks run as tasks once a signal arrives.
            return Runs::Switch;
        } else {
            panic!(
                "`{}` is not classified as switching or not",
                Operation::get_opid(op, ctx)
            );
        };
        let node = match target {
            CallTarget::Direct(symbol) => Node::Function(self.sym_to_id[&symbol]),
            CallTarget::Runtime(symbol) => Node::Runtime(symbol),
            CallTarget::CurrentThread => return Runs::Nodes(Vec::new()),
            CallTarget::ExceptionInit(init) => Node::Runtime(init.runtime_sym),
            CallTarget::VTable { receiver, slot } => Node::VTable { receiver, slot },
            CallTarget::ITable {
                interface,
                interface_id,
                slot,
            } => Node::ITable {
                interface,
                interface_id,
                slot,
            },
            CallTarget::Inline(_) | CallTarget::Erased => return Runs::Nodes(Vec::new()),
            // Lowering refuses the program; nothing is known about the call.
            CallTarget::Unresolved(_) => return Runs::Switch,
        };
        Runs::Nodes(vec![node])
    }

    fn targets(&mut self, id: usize, targets: DispatchTargets) {
        for func in targets.compiled {
            self.graph.edge(id, Node::Function(func));
        }
        for symbol in targets.runtime {
            let spec = runtime_spec(&symbol);
            self.graph.edge(id, Node::Runtime(spec.name));
        }
    }

    fn runtime(&mut self, id: usize, symbol: &'static str) {
        match runtime_spec(symbol).may_switch {
            MaySwitch::Yes => self.graph.switches(id),
            MaySwitch::No
                if self.waits_switch && brolga_rt::shutdown::SWITCHING_WAITS.contains(&symbol) =>
            {
                self.graph.switches(id);
            }
            MaySwitch::No => {}
        }
        for callback in brolga_rt::VIRTUAL_CALLBACKS
            .iter()
            .filter(|c| c.caller == symbol)
        {
            self.graph.edge(
                id,
                Node::VTable {
                    receiver: callback.receiver.to_owned(),
                    slot: callback.slot,
                },
            );
        }
        if brolga_rt::ENUM_VALUES_CALLERS.contains(&symbol) {
            let metadata = self.metadata;
            for class in &metadata.classes {
                if class.super_name.as_deref() == Some("java/lang/Enum") {
                    for node in self.enum_values(&class.name) {
                        self.graph.edge(id, node);
                    }
                }
            }
        }
    }

    /// What a lookup of `class`'s constants runs: its initialization and its `values()`.
    fn enum_values(&self, class: &str) -> Vec<Node> {
        let mut nodes = Vec::new();
        if self.reach.class_init.is_lazy(class) {
            nodes.push(self.guard(class.to_owned()));
        }
        let values = mangle_method_symbol(class, "values", &format!("()[L{class};"));
        if let Some(&func) = self.sym_to_id.get(&values) {
            nodes.push(Node::Function(func));
        }
        nodes
    }

    fn guard(&self, class: String) -> Node {
        assert!(
            self.reach.class_init.is_lazy(&class),
            "a guard is left on {class}, which is not initialized lazily"
        );
        Node::ClassInit(class)
    }

    /// The edges of `class`'s initialization: its `<clinit>`, the classes initialized before it,
    /// and the helpers that build the errors of a failed one.
    fn class_init(&mut self, id: usize, class: &str) {
        let metadata = self.metadata;
        let clinit = metadata.get(class).and_then(|c| c.clinit_symbol.as_ref());
        if let Some(&func) = clinit.and_then(|symbol| self.sym_to_id.get(symbol)) {
            self.graph.edge(id, Node::Function(func));
        }
        for predecessor in metadata.init_predecessors(class) {
            if self.reach.class_init.is_lazy(predecessor) {
                self.graph.edge(id, Node::ClassInit(predecessor.to_owned()));
            }
        }
        for (name, descriptor) in class_init::HELPERS {
            let helper = mangle_method_symbol(class_init::HELPER_CLASS, name, descriptor);
            if let Some(&func) = self.sym_to_id.get(&helper) {
                self.graph.edge(id, Node::Function(func));
            }
        }
    }
}

fn runtime_spec(symbol: &str) -> &'static brolga_rt::RuntimeFnSpec {
    brolga_rt::lookup_runtime_fn(symbol)
        .unwrap_or_else(|| panic!("unknown runtime function `{symbol}`"))
}

/// Defines `never_switches` over the listed ops, with their names for the test that checks every
/// `java` op is classified.
macro_rules! never_switch_ops {
    ($($op:ident),* $(,)?) => {
        /// Whether `op` runs no Java code and calls nothing that can switch.
        fn never_switches(ctx: &Context, op: Ptr<Operation>) -> bool {
            $(Operation::is_op::<$op>(op, ctx))||*
        }

        #[cfg(test)]
        const NEVER_SWITCH_OPS: &[&str] = &[$(stringify!($op)),*];
    };
}

never_switch_ops!(
    JavaDispatchCheckOp,
    JavaCheckReceiverOp,
    JavaNonnullReturnCheckOp,
    JavaNonnullFoldCheckOp,
    JavaCastProofCheckOp,
    JavaInstanceOfFoldCheckOp,
    JavaInitClassCheckOp,
    JavaParamFactCheckOp,
    JavaFieldFactCheckOp,
    JavaFieldValueFactCheckOp,
    JavaLoadCheckOp,
    JavaGetFieldOp,
    JavaPutFieldOp,
    JavaGetStaticOp,
    JavaPutStaticOp,
    JavaArrayGetOp,
    JavaArraySetOp,
    JavaArrayLengthOp,
    JavaLocalLoadOp,
    JavaLocalStoreOp,
    JavaConstIntOp,
    JavaConstLongOp,
    JavaConstFloatOp,
    JavaConstDoubleOp,
    JavaConstNullOp,
    JavaConstStringOp,
    JavaConstClassOp,
    JavaConstPrimitiveClassOp,
    JavaBinOp,
    JavaUnaryOp,
    JavaNativeLoadOp,
    JavaNativeStoreOp,
    JavaViewLoadOp,
    JavaViewStoreOp,
    JavaCCallOp,
    JavaICmpOp,
    JavaRefCmpOp,
    JavaUpcastOp,
    JavaCheckCastOp,
    JavaInstanceOfOp,
    JavaNewOp,
    JavaNewArrayOp,
    JavaMultiNewArrayOp,
    JavaNullCheckOp,
    // An exit hands the monitor over and keeps running.
    JavaMonitorExitOp,
    JavaCatchExceptionOp,
    JavaClearExceptionOp,
    JavaBrOp,
    JavaCondBrOp,
    JavaSwitchOp,
    JavaCheckExceptionOp,
    JavaThrowOp,
    JavaReturnOp,
    JavaUnwindReturnOp,
    // A program entry runs nothing. The poll placed before it is the switch.
    JavaProgramEntryOp,
);

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::NEVER_SWITCH_OPS;

    /// Ops that `Analysis::op` follows or counts as switching.
    const OTHER_OPS: &[&str] = &[
        "JavaInvokeStaticOp",
        "JavaInvokeSpecialOp",
        "JavaInvokeVirtualOp",
        "JavaInvokeInterfaceOp",
        "JavaInitClassOp",
        "JavaEnumLabelOp",
        "JavaMonitorEnterOp",
        "JavaPollSignalOp",
    ];

    /// Ops that appear only at module level, never in a function body.
    const MODULE_OPS: &[&str] = &["JavaClassDeclOp", "JavaStaticFieldOp"];

    /// The struct name of every op `java_dialect.rs` defines with `#[pliron_op]`.
    fn dialect_ops() -> BTreeSet<&'static str> {
        let source = include_str!("../../brolga-frontend/src/java_dialect.rs");
        let mut ops = BTreeSet::new();
        let mut in_op = false;
        for line in source.lines() {
            if line.starts_with("#[pliron_op(") {
                in_op = true;
            } else if in_op && let Some(rest) = line.strip_prefix("pub struct ") {
                let name = rest
                    .split(|c: char| !c.is_alphanumeric())
                    .next()
                    .expect("a struct name");
                ops.insert(name);
                in_op = false;
            }
        }
        ops
    }

    #[test]
    fn every_java_op_is_classified_once() {
        let dialect = dialect_ops();
        assert!(dialect.len() > 40, "found only {} java ops", dialect.len());
        let mut classified: BTreeSet<&str> = BTreeSet::new();
        for op in [NEVER_SWITCH_OPS, OTHER_OPS, MODULE_OPS].concat() {
            assert!(classified.insert(op), "{op} is classified twice");
        }
        let missing: Vec<_> = dialect.difference(&classified).collect();
        assert!(missing.is_empty(), "unclassified java ops: {missing:?}");
    }
}
