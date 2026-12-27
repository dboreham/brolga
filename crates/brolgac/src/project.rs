//! The project file, `brolga.toml`. It holds the settings that change what a program does
//! (record 0017). The command line may override each one, and the build reports every override.

use std::{
    fmt,
    path::{Component, Path, PathBuf},
};

use serde::{Deserialize, Serialize};

use crate::{
    codegen::TargetCpu,
    lowering::{Assertions, Limits, ProgramSettings},
    platform::{self, Target},
    resources::ResourceSelection,
};

pub const FILE_NAME: &str = "brolga.toml";

/// The data object that holds a binary's settings record, in a section the platform names.
pub const RECORD_SYMBOL: &str = "brolga_project_settings";

/// The project settings, each as written in the file or on the command line.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields, rename_all = "kebab-case")]
pub struct ProgramTable {
    /// The class whose `main` runs, as `pkg.Name` or `pkg/Name`.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub main: Option<String>,
    /// Class folders and jars, searched in order.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub classpath: Option<Vec<String>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub resources: Option<ResourceSelection>,
    /// Whether `assert` runs in every class outside `java.*`.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub assertions: Option<bool>,
    /// The maximum heap, in `-Xmx` syntax.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub max_heap: Option<String>,
    /// The stack size, in `-Xss` syntax.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub stack_size: Option<String>,
}

#[derive(Deserialize, Default)]
#[serde(deny_unknown_fields)]
struct FileContents {
    #[serde(default)]
    program: ProgramTable,
}

/// One project setting, named by its key in `[program]`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "kebab-case")]
pub enum ProjectSetting {
    Main,
    Classpath,
    Resources,
    Assertions,
    MaxHeap,
    StackSize,
}

impl ProjectSetting {
    pub const ALL: [ProjectSetting; 6] = [
        ProjectSetting::Main,
        ProjectSetting::Classpath,
        ProjectSetting::Resources,
        ProjectSetting::Assertions,
        ProjectSetting::MaxHeap,
        ProjectSetting::StackSize,
    ];

    pub fn key(self) -> &'static str {
        match self {
            ProjectSetting::Main => "main",
            ProjectSetting::Classpath => "classpath",
            ProjectSetting::Resources => "resources",
            ProjectSetting::Assertions => "assertions",
            ProjectSetting::MaxHeap => "max-heap",
            ProjectSetting::StackSize => "stack-size",
        }
    }

    /// Whether the setting picks which program is built. The others change how it behaves.
    pub fn selects_program(self) -> bool {
        match self {
            ProjectSetting::Main | ProjectSetting::Classpath => true,
            ProjectSetting::Resources
            | ProjectSetting::Assertions
            | ProjectSetting::MaxHeap
            | ProjectSetting::StackSize => false,
        }
    }
}

/// A setting the command line gives a value the file does not.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "kebab-case")]
pub struct Override {
    pub setting: ProjectSetting,
    /// The file's value, or `None` when the file does not set it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub file: Option<toml::Value>,
    pub command_line: toml::Value,
}

impl Override {
    /// The override as the settings record holds it, with class path entries as
    /// `recorded_entry` gives them.
    fn recorded(&self) -> Override {
        let value = |v: &toml::Value| match self.setting {
            ProjectSetting::Classpath => {
                let toml::Value::Array(entries) = v else {
                    panic!("a class path is an array: {v}");
                };
                let recorded = entries.iter().map(|e| {
                    let toml::Value::String(e) = e else {
                        panic!("a class path entry is a string: {e}");
                    };
                    toml::Value::String(recorded_entry(e))
                });
                toml::Value::Array(recorded.collect())
            }
            _ => v.clone(),
        };
        Override {
            setting: self.setting,
            file: self.file.as_ref().map(value),
            command_line: value(&self.command_line),
        }
    }
}

