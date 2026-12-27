//! Closed-world exception-set query (`--check --throws`).
//!
//! Reads the `java` dialect IR after optimization and computes, for every reachable method, the
//! transitive set of `java/lang/Throwable` subclasses that can leave the method together with the
//! escaping reason(s) in that method. Implicit `OutOfMemoryError` (allocations) and
//! `StackOverflowError` (prologue stack checks) are excluded by an explicit policy carried in the
//! JSON output; explicit throws of those classes and all other `Error` and `Exception` subclasses
//! are included.

use std::collections::{BTreeMap, BTreeSet, VecDeque};

use brolga_frontend::{
    BytecodeSite, Finding, LiftedProgram, MethodId, ProgramMetadata,
    java_dialect::{
        ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBinOpKind,
        JavaBrOp, JavaCatchExceptionOp, JavaCheckCastOp, JavaCheckExceptionOp,
        JavaClearExceptionOp, JavaCondBrOp, JavaConstIntOp, JavaConstLongOp, JavaConstNullOp,
        JavaEnumLabelOp, JavaGetFieldOp, JavaInitClassOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp,
        JavaLocalStoreOp, JavaMonitorEnterOp, JavaMonitorExitOp, JavaMultiNewArrayOp,
        JavaNewArrayOp, JavaNewOp, JavaNullCheckOp, JavaPutFieldOp, JavaRefType, JavaSwitchOp,
        JavaThrowOp, JavaUnwindReturnOp,
    },
    shown,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            BranchOpInterface, OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface,
        },
        ops::FuncOp,
        types::IntegerType,
    },
    context::{Context, Ptr},
    linked_list::{ContainsLinkedList, LinkedList},
    operation::Operation,
    r#type::Typed,
    value::{DefiningEntity, Value},
};
use rustc_hash::{FxHashMap, FxHashSet};
use serde::Serialize;

use crate::{
    layout::{Layouts, ProgramLayout},
    lowering::calls::{
        CallTarget, CallableFuncs, InlineStringCall, classify_interface, classify_special,
        classify_static, classify_virtual,
    },
    opt::unwrap_upcast,
    reach::Reachability,
};

/// Stable schema version emitted in `--check --throws` JSON reports.
pub const THROWS_JSON_SCHEMA_VERSION: u32 = 1;

pub(crate) const CLS_THROWABLE: &str = "java/lang/Throwable";
pub(crate) const CLS_ERROR: &str = "java/lang/Error";
pub(crate) const CLS_RUNTIME_EXCEPTION: &str = "java/lang/RuntimeException";
pub(crate) const CLS_OOM: &str = "java/lang/OutOfMemoryError";
pub(crate) const CLS_SOE: &str = "java/lang/StackOverflowError";
const CLS_ICCE: &str = "java/lang/IncompatibleClassChangeError";
const CLS_ILLEGAL_ACCESS: &str = "java/lang/IllegalAccessError";
const CLS_EIIE: &str = "java/lang/ExceptionInInitializerError";
const CLS_NCDFE: &str = "java/lang/NoClassDefFoundError";
pub(crate) const CLS_NPE: &str = "java/lang/NullPointerException";
pub(crate) const CLS_AIOOBE: &str = "java/lang/ArrayIndexOutOfBoundsException";
const CLS_SIOOBE: &str = "java/lang/StringIndexOutOfBoundsException";
pub(crate) const CLS_CCE: &str = "java/lang/ClassCastException";
pub(crate) const CLS_AE: &str = "java/lang/ArithmeticException";
pub(crate) const CLS_NASE: &str = "java/lang/NegativeArraySizeException";
pub(crate) const CLS_ASE: &str = "java/lang/ArrayStoreException";

/// Which methods `--check --throws` queries.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ThrowsQuery {
    /// One named method (`pkg.Class.method` or `pkg/Class.method(desc)ret`).
    Method(String),
    /// Every reachable method belonging to the user's program classes.
    AllProgramMethods,
}

/// Top-level JSON document printed by `brolgac --check --throws` / `--throws-all`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ThrowsQueryReport {
    pub schema_version: u32,
    pub entry_class: String,
    pub analysis_scope: AnalysisScope,
    pub runtime_errors: RuntimeErrorPolicy,
    #[serde(flatten)]
    pub result: ThrowsQueryResult,
}

impl ThrowsQueryReport {
    /// Formats the report as deterministic pretty JSON with a trailing newline.
    pub fn format_json(&self) -> String {
        let mut s = serde_json::to_string_pretty(self).expect("serialize ThrowsQueryReport");
        s.push('\n');
        s
    }

    pub fn is_ok(&self) -> bool {
        matches!(self.result, ThrowsQueryResult::Ok { .. })
    }

    /// Whether the query went unanswered because a build would refuse the program.
    pub fn refuses_build(&self) -> bool {
        matches!(
            self.result,
            ThrowsQueryResult::Error {
                error: ThrowsQueryError::UnsupportedProgram { .. }
            }
        )
    }

    /// Why class path files the program needs cannot be loaded, when that is why the query
    /// went unanswered.
    pub fn class_path_findings(&self) -> &[Finding] {
        match &self.result {
            ThrowsQueryResult::Error {
                error:
                    ThrowsQueryError::UnsupportedProgram {
                        class_path_findings,
                        ..
                    },
            } => class_path_findings,
            _ => &[],
        }
    }

    pub fn unsupported_program(
        entry_class: &str,
        unsupported_findings: usize,
        class_path_findings: Vec<Finding>,
    ) -> Self {
        Self {
            schema_version: THROWS_JSON_SCHEMA_VERSION,
            entry_class: entry_class.to_owned(),
            analysis_scope: AnalysisScope::whole_program(entry_class),
            runtime_errors: RuntimeErrorPolicy::default_policy(),
            result: ThrowsQueryResult::Error {
                error: ThrowsQueryError::UnsupportedProgram {
                    unsupported_findings,
                    class_path_findings,
                },
            },
        }
    }
}

/// Scope of the closed-world exception sets reported by `--check --throws`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct AnalysisScope {
    pub kind: String,
    pub note: String,
}

impl AnalysisScope {
    fn whole_program(entry_class: &str) -> Self {
        Self {
            kind: "whole_program".to_owned(),
            note: format!(
                "Exception sets hold for this closed-world program as compiled from \
                 `{entry_class}`. Checks eliminated using whole-program facts (such as parameter, \
                 field, singleton-field, and always-ready class-init facts) are omitted, and \
                 virtual or interface calls union only classes instantiated in this program. The \
                 same method called from different code could throw more."
            ),
        }
    }
}

/// Explicit policy for VM-level resource errors excluded from per-method sets.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct RuntimeErrorPolicy {
    pub excluded_implicit: Vec<String>,
    pub note: String,
}

impl RuntimeErrorPolicy {
    fn default_policy() -> Self {
        Self {
            excluded_implicit: vec![CLS_OOM.to_owned(), CLS_SOE.to_owned()],
            note: "Implicit OutOfMemoryError (allocations) and StackOverflowError (stack checks) \
                   are excluded from per-method exception sets, together with any follow-on \
                   NoClassDefFoundError caused solely by an excluded OutOfMemoryError or \
                   StackOverflowError aborting a class initializer. Explicit throws of those \
                   classes, all other Error subclasses (including AssertionError, \
                   ExceptionInInitializerError, and NoClassDefFoundError from modeled initializer \
                   failures), and all Exception subclasses are included. The \
                   IncompatibleClassChangeError and IllegalAccessError that a receiver of the \
                   wrong class throws at an interface call are excluded too, since only class \
                   files that disagree with each other raise them."
                .to_owned(),
        }
    }
}

/// Outcome of a `--check --throws` query.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum ThrowsQueryResult {
    Ok {
        query: ThrowsQueryScope,
        methods: Vec<MethodThrowsReport>,
    },
    Error {
        error: ThrowsQueryError,
    },
}

/// What the query asked for.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum ThrowsQueryScope {
    Method { query: String },
    ProgramMethods,
}

/// Structured error returned when the query cannot produce a method report.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum ThrowsQueryError {
    UnsupportedProgram {
        unsupported_findings: usize,
        #[serde(skip_serializing_if = "Vec::is_empty")]
        class_path_findings: Vec<Finding>,
    },
    InvalidMethodQuery {
        query: String,
    },
    UnknownMethod {
        query: String,
    },
    AmbiguousMethod {
        query: String,
        candidates: Vec<MethodRef>,
    },
}

/// Stable identifier for a Java method.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
pub struct MethodRef {
    pub class: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub method: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub descriptor: String,
}

impl MethodRef {
    /// The method as a report names it.
    pub(crate) fn named(class: &str, name: &str, descriptor: &str) -> Self {
        let shown = shown(class, name, descriptor);
        Self {
            class: shown.owner.to_owned(),
            method: shown.name.to_owned(),
            descriptor: shown.descriptor.into_owned(),
        }
    }
}

impl From<&MethodId> for MethodRef {
    fn from(m: &MethodId) -> Self {
        Self::named(&m.class, &m.name, &m.descriptor)
    }
}

/// Source location of an IR operation (tracks the original method through inlining).
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
pub struct SourceSite {
    pub class: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub method: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub descriptor: String,
    pub file: Option<String>,
    pub line: Option<u32>,
    pub pc: Option<u32>,
}

impl SourceSite {
    fn from_op(lifted: &LiftedProgram, func_sym: &str, op: Ptr<Operation>) -> Self {
        let method = lifted
            .op_methods
            .get(&op)
            .unwrap_or_else(|| &lifted.func_methods[func_sym]);
        let site: Option<BytecodeSite> = lifted.op_locations.get(&op).copied();
        let file = lifted.op_frames.source_files.get(&method.class).cloned();
        let shown = MethodRef::from(method);
        Self {
            class: shown.class,
            method: shown.method,
            descriptor: shown.descriptor,
            file,
            line: site.and_then(|s| s.line),
            pc: site.map(|s| s.bytecode_offset),
        }
    }
}

/// Surviving implicit bytecode check kinds.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ImplicitCheckKind {
    Null,
    Bounds,
    Cast,
    ArrayStore,
    Arithmetic,
    NegativeSize,
}

impl ImplicitCheckKind {
    const ALL: [Self; 6] = [
        Self::Null,
        Self::Bounds,
        Self::Cast,
        Self::ArrayStore,
        Self::Arithmetic,
        Self::NegativeSize,
    ];

    const fn exception_class(self) -> &'static str {
        match self {
            Self::Null => CLS_NPE,
            Self::Bounds => CLS_AIOOBE,
            Self::Cast => CLS_CCE,
            Self::ArrayStore => CLS_ASE,
            Self::Arithmetic => CLS_AE,
            Self::NegativeSize => CLS_NASE,
        }
    }
}

/// How a call site dispatches to its targets.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CallDispatchKind {
    Static,
    Special,
    Virtual,
    Interface,
    RuntimeCallback,
}

/// Why an exception class can leave a method.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum ThrowReason {
    ExplicitThrow {
        site: SourceSite,
        #[serde(skip_serializing_if = "Option::is_none")]
        static_type_fallback: Option<String>,
    },
    ImplicitCheck {
        check: ImplicitCheckKind,
        site: SourceSite,
    },
    Call {
        dispatch: CallDispatchKind,
        declared: MethodRef,
        callees: Vec<MethodRef>,
        site: SourceSite,
    },
    RuntimeNative {
        runtime_fn: String,
        declared: MethodRef,
        site: SourceSite,
    },
    ClassInit {
        class: String,
        site: SourceSite,
    },
}

