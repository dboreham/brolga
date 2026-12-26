//! Class initialization at first use (JLS 12.4).
//!
//! The lifter puts a `java.init_class` guard before every `new`, static field access and static
//! call whose class needs initialization. After reachability, this module:
//! - classifies every initialized class as *pure*, run before `main` with no guard, or *lazy*,
//!   initialized at first use through a `ClassInitRecord`;
//! - erases the guards whose class is pure, or whose guard is known to return normally on every
//!   path to it, and after inlining and loop peeling runs the same walk over the optimized code,
//!   whose copied bodies bring guards along ([`elide_inlined_guards`]);
//! - checks, in the same walk, that every trigger is covered by a guard, so a synthesized trigger
//!   that lacks one panics instead of reading an uninitialized class;
//! - turns each `java.enum_label` on an enum that is not lazy into a plain `java.get_static`.
//!
//! **Enum labels.** A pattern switch label on an enum constant is a `java.enum_label`, which
//! reads the constant without a guard. The JVM matches such a label through the enum's constant
//! table and does not initialize the enum when the table exists, so a guard would throw where the
//! JVM matches. The op checks the table itself and reads the field only once the table exists, so
//! it never reads a constant before it is stored. It is no trigger and gives no fact, since it
//! can return normally while the enum is still initializing or after it failed.
//!
//! A fact about a lazy enum does not make its label a plain read: a guard also returns normally
//! while this thread is still running the enum's initializer, when the JVM may find no table and
//! match nothing. The lowered op reads the field directly once the enum's record says done. An
//! enum that is not lazy is pure, initialized before `main`, and has a table with the same
//! objects as its fields, so its label becomes a plain read here.
//!
//! **Pure classes.** A class is pure when every class its initialization initializes first is
//! pure or runs no code, and its `<clinit>`, with the static methods of its own class that it
//! calls, has an acyclic CFG, no recursion, and only these operations: constants, locals and
//! branches; arithmetic other than division and remainder; static fields of its own class; reads
//! of a singleton field (`opt::singleton_fields`), whose class must then be pure; `new`
//! of a pure class or one that runs no code, with a pure constructor; `new_array` with a constant
//! non-negative length; stores at constant in-range indexes into such an array, of a value whose
//! static type is the element type or a subtype; and return. A pure constructor passes its
//! parameters and constants to a pure superclass constructor and stores them into `this`. The
//! initializer's work, its operations with each callee counted once per call site plus the
//! elements of the arrays it allocates, stays within [`MAX_PURE_WORK`].
//!
//! Such an initializer writes only its own class's statics, with values that do not depend on
//! when it runs. The only thing it reads that another class writes is a singleton field, which
//! holds the same object from the end of its pure class's initializer on, and the startup order
//! runs that initializer first. It terminates and cannot throw: it runs
//! before the heap and stack limits are armed ([`AllocationFailure::Throws`]), and its
//! allocation and call depth are bounded by [`MAX_PURE_WORK`] and its acyclic calls. Running it
//! before `main` is therefore indistinguishable from running it at first use, except that its
//! objects occupy the heap from the start. Whether a later allocation fails depends on how much
//! heap is in use, which the implementation decides (object sizes and collection timing already
//! differ from HotSpot), so a program cannot tell. A cycle among pure classes is harmless for
//! the same reason, so purity is the greatest fixed point.
//!
//! **Startup.** The C-ABI `main` runs the `<clinit>` of every pure class, then `System`'s guard,
//! then the guards of the classes the runtime allocates without a `new` (`String` and the
//! built-in exceptions), then the entry class's guard (JLS 12.1.3). These classes are library code
//! that runs no user code, and the JVM initializes them before the main class too.
//!
//! **What a fact means.** A fact about `C` says that a guard for `C` would return normally here.
//! "`C` has started" is not enough: a class that has started can still fail, after which a guard
//! throws `NoClassDefFoundError` (JLS 12.4.2 step 5). Each source of facts gives exactly these:
//! - A guard for exactly `C` that returned normally, on its normal edge, in this activation. The
//!   runtime marks `C` in progress and then done or erroneous inside one `jrt_init_class` call
//!   for `C`, and done is final. So the guard returned because `C` is done, or because that call
//!   is still running below this activation. On one thread, or on one task while other tasks wait
//!   for `C` (see `plan`), it cannot mark `C` erroneous until this activation has returned or
//!   unwound. The fact covers `C` only: a subclass can complete
//!   inside its superclass's initializer, which then fails. The handler of the guard's
//!   `check_exception` sees the facts from before the guard.
//! - `C`'s own `<clinit>`, for `C`. Only `jrt_init_class` for `C` calls it, after marking `C` in
//!   progress, and marks `C` done or erroneous only after it returns.
//! - `System`, everywhere: it is the first startup guard. Before it only pure initializers run,
//!   and `Purity::body` admits no call into another class except a pure constructor, which
//!   `Purity::constructor` limits to field stores and superclass constructors, and no guard
//!   except for a pure class, whose guards are erased. So no remaining guard runs before
//!   `System` has started. If its initializer fails, the C-ABI `main` prints the error and exits
//!   with status 1, which the JVM matches by failing to start.
//!
//! Entering a method of `C`, holding an instance of `C`, or a guard on a subclass gives no fact:
//! an initializer can publish an instance, or complete a subclass, and then fail.
//!
//! The facts at the start of a block are those that hold at the end of every block before it.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ClassOrigin, LiftedProgram, ProgramMetadata, is_empty_slot_symbol,
    java_dialect::{
        JavaArraySetOp, JavaBinOp, JavaBinOpKind, JavaBrOp, JavaCheckExceptionOp, JavaCondBrOp,
        JavaConstClassOp, JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp,
        JavaConstNullOp, JavaConstPrimitiveClassOp, JavaConstStringOp, JavaEnumLabelOp,
        JavaGetStaticOp, JavaICmpOp, JavaInitClassCheckOp, JavaInitClassOp, JavaInstanceOfOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaNewArrayOp,
        JavaNewOp, JavaPutFieldOp, JavaPutStaticOp, JavaRefCmpOp, JavaRefType, JavaReturnOp,
        JavaSwitchOp, JavaUnaryOp, JavaUpcastOp,
    },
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
    r#type::Typed,
    value::Value,
};

