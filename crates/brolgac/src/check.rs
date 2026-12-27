//! Check-only compilation mode: runs the real frontend and lowering across every class and
//! method, collects structured findings, ranks gaps, and formats text and JSON reports.

use rustc_hash::FxHashMap;
use std::{
    cmp::Ordering,
    collections::{BTreeMap, BTreeSet},
    fmt::{self, Write as _},
};

use brolga_frontend::{
    CallKind, CheckedClassInfo, CheckedMethodInfo, Finding, FindingCategory, FindingKind,
    FindingLocation, KnownFacts, LiftedProgram, MethodId, lift_program_bytes_for_check_with_stdlib,
    mangle_method_symbol, shown,
};
use pliron::context::Context;
use serde::Serialize;

use crate::{
    CompilerError, ProofChecks, class_init,
    layout::ProgramLayout,
    lowering::{lower_java_to_jrt_for_check, reached_failures},
    perf::{self, PerformanceSection},
    reach::{self, Reachability},
    unthrown::{ExceptionCheckScope, ExceptionFindingsSection},
};

/// Schema version of the JSON a `--check` report and a build print (`docs/findings-json.md`).
/// Both carry findings in one shape.
pub const CHECK_JSON_SCHEMA_VERSION: u32 = 7;

/// How a build that prints its findings as JSON ended.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum BuildOutcome {
    /// The binary was written.
    Built,
    /// The findings listed stopped the build or the check.
    Refused,
    /// The build stopped for a reason that is not a finding, given in `error`.
    Failed,
}

/// What a build prints with `--format=json`: every finding it would print as text, in the order
/// the build meets them.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct BuildReport {
    pub schema_version: u32,
    pub outcome: BuildOutcome,
    pub findings: Vec<Finding>,
    /// Why a `failed` build stopped, as the text form prints it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    /// The answers to `--why` and `--size-drivers`, as `why` and `size_drivers`.
    #[serde(flatten)]
    pub why: crate::why::WhyReport,
    #[serde(skip)]
    pub hierarchy: crate::explain::Parents,
}

impl BuildReport {
    /// Formats the report as deterministic, pretty-printed JSON.
    pub fn format_json(&self) -> String {
        if self.findings.is_empty() {
            let mut json = serde_json::to_string_pretty(self)
                .expect("BuildReport serialization must not fail");
            json.push('\n');
            return json;
        }
        crate::explain::report_json(self, &self.hierarchy)
    }
}

/// Output format for `--check` mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CheckOutputFormat {
    Text,
    Json,
}

/// Which group an input class belongs to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ClassGroup {
    Program,
    Stdlib,
}

/// Aggregate counts across program classes, standard library classes, missing JDK classes, and
/// missing class-path dependencies.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CheckSummary {
    pub program_classes_clean: usize,
    pub program_classes_total: usize,
    pub program_methods_clean: usize,
    pub program_methods_total: usize,
    pub program_findings: usize,
    pub stdlib_classes_clean: usize,
    pub stdlib_classes_total: usize,
    pub stdlib_methods_clean: usize,
    pub stdlib_methods_total: usize,
    pub stdlib_findings: usize,
    pub missing_jdk_classes: usize,
    pub missing_dependencies: usize,
}

/// One distinct gap ranked across program classes (at member granularity for method/field gaps).
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct RankedGap {
    pub category: FindingCategory,
    pub kind: FindingKind,
    pub program_classes: usize,
    pub program_methods: usize,
    pub occurrences: usize,
}

/// A distinct method or field referenced on a missing class (or through a subclass whose ancestor
/// is missing).
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize)]
#[serde(tag = "kind")]
pub enum MissingMemberKind {
    Method {
        call_kind: CallKind,
        owner: String,
        name: String,
        descriptor: String,
    },
    Field {
        owner: String,
        name: String,
        descriptor: String,
        is_static: bool,
    },
}

impl fmt::Display for MissingMemberKind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Method {
                call_kind,
                owner,
                name,
                descriptor,
            } => write!(f, "{call_kind} {owner}.{name}{descriptor}"),
            Self::Field {
                owner,
                name,
                descriptor,
                is_static,
            } => {
                let kind = if *is_static { "static" } else { "instance" };
                write!(f, "{kind} field {owner}.{name}:{descriptor}")
            }
        }
    }
}

/// Counts for one distinct member referenced on a missing class.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MissingClassMember {
    pub member: MissingMemberKind,
    pub program_classes: usize,
    pub program_methods: usize,
    pub occurrences: usize,
}

/// One referenced class that is neither in the input class files nor built into the compiler,
/// grouped with every distinct member referenced on it and all referencing locations.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MissingClassReport {
    pub class: String,
    pub program_classes: usize,
    pub program_methods: usize,
    /// Number of class-level references with no member (`new`, `checkcast`, class literal).
    pub direct_references: usize,
    pub members: Vec<MissingClassMember>,
    pub referenced_by: Vec<FindingLocation>,
}

/// Findings and analysis status for a single concrete method.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MethodReport {
    /// Empty, and left out of the JSON, for a step of the library, as is the descriptor.
    #[serde(skip_serializing_if = "String::is_empty")]
    pub name: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    pub descriptor: String,
    /// True when lifting aborted on a frontend finding so the rest of the method could not be
    /// lifted or lowered.
    pub partially_analyzed: bool,
    pub findings: Vec<Finding>,
}

/// Per-class summary and method-level findings.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ClassReport {
    pub class: String,
    pub methods_clean: usize,
    pub methods_total: usize,
    pub methods: Vec<MethodReport>,
}

/// Which methods a check covers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum CheckScope {
    /// Every method of every input class.
    WholeInput,
    /// The methods that can execute from `entry_class`'s `main`, found by the same analysis a
    /// normal compile runs. Class and method counts cover only these methods.
    Reachable { entry_class: String },
}

