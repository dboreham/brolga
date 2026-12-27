//! Why a class is in a binary: the edges reachability followed, recorded when `--why` or
//! `--size-drivers` asks, a chain from the entry point to a class, and the references that alone
//! bring in the most code.
//!
//! The graph's nodes are the root, every reached method, initialized class, instantiated class
//! and dispatch site, and every reference: an op of a reached method that reaches something. An
//! edge is one reachability followed, labelled with how. What dispatch reaches is recorded as a
//! pair instead, its site and its class's instantiation, and needs both. A chain to it follows
//! one cause and names the other: the cause that `main` reaches, or the instantiation when
//! `main` reaches both or neither, because a site is shared by every class its call could reach
//! and an instantiation is the class's own. The ranking keeps one cause of each pair at a time;
//! read as a graph in which any one predecessor suffices, every set of nodes a reference
//! dominates is one the program loses without that reference, so the bytes reported are a lower
//! bound.

use std::cmp::Reverse;
use std::collections::{BTreeMap, BTreeSet, BinaryHeap};

use brolga_frontend::{FindingLocation, MethodId, shown};
use serde::Serialize;

use crate::services::FACTORY;

/// The option names.
pub const WHY_OPTION: &str = "--why";
pub const SIZE_DRIVERS_OPTION: &str = "--size-drivers";

/// How many references `--size-drivers` lists when given no number.
pub const DEFAULT_RANKED: usize = 10;

/// What a compile records and answers for `--why` and `--size-drivers`.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Default)]
pub struct WhyRequest {
    /// The class or package to explain, as a JVM internal name.
    pub target: Option<String>,
    /// How many references to rank, when ranking is asked for.
    pub ranked: Option<usize>,
    /// What the classes the compiler generates stand for: a method as `class.method`, or a
    /// whole class. A chain names a generated method by what it stands for and passes through
    /// a generated class's code without a step, giving the next step what it stands for.
    pub names: BTreeMap<String, String>,
}

/// How one item made another reachable.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum EdgeKind {
    /// The entry class's `main` and initialization.
    Main,
    /// What the runtime creates, initializes or calls itself.
    RuntimeRoot,
    /// From a method to an op in its body.
    Body,
    Call,
    New,
    StaticField,
    /// An initialization guard.
    Initializes,
    EnumLabel,
    /// A call into the generated table of a service's providers.
    ServiceProvider,
    /// A class's static initializer, or a supertype initialized before the class (JVMS 5.5).
    ClassInitializer,
    VirtualTarget,
    InterfaceTarget,
    /// A Java method the runtime calls from a runtime function the code calls.
    RuntimeCallback,
    /// A runner the runtime calls once code can register work for it.
    Registration,
}

impl EdgeKind {
    pub const fn label(self) -> &'static str {
        match self {
            Self::Main => "main",
            Self::RuntimeRoot => "runtime root",
            Self::Body => "body",
            Self::Call => "call",
            Self::New => "new",
            Self::StaticField => "static field",
            Self::Initializes => "initializes",
            Self::EnumLabel => "enum label",
            Self::ServiceProvider => "service provider",
            Self::ClassInitializer => "class initializer",
            Self::VirtualTarget => "virtual target",
            Self::InterfaceTarget => "interface target",
            Self::RuntimeCallback => "runtime callback",
            Self::Registration => "registration",
        }
    }
}

/// A node of the recorded graph.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GraphNode {
    Root,
    Method {
        symbol: String,
        /// `None` for a stub the layout made for an entry with no method.
        method: Option<MethodId>,
    },
    Initialized(String),
    Instantiated(String),
    /// A virtual or interface call site, by the receiver type or interface and its slot.
    Site {
        owner: String,
        slot: usize,
        /// The method, for a site the runtime calls through.
        method: Option<String>,
    },
    /// An op of a reached method, with what it names.
    Reference {
        location: FindingLocation,
        callee: String,
    },
}

impl GraphNode {
    /// The class an item is about, for the chain's targets.
    fn class(&self) -> Option<&str> {
        match self {
            Self::Method {
                method: Some(m), ..
            } => Some(&m.class),
            Self::Initialized(class) | Self::Instantiated(class) => Some(class),
            _ => None,
        }
    }

    /// What a chain step shows for this node.
    fn label(&self) -> String {
        match self {
            Self::Root => "entry".to_owned(),
            Self::Method {
                method: Some(m), ..
            } => {
                let shown = shown(&m.class, &m.name, &m.descriptor);
                shown.member(shown.owner, &shown.descriptor)
            }
            Self::Method { symbol, .. } => symbol.clone(),
            Self::Initialized(class) => format!("{class} initialized"),
            Self::Instantiated(class) => format!("{class} instantiated"),
            Self::Site {
                method: Some(method),
                ..
            } => method.clone(),
            Self::Site { owner, slot, .. } => format!("{owner} slot {slot}"),
            Self::Reference { location, callee } => format!("{location} {callee}"),
        }
    }
}

/// How a chain shows a node.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Shown {
    /// A step, with what it names.
    Step(String),
    /// The location of the step it leads to.
    Location,
    /// Nothing: a site, or generated code, with what the code stands for.
    Hidden(Option<String>),
}

/// Every edge reachability followed, from the root (node 0).
#[derive(Debug, Clone, Default)]
pub struct ReachGraph {
    pub nodes: Vec<GraphNode>,
    pub edges: Vec<(u32, u32, EdgeKind)>,
    /// What dispatch reached, each needing both its causes.
    pub pairs: Vec<DispatchPair>,
    /// Each lambda class, with the method it calls.
    pub lambdas: BTreeMap<String, String>,
    /// References in the arms of fact branches that pruning removes once the facts are known.
    pub pruned: BTreeSet<u32>,
    /// References that run only once a fact holds, with the method whose reaching made it hold.
    pub needs_fact: BTreeMap<u32, u32>,
}

