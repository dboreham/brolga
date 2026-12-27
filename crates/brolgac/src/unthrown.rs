//! Findings for declared checked exceptions that cannot be thrown and unreachable `catch`
//! handlers (`--check --check-exceptions=immediate` and `--check-exceptions=transitive`).
//!
//! Two scopes are kept strictly separate:
//! - **Local** (`--check-exceptions=immediate`): analyzes pre-optimization reachable IR
//!   against bytecode-declared callee `throws` clauses. Every finding holds for any program
//!   containing the method.
//! - **Whole-program** (`--check-exceptions=transitive`): adds closed-world facts from post-optimizer
//!   [`ThrowsAnalysis`]. Findings that depend on this build's reachable implementations or
//!   interprocedural optimizations use distinct `whole_program_*` kinds and stay off unless asked
//!   for.

use std::{
    collections::{BTreeMap, BTreeSet},
    fmt::{self, Write as _},
};

use brolga_frontend::{
    BytecodeSite, ClassInfo, FindingLocation, LiftedProgram, MethodId, MethodInfo, ProgramMetadata,
    java_dialect::{
        ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBrOp,
        JavaCatchExceptionOp, JavaCheckCastOp, JavaCheckExceptionOp, JavaClearExceptionOp,
        JavaCondBrOp, JavaConstNullOp, JavaEnumLabelOp, JavaGetFieldOp, JavaGetStaticOp,
        JavaInitClassOp, JavaInstanceOfOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp,
        JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp, JavaMonitorEnterOp,
        JavaMonitorExitOp, JavaMultiNewArrayOp, JavaNewArrayOp, JavaNewOp, JavaNullCheckOp,
        JavaPutFieldOp, JavaPutStaticOp, JavaThrowOp, JavaUnwindReturnOp,
    },
    shown_names::{CONCATENATION, member},
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::FuncOp,
    },
    common_traits::Named,
    context::{Context, Ptr},
    linked_list::{ContainsLinkedList, LinkedList},
    operation::Operation,
    value::{DefiningEntity, Value},
};
use rustc_hash::{FxHashMap, FxHashSet};
use serde::Serialize;

use crate::{
    opt::unwrap_upcast,
    throws::{
        CLS_AE, CLS_AIOOBE, CLS_ASE, CLS_CCE, CLS_ERROR, CLS_NASE, CLS_NPE, CLS_RUNTIME_EXCEPTION,
        CLS_THROWABLE, MethodRef, ThrowsAnalysis, ValueFlowMaps, catches_excluded_vm_error,
        collect_value_flow_maps, is_checked_exception, is_int_div_or_rem, is_nonneg_const_i32,
        is_nonzero_const_int, is_subtype_or_builtin, ref_descriptor,
    },
};

/// Scope requested with `--check-exceptions`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ExceptionCheckScope {
    /// Local facts only: hold for any program containing the method.
    Local,
    /// Local facts plus whole-program facts that hold for this closed-world build.
    WholeProgram,
}

/// Structured exception finding kind. Local and whole-program facts use distinct variants so
/// callers and consumers never conflate a property of the method with a property of this build.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ExceptionFindingKind {
    /// A declared checked exception cannot escape this method under any callee.
    LocalUnthrownDeclaredException { exception: String },
    /// A declared checked exception cannot escape this method in this closed-world build, though
    /// callees declare it (or a throw path was eliminated using whole-program facts).
    WholeProgramUnthrownDeclaredException {
        exception: String,
        #[serde(skip_serializing_if = "Vec::is_empty")]
        declaring_callees: Vec<MethodRef>,
    },
    /// A `catch` handler cannot be reached by any exception of its caught type or a subtype under
    /// any callee.
    LocalUnreachableCatch { caught: String },
    /// A `catch` handler cannot be reached in this closed-world build, though local calls or
    /// checks could deliver a matching exception in another program.
    WholeProgramUnreachableCatch { caught: String },
}

impl fmt::Display for ExceptionFindingKind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::LocalUnthrownDeclaredException { exception } => write!(
                f,
                "declared checked exception `{}` cannot be thrown (local)",
                java_name(exception)
            ),
            Self::WholeProgramUnthrownDeclaredException {
                exception,
                declaring_callees,
            } => {
                write!(
                    f,
                    "declared checked exception `{}` is never thrown in this build (whole-program",
                    java_name(exception)
                )?;
                if declaring_callees.is_empty() {
                    write!(f, "; no reachable throw path survives)")
                } else {
                    write!(f, "; declared by ")?;
                    for (i, c) in declaring_callees.iter().enumerate() {
                        if i > 0 {
                            write!(f, ", ")?;
                        }
                        let name = member(&java_name(&c.class), &c.method, &c.descriptor);
                        f.write_str(&name)?;
                    }
                    write!(f, ")")
                }
            }
            Self::LocalUnreachableCatch { caught } => write!(
                f,
                "catch handler for `{}` cannot be reached (local)",
                java_name(caught)
            ),
            Self::WholeProgramUnreachableCatch { caught } => write!(
                f,
                "catch handler for `{}` cannot be reached in this build (whole-program)",
                java_name(caught)
            ),
        }
    }
}

/// One structured exception-analysis finding in a program method.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Serialize)]
pub struct ExceptionFinding {
    pub kind: ExceptionFindingKind,
    pub location: FindingLocation,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub file: Option<String>,
}

/// Summary and findings of an exception check run.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ExceptionFindingsReport {
    pub scope: ExceptionCheckScope,
    pub scope_note: String,
    pub findings: Vec<ExceptionFinding>,
}

/// Whether exception-finding analysis ran.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum ExceptionFindingsSection {
    Analyzed(ExceptionFindingsReport),
    /// The program does not compile, so exception findings were not computed.
    NotRun {
        unsupported_findings: usize,
    },
}

impl ExceptionFindingsSection {
    /// Formats the exception-findings section for `--check --format=text`.
    pub fn format_text(&self, out: &mut String) {
        match self {
            Self::NotRun {
                unsupported_findings,
            } => {
                let noun = if *unsupported_findings == 1 {
                    "finding"
                } else {
                    "findings"
                };
                let _ = writeln!(
                    out,
                    "\nException findings: not run ({unsupported_findings} unsupported {noun})"
                );
            }
            Self::Analyzed(report) => {
                let scope_label = match report.scope {
                    ExceptionCheckScope::Local => "local",
                    ExceptionCheckScope::WholeProgram => "local + whole-program",
                };
                let _ = writeln!(
                    out,
                    "\nException findings ({scope_label}): {}",
                    report.findings.len()
                );
                let _ = writeln!(out, "  Note: {}", report.scope_note);
                if report.findings.is_empty() {
                    out.push_str("  (no findings)\n");
                } else {
                    for finding in &report.findings {
                        let _ = writeln!(out, "  - {}: {}", finding.location, finding.kind);
                    }
                }
            }
        }
    }
}