/// Complete structured result of a check-only run.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct CheckReport {
    #[serde(skip)]
    pub hierarchy: crate::explain::Parents,
    pub schema_version: u32,
    pub scope: CheckScope,
    pub summary: CheckSummary,
    /// Findings about the class path itself, which belong to no method. A build prints them and
    /// goes on.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub class_path_findings: Vec<Finding>,
    pub ranked_gaps: Vec<RankedGap>,
    pub missing_jdk_classes: Vec<MissingClassReport>,
    pub missing_dependencies: Vec<MissingClassReport>,
    pub program_classes: Vec<ClassReport>,
    /// `jstdlib` classes that produced at least one finding (compiler or `jstdlib` bugs).
    pub stdlib_issues: Vec<ClassReport>,
    /// Where the program will be slow; present only when the check asked for it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub performance: Option<PerformanceSection>,
    /// Unthrown declared checked exceptions and unreachable catches; present only when asked for.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub exceptions: Option<ExceptionFindingsSection>,
    /// What a compile would embed from the class path; present when the check had one.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub resources: Option<crate::ResourcePlan>,
    /// Project settings the command line set over the project file's, as a build prints them.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub project_overrides: Vec<crate::project::Override>,
    /// The answer to `--why`, when asked.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub why: Option<crate::why::WhyAnswer>,
}

/// Checks a flat slice of `.class` binaries in check-only mode without requiring `--main`.
///
/// Any class in a JDK package (`java/`, `javax/`, `jdk/`) or in the library's internal package is
/// classified as `jstdlib`; all other classes are classified as program classes.
pub fn check_program_bytes(class_binaries: &[Vec<u8>]) -> Result<CheckReport, CompilerError> {
    check_program_bytes_with_stdlib(class_binaries, &[])
}

/// Checks program `.class` binaries alongside explicit `jstdlib` `.class` binaries in check-only
/// mode without requiring `--main`.
///
/// Classes passed in `stdlib_binaries`, as well as any class in a JDK package or in the library's
/// internal package, are classified as `jstdlib` and reported separately from program classes.
pub fn check_program_bytes_with_stdlib(
    program_binaries: &[Vec<u8>],
    stdlib_binaries: &[Vec<u8>],
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        KnownFacts::default(),
        stdlib_binaries,
        None,
        CheckSections::default(),
    )
}

/// Checks only what can execute from `entry_class`'s `main`. A program whose reachable check is
/// clean compiles, and a program that compiles has a clean reachable check. A build that refuses
/// a program names the findings this check lists, in this order, with the optimizer on or off.
pub fn check_reachable_program_bytes_with_stdlib(
    program_binaries: &[Vec<u8>],
    stdlib_binaries: &[Vec<u8>],
    entry_class: &str,
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        KnownFacts::default(),
        stdlib_binaries,
        Some(entry_class),
        CheckSections::default(),
    )
}

/// Checks what can execute from `entry_class`'s `main`, as
/// `check_reachable_program_bytes_with_stdlib` does, and when the program compiles also reports
/// where it will be slow. The program's own classes are the classes not in `stdlib_binaries`
/// and not in a JDK package.
pub fn check_reachable_program_performance_with_stdlib(
    program_binaries: &[Vec<u8>],
    stdlib_binaries: &[Vec<u8>],
    entry_class: &str,
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        KnownFacts::default(),
        stdlib_binaries,
        Some(entry_class),
        CheckSections {
            performance: true,
            ..CheckSections::default()
        },
    )
}

/// Checks what can execute from `entry_class`'s `main`, and when the program compiles also reports
/// unthrown declared checked exceptions and unreachable `catch` handlers at the requested `scope`.
pub fn check_reachable_program_exceptions_with_stdlib(
    program_binaries: &[Vec<u8>],
    stdlib_binaries: &[Vec<u8>],
    entry_class: &str,
    scope: ExceptionCheckScope,
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        KnownFacts::default(),
        stdlib_binaries,
        Some(entry_class),
        CheckSections {
            exceptions: Some(scope),
            ..CheckSections::default()
        },
    )
}

/// Checks what can execute from `entry_class`'s `main`, with optional performance and exception
/// finding reports, and with `why`, the chain to its target class or package (`--why`).
pub fn check_reachable_program_with_options_with_stdlib(
    program_binaries: &[Vec<u8>],
    known: KnownFacts,
    stdlib_binaries: &[Vec<u8>],
    entry_class: &str,
    performance: bool,
    exceptions: Option<ExceptionCheckScope>,
    why: Option<&crate::why::WhyRequest>,
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        known,
        stdlib_binaries,
        Some(entry_class),
        CheckSections {
            performance,
            exceptions,
            why,
            resources: None,
        },
    )
}

/// What a check reports beside its findings.
#[derive(Clone, Copy, Default)]
pub struct CheckSections<'a> {
    pub performance: bool,
    pub exceptions: Option<ExceptionCheckScope>,
    /// The chain to a class or package, for `--why`.
    pub why: Option<&'a crate::why::WhyRequest>,
    /// The class path resources that a compile would embed.
    pub resources: Option<crate::Resources<'a>>,
}

/// Checks what can execute from `entry_class`'s `main`, and adds `sections` from the same lifted
/// program.
pub fn check_reachable_program_with_sections(
    program_binaries: &[Vec<u8>],
    known: KnownFacts,
    stdlib_binaries: &[Vec<u8>],
    entry_class: &str,
    sections: CheckSections<'_>,
) -> Result<CheckReport, CompilerError> {
    check_program(
        program_binaries,
        known,
        stdlib_binaries,
        Some(entry_class),
        sections,
    )
}