/// One exception class that can leave a method, paired with its escaping reasons.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ThrownException {
    pub class: String,
    pub reasons: Vec<ThrowReason>,
}

/// Exception-set result for one reachable method.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MethodThrowsReport {
    pub class: String,
    pub method: String,
    pub descriptor: String,
    pub file: Option<String>,
    pub exceptions: Vec<ThrownException>,
}

/// Solver telemetry (used by tests and measurement scripts).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ThrowsStats {
    pub reachable_methods: usize,
    pub universe_size: usize,
    pub num_sccs: usize,
    pub max_scc_size: usize,
    pub total_method_evals: usize,
    pub nonstandard_dispatch_blocks: usize,
}

// ---------------------------------------------------------------------------------------------
// Bitset & Exception Universe

#[derive(Debug, Clone, PartialEq, Eq, Default)]
struct ExcSet {
    words: Vec<u64>,
}

impl ExcSet {
    fn empty(num_words: usize) -> Self {
        Self {
            words: vec![0; num_words],
        }
    }

    fn insert(&mut self, id: usize) -> bool {
        let w = id / 64;
        let bit = 1u64 << (id % 64);
        let old = self.words[w];
        self.words[w] = old | bit;
        (old & bit) == 0
    }

    fn union_with(&mut self, other: &Self) -> bool {
        let mut changed = false;
        for (dst, &src) in self.words.iter_mut().zip(&other.words) {
            let next = *dst | src;
            if next != *dst {
                *dst = next;
                changed = true;
            }
        }
        changed
    }

    fn intersect(&self, mask: &Self) -> Self {
        Self {
            words: self
                .words
                .iter()
                .zip(&mask.words)
                .map(|(&a, &b)| a & b)
                .collect(),
        }
    }

    fn subtract(&self, mask: &Self) -> Self {
        Self {
            words: self
                .words
                .iter()
                .zip(&mask.words)
                .map(|(&a, &b)| a & !b)
                .collect(),
        }
    }

    fn is_empty(&self) -> bool {
        self.words.iter().all(|&w| w == 0)
    }

    fn iter_ids(&self) -> impl Iterator<Item = usize> + '_ {
        self.words.iter().enumerate().flat_map(|(wi, &word)| {
            let mut w = word;
            std::iter::from_fn(move || {
                if w == 0 {
                    return None;
                }
                let tz = w.trailing_zeros() as usize;
                w &= w - 1;
                Some(wi * 64 + tz)
            })
        })
    }
}

struct ExcUniverse {
    names: Vec<String>,
    id_of: FxHashMap<String, usize>,
    num_words: usize,
    all_mask: ExcSet,
    error_mask: ExcSet,
    subtype_masks: FxHashMap<String, ExcSet>,
}

impl ExcUniverse {
    fn build(metadata: &ProgramMetadata, reach: &Reachability) -> Self {
        let mut names: BTreeSet<String> = BTreeSet::new();
        for cls in &metadata.classes {
            if !cls.is_interface
                && !cls.is_abstract
                && reach.instantiated.contains(&cls.name)
                && metadata.is_subtype(&cls.name, CLS_THROWABLE)
            {
                names.insert(cls.name.clone());
            }
        }
        for kind in ImplicitCheckKind::ALL {
            names.insert(kind.exception_class().to_owned());
        }
        names.insert(CLS_EIIE.to_owned());
        names.insert(CLS_NCDFE.to_owned());
        names.insert(CLS_SIOOBE.to_owned());
        for spec in brolga_rt::runtime_fn_specs() {
            for &exc in spec.throws.exceptions {
                names.insert(exc.to_owned());
            }
        }

        let names: Vec<String> = names.into_iter().collect();
        let num_words = names.len().div_ceil(64).max(1);
        let id_of: FxHashMap<String, usize> = names
            .iter()
            .enumerate()
            .map(|(i, n)| (n.clone(), i))
            .collect();
        let mut all_mask = ExcSet::empty(num_words);
        let mut error_mask = ExcSet::empty(num_words);
        for (i, name) in names.iter().enumerate() {
            all_mask.insert(i);
            if is_error_class(metadata, name) {
                error_mask.insert(i);
            }
        }
        Self {
            names,
            id_of,
            num_words,
            all_mask,
            error_mask,
            subtype_masks: FxHashMap::default(),
        }
    }

    fn empty(&self) -> ExcSet {
        ExcSet::empty(self.num_words)
    }

    fn must_id(&self, internal_name: &str) -> usize {
        *self
            .id_of
            .get(internal_name)
            .unwrap_or_else(|| panic!("exception class `{internal_name}` missing from ExcUniverse"))
    }

    fn must_singleton(&self, internal_name: &str) -> ExcSet {
        let mut s = self.empty();
        s.insert(self.must_id(internal_name));
        s
    }

    fn subtypes_mask(&mut self, metadata: &ProgramMetadata, super_type: &str) -> ExcSet {
        if let Some(cached) = self.subtype_masks.get(super_type) {
            return cached.clone();
        }
        let mask = if super_type == CLS_THROWABLE {
            self.all_mask.clone()
        } else {
            let mut m = self.empty();
            for (i, cls) in self.names.iter().enumerate() {
                if cls == super_type
                    || metadata.is_subtype(cls, super_type)
                    || (metadata.get(cls).is_none() && builtin_is_subtype(cls, super_type))
                {
                    m.insert(i);
                }
            }
            m
        };
        self.subtype_masks
            .insert(super_type.to_owned(), mask.clone());
        mask
    }
}

fn is_error_class(metadata: &ProgramMetadata, name: &str) -> bool {
    if metadata.get(name).is_some() {
        metadata.is_subtype(name, CLS_ERROR)
    } else {
        matches!(
            name,
            CLS_ERROR
                | CLS_EIIE
                | CLS_NCDFE
                | CLS_OOM
                | CLS_SOE
                | "java/lang/AssertionError"
                | "java/lang/LinkageError"
                | "java/lang/VirtualMachineError"
        )
    }
}

/// Subtype test over `ProgramMetadata` with fallback for built-in exception names when compiling
/// without the standard library.
pub(crate) fn is_subtype_or_builtin(
    metadata: &ProgramMetadata,
    cls: &str,
    super_type: &str,
) -> bool {
    cls == super_type
        || metadata.is_subtype(cls, super_type)
        || (metadata.get(cls).is_none() && builtin_is_subtype(cls, super_type))
}

/// Whether `name` is a checked exception class (JLS §11.1.1): a `Throwable` subclass that is
/// neither `RuntimeException`, `Error`, nor a subclass of either. Returns `None` when `name` is
/// absent from `metadata` and not a built-in exception class.
pub(crate) fn is_checked_exception(metadata: &ProgramMetadata, name: &str) -> Option<bool> {
    if metadata.get(name).is_none() && !is_known_builtin_exception(name) {
        return None;
    }
    if !is_subtype_or_builtin(metadata, name, CLS_THROWABLE) {
        return Some(false);
    }
    let unchecked = is_subtype_or_builtin(metadata, name, CLS_RUNTIME_EXCEPTION)
        || is_subtype_or_builtin(metadata, name, CLS_ERROR);
    Some(!unchecked)
}

/// Whether a catch clause naming `catch_cls` would catch an implicit VM error that
/// `RuntimeErrorPolicy` excludes from whole-program sets: `OutOfMemoryError`,
/// `StackOverflowError`, or an error that a receiver of the wrong class throws at an interface
/// call.
pub(crate) fn catches_excluded_vm_error(metadata: &ProgramMetadata, catch_cls: &str) -> bool {
    [CLS_OOM, CLS_SOE, CLS_ICCE, CLS_ILLEGAL_ACCESS]
        .iter()
        .any(|error| is_subtype_or_builtin(metadata, error, catch_cls))
}

fn is_known_builtin_exception(name: &str) -> bool {
    matches!(
        name,
        CLS_THROWABLE
            | CLS_ERROR
            | "java/lang/Exception"
            | CLS_RUNTIME_EXCEPTION
            | CLS_EIIE
            | CLS_NCDFE
            | CLS_OOM
            | CLS_SOE
            | "java/lang/AssertionError"
            | "java/lang/LinkageError"
            | "java/lang/VirtualMachineError"
            | CLS_NPE
            | CLS_AIOOBE
            | CLS_SIOOBE
            | CLS_CCE
            | CLS_AE
            | CLS_NASE
            | CLS_ASE
            | "java/lang/IndexOutOfBoundsException"
            | "java/lang/IllegalArgumentException"
            | "java/lang/IllegalStateException"
            | "java/lang/NumberFormatException"
            | "java/lang/CloneNotSupportedException"
            | "java/lang/InterruptedException"
    )
}

/// Fallback subtype check for built-in exception names when compiling a bare class without stdlib.
fn builtin_is_subtype(cls: &str, super_type: &str) -> bool {
    if cls == super_type || super_type == CLS_THROWABLE {
        return true;
    }
    if super_type == CLS_ERROR {
        return matches!(
            cls,
            CLS_EIIE
                | CLS_NCDFE
                | CLS_OOM
                | CLS_SOE
                | "java/lang/AssertionError"
                | "java/lang/LinkageError"
                | "java/lang/VirtualMachineError"
        );
    }
    if super_type == "java/lang/Exception" {
        return !matches!(
            cls,
            CLS_ERROR
                | CLS_EIIE
                | CLS_NCDFE
                | CLS_OOM
                | CLS_SOE
                | "java/lang/AssertionError"
                | "java/lang/LinkageError"
                | "java/lang/VirtualMachineError"
        );
    }
    if super_type == "java/lang/RuntimeException" {
        return matches!(
            cls,
            CLS_NPE
                | CLS_AIOOBE
                | CLS_SIOOBE
                | CLS_CCE
                | CLS_AE
                | CLS_NASE
                | CLS_ASE
                | "java/lang/IndexOutOfBoundsException"
                | "java/lang/IllegalArgumentException"
                | "java/lang/IllegalStateException"
                | "java/lang/NumberFormatException"
        );
    }
    if super_type == "java/lang/IndexOutOfBoundsException" {
        return matches!(cls, CLS_AIOOBE | CLS_SIOOBE);
    }
    if super_type == "java/lang/IllegalArgumentException" {
        return cls == "java/lang/NumberFormatException";
    }
    false
}

// ---------------------------------------------------------------------------------------------
// Function Model & Dispatch Resolution

#[derive(Debug, Clone)]
enum ThrowTarget {
    Escapes,
    Dispatch(usize),
}

#[derive(Debug, Clone)]
struct CatchClause {
    catch_class: Option<String>,
    handler_bb: Ptr<BasicBlock>,
    mask: ExcSet,
    catch_val_ids: Vec<usize>,
}

#[derive(Debug, Clone)]
struct DispatchPlan {
    clauses: Vec<CatchClause>,
    escapes_unmatched: bool,
}

#[derive(Debug, Clone)]
struct ImplicitSite {
    check: ImplicitCheckKind,
    site: SourceSite,
    mask: ExcSet,
    target: ThrowTarget,
}

#[derive(Debug, Clone)]
struct RuntimeSite {
    runtime_fn: String,
    declared: MethodRef,
    site: SourceSite,
    mask: ExcSet,
    target: ThrowTarget,
}

#[derive(Debug, Clone)]
struct ExplicitThrowSite {
    site: SourceSite,
    fixed_mask: ExcSet,
    catch_inputs: Vec<(usize, ExcSet)>,
    static_type_fallback: Option<String>,
    target: ThrowTarget,
}