use crate::{
    execution::{ALLOCATION_FAILURE, AllocationFailure, CLASS_INIT, ClassInit, JavaThreads},
    layout::RUNTIME_CLASSES,
    opt::{
        OpProvenance, ProofChecks,
        check_exception::{drop_covering_check, erase_unreachable_blocks},
        domtree::DomTree,
        func_has_op,
        singleton_fields::SingletonFields,
        type_check::verifier_trusts,
    },
    reach::Reachability,
};

const CLS_OBJECT: &str = "java/lang/Object";

/// The class whose static methods build the errors of a failed initialization.
pub const HELPER_CLASS: &str = "brolga/internal/ClassInitErrors";

/// The helpers' names and descriptors, in the field order of `brolga_rt`'s `ClassInitHelpers`.
pub const HELPERS: [(&str, &str); 3] = [
    ("thrown", "(Ljava/lang/Throwable;)Ljava/lang/Throwable;"),
    (
        "recorded",
        "(Ljava/lang/Throwable;)Ljava/lang/ExceptionInInitializerError;",
    ),
    (
        "noClassDef",
        "(Ljava/lang/String;Ljava/lang/ExceptionInInitializerError;)Ljava/lang/NoClassDefFoundError;",
    ),
];
const CLS_SYSTEM: &str = "java/lang/System";

/// How each initialized class is initialized.
#[derive(Debug, Clone, Default)]
pub struct ClassInitPlan {
    /// The `<clinit>` of every pure class, in the order the C-ABI `main` calls them.
    pub pure_clinits: Vec<String>,
    pure: FxHashSet<String>,
    /// Lazy classes the C-ABI `main` initializes through their guards, in order, before the
    /// entry class: `System` first, then the runtime's classes.
    pub startup: Vec<String>,
    /// Every lazy class, sorted. Each gets a `ClassInitRecord`.
    pub lazy: Vec<String>,
    lazy_set: FxHashSet<String>,
    /// Classes whose guard returns normally wherever a guard can run.
    always_ready: FxHashSet<String>,
    /// Guards the lifter emitted for lazy or pure classes, and how many of them remain after
    /// elision.
    pub guards_lifted: usize,
    pub guards_kept: usize,
    /// Enum switch labels the lifter emitted, and how many remain after elision, on lazy enums.
    /// The rest read the constant's field directly.
    pub labels_lifted: usize,
    pub labels_kept: usize,
    /// The program's singleton fields, which purity and the optimizer both use.
    pub singletons: SingletonFields,
}

impl ClassInitPlan {
    /// Treats `class` as initialized wherever a guard can run, as a wrong readiness fact would.
    pub fn assume_ready(&mut self, class: &str) {
        assert!(
            self.is_lazy(class),
            "`{class}` is not a lazy class, so assuming it ready tests nothing"
        );
        self.always_ready.insert(class.to_owned());
    }

    pub fn is_lazy(&self, class: &str) -> bool {
        self.lazy_set.contains(class)
    }

    pub fn is_pure(&self, class: &str) -> bool {
        self.pure.contains(class)
    }

    /// How many initialized classes are pure.
    pub fn pure_count(&self) -> usize {
        self.pure.len()
    }

    /// The initialized classes that are pure.
    pub fn pure_classes(&self) -> impl Iterator<Item = &String> {
        self.pure.iter()
    }
}

/// How a program's classes are initialized, for `--opt-stats`.
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct ClassInitStats {
    /// Classes whose initializer runs before `main` with no guard.
    pub pure_classes: usize,
    /// Classes initialized at first use, each through a record.
    pub lazy_classes: usize,
    /// Lazy classes the C-ABI `main` initializes before the entry class.
    pub startup_classes: usize,
    /// Guards the lifter emitted for classes that need initialization.
    pub guards_lifted: usize,
    /// Guards left after elision.
    pub guards_kept: usize,
    /// Guards in the optimized code, which inlining can copy.
    pub guards_final: usize,
    /// Enum switch labels the lifter emitted.
    pub labels_lifted: usize,
    /// Enum switch labels left after elision, on lazy enums.
    pub labels_kept: usize,
}

impl ClassInitStats {
    pub fn of(plan: &ClassInitPlan, ctx: &Context, module: ModuleOp) -> Self {
        let guards_final = functions_by_symbol(ctx, module)
            .into_values()
            .flat_map(|f| {
                f.get_region(ctx)
                    .deref(ctx)
                    .iter(ctx)
                    .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
                    .collect::<Vec<_>>()
            })
            .filter(|&op| Operation::is_op::<JavaInitClassOp>(op, ctx))
            .count();
        Self {
            pure_classes: plan.pure.len(),
            lazy_classes: plan.lazy.len(),
            startup_classes: plan.startup.len(),
            guards_lifted: plan.guards_lifted,
            guards_kept: plan.guards_kept,
            guards_final,
            labels_lifted: plan.labels_lifted,
            labels_kept: plan.labels_kept,
        }
    }
}

/// Classes whose objects the runtime creates without a `new`.
pub fn runtime_classes(metadata: &ProgramMetadata) -> Vec<String> {
    let mut classes: Vec<String> = RUNTIME_CLASSES
        .iter()
        .map(|(class, _)| (*class).to_owned())
        .collect();
    classes.extend(
        metadata
            .classes
            .iter()
            .filter(|c| c.origin != ClassOrigin::User)
            .map(|c| c.name.clone()),
    );
    let mut seen = FxHashSet::default();
    classes.retain(|c| {
        metadata.get(c).is_some_and(|info| !info.is_interface) && seen.insert(c.clone())
    });
    classes
}

/// The lazy classes the C-ABI `main` initializes before the entry class: `System` first, then
/// the runtime classes, which the runtime allocates without a `new` and so without a guard.
///
/// A runtime class whose initialization runs code must be pure, so it ran before `main`, or
/// lazy, so it gets a startup guard. Otherwise its initializer would never run.
fn startup_classes(
    runtime: Vec<String>,
    needs_init: impl Fn(&str) -> bool,
    pure: &FxHashSet<String>,
    lazy: &FxHashSet<String>,
) -> Vec<String> {
    for class in &runtime {
        assert!(
            !needs_init(class) || pure.contains(class) || lazy.contains(class),
            "runtime class {class} has an initializer that would never run"
        );
    }
    let mut startup: Vec<String> = Vec::new();
    if lazy.contains(CLS_SYSTEM) {
        startup.push(CLS_SYSTEM.to_owned());
    }
    startup.extend(
        runtime
            .into_iter()
            .filter(|c| lazy.contains(c) && c != CLS_SYSTEM),
    );
    startup
}