fn check_program(
    program_binaries: &[Vec<u8>],
    known: KnownFacts,
    stdlib_binaries: &[Vec<u8>],
    entry_class: Option<&str>,
    CheckSections {
        performance,
        exceptions: exceptions_scope,
        why,
        resources,
    }: CheckSections<'_>,
) -> Result<CheckReport, CompilerError> {
    let mut ctx = Context::new();
    let mut lifted = lift_program_bytes_for_check_with_stdlib(
        &mut ctx,
        program_binaries,
        known,
        stdlib_binaries,
        entry_class,
    )?;
    crate::lowering::bind_runtime_natives(&mut lifted.metadata);
    let mut layout = ProgramLayout::build_classes(&lifted.metadata);
    // With an entry class, the analysis lifts each body it reaches, as a compile does.
    let mut resource_plan = None;
    let reach = match entry_class {
        Some(_) => {
            let mut reach = reach::analyze(
                &mut ctx,
                &mut lifted,
                &layout,
                crate::platform::target(),
                why.is_some(),
            )?;
            lifted.finish_lifting(&mut ctx)?;
            reach::prune(&mut ctx, &lifted, &reach);
            resource_plan = resources.map(|resources| {
                crate::resources::plan(resources, &crate::resources::lookups(&ctx, &lifted))
            });
            reach.class_init = class_init::plan(&ctx, lifted.module, &lifted.metadata, &reach);
            class_init::elide_guards(
                &mut ctx,
                &mut lifted,
                &mut reach.class_init,
                ProofChecks::Trust,
            );
            Some(reach)
        }
        None => None,
    };
    layout.add_array_types(
        &lifted.metadata,
        &crate::layout::array_types_in(&ctx, lifted.module),
    );
    let finalizer_warnings = reach.as_ref().map_or_else(Vec::new, |reach| {
        lifted.finalizer_warnings(&reach.instantiated)
    });
    lifted.release_class_files();
    let is_library = lifted.library_classes();
    let native_dispatch = match entry_class {
        // Reachability analysis reports these for the calls it reaches.
        Some(_) => Vec::new(),
        None => reach::native_dispatch_findings(&ctx, &lifted, &layout, &is_library),
    };
    let lowering_findings = lower_java_to_jrt_for_check(&mut ctx, &lifted, layout, reach.as_ref())?;

    let reached = reach.as_ref().map(|reach| &reach.methods);
    let mut all_findings: Vec<Finding> = reached_failures(&lifted, reached)
        .map(|f| f.finding.clone())
        .collect();
    if let Some(reach) = &reach {
        all_findings.extend(reach.findings.iter().cloned());
    }
    all_findings.extend(lowering_findings);
    all_findings.extend(native_dispatch);
    let hierarchy = crate::explain::hierarchy_from_metadata(&lifted.metadata);

    let (scope, mut checked_classes) = match (entry_class, &reach) {
        (Some(entry_class), Some(reach)) => (
            CheckScope::Reachable {
                entry_class: entry_class.to_owned(),
            },
            reachable_classes(&lifted, reach)?,
        ),
        _ => (CheckScope::WholeInput, lifted.checked_classes.clone()),
    };
    list_native_methods(&mut checked_classes, &all_findings);
    let performance = match entry_class.filter(|_| performance) {
        None => None,
        Some(_) if !all_findings.is_empty() => Some(PerformanceSection::NotRun {
            unsupported_findings: all_findings.len(),
        }),
        Some(entry_class) => {
            let mut binaries = stdlib_binaries.to_vec();
            binaries.extend_from_slice(program_binaries);
            let sites = crate::performance_sites(&binaries, entry_class)?;
            Some(PerformanceSection::Analyzed(perf::build_report(
                sites,
                &is_library,
            )))
        }
    };
    let exceptions = match (entry_class, exceptions_scope) {
        (Some(_), Some(_)) if !all_findings.is_empty() => Some(ExceptionFindingsSection::NotRun {
            unsupported_findings: all_findings.len(),
        }),
        (Some(entry_class), Some(scope)) => {
            let mut binaries = stdlib_binaries.to_vec();
            binaries.extend_from_slice(program_binaries);
            let exc_report =
                crate::exception_findings_report(&binaries, entry_class, scope, &is_library)?;
            Some(ExceptionFindingsSection::Analyzed(exc_report))
        }
        _ => None,
    };
    let mut report = build_check_report(scope, &checked_classes, all_findings, |class_name| {
        if is_library(class_name) {
            ClassGroup::Stdlib
        } else {
            ClassGroup::Program
        }
    });
    report.class_path_findings = finalizer_warnings;
    report.resources = resource_plan;
    report.performance = performance;
    report.hierarchy = hierarchy;
    report.exceptions = exceptions;
    if let (Some(request), Some(reach)) = (why, &reach) {
        let target = request
            .target
            .as_deref()
            .expect("a check is asked only for a chain");
        let graph = reach
            .graph
            .as_ref()
            .expect("reachability records its edges when --why asks");
        let classes = lifted.metadata.classes.iter().map(|c| c.name.as_str());
        report.why = Some(crate::why::chain(graph, &request.names, target, classes));
    }
    Ok(report)
}

