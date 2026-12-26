//! Which runtime entries can switch tasks, read from the compiled runtime.
//!
//! The runtime is built unoptimized, so no call is inlined away, and each section of its archive
//! that refers to another is an edge. A walk backwards from the stack switch finds everything
//! that reaches it. The walk ends at:
//!
//! - a function that stops its task for good, at once or after others run, and so never returns
//!   to its caller;
//! - the table of runtime specs and `Class`'s vtable, which hold entries' addresses and call
//!   none; the compiler follows dispatch through a vtable itself;
//! - `enum_constants_table`, which initializes an enum and so may wait for another task. The
//!   compiler counts that wait through the enum's initialization, for the entries the test names.
//!
//! A call through the scheduler's table, `JRT_TASK_PATHS`, or the poller's, `JRT_IO_PATHS`,
//! leaves no reference to its target. For each field whose function reaches the switch, the walk
//! adds the functions whose source calls through that field. A program that can register a hook
//! has `JRT_HOOK_TASK_PATHS` instead of the first, so its walk is a second one, and finds the
//! waits that switch only there.
//!
//! The walk cannot see any other indirect call, a switch compiled in only without debug
//! assertions, or Java code the runtime calls back into, which `VIRTUAL_CALLBACKS` and
//! `ENUM_VALUES_CALLERS` list.

use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    path::{Path, PathBuf},
    process::Command,
};

use brolga_rt::MaySwitch;
use object::{
    Object, ObjectSection, ObjectSymbol, RelocationTarget, SectionIndex, SectionKind,
    SymbolSection, read::archive::ArchiveFile,
};

use crate::common::workspace_root;

/// The functions of `tasks.rs` that never return to their caller. `hooked_halt` lets the hooks
/// run before it stops its task.
const NEVER_RETURN: [&str; 3] = ["stop", "end_task", "hooked_halt"];

/// Whether `name` is a mapping symbol, such as `$x` or `$d`, with which aarch64 objects mark
/// where code and data start. It names no function or static.
fn is_mapping_symbol(name: &str) -> bool {
    matches!(name.split('.').next(), Some("$x" | "$d"))
}

/// The runtime as a graph of the archive's sections.
#[derive(Default)]
struct Archive {
    /// The nodes that refer to each node.
    referrers: Vec<Vec<usize>>,
    /// Every symbol a section defines, with its node.
    symbols: Vec<(String, usize)>,
}

impl Archive {
    fn read(bytes: &[u8]) -> Self {
        let archive = ArchiveFile::parse(bytes).expect("the runtime is an archive");
        let members: Vec<object::File<'_>> = archive
            .members()
            .map(|member| member.expect("an archive member reads"))
            .filter_map(|member| {
                let data = member.data(bytes).expect("an archive member reads");
                object::File::parse(data).ok()
            })
            .collect();
        let mut graph = Archive::default();
        let mut nodes: BTreeMap<(usize, usize), usize> = BTreeMap::new();
        for (m, file) in members.iter().enumerate() {
            for section in file.sections() {
                nodes.insert((m, section.index().0), graph.referrers.len());
                graph.referrers.push(Vec::new());
            }
        }
        let node = |m: usize, section: SectionIndex| nodes[&(m, section.0)];
        let mut globals: BTreeMap<&str, Vec<usize>> = BTreeMap::new();
        for (m, file) in members.iter().enumerate() {
            for symbol in file.symbols() {
                let SymbolSection::Section(section) = symbol.section() else {
                    continue;
                };
                let name = symbol.name().expect("a symbol has a UTF-8 name");
                if is_mapping_symbol(name) {
                    continue;
                }
                graph.symbols.push((name.to_owned(), node(m, section)));
                if symbol.is_global() {
                    globals.entry(name).or_default().push(node(m, section));
                }
            }
        }
        for (m, file) in members.iter().enumerate() {
            for section in file.sections() {
                // Unwind and debug tables refer to code without running it.
                if !matches!(
                    section.kind(),
                    SectionKind::Text
                        | SectionKind::Data
                        | SectionKind::ReadOnlyData
                        | SectionKind::ReadOnlyDataWithRel
                        | SectionKind::ReadOnlyString
                ) || section.name().is_ok_and(|n| n == ".eh_frame")
                {
                    continue;
                }
                let from = node(m, section.index());
                for (_, relocation) in section.relocations() {
                    match relocation.target() {
                        RelocationTarget::Section(to) => graph.referrers[node(m, to)].push(from),
                        RelocationTarget::Symbol(index) => {
                            let symbol = file
                                .symbol_by_index(index)
                                .expect("a relocation names a symbol");
                            match symbol.section() {
                                SymbolSection::Section(to) => {
                                    graph.referrers[node(m, to)].push(from);
                                }
                                _ => {
                                    let name = symbol.name().expect("a symbol has a UTF-8 name");
                                    for &to in globals.get(name).into_iter().flatten() {
                                        graph.referrers[to].push(from);
                                    }
                                }
                            }
                        }
                        _ => {}
                    }
                }
            }
        }
        graph
    }

