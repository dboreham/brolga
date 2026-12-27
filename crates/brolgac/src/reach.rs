//! Reachability analysis: which methods, class initializers and instantiated classes can
//! execute, starting from the program's entry point.
//!
//! The analysis is Rapid Type Analysis over the lifted `java` module. A virtual or interface
//! call reaches, for every instantiated class that is a subtype of the call's receiver type, the
//! function in that class's vtable or itable slot, taken from the same `ProgramLayout` that
//! codegen emits. Calls are classified by `lowering::calls`, the same code lowering uses, so the
//! analysis follows exactly the edges lowering emits.
//!
//! Roots and implicit edges:
//! - the entry class's `main` method and the entry class's initialization;
//! - `System`'s initialization and its handler for uncaught exceptions, which the C-ABI `main`
//!   calls, and `System.in`, `out` and `err`, which the runtime writes;
//! - the `<clinit>` of every class that reachable code initializes, and of its superclasses
//!   and superinterfaces;
//! - classes whose objects the runtime creates (`BuiltinCore` and `BuiltinEmitted` classes,
//!   and `layout::RUNTIME_CLASSES`);
//! - the virtual calls that runtime functions make, listed in `brolga_rt::VIRTUAL_CALLBACKS`;
//! - every enum's `values()` for runtime functions in `brolga_rt::ENUM_VALUES_CALLERS`.
//!
//! A runtime function counts as called when reachable code calls it directly, or when a
//! dispatched call can select it from a vtable or itable entry of an instantiated class.
//!
//! A dispatched call that reaches an entry with no method to run (`ClassLayout::empty_slots`)
//! reaches the entry's stub, which is lifted then, or is a `MissingImplementation` finding when
//! a library supertype with methods takes part, or when the entry is a method the JDK's `Object`
//! declares and ours lacks. One that reaches a native method with no implementation is
//! a `NativeMethod` finding, as a direct call to it is in lowering. It sits on the call, or on
//! the native method when the call is in the class library.

use std::collections::{BTreeMap, BTreeSet};

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ClassInfo, ClassOrigin, EmptySlot, Finding, FindingKind, FindingLocation, FrontendError,
    LiftedProgram, MethodId, MethodInfo, ProgramMetadata, SlotError, is_library_class,
    java_dialect::{
        JavaCCallOp, JavaEnumLabelOp, JavaGetStaticOp, JavaInitClassOp, JavaInvokeInterfaceOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaNewOp, JavaPutStaticOp,
        JavaStaticFieldOp,
    },
    mangle_method_symbol,
    services::SERVICE_TABLE,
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
};

use crate::{
    class_init::{self, ClassInitPlan},
    execution::JavaThreads,
    layout::{Layouts, ProgramLayout, RUNTIME_CLASSES},
    lowering::calls::{
        CallTarget, CallableFuncs, classify_interface, classify_special, classify_static,
        classify_virtual, native_method,
    },
    lowering::{SYSTEM_STREAM_FIELDS, UNCAUGHT_HANDLER},
    platform::Platform,
    program_facts::{self, ProgramFact, ProgramFacts},
    shutdown, upcalls,
    why::{DispatchPair, EdgeKind, GraphNode, ReachGraph},
};

const CLS_OBJECT: &str = "java/lang/Object";
const CLS_SYSTEM: &str = "java/lang/System";
/// The library class through which a program opens libraries of C.
const NATIVE_LIBRARIES: &str = "brolga/internal/NativeLibraries";

/// What can execute in a program, from its entry point.
#[derive(Debug, Clone, Default)]
pub struct Reachability {
    /// Methods that can execute, by symbol. Every other concrete method is removed.
    pub methods: FxHashSet<String>,
    /// Classes whose initialization can run.
    pub initialized: FxHashSet<String>,
    /// Classes that can have instances.
    pub instantiated: FxHashSet<String>,
    /// Runtime functions that a reachable call selects from a vtable or itable entry. A table
    /// entry naming any other is never called through.
    pub dispatched_natives: FxHashSet<String>,
    /// Lowering does not check that a call through a table finds a method. Only a test sets this,
    /// when it breaks the analysis to see what the program does.
    pub unchecked_tables: bool,
    /// Static fields that can be read or written, by symbol. Every other static field is
    /// removed.
    pub static_fields: FxHashSet<String>,
    /// How each initialized class is initialized, filled in after pruning.
    pub class_init: ClassInitPlan,
    /// Entries with no method to run that reachable calls select, where the library may lack a
    /// method the JDK has. Each one stops a compile.
    pub findings: Vec<Finding>,
    /// `Cooperative` when the task runner is reachable: every way to start a task reaches it.
    pub java_threads: JavaThreads,
    /// The program facts that hold (see [`crate::program_facts`]).
    pub facts: ProgramFacts,
    /// Every edge the analysis followed, when [`analyze`] was asked to record them.
    pub graph: Option<ReachGraph>,
    /// Some reached code calls a C function or loads a library, whose constructors are C code too.
    /// The program then keeps stack for C on every thread.
    pub calls_c: bool,
}

/// A dispatched call: a vtable slot, or a slot of an interface's itable.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
enum DispatchSite {
    VTable {
        receiver: String,
        slot: usize,
    },
    ITable {
        interface: String,
        interface_id: u32,
        slot: usize,
    },
}

/// The `site_type` of a call on an array.
const ARRAY: &str = "[";

/// The type whose instances `site` can call. All arrays count as one type, because they are no
/// class of their own: a call on one selects from `Object`'s table.
fn site_type(site: &DispatchSite) -> &str {
    match site {
        DispatchSite::VTable { receiver, .. } if receiver.starts_with('[') => ARRAY,
        DispatchSite::VTable { receiver, .. } => receiver,
        DispatchSite::ITable { interface, .. } => interface,
    }
}

/// A node of the graph while it is recorded.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
enum RawNode {
    Root,
    Method(String),
    Initialized(String),
    Instantiated(String),
    Site(DispatchSite),
    /// An op of a reached function.
    Reference(String, Ptr<Operation>),
}

/// What reaches the next item: a recorded node, or the op being scanned, which becomes a node
/// only when it reaches something.
#[derive(Debug, Clone, Copy)]
enum Cause {
    Node(u32),
    Op(Ptr<Operation>),
    /// Dispatch: a site and an instantiated class, which the target needs both of.
    Pair {
        site: u32,
        instance: u32,
    },
}