/// A method, or what a runtime callback reaches, that dispatch reached: a site called it on an
/// instance of a class. It needs both.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DispatchPair {
    pub site: u32,
    pub instance: u32,
    pub target: u32,
    pub kind: EdgeKind,
}

/// Each node's successors, with the kind of each edge.
type Adjacency = Vec<Vec<(u32, EdgeKind)>>;

/// How a node of a chain was reached.
#[derive(Debug, Clone, Copy)]
enum Parent {
    Edge(u32, EdgeKind),
    /// By dispatch: the cause the chain follows, and the other.
    Pair {
        follow: u32,
        other: u32,
        kind: EdgeKind,
    },
}

/// The chain to every node the root reaches: each node's parent, and the nodes in the order
/// the search settled them, which is the order of their chains.
struct Search {
    parent: Vec<Option<Parent>>,
    order: Vec<u32>,
}

impl ReachGraph {
    /// How a chain shows node `n`, with `names` what generated classes stand for.
    fn shown(&self, names: &BTreeMap<String, String>, n: u32) -> Shown {
        if let Some(class) = self.nodes[n as usize].class()
            && let Some(target) = self.lambdas.get(class)
        {
            return Shown::Hidden(Some(lambda_kind(target).to_owned()));
        }
        match &self.nodes[n as usize] {
            GraphNode::Reference { location, .. } if names.contains_key(&location.class) => {
                let method = format!("{}.{}", location.class, location.method_name);
                Shown::Hidden(Some(
                    names
                        .get(&method)
                        .unwrap_or(&names[&location.class])
                        .clone(),
                ))
            }
            GraphNode::Reference { .. } => Shown::Location,
            GraphNode::Site { .. } => Shown::Hidden(None),
            GraphNode::Method {
                method: Some(m), ..
            } if shown(&m.class, &m.name, &m.descriptor).step => Shown::Hidden(None),
            node @ GraphNode::Method {
                method: Some(m), ..
            } => {
                if let Some(stands_for) = names.get(&format!("{}.{}", m.class, m.name)) {
                    Shown::Step(stands_for.clone())
                } else if let Some(stands_for) = names.get(&m.class) {
                    Shown::Hidden(Some(stands_for.clone()))
                } else {
                    Shown::Step(node.label())
                }
            }
            node @ (GraphNode::Initialized(class) | GraphNode::Instantiated(class)) => {
                match names.get(class) {
                    Some(stands_for) => Shown::Hidden(Some(stands_for.clone())),
                    None => Shown::Step(node.label()),
                }
            }
            node => Shown::Step(node.label()),
        }
    }

    /// Each node's successors and the pairs it is in, each list in the stated order: by edge
    /// kind, then by the target: a method before an instantiation before an initialization (a
    /// static call or a `new` reaches both, and the chain names the call or the `new`), a
    /// reference by its location, anything else by its label.
    fn successors(&self) -> (Adjacency, Vec<Vec<usize>>) {
        let labels: Vec<(u8, Option<&FindingLocation>, String)> = self
            .nodes
            .iter()
            .map(|node| match node {
                GraphNode::Reference { location, callee } => (0, Some(location), callee.clone()),
                GraphNode::Method { .. } => (0, None, node.label()),
                GraphNode::Instantiated(_) => (1, None, node.label()),
                GraphNode::Initialized(_) => (2, None, node.label()),
                node => (3, None, node.label()),
            })
            .collect();
        let mut out = vec![Vec::new(); self.nodes.len()];
        for &(from, to, kind) in &self.edges {
            out[from as usize].push((to, kind));
        }
        for list in &mut out {
            list.sort_by(|a, b| {
                (a.1, &labels[a.0 as usize], a.0).cmp(&(b.1, &labels[b.0 as usize], b.0))
            });
            list.dedup();
        }
        let mut pairs = vec![Vec::new(); self.nodes.len()];
        for (index, pair) in self.pairs.iter().enumerate() {
            pairs[pair.site as usize].push(index);
            pairs[pair.instance as usize].push(index);
        }
        for list in &mut pairs {
            list.sort_by(|&a, &b| {
                let (a_pair, b_pair) = (self.pairs[a], self.pairs[b]);
                (a_pair.kind, &labels[a_pair.target as usize], a).cmp(&(
                    b_pair.kind,
                    &labels[b_pair.target as usize],
                    b,
                ))
            });
        }
        (out, pairs)
    }

    /// Which nodes a chain from `main` reaches: through an edge from one, and, for a pair's
    /// target, from either of its causes. `open` says which nodes a chain may leave.
    fn reached_from_main(
        &self,
        succ: &Adjacency,
        pairs_of: &[Vec<usize>],
        open: impl Fn(u32) -> bool,
    ) -> Vec<bool> {
        let mut seen = vec![false; self.nodes.len()];
        let mut stack: Vec<u32> = succ[0]
            .iter()
            .filter(|&&(_, kind)| kind == EdgeKind::Main)
            .map(|&(m, _)| m)
            .collect();
        for &m in &stack {
            seen[m as usize] = true;
        }
        while let Some(n) = stack.pop() {
            if !open(n) {
                continue;
            }
            let targets = pairs_of[n as usize]
                .iter()
                .map(|&index| self.pairs[index].target);
            for m in succ[n as usize].iter().map(|&(m, _)| m).chain(targets) {
                if !seen[m as usize] {
                    seen[m as usize] = true;
                    stack.push(m);
                }
            }
        }
        seen
    }

