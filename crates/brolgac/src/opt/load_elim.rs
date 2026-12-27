//! Redundant load elimination and loop-invariant load hoisting in the `java` dialect.
//!
//! A load is redundant when an earlier load or store of the same location dominates it and no
//! operation between them can write that location. The pass replaces it with the earlier value.
//!
//! Locations and what may write them:
//!
//! | Location | Key | Written by |
//! | --- | --- | --- |
//! | instance field | object value, field | `put_field` of any field with that name and descriptor; calls |
//! | static field | field | `put_static` of any field with that name and descriptor; calls |
//! | array element | array value, index value, element kind | `array_set` of that kind; calls |
//! | array length | array value | nothing |
//! | local slot | slot, type | `local_store` to that slot |
//!
//! Fields alias by name and descriptor, not by owner, because a subclass reference and a
//! superclass reference can name one field. Arrays alias by element kind; `byte` and `boolean`
//! share one kind, because `baload` and `bastore` serve both.
//!
//! A call writes every field and array element except stable fields (see [`StableFields`]).
//! Any operation this pass does not know counts as a call. A call to C writes nothing in a
//! program that cannot make a callback: C then runs no Java code and has no address in the heap.
//!
//! A `checkcast` of a value to a class an earlier one, which dominates it, cast it to is replaced
//! by that one's result, since an object never changes its class.
//!
//! The walk visits blocks in reverse postorder. A block with one forward predecessor starts from
//! that predecessor's facts; a join keeps the facts all forward predecessors agree on. A loop
//! header also drops every location its loop writes, using one summary per loop, so no block is
//! visited twice. Cost: O(ops) for the walk plus O(blocks × loop depth) for the loop summaries.
//!
//! Exceptions keep their place. A replaced load is dominated by a load or store that already
//! dereferenced the same object with the same index, so it could not have thrown. An operation
//! followed by `check_exception` is never removed or moved, and the handler edge sees the facts
//! from before that operation's own load or store.
//!
//! When proof checks trap, each field, static field or array element load the pass removes or
//! moves is read again where it stood, by a `java.load_check`, and compared with the value used
//! in its place. A write the pass did not see then aborts the program.
//!
//! A hoisted load cannot throw at its new place: a static field, a local slot, or a field or
//! length of an object known non-null at the end of the loop's preheader.
//!
//! A load of a static field of a lazily initialized class is hoisted only when that class is
//! ready at the end of the preheader, by the same facts that erase its guards (see
//! `class_init`). Otherwise the hoisted load could read the field before its initializer ran, or
//! run where the guard would have thrown.

use std::rc::Rc;

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ClassOrigin, ProgramMetadata, is_constructor_symbol,
    java_dialect::{
        CheckedLocation, ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp,
        JavaBrOp, JavaCCallOp, JavaCastProofCheckOp, JavaCatchExceptionOp, JavaCheckCastOp,
        JavaCheckExceptionOp, JavaCheckReceiverOp, JavaClearExceptionOp, JavaCondBrOp,
        JavaConstClassOp, JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp,
        JavaConstNullOp, JavaConstPrimitiveClassOp, JavaConstStringOp, JavaDispatchCheckOp,
        JavaEnumLabelOp, JavaFieldFactCheckOp, JavaFieldValueFactCheckOp, JavaGetFieldOp,
        JavaGetStaticOp, JavaICmpOp, JavaInitClassCheckOp, JavaInitClassOp,
        JavaInstanceOfFoldCheckOp, JavaInstanceOfOp, JavaLoadCheckOp, JavaLocalLoadOp,
        JavaLocalStoreOp, JavaMonitorEnterOp, JavaMonitorExitOp, JavaMultiNewArrayOp,
        JavaNativeLoadOp, JavaNativeStoreOp, JavaNewArrayOp, JavaNewOp, JavaNonnullFoldCheckOp,
        JavaNonnullReturnCheckOp, JavaNullCheckOp, JavaParamFactCheckOp, JavaPollSignalOp,
        JavaProgramEntryOp, JavaPutFieldOp, JavaPutStaticOp, JavaRefCmpOp, JavaReturnOp,
        JavaSwitchOp, JavaThrowOp, JavaUnaryOp, JavaUnwindReturnOp, JavaUpcastOp, JavaViewLoadOp,
        JavaViewStoreOp,
    },
    shown,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::{TypeHandle, Typed},
    value::{DefiningEntity, Value},
};

use crate::{
    class_init::{self, ClassInitPlan},
    execution::{CLASS_INIT, ClassInit, JavaThreads},
    lowering::SYSTEM_STREAM_FIELDS,
    opt::{
        OpProvenance,
        decisions::{DecisionLog, LoadKiller, LoadRecord},
        domtree::DomTree,
        func_has_op, unwrap_upcast,
    },
};

/// Interned field and name identities.
#[derive(Default)]
struct Names {
    fields: FxHashMap<(String, String, String), u32>,
    names: FxHashMap<(String, String), u32>,
    /// The name and descriptor of each name id.
    name_keys: Vec<(String, String)>,
    /// The name id of each field id.
    field_name: Vec<u32>,
    /// Whether each field id resolves to a static field, or `None` when it does not resolve.
    is_static: Vec<Option<bool>>,
}