#[derive(Debug, Clone)]
struct CallSite {
    dispatch: CallDispatchKind,
    declared: MethodRef,
    targets: Vec<usize>,
    site: SourceSite,
    target: ThrowTarget,
}

#[derive(Debug, Clone)]
struct ClassInitSite {
    class: String,
    clinits: Vec<usize>,
    site: SourceSite,
    target: ThrowTarget,
}

/// A `Class.getEnumConstants()` call site, linked through one shared summary node in the solver
/// so model building, graph edges and fixed-point evaluation scale as `O(sites + enums)` instead
/// of `O(sites * enums)`.
#[derive(Debug, Clone)]
struct EnumConstantsSite {
    site: SourceSite,
    target: ThrowTarget,
}

struct FunctionModel {
    method: MethodId,
    file: Option<String>,
    is_lambda_class: bool,
    has_nonstandard_dispatch: bool,
    dispatches: Vec<DispatchPlan>,
    num_catch_vals: usize,
    implicit_sites: Vec<ImplicitSite>,
    runtime_sites: Vec<RuntimeSite>,
    athrows: Vec<ExplicitThrowSite>,
    calls: Vec<CallSite>,
    class_inits: Vec<ClassInitSite>,
    enum_constants_sites: Vec<EnumConstantsSite>,
}

/// Completed closed-world exception analysis over all reachable methods.
pub struct ThrowsAnalysis {
    universe: ExcUniverse,
    sym_to_id: FxHashMap<String, usize>,
    methods: Vec<FunctionModel>,
    total_throws: Vec<ExcSet>,
    catch_val_sets: Vec<Vec<ExcSet>>,
    enum_values_ids: Vec<usize>,
    lazy_enum_classes: Vec<(String, Vec<usize>)>,
    enum_values_throws: ExcSet,
    lazy_enum_init_throws: ExcSet,
    pub stats: ThrowsStats,
}

impl ThrowsAnalysis {
    /// Looks up the internal method index for a compiled symbol name.
    pub(crate) fn method_id_by_symbol(&self, sym: &str) -> Option<usize> {
        self.sym_to_id.get(sym).copied()
    }

    /// Whether `m` had any dispatch block whose CFG deviated from the lifter's standard chain.
    pub(crate) fn method_has_nonstandard_dispatch(&self, m: usize) -> bool {
        self.methods[m].has_nonstandard_dispatch
    }

    /// Whether any checked subtype of `declared_exc` can escape method `m` in this build.
    pub(crate) fn method_throws_checked_subtype(
        &self,
        m: usize,
        metadata: &ProgramMetadata,
        declared_exc: &str,
    ) -> bool {
        self.total_throws[m].iter_ids().any(|id| {
            let name = &self.universe.names[id];
            is_checked_exception(metadata, name) == Some(true)
                && is_subtype_or_builtin(metadata, name, declared_exc)
        })
    }

    /// Returns every `(handler_bb, catch_class)` clause in method `m` that receives at least one
    /// matching exception under the converged whole-program solution.
    pub(crate) fn method_reachable_catch_clauses(
        &self,
        m: usize,
    ) -> FxHashSet<(Ptr<BasicBlock>, String)> {
        let func = &self.methods[m];
        let cvs = &self.catch_val_sets[m];
        let mut reached: FxHashSet<(Ptr<BasicBlock>, String)> = FxHashSet::default();

        let mut deliver = |target: &ThrowTarget, raised: &ExcSet| {
            if raised.is_empty() {
                return;
            }
            if let ThrowTarget::Dispatch(d_idx) = target {
                let plan = &func.dispatches[*d_idx];
                let mut rem = raised.clone();
                for clause in &plan.clauses {
                    let matched = rem.intersect(&clause.mask);
                    if !matched.is_empty() {
                        if let Some(ref catch_cls) = clause.catch_class {
                            reached.insert((clause.handler_bb, catch_cls.clone()));
                        }
                        rem = rem.subtract(&clause.mask);
                    }
                }
            }
        };

        for imp in &func.implicit_sites {
            deliver(&imp.target, &imp.mask);
        }
        for rt in &func.runtime_sites {
            deliver(&rt.target, &rt.mask);
        }
        for athrow in &func.athrows {
            let mut raised = athrow.fixed_mask.clone();
            for (cv, clip) in &athrow.catch_inputs {
                let flow = cvs[*cv].intersect(clip);
                raised.union_with(&flow);
            }
            deliver(&athrow.target, &raised);
        }
        for call in &func.calls {
            let mut raised = self.universe.empty();
            for &t in &call.targets {
                raised.union_with(&self.total_throws[t]);
            }
            deliver(&call.target, &raised);
        }
        for ci in &func.class_inits {
            let raised = class_init_throws(&self.universe, &self.total_throws, &ci.clinits);
            deliver(&ci.target, &raised);
        }
        for ec in &func.enum_constants_sites {
            deliver(&ec.target, &self.enum_values_throws);
            deliver(&ec.target, &self.lazy_enum_init_throws);
        }

        reached
    }

    /// Answers a `--check --throws` or `--throws-all` query as a structured report.
    pub fn answer_query(
        &self,
        entry_class: &str,
        query: &ThrowsQuery,
        is_library: impl Fn(&str) -> bool,
    ) -> ThrowsQueryReport {
        let result = match query {
            ThrowsQuery::AllProgramMethods => {
                let mut indices: Vec<usize> = self
                    .methods
                    .iter()
                    .enumerate()
                    .filter(|(_, m)| !m.is_lambda_class && !is_library(&m.method.class))
                    .map(|(i, _)| i)
                    .collect();
                indices.sort_by(|&a, &b| {
                    let ma = &self.methods[a].method;
                    let mb = &self.methods[b].method;
                    ma.class
                        .cmp(&mb.class)
                        .then_with(|| MethodRef::from(ma).method.cmp(&MethodRef::from(mb).method))
                        .then_with(|| ma.descriptor.cmp(&mb.descriptor))
                });
                let methods = indices
                    .into_iter()
                    .map(|m| self.build_method_report(m))
                    .collect();
                ThrowsQueryResult::Ok {
                    query: ThrowsQueryScope::ProgramMethods,
                    methods,
                }
            }
            ThrowsQuery::Method(raw) => match parse_method_query(raw) {
                None => ThrowsQueryResult::Error {
                    error: ThrowsQueryError::InvalidMethodQuery { query: raw.clone() },
                },
                Some(parsed) => {
                    let mut matches: Vec<usize> = self
                        .methods
                        .iter()
                        .enumerate()
                        .filter(|(_, m)| {
                            let MethodId {
                                class,
                                name,
                                descriptor,
                            } = &m.method;
                            let shown = shown(class, name, descriptor);
                            !shown.step
                                && shown.owner == parsed.class
                                && shown.name == parsed.method
                                && parsed
                                    .descriptor
                                    .as_deref()
                                    .is_none_or(|d| shown.descriptor == d)
                        })
                        .map(|(i, _)| i)
                        .collect();
                    let descriptor = |m: usize| MethodRef::from(&self.methods[m].method).descriptor;
                    matches.sort_by_key(|&m| descriptor(m));
                    // A method and its variant are one method to the program.
                    let signatures: Vec<&[usize]> = matches
                        .chunk_by(|&a, &b| descriptor(a) == descriptor(b))
                        .collect();
                    match signatures.as_slice() {
                        [] => ThrowsQueryResult::Error {
                            error: ThrowsQueryError::UnknownMethod { query: raw.clone() },
                        },
                        &[bodies] => ThrowsQueryResult::Ok {
                            query: ThrowsQueryScope::Method { query: raw.clone() },
                            methods: vec![self.build_merged_report(bodies)],
                        },
                        many => ThrowsQueryResult::Error {
                            error: ThrowsQueryError::AmbiguousMethod {
                                query: raw.clone(),
                                candidates: many
                                    .iter()
                                    .map(|bodies| MethodRef::from(&self.methods[bodies[0]].method))
                                    .collect(),
                            },
                        },
                    }
                }
            },
        };
        ThrowsQueryReport {
            schema_version: THROWS_JSON_SCHEMA_VERSION,
            entry_class: entry_class.to_owned(),
            analysis_scope: AnalysisScope::whole_program(entry_class),
            runtime_errors: RuntimeErrorPolicy::default_policy(),
            result,
        }
    }

    /// One report for the bodies of one method: every exception and reason of any of them.
    fn build_merged_report(&self, bodies: &[usize]) -> MethodThrowsReport {
        let mut reports = bodies.iter().map(|&m| self.build_method_report(m));
        let mut merged = reports.next().expect("a matched method has a body");
        let mut exceptions: BTreeMap<String, BTreeSet<ThrowReason>> = BTreeMap::new();
        for found in std::mem::take(&mut merged.exceptions)
            .into_iter()
            .chain(reports.flat_map(|report| report.exceptions))
        {
            exceptions
                .entry(found.class)
                .or_default()
                .extend(found.reasons);
        }
        merged.exceptions = exceptions
            .into_iter()
            .map(|(class, reasons)| ThrownException {
                class,
                reasons: reasons.into_iter().collect(),
            })
            .collect();
        merged
    }

    fn build_method_report(&self, m: usize) -> MethodThrowsReport {
        let func = &self.methods[m];
        let escaping_cvs = self.compute_escaping_catch_vals(m);
        let escape_mask = |target: &ThrowTarget| -> ExcSet {
            target_escape_mask(&self.universe, &func.dispatches, &escaping_cvs, target)
        };

        let mut reasons_by_exc: BTreeMap<usize, BTreeSet<ThrowReason>> = BTreeMap::new();
        for exc_id in self.total_throws[m].iter_ids() {
            reasons_by_exc.insert(exc_id, BTreeSet::new());
        }

        for imp in &func.implicit_sites {
            let esc = imp.mask.intersect(&escape_mask(&imp.target));
            for exc_id in esc.iter_ids() {
                if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                    set.insert(ThrowReason::ImplicitCheck {
                        check: imp.check,
                        site: imp.site.clone(),
                    });
                }
            }
        }

