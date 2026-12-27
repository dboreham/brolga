//! Performance findings: where a program that compiles will run slowly, and who has to act.
//!
//! `MissedHere` findings come from the optimizer's decision log, read against the final IR, so
//! only decisions that still hold after the last pass are reported. `InherentlySlow` and
//! `Unoptimized` findings come from `FEATURE_TABLE`, which gives each feature its category and
//! the reason for it.

use rustc_hash::FxHashSet;
use std::{
    cmp::Reverse,
    collections::{BTreeMap, btree_map::Entry},
    fmt::{self, Write as _},
};

use brolga_frontend::{
    FindingCategory, FindingLocation, LiftedProgram, MethodId,
    java_dialect::{
        ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaCheckCastOp,
        JavaConstIntOp, JavaConstLongOp, JavaGetFieldOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaNewOp, JavaPutFieldOp,
    },
    shown,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::FuncOp,
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
    value::{DefiningEntity, Value},
};
use serde::Serialize;

use crate::opt::{
    decisions::{
        BoundsBlocker, CastBlocker, DecisionLog, DevirtBlocker, EscapeUse, InlineBlocker,
        LoadKiller, StoreBlocker,
    },
    domtree::DomTree,
    unwrap_upcast,
};

/// What a performance finding is about.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
pub enum PerfKind {
    /// An allocation that escapes, so it is on the heap: neither scalar-replaced nor in the frame.
    AllocationEscapes,
    /// A virtual or interface call in a loop that CHA left dispatched.
    CallNotDevirtualized,
    /// A direct call to a compiled method, in a loop, that the inliner left in place.
    CallNotInlined,
    /// A null check in a loop on a value defined before the loop.
    NullCheckInLoop,
    /// A bounds check in a loop whose counter is not compared with the array's length.
    BoundsCheckInLoop,
    /// A reference array store in a loop that keeps its element type check.
    StoreCheckInLoop,
    /// A cast in a loop that stays a run-time check.
    CastInLoop,
    /// A load in a loop that repeats an earlier load of the same location, kept because a store
    /// or call between them may change it.
    RepeatedLoad,
    InterfaceCall,
    InterfaceTypeCheck,
    Boxing,
    RegexCompiledPerCall,
    FormatParsedPerCall,
    /// A method handle lookup whose name is not a constant, so every method it could name is
    /// kept.
    ComputedLookup,
    /// A field lookup whose class, name or type is not a constant, so the field is found when the
    /// program runs.
    ComputedFieldLookup,
}

/// A feature's status, with the reason a reader can challenge.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct FeatureEntry {
    pub kind: PerfKind,
    pub category: FindingCategory,
    pub reason: &'static str,
}

/// Every feature that is slow in this compiler whatever the optimizer does at the site.
/// Moving a feature out of `Unoptimized` is part of finishing the work that optimizes it.
pub const FEATURE_TABLE: &[FeatureEntry] = &[
    FeatureEntry {
        kind: PerfKind::InterfaceCall,
        category: FindingCategory::Unoptimized,
        reason: "an interface call reads the receiver class's table entry for the interface and \
                 compares the interface before it calls, where a virtual call reads one entry; \
                 the call cannot be inlined",
    },
    FeatureEntry {
        kind: PerfKind::InterfaceTypeCheck,
        category: FindingCategory::Unoptimized,
        reason: "instanceof and casts against an interface scan the object's itable in a runtime \
                 call (jrt_instanceof_interface, jrt_checkcast_interface); checks against a class \
                 are an inline interval test",
    },
    FeatureEntry {
        kind: PerfKind::Boxing,
        category: FindingCategory::Unoptimized,
        reason: "boxing calls valueOf, which allocates for values outside the box cache (always, \
                 for Float and Double); the box is not removed. Where valueOf is inlined and \
                 nothing keeps the box, it lives in the frame instead of the heap, unless the method is on a \
                 cycle of calls or its frame's budget for such objects is spent. A constant inside the cache \
                 range the API documentation guarantees is not reported, because it never \
                 allocates",
    },
    FeatureEntry {
        kind: PerfKind::RegexCompiledPerCall,
        category: FindingCategory::InherentlySlow,
        reason: "String.matches, replaceAll, replaceFirst, splitWithDelimiters and \
                 Pattern.matches compile a regular expression that is not a constant where they \
                 are called on every call; compile it once and keep the Pattern. A judgment: the \
                 program asks for the work and the fix is local. A constant one is kept and used \
                 again while it is among the 64 the table holds",
    },
    FeatureEntry {
        kind: PerfKind::FormatParsedPerCall,
        category: FindingCategory::InherentlySlow,
        reason: "String.format, formatted, printf and format parse the format string on every \
                 call, here and on the JVM; where it runs often, build the text directly. A \
                 judgment, for the same reason as regular expressions",
    },
    FeatureEntry {
        kind: PerfKind::ComputedLookup,
        category: FindingCategory::InherentlySlow,
        reason: "Lookup.findStatic and findVirtual with a name that is not a constant keep every \
                 method of the class that has a type some invokeExact has, and a name that is one \
                 of the public JDK methods the standard library lacks ends the lookup with an \
                 Error. A judgment: the cost is size, and a constant name keeps only the methods \
                 of that name, only one of them when the type is constant too",
    },
    FeatureEntry {
        kind: PerfKind::ComputedFieldLookup,
        category: FindingCategory::InherentlySlow,
        reason: "Lookup.findVarHandle and findStaticVarHandle, and the newUpdater of an atomic \
                 field updater, with a class, name or type that is not a constant search a table \
                 when the program runs, which keeps every field they could name, and each access \
                 through the handle or updater is a call that is not resolved at build time. A \
                 judgment: with constant arguments and a static final field, an access compiles \
                 to the field access",
    },
];