impl Names {
    fn field(
        &mut self,
        metadata: &ProgramMetadata,
        owner: String,
        name: String,
        descriptor: String,
    ) -> FieldId {
        let key = (owner, name, descriptor);
        if let Some(&id) = self.fields.get(&key) {
            return FieldId(id);
        }
        let is_static = metadata
            .resolve_field(&key.0, &key.1, &key.2)
            .map(|f| f.is_static);
        let name_id = self.name(key.1.clone(), key.2.clone());
        let id = u32::try_from(self.fields.len()).expect("the number of fields fits in u32");
        self.fields.insert(key, id);
        self.field_name.push(name_id.0);
        self.is_static.push(is_static);
        FieldId(id)
    }

    /// Whether `field` resolves to a field of the access's kind, as lowering resolves it.
    fn resolves_as(&self, field: FieldId, is_static: bool) -> bool {
        self.is_static[field.0 as usize] == Some(is_static)
    }

    fn name(&mut self, name: String, descriptor: String) -> NameId {
        let next = u32::try_from(self.names.len()).expect("the number of field names fits in u32");
        let id = *self
            .names
            .entry((name.clone(), descriptor.clone()))
            .or_insert(next);
        if id == next {
            self.name_keys.push((name, descriptor));
        }
        NameId(id)
    }

    fn name_of(&self, field: FieldId) -> NameId {
        NameId(self.field_name[field.0 as usize])
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
struct FieldId(u32);

/// A field name and descriptor, which is what stores alias by.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
struct NameId(u32);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum ArrayClass {
    ByteOrBoolean,
    Char,
    Short,
    Int,
    Long,
    Float,
    Double,
    Ref,
}

impl ArrayClass {
    fn of(kind: ElemKind) -> Self {
        match kind {
            ElemKind::Boolean | ElemKind::Byte | ElemKind::ByteOrBoolean => Self::ByteOrBoolean,
            ElemKind::Char => Self::Char,
            ElemKind::Short => Self::Short,
            ElemKind::Int => Self::Int,
            ElemKind::Long => Self::Long,
            ElemKind::Float => Self::Float,
            ElemKind::Double => Self::Double,
            ElemKind::Ref => Self::Ref,
        }
    }
}

/// A memory location a load reads.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum Key {
    Field {
        obj: Value,
        field: FieldId,
    },
    Static {
        field: FieldId,
    },
    Elem {
        arr: Value,
        idx: Value,
        class: ArrayClass,
    },
    Length {
        arr: Value,
    },
    Local {
        slot: u16,
        ty: TypeHandle,
    },
    /// The result of a `checkcast`, which nothing writes.
    Cast {
        obj: Value,
        ty: TypeHandle,
    },
}

/// A set of locations one store writes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum Class {
    Field(NameId),
    Static(NameId),
    Elem(ArrayClass),
    Local(u16),
}

/// What an operation writes.
enum Effect {
    None,
    Writes(Class),
    Call,
}

/// Fields whose value cannot change during a call made by a function that does not itself store
/// to them: every store to them is to an object allocated in the storing function, to `this` in a
/// constructor, or, for a static field, in the initializer of the class that declares it. A call
/// therefore never writes such a field of an object that existed before the call.
///
/// In a cooperative program no instance field is stable: once `this` or a fresh object escapes,
/// a loop's next iteration or another task can store to it during a call that switches.
///
/// A static field of class `C` is loaded only once `C` has started initializing
/// ([`ClassInit::FirstUse`]). Then `C`'s initializer has either finished, or is suspended in a
/// caller of the loading function on the same task, and resumes only after that function
/// returns. Another task's guard for `C` waits until the initializer ends. Either way no store
/// to the field happens while the function runs, so every load in one activation reads the same
/// value. No fact outlives one activation.
///
/// Runtime functions also write Java fields, and the pass sees only calls to them. The runtime can
/// address an instance field only through a layout it knows: the layout of a built-in class,
/// which the runtime defines, or the layout of the object it receives as `this` in a method it
/// implements, which covers the fields declared by that class and its superclasses. So no field
/// declared by a built-in class, or by a class with a runtime-implemented method or by one of its
/// superclasses, is stable. Static runtime functions receive objects only as `Object`, `String`,
/// `Class`, stream or array parameters and write no field of them. `System.in`, `out` and `err`
/// are not stable, because the runtime writes them for `setIn`, `setOut` and `setErr`.
pub struct StableFields {
    unstable_names: FxHashSet<(String, String)>,
    unstable_static_names: FxHashSet<(String, String)>,
    java_threads: JavaThreads,
}

impl StableFields {
    pub fn of(
        ctx: &Context,
        module: ModuleOp,
        metadata: &ProgramMetadata,
        java_threads: JavaThreads,
    ) -> Self {
        let clinit_classes: FxHashMap<&str, &str> = metadata
            .classes
            .iter()
            .filter_map(|c| Some((c.clinit_symbol.as_deref()?, c.name.as_str())))
            .collect();
        let mut unstable_names = runtime_written_fields(metadata);
        let mut unstable_static_names: FxHashSet<(String, String)> = SYSTEM_STREAM_FIELDS
            .iter()
            .map(|&(n, d)| (n.to_owned(), d.to_owned()))
            .collect();
        for func in functions(ctx, module) {
            let sym = func.get_symbol_name(ctx).to_string();
            let clinit_class = match CLASS_INIT {
                ClassInit::FirstUse => clinit_classes.get(sym.as_str()).copied(),
            };
            let this = is_constructor_symbol(&sym)
                .then(|| func.get_entry_block(ctx).deref(ctx).arguments().next())
                .flatten();
            for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
                for op in bb.deref(ctx).iter(ctx) {
                    if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                        let obj = unwrap_upcast(ctx, op.deref(ctx).get_operand(0));
                        let fresh = Some(obj) == this
                            || obj
                                .defining_op()
                                .is_some_and(|d| Operation::is_op::<JavaNewOp>(d, ctx));
                        if !fresh {
                            unstable_names.insert((put.name(ctx), put.descriptor(ctx)));
                        }
                    } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx)
                        && clinit_class.is_none_or(|class| {
                            metadata
                                .resolve_field(
                                    &put.owner(ctx),
                                    &put.name(ctx),
                                    &put.descriptor(ctx),
                                )
                                .is_none_or(|f| f.declarer.name != class)
                        })
                    {
                        unstable_static_names.insert((put.name(ctx), put.descriptor(ctx)));
                    }
                }
            }
        }
        Self {
            unstable_names,
            unstable_static_names,
            java_threads,
        }
    }
}