/// The edges followed so far, and the cause of what is reached next.
#[derive(Default)]
struct EdgeLog {
    ids: FxHashMap<RawNode, u32>,
    nodes: Vec<RawNode>,
    edges: Vec<(u32, u32, EdgeKind)>,
    /// What dispatch reached.
    pairs: Vec<DispatchPair>,
    /// The functions with a branch on a fact, by symbol.
    fact_funcs: BTreeMap<String, FuncOp>,
    /// The first trigger reached of each fact that holds.
    triggers: Vec<(ProgramFact, u32)>,
    /// The method of each site the runtime calls through, as `class.name descriptor`.
    callbacks: FxHashMap<DispatchSite, String>,
    /// What the facts that finally hold mean for each reference, once reachability ends.
    arms: FactArms,
    /// The cause and kind of the edge to whatever is reached next. `None` between ops, so an
    /// item reached without a cause panics instead of going unrecorded.
    cause: Option<(Cause, EdgeKind)>,
}

impl EdgeLog {
    fn id(&mut self, node: RawNode) -> u32 {
        if let Some(&id) = self.ids.get(&node) {
            return id;
        }
        let id = u32::try_from(self.nodes.len()).expect("fewer than 2^32 graph nodes");
        self.nodes.push(node.clone());
        self.ids.insert(node, id);
        id
    }
}

/// Where the analysis starts. Edges out of runtime functions (`VIRTUAL_CALLBACKS`,
/// `ENUM_VALUES_CALLERS`) are followed when the runtime function is reached, not here.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Root {
    /// The runtime creates objects of this class.
    Instantiated(String),
    /// The C-ABI `main` runs this class's initialization at startup.
    Initialized(String),
    /// The C-ABI `main` calls this method.
    Method(String),
    /// The C-ABI `main` passes this static field's address to the runtime, which writes it.
    StaticField {
        owner: &'static str,
        name: &'static str,
        descriptor: &'static str,
    },
}

/// The classes the runtime creates objects of, which exist before any Java code runs.
fn runtime_roots(metadata: &ProgramMetadata) -> Vec<Root> {
    let mut roots: Vec<Root> = metadata
        .classes
        .iter()
        .filter(|c| c.origin != ClassOrigin::User && !c.is_interface && !c.is_abstract)
        .map(|c| Root::Instantiated(c.name.clone()))
        .collect();
    roots.extend(
        RUNTIME_CLASSES
            .iter()
            .filter(|(class, _)| metadata.get(class).is_some_and(|c| !c.is_interface))
            .map(|(class, _)| Root::Instantiated((*class).to_owned())),
    );
    roots
}

/// The methods the runtime or the C-ABI `main` calls with no call op in the program: the
/// uncaught-exception handler, the class-initialization helpers and, last, the entry point.
/// Class initializers run from initialization guards, and an enum's `values()` from
/// `ENUM_VALUES_CALLERS`; neither takes an argument.
pub(crate) fn runtime_called_methods(metadata: &ProgramMetadata) -> Vec<String> {
    let mut methods = Vec::new();
    if metadata.get(CLS_SYSTEM).is_some() {
        methods.push(mangle_method_symbol(
            CLS_SYSTEM,
            UNCAUGHT_HANDLER,
            "(Ljava/lang/Throwable;)V",
        ));
    }
    if metadata.get(class_init::HELPER_CLASS).is_some() {
        methods.extend(class_init::HELPERS.iter().map(|(name, descriptor)| {
            mangle_method_symbol(class_init::HELPER_CLASS, name, descriptor)
        }));
    }
    methods.push(metadata.entry_symbol.clone());
    methods
}

/// Every root of the analysis. Their order sets the order methods are lifted in.
fn roots(metadata: &ProgramMetadata) -> Vec<Root> {
    let mut roots = runtime_roots(metadata);
    let mut called = runtime_called_methods(metadata);
    let main = called
        .pop()
        .expect("the entry point is the last runtime-called method");
    if metadata.get(CLS_SYSTEM).is_some() {
        roots.push(Root::Initialized(CLS_SYSTEM.to_owned()));
        roots.extend(
            SYSTEM_STREAM_FIELDS
                .iter()
                .map(|&(name, descriptor)| Root::StaticField {
                    owner: CLS_SYSTEM,
                    name,
                    descriptor,
                }),
        );
    }
    roots.extend(called.into_iter().map(Root::Method));
    roots.push(Root::Initialized(metadata.entry_class.clone()));
    roots.push(Root::Method(main));
    roots
}

/// Analyzes `program` from its entry class's `main`. The body of each method is lifted when the
/// analysis first reaches it, unless `program` lifted it already, so an unreachable method is
/// never lifted. Methods that fail to lift count as defined, so a reachable one shows up in
/// `methods`.
///
/// The analysis is a fixed point over reachable methods, dispatch sites and instantiated
/// classes. Each method is scanned once, when it is first reached. Each new dispatch site is
/// matched against every instantiated class so far, and each newly instantiated class against
/// every dispatch site so far, so the work is bounded by the size of the reachable code plus
/// dispatch sites times instantiated classes.
///
/// A body is lifted for `platform`, the system the program is built for.
///
/// With `record`, it also keeps every edge it follows in [`Reachability::graph`], for `--why`
/// and `--size-drivers`.
pub(crate) fn analyze(
    ctx: &mut Context,
    program: &mut LiftedProgram,
    layout: &ProgramLayout,
    platform: &dyn Platform,
    record: bool,
) -> Result<Reachability, FrontendError> {
    program.metadata.composes_file_names = platform.composes_file_names();
    let roots = roots(&program.metadata);
    analyze_from(ctx, program, layout, roots, record)
}

