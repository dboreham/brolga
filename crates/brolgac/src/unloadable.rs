//! Class path files that cannot supply the class their path names: broken, unreadable, at the
//! wrong path, of a version the compiler does not read, in a reserved package, on a circular
//! hierarchy or refused by the frontend's per-class checks. They are taken out of the program,
//! as a JVM never reads a class nothing asks for, and a build that asks for one names the file.

use std::{
    collections::BTreeSet,
    path::{Path, PathBuf},
};

use brolga_frontend::{
    ClassFacts, Finding, FindingKind, FindingLocation, FrontendError, UnusableReason,
    check_planned_code, is_library_class, newer_class_finding,
};
use ristretto_classfile::ClassFile;
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    check::CheckReport,
    classpath::{ClassEntry, Classpath},
};

/// The classes taken out of a class path, each with the finding a build reports if it needs one.
#[derive(Debug, Default)]
pub struct Unloadable {
    /// By the name the file's path gives the class, as `pkg/Name`.
    by_path: std::collections::BTreeMap<String, Finding>,
    /// The first file at another path that declares each name, for a class no path supplies.
    by_declared: FxHashMap<String, Finding>,
    /// The names whose file is a copy of a class that loads from its own path.
    copies: FxHashSet<String>,
}

fn at_class(class: &str, kind: FindingKind) -> Finding {
    Finding::unsupported(
        kind,
        FindingLocation {
            class: class.to_owned(),
            method_name: String::new(),
            method_descriptor: String::new(),
            bytecode_offset: None,
            line: None,
        },
    )
}

/// The file that holds class `name` of `source`, as `dir/pkg/Name.class` or `jar!pkg/Name.class`,
/// below `META-INF/versions/N/` for a versioned entry. A class file named by itself is its own
/// source.
fn file_of(source: &Path, version: Option<u32>, name: &str) -> String {
    if source.extension().is_some_and(|e| e == "class") && !source.is_dir() {
        return source.display().to_string();
    }
    let separator = if source.is_dir() { '/' } else { '!' };
    let folder = version.map_or_else(String::new, |n| format!("META-INF/versions/{n}/"));
    format!("{}{separator}{folder}{name}.class", source.display())
}

fn unusable(class: &str, file: String, reason: UnusableReason) -> Finding {
    at_class(
        class,
        FindingKind::UnusableClassFile {
            class: class.to_owned(),
            file,
            reason,
        },
    )
}

/// What the per-class checks say about one file.
enum Verdict {
    /// Loadable, with what the program needs to know about it.
    Loadable(Box<ClassFacts>),
    Refused(Finding),
    /// The file declares another name than its path gives.
    Misplaced(String),
}

fn judge(entry: &ClassEntry) -> Verdict {
    let name = entry.name.as_str();
    // A JVM never searches a class path for a reserved name, whatever the file holds.
    if is_library_class(name) {
        return Verdict::Refused(at_class(
            name,
            FindingKind::ReservedPackage {
                class: name.to_owned(),
            },
        ));
    }
    if let Some(mut finding) = newer_class_finding(&entry.bytes, name) {
        if let FindingKind::NewerClassFile { class, source, .. } = &mut finding.kind {
            name.clone_into(class);
            *source = Some(entry.source.display().to_string());
        }
        name.clone_into(&mut finding.location.class);
        return Verdict::Refused(finding);
    }
    let broken = |detail: String| {
        Verdict::Refused(unusable(
            name,
            file_of(&entry.source, entry.version, name),
            UnusableReason::Malformed { detail },
        ))
    };
    let class = match ClassFile::from_slice(&entry.bytes) {
        Ok(class) => class,
        Err(e) => return broken(e.to_string()),
    };
    let declared = match class.class_name() {
        Ok(declared) => declared.to_str_lossy().into_owned(),
        Err(e) => return broken(e.to_string()),
    };
    if declared != name {
        return Verdict::Misplaced(declared);
    }
    if class.version.is_preview() {
        return Verdict::Refused(at_class(
            name,
            FindingKind::PreviewClassFile {
                class: name.to_owned(),
                major: class.version.major(),
                minor: class.version.minor(),
            },
        ));
    }
    if let Err(e) = check_planned_code(&class) {
        return broken(e.to_string());
    }
    match ClassFacts::from_class_file(&class) {
        Ok(facts) => Verdict::Loadable(Box::new(facts)),
        Err(FrontendError::Unsupported(finding)) => Verdict::Refused(*finding),
        Err(e) => broken(e.to_string()),
    }
}

/// The indexes of the classes that are on a circle of supertypes, or below one. A supertype
/// that is not among `names` ends its chain.
fn circular(names: &[&str], facts: &[ClassFacts]) -> Vec<usize> {
    let index: FxHashMap<&str, usize> = names.iter().enumerate().map(|(i, n)| (*n, i)).collect();
    let mut waiting = vec![0usize; names.len()];
    let mut below: Vec<Vec<usize>> = vec![Vec::new(); names.len()];
    for (class, facts) in facts.iter().enumerate() {
        let info = &facts.info;
        for supertype in info.super_name.iter().chain(&info.interfaces) {
            if let Some(&up) = index.get(supertype.as_str()) {
                waiting[class] += 1;
                below[up].push(class);
            }
        }
    }
    let mut ready: Vec<usize> = (0..names.len()).filter(|&i| waiting[i] == 0).collect();
    while let Some(class) = ready.pop() {
        for &sub in &below[class] {
            waiting[sub] -= 1;
            if waiting[sub] == 0 {
                ready.push(sub);
            }
        }
    }
    (0..names.len()).filter(|&i| waiting[i] != 0).collect()
}