/// The name and descriptor of every instance field the runtime may write: each field declared by a
/// built-in class, or by a class with a runtime-implemented method, or by a superclass of either.
fn runtime_written_fields(metadata: &ProgramMetadata) -> FxHashSet<(String, String)> {
    let mut fields = FxHashSet::default();
    for class in &metadata.classes {
        if class.origin == ClassOrigin::User && !class.methods.iter().any(|m| m.is_runtime) {
            continue;
        }
        let mut layout_class = Some(class);
        while let Some(c) = layout_class {
            for field in &c.instance_fields {
                fields.insert((field.name.clone(), field.descriptor.clone()));
            }
            layout_class = c.super_name.as_deref().and_then(|s| metadata.get(s));
        }
    }
    fields
}

/// Per-function stability of each name id, filled in as names are interned.
struct Stability<'a> {
    fields: &'a StableFields,
    /// Names this function stores to itself, which are never stable inside it.
    own_stores: FxHashSet<(String, String)>,
    is_static: FxHashMap<NameId, bool>,
    is_instance: FxHashMap<NameId, bool>,
}

impl Stability<'_> {
    fn stable(&mut self, names: &Names, class: Class) -> bool {
        match class {
            Class::Field(id) => match self.fields.java_threads {
                JavaThreads::One => *self.is_instance.entry(id).or_insert_with(|| {
                    let key = &names.name_keys[id.0 as usize];
                    !self.fields.unstable_names.contains(key) && !self.own_stores.contains(key)
                }),
                JavaThreads::Cooperative => false,
            },
            Class::Static(id) => *self.is_static.entry(id).or_insert_with(|| {
                let key = &names.name_keys[id.0 as usize];
                !self.fields.unstable_static_names.contains(key) && !self.own_stores.contains(key)
            }),
            Class::Elem(_) | Class::Local(_) => false,
        }
    }
}

/// The facts that hold at one program point.
#[derive(Clone, Default)]
struct State {
    facts: FxHashMap<Key, Value>,
    /// Values a completed operation dereferenced, or that cannot be null.
    nonnull: FxHashSet<Value>,
    /// Locations that were known and then written, with the writing operation. Filled only when
    /// the decision log is on.
    killed: FxHashMap<Key, Ptr<Operation>>,
}

impl State {
    fn meet(states: &[&State]) -> State {
        let (first, rest) = states.split_first().expect("a join has predecessors");
        let mut out = (*first).clone();
        for s in rest {
            out.facts.retain(|k, v| s.facts.get(k) == Some(v));
            out.nonnull.retain(|v| s.nonnull.contains(v));
            for (k, at) in &s.killed {
                out.killed.entry(*k).or_insert(*at);
            }
        }
        let facts = &out.facts;
        out.killed.retain(|k, _| !facts.contains_key(k));
        out
    }
}

/// What one loop writes: the first writing operation of each class, and its first call.
#[derive(Default)]
struct LoopWrites {
    classes: FxHashMap<Class, Ptr<Operation>>,
    call: Option<Ptr<Operation>>,
}

/// Counts of what the pass changed.
#[derive(Debug, Default, Clone, Copy)]
pub struct LoadElimStats {
    pub loads_eliminated: usize,
    pub loads_hoisted: usize,
    pub casts_eliminated: usize,
}

fn functions(ctx: &Context, module: ModuleOp) -> Vec<FuncOp> {
    module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect()
}

/// What load elimination is told about the program and the build.
#[derive(Debug, Clone, Copy)]
pub struct LoadElimConfig<'a> {
    pub java_threads: JavaThreads,
    /// Each load removed or moved is read again where it stood, and compared.
    pub checks_trap: bool,
    /// The program can make callbacks, so a call to C can run any Java code.
    pub c_calls_run_java: bool,
    /// A planted wrong fact: a poll counts as an op that runs nothing.
    pub poll_effect_free: bool,
    /// A planted wrong fact: in these functions a loop writes nothing in the heap.
    pub loop_writes_ignored: &'a [&'a str],
}

pub fn run_load_elim(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    plan: &ClassInitPlan,
    config: LoadElimConfig<'_>,
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> LoadElimStats {
    log.begin_load();
    let stable = StableFields::of(ctx, module, metadata, config.java_threads);
    let classes = class_init::function_classes(metadata);
    let init = InitFacts {
        metadata,
        plan,
        classes: &classes,
    };
    let mut stats = LoadElimStats::default();
    for func in functions(ctx, module) {
        let mut pass = FuncPass::new(ctx, func, metadata, &stable, &init);
        pass.poll_effect_free = config.poll_effect_free;
        pass.checks_trap = config.checks_trap;
        pass.c_calls_run_java = config.c_calls_run_java;
        let symbol = func.get_symbol_name(ctx).to_string();
        pass.loop_writes_ignored = config.loop_writes_ignored.contains(&symbol.as_str());
        for (load, check) in pass.run(ctx, log, &mut stats) {
            provenance.replace(load, check);
        }
    }
    stats
}

/// What decides where a class is ready: a guard for it would return normally.
struct InitFacts<'a> {
    metadata: &'a ProgramMetadata,
    plan: &'a ClassInitPlan,
    classes: &'a class_init::FunctionOwners<'a>,
}