fn analyze_from(
    ctx: &mut Context,
    program: &mut LiftedProgram,
    layout: &ProgramLayout,
    roots: Vec<Root>,
    record: bool,
) -> Result<Reachability, FrontendError> {
    assert!(
        !program.metadata.entry_class.is_empty(),
        "reachability needs an entry class"
    );
    let module_body = program.module.get_body(ctx, 0);
    let mut lifted: FxHashMap<String, FuncOp> = FxHashMap::default();
    for op_ptr in module_body.deref(ctx).iter(ctx) {
        if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
            lifted.insert(func.get_symbol_name(ctx).to_string(), func);
        }
    }
    let failed: FxHashSet<String> = program
        .lift_failures
        .iter()
        .map(|f| f.symbol.clone())
        .collect();
    let removed: FxHashSet<String> = FxHashSet::default();
    let (metadata, mut lifter) = program.body_lifter();

    let mut analysis = Analysis {
        metadata,
        layout: layout.view(metadata),
        funcs: CallableFuncs {
            defined: lifter.concrete_methods(),
            removed: &removed,
        },
        instances_by_type: FxHashMap::default(),
        sites_by_type: FxHashMap::default(),
        sites: Vec::new(),
        site_set: FxHashSet::default(),
        worklist: Vec::new(),
        stubs: FxHashMap::default(),
        current_func: String::new(),
        current_op: None,
        site_origins: FxHashMap::default(),
        entry_findings: Vec::new(),
        unbound_natives: FxHashSet::default(),
        deferred: Vec::new(),
        holding: ProgramFacts::default(),
        followed: ProgramFacts::default(),
        edges: record.then(|| {
            let mut log = EdgeLog::default();
            log.id(RawNode::Root);
            log
        }),
        result: Reachability::default(),
    };

    for root in roots {
        let entry = match &root {
            Root::Method(symbol) => *symbol == analysis.metadata.entry_symbol,
            Root::Initialized(class) => *class == analysis.metadata.entry_class,
            Root::Instantiated(_) | Root::StaticField { .. } => false,
        };
        let kind = if entry {
            EdgeKind::Main
        } else {
            EdgeKind::RuntimeRoot
        };
        let before = analysis.set_cause(|| RawNode::Root, kind);
        match root {
            Root::Instantiated(class) => analysis.instantiate(&class),
            Root::Initialized(class) => analysis.initialize(&class),
            Root::Method(symbol) => analysis.reach(&symbol),
            Root::StaticField {
                owner,
                name,
                descriptor,
            } => analysis.access_static_field(owner, name, descriptor),
        }
        analysis.restore_cause(before);
    }
    loop {
        while let Some(symbol) = analysis.worklist.pop() {
            let func = match lifted.get(&symbol) {
                Some(&func) => Some(func),
                None if failed.contains(&symbol) => None,
                None => match analysis.stubs.get(&symbol) {
                    Some(slot) => Some(lifter.lift_empty_slot(ctx, slot)),
                    None => lifter.lift(ctx, &symbol)?,
                },
            };
            if let Some(func) = func {
                analysis.scan(ctx, func);
            }
        }
        // A fact's arms run once one of its triggers is reached. Each fact starts to hold at
        // most once, so the analysis runs at most one round more than there are facts.
        let new = analysis.holding.without(analysis.followed);
        if new.is_empty() {
            break;
        }
        analysis.follow_arms(ctx, new);
    }
    let Analysis {
        mut result,
        entry_findings,
        holding,
        edges,
        sites,
        ..
    } = analysis;
    // A folded query must agree with the final method set, including late discoveries.
    for fact in ProgramFact::ALL {
        assert_eq!(
            holding.holds(fact),
            fact.triggers().iter().any(|s| result.methods.contains(s)),
            "a program fact disagrees with its reachable sources: {fact:?}"
        );
    }
    result.facts = holding;
    if let Some(mut log) = edges {
        mark_fact_arms(ctx, &mut log, holding);
        // Every item reachability added has a node, and every node a path from the root.
        let missing: Vec<RawNode> = (result.methods.iter().cloned().map(RawNode::Method))
            .chain(result.initialized.iter().cloned().map(RawNode::Initialized))
            .chain(
                result
                    .instantiated
                    .iter()
                    .cloned()
                    .map(RawNode::Instantiated),
            )
            .chain(sites.into_iter().map(RawNode::Site))
            .filter(|node| !log.ids.contains_key(node))
            .collect();
        assert!(
            missing.is_empty(),
            "reachability reached items it recorded no node for: {missing:?}"
        );
        let graph = finish_graph(ctx, program, log);
        let unrooted = graph.unrooted();
        assert!(
            unrooted.is_empty(),
            "reachability reached items without recording why: {unrooted:?}"
        );
        result.graph = Some(graph);
    }
    result.java_threads = if result
        .methods
        .contains(crate::tasks::RUNNER_SYMBOL.as_str())
    {
        JavaThreads::Cooperative
    } else {
        JavaThreads::One
    };
    for (kind, (symbol, op)) in entry_findings {
        let method = &program.func_methods[&symbol];
        let call =
            FindingLocation::from_method_site(method, program.op_locations.get(&op).copied());
        result
            .findings
            .push(entry_finding(kind, call, is_library_class(&method.class)));
    }
    Ok(result)
}

/// How the arms of fact branches bear on the references in them, once the facts are known.
#[derive(Debug, Default)]
struct FactArms {
    /// References in arms that pruning removes, as the facts that hold fold their branches.
    pruned: FxHashSet<u32>,
    /// References that run only once a fact holds, with the node of the fact's first trigger.
    needs: FxHashMap<u32, u32>,
}

/// The blocks of `func` that run when `facts` hold, with each fact branch folded to the arm
/// pruning keeps ([`program_facts::taken_arm`]).
fn blocks_when(ctx: &Context, func: FuncOp, facts: ProgramFacts) -> FxHashSet<Ptr<BasicBlock>> {
    let entry = func.get_entry_block(ctx);
    let mut seen = FxHashSet::from_iter([entry]);
    let mut stack = vec![entry];
    while let Some(block) = stack.pop() {
        let only = program_facts::fact_successor(ctx, block)
            .map(|(fact, held)| program_facts::taken_arm(fact, held, facts));
        for (i, succ) in block.deref(ctx).succs(ctx).into_iter().enumerate() {
            if only.is_none_or(|only| only == i) && seen.insert(succ) {
                stack.push(succ);
            }
        }
    }
    seen
}

/// Marks each recorded reference in a fact's arm: pruned when pruning removes its arm, and
/// needing the fact when its arm runs only once the fact holds.
fn mark_fact_arms(ctx: &Context, log: &mut EdgeLog, holding: ProgramFacts) {
    let mut pruned = FxHashSet::default();
    let mut needs: FxHashMap<Ptr<BasicBlock>, u32> = FxHashMap::default();
    for &func in log.fact_funcs.values() {
        let survive = blocks_when(ctx, func, holding);
        let all: Vec<Ptr<BasicBlock>> = func.get_region(ctx).deref(ctx).iter(ctx).collect();
        pruned.extend(all.into_iter().filter(|bb| !survive.contains(bb)));
        for &(fact, trigger) in &log.triggers {
            let without = blocks_when(ctx, func, holding.without(ProgramFacts::only(fact)));
            for &block in survive.difference(&without) {
                needs.entry(block).or_insert(trigger);
            }
        }
    }
    let mut arms = FactArms::default();
    for (id, node) in log.nodes.iter().enumerate() {
        let RawNode::Reference(_, op) = node else {
            continue;
        };
        let Some(block) = op.deref(ctx).get_parent_block() else {
            continue;
        };
        let id = u32::try_from(id).expect("fewer than 2^32 graph nodes");
        if pruned.contains(&block) {
            arms.pruned.insert(id);
        } else if let Some(&trigger) = needs.get(&block) {
            arms.needs.insert(id, trigger);
        }
    }
    log.arms = arms;
}