impl PerfKind {
    pub fn category(self) -> FindingCategory {
        match self {
            Self::AllocationEscapes
            | Self::CallNotDevirtualized
            | Self::CallNotInlined
            | Self::NullCheckInLoop
            | Self::BoundsCheckInLoop
            | Self::StoreCheckInLoop
            | Self::CastInLoop
            | Self::RepeatedLoad => FindingCategory::MissedHere,
            feature => {
                FEATURE_TABLE
                    .iter()
                    .find(|e| e.kind == feature)
                    .unwrap_or_else(|| panic!("{feature:?} has no FEATURE_TABLE entry"))
                    .category
            }
        }
    }
}

/// What blocked an optimization at a `MissedHere` site.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "blocker")]
pub enum Blocker {
    Devirt(DevirtBlocker),
    Inline(InlineBlocker),
    Escape {
        #[serde(rename = "use")]
        use_kind: EscapeUse,
        at: FindingLocation,
    },
    /// The checked value is defined before the loop, and nothing there proves it non-null.
    NullBeforeLoop,
    Bounds(BoundsBlocker),
    Store(StoreBlocker),
    Cast(CastBlocker),
    /// The operation between the two loads that may write the location.
    Load {
        killer: LoadKiller,
        at: FindingLocation,
    },
}

/// One slow site. A site that runs in several places after inlining, such as its own method and
/// one caller, is reported once, with `copies` counting the places and `loop_depth` the deepest
/// of them.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct PerfFinding {
    pub category: FindingCategory,
    pub kind: PerfKind,
    /// The site in the method the source code puts it in, also when it runs inlined elsewhere.
    pub location: FindingLocation,
    /// How many loops of the function it runs in enclose it.
    pub loop_depth: u32,
    pub reason: String,
    pub blocker: Option<Blocker>,
    pub copies: usize,
}

/// Library findings of one kind in one package.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct LibraryCount {
    pub package: String,
    pub category: FindingCategory,
    pub kind: PerfKind,
    pub sites: usize,
}

/// `Unoptimized` sites of one kind, which ranks this compiler's own work.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Demand {
    pub kind: PerfKind,
    pub program_sites: usize,
    pub library_sites: usize,
}

/// The performance part of a check report.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct PerformanceReport {
    pub ordering: &'static str,
    pub features: &'static [FeatureEntry],
    /// Findings in the program's own classes, in full.
    pub program_findings: Vec<PerfFinding>,
    /// Findings in standard library classes, counted per package and kind.
    pub library_summary: Vec<LibraryCount>,
    pub unoptimized_demand: Vec<Demand>,
}

/// Whether the performance check ran.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum PerformanceSection {
    Analyzed(PerformanceReport),
    /// The program does not compile, so the optimizer cannot run.
    NotRun {
        unsupported_findings: usize,
    },
}