struct FuncPass<'a> {
    func: FuncOp,
    /// A planted wrong fact: a poll counts as an op that runs nothing.
    poll_effect_free: bool,
    checks_trap: bool,
    c_calls_run_java: bool,
    /// Whether the function holds a call to C.
    calls_c: bool,
    /// A planted wrong fact: a loop writes nothing in the heap.
    loop_writes_ignored: bool,
    /// Each load check added, after the load it stands for, which may be erased by now.
    checks: Vec<(Ptr<Operation>, Ptr<Operation>)>,
    init: &'a InitFacts<'a>,
    /// The lazy classes ready at the end of each block, computed at the first hoisting candidate
    /// that needs them.
    ready: Option<FxHashMap<Ptr<BasicBlock>, FxHashSet<String>>>,
    dom: Rc<DomTree>,
    names: Names,
    stability: Stability<'a>,
    this: Option<Value>,
    out: FxHashMap<Ptr<BasicBlock>, State>,
    /// The facts on the handler edge of a block that ends in `check_exception`.
    unwind_out: FxHashMap<Ptr<BasicBlock>, State>,
}

impl<'a> FuncPass<'a> {
    fn new(
        ctx: &Context,
        func: FuncOp,
        metadata: &ProgramMetadata,
        fields: &'a StableFields,
        init: &'a InitFacts<'a>,
    ) -> Self {
        let sym = func.get_symbol_name(ctx).to_string();
        let dom = DomTree::build(ctx, func);
        let this = metadata
            .nullness
            .instance_methods
            .contains(&sym)
            .then(|| dom.entry.deref(ctx).arguments().next())
            .flatten();
        let mut own_stores = FxHashSet::default();
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                    own_stores.insert((put.name(ctx), put.descriptor(ctx)));
                } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
                    own_stores.insert((put.name(ctx), put.descriptor(ctx)));
                }
            }
        }
        Self {
            func,
            poll_effect_free: false,
            checks_trap: false,
            c_calls_run_java: true,
            calls_c: func_has_op(ctx, func, |op| Operation::is_op::<JavaCCallOp>(op, ctx)),
            loop_writes_ignored: false,
            checks: Vec::new(),
            init,
            ready: None,
            dom,
            names: Names::default(),
            stability: Stability {
                fields,
                own_stores,
                is_static: FxHashMap::default(),
                is_instance: FxHashMap::default(),
            },
            this,
            out: FxHashMap::default(),
            unwind_out: FxHashMap::default(),
        }
    }

    /// Returns the load checks added, each after the load it stands for.
    fn run(
        mut self,
        ctx: &mut Context,
        log: &mut DecisionLog,
        stats: &mut LoadElimStats,
    ) -> Vec<(Ptr<Operation>, Ptr<Operation>)> {
        let rpo = self.dom.rpo.clone();
        for bb in rpo {
            let mut state = self.entry_state(ctx, bb, log, stats);
            self.process_block(ctx, bb, &mut state, log, stats);
            self.out.insert(bb, state);
        }
        self.checks
    }

    /// When proof checks trap, reads what `load` reads again just before it, and compares that
    /// with `used`. An array's length and a local slot are no memory another could write.
    fn check_load(&mut self, ctx: &mut Context, load: Ptr<Operation>, used: Value) {
        if !self.checks_trap {
            return;
        }
        let location = if let Some(get) = Operation::get_op::<JavaGetFieldOp>(load, ctx) {
            CheckedLocation::Field {
                owner: get.owner(ctx),
                name: get.name(ctx),
                descriptor: get.descriptor(ctx),
            }
        } else if let Some(get) = Operation::get_op::<JavaGetStaticOp>(load, ctx) {
            CheckedLocation::Static {
                owner: get.owner(ctx),
                name: get.name(ctx),
                descriptor: get.descriptor(ctx),
            }
        } else if let Some(get) = Operation::get_op::<JavaArrayGetOp>(load, ctx) {
            CheckedLocation::Element(get.elem_kind(ctx))
        } else {
            return;
        };
        let operands = std::iter::once(used)
            .chain(load.deref(ctx).operands())
            .collect();
        let check = JavaLoadCheckOp::new(ctx, location, operands).get_operation();
        check.insert_before(ctx, load);
        self.checks.push((load, check));
    }

    /// The facts on the edge from `pred` to `bb`.
    fn edge_state(&self, ctx: &Context, pred: Ptr<BasicBlock>, bb: Ptr<BasicBlock>) -> State {
        let term = pred
            .deref(ctx)
            .get_terminator(ctx)
            .expect("a predecessor ends in a terminator");
        let succs: Vec<Ptr<BasicBlock>> = term.deref(ctx).successors().collect();
        let unwind = Operation::is_op::<JavaCheckExceptionOp>(term, ctx);
        let states: Vec<&State> = succs
            .iter()
            .enumerate()
            .filter(|&(_, &s)| s == bb)
            .map(|(i, _)| {
                if unwind && i == 1 {
                    &self.unwind_out[&pred]
                } else {
                    &self.out[&pred]
                }
            })
            .collect();
        State::meet(&states)
    }

    fn entry_state(
        &mut self,
        ctx: &mut Context,
        bb: Ptr<BasicBlock>,
        log: &DecisionLog,
        stats: &mut LoadElimStats,
    ) -> State {
        if bb == self.dom.entry {
            let mut s = State::default();
            s.nonnull.extend(self.this);
            return s;
        }
        let preds: Vec<Ptr<BasicBlock>> = self.dom.preds(bb).to_vec();
        let (back, forward): (Vec<_>, Vec<_>) =
            preds.iter().partition(|&&p| self.dom.dominates(bb, p));
        if forward.iter().any(|p| !self.out.contains_key(p)) {
            // A retreating edge into a block that does not dominate its source: the CFG is
            // irreducible here, so assume nothing.
            return State::default();
        }
        let mut seen = FxHashSet::default();
        let edge_states: Vec<State> = forward
            .iter()
            .filter(|p| seen.insert(**p))
            .map(|&p| self.edge_state(ctx, p, bb))
            .collect();
        let mut state = State::meet(&edge_states.iter().collect::<Vec<_>>());
        if !back.is_empty() {
            let body = self.loop_body(bb, &back);
            let mut writes = self.loop_writes(ctx, &body);
            if self.loop_writes_ignored {
                // The heap's only: a loop that never moved its counter would not end.
                writes
                    .classes
                    .retain(|class, _| matches!(class, Class::Local(_)));
                writes.call = None;
            }
            self.kill_loop_writes(&mut state, &writes, log);
            if let Some(&pre) = forward.first()
                && forward.len() == 1
            {
                self.hoist(ctx, pre, &body, &writes, &mut state, stats);
            }
        }
        state
    }

    /// The natural loop of header `header` with latches `back`.
    fn loop_body(&self, header: Ptr<BasicBlock>, back: &[Ptr<BasicBlock>]) -> Vec<Ptr<BasicBlock>> {
        let mut body: FxHashSet<Ptr<BasicBlock>> = FxHashSet::from_iter([header]);
        let mut order = vec![header];
        let mut work: Vec<Ptr<BasicBlock>> = back.to_vec();
        while let Some(b) = work.pop() {
            if body.insert(b) {
                order.push(b);
                work.extend(self.dom.preds(b).iter().copied());
            }
        }
        order.sort_by_key(|b| self.dom.rpo.iter().position(|x| x == b));
        order
    }

    fn loop_writes(&mut self, ctx: &Context, body: &[Ptr<BasicBlock>]) -> LoopWrites {
        let mut writes = LoopWrites::default();
        for &b in body {
            for op in b.deref(ctx).iter(ctx) {
                match self.effect(ctx, op) {
                    Effect::None => {}
                    Effect::Writes(class) => {
                        writes.classes.entry(class).or_insert(op);
                    }
                    Effect::Call => {
                        writes.call.get_or_insert(op);
                    }
                }
            }
        }
        writes
    }

    fn kill_loop_writes(&mut self, state: &mut State, writes: &LoopWrites, log: &DecisionLog) {
        let keys: Vec<Key> = state.facts.keys().copied().collect();
        for key in keys {
            let class = self.class_of(key);
            let killer = class.and_then(|c| {
                writes.classes.get(&c).copied().or_else(|| {
                    writes.call.filter(|_| {
                        !matches!(c, Class::Local(_)) && !self.stability.stable(&self.names, c)
                    })
                })
            });
            if let Some(at) = killer {
                state.facts.remove(&key);
                if log.is_on() {
                    state.killed.insert(key, at);
                }
            }
        }
    }

    /// Moves loads in the loop `body` that read the same location on every iteration to the end of
    /// its preheader `pre`, when they cannot throw there.
    fn hoist(
        &mut self,
        ctx: &mut Context,
        pre: Ptr<BasicBlock>,
        body: &[Ptr<BasicBlock>],
        writes: &LoopWrites,
        state: &mut State,
        stats: &mut LoadElimStats,
    ) {
        let term = pre
            .deref(ctx)
            .get_terminator(ctx)
            .expect("a preheader ends in a terminator");
        if !Operation::is_op::<JavaBrOp>(term, ctx) {
            return;
        }
        let in_body: FxHashSet<Ptr<BasicBlock>> = body.iter().copied().collect();
        let pre_nonnull = self.out[&pre].nonnull.clone();
        for &b in body {
            let ops: Vec<Ptr<Operation>> = b.deref(ctx).iter(ctx).collect();
            for (i, &op) in ops.iter().enumerate() {
                let protected = ops
                    .get(i + 1)
                    .is_some_and(|&n| Operation::is_op::<JavaCheckExceptionOp>(n, ctx));
                if protected {
                    continue;
                }
                let Some((key, needs_nonnull)) = self.load_key(ctx, op) else {
                    continue;
                };
                // A cast can throw.
                if matches!(key, Key::Elem { .. } | Key::Cast { .. })
                    || state.facts.contains_key(&key)
                {
                    continue;
                }
                let operands_outside =
                    op.deref(ctx).operands().all(|v| match v.defining_entity() {
                        DefiningEntity::Op(d) => d
                            .deref(ctx)
                            .get_parent_block()
                            .is_none_or(|db| !in_body.contains(&db)),
                        DefiningEntity::Block(db) => !in_body.contains(&db),
                    });
                if !operands_outside {
                    continue;
                }
                if let Some(obj) = needs_nonnull
                    && !pre_nonnull.contains(&obj)
                {
                    continue;
                }
                let written = self.class_of(key).is_some_and(|c| {
                    writes.classes.contains_key(&c)
                        || (writes.call.is_some()
                            && !matches!(c, Class::Local(_))
                            && !self.stability.stable(&self.names, c))
                });
                if written || !self.ready_at_end_of(ctx, pre, op) {
                    continue;
                }
                let result = op.deref(ctx).get_result(0);
                self.check_load(ctx, op, result);
                op.unlink(ctx);
                op.insert_before(ctx, term);
                state.facts.insert(key, result);
                state.killed.remove(&key);
                stats.loads_hoisted += 1;
            }
        }
    }

    /// Whether the class whose initialization the load `op` needs is ready at the end of `pre`.
    /// Only static field loads need one.
    fn ready_at_end_of(&mut self, ctx: &Context, pre: Ptr<BasicBlock>, op: Ptr<Operation>) -> bool {
        let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) else {
            return true;
        };
        let init = self.init;
        let class = init
            .metadata
            .resolve_field(&get.owner(ctx), &get.name(ctx), &get.descriptor(ctx))
            .expect("a static load with a key resolves")
            .declarer
            .name
            .clone();
        if !init.plan.is_lazy(&class) {
            return true;
        }
        let func = self.func;
        let ready = self.ready.get_or_insert_with(|| {
            class_init::ready_at_block_ends(ctx, func, init.metadata, init.plan, init.classes)
        });
        ready.get(&pre).is_some_and(|s| s.contains(&class))
    }

    fn class_of(&self, key: Key) -> Option<Class> {
        match key {
            Key::Field { field, .. } => Some(Class::Field(self.names.name_of(field))),
            Key::Static { field } => Some(Class::Static(self.names.name_of(field))),
            Key::Elem { class, .. } => Some(Class::Elem(class)),
            Key::Length { .. } | Key::Cast { .. } => None,
            Key::Local { slot, .. } => Some(Class::Local(slot)),
        }
    }

    /// The location `op` loads, and the object it dereferences, if it is a load.
    ///
    /// A field access that does not resolve as lowering resolves it has no key. It stays where
    /// it is, so lowering reports it as it does without the optimizer.
    fn load_key(&mut self, ctx: &Context, op: Ptr<Operation>) -> Option<(Key, Option<Value>)> {
        let metadata = self.init.metadata;
        if let Some(get) = Operation::get_op::<JavaGetFieldOp>(op, ctx) {
            let obj = self.object(ctx, op.deref(ctx).get_operand(0));
            let field =
                self.names
                    .field(metadata, get.owner(ctx), get.name(ctx), get.descriptor(ctx));
            self.names
                .resolves_as(field, false)
                .then_some((Key::Field { obj, field }, Some(obj)))
        } else if let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) {
            let field =
                self.names
                    .field(metadata, get.owner(ctx), get.name(ctx), get.descriptor(ctx));
            self.names
                .resolves_as(field, true)
                .then_some((Key::Static { field }, None))
        } else if let Some(get) = Operation::get_op::<JavaArrayGetOp>(op, ctx) {
            let arr = unwrap_upcast(ctx, op.deref(ctx).get_operand(0));
            let idx = op.deref(ctx).get_operand(1);
            let class = ArrayClass::of(get.elem_kind(ctx));
            Some((Key::Elem { arr, idx, class }, Some(arr)))
        } else if Operation::is_op::<JavaArrayLengthOp>(op, ctx) {
            let arr = unwrap_upcast(ctx, op.deref(ctx).get_operand(0));
            Some((Key::Length { arr }, Some(arr)))
        } else if Operation::is_op::<JavaCheckCastOp>(op, ctx) {
            let obj = self.object(ctx, op.deref(ctx).get_operand(0));
            let ty = op.deref(ctx).get_result(0).get_type(ctx);
            self.calls_c.then_some((Key::Cast { obj, ty }, None))
        } else if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op, ctx) {
            let ty = op.deref(ctx).get_result(0).get_type(ctx);
            Some((
                Key::Local {
                    slot: load.slot(ctx),
                    ty,
                },
                None,
            ))
        } else {
            None
        }
    }

    fn effect(&mut self, ctx: &Context, op: Ptr<Operation>) -> Effect {
        if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
            Effect::Writes(Class::Field(
                self.names.name(put.name(ctx), put.descriptor(ctx)),
            ))
        } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
            Effect::Writes(Class::Static(
                self.names.name(put.name(ctx), put.descriptor(ctx)),
            ))
        } else if let Some(set) = Operation::get_op::<JavaArraySetOp>(op, ctx) {
            Effect::Writes(Class::Elem(ArrayClass::of(set.elem_kind(ctx))))
        } else if Operation::is_op::<JavaViewStoreOp>(op, ctx) {
            // Its elements are the bytes, whatever the type of what it stores.
            Effect::Writes(Class::Elem(ArrayClass::of(ElemKind::Byte)))
        } else if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
            Effect::Writes(Class::Local(store.slot(ctx)))
        } else if is_effect_free(ctx, op, self.stability.fields.java_threads)
            || (self.poll_effect_free && Operation::is_op::<JavaPollSignalOp>(op, ctx))
            || (!self.c_calls_run_java && Operation::is_op::<JavaCCallOp>(op, ctx))
        {
            Effect::None
        } else {
            Effect::Call
        }
    }

    fn kill(&mut self, state: &mut State, effect: &Effect, at: Ptr<Operation>, log: &DecisionLog) {
        let keys: Vec<Key> = match effect {
            Effect::None => return,
            Effect::Writes(class) => state
                .facts
                .keys()
                .copied()
                .filter(|&k| self.class_of(k) == Some(*class))
                .collect(),
            Effect::Call => state
                .facts
                .keys()
                .copied()
                .filter(|&k| {
                    self.class_of(k).is_some_and(|c| {
                        !matches!(c, Class::Local(_)) && !self.stability.stable(&self.names, c)
                    })
                })
                .collect(),
        };
        for key in keys {
            state.facts.remove(&key);
            if log.is_on() {
                state.killed.insert(key, at);
            }
        }
    }

    fn process_block(
        &mut self,
        ctx: &mut Context,
        bb: Ptr<BasicBlock>,
        state: &mut State,
        log: &mut DecisionLog,
        stats: &mut LoadElimStats,
    ) {
        let ops: Vec<Ptr<Operation>> = bb.deref(ctx).iter(ctx).collect();
        for (i, &op) in ops.iter().enumerate() {
            let protected = ops
                .get(i + 1)
                .is_some_and(|&n| Operation::is_op::<JavaCheckExceptionOp>(n, ctx));
            let effect = self.effect(ctx, op);
            self.kill(state, &effect, op, log);
            if protected {
                self.unwind_out.insert(bb, state.clone());
            }

            if let Some((key, deref)) = self.load_key(ctx, op) {
                let result = op.deref(ctx).get_result(0);
                match state.facts.get(&key) {
                    Some(&known) if !protected && known.get_type(ctx) == result.get_type(ctx) => {
                        self.check_load(ctx, op, known);
                        result.replace_all_uses_with(ctx, &known);
                        Operation::erase(op, ctx);
                        if matches!(key, Key::Cast { .. }) {
                            stats.casts_eliminated += 1;
                        } else {
                            stats.loads_eliminated += 1;
                        }
                        continue;
                    }
                    _ => {
                        // Local slots become registers, so only heap loads are worth a finding.
                        if !matches!(key, Key::Local { .. })
                            && let Some(&at) = state.killed.get(&key)
                        {
                            log.load(op, || self.load_record(ctx, at));
                        }
                        state.facts.insert(key, result);
                        state.killed.remove(&key);
                    }
                }
                state.nonnull.extend(deref);
                continue;
            }

            if let Some(put) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                let obj = self.object(ctx, op.deref(ctx).get_operand(0));
                let value = op.deref(ctx).get_operand(1);
                let descriptor = put.descriptor(ctx);
                if forwardable(&descriptor) {
                    let field = self.names.field(
                        self.init.metadata,
                        put.owner(ctx),
                        put.name(ctx),
                        descriptor,
                    );
                    let key = Key::Field { obj, field };
                    state.facts.insert(key, value);
                    state.killed.remove(&key);
                }
                state.nonnull.insert(obj);
            } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
                let value = op.deref(ctx).get_operand(0);
                let descriptor = put.descriptor(ctx);
                if forwardable(&descriptor) {
                    let field = self.names.field(
                        self.init.metadata,
                        put.owner(ctx),
                        put.name(ctx),
                        descriptor,
                    );
                    let key = Key::Static { field };
                    state.facts.insert(key, value);
                    state.killed.remove(&key);
                }
            } else if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                let value = op.deref(ctx).get_operand(0);
                let key = Key::Local {
                    slot: store.slot(ctx),
                    ty: value.get_type(ctx),
                };
                state.facts.insert(key, value);
                state.killed.remove(&key);
            } else if Operation::is_op::<JavaArraySetOp>(op, ctx) {
                state
                    .nonnull
                    .insert(unwrap_upcast(ctx, op.deref(ctx).get_operand(0)));
            } else if Operation::is_op::<JavaNewOp>(op, ctx)
                || Operation::is_op::<JavaNewArrayOp>(op, ctx)
            {
                state.nonnull.insert(op.deref(ctx).get_result(0));
            }
        }
    }

    /// The value that names the object `value` is. In a function that calls C, that looks through
    /// the arguments of blocks with one predecessor, which inlining leaves between a handle's
    /// checks and their loads.
    fn object(&self, ctx: &Context, value: Value) -> Value {
        let mut value = unwrap_upcast(ctx, value);
        while self.calls_c
            && let DefiningEntity::Block(bb) = value.defining_entity()
            && let &[pred] = self.dom.preds(bb)
            && let Some(term) = pred.deref(ctx).get_terminator(ctx)
            && Operation::is_op::<JavaBrOp>(term, ctx)
        {
            let index = bb
                .deref(ctx)
                .arguments()
                .position(|arg| arg == value)
                .expect("a block argument is one of its block's");
            value = unwrap_upcast(ctx, term.deref(ctx).get_operand(index));
        }
        value
    }

    fn load_record(&self, ctx: &Context, at: Ptr<Operation>) -> LoadRecord {
        let killer = if let Some(put) = Operation::get_op::<JavaPutFieldOp>(at, ctx) {
            LoadKiller::FieldStore {
                owner: put.owner(ctx),
                name: put.name(ctx),
            }
        } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(at, ctx) {
            LoadKiller::StaticStore {
                owner: put.owner(ctx),
                name: put.name(ctx),
            }
        } else if Operation::is_op::<JavaArraySetOp>(at, ctx) {
            LoadKiller::ArrayStore
        } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(at, ctx) {
            LoadKiller::ClassInit {
                class: guard.class_name(ctx),
            }
        } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(at, ctx) {
            LoadKiller::ClassInit {
                class: label.class_name(ctx),
            }
        } else if let Some((owner, name, descriptor)) = crate::perf::callee(ctx, at) {
            let shown = shown(&owner, &name, &descriptor);
            LoadKiller::Call {
                owner: shown.owner.to_owned(),
                name: shown.name.to_owned(),
            }
        } else {
            LoadKiller::Other {
                op: Operation::get_opid(at, ctx).to_string(),
            }
        };
        LoadRecord { killer, at }
    }
}