/// Adds each native method that a finding sits on to its class. The lifter lists only methods
/// with bytecode.
fn list_native_methods(classes: &mut Vec<CheckedClassInfo>, findings: &[Finding]) {
    for finding in findings {
        let FindingKind::NativeMethod {
            owner,
            name,
            descriptor,
        } = &finding.kind
        else {
            continue;
        };
        let at = &finding.location;
        // Otherwise the finding sits on a call.
        if (&at.class, &at.method_name, &at.method_descriptor) != (owner, name, descriptor) {
            continue;
        }
        let index = classes
            .iter()
            .position(|class| class.name == *owner)
            .unwrap_or_else(|| {
                classes.push(CheckedClassInfo {
                    name: owner.clone(),
                    methods: Vec::new(),
                });
                classes.len() - 1
            });
        let methods = &mut classes[index].methods;
        if !methods
            .iter()
            .any(|m| m.name == *name && m.descriptor == *descriptor)
        {
            methods.push(CheckedMethodInfo {
                name: name.clone(),
                descriptor: descriptor.clone(),
                symbol: mangle_method_symbol(owner, name, descriptor),
                partially_analyzed: false,
            });
        }
    }
}

/// Each input class with its reached methods, dropping classes with none.
fn reachable_classes(
    lifted: &LiftedProgram,
    reach: &Reachability,
) -> Result<Vec<CheckedClassInfo>, CompilerError> {
    let mut classes = lifted.catalog(|symbol| reach.methods.contains(symbol))?;
    classes.retain(|class| !class.methods.is_empty());
    Ok(classes)
}

#[derive(Default)]
struct GapAccumulator {
    classes: BTreeSet<String>,
    methods: BTreeSet<MethodId>,
    occurrences: usize,
}

#[derive(Default)]
struct MissingClassAccumulator {
    classes: BTreeSet<String>,
    methods: BTreeSet<MethodId>,
    direct_references: usize,
    members: BTreeMap<MissingMemberKind, GapAccumulator>,
    referenced_by: Vec<FindingLocation>,
}

fn missing_member_from_kind(kind: &FindingKind) -> Option<MissingMemberKind> {
    match kind {
        FindingKind::UnresolvedMethod {
            call_kind,
            owner,
            name,
            descriptor,
            missing_class: Some(_),
        } => Some(MissingMemberKind::Method {
            call_kind: *call_kind,
            owner: owner.clone(),
            name: name.clone(),
            descriptor: descriptor.clone(),
        }),
        FindingKind::UnresolvedField {
            owner,
            name,
            descriptor,
            is_static,
            missing_class: Some(_),
        } => Some(MissingMemberKind::Field {
            owner: owner.clone(),
            name: name.clone(),
            descriptor: descriptor.clone(),
            is_static: *is_static,
        }),
        _ => None,
    }
}

fn finalize_missing_classes(
    map: BTreeMap<String, MissingClassAccumulator>,
) -> Vec<MissingClassReport> {
    let mut reports: Vec<MissingClassReport> = map
        .into_iter()
        .map(|(class, mut acc)| {
            acc.referenced_by.sort();
            let mut members: Vec<MissingClassMember> = acc
                .members
                .into_iter()
                .map(|(member, m_acc)| MissingClassMember {
                    member,
                    program_classes: m_acc.classes.len(),
                    program_methods: m_acc.methods.len(),
                    occurrences: m_acc.occurrences,
                })
                .collect();
            members.sort_by(|a, b| {
                b.program_classes
                    .cmp(&a.program_classes)
                    .then_with(|| b.program_methods.cmp(&a.program_methods))
                    .then_with(|| b.occurrences.cmp(&a.occurrences))
                    .then_with(|| a.member.cmp(&b.member))
            });
            MissingClassReport {
                class,
                program_classes: acc.classes.len(),
                program_methods: acc.methods.len(),
                direct_references: acc.direct_references,
                members,
                referenced_by: acc.referenced_by,
            }
        })
        .collect();
    reports.sort_by(|a, b| {
        b.program_classes
            .cmp(&a.program_classes)
            .then_with(|| b.program_methods.cmp(&a.program_methods))
            .then_with(|| b.referenced_by.len().cmp(&a.referenced_by.len()))
            .then_with(|| a.class.cmp(&b.class))
    });
    reports
}

/// The order of one method's findings.
fn by_place(a: &Finding, b: &Finding) -> Ordering {
    a.location
        .bytecode_offset
        .cmp(&b.location.bytecode_offset)
        .then_with(|| a.location.line.cmp(&b.location.line))
        .then_with(|| a.category.cmp(&b.category))
        .then_with(|| a.kind.cmp(&b.kind))
}

/// `findings` as the report lists them, each once, with the library's issues before the
/// program's and both by class, method and place. A build names its findings in this order.
/// `is_library` is [`LiftedProgram::library_classes`].
pub(crate) fn in_listing_order(
    mut findings: Vec<Finding>,
    is_library: impl Fn(&str) -> bool,
) -> Vec<Finding> {
    findings.sort_by(|a, b| {
        let of_program = |finding: &Finding| !is_library(&finding.location.class);
        let (x, y) = (&a.location, &b.location);
        of_program(a)
            .cmp(&of_program(b))
            .then_with(|| x.class.cmp(&y.class))
            .then_with(|| x.method_name.cmp(&y.method_name))
            .then_with(|| x.method_descriptor.cmp(&y.method_descriptor))
            .then_with(|| by_place(a, b))
    });
    findings.dedup();
    findings
}