    /// The nodes of the functions whose symbol `matches`, of which there is at least one.
    fn find(&self, what: &str, matches: impl Fn(&str) -> bool) -> Vec<usize> {
        let found: Vec<usize> = self
            .symbols
            .iter()
            .filter(|(name, _)| matches(name))
            .map(|&(_, node)| node)
            .collect();
        assert!(!found.is_empty(), "the runtime defines no {what}");
        found
    }

    /// The nodes of the function or static `name`: an exported one, or one at the top of
    /// `module`, a path such as `net::entries`, or of the crate's root when `None`.
    fn item(&self, module: Option<&str>, name: &str) -> Vec<usize> {
        if name.starts_with("jrt_") {
            return self.find(name, |symbol| symbol == name);
        }
        // Both of rustc's manglings spell a path as its parts, each behind its length. The
        // older one follows the path with a hash.
        let module: String = module
            .into_iter()
            .flat_map(|path| path.split("::"))
            .map(|part| format!("{}{part}", part.len()))
            .collect();
        let path = format!("9brolga_rt{module}{}{name}", name.len());
        // The newer one puts the types of a generic function behind its path.
        let is_generic = |head: &str| {
            head.strip_prefix("_RINv").is_some_and(|scopes| {
                let root = scopes.trim_start_matches("Nt");
                root.starts_with("Cs") && root.find('_') == Some(root.len() - 1)
            })
        };
        self.find(name, |symbol| {
            symbol.split_once(&path).is_some_and(|(head, rest)| {
                rest.is_empty() || rest.starts_with("17h") || is_generic(head)
            })
        })
    }

    /// The symbols that name the node `node`.
    fn names(&self, node: usize) -> impl Iterator<Item = &str> {
        self.symbols
            .iter()
            .filter(move |(name, at)| *at == node && !name.is_empty())
            .map(|(name, _)| name.as_str())
    }

    /// Marks `from` and everything that reaches it, without passing through `ends`.
    fn reach(&self, from: Vec<usize>, ends: &BTreeSet<usize>, reached: &mut [bool]) {
        let mut work = from;
        while let Some(node) = work.pop() {
            if ends.contains(&node) || std::mem::replace(&mut reached[node], true) {
                continue;
            }
            work.extend(&self.referrers[node]);
        }
    }
}

/// Builds the runtime with no optimization, and returns its archive.
fn unoptimized_runtime() -> PathBuf {
    let root = workspace_root();
    let target = std::env::var_os("CARGO_TARGET_DIR")
        .map_or_else(|| root.join("target"), PathBuf::from)
        .join("may-switch");
    // A run under a sanitizer sets flags of its own; the workspace's apply without them.
    let status = Command::new("cargo")
        .args([
            "build",
            "--profile",
            "dev",
            "-p",
            "brolga-rt",
            "--target-dir",
        ])
        .arg(&target)
        .env_remove("RUSTFLAGS")
        .env_remove("CARGO_ENCODED_RUSTFLAGS")
        .current_dir(&root)
        .status()
        .expect("failed to invoke cargo build -p brolga-rt");
    assert!(status.success(), "building the unoptimized runtime failed");
    target.join("debug").join("libbrolga_rt.a")
}

/// Every `.rs` file in `folder` and the folders in it.
fn source_files(folder: &Path, found: &mut Vec<PathBuf>) {
    for entry in fs::read_dir(folder).expect("the runtime's sources are a folder") {
        let path = entry.expect("a folder entry reads").path();
        if path.is_dir() {
            source_files(&path, found);
        } else if path.extension().is_some_and(|e| e == "rs") {
            found.push(path);
        }
    }
}

/// The files that a `path` attribute compiles as a module of another name, with that name.
fn renamed_modules(files: &[(PathBuf, String)]) -> BTreeMap<PathBuf, &str> {
    let mut renamed = BTreeMap::new();
    for (file, code) in files {
        let folder = file.parent().expect("a source file is in a folder");
        let mut paths = Vec::new();
        for line in code.lines() {
            if let Some((_, rest)) = line.split_once("path = \"") {
                let (path, _) = rest.split_once('"').expect("the path ends");
                paths.push(folder.join(path));
            } else if !line.starts_with("#[") {
                if let Some((_, name)) = line.split_once("mod ") {
                    let name = name.trim_end_matches([';', '{', ' ']);
                    renamed.extend(paths.drain(..).map(|path| (path, name)));
                }
                paths.clear();
            }
        }
    }
    renamed
}