/// The classes whose guard returns normally wherever a guard can run: the first startup class,
/// which must be `System`. The module documentation gives the argument, and it rests on
/// `System`'s startup failure path.
fn always_ready(startup: &[String]) -> FxHashSet<String> {
    let Some(first) = startup.first() else {
        return FxHashSet::default();
    };
    assert_eq!(
        first, CLS_SYSTEM,
        "the first startup class is assumed ready everywhere, which holds only for System"
    );
    FxHashSet::from_iter([first.clone()])
}

/// The most work a pure initializer may do: its operations, with each helper and constructor it
/// calls counted once per call site, plus the elements of the arrays it allocates. The CFGs are
/// acyclic, so this bounds both what runs before `main` and the time the check takes. The cap
/// keeps an initializer the JVM might never run from adding more than a few microseconds of
/// startup, or more than a few tens of kilobytes of arrays.
const MAX_PURE_WORK: u64 = 1 << 12;

/// The classes among `candidates` whose initializers meet the purity rule.
fn pure_classes(
    ctx: &Context,
    funcs: &FxHashMap<String, FuncOp>,
    metadata: &ProgramMetadata,
    candidates: &[&String],
    singletons: &SingletonFields,
) -> FxHashSet<String> {
    let checker = Purity {
        ctx,
        metadata,
        funcs,
        singletons,
    };
    let mut deps: FxHashMap<&str, FxHashSet<String>> = FxHashMap::default();
    let mut pure: FxHashSet<String> = FxHashSet::default();
    for &class in candidates {
        if let Some(class_deps) = checker.local_deps(class) {
            deps.insert(class, class_deps);
            pure.insert(class.clone());
        }
    }
    // Greatest fixed point: drop a class whose dependency needs initialization and is not pure,
    // until nothing changes. Each pass drops at least one class or ends the loop.
    loop {
        let dropped: Vec<String> = pure
            .iter()
            .filter(|c| {
                deps[c.as_str()]
                    .iter()
                    .any(|d| metadata.needs_init(d) && !pure.contains(d))
            })
            .cloned()
            .collect();
        if dropped.is_empty() {
            break;
        }
        for class in dropped {
            pure.remove(&class);
        }
    }
    pure
}

/// Classifies every class reachable code initializes.
pub fn plan(
    ctx: &Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    reach: &Reachability,
) -> ClassInitPlan {
    match CLASS_INIT {
        ClassInit::FirstUse => {}
    }
    // A guard that returned normally means its class is done or in progress below this
    // activation, which is what every fact source in the module notes relies on.
    match reach.java_threads {
        // Nothing else runs until this activation returns or unwinds.
        JavaThreads::One => {}
        // Another task's guard for a class in progress waits for the initializer to end, and
        // throws if it failed, so it never returns normally for a class that then fails.
        JavaThreads::Cooperative => {}
    }
    let mut candidates: Vec<&String> = reach
        .initialized
        .iter()
        .filter(|c| metadata.needs_init(c))
        .collect();
    candidates.sort();
    let funcs = functions_by_symbol(ctx, module);
    let singletons = SingletonFields::of(ctx, &funcs, metadata);
    let pure = pure_classes(ctx, &funcs, metadata, &candidates, &singletons);

    let pure_clinits = metadata
        .clinit_symbols
        .iter()
        .filter(|clinit| reach.methods.contains(*clinit))
        .filter(|clinit| {
            pure.iter()
                .any(|c| metadata.get(c).and_then(|i| i.clinit_symbol.as_ref()) == Some(*clinit))
        })
        .cloned()
        .collect();
    let lazy: Vec<String> = candidates
        .iter()
        .filter(|c| !pure.contains(c.as_str()))
        .map(|c| (*c).clone())
        .collect();
    let lazy_set: FxHashSet<String> = lazy.iter().cloned().collect();
    let startup = startup_classes(
        runtime_classes(metadata),
        |c| metadata.needs_init(c),
        &pure,
        &lazy_set,
    );
    let always_ready = always_ready(&startup);
    ClassInitPlan {
        pure_clinits,
        pure,
        startup,
        lazy,
        lazy_set,
        always_ready,
        guards_lifted: 0,
        guards_kept: 0,
        labels_lifted: 0,
        labels_kept: 0,
        singletons,
    }
}

pub(crate) fn functions_by_symbol(ctx: &Context, module: ModuleOp) -> FxHashMap<String, FuncOp> {
    module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .map(|f| (f.get_symbol_name(ctx).to_string(), f))
        .collect()
}

/// The purity rule of the module documentation, for one class at a time.
struct Purity<'a> {
    ctx: &'a Context,
    metadata: &'a ProgramMetadata,
    funcs: &'a FxHashMap<String, FuncOp>,
    singletons: &'a SingletonFields,
}