/// Aggregates checked class metadata and raw findings into a deterministic `CheckReport`.
pub fn build_check_report(
    scope: CheckScope,
    checked_classes: &[CheckedClassInfo],
    findings: Vec<Finding>,
    mut classify_class: impl FnMut(&str) -> ClassGroup,
) -> CheckReport {
    let mut class_groups: FxHashMap<String, ClassGroup> = FxHashMap::default();
    let mut findings_by_method: FxHashMap<MethodId, Vec<Finding>> = FxHashMap::default();

    for cls in checked_classes {
        class_groups.insert(cls.name.clone(), classify_class(&cls.name));
    }

    for finding in findings {
        let key = MethodId {
            class: finding.location.class.clone(),
            name: finding.location.method_name.clone(),
            descriptor: finding.location.method_descriptor.clone(),
        };
        findings_by_method.entry(key).or_default().push(finding);
    }

    let mut sorted_classes: Vec<&CheckedClassInfo> = checked_classes.iter().collect();
    sorted_classes.sort_by(|a, b| a.name.cmp(&b.name));

    let mut program_classes = Vec::new();
    let mut stdlib_issues = Vec::new();

    let mut program_classes_clean = 0usize;
    let mut program_classes_total = 0usize;
    let mut program_methods_clean = 0usize;
    let mut program_methods_total = 0usize;
    let mut program_findings_count = 0usize;

    let mut stdlib_classes_clean = 0usize;
    let mut stdlib_classes_total = 0usize;
    let mut stdlib_methods_clean = 0usize;
    let mut stdlib_methods_total = 0usize;
    let mut stdlib_findings_count = 0usize;

    // Track gap statistics and missing classes across program classes only.
    let mut gap_stats: BTreeMap<(FindingCategory, FindingKind), GapAccumulator> = BTreeMap::new();
    let mut missing_jdk: BTreeMap<String, MissingClassAccumulator> = BTreeMap::new();
    let mut missing_deps: BTreeMap<String, MissingClassAccumulator> = BTreeMap::new();

    for cls in sorted_classes {
        let group = class_groups
            .get(&cls.name)
            .copied()
            .expect("every checked class must be classified");

        // Listed in the order of the names the report prints. A method is still its own where
        // another shows the same name.
        let mut sorted_methods: Vec<_> = cls
            .methods
            .iter()
            .map(|method| (shown(&cls.name, &method.name, &method.descriptor), method))
            .collect();
        sorted_methods.sort_by(|(a, x), (b, y)| {
            (a.name, &a.descriptor, &x.name, &x.descriptor).cmp(&(
                b.name,
                &b.descriptor,
                &y.name,
                &y.descriptor,
            ))
        });

        let mut method_reports = Vec::with_capacity(sorted_methods.len());
        let mut cls_methods_clean = 0usize;
        let mut cls_finding_count = 0usize;

        for (shown, m) in sorted_methods {
            let method_id = MethodId {
                class: cls.name.clone(),
                name: m.name.clone(),
                descriptor: m.descriptor.clone(),
            };
            let mut m_findings = findings_by_method.remove(&method_id).unwrap_or_default();
            m_findings.sort_by(by_place);
            // A lambda's site and its method can be refused for the same reason.
            m_findings.dedup();

            if m_findings.is_empty() {
                cls_methods_clean += 1;
            } else {
                cls_finding_count += m_findings.len();
                if group == ClassGroup::Program {
                    for f in &m_findings {
                        let entry = gap_stats.entry((f.category, f.kind.clone())).or_default();
                        entry.classes.insert(cls.name.clone());
                        entry.methods.insert(method_id.clone());
                        entry.occurrences += 1;

                        if let Some(missing_cls) = f.kind.missing_class() {
                            let target_map = if crate::explain::is_status_jdk_class(missing_cls) {
                                &mut missing_jdk
                            } else {
                                &mut missing_deps
                            };
                            let dep = target_map.entry(missing_cls.to_owned()).or_default();
                            dep.classes.insert(cls.name.clone());
                            dep.methods.insert(method_id.clone());
                            dep.referenced_by.push(f.location.clone());
                            if let Some(member) = missing_member_from_kind(&f.kind) {
                                let m_entry = dep.members.entry(member).or_default();
                                m_entry.classes.insert(cls.name.clone());
                                m_entry.methods.insert(method_id.clone());
                                m_entry.occurrences += 1;
                            } else {
                                dep.direct_references += 1;
                            }
                        }
                    }
                }
            }

            method_reports.push(MethodReport {
                name: shown.name.to_owned(),
                descriptor: shown.descriptor.into_owned(),
                partially_analyzed: m.partially_analyzed,
                findings: m_findings,
            });
        }

        let report = ClassReport {
            class: cls.name.clone(),
            methods_clean: cls_methods_clean,
            methods_total: method_reports.len(),
            methods: method_reports,
        };

        match group {
            ClassGroup::Program => {
                program_classes_total += 1;
                if cls_finding_count == 0 {
                    program_classes_clean += 1;
                }
                program_methods_clean += report.methods_clean;
                program_methods_total += report.methods_total;
                program_findings_count += cls_finding_count;
                program_classes.push(report);
            }
            ClassGroup::Stdlib => {
                stdlib_classes_total += 1;
                if cls_finding_count == 0 {
                    stdlib_classes_clean += 1;
                }
                stdlib_methods_clean += report.methods_clean;
                stdlib_methods_total += report.methods_total;
                stdlib_findings_count += cls_finding_count;
                if cls_finding_count > 0 {
                    stdlib_issues.push(report);
                }
            }
        }
    }

    assert!(
        findings_by_method.is_empty(),
        "every finding must belong to a checked input class and method: {:?}",
        findings_by_method.keys().collect::<Vec<_>>()
    );

    let mut ranked_gaps: Vec<RankedGap> = gap_stats
        .into_iter()
        .map(|((category, kind), acc)| RankedGap {
            category,
            kind,
            program_classes: acc.classes.len(),
            program_methods: acc.methods.len(),
            occurrences: acc.occurrences,
        })
        .collect();
    ranked_gaps.sort_by(|a, b| {
        b.program_classes
            .cmp(&a.program_classes)
            .then_with(|| b.program_methods.cmp(&a.program_methods))
            .then_with(|| b.occurrences.cmp(&a.occurrences))
            .then_with(|| a.category.cmp(&b.category))
            .then_with(|| a.kind.cmp(&b.kind))
    });

    let missing_jdk_classes = finalize_missing_classes(missing_jdk);
    let missing_dependencies = finalize_missing_classes(missing_deps);

    let summary = CheckSummary {
        program_classes_clean,
        program_classes_total,
        program_methods_clean,
        program_methods_total,
        program_findings: program_findings_count,
        stdlib_classes_clean,
        stdlib_classes_total,
        stdlib_methods_clean,
        stdlib_methods_total,
        stdlib_findings: stdlib_findings_count,
        missing_jdk_classes: missing_jdk_classes.len(),
        missing_dependencies: missing_dependencies.len(),
    };

    CheckReport {
        hierarchy: crate::explain::Parents::new(),
        schema_version: CHECK_JSON_SCHEMA_VERSION,
        scope,
        summary,
        class_path_findings: Vec::new(),
        ranked_gaps,
        missing_jdk_classes,
        missing_dependencies,
        program_classes,
        stdlib_issues,
        performance: None,
        exceptions: None,
        resources: None,
        project_overrides: Vec::new(),
        why: None,
    }
}