/// Each of the runtime's source files, by module path, such as `net::entries`, without its unit
/// tests. The crate's root is `lib`.
fn sources() -> BTreeMap<String, String> {
    let folder = workspace_root().join("crates/brolga-rt/src");
    let mut paths = Vec::new();
    source_files(&folder, &mut paths);
    let files: Vec<(PathBuf, String)> = paths
        .into_iter()
        .map(|path| {
            let text = fs::read_to_string(&path).expect("a source file reads");
            let code = text
                .split("\n#[cfg(test)]\nmod tests {")
                .next()
                .expect("split yields the text before the tests")
                .lines()
                .filter(|line| !line.trim_start().starts_with("//"))
                .collect::<Vec<_>>()
                .join("\n");
            (path, code)
        })
        .collect();
    let renamed = renamed_modules(&files);
    let mut modules: BTreeMap<String, String> = BTreeMap::new();
    for (path, code) in &files {
        let relative = path
            .strip_prefix(&folder)
            .expect("a source file is in the sources")
            .with_extension("");
        let mut parts: Vec<&str> = relative
            .iter()
            .map(|part| part.to_str().expect("a source file has a UTF-8 name"))
            .collect();
        if parts.last() == Some(&"mod") {
            parts.pop();
        }
        if let Some(&name) = renamed.get(path) {
            *parts.last_mut().expect("a module has a name") = name;
        }
        // Files that one name stands for on different systems are read together.
        let module = modules.entry(parts.join("::")).or_default();
        module.push('\n');
        module.push_str(code);
    }
    modules
}

/// The name of the function a top-level line declares.
fn declared(line: &str) -> Option<&str> {
    if line.starts_with(' ') {
        return None;
    }
    let (_, rest) = line.split_once("fn ")?;
    rest.split(|c: char| !(c.is_alphanumeric() || c == '_'))
        .next()
}

/// The fields of the table `name`, a `kind` that `code` defines, each with the function it
/// holds. A field that holds none is left out, and a table held in a field gives its own.
fn table<'a>(code: &'a str, name: &str, kind: &str) -> Vec<(&'a str, &'a str)> {
    let (_, rest) = code
        .split_once(&format!("pub static {name}: {kind} = {kind} {{\n"))
        .expect("the module defines the table");
    let (body, _) = rest.split_once("\n};").expect("the table ends");
    body.lines()
        .flat_map(|line| {
            let entry = line.trim().trim_end_matches(',');
            match entry.split_once(" { ") {
                Some((_, inner)) => inner.trim_end_matches(" }").split(", ").collect(),
                None => vec![entry],
            }
        })
        .map(|entry| entry.split_once(": ").unwrap_or((entry, entry)))
        .filter(|&(field, value)| value != "None" && field != "reserved")
        .map(|(field, value)| {
            let some = value
                .strip_prefix("Some(")
                .and_then(|v| v.strip_suffix(')'));
            (field, some.unwrap_or(value))
        })
        .collect()
}

/// The functions, by module, whose source calls through the table's `field`. A field that is
/// read for a later call would hide that call, so it panics.
fn callers<'a>(sources: &'a BTreeMap<String, String>, field: &str) -> Vec<(&'a str, &'a str)> {
    let access = format!(".{field}");
    let mut found = Vec::new();
    for (module, code) in sources {
        let mut function = None;
        for line in code.lines() {
            function = declared(line).or(function);
            for (at, _) in line.match_indices(&access) {
                let after = &line[at + access.len()..];
                // A field of `self` is that struct's own, not a table's, and a name with type
                // arguments is a method's.
                if line[..at].ends_with("self")
                    || after.starts_with("::<")
                    || after.starts_with(|c: char| c.is_alphanumeric() || c == '_')
                {
                    continue;
                }
                // An optional field is called as `tasks.field.expect("…")(…)`.
                if after.starts_with(")(") || after.starts_with(".expect(") {
                    let function = function.expect("a call sits in a function");
                    found.push((module.as_str(), function));
                } else {
                    assert!(
                        after.starts_with('('),
                        "{module} reads the table's `{field}` without calling it: {line}"
                    );
                }
            }
        }
    }
    assert!(!found.is_empty(), "nothing calls through `{field}`");
    found
}

#[test]
fn mapping_symbols_are_told_from_names() {
    for name in ["$x", "$d", "$x.1", "$d.realdata"] {
        assert!(is_mapping_symbol(name), "{name} is a mapping symbol");
    }
    for name in ["jrt_enum_label", "_ZN9brolga_rt5tasks4stopE", "$xyz", "x"] {
        assert!(!is_mapping_symbol(name), "{name} names something");
    }
}

