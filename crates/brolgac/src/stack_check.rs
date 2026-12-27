//! Which compiled functions compare the stack pointer with the stack limit in their prologue.
//!
//! The stack grows without bound only around a cycle of calls, and the compiler sees every
//! call. The graph has an edge for each call lowering emits: a direct call to its target, and a
//! vtable or itable call to the function in that slot of every instantiated subtype of the
//! receiver type, the targets reachability analysis follows. Calls into the runtime have no
//! edge: the runtime checks the limit itself before it calls Java (`brolga_rt::limits`).
//!
//! A function checks when:
//! - it is on a cycle (a strongly connected component of more than one function, or a call to
//!   itself);
//! - a chain of functions that do not check would otherwise run more than
//!   `MAX_UNCHECKED_DEPTH` deep below it;
//! - its compiled frame is larger than `MAX_UNCHECKED_FRAME` (codegen decides this one after
//!   compiling it).
//!
//! Between a check that passed and the next one, the stack therefore holds at most
//! `MAX_UNCHECKED_DEPTH` frames of at most `MAX_UNCHECKED_FRAME` bytes each, plus runtime
//! frames. A check compares with the limit, which lies at least
//! `brolga_rt::limits::MIN_STACK_RESERVE` above the end of the stack, or inside a reserve scope
//! with the floor, at least `MIN_STACK_FLOOR` above it. Both distances hold the chain and
//! `RUNTIME_STACK`.
//!
//! Functions that lowering synthesizes are not in the graph. Codegen checks one when it calls
//! Java, and a call to one counts as one frame that does not check.
//!
//! The work is linear in functions plus call edges, plus the dispatch matching, which is
//! bounded by dispatch sites times instantiated classes as in reachability analysis.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::ProgramMetadata;

use crate::{layout::Layouts, lowering::calls::CallTarget};

/// The deepest chain of functions that do not check below a function that does.
pub const MAX_UNCHECKED_DEPTH: usize = 16;

/// The largest frame, in bytes below the frame pointer, of a function that does not check.
pub const MAX_UNCHECKED_FRAME: u32 = 2048;

/// The return address and saved frame pointer above each frame's `MAX_UNCHECKED_FRAME` bytes.
const FRAME_LINK: usize = 2 * size_of::<usize>();

/// The deepest stack below a check that passed, before runtime code runs.
const UNCHECKED_CHAIN: usize = MAX_UNCHECKED_DEPTH * (MAX_UNCHECKED_FRAME as usize + FRAME_LINK);

/// The deepest stack compiled code uses below a check that passed, in a program whose largest
/// frame that checks is `largest_checked_frame` bytes. A check runs after its frame is
/// allocated, so a call to a function that checks and overflows uses its whole frame before the
/// check fails. Runtime code below that is `RUNTIME_STACK`, which the runtime adds.
pub fn below_check(largest_checked_frame: u32) -> usize {
    UNCHECKED_CHAIN + (largest_checked_frame as usize + FRAME_LINK).next_multiple_of(16)
}

const _: () = assert!(
    UNCHECKED_CHAIN + brolga_rt::limits::RUNTIME_STACK <= brolga_rt::limits::MIN_STACK_RESERVE,
    "the smallest reserve holds the deepest unchecked chain and the runtime below the limit"
);
const _: () = assert!(
    UNCHECKED_CHAIN + brolga_rt::limits::RUNTIME_STACK <= brolga_rt::limits::MIN_STACK_FLOOR,
    "the smallest floor holds the deepest unchecked chain and the runtime below the floor"
);

/// The functions whose prologue checks the stack limit, and the functions the plan covers.
#[derive(Debug, Clone, Default)]
pub struct StackChecks {
    checked: FxHashSet<String>,
    planned: FxHashSet<String>,
}

impl StackChecks {
    /// Whether the plan decides `symbol`; `false` for a function lowering synthesized.
    pub fn plans(&self, symbol: &str) -> bool {
        self.planned.contains(symbol)
    }