impl CheckReport {
    /// Whether a build of the checked program would be refused for a finding listed here.
    /// A check without an entry class names no program to build, so it refuses nothing.
    pub fn refuses_build(&self) -> bool {
        matches!(self.scope, CheckScope::Reachable { .. }) && self.finding_count() > 0
    }

    /// The findings on checked methods, the program's and the library's.
    pub(crate) fn finding_count(&self) -> usize {
        self.summary.program_findings + self.summary.stdlib_findings
    }

    /// Formats the report as a human-readable summary, ranked gap table, missing JDK and
    /// class-path dependency sections, per-class listing, and separate library issue section.
    pub fn format_text(&self) -> String {
        let mut out = String::new();
        let s = &self.summary;

        match &self.scope {
            CheckScope::WholeInput => {
                let _ = writeln!(out, "Scope: every method of every input class");
            }
            CheckScope::Reachable { entry_class } => {
                let _ = writeln!(
                    out,
                    "Scope: methods reachable from {}.main",
                    entry_class.replace('/', ".")
                );
            }
        }

        let _ = writeln!(
            out,
            "Program classes: {}/{} clean ({} with findings)",
            s.program_classes_clean,
            s.program_classes_total,
            s.program_classes_total - s.program_classes_clean
        );
        let _ = writeln!(
            out,
            "Program methods: {}/{} clean ({} with findings, {} total findings)",
            s.program_methods_clean,
            s.program_methods_total,
            s.program_methods_total - s.program_methods_clean,
            s.program_findings
        );
        let _ = writeln!(
            out,
            "standard library classes: {}/{} clean ({}/{} methods clean, {} findings)",
            s.stdlib_classes_clean,
            s.stdlib_classes_total,
            s.stdlib_methods_clean,
            s.stdlib_methods_total,
            s.stdlib_findings
        );
        let _ = writeln!(
            out,
            "Missing JDK classes: {} unresolved {}",
            s.missing_jdk_classes,
            plural(s.missing_jdk_classes, "class", "classes")
        );
        let _ = writeln!(
            out,
            "Missing class-path dependencies: {} unresolved {}",
            s.missing_dependencies,
            plural(s.missing_dependencies, "class", "classes")
        );

        if !self.class_path_findings.is_empty() {
            out.push_str("\nClass path warnings:\n");
            for finding in &self.class_path_findings {
                let _ = writeln!(
                    out,
                    "  - {}",
                    crate::explain::format_finding(finding, &self.hierarchy)
                );
            }
        }

        if !self.ranked_gaps.is_empty() {
            out.push_str("\nRanked gaps (by program classes, then methods):\n");
            for (idx, gap) in self.ranked_gaps.iter().enumerate() {
                let _ = writeln!(
                    out,
                    "  {}. [{}] {} — {} ({} {}, {} {}, {} {})",
                    idx + 1,
                    gap.category,
                    crate::explain::kind_name(&gap.kind, &self.hierarchy),
                    crate::explain::ranked_subject(&gap.kind),
                    gap.program_classes,
                    plural(gap.program_classes, "class", "classes"),
                    gap.program_methods,
                    plural(gap.program_methods, "method", "methods"),
                    gap.occurrences,
                    plural(gap.occurrences, "site", "sites"),
                );
                if let Some(line) = crate::explain::feature_line(&gap.kind, &self.hierarchy) {
                    let _ = writeln!(out, "     {line}");
                }
            }
        }

        if !self.missing_jdk_classes.is_empty() {
            out.push_str("\nMissing JDK classes:\n");
            format_missing_classes(&mut out, &self.missing_jdk_classes);
        }

        if !self.missing_dependencies.is_empty() {
            out.push_str("\nMissing class-path dependencies:\n");
            format_missing_classes(&mut out, &self.missing_dependencies);
        }

        if !self.stdlib_issues.is_empty() {
            out.push_str("\nstandard library issues (compiler or library bugs):\n");
            format_class_reports(&mut out, &self.stdlib_issues, &self.hierarchy);
        }

        out.push_str("\nPer-class findings (program):\n");
        if self.program_classes.is_empty() {
            out.push_str("  (no program classes)\n");
        } else {
            format_class_reports(&mut out, &self.program_classes, &self.hierarchy);
        }

        if let Some(resources) = &self.resources {
            out.push_str("\nClass path resources:\n");
            for line in resources.lines() {
                let _ = writeln!(out, "  {line}");
            }
            if resources.embedded.is_empty() && resources.warnings.is_empty() {
                out.push_str("  none embedded\n");
            }
        }
        if let Some(performance) = &self.performance {
            performance.format_text(&mut out);
        }
        if let Some(exceptions) = &self.exceptions {
            exceptions.format_text(&mut out);
        }
        if let Some(why) = &self.why {
            out.push('\n');
            why.format_text(&mut out);
        }

        out
    }