        for rt in &func.runtime_sites {
            let esc = rt.mask.intersect(&escape_mask(&rt.target));
            for exc_id in esc.iter_ids() {
                if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                    set.insert(ThrowReason::RuntimeNative {
                        runtime_fn: rt.runtime_fn.clone(),
                        declared: rt.declared.clone(),
                        site: rt.site.clone(),
                    });
                }
            }
        }

        for athrow in &func.athrows {
            let esc = athrow.fixed_mask.intersect(&escape_mask(&athrow.target));
            for exc_id in esc.iter_ids() {
                if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                    set.insert(ThrowReason::ExplicitThrow {
                        site: athrow.site.clone(),
                        static_type_fallback: athrow.static_type_fallback.clone(),
                    });
                }
            }
        }

        for call in &func.calls {
            let esc_target = escape_mask(&call.target);
            let mut per_exc_callees: BTreeMap<usize, BTreeSet<MethodRef>> = BTreeMap::new();
            for &callee_id in &call.targets {
                let esc = self.total_throws[callee_id].intersect(&esc_target);
                if esc.is_empty() {
                    continue;
                }
                let callee_ref = MethodRef::from(&self.methods[callee_id].method);
                for exc_id in esc.iter_ids() {
                    per_exc_callees
                        .entry(exc_id)
                        .or_default()
                        .insert(callee_ref.clone());
                }
            }
            for (exc_id, callees) in per_exc_callees {
                if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                    set.insert(ThrowReason::Call {
                        dispatch: call.dispatch,
                        declared: call.declared.clone(),
                        callees: callees.into_iter().collect(),
                        site: call.site.clone(),
                    });
                }
            }
        }

        for ci in &func.class_inits {
            let init_set = class_init_throws(&self.universe, &self.total_throws, &ci.clinits);
            let esc = init_set.intersect(&escape_mask(&ci.target));
            for exc_id in esc.iter_ids() {
                if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                    set.insert(ThrowReason::ClassInit {
                        class: ci.class.clone(),
                        site: ci.site.clone(),
                    });
                }
            }
        }

        for ec in &func.enum_constants_sites {
            let esc_target = escape_mask(&ec.target);
            if !self.enum_values_ids.is_empty() {
                let mut per_exc_callees: BTreeMap<usize, BTreeSet<MethodRef>> = BTreeMap::new();
                for &callee_id in &self.enum_values_ids {
                    let esc = self.total_throws[callee_id].intersect(&esc_target);
                    if esc.is_empty() {
                        continue;
                    }
                    let callee_ref = MethodRef::from(&self.methods[callee_id].method);
                    for exc_id in esc.iter_ids() {
                        per_exc_callees
                            .entry(exc_id)
                            .or_default()
                            .insert(callee_ref.clone());
                    }
                }
                for (exc_id, callees) in per_exc_callees {
                    if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                        set.insert(ThrowReason::Call {
                            dispatch: CallDispatchKind::RuntimeCallback,
                            declared: MethodRef {
                                class: "java/lang/Enum".to_owned(),
                                method: "values".to_owned(),
                                descriptor: "()[Ljava/lang/Enum;".to_owned(),
                            },
                            callees: callees.into_iter().collect(),
                            site: ec.site.clone(),
                        });
                    }
                }
            }
            for (enum_cls, clinits) in &self.lazy_enum_classes {
                let init_set = class_init_throws(&self.universe, &self.total_throws, clinits);
                let esc = init_set.intersect(&esc_target);
                for exc_id in esc.iter_ids() {
                    if let Some(set) = reasons_by_exc.get_mut(&exc_id) {
                        set.insert(ThrowReason::ClassInit {
                            class: enum_cls.clone(),
                            site: ec.site.clone(),
                        });
                    }
                }
            }
        }

        // Internal invariant: every bit in `total_throws[m]` entered through a finite solver chain
        // from one of the base site lists above (possibly through one or more `catch_val` rethrows).
        // `compute_escaping_catch_vals` mirrors the solver's catch-clause order and rethrow clips
        // identically, so every escaping bit has at least one attributed source site.
        let mut exceptions = Vec::with_capacity(reasons_by_exc.len());
        for (exc_id, reasons) in reasons_by_exc {
            assert!(
                !reasons.is_empty(),
                "escaping exception `{}` in `{}.{}` has no attributed reason",
                self.universe.names[exc_id],
                func.method.class,
                func.method.name
            );
            exceptions.push(ThrownException {
                class: self.universe.names[exc_id].clone(),
                reasons: reasons
                    .into_iter()
                    .map(leave_out_steps)
                    .collect::<BTreeSet<_>>()
                    .into_iter()
                    .collect(),
            });
        }
        exceptions.sort_by(|a, b| a.class.cmp(&b.class));

        let method = MethodRef::from(&func.method);
        MethodThrowsReport {
            class: method.class,
            method: method.method,
            descriptor: method.descriptor,
            file: func.file.clone(),
            exceptions,
        }
    }

    /// Computes, for each catch value `cv` in `m`, which caught exceptions can escape `m`
    /// through one or more rethrows (such as nested `finally` blocks or `catch { throw e; }`).
    fn compute_escaping_catch_vals(&self, m: usize) -> Vec<ExcSet> {
        let func = &self.methods[m];
        let mut escaping: Vec<ExcSet> = (0..func.num_catch_vals)
            .map(|_| self.universe.empty())
            .collect();
        if func.num_catch_vals == 0 {
            return escaping;
        }
        let max_rounds = func.num_catch_vals * self.universe.names.len().max(1) + 2;
        for round in 0..max_rounds {
            let mut changed = false;
            for athrow in &func.athrows {
                if athrow.catch_inputs.is_empty() {
                    continue;
                }
                let athrow_esc =
                    target_escape_mask(&self.universe, &func.dispatches, &escaping, &athrow.target);
                for (cv, clip) in &athrow.catch_inputs {
                    let passed = athrow_esc.intersect(clip);
                    let flow = passed.intersect(&self.catch_val_sets[m][*cv]);
                    changed |= escaping[*cv].union_with(&flow);
                }
            }
            if !changed {
                return escaping;
            }
            assert!(
                round + 1 < max_rounds,
                "escaping catch-value fixed point exceeded bound {max_rounds}"
            );
        }
        escaping
    }
}

fn target_escape_mask(
    universe: &ExcUniverse,
    dispatches: &[DispatchPlan],
    escaping_cvs: &[ExcSet],
    target: &ThrowTarget,
) -> ExcSet {
    match target {
        ThrowTarget::Escapes => universe.all_mask.clone(),
        ThrowTarget::Dispatch(d_idx) => {
            let plan = &dispatches[*d_idx];
            let mut rem = universe.all_mask.clone();
            let mut esc = universe.empty();
            for clause in &plan.clauses {
                let matched = rem.intersect(&clause.mask);
                for &cv in &clause.catch_val_ids {
                    let via_cv = matched.intersect(&escaping_cvs[cv]);
                    esc.union_with(&via_cv);
                }
                rem = rem.subtract(&clause.mask);
            }
            if plan.escapes_unmatched {
                esc.union_with(&rem);
            }
            esc
        }
    }
}

/// Exceptions raised by `jrt_init_class` given the `<clinit>` methods in its lazy predecessor
/// chain (JLS §12.4.2): any `Error` escapes directly, any non-`Error` is wrapped in
/// `ExceptionInInitializerError`, and any modeled failure leaves the class erroneous so a later
/// guard throws `NoClassDefFoundError`. Follow-on `NoClassDefFoundError` caused solely by an
/// excluded `OutOfMemoryError` or `StackOverflowError` in an otherwise clean initializer is
/// excluded by `RuntimeErrorPolicy`.
fn class_init_throws(universe: &ExcUniverse, total_throws: &[ExcSet], clinits: &[usize]) -> ExcSet {
    let mut combined = universe.empty();
    for &cid in clinits {
        combined.union_with(&total_throws[cid]);
    }
    if combined.is_empty() {
        return combined;
    }
    let mut out = combined.intersect(&universe.error_mask);
    let non_errors = combined.subtract(&universe.error_mask);
    if !non_errors.is_empty() {
        out.insert(universe.must_id(CLS_EIIE));
    }
    out.insert(universe.must_id(CLS_NCDFE));
    out
}

struct ParsedMethodQuery {
    class: String,
    method: String,
    descriptor: Option<String>,
}

/// A call reason without the steps that have no name: such callees are left out, and a call to
/// such a method is named as a call to the method that makes it.
fn leave_out_steps(mut reason: ThrowReason) -> ThrowReason {
    if let ThrowReason::Call {
        declared,
        callees,
        site,
        ..
    } = &mut reason
    {
        callees.retain(|callee| !callee.method.is_empty());
        if declared.method.is_empty() {
            *declared = MethodRef {
                class: site.class.clone(),
                method: site.method.clone(),
                descriptor: site.descriptor.clone(),
            };
        }
    }
    reason
}

fn parse_method_query(raw: &str) -> Option<ParsedMethodQuery> {
    let (prefix, descriptor) = match raw.find('(') {
        Some(idx) => (&raw[..idx], Some(raw[idx..].to_owned())),
        None => (raw, None),
    };
    let dot = prefix.rfind('.')?;
    let raw_class = &prefix[..dot];
    let method = &prefix[dot + 1..];
    if raw_class.is_empty() || method.is_empty() {
        return None;
    }
    Some(ParsedMethodQuery {
        class: raw_class.replace('.', "/"),
        method: method.to_owned(),
        descriptor,
    })
}

// ---------------------------------------------------------------------------------------------
// Core Solver

