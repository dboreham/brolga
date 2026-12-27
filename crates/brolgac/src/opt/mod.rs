//! High-level `java` dialect optimization pipeline:
//! - SSA local promotion (`local_promote`)
//! - Fields that only ever get one class (`exact_fields`)
//! - Closed-world CHA devirtualization (`cha`)
//! - `java`-level inlining (`inline`)
//! - Intraprocedural Escape Analysis & Scalar Replacement (`escape`)
//! - JVM-invariant & dominator-based null-check elimination (`null_check`)
//! - Exact-type and subtype-check elimination (`type_check`)
//! - Loop and guarded array bounds-check elimination (`bounds_check`)
//! - Objects that nothing keeps, put in their function's frame (`frame_alloc`)
//! - Loop bounds tested once, before a copy of the loop (`loop_bounds`)

pub mod bounds_check;
pub mod cha;
pub mod check_exception;
mod class_switch;
mod constant_fields;
pub mod decisions;
pub mod domtree;
pub mod escape;
pub mod exact_fields;
pub mod field_facts;
pub mod frame_alloc;
mod if_select;
pub mod inline;
pub mod load_elim;
pub mod local_promote;
pub mod loop_bounds;
pub mod null_check;
mod often;
pub mod peel;
mod receiver_check;
mod referent_check;
pub mod singleton_fields;
mod sole_caller;
pub mod type_check;
mod view_check;

use brolga_frontend::{
    BytecodeSite, ChainId, Frame, MethodId, OpFrames, ProgramMetadata,
    java_dialect::{JavaLocalLoadOp, JavaLocalStoreOp, JavaUpcastOp},
};
use pliron::{
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface},
        ops::{FuncOp, ModuleOp},
        types::{FP64Type, IntegerType},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::{Operation, verify_operation},
    r#type::Typed,
    value::Value,
};
use rustc_hash::FxHashMap;

use self::check_exception::{Pass, verify_after, verify_views};
use crate::{
    CompilerError, class_init::ClassInitStats, codegen::TargetCpu, opt::decisions::DecisionLog,
    reach::Reachability,
};

/// Whether the binary checks what the optimizer and reachability proved: null, bounds and
/// array-store checks the optimizer removed, the target of each call it devirtualized (at each
/// `java.dispatch_check`), that a class whose initialization guard was erased is initialized or
/// being initialized (`java.init_class_check`), and that every allocated class is one
/// reachability counted as instantiated. Codegen reads it, and the compiler reads it before and
/// during optimization only to add fact checks, which no pass decides anything on, so the
/// optimizer decides the same either way.
///
/// The dispatch check compares a call's target with the vtable slot, and the vtables come from
/// the same selection code as the target, so it cannot catch a wrong selection of an override
/// (JVMS 5.4.5, 5.4.6). Only the differential tests against the JVM catch that.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ProofChecks {
    /// No check.
    Trust,
    /// The checks, each of which aborts naming what failed and where, so a wrong proof fails
    /// loudly even where a stray access would land on valid memory or a wrong call would
    /// return a plausible value.
    Trap,
}

impl ProofChecks {
    /// `Trap` in a compiler built with debug assertions, as the test suites build it, and
    /// `Trust` in a release build.
    pub fn for_build() -> Self {
        if cfg!(debug_assertions) {
            Self::Trap
        } else {
            Self::Trust
        }
    }
}

/// Whether an executable keeps its symbol table, which `gdb` and `perf` read function names
/// from. A program prints the same either way.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Symbols {
    Stripped,
    Kept,
}

/// Whether Cranelift's verifier checks each function codegen hands it. It changes compile time
/// and nothing a binary does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum VerifyCodegen {
    /// The function goes to the backend unchecked. Invalid CLIF may then stop the compiler in
    /// the backend or become wrong code with no report.
    Off,
    /// A function that breaks Cranelift's IR rules fails the compile.
    On,
}

impl VerifyCodegen {
    /// `On` in a compiler built with debug assertions, as the test suites build it, and `Off`
    /// in a release build.
    pub fn for_build() -> Self {
        if cfg!(debug_assertions) {
            Self::On
        } else {
            Self::Off
        }
    }
}

/// Configuration of one compile: which `java` dialect optimization passes execute, whether
/// the printed IR is kept in the artifacts, what codegen does at the checks they remove,
/// whether Cranelift verifies its input, which CPU features the generated code may use, and
/// whether the link keeps symbols.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct OptConfig {
    /// Keeps the printed `java` and `jrt` IR in `CompileArtifacts`. Printing costs about 5% of
    /// compile time, so only `--dump-ir` and tests that inspect the IR ask for it.
    pub keep_ir_text: bool,
    pub opt_java: bool,
    pub local_promote: bool,
    pub cha_devirt: bool,
    pub inline: bool,
    /// Peels the first iteration of the loops [`peel`] picks.
    pub peel_loops: bool,
    /// Replaces loads of fields that are constants of the object a static holds.
    pub constant_fields: bool,
    pub escape_sra: bool,
    pub null_check_elim: bool,
    pub type_check_elim: bool,
    pub load_elim: bool,
    pub bounds_check_elim: bool,
    /// Leaves out of the binary each function that nothing names once calls are inlined. A test
    /// that reads the lowered body of such a function turns it off.
    pub drop_uncalled: bool,
    pub verify_ir: VerifyIr,
    pub verify_codegen: VerifyCodegen,
    /// The most jobs a build runs at once; `None` is one per CPU, up to a fixed number. It
    /// changes no byte of what is built.
    pub jobs: Option<std::num::NonZeroUsize>,
    pub proof_checks: ProofChecks,
    pub target_cpu: TargetCpu,
    /// Read by the link only, so object files do not depend on it.
    pub symbols: Symbols,
    /// What `--why` and `--size-drivers` ask. With `None`, reachability records no edges and
    /// codegen no sizes.
    pub why: Option<crate::why::WhyRequest>,
}

/// When the `java` IR is verified.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum VerifyIr {
    /// Once, after the last pass.
    AtEnd,
    /// After lifting and after every pass, so an error names the pass that broke the IR. It
    /// adds about a third to compile time.
    EachPass,
}

impl VerifyIr {
    /// `EachPass` in a compiler built with debug assertions, which tests use, else `AtEnd`.
    pub fn for_build() -> Self {
        if cfg!(debug_assertions) {
            VerifyIr::EachPass
        } else {
            VerifyIr::AtEnd
        }
    }
}

impl OptConfig {
    pub fn all_enabled() -> Self {
        Self {
            keep_ir_text: false,
            opt_java: true,
            local_promote: true,
            cha_devirt: true,
            inline: true,
            peel_loops: true,
            constant_fields: true,
            escape_sra: true,
            null_check_elim: true,
            type_check_elim: true,
            load_elim: true,
            bounds_check_elim: true,
            drop_uncalled: true,
            verify_ir: VerifyIr::for_build(),
            verify_codegen: VerifyCodegen::for_build(),
            jobs: None,
            proof_checks: ProofChecks::for_build(),
            target_cpu: TargetCpu::Baseline,
            symbols: Symbols::Stripped,
            why: None,
        }
    }

    pub fn disabled() -> Self {
        Self {
            keep_ir_text: false,
            opt_java: false,
            local_promote: false,
            cha_devirt: false,
            inline: false,
            peel_loops: false,
            constant_fields: false,
            escape_sra: false,
            null_check_elim: false,
            type_check_elim: false,
            load_elim: true,
            bounds_check_elim: false,
            drop_uncalled: false,
            verify_ir: VerifyIr::for_build(),
            verify_codegen: VerifyCodegen::for_build(),
            jobs: None,
            proof_checks: ProofChecks::for_build(),
            target_cpu: TargetCpu::Baseline,
            symbols: Symbols::Stripped,
            why: None,
        }
    }
}

impl Default for OptConfig {
    fn default() -> Self {
        Self::all_enabled()
    }
}

/// Counters summarizing transformations applied by the `java` dialect optimizer.
#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct OptStats {
    pub locals_promoted: usize,
    pub calls_devirtualized: usize,
    pub calls_inlined: usize,
    pub loops_peeled: usize,
    /// Loads replaced by the constant a field holds (`constant_fields`).
    pub constant_loads: usize,
    pub allocs_scalar_replaced: usize,
    pub allocs_in_frame: usize,
    pub null_checks_eliminated: usize,
    pub type_checks_eliminated: usize,
    pub store_checks_elided: usize,
    pub bounds_checks_eliminated: usize,
    /// Runs of class tests turned into one switch on the class id (`class_switch`).
    pub class_switches: usize,
    /// Branches turned into `jrt.select` (`if_select`).
    pub selects: usize,
    /// Loops given a copy without bounds checks.
    pub loops_versioned: usize,
    pub loads_eliminated: usize,
    pub loads_hoisted: usize,
    /// Static fields proven to hold one object of a known class (`singleton_fields`).
    pub singleton_fields: usize,
    /// Fields proven to hold null or an object of one class (`exact_fields`).
    pub exact_fields: usize,
    pub class_init: ClassInitStats,
}

/// The bytecode method and position of each op, which findings report. Passes that create an
/// op in place of another, or copy one into another function, record the new op here.
pub struct OpProvenance<'a> {
    pub locations: &'a mut FxHashMap<Ptr<Operation>, BytecodeSite>,
    /// Ops that belong to a method other than their function's, such as inlined callee ops.
    pub methods: &'a mut FxHashMap<Ptr<Operation>, MethodId>,
    pub func_methods: &'a FxHashMap<String, MethodId>,
    pub frames: &'a mut OpFrames,
}

/// Where a call op stands, read before the inliner erases it.
pub struct CallProvenance {
    site: Option<BytecodeSite>,
    method: MethodId,
    callers: Option<ChainId>,
    /// The call's own frame chain, or `None` in a synthesized function, which has no frame.
    chain: Option<ChainId>,
}