    /// Formats the report as stable, deterministic, pretty-printed JSON via `serde_json`.
    pub fn format_json(&self) -> String {
        crate::explain::report_json(self, &self.hierarchy)
    }
}

fn plural<'a>(count: usize, singular: &'a str, plural: &'a str) -> &'a str {
    if count == 1 { singular } else { plural }
}

fn format_missing_classes(out: &mut String, missing: &[MissingClassReport]) {
    for entry in missing {
        let _ = writeln!(
            out,
            "  {} ({} {}, {} {}, {} {}):",
            entry.class,
            entry.program_classes,
            plural(entry.program_classes, "class", "classes"),
            entry.program_methods,
            plural(entry.program_methods, "method", "methods"),
            entry.referenced_by.len(),
            plural(entry.referenced_by.len(), "site", "sites"),
        );
        if entry.direct_references > 0 {
            let _ = writeln!(
                out,
                "    direct class references (new/checkcast/class literal): {}",
                entry.direct_references
            );
        }
        if !entry.members.is_empty() {
            out.push_str("    referenced members:\n");
            for m in &entry.members {
                let _ = writeln!(
                    out,
                    "      - {} ({} {}, {} {}, {} {})",
                    m.member,
                    m.program_classes,
                    plural(m.program_classes, "class", "classes"),
                    m.program_methods,
                    plural(m.program_methods, "method", "methods"),
                    m.occurrences,
                    plural(m.occurrences, "site", "sites"),
                );
            }
        }
        out.push_str("    referenced by:\n");
        for loc in &entry.referenced_by {
            let _ = writeln!(out, "      - {loc}");
        }
    }
}

fn format_class_reports(
    out: &mut String,
    classes: &[ClassReport],
    parents: &crate::explain::Parents,
) {
    for cls in classes {
        let _ = writeln!(
            out,
            "  {} ({}/{} methods clean)",
            cls.class, cls.methods_clean, cls.methods_total
        );
        let mut any_method_findings = false;
        for m in &cls.methods {
            if m.findings.is_empty() {
                continue;
            }
            any_method_findings = true;
            // A step of the library with no name is given as its class.
            let method = if m.name.is_empty() {
                cls.class.clone()
            } else {
                format!("{}{}", m.name, m.descriptor)
            };
            if m.partially_analyzed {
                let _ = writeln!(
                    out,
                    "    {method}: [checking stopped at the first unsupported operation]"
                );
            } else {
                let _ = writeln!(out, "    {method}:");
            }
            for f in &m.findings {
                let _ = writeln!(out, "      {}", crate::explain::format_finding(f, parents));
            }
        }
        if !any_method_findings {
            out.push_str("    (no findings)\n");
        }
    }
}

#[cfg(test)]
mod tests {
    use brolga_frontend::CallKind;

    use super::*;

    fn mk_method(name: &str, desc: &str, partial: bool) -> CheckedMethodInfo {
        CheckedMethodInfo {
            name: name.to_owned(),
            descriptor: desc.to_owned(),
            symbol: format!("sym_{name}"),
            partially_analyzed: partial,
        }
    }

    fn mk_finding(
        class: &str,
        method: &str,
        desc: &str,
        pc: u32,
        line: Option<u32>,
        kind: FindingKind,
    ) -> Finding {
        Finding::unsupported(
            kind,
            FindingLocation {
                class: class.to_owned(),
                method_name: method.to_owned(),
                method_descriptor: desc.to_owned(),
                bytecode_offset: Some(pc),
                line,
            },
        )
    }