    /// A chain to every node the root reaches, with `names` what generated classes stand for.
    ///
    /// A pair's target is reached from one of its causes, which the chain follows: the one a
    /// chain from `main` reaches, or the instantiation when such a chain reaches both or
    /// neither. So every pair is an edge from the cause it follows, and the search is
    /// Dijkstra's algorithm over those edges. The fewest printed steps win, whether the chain
    /// starts at `main` or at a runtime root, so a class the runtime brings in by itself is not
    /// blamed on the program. A chain leaves code pruning removes only with `through_pruned`.
    /// Ties go by the order of [`ReachGraph::successors`], so two runs give the same answer.
    fn search(&self, names: &BTreeMap<String, String>, through_pruned: bool) -> Search {
        let (succ, pairs_of) = self.successors();
        let count = self.nodes.len();
        let open = |n: u32| through_pruned || !self.pruned.contains(&n);
        let from_main = self.reached_from_main(&succ, &pairs_of, open);
        // Each node's pairs whose chain follows it.
        let followed: Vec<Vec<usize>> = pairs_of
            .iter()
            .enumerate()
            .map(|(n, list)| {
                list.iter()
                    .copied()
                    .filter(|&index| self.follows(index, &from_main).0 as usize == n)
                    .collect()
            })
            .collect();
        let cost: Vec<u32> = (0..count as u32)
            .map(|n| u32::from(matches!(self.shown(names, n), Shown::Step(_))))
            .collect();
        // The printed steps of each node's chain.
        let mut steps = vec![u32::MAX; count];
        let mut search = Search {
            parent: vec![None; count],
            order: Vec::new(),
        };
        let mut done = vec![false; count];
        let mut queue = BinaryHeap::new();
        let mut pushed = 0u64;
        steps[0] = 0;
        queue.push(Reverse((0u32, pushed, 0u32)));
        while let Some(Reverse((at, _, n))) = queue.pop() {
            if done[n as usize] {
                continue;
            }
            done[n as usize] = true;
            search.order.push(n);
            if !open(n) {
                continue;
            }
            let mut relax = |m: u32, parent: Parent| {
                let reached = at + cost[m as usize];
                if reached < steps[m as usize] {
                    steps[m as usize] = reached;
                    search.parent[m as usize] = Some(parent);
                    pushed += 1;
                    queue.push(Reverse((reached, pushed, m)));
                }
            };
            for &(m, kind) in &succ[n as usize] {
                relax(m, Parent::Edge(n, kind));
            }
            for &index in &followed[n as usize] {
                let pair = self.pairs[index];
                let (follow, other) = self.follows(index, &from_main);
                let parent = Parent::Pair {
                    follow,
                    other,
                    kind: pair.kind,
                };
                relax(pair.target, parent);
            }
        }
        search
    }

    /// The cause of pair `index` that its chain follows, and the other: the one `from_main`
    /// holds, else the instantiation.
    fn follows(&self, index: usize, from_main: &[bool]) -> (u32, u32) {
        let pair = self.pairs[index];
        if from_main[pair.instance as usize] || !from_main[pair.site as usize] {
            (pair.instance, pair.site)
        } else {
            (pair.site, pair.instance)
        }
    }

    /// The nodes no path from the root reaches, a pair's target needing both its causes. Every
    /// item reachability adds has a path, so a non-empty answer is an edge the recording missed.
    pub fn unrooted(&self) -> Vec<&GraphNode> {
        let (succ, pairs_of) = self.successors();
        let mut seen = vec![false; self.nodes.len()];
        seen[0] = true;
        let mut stack = vec![0u32];
        while let Some(n) = stack.pop() {
            let targets = pairs_of[n as usize].iter().filter_map(|&index| {
                let pair = self.pairs[index];
                (seen[pair.site as usize] && seen[pair.instance as usize]).then_some(pair.target)
            });
            let next: Vec<u32> = succ[n as usize]
                .iter()
                .map(|&(m, _)| m)
                .chain(targets)
                .collect();
            for m in next {
                if !seen[m as usize] {
                    seen[m as usize] = true;
                    stack.push(m);
                }
            }
        }
        self.nodes
            .iter()
            .zip(&seen)
            .filter(|(_, seen)| !**seen)
            .map(|(node, _)| node)
            .collect()
    }

    /// What a step needs beside the chain, for the dispatch cause `node` it does not follow:
    /// that cause, and the method that made a fact hold when the op that reached it runs only
    /// once the fact holds.
    fn needs(
        &self,
        names: &BTreeMap<String, String>,
        search: &Search,
        node: u32,
    ) -> Vec<OtherCause> {
        // One call creates every generated provider and bundle class, so naming it says nothing
        // about the class and can point at an unrelated lookup.
        if matches!(&self.nodes[node as usize], GraphNode::Site { owner, .. } if owner == FACTORY) {
            return Vec::new();
        }
        let mut needs = vec![self.other_cause(names, search, node)];
        if let Some(Parent::Edge(from, _)) = search.parent[node as usize]
            && let Some(&trigger) = self.needs_fact.get(&from)
        {
            needs.push(self.other_cause(names, search, trigger));
        }
        needs
    }

    /// What generated code node `n` belongs to stands for, in full: a lambda class with the
    /// method it calls.
    fn stands_for(&self, names: &BTreeMap<String, String>, n: u32) -> Option<String> {
        let class = self.nodes[n as usize].class();
        if let Some(target) = class.and_then(|class| self.lambdas.get(class)) {
            return Some(format!("{} calling {target}", lambda_kind(target)));
        }
        match self.shown(names, n) {
            Shown::Hidden(stands_for) => stands_for,
            _ => None,
        }
    }