impl OpProvenance<'_> {
    /// Records that `new` replaces `old` in the same function.
    pub fn replace(&mut self, old: Ptr<Operation>, new: Ptr<Operation>) {
        if let Some(site) = self.locations.get(&old).copied() {
            self.locations.insert(new, site);
        }
        if let Some(method) = self.methods.get(&old).cloned() {
            self.methods.insert(new, method);
        }
        if let Some(callers) = self.frames.callers.get(&old).copied() {
            self.frames.callers.insert(new, callers);
        }
        if let Some(poll) = self.frames.polls.get(&old).copied() {
            self.frames.polls.insert(new, poll);
        }
        if self.frames.borrowed.contains(&old) {
            self.frames.borrowed.insert(new);
        }
    }

    /// The provenance of `call`, an op of function `func`, for [`Self::copy_from`].
    pub fn call(&mut self, call: Ptr<Operation>, func: &str) -> CallProvenance {
        let site = self.locations.get(&call).copied();
        let own_method = self.methods.get(&call).cloned();
        let method = own_method
            .clone()
            .unwrap_or_else(|| self.func_methods[func].clone());
        let callers = self.frames.callers.get(&call).copied();
        let chain = if own_method.is_none() && self.frames.synthesized.contains(func) {
            None
        } else {
            let site = site.unwrap_or_else(|| {
                panic!("call op in `{func}` has no bytecode site, so its frame is unknown")
            });
            let method = self.frames.chains.method_index(&method);
            Some(self.frames.chains.intern(Frame {
                method,
                line: site.line,
                caller: callers,
                message: None,
            }))
        };
        CallProvenance {
            site,
            method,
            callers,
            chain,
        }
    }

    /// Records that `copy` is `src`, an op of function `src_func`, inlined at `call`.
    pub fn copy_from(
        &mut self,
        src: Ptr<Operation>,
        src_func: &str,
        copy: Ptr<Operation>,
        call: &CallProvenance,
    ) {
        if !self.methods.contains_key(&src) && self.frames.synthesized.contains(src_func) {
            // A synthesized function has no frame, so its ops stand where the call stood.
            if let Some(site) = call.site {
                self.locations.insert(copy, site);
            }
            self.methods.insert(copy, call.method.clone());
            if let Some(callers) = call.callers {
                self.frames.callers.insert(copy, callers);
            }
            self.frames.borrowed.insert(copy);
            return;
        }
        if self.frames.borrowed.contains(&src) {
            self.frames.borrowed.insert(copy);
        }
        if let Some(site) = self.locations.get(&src).copied() {
            self.locations.insert(copy, site);
        }
        let method = self
            .methods
            .get(&src)
            .unwrap_or_else(|| &self.func_methods[src_func])
            .clone();
        self.methods.insert(copy, method);
        let src_callers = self.frames.callers.get(&src).copied();
        if let Some(callers) = self.frames.chains.rebase(src_callers, call.chain) {
            self.frames.callers.insert(copy, callers);
        }
    }
}

/// Wrong facts a test plants in the optimizer, to show that a check or a fixture catches them.
#[derive(Debug, Clone, Copy, Default)]
pub struct Planted<'a> {
    /// Premises the field and parameter facts do not check, so they hold facts that can be
    /// wrong.
    pub ignored_premises: &'a [field_facts::FieldPremise],
    /// Load elimination treats a poll as an op that runs nothing, as if no task could switch
    /// there.
    pub poll_effect_free: bool,
    /// The placement of polls leaves every `java.program_entry` without its poll.
    pub unpolled_entries: bool,
    /// The placement of polls leaves the head of every adapter a program created without its
    /// poll.
    pub unpolled_adapters: bool,
    /// Fields `exact_fields` gives a class without proof, each as owner, name, descriptor and
    /// class.
    pub exact_fields: &'a [(&'a str, &'a str, &'a str, &'a str)],
    /// Functions in which guard erasure after inlining takes a guard in an earlier block for a
    /// dominating one.
    pub guards_erased_by_order: &'a [&'a str],
    /// Functions in which load elimination takes a loop to write nothing in the heap.
    pub loop_writes_ignored: &'a [&'a str],
    /// Functions in which the tests before a versioned loop allow one element past each array.
    pub loop_bounds_widened: &'a [&'a str],
    /// Functions whose field writes the constant field facts overlook.
    pub field_writes_unwatched: &'a [&'a str],
    /// Functions whose parameters frame allocation takes as never kept.
    pub params_assumed_borrowed: &'a [&'a str],
}

/// Runs the configured `java` dialect optimization pipeline in place on `module`, verifying the
/// IR after each pass. Passes record the decisions that went the slow way in `log`.
#[allow(
    clippy::too_many_arguments,
    reason = "The module, the analyses the passes read and the logs they write."
)]
pub fn optimize_java_module(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    reach: &Reachability,
    provenance: &mut OpProvenance<'_>,
    config: &OptConfig,
    log: &mut DecisionLog,
    planted: Planted<'_>,
) -> Result<OptStats, CompilerError> {
    let mut stats = OptStats::default();
    let mut call_targets = null_check::CallTargets::default();
    verify_pass(ctx, module, config, Pass::ClassInit)?;
    if !config.opt_java {
        // Placing polls is the one change this build makes, so the end verification follows it.
        // A build that places none still has its view accesses to verify.
        if crate::shutdown::place_polls(ctx, module, reach, provenance, planted) > 0 {
            verify_pass(ctx, module, config, Pass::Polls)?;
            if config.verify_ir == VerifyIr::AtEnd {
                verify_after(ctx, module, Pass::All)?;
            }
        } else if config.verify_ir == VerifyIr::AtEnd {
            verify_views(ctx, module, Pass::All)?;
        }
        stats.class_init = ClassInitStats::of(&reach.class_init, ctx, module);
        return Ok(stats);
    }
    let singletons = &reach.class_init.singletons;
    stats.singleton_fields = singletons.len();
    let mut field_facts =
        field_facts::FieldFacts::new(metadata, planted.ignored_premises, reach.java_threads);

    if config.local_promote {
        stats.locals_promoted += run_local_promote_all(ctx, module, metadata);
        verify_pass(ctx, module, config, Pass::LocalPromote)?;
    }

    // Frozen here, before the first pass that uses a fact.
    let mut exact_fields = exact_fields::ExactFields::of(ctx, module, metadata);
    for &(owner, name, descriptor, class) in planted.exact_fields {
        exact_fields.assume(owner, name, descriptor, class);
    }
    stats.exact_fields = exact_fields.len();
    // Read while each constructor is still a function of its own.
    let constant_fields = config.constant_fields.then(|| {
        constant_fields::ConstantFields::of(ctx, module, metadata, planted.field_writes_unwatched)
    });

    if config.cha_devirt {
        stats.calls_devirtualized += cha::run_cha_devirt(
            ctx,
            module,
            metadata,
            &reach.instantiated,
            singletons,
            &exact_fields,
            provenance,
            log,
        );
        verify_pass(ctx, module, config, Pass::Devirtualize)?;
    }

    if config.null_check_elim {
        stats.null_checks_eliminated += null_check::run_null_check_elim(
            ctx,
            module,
            metadata,
            &mut call_targets,
            singletons,
            &mut field_facts,
            provenance,
            log,
        );
        verify_pass(ctx, module, config, Pass::NullCheck)?;
        field_facts.log(log);
        if config.proof_checks == ProofChecks::Trap {
            field_facts.insert_constructor_checks(ctx, module, provenance);
            verify_pass(ctx, module, config, Pass::NullCheck)?;
        }
    }

    if config.inline {
        let marks_entries = crate::shutdown::polls_for_signals(reach);
        // Found once: inlining moves no call out of a loop.
        let often = often::Often::of(ctx, module, metadata, provenance);
        // The second round sees calls exposed by devirtualization after the first.
        // It can also inline checked calls even if the first round did no work.
        // The last takes the callees that ask, once their bodies have the shape the others
        // gave them.
        for round in [
            inline::Round::Direct,
            inline::Round::Checked,
            inline::Round::Requested,
        ] {
            let param_facts = (config.proof_checks == ProofChecks::Trap).then_some(&field_facts);
            let n = inline::inline_round(
                ctx,
                module,
                metadata,
                provenance,
                log,
                param_facts,
                round,
                marks_entries,
                &often,
            );
            stats.calls_inlined += n;
            if n == 0 {
                continue;
            }
            verify_pass(ctx, module, config, Pass::Inline)?;
            if config.local_promote {
                stats.locals_promoted += run_local_promote_all(ctx, module, metadata);
                verify_pass(ctx, module, config, Pass::LocalPromote)?;
            }
            if config.cha_devirt {
                stats.calls_devirtualized += cha::run_cha_devirt(
                    ctx,
                    module,
                    metadata,
                    &reach.instantiated,
                    singletons,
                    &exact_fields,
                    provenance,
                    log,
                );
                verify_pass(ctx, module, config, Pass::Devirtualize)?;
            }
            if config.null_check_elim {
                stats.null_checks_eliminated += null_check::run_null_check_elim(
                    ctx,
                    module,
                    metadata,
                    &mut call_targets,
                    singletons,
                    &mut field_facts,
                    provenance,
                    log,
                );
                verify_pass(ctx, module, config, Pass::NullCheck)?;
            }
        }
        // Last, so that each method is moved in the shape the rounds gave it.
        let changed = sole_caller::run(
            ctx,
            module,
            sole_caller::Sole {
                metadata,
                provenance: &mut *provenance,
                log: &mut *log,
                param_facts: (config.proof_checks == ProofChecks::Trap).then_some(&field_facts),
                marks_entries,
                often: &often,
            },
        );
        stats.calls_inlined += changed.calls;
        if changed.calls > 0 {
            verify_pass(ctx, module, config, Pass::Inline)?;
            if config.local_promote {
                for func in changed.callers {
                    stats.locals_promoted +=
                        local_promote::promote_locals_in_func(ctx, func, metadata);
                }
                verify_pass(ctx, module, config, Pass::LocalPromote)?;
            }
        }
    }

    // After inlining, which gives loops the bodies of their calls, and before every pass that
    // gains from an iteration that dominates the loop.
    if config.peel_loops {
        stats.loops_peeled = peel::run_peel(ctx, module, provenance, log);
        if stats.loops_peeled > 0 {
            verify_pass(ctx, module, config, Pass::Peel)?;
        }
    }

    // A copied body brings its guards along.
    if stats.calls_inlined > 0 || stats.loops_peeled > 0 {
        crate::class_init::elide_inlined_guards(
            ctx,
            module,
            metadata,
            &reach.class_init,
            config.proof_checks,
            provenance,
            planted.guards_erased_by_order,
        );
        verify_pass(ctx, module, config, Pass::InlinedGuards)?;
    }

    // After inlining, which puts a read of a static beside the loads from what it gives.
    if let Some(facts) = &constant_fields {
        let trap = config.proof_checks == ProofChecks::Trap;
        stats.constant_loads = facts.replace_loads(ctx, module, trap, provenance);
        if stats.constant_loads > 0 {
            verify_pass(ctx, module, config, Pass::ConstantFields)?;
        }
    }

    if config.escape_sra {
        let sra = escape::run_escape_sra(ctx, module, metadata, provenance, log);
        stats.allocs_scalar_replaced += sra.eliminated;
        verify_pass(ctx, module, config, Pass::ScalarReplace)?;
        if !sra.funcs.is_empty() && config.local_promote {
            for func in sra.funcs {
                stats.locals_promoted += local_promote::promote_locals_in_func(ctx, func, metadata);
            }
            verify_pass(ctx, module, config, Pass::LocalPromote)?;
        }
    }

    if config.type_check_elim {
        let elim =
            type_check::run_type_check_elim(ctx, module, metadata, &exact_fields, provenance, log);
        stats.type_checks_eliminated += elim.checks_eliminated;
        stats.store_checks_elided += elim.store_checks_elided;
        verify_pass(ctx, module, config, Pass::TypeCheck)?;
    }

    // From here on no pass reshapes loops or inlines, and every pass sees the polls.
    if crate::shutdown::place_polls(ctx, module, reach, provenance, planted) > 0 {
        verify_pass(ctx, module, config, Pass::Polls)?;
    }

    // Merged loads give later checks one value to reason about: null-check elimination sees
    // the same reference, and bounds-check elimination the same array and length.
    if config.load_elim {
        let loads = load_elim::run_load_elim(
            ctx,
            module,
            metadata,
            &reach.class_init,
            load_elim::LoadElimConfig {
                java_threads: reach.java_threads,
                checks_trap: config.proof_checks == ProofChecks::Trap,
                c_calls_run_java: reach.methods.contains(crate::upcalls::RUN_SYMBOL.as_str()),
                poll_effect_free: planted.poll_effect_free,
                loop_writes_ignored: planted.loop_writes_ignored,
            },
            provenance,
            log,
        );
        stats.loads_eliminated += loads.loads_eliminated;
        stats.loads_hoisted += loads.loads_hoisted;
        stats.type_checks_eliminated += loads.casts_eliminated;
        verify_pass(ctx, module, config, Pass::LoadElim)?;
    }

    if config.null_check_elim {
        stats.null_checks_eliminated += null_check::run_null_check_elim(
            ctx,
            module,
            metadata,
            &mut call_targets,
            singletons,
            &mut field_facts,
            provenance,
            log,
        );
        verify_pass(ctx, module, config, Pass::NullCheck)?;
    }

    if config.bounds_check_elim {
        stats.bounds_checks_eliminated += bounds_check::run_bounds_check_elim(ctx, module, log);
        verify_pass(ctx, module, config, Pass::BoundsCheck)?;
        // Last, so that it copies loops only for the checks every other proof left.
        stats.loops_versioned =
            loop_bounds::run_loop_bounds(ctx, module, planted.loop_bounds_widened, provenance, log);
        if stats.loops_versioned > 0 {
            verify_pass(ctx, module, config, Pass::LoopBounds)?;
        }
    }

    // Last, so that nothing moves what it relied on.
    if config.escape_sra {
        stats.allocs_in_frame = frame_alloc::run_frame_alloc(
            ctx,
            module,
            metadata,
            &reach.instantiated,
            log,
            planted.params_assumed_borrowed,
        );
    }

    match config.verify_ir {
        VerifyIr::EachPass => {
            exact_fields.verify(ctx, module)?;
            if stats.allocs_in_frame > 0 {
                frame_alloc::verify(ctx, module, metadata, &reach.instantiated)?;
            }
        }
        VerifyIr::AtEnd => verify_after(ctx, module, Pass::All)?,
    }
    stats.class_init = ClassInitStats::of(&reach.class_init, ctx, module);
    Ok(stats)
}