impl Purity<'_> {
    /// The classes `class` is pure only if they are, or `None` when its own code breaks the rule.
    fn local_deps(&self, class: &str) -> Option<FxHashSet<String>> {
        match ALLOCATION_FAILURE {
            AllocationFailure::Throws => {}
        }
        let info = self.metadata.get(class)?;
        let mut deps: FxHashSet<String> = self
            .metadata
            .init_predecessors(class)
            .into_iter()
            .map(str::to_owned)
            .collect();
        if let Some(clinit) = &info.clinit_symbol {
            let mut calls = vec![clinit.clone()];
            self.body(clinit, class, &mut deps, &mut calls, MAX_PURE_WORK)?;
        }
        Some(deps)
    }

    /// The work of the static method or `<clinit>` `symbol` of `class`, or `None` when it breaks
    /// the rule or does more than `budget`. Adds the classes it allocates to `deps`. `calls`
    /// holds the methods being checked, to refuse recursion. Each callee is checked with what is
    /// left of the budget, so the check itself visits at most `budget` operations.
    fn body(
        &self,
        symbol: &str,
        class: &str,
        deps: &mut FxHashSet<String>,
        calls: &mut Vec<String>,
        budget: u64,
    ) -> Option<u64> {
        let ctx = self.ctx;
        let &func = self.funcs.get(symbol)?;
        if has_cycle(ctx, func) {
            return None;
        }
        let mut work: u64 = 0;
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                work += 1;
                if work > budget {
                    return None;
                }
                if is_plain_op(ctx, op) {
                    continue;
                }
                let left = budget - work;
                let cost = if let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) {
                    if let Some(singleton) = self.singletons.class_of(ctx, self.metadata, get) {
                        deps.insert(singleton.to_owned());
                        Some(0)
                    } else {
                        self.declares_field(
                            class,
                            &get.owner(ctx),
                            &get.name(ctx),
                            &get.descriptor(ctx),
                        )
                        .then_some(0)
                    }
                } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
                    self.declares_field(
                        class,
                        &put.owner(ctx),
                        &put.name(ctx),
                        &put.descriptor(ctx),
                    )
                    .then_some(0)
                } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
                    deps.insert(guard.class_name(ctx));
                    Some(0)
                } else if let Some(new) = Operation::get_op::<JavaNewOp>(op, ctx) {
                    deps.insert(new.class_name(ctx));
                    Some(0)
                } else if let Some(init) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
                    let receiver = op.deref(ctx).get_operand(0);
                    if init.name(ctx) == "<init>" && defining::<JavaNewOp>(ctx, receiver).is_some()
                    {
                        self.constructor(&init.owner(ctx), &init.descriptor(ctx), left)
                    } else {
                        None
                    }
                } else if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
                    let target = self.metadata.static_call_target(
                        &call.owner(ctx),
                        &call.name(ctx),
                        &call.descriptor(ctx),
                    );
                    match target {
                        Some(t) if t.declarer.name == class && !t.method.is_runtime => {
                            let callee = t.method.symbol.clone();
                            if calls.contains(&callee) {
                                None
                            } else {
                                calls.push(callee.clone());
                                let cost = self.body(&callee, class, deps, calls, left);
                                calls.pop();
                                cost
                            }
                        }
                        _ => None,
                    }
                } else if Operation::is_op::<JavaNewArrayOp>(op, ctx) {
                    constant_length(ctx, op).map(|n| n as u64)
                } else if Operation::is_op::<JavaArraySetOp>(op, ctx) {
                    self.safe_array_store(ctx, op).then_some(0)
                } else {
                    None
                };
                work += cost?;
                if work > budget {
                    return None;
                }
            }
        }
        Some(work)
    }

    fn declares_field(&self, class: &str, owner: &str, name: &str, descriptor: &str) -> bool {
        self.metadata
            .resolve_field(owner, name, descriptor)
            .is_some_and(|f| f.is_static && f.declarer.name == class)
    }

    /// The work of the constructor `owner.<init>descriptor` when it passes its parameters and
    /// constants to a pure superclass constructor, stores them into `this`, does nothing else,
    /// and does no more than `budget`.
    fn constructor(&self, owner: &str, descriptor: &str, budget: u64) -> Option<u64> {
        let ctx = self.ctx;
        // `Object` is built in, and the metadata declares no constructor for it.
        if owner == CLS_OBJECT {
            return Some(0);
        }
        let target = self
            .metadata
            .special_call_target(owner, "<init>", descriptor)?;
        let &func = self.funcs.get(&target.method.symbol)?;
        if has_cycle(ctx, func) {
            return None;
        }
        let entry = func
            .get_region(ctx)
            .deref(ctx)
            .get_head()
            .expect("a constructor has an entry block");
        let mut work: u64 = 0;
        let is_this =
            |v: Value| defining::<JavaLocalLoadOp>(ctx, v).is_some_and(|load| load.slot(ctx) == 0);
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                work += 1;
                if work > budget {
                    return None;
                }
                let cost = if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                    keeps_receiver_in_slot_0(ctx, store, entry).then_some(0)
                } else if is_plain_op(ctx, op) {
                    Some(0)
                } else if Operation::is_op::<JavaPutFieldOp>(op, ctx) {
                    is_this(op.deref(ctx).get_operand(0)).then_some(0)
                } else if let Some(init) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
                    if init.name(ctx) == "<init>" && is_this(op.deref(ctx).get_operand(0)) {
                        self.constructor(&init.owner(ctx), &init.descriptor(ctx), budget - work)
                    } else {
                        None
                    }
                } else {
                    None
                };
                work += cost?;
                if work > budget {
                    return None;
                }
            }
        }
        Some(work)
    }

    /// Whether the `array_set` `op` stores at a constant index into an array of constant length
    /// allocated in the same function, a value its element type accepts.
    fn safe_array_store(&self, ctx: &Context, op: Ptr<Operation>) -> bool {
        let operands: Vec<Value> = op.deref(ctx).operands().collect();
        let [array, index, value] = operands[..] else {
            return false;
        };
        let Some(new_array) = defining::<JavaNewArrayOp>(ctx, array) else {
            return false;
        };
        let Some(length) = constant_length(ctx, new_array.get_operation()) else {
            return false;
        };
        let Some(index) = defining::<JavaConstIntOp>(ctx, index).map(|c| c.value(ctx)) else {
            return false;
        };
        if index < 0 || index >= length {
            return false;
        }
        let array_desc = ref_descriptor(ctx, array).expect("an array has a reference type");
        let Some(element) = array_desc.strip_prefix('[') else {
            return false;
        };
        if !element.starts_with('L') && !element.starts_with('[') {
            return true;
        }
        if defining::<JavaConstNullOp>(ctx, value).is_some() {
            return true;
        }
        let element = element
            .strip_prefix('L')
            .and_then(|e| e.strip_suffix(';'))
            .unwrap_or(element);
        // A declared interface type says nothing about the value, so it cannot show that the
        // store is accepted.
        ref_descriptor(ctx, crate::opt::unwrap_upcast(ctx, value)).is_some_and(|v| {
            verifier_trusts(self.metadata, &v) && self.metadata.is_subtype(&v, element)
        })
    }
}