/// A class path entry as the settings record holds it: as written when it stays below the
/// folder it is relative to, otherwise only its last component. An absolute path, or one that
/// climbs with `..`, would put the build machine's folders, often a user name, in the binary.
/// An entry with no file name, such as `..` or `/`, holds no folder name, so its last named
/// component stands for it, or the entry as written when it has none. The result is never empty.
fn recorded_entry(entry: &str) -> String {
    let path = Path::new(entry);
    let local = path
        .components()
        .all(|c| matches!(c, Component::Normal(_) | Component::CurDir));
    if local {
        return entry.to_owned();
    }
    let last_name = path.components().rev().find_map(|c| match c {
        Component::Normal(name) => Some(name),
        _ => None,
    });
    match last_name {
        Some(name) => name.to_string_lossy().into_owned(),
        None => entry.to_owned(),
    }
}

impl fmt::Display for Override {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "{} = {} from the command line, ",
            self.setting.key(),
            self.command_line
        )?;
        match &self.file {
            Some(value) => write!(f, "{FILE_NAME} says {value}"),
            None => write!(f, "{FILE_NAME} does not set it"),
        }
    }
}

#[derive(Debug, thiserror::Error)]
pub enum ProjectError {
    #[error("cannot read {}: {source}", path.display())]
    Read {
        path: PathBuf,
        source: std::io::Error,
    },
    #[error("{}: {message}", path.display())]
    Invalid { path: PathBuf, message: String },
    #[error("{key} = {value:?} is not a size")]
    Size { key: &'static str, value: String },
    #[error("max-heap needs a size above 0")]
    ZeroHeap,
    #[error("{} has no settings record (section {section})", path.display())]
    NoRecord {
        path: PathBuf,
        section: &'static str,
    },
    #[error("cannot search {} for {FILE_NAME}: {source}", folder.display())]
    Search {
        folder: PathBuf,
        source: std::io::Error,
    },
}

/// The project file for a build started in `dir`: the first `brolga.toml` in `dir` or a parent.
/// The search stops after a directory holding `.git`, a folder or the file a worktree or
/// submodule has, so a file above the repository never applies. A folder that cannot be searched
/// is an error, because the file may be in it and the build would otherwise run with other
/// settings.
pub fn discover(dir: &Path) -> Result<Option<PathBuf>, ProjectError> {
    // Whether `path` exists, where only "not found" means no.
    let exists = |folder: &Path, path: &Path| match std::fs::metadata(path) {
        Ok(metadata) => Ok(Some(metadata)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(source) => Err(ProjectError::Search {
            folder: folder.to_owned(),
            source,
        }),
    };
    for d in dir.ancestors() {
        let candidate = d.join(FILE_NAME);
        if exists(d, &candidate)?.is_some_and(|m| m.is_file()) {
            return Ok(Some(candidate));
        }
        if exists(d, &d.join(".git"))?.is_some() {
            return Ok(None);
        }
    }
    Ok(None)
}

/// Reads the `[program]` table of a project file.
pub fn load(path: &Path) -> Result<ProgramTable, ProjectError> {
    let text = std::fs::read_to_string(path).map_err(|source| ProjectError::Read {
        path: path.to_owned(),
        source,
    })?;
    let contents: FileContents = toml::from_str(&text).map_err(|e| ProjectError::Invalid {
        path: path.to_owned(),
        message: e.message().to_owned(),
    })?;
    Ok(contents.program)
}

/// The settings a build uses: the file's, with the command line's on top.
#[derive(Debug, Clone)]
pub struct Project {
    /// The project file, if one applies.
    pub file: Option<PathBuf>,
    /// Every setting given anywhere, as written.
    pub table: ProgramTable,
    /// Settings the command line changes from the file's, in `ProjectSetting::ALL` order.
    /// Empty without a file, since nothing is overridden.
    pub overrides: Vec<Override>,
    /// Whether the file gave the class path, whose entries are then relative to its folder.
    classpath_from_file: bool,
}

/// Each setting `table` gives, by key.
fn as_toml(table: &ProgramTable) -> toml::Table {
    toml::Table::try_from(table).expect("a program table serializes")
}

impl Project {
    /// Puts `command_line` over `file`, the file's path and its table.
    pub fn resolve(file: Option<(PathBuf, ProgramTable)>, command_line: &ProgramTable) -> Self {
        let (path, file_table) =
            file.map_or((None, ProgramTable::default()), |(p, t)| (Some(p), t));
        let from_file = as_toml(&file_table);
        let from_command_line = as_toml(command_line);
        let mut merged = from_file.clone();
        let mut overrides = Vec::new();
        for setting in ProjectSetting::ALL {
            let Some(value) = from_command_line.get(setting.key()) else {
                continue;
            };
            let file_value = from_file.get(setting.key());
            if path.is_some() && file_value != Some(value) {
                overrides.push(Override {
                    setting,
                    file: file_value.cloned(),
                    command_line: value.clone(),
                });
            }
            merged.insert(setting.key().to_owned(), value.clone());
        }
        Project {
            classpath_from_file: file_table.classpath.is_some() && command_line.classpath.is_none(),
            file: path,
            table: merged
                .try_into()
                .expect("merged program tables deserialize"),
            overrides,
        }
    }

    /// The class path the file gives, each entry relative to the file's folder.
    pub fn file_classpath(&self) -> Option<Vec<PathBuf>> {
        if !self.classpath_from_file {
            return None;
        }
        let dir = self
            .file
            .as_deref()
            .and_then(Path::parent)
            .expect("a class path from the file has a file");
        let entries = self
            .table
            .classpath
            .as_ref()
            .expect("the file gives a class path");
        Some(entries.iter().map(|e| dir.join(e)).collect())
    }

    pub fn resources(&self) -> ResourceSelection {
        self.table
            .resources
            .unwrap_or(ResourceSelection::Referenced)
    }

    /// The assertions and limits the program runs with.
    pub fn program_settings(&self) -> Result<ProgramSettings, ProjectError> {
        let size = |key: &'static str, text: &Option<String>| {
            text.as_deref()
                .map(|t| {
                    brolga_rt::limits::parse_size(t).ok_or_else(|| ProjectError::Size {
                        key,
                        value: t.to_owned(),
                    })
                })
                .transpose()
        };
        let max_heap = size("max-heap", &self.table.max_heap)?;
        if max_heap == Some(0) {
            return Err(ProjectError::ZeroHeap);
        }
        let stack_size = size("stack-size", &self.table.stack_size)?.filter(|&b| b > 0);
        Ok(ProgramSettings {
            assertions: if self.table.assertions == Some(true) {
                Assertions::Enabled
            } else {
                Assertions::Disabled
            },
            limits: Limits {
                max_heap,
                stack_size,
            },
        })
    }

    /// The lines a build prints about where its settings came from. With a file, one per
    /// override. Without one, a single line listing the behaviour settings the command line
    /// gave, if any; `main` and `classpath` only pick the program, so every build gives them.
    pub fn report(&self) -> Vec<String> {
        if self.file.is_some() {
            return self.overrides.iter().map(ToString::to_string).collect();
        }
        let table = as_toml(&self.table);
        let given: Vec<String> = ProjectSetting::ALL
            .iter()
            .filter(|s| !s.selects_program())
            .filter_map(|s| table.get(s.key()).map(|v| format!("{} = {v}", s.key())))
            .collect();
        if given.is_empty() {
            return Vec::new();
        }
        vec![format!(
            "no {FILE_NAME}; from the command line: {}",
            given.join(", ")
        )]
    }

    /// The settings record a binary carries: the compiler version, whether a project file
    /// applied, the target and the CPU level the code needs, every setting as written with `main` as the build
    /// resolved it, and the overrides. A class path entry that is absolute or climbs out with `..` appears as its
    /// last component. So the record holds no time and no path of the machine that built it,
    /// and the same sources with the same settings carry the same bytes wherever they live.
    pub fn record(&self, main: Option<&str>, target: Target, target_cpu: TargetCpu) -> String {
        #[derive(Serialize)]
        #[serde(rename_all = "kebab-case")]
        struct Record<'a> {
            compiler: &'a str,
            project_file: bool,
            target: String,
            target_cpu: &'a str,
            program: ProgramTable,
            #[serde(skip_serializing_if = "<[Override]>::is_empty")]
            overrides: &'a [Override],
        }
        let mut program = self.table.clone();
        if let Some(main) = main {
            program.main = Some(main.to_owned());
        }
        program.classpath = program
            .classpath
            .map(|entries| entries.iter().map(|e| recorded_entry(e)).collect());
        let overrides: Vec<Override> = self.overrides.iter().map(Override::recorded).collect();
        toml::to_string(&Record {
            compiler: concat!("brolgac ", env!("CARGO_PKG_VERSION")),
            project_file: self.file.is_some(),
            target: target.name(),
            target_cpu: target_cpu.name(),
            program,
            overrides: &overrides,
        })
        .expect("a settings record serializes")
    }
}