    /// What a chain says of the cause it does not follow: how that cause was reached, from
    /// which op, and the call it makes or the class it instantiates.
    fn other_cause(
        &self,
        names: &BTreeMap<String, String>,
        search: &Search,
        node: u32,
    ) -> OtherCause {
        let (from, kind) = match search.parent[node as usize] {
            Some(Parent::Edge(from, kind)) => (Some(from), kind),
            Some(Parent::Pair { kind, .. }) => (None, kind),
            // A cause that only code pruning removes reaches, which the search did not leave.
            None => (None, EdgeKind::Call),
        };
        // What the generated code it was reached through stands for, nearest first.
        let mut via = None;
        let mut at = from;
        while let Some(n) = at {
            let Shown::Hidden(stands_for) = self.shown(names, n) else {
                break;
            };
            via = via.or(stands_for);
            at = match search.parent[n as usize] {
                Some(Parent::Edge(from, _)) => Some(from),
                Some(Parent::Pair { follow, .. }) => Some(follow),
                None => None,
            };
        }
        let reference = from.and_then(|from| match &self.nodes[from as usize] {
            GraphNode::Reference { location, callee } => Some((
                (self.shown(names, from) == Shown::Location).then(|| location.clone()),
                callee.clone(),
            )),
            _ => None,
        });
        let shown = match self.shown(names, node) {
            Shown::Step(label) | Shown::Hidden(Some(label)) => label,
            Shown::Location | Shown::Hidden(None) => self.nodes[node as usize].label(),
        };
        let (location, to) = match (reference, &self.nodes[node as usize]) {
            (Some((location, callee)), GraphNode::Site { .. }) => (location, callee),
            (reference, _) => (reference.and_then(|(location, _)| location), shown),
        };
        OtherCause {
            cause: match self.nodes[node as usize] {
                GraphNode::Site { .. } => CauseKind::Call,
                GraphNode::Instantiated(_) => CauseKind::Instance,
                _ => CauseKind::Fact,
            },
            kind,
            location,
            to,
            via,
        }
    }
}

/// One step of a chain: how the item was reached, from which op, and the item.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ChainStep {
    pub kind: EdgeKind,
    /// The op that reached it, when an op did.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub location: Option<FindingLocation>,
    pub to: String,
    /// What generated code it was reached through stands for, such as the service file that
    /// lists a provider.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub via: Option<String>,
    /// Whether the op it was reached from is in code that pruning removes, as the facts about
    /// the program fold their branches. A chain runs through such code only when nothing else
    /// reaches the class.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub pruned: bool,
    /// What it also needs beside the chain: for a method dispatch reached, the cause the chain
    /// does not follow; and for an op in code that runs only once a fact holds, the method that
    /// made it hold. A dispatch cause comes first.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub needs: Vec<OtherCause>,
}

/// Which of a dispatched method's two causes a chain names beside the one it follows, or that
/// a step needs a fact.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CauseKind {
    /// The call that dispatches to it.
    Call,
    /// The instantiation of its class.
    Instance,
    /// For a step in code that runs only once a fact about the program holds, such as that it
    /// starts threads: the method whose reaching made the fact hold.
    Fact,
}

/// The cause of a dispatched method that a chain does not follow.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct OtherCause {
    pub cause: CauseKind,
    /// How that cause was reached.
    pub kind: EdgeKind,
    /// The op that reached it, when an op did.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub location: Option<FindingLocation>,
    /// The method the call names, or the class instantiated.
    pub to: String,
    /// What generated code it was reached through stands for.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub via: Option<String>,
}

/// The answer for `--why`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum WhyAnswer {
    /// The chain to the nearest item of the class, or of a class in the package.
    Reached {
        target: String,
        chain: Vec<ChainStep>,
        /// For a package, its other classes the binary also holds.
        other_classes: usize,
    },
    /// The program has the class or package, and nothing reaches it: no method of it is compiled
    /// and nothing initializes or instantiates it. A reached method may still name it as a type,
    /// an array element or a class literal, which puts its name in the binary.
    NotReached { target: String },
    /// The program has no such class or package.
    NotInProgram { target: String },
}

/// The class or package a `--why` name means: the name as given when the program has it, or
/// else the nested class it names with dots, `a/Main/Outer/Inner` for `a/Main$Outer$Inner`.
fn resolve(target: &str, classes: &BTreeSet<&str>) -> String {
    let has = |name: &str| {
        classes.iter().any(|c| {
            *c == name
                || c.strip_prefix(name)
                    .is_some_and(|rest| rest.starts_with('/'))
        })
    };
    if has(target) {
        return target.to_owned();
    }
    let mut nested = target.to_owned();
    while let Some(slash) = nested.rfind('/') {
        nested.replace_range(slash..=slash, "$");
        if classes.contains(nested.as_str()) {
            return nested;
        }
    }
    target.to_owned()
}