const ORDERING: &str = "Sorted by loop depth, deepest first, then by kind. Loop depth counts the \
                        loops of one method, without profiles, so the order is a guess. A finding \
                        means the line is slow each time it runs, not that the line matters. \
                        Missed devirtualization, inlining and check elimination are reported \
                        only inside loops; allocations and features at any depth. Class \
                        initializers run once and are not reported.";

/// A finding before sites inlined into several places are merged.
#[derive(Debug, Clone)]
pub(crate) struct RawSite {
    kind: PerfKind,
    location: FindingLocation,
    loop_depth: u32,
    reason: String,
    blocker: Option<Blocker>,
}

/// The natural loops of one function.
struct Loops {
    bodies: Vec<FxHashSet<Ptr<BasicBlock>>>,
}

impl Loops {
    fn of(ctx: &Context, func: FuncOp) -> Self {
        Self {
            bodies: DomTree::build(ctx, func).natural_loops(),
        }
    }

    fn depth(&self, bb: Ptr<BasicBlock>) -> u32 {
        u32::try_from(self.bodies.iter().filter(|b| b.contains(&bb)).count())
            .expect("a loop depth fits in u32")
    }

    fn innermost(&self, bb: Ptr<BasicBlock>) -> Option<&FxHashSet<Ptr<BasicBlock>>> {
        self.bodies
            .iter()
            .filter(|b| b.contains(&bb))
            .min_by_key(|b| b.len())
    }
}

fn java_name(internal: &str) -> String {
    internal.replace('/', ".")
}

/// The functions whose sites are reported. Class initializers are left out, because each runs
/// once per program.
fn functions(ctx: &Context, lifted: &LiftedProgram) -> Vec<FuncOp> {
    let clinits = &lifted.metadata.clinit_symbols;
    lifted
        .module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .filter(|func| {
            !clinits
                .iter()
                .any(|c| *c == func.get_symbol_name(ctx).to_string())
        })
        .collect()
}

/// Where an op of function `func_sym` comes from in the source.
fn location_of(lifted: &LiftedProgram, func_sym: &str, op: Ptr<Operation>) -> FindingLocation {
    let method: &MethodId = lifted
        .op_methods
        .get(&op)
        .unwrap_or_else(|| &lifted.func_methods[func_sym]);
    FindingLocation::from_method_site(method, lifted.op_locations.get(&op).copied())
}

/// The callee of a call op, as owner, name and descriptor.
pub(crate) fn callee(ctx: &Context, op: Ptr<Operation>) -> Option<(String, String, String)> {
    if let Some(o) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
        Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx)))
    } else if let Some(o) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
        Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx)))
    } else if let Some(o) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
        Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx)))
    } else {
        Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx)
            .map(|o| (o.owner(ctx), o.name(ctx), o.descriptor(ctx)))
    }
}

/// The feature a call states as written, before any optimization.
fn written_feature(owner: &str, name: &str, descriptor: &str) -> Option<PerfKind> {
    const BOXES: &[(&str, &str)] = &[
        ("java/lang/Short", "(S)Ljava/lang/Short;"),
        ("java/lang/Character", "(C)Ljava/lang/Character;"),
        ("java/lang/Integer", "(I)Ljava/lang/Integer;"),
        ("java/lang/Long", "(J)Ljava/lang/Long;"),
        ("java/lang/Float", "(F)Ljava/lang/Float;"),
        ("java/lang/Double", "(D)Ljava/lang/Double;"),
    ];
    // A format method's twin does what the method does.
    let format_method = shown(owner, name, descriptor);
    let format_method = format_method.name;
    if matches!(
        (owner, format_method),
        ("java/lang/String", "format" | "formatted")
            | (
                "java/io/PrintStream" | "java/io/PrintWriter",
                "printf" | "format"
            )
    ) {
        return Some(PerfKind::FormatParsedPerCall);
    }
    match (owner, name) {
        (_, "valueOf") if BOXES.contains(&(owner, descriptor)) => Some(PerfKind::Boxing),
        // The lifter renames the calls with a constant expression, which keep their pattern.
        ("java/lang/String", "matches" | "replaceAll" | "replaceFirst" | "splitWithDelimiters")
        | ("java/util/regex/Pattern", "matches") => Some(PerfKind::RegexCompiledPerCall),
        _ => None,
    }
}