/// Whether a store of a field with this descriptor keeps the stored value exactly, so a later
/// load can be replaced by it. `boolean`, `byte`, `char` and `short` fields narrow an `int`.
fn forwardable(descriptor: &str) -> bool {
    matches!(
        descriptor.as_bytes()[0],
        b'I' | b'J' | b'F' | b'D' | b'L' | b'['
    )
}

/// Operations that write no field, static field, array element or local slot, and run no code.
///
/// Some of them can throw: integer `/` and `%`, array access, casts. The throwing path only
/// builds a new exception object and leaves through the exception edge, so no fact on the path
/// that continues changes.
fn is_effect_free(ctx: &Context, op: Ptr<Operation>, java_threads: JavaThreads) -> bool {
    // `new` and `get_static` run no class initializer; a separate `init_class` guard does.
    match CLASS_INIT {
        ClassInit::FirstUse => {}
    }
    match java_threads {
        // Entering a monitor shows no other thread's writes.
        JavaThreads::One => {}
        // Entering a contended monitor switches to another task, which can write anything.
        // Exiting never switches: a hand-off makes the entrant ready and keeps running.
        JavaThreads::Cooperative => {
            if Operation::is_op::<JavaMonitorEnterOp>(op, ctx) {
                return false;
            }
        }
    }
    is_effect_free_op(ctx, op)
}