/// Runs the closed-world exception-set analysis on a post-optimization `LiftedProgram`.
pub fn analyze(
    ctx: &Context,
    lifted: &LiftedProgram,
    layout: &ProgramLayout,
    reach: &Reachability,
) -> ThrowsAnalysis {
    let metadata = &lifted.metadata;
    let layouts = layout.view(metadata);
    let mut universe = ExcUniverse::build(metadata, reach);

    let mut funcs: Vec<(String, FuncOp)> = Vec::new();
    let mut sym_to_id: FxHashMap<String, usize> = FxHashMap::default();
    let mut defined_syms: FxHashSet<String> = FxHashSet::default();
    for op_ptr in lifted.module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
            let sym = func.get_symbol_name(ctx).to_string();
            let id = funcs.len();
            sym_to_id.insert(sym.clone(), id);
            defined_syms.insert(sym.clone());
            funcs.push((sym, func));
        }
    }
    let removed_empty: FxHashSet<String> = FxHashSet::default();
    let callable = CallableFuncs {
        defined: &defined_syms,
        removed: &removed_empty,
    };

    let mut instantiated_sorted: Vec<String> = reach.instantiated.iter().cloned().collect();
    instantiated_sorted.sort();

    let mut init_chain_cache: FxHashMap<String, Vec<usize>> = FxHashMap::default();
    let mut enum_classes: Vec<&str> = metadata
        .classes
        .iter()
        .filter(|c| c.super_name.as_deref() == Some("java/lang/Enum"))
        .map(|c| c.name.as_str())
        .collect();
    enum_classes.sort_unstable();

    let mut enum_values_ids: Vec<usize> = Vec::new();
    let mut lazy_enum_classes: Vec<(String, Vec<usize>)> = Vec::new();
    let mut lazy_enum_clinit_set: BTreeSet<usize> = BTreeSet::new();
    for cls in enum_classes {
        let info = metadata.get(cls).expect("enum class in metadata");
        if let Some(m) = info
            .methods
            .iter()
            .find(|m| m.is_static && m.name == "values" && m.descriptor.starts_with("()"))
            && let Some(&id) = sym_to_id.get(&m.symbol)
        {
            enum_values_ids.push(id);
        }
        if reach.class_init.is_lazy(cls) {
            let clinits =
                lazy_init_clinits(metadata, reach, &sym_to_id, &mut init_chain_cache, cls);
            if !clinits.is_empty() {
                for &cid in &clinits {
                    lazy_enum_clinit_set.insert(cid);
                }
                lazy_enum_classes.push((cls.to_owned(), clinits));
            }
        }
    }
    let lazy_enum_clinits: Vec<usize> = lazy_enum_clinit_set.into_iter().collect();

    let mut resolver = DispatchResolver::new(metadata, layouts, &instantiated_sorted, &sym_to_id);

    let mut models = Vec::with_capacity(funcs.len());
    let mut nonstandard_dispatch_blocks = 0usize;

    for (sym, func) in &funcs {
        let model = build_function_model(
            ctx,
            lifted,
            metadata,
            reach,
            &callable,
            &mut resolver,
            &sym_to_id,
            &mut init_chain_cache,
            &mut universe,
            sym,
            *func,
            &mut nonstandard_dispatch_blocks,
        );
        models.push(model);
    }

    // Build dependency graph (calls, lazy class-init `<clinit>` edges, and one shared summary
    // node for `Class.getEnumConstants()`) and partition into SCCs. Routing all
    // `getEnumConstants` sites through node `n` keeps edges and per-round work `O(sites + enums)`.
    let n = models.len();
    let has_enum_constants_sites = models.iter().any(|m| !m.enum_constants_sites.is_empty());
    let enum_summary_node = (has_enum_constants_sites
        && (!enum_values_ids.is_empty() || !lazy_enum_clinits.is_empty()))
    .then_some(n);
    let node_count = n + usize::from(enum_summary_node.is_some());

    let mut adj: Vec<Vec<usize>> = Vec::with_capacity(node_count);
    for m in &models {
        let mut seen = FxHashSet::default();
        let mut list = Vec::new();
        for c in &m.calls {
            for &t in &c.targets {
                if seen.insert(t) {
                    list.push(t);
                }
            }
        }
        for ci in &m.class_inits {
            for &cid in &ci.clinits {
                if seen.insert(cid) {
                    list.push(cid);
                }
            }
        }
        if let Some(enode) = enum_summary_node
            && !m.enum_constants_sites.is_empty()
            && seen.insert(enode)
        {
            list.push(enode);
        }
        adj.push(list);
    }
    if enum_summary_node.is_some() {
        let mut seen = FxHashSet::default();
        let mut list = Vec::new();
        for &id in &enum_values_ids {
            if seen.insert(id) {
                list.push(id);
            }
        }
        for &cid in &lazy_enum_clinits {
            if seen.insert(cid) {
                list.push(cid);
            }
        }
        adj.push(list);
    }

    let sccs = tarjan_sccs(node_count, &adj);
    let num_sccs = sccs.len();
    let max_scc_size = sccs.iter().map(Vec::len).max().unwrap_or(0);

    let mut total_throws: Vec<ExcSet> = (0..n).map(|_| universe.empty()).collect();
    let mut catch_val_sets: Vec<Vec<ExcSet>> = models
        .iter()
        .map(|m| (0..m.num_catch_vals).map(|_| universe.empty()).collect())
        .collect();
    let mut enum_values_throws = universe.empty();
    let mut lazy_enum_init_throws = universe.empty();

    let mut total_method_evals = 0usize;
    let exc_height = universe.names.len().max(1);

    for scc in &sccs {
        let has_cycle = scc.len() > 1 || adj[scc[0]].contains(&scc[0]);
        let has_rethrow = scc.iter().any(|&node| {
            node < n
                && models[node]
                    .athrows
                    .iter()
                    .any(|a| !a.catch_inputs.is_empty())
        });
        let total_cv: usize = scc
            .iter()
            .filter(|&&node| node < n)
            .map(|&m| models[m].num_catch_vals)
            .sum();
        let summary_sets = usize::from(enum_summary_node.is_some_and(|e| scc.contains(&e))) * 2;
        // Each changing iteration adds at least one bit to some method, catch value, or summary set.
        let max_rounds = (scc.len() + total_cv + summary_sets) * exc_height + 2;

        let mut round = 0usize;
        loop {
            round += 1;
            assert!(
                round <= max_rounds,
                "throws fixed point exceeded bound {max_rounds} on SCC of size {}",
                scc.len()
            );
            let mut changed = false;
            for &node in scc {
                if enum_summary_node == Some(node) {
                    let mut val_union = universe.empty();
                    for &id in &enum_values_ids {
                        val_union.union_with(&total_throws[id]);
                    }
                    changed |= enum_values_throws.union_with(&val_union);
                    let init_union =
                        class_init_throws(&universe, &total_throws, &lazy_enum_clinits);
                    changed |= lazy_enum_init_throws.union_with(&init_union);
                    continue;
                }
                let m = node;
                total_method_evals += 1;
                let func = &models[m];
                let mut out = total_throws[m].clone();
                let mut cvs = catch_val_sets[m].clone();

                let route = |target: &ThrowTarget,
                             raised: &ExcSet,
                             out: &mut ExcSet,
                             cvs: &mut [ExcSet]|
                 -> bool {
                    if raised.is_empty() {
                        return false;
                    }
                    match target {
                        ThrowTarget::Escapes => out.union_with(raised),
                        ThrowTarget::Dispatch(d_idx) => {
                            let plan = &func.dispatches[*d_idx];
                            let mut rem = raised.clone();
                            let mut ch = false;
                            for clause in &plan.clauses {
                                let matched = rem.intersect(&clause.mask);
                                if !matched.is_empty() {
                                    for &cv in &clause.catch_val_ids {
                                        ch |= cvs[cv].union_with(&matched);
                                    }
                                    rem = rem.subtract(&clause.mask);
                                }
                            }
                            if plan.escapes_unmatched && !rem.is_empty() {
                                ch |= out.union_with(&rem);
                            }
                            ch
                        }
                    }
                };

                for imp in &func.implicit_sites {
                    changed |= route(&imp.target, &imp.mask, &mut out, &mut cvs);
                }
                for rt in &func.runtime_sites {
                    changed |= route(&rt.target, &rt.mask, &mut out, &mut cvs);
                }
                for athrow in &func.athrows {
                    let mut raised = athrow.fixed_mask.clone();
                    for (cv, clip) in &athrow.catch_inputs {
                        let flow = cvs[*cv].intersect(clip);
                        raised.union_with(&flow);
                    }
                    changed |= route(&athrow.target, &raised, &mut out, &mut cvs);
                }
                for call in &func.calls {
                    let mut raised = universe.empty();
                    for &t in &call.targets {
                        raised.union_with(&total_throws[t]);
                    }
                    changed |= route(&call.target, &raised, &mut out, &mut cvs);
                }
                for ci in &func.class_inits {
                    let raised = class_init_throws(&universe, &total_throws, &ci.clinits);
                    changed |= route(&ci.target, &raised, &mut out, &mut cvs);
                }
                for ec in &func.enum_constants_sites {
                    changed |= route(&ec.target, &enum_values_throws, &mut out, &mut cvs);
                    changed |= route(&ec.target, &lazy_enum_init_throws, &mut out, &mut cvs);
                }

                total_throws[m] = out;
                catch_val_sets[m] = cvs;
            }
            if !changed || (!has_cycle && !has_rethrow) {
                break;
            }
        }
    }

    let stats = ThrowsStats {
        reachable_methods: n,
        universe_size: universe.names.len(),
        num_sccs,
        max_scc_size,
        total_method_evals,
        nonstandard_dispatch_blocks,
    };

    ThrowsAnalysis {
        universe,
        sym_to_id,
        methods: models,
        total_throws,
        catch_val_sets,
        enum_values_ids,
        lazy_enum_classes,
        enum_values_throws,
        lazy_enum_init_throws,
        stats,
    }
}

fn lazy_init_clinits(
    metadata: &ProgramMetadata,
    reach: &Reachability,
    sym_to_id: &FxHashMap<String, usize>,
    cache: &mut FxHashMap<String, Vec<usize>>,
    class_name: &str,
) -> Vec<usize> {
    if let Some(cached) = cache.get(class_name) {
        return cached.clone();
    }
    let mut visited: FxHashSet<String> = FxHashSet::default();
    let mut queue: VecDeque<String> = VecDeque::new();
    let mut clinits: BTreeSet<usize> = BTreeSet::new();

    if visited.insert(class_name.to_owned()) {
        queue.push_back(class_name.to_owned());
    }
    while let Some(cls) = queue.pop_front() {
        if !reach.class_init.is_lazy(&cls) {
            continue;
        }
        if let Some(info) = metadata.get(&cls)
            && let Some(ref sym) = info.clinit_symbol
            && let Some(&id) = sym_to_id.get(sym)
        {
            clinits.insert(id);
        }
        for pred in metadata.init_predecessors(&cls) {
            if visited.insert(pred.to_owned()) {
                queue.push_back(pred.to_owned());
            }
        }
    }

    let out: Vec<usize> = clinits.into_iter().collect();
    cache.insert(class_name.to_owned(), out.clone());
    out
}

/// The functions a dispatched call can select on an instantiated class.
#[derive(Debug, Clone)]
pub(crate) struct DispatchTargets {
    pub(crate) compiled: Vec<usize>,
    pub(crate) runtime: Vec<String>,
}

pub(crate) struct DispatchResolver<'a> {
    metadata: &'a ProgramMetadata,
    pub(crate) layouts: Layouts<'a>,
    instantiated: &'a [String],
    sym_to_id: &'a FxHashMap<String, usize>,
    vtable_cache: FxHashMap<(String, usize), DispatchTargets>,
    itable_cache: FxHashMap<(String, u32, usize), DispatchTargets>,
}

impl<'a> DispatchResolver<'a> {
    /// `instantiated` is sorted, so the targets come in a fixed order.
    pub(crate) fn new(
        metadata: &'a ProgramMetadata,
        layouts: Layouts<'a>,
        instantiated: &'a [String],
        sym_to_id: &'a FxHashMap<String, usize>,
    ) -> Self {
        Self {
            metadata,
            layouts,
            instantiated,
            sym_to_id,
            vtable_cache: FxHashMap::default(),
            itable_cache: FxHashMap::default(),
        }
    }

    pub(crate) fn resolve_vtable(&mut self, receiver: &str, slot: usize) -> DispatchTargets {
        let key = (receiver.to_owned(), slot);
        if let Some(cached) = self.vtable_cache.get(&key) {
            return cached.clone();
        }
        let mut compiled = Vec::new();
        let mut seen_compiled = FxHashSet::default();
        let mut runtime = Vec::new();
        let mut seen_runtime = FxHashSet::default();

        for cls in self.instantiated {
            if !self.metadata.is_subtype(cls, receiver) {
                continue;
            }
            let layout = self
                .layouts
                .class(cls)
                .unwrap_or_else(|| panic!("instantiated class `{cls}` has no layout"));
            let entry = layout.vtable.get(slot).unwrap_or_else(|| {
                panic!(
                    "vtable slot {slot} out of bounds for `{cls}` (len {})",
                    layout.vtable.len()
                )
            });
            let Some(ref sym) = entry.impl_symbol else {
                continue;
            };
            if entry.is_runtime {
                if seen_runtime.insert(sym.clone()) {
                    runtime.push(sym.clone());
                }
            } else {
                let &id = self.sym_to_id.get(sym).unwrap_or_else(|| {
                    panic!("vtable target `{sym}` on `{cls}` missing from compiled module")
                });
                if seen_compiled.insert(id) {
                    compiled.push(id);
                }
            }
        }
        let res = DispatchTargets { compiled, runtime };
        self.vtable_cache.insert(key, res.clone());
        res
    }

    pub(crate) fn resolve_itable(
        &mut self,
        interface: &str,
        interface_id: u32,
        slot: usize,
    ) -> DispatchTargets {
        let key = (interface.to_owned(), interface_id, slot);
        if let Some(cached) = self.itable_cache.get(&key) {
            return cached.clone();
        }
        let mut compiled = Vec::new();
        let mut seen_compiled = FxHashSet::default();
        let mut runtime = Vec::new();
        let mut seen_runtime = FxHashSet::default();

        for cls in self.instantiated {
            if !self.metadata.is_subtype(cls, interface) {
                continue;
            }
            let layout = self
                .layouts
                .class(cls)
                .unwrap_or_else(|| panic!("instantiated class `{cls}` has no layout"));
            let itable = layout
                .itables
                .iter()
                .find(|t| t.interface_id == interface_id)
                .unwrap_or_else(|| panic!("`{cls}` implements `{interface}` without an itable"));
            let Some((ref sym, is_runtime)) = itable.methods[slot] else {
                continue;
            };
            if is_runtime {
                if seen_runtime.insert(sym.clone()) {
                    runtime.push(sym.clone());
                }
            } else {
                let &id = self.sym_to_id.get(sym).unwrap_or_else(|| {
                    panic!("itable target `{sym}` on `{cls}` missing from compiled module")
                });
                if seen_compiled.insert(id) {
                    compiled.push(id);
                }
            }
        }
        let res = DispatchTargets { compiled, runtime };
        self.itable_cache.insert(key, res.clone());
        res
    }
}

