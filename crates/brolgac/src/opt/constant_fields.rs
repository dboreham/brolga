//! Fields of an object a static holds, whose value is a constant of the one `java.new` that
//! makes the object.
//!
//! A static reference field `S` holds a known object when the only `java.put_static` in the
//! module that resolves to `S` sits in the declaring class's `<clinit>` and stores the result of
//! a `java.new K` of the same function. A field `f` of that object is a constant `c` when all of
//! these hold:
//!
//! - Every `java.put_field` in the module that resolves to `f` is in a constructor of the class
//!   that declares `f`, and writes its own receiver. So only the constructors that run on an
//!   object write its `f`. A `VarHandle` writes with the same op, in a class generated for it, so
//!   a field that a handle writes is not constant. The runtime writes none of these fields, and
//!   no reflective write exists.
//! - The constructors the `java.new` runs, followed from `K`'s up to `Object`'s, hold one such
//!   write between them. It runs whenever its constructor returns, and stores a constant, or a
//!   parameter that the constant arguments of the constructor calls give a constant.
//!
//! A read of `S` gives null, before the store, or the object, after its constructor has
//! returned. So `S.f` is `c` or a `NullPointerException`: each load of `f` from a read of `S`
//! becomes a `java.null_check` of that read and the constant. A binary built with
//! `--trap-proofs` loads the field all the same and compares.
//!
//! The facts are read before inlining, while each constructor is a function of its own: one walk
//! of each initializer and constructor, and, when some field would be constant, one of the module.
//! Loads are rewritten after inlining and loop peeling, in one more walk of the module.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ClassInfo, ProgramMetadata,
    java_dialect::{
        CheckedLocation, JavaBrOp, JavaCheckCastOp, JavaCheckExceptionOp, JavaConstIntOp,
        JavaConstLongOp, JavaGetFieldOp, JavaGetStaticOp, JavaInvokeSpecialOp, JavaLoadCheckOp,
        JavaNewOp, JavaNullCheckOp, JavaPutFieldOp, JavaPutStaticOp, JavaReturnOp, JavaUpcastOp,
    },
};
use brolga_rt::runtime_writes::{RUNTIME_WRITTEN_FIELDS, SYSTEM_STREAM_FIELDS};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            OneRegionInterface, OneResultInterface, SingleBlockRegionInterface, SymbolOpInterface,
        },
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::{ContainsLinkedList, LinkedList},
    op::Op,
    operation::Operation,
    value::Value,
};

use crate::{
    lowering::CLS_SYSTEM,
    opt::{
        OpProvenance,
        check_exception::{drop_covering_check, erase_unreachable_blocks},
        domtree::DomTree,
        field_facts::FieldKey,
    },
};

/// How many constructors one `java.new` is followed through.
const MAX_CONSTRUCTORS: usize = 64;

const OBJECT: &str = "java/lang/Object";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Constant {
    Int(i32),
    Long(i64),
}

/// What a constructor writes or passes on: a constant, one of its own parameters, or neither.
#[derive(Clone, Copy)]
enum Source {
    Constant(Constant),
    Param(usize),
    Unknown,
}

/// What one constructor does to its receiver.
#[derive(Clone)]
struct Constructor<'m> {
    writes: Vec<(FieldKey<'m>, Source)>,
    /// The constructor it calls on its receiver, when that is not `Object`'s, and the arguments.
    delegate: Option<(String, Vec<Source>)>,
}

/// A static with one store, of an object that is made beside it.
struct Candidate {
    store: Ptr<Operation>,
    new: Ptr<Operation>,
    /// The one constructor call on the object, or `None` when there are more or none.
    call: Option<Ptr<Operation>>,
}

/// The constant fields of the objects that statics hold.
pub(crate) struct ConstantFields<'m> {
    metadata: &'m ProgramMetadata,
    /// By static field, the constant fields of the object it holds.
    statics: FxHashMap<FieldKey<'m>, FxHashMap<FieldKey<'m>, Constant>>,
}