/// Defines `is_effect_free_op` over the listed ops, with their names for the test that checks
/// every `java` op is classified.
macro_rules! effect_free_ops {
    ($($op:ident),* $(,)?) => {
        fn is_effect_free_op(ctx: &Context, op: Ptr<Operation>) -> bool {
            $(Operation::is_op::<$op>(op, ctx))||*
        }

        #[cfg(test)]
        const EFFECT_FREE_OPS: &[&str] = &[$(stringify!($op)),*];
    };
}

effect_free_ops!(
    JavaDispatchCheckOp,
    JavaCheckReceiverOp,
    JavaNonnullReturnCheckOp,
    JavaNonnullFoldCheckOp,
    JavaCastProofCheckOp,
    JavaInstanceOfFoldCheckOp,
    JavaInitClassCheckOp,
    JavaLoadCheckOp,
    JavaGetFieldOp,
    JavaGetStaticOp,
    JavaArrayGetOp,
    JavaArrayLengthOp,
    JavaViewLoadOp,
    JavaLocalLoadOp,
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
    // A native location is never one this pass tracks, and a native store writes no tracked one.
    JavaNativeLoadOp,
    JavaNativeStoreOp,
    JavaICmpOp,
    JavaRefCmpOp,
    JavaUpcastOp,
    JavaCheckCastOp,
    JavaInstanceOfOp,
    JavaNewOp,
    JavaNewArrayOp,
    JavaMultiNewArrayOp,
    JavaNullCheckOp,
    JavaMonitorEnterOp,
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
    JavaParamFactCheckOp,
    JavaFieldFactCheckOp,
    JavaFieldValueFactCheckOp,
    // A program entry runs nothing. The poll placed before it counts as a call.
    JavaProgramEntryOp,
);