#[allow(
    clippy::too_many_arguments,
    reason = "One function, the program-wide analyses it reads and the caches all functions share."
)]
fn build_function_model(
    ctx: &Context,
    lifted: &LiftedProgram,
    metadata: &ProgramMetadata,
    reach: &Reachability,
    callable: &CallableFuncs<'_>,
    resolver: &mut DispatchResolver<'_>,
    sym_to_id: &FxHashMap<String, usize>,
    init_chain_cache: &mut FxHashMap<String, Vec<usize>>,
    universe: &mut ExcUniverse,
    sym: &str,
    func: FuncOp,
    nonstandard_dispatch_blocks: &mut usize,
) -> FunctionModel {
    let method = lifted.func_methods[sym].clone();
    let file = lifted.op_frames.source_files.get(&method.class).cloned();
    let is_lambda_class = lifted.lambda_captures.contains_key(&method.class);
    let nonstandard_before = *nonstandard_dispatch_blocks;

    let mut dispatches: Vec<DispatchPlan> = Vec::new();
    let mut dispatch_map: FxHashMap<Ptr<BasicBlock>, usize> = FxHashMap::default();
    let mut val_to_cv: FxHashMap<Value, usize> = FxHashMap::default();
    let mut catch_vals_of: FxHashMap<Value, Vec<usize>> = FxHashMap::default();
    let mut num_catch_vals = 0usize;

    let mut get_or_trace_dispatch = |bb: Ptr<BasicBlock>| -> usize {
        if let Some(&idx) = dispatch_map.get(&bb) {
            return idx;
        }
        let plan = trace_dispatch(
            ctx,
            metadata,
            universe,
            bb,
            &mut val_to_cv,
            &mut catch_vals_of,
            &mut num_catch_vals,
            nonstandard_dispatch_blocks,
        );
        let idx = dispatches.len();
        dispatches.push(plan);
        dispatch_map.insert(bb, idx);
        idx
    };

    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            if Operation::is_op::<JavaCheckExceptionOp>(op, ctx) {
                let disp = op.deref(ctx).get_successor(1);
                get_or_trace_dispatch(disp);
            } else if Operation::is_op::<JavaThrowOp>(op, ctx)
                && let Some(next) = op.deref(ctx).get_next()
                && Operation::is_op::<JavaBrOp>(next, ctx)
            {
                let disp = next.deref(ctx).get_successor(0);
                get_or_trace_dispatch(disp);
            }
        }
    }

    let flow_maps = collect_value_flow_maps(ctx, func);

    let mut implicit_sites = Vec::new();
    let mut runtime_sites = Vec::new();
    let mut athrows = Vec::new();
    let mut calls = Vec::new();
    let mut class_inits = Vec::new();
    let mut enum_constants_sites = Vec::new();

    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            let target = throw_target_of(ctx, op, &dispatch_map);

            macro_rules! record_implicit {
                ($check:expr) => {{
                    let check = $check;
                    let mask = universe.must_singleton(check.exception_class());
                    implicit_sites.push(ImplicitSite {
                        check,
                        site: SourceSite::from_op(lifted, sym, op),
                        mask,
                        target: target.clone(),
                    });
                }};
            }

            if let Some(o) = Operation::get_op::<JavaGetFieldOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    record_implicit!(ImplicitCheckKind::Null);
                }
            } else if let Some(o) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    record_implicit!(ImplicitCheckKind::Null);
                }
            } else if let Some(o) = Operation::get_op::<JavaArrayLengthOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    record_implicit!(ImplicitCheckKind::Null);
                }
            } else if let Some(o) = Operation::get_op::<JavaArrayGetOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    record_implicit!(ImplicitCheckKind::Null);
                }
                if !o.is_inbounds(ctx) {
                    record_implicit!(ImplicitCheckKind::Bounds);
                }
            } else if let Some(o) = Operation::get_op::<JavaArraySetOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    record_implicit!(ImplicitCheckKind::Null);
                }
                if !o.is_inbounds(ctx) {
                    record_implicit!(ImplicitCheckKind::Bounds);
                }
                if o.elem_kind(ctx) == ElemKind::Ref && !o.is_store_safe(ctx) {
                    record_implicit!(ImplicitCheckKind::ArrayStore);
                }
            } else if Operation::is_op::<JavaCheckCastOp>(op, ctx) {
                record_implicit!(ImplicitCheckKind::Cast);
            } else if is_int_div_or_rem(ctx, op) {
                let rhs = op.deref(ctx).get_operand(1);
                if !is_nonzero_const_int(ctx, rhs) {
                    record_implicit!(ImplicitCheckKind::Arithmetic);
                }
            } else if Operation::is_op::<JavaNewArrayOp>(op, ctx) {
                let len = op.deref(ctx).get_operand(0);
                if !is_nonneg_const_i32(ctx, len) {
                    record_implicit!(ImplicitCheckKind::NegativeSize);
                }
            } else if Operation::is_op::<JavaMultiNewArrayOp>(op, ctx) {
                let num_ops = op.deref(ctx).get_num_operands();
                let all_nonneg =
                    (0..num_ops).all(|i| is_nonneg_const_i32(ctx, op.deref(ctx).get_operand(i)));
                if !all_nonneg {
                    record_implicit!(ImplicitCheckKind::NegativeSize);
                }
            } else if Operation::is_op::<JavaNullCheckOp>(op, ctx)
                || Operation::is_op::<JavaMonitorEnterOp>(op, ctx)
                || Operation::is_op::<JavaMonitorExitOp>(op, ctx)
            {
                record_implicit!(ImplicitCheckKind::Null);
            } else if Operation::is_op::<JavaThrowOp>(op, ctx) {
                let exc_val = op.deref(ctx).get_operand(0);
                let resolved = resolve_athrow_value(
                    ctx,
                    metadata,
                    universe,
                    exc_val,
                    &catch_vals_of,
                    &flow_maps,
                );
                if resolved.may_be_null {
                    record_implicit!(ImplicitCheckKind::Null);
                }
                if !resolved.fixed_mask.is_empty() || !resolved.catch_inputs.is_empty() {
                    athrows.push(ExplicitThrowSite {
                        site: SourceSite::from_op(lifted, sym, op),
                        fixed_mask: resolved.fixed_mask,
                        catch_inputs: resolved.catch_inputs,
                        static_type_fallback: resolved.static_type_fallback,
                        target: target.clone(),
                    });
                }
            } else if let Some(class_name) = Operation::get_op::<JavaInitClassOp>(op, ctx)
                .map(|guard| guard.class_name(ctx))
                .or_else(|| {
                    // A label throws what its enum's guard throws. The lifter admits only an enum
                    // whose `values()` returns a clone of its constants array, which fails only
                    // with the `NullPointerException` `jrt_enum_label` clears, or by running out
                    // of heap or stack.
                    Operation::get_op::<JavaEnumLabelOp>(op, ctx).map(|label| label.class_name(ctx))
                })
                && reach.class_init.is_lazy(&class_name)
            {
                let clinits =
                    lazy_init_clinits(metadata, reach, sym_to_id, init_chain_cache, &class_name);
                if !clinits.is_empty() {
                    class_inits.push(ClassInitSite {
                        class: class_name,
                        clinits,
                        site: SourceSite::from_op(lifted, sym, op),
                        target: target.clone(),
                    });
                }
            }

            let call_info = if let Some(o) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
                Some((
                    CallDispatchKind::Static,
                    o.owner(ctx),
                    o.name(ctx),
                    o.descriptor(ctx),
                    false,
                    classify_static(
                        metadata,
                        callable,
                        &o.owner(ctx),
                        &o.name(ctx),
                        &o.descriptor(ctx),
                    ),
                ))
            } else if let Some(o) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
                let cn = o.checks_receiver_null(ctx);
                Some((
                    CallDispatchKind::Special,
                    o.owner(ctx),
                    o.name(ctx),
                    o.descriptor(ctx),
                    cn,
                    classify_special(
                        metadata,
                        callable,
                        &o.owner(ctx),
                        &o.name(ctx),
                        &o.descriptor(ctx),
                    ),
                ))
            } else if let Some(o) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
                let cn = op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx);
                Some((
                    CallDispatchKind::Virtual,
                    o.owner(ctx),
                    o.name(ctx),
                    o.descriptor(ctx),
                    cn,
                    classify_virtual(
                        metadata,
                        resolver.layouts,
                        callable,
                        &o.owner(ctx),
                        &o.name(ctx),
                        &o.descriptor(ctx),
                    ),
                ))
            } else if let Some(o) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
                let cn = op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx);
                Some((
                    CallDispatchKind::Interface,
                    o.owner(ctx),
                    o.name(ctx),
                    o.descriptor(ctx),
                    cn,
                    classify_interface(
                        metadata,
                        resolver.layouts,
                        callable,
                        &o.owner(ctx),
                        &o.name(ctx),
                        &o.descriptor(ctx),
                    ),
                ))
            } else {
                None
            };

            if let Some((dispatch, owner, name, descriptor, checks_null, call_target)) = call_info {
                if checks_null {
                    record_implicit!(ImplicitCheckKind::Null);
                }
                let site = SourceSite::from_op(lifted, sym, op);
                let declared = MethodRef::named(&owner, &name, &descriptor);
                let recv_handled = dispatch != CallDispatchKind::Static;

                macro_rules! record_runtime {
                    ($rt_sym:expr, $recv_checked_already:expr) => {{
                        let rt_sym: &str = $rt_sym;
                        let recv_checked_already: bool = $recv_checked_already;
                        let spec = brolga_rt::lookup_runtime_fn(rt_sym)
                            .unwrap_or_else(|| panic!("unknown runtime function `{rt_sym}`"));
                        let mut mask = universe.empty();
                        for &exc in spec.throws.exceptions {
                            mask.insert(universe.must_id(exc));
                        }
                        if spec.throws.arg_npe
                            || (spec.throws.receiver_npe && !recv_checked_already)
                        {
                            mask.insert(universe.must_id(CLS_NPE));
                        }
                        if !mask.is_empty() {
                            runtime_sites.push(RuntimeSite {
                                runtime_fn: rt_sym.to_owned(),
                                declared: declared.clone(),
                                site: site.clone(),
                                mask,
                                target: target.clone(),
                            });
                        }
                        for cb in brolga_rt::VIRTUAL_CALLBACKS
                            .iter()
                            .filter(|c| c.caller == rt_sym)
                        {
                            let operand_class = |idx: usize| -> Option<String> {
                                if idx < op.deref(ctx).get_num_operands() {
                                    let v = unwrap_upcast(ctx, op.deref(ctx).get_operand(idx));
                                    ref_descriptor(ctx, v).filter(|d| !d.starts_with('['))
                                } else {
                                    None
                                }
                            };
                            let hint = match (rt_sym, cb.name) {
                                ("jrt_string_value_of_obj", "toString")
                                | ("jrt_object_to_string", "hashCode") => operand_class(0),
                                (
                                    "jrt_throwable_init_cause" | "jrt_throwable_init_cause_method",
                                    "toString",
                                ) => operand_class(1),
                                (_, "fillInStackTrace" | "getLocalizedMessage" | "getMessage") => {
                                    operand_class(0).or_else(|| Some(owner.clone()))
                                }
                                _ => None,
                            };
                            let recv_cls = hint
                                .as_deref()
                                .filter(|c| metadata.is_subtype(c, cb.receiver))
                                .unwrap_or(cb.receiver);
                            let dt = resolver.resolve_vtable(recv_cls, cb.slot);
                            if !dt.compiled.is_empty() {
                                calls.push(CallSite {
                                    dispatch: CallDispatchKind::RuntimeCallback,
                                    declared: MethodRef {
                                        class: recv_cls.to_owned(),
                                        method: cb.name.to_owned(),
                                        descriptor: cb.descriptor.to_owned(),
                                    },
                                    targets: dt.compiled,
                                    site: site.clone(),
                                    target: target.clone(),
                                });
                            }
                            for r in dt.runtime {
                                let rs = brolga_rt::lookup_runtime_fn(&r)
                                    .unwrap_or_else(|| panic!("unknown callback runtime fn `{r}`"));
                                let mut rm = universe.empty();
                                for &exc in rs.throws.exceptions {
                                    rm.insert(universe.must_id(exc));
                                }
                                if rs.throws.arg_npe {
                                    rm.insert(universe.must_id(CLS_NPE));
                                }
                                if !rm.is_empty() {
                                    runtime_sites.push(RuntimeSite {
                                        runtime_fn: r,
                                        declared: MethodRef {
                                            class: recv_cls.to_owned(),
                                            method: cb.name.to_owned(),
                                            descriptor: cb.descriptor.to_owned(),
                                        },
                                        site: site.clone(),
                                        mask: rm,
                                        target: target.clone(),
                                    });
                                }
                            }
                        }
                        if brolga_rt::ENUM_VALUES_CALLERS.contains(&rt_sym) {
                            enum_constants_sites.push(EnumConstantsSite {
                                site: site.clone(),
                                target: target.clone(),
                            });
                        }
                    }};
                }

                match call_target {
                    CallTarget::Erased
                    | CallTarget::CurrentThread
                    | CallTarget::Inline(InlineStringCall::Length | InlineStringCall::IsEmpty) => {}
                    CallTarget::Inline(InlineStringCall::CharAt) => {
                        runtime_sites.push(RuntimeSite {
                            runtime_fn: "inline_string_char_at".to_owned(),
                            declared,
                            site,
                            mask: universe.must_singleton(CLS_SIOOBE),
                            target: target.clone(),
                        });
                    }
                    CallTarget::Inline(InlineStringCall::HashCode) => {
                        record_runtime!("jrt_string_hash_code", recv_handled);
                    }
                    CallTarget::Runtime(rt_sym) => {
                        record_runtime!(rt_sym, recv_handled);
                    }
                    CallTarget::ExceptionInit(init) => {
                        record_runtime!(init.runtime_sym, true);
                    }
                    CallTarget::Direct(target_sym) => {
                        let &tid = resolver.sym_to_id.get(&target_sym).unwrap_or_else(|| {
                            panic!("direct call target `{target_sym}` missing from compiled module")
                        });
                        calls.push(CallSite {
                            dispatch,
                            declared,
                            targets: vec![tid],
                            site,
                            target: target.clone(),
                        });
                    }
                    CallTarget::VTable { receiver, slot } => {
                        let dt = resolver.resolve_vtable(&receiver, slot);
                        if !dt.compiled.is_empty() {
                            calls.push(CallSite {
                                dispatch,
                                declared: declared.clone(),
                                targets: dt.compiled,
                                site: site.clone(),
                                target: target.clone(),
                            });
                        }
                        for r in dt.runtime {
                            record_runtime!(&r, true);
                        }
                    }
                    CallTarget::ITable {
                        interface,
                        interface_id,
                        slot,
                    } => {
                        let dt = resolver.resolve_itable(&interface, interface_id, slot);
                        if !dt.compiled.is_empty() {
                            calls.push(CallSite {
                                dispatch,
                                declared: declared.clone(),
                                targets: dt.compiled,
                                site: site.clone(),
                                target: target.clone(),
                            });
                        }
                        for r in dt.runtime {
                            record_runtime!(&r, true);
                        }
                    }
                    CallTarget::Unresolved(kind) => {
                        panic!("unresolved call in checked program: {kind:?}");
                    }
                }
            }
        }
    }

    let has_nonstandard_dispatch = *nonstandard_dispatch_blocks > nonstandard_before;
    FunctionModel {
        method,
        file,
        is_lambda_class,
        has_nonstandard_dispatch,
        dispatches,
        num_catch_vals,
        implicit_sites,
        runtime_sites,
        athrows,
        calls,
        class_inits,
        enum_constants_sites,
    }
}