/// Whether the `valueOf` call `call` of box class `owner` boxes a constant that the class's
/// cache always holds, so the call never allocates. The API documentation requires the values
/// -128 to 127 to be cached, and 0 to 127 for `Character`. A value held in a variable is not
/// followed, because the optimizer tracks no integer ranges.
fn boxes_a_cached_constant(ctx: &Context, call: Ptr<Operation>, owner: &str) -> bool {
    let argument = call.deref(ctx).get_operand(0);
    let DefiningEntity::Op(def) = argument.defining_entity() else {
        return false;
    };
    let cached = match owner {
        "java/lang/Character" => 0..=127,
        "java/lang/Short" | "java/lang/Integer" | "java/lang/Long" => -128..=127,
        _ => return false,
    };
    if let Some(constant) = Operation::get_op::<JavaConstIntOp>(def, ctx) {
        cached.contains(&i64::from(constant.value(ctx)))
    } else if let Some(constant) = Operation::get_op::<JavaConstLongOp>(def, ctx) {
        cached.contains(&constant.value(ctx))
    } else {
        false
    }
}

/// Why the call of a generated lookup keeps more than the members of one name: the plan of the
/// lookups found no constant name for it.
fn computed_lookup(lifted: &LiftedProgram, owner: &str) -> Option<String> {
    if !brolga_frontend::handles::is_computed_lookup(owner) {
        return None;
    }
    Some(match brolga_frontend::handles::lookup_target(owner) {
        Some(class) => {
            let lacking = brolga_frontend::handles::lacking_members(&lifted.metadata, &class);
            format!(
                "the name of this lookup is not a constant where it is made, so every method of {} \
                 that has a type some invokeExact has is kept; a name that is one of the {lacking} \
                 public JDK methods of it that the standard library lacks ends the lookup with an \
                 Error",
                java_name(&class)
            )
        }
        None => "the name of this lookup is not a constant where it is made, so every method that \
                 has a type some invokeExact has is kept, of each class that a call names"
            .to_owned(),
    })
}

/// Boxing, per-call regular expressions, per-call format strings and computed lookups, found in the IR before
/// optimization. No pass removes them, so each one written is one that runs.
pub(crate) fn written_features(ctx: &Context, lifted: &LiftedProgram) -> Vec<RawSite> {
    let mut sites = Vec::new();
    for func in functions(ctx, lifted) {
        let func_sym = func.get_symbol_name(ctx).to_string();
        let loops = Loops::of(ctx, func);
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            let depth = loops.depth(bb);
            for op in bb.deref(ctx).iter(ctx) {
                let Some((owner, name, descriptor)) = callee(ctx, op) else {
                    continue;
                };
                if brolga_frontend::handles::is_search_class(&owner) {
                    let reason = if brolga_frontend::handles::is_updater_search_class(&owner) {
                        "the class, field name or value class of this updater is computed, so the \
                         field is found when the program runs, and every field it could be loses \
                         what the build knows about it"
                    } else {
                        "the class, name or type of this lookup is computed, so the field is found \
                         when the program runs and each access through the handle is an interface \
                         call"
                    };
                    sites.push(RawSite {
                        kind: PerfKind::ComputedFieldLookup,
                        location: location_of(lifted, &func_sym, op),
                        loop_depth: depth,
                        reason: reason.to_owned(),
                        blocker: None,
                    });
                    continue;
                }
                if let Some(reason) = computed_lookup(lifted, &owner) {
                    sites.push(RawSite {
                        kind: PerfKind::ComputedLookup,
                        location: location_of(lifted, &func_sym, op),
                        loop_depth: depth,
                        reason,
                        blocker: None,
                    });
                    continue;
                }
                let Some(kind) = written_feature(&owner, &name, &descriptor) else {
                    continue;
                };
                if kind == PerfKind::Boxing && boxes_a_cached_constant(ctx, op, &owner) {
                    continue;
                }
                let call = format!(
                    "{}.{}",
                    java_name(&owner),
                    shown(&owner, &name, &descriptor).name
                );
                let reason = match kind {
                    PerfKind::Boxing => format!("boxing through {call}"),
                    PerfKind::RegexCompiledPerCall => {
                        format!("{call} compiles its regular expression on every call")
                    }
                    PerfKind::FormatParsedPerCall => {
                        format!("{call} parses its format string on every call")
                    }
                    other => panic!("{other:?} is not a written feature"),
                };
                sites.push(RawSite {
                    kind,
                    location: location_of(lifted, &func_sym, op),
                    loop_depth: depth,
                    reason,
                    blocker: None,
                });
            }
        }
    }
    sites
}