/// The passes over the lowered `jrt` program, `class_switch` and then `if_select`, one function
/// at a time, then at most one verification of each function. A function with a new class switch
/// is verified in every build, and one that only `if_select` changed when `verify` asks for
/// verification after each pass. Returns how many class switches and how many selects they made.
pub(crate) fn run_jrt_passes(
    ctx: &mut Context,
    module: ModuleOp,
    verify: VerifyIr,
) -> Result<(usize, usize), CompilerError> {
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let (mut switches, mut selects) = (0, 0);
    for func in funcs {
        let switched = class_switch::switch_func(ctx, func);
        let (selected, changed) = if_select::select_in(ctx, func);
        if switched > 0 || (changed && verify == VerifyIr::EachPass) {
            verify_operation(func.get_operation(), ctx).map_err(|e| {
                CompilerError::Verification(format!("after class switches and selects: {e}"))
            })?;
        }
        switches += switched;
        selects += selected;
    }
    Ok((switches, selects))
}

/// Whether any op in `func` satisfies `pred`. Passes use it to skip a function that holds nothing
/// they act on, before building the analyses they would run over it.
pub(crate) fn func_has_op(
    ctx: &Context,
    func: FuncOp,
    pred: impl Fn(Ptr<Operation>) -> bool,
) -> bool {
    func.get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .any(|bb| bb.deref(ctx).iter(ctx).any(&pred))
}

/// One past the last JVM local slot `func`'s local loads and stores use. A `long` or `double`
/// fills its slot and the next (JVMS §2.6.1). No op names that upper slot, so it is counted
/// here, and a slot at or past the end is free for both halves.
pub(crate) fn locals_end(ctx: &Context, func: FuncOp) -> usize {
    let mut end = 0;
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op in bb.deref(ctx).iter(ctx) {
            let (slot, value) = if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op, ctx) {
                (load.slot(ctx), op.deref(ctx).get_result(0))
            } else if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                (store.slot(ctx), op.deref(ctx).get_operand(0))
            } else {
                continue;
            };
            let slot = usize::from(slot);
            // The width matters only where the upper half could lie past the end.
            if slot + 2 <= end {
                continue;
            }
            let ty = value.get_type(ctx);
            let ty = ty.deref(ctx);
            let wide = ty.is::<FP64Type>()
                || ty
                    .downcast_ref::<IntegerType>()
                    .is_some_and(|int| int.width() == 64);
            end = end.max(slot + if wide { 2 } else { 1 });
        }
    }
    end
}

/// Verifies `module` after `pass` when `config` asks for verification after each pass.
fn verify_pass(
    ctx: &Context,
    module: ModuleOp,
    config: &OptConfig,
    pass: Pass,
) -> Result<(), CompilerError> {
    match config.verify_ir {
        VerifyIr::EachPass => verify_after(ctx, module, pass),
        VerifyIr::AtEnd => Ok(()),
    }
}

fn run_local_promote_all(ctx: &mut Context, module: ModuleOp, metadata: &ProgramMetadata) -> usize {
    let top_ops: Vec<Ptr<Operation>> = module.get_body(ctx, 0).deref(ctx).iter(ctx).collect();
    let mut total = 0;
    for op_ptr in top_ops {
        if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
            total += local_promote::promote_locals_in_func(ctx, func, metadata);
        }
    }
    total
}

/// Strips chains of `java.upcast` to expose the underlying defining SSA value.
pub fn unwrap_upcast(ctx: &Context, mut val: Value) -> Value {
    while let Some(def_op) = val.defining_op() {
        if Operation::is_op::<JavaUpcastOp>(def_op, ctx) {
            val = def_op.deref(ctx).get_operand(0);
        } else {
            break;
        }
    }
    val
}

#[cfg(test)]
mod tests {
    use crate::execution::JavaThreads;
    use brolga_frontend::{
        ClassInfo, ClassOrigin, DeclaredNames, FieldInfo, MethodInfo, ProgramMetadata, Visibility,
        descriptor::JvmType,
        java_dialect::{
            ElemKind, JavaArrayGetOp, JavaArrayLengthOp, JavaBinOp, JavaBinOpKind, JavaBrOp,
            JavaCheckCastOp, JavaCheckExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstIntOp,
            JavaConstNullOp, JavaGetFieldOp, JavaICmpOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
            JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp,
            JavaLocalStoreOp, JavaNewOp, JavaPutFieldOp, JavaRefType, JavaReturnOp,
        },
        mangle_method_symbol,
    };
    use pliron::{
        basic_block::BasicBlock,
        builtin::{
            op_interfaces::{OneRegionInterface, OneResultInterface},
            ops::{FuncOp, ModuleOp},
            types::{FunctionType, IntegerType, Signedness},
        },
        context::Context,
        linked_list::ContainsLinkedList,
        op::{Op, verify_op},
        operation::Operation,
        r#type::TypeHandle,
    };

    use rustc_hash::FxHashSet;

    use super::*;