pub(crate) fn is_int_div_or_rem(ctx: &Context, op: Ptr<Operation>) -> bool {
    Operation::get_op::<JavaBinOp>(op, ctx).is_some_and(|bin| {
        matches!(bin.kind(ctx), JavaBinOpKind::Div | JavaBinOpKind::Rem)
            && op
                .deref(ctx)
                .get_result(0)
                .get_type(ctx)
                .deref(ctx)
                .is::<IntegerType>()
    })
}

pub(crate) fn is_nonzero_const_int(ctx: &Context, val: Value) -> bool {
    match val.defining_op() {
        Some(def) => {
            if let Some(c) = Operation::get_op::<JavaConstIntOp>(def, ctx) {
                c.value(ctx) != 0
            } else if let Some(c) = Operation::get_op::<JavaConstLongOp>(def, ctx) {
                c.value(ctx) != 0
            } else {
                false
            }
        }
        None => false,
    }
}

pub(crate) fn is_nonneg_const_i32(ctx: &Context, val: Value) -> bool {
    val.defining_op()
        .and_then(|def| Operation::get_op::<JavaConstIntOp>(def, ctx))
        .is_some_and(|c| c.value(ctx) >= 0)
}

fn throw_target_of(
    ctx: &Context,
    op: Ptr<Operation>,
    dispatch_map: &FxHashMap<Ptr<BasicBlock>, usize>,
) -> ThrowTarget {
    if let Some(next) = op.deref(ctx).get_next() {
        if Operation::is_op::<JavaCheckExceptionOp>(next, ctx) {
            let disp = next.deref(ctx).get_successor(1);
            return ThrowTarget::Dispatch(dispatch_map[&disp]);
        }
        if Operation::is_op::<JavaThrowOp>(op, ctx) && Operation::is_op::<JavaBrOp>(next, ctx) {
            let disp = next.deref(ctx).get_successor(0);
            return ThrowTarget::Dispatch(dispatch_map[&disp]);
        }
    }
    ThrowTarget::Escapes
}

/// Traces a lifter-generated exception dispatch chain starting at `dispatch_bb`. If any block
/// deviates from the verified chain shape, falls back conservatively to escaping everything.
#[allow(
    clippy::too_many_arguments,
    reason = "One dispatch chain, and the function's catch value tables it extends."
)]
fn trace_dispatch(
    ctx: &Context,
    metadata: &ProgramMetadata,
    universe: &mut ExcUniverse,
    dispatch_bb: Ptr<BasicBlock>,
    val_to_cv: &mut FxHashMap<Value, usize>,
    catch_vals_of: &mut FxHashMap<Value, Vec<usize>>,
    num_catch_vals: &mut usize,
    nonstandard: &mut usize,
) -> DispatchPlan {
    let fallback = |nonstandard: &mut usize| -> DispatchPlan {
        *nonstandard += 1;
        DispatchPlan {
            clauses: Vec::new(),
            escapes_unmatched: true,
        }
    };

    let Some(first) = dispatch_bb.deref(ctx).iter(ctx).next() else {
        return fallback(nonstandard);
    };
    if !Operation::is_op::<JavaCatchExceptionOp>(first, ctx) {
        return fallback(nonstandard);
    }
    let exc_val = first.deref(ctx).get_result(0);
    let mut clauses = Vec::new();
    let mut cur_bb = dispatch_bb;
    let mut visited = FxHashSet::default();

    loop {
        if !visited.insert(cur_bb) {
            return fallback(nonstandard);
        }
        let block_ops: Vec<Ptr<Operation>> = cur_bb.deref(ctx).iter(ctx).collect();
        let Some(&term) = block_ops.last() else {
            return fallback(nonstandard);
        };

        if Operation::is_op::<JavaUnwindReturnOp>(term, ctx) {
            return DispatchPlan {
                clauses,
                escapes_unmatched: true,
            };
        }

        if Operation::is_op::<JavaBrOp>(term, ctx)
            && block_ops
                .iter()
                .any(|&o| Operation::is_op::<JavaClearExceptionOp>(o, ctx))
        {
            let cvs = bind_handler_catch_vals(
                ctx,
                term,
                exc_val,
                val_to_cv,
                catch_vals_of,
                num_catch_vals,
            );
            let handler_bb = term.deref(ctx).get_successor(0);
            clauses.push(CatchClause {
                catch_class: None,
                handler_bb,
                mask: universe.all_mask.clone(),
                catch_val_ids: cvs,
            });
            return DispatchPlan {
                clauses,
                escapes_unmatched: false,
            };
        }

        if Operation::is_op::<JavaCondBrOp>(term, ctx)
            && let Some(cond_def) = term.deref(ctx).get_operand(0).defining_op()
            && let Some(io) = Operation::get_op::<JavaInstanceOfOp>(cond_def, ctx)
            && unwrap_upcast(ctx, cond_def.deref(ctx).get_operand(0)) == exc_val
        {
            let catch_cls = io.target(ctx);
            let accept_bb = term.deref(ctx).get_successor(0);
            let next_bb = term.deref(ctx).get_successor(1);
            let accept_ops: Vec<Ptr<Operation>> = accept_bb.deref(ctx).iter(ctx).collect();
            let has_clear = accept_ops
                .iter()
                .any(|&o| Operation::is_op::<JavaClearExceptionOp>(o, ctx));
            let Some(&br) = accept_ops.last() else {
                return fallback(nonstandard);
            };
            if !has_clear || !Operation::is_op::<JavaBrOp>(br, ctx) {
                return fallback(nonstandard);
            }
            let cvs =
                bind_handler_catch_vals(ctx, br, exc_val, val_to_cv, catch_vals_of, num_catch_vals);
            let handler_bb = br.deref(ctx).get_successor(0);
            let mask = universe.subtypes_mask(metadata, &catch_cls);
            clauses.push(CatchClause {
                catch_class: Some(catch_cls),
                handler_bb,
                mask,
                catch_val_ids: cvs,
            });
            cur_bb = next_bb;
            continue;
        }

        return fallback(nonstandard);
    }
}