/// The recorded graph with each method, site and op named for output.
fn finish_graph(ctx: &Context, program: &LiftedProgram, log: EdgeLog) -> ReachGraph {
    // A lambda class's functions map to the method of the site in `func_methods`, for
    // locations; a chain names them as the lambda class's own methods instead.
    let mut lambdas = BTreeMap::new();
    let mut lambda_methods = FxHashMap::default();
    for lambda in program.lambdas() {
        let class = &lambda.class_name;
        lambdas.insert(
            class.clone(),
            shown_member(
                &lambda.impl_owner,
                &lambda.impl_name,
                &lambda.impl_descriptor,
            ),
        );
        let methods = program.metadata.get(class).into_iter().flat_map(|info| {
            info.methods
                .iter()
                .map(|m| (m.symbol.clone(), m.name.clone(), m.descriptor.clone()))
        });
        let clinit = (
            lambda.clinit_symbol(),
            "<clinit>".to_owned(),
            "()V".to_owned(),
        );
        for (symbol, name, descriptor) in methods.chain([clinit]) {
            lambda_methods.insert(
                symbol,
                MethodId {
                    class: class.clone(),
                    name,
                    descriptor,
                },
            );
        }
    }
    let nodes = log
        .nodes
        .into_iter()
        .map(|node| match node {
            RawNode::Root => GraphNode::Root,
            RawNode::Method(symbol) => GraphNode::Method {
                method: lambda_methods
                    .get(&symbol)
                    .or_else(|| program.func_methods.get(&symbol))
                    .cloned(),
                symbol,
            },
            RawNode::Initialized(class) => GraphNode::Initialized(class),
            RawNode::Instantiated(class) => GraphNode::Instantiated(class),
            RawNode::Site(site) => {
                let method = log.callbacks.get(&site).cloned();
                match site {
                    DispatchSite::VTable { receiver, slot } => GraphNode::Site {
                        owner: receiver,
                        slot,
                        method,
                    },
                    DispatchSite::ITable {
                        interface, slot, ..
                    } => GraphNode::Site {
                        owner: interface,
                        slot,
                        method,
                    },
                }
            }
            RawNode::Reference(symbol, op) => {
                let method = &program.func_methods[&symbol];
                GraphNode::Reference {
                    location: FindingLocation::from_method_site(
                        method,
                        program.op_locations.get(&op).copied(),
                    ),
                    callee: referenced(ctx, op),
                }
            }
        })
        .collect();
    ReachGraph {
        nodes,
        edges: log.edges,
        pairs: log.pairs,
        lambdas,
        pruned: log.arms.pruned.into_iter().collect(),
        needs_fact: log.arms.needs.into_iter().collect(),
    }
}

/// `owner.name` with its descriptor, as a report names the method.
fn shown_member(owner: &str, name: &str, descriptor: &str) -> String {
    let shown = shown(owner, name, descriptor);
    shown.member(shown.owner, &shown.descriptor)
}

/// What an op names: the method it calls, the class it creates or initializes, or the field.
fn referenced(ctx: &Context, op: Ptr<Operation>) -> String {
    let member =
        |owner: String, name: String, descriptor: String| shown_member(&owner, &name, &descriptor);
    if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
        member(call.owner(ctx), call.name(ctx), call.descriptor(ctx))
    } else if let Some(call) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
        member(call.owner(ctx), call.name(ctx), call.descriptor(ctx))
    } else if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
        member(call.owner(ctx), call.name(ctx), call.descriptor(ctx))
    } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
        member(call.owner(ctx), call.name(ctx), call.descriptor(ctx))
    } else if let Some(new) = Operation::get_op::<JavaNewOp>(op, ctx) {
        format!("new {}", new.class_name(ctx))
    } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
        format!("initialize {}", guard.class_name(ctx))
    } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(op, ctx) {
        format!("{}.{}", label.class_name(ctx), label.name(ctx))
    } else if let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) {
        format!("{}.{}", get.owner(ctx), get.name(ctx))
    } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
        format!("{}.{}", put.owner(ctx), put.name(ctx))
    } else {
        String::new()
    }
}

/// The finding about the entry that `call` dispatches to. A native method that the class library
/// calls is reported on the method itself, because that is the code the user can change.
fn entry_finding(kind: FindingKind, call: FindingLocation, from_library: bool) -> Finding {
    let location = match &kind {
        FindingKind::NativeMethod {
            owner,
            name,
            descriptor,
        } if from_library => FindingLocation {
            class: owner.clone(),
            method_name: name.clone(),
            method_descriptor: descriptor.clone(),
            bytecode_offset: None,
            line: None,
        },
        _ => call,
    };
    Finding::unsupported(kind, location)
}

/// A table slot a dispatched call reads, whatever the receiver's static type.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
enum TableSlot {
    VTable(usize),
    ITable { interface_id: u32, slot: usize },
}