    fn test_metadata_with_holder() -> ProgramMetadata {
        let mut meta =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("TestMain"))
                .unwrap();
        let holder_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Holder".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Holder"),
            modifiers: 0,
            instance_fields: vec![FieldInfo {
                name: "x".to_owned(),
                descriptor: "I".to_owned(),
                jvm_type: JvmType::Int,
                visibility: Visibility::Public,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            }],
            static_fields: Vec::new(),
            methods: Vec::new(),
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Holder".to_owned(), holder_idx);
        meta
    }

    #[test]
    fn null_check_elim_keeps_this_nonnull_and_checks_unproven_params() {
        let ctx = &mut Context::new();
        let mut meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "test_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();

        // Instance method taking `(this: Holder, other: Holder) -> int`.
        let callee_sym = mangle_method_symbol("Holder", "sum", "(LHolder;)I");
        meta.nullness.instance_methods.insert(callee_sym.clone());

        let callee_fty = FunctionType::get(ctx, vec![holder_ty, holder_ty], vec![i32_ty]);
        let callee = FuncOp::new(ctx, callee_sym.as_str().try_into().unwrap(), callee_fty);
        let entry = callee.get_entry_block(ctx);
        let this_val = entry.deref(ctx).get_argument(0);
        let other_val = entry.deref(ctx).get_argument(1);
        let gf_this = JavaGetFieldOp::new(ctx, this_val, "Holder", "x", "I", i32_ty);
        let gf_other_first = JavaGetFieldOp::new(ctx, other_val, "Holder", "x", "I", i32_ty);
        let gf_other_second = JavaGetFieldOp::new(ctx, other_val, "Holder", "x", "I", i32_ty);
        let sum1 = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            gf_this.get_result(ctx),
            gf_other_first.get_result(ctx),
            i32_ty,
        );
        let sum2 = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            sum1.get_result(ctx),
            gf_other_second.get_result(ctx),
            i32_ty,
        );
        let ret = JavaReturnOp::new(ctx, Some(sum2.get_result(ctx)));
        gf_this.get_operation().insert_at_back(entry, ctx);
        gf_other_first.get_operation().insert_at_back(entry, ctx);
        gf_other_second.get_operation().insert_at_back(entry, ctx);
        sum1.get_operation().insert_at_back(entry, ctx);
        sum2.get_operation().insert_at_back(entry, ctx);
        ret.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, callee.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        run_null_check(ctx, module, &meta);

        assert!(
            gf_this.is_nonnull(ctx),
            "JVM `this` receiver must drop its null check"
        );
        assert!(
            !gf_other_first.is_nonnull(ctx),
            "first dereference of an unproven reference parameter must keep its null check"
        );
        assert!(
            gf_other_second.is_nonnull(ctx),
            "second dereference dominated by the first must drop its redundant null check"
        );
    }

    #[test]
    fn null_check_elim_does_not_trust_loop_backedge_block_args() {
        let ctx = &mut Context::new();
        let meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "loop_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();

        let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let func = FuncOp::new(ctx, "loop_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let header = BasicBlock::new(ctx, Some("header".try_into().unwrap()), vec![holder_ty]);
        let exit = BasicBlock::new(ctx, Some("exit".try_into().unwrap()), vec![]);
        let body_reg = func.get_region(ctx);
        header.insert_at_back(body_reg, ctx);
        exit.insert_at_back(body_reg, ctx);

        // Entry passes non-null `new Holder`, but loop back-edge passes `null`.
        let init_obj = JavaNewOp::new(ctx, "Holder");
        let br_init = JavaBrOp::new(ctx, header, vec![init_obj.get_result(ctx)]);
        init_obj.get_operation().insert_at_back(entry, ctx);
        br_init.get_operation().insert_at_back(entry, ctx);

        let phi = header.deref(ctx).get_argument(0);
        let gf = JavaGetFieldOp::new(ctx, phi, "Holder", "x", "I", i32_ty);
        let null_val = JavaConstNullOp::new(ctx);
        let null_holder = JavaUpcastOp::new(ctx, null_val.get_result(ctx), holder_ty);
        let cond = JavaICmpOp::new(ctx, JavaCmpPred::Ne, gf.get_result(ctx), gf.get_result(ctx));
        let cbr = JavaCondBrOp::new(
            ctx,
            cond.get_result(ctx),
            header,
            vec![null_holder.get_result(ctx)],
            exit,
            vec![],
        );
        gf.get_operation().insert_at_back(header, ctx);
        null_val.get_operation().insert_at_back(header, ctx);
        null_holder.get_operation().insert_at_back(header, ctx);
        cond.get_operation().insert_at_back(header, ctx);
        cbr.get_operation().insert_at_back(header, ctx);

        let zero = JavaConstIntOp::new(ctx, 0);
        let ret = JavaReturnOp::new(ctx, Some(zero.get_result(ctx)));
        zero.get_operation().insert_at_back(exit, ctx);
        ret.get_operation().insert_at_back(exit, ctx);

        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();
        run_null_check(ctx, module, &meta);

        assert!(
            !gf.is_nonnull(ctx),
            "loop header phi with a nullable back-edge must not be marked nonnull"
        );
    }

    fn push_class(
        meta: &mut ProgramMetadata,
        name: &str,
        super_name: &str,
        methods: Vec<MethodInfo>,
    ) {
        let idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: name.to_owned(),
            super_name: Some(super_name.to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods,
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert(name.to_owned(), idx);
    }

    fn make_method(owner: &str) -> MethodInfo {
        MethodInfo {
            name: "make".to_owned(),
            descriptor: "()LHolder;".to_owned(),
            symbol: mangle_method_symbol(owner, "make", "()LHolder;"),
            visibility: Visibility::Public,
            is_static: false,
            is_abstract: false,
            is_final: false,
            is_native: false,
            is_synthetic: false,
            is_bridge: false,
            is_synchronized: false,
            is_runtime: false,
            declared_exceptions: Vec::new(),
        }
    }

    /// Runs the pass on `h = new Base; r = h.make(); r.x` and returns whether `r.x` dropped its
    /// null check. `Base.make` is on the native list of non-null returns.
    fn nonnull_return_used_on_virtual_call(with_overrider: bool) -> bool {
        let ctx = &mut Context::new();
        let mut meta = test_metadata_with_holder();
        push_class(
            &mut meta,
            "Base",
            "java/lang/Object",
            vec![make_method("Base")],
        );
        if with_overrider {
            push_class(&mut meta, "Sub", "Base", vec![make_method("Sub")]);
        }
        meta.nullness
            .native_nonnull_returns
            .insert(mangle_method_symbol("Base", "make", "()LHolder;"));

        let module = ModuleOp::new(ctx, "virt_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let func = FuncOp::new(ctx, "virt_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let base = JavaNewOp::new(ctx, "Base");
        let call = JavaInvokeVirtualOp::new(
            ctx,
            "Base",
            "make",
            "()LHolder;",
            vec![base.get_result(ctx)],
            Some(holder_ty),
        );
        let made = call.get_operation().deref(ctx).get_result(0);
        let gf = JavaGetFieldOp::new(ctx, made, "Holder", "x", "I", i32_ty);
        let ret = JavaReturnOp::new(ctx, Some(gf.get_result(ctx)));
        base.get_operation().insert_at_back(entry, ctx);
        call.get_operation().insert_at_back(entry, ctx);
        gf.get_operation().insert_at_back(entry, ctx);
        ret.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, func.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        run_null_check(ctx, module, &meta);
        gf.is_nonnull(ctx)
    }

    #[test]
    fn null_check_elim_ignores_nonnull_return_entry_with_an_overrider() {
        assert!(
            nonnull_return_used_on_virtual_call(false),
            "an entry no subtype overrides holds on a virtual call"
        );
        assert!(
            !nonnull_return_used_on_virtual_call(true),
            "an entry a subtype overrides must not be trusted on a virtual call"
        );
    }

    #[test]
    fn null_check_elim_keeps_a_throwing_calls_result_fact_out_of_its_handler() {
        let ctx = &mut Context::new();
        let mut meta = test_metadata_with_holder();
        meta.nullness
            .native_nonnull_returns
            .insert(mangle_method_symbol("Holder", "make", "()LHolder;"));
        let module = ModuleOp::new(ctx, "exc_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let func = FuncOp::new(ctx, "exc_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let normal = BasicBlock::new(ctx, Some("normal".try_into().unwrap()), vec![]);
        let handler = BasicBlock::new(ctx, Some("handler".try_into().unwrap()), vec![]);
        let reg = func.get_region(ctx);
        normal.insert_at_back(reg, ctx);
        handler.insert_at_back(reg, ctx);

        let call =
            JavaInvokeStaticOp::new(ctx, "Holder", "make", "()LHolder;", vec![], Some(holder_ty));
        let check = JavaCheckExceptionOp::new(ctx, normal, handler);
        call.get_operation().insert_at_back(entry, ctx);
        check.get_operation().insert_at_back(entry, ctx);

        let made = call.get_operation().deref(ctx).get_result(0);
        let mut read = |bb| {
            let gf = JavaGetFieldOp::new(ctx, made, "Holder", "x", "I", i32_ty);
            let ret = JavaReturnOp::new(ctx, Some(gf.get_result(ctx)));
            gf.get_operation().insert_at_back(bb, ctx);
            ret.get_operation().insert_at_back(bb, ctx);
            gf
        };
        let gf_normal = read(normal);
        let gf_handler = read(handler);
        module.append_operation(ctx, func.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        run_null_check(ctx, module, &meta);
        assert!(
            gf_normal.is_nonnull(ctx),
            "the result fact holds once the call returned normally"
        );
        assert!(
            !gf_handler.is_nonnull(ctx),
            "the result fact must not reach the handler of the call that threw"
        );
    }

    #[test]
    fn bounds_check_elim_marks_counted_loop_access_inbounds() {
        let ctx = &mut Context::new();
        let module = ModuleOp::new(ctx, "bce_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let arr_ty: TypeHandle = JavaRefType::get(ctx, "[I".to_owned()).into();

        let fty = FunctionType::get(ctx, vec![arr_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, "sum_arr".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let header = BasicBlock::new(ctx, Some("header".try_into().unwrap()), vec![]);
        let body = BasicBlock::new(ctx, Some("body".try_into().unwrap()), vec![]);
        let exit = BasicBlock::new(ctx, Some("exit".try_into().unwrap()), vec![]);
        let reg = func.get_region(ctx);
        header.insert_at_back(reg, ctx);
        body.insert_at_back(reg, ctx);
        exit.insert_at_back(reg, ctx);

        // Slot 0 = arr, Slot 1 = loop counter `i`, Slot 2 = accumulator `acc`.
        let arr = entry.deref(ctx).get_argument(0);
        let store_arr = JavaLocalStoreOp::new(ctx, 0, arr);
        let c0 = JavaConstIntOp::new(ctx, 0);
        let init_i = JavaLocalStoreOp::new(ctx, 1, c0.get_result(ctx));
        let init_acc = JavaLocalStoreOp::new(ctx, 2, c0.get_result(ctx));
        let br_hdr = JavaBrOp::new(ctx, header, vec![]);
        store_arr.get_operation().insert_at_back(entry, ctx);
        c0.get_operation().insert_at_back(entry, ctx);
        init_i.get_operation().insert_at_back(entry, ctx);
        init_acc.get_operation().insert_at_back(entry, ctx);
        br_hdr.get_operation().insert_at_back(entry, ctx);

        let hdr_i = JavaLocalLoadOp::new(ctx, 1, i32_ty);
        let hdr_arr = JavaLocalLoadOp::new(ctx, 0, arr_ty);
        let arr_len = JavaArrayLengthOp::new(ctx, hdr_arr.get_result(ctx));
        let cmp = JavaICmpOp::new(
            ctx,
            JavaCmpPred::Lt,
            hdr_i.get_result(ctx),
            arr_len.get_result(ctx),
        );
        let cbr = JavaCondBrOp::new(ctx, cmp.get_result(ctx), body, vec![], exit, vec![]);
        hdr_i.get_operation().insert_at_back(header, ctx);
        hdr_arr.get_operation().insert_at_back(header, ctx);
        arr_len.get_operation().insert_at_back(header, ctx);
        cmp.get_operation().insert_at_back(header, ctx);
        cbr.get_operation().insert_at_back(header, ctx);

        // As after load elimination: the body uses the header's loads of `arr` and `i`, which no
        // store separates from it.
        let body_arr = hdr_arr;
        let body_i = hdr_i;
        let body_acc = JavaLocalLoadOp::new(ctx, 2, i32_ty);
        let get_in = JavaArrayGetOp::new(
            ctx,
            ElemKind::Int,
            body_arr.get_result(ctx),
            body_i.get_result(ctx),
            i32_ty,
        );
        let c1 = JavaConstIntOp::new(ctx, 1);
        let next_idx = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            body_i.get_result(ctx),
            c1.get_result(ctx),
            i32_ty,
        );
        let get_oob = JavaArrayGetOp::new(
            ctx,
            ElemKind::Int,
            body_arr.get_result(ctx),
            next_idx.get_result(ctx),
            i32_ty,
        );
        let next_acc = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            body_acc.get_result(ctx),
            get_in.get_result(ctx),
            i32_ty,
        );
        let store_i = JavaLocalStoreOp::new(ctx, 1, next_idx.get_result(ctx));
        let store_acc = JavaLocalStoreOp::new(ctx, 2, next_acc.get_result(ctx));
        let back = JavaBrOp::new(ctx, header, vec![]);
        body_acc.get_operation().insert_at_back(body, ctx);
        get_in.get_operation().insert_at_back(body, ctx);
        c1.get_operation().insert_at_back(body, ctx);
        next_idx.get_operation().insert_at_back(body, ctx);
        get_oob.get_operation().insert_at_back(body, ctx);
        next_acc.get_operation().insert_at_back(body, ctx);
        store_i.get_operation().insert_at_back(body, ctx);
        store_acc.get_operation().insert_at_back(body, ctx);
        back.get_operation().insert_at_back(body, ctx);

        let final_acc = JavaLocalLoadOp::new(ctx, 2, i32_ty);
        let ret = JavaReturnOp::new(ctx, Some(final_acc.get_result(ctx)));
        final_acc.get_operation().insert_at_back(exit, ctx);
        ret.get_operation().insert_at_back(exit, ctx);

        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();
        let eliminated = bounds_check::run_bounds_check_elim(ctx, module, &mut DecisionLog::off());

        assert_eq!(eliminated, 1);
        assert!(get_in.is_inbounds(ctx));
        assert!(!get_oob.is_inbounds(ctx));
    }

    #[test]
    fn type_check_elim_folds_exact_allocation_instanceof_and_checkcast() {
        let ctx = &mut Context::new();
        let meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "tce_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();

        let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let func = FuncOp::new(ctx, "exact_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);

        let alloc = JavaNewOp::new(ctx, "Holder");
        let inst = JavaInstanceOfOp::new(ctx, alloc.get_result(ctx), "Holder");
        let cast = JavaCheckCastOp::new(ctx, alloc.get_result(ctx), "Holder");
        let gf = JavaGetFieldOp::new(ctx, cast.get_result(ctx), "Holder", "x", "I", i32_ty);
        let sum = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            inst.get_result(ctx),
            gf.get_result(ctx),
            i32_ty,
        );
        let ret = JavaReturnOp::new(ctx, Some(sum.get_result(ctx)));
        alloc.get_operation().insert_at_back(entry, ctx);
        inst.get_operation().insert_at_back(entry, ctx);
        cast.get_operation().insert_at_back(entry, ctx);
        gf.get_operation().insert_at_back(entry, ctx);
        sum.get_operation().insert_at_back(entry, ctx);
        ret.get_operation().insert_at_back(entry, ctx);

        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();
        let mut locations = FxHashMap::default();
        let mut methods = FxHashMap::default();
        let func_methods = FxHashMap::default();
        let mut frames = brolga_frontend::OpFrames::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut frames,
        };
        let exact_fields = exact_fields::ExactFields::of(ctx, module, &meta);
        let eliminated = type_check::run_type_check_elim(
            ctx,
            module,
            &meta,
            &exact_fields,
            &mut provenance,
            &mut DecisionLog::off(),
        )
        .checks_eliminated;

        assert_eq!(eliminated, 2);
        let has_type_ops = entry.deref(ctx).iter(ctx).any(|op| {
            Operation::is_op::<JavaInstanceOfOp>(op, ctx)
                || Operation::is_op::<JavaCheckCastOp>(op, ctx)
        });
        assert!(!has_type_ops, "exact allocation type checks must be folded");
    }

    #[test]
    fn local_promote_eliminates_single_def_and_dead_stores_while_keeping_loop_slot() {
        let ctx = &mut Context::new();
        let module = ModuleOp::new(ctx, "promote_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();

        let fty = FunctionType::get(ctx, vec![i32_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, "promote_fn".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let loop_bb = BasicBlock::new(ctx, Some("loop".try_into().unwrap()), vec![]);
        let exit_bb = BasicBlock::new(ctx, Some("exit".try_into().unwrap()), vec![]);
        let reg = func.get_region(ctx);
        loop_bb.insert_at_back(reg, ctx);
        exit_bb.insert_at_back(reg, ctx);

        // Slot 0 has a single dominating store in entry; slot 1 is reassigned inside the loop.
        let arg = entry.deref(ctx).get_argument(0);
        let store_s0 = JavaLocalStoreOp::new(ctx, 0, arg);
        let c0 = JavaConstIntOp::new(ctx, 0);
        let store_s1_init = JavaLocalStoreOp::new(ctx, 1, c0.get_result(ctx));
        let br_loop = JavaBrOp::new(ctx, loop_bb, vec![]);
        store_s0.get_operation().insert_at_back(entry, ctx);
        c0.get_operation().insert_at_back(entry, ctx);
        store_s1_init.get_operation().insert_at_back(entry, ctx);
        br_loop.get_operation().insert_at_back(entry, ctx);

        let load_s0 = JavaLocalLoadOp::new(ctx, 0, i32_ty);
        let load_s1 = JavaLocalLoadOp::new(ctx, 1, i32_ty);
        let next = JavaBinOp::new(
            ctx,
            JavaBinOpKind::Add,
            load_s1.get_result(ctx),
            load_s0.get_result(ctx),
            i32_ty,
        );
        let store_s1_back = JavaLocalStoreOp::new(ctx, 1, next.get_result(ctx));
        let cmp = JavaICmpOp::new(
            ctx,
            JavaCmpPred::Lt,
            next.get_result(ctx),
            load_s0.get_result(ctx),
        );
        let cbr = JavaCondBrOp::new(ctx, cmp.get_result(ctx), loop_bb, vec![], exit_bb, vec![]);
        load_s0.get_operation().insert_at_back(loop_bb, ctx);
        load_s1.get_operation().insert_at_back(loop_bb, ctx);
        next.get_operation().insert_at_back(loop_bb, ctx);
        store_s1_back.get_operation().insert_at_back(loop_bb, ctx);
        cmp.get_operation().insert_at_back(loop_bb, ctx);
        cbr.get_operation().insert_at_back(loop_bb, ctx);

        let final_s1 = JavaLocalLoadOp::new(ctx, 1, i32_ty);
        let ret = JavaReturnOp::new(ctx, Some(final_s1.get_result(ctx)));
        final_s1.get_operation().insert_at_back(exit_bb, ctx);
        ret.get_operation().insert_at_back(exit_bb, ctx);

        module.append_operation(ctx, func.get_operation(), 0);
        verify_op(&module, ctx).unwrap();

        let meta =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], None).unwrap();
        let eliminated = local_promote::promote_locals_in_func(ctx, func, &meta);
        verify_op(&module, ctx).unwrap();
        assert_eq!(eliminated, 2, "slot 0 load and dead store must be removed");

        let mut remaining_slots = Vec::new();
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some(l) = Operation::get_op::<JavaLocalLoadOp>(op, ctx) {
                    remaining_slots.push(l.slot(ctx));
                } else if let Some(s) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                    remaining_slots.push(s.slot(ctx));
                }
            }
        }
        assert!(
            !remaining_slots.contains(&0),
            "single-definition slot 0 must be fully promoted"
        );
        assert!(
            remaining_slots.contains(&1),
            "loop-carried multi-store slot 1 must remain"
        );
    }

    /// A caller of `Base.onlyBase` and of `Base.overridden`, which the final class `Sub`
    /// overrides. Returns the module, its metadata and the caller's entry block.
    fn cha_case(ctx: &mut Context) -> (ModuleOp, ProgramMetadata, Ptr<BasicBlock>) {
        let mut meta =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("TestMain"))
                .unwrap();

        let mono_sym = mangle_method_symbol("Base", "onlyBase", "()I");
        let poly_base_sym = mangle_method_symbol("Base", "overridden", "()I");
        let poly_sub_sym = mangle_method_symbol("Sub", "overridden", "()I");

        let base_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Base".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Base"),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: vec![
                MethodInfo {
                    name: "onlyBase".to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: mono_sym.clone(),
                    visibility: Visibility::Public,
                    is_static: false,
                    is_abstract: false,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                },
                MethodInfo {
                    name: "overridden".to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: poly_base_sym.clone(),
                    visibility: Visibility::Public,
                    is_static: false,
                    is_abstract: false,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                },
            ],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Base".to_owned(), base_idx);

        let sub_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Sub".to_owned(),
            super_name: Some("Base".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Sub"),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: vec![MethodInfo {
                name: "overridden".to_owned(),
                descriptor: "()I".to_owned(),
                symbol: poly_sub_sym.clone(),
                visibility: Visibility::Public,
                is_static: false,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: false,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            }],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Sub".to_owned(), sub_idx);

        let module = ModuleOp::new(ctx, "cha_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let base_ty: TypeHandle = JavaRefType::get(ctx, "Base".to_owned()).into();
        let sub_ty: TypeHandle = JavaRefType::get(ctx, "Sub".to_owned()).into();

        // Define all three concrete implementations in the module so CHA resolves them.
        for (sym, recv_ty, val) in [
            (&mono_sym, base_ty, 1),
            (&poly_base_sym, base_ty, 2),
            (&poly_sub_sym, sub_ty, 3),
        ] {
            let fty = FunctionType::get(ctx, vec![recv_ty], vec![i32_ty]);
            let f = FuncOp::new(ctx, sym.as_str().try_into().unwrap(), fty);
            let bb = f.get_entry_block(ctx);
            let c = JavaConstIntOp::new(ctx, val);
            let r = JavaReturnOp::new(ctx, Some(c.get_result(ctx)));
            c.get_operation().insert_at_back(bb, ctx);
            r.get_operation().insert_at_back(bb, ctx);
            module.append_operation(ctx, f.get_operation(), 0);
        }

        let caller_fty = FunctionType::get(ctx, vec![base_ty], vec![i32_ty]);
        let caller = FuncOp::new(ctx, "caller".try_into().unwrap(), caller_fty);
        let entry = caller.get_entry_block(ctx);
        let recv = entry.deref(ctx).get_argument(0);

        let call_mono =
            JavaInvokeVirtualOp::new(ctx, "Base", "onlyBase", "()I", vec![recv], Some(i32_ty));
        let call_poly =
            JavaInvokeVirtualOp::new(ctx, "Base", "overridden", "()I", vec![recv], Some(i32_ty));
        let mono_res = call_mono.get_operation().deref(ctx).get_result(0);
        let poly_res = call_poly.get_operation().deref(ctx).get_result(0);
        let sum = JavaBinOp::new(ctx, JavaBinOpKind::Add, mono_res, poly_res, i32_ty);
        let ret = JavaReturnOp::new(ctx, Some(sum.get_result(ctx)));
        call_mono.get_operation().insert_at_back(entry, ctx);
        call_poly.get_operation().insert_at_back(entry, ctx);
        sum.get_operation().insert_at_back(entry, ctx);
        ret.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, caller.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        (module, meta, entry)
    }

    fn run_null_check(ctx: &mut Context, module: ModuleOp, meta: &ProgramMetadata) -> usize {
        let (mut locations, mut methods, func_methods) = Default::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut OpFrames::default(),
        };
        null_check::run_null_check_elim(
            ctx,
            module,
            meta,
            &mut null_check::CallTargets::default(),
            &singleton_fields::SingletonFields::default(),
            &mut field_facts::FieldFacts::new(meta, &[], JavaThreads::One),
            &mut provenance,
            &mut DecisionLog::off(),
        )
    }
    fn run_escape(ctx: &mut Context, module: ModuleOp, meta: &ProgramMetadata) -> usize {
        let (mut locations, mut methods, func_methods) = Default::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut OpFrames::default(),
        };
        escape::run_escape_sra(ctx, module, meta, &mut provenance, &mut DecisionLog::off())
            .eliminated
    }

    fn run_cha(
        ctx: &mut Context,
        module: ModuleOp,
        meta: &ProgramMetadata,
        instantiated: &[&str],
    ) -> usize {
        let instantiated: FxHashSet<String> =
            instantiated.iter().map(|c| (*c).to_owned()).collect();
        let (mut locations, mut methods, func_methods) = Default::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut OpFrames::default(),
        };
        let exact_fields = exact_fields::ExactFields::of(ctx, module, meta);
        let devirt = cha::run_cha_devirt(
            ctx,
            module,
            meta,
            &instantiated,
            &singleton_fields::SingletonFields::default(),
            &exact_fields,
            &mut provenance,
            &mut DecisionLog::off(),
        );
        verify_op(&module, ctx).unwrap();
        devirt
    }

    #[test]
    fn cha_devirtualizes_monomorphic_calls_and_preserves_polymorphic_calls() {
        let ctx = &mut Context::new();
        let (module, meta, entry) = cha_case(ctx);
        assert_eq!(run_cha(ctx, module, &meta, &["Base", "Sub"]), 1);

        let ops: Vec<_> = entry.deref(ctx).iter(ctx).collect();
        let specials: Vec<_> = ops
            .iter()
            .filter_map(|&op| Operation::get_op::<JavaInvokeSpecialOp>(op, ctx))
            .collect();
        let virtuals: Vec<_> = ops
            .iter()
            .filter_map(|&op| Operation::get_op::<JavaInvokeVirtualOp>(op, ctx))
            .collect();
        assert_eq!(specials.len(), 1);
        assert_eq!(specials[0].name(ctx), "onlyBase");
        assert!(
            specials[0].checks_receiver_null(ctx),
            "devirtualized call on unproven receiver must preserve its null check"
        );
        assert_eq!(virtuals.len(), 1);
        assert_eq!(virtuals[0].name(ctx), "overridden");
    }

    #[test]
    fn cha_ignores_overrides_in_classes_never_instantiated() {
        let ctx = &mut Context::new();
        let (module, meta, entry) = cha_case(ctx);
        assert_eq!(run_cha(ctx, module, &meta, &["Base"]), 2);

        let ops: Vec<_> = entry.deref(ctx).iter(ctx).collect();
        let owners: Vec<_> = ops
            .iter()
            .filter_map(|&op| Operation::get_op::<JavaInvokeSpecialOp>(op, ctx))
            .map(|sp| (sp.owner(ctx), sp.name(ctx)))
            .collect();
        assert_eq!(
            owners,
            [
                ("Base".to_owned(), "onlyBase".to_owned()),
                ("Base".to_owned(), "overridden".to_owned())
            ]
        );
    }

    /// A class or interface with instance methods `methods`, each `(name, is_abstract)` and of
    /// descriptor `()I`; every concrete one is defined in `module` and returns 0.
    fn add_class(
        ctx: &mut Context,
        meta: &mut ProgramMetadata,
        module: ModuleOp,
        (name, super_name, interfaces, is_interface): (&str, &str, &[&str], bool),
        methods: &[(&str, bool)],
    ) {
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let self_ty: TypeHandle = JavaRefType::get(ctx, name.to_owned()).into();
        let mut infos = Vec::new();
        for &(method, is_abstract) in methods {
            let symbol = mangle_method_symbol(name, method, "()I");
            if !is_abstract {
                let fty = FunctionType::get(ctx, vec![self_ty], vec![i32_ty]);
                let f = FuncOp::new(ctx, symbol.as_str().try_into().unwrap(), fty);
                let bb = f.get_entry_block(ctx);
                let c = JavaConstIntOp::new(ctx, 0);
                let r = JavaReturnOp::new(ctx, Some(c.get_result(ctx)));
                c.get_operation().insert_at_back(bb, ctx);
                r.get_operation().insert_at_back(bb, ctx);
                module.append_operation(ctx, f.get_operation(), 0);
            }
            infos.push(MethodInfo {
                name: method.to_owned(),
                descriptor: "()I".to_owned(),
                symbol,
                visibility: Visibility::Public,
                is_static: false,
                is_abstract,
                is_final: false,
                is_native: false,
                is_synthetic: false,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            });
        }
        meta.class_index.insert(name.to_owned(), meta.classes.len());
        meta.classes.push(ClassInfo {
            name: name.to_owned(),
            super_name: Some(super_name.to_owned()),
            interfaces: interfaces.iter().map(|i| (*i).to_owned()).collect(),
            is_interface,
            is_abstract: is_interface,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: infos,
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
    }

    /// A function `caller(recv)` whose body is the ops `body` builds from the receiver.
    fn add_caller(
        ctx: &mut Context,
        module: ModuleOp,
        recv_class: &str,
        body: impl FnOnce(&mut Context, Value) -> Vec<Ptr<Operation>>,
    ) -> Ptr<BasicBlock> {
        let recv_ty: TypeHandle = JavaRefType::get(ctx, recv_class.to_owned()).into();
        let fty = FunctionType::get(ctx, vec![recv_ty], vec![]);
        let caller = FuncOp::new(ctx, "caller".try_into().unwrap(), fty);
        let entry = caller.get_entry_block(ctx);
        let recv = entry.deref(ctx).get_argument(0);
        for op in body(ctx, recv) {
            op.insert_at_back(entry, ctx);
        }
        JavaReturnOp::new(ctx, None)
            .get_operation()
            .insert_at_back(entry, ctx);
        module.append_operation(ctx, caller.get_operation(), 0);
        verify_op(&module, ctx).unwrap();
        entry
    }

    fn brolgac_test_metadata() -> ProgramMetadata {
        brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("TestMain"))
            .unwrap()
    }

    fn direct_targets(ctx: &Context, entry: Ptr<BasicBlock>) -> Vec<(String, String, bool)> {
        entry
            .deref(ctx)
            .iter(ctx)
            .filter_map(|op| Operation::get_op::<JavaInvokeSpecialOp>(op, ctx))
            .map(|sp| (sp.owner(ctx), sp.name(ctx), sp.checks_receiver_null(ctx)))
            .collect()
    }

    /// `((I) new Leaf()).m()` runs `Base.m`, which `Leaf` inherits from its superclass, and not
    /// the default `I.m`: a class method wins over an interface default. The same holds when
    /// `Leaf` is only known as the one instantiated implementer of `I`.
    #[test]
    fn cha_picks_an_inherited_class_method_over_an_interface_default() {
        let ctx = &mut Context::new();
        let mut meta = brolgac_test_metadata();
        let module = ModuleOp::new(ctx, "cha_default".try_into().unwrap());
        add_class(
            ctx,
            &mut meta,
            module,
            ("I", "java/lang/Object", &[], true),
            &[("m", false)],
        );
        add_class(
            ctx,
            &mut meta,
            module,
            ("Base", "java/lang/Object", &[], false),
            &[("m", false)],
        );
        add_class(ctx, &mut meta, module, ("Leaf", "Base", &["I"], false), &[]);
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let entry = add_caller(ctx, module, "I", |ctx, recv| {
            let leaf = JavaNewOp::new(ctx, "Leaf");
            let leaf_val = leaf.get_operation().deref(ctx).get_result(0);
            let exact =
                JavaInvokeInterfaceOp::new(ctx, "I", "m", "()I", vec![leaf_val], Some(i32_ty));
            let by_set = JavaInvokeInterfaceOp::new(ctx, "I", "m", "()I", vec![recv], Some(i32_ty));
            vec![
                leaf.get_operation(),
                exact.get_operation(),
                by_set.get_operation(),
            ]
        });
        assert_eq!(run_cha(ctx, module, &meta, &["Leaf"]), 2);
        assert_eq!(
            direct_targets(ctx, entry),
            [
                ("Base".to_owned(), "m".to_owned(), false),
                ("Base".to_owned(), "m".to_owned(), true),
            ]
        );
    }

    /// With no instantiated subtype of the receiver's type, no receiver reaches the method. The
    /// call goes to the resolved one and keeps its null check, and an interface call's receiver
    /// check throws for any object.
    #[test]
    fn cha_sends_a_call_with_no_instantiated_receiver_class_to_the_resolved_method() {
        let ctx = &mut Context::new();
        let mut meta = brolgac_test_metadata();
        let module = ModuleOp::new(ctx, "cha_none".try_into().unwrap());
        add_class(
            ctx,
            &mut meta,
            module,
            ("Base", "java/lang/Object", &[], false),
            &[("m", false)],
        );
        add_class(
            ctx,
            &mut meta,
            module,
            ("Sub", "Base", &[], false),
            &[("m", false)],
        );
        add_class(
            ctx,
            &mut meta,
            module,
            ("Other", "java/lang/Object", &[], false),
            &[("m", false)],
        );
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let entry = add_caller(ctx, module, "Base", |ctx, recv| {
            let call = JavaInvokeVirtualOp::new(ctx, "Base", "m", "()I", vec![recv], Some(i32_ty));
            vec![call.get_operation()]
        });
        assert_eq!(run_cha(ctx, module, &meta, &["Other"]), 1);
        assert_eq!(
            direct_targets(ctx, entry),
            [("Base".to_owned(), "m".to_owned(), true)]
        );
    }

    /// `Object.<init>` does nothing, but the JVM still throws on a null receiver. It is erased
    /// only on an object `java.new` creates or when the call does not check its receiver.
    #[test]
    fn cha_erases_object_init_only_on_a_non_null_receiver() {
        let ctx = &mut Context::new();
        let meta = brolgac_test_metadata();
        let module = ModuleOp::new(ctx, "cha_init".try_into().unwrap());
        let init = |ctx: &mut Context, recv: Value, checked: bool| {
            let call = JavaInvokeSpecialOp::new(
                ctx,
                "java/lang/Object",
                "<init>",
                "()V",
                vec![recv],
                None,
            );
            call.set_check_receiver_null(ctx, checked);
            call.get_operation()
        };
        let proven_init = |ctx: &mut Context, recv: Value| {
            let call = init(ctx, recv, false);
            Operation::get_op::<JavaInvokeSpecialOp>(call, ctx)
                .expect("an invoke special")
                .set_receiver_proven_nonnull(ctx);
            call
        };
        let entry = add_caller(ctx, module, "java/lang/Object", |ctx, recv| {
            let obj = JavaNewOp::new(ctx, "java/lang/Object");
            let fresh = obj.get_operation().deref(ctx).get_result(0);
            vec![
                obj.get_operation(),
                init(ctx, fresh, true),
                init(ctx, recv, false),
                init(ctx, recv, true),
                proven_init(ctx, recv),
            ]
        });
        run_cha(ctx, module, &meta, &[]);
        assert_eq!(
            direct_targets(ctx, entry),
            [("java/lang/Object".to_owned(), "<init>".to_owned(), true)]
        );
        let folds = entry
            .deref(ctx)
            .iter(ctx)
            .filter(|&op| {
                Operation::is_op::<brolga_frontend::java_dialect::JavaNonnullFoldCheckOp>(op, ctx)
            })
            .count();
        assert_eq!(
            folds, 1,
            "the erased call on a proven receiver leaves its check"
        );
    }

    #[test]
    fn inliner_splices_small_static_callees_and_skips_runtime_intrinsics() {
        let ctx = &mut Context::new();
        let mut meta = test_metadata_with_holder();
        let math_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "MathUtil".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("MathUtil"),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: vec![MethodInfo {
                name: "addOne".to_owned(),
                descriptor: "(I)I".to_owned(),
                symbol: mangle_method_symbol("MathUtil", "addOne", "(I)I"),
                visibility: Visibility::Public,
                is_static: true,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: false,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            }],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("MathUtil".to_owned(), math_idx);
        let module = ModuleOp::new(ctx, "inline_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let str_ty: TypeHandle = JavaRefType::get(ctx, "java/lang/String".to_owned()).into();

        // Small static callee: `int addOne(int x) { return x + 1; }`.
        let helper_sym = mangle_method_symbol("MathUtil", "addOne", "(I)I");
        let helper_fty = FunctionType::get(ctx, vec![i32_ty], vec![i32_ty]);
        let helper = FuncOp::new(ctx, helper_sym.as_str().try_into().unwrap(), helper_fty);
        let h_bb = helper.get_entry_block(ctx);
        let x = h_bb.deref(ctx).get_argument(0);
        let c1 = JavaConstIntOp::new(ctx, 1);
        let add = JavaBinOp::new(ctx, JavaBinOpKind::Add, x, c1.get_result(ctx), i32_ty);
        let h_ret = JavaReturnOp::new(ctx, Some(add.get_result(ctx)));
        c1.get_operation().insert_at_back(h_bb, ctx);
        add.get_operation().insert_at_back(h_bb, ctx);
        h_ret.get_operation().insert_at_back(h_bb, ctx);
        module.append_operation(ctx, helper.get_operation(), 0);

        // Caller invokes both `MathUtil.addOne(int)` and runtime intrinsic `String.valueOf(int)`.
        let caller_fty = FunctionType::get(ctx, vec![i32_ty], vec![str_ty]);
        let caller = FuncOp::new(ctx, "caller".try_into().unwrap(), caller_fty);
        let entry = caller.get_entry_block(ctx);
        let arg = entry.deref(ctx).get_argument(0);
        let call_helper =
            JavaInvokeStaticOp::new(ctx, "MathUtil", "addOne", "(I)I", vec![arg], Some(i32_ty));
        let helper_res = call_helper.get_operation().deref(ctx).get_result(0);
        let call_intrinsic = JavaInvokeStaticOp::new(
            ctx,
            "java/lang/String",
            "valueOf",
            "(I)Ljava/lang/String;",
            vec![helper_res],
            Some(str_ty),
        );
        let intrinsic_res = call_intrinsic.get_operation().deref(ctx).get_result(0);
        let ret = JavaReturnOp::new(ctx, Some(intrinsic_res));
        call_helper.get_operation().insert_at_back(entry, ctx);
        call_intrinsic.get_operation().insert_at_back(entry, ctx);
        ret.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, caller.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        let helper_method = MethodId {
            class: "MathUtil".to_owned(),
            name: "addOne".to_owned(),
            descriptor: "(I)I".to_owned(),
        };
        let add_site = BytecodeSite {
            bytecode_offset: 2,
            line: Some(7),
        };
        let caller_method = MethodId {
            class: "Main".to_owned(),
            name: "caller".to_owned(),
            descriptor: "(I)Ljava/lang/String;".to_owned(),
        };
        let call_site = BytecodeSite {
            bytecode_offset: 1,
            line: Some(3),
        };
        let mut locations = FxHashMap::from_iter([
            (add.get_operation(), add_site),
            (call_helper.get_operation(), call_site),
        ]);
        let mut methods = FxHashMap::default();
        let func_methods = FxHashMap::from_iter([
            (helper_sym.clone(), helper_method.clone()),
            ("caller".to_owned(), caller_method.clone()),
        ]);
        let mut frames = OpFrames::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut frames,
        };
        let inlined = inline::run_java_inlining(
            ctx,
            module,
            &meta,
            &mut provenance,
            &mut DecisionLog::off(),
            None,
        );
        verify_op(&module, ctx).unwrap();
        assert_eq!(inlined, 1);

        let mut remaining_static_calls = Vec::new();
        let mut saw_add = false;
        for bb in caller.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some(st) = Operation::get_op::<JavaInvokeStaticOp>(op, ctx) {
                    remaining_static_calls.push(st.name(ctx));
                }
                if Operation::is_op::<JavaBinOp>(op, ctx) {
                    saw_add = true;
                    assert_eq!(
                        locations.get(&op),
                        Some(&add_site),
                        "inlined op keeps its callee bytecode position"
                    );
                    assert_eq!(
                        methods.get(&op),
                        Some(&helper_method),
                        "inlined op belongs to the callee method"
                    );
                    let caller = *frames.chains.get(frames.callers[&op]);
                    assert_eq!(
                        (
                            frames.chains.method(caller.method),
                            caller.line,
                            caller.caller
                        ),
                        (&caller_method, Some(3), None),
                        "inlined op's caller frame is the call"
                    );
                }
            }
        }
        assert!(saw_add, "inlined callee body must appear in caller");
        assert_eq!(
            remaining_static_calls,
            vec!["valueOf".to_owned()],
            "runtime intrinsic must remain a static call"
        );
    }

    /// A private call whose receiver check a fact removed is inlined, and the check stays where
    /// the call was. A call that still checks its receiver is not inlined.
    #[test]
    fn inliner_keeps_the_receiver_check_of_a_proven_private_call() {
        use brolga_frontend::java_dialect::JavaNonnullFoldCheckOp;

        for proven in [true, false] {
            let ctx = &mut Context::new();
            let mut meta = test_metadata_with_holder();
            let idx = meta.classes.len();
            meta.classes.push(ClassInfo {
                name: "Priv".to_owned(),
                super_name: Some("java/lang/Object".to_owned()),
                interfaces: Vec::new(),
                is_interface: false,
                is_abstract: false,
                is_final: true,
                is_synthetic: false,
                is_public: true,
                declared_names: DeclaredNames::top_level("Priv"),
                modifiers: 0,
                instance_fields: Vec::new(),
                static_fields: Vec::new(),
                methods: vec![MethodInfo {
                    name: "addOne".to_owned(),
                    descriptor: "(I)I".to_owned(),
                    symbol: mangle_method_symbol("Priv", "addOne", "(I)I"),
                    visibility: Visibility::Private,
                    is_static: false,
                    is_abstract: false,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                }],
                clinit_symbol: None,
                enum_info: None,
                origin: ClassOrigin::User,
            });
            meta.class_index.insert("Priv".to_owned(), idx);
            let module = ModuleOp::new(ctx, "inline_private".try_into().unwrap());
            let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
            let priv_ty: TypeHandle = JavaRefType::get(ctx, "Priv".to_owned()).into();

            let callee_sym = mangle_method_symbol("Priv", "addOne", "(I)I");
            let callee_fty = FunctionType::get(ctx, vec![priv_ty, i32_ty], vec![i32_ty]);
            let callee = FuncOp::new(ctx, callee_sym.as_str().try_into().unwrap(), callee_fty);
            let c_bb = callee.get_entry_block(ctx);
            let x = c_bb.deref(ctx).get_argument(1);
            let one = JavaConstIntOp::new(ctx, 1);
            let add = JavaBinOp::new(ctx, JavaBinOpKind::Add, x, one.get_result(ctx), i32_ty);
            let c_ret = JavaReturnOp::new(ctx, Some(add.get_result(ctx)));
            one.get_operation().insert_at_back(c_bb, ctx);
            add.get_operation().insert_at_back(c_bb, ctx);
            c_ret.get_operation().insert_at_back(c_bb, ctx);
            module.append_operation(ctx, callee.get_operation(), 0);

            let caller_fty = FunctionType::get(ctx, vec![priv_ty, i32_ty], vec![i32_ty]);
            let caller = FuncOp::new(ctx, "caller".try_into().unwrap(), caller_fty);
            let entry = caller.get_entry_block(ctx);
            let recv = entry.deref(ctx).get_argument(0);
            let arg = entry.deref(ctx).get_argument(1);
            let call = JavaInvokeSpecialOp::new(
                ctx,
                "Priv",
                "addOne",
                "(I)I",
                vec![recv, arg],
                Some(i32_ty),
            );
            if proven {
                call.set_receiver_proven_nonnull(ctx);
            } else {
                call.set_check_receiver_null(ctx, true);
            }
            let res = call.get_operation().deref(ctx).get_result(0);
            let ret = JavaReturnOp::new(ctx, Some(res));
            call.get_operation().insert_at_back(entry, ctx);
            ret.get_operation().insert_at_back(entry, ctx);
            module.append_operation(ctx, caller.get_operation(), 0);
            verify_op(&module, ctx).unwrap();

            let method = |name: &str| MethodId {
                class: "Priv".to_owned(),
                name: name.to_owned(),
                descriptor: "(I)I".to_owned(),
            };
            let site = BytecodeSite {
                bytecode_offset: 1,
                line: Some(3),
            };
            let mut locations = FxHashMap::from_iter([(call.get_operation(), site)]);
            let mut methods = FxHashMap::default();
            let func_methods = FxHashMap::from_iter([
                (callee_sym.clone(), method("addOne")),
                ("caller".to_owned(), method("caller")),
            ]);
            let mut frames = OpFrames::default();
            let mut provenance = OpProvenance {
                locations: &mut locations,
                methods: &mut methods,
                func_methods: &func_methods,
                frames: &mut frames,
            };
            let inlined = inline::run_java_inlining(
                ctx,
                module,
                &meta,
                &mut provenance,
                &mut DecisionLog::off(),
                None,
            );
            verify_op(&module, ctx).unwrap();
            let checks: Vec<Value> = caller
                .get_region(ctx)
                .deref(ctx)
                .iter(ctx)
                .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
                .filter_map(|op| Operation::get_op::<JavaNonnullFoldCheckOp>(op, ctx))
                .inspect(|check| assert!(check.checks_receiver(ctx)))
                .map(|check| check.get_operation().deref(ctx).get_operand(0))
                .collect();
            assert_eq!(inlined, usize::from(proven), "proven {proven}");
            assert_eq!(
                checks,
                if proven { vec![recv] } else { Vec::new() },
                "proven {proven}"
            );
        }
    }

    #[test]
    fn escape_sra_eliminates_local_allocation_and_preserves_escaping_allocation() {
        let ctx = &mut Context::new();
        let meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "ea_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();

        // Non-escaping `Holder`: allocate, store `x = 42`, read `x`, return `x`.
        let local_fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
        let local_fn = FuncOp::new(ctx, "no_escape".try_into().unwrap(), local_fty);
        let l_bb = local_fn.get_entry_block(ctx);
        let l_new = JavaNewOp::new(ctx, "Holder");
        let c42 = JavaConstIntOp::new(ctx, 42);
        let l_put = JavaPutFieldOp::new(
            ctx,
            l_new.get_result(ctx),
            c42.get_result(ctx),
            "Holder",
            "x",
            "I",
        );
        let l_get = JavaGetFieldOp::new(ctx, l_new.get_result(ctx), "Holder", "x", "I", i32_ty);
        let l_ret = JavaReturnOp::new(ctx, Some(l_get.get_result(ctx)));
        l_new.get_operation().insert_at_back(l_bb, ctx);
        c42.get_operation().insert_at_back(l_bb, ctx);
        l_put.get_operation().insert_at_back(l_bb, ctx);
        l_get.get_operation().insert_at_back(l_bb, ctx);
        l_ret.get_operation().insert_at_back(l_bb, ctx);
        module.append_operation(ctx, local_fn.get_operation(), 0);

        // Escaping `Holder`: returned to caller, so allocation must stay.
        let esc_fty = FunctionType::get(ctx, vec![], vec![holder_ty]);
        let esc_fn = FuncOp::new(ctx, "escapes".try_into().unwrap(), esc_fty);
        let e_bb = esc_fn.get_entry_block(ctx);
        let e_new = JavaNewOp::new(ctx, "Holder");
        let e_ret = JavaReturnOp::new(ctx, Some(e_new.get_result(ctx)));
        e_new.get_operation().insert_at_back(e_bb, ctx);
        e_ret.get_operation().insert_at_back(e_bb, ctx);
        module.append_operation(ctx, esc_fn.get_operation(), 0);

        verify_op(&module, ctx).unwrap();
        let eliminated = run_escape(ctx, module, &meta);
        verify_op(&module, ctx).unwrap();
        assert_eq!(eliminated, 1);

        let local_has_alloc_or_field = l_bb.deref(ctx).iter(ctx).any(|op| {
            Operation::is_op::<JavaNewOp>(op, ctx)
                || Operation::is_op::<JavaPutFieldOp>(op, ctx)
                || Operation::is_op::<JavaGetFieldOp>(op, ctx)
        });
        assert!(
            !local_has_alloc_or_field,
            "non-escaping allocation and field accesses must be scalar-replaced"
        );
        assert!(
            e_bb.deref(ctx)
                .iter(ctx)
                .any(|op| Operation::is_op::<JavaNewOp>(op, ctx)),
            "escaping allocation returned from function must be preserved"
        );
    }

    /// A scalar-replaced store into a `byte`, `short`, `char` or `boolean` field narrows the
    /// value as the backend's `put_field` and `get_field` do, so replacing the object changes
    /// no value a later read sees.
    #[test]
    fn escape_sra_narrows_small_fields_like_put_field() {
        use brolga_frontend::java_dialect::{JavaLocalStoreOp, JavaUnaryOp, JavaUnaryOpKind};

        let cases = [
            ("b", "B", JvmType::Byte, Some(JavaUnaryOpKind::I2b)),
            ("s", "S", JvmType::Short, Some(JavaUnaryOpKind::I2s)),
            ("c", "C", JvmType::Char, Some(JavaUnaryOpKind::I2c)),
            ("z", "Z", JvmType::Boolean, None),
        ];
        let mut meta = test_metadata_with_holder();
        let idx = meta.classes.len();
        let mut narrow = meta.classes[meta.class_index["Holder"]].clone();
        narrow.name = "Narrow".to_owned();
        narrow.instance_fields = cases
            .iter()
            .map(|(name, desc, ty, _)| FieldInfo {
                name: (*name).to_owned(),
                descriptor: (*desc).to_owned(),
                jvm_type: ty.clone(),
                visibility: Visibility::Public,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            })
            .collect();
        meta.classes.push(narrow);
        meta.class_index.insert("Narrow".to_owned(), idx);

        for (name, desc, _, unary) in cases {
            let ctx = &mut Context::new();
            let module = ModuleOp::new(ctx, "narrow_mod".try_into().unwrap());
            let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
            let fty = FunctionType::get(ctx, vec![], vec![i32_ty]);
            let func = FuncOp::new(ctx, "narrow".try_into().unwrap(), fty);
            let bb = func.get_entry_block(ctx);
            let new = JavaNewOp::new(ctx, "Narrow");
            let wide = JavaConstIntOp::new(ctx, 70_002);
            let put = JavaPutFieldOp::new(
                ctx,
                new.get_result(ctx),
                wide.get_result(ctx),
                "Narrow",
                name,
                desc,
            );
            let get = JavaGetFieldOp::new(ctx, new.get_result(ctx), "Narrow", name, desc, i32_ty);
            let ret = JavaReturnOp::new(ctx, Some(get.get_result(ctx)));
            for op in [
                new.get_operation(),
                wide.get_operation(),
                put.get_operation(),
                get.get_operation(),
                ret.get_operation(),
            ] {
                op.insert_at_back(bb, ctx);
            }
            module.append_operation(ctx, func.get_operation(), 0);

            assert_eq!(run_escape(ctx, module, &meta), 1);
            verify_op(&module, ctx).unwrap();

            // The store that replaced `put_field` takes the narrowed value, not the constant.
            let stored: Vec<Value> = bb
                .deref(ctx)
                .iter(ctx)
                .filter(|&op| Operation::is_op::<JavaLocalStoreOp>(op, ctx))
                .map(|op| op.deref(ctx).get_operand(0))
                .collect();
            let replaced = *stored.last().expect("the replaced store");
            let def = replaced
                .defining_op()
                .expect("an op defines the stored value");
            match unary {
                Some(kind) => {
                    let op = Operation::get_op::<JavaUnaryOp>(def, ctx)
                        .unwrap_or_else(|| panic!("{desc} store is not narrowed"));
                    assert_eq!(op.kind(ctx), kind);
                }
                None => {
                    let op = Operation::get_op::<JavaBinOp>(def, ctx)
                        .unwrap_or_else(|| panic!("{desc} store is not masked"));
                    assert_eq!(op.kind(ctx), JavaBinOpKind::And);
                }
            }
            assert_eq!(def.deref(ctx).get_operand(0), wide.get_result(ctx));
        }
    }

    /// A field that Java code writes keeps its value through a call to C only where C runs no
    /// Java code. Returns how many of the two loads around the call went.
    fn loads_reused_across_a_c_call(c_calls_run_java: bool) -> usize {
        use brolga_frontend::java_dialect::{CSignature, JavaCCallOp};

        let ctx = &mut Context::new();
        let meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "c_call_mod".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let i64_ty: TypeHandle = IntegerType::get(ctx, 64, Signedness::Signed).into();
        let holder_ty: TypeHandle = JavaRefType::get(ctx, "Holder".to_owned()).into();

        let store_ty = FunctionType::get(ctx, vec![holder_ty, i32_ty], vec![]);
        let store = FuncOp::new(ctx, "store".try_into().unwrap(), store_ty);
        let bb = store.get_entry_block(ctx);
        let (holder, value) = (bb.deref(ctx).get_argument(0), bb.deref(ctx).get_argument(1));
        let put = JavaPutFieldOp::new(ctx, holder, value, "Holder", "x", "I");
        let ret = JavaReturnOp::new(ctx, None);
        put.get_operation().insert_at_back(bb, ctx);
        ret.get_operation().insert_at_back(bb, ctx);
        module.append_operation(ctx, store.get_operation(), 0);

        let read_ty = FunctionType::get(ctx, vec![holder_ty, i64_ty], vec![i32_ty]);
        let read = FuncOp::new(ctx, "read".try_into().unwrap(), read_ty);
        let bb = read.get_entry_block(ctx);
        let (holder, address) = (bb.deref(ctx).get_argument(0), bb.deref(ctx).get_argument(1));
        let before = JavaGetFieldOp::new(ctx, holder, "Holder", "x", "I", i32_ty);
        let signature = CSignature::parse("()V").expect("a signature");
        let call = JavaCCallOp::new(ctx, &signature, address, vec![], None);
        let after = JavaGetFieldOp::new(ctx, holder, "Holder", "x", "I", i32_ty);
        let (first, second) = (before.get_result(ctx), after.get_result(ctx));
        let sum = JavaBinOp::new(ctx, JavaBinOpKind::Add, first, second, i32_ty);
        let ret = JavaReturnOp::new(ctx, Some(sum.get_result(ctx)));
        for op in [
            before.get_operation(),
            call.get_operation(),
            after.get_operation(),
            sum.get_operation(),
            ret.get_operation(),
        ] {
            op.insert_at_back(bb, ctx);
        }
        module.append_operation(ctx, read.get_operation(), 0);
        verify_op(&module, ctx).unwrap();

        let (mut locations, mut methods) = (FxHashMap::default(), FxHashMap::default());
        let mut frames = OpFrames::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &FxHashMap::default(),
            frames: &mut frames,
        };
        let stats = load_elim::run_load_elim(
            ctx,
            module,
            &meta,
            &Reachability::default().class_init,
            load_elim::LoadElimConfig {
                java_threads: JavaThreads::One,
                checks_trap: false,
                c_calls_run_java,
                poll_effect_free: false,
                loop_writes_ignored: &[],
            },
            &mut provenance,
            &mut DecisionLog::off(),
        );
        verify_op(&module, ctx).unwrap();
        stats.loads_eliminated
    }

    #[test]
    fn a_field_is_read_again_after_a_c_call_that_can_run_java() {
        assert_eq!(loads_reused_across_a_c_call(true), 0);
        assert_eq!(loads_reused_across_a_c_call(false), 1);
    }

    /// Local promotion replaces a reference load only with a value whose type is a subtype of
    /// the load's. `promote(Holder, Object)` stores a `Holder` and loads `Object`, which is sound;
    /// the reverse would hand `Holder` uses an `Object`.
    fn promote_ref(stored: &str, loaded: &str) -> usize {
        let ctx = &mut Context::new();
        let meta = test_metadata_with_holder();
        let module = ModuleOp::new(ctx, "promote_mod".try_into().unwrap());
        let stored_ty: TypeHandle = JavaRefType::get(ctx, stored.to_owned()).into();
        let loaded_ty: TypeHandle = JavaRefType::get(ctx, loaded.to_owned()).into();
        let fty = FunctionType::get(ctx, vec![stored_ty], vec![loaded_ty]);
        let func = FuncOp::new(ctx, "promote".try_into().unwrap(), fty);
        let bb = func.get_entry_block(ctx);
        let arg = bb.deref(ctx).get_argument(0);
        let store = JavaLocalStoreOp::new(ctx, 1, arg);
        let load = JavaLocalLoadOp::new(ctx, 1, loaded_ty);
        let ret = JavaReturnOp::new(ctx, Some(load.get_result(ctx)));
        for op in [
            store.get_operation(),
            load.get_operation(),
            ret.get_operation(),
        ] {
            op.insert_at_back(bb, ctx);
        }
        module.append_operation(ctx, func.get_operation(), 0);
        local_promote::promote_locals_in_func(ctx, func, &meta)
    }

    #[test]
    fn local_promote_replaces_a_load_with_a_subtype_value() {
        assert!(promote_ref("Holder", "java/lang/Object") > 0);
    }

    #[test]
    #[should_panic(expected = "would replace a Holder load with a java/lang/Object value")]
    fn local_promote_refuses_a_supertype_value() {
        promote_ref("java/lang/Object", "Holder");
    }
}
