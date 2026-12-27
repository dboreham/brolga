//! Optimizer decisions that went the slow way, recorded by each pass where it makes them.
//!
//! Records are keyed by the operation they concern. A pass that runs more than once clears its
//! records at the start of each run, so only its last run counts, and a reader keeps only the
//! records whose operation is still in the final IR. pliron's operation handles carry a
//! generation, so a handle to an erased operation never matches a newer one.
//!
//! A log that is off records nothing, and recording never changes what a pass does.

use std::collections::BTreeSet;

use rustc_hash::{FxHashMap, FxHashSet};
use std::fmt;

use pliron::{context::Ptr, operation::Operation};
use serde::Serialize;

/// Why a virtual or interface call stayed a dispatched call.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum DevirtBlocker {
    /// The instantiated receiver classes select more than one method. `targets` are the
    /// declaring classes of those methods, sorted.
    SeveralTargets { targets: Vec<String> },
    /// The static receiver type admits arrays, whose methods the runtime selects.
    ArrayReceiver { static_type: String },
    /// Receivers of `receiver_class` select a method with no compiled body, such as one the
    /// runtime implements, or no method a call may run, whose table entry holds a stub that
    /// throws a linkage error.
    TargetNotCompiled { receiver_class: String },
}

/// Why a direct call to a compiled method was not inlined.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum InlineBlocker {
    /// The callee has more operations than the inliner accepts.
    CalleeTooLarge { operations: usize, limit: usize },
    /// The callee has more blocks than the inliner accepts.
    CalleeTooManyBlocks { blocks: usize, limit: usize },
    /// The callee has an exception handler of its own.
    CalleeHasExceptionFlow,
    /// Every path through the callee throws, so it never returns to the caller.
    CalleeNeverReturns,
    /// The callee calls itself, or the call is in the callee itself.
    Recursive,
    /// The callee is a class initializer or the entry point.
    SpecialCallee,
    /// Inlining would grow the caller past the inliner's budget.
    CallerTooLarge {
        caller_operations: usize,
        callee_operations: usize,
        limit: usize,
    },
    /// The callee fits in the caller, but the calls the callee would inline compiled alone do
    /// not fit after it. Inlined, its copy would bring those calls along as calls; kept as a
    /// call, it inlines them itself.
    WouldStrandCalleeCalls {
        caller_operations: usize,
        callee_operations: usize,
        stranded_calls: usize,
        stranded_operations: usize,
        limit: usize,
    },
    /// The caller already took the most inlined calls one round allows.
    CallerInlineLimit { limit: usize },
    /// An exception from the call goes to a handler in the caller.
    InsideTryBlock,
    /// The call was made direct without proving its receiver non-null, so it keeps a null
    /// check, and such calls are not inlined.
    ReceiverMayBeNull,
    /// The callee's local slots, moved above the caller's, would pass `u16::MAX`.
    OutOfLocalSlots,
}

impl InlineBlocker {
    /// Whether the reason is about the caller the call was in.
    fn depends_on_caller(&self) -> bool {
        matches!(
            self,
            Self::CallerTooLarge { .. }
                | Self::WouldStrandCalleeCalls { .. }
                | Self::CallerInlineLimit { .. }
                | Self::InsideTryBlock
                | Self::OutOfLocalSlots
        )
    }
}

/// How an allocation escapes, which stops scalar replacement.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum EscapeUse {
    /// Passed to a call, as receiver or argument.
    PassedToCall {
        owner: String,
        /// Empty, and left out of JSON, for a step of the library with no name.
        #[serde(skip_serializing_if = "String::is_empty")]
        name: String,
    },
    Returned,
    Thrown,
    StoredInField {
        owner: String,
        name: String,
    },
    StoredInStaticField {
        owner: String,
        name: String,
    },
    StoredInArray,
    /// Passed along a control-flow edge, as when two branches assign one variable.
    MergedAtBranch,
    /// Stored in a local variable that is written in more than one place.
    StoredInLocal,
    /// Compared with a reference other than null or itself.
    ComparedWithOther,
    /// Cast to a type the allocated class does not have.
    CastToOtherType {
        target: String,
    },
    /// Any other use; `op` is the IR operation's name.
    Other {
        op: String,
    },
}

/// An allocation's escaping use, and the operation where it happens.
#[derive(Debug, Clone)]
pub struct EscapeRecord {
    pub use_kind: EscapeUse,
    pub at: Ptr<Operation>,
}