    /// Whether the planned function `symbol` checks.
    pub fn checks(&self, symbol: &str) -> bool {
        assert!(
            self.plans(symbol),
            "{symbol} is not in the stack check plan"
        );
        self.checked.contains(symbol)
    }

    pub fn checked_count(&self) -> usize {
        self.checked.len()
    }
}

/// Plans the checks for the lowered functions, given the calls each one makes.
pub(crate) fn plan(
    calls: &FxHashMap<String, Vec<CallTarget>>,
    metadata: &ProgramMetadata,
    layout: Layouts<'_>,
    instantiated: &FxHashSet<String>,
) -> StackChecks {
    let mut symbols: Vec<&str> = calls.keys().map(String::as_str).collect();
    symbols.sort_unstable();
    let index: FxHashMap<&str, usize> = symbols.iter().enumerate().map(|(i, &s)| (s, i)).collect();

    let mut targets = Targets::new(metadata, layout, instantiated);
    // `None` is a synthesized function.
    let edges: Vec<Vec<Option<usize>>> = symbols
        .iter()
        .map(|&s| {
            let mut out: Vec<Option<usize>> = calls[s]
                .iter()
                .flat_map(|target| targets.of(target))
                .map(|callee| index.get(callee.as_str()).copied())
                .collect();
            out.sort_unstable();
            out.dedup();
            out
        })
        .collect();

    let components = strongly_connected(&edges);
    let mut checked = vec![false; symbols.len()];
    for component in &components {
        let cyclic = component.len() > 1 || edges[component[0]].contains(&Some(component[0]));
        if cyclic {
            for &f in component {
                checked[f] = true;
            }
        }
    }

    // Components come out callees first, so each function's callees have their depth. A
    // function that checks resets the depth above it to its own frame.
    let mut depth = vec![0usize; symbols.len()];
    for component in &components {
        for &f in component {
            if checked[f] {
                depth[f] = 0;
                continue;
            }
            let below = edges[f]
                .iter()
                .map(|callee| callee.map_or(1, |c| depth[c]))
                .max()
                .unwrap_or(0);
            if below + 1 > MAX_UNCHECKED_DEPTH {
                checked[f] = true;
                depth[f] = 0;
            } else {
                depth[f] = below + 1;
            }
        }
    }

    StackChecks {
        checked: symbols
            .iter()
            .zip(&checked)
            .filter(|&(_, &c)| c)
            .map(|(&s, _)| s.to_owned())
            .collect(),
        planned: symbols.iter().map(|&s| s.to_owned()).collect(),
    }
}

/// The compiled functions a call can reach.
struct Targets<'a> {
    metadata: &'a ProgramMetadata,
    layout: Layouts<'a>,
    instantiated: Vec<&'a str>,
    supertypes: FxHashMap<&'a str, FxHashSet<String>>,
}

impl<'a> Targets<'a> {
    fn new(
        metadata: &'a ProgramMetadata,
        layout: Layouts<'a>,
        instantiated: &'a FxHashSet<String>,
    ) -> Self {
        let mut instantiated: Vec<&str> = instantiated.iter().map(String::as_str).collect();
        instantiated.sort_unstable();
        Self {
            metadata,
            layout,
            instantiated,
            supertypes: FxHashMap::default(),
        }
    }