/// Whether `op` still checks its object operand for null in the final IR.
fn checks_null(ctx: &Context, op: Ptr<Operation>) -> bool {
    if let Some(o) = Operation::get_op::<JavaGetFieldOp>(op, ctx) {
        !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
        !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaArrayLengthOp>(op, ctx) {
        !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaArrayGetOp>(op, ctx) {
        !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaArraySetOp>(op, ctx) {
        !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
        op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
        op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx)
    } else if let Some(o) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
        o.checks_receiver_null(ctx)
    } else {
        false
    }
}

/// Whether `val` is defined outside `body`.
fn defined_outside(ctx: &Context, val: Value, body: &FxHashSet<Ptr<BasicBlock>>) -> bool {
    match unwrap_upcast(ctx, val).defining_entity() {
        DefiningEntity::Op(def) => def
            .deref(ctx)
            .get_parent_block()
            .is_none_or(|bb| !body.contains(&bb)),
        DefiningEntity::Block(bb) => !body.contains(&bb),
    }
}

/// The type-check target of an `instanceof` or `checkcast`.
fn type_check_target(ctx: &Context, op: Ptr<Operation>) -> Option<String> {
    if let Some(o) = Operation::get_op::<JavaCheckCastOp>(op, ctx) {
        Some(o.target(ctx))
    } else {
        Operation::get_op::<JavaInstanceOfOp>(op, ctx).map(|o| o.target(ctx))
    }
}

/// The findings the final IR holds: each op the optimizer left on a slow path, with the reason
/// the deciding pass recorded, and each feature the table lists.
pub(crate) fn final_findings(
    ctx: &Context,
    lifted: &LiftedProgram,
    log: &DecisionLog,
) -> Vec<RawSite> {
    let metadata = &lifted.metadata;
    let mut sites = Vec::new();
    for func in functions(ctx, lifted) {
        let func_sym = func.get_symbol_name(ctx).to_string();
        if log.gone.contains(&func_sym) {
            continue;
        }
        let loops = Loops::of(ctx, func);
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            let depth = loops.depth(bb);
            let in_loop = depth > 0;
            for op in bb.deref(ctx).iter(ctx) {
                if log.peeled.contains(&op) {
                    continue;
                }
                let mut push = |kind: PerfKind, reason: String, blocker: Option<Blocker>| {
                    sites.push(RawSite {
                        kind,
                        location: location_of(lifted, &func_sym, op),
                        loop_depth: depth,
                        reason,
                        blocker,
                    });
                };

                if let Some(new) = Operation::get_op::<JavaNewOp>(op, ctx) {
                    let class = new.class_name(ctx);
                    // A lambda class that captures nothing is allocated once, by its initializer.
                    let singleton = lifted.lambda_captures.get(&class) == Some(&0);
                    if !singleton
                        && let Some(record) = log.escape.get(&op)
                        && record.use_kind != EscapeUse::Thrown
                    {
                        let at = location_of(lifted, &func_sym, record.at);
                        let reason = format!(
                            "new {} is not scalar-replaced; one escaping use: it is {}{}",
                            java_name(&class),
                            record.use_kind,
                            short_site(&at, &location_of(lifted, &func_sym, op)),
                        );
                        push(
                            PerfKind::AllocationEscapes,
                            reason,
                            Some(Blocker::Escape {
                                use_kind: record.use_kind.clone(),
                                at,
                            }),
                        );
                    }
                }

                // A call to a step with no name is the library's own, with nothing to act on.
                if let Some((owner, name, descriptor)) = callee(ctx, op)
                    && let callee = shown(&owner, &name, &descriptor)
                    && !callee.name.is_empty()
                {
                    let call = callee.member(&java_name(callee.owner), "");
                    if Operation::is_op::<JavaInvokeInterfaceOp>(op, ctx) {
                        push(
                            PerfKind::InterfaceCall,
                            format!("interface call to {call}"),
                            None,
                        );
                    }
                    if in_loop
                        && let Some(
                            blocker @ (DevirtBlocker::SeveralTargets { .. }
                            | DevirtBlocker::ArrayReceiver { .. }),
                        ) = log.devirt.get(&op)
                    {
                        push(
                            PerfKind::CallNotDevirtualized,
                            format!("call to {call} stays dispatched: {blocker}"),
                            Some(Blocker::Devirt(blocker.clone())),
                        );
                    }
                    if in_loop && let Some(blocker) = log.inline.get(&op) {
                        push(
                            PerfKind::CallNotInlined,
                            format!("call to {call} is not inlined: {blocker}"),
                            Some(Blocker::Inline(blocker.clone())),
                        );
                    }
                }

                if let Some(target) = type_check_target(ctx, op)
                    && metadata.is_interface(&target)
                {
                    push(
                        PerfKind::InterfaceTypeCheck,
                        format!("type check against interface {}", java_name(&target)),
                        None,
                    );
                }

                if !in_loop {
                    continue;
                }
                let body = loops
                    .innermost(bb)
                    .expect("a block at loop depth above zero is in a loop");

                if checks_null(ctx, op) && defined_outside(ctx, op.deref(ctx).get_operand(0), body)
                {
                    push(
                        PerfKind::NullCheckInLoop,
                        "null check on every iteration: the value comes from before the loop, \
                         and nothing there proves it non-null"
                            .to_owned(),
                        Some(Blocker::NullBeforeLoop),
                    );
                }
                if let Some(&blocker @ BoundsBlocker::CounterNotComparedWithLength) =
                    log.bounds.get(&op)
                {
                    push(
                        PerfKind::BoundsCheckInLoop,
                        format!("bounds check on every iteration: {blocker}"),
                        Some(Blocker::Bounds(blocker)),
                    );
                }
                if let Some(set) = Operation::get_op::<JavaArraySetOp>(op, ctx)
                    && set.elem_kind(ctx) == ElemKind::Ref
                    && !set.is_store_safe(ctx)
                    && let Some(blocker) = log.store.get(&op)
                {
                    push(
                        PerfKind::StoreCheckInLoop,
                        format!("element type check on every store: {blocker}"),
                        Some(Blocker::Store(blocker.clone())),
                    );
                }
                if let Some(record) = log.load.get(&op) {
                    let at = location_of(lifted, &func_sym, record.at);
                    push(
                        PerfKind::RepeatedLoad,
                        format!(
                            "this load repeats an earlier load of the same location, and {} may \
                             change it{}",
                            record.killer,
                            short_site(&at, &location_of(lifted, &func_sym, op)),
                        ),
                        Some(Blocker::Load {
                            killer: record.killer.clone(),
                            at,
                        }),
                    );
                }
                if let Some(cast) = Operation::get_op::<JavaCheckCastOp>(op, ctx)
                    && let Some(blocker) = log.cast.get(&op)
                {
                    push(
                        PerfKind::CastInLoop,
                        format!(
                            "cast to {} checked on every iteration: {blocker}",
                            java_name(&cast.target(ctx))
                        ),
                        Some(Blocker::Cast(blocker.clone())),
                    );
                }
            }
        }
    }
    sites
}