/// The calls that can dispatch to a native method, for a check with no entry point. Without one,
/// every concrete class counts as instantiated, and so does an abstract class that none of them
/// extends, since a class from outside the input may.
pub(crate) fn native_dispatch_findings(
    ctx: &Context,
    program: &LiftedProgram,
    layout: &ProgramLayout,
    is_library: impl Fn(&str) -> bool,
) -> Vec<Finding> {
    let metadata = &program.metadata;
    let natives: FxHashMap<&str, FindingKind> = metadata
        .classes
        .iter()
        .flat_map(|class| {
            class
                .methods
                .iter()
                .filter_map(|method| Some((method.symbol.as_str(), native_method(class, method)?)))
        })
        .collect();
    if natives.is_empty() {
        return Vec::new();
    }
    let layout = layout.view(metadata);
    // The superclasses of the concrete classes.
    let mut extended: FxHashSet<&str> = FxHashSet::default();
    for class in &metadata.classes {
        if class.is_interface || class.is_abstract {
            continue;
        }
        let mut above = class.super_name.as_deref();
        while let Some(name) = above
            && extended.insert(name)
        {
            above = metadata.get(name).and_then(|c| c.super_name.as_deref());
        }
    }
    // For each slot that selects a native method in some class, those classes.
    let mut selecting: FxHashMap<TableSlot, Vec<(&str, &FindingKind)>> = FxHashMap::default();
    for class in &metadata.classes {
        if class.is_interface || (class.is_abstract && extended.contains(class.name.as_str())) {
            continue;
        }
        let Some(tables) = layout.class(&class.name) else {
            continue;
        };
        let vtable = tables
            .vtable
            .iter()
            .enumerate()
            .filter_map(|(slot, entry)| {
                Some((TableSlot::VTable(slot), entry.impl_symbol.as_deref()?))
            });
        let itables = tables.itables.iter().flat_map(|table| {
            table
                .methods
                .iter()
                .enumerate()
                .filter_map(|(slot, entry)| {
                    let (symbol, _) = entry.as_ref()?;
                    let key = TableSlot::ITable {
                        interface_id: table.interface_id,
                        slot,
                    };
                    Some((key, symbol.as_str()))
                })
        });
        for (slot, symbol) in vtable.chain(itables) {
            if let Some(kind) = natives.get(symbol) {
                selecting.entry(slot).or_default().push((&class.name, kind));
            }
        }
    }

    let funcs = CallableFuncs {
        defined: program.concrete_methods(),
        removed: &FxHashSet::<String>::default(),
    };
    let mut findings = Vec::new();
    for top in program.module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(top, ctx) else {
            continue;
        };
        let symbol = func.get_symbol_name(ctx).to_string();
        let caller = &program.func_methods[&symbol];
        for block in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in block.deref(ctx).iter(ctx) {
                let target = if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
                    let (owner, name) = (call.owner(ctx), call.name(ctx));
                    classify_virtual(
                        metadata,
                        layout,
                        &funcs,
                        &owner,
                        &name,
                        &call.descriptor(ctx),
                    )
                } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
                    let (owner, name) = (call.owner(ctx), call.name(ctx));
                    let descriptor = call.descriptor(ctx);
                    classify_interface(metadata, layout, &funcs, &owner, &name, &descriptor)
                } else {
                    continue;
                };
                let (receiver, slot) = match target {
                    CallTarget::VTable { receiver, slot } => (receiver, TableSlot::VTable(slot)),
                    CallTarget::ITable {
                        interface,
                        interface_id,
                        slot,
                    } => (interface, TableSlot::ITable { interface_id, slot }),
                    _ => continue,
                };
                for &(class, kind) in selecting.get(&slot).into_iter().flatten() {
                    if metadata.is_subtype(class, &receiver) {
                        let method = program.op_methods.get(&op).unwrap_or(caller);
                        let site = program.op_locations.get(&op).copied();
                        findings.push(entry_finding(
                            kind.clone(),
                            FindingLocation::from_method_site(method, site),
                            is_library(&method.class),
                        ));
                    }
                }
            }
        }
    }
    findings
}

/// The method of `class` or a superclass whose function symbol is `symbol`, with its declarer.
fn chain_method<'m>(
    metadata: &'m ProgramMetadata,
    class: &str,
    symbol: &str,
) -> Option<(&'m ClassInfo, &'m MethodInfo)> {
    let mut cur = metadata.get(class);
    while let Some(info) = cur {
        if let Some(method) = info.methods.iter().find(|m| m.symbol == symbol) {
            return Some((info, method));
        }
        cur = info.super_name.as_deref().and_then(|s| metadata.get(s));
    }
    None
}

/// Erases every lifted function the analysis did not reach, and every static field no reached
/// code or runtime root accesses, from `program`'s module. In each function it keeps, every
/// branch on a program fact becomes a jump to the arm of its answer.
pub fn prune(ctx: &mut Context, program: &LiftedProgram, reach: &Reachability) {
    let module_body = program.module.get_body(ctx, 0);
    let ops: Vec<Ptr<Operation>> = module_body.deref(ctx).iter(ctx).collect();
    for op_ptr in ops {
        let kept = if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
            let kept = reach
                .methods
                .contains(&func.get_symbol_name(ctx).to_string());
            if kept {
                program_facts::fold(ctx, func, reach.facts);
            }
            kept
        } else if let Some(field) = Operation::get_op::<JavaStaticFieldOp>(op_ptr, ctx) {
            reach.static_fields.contains(&field.symbol(ctx))
        } else {
            continue;
        };
        if !kept {
            Operation::erase(op_ptr, ctx);
        }
    }
}

struct Analysis<'a> {
    metadata: &'a ProgramMetadata,
    layout: Layouts<'a>,
    funcs: CallableFuncs<'a>,
    /// The instantiated classes whose objects a call on a type can meet, by `site_type`.
    instances_by_type: FxHashMap<String, BTreeSet<String>>,
    /// The places in `sites` of the calls on a type, by `site_type`.
    sites_by_type: FxHashMap<String, Vec<usize>>,
    sites: Vec<DispatchSite>,
    site_set: FxHashSet<DispatchSite>,
    worklist: Vec<String>,
    /// The stubs of empty entries that dispatch reaches, by symbol.
    stubs: FxHashMap<String, EmptySlot>,
    /// The function being scanned, and its op being scanned.
    current_func: String,
    current_op: Option<Ptr<Operation>>,
    /// The call that added each dispatch site. Every site comes from a scanned call, or from a
    /// runtime function a scanned call reaches.
    site_origins: FxHashMap<DispatchSite, (String, Ptr<Operation>)>,
    /// Findings about the entries dispatched calls reach, each with the first call that
    /// reaches it.
    entry_findings: Vec<(FindingKind, (String, Ptr<Operation>))>,
    /// The native methods with no implementation that a dispatched call reaches.
    unbound_natives: FxHashSet<String>,
    /// Functions with a branch on a fact whose arm for the fact holding was not scanned, each
    /// with the blocks that were.
    deferred: Vec<(FuncOp, FxHashSet<Ptr<BasicBlock>>)>,
    /// The facts one of whose triggers is reached.
    holding: ProgramFacts,
    /// The facts whose arms reachability follows: those that held when the worklist last emptied.
    followed: ProgramFacts,
    /// The edges followed, when they are recorded.
    edges: Option<EdgeLog>,
    result: Reachability,
}