    fn of(&mut self, target: &CallTarget) -> Vec<String> {
        match target {
            CallTarget::Direct(symbol) => vec![symbol.clone()],
            CallTarget::VTable { receiver, slot } => {
                let classes = self.subtypes(receiver);
                classes
                    .into_iter()
                    .filter_map(|class| {
                        let entry = &self.layout.class(class)?.vtable[*slot];
                        entry.impl_symbol.clone().filter(|_| !entry.is_runtime)
                    })
                    .collect()
            }
            CallTarget::ITable {
                interface,
                interface_id,
                slot,
            } => {
                let classes = self.subtypes(interface);
                classes
                    .into_iter()
                    .filter_map(|class| {
                        let itable = self
                            .layout
                            .class(class)?
                            .itables
                            .iter()
                            .find(|t| t.interface_id == *interface_id)?;
                        let (symbol, is_runtime) = itable.methods[*slot].clone()?;
                        (!is_runtime).then_some(symbol)
                    })
                    .collect()
            }
            CallTarget::Inline(_)
            | CallTarget::Erased
            | CallTarget::Runtime(_)
            | CallTarget::CurrentThread
            | CallTarget::ExceptionInit(_)
            | CallTarget::Unresolved(_) => Vec::new(),
        }
    }

    fn subtypes(&mut self, sup: &str) -> Vec<&'a str> {
        let classes = self.instantiated.clone();
        classes
            .into_iter()
            .filter(|class| self.is_subtype(class, sup))
            .collect()
    }

    fn is_subtype(&mut self, class: &'a str, sup: &str) -> bool {
        if class == sup || sup == "java/lang/Object" {
            return true;
        }
        let metadata = self.metadata;
        self.supertypes
            .entry(class)
            .or_insert_with(|| {
                let mut all = FxHashSet::default();
                let mut stack = vec![class.to_owned()];
                while let Some(name) = stack.pop() {
                    let Some(info) = metadata.get(&name) else {
                        continue;
                    };
                    for next in info.super_name.iter().chain(&info.interfaces) {
                        if all.insert(next.clone()) {
                            stack.push(next.clone());
                        }
                    }
                }
                all
            })
            .contains(sup)
    }
}

/// Tarjan's algorithm, iterative. Returns the components with every component before the
/// components that call into it, so callees come first. Edges to `None` are ignored.
pub(crate) fn strongly_connected(edges: &[Vec<Option<usize>>]) -> Vec<Vec<usize>> {
    const UNSEEN: usize = usize::MAX;
    let n = edges.len();
    let mut order = vec![UNSEEN; n];
    let mut low = vec![0; n];
    let mut on_stack = vec![false; n];
    let mut stack = Vec::new();
    let mut components = Vec::new();
    let mut next = 0;
    for root in 0..n {
        if order[root] != UNSEEN {
            continue;
        }
        // Each frame is a node and the position of the next edge to follow.
        let mut work = vec![(root, 0usize)];
        order[root] = next;
        low[root] = next;
        next += 1;
        stack.push(root);
        on_stack[root] = true;
        while let Some(&mut (v, ref mut pos)) = work.last_mut() {
            if let Some(&edge) = edges[v].get(*pos) {
                *pos += 1;
                let Some(w) = edge else { continue };
                if order[w] == UNSEEN {
                    order[w] = next;
                    low[w] = next;
                    next += 1;
                    stack.push(w);
                    on_stack[w] = true;
                    work.push((w, 0));
                } else if on_stack[w] {
                    low[v] = low[v].min(order[w]);
                }
                continue;
            }
            work.pop();
            if let Some(&(parent, _)) = work.last() {
                low[parent] = low[parent].min(low[v]);
            }
            if low[v] == order[v] {
                let mut component = Vec::new();
                loop {
                    let w = stack.pop().expect("the component's nodes are on the stack");
                    on_stack[w] = false;
                    component.push(w);
                    if w == v {
                        break;
                    }
                }
                components.push(component);
            }
        }
    }
    components
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn components_come_callees_first() {
        // 0 -> 1 -> 2 -> 1, 0 -> 3, 3 -> 3.
        let edges = vec![
            vec![Some(1), Some(3)],
            vec![Some(2)],
            vec![Some(1), None],
            vec![Some(3)],
        ];
        let components = strongly_connected(&edges);
        let position = |f: usize| components.iter().position(|c| c.contains(&f)).unwrap();
        assert_eq!(components.len(), 3);
        assert_eq!(position(1), position(2));
        assert!(position(1) < position(0));
        assert!(position(3) < position(0));
    }
}