/// Allocates or reuses catch-value IDs for the handler block argument(s) receiving `exc_val`
/// (reusing the same ID when multiple dispatch blocks share one `finally` handler).
fn bind_handler_catch_vals(
    ctx: &Context,
    br_op: Ptr<Operation>,
    exc_val: Value,
    val_to_cv: &mut FxHashMap<Value, usize>,
    catch_vals_of: &mut FxHashMap<Value, Vec<usize>>,
    num_catch_vals: &mut usize,
) -> Vec<usize> {
    let mut ids = Vec::new();
    let handler_bb = br_op.deref(ctx).get_successor(0);
    let op_ref = br_op.deref(ctx);
    let n_ops = op_ref.get_num_operands();
    for i in 0..n_ops {
        let arg = unwrap_upcast(ctx, op_ref.get_operand(i));
        if arg == exc_val && i < handler_bb.deref(ctx).get_num_arguments() {
            let bb_arg = handler_bb.deref(ctx).get_argument(i);
            let id = *val_to_cv.entry(bb_arg).or_insert_with(|| {
                let id = *num_catch_vals;
                *num_catch_vals += 1;
                catch_vals_of.entry(bb_arg).or_default().push(id);
                id
            });
            if !ids.contains(&id) {
                ids.push(id);
            }
        }
    }
    let exc_cv = *num_catch_vals;
    *num_catch_vals += 1;
    catch_vals_of.entry(exc_val).or_default().push(exc_cv);
    ids.push(exc_cv);
    ids
}

pub(crate) struct ValueFlowMaps {
    pub(crate) block_arg_preds: FxHashMap<Value, Vec<Value>>,
    pub(crate) incomplete_block_args: FxHashSet<Value>,
    pub(crate) slot_stores: FxHashMap<u16, Vec<Value>>,
}

pub(crate) fn collect_value_flow_maps(ctx: &Context, func: FuncOp) -> ValueFlowMaps {
    let mut block_arg_preds: FxHashMap<Value, Vec<Value>> = FxHashMap::default();
    let mut incomplete_block_args: FxHashSet<Value> = FxHashSet::default();
    let mut slot_stores: FxHashMap<u16, Vec<Value>> = FxHashMap::default();

    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                let stored = op.deref(ctx).get_operand(0);
                if ref_descriptor(ctx, stored).is_some() {
                    slot_stores.entry(store.slot(ctx)).or_default().push(stored);
                }
            }
        }
        let Some(term) = bb.deref(ctx).iter(ctx).last() else {
            continue;
        };
        let succ_count = term.deref(ctx).get_num_successors();
        for succ_idx in 0..succ_count {
            let succ = term.deref(ctx).get_successor(succ_idx);
            let n_args = succ.deref(ctx).get_num_arguments();
            if n_args == 0 {
                continue;
            }
            let forwarded = if let Some(br) = Operation::get_op::<JavaBrOp>(term, ctx) {
                Some(br.successor_operands(ctx, succ_idx))
            } else if let Some(cbr) = Operation::get_op::<JavaCondBrOp>(term, ctx) {
                Some(cbr.successor_operands(ctx, succ_idx))
            } else {
                Operation::get_op::<JavaSwitchOp>(term, ctx)
                    .map(|sw| sw.successor_operands(ctx, succ_idx))
            };
            match forwarded {
                Some(vals) if vals.len() == n_args => {
                    for (i, val) in vals.into_iter().enumerate() {
                        block_arg_preds
                            .entry(succ.deref(ctx).get_argument(i))
                            .or_default()
                            .push(val);
                    }
                }
                _ => {
                    for i in 0..n_args {
                        incomplete_block_args.insert(succ.deref(ctx).get_argument(i));
                    }
                }
            }
        }
    }

    ValueFlowMaps {
        block_arg_preds,
        incomplete_block_args,
        slot_stores,
    }
}

struct ResolvedAthrow {
    fixed_mask: ExcSet,
    catch_inputs: Vec<(usize, ExcSet)>,
    may_be_null: bool,
    static_type_fallback: Option<String>,
}

const ATHROW_RESOLVE_STEP_LIMIT: usize = 64;

fn resolve_athrow_value(
    ctx: &Context,
    metadata: &ProgramMetadata,
    universe: &mut ExcUniverse,
    val: Value,
    catch_vals_of: &FxHashMap<Value, Vec<usize>>,
    flow: &ValueFlowMaps,
) -> ResolvedAthrow {
    let mut fixed_mask = universe.empty();
    let mut catch_inputs_map: BTreeMap<usize, ExcSet> = BTreeMap::new();
    let mut may_be_null = false;
    let mut static_type_fallback: Option<String> = None;

    // Track the union of exception clips already explored for each SSA value so a second arrival
    // at the same value under a different cast (such as `c ? (A) t : (B) t` or `c ? (A) t : t`)
    // explores the uncovered bits instead of being dropped.
    let mut seen_mask: FxHashMap<Value, ExcSet> = FxHashMap::default();
    let mut work: Vec<(Value, ExcSet)> = vec![(val, universe.all_mask.clone())];
    let mut steps = 0usize;

    let fallback = |universe: &mut ExcUniverse,
                    cur: Value,
                    delta: &ExcSet,
                    fixed_mask: &mut ExcSet,
                    may_be_null: &mut bool,
                    static_type_fallback: &mut Option<String>| {
        let ty = ref_descriptor(ctx, cur).unwrap_or_else(|| CLS_THROWABLE.to_owned());
        let m = universe.subtypes_mask(metadata, &ty).intersect(delta);
        fixed_mask.union_with(&m);
        *may_be_null = true;
        *static_type_fallback = Some(ty);
    };

    while let Some((cur, clip)) = work.pop() {
        let cur = unwrap_upcast(ctx, cur);
        let delta = match seen_mask.get(&cur) {
            Some(seen) => clip.subtract(seen),
            None => clip,
        };
        if delta.is_empty() {
            continue;
        }
        seen_mask
            .entry(cur)
            .or_insert_with(|| universe.empty())
            .union_with(&delta);

        steps += 1;
        if steps > ATHROW_RESOLVE_STEP_LIMIT {
            fallback(
                universe,
                cur,
                &delta,
                &mut fixed_mask,
                &mut may_be_null,
                &mut static_type_fallback,
            );
            continue;
        }

        if let Some(cvs) = catch_vals_of.get(&cur) {
            for &cv in cvs {
                catch_inputs_map
                    .entry(cv)
                    .or_insert_with(|| universe.empty())
                    .union_with(&delta);
            }
            continue;
        }

        match cur.defining_entity() {
            DefiningEntity::Op(def) => {
                if let Some(new_op) = Operation::get_op::<JavaNewOp>(def, ctx) {
                    let cls = new_op.class_name(ctx);
                    let m = universe.must_singleton(&cls).intersect(&delta);
                    fixed_mask.union_with(&m);
                } else if Operation::is_op::<JavaConstNullOp>(def, ctx) {
                    may_be_null = true;
                } else if let Some(cc) = Operation::get_op::<JavaCheckCastOp>(def, ctx) {
                    let target = cc.target(ctx);
                    let t_mask = universe.subtypes_mask(metadata, &target);
                    let next_clip = delta.intersect(&t_mask);
                    if next_clip.is_empty() {
                        // Disjoint casts can only pass `null`, which `athrow` turns into NPE.
                        may_be_null = true;
                    } else {
                        work.push((def.deref(ctx).get_operand(0), next_clip));
                    }
                } else if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(def, ctx)
                    && let Some(stores) = flow.slot_stores.get(&load.slot(ctx))
                    && !stores.is_empty()
                {
                    for &s in stores {
                        work.push((s, delta.clone()));
                    }
                } else {
                    fallback(
                        universe,
                        cur,
                        &delta,
                        &mut fixed_mask,
                        &mut may_be_null,
                        &mut static_type_fallback,
                    );
                }
            }
            DefiningEntity::Block(_) => {
                if !flow.incomplete_block_args.contains(&cur)
                    && let Some(preds) = flow.block_arg_preds.get(&cur)
                    && !preds.is_empty()
                {
                    for &p in preds {
                        work.push((p, delta.clone()));
                    }
                } else {
                    fallback(
                        universe,
                        cur,
                        &delta,
                        &mut fixed_mask,
                        &mut may_be_null,
                        &mut static_type_fallback,
                    );
                }
            }
        }
    }

    ResolvedAthrow {
        fixed_mask,
        catch_inputs: catch_inputs_map.into_iter().collect(),
        may_be_null,
        static_type_fallback,
    }
}

pub(crate) fn ref_descriptor(ctx: &Context, val: Value) -> Option<String> {
    val.get_type(ctx)
        .deref(ctx)
        .downcast_ref::<JavaRefType>()
        .map(|r| r.descriptor().to_owned())
}

/// Iterative Tarjan SCC in bottom-up topological order (callees before callers).
pub(crate) fn tarjan_sccs(n: usize, adj: &[Vec<usize>]) -> Vec<Vec<usize>> {
    struct State<'a> {
        adj: &'a [Vec<usize>],
        index: usize,
        indices: Vec<Option<usize>>,
        lowlink: Vec<usize>,
        on_stack: Vec<bool>,
        stack: Vec<usize>,
        sccs: Vec<Vec<usize>>,
    }

    fn strongconnect(v: usize, st: &mut State<'_>) {
        let mut frames: Vec<(usize, usize)> = vec![(v, 0)];
        st.indices[v] = Some(st.index);
        st.lowlink[v] = st.index;
        st.index += 1;
        st.stack.push(v);
        st.on_stack[v] = true;

        while let Some((u, next_i)) = frames.pop() {
            if next_i < st.adj[u].len() {
                let w = st.adj[u][next_i];
                frames.push((u, next_i + 1));
                if st.indices[w].is_none() {
                    st.indices[w] = Some(st.index);
                    st.lowlink[w] = st.index;
                    st.index += 1;
                    st.stack.push(w);
                    st.on_stack[w] = true;
                    frames.push((w, 0));
                } else if st.on_stack[w] {
                    st.lowlink[u] = st.lowlink[u].min(st.indices[w].expect("visited"));
                }
            } else {
                if st.lowlink[u] == st.indices[u].expect("visited") {
                    let mut scc = Vec::new();
                    while let Some(w) = st.stack.pop() {
                        st.on_stack[w] = false;
                        scc.push(w);
                        if w == u {
                            break;
                        }
                    }
                    st.sccs.push(scc);
                }
                if let Some(&(parent, _)) = frames.last() {
                    st.lowlink[parent] = st.lowlink[parent].min(st.lowlink[u]);
                }
            }
        }
    }

    let mut st = State {
        adj,
        index: 0,
        indices: vec![None; n],
        lowlink: vec![0; n],
        on_stack: vec![false; n],
        stack: Vec::new(),
        sccs: Vec::new(),
    };
    for v in 0..n {
        if st.indices[v].is_none() {
            strongconnect(v, &mut st);
        }
    }
    st.sccs
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_method_query_handles_dots_slashes_and_descriptors() {
        let a = parse_method_query("pkg.Foo.bar").unwrap();
        assert_eq!(a.class, "pkg/Foo");
        assert_eq!(a.method, "bar");
        assert_eq!(a.descriptor, None);

        let b = parse_method_query("pkg/Foo.bar(II)I").unwrap();
        assert_eq!(b.class, "pkg/Foo");
        assert_eq!(b.method, "bar");
        assert_eq!(b.descriptor.as_deref(), Some("(II)I"));

        let c = parse_method_query("pkg.Foo.<init>(Ljava/lang/String;)V").unwrap();
        assert_eq!(c.class, "pkg/Foo");
        assert_eq!(c.method, "<init>");
        assert_eq!(c.descriptor.as_deref(), Some("(Ljava/lang/String;)V"));

        assert!(parse_method_query("NoDot").is_none());
        assert!(parse_method_query(".bar").is_none());
        assert!(parse_method_query("Foo.").is_none());
    }
}