impl<'m> ConstantFields<'m> {
    /// The facts of `module`. `unwatched` names functions whose field writes are overlooked, as
    /// a wrong analysis would.
    pub(crate) fn of(
        ctx: &Context,
        module: ModuleOp,
        metadata: &'m ProgramMetadata,
        unwatched: &[&str],
    ) -> Self {
        let funcs: FxHashMap<String, FuncOp> = module
            .get_body(ctx, 0)
            .deref(ctx)
            .iter(ctx)
            .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
            .map(|func| (func.get_symbol_name(ctx).to_string(), func))
            .collect();
        let mut candidates = candidates(ctx, metadata, &funcs);
        if candidates.is_empty() {
            return Self {
                metadata,
                statics: FxHashMap::default(),
            };
        }
        // The class each constructor belongs to, by the constructor's symbol.
        let constructors: FxHashMap<&str, &ClassInfo> = metadata
            .classes
            .iter()
            .flat_map(|class| {
                class
                    .methods
                    .iter()
                    .filter(|method| method.name == "<init>")
                    .map(move |method| (method.symbol.as_str(), class))
            })
            .collect();
        // What the constructors give, before the writes elsewhere that may undo it: most
        // programs end here, with no walk of the module.
        let mut summaries: FxHashMap<String, Option<Constructor<'m>>> = FxHashMap::default();
        let mut statics = FxHashMap::default();
        for (&field, candidate) in &candidates {
            let Some((constructor, arguments)) = construction(ctx, metadata, candidate) else {
                continue;
            };
            let fields = evaluate(constructor, arguments, |symbol| {
                summaries
                    .entry(symbol.to_owned())
                    .or_insert_with(|| {
                        let class = constructors.get(symbol)?;
                        summarize(ctx, metadata, class, *funcs.get(symbol)?)
                    })
                    .clone()
            });
            if !fields.is_empty() {
                statics.insert(field, fields);
            }
        }
        if statics.is_empty() {
            return Self { metadata, statics };
        }
        candidates.retain(|field, _| statics.contains_key(field));
        let wanted: FxHashSet<FieldKey<'m>> =
            statics.values().flat_map(|f| f.keys().copied()).collect();
        let written = scan_writes(
            ctx,
            module,
            metadata,
            &constructors,
            &mut candidates,
            &wanted,
            unwatched,
        );
        statics.retain(|field, fields| {
            fields.retain(|key, _| !written.contains(key));
            candidates.contains_key(field) && !fields.is_empty()
        });
        Self { metadata, statics }
    }

    /// Replaces each load of a constant field from a read of its static. Returns how many it
    /// replaced.
    pub(crate) fn replace_loads(
        &self,
        ctx: &mut Context,
        module: ModuleOp,
        checks_trap: bool,
        provenance: &mut OpProvenance,
    ) -> usize {
        if self.statics.is_empty() {
            return 0;
        }
        let mut loads = Vec::new();
        for_each_op(ctx, module, |func, op| {
            if let Some(found) = self.constant_load(ctx, op) {
                loads.push((op, func, found));
            }
        });
        let mut dropped = FxHashSet::default();
        for &(load, func, constant) in &loads {
            let get = Operation::get_op::<JavaGetFieldOp>(load, ctx).expect("a load of a field");
            let (nonnull, result) = (get.is_nonnull(ctx), get.get_result(ctx));
            let location = CheckedLocation::Field {
                owner: get.owner(ctx),
                name: get.name(ctx),
                descriptor: get.descriptor(ctx),
            };
            let receiver = load.deref(ctx).get_operand(0);
            let insert = |ctx: &mut Context, provenance: &mut OpProvenance, op: Ptr<Operation>| {
                op.insert_before(ctx, load);
                provenance.replace(load, op);
            };
            let (made, value) = match constant {
                Constant::Int(n) => {
                    let op = JavaConstIntOp::new(ctx, n);
                    (op.get_operation(), op.get_result(ctx))
                }
                Constant::Long(n) => {
                    let op = JavaConstLongOp::new(ctx, n);
                    (op.get_operation(), op.get_result(ctx))
                }
            };
            insert(ctx, provenance, made);
            // Last before the load, so that an exception check of the load now covers it.
            if !nonnull {
                let check = JavaNullCheckOp::new(ctx, receiver).get_operation();
                insert(ctx, provenance, check);
            } else if drop_covering_check(ctx, load) {
                dropped.insert(func);
            }
            if checks_trap {
                let check =
                    JavaLoadCheckOp::new(ctx, location, vec![value, receiver]).get_operation();
                place_load_check(ctx, load, check, provenance);
            }
            result.replace_all_uses_with(ctx, &value);
            Operation::erase(load, ctx);
        }
        for func in dropped {
            erase_unreachable_blocks(ctx, func);
        }
        loads.len()
    }