/// Why an array access keeps its bounds check.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum BoundsBlocker {
    /// The index is a loop counter, and no test before the access compares it with this
    /// array's length.
    CounterNotComparedWithLength,
    /// No test before the access compares the index with this array's length.
    NoLengthTest,
    /// The index is compared with this array's length but not proven non-negative.
    NotProvenNonNegative,
}

/// Why a reference array store keeps its element type check.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum StoreBlocker {
    /// The array's runtime element type is not known at the store.
    ElementTypeUnknown,
    /// The value's class is not known to fit the element type.
    ValueTypeUnknown,
}

/// Why a cast stayed a run-time check.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum CastBlocker {
    /// Nothing is known about the value's type.
    TypeUnknown,
    /// The value is known only as `class`, which is not a subtype of the target.
    KnownOnlyAs { class: String },
}

/// What may write a location between two loads of it, or during a loop that loads it.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "type")]
pub enum LoadKiller {
    /// A store to a field with the same name and descriptor, on any object.
    FieldStore {
        owner: String,
        name: String,
    },
    StaticStore {
        owner: String,
        name: String,
    },
    /// A store to an array with the same element type.
    ArrayStore,
    /// A call, which may write any field that is not stable and any array element.
    Call {
        owner: String,
        /// Empty, and left out of JSON, for a step of the library with no name.
        #[serde(skip_serializing_if = "String::is_empty")]
        name: String,
    },
    /// The first use of a class, which may run its initializer.
    ClassInit {
        class: String,
    },
    /// Another operation this compiler treats as a call; `op` is its IR name.
    Other {
        op: String,
    },
}

/// Why a load was not merged with an earlier load of the same location, and where the
/// operation that may write the location is.
#[derive(Debug, Clone)]
pub struct LoadRecord {
    pub killer: LoadKiller,
    pub at: Ptr<Operation>,
}

/// The slow-way decisions of one optimizer run.
#[derive(Debug, Default)]
pub struct DecisionLog {
    enabled: bool,
    pub devirt: FxHashMap<Ptr<Operation>, DevirtBlocker>,
    pub inline: FxHashMap<Ptr<Operation>, InlineBlocker>,
    pub escape: FxHashMap<Ptr<Operation>, EscapeRecord>,
    /// Allocations left in place because their fields would need local slot numbers past
    /// `u16::MAX`.
    pub out_of_slots: FxHashSet<Ptr<Operation>>,
    pub bounds: FxHashMap<Ptr<Operation>, BoundsBlocker>,
    pub store: FxHashMap<Ptr<Operation>, StoreBlocker>,
    pub cast: FxHashMap<Ptr<Operation>, CastBlocker>,
    pub load: FxHashMap<Ptr<Operation>, LoadRecord>,
    /// The operations of peeled first iterations. Each runs once when its loop is entered and is
    /// no place of its own, so none is a finding. So are the operations of a loop's copy
    /// without bounds checks.
    pub peeled: FxHashSet<Ptr<Operation>>,
    /// Functions whose code was moved into another or has no caller left, by symbol. Their
    /// sites are reported where the copies are.
    pub gone: FxHashSet<String>,
    /// `java.dispatch_check`s that scalar replacement erased with the allocation of their
    /// receiver, each with that allocation's class. Their calls go unchecked in a test build.
    pub dispatch_checks_dropped: FxHashMap<Ptr<Operation>, String>,
    /// Functions returning a reference that the null-check pass has not proven non-null-returning,
    /// each with the first `java.return` whose value it could not show non-null in its latest run.
    pub unproven_returns: FxHashMap<String, Ptr<Operation>>,
    /// Instance fields proven never null when read, by `declarer.name`.
    pub nonnull_fields: BTreeSet<String>,
    /// Static fields proven never null when read, by `declarer.name`.
    pub nonnull_statics: BTreeSet<String>,
    /// Parameters proven never null, by function symbol and entry argument index.
    pub nonnull_params: BTreeSet<(String, usize)>,
}

impl DecisionLog {
    /// A log that records nothing, for compilation.
    pub fn off() -> Self {
        Self::default()
    }

    /// A log that records every decision, for the performance check.
    pub fn on() -> Self {
        Self {
            enabled: true,
            ..Self::default()
        }
    }