/// The runtime entries listed as [`MaySwitch::Yes`] are the ones that can switch tasks and
/// return, and in a program that can register a hook `SWITCHING_WAITS` are the only others. An
/// entry left out that can reach the switch would let compiled code keep what it read before the
/// call.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: the relocations are read from an ELF archive"
)]
fn runtime_entries_that_can_switch_are_listed() {
    let bytes = fs::read(unoptimized_runtime()).expect("the runtime archive reads");
    let archive = Archive::read(&bytes);
    let sources = sources();
    let tasks = &sources["tasks"];

    let mut ends: BTreeSet<usize> = ["runtime_fn_specs", "hook_entries", "CLASS_VTABLE"]
        .into_iter()
        .flat_map(|name| archive.item(None, name))
        .collect();
    let enum_lookup = archive.item(None, "enum_constants_table");
    let initializing: BTreeSet<&str> = enum_lookup
        .iter()
        .flat_map(|&node| &archive.referrers[node])
        .flat_map(|&from| archive.names(from))
        .collect();
    let counted: BTreeSet<&str> = brolga_rt::ENUM_VALUES_CALLERS
        .iter()
        .copied()
        // Compiled for `JavaEnumLabelOp`, whose initialization the compiler follows.
        .chain(["jrt_enum_label"])
        .collect();
    assert_eq!(
        initializing, counted,
        "the entries that initialize an enum, and those the compiler counts that for"
    );
    ends.extend(enum_lookup);
    for name in NEVER_RETURN {
        let declaration = tasks
            .lines()
            .find(|line| declared(line) == Some(name))
            .unwrap_or_else(|| panic!("tasks.rs declares `{name}`"));
        assert!(declaration.contains("-> !"), "`{name}` can return");
        ends.extend(archive.item(Some("tasks"), name));
    }

    let specs = brolga_rt::runtime_fn_specs();
    let mut listed: BTreeSet<&str> = specs
        .iter()
        .filter(|spec| spec.may_switch == MaySwitch::Yes)
        .map(|spec| spec.name)
        .collect();
    for (paths, waits) in [
        ("JRT_TASK_PATHS", &[][..]),
        ("JRT_HOOK_TASK_PATHS", &brolga_rt::shutdown::SWITCHING_WAITS),
    ] {
        listed.extend(waits);
        let reached = reaching_the_switch(&archive, &sources, paths, &ends);
        let can_switch: BTreeSet<&str> = specs
            .iter()
            .filter(|spec| {
                archive
                    .item(None, spec.name)
                    .iter()
                    .any(|&node| reached[node])
            })
            .map(|spec| spec.name)
            .collect();
        assert_eq!(
            listed, can_switch,
            "the entries listed as able to switch, and those the runtime shows can with {paths}"
        );
        // A hook entry switches on the same paths as the base it takes the place of.
        for entry in brolga_rt::hook_entries() {
            let switches = archive
                .item(None, entry.spec.name)
                .iter()
                .any(|&node| reached[node]);
            assert_eq!(
                switches,
                listed.contains(entry.base),
                "`{}` and `{}` switch alike",
                entry.spec.name,
                entry.base
            );
        }
    }
}

/// Which nodes reach the stack switch in a program whose task paths are the table `paths`.
fn reaching_the_switch(
    archive: &Archive,
    sources: &BTreeMap<String, String>,
    paths: &str,
    ends: &BTreeSet<usize>,
) -> Vec<bool> {
    let mut reached = vec![false; archive.referrers.len()];
    let switch = archive.find("stack switch", |symbol| symbol.contains("switch_stacks"));
    archive.reach(switch, ends, &mut reached);
    let tables = [
        ("tasks", paths, "Cooperative"),
        ("poller::paths", "JRT_IO_PATHS", "IoPaths"),
    ];
    let mut followed = BTreeSet::new();
    loop {
        let switching: Vec<(&str, &str)> = tables
            .into_iter()
            .flat_map(|(module, name, kind)| {
                table(&sources[module], name, kind)
                    .into_iter()
                    .map(move |(field, function)| (module, field, function))
            })
            .filter(|&(module, field, function)| {
                !followed.contains(&(module, field))
                    && archive
                        .item(Some(module), function)
                        .iter()
                        .any(|&node| reached[node])
            })
            .map(|(module, field, _)| (module, field))
            .collect();
        if switching.is_empty() {
            break;
        }
        for (table, field) in switching {
            followed.insert((table, field));
            for (module, function) in callers(sources, field) {
                // `lib.rs` is the crate's root.
                let module = (module != "lib").then_some(module);
                archive.reach(archive.item(module, function), ends, &mut reached);
            }
        }
    }
    reached
}