    #[test]
    fn report_ranks_members_separates_jdk_from_third_party_and_serializes_json() {
        let checked = vec![
            CheckedClassInfo {
                name: "app/Alpha".to_owned(),
                methods: vec![
                    mk_method("m1", "()V", false),
                    mk_method("m2", "()V", false),
                    mk_method("clean", "()V", false),
                ],
            },
            CheckedClassInfo {
                name: "app/Beta".to_owned(),
                methods: vec![mk_method("b1", "()V", true)],
            },
            CheckedClassInfo {
                name: "app/Clean".to_owned(),
                methods: vec![mk_method("ok", "()V", false)],
            },
            CheckedClassInfo {
                name: "java/util/Broken".to_owned(),
                methods: vec![mk_method("bad", "()V", false)],
            },
            CheckedClassInfo {
                name: "java/util/Good".to_owned(),
                methods: vec![mk_method("ok", "()V", false)],
            },
        ];

        let math_abs = FindingKind::UnresolvedMethod {
            call_kind: CallKind::Static,
            owner: "java/lang/Math".to_owned(),
            name: "abs".to_owned(),
            descriptor: "(I)I".to_owned(),
            missing_class: Some("java/lang/Math".to_owned()),
        };
        let math_max = FindingKind::UnresolvedMethod {
            call_kind: CallKind::Static,
            owner: "java/lang/Math".to_owned(),
            name: "max".to_owned(),
            descriptor: "(II)I".to_owned(),
            missing_class: Some("java/lang/Math".to_owned()),
        };
        let ext_direct = FindingKind::UnresolvedClass {
            class: "ext/Missing".to_owned(),
        };
        let ext_call = FindingKind::UnresolvedMethod {
            call_kind: CallKind::Virtual,
            owner: "ext/Missing".to_owned(),
            name: "readValue".to_owned(),
            descriptor: "()V".to_owned(),
            missing_class: Some("ext/Missing".to_owned()),
        };
        let stdlib_gap = FindingKind::UnresolvedField {
            owner: "java/lang/System".to_owned(),
            name: "err".to_owned(),
            descriptor: "Ljava/io/PrintStream;".to_owned(),
            is_static: true,
            missing_class: None,
        };

        let findings = vec![
            // Math.abs affects 2 program classes (Alpha, Beta), 2 methods -> rank #1.
            mk_finding("app/Alpha", "m1", "()V", 0, Some(10), math_abs.clone()),
            mk_finding("app/Beta", "b1", "()V", 4, Some(20), math_abs.clone()),
            // Math.max affects 1 program class (Alpha), 2 methods -> rank #2 (separate from abs!).
            mk_finding("app/Alpha", "m1", "()V", 6, Some(11), math_max.clone()),
            mk_finding("app/Alpha", "m2", "()V", 2, Some(15), math_max.clone()),
            // ext/Missing has 1 direct ref (Beta) and 1 member call (Alpha).
            mk_finding("app/Alpha", "m2", "()V", 8, Some(16), ext_call.clone()),
            mk_finding("app/Beta", "b1", "()V", 10, Some(21), ext_direct.clone()),
            // Inside jstdlib: must stay out of program gaps and missing class groups.
            mk_finding(
                "java/util/Broken",
                "bad",
                "()V",
                0,
                None,
                stdlib_gap.clone(),
            ),
        ];

        let report = build_check_report(CheckScope::WholeInput, &checked, findings, |name| {
            if crate::explain::is_status_jdk_class(name) {
                ClassGroup::Stdlib
            } else {
                ClassGroup::Program
            }
        });

        assert_eq!(
            report.summary,
            CheckSummary {
                program_classes_clean: 1,
                program_classes_total: 3,
                program_methods_clean: 2,
                program_methods_total: 5,
                program_findings: 6,
                stdlib_classes_clean: 1,
                stdlib_classes_total: 2,
                stdlib_methods_clean: 1,
                stdlib_methods_total: 2,
                stdlib_findings: 1,
                missing_jdk_classes: 1,
                missing_dependencies: 1,
            }
        );

        // Ranked gaps stay at member granularity: Math.abs and Math.max are distinct entries.
        assert_eq!(
            report.ranked_gaps,
            vec![
                RankedGap {
                    category: FindingCategory::Unsupported,
                    kind: math_abs,
                    program_classes: 2,
                    program_methods: 2,
                    occurrences: 2,
                },
                RankedGap {
                    category: FindingCategory::Unsupported,
                    kind: math_max,
                    program_classes: 1,
                    program_methods: 2,
                    occurrences: 2,
                },
                RankedGap {
                    category: FindingCategory::Unsupported,
                    kind: ext_direct,
                    program_classes: 1,
                    program_methods: 1,
                    occurrences: 1,
                },
                RankedGap {
                    category: FindingCategory::Unsupported,
                    kind: ext_call,
                    program_classes: 1,
                    program_methods: 1,
                    occurrences: 1,
                },
            ]
        );

        // Missing JDK class groups both Math.abs and Math.max under java/lang/Math.
        assert_eq!(report.missing_jdk_classes.len(), 1);
        let jdk_math = &report.missing_jdk_classes[0];
        assert_eq!(jdk_math.class, "java/lang/Math");
        assert_eq!(jdk_math.program_classes, 2);
        assert_eq!(jdk_math.program_methods, 3);
        assert_eq!(jdk_math.direct_references, 0);
        assert_eq!(jdk_math.members.len(), 2);
        assert_eq!(jdk_math.members[0].program_classes, 2);
        assert_eq!(jdk_math.members[1].program_methods, 2);

        // Missing third-party class groups direct ref + member ref under ext/Missing.
        assert_eq!(report.missing_dependencies.len(), 1);
        let ext = &report.missing_dependencies[0];
        assert_eq!(ext.class, "ext/Missing");
        assert_eq!(ext.program_classes, 2);
        assert_eq!(ext.program_methods, 2);
        assert_eq!(ext.direct_references, 1);
        assert_eq!(ext.members.len(), 1);

        assert_eq!(report.stdlib_issues.len(), 1);
        assert_eq!(report.stdlib_issues[0].class, "java/util/Broken");
        assert_eq!(
            report.stdlib_issues[0].methods[0].findings[0].kind,
            stdlib_gap
        );

        let text = report.format_text();
        assert!(text.contains("Missing JDK classes: 1 unresolved class"));
        assert!(text.contains("Missing class-path dependencies: 1 unresolved class"));
        assert!(text.contains("\nMissing JDK classes:\n"));
        assert!(text.contains("\nMissing class-path dependencies:\n"));
        assert!(text.contains("static java/lang/Math.abs(I)I"));
        assert!(text.contains("static java/lang/Math.max(II)I"));

        let json_str = report.format_json();
        let parsed: serde_json::Value =
            serde_json::from_str(&json_str).expect("serde_json must parse format_json output");
        assert_eq!(parsed["schema_version"], CHECK_JSON_SCHEMA_VERSION);
        assert_eq!(parsed["summary"]["missing_jdk_classes"], 1);
        assert_eq!(parsed["summary"]["missing_dependencies"], 1);
        assert_eq!(parsed["missing_jdk_classes"][0]["class"], "java/lang/Math");
        assert_eq!(
            parsed["missing_jdk_classes"][0]["members"]
                .as_array()
                .unwrap()
                .len(),
            2
        );
        assert_eq!(parsed["missing_dependencies"][0]["class"], "ext/Missing");
        assert_eq!(parsed["missing_dependencies"][0]["direct_references"], 1);
        assert_eq!(parsed["ranked_gaps"][0]["kind"]["type"], "UnresolvedMethod");
        assert_eq!(
            parsed["ranked_gaps"][0]["kind"]["missing_class"],
            "java/lang/Math"
        );
    }
}