    pub fn is_on(&self) -> bool {
        self.enabled
    }

    pub(crate) fn begin_devirt(&mut self) {
        self.devirt.clear();
    }

    pub(crate) fn begin_inline(&mut self) {
        self.inline.clear();
    }

    /// Drops what was recorded about a call that has since been inlined.
    pub(crate) fn forget_inline(&mut self, op: Ptr<Operation>) {
        self.inline.remove(&op);
    }

    /// Gives `copy`, a copy of the call `op`, the records that hold for it wherever it stands.
    pub(crate) fn copy_call(&mut self, op: Ptr<Operation>, copy: Ptr<Operation>) {
        if let Some(blocker) = self.devirt.get(&op) {
            self.devirt.insert(copy, blocker.clone());
        }
        if let Some(blocker) = self.inline.get(&op)
            && !blocker.depends_on_caller()
        {
            self.inline.insert(copy, blocker.clone());
        }
    }

    pub(crate) fn begin_load(&mut self) {
        self.load.clear();
    }

    pub(crate) fn load(&mut self, op: Ptr<Operation>, record: impl FnOnce() -> LoadRecord) {
        if self.enabled {
            self.load.insert(op, record());
        }
    }

    pub(crate) fn devirt(&mut self, op: Ptr<Operation>, blocker: impl FnOnce() -> DevirtBlocker) {
        if self.enabled {
            self.devirt.insert(op, blocker());
        }
    }

    pub(crate) fn inline(&mut self, op: Ptr<Operation>, blocker: InlineBlocker) {
        if self.enabled {
            self.inline.insert(op, blocker);
        }
    }

    pub(crate) fn escape(&mut self, op: Ptr<Operation>, record: impl FnOnce() -> EscapeRecord) {
        if self.enabled {
            self.escape.insert(op, record());
        }
    }

    pub(crate) fn dispatch_check_dropped(&mut self, op: Ptr<Operation>, class: String) {
        if self.enabled {
            self.dispatch_checks_dropped.insert(op, class);
        }
    }

    pub(crate) fn unproven_return(&mut self, func: &str, ret: Ptr<Operation>) {
        if self.enabled {
            self.unproven_returns.insert(func.to_owned(), ret);
        }
    }

    pub(crate) fn proven_return(&mut self, func: &str) {
        if self.enabled {
            self.unproven_returns.remove(func);
        }
    }

    pub(crate) fn out_of_slots(&mut self, op: Ptr<Operation>) {
        if self.enabled {
            self.out_of_slots.insert(op);
        }
    }

    pub(crate) fn bounds(&mut self, op: Ptr<Operation>, blocker: BoundsBlocker) {
        if self.enabled {
            self.bounds.insert(op, blocker);
        }
    }

    pub(crate) fn store(&mut self, op: Ptr<Operation>, blocker: StoreBlocker) {
        if self.enabled {
            self.store.insert(op, blocker);
        }
    }

    pub(crate) fn cast(&mut self, op: Ptr<Operation>, blocker: impl FnOnce() -> CastBlocker) {
        if self.enabled {
            self.cast.insert(op, blocker());
        }
    }
}

fn java_name(internal: &str) -> String {
    internal.replace('/', ".")
}

impl fmt::Display for DevirtBlocker {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::SeveralTargets { targets } => {
                const SHOWN: usize = 5;
                write!(f, "{} possible targets: ", targets.len())?;
                let names: Vec<String> = targets.iter().take(SHOWN).map(|t| java_name(t)).collect();
                f.write_str(&names.join(", "))?;
                if targets.len() > SHOWN {
                    write!(f, " and {} more", targets.len() - SHOWN)?;
                }
                Ok(())
            }
            Self::ArrayReceiver { static_type } => write!(
                f,
                "the receiver is typed {}, which arrays also have",
                java_name(static_type)
            ),
            Self::TargetNotCompiled { receiver_class } => write!(
                f,
                "receivers of class {} use a method the runtime implements",
                java_name(receiver_class)
            ),
        }
    }
}