/// Where `at` is, said from `from`: its line when both are in one method, nothing when that
/// line is unknown, and the full location otherwise.
fn short_site(at: &FindingLocation, from: &FindingLocation) -> String {
    let same_method = at.class == from.class
        && at.method_name == from.method_name
        && at.method_descriptor == from.method_descriptor;
    match (same_method, at.line) {
        (true, Some(line)) => format!(" at line {line}"),
        (true, None) => String::new(),
        (false, _) => format!(" at {at}"),
    }
}

fn package_of(class: &str) -> String {
    class
        .rsplit_once('/')
        .map_or_else(String::new, |(package, _)| package.to_owned())
}

/// Merges inlined copies of each site, lists program findings in full and library findings
/// by package, and counts `Unoptimized` sites by kind.
pub(crate) fn build_report(
    sites: Vec<RawSite>,
    mut is_library: impl FnMut(&str) -> bool,
) -> PerformanceReport {
    // One finding per source site and kind. Copies of an inlined site can have different
    // reasons, such as an allocation that escapes differently in each caller. The deepest copy
    // gives the reason, with ties broken by the reason's order.
    type Representative = (Reverse<u32>, Option<Blocker>, String);
    let mut merged: BTreeMap<(PerfKind, FindingLocation), (Representative, u32, usize)> =
        BTreeMap::new();
    for site in sites {
        let candidate = (Reverse(site.loop_depth), site.blocker, site.reason);
        match merged.entry((site.kind, site.location)) {
            Entry::Vacant(slot) => {
                slot.insert((candidate, site.loop_depth, 1));
            }
            Entry::Occupied(mut slot) => {
                let (representative, depth, copies) = slot.get_mut();
                *depth = (*depth).max(site.loop_depth);
                *copies += 1;
                if candidate < *representative {
                    *representative = candidate;
                }
            }
        }
    }

    let mut program_findings = Vec::new();
    let mut library: BTreeMap<(String, FindingCategory, PerfKind), usize> = BTreeMap::new();
    let mut demand: BTreeMap<PerfKind, (usize, usize)> = BTreeMap::new();
    for ((kind, location), ((_, blocker, reason), loop_depth, copies)) in merged {
        let category = kind.category();
        let in_library = is_library(&location.class);
        if category == FindingCategory::Unoptimized {
            let counts = demand.entry(kind).or_default();
            if in_library {
                counts.1 += 1;
            } else {
                counts.0 += 1;
            }
        }
        if in_library {
            *library
                .entry((package_of(&location.class), category, kind))
                .or_default() += 1;
        } else {
            program_findings.push(PerfFinding {
                category,
                kind,
                location,
                loop_depth,
                reason,
                blocker,
                copies,
            });
        }
    }
    program_findings.sort_by(|a, b| {
        Reverse(a.loop_depth)
            .cmp(&Reverse(b.loop_depth))
            .then_with(|| a.kind.cmp(&b.kind))
            .then_with(|| a.location.cmp(&b.location))
            .then_with(|| a.reason.cmp(&b.reason))
    });

    let mut library_summary: Vec<LibraryCount> = library
        .into_iter()
        .map(|((package, category, kind), sites)| LibraryCount {
            package,
            category,
            kind,
            sites,
        })
        .collect();
    library_summary.sort_by(|a, b| {
        a.package
            .cmp(&b.package)
            .then_with(|| b.sites.cmp(&a.sites))
            .then_with(|| a.kind.cmp(&b.kind))
    });

    let mut unoptimized_demand: Vec<Demand> = demand
        .into_iter()
        .map(|(kind, (program_sites, library_sites))| Demand {
            kind,
            program_sites,
            library_sites,
        })
        .collect();
    unoptimized_demand.sort_by_key(|d| (Reverse(d.program_sites + d.library_sites), d.kind));

    PerformanceReport {
        ordering: ORDERING,
        features: FEATURE_TABLE,
        program_findings,
        library_summary,
        unoptimized_demand,
    }
}