impl Unloadable {
    /// Takes every class that cannot be loaded out of `cp.classes`. Also returns the facts of
    /// those that stay, in their order, for the lift.
    pub fn take_from(cp: &mut Classpath) -> (Self, Vec<ClassFacts>) {
        let mut out = Self::default();
        for (name, source, version, detail) in cp.take_unreadable() {
            let finding = if is_library_class(&name) {
                at_class(
                    &name,
                    FindingKind::ReservedPackage {
                        class: name.clone(),
                    },
                )
            } else {
                let file = file_of(&source, version, &name);
                unusable(&name, file, UnusableReason::Unreadable { detail })
            };
            out.by_path.insert(name, finding);
        }
        let mut loadable = Vec::with_capacity(cp.classes.len());
        let mut facts = Vec::with_capacity(cp.classes.len());
        let mut misplaced = Vec::new();
        for entry in std::mem::take(&mut cp.classes) {
            match judge(&entry) {
                Verdict::Loadable(of_class) => {
                    loadable.push(entry);
                    facts.push(*of_class);
                }
                Verdict::Refused(finding) => {
                    out.by_path.insert(entry.name, finding);
                }
                Verdict::Misplaced(declared) => {
                    misplaced.push((entry.name.clone(), declared.clone()));
                    let reason = UnusableReason::Misplaced {
                        declares: declared.clone(),
                    };
                    let file = file_of(&entry.source, entry.version, &entry.name);
                    out.by_declared
                        .entry(declared.clone())
                        .or_insert_with(|| unusable(&declared, file.clone(), reason.clone()));
                    let finding = unusable(&entry.name, file, reason);
                    out.by_path.insert(entry.name, finding);
                }
            }
        }
        let names: Vec<&str> = loadable.iter().map(|c| c.name.as_str()).collect();
        let loads: FxHashSet<&str> = names.iter().copied().collect();
        out.copies = misplaced
            .into_iter()
            .filter(|(_, declared)| loads.contains(declared.as_str()))
            .map(|(name, _)| name)
            .collect();
        let on_circle: FxHashSet<usize> = circular(&names, &facts).into_iter().collect();
        let mut kept = Vec::with_capacity(facts.len());
        for (index, (entry, of_class)) in loadable.into_iter().zip(facts).enumerate() {
            if on_circle.contains(&index) {
                let class = entry.name.clone();
                let finding = at_class(
                    &class,
                    FindingKind::CircularHierarchy {
                        class: class.clone(),
                    },
                );
                out.by_path.insert(class, finding);
            } else {
                cp.classes.push(entry);
                kept.push(of_class);
            }
        }
        (out, kept)
    }

    /// Why `class` (`pkg/Name`) cannot be loaded, when a file on the class path says why.
    pub fn finding(&self, class: &str) -> Option<&Finding> {
        self.by_path
            .get(class)
            .or_else(|| self.by_declared.get(class))
    }

    /// Whether every file could be loaded.
    pub fn is_empty(&self) -> bool {
        self.by_path.is_empty()
    }

    /// The names whose own path holds a file that cannot be loaded and is not a copy of a class
    /// that loads, in name order. A search by name pattern, as for bundles, considers these.
    pub fn names(&self) -> impl Iterator<Item = &str> {
        self.by_path
            .keys()
            .filter(|name| !self.copies.contains(*name))
            .map(String::as_str)
    }

    /// Every file that would not load if asked for, in name order. A file at another path is
    /// left out: it is a copy, and no name leads to it.
    pub fn defects(&self) -> impl Iterator<Item = &Finding> {
        self.by_path.values().filter(|finding| {
            !matches!(
                finding.kind,
                FindingKind::UnusableClassFile {
                    reason: UnusableReason::Misplaced { .. },
                    ..
                }
            )
        })
    }

    /// Why each class that `report` finds missing cannot be loaded, once per class in name
    /// order, where a file says why.
    pub fn behind(&self, report: &CheckReport) -> Vec<Finding> {
        // Generated service and bundle classes are listed with the library's, so both groups
        // are read.
        let missing: BTreeSet<&str> = report
            .program_classes
            .iter()
            .chain(&report.stdlib_issues)
            .flat_map(|class| &class.methods)
            .flat_map(|method| &method.findings)
            .filter_map(|finding| finding.kind.missing_class())
            .collect();
        missing
            .iter()
            .filter_map(|class| self.finding(class))
            .cloned()
            .collect()
    }

    /// `findings` with each that only says a class is absent replaced by why its file could not
    /// be loaded, once per class and ahead of the rest.
    pub fn explain(&self, findings: &[Finding]) -> Vec<Finding> {
        let mut named: Vec<Finding> = Vec::new();
        let mut rest = Vec::new();
        let mut seen = FxHashSet::default();
        for finding in findings {
            match finding
                .kind
                .missing_class()
                .and_then(|class| Some((class, self.finding(class)?)))
            {
                Some((class, why)) => {
                    if seen.insert(class) {
                        named.push(why.clone());
                    }
                }
                None => rest.push(finding.clone()),
            }
        }
        named.extend(rest);
        named
    }
}

/// The status of a build that `finding` stops because a class path file cannot be loaded: 1 for
/// a file that is wrong in itself or out of bounds, as for any bad input, and `None` for the
/// other kinds, which count as unsupported uses.
pub fn input_status(finding: &Finding) -> Option<i32> {
    matches!(
        finding.kind,
        FindingKind::NewerClassFile { .. }
            | FindingKind::ReservedPackage { .. }
            | FindingKind::UnusableClassFile { .. }
    )
    .then_some(1)
}

/// Each unreadable class: the name its path gives, its folder or jar, the version folder of its
/// entry, and why.
pub(crate) type Unreadable = Vec<(String, PathBuf, Option<u32>, String)>;