/// Operations that read and write only locals and SSA values, and cannot throw.
fn is_plain_op(ctx: &Context, op: Ptr<Operation>) -> bool {
    if let Some(bin) = Operation::get_op::<JavaBinOp>(op, ctx) {
        return !matches!(bin.kind(ctx), JavaBinOpKind::Div | JavaBinOpKind::Rem);
    }
    Operation::is_op::<JavaConstIntOp>(op, ctx)
        || Operation::is_op::<JavaConstLongOp>(op, ctx)
        || Operation::is_op::<JavaConstFloatOp>(op, ctx)
        || Operation::is_op::<JavaConstDoubleOp>(op, ctx)
        || Operation::is_op::<JavaConstNullOp>(op, ctx)
        || Operation::is_op::<JavaConstStringOp>(op, ctx)
        || Operation::is_op::<JavaConstClassOp>(op, ctx)
        || Operation::is_op::<JavaConstPrimitiveClassOp>(op, ctx)
        || Operation::is_op::<JavaLocalLoadOp>(op, ctx)
        || Operation::is_op::<JavaLocalStoreOp>(op, ctx)
        || Operation::is_op::<JavaUpcastOp>(op, ctx)
        || Operation::is_op::<JavaUnaryOp>(op, ctx)
        || Operation::is_op::<JavaICmpOp>(op, ctx)
        || Operation::is_op::<JavaRefCmpOp>(op, ctx)
        || Operation::is_op::<JavaInstanceOfOp>(op, ctx)
        || Operation::is_op::<JavaBrOp>(op, ctx)
        || Operation::is_op::<JavaCondBrOp>(op, ctx)
        || Operation::is_op::<JavaSwitchOp>(op, ctx)
        || Operation::is_op::<JavaReturnOp>(op, ctx)
}

fn defining<T: Op>(ctx: &Context, value: Value) -> Option<T> {
    let op = crate::opt::unwrap_upcast(ctx, value).defining_op()?;
    Operation::get_op::<T>(op, ctx)
}

/// The constant non-negative length of the `new_array` `op`, if it has one.
fn constant_length(ctx: &Context, op: Ptr<Operation>) -> Option<i32> {
    let length = op.deref(ctx).get_operand(0);
    defining::<JavaConstIntOp>(ctx, length)
        .map(|c| c.value(ctx))
        .filter(|&n| n >= 0)
}

fn ref_descriptor(ctx: &Context, value: Value) -> Option<String> {
    let ty = value.get_type(ctx);
    let ty = ty.deref(ctx);
    ty.downcast_ref::<JavaRefType>()
        .map(|r| r.descriptor().to_owned())
}

/// Whether a constructor's `local_store` leaves slot 0 holding `this`: it writes another slot, or
/// it writes the receiver, the entry block's first argument, as the prologue does.
fn keeps_receiver_in_slot_0(
    ctx: &Context,
    store: JavaLocalStoreOp,
    entry: Ptr<BasicBlock>,
) -> bool {
    store.slot(ctx) != 0
        || store.get_operation().deref(ctx).get_operand(0) == entry.deref(ctx).get_argument(0)
}

/// Whether `func`'s CFG has a cycle.
fn has_cycle(ctx: &Context, func: FuncOp) -> bool {
    let dom = DomTree::build(ctx, func);
    let mut on_path: FxHashSet<Ptr<BasicBlock>> = FxHashSet::default();
    let mut done: FxHashSet<Ptr<BasicBlock>> = FxHashSet::default();
    let mut stack: Vec<(Ptr<BasicBlock>, bool)> = vec![(dom.entry, false)];
    while let Some((bb, leaving)) = stack.pop() {
        if leaving {
            on_path.remove(&bb);
            done.insert(bb);
            continue;
        }
        if done.contains(&bb) {
            continue;
        }
        if !on_path.insert(bb) {
            return true;
        }
        stack.push((bb, true));
        for succ in bb.deref(ctx).succs(ctx) {
            if on_path.contains(&succ) {
                return true;
            }
            if !done.contains(&succ) {
                stack.push((succ, false));
            }
        }
    }
    false
}

/// What each method function is, by symbol.
pub fn function_classes(metadata: &ProgramMetadata) -> FunctionOwners<'_> {
    let mut classes = FxHashMap::default();
    for class in &metadata.classes {
        for method in &class.methods {
            classes.insert(method.symbol.as_str(), FunctionOwner { clinit_of: None });
        }
        if let Some(clinit) = &class.clinit_symbol {
            let owner = FunctionOwner {
                clinit_of: Some(class.name.as_str()),
            };
            classes.insert(clinit.as_str(), owner);
        }
    }
    classes
}

/// Whether a function is a class's `<clinit>`, and whose.
#[derive(Debug, Clone, Copy)]
pub struct FunctionOwner<'a> {
    pub clinit_of: Option<&'a str>,
}

/// The owner of every function, by symbol.
pub type FunctionOwners<'a> = FxHashMap<&'a str, FunctionOwner<'a>>;

/// What a guard walk does at each guard and trigger.
trait GuardVisitor {
    /// A guard for `class`, which `known` says is ready or not.
    fn guard(&mut self, op: Ptr<Operation>, class: &str, known: bool);
    /// A `new`, static field access or static call that initializes `class`.
    fn trigger(&mut self, op: Ptr<Operation>, class: &str, known: bool);
    /// A `java.enum_label` on the enum `class`, which `lazy` says is initialized at first use.
    fn label(&mut self, _op: Ptr<Operation>, _class: &str, _lazy: bool) {}
    /// The end of `bb`, where the classes in `known` are ready on its normal path.
    fn block_end(&mut self, _bb: Ptr<BasicBlock>, _known: &FxHashSet<String>) {}
}

/// The classes ready on the ways out of a block.
struct Leaving {
    /// To every successor but a handler.
    normal: FxHashSet<String>,
    /// To the handler of a `check_exception`, which a guard that threw leads to as well.
    handler: FxHashSet<String>,
}