    /// The constant `op` loads, when it is a load of a constant field from a read of its static.
    fn constant_load(&self, ctx: &Context, op: Ptr<Operation>) -> Option<Constant> {
        let get = Operation::get_op::<JavaGetFieldOp>(op, ctx)?;
        let receiver = object_of(ctx, op.deref(ctx).get_operand(0)).defining_op()?;
        let read = Operation::get_op::<JavaGetStaticOp>(receiver, ctx)?;
        let holder = FieldKey::resolve(
            self.metadata,
            &read.owner(ctx),
            &read.name(ctx),
            &read.descriptor(ctx),
            true,
        )?;
        let fields = self.statics.get(&holder)?;
        let field = FieldKey::resolve(
            self.metadata,
            &get.owner(ctx),
            &get.name(ctx),
            &get.descriptor(ctx),
            false,
        )?;
        fields.get(&field).copied()
    }
}

/// Puts `check`, which cannot throw, where it runs once `load`'s receiver is known not to be
/// null. An exception check covers only the op right before it, so where one follows, the load
/// check goes on its normal edge.
fn place_load_check(
    ctx: &mut Context,
    load: Ptr<Operation>,
    check: Ptr<Operation>,
    provenance: &mut OpProvenance,
) {
    provenance.replace(load, check);
    let Some(covering) = load
        .deref(ctx)
        .get_next()
        .filter(|&next| Operation::is_op::<JavaCheckExceptionOp>(next, ctx))
    else {
        check.insert_before(ctx, load);
        return;
    };
    let block = load
        .deref(ctx)
        .get_parent_block()
        .expect("a load is in a block");
    let normal = covering.deref(ctx).get_successor(0);
    let edge = BasicBlock::new(ctx, None, vec![]);
    edge.insert_after(ctx, block);
    check.insert_at_back(edge, ctx);
    let on = JavaBrOp::new(ctx, normal, vec![]).get_operation();
    on.insert_at_back(edge, ctx);
    provenance.replace(load, on);
    Operation::replace_successor(covering, ctx, 0, edge);
}

/// `value` without the upcasts and casts between it and the op that made the reference.
fn object_of(ctx: &Context, mut value: Value) -> Value {
    while let Some(op) = value.defining_op() {
        if !Operation::is_op::<JavaUpcastOp>(op, ctx)
            && !Operation::is_op::<JavaCheckCastOp>(op, ctx)
        {
            break;
        }
        value = op.deref(ctx).get_operand(0);
    }
    value
}

fn for_each_op(ctx: &Context, module: ModuleOp, mut visit: impl FnMut(FuncOp, Ptr<Operation>)) {
    for top in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(top, ctx) else {
            continue;
        };
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                visit(func, op);
            }
        }
    }
}