impl Analysis<'_> {
    /// Records the edge from the current cause to `to`, when edges are recorded.
    fn record(&mut self, to: impl FnOnce() -> RawNode) {
        if let Some(log) = &mut self.edges {
            let (cause, kind) = log
                .cause
                .expect("every item is reached with a cause while edges are recorded");
            let from = match cause {
                Cause::Pair { site, instance } => {
                    let target = log.id(to());
                    log.pairs.push(DispatchPair {
                        site,
                        instance,
                        target,
                        kind,
                    });
                    return;
                }
                Cause::Node(id) => id,
                Cause::Op(op) => {
                    let func = log.id(RawNode::Method(self.current_func.clone()));
                    let reference = log.id(RawNode::Reference(self.current_func.clone(), op));
                    log.edges.push((func, reference, EdgeKind::Body));
                    log.cause = Some((Cause::Node(reference), kind));
                    reference
                }
            };
            let to = log.id(to());
            log.edges.push((from, to, kind));
        }
    }

    /// Makes `from` the cause of what is reached next, by `kind`, and returns the cause to
    /// restore after.
    fn set_cause(
        &mut self,
        from: impl FnOnce() -> RawNode,
        kind: EdgeKind,
    ) -> Option<(Cause, EdgeKind)> {
        let log = self.edges.as_mut()?;
        let id = log.id(from());
        log.cause.replace((Cause::Node(id), kind))
    }

    /// Makes the pair of `site` and `class`'s instantiation the cause of what is reached next.
    fn set_pair_cause(
        &mut self,
        site: &DispatchSite,
        class: &str,
        kind: EdgeKind,
    ) -> Option<(Cause, EdgeKind)> {
        let log = self.edges.as_mut()?;
        let site = log.id(RawNode::Site(site.clone()));
        let instance = log.id(RawNode::Instantiated(class.to_owned()));
        log.cause.replace((Cause::Pair { site, instance }, kind))
    }

    fn restore_cause(&mut self, before: Option<(Cause, EdgeKind)>) {
        if let Some(log) = &mut self.edges {
            log.cause = before;
        }
    }

    /// Changes the kind of the current cause, as an op's kind becomes known.
    fn set_cause_kind(&mut self, kind: EdgeKind) {
        if let Some((_, k)) = self.edges.as_mut().and_then(|log| log.cause.as_mut()) {
            *k = kind;
        }
    }

    /// Follows the arms of the facts `new`, which have started to hold: scans what the deferred
    /// functions skipped, deferring again what an arm of a fact that does not hold yet skips.
    fn follow_arms(&mut self, ctx: &Context, new: ProgramFacts) {
        for fact in ProgramFact::ALL {
            if new.holds(fact) {
                self.followed.insert(fact);
            }
        }
        for (func, scanned) in std::mem::take(&mut self.deferred) {
            self.scan_blocks(ctx, func, scanned);
        }
    }

    fn reach(&mut self, symbol: &str) {
        assert!(
            self.funcs.defined.contains(symbol),
            "reachability reached `{symbol}`, which is not a concrete method"
        );
        self.record(|| RawNode::Method(symbol.to_owned()));
        if self.result.methods.insert(symbol.to_owned()) {
            self.worklist.push(symbol.to_owned());
            let before = self.set_cause(
                || RawNode::Method(symbol.to_owned()),
                EdgeKind::Registration,
            );
            // The runtime calls the method that runs callbacks, in a program that makes stubs.
            if symbol == *upcalls::OPEN_SYMBOL {
                self.reach(&upcalls::RUN_SYMBOL);
            }
            // The runtime calls the hooks' runner, in a program that can register a hook.
            if symbol == *shutdown::ADD_SYMBOL || symbol == *shutdown::AT_END_SYMBOL {
                self.reach(&shutdown::RUNNER_SYMBOL);
            }
            if symbol == *shutdown::DELETE_ADD_SYMBOL {
                self.reach(&shutdown::RUNNER_SYMBOL);
                self.reach(&crate::tasks::RUNNER_SYMBOL);
            }
            // The runtime calls the task runner, in a program that can start a task, observe
            // who holds a monitor or register a hook.
            if crate::tasks::RUNNER_CALLERS.iter().any(|s| s == symbol) {
                self.reach(&crate::tasks::RUNNER_SYMBOL);
            }
            // `main` ends its `Thread` in a program with tasks.
            if symbol == *crate::tasks::RUNNER_SYMBOL {
                self.reach(&crate::tasks::MAIN_ENDED_SYMBOL);
            }
            self.restore_cause(before);
            for fact in ProgramFact::ALL {
                if fact.triggers().iter().any(|s| s == symbol) {
                    if let Some(log) = &mut self.edges
                        && !self.holding.holds(fact)
                    {
                        let trigger = log.id(RawNode::Method(symbol.to_owned()));
                        log.triggers.push((fact, trigger));
                    }
                    self.holding.insert(fact);
                }
            }
        }
    }

    /// Marks `class` initialized, with what the JVM initializes before it (JVMS §5.5): for a
    /// class, its superclass and every superinterface that declares a non-abstract, non-static
    /// method. Initializing an interface initializes nothing else.
    fn initialize(&mut self, class: &str) {
        self.record(|| RawNode::Initialized(class.to_owned()));
        if !self.result.initialized.insert(class.to_owned()) {
            return;
        }
        let Some(info) = self.metadata.get(class) else {
            return;
        };
        let before = self.set_cause(
            || RawNode::Initialized(class.to_owned()),
            EdgeKind::ClassInitializer,
        );
        if let Some(clinit) = &info.clinit_symbol {
            self.reach(clinit);
        }
        if info.is_interface {
            self.restore_cause(before);
            return;
        }
        let mut supertypes: Vec<String> = info.super_name.iter().cloned().collect();
        supertypes.extend(
            self.metadata
                .transitive_interfaces(class)
                .into_iter()
                .filter(|iface| {
                    self.metadata
                        .get(iface)
                        .is_some_and(|i| i.methods.iter().any(|m| !m.is_abstract && !m.is_static))
                }),
        );
        for class in supertypes {
            self.initialize(&class);
        }
        self.restore_cause(before);
    }

    fn instantiate(&mut self, class: &str) {
        self.record(|| RawNode::Instantiated(class.to_owned()));
        if !self.result.instantiated.insert(class.to_owned()) {
            return;
        }
        let types = self.types_of(class);
        let mut places: Vec<usize> = types
            .iter()
            .filter_map(|name| self.sites_by_type.get(name))
            .flatten()
            .copied()
            .collect();
        places.sort_unstable();
        for name in types {
            self.instances_by_type
                .entry(name)
                .or_default()
                .insert(class.to_owned());
        }
        for place in places {
            let site = self.sites[place].clone();
            self.dispatch(class, &site);
        }
    }

    fn add_site(&mut self, site: DispatchSite) {
        self.record(|| RawNode::Site(site.clone()));
        if !self.site_set.insert(site.clone()) {
            return;
        }
        let place = self.sites.len();
        self.sites.push(site.clone());
        self.sites_by_type
            .entry(site_type(&site).to_owned())
            .or_default()
            .push(place);
        let op = self
            .current_op
            .expect("dispatch sites are added while a call is scanned");
        let origin = (self.current_func.clone(), op);
        self.site_origins.insert(site.clone(), origin);
        let classes = self
            .instances_by_type
            .get(site_type(&site))
            .cloned()
            .unwrap_or_default();
        for class in classes {
            self.dispatch(&class, &site);
        }
    }

    /// Reaches the function that `site` calls on an instance of exactly `class`, which is one of
    /// `instances_by_type` for the site.
    fn dispatch(&mut self, class: &str, site: &DispatchSite) {
        let entry = match site {
            DispatchSite::VTable { slot, .. } => {
                let entry = &self.class_layout(class).vtable[*slot];
                entry.impl_symbol.clone().map(|s| (s, entry.is_runtime))
            }
            DispatchSite::ITable {
                interface,
                interface_id,
                slot,
            } => {
                let itable = self
                    .class_layout(class)
                    .itables
                    .iter()
                    .find(|t| t.interface_id == *interface_id)
                    .unwrap_or_else(|| panic!("{class} implements {interface} without an itable"));
                itable.methods[*slot].clone()
            }
        };
        let kind = match site {
            DispatchSite::VTable { .. } => EdgeKind::VirtualTarget,
            DispatchSite::ITable { .. } => EdgeKind::InterfaceTarget,
        };
        match entry {
            Some((symbol, false)) => {
                let before = self.set_pair_cause(site, class, kind);
                if self.funcs.defined.contains(&symbol) {
                    self.reach(&symbol);
                } else {
                    self.reach_stub(class, &symbol, site);
                }
                self.restore_cause(before);
            }
            Some((symbol, true)) => {
                self.result.dispatched_natives.insert(symbol.clone());
                let before = self.set_pair_cause(site, class, EdgeKind::RuntimeCallback);
                self.runtime_callbacks(&symbol);
                self.restore_cause(before);
            }
            None => {}
        }
    }

    /// Reaches the stub `symbol` of an entry of `class`, which `site` calls, and records a
    /// finding when the entry selects no method and the library may lack the one it is missing.
    /// An entry that selects a native method with no implementation is a finding instead.
    fn reach_stub(&mut self, class: &str, symbol: &str, site: &DispatchSite) {
        self.record(|| RawNode::Method(symbol.to_owned()));
        if self.result.methods.contains(symbol) || self.unbound_natives.contains(symbol) {
            return;
        }
        if let Some((declarer, method)) = chain_method(self.metadata, class, symbol)
            && let Some(kind) = native_method(declarer, method)
        {
            self.entry_findings
                .push((kind, self.site_origins[site].clone()));
            self.unbound_natives.insert(symbol.to_owned());
            return;
        }
        let slot = self
            .class_layout(class)
            .empty_slots
            .iter()
            .find(|s| s.symbol == symbol)
            .unwrap_or_else(|| {
                panic!("{class}'s table names `{symbol}`, which is no method or stub")
            })
            .clone();
        // An access stub's selected method exists, so nothing is missing from the library. The
        // JDK's `Object` declares methods ours lacks, and selection there would run them.
        let info = &self.metadata.classes[self.metadata.class_index[class]];
        if slot.error != SlotError::IllegalAccess
            && (self.metadata.library_may_implement(info)
                || crate::unthrown::object_member_missing_here(&slot.name, &slot.descriptor))
        {
            let kind = FindingKind::MissingImplementation {
                class: slot.class.clone(),
                owner: slot.resolved.clone(),
                name: slot.name.clone(),
                descriptor: slot.descriptor.clone(),
            };
            self.entry_findings
                .push((kind, self.site_origins[site].clone()));
        }
        self.result.methods.insert(symbol.to_owned());
        self.worklist.push(symbol.to_owned());
        self.stubs.insert(symbol.to_owned(), slot);
    }

    fn class_layout(&self, class: &str) -> &crate::layout::ClassLayout {
        self.layout
            .class(class)
            .unwrap_or_else(|| panic!("instantiated class {class} has no layout"))
    }

    /// The types a call may name to meet an object of `class`, as `site_type` gives them.
    fn types_of(&self, class: &str) -> FxHashSet<String> {
        let mut all = FxHashSet::from_iter([class.to_owned(), CLS_OBJECT.to_owned()]);
        if class == CLS_OBJECT {
            all.insert(ARRAY.to_owned());
        }
        let mut stack = vec![class.to_owned()];
        while let Some(name) = stack.pop() {
            let Some(info) = self.metadata.get(&name) else {
                continue;
            };
            for next in info.super_name.iter().chain(&info.interfaces) {
                if all.insert(next.clone()) {
                    stack.push(next.clone());
                }
            }
        }
        all
    }

    fn follow(&mut self, target: CallTarget) {
        match target {
            CallTarget::Direct(symbol) => self.reach(&symbol),
            CallTarget::Runtime(symbol) => {
                self.set_cause_kind(EdgeKind::RuntimeCallback);
                self.runtime_callbacks(symbol);
            }
            CallTarget::ExceptionInit(init) => {
                self.set_cause_kind(EdgeKind::RuntimeCallback);
                self.runtime_callbacks(init.runtime_sym);
            }
            CallTarget::VTable { receiver, slot } => {
                self.add_site(DispatchSite::VTable { receiver, slot });
            }
            CallTarget::ITable {
                interface,
                interface_id,
                slot,
            } => self.add_site(DispatchSite::ITable {
                interface,
                interface_id,
                slot,
            }),
            CallTarget::Inline(_)
            | CallTarget::Erased
            | CallTarget::CurrentThread
            | CallTarget::Unresolved(_) => {}
        }
    }

    /// Adds the Java code that the runtime function `symbol` calls back into.
    fn runtime_callbacks(&mut self, symbol: &str) {
        for callback in brolga_rt::VIRTUAL_CALLBACKS
            .iter()
            .filter(|c| c.caller == symbol)
        {
            let slot = self
                .layout
                .vtable_slot(callback.receiver, callback.name, callback.descriptor)
                .unwrap_or_else(|| panic!("{} has no {} slot", callback.receiver, callback.name));
            assert_eq!(
                slot, callback.slot,
                "the runtime calls {}.{} through slot {}, but the layout puts it in {slot}",
                callback.receiver, callback.name, callback.slot
            );
            let site = DispatchSite::VTable {
                receiver: callback.receiver.to_owned(),
                slot,
            };
            if let Some(log) = &mut self.edges {
                log.callbacks.insert(
                    site.clone(),
                    shown_member(callback.receiver, callback.name, callback.descriptor),
                );
            }
            self.add_site(site);
        }
        if brolga_rt::ENUM_VALUES_CALLERS.contains(&symbol) {
            let values: Vec<String> = self
                .metadata
                .classes
                .iter()
                .filter(|c| c.super_name.as_deref() == Some("java/lang/Enum"))
                .map(|c| {
                    let desc = format!("()[L{};", c.name);
                    mangle_method_symbol(&c.name, "values", &desc)
                })
                .filter(|s| self.funcs.defined.contains(s))
                .collect();
            for symbol in values {
                self.reach(&symbol);
            }
        }
    }

    /// Scans the blocks of `func` that can run. Until a fact holds, the arm a branch on it takes
    /// when it holds does not count; once it does, the blocks skipped here are scanned (see
    /// [`Self::follow_arms`]).
    fn scan(&mut self, ctx: &Context, func: FuncOp) {
        self.scan_blocks(ctx, func, FxHashSet::default());
    }

    /// Scans the blocks of `func` that can run and are not in `scanned`.
    fn scan_blocks(
        &mut self,
        ctx: &Context,
        func: FuncOp,
        mut scanned: FxHashSet<Ptr<BasicBlock>>,
    ) {
        self.current_func = func.get_symbol_name(ctx).to_string();
        let entry = func.get_entry_block(ctx);
        let mut order = vec![entry];
        let mut seen = FxHashSet::from_iter([entry]);
        let mut deferred = false;
        let mut next = 0;
        while let Some(&block) = order.get(next) {
            next += 1;
            let skipped = program_facts::fact_successor(ctx, block)
                .filter(|&(fact, _)| !self.followed.holds(fact))
                .map(|(_, held)| held);
            for (i, succ) in block.deref(ctx).succs(ctx).into_iter().enumerate() {
                if skipped == Some(i) {
                    deferred = true;
                } else if seen.insert(succ) {
                    order.push(succ);
                }
            }
        }
        if let Some(log) = &mut self.edges
            && order
                .iter()
                .any(|&bb| program_facts::fact_successor(ctx, bb).is_some())
        {
            log.fact_funcs.insert(self.current_func.clone(), func);
        }
        let blocks: Vec<_> = order.into_iter().filter(|&bb| scanned.insert(bb)).collect();
        if deferred {
            self.deferred.push((func, scanned));
        }
        for block in blocks {
            let ops: Vec<Ptr<Operation>> = block.deref(ctx).iter(ctx).collect();
            for op in ops {
                self.current_op = Some(op);
                if let Some(log) = &mut self.edges {
                    log.cause = Some((Cause::Op(op), EdgeKind::Call));
                }
                self.scan_op(ctx, op);
                if let Some(log) = &mut self.edges {
                    log.cause = None;
                }
            }
        }
        self.current_op = None;
    }

    fn scan_op(&mut self, ctx: &Context, op: Ptr<Operation>) {
        self.result.calls_c |= Operation::is_op::<JavaCCallOp>(op, ctx)
            || Operation::get_op::<JavaInvokeStaticOp>(op, ctx).is_some_and(|call| {
                call.owner(ctx) == NATIVE_LIBRARIES && call.name(ctx) == "open"
            });
        if program_facts::query_fact(ctx, op).is_some() {
            // Answered by the compiler: `prune` folds each branch on it.
            program_facts::assert_query_branches(ctx, op);
        } else if let Some(call) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
            let (owner, name, descriptor) = (call.owner(ctx), call.name(ctx), call.descriptor(ctx));
            if owner == SERVICE_TABLE {
                self.set_cause_kind(EdgeKind::ServiceProvider);
            }
            let target = classify_static(self.metadata, &self.funcs, &owner, &name, &descriptor);
            if let CallTarget::Direct(_) = &target {
                let declarer = self
                    .metadata
                    .static_call_target(&owner, &name, &descriptor)
                    .expect("a direct static call resolves")
                    .declarer
                    .name
                    .clone();
                self.initialize(&declarer);
            }
            self.follow(target);
        } else if let Some(call) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
            let target = classify_special(
                self.metadata,
                &self.funcs,
                &call.owner(ctx),
                &call.name(ctx),
                &call.descriptor(ctx),
            );
            self.follow(target);
        } else if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
            let target = classify_virtual(
                self.metadata,
                self.layout,
                &self.funcs,
                &call.owner(ctx),
                &call.name(ctx),
                &call.descriptor(ctx),
            );
            self.follow(target);
        } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
            let target = classify_interface(
                self.metadata,
                self.layout,
                &self.funcs,
                &call.owner(ctx),
                &call.name(ctx),
                &call.descriptor(ctx),
            );
            self.follow(target);
        } else if let Some(new) = Operation::get_op::<JavaNewOp>(op, ctx) {
            let class = new.class_name(ctx);
            self.set_cause_kind(EdgeKind::New);
            if self.layout.class(&class).is_some() {
                self.initialize(&class);
                self.instantiate(&class);
            }
        } else if let Some(guard) = Operation::get_op::<JavaInitClassOp>(op, ctx) {
            self.set_cause_kind(EdgeKind::Initializes);
            self.initialize(&guard.class_name(ctx));
        } else if let Some(label) = Operation::get_op::<JavaEnumLabelOp>(op, ctx) {
            // The label reads its constant's field, and `jrt_enum_label` may build the enum's
            // constant table through `values()`, which runs its initialization guard.
            let class = label.class_name(ctx);
            self.set_cause_kind(EdgeKind::EnumLabel);
            self.access_static_field(&class, &label.name(ctx), &label.descriptor(ctx));
            let values = mangle_method_symbol(&class, "values", &format!("()[L{class};"));
            assert!(
                self.funcs.defined.contains(&values),
                "the lifter admitted a switch label on {class}, which has no values()"
            );
            self.reach(&values);
        } else if let Some(get) = Operation::get_op::<JavaGetStaticOp>(op, ctx) {
            self.set_cause_kind(EdgeKind::StaticField);
            self.access_static_field(&get.owner(ctx), &get.name(ctx), &get.descriptor(ctx));
        } else if let Some(put) = Operation::get_op::<JavaPutStaticOp>(op, ctx) {
            self.set_cause_kind(EdgeKind::StaticField);
            self.access_static_field(&put.owner(ctx), &put.name(ctx), &put.descriptor(ctx));
        }
    }

    /// Keeps the static field a `getstatic` or `putstatic` resolves to, by the resolution
    /// lowering uses, and initializes the class that declares it (JVMS §5.5).
    fn access_static_field(&mut self, owner: &str, name: &str, descriptor: &str) {
        let Some(field) = self
            .metadata
            .resolve_field(owner, name, descriptor)
            .filter(|r| r.is_static)
        else {
            return;
        };
        let declarer = field.declarer.name.clone();
        self.result.static_fields.insert(field.static_symbol());
        self.initialize(&declarer);
    }
}