/// The classes ready at the start of each reachable block of `func`: those that a guard made ready
/// on every path from the entry, whether or not it was the same guard. Passes that copy blocks,
/// such as loop peeling, leave a block behind them reachable from both copies of a guard, so no
/// single guard dominates it.
///
/// Bound: a block's set only shrinks after its first visit. A function is swept once to fill the
/// sets, at most once for each class they then hold, and once to see that nothing changed. One
/// sweep is enough without a loop.
fn ready_at_block_starts(
    ctx: &Context,
    dom: &DomTree,
    start: &FxHashSet<String>,
) -> FxHashMap<Ptr<BasicBlock>, FxHashSet<String>> {
    let mut starts: FxHashMap<Ptr<BasicBlock>, FxHashSet<String>> = FxHashMap::default();
    let mut leaving: FxHashMap<Ptr<BasicBlock>, Leaving> = FxHashMap::default();
    let has_loop = dom.rpo.iter().any(|&bb| dom.closes_cycle(bb));
    loop {
        let mut changed = false;
        for &bb in &dom.rpo {
            let mut ready = (bb == dom.entry).then(|| start.clone());
            for pred in dom.preds(bb) {
                // A predecessor that no sweep has reached yet says nothing.
                let Some(from) = leaving.get(pred) else {
                    continue;
                };
                let facts = if handler_of(ctx, *pred) == Some(bb) {
                    &from.handler
                } else {
                    &from.normal
                };
                match &mut ready {
                    Some(ready) => ready.retain(|class| facts.contains(class)),
                    None => ready = Some(facts.clone()),
                }
            }
            let ready = ready.expect("reverse postorder visits a predecessor first");
            if starts.get(&bb) == Some(&ready) {
                continue;
            }
            changed = true;
            leaving.insert(bb, leave(ctx, bb, ready.clone()));
            starts.insert(bb, ready);
        }
        if !changed || !has_loop {
            return starts;
        }
    }
}

/// The handler of the `check_exception` that ends `bb`.
fn handler_of(ctx: &Context, bb: Ptr<BasicBlock>) -> Option<Ptr<BasicBlock>> {
    let last = bb
        .deref(ctx)
        .get_tail()
        .expect("a block ends in a terminator");
    Operation::is_op::<JavaCheckExceptionOp>(last, ctx).then(|| last.deref(ctx).get_successor(1))
}

fn leave(ctx: &Context, bb: Ptr<BasicBlock>, ready: FxHashSet<String>) -> Leaving {
    let handler_ends = handler_of(ctx, bb).is_some();
    let mut leaving = Leaving {
        handler: if handler_ends {
            ready.clone()
        } else {
            FxHashSet::default()
        },
        normal: ready,
    };
    let mut ops = bb.deref(ctx).iter(ctx).peekable();
    while let Some(op) = ops.next() {
        let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) else {
            continue;
        };
        let checked = ops
            .peek()
            .is_some_and(|&next| Operation::is_op::<JavaCheckExceptionOp>(next, ctx));
        if checked {
            leaving.handler.clone_from(&leaving.normal);
        }
        leaving.normal.insert(guard.class_name(ctx));
    }
    leaving
}

/// Walks `func`, telling `visitor` at each guard and trigger whether its class is ready on every
/// path there: a guard for it would return normally.
fn walk_guards(
    ctx: &Context,
    func: FuncOp,
    metadata: &ProgramMetadata,
    plan: &ClassInitPlan,
    own: FunctionOwner<'_>,
    visitor: &mut impl GuardVisitor,
) {
    let dom = DomTree::build(ctx, func);
    let mut start = plan.always_ready.clone();
    if let Some(class) = own.clinit_of {
        start.insert(class.to_owned());
    }
    let mut starts = ready_at_block_starts(ctx, &dom, &start);
    for &bb in &dom.rpo {
        let mut known = starts
            .remove(&bb)
            .expect("every reachable block has its facts");
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
                let class = guard.class_name(ctx);
                let is_known = known.contains(&class) || !plan.is_lazy(&class);
                visitor.guard(op, &class, is_known);
                known.insert(class);
            } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(op, ctx) {
                let class = label.class_name(ctx);
                visitor.label(op, &class, plan.is_lazy(&class));
            } else if let Some(class) = triggered_class(ctx, metadata, op) {
                let is_known = known.contains(&class) || !plan.is_lazy(&class);
                visitor.trigger(op, &class, is_known);
            }
        }
        visitor.block_end(bb, &known);
    }
}

/// The classes known to be ready at the end of each block of `func`, on its normal path. Classes
/// that are not lazy are always ready and are left out.
pub fn ready_at_block_ends(
    ctx: &Context,
    func: FuncOp,
    metadata: &ProgramMetadata,
    plan: &ClassInitPlan,
    classes: &FunctionOwners<'_>,
) -> FxHashMap<Ptr<BasicBlock>, FxHashSet<String>> {
    struct Ends(FxHashMap<Ptr<BasicBlock>, FxHashSet<String>>);
    impl GuardVisitor for Ends {
        fn guard(&mut self, _op: Ptr<Operation>, _class: &str, _known: bool) {}
        fn trigger(&mut self, _op: Ptr<Operation>, _class: &str, _known: bool) {}
        fn block_end(&mut self, bb: Ptr<BasicBlock>, known: &FxHashSet<String>) {
            self.0.insert(bb, known.clone());
        }
    }
    let own = function_class(classes, func.get_symbol_name(ctx).as_ref());
    let mut ends = Ends(FxHashMap::default());
    walk_guards(ctx, func, metadata, plan, own, &mut ends);
    ends.0
}

/// The class a `new`, static field access or static call initializes.
fn triggered_class(
    ctx: &Context,
    metadata: &ProgramMetadata,
    op: Ptr<Operation>,
) -> Option<String> {
    if let Some(new) = Operation::get_op::<JavaNewOp>(op, ctx) {
        return Some(new.class_name(ctx));
    }
    let field = |owner: String, name: String, descriptor: String| {
        metadata
            .resolve_field(&owner, &name, &descriptor)
            .map_or(owner.clone(), |f| f.declarer.name.clone())
    };
    if let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) {
        return Some(field(get.owner(ctx), get.name(ctx), get.descriptor(ctx)));
    }
    if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
        return Some(field(put.owner(ctx), put.name(ctx), put.descriptor(ctx)));
    }
    if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
        let (owner, name, descriptor) = (call.owner(ctx), call.name(ctx), call.descriptor(ctx));
        return Some(
            metadata
                .static_call_target(&owner, &name, &descriptor)
                .map_or(owner.clone(), |m| m.declarer.name.clone()),
        );
    }
    None
}