/// The statics with one store in their class's initializer of an object made there. Walks each
/// initializer once.
fn candidates<'m>(
    ctx: &Context,
    metadata: &'m ProgramMetadata,
    funcs: &FxHashMap<String, FuncOp>,
) -> FxHashMap<FieldKey<'m>, Candidate> {
    let mut found = FxHashMap::default();
    for class in &metadata.classes {
        let Some(&func) = class
            .clinit_symbol
            .as_ref()
            .and_then(|symbol| funcs.get(symbol))
        else {
            continue;
        };
        let mut stores = Vec::new();
        // The constructor calls by the object they run on, `None` for a second one.
        let mut calls: FxHashMap<Value, Option<Ptr<Operation>>> = FxHashMap::default();
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some(init) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
                    if init.name(ctx) == "<init>" {
                        calls
                            .entry(object_of(ctx, op.deref(ctx).get_operand(0)))
                            .and_modify(|call| *call = None)
                            .or_insert(Some(op));
                    }
                    continue;
                }
                let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) else {
                    continue;
                };
                let value = object_of(ctx, op.deref(ctx).get_operand(0));
                let Some(new) = value
                    .defining_op()
                    .filter(|&def| Operation::is_op::<JavaNewOp>(def, ctx))
                else {
                    continue;
                };
                let (owner, name, descriptor) =
                    (put.owner(ctx), put.name(ctx), put.descriptor(ctx));
                let Some(resolved) = metadata.resolve_field(&owner, &name, &descriptor) else {
                    continue;
                };
                let runtime_written = resolved.declarer.name == CLS_SYSTEM
                    && SYSTEM_STREAM_FIELDS
                        .iter()
                        .any(|&(n, d)| n == name && d == descriptor);
                if !resolved.is_static || resolved.declarer.name != class.name || runtime_written {
                    continue;
                }
                if let Some(field) = FieldKey::resolve(metadata, &owner, &name, &descriptor, true) {
                    stores.push((field, op, new));
                }
            }
        }
        for (field, store, new) in stores {
            let object = new.deref(ctx).get_result(0);
            let call = calls.get(&object).copied().flatten();
            found.insert(field, Candidate { store, new, call });
        }
    }
    found
}

/// Removes the candidates another store writes, and returns those of the `wanted` instance fields
/// written anywhere but by a constructor on its own receiver.
fn scan_writes<'m>(
    ctx: &Context,
    module: ModuleOp,
    metadata: &'m ProgramMetadata,
    constructors: &FxHashMap<&str, &ClassInfo>,
    candidates: &mut FxHashMap<FieldKey<'m>, Candidate>,
    wanted: &FxHashSet<FieldKey<'m>>,
    unwatched: &[&str],
) -> FxHashSet<FieldKey<'m>> {
    let mut written = FxHashSet::default();
    for f in RUNTIME_WRITTEN_FIELDS {
        written.extend(FieldKey::resolve(
            metadata,
            f.class,
            f.name,
            f.descriptor,
            false,
        ));
    }
    for_each_op(ctx, module, |func, op| {
        if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
            let field = FieldKey::resolve(
                metadata,
                &put.owner(ctx),
                &put.name(ctx),
                &put.descriptor(ctx),
                true,
            );
            if let Some(field) = field
                && candidates
                    .get(&field)
                    .is_some_and(|candidate| candidate.store != op)
            {
                candidates.remove(&field);
            }
        } else if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
            let Some(field) = FieldKey::resolve(
                metadata,
                &put.owner(ctx),
                &put.name(ctx),
                &put.descriptor(ctx),
                false,
            ) else {
                return;
            };
            if !wanted.contains(&field) {
                return;
            }
            let entry = func.get_entry_block(ctx).deref(ctx);
            let symbol = func.get_symbol_name(ctx).to_string();
            let own = constructors
                .get(symbol.as_str())
                .is_some_and(|class| class.name == field.parts().0)
                && entry.get_num_arguments() > 0
                && object_of(ctx, op.deref(ctx).get_operand(0)) == entry.get_argument(0);
            if !own && !unwatched.contains(&symbol.as_str()) {
                written.insert(field);
            }
        }
    });
    written
}

/// The constructor that makes the candidate's object, and the constants among its arguments: the
/// receiver is argument 0.
fn construction(
    ctx: &Context,
    metadata: &ProgramMetadata,
    candidate: &Candidate,
) -> Option<(String, Vec<Option<Constant>>)> {
    let class = Operation::get_op::<JavaNewOp>(candidate.new, ctx)?.class_name(ctx);
    let call = candidate.call?;
    let init = Operation::get_op::<JavaInvokeSpecialOp>(call, ctx).expect("a constructor call");
    if init.owner(ctx) != class {
        return None;
    }
    let target = metadata.special_call_target(&class, "<init>", &init.descriptor(ctx))?;
    let arguments = call
        .deref(ctx)
        .operands()
        .map(|value| constant_of(ctx, value))
        .collect();
    Some((target.method.symbol.clone(), arguments))
}

fn constant_of(ctx: &Context, value: Value) -> Option<Constant> {
    let def = object_of(ctx, value).defining_op()?;
    if let Some(op) = Operation::get_op::<JavaConstIntOp>(def, ctx) {
        return Some(Constant::Int(op.value(ctx)));
    }
    Operation::get_op::<JavaConstLongOp>(def, ctx).map(|op| Constant::Long(op.value(ctx)))
}