/// A chain from the root to an item of `target`, a class or a package: the shortest, in
/// printed steps, of the chains that follow, at each dispatch, the cause
/// [`ReachGraph::search`] says. `classes` are the program's classes, to
/// tell a class nothing reaches from one the program lacks. Each step names the causes it also
/// needs: the other cause of a dispatch, and the method that made a fact hold, for a step
/// reached from code that runs only once it holds.
pub fn chain<'a>(
    graph: &ReachGraph,
    names: &BTreeMap<String, String>,
    target: &str,
    classes: impl IntoIterator<Item = &'a str>,
) -> WhyAnswer {
    let classes: BTreeSet<&str> = classes.into_iter().collect();
    let target = &resolve(target, &classes);
    let matches = |class: &str| {
        class == target
            || class
                .strip_prefix(target.as_str())
                .is_some_and(|rest| rest.starts_with('/'))
    };
    let reached_classes: BTreeSet<&str> = graph
        .nodes
        .iter()
        .filter_map(GraphNode::class)
        .filter(|c| matches(c))
        .collect();
    if reached_classes.is_empty() {
        let target = target.clone();
        return if classes.iter().any(|c| matches(c)) {
            WhyAnswer::NotReached { target }
        } else {
            WhyAnswer::NotInProgram { target }
        };
    }
    // A chain runs through code pruning removes only when nothing else reaches the class.
    let is_target = |n: &u32| graph.nodes[*n as usize].class().is_some_and(matches);
    let (search, found) = [false, true]
        .into_iter()
        .find_map(|through_pruned| {
            let search = graph.search(names, through_pruned);
            let found = search.order.iter().copied().find(is_target)?;
            Some((search, found))
        })
        .expect("a reached class's items have a path from the root");
    // From the target back to the root: each node with its edge kind and the cause not followed.
    let mut path = Vec::new();
    let mut at = found;
    while let Some(parent) = search.parent[at as usize] {
        let (from, kind, other) = match parent {
            Parent::Edge(from, kind) => (from, kind, None),
            Parent::Pair {
                follow,
                other,
                kind,
            } => (follow, kind, Some(other)),
        };
        path.push((at, kind, other));
        at = from;
    }
    path.reverse();
    // References become the location of the step they lead to, generated code what it stands
    // for, and sites nothing. What a hidden node needs goes to the next step.
    let mut steps = Vec::new();
    let mut location = None;
    let mut pruned = false;
    let mut via = None;
    let mut needs = Vec::new();
    let mut last_kind = EdgeKind::Main;
    // Inside a helper, the step keeps the location of the call the program's code made.
    let mut in_helper = false;
    for (to, kind, other) in path {
        if let Some(other) = other {
            needs.extend(graph.needs(names, &search, other));
        }
        last_kind = kind;
        let helper = matches!(
            &graph.nodes[to as usize],
            GraphNode::Method { method: Some(m), .. }
                if shown(&m.class, &m.name, &m.descriptor).step
        );
        match graph.shown(names, to) {
            Shown::Location => {
                let GraphNode::Reference { location: at, .. } = &graph.nodes[to as usize] else {
                    unreachable!("only a reference is a location");
                };
                // What a reference inside a helper needs still goes to the next step.
                if in_helper {
                    pruned |= graph.pruned.contains(&to);
                } else {
                    location = Some(at.clone());
                    pruned = graph.pruned.contains(&to);
                }
                if let Some(&trigger) = graph.needs_fact.get(&to) {
                    needs.push(graph.other_cause(names, &search, trigger));
                }
            }
            Shown::Hidden(stands_for) => {
                in_helper |= helper;
                via = stands_for.or(via);
            }
            Shown::Step(label) => {
                in_helper = false;
                needs.sort_by_key(|n: &OtherCause| n.cause);
                needs.dedup();
                steps.push(ChainStep {
                    kind,
                    location: location.take(),
                    to: label,
                    via: via.take(),
                    pruned: std::mem::take(&mut pruned),
                    needs: std::mem::take(&mut needs),
                });
            }
        }
    }
    // A generated class asked for by its own name ends at a node a chain hides: the last step
    // names it, with what it stands for.
    if !matches!(graph.shown(names, found), Shown::Step(_)) {
        needs.sort_by_key(|n: &OtherCause| n.cause);
        needs.dedup();
        steps.push(ChainStep {
            kind: last_kind,
            location,
            to: graph.nodes[found as usize].label(),
            via: graph.stands_for(names, found).or(via),
            pruned,
            needs,
        });
    }
    let found_class = graph.nodes[found as usize]
        .class()
        .expect("a target is about a class");
    WhyAnswer::Reached {
        target: target.to_owned(),
        chain: steps,
        other_classes: reached_classes.len() - 1
            + usize::from(!reached_classes.contains(found_class)),
    }
}

/// Whether a lambda class's target is a lambda's body or a method a reference names.
fn lambda_kind(target: &str) -> &'static str {
    let name = target.split_once('.').map_or(target, |(_, rest)| rest);
    if name.starts_with("lambda$") {
        "a lambda"
    } else {
        "a method reference"
    }
}

/// One reference and the code that only it brings in.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct RankedReference {
    pub location: FindingLocation,
    pub callee: String,
    /// The bytes of generated code of the methods it dominates: at least what removing it saves.
    pub bytes: u64,
    pub methods: usize,
}

/// The answer for `--size-drivers`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Ranking {
    /// The bytes of every compiled Java method.
    pub method_bytes: u64,
    /// The binary's `.text`, which also holds the runtime.
    pub text_bytes: u64,
    pub references: Vec<RankedReference>,
}