/// Erases every guard whose class is pure or ready on every path to it, turns every enum label
/// whose enum is not lazy into a `java.get_static` of its constant, and records in `plan`
/// how many of each there were and how many remain. Panics unless every `new`, static field
/// access and static call of a lazy class comes where that class is ready on every path, so a
/// trigger that lacks a guard fails the compile, and unless every label names a static field of
/// its own enum with the enum's type. Erasing a guard whose class is ready changes no fact, and a
/// label gives none, so one walk both decides and checks. A label's `java.get_static` takes the
/// label's bytecode site, which a later null check's frame needs.
///
/// When `proof_checks` traps, each erased guard of a lazy class leaves a `java.init_class_check`
/// in its place, which aborts if the class is neither initialized nor being initialized. A pure
/// class has no record to check.
pub fn elide_guards(
    ctx: &mut Context,
    lifted: &mut LiftedProgram,
    plan: &mut ClassInitPlan,
    proof_checks: ProofChecks,
) {
    let LiftedProgram {
        module,
        metadata,
        op_locations,
        ..
    } = lifted;
    let (module, metadata) = (*module, &*metadata);
    struct Collect<'a> {
        ctx: &'a Context,
        metadata: &'a ProgramMetadata,
        func: String,
        erase: Vec<(Ptr<Operation>, String)>,
        kept: usize,
        read: Vec<Ptr<Operation>>,
        labels_kept: usize,
    }
    impl GuardVisitor for Collect<'_> {
        fn guard(&mut self, op: Ptr<Operation>, class: &str, known: bool) {
            if known {
                self.erase.push((op, class.to_owned()));
            } else {
                self.kept += 1;
            }
        }
        fn trigger(&mut self, op: Ptr<Operation>, class: &str, known: bool) {
            assert!(
                known,
                "`{}` reaches `{}` on class {class} with no class initialization guard",
                self.func,
                Operation::get_opid(op, self.ctx)
            );
        }
        fn label(&mut self, op: Ptr<Operation>, class: &str, lazy: bool) {
            let label = Operation::get_op::<JavaEnumLabelOp>(op, self.ctx)
                .expect("a label walk visits a java.enum_label");
            let name = label.name(self.ctx);
            let field = self
                .metadata
                .resolve_field(class, &name, &label.descriptor(self.ctx));
            assert!(
                field.is_some_and(|f| f.is_static && f.declarer.name == class),
                "`{}` has a switch label on {class}.{name}, which is not a constant of {class}; \
                 the lifter refuses such a label",
                self.func
            );
            if lazy {
                self.labels_kept += 1;
            } else {
                self.read.push(op);
            }
        }
    }
    let classes = function_classes(metadata);
    let mut collect = Collect {
        ctx,
        metadata,
        func: String::new(),
        erase: Vec::new(),
        kept: 0,
        read: Vec::new(),
        labels_kept: 0,
    };
    for (symbol, func) in functions_by_symbol(ctx, module) {
        let own = function_class(&classes, &symbol);
        collect.func = symbol;
        walk_guards(ctx, func, metadata, plan, own, &mut collect);
    }
    let Collect {
        erase,
        kept,
        read,
        labels_kept,
        ..
    } = collect;
    plan.guards_lifted = erase.len() + kept;
    plan.guards_kept = kept;
    plan.labels_lifted = read.len() + labels_kept;
    plan.labels_kept = labels_kept;
    let mut dropped_in = FxHashSet::default();
    for label_op in read {
        let label = Operation::get_op::<JavaEnumLabelOp>(label_op, ctx)
            .expect("collected as a java.enum_label");
        let (class, name, descriptor) = (
            label.class_name(ctx),
            label.name(ctx),
            label.descriptor(ctx),
        );
        let old = label_op.deref(ctx).get_result(0);
        let ty = old.get_type(ctx);
        let get = JavaGetStaticOp::new(ctx, class, name, descriptor, ty);
        get.get_operation().insert_before(ctx, label_op);
        if let Some(site) = op_locations.get(&label_op).copied() {
            op_locations.insert(get.get_operation(), site);
        }
        let new = get.get_operation().deref(ctx).get_result(0);
        old.replace_all_uses_with(ctx, &new);
        if drop_covering_check(ctx, label_op) {
            dropped_in.insert(
                label_op
                    .deref(ctx)
                    .get_parent_op(ctx)
                    .expect("label outside a function"),
            );
        }
        Operation::erase(label_op, ctx);
    }
    let record = |guard: Ptr<Operation>, check: Ptr<Operation>| {
        if let Some(site) = op_locations.get(&guard).copied() {
            op_locations.insert(check, site);
        }
    };
    erase_known_guards(ctx, plan, proof_checks, erase, &mut dropped_in, record);
    erase_dead_handlers(ctx, dropped_in);
}

/// Erases each guard in `erase`, whose class is ready where it stands. When `proof_checks`
/// traps, a lazy class's guard leaves a `java.init_class_check` in its place, which `replaced`
/// is told of. Adds to `dropped_in` each function that lost a `java.check_exception`.
fn erase_known_guards(
    ctx: &mut Context,
    plan: &ClassInitPlan,
    proof_checks: ProofChecks,
    erase: Vec<(Ptr<Operation>, String)>,
    dropped_in: &mut FxHashSet<Ptr<Operation>>,
    mut replaced: impl FnMut(Ptr<Operation>, Ptr<Operation>),
) {
    for (guard, class) in erase {
        if proof_checks == ProofChecks::Trap && plan.is_lazy(&class) {
            let check = JavaInitClassCheckOp::new(ctx, class);
            check.get_operation().insert_before(ctx, guard);
            replaced(guard, check.get_operation());
        }
        if drop_covering_check(ctx, guard) {
            dropped_in.insert(
                guard
                    .deref(ctx)
                    .get_parent_op(ctx)
                    .expect("guard outside a function"),
            );
        }
        Operation::erase(guard, ctx);
    }
}

/// Erases the blocks that lost their last predecessor with a dropped `java.check_exception`.
fn erase_dead_handlers(ctx: &mut Context, dropped_in: FxHashSet<Ptr<Operation>>) {
    for func in dropped_in {
        erase_unreachable_blocks(
            ctx,
            Operation::get_op::<FuncOp>(func, ctx).expect("guard outside a function"),
        );
    }
}