/// The settings record of the binary at `path`.
pub fn read_record(path: &Path) -> Result<String, ProjectError> {
    use object::{Object, ObjectSection};

    let bytes = std::fs::read(path).map_err(|source| ProjectError::Read {
        path: path.to_owned(),
        source,
    })?;
    let invalid = |message: String| ProjectError::Invalid {
        path: path.to_owned(),
        message,
    };
    let file = object::File::parse(&*bytes).map_err(|e| invalid(e.to_string()))?;
    let name = platform::of_binary(file.format())
        .ok_or_else(|| invalid("not a Linux, macOS or Windows binary".to_owned()))?
        .settings_section();
    let section = file
        .section_by_name(name)
        .ok_or_else(|| ProjectError::NoRecord {
            path: path.to_owned(),
            section: name,
        })?;
    let data = section.data().map_err(|e| invalid(e.to_string()))?;
    String::from_utf8(data.to_vec()).map_err(|e| invalid(e.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn table(text: &str) -> Result<ProgramTable, String> {
        toml::from_str::<FileContents>(text)
            .map(|c| c.program)
            .map_err(|e| e.message().to_owned())
    }

    #[test]
    fn a_file_reads_every_setting() {
        let t = table(
            r#"
            [program]
            main = "com.example.Main"
            classpath = ["build/classes", "lib/json.jar"]
            resources = "all"
            assertions = true
            max-heap = "512m"
            stack-size = "2m"
            "#,
        )
        .unwrap();
        let project = Project::resolve(Some(("p/brolga.toml".into(), t)), &ProgramTable::default());
        assert!(project.overrides.is_empty());
        assert_eq!(project.resources(), ResourceSelection::All);
        let settings = project.program_settings().unwrap();
        assert_eq!(settings.assertions, Assertions::Enabled);
        assert_eq!(settings.limits.max_heap, Some(512 << 20));
        assert_eq!(settings.limits.stack_size, Some(2 << 20));
        assert_eq!(
            project.file_classpath().unwrap(),
            [
                PathBuf::from("p/build/classes"),
                PathBuf::from("p/lib/json.jar")
            ]
        );
    }

    #[test]
    fn unknown_keys_and_build_settings_are_refused() {
        assert!(
            table("[program]\nmian = \"Foo\"\n")
                .unwrap_err()
                .contains("mian")
        );
        assert!(
            table("[program]\nopt-java = \"off\"\n")
                .unwrap_err()
                .contains("opt-java")
        );
        assert!(
            table("[build]\nopt-java = \"off\"\n")
                .unwrap_err()
                .contains("build")
        );
        assert!(table("[program]\nassertions = \"yes\"\n").is_err());
    }

    #[test]
    fn with_no_file_every_setting_is_the_default() {
        let project = Project::resolve(None, &ProgramTable::default());
        assert_eq!(
            project.program_settings().unwrap(),
            ProgramSettings::default()
        );
        assert_eq!(project.resources(), ResourceSelection::Referenced);
        assert!(project.report().is_empty());
        assert!(project.file_classpath().is_none());
    }

    #[test]
    fn the_command_line_overrides_and_each_override_is_reported() {
        let file =
            table("[program]\nmain = \"Foo\"\nassertions = false\nclasspath = [\"a\"]\n").unwrap();
        let cli = ProgramTable {
            main: Some("Foo".into()),
            assertions: Some(true),
            max_heap: Some("64m".into()),
            classpath: Some(vec!["/abs/b".into()]),
            ..Default::default()
        };
        let project = Project::resolve(Some(("brolga.toml".into(), file)), &cli);
        assert_eq!(
            project.report(),
            [
                "classpath = [\"/abs/b\"] from the command line, brolga.toml says [\"a\"]",
                "assertions = true from the command line, brolga.toml says false",
                "max-heap = \"64m\" from the command line, brolga.toml does not set it",
            ]
        );
        assert!(
            project.file_classpath().is_none(),
            "the command line's class path wins"
        );
        let other_main = ProgramTable {
            main: Some("Bar".into()),
            ..Default::default()
        };
        let file = table("[program]\nmain = \"Foo\"\n").unwrap();
        assert_eq!(
            Project::resolve(Some(("brolga.toml".into(), file)), &other_main).report(),
            ["main = \"Bar\" from the command line, brolga.toml says \"Foo\""]
        );
        assert_eq!(
            project.program_settings().unwrap().assertions,
            Assertions::Enabled
        );
    }

    #[test]
    fn without_a_file_the_command_line_is_one_line() {
        let program = ProgramTable {
            main: Some("Foo".into()),
            classpath: Some(vec!["build".into()]),
            ..Default::default()
        };
        assert!(
            Project::resolve(None, &program).report().is_empty(),
            "main and classpath alone print nothing"
        );
        let cli = ProgramTable {
            assertions: Some(true),
            max_heap: Some("1g".into()),
            ..program
        };
        let project = Project::resolve(None, &cli);
        assert_eq!(
            project.report(),
            ["no brolga.toml; from the command line: assertions = true, max-heap = \"1g\""]
        );
        assert!(
            project.overrides.is_empty(),
            "nothing is overridden without a file"
        );
        assert!(
            !project
                .record(None, Target::Host, TargetCpu::Baseline)
                .contains("overrides")
        );
    }

    #[test]
    fn sizes_are_checked_like_the_flags() {
        let bad = |t: &str| {
            Project::resolve(
                Some(("brolga.toml".into(), table(t).unwrap())),
                &ProgramTable::default(),
            )
            .program_settings()
        };
        assert!(matches!(
            bad("[program]\nmax-heap = \"lots\"\n"),
            Err(ProjectError::Size { .. })
        ));
        assert!(matches!(
            bad("[program]\nmax-heap = \"0\"\n"),
            Err(ProjectError::ZeroHeap)
        ));
        assert_eq!(
            bad("[program]\nstack-size = \"0\"\n")
                .unwrap()
                .limits
                .stack_size,
            None
        );
    }

    #[test]
    fn the_record_is_the_same_bytes_for_the_same_settings() {
        let file = table("[program]\nclasspath = [\"build\"]\nmax-heap = \"1g\"\n").unwrap();
        let cli = ProgramTable {
            assertions: Some(true),
            ..Default::default()
        };
        let a = Project::resolve(Some(("/x/brolga.toml".into(), file.clone())), &cli).record(
            Some("Foo"),
            Target::Host,
            TargetCpu::Baseline,
        );
        let b = Project::resolve(Some(("/y/brolga.toml".into(), file)), &cli).record(
            Some("Foo"),
            Target::Host,
            TargetCpu::Baseline,
        );
        assert_eq!(a, b, "the record holds no path of the file itself");
        assert!(
            !a.contains("/x") && a.contains("classpath = [\"build\"]"),
            "{a}"
        );
        assert!(a.contains("main = \"Foo\""), "{a}");
        assert!(a.contains("[[overrides]]"), "{a}");
    }

    #[test]
    fn the_record_names_the_target() {
        let project = Project::resolve(None, &ProgramTable::default());
        for &target in Target::all() {
            let record = project.record(None, target, TargetCpu::Baseline);
            assert!(
                record.contains(&format!("target = \"{}\"", target.name())),
                "{record}"
            );
        }
    }

    #[test]
    fn the_record_names_the_cpu_level() {
        let project = Project::resolve(None, &ProgramTable::default());
        let baseline = if cfg!(target_arch = "x86_64") {
            "x86-64-v2"
        } else {
            "armv8.0-a"
        };
        assert!(
            project
                .record(None, Target::Host, TargetCpu::Baseline)
                .contains(&format!("target-cpu = \"{baseline}\"")),
        );
        assert!(
            project
                .record(None, Target::Host, TargetCpu::Native)
                .contains("target-cpu = \"native\""),
        );
    }

    #[test]
    fn the_record_names_an_outside_class_path_entry_by_its_last_component() {
        let file = table("[program]\nclasspath = [\"build\", \"../shared/lib.jar\"]\n").unwrap();
        let cli = ProgramTable {
            classpath: Some(vec!["/home/someone/app/build".into(), "./out".into()]),
            ..Default::default()
        };
        let record = Project::resolve(Some(("/x/brolga.toml".into(), file)), &cli).record(
            None,
            Target::Host,
            TargetCpu::Baseline,
        );
        assert!(
            record.contains("classpath = [\"build\", \"./out\"]"),
            "{record}"
        );
        assert!(
            record.contains("file = [\"build\", \"lib.jar\"]"),
            "{record}"
        );
        assert!(
            !record.contains("someone") && !record.contains("shared"),
            "{record}"
        );
        assert_eq!(recorded_entry("lib/../x.jar"), "x.jar");
    }

    #[test]
    fn the_record_never_holds_an_empty_class_path_entry() {
        for (entry, recorded) in [
            ("..", ".."),
            ("../..", "../.."),
            ("../", "../"),
            ("/", "/"),
            ("a/..", "a"),
            ("/home/someone/..", "someone"),
        ] {
            assert_eq!(recorded_entry(entry), recorded, "{entry}");
        }
    }

    #[test]
    fn discovery_walks_up_and_stops_at_git() {
        let root = tempfile::tempdir().unwrap();
        let repo = root.path().join("repo");
        let sub = repo.join("a/b");
        std::fs::create_dir_all(&sub).unwrap();
        std::fs::write(root.path().join(FILE_NAME), "").unwrap();
        assert_eq!(discover(&sub).unwrap(), Some(root.path().join(FILE_NAME)));

        // A worktree's `.git` is a file; it stops the search as a folder does.
        std::fs::write(repo.join(".git"), "gitdir: elsewhere").unwrap();
        assert_eq!(
            discover(&sub).unwrap(),
            None,
            "a file above the repository never applies"
        );

        std::fs::write(repo.join(FILE_NAME), "").unwrap();
        assert_eq!(discover(&sub).unwrap(), Some(repo.join(FILE_NAME)));
    }

    #[test]
    fn a_folder_that_cannot_be_searched_is_an_error_naming_it() {
        use std::os::unix::fs::PermissionsExt;

        let root = tempfile::tempdir().unwrap();
        let project = root.path().join("project");
        let sub = project.join("sub");
        std::fs::create_dir_all(&sub).unwrap();
        std::fs::write(project.join(FILE_NAME), "").unwrap();
        let mode = |bits| {
            std::fs::set_permissions(&project, std::fs::Permissions::from_mode(bits)).unwrap()
        };
        mode(0o000);
        // A user that ignores permissions, such as root, can still reach the file.
        let searchable = std::fs::metadata(sub.join(FILE_NAME)).is_ok();
        let found = discover(&sub);
        // Restore first, so the temporary folder can be removed even if an assertion fails.
        mode(0o755);
        if searchable {
            return;
        }
        match found {
            Err(ProjectError::Search { folder, source }) => {
                assert_eq!(folder, sub);
                assert_eq!(source.kind(), std::io::ErrorKind::PermissionDenied);
            }
            other => panic!("expected a search error, got {other:?}"),
        }
    }
}