fn java_name(internal: &str) -> String {
    internal.replace('/', ".")
}

fn scope_note(scope: ExceptionCheckScope, entry_class: &str) -> String {
    match scope {
        ExceptionCheckScope::Local => {
            "Local findings hold for any program containing the method: nothing in the method \
             body can throw the exception (or reach the catch) under any implementation of its \
             callees. Run with --check-exceptions=transitive to include closed-world findings for \
             this build."
                .to_owned()
        }
        ExceptionCheckScope::WholeProgram => format!(
            "Includes local findings (hold in any program) and whole-program findings (hold only \
             for this closed-world build from `{}`). Whole-program findings are marked explicitly \
             and may not hold if the method is used with other implementations or callers.",
            java_name(entry_class)
        ),
    }
}

// ---------------------------------------------------------------------------------------------
// Local Bitset & Universe

#[derive(Debug, Clone, PartialEq, Eq, Default)]
struct LocalExcSet {
    words: Vec<u64>,
}

impl LocalExcSet {
    fn empty(num_words: usize) -> Self {
        Self {
            words: vec![0; num_words],
        }
    }

    fn insert(&mut self, id: usize) {
        let w = id / 64;
        self.words[w] |= 1u64 << (id % 64);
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

/// Universe for local analysis: includes every `Throwable` subclass in `ProgramMetadata`
/// (including abstract and uninstantiated exception classes) plus any class named in `Exceptions`
/// attributes or catch clauses, and core implicit/runtime exception classes.
struct LocalExcUniverse {
    names: Vec<String>,
    id_of: FxHashMap<String, usize>,
    num_words: usize,
    all_mask: LocalExcSet,
    checked_mask: LocalExcSet,
    unchecked_mask: LocalExcSet,
    error_mask: LocalExcSet,
    subtype_masks: FxHashMap<String, LocalExcSet>,
}

impl LocalExcUniverse {
    fn build(metadata: &ProgramMetadata, extra_names: &BTreeSet<String>) -> Self {
        let mut names: BTreeSet<String> = BTreeSet::new();
        for cls in &metadata.classes {
            if is_subtype_or_builtin(metadata, &cls.name, CLS_THROWABLE) {
                names.insert(cls.name.clone());
            }
            for m in &cls.methods {
                for exc in &m.declared_exceptions {
                    names.insert(exc.clone());
                }
            }
        }
        for name in extra_names {
            names.insert(name.clone());
        }
        for builtin in [
            CLS_THROWABLE,
            CLS_ERROR,
            "java/lang/Exception",
            CLS_RUNTIME_EXCEPTION,
            CLS_NPE,
            CLS_AIOOBE,
            CLS_CCE,
            CLS_AE,
            CLS_NASE,
            CLS_ASE,
            "java/lang/CloneNotSupportedException",
            "java/lang/InterruptedException",
        ] {
            names.insert(builtin.to_owned());
        }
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
        let mut all_mask = LocalExcSet::empty(num_words);
        let mut checked_mask = LocalExcSet::empty(num_words);
        let mut unchecked_mask = LocalExcSet::empty(num_words);
        let mut error_mask = LocalExcSet::empty(num_words);

        for (i, name) in names.iter().enumerate() {
            all_mask.insert(i);
            if is_subtype_or_builtin(metadata, name, CLS_ERROR) {
                error_mask.insert(i);
                unchecked_mask.insert(i);
            } else if is_subtype_or_builtin(metadata, name, CLS_RUNTIME_EXCEPTION) {
                unchecked_mask.insert(i);
            } else if is_checked_exception(metadata, name) == Some(true) {
                checked_mask.insert(i);
            }
        }

        Self {
            names,
            id_of,
            num_words,
            all_mask,
            checked_mask,
            unchecked_mask,
            error_mask,
            subtype_masks: FxHashMap::default(),
        }
    }

    fn empty(&self) -> LocalExcSet {
        LocalExcSet::empty(self.num_words)
    }

    fn singleton(&self, name: &str) -> LocalExcSet {
        let mut s = self.empty();
        if let Some(&id) = self.id_of.get(name) {
            s.insert(id);
        }
        s
    }

    fn subtypes_mask(&mut self, metadata: &ProgramMetadata, super_type: &str) -> LocalExcSet {
        if let Some(cached) = self.subtype_masks.get(super_type) {
            return cached.clone();
        }
        let mask = if super_type == CLS_THROWABLE {
            self.all_mask.clone()
        } else {
            let mut m = self.empty();
            for (i, cls) in self.names.iter().enumerate() {
                if is_subtype_or_builtin(metadata, cls, super_type) {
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

// ---------------------------------------------------------------------------------------------
// Pre-opt Local Snapshot

#[derive(Debug, Clone)]
enum LocalThrowTarget {
    Escapes,
    Dispatch(usize),
}

#[derive(Debug, Clone)]
struct LocalCatchClause {
    catch_class: Option<String>,
    handler_bb: Ptr<BasicBlock>,
    mask: LocalExcSet,
    catch_val_ids: Vec<usize>,
}

#[derive(Debug, Clone)]
struct LocalDispatchPlan {
    clauses: Vec<LocalCatchClause>,
    escapes_unmatched: bool,
}

#[derive(Debug, Clone)]
struct LocalAthrow {
    fixed_mask: LocalExcSet,
    catch_inputs: Vec<(usize, LocalExcSet)>,
    target: LocalThrowTarget,
}

#[derive(Debug, Clone)]
struct LocalCall {
    declared: MethodRef,
    checked_mask: LocalExcSet,
    total_mask: LocalExcSet,
    target: LocalThrowTarget,
}

#[derive(Debug, Clone)]
struct LocalCatchInfo {
    handler_bb: Option<Ptr<BasicBlock>>,
    catch_class: String,
    site: Option<BytecodeSite>,
    locally_reached: bool,
}

struct LocalMethodModel {
    method: MethodId,
    file: Option<String>,
    first_line: Option<u32>,
    is_lambda_class: bool,
    has_nonstandard_dispatch: bool,
    /// Checked exceptions that can locally escape this method under some callee.
    local_escaping_checked: LocalExcSet,
    /// For each checked exception bit in `local_escaping_checked`, the declaring callees whose
    /// declared `throws` can escape this method locally.
    local_escaping_callees: BTreeMap<usize, BTreeSet<MethodRef>>,
    /// Distinct non-VM-error typed catch handlers discovered in pre-opt IR.
    catch_handlers: Vec<LocalCatchInfo>,
}

/// Pre-optimization local analysis snapshot for every reachable method.
pub(crate) struct LocalSnapshot {
    universe: LocalExcUniverse,
    methods_by_sym: FxHashMap<String, LocalMethodModel>,
    ordered_syms: Vec<String>,
}

impl LocalSnapshot {
    /// Captures local exception models from pre-optimization pruned IR (`lifted.module`).
    pub(crate) fn build(ctx: &Context, lifted: &LiftedProgram) -> Self {
        let metadata = &lifted.metadata;
        let mut funcs: Vec<(String, FuncOp)> = Vec::new();
        let mut extra_names: BTreeSet<String> = BTreeSet::new();

        for op_ptr in lifted.module.get_body(ctx, 0).deref(ctx).iter(ctx) {
            if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
                let sym = func.get_symbol_name(ctx).to_string();
                for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
                    for op in bb.deref(ctx).iter(ctx) {
                        if let Some(io) = Operation::get_op::<JavaInstanceOfOp>(op, ctx) {
                            extra_names.insert(io.target(ctx));
                        } else if let Some(cc) = Operation::get_op::<JavaCheckCastOp>(op, ctx) {
                            extra_names.insert(cc.target(ctx));
                        }
                    }
                }
                funcs.push((sym, func));
            }
        }

        let mut universe = LocalExcUniverse::build(metadata, &extra_names);
        let mut methods_by_sym = FxHashMap::default();
        let mut ordered_syms = Vec::with_capacity(funcs.len());

        for (sym, func) in funcs {
            let model = build_local_method_model(ctx, lifted, metadata, &mut universe, &sym, func);
            ordered_syms.push(sym.clone());
            methods_by_sym.insert(sym, model);
        }

        Self {
            universe,
            methods_by_sym,
            ordered_syms,
        }
    }

    fn local_throws_checked_subtype(
        &self,
        sym: &str,
        metadata: &ProgramMetadata,
        declared_exc: &str,
    ) -> bool {
        let Some(model) = self.methods_by_sym.get(sym) else {
            return false;
        };
        model.local_escaping_checked.iter_ids().any(|id| {
            let name = &self.universe.names[id];
            is_subtype_or_builtin(metadata, name, declared_exc)
        })
    }

    fn local_escaping_callees_for(
        &self,
        sym: &str,
        metadata: &ProgramMetadata,
        declared_exc: &str,
    ) -> Vec<MethodRef> {
        let Some(model) = self.methods_by_sym.get(sym) else {
            return Vec::new();
        };
        let mut out: BTreeSet<MethodRef> = BTreeSet::new();
        for (&exc_id, callees) in &model.local_escaping_callees {
            let name = &self.universe.names[exc_id];
            if is_subtype_or_builtin(metadata, name, declared_exc) {
                for c in callees {
                    out.insert(c.clone());
                }
            }
        }
        out.into_iter().collect()
    }
}

/// Built-in `java/lang/Object` declarations omitted from `Object.methods` so its vtable slot
/// layout matches `brolga-rt`'s `THROWABLE_*_SLOT` constants.
fn builtin_object_declared_exceptions(name: &str, descriptor: &str) -> &'static [&'static str] {
    match (name, descriptor) {
        ("clone", "()Ljava/lang/Object;") => &["java/lang/CloneNotSupportedException"],
        ("finalize", "()V") => &["java/lang/Throwable"],
        ("wait", "()V" | "(J)V" | "(JI)V") => &["java/lang/InterruptedException"],
        _ => &[],
    }
}

/// Whether the JDK's `Object` declares `name descriptor` and the bundled `Object` does not. Each
/// such member declares a checked exception, so the list above is the whole answer.
pub(crate) fn object_member_missing_here(name: &str, descriptor: &str) -> bool {
    !builtin_object_declared_exceptions(name, descriptor).is_empty()
}

/// Resolves the declared checked exceptions of a bytecode call `(owner, name, descriptor)`.
/// Returns `None` if the target cannot be resolved and must be treated conservatively.
fn resolve_call_declared_checked(
    metadata: &ProgramMetadata,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> Option<Vec<String>> {
    // Array methods (`clone`, `equals`, `hashCode`, `toString`, `getClass`) declare no checked
    // exceptions (JLS §10.7).
    if owner.starts_with('[') {
        return Some(Vec::new());
    }
    if owner == "java/lang/Object" {
        if name == "<init>" && descriptor == "()V" {
            return Some(Vec::new());
        }
        let builtin = builtin_object_declared_exceptions(name, descriptor);
        if !builtin.is_empty() {
            return Some(builtin.iter().map(|&s| s.to_owned()).collect());
        }
    }
    // The compiler's own calls for string concatenation, which the runtime answers.
    if owner == CONCATENATION {
        return Some(Vec::new());
    }
    if let Some(resolved) = metadata.resolve_method(owner, name, descriptor) {
        let mut out = resolved.method.declared_exceptions.clone();
        if resolved.declarer.name == "java/lang/Object" {
            for &exc in builtin_object_declared_exceptions(name, descriptor) {
                if !out.iter().any(|e| e == exc) {
                    out.push(exc.to_owned());
                }
            }
        }
        // When `owner` is an abstract class or interface that does not declare the method itself,
        // conservatively union all maximally-specific superinterface declarations.
        if resolved.declarer.is_interface
            && let Some(owner_cls) = metadata.get(owner)
        {
            for cand in metadata.maximally_specific_methods(owner_cls, name, descriptor) {
                for exc in &cand.method.declared_exceptions {
                    if !out.iter().any(|e| e == exc) {
                        out.push(exc.clone());
                    }
                }
            }
        }
        return Some(out);
    }
    // Inherited `Object.clone` / `Object.finalize` / `Object.wait` not listed in `Object.methods`.
    let obj_builtin = builtin_object_declared_exceptions(name, descriptor);
    if !obj_builtin.is_empty() {
        return Some(obj_builtin.iter().map(|&s| s.to_owned()).collect());
    }
    // Built-in constructors and runtime intrinsics (`Object.<init>`, `Throwable.<init>`,
    // `String`, `Class`, `System`, etc.) are known when `owner` is in `metadata`.
    if metadata.get(owner).is_some() {
        return Some(Vec::new());
    }
    None
}

fn is_trivially_nonthrowing_call(owner: &str, name: &str, descriptor: &str) -> bool {
    owner == "java/lang/Object" && name == "<init>" && descriptor == "()V"
}

fn first_line_of_func(ctx: &Context, lifted: &LiftedProgram, func: FuncOp) -> Option<u32> {
    let mut best: Option<u32> = None;
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(site) = lifted.op_locations.get(&op)
                && let Some(line) = site.line
            {
                best = Some(best.map_or(line, |cur| cur.min(line)));
            }
        }
    }
    best
}

fn handler_site_of_bb(
    ctx: &Context,
    lifted: &LiftedProgram,
    handler_bb: Ptr<BasicBlock>,
) -> Option<BytecodeSite> {
    for op in handler_bb.deref(ctx).iter(ctx) {
        if let Some(&site) = lifted.op_locations.get(&op) {
            return Some(site);
        }
    }
    None
}

fn build_local_method_model(
    ctx: &Context,
    lifted: &LiftedProgram,
    metadata: &ProgramMetadata,
    universe: &mut LocalExcUniverse,
    sym: &str,
    func: FuncOp,
) -> LocalMethodModel {
    let method = lifted.func_methods[sym].clone();
    let file = lifted.op_frames.source_files.get(&method.class).cloned();
    let first_line = first_line_of_func(ctx, lifted, func);
    let is_lambda_class = lifted.lambda_captures.contains_key(&method.class);

    let mut dispatches: Vec<LocalDispatchPlan> = Vec::new();
    let mut dispatch_map: FxHashMap<Ptr<BasicBlock>, usize> = FxHashMap::default();
    let mut val_to_cv: FxHashMap<Value, usize> = FxHashMap::default();
    let mut catch_vals_of: FxHashMap<Value, Vec<usize>> = FxHashMap::default();
    let mut num_catch_vals = 0usize;
    let mut has_nonstandard_dispatch = false;

    let mut get_or_trace_dispatch = |bb: Ptr<BasicBlock>| -> usize {
        if let Some(&idx) = dispatch_map.get(&bb) {
            return idx;
        }
        let plan = trace_local_dispatch(
            ctx,
            metadata,
            universe,
            bb,
            &mut val_to_cv,
            &mut catch_vals_of,
            &mut num_catch_vals,
            &mut has_nonstandard_dispatch,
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

    let mut implicit_sites: Vec<(LocalExcSet, LocalThrowTarget)> = Vec::new();
    let mut athrows: Vec<LocalAthrow> = Vec::new();
    let mut calls: Vec<LocalCall> = Vec::new();

    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            let target = local_throw_target_of(ctx, op, &dispatch_map);

            macro_rules! push_implicit {
                ($cls:expr) => {
                    implicit_sites.push((universe.singleton($cls), target.clone()));
                };
            }

            if let Some(o) = Operation::get_op::<JavaGetFieldOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    push_implicit!(CLS_NPE);
                }
            } else if let Some(o) = Operation::get_op::<JavaPutFieldOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    push_implicit!(CLS_NPE);
                }
            } else if let Some(o) = Operation::get_op::<JavaArrayLengthOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    push_implicit!(CLS_NPE);
                }
            } else if let Some(o) = Operation::get_op::<JavaArrayGetOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    push_implicit!(CLS_NPE);
                }
                if !o.is_inbounds(ctx) {
                    push_implicit!(CLS_AIOOBE);
                }
            } else if let Some(o) = Operation::get_op::<JavaArraySetOp>(op, ctx) {
                if !o.is_nonnull(ctx) {
                    push_implicit!(CLS_NPE);
                }
                if !o.is_inbounds(ctx) {
                    push_implicit!(CLS_AIOOBE);
                }
                if o.elem_kind(ctx) == ElemKind::Ref && !o.is_store_safe(ctx) {
                    push_implicit!(CLS_ASE);
                }
            } else if Operation::is_op::<JavaCheckCastOp>(op, ctx) {
                push_implicit!(CLS_CCE);
            } else if is_int_div_or_rem(ctx, op) {
                let rhs = op.deref(ctx).get_operand(1);
                if !is_nonzero_const_int(ctx, rhs) {
                    push_implicit!(CLS_AE);
                }
            } else if Operation::is_op::<JavaNewArrayOp>(op, ctx) {
                let len = op.deref(ctx).get_operand(0);
                if !is_nonneg_const_i32(ctx, len) {
                    push_implicit!(CLS_NASE);
                }
            } else if Operation::is_op::<JavaMultiNewArrayOp>(op, ctx) {
                let num_ops = op.deref(ctx).get_num_operands();
                let all_nonneg =
                    (0..num_ops).all(|i| is_nonneg_const_i32(ctx, op.deref(ctx).get_operand(i)));
                if !all_nonneg {
                    push_implicit!(CLS_NASE);
                }
            } else if Operation::is_op::<JavaNullCheckOp>(op, ctx)
                || Operation::is_op::<JavaMonitorEnterOp>(op, ctx)
                || Operation::is_op::<JavaMonitorExitOp>(op, ctx)
            {
                push_implicit!(CLS_NPE);
            } else if Operation::is_op::<JavaGetStaticOp>(op, ctx)
                || Operation::is_op::<JavaPutStaticOp>(op, ctx)
                || Operation::is_op::<JavaNewOp>(op, ctx)
                || Operation::is_op::<JavaInitClassOp>(op, ctx)
                || Operation::is_op::<JavaEnumLabelOp>(op, ctx)
            {
                // Class initialization triggers (JVMS §5.5, plus `java.enum_label` which runs its
                // enum's lazy initialization guard) can raise `Error` subclasses in another
                // program even if `class_init::elide_guards` elided the guard here.
                implicit_sites.push((universe.error_mask.clone(), target.clone()));
            } else if Operation::is_op::<JavaThrowOp>(op, ctx) {
                let exc_val = op.deref(ctx).get_operand(0);
                let resolved = resolve_local_athrow(
                    ctx,
                    metadata,
                    universe,
                    exc_val,
                    &catch_vals_of,
                    &flow_maps,
                );
                if resolved.may_be_null {
                    push_implicit!(CLS_NPE);
                }
                if !resolved.fixed_mask.is_empty() || !resolved.catch_inputs.is_empty() {
                    athrows.push(LocalAthrow {
                        fixed_mask: resolved.fixed_mask,
                        catch_inputs: resolved.catch_inputs,
                        target: target.clone(),
                    });
                }
            }

            let call_info = if let Some(o) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
                Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx), false))
            } else if let Some(o) = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx) {
                Some((
                    o.owner(ctx),
                    o.name(ctx),
                    o.descriptor(ctx),
                    o.checks_receiver_null(ctx),
                ))
            } else if let Some(o) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
                let cn = op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx);
                Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx), cn))
            } else if let Some(o) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
                let cn = op.deref(ctx).get_num_operands() > 0 && !o.is_nonnull(ctx);
                Some((o.owner(ctx), o.name(ctx), o.descriptor(ctx), cn))
            } else {
                None
            };

            if let Some((owner, name, descriptor, checks_null)) = call_info {
                if checks_null {
                    push_implicit!(CLS_NPE);
                }
                if is_trivially_nonthrowing_call(&owner, &name, &descriptor) {
                    continue;
                }
                let checked_mask =
                    match resolve_call_declared_checked(metadata, &owner, &name, &descriptor) {
                        Some(declared_list) => {
                            let mut m = universe.empty();
                            for exc in &declared_list {
                                if is_checked_exception(metadata, exc) == Some(false) {
                                    continue;
                                }
                                let sub = universe.subtypes_mask(metadata, exc);
                                let checked_sub = sub.intersect(&universe.checked_mask);
                                m.union_with(&checked_sub);
                            }
                            m
                        }
                        None => universe.checked_mask.clone(),
                    };
                // Locally, any non-trivial call can throw any unchecked `RuntimeException` or
                // `Error`, plus its declared checked exceptions. Because bit propagation inside
                // the intraprocedural solver is strictly bitwise independent, unchecked bits never
                // pollute checked bits.
                let mut total_mask = checked_mask.clone();
                total_mask.union_with(&universe.unchecked_mask);
                calls.push(LocalCall {
                    declared: MethodRef::named(&owner, &name, &descriptor),
                    checked_mask,
                    total_mask,
                    target,
                });
            }
        }
    }

    // Solve bounded intraprocedural fixed point for escaping exceptions and catch-value flows.
    let mut escaping = universe.empty();
    let mut cvs: Vec<LocalExcSet> = (0..num_catch_vals).map(|_| universe.empty()).collect();
    let has_rethrow = athrows.iter().any(|a| !a.catch_inputs.is_empty());
    let max_rounds = (num_catch_vals + 1) * universe.names.len().max(1) + 2;

    for round in 0..max_rounds {
        let mut changed = false;

        let route = |target: &LocalThrowTarget,
                     raised: &LocalExcSet,
                     out: &mut LocalExcSet,
                     cvs: &mut [LocalExcSet]|
         -> bool {
            if raised.is_empty() {
                return false;
            }
            match target {
                LocalThrowTarget::Escapes => out.union_with(raised),
                LocalThrowTarget::Dispatch(d_idx) => {
                    let plan = &dispatches[*d_idx];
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

        for (mask, target) in &implicit_sites {
            changed |= route(target, mask, &mut escaping, &mut cvs);
        }
        for athrow in &athrows {
            let mut raised = athrow.fixed_mask.clone();
            for (cv, clip) in &athrow.catch_inputs {
                let flow = cvs[*cv].intersect(clip);
                raised.union_with(&flow);
            }
            changed |= route(&athrow.target, &raised, &mut escaping, &mut cvs);
        }
        for call in &calls {
            changed |= route(&call.target, &call.total_mask, &mut escaping, &mut cvs);
        }

        if !changed || !has_rethrow {
            break;
        }
        assert!(
            round + 1 < max_rounds,
            "local exception fixed point exceeded bound {max_rounds}"
        );
    }

    let local_escaping_checked = escaping.intersect(&universe.checked_mask);

    // Attribute locally escaping checked exceptions back to declaring call sites.
    let escaping_cvs =
        compute_local_escaping_catch_vals(universe, &dispatches, &athrows, &cvs, num_catch_vals);
    let mut local_escaping_callees: BTreeMap<usize, BTreeSet<MethodRef>> = BTreeMap::new();
    for call in &calls {
        if call.checked_mask.is_empty() {
            continue;
        }
        let esc_mask = local_target_escape_mask(universe, &dispatches, &escaping_cvs, &call.target);
        let esc = call.checked_mask.intersect(&esc_mask);
        for exc_id in esc.iter_ids() {
            local_escaping_callees
                .entry(exc_id)
                .or_default()
                .insert(call.declared.clone());
        }
    }

    // Collect every distinct typed non-VM-error catch clause and whether any exception arrived.
    let mut locally_reached: FxHashSet<(Ptr<BasicBlock>, String)> = FxHashSet::default();
    let mut deliver = |target: &LocalThrowTarget, raised: &LocalExcSet| {
        if raised.is_empty() {
            return;
        }
        if let LocalThrowTarget::Dispatch(d_idx) = target {
            let plan = &dispatches[*d_idx];
            let mut rem = raised.clone();
            for clause in &plan.clauses {
                let matched = rem.intersect(&clause.mask);
                if !matched.is_empty() {
                    if let Some(ref cls) = clause.catch_class {
                        locally_reached.insert((clause.handler_bb, cls.clone()));
                    }
                    rem = rem.subtract(&clause.mask);
                }
            }
        }
    };
    for (mask, target) in &implicit_sites {
        deliver(target, mask);
    }
    for athrow in &athrows {
        let mut raised = athrow.fixed_mask.clone();
        for (cv, clip) in &athrow.catch_inputs {
            let flow = cvs[*cv].intersect(clip);
            raised.union_with(&flow);
        }
        deliver(&athrow.target, &raised);
    }
    for call in &calls {
        deliver(&call.target, &call.total_mask);
    }

    let declared_handlers = lifted.declared_catch_handlers(sym);
    let declared_site_by_idx: FxHashMap<(usize, &str), BytecodeSite> = declared_handlers
        .iter()
        .map(|d| {
            (
                (d.handler_idx, d.catch_class.as_str()),
                BytecodeSite {
                    bytecode_offset: d.handler_pc,
                    line: d.line,
                },
            )
        })
        .collect();

    let mut seen_handlers: FxHashSet<(Ptr<BasicBlock>, String)> = FxHashSet::default();
    let mut seen_handler_indices: FxHashSet<(usize, String)> = FxHashSet::default();
    let mut catch_handlers = Vec::new();
    for plan in &dispatches {
        for clause in &plan.clauses {
            let Some(ref catch_cls) = clause.catch_class else {
                continue;
            };
            if catches_excluded_vm_error(metadata, catch_cls) {
                continue;
            }
            if is_checked_exception(metadata, catch_cls).is_none() {
                continue;
            }
            let key = (clause.handler_bb, catch_cls.clone());
            if seen_handlers.insert(key.clone()) {
                let handler_idx = clause
                    .handler_bb
                    .given_name(ctx)
                    .and_then(|id| id.to_string().strip_prefix("pc_")?.parse::<usize>().ok());
                let site = handler_idx
                    .and_then(|idx| {
                        declared_site_by_idx
                            .get(&(idx, catch_cls.as_str()))
                            .copied()
                    })
                    .or_else(|| handler_site_of_bb(ctx, lifted, clause.handler_bb));
                if let Some(idx) = handler_idx {
                    seen_handler_indices.insert((idx, catch_cls.clone()));
                }
                let reached = locally_reached.contains(&key);
                catch_handlers.push(LocalCatchInfo {
                    handler_bb: Some(clause.handler_bb),
                    catch_class: catch_cls.clone(),
                    site,
                    locally_reached: reached,
                });
            }
        }
    }
    // Also check typed catch handlers declared in the method's JVM exception table whose `try`
    // region contained no throwing bytecode (so lifting created no dispatch block for them).
    for decl in &declared_handlers {
        if catches_excluded_vm_error(metadata, &decl.catch_class) {
            continue;
        }
        if is_checked_exception(metadata, &decl.catch_class).is_none() {
            continue;
        }
        if seen_handler_indices.insert((decl.handler_idx, decl.catch_class.clone())) {
            catch_handlers.push(LocalCatchInfo {
                handler_bb: None,
                catch_class: decl.catch_class.clone(),
                site: Some(BytecodeSite {
                    bytecode_offset: decl.handler_pc,
                    line: decl.line,
                }),
                locally_reached: false,
            });
        }
    }

    LocalMethodModel {
        method,
        file,
        first_line,
        is_lambda_class,
        has_nonstandard_dispatch,
        local_escaping_checked,
        local_escaping_callees,
        catch_handlers,
    }
}

fn compute_local_escaping_catch_vals(
    universe: &LocalExcUniverse,
    dispatches: &[LocalDispatchPlan],
    athrows: &[LocalAthrow],
    cvs: &[LocalExcSet],
    num_catch_vals: usize,
) -> Vec<LocalExcSet> {
    let mut escaping: Vec<LocalExcSet> = (0..num_catch_vals).map(|_| universe.empty()).collect();
    if num_catch_vals == 0 {
        return escaping;
    }
    let max_rounds = num_catch_vals * universe.names.len().max(1) + 2;
    for round in 0..max_rounds {
        let mut changed = false;
        for athrow in athrows {
            if athrow.catch_inputs.is_empty() {
                continue;
            }
            let athrow_esc =
                local_target_escape_mask(universe, dispatches, &escaping, &athrow.target);
            for (cv, clip) in &athrow.catch_inputs {
                let passed = athrow_esc.intersect(clip);
                let flow = passed.intersect(&cvs[*cv]);
                changed |= escaping[*cv].union_with(&flow);
            }
        }
        if !changed {
            return escaping;
        }
        assert!(
            round + 1 < max_rounds,
            "local escaping catch-value fixed point exceeded bound {max_rounds}"
        );
    }
    escaping
}

fn local_target_escape_mask(
    universe: &LocalExcUniverse,
    dispatches: &[LocalDispatchPlan],
    escaping_cvs: &[LocalExcSet],
    target: &LocalThrowTarget,
) -> LocalExcSet {
    match target {
        LocalThrowTarget::Escapes => universe.all_mask.clone(),
        LocalThrowTarget::Dispatch(d_idx) => {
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

fn local_throw_target_of(
    ctx: &Context,
    op: Ptr<Operation>,
    dispatch_map: &FxHashMap<Ptr<BasicBlock>, usize>,
) -> LocalThrowTarget {
    if let Some(next) = op.deref(ctx).get_next() {
        if Operation::is_op::<JavaCheckExceptionOp>(next, ctx) {
            let disp = next.deref(ctx).get_successor(1);
            return LocalThrowTarget::Dispatch(dispatch_map[&disp]);
        }
        if Operation::is_op::<JavaThrowOp>(op, ctx) && Operation::is_op::<JavaBrOp>(next, ctx) {
            let disp = next.deref(ctx).get_successor(0);
            return LocalThrowTarget::Dispatch(dispatch_map[&disp]);
        }
    }
    LocalThrowTarget::Escapes
}

#[allow(
    clippy::too_many_arguments,
    reason = "One dispatch chain, and the function's catch value tables it extends."
)]
fn trace_local_dispatch(
    ctx: &Context,
    metadata: &ProgramMetadata,
    universe: &mut LocalExcUniverse,
    dispatch_bb: Ptr<BasicBlock>,
    val_to_cv: &mut FxHashMap<Value, usize>,
    catch_vals_of: &mut FxHashMap<Value, Vec<usize>>,
    num_catch_vals: &mut usize,
    has_nonstandard: &mut bool,
) -> LocalDispatchPlan {
    let fallback = |has_nonstandard: &mut bool| -> LocalDispatchPlan {
        *has_nonstandard = true;
        LocalDispatchPlan {
            clauses: Vec::new(),
            escapes_unmatched: true,
        }
    };

    let Some(first) = dispatch_bb.deref(ctx).iter(ctx).next() else {
        return fallback(has_nonstandard);
    };
    if !Operation::is_op::<JavaCatchExceptionOp>(first, ctx) {
        return fallback(has_nonstandard);
    }
    let exc_val = first.deref(ctx).get_result(0);
    let mut clauses = Vec::new();
    let mut cur_bb = dispatch_bb;
    let mut visited = FxHashSet::default();

    loop {
        if !visited.insert(cur_bb) {
            return fallback(has_nonstandard);
        }
        let block_ops: Vec<Ptr<Operation>> = cur_bb.deref(ctx).iter(ctx).collect();
        let Some(&term) = block_ops.last() else {
            return fallback(has_nonstandard);
        };

        if Operation::is_op::<JavaUnwindReturnOp>(term, ctx) {
            return LocalDispatchPlan {
                clauses,
                escapes_unmatched: true,
            };
        }

        if Operation::is_op::<JavaBrOp>(term, ctx)
            && block_ops
                .iter()
                .any(|&o| Operation::is_op::<JavaClearExceptionOp>(o, ctx))
        {
            let cvs = bind_local_handler_catch_vals(
                ctx,
                term,
                exc_val,
                val_to_cv,
                catch_vals_of,
                num_catch_vals,
            );
            let handler_bb = term.deref(ctx).get_successor(0);
            clauses.push(LocalCatchClause {
                catch_class: None,
                handler_bb,
                mask: universe.all_mask.clone(),
                catch_val_ids: cvs,
            });
            return LocalDispatchPlan {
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
                return fallback(has_nonstandard);
            };
            if !has_clear || !Operation::is_op::<JavaBrOp>(br, ctx) {
                return fallback(has_nonstandard);
            }
            let cvs = bind_local_handler_catch_vals(
                ctx,
                br,
                exc_val,
                val_to_cv,
                catch_vals_of,
                num_catch_vals,
            );
            let handler_bb = br.deref(ctx).get_successor(0);
            let mask = universe.subtypes_mask(metadata, &catch_cls);
            clauses.push(LocalCatchClause {
                catch_class: Some(catch_cls),
                handler_bb,
                mask,
                catch_val_ids: cvs,
            });
            cur_bb = next_bb;
            continue;
        }

        return fallback(has_nonstandard);
    }
}

fn bind_local_handler_catch_vals(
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

struct ResolvedLocalAthrow {
    fixed_mask: LocalExcSet,
    catch_inputs: Vec<(usize, LocalExcSet)>,
    may_be_null: bool,
}

const LOCAL_ATHROW_STEP_LIMIT: usize = 64;

fn resolve_local_athrow(
    ctx: &Context,
    metadata: &ProgramMetadata,
    universe: &mut LocalExcUniverse,
    val: Value,
    catch_vals_of: &FxHashMap<Value, Vec<usize>>,
    flow: &ValueFlowMaps,
) -> ResolvedLocalAthrow {
    let mut fixed_mask = universe.empty();
    let mut catch_inputs_map: BTreeMap<usize, LocalExcSet> = BTreeMap::new();
    let mut may_be_null = false;

    let mut seen_mask: FxHashMap<Value, LocalExcSet> = FxHashMap::default();
    let mut work: Vec<(Value, LocalExcSet)> = vec![(val, universe.all_mask.clone())];
    let mut steps = 0usize;

    let fallback = |universe: &mut LocalExcUniverse,
                    cur: Value,
                    delta: &LocalExcSet,
                    fixed_mask: &mut LocalExcSet,
                    may_be_null: &mut bool| {
        let ty = ref_descriptor(ctx, cur).unwrap_or_else(|| CLS_THROWABLE.to_owned());
        let m = universe.subtypes_mask(metadata, &ty).intersect(delta);
        fixed_mask.union_with(&m);
        *may_be_null = true;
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
        if steps > LOCAL_ATHROW_STEP_LIMIT {
            fallback(universe, cur, &delta, &mut fixed_mask, &mut may_be_null);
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
                    let m = universe.singleton(&cls).intersect(&delta);
                    fixed_mask.union_with(&m);
                } else if Operation::is_op::<JavaConstNullOp>(def, ctx) {
                    may_be_null = true;
                } else if let Some(cc) = Operation::get_op::<JavaCheckCastOp>(def, ctx) {
                    let target = cc.target(ctx);
                    let t_mask = universe.subtypes_mask(metadata, &target);
                    let next_clip = delta.intersect(&t_mask);
                    if next_clip.is_empty() {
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
                    fallback(universe, cur, &delta, &mut fixed_mask, &mut may_be_null);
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
                    fallback(universe, cur, &delta, &mut fixed_mask, &mut may_be_null);
                }
            }
        }
    }

    ResolvedLocalAthrow {
        fixed_mask,
        catch_inputs: catch_inputs_map.into_iter().collect(),
        may_be_null,
    }
}

// ---------------------------------------------------------------------------------------------
// Contract & Exclusion Rules + Finding Emission

fn is_main_convention(class_name: &str, m: &MethodInfo, entry_class: &str) -> bool {
    let launched = class_name == entry_class;
    m.name == "main"
        && match m.descriptor.as_str() {
            "([Ljava/lang/String;)V" => m.is_static || launched,
            "()V" => launched,
            _ => false,
        }
}

/// Whether a superclass or superinterface declaration requires or permits `declared_exc` on `m`
/// (an ancestor method overridden/implemented by `m` declares `declared_exc` or a supertype).
/// Also returns `true` conservatively if any ancestor class/interface is missing from `metadata`.
fn supertype_contract_covers(
    metadata: &ProgramMetadata,
    cls: &ClassInfo,
    m: &MethodInfo,
    declared_exc: &str,
) -> bool {
    if !m.is_virtual() {
        return false;
    }
    // Check superclass chain.
    let mut cur_super = cls.super_name.as_deref();
    while let Some(sup_name) = cur_super {
        let Some(sup) = metadata.get(sup_name) else {
            return true;
        };
        if sup.name == "java/lang/Object" {
            for &exc in builtin_object_declared_exceptions(&m.name, &m.descriptor) {
                if is_subtype_or_builtin(metadata, declared_exc, exc) {
                    return true;
                }
            }
        }
        for ma in &sup.methods {
            if metadata.overrides(cls, m, sup, ma)
                && ma
                    .declared_exceptions
                    .iter()
                    .any(|d| is_subtype_or_builtin(metadata, declared_exc, d))
            {
                return true;
            }
        }
        cur_super = sup.super_name.as_deref();
    }
    // Check all transitive superinterfaces (direct and via superclasses).
    let mut visited_ifaces: FxHashSet<&str> = FxHashSet::default();
    let mut stack: Vec<&str> = Vec::new();
    let mut cur = Some(cls);
    while let Some(c) = cur {
        for iface in &c.interfaces {
            if visited_ifaces.insert(iface.as_str()) {
                stack.push(iface.as_str());
            }
        }
        cur = c.super_name.as_deref().and_then(|s| metadata.get(s));
    }
    while let Some(iface_name) = stack.pop() {
        let Some(iface) = metadata.get(iface_name) else {
            return true;
        };
        if iface.name != cls.name {
            for ma in &iface.methods {
                if metadata.overrides(cls, m, iface, ma)
                    && ma
                        .declared_exceptions
                        .iter()
                        .any(|d| is_subtype_or_builtin(metadata, declared_exc, d))
                {
                    return true;
                }
            }
        }
        for sup_iface in &iface.interfaces {
            if visited_ifaces.insert(sup_iface.as_str()) {
                stack.push(sup_iface.as_str());
            }
        }
    }
    false
}

/// Whether some overriding method in a proper subtype of `cls` can locally throw `declared_exc`
/// (or a subtype), or is unanalyzed/abstract/native and declares a compatible exception.
fn override_throws_locally(
    metadata: &ProgramMetadata,
    snapshot: &LocalSnapshot,
    cls: &ClassInfo,
    m: &MethodInfo,
    declared_exc: &str,
) -> bool {
    if !m.is_virtual() || cls.is_final || m.is_final {
        return false;
    }
    for sub in &metadata.classes {
        if sub.name == cls.name || !metadata.is_subtype(&sub.name, &cls.name) {
            continue;
        }
        for msub in &sub.methods {
            if !metadata.overrides(sub, msub, cls, m) {
                continue;
            }
            if !msub.is_abstract
                && !msub.is_native
                && snapshot.methods_by_sym.contains_key(&msub.symbol)
            {
                if snapshot.local_throws_checked_subtype(&msub.symbol, metadata, declared_exc) {
                    return true;
                }
            } else if msub.declared_exceptions.iter().any(|d| {
                is_subtype_or_builtin(metadata, d, declared_exc)
                    || is_subtype_or_builtin(metadata, declared_exc, d)
            }) {
                return true;
            }
        }
    }
    false
}

/// Whether some reachable overriding method in a proper subtype of `cls` throws a checked subtype
/// of `declared_exc` under whole-program [`ThrowsAnalysis`].
fn override_throws_whole_program(
    metadata: &ProgramMetadata,
    throws: &ThrowsAnalysis,
    cls: &ClassInfo,
    m: &MethodInfo,
    declared_exc: &str,
) -> bool {
    if !m.is_virtual() || cls.is_final || m.is_final {
        return false;
    }
    for sub in &metadata.classes {
        if sub.name == cls.name || !metadata.is_subtype(&sub.name, &cls.name) {
            continue;
        }
        for msub in &sub.methods {
            if !metadata.overrides(sub, msub, cls, m) {
                continue;
            }
            if let Some(tid) = throws.method_id_by_symbol(&msub.symbol)
                && throws.method_throws_checked_subtype(tid, metadata, declared_exc)
            {
                return true;
            }
        }
    }
    false
}

/// Computes exception findings for the requested `scope`.
///
/// `throws` must be `Some` when `scope == ExceptionCheckScope::WholeProgram` and `None` when
/// `scope == ExceptionCheckScope::Local`.
pub(crate) fn analyze_findings(
    snapshot: &LocalSnapshot,
    throws: Option<&ThrowsAnalysis>,
    metadata: &ProgramMetadata,
    entry_class: &str,
    scope: ExceptionCheckScope,
    is_library: impl Fn(&str) -> bool,
) -> ExceptionFindingsReport {
    assert_eq!(
        throws.is_some(),
        scope == ExceptionCheckScope::WholeProgram,
        "whole-program ThrowsAnalysis must match ExceptionCheckScope"
    );

    let mut findings: Vec<ExceptionFinding> = Vec::new();

    for sym in &snapshot.ordered_syms {
        let model = &snapshot.methods_by_sym[sym];
        if model.is_lambda_class || is_library(&model.method.class) {
            continue;
        }
        let Some(cls) = metadata.get(&model.method.class) else {
            continue;
        };
        if cls.is_synthetic {
            continue;
        }
        let Some(method_info) = cls.methods.iter().find(|m| m.symbol == *sym) else {
            continue;
        };
        if method_info.is_synthetic
            || method_info.is_bridge
            || method_info.is_abstract
            || method_info.is_native
        {
            continue;
        }

        // Priority 1: Declared checked exceptions that cannot be thrown.
        if !method_info.declared_exceptions.is_empty()
            && !is_main_convention(&cls.name, method_info, entry_class)
        {
            let mut seen_declared: FxHashSet<&str> = FxHashSet::default();
            for declared_exc in &method_info.declared_exceptions {
                if !seen_declared.insert(declared_exc.as_str()) {
                    continue;
                }
                if is_checked_exception(metadata, declared_exc) != Some(true) {
                    continue;
                }
                if supertype_contract_covers(metadata, cls, method_info, declared_exc) {
                    continue;
                }

                let locally_thrown =
                    snapshot.local_throws_checked_subtype(sym, metadata, declared_exc)
                        || override_throws_locally(
                            metadata,
                            snapshot,
                            cls,
                            method_info,
                            declared_exc,
                        );

                let method_loc = FindingLocation {
                    class: model.method.class.clone(),
                    method_name: model.method.name.clone(),
                    method_descriptor: model.method.descriptor.clone(),
                    bytecode_offset: None,
                    line: model.first_line,
                };

                if !locally_thrown {
                    findings.push(ExceptionFinding {
                        kind: ExceptionFindingKind::LocalUnthrownDeclaredException {
                            exception: declared_exc.clone(),
                        },
                        location: method_loc,
                        file: model.file.clone(),
                    });
                } else if let Some(wp) = throws {
                    let wp_thrown_here = wp.method_id_by_symbol(sym).is_some_and(|tid| {
                        wp.method_throws_checked_subtype(tid, metadata, declared_exc)
                    });
                    let wp_thrown_override =
                        override_throws_whole_program(metadata, wp, cls, method_info, declared_exc);
                    if !wp_thrown_here && !wp_thrown_override {
                        let declaring_callees =
                            snapshot.local_escaping_callees_for(sym, metadata, declared_exc);
                        findings.push(ExceptionFinding {
                            kind: ExceptionFindingKind::WholeProgramUnthrownDeclaredException {
                                exception: declared_exc.clone(),
                                declaring_callees,
                            },
                            location: method_loc,
                            file: model.file.clone(),
                        });
                    }
                }
            }
        }

        // Priority 2: Unreachable `catch` handlers.
        if !model.has_nonstandard_dispatch && !model.catch_handlers.is_empty() {
            let wp_info = throws.and_then(|wp| {
                let tid = wp.method_id_by_symbol(sym)?;
                if wp.method_has_nonstandard_dispatch(tid) {
                    None
                } else {
                    Some(wp.method_reachable_catch_clauses(tid))
                }
            });

            for handler in &model.catch_handlers {
                let loc = FindingLocation::from_method_site(&model.method, handler.site);
                if !handler.locally_reached {
                    findings.push(ExceptionFinding {
                        kind: ExceptionFindingKind::LocalUnreachableCatch {
                            caught: handler.catch_class.clone(),
                        },
                        location: loc,
                        file: model.file.clone(),
                    });
                } else if let Some(ref wp_reached) = wp_info
                    && let Some(bb) = handler.handler_bb
                    && !wp_reached.contains(&(bb, handler.catch_class.clone()))
                {
                    findings.push(ExceptionFinding {
                        kind: ExceptionFindingKind::WholeProgramUnreachableCatch {
                            caught: handler.catch_class.clone(),
                        },
                        location: loc,
                        file: model.file.clone(),
                    });
                }
            }
        }
    }

    findings.sort_by(|a, b| {
        a.location
            .class
            .cmp(&b.location.class)
            .then_with(|| a.location.method_name.cmp(&b.location.method_name))
            .then_with(|| {
                a.location
                    .method_descriptor
                    .cmp(&b.location.method_descriptor)
            })
            .then_with(|| a.location.bytecode_offset.cmp(&b.location.bytecode_offset))
            .then_with(|| a.location.line.cmp(&b.location.line))
            .then_with(|| a.kind.cmp(&b.kind))
    });

    ExceptionFindingsReport {
        scope,
        scope_note: scope_note(scope, entry_class),
        findings,
    }
}