/// The second run of [`elide_guards`]'s walk, after inlining and loop peeling. A copied body
/// brings its guards along, so a guard may now stand under a guard of the same class, in the
/// caller, in another copy or in a loop's peeled iteration, and is erased. The facts are the
/// module documentation's: an inlined body's activation is its caller's, and no frame stood
/// between the two, so a guard that returned normally in the body says as much about the caller;
/// a peeled iteration runs in the loop's own activation. A trigger left uncovered panics, as in
/// the first run.
///
/// In the functions `by_order` names, a planted fault: a guard is also erased when its function
/// holds a guard of the same class in an earlier block, whether or not that block dominates it.
///
/// Cost: one scan of each function, and one [`walk_guards`] of each that holds a guard. A compiler
/// with debug assertions, which tests use, also walks the functions that hold only triggers, to
/// check that each is covered.
pub fn elide_inlined_guards(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    plan: &ClassInitPlan,
    proof_checks: ProofChecks,
    provenance: &mut OpProvenance<'_>,
    by_order: &[&str],
) {
    if plan.lazy.is_empty() {
        return;
    }
    struct Known<'a> {
        ctx: &'a Context,
        func: FuncOp,
        erase: Vec<(Ptr<Operation>, String)>,
    }
    impl GuardVisitor for Known<'_> {
        fn guard(&mut self, op: Ptr<Operation>, class: &str, known: bool) {
            if known {
                self.erase.push((op, class.to_owned()));
            }
        }
        fn trigger(&mut self, op: Ptr<Operation>, class: &str, known: bool) {
            assert!(
                known,
                "`{}` reaches `{}` on class {class} with no class initialization guard after \
                 inlining",
                self.func.get_symbol_name(self.ctx),
                Operation::get_opid(op, self.ctx)
            );
        }
    }
    let classes = function_classes(metadata);
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut erase = Vec::new();
    for func in funcs {
        if !func_has_op(ctx, func, |op| {
            Operation::is_op::<JavaInitClassOp>(op, ctx)
                || (cfg!(debug_assertions) && triggered_class(ctx, metadata, op).is_some())
        }) {
            continue;
        }
        let own = function_class(&classes, func.get_symbol_name(ctx).as_ref());
        let mut known = Known {
            ctx,
            func,
            erase: Vec::new(),
        };
        walk_guards(ctx, func, metadata, plan, own, &mut known);
        if by_order.contains(&func.get_symbol_name(ctx).to_string().as_str()) {
            guards_after_the_first(ctx, func, &mut known.erase);
        }
        erase.append(&mut known.erase);
    }
    let mut dropped_in = FxHashSet::default();
    erase_known_guards(
        ctx,
        plan,
        proof_checks,
        erase,
        &mut dropped_in,
        |guard, check| {
            provenance.replace(guard, check);
        },
    );
    erase_dead_handlers(ctx, dropped_in);
}

/// Adds to `erase` every guard of `func` that follows a guard of its class in block order: the
/// planted fault of [`elide_inlined_guards`].
fn guards_after_the_first(ctx: &Context, func: FuncOp, erase: &mut Vec<(Ptr<Operation>, String)>) {
    let mut seen = FxHashSet::default();
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
                let class = guard.class_name(ctx);
                if !seen.insert(class.clone()) && erase.iter().all(|&(at, _)| at != op) {
                    erase.push((op, class));
                }
            }
        }
    }
}

/// What the function `symbol` is. The stub of an empty table entry is no class's method, and
/// no initializer.
fn function_class<'a>(classes: &FunctionOwners<'a>, symbol: &str) -> FunctionOwner<'a> {
    classes.get(symbol).copied().unwrap_or_else(|| {
        assert!(
            is_empty_slot_symbol(symbol),
            "function `{symbol}` belongs to no class"
        );
        FunctionOwner { clinit_of: None }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn set(classes: &[&str]) -> FxHashSet<String> {
        classes.iter().map(|c| (*c).to_owned()).collect()
    }

    #[test]
    fn system_leads_startup_and_alone_is_ready_everywhere() {
        let runtime = [
            "java/lang/String",
            CLS_SYSTEM,
            "java/lang/Pure",
            "java/lang/Plain",
        ]
        .map(str::to_owned)
        .to_vec();
        let startup = startup_classes(
            runtime,
            |c| c != "java/lang/Plain",
            &set(&["java/lang/Pure"]),
            &set(&[CLS_SYSTEM, "java/lang/String"]),
        );
        assert_eq!(startup, [CLS_SYSTEM, "java/lang/String"]);
        assert_eq!(always_ready(&startup), set(&[CLS_SYSTEM]));
        assert!(always_ready(&[]).is_empty());
    }

    #[test]
    #[should_panic(expected = "would never run")]
    fn a_runtime_class_with_an_initializer_is_pure_or_lazy() {
        startup_classes(
            vec!["java/lang/String".to_owned()],
            |_| true,
            &set(&[]),
            &set(&[]),
        );
    }

    /// A constructor may write slot 0 only with its receiver. Storing another parameter there
    /// would make later `this` field stores write into that object.
    #[test]
    fn slot_0_takes_only_the_receiver() {
        use pliron::{builtin::types::FunctionType, r#type::TypeHandle};

        let ctx = &mut Context::new();
        let ty: TypeHandle = JavaRefType::get(ctx, "Box".to_owned()).into();
        let fn_ty = FunctionType::get(ctx, vec![ty, ty], vec![]);
        let func = FuncOp::new(ctx, "ctor".try_into().unwrap(), fn_ty);
        let entry = func.get_entry_block(ctx);
        let this = entry.deref(ctx).get_argument(0);
        let other = entry.deref(ctx).get_argument(1);
        let mut store = |slot, value| {
            let op = JavaLocalStoreOp::new(ctx, slot, value);
            op.get_operation().insert_at_back(entry, ctx);
            keeps_receiver_in_slot_0(ctx, op, entry)
        };
        assert!(store(0, this));
        assert!(store(1, other));
        assert!(
            !store(0, other),
            "slot 0 must not take a parameter other than `this`"
        );
    }

    #[test]
    #[should_panic(expected = "holds only for System")]
    fn only_system_is_ready_everywhere() {
        always_ready(&["java/lang/String".to_owned()]);
    }
}