impl fmt::Display for InlineBlocker {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::CalleeTooLarge { operations, limit } => write!(
                f,
                "the callee has {operations} operations; the limit is {limit}"
            ),
            Self::CalleeTooManyBlocks { blocks, limit } => {
                write!(f, "the callee has {blocks} blocks; the limit is {limit}")
            }
            Self::CalleeHasExceptionFlow => f.write_str(
                "the callee catches exceptions, and callees with handlers are not inlined",
            ),
            Self::CalleeNeverReturns => {
                f.write_str("every path through the callee throws, so it never returns")
            }
            Self::Recursive => f.write_str("the call is recursive"),
            Self::SpecialCallee => {
                f.write_str("the callee is a class initializer or the entry point")
            }
            Self::CallerTooLarge {
                caller_operations,
                callee_operations,
                limit,
            } => write!(
                f,
                "the caller has {caller_operations} operations and the callee {callee_operations}; \
                 the caller limit is {limit}"
            ),
            Self::WouldStrandCalleeCalls {
                caller_operations,
                callee_operations,
                stranded_calls,
                stranded_operations,
                limit,
            } => write!(
                f,
                "the caller has {caller_operations} operations and the callee {callee_operations}, \
                 but the callee's {stranded_calls} inlinable calls ({stranded_operations} \
                 operations) would not fit after it; the caller limit is {limit}"
            ),
            Self::CallerInlineLimit { limit } => write!(
                f,
                "the caller already inlined {limit} calls in this round, the most allowed"
            ),
            Self::InsideTryBlock => {
                f.write_str("the call is inside a try block with a handler in this method")
            }
            Self::ReceiverMayBeNull => {
                f.write_str("only small leaf methods inline with a receiver null check")
            }
            Self::OutOfLocalSlots => {
                f.write_str("the caller and callee together use more local variables than fit")
            }
        }
    }
}

impl fmt::Display for EscapeUse {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::PassedToCall { owner, name } if name == "<init>" => {
                write!(f, "passed to the {} constructor", java_name(owner))
            }
            // A step of the library with no name.
            Self::PassedToCall { owner, name } if name.is_empty() => {
                write!(f, "passed to a method of {}", java_name(owner))
            }
            Self::PassedToCall { owner, name } => {
                write!(f, "passed to {}.{name}", java_name(owner))
            }
            Self::Returned => f.write_str("returned"),
            Self::Thrown => f.write_str("thrown"),
            Self::StoredInField { owner, name } => {
                write!(f, "stored in field {}.{name}", java_name(owner))
            }
            Self::StoredInStaticField { owner, name } => {
                write!(f, "stored in static field {}.{name}", java_name(owner))
            }
            Self::StoredInArray => f.write_str("stored in an array"),
            Self::MergedAtBranch => f.write_str("merged with another value where branches join"),
            Self::StoredInLocal => {
                f.write_str("stored in a variable that is assigned in more than one place")
            }
            Self::ComparedWithOther => f.write_str("compared with another reference"),
            Self::CastToOtherType { target } => {
                write!(f, "cast to {}, which it is not", java_name(target))
            }
            Self::Other { op } => write!(f, "used by {op}"),
        }
    }
}

impl fmt::Display for BoundsBlocker {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::CounterNotComparedWithLength => {
                "the loop counter is not compared with this array's length"
            }
            Self::NoLengthTest => "nothing compares the index with this array's length",
            Self::NotProvenNonNegative => "the index is not proven non-negative",
        })
    }
}

impl fmt::Display for StoreBlocker {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::ElementTypeUnknown => "the array's run-time element type is not known here",
            Self::ValueTypeUnknown => "the value's class is not known to fit the element type",
        })
    }
}

impl fmt::Display for LoadKiller {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::FieldStore { owner, name } => {
                write!(f, "the store to {}.{name}", java_name(owner))
            }
            Self::StaticStore { owner, name } => {
                write!(f, "the store to static field {}.{name}", java_name(owner))
            }
            Self::ArrayStore => f.write_str("the store to an array of the same element type"),
            Self::Call { owner, name } if name.is_empty() => {
                write!(f, "a call into {}", java_name(owner))
            }
            Self::Call { owner, name } => write!(f, "the call to {}.{name}", java_name(owner)),
            Self::ClassInit { class } => write!(
                f,
                "the first use of {}, which may run its static initializer",
                java_name(class)
            ),
            Self::Other { op } => write!(f, "{op}, which counts as a call"),
        }
    }
}

impl fmt::Display for CastBlocker {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TypeUnknown => f.write_str("nothing is known about the value's type"),
            Self::KnownOnlyAs { class } => {
                write!(f, "the value is known only as {}", java_name(class))
            }
        }
    }
}