/// The fields that hold a constant after `constructor` returns, given its `arguments`.
fn evaluate<'m>(
    mut constructor: String,
    mut arguments: Vec<Option<Constant>>,
    mut summary_of: impl FnMut(&str) -> Option<Constructor<'m>>,
) -> FxHashMap<FieldKey<'m>, Constant> {
    // A field maps to `None` once a second write or an unknown value reaches it.
    let mut fields: FxHashMap<FieldKey<'m>, Option<Constant>> = FxHashMap::default();
    for _ in 0..MAX_CONSTRUCTORS {
        let Some(summary) = summary_of(&constructor) else {
            break;
        };
        let value = |source: &Source| match *source {
            Source::Constant(c) => Some(c),
            Source::Param(i) => arguments.get(i).copied().flatten(),
            Source::Unknown => None,
        };
        for (field, source) in &summary.writes {
            let written = value(source);
            fields
                .entry(*field)
                .and_modify(|known| *known = None)
                .or_insert(written);
        }
        let Some((next, sources)) = summary.delegate else {
            return fields
                .into_iter()
                .filter_map(|(field, value)| Some((field, value?)))
                .collect();
        };
        arguments = sources.iter().map(value).collect();
        constructor = next;
    }
    // A constructor on the way could not be read, so it may write any field again.
    FxHashMap::default()
}

/// What the constructor `func` of `class` does to its receiver, when it calls at most one
/// constructor on it, on every path to a normal return.
fn summarize<'m>(
    ctx: &Context,
    metadata: &'m ProgramMetadata,
    class: &ClassInfo,
    func: FuncOp,
) -> Option<Constructor<'m>> {
    let entry = func.get_entry_block(ctx);
    let params: Vec<Value> = entry.deref(ctx).arguments().collect();
    let this = *params.first()?;
    let dom = DomTree::build(ctx, func);
    let blocks: Vec<Ptr<BasicBlock>> = func.get_region(ctx).deref(ctx).iter(ctx).collect();
    let returns: Vec<Ptr<BasicBlock>> = blocks
        .iter()
        .copied()
        .filter(|bb| {
            bb.deref(ctx)
                .get_tail()
                .is_some_and(|op| Operation::is_op::<JavaReturnOp>(op, ctx))
        })
        .collect();
    let always_runs = |bb| returns.iter().all(|&end| dom.dominates(bb, end));
    let source = |value: Value| {
        if let Some(c) = constant_of(ctx, value) {
            return Source::Constant(c);
        }
        let value = object_of(ctx, value);
        params
            .iter()
            .position(|&param| param == value)
            .map_or(Source::Unknown, Source::Param)
    };
    let mut writes = Vec::new();
    let mut delegate = None;
    let mut calls = 0;
    for &bb in &blocks {
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                if object_of(ctx, op.deref(ctx).get_operand(0)) != this {
                    continue;
                }
                let field = FieldKey::resolve(
                    metadata,
                    &put.owner(ctx),
                    &put.name(ctx),
                    &put.descriptor(ctx),
                    false,
                );
                if let Some(field) = field {
                    let written = if always_runs(bb) {
                        source(op.deref(ctx).get_operand(1))
                    } else {
                        Source::Unknown
                    };
                    writes.push((field, written));
                }
            } else if let Some(init) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx)
                && init.name(ctx) == "<init>"
                && object_of(ctx, op.deref(ctx).get_operand(0)) == this
            {
                calls += 1;
                if calls > 1 || !always_runs(bb) {
                    return None;
                }
                let owner = init.owner(ctx);
                if owner != OBJECT {
                    let target =
                        metadata.special_call_target(&owner, "<init>", &init.descriptor(ctx))?;
                    let sources = op.deref(ctx).operands().map(source).collect();
                    delegate = Some((target.method.symbol.clone(), sources));
                }
            }
        }
    }
    // Only a class directly below `Object` may run no other constructor.
    if calls == 0 && class.super_name.as_deref().is_some_and(|s| s != OBJECT) {
        return None;
    }
    Some(Constructor { writes, delegate })
}