impl fmt::Display for PerfKind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{self:?}")
    }
}

impl PerformanceSection {
    pub(crate) fn format_text(&self, out: &mut String) {
        out.push_str("\nPerformance:\n");
        let report = match self {
            Self::NotRun {
                unsupported_findings,
            } => {
                let _ = writeln!(
                    out,
                    "  not run: the program has {unsupported_findings} Unsupported findings, so \
                     it cannot be optimized"
                );
                return;
            }
            Self::Analyzed(report) => report,
        };
        let _ = writeln!(out, "  {}", report.ordering);

        let _ = writeln!(
            out,
            "\nPerformance findings (program, {}):",
            report.program_findings.len()
        );
        if report.program_findings.is_empty() {
            out.push_str("  (none)\n");
        }
        for f in &report.program_findings {
            let _ = write!(
                out,
                "  [{}] {} depth {}: ",
                f.category, f.kind, f.loop_depth
            );
            let _ = write!(out, "{}: {}", f.location, f.reason);
            if f.copies > 1 {
                let _ = write!(out, " (runs in {} places after inlining)", f.copies);
            }
            out.push('\n');
        }

        if !report.library_summary.is_empty() {
            out.push_str("\nPerformance findings in the standard library (sites per package):\n");
            for row in &report.library_summary {
                let _ = writeln!(
                    out,
                    "  {}: [{}] {} {}",
                    java_name(&row.package),
                    row.category,
                    row.kind,
                    row.sites
                );
            }
        }

        if !report.unoptimized_demand.is_empty() {
            out.push_str("\nUnoptimized sites by kind (program + library):\n");
            for (idx, row) in report.unoptimized_demand.iter().enumerate() {
                let _ = writeln!(
                    out,
                    "  {}. {}: {} + {}",
                    idx + 1,
                    row.kind,
                    row.program_sites,
                    row.library_sites
                );
            }
        }

        out.push_str("\nFeature table:\n");
        for entry in report.features {
            let _ = writeln!(
                out,
                "  {} [{}]: {}",
                entry.kind, entry.category, entry.reason
            );
        }
    }
}