/// The `top` references in the program's own classes (not `is_library`) by the bytes of the
/// methods each dominates, with `sizes` the bytes of each compiled function by symbol. Ties
/// break by location.
///
/// A method that dispatch reaches needs both its site and its class's instantiation. Each pass
/// keeps one of the two as its only way in, which is sound: whatever a reference dominates
/// there, the program loses without it. A reference's bytes are the larger of the two passes.
/// Near linear: two dominator trees (Lengauer and Tarjan, O(E log V)), two passes of subtree
/// sums and a sort.
pub fn rank(
    graph: &ReachGraph,
    sizes: &BTreeMap<String, u64>,
    text_bytes: u64,
    top: usize,
    is_library: impl Fn(&str) -> bool,
) -> Ranking {
    let with_one_cause = |site: bool| -> Vec<(u32, u32, EdgeKind)> {
        // Keeping either cause of each pair is sound, whichever is kept. What a runtime
        // callback reaches stays with its site in both passes, which binds more of it to the
        // reference that made the site.
        let pairs = graph.pairs.iter().map(|pair| {
            let from = if site || pair.kind == EdgeKind::RuntimeCallback {
                pair.site
            } else {
                pair.instance
            };
            (from, pair.target, pair.kind)
        });
        graph.edges.iter().copied().chain(pairs).collect()
    };
    let through_sites = with_one_cause(true);
    let through_instances = with_one_cause(false);
    let mut own = vec![(0u64, 0usize); graph.nodes.len()];
    for (n, node) in graph.nodes.iter().enumerate() {
        if let GraphNode::Method { symbol, .. } = node
            && let Some(&size) = sizes.get(symbol)
        {
            own[n] = (size, 1);
        }
    }
    let dominated = |edges: &[(u32, u32, EdgeKind)]| {
        let doms = dominators(graph, edges);
        let mut sums = own.clone();
        // A dominator precedes what it dominates in depth-first order, so a reverse pass sums
        // each subtree into its root.
        for &n in doms.order.iter().skip(1).rev() {
            let d = doms.idom[n as usize].expect("a reached node other than the root has one");
            sums[d as usize].0 += sums[n as usize].0;
            sums[d as usize].1 += sums[n as usize].1;
        }
        sums
    };
    let by_sites = dominated(&through_sites);
    let by_instances = dominated(&through_instances);
    let mut references: Vec<RankedReference> = graph
        .nodes
        .iter()
        .enumerate()
        .filter_map(|(n, node)| {
            let GraphNode::Reference { location, callee } = node else {
                return None;
            };
            let (bytes, methods) = by_sites[n].max(by_instances[n]);
            (bytes > 0 && !is_library(&location.class)).then(|| RankedReference {
                location: location.clone(),
                callee: callee.clone(),
                bytes,
                methods,
            })
        })
        .collect();
    references.sort_by(|a, b| {
        b.bytes
            .cmp(&a.bytes)
            .then_with(|| a.location.cmp(&b.location))
            .then_with(|| a.callee.cmp(&b.callee))
    });
    references.truncate(top);
    Ranking {
        method_bytes: sizes.values().sum(),
        text_bytes,
        references,
    }
}

/// The answers a compile gives `--why` and `--size-drivers`.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize)]
pub struct WhyReport {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub why: Option<WhyAnswer>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub size_drivers: Option<Ranking>,
}

impl WhyAnswer {
    /// Writes the answer as labelled lines: the target and its status, then one line a step:
    /// kind, target, and the op it was reached from.
    pub fn format_text(&self, out: &mut String) {
        use std::fmt::Write as _;
        match self {
            Self::Reached {
                target,
                chain,
                other_classes,
            } => {
                let _ = write!(out, "why {}: reached", target.replace('/', "."));
                if *other_classes > 0 {
                    let _ = write!(
                        out,
                        ", {other_classes} more classes of the package and its subpackages"
                    );
                }
                out.push('\n');
                for step in chain {
                    let _ = write!(out, "  {:<17} {}", step.kind.label(), step.to);
                    if let Some(at) = &step.location {
                        let _ = write!(out, "  from {at}");
                    }
                    if let Some(via) = &step.via {
                        let _ = write!(out, "  ({via})");
                    }
                    if step.pruned {
                        let _ = write!(out, "  (code that pruning removes)");
                    }
                    out.push('\n');
                    for other in &step.needs {
                        let what = match other.cause {
                            CauseKind::Call => "called",
                            CauseKind::Instance => "instance",
                            CauseKind::Fact => "once reached",
                        };
                        let _ = write!(out, "  {:<17} {what}: {}", "", other.to);
                        match (&other.location, &other.via) {
                            (Some(at), _) => {
                                let _ = write!(out, "  from {at}");
                            }
                            (None, None) => {
                                let _ = write!(out, "  by {}", other.kind.label());
                            }
                            (None, Some(_)) => {}
                        }
                        if let Some(via) = &other.via {
                            let _ = write!(out, "  ({via})");
                        }
                        out.push('\n');
                    }
                }
            }
            Self::NotReached { target } => {
                let _ = writeln!(
                    out,
                    "why {}: not reached (none of its code is in the binary; its name may still \
                     be, as a type, an array element or a class literal)",
                    target.replace('/', ".")
                );
            }
            Self::NotInProgram { target } => {
                let _ = writeln!(out, "why {}: not in the program", target.replace('/', "."));
            }
        }
    }
}

impl Ranking {
    /// Writes the ranking as a header with both totals, then one line a reference.
    pub fn format_text(&self, out: &mut String) {
        use std::fmt::Write as _;
        let _ = writeln!(
            out,
            "size drivers: Java methods {} bytes, .text {} bytes; each at least",
            self.method_bytes, self.text_bytes
        );
        for (index, r) in self.references.iter().enumerate() {
            let _ = writeln!(
                out,
                "  {:>3}. {:>9} bytes  {:>5} methods  {}  at {}",
                index + 1,
                r.bytes,
                r.methods,
                r.callee,
                r.location
            );
        }
    }
}

impl WhyReport {
    /// Both answers as text, the chain first.
    pub fn format_text(&self) -> String {
        let mut out = String::new();
        if let Some(why) = &self.why {
            why.format_text(&mut out);
        }
        if let Some(ranking) = &self.size_drivers {
            ranking.format_text(&mut out);
        }
        out
    }
}

/// Immediate dominators from the root, and the depth-first order the nodes were numbered in.
struct Dominators {
    idom: Vec<Option<u32>>,
    order: Vec<u32>,
}