#[cfg(test)]
/// The struct name of every op `java_dialect.rs` defines with `#[pliron_op]`.
pub(crate) fn dialect_ops() -> std::collections::BTreeSet<&'static str> {
    let source = include_str!("../../../brolga-frontend/src/java_dialect.rs");
    let mut ops = std::collections::BTreeSet::new();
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

#[cfg(test)]
mod tests {
    use std::collections::BTreeSet;

    use super::{EFFECT_FREE_OPS, dialect_ops};

    /// Ops that `FuncPass::effect` classifies as writes.
    const WRITE_OPS: &[&str] = &[
        "JavaPutFieldOp",
        "JavaPutStaticOp",
        "JavaArraySetOp",
        "JavaViewStoreOp",
        "JavaLocalStoreOp",
    ];

    /// Ops that count as calls, which write every field and array element that is not stable.
    /// Another task may run at a poll.
    const CALL_OPS: &[&str] = &[
        "JavaPollSignalOp",
        "JavaInitClassOp",
        "JavaEnumLabelOp",
        "JavaInvokeStaticOp",
        "JavaInvokeSpecialOp",
        "JavaInvokeVirtualOp",
        "JavaInvokeInterfaceOp",
        "JavaCCallOp",
    ];

    /// Ops that appear only at module level, never in a function body.
    const MODULE_OPS: &[&str] = &["JavaClassDeclOp", "JavaStaticFieldOp"];

    #[test]
    fn every_java_op_is_classified_once() {
        let dialect = dialect_ops();
        assert!(dialect.len() > 40, "found only {} java ops", dialect.len());
        let mut classified: BTreeSet<&str> = BTreeSet::new();
        for op in [EFFECT_FREE_OPS, WRITE_OPS, CALL_OPS, MODULE_OPS].concat() {
            assert!(classified.insert(op), "{op} is classified twice");
        }
        let missing: Vec<_> = dialect.difference(&classified).collect();
        assert!(
            missing.is_empty(),
            "load elimination does not classify {missing:?} as effect-free, a write or a call"
        );
        let unknown: Vec<_> = classified.difference(&dialect).collect();
        assert!(unknown.is_empty(), "{unknown:?} are not java ops");
    }
}