/// Lengauer and Tarjan's algorithm with path compression, over the nodes of `graph` that the
/// root reaches by `edges`.
fn dominators(graph: &ReachGraph, edges: &[(u32, u32, EdgeKind)]) -> Dominators {
    const NONE: usize = usize::MAX;
    let count = graph.nodes.len();
    // The tree does not depend on the order successors are visited in.
    let mut succ: Vec<Vec<(u32, EdgeKind)>> = vec![Vec::new(); count];
    for &(from, to, kind) in edges {
        succ[from as usize].push((to, kind));
    }
    // Depth-first numbering, iteratively: `num[node]` and `order[num]`.
    let mut num = vec![NONE; count];
    let mut order: Vec<u32> = Vec::new();
    let mut parent: Vec<usize> = Vec::new();
    let mut stack: Vec<(u32, usize)> = vec![(0, NONE)];
    while let Some((n, from)) = stack.pop() {
        if num[n as usize] != NONE {
            continue;
        }
        num[n as usize] = order.len();
        order.push(n);
        parent.push(from);
        let here = num[n as usize];
        for &(m, _) in succ[n as usize].iter().rev() {
            if num[m as usize] == NONE {
                stack.push((m, here));
            }
        }
    }
    let reached = order.len();
    let mut preds: Vec<Vec<usize>> = vec![Vec::new(); reached];
    for &(from, to, _) in edges {
        let (f, t) = (num[from as usize], num[to as usize]);
        if f != NONE && t != NONE {
            preds[t].push(f);
        }
    }
    let mut semi: Vec<usize> = (0..reached).collect();
    let mut best: Vec<usize> = (0..reached).collect();
    let mut ancestor = vec![NONE; reached];
    let mut idom = vec![0usize; reached];
    let mut bucket: Vec<Vec<usize>> = vec![Vec::new(); reached];
    let mut chain = Vec::new();
    let mut eval = |v: usize, ancestor: &mut Vec<usize>, best: &mut Vec<usize>, semi: &[usize]| {
        if ancestor[v] == NONE {
            return v;
        }
        chain.clear();
        let mut u = v;
        while ancestor[ancestor[u]] != NONE {
            chain.push(u);
            u = ancestor[u];
        }
        for &u in chain.iter().rev() {
            let a = ancestor[u];
            if semi[best[a]] < semi[best[u]] {
                best[u] = best[a];
            }
            ancestor[u] = ancestor[a];
        }
        best[v]
    };
    for w in (1..reached).rev() {
        let p = parent[w];
        let mut s = p;
        for &v in &preds[w] {
            let candidate = if v <= w {
                v
            } else {
                semi[eval(v, &mut ancestor, &mut best, &semi)]
            };
            s = s.min(candidate);
        }
        semi[w] = s;
        bucket[s].push(w);
        ancestor[w] = p;
        for v in std::mem::take(&mut bucket[p]) {
            let u = eval(v, &mut ancestor, &mut best, &semi);
            idom[v] = if semi[u] < semi[v] { u } else { p };
        }
    }
    for w in 1..reached {
        if idom[w] != semi[w] {
            idom[w] = idom[idom[w]];
        }
    }
    let mut by_node = vec![None; count];
    for w in 1..reached {
        by_node[order[w] as usize] = Some(order[idom[w]]);
    }
    Dominators {
        idom: by_node,
        order,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn method(name: &str) -> GraphNode {
        GraphNode::Method {
            symbol: name.to_owned(),
            method: Some(MethodId {
                class: format!("app/{name}"),
                name: "run".to_owned(),
                descriptor: "()V".to_owned(),
            }),
        }
    }

    fn graph(count: usize, edges: &[(u32, u32)]) -> ReachGraph {
        let mut nodes = vec![GraphNode::Root];
        nodes.extend((1..count).map(|i| method(&format!("M{i}"))));
        ReachGraph {
            nodes,
            edges: edges.iter().map(|&(a, b)| (a, b, EdgeKind::Call)).collect(),
            pairs: Vec::new(),
            lambdas: BTreeMap::new(),
            pruned: BTreeSet::new(),
            needs_fact: BTreeMap::new(),
        }
    }

    /// Whether `target` is reachable from the root with `removed` taken out.
    fn reachable_without(g: &ReachGraph, removed: u32, target: u32) -> bool {
        let mut seen = vec![false; g.nodes.len()];
        let mut stack = vec![0u32];
        seen[0] = true;
        while let Some(n) = stack.pop() {
            for &(a, b, _) in &g.edges {
                if a == n && b != removed && !seen[b as usize] {
                    seen[b as usize] = true;
                    stack.push(b);
                }
            }
        }
        seen[target as usize]
    }

    /// The dominator tree agrees with its definition on many small graphs: `d` dominates `n`
    /// exactly when `n` is unreachable without `d`.
    #[test]
    fn dominators_match_their_definition() {
        let mut seed = 0x2545_f491_4f6c_dd1du64;
        let mut next = |bound: u64| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed % bound
        };
        for _ in 0..400 {
            let count = 2 + next(9) as usize;
            let edge_count = next(3 * count as u64);
            let edges: Vec<(u32, u32)> = (0..edge_count)
                .map(|_| (next(count as u64) as u32, 1 + next(count as u64 - 1) as u32))
                .collect();
            let g = graph(count, &edges);
            let doms = dominators(&g, &g.edges);
            let reached: Vec<u32> = doms.order.clone();
            for &n in &reached[1..] {
                // The strict dominators of `n` are its idom chain.
                let mut chain = BTreeSet::new();
                let mut d = doms.idom[n as usize];
                while let Some(x) = d {
                    chain.insert(x);
                    d = doms.idom[x as usize];
                }
                for &candidate in &reached[1..] {
                    if candidate == n {
                        continue;
                    }
                    assert_eq!(
                        chain.contains(&candidate),
                        !reachable_without(&g, candidate, n),
                        "{edges:?}: does {candidate} dominate {n}?"
                    );
                }
            }
        }
    }

    #[test]
    fn the_chain_is_shortest_and_the_ranking_counts_dominated_bytes() {
        // 0 -> 1 -> 2 -> 3 and 0 -> 4 -> 3: the chain to app/M3 is two steps, through M4
        // (`M4` sorts after `M1`, so the tie between equal depths goes by label).
        let g = graph(5, &[(0, 1), (1, 2), (2, 3), (0, 4), (4, 3)]);
        let WhyAnswer::Reached { chain: steps, .. } =
            chain(&g, &BTreeMap::new(), "app/M3", ["app/M3"])
        else {
            panic!("app/M3 is reached");
        };
        let to: Vec<&str> = steps.iter().map(|s| s.to.as_str()).collect();
        assert_eq!(to, ["app/M4.run()V", "app/M3.run()V"]);
        assert_eq!(
            chain(&g, &BTreeMap::new(), "app/Gone", ["app/M1", "app/Gone"]),
            WhyAnswer::NotReached {
                target: "app/Gone".to_owned()
            }
        );
        assert_eq!(
            chain(&g, &BTreeMap::new(), "other", ["app/M1"]),
            WhyAnswer::NotInProgram {
                target: "other".to_owned()
            }
        );
    }

    #[test]
    fn a_reference_inside_a_helper_still_names_the_fact_it_needs() {
        let mut g = graph(2, &[]);
        g.nodes.extend([
            GraphNode::Method {
                symbol: "helper".to_owned(),
                method: Some(MethodId {
                    class: "java/util/Helper".to_owned(),
                    name: "__jrtWhole".to_owned(),
                    descriptor: "()V".to_owned(),
                }),
            },
            GraphNode::Reference {
                location: FindingLocation {
                    class: "java/util/Helper".to_owned(),
                    method_name: "__jrtWhole".to_owned(),
                    method_descriptor: "()V".to_owned(),
                    bytecode_offset: Some(3),
                    line: None,
                },
                callee: "app/C.run()V".to_owned(),
            },
            method("C"),
            method("Trigger"),
        ]);
        g.edges = vec![
            (0, 1, EdgeKind::Main),
            (1, 2, EdgeKind::Call),
            (2, 3, EdgeKind::Body),
            (3, 4, EdgeKind::Call),
            (1, 5, EdgeKind::Call),
        ];
        g.needs_fact.insert(3, 5);
        let WhyAnswer::Reached { chain: steps, .. } =
            chain(&g, &BTreeMap::new(), "app/C", ["app/C"])
        else {
            panic!("app/C is reached");
        };
        let last = steps.last().expect("a step");
        assert_eq!(last.location, None, "{steps:#?}");
        let needs: Vec<&str> = last.needs.iter().map(|n| n.to.as_str()).collect();
        assert_eq!(needs, ["app/Trigger.run()V"], "{steps:#?}");
    }

    /// A dispatched method whose call is in code that runs only once a fact holds, and which
    /// only a runtime root's instance inherits: the chain follows the call, which `main` reaches,
    /// and the step names both the instantiation and the fact's cause. The instantiated class
    /// itself is the runtime's, and its chain is the root's one step.
    #[test]
    fn a_step_names_both_its_dispatch_partner_and_its_fact() {
        let mut g = graph(2, &[]);
        g.nodes.extend([
            GraphNode::Reference {
                location: FindingLocation {
                    class: "app/M1".to_owned(),
                    method_name: "run".to_owned(),
                    method_descriptor: "()V".to_owned(),
                    bytecode_offset: Some(3),
                    line: None,
                },
                callee: "app/I.go()V".to_owned(),
            },
            GraphNode::Site {
                owner: "app/I".to_owned(),
                slot: 0,
                method: None,
            },
            GraphNode::Instantiated("app/D".to_owned()),
            method("C"),
            method("Trigger"),
        ]);
        g.edges = vec![
            (0, 1, EdgeKind::Main),
            (1, 2, EdgeKind::Body),
            (2, 3, EdgeKind::InterfaceTarget),
            (0, 4, EdgeKind::RuntimeRoot),
            (1, 6, EdgeKind::Call),
        ];
        g.pairs.push(DispatchPair {
            site: 3,
            instance: 4,
            target: 5,
            kind: EdgeKind::InterfaceTarget,
        });
        g.needs_fact.insert(2, 6);
        assert!(g.unrooted().is_empty());
        let steps_to = |target: &str| {
            let WhyAnswer::Reached { chain: steps, .. } =
                chain(&g, &BTreeMap::new(), target, ["app/C", "app/D"])
            else {
                panic!("{target} is reached");
            };
            steps
        };
        let steps = steps_to("app/C");
        let last = steps.last().expect("a step");
        assert_eq!(steps[0].kind, EdgeKind::Main, "{steps:#?}");
        assert_eq!(last.to, "app/C.run()V", "{steps:#?}");
        let needs: Vec<(CauseKind, &str)> = last
            .needs
            .iter()
            .map(|n| (n.cause, n.to.as_str()))
            .collect();
        assert_eq!(
            needs,
            [
                (CauseKind::Instance, "app/D instantiated"),
                (CauseKind::Fact, "app/Trigger.run()V")
            ]
        );
        let held: Vec<(EdgeKind, String)> = steps_to("app/D")
            .into_iter()
            .map(|s| (s.kind, s.to))
            .collect();
        assert_eq!(
            held,
            [(EdgeKind::RuntimeRoot, "app/D instantiated".to_owned())]
        );
    }
}
