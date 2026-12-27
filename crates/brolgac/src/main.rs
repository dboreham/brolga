// A stream that cannot be written must not end the run with a panic, so every write goes
// through `write_to`.
#![warn(
    clippy::print_stdout,
    clippy::print_stderr,
    reason = "every write goes through `write_to`"
)]

use std::{
    collections::BTreeMap,
    env,
    ffi::OsString,
    fs,
    io::{self, Write},
    path::{Path, PathBuf},
    process,
};

mod cli;
mod jar_option;

use brolga_frontend::{ClassFacts, IndexedLibrary, KnownFacts, LibraryClasses};
use brolgac::unloadable::Unloadable;
use brolgac::{
    BuildOutcome, BuildReport, CHECK_JSON_SCHEMA_VERSION, CheckOutputFormat, CheckSections,
    ExceptionCheckScope, OptConfig, Phase, Retained, Symbols, TargetCpu, ThrowsQuery,
    check_program_bytes_with_stdlib, check_reachable_program_with_sections,
    check_throws_with_stdlib, compile_program_to_executable_retaining,
    platform::Target,
    project::{self, ProgramTable, Project},
    run_program_jit_with_resources,
};
use cli::{Arg, ArgParser, Choice, CliOption};

/// `println!` through [`write_to`]: `say!("the help", "{text}")`.
macro_rules! say {
    ($what:expr, $($arg:tt)*) => {
        write_to(Stream::Out($what), &format!("{}\n", format_args!($($arg)*)))
    };
}

/// `eprintln!` through [`write_to`], which ignores a standard error that cannot be written.
macro_rules! note {
    ($($arg:tt)*) => {
        write_to(Stream::Err, &format!("{}\n", format_args!($($arg)*)))
    };
}

/// A standard stream brolgac writes to. Standard output names what it carries, for the message
/// when it cannot be written.
#[derive(Clone, Copy)]
enum Stream {
    Out(&'static str),
    Err,
}

/// Writes `text` to `stream` and flushes it. Every write of this binary goes through here, so
/// that no stream that cannot be written ends the run with a panic.
///
/// On standard output, a reader that closed the pipe chose to stop reading: the rest is dropped
/// quietly and the run goes on to the status it would have had. Any other failure, such as a
/// full disk, ends the run with status 1 and one line on standard error. A failure on standard
/// error is ignored, and the run ends with its own status.
fn write_to(stream: Stream, text: &str) {
    match stream {
        Stream::Err => {
            let _ = io::stderr().write_all(text.as_bytes());
        }
        Stream::Out(what) => {
            let mut stdout = io::stdout().lock();
            match stdout
                .write_all(text.as_bytes())
                .and_then(|()| stdout.flush())
            {
                Ok(()) => {}
                Err(e) if e.kind() == io::ErrorKind::BrokenPipe => {}
                Err(e) => {
                    note!("brolgac: cannot write {what} to standard output: {e}");
                    process::exit(1);
                }
            }
        }
    }
}

/// Which project file a build reads.
enum ProjectChoice {
    /// The nearest `brolga.toml` from the current directory up.
    Discover,
    /// The file `--project` names.
    File(PathBuf),
    /// None, with `--no-project`.
    Ignore,
}

/// Exit status when compilation stops at a construct the compiler does not support.
const EXIT_UNSUPPORTED: i32 = 3;

fn usage() -> &'static str {
    "Usage: brolgac [-cp <classpath>] [<class file|folder|jar> ...] [--main=<class>] [-o <output>] [options]\n       brolgac -jar <jar file> [-o <output>] [options]\n       brolgac --explain [name] | --agents.md | --settings=<binary> | --build-stdlib=<dir> | --builtin-classes | --builtin-calls | --notices | --help | --version"
}

fn help() -> String {
    format!(
        "brolgac {}: compiles Java 25 class files to a native executable.\n\n{}\n
An option with a value takes `--name=value` or `--name value`; `-o`, `-cp` and `-jar` take
`-o value`.
A value that starts with `-` needs the `=` form.\n
Project file:
  Settings that change what the program does live in brolga.toml, under [program]: main,
  classpath, resources, assertions, max-heap and stack-size, each named as its option below.
  The build reads the nearest brolga.toml from the current directory up, stopping after a
  directory that holds .git. Paths in it are relative to its folder. Each of those options
  overrides the file, and so does what is named: class files, folders and jars replace
  classpath, and the Main-Class of a -jar jar, or a single named class file, replaces main. A build that writes a binary prints every override on stderr, and the
  binary records the settings it was built with; --check lists overrides in its JSON, and --run
  prints nothing about settings, since its output is the program's. Each key may be left out:
      [program]
      main = \"App\"
      classpath = [\"classes\", \"lib.jar\"]
      resources = \"referenced\"
      assertions = false
      max-heap = \"512m\"
      stack-size = \"2m\"
  --project=<file>     read this project file instead.
  --no-project         read no project file and print nothing about settings.

Inputs:
  -cp <path>, --classpath=<path>, --class-path=<path>
                       directories and .jar files separated by `:`, searched in order; the first
                       definition of a class wins. With one jar, its Main-Class is the default
                       --main. {DEFAULT_LIBRARY}
                       Jars and class files are untrusted: the compiler reads nothing outside
                       the class path from them and refuses archives that are malformed or past
                       its size limits. Changes to the class path, output or library folder by
                       another process during a compile are not guarded against.
                       An entry that is `*` or ends in `/*` stands for the .jar and .JAR files
                       in that folder, in name order, unless a file has that name. Quote it, so
                       that the shell leaves it alone.
  -jar <jar file>      as -cp with that one jar, whose manifest must name its Main-Class.
                       Cannot be combined with -cp or anything else named.
  <class file|folder|jar>
                       added to the class path after every -cp entry, so `brolgac classes`
                       builds what `brolgac -cp classes` builds, and the first definition of a
                       class still wins. A jar is told by its first bytes; a class file is taken
                       as it is. One class file, the only thing named beside any -cp, is the
                       default --main. --check without --main checks every method, unless brolga.toml
                       has a main, which the class file then replaces.
  --main=<class>       the class whose main method runs, as pkg.Name or pkg/Name.
  --stdlib=<dir>       a standard library folder built by --build-stdlib, used instead of the
                       one every build has; repeatable. The
                       compiler reads the folder's index and opens only the class files the
                       program reaches, each checked against the index, and stops if one is
                       missing or changed. An edit to a class file the program does not reach
                       is not seen. A folder without an index is refused.
  --resources=referenced|all
                       which class path resources the binary embeds for getResourceAsStream:
                       those a standard library lookup in reachable code names with a string
                       constant passed straight to it (the default), or all of them except
                       hidden ones (a component of the name or real path starting with `.`),
                       which need a lookup naming them. Every embedded resource is listed on
                       stderr.

Output:
  -o <file>            the executable (default a.out).
  --no-strip           keep the executable's symbol table, so gdb and perf can name its
                       functions. It is stripped by default, which makes it much smaller.
                       Never changes output.
  --runtime=<lib>      libbrolga_rt.a to link (default: {DEFAULT_RUNTIME}).
  --run                compile in memory and run now instead of writing a file. Arguments after
                       a `--` go to main, as after the class name in `java`:
                       brolgac -cp classes --main=App --run -- one two
                       The exit status is the program's. When -o would refuse the program,
                       nothing runs and the status is 3. A program can exit 3 itself, so read
                       stderr to tell the two apart.
  --explain [name]     explain a finding or feature; without a name, list names. LeftOut and
                       Differences list what is left out and what differs from a JVM.
  --check              report what would not compile, without compiling. With --main, the
                       exit status is 3 when -o would refuse the program, and 0 when it would
                       not, including when the only gaps are in code that cannot run. Without
                       --main there is no program to judge: a completed check lists every
                       method's gaps and exits 0. A refused class path, such as one with an
                       unreadable jar or a newer class file, exits 1. With or without --main,
                       any other finding that stops the check exits 3, even one for a preview
                       class that nothing uses.
    --perf             with --check and --main, also report where the program will be slow.
    --check-exceptions=immediate|transitive
                       with --check and --main, report unthrown declared checked exceptions and
                       unreachable catch handlers; `immediate` checks against declared callee
                       signatures (holds in any program), `transitive` adds closed-world facts
                       that hold only for this program.
    --throws=<method>  with --check and --main, print JSON exception sets for one method.
    --throws-all       with --check and --main, print JSON exception sets for all program methods.
                       Either exits 3 when -o would refuse the program, and 1 when the query
                       names no single method.

Findings:
  --format=text|json   how findings are printed. json prints one document on stdout: with
                       --check the check report, and for a build a report of every finding
                       the text form prints on stderr, in the order the build meets them. The
                       exit status does not change. Schema: docs/findings-json.md. Not with
                       --run or --dump-ir, whose output is on stdout.

Code generation:
  -ea, --enable-assertions
                       enable `assert` in every class whose name is outside java.*: the
                       program's classes and its libraries, as `java -ea`. Off by default, as
                       on the JVM. In brolga.toml: assertions = true.
  --max-heap=<size>    the most memory the heap may hold, unused parts and collector tables
                       included, as -Xmx. Code, stacks and native memory are outside it.
                       BROLGA_MAX_HEAP overrides it when the program runs. Without either, a
                       container's memory limit sets it, and otherwise there is none.
  --stack-size=<size>  the program's stack size, as -Xss (default the JVM's: 1m on x86-64,
                       2040k on aarch64). BROLGA_STACK_SIZE overrides it when the program runs.
  --opt-java=on|off    the Java-level optimizer (default on).
  --target=<target>    the machine and system the program is built for (default the ones
                       brolgac runs on). x86_64-pc-windows-gnu builds a Windows program on
                       Linux on x86-64, linked with MinGW-w64, and needs --runtime to name a
                       runtime built for Windows. --settings shows the target.
  --target-cpu=baseline|native
                       the CPU features the binary may use. baseline (the default) is
                       x86-64-v2 on x86-64, so the binary runs on any x86-64 CPU since about
                       2009, and armv8.0-a on aarch64, so it runs on any aarch64 CPU. native
                       uses every feature of the build machine, and the binary may stop with
                       an illegal instruction on another CPU. --settings shows the level. Never
                       changes output. --run always uses the build machine's features.
  --trap-proofs        check what the optimizer proved instead of trusting it: the null,
                       bounds and array store checks it removed, the target of each call it
                       devirtualized, that every allocated class is one reachability counted,
                       that every class whose initialization guard it removed is initialized
                       or being initialized, and that no method it proved never returns null
                       returns null. A failed
                       check aborts and names it. Costs time, never changes output. On by
                       default in a compiler built with debug assertions.

Options of `java`:
  A built program passes every argument to main, as java does after the class name. It reads
  JAVA_TOOL_OPTIONS when it starts: -Dname=value sets a system property, and -Xmx and -Xss set
  the heap and stack limits. A size built in with --max-heap or --stack-size wins over those,
  and BROLGA_MAX_HEAP and BROLGA_STACK_SIZE win over both. A flag that limits the heap from the
  machine's memory ends the program. Any other option ends it too, as an option the JVM does
  not know does, unless -XX:+IgnoreUnrecognizedVMOptions is in the variable, which skips each
  one and names it on stderr. For java's -ea, build with -ea.

Environment of a built program:
  BROLGA_GC_PAUSE_REPORT=<file>
                       at its end, write there the number of garbage collections, the longest
                       pause and the 99.9th percentile, in nanoseconds.

Diagnostics:
  --why=<class|package>
                       with -o, or with --check and --main, print a chain from the entry
                       point to the class, or to the nearest class of the package or its
                       subpackages, one step a line: how it was reached, from which
                       instruction, and what. Says when the program lacks the class or nothing
                       reaches it.
  --size-drivers, --size-drivers=<n>
                       with -o, list the n references (default 10) that alone bring in the
                       most generated code: removing one takes at least the bytes shown out
                       of the binary. The header gives all Java methods' bytes and .text.
  --opt-stats, --dump-ir, --timings
  --verify-codegen     check each function during code generation, and name one that is
                       malformed. Add it when reporting a compiler crash or a miscompiled
                       program. On by default in a compiler built with debug assertions.
                       Costs compile time, never changes output.
  -j <n>, --jobs=<n>   how many jobs the build may run at once; -j4 works too. The default is
                       one for each CPU the process may use, counting a container's limit, up
                       to 4. Under a limit on mapped memory (ulimit -v or -d) it is always 1.
                       Changes build time and memory, never what is built.
  --verify-each-pass   verify the IR after every optimizer pass, naming the pass that broke it.
                       On by default in a compiler built with debug assertions.
  -h, --help, --version
\nTools:
  --agents.md            print, in Markdown, where a coding agent finds each answer about this
                         version. A project's own AGENTS.md names the command.
  --settings=<binary>    print the project settings a binary was built with.
  --notices              print the licence notices every built program carries: this
                         project's own and those of the code from other projects linked in.
                         Whoever distributes a program passes them on. A release build only.
  --build-stdlib=<dir>   compile the standard library into <dir>, which must be missing or empty.
                         Needs the compiler's source checkout.
  --builtin-classes      list the classes the compiler defines itself.
  --builtin-calls        read `owner name descriptor static|instance` lines; print whether each
                         call to a built-in member compiles.",
        brolgac::install::VERSION,
        usage()
    )
}

/// Where the default standard library comes from, for --help.
#[cfg(not(feature = "dist"))]
const DEFAULT_LIBRARY: &str =
    "Every build has the standard library. It comes from --stdlib, or from `stdlib` next to
                       this binary, built on first use and rebuilt when the compiler, a library
                       source, the JDK or javac's environment changes. When the javac on PATH is
                       a version manager's shim, a JDK switched by the manager's own settings is
                       not seen; remove that `stdlib` folder to rebuild it.";

/// Where the default standard library comes from, for --help.
#[cfg(feature = "dist")]
const DEFAULT_LIBRARY: &str =
    "Every build has the standard library. It comes from --stdlib, or from the release's
                       prebuilt library in <prefix>/lib/brolgac, for brolgac in <prefix>/bin.";

/// Where the default runtime comes from, for --help.
#[cfg(not(feature = "dist"))]
const DEFAULT_RUNTIME: &str = "next to this binary";

/// Where the default runtime comes from, for --help.
#[cfg(feature = "dist")]
const DEFAULT_RUNTIME: &str = "<prefix>/lib/brolgac";

/// Exits with status 2 after printing `message` and the usage line.
fn usage_error(message: &str) -> ! {
    note!("brolgac: {message}\n{}", usage());
    process::exit(2);
}

/// The compiler binary, from which the default runtime and library are found.
fn compiler_path() -> PathBuf {
    env::current_exe().expect("the running binary has a path")
}

/// The input among `read` that writing `output` would destroy: the file itself, or a folder that
/// holds it as a class file.
fn input_overwritten_by<'a>(
    output: &Path,
    read: impl Iterator<Item = &'a PathBuf>,
) -> Option<&'a PathBuf> {
    // An output that doesn't exist yet overwrites nothing.
    let output = output.canonicalize().ok()?;
    let is_class = output.extension().is_some_and(|e| e == "class");
    read.into_iter().find(|input| {
        input
            .canonicalize()
            .is_ok_and(|input| input == output || is_class && output.starts_with(&input))
    })
}

/// Writes a report to standard output.
fn print_report(report: &str) {
    write_to(Stream::Out("the report"), report);
}

/// Writes the optimized and the lowered IR to standard output, for `--dump-ir`.
fn print_ir(artifacts: &brolgac::CompileArtifacts) {
    for part in [
        "=== java dialect ===\n",
        artifacts.java_ir(),
        "\n=== jrt dialect ===\n",
        artifacts.jrt_ir(),
        "\n",
    ] {
        write_to(Stream::Out("the IR"), part);
    }
}

/// Prints findings that do not stop the build.
fn print_warnings(findings: &[brolga_frontend::Finding]) {
    for finding in findings {
        note!(
            "{}",
            brolgac::explain::format_finding(finding, &brolgac::explain::Parents::new())
        );
    }
}

/// Where the findings of a build go: each to stderr as a line of text, or all of them to stdout
/// as one JSON report when the build ends (`--format=json`).
struct FindingOutput {
    json: Option<Vec<brolga_frontend::Finding>>,
    hierarchy: brolgac::explain::Parents,
    /// The class path files that cannot be loaded, which explain a class found missing.
    unloadable: Unloadable,
    /// The answers to `--why` and `--size-drivers`, for the JSON report.
    why: brolgac::why::WhyReport,
}

impl FindingOutput {
    fn new(format: CheckOutputFormat) -> Self {
        Self {
            json: (format == CheckOutputFormat::Json).then(Vec::new),
            hierarchy: brolgac::explain::Parents::new(),
            unloadable: Unloadable::default(),
            why: brolgac::why::WhyReport::default(),
        }
    }

    fn is_json(&self) -> bool {
        self.json.is_some()
    }

    /// Ends a build that `stopped` stopped before it compiled anything.
    fn refuse_for(&mut self, stopped: &[brolga_frontend::Finding]) -> ! {
        self.report_all(stopped);
        self.finish(BuildOutcome::Refused, None);
        let status = stopped
            .iter()
            .find_map(brolgac::unloadable::input_status)
            .unwrap_or(EXIT_UNSUPPORTED);
        process::exit(status)
    }

    /// The status of a build that `error` stopped.
    fn status(&self, error: &brolgac::CompilerError) -> i32 {
        self.unloadable
            .explain(error.findings())
            .iter()
            .find_map(brolgac::unloadable::input_status)
            .unwrap_or_else(|| failure_status(error))
    }

    /// Reports each of the findings that stopped a build or a check, naming the class path
    /// file behind a class that could not be loaded.
    fn report_all(&mut self, stopped: &[brolga_frontend::Finding]) {
        for finding in &self.unloadable.explain(stopped) {
            let text = brolgac::explain::format_finding(finding, &self.hierarchy);
            self.report(finding, || text);
        }
    }

    /// Prints `finding` as `text` does, or keeps it for the report.
    fn report(&mut self, finding: &brolga_frontend::Finding, text: impl FnOnce() -> String) {
        match &mut self.json {
            Some(findings) => findings.push(finding.clone()),
            None => note!("{}", text()),
        }
    }

    /// Prints the JSON report of a build that ends with `outcome`. Text output has nothing left
    /// to print.
    fn finish(&mut self, outcome: BuildOutcome, error: Option<String>) {
        if let Some(findings) = self.json.take() {
            let report = BuildReport {
                schema_version: CHECK_JSON_SCHEMA_VERSION,
                outcome,
                findings,
                error,
                why: std::mem::take(&mut self.why),
                hierarchy: std::mem::take(&mut self.hierarchy),
            };
            print_report(&report.format_json());
        }
    }

    /// Ends a build that the findings reported so far stopped, with `status`.
    fn refuse(mut self, status: i32) -> ! {
        self.finish(BuildOutcome::Refused, None);
        process::exit(status)
    }

    /// Ends the process with status 1 for a reason that is not a finding: `message` on stderr,
    /// or a `failed` report that keeps the findings met so far.
    fn fail(&mut self, message: String) -> ! {
        if self.is_json() {
            self.finish(BuildOutcome::Failed, Some(message));
        } else {
            note!("{message}");
        }
        process::exit(1)
    }
}

/// The class path as a source of resources, which class files alone are not.
fn resource_source(
    loaded: Option<&brolgac::classpath::Classpath>,
) -> Option<&brolgac::classpath::Classpath> {
    loaded.filter(|cp| !cp.only_class_files)
}

/// The classes `ServiceLoader` needs, with each service file problem printed.
fn plan_services(
    program: &[Vec<u8>],
    stdlib: &dyn Fn() -> Result<Vec<Vec<u8>>, brolgac::CompilerError>,
    classpath: Option<&brolgac::classpath::Classpath>,
    findings: &mut FindingOutput,
) -> brolgac::services::ServicePlan {
    let provider = classpath.map(|cp| cp as &dyn brolgac::resources::ResourceProvider);
    match brolgac::services::plan(program, stdlib, provider, &findings.unloadable) {
        Ok(plan) => {
            for problem in &plan.problems {
                note!("brolgac: {problem}");
            }
            plan
        }
        Err(e) => findings.fail(format!("brolgac: reading service files: {e}")),
    }
}

/// The bundle table classes for the program's constant `getBundle` names.
fn plan_bundles(
    program: &[Vec<u8>],
    stdlib: &dyn Fn() -> Result<Vec<Vec<u8>>, brolgac::CompilerError>,
    classpath: Option<&brolgac::classpath::Classpath>,
    findings: &mut FindingOutput,
) -> brolgac::bundles::BundlePlan {
    let provider = classpath.map(|cp| cp as &dyn brolgac::resources::ResourceProvider);
    brolgac::bundles::plan(program, stdlib, provider, &findings.unloadable)
        .unwrap_or_else(|e| findings.fail(format!("brolgac: finding resource bundle classes: {e}")))
}

/// What the generated service and bundle classes stand for, for `--why`.
fn generated_names(
    services: &BTreeMap<String, String>,
    bundles: &BTreeMap<String, String>,
) -> BTreeMap<String, String> {
    let mut names = services.clone();
    names.extend(bundles.iter().map(|(k, v)| (k.clone(), v.clone())));
    names
}

fn main() {
    let args: Vec<OsString> = env::args_os().skip(1).collect();
    if args.is_empty() {
        note!("{}", usage());
        process::exit(2);
    }
    let mut first_arg = ArgParser::new(&args);
    let first = match first_arg.next() {
        Some(Ok(Arg::Option(parsed))) => Some(parsed),
        Some(Ok(Arg::Input(_) | Arg::ProgramArgs(_))) | None => None,
        Some(Err(e)) => usage_error(&e.to_string()),
    };
    let first_option = first.as_ref().map(|parsed| parsed.option);
    if first_option == Some(CliOption::Help) {
        say!("the help", "{}", help());
        return;
    }
    if first_option == Some(CliOption::Explain) {
        let name = match args.len() {
            1 => None,
            2 => Some(
                args[1]
                    .to_str()
                    .unwrap_or_else(|| usage_error("--explain needs a text name")),
            ),
            _ => usage_error("--explain takes at most one name"),
        };
        match brolgac::explain::explain(name) {
            Ok(page) => write_to(Stream::Out("the explanation"), &page),
            Err(message) => {
                note!("{message}");
                process::exit(2);
            }
        }
        return;
    }
    if first_option == Some(CliOption::AgentsGuide) {
        if first_arg.next().is_some() {
            usage_error("--agents.md takes no other argument");
        }
        write_to(
            Stream::Out("the guide"),
            &brolgac::agents::installed_guide(),
        );
        return;
    }
    if first_option == Some(CliOption::Version) {
        say!(
            "the version",
            "{}",
            brolgac::install::version_text(&compiler_path())
        );
        return;
    }
    if first_option == Some(CliOption::Notices) {
        if first_arg.next().is_some() {
            usage_error("--notices takes no other argument");
        }
        let text = brolgac::install::notices_text(&compiler_path()).unwrap_or_else(|e| {
            note!("brolgac: {e}");
            process::exit(1);
        });
        write_to(Stream::Out("the notices"), &text);
        return;
    }

    if let Some(parsed) = first.clone().filter(|p| p.option == CliOption::Settings) {
        if first_arg.next().is_some() {
            usage_error("--settings needs one binary");
        }
        match project::read_record(&parsed.path()) {
            Ok(record) => write_to(Stream::Out("the settings"), &record.to_string()),
            Err(e) => {
                note!("brolgac: {e}");
                process::exit(1);
            }
        }
        return;
    }

    if let Some(parsed) = first.clone().filter(|p| p.option == CliOption::BuildStdlib) {
        if first_arg.next().is_some() {
            usage_error("--build-stdlib needs one folder");
        }
        let out = parsed.path();
        match brolgac::stdlib::build_into(&out, &compiler_path()) {
            Ok(classes) => say!(
                "the summary",
                "{} stdlib classes in {}",
                classes.len(),
                out.display()
            ),
            Err(e) => {
                note!("{e}");
                process::exit(1);
            }
        }
        return;
    }

    if first_option == Some(CliOption::BuiltinClasses) {
        for class in brolgac::builtins::Builtins::default().classes() {
            say!("the class list", "{class}");
        }
        return;
    }

    // Each stdin line is `owner name descriptor static|instance`; each output line is `true` when
    // a call to that member of a built-in class compiles.
    if first_option == Some(CliOption::BuiltinCalls) {
        let builtins = brolgac::builtins::Builtins::default();
        for line in io::stdin().lines() {
            let line = line.unwrap_or_else(|e| {
                note!("brolgac: cannot read standard input: {e}");
                // Bytes that are not UTF-8 are bad input; any other failure is the environment.
                process::exit(if e.kind() == io::ErrorKind::InvalidData {
                    2
                } else {
                    1
                });
            });
            let [owner, name, descriptor, kind] = line.split(' ').collect::<Vec<_>>()[..] else {
                note!("expected `owner name descriptor static|instance`, got {line:?}");
                process::exit(2);
            };
            let is_static = match kind {
                "static" => true,
                "instance" => false,
                _ => {
                    note!("expected `static` or `instance`, got {kind:?}");
                    process::exit(2);
                }
            };
            say!(
                "the answers",
                "{}",
                builtins.call_compiles(owner, name, descriptor, is_static)
            );
        }
        return;
    }

    let mut inputs: Vec<PathBuf> = Vec::new();
    let mut stdlib_inputs: Vec<PathBuf> = Vec::new();
    let mut cli_classpath: Option<Vec<PathBuf>> = None;
    let mut jar: Option<PathBuf> = None;
    // Project settings given here, as written; they override the project file's.
    let mut cli = ProgramTable::default();
    let mut project_choice = ProjectChoice::Discover;
    let mut output = PathBuf::from("a.out");
    let mut runtime: Option<PathBuf> = None;
    let mut opt_config = OptConfig::all_enabled();
    let mut run_jit = false;
    let mut check_only = false;
    let mut check_performance = false;
    let mut check_exceptions: Option<ExceptionCheckScope> = None;
    let mut throws_query: Option<ThrowsQuery> = None;
    let mut check_format = CheckOutputFormat::Text;
    let mut format_explicit = false;
    let mut print_stats = false;
    let mut trap_proof_checks = false;
    let mut symbols = Symbols::Stripped;
    let mut target = Target::Host;
    let mut target_cpu = TargetCpu::Baseline;
    let mut dump_ir = false;
    let mut verify_each_pass = false;
    let mut verify_codegen = false;
    let mut jobs = None;
    let mut print_timings = false;
    let mut why_target: Option<String> = None;
    let mut size_drivers: Option<usize> = None;
    let mut program_args: Option<Vec<OsString>> = None;

    for arg in ArgParser::new(&args) {
        let parsed = match arg {
            Ok(Arg::Input(input)) => {
                inputs.push(input);
                continue;
            }
            Ok(Arg::ProgramArgs(rest)) => {
                program_args = Some(rest);
                continue;
            }
            Ok(Arg::Option(parsed)) => parsed,
            Err(e) => usage_error(&e.to_string()),
        };
        let option = parsed.option;
        let spelling = parsed.spelling.clone();
        match option {
            CliOption::Output => output = parsed.path(),
            CliOption::Runtime => runtime = Some(parsed.path()),
            CliOption::Main => cli.main = Some(parsed.text()),
            CliOption::Project => project_choice = ProjectChoice::File(parsed.path()),
            CliOption::NoProject => project_choice = ProjectChoice::Ignore,
            CliOption::Stdlib => stdlib_inputs.push(parsed.path()),
            CliOption::Classpath => {
                cli_classpath
                    .get_or_insert_with(Vec::new)
                    .extend(brolgac::classpath::split(parsed.path()));
            }
            CliOption::Jar => jar = Some(parsed.path()),
            CliOption::Run => run_jit = true,
            CliOption::Check => check_only = true,
            CliOption::Perf => check_performance = true,
            CliOption::Throws => {
                if throws_query.is_some() {
                    usage_error("--throws and --throws-all cannot be combined or repeated");
                }
                throws_query = Some(ThrowsQuery::Method(parsed.text()));
            }
            CliOption::ThrowsAll => {
                if throws_query.is_some() {
                    usage_error("--throws and --throws-all cannot be combined or repeated");
                }
                throws_query = Some(ThrowsQuery::AllProgramMethods);
            }
            CliOption::VerifyEachPass => verify_each_pass = true,
            CliOption::VerifyCodegen => verify_codegen = true,
            CliOption::OptStats => print_stats = true,
            CliOption::TrapProofs => trap_proof_checks = true,
            CliOption::NoStrip => symbols = Symbols::Kept,
            CliOption::DumpIr => dump_ir = true,
            CliOption::EnableAssertions => cli.assertions = Some(true),
            CliOption::MaxHeap | CliOption::StackSize => {
                let value = parsed.text();
                let bytes = brolga_rt::limits::parse_size(&value).unwrap_or_else(|| {
                    usage_error(&format!("{spelling} needs a size, not `{value}`"))
                });
                if option == CliOption::MaxHeap {
                    if bytes == 0 {
                        usage_error("--max-heap needs a size above 0");
                    }
                    cli.max_heap = Some(value);
                } else {
                    cli.stack_size = Some(value);
                }
            }
            CliOption::Timings => print_timings = true,
            CliOption::Jobs => {
                let value = parsed.text();
                jobs = Some(value.parse().unwrap_or_else(|_| {
                    usage_error(&format!("{spelling} needs a number above 0, not `{value}`"))
                }));
            }
            CliOption::Target => {
                let name = parsed.text();
                target = Target::named(&name).unwrap_or_else(|| {
                    let known: Vec<String> = Target::all().iter().map(|t| t.name()).collect();
                    usage_error(&format!(
                        "{spelling} is `{name}`, and this brolgac builds for {}",
                        known.join(" and ")
                    ))
                });
            }
            CliOption::Why => why_target = Some(parsed.text().replace('.', "/")),
            CliOption::SizeDrivers => {
                size_drivers = Some(parsed.count().unwrap_or(brolgac::why::DEFAULT_RANKED));
            }
            CliOption::Resources
            | CliOption::Format
            | CliOption::OptJava
            | CliOption::TargetCpu
            | CliOption::CheckExceptions => match parsed.choice() {
                Choice::ResourcesReferenced => {
                    cli.resources = Some(brolgac::ResourceSelection::Referenced)
                }
                Choice::ResourcesAll => cli.resources = Some(brolgac::ResourceSelection::All),
                Choice::FormatText => {
                    check_format = CheckOutputFormat::Text;
                    format_explicit = true;
                }
                Choice::FormatJson => {
                    check_format = CheckOutputFormat::Json;
                    format_explicit = true;
                }
                Choice::OptJavaOn => opt_config = OptConfig::all_enabled(),
                Choice::OptJavaOff => opt_config = OptConfig::disabled(),
                Choice::TargetCpuBaseline => target_cpu = TargetCpu::Baseline,
                Choice::TargetCpuNative => target_cpu = TargetCpu::Native,
                Choice::CheckExceptionsImmediate => {
                    check_exceptions = Some(ExceptionCheckScope::Local)
                }
                Choice::CheckExceptionsTransitive => {
                    check_exceptions = Some(ExceptionCheckScope::WholeProgram)
                }
            },
            CliOption::Explain
            | CliOption::AgentsGuide
            | CliOption::Help
            | CliOption::Version
            | CliOption::Notices
            | CliOption::Settings
            | CliOption::BuildStdlib
            | CliOption::BuiltinClasses
            | CliOption::BuiltinCalls => {
                usage_error(&format!("{spelling} must be the first argument"))
            }
        }
    }

    opt_config.keep_ir_text = dump_ir;
    brolgac::platform::select(target);
    opt_config.target_cpu = target_cpu;
    opt_config.jobs = jobs;
    opt_config.symbols = symbols;
    if why_target.is_some() || size_drivers.is_some() {
        if run_jit {
            usage_error(
                "--why and --size-drivers explain a build, so they cannot be combined with --run",
            );
        }
        if check_only && size_drivers.is_some() {
            usage_error("--size-drivers needs a build (-o), which measures each method's code");
        }
        if !check_only {
            opt_config.why = Some(brolgac::why::WhyRequest {
                target: why_target.clone(),
                ranked: size_drivers,
                names: BTreeMap::new(),
            });
        }
    }
    if verify_each_pass {
        opt_config.verify_ir = brolgac::VerifyIr::EachPass;
    }
    if verify_codegen {
        opt_config.verify_codegen = brolgac::VerifyCodegen::On;
    }
    if trap_proof_checks {
        opt_config.proof_checks = brolgac::ProofChecks::Trap;
    }

    if run_jit && target != Target::Host {
        usage_error(
            "--run runs the program on this machine, so it cannot be combined with --target",
        );
    }
    if check_only && run_jit {
        note!("--check and --run cannot be combined");
        process::exit(2);
    }
    if check_format == CheckOutputFormat::Json {
        // Standard output belongs to the program under `--run`, and to the IR under `--dump-ir`.
        if run_jit && !check_only {
            usage_error(
                "--format=json reports a build or a check; under --run the output is the program's",
            );
        }
        if dump_ir {
            usage_error("--format=json and --dump-ir both write to standard output");
        }
    }
    if program_args.is_some() && !run_jit {
        usage_error(
            "arguments after `--` need --run; a built binary takes its arguments when launched",
        );
    }
    let program_args = program_args.unwrap_or_default();
    if let Some(jar) = &jar {
        let refusal = match &cli_classpath {
            Some(given) => Some(jar_option::beside_class_path(
                jar,
                given,
                cli.main.as_deref(),
            )),
            None if !inputs.is_empty() => Some(jar_option::beside_inputs()),
            None => jar_option::refusal(jar),
        };
        if let Some(message) = refusal {
            note!("brolgac: {message}");
            process::exit(2);
        }
        cli_classpath = Some(vec![jar.clone()]);
    }

    // Whether the program is only what is named without an option.
    let named_only = cli_classpath.is_none() && !inputs.is_empty();
    // What is named without an option and `-cp` both stand for the class path, so either overrides the
    // project file's.
    if cli_classpath.is_some() || !inputs.is_empty() {
        let given = cli_classpath.iter().flatten().chain(&inputs);
        cli.classpath = Some(given.map(|p| p.display().to_string()).collect());
    }
    // Only a build that writes a binary reports its settings on stderr. Under `--run` the
    // streams belong to the program, and `--check` carries the overrides in its report.
    let report_settings = !run_jit && !check_only;
    // Whether one thing is named without an option and it is a class file.
    let lone_class = matches!(&inputs[..], [one] if brolgac::classpath::is_class_file(one));
    // The class that what is named starts by itself, as `--main` writes it: the manifest's of a jar
    // given to `-jar`, or a lone class file, also beside `-cp`.
    let named_main = || match &jar {
        Some(jar) => jar_option::main_class(jar),
        None if lone_class => brolgac::classpath::Classpath::load_program(&[], &inputs)
            .main_class
            .map(|name| name.replace('/', ".")),
        None => None,
    };
    let project = resolve_project(project_choice, cli, &named_main, report_settings);
    let settings = project.program_settings().unwrap_or_else(|e| {
        note!("brolgac: {e}");
        process::exit(2);
    });
    let resource_selection = project.resources();
    let mut main_class = project.table.main.as_ref().map(|m| m.replace('.', "/"));
    let classpath = cli_classpath.or_else(|| project.file_classpath());

    if check_performance && !(check_only && main_class.is_some()) {
        note!("--perf needs --check and --main");
        process::exit(2);
    }
    if check_exceptions.is_some() && !(check_only && main_class.is_some()) {
        note!("--check-exceptions needs --check and --main");
        process::exit(2);
    }
    if throws_query.is_some() {
        if !(check_only && main_class.is_some()) {
            note!("--throws and --throws-all need --check and --main");
            process::exit(2);
        }
        if check_performance {
            note!("--throws/--throws-all cannot be combined with --perf");
            process::exit(2);
        }
        if check_exceptions.is_some() {
            note!("--throws/--throws-all cannot be combined with --check-exceptions");
            process::exit(2);
        }
        if format_explicit && check_format == CheckOutputFormat::Text {
            note!("--throws/--throws-all output JSON only (cannot combine with --format=text)");
            process::exit(2);
        }
        if why_target.is_some() {
            usage_error(
                "--throws/--throws-all print only their own report, so they cannot be combined with --why",
            );
        }
    }

    if inputs.is_empty() && stdlib_inputs.is_empty() && classpath.is_none() {
        usage_error("no input: give -cp, class files, or a brolga.toml with a classpath");
    }
    let given = inputs.iter().chain(classpath.iter().flatten());
    if let Some(source) = given
        .into_iter()
        .find(|p| p.extension().is_some_and(|e| e == "java"))
    {
        usage_error(&format!(
            "{} is Java source, and brolgac compiles class files: run `javac -d classes {0}`, \
             then pass `-cp classes` and --main",
            source.display()
        ));
    }
    if let Some(name) = &project.table.main
        && (name.ends_with(".class") || name.ends_with(".java"))
    {
        usage_error(&format!(
            "--main takes a class name such as com.example.Main, not the file name {name}"
        ));
    }

    // Without --stdlib, the library beside the compiler is used. The lease keeps it from being
    // replaced until this process exits.
    let mut _stdlib_lease = None;
    if stdlib_inputs.is_empty() {
        match brolgac::stdlib::default_library(&compiler_path()) {
            Ok((dir, library)) => {
                if library.built {
                    note!("brolgac: built the standard library into {}", dir.display());
                }
                if !library.leftovers.is_empty() {
                    let names: Vec<String> = library
                        .leftovers
                        .iter()
                        .map(|p| p.display().to_string())
                        .collect();
                    note!(
                        "brolgac: left by an interrupted library rebuild, remove when no compiler \
                         runs: {}",
                        names.join(", ")
                    );
                }
                _stdlib_lease = Some(library);
                stdlib_inputs.push(dir);
            }
            Err(e) => {
                note!("brolgac: {e}");
                process::exit(1);
            }
        }
    }

    // A name that leads nowhere is a mistake in the command, not an entry to pass over.
    for input in &inputs {
        if !brolgac::classpath::is_wildcard(input)
            && let Err(e) = fs::metadata(input)
        {
            note!("failed to stat {}: {e}", input.display());
            process::exit(1);
        }
    }
    // Every library folder is read through its index; a folder without one is refused.
    let (library, library_facts): (Option<LibraryClasses>, Vec<ClassFacts>) =
        if stdlib_inputs.is_empty() {
            (None, Vec::new())
        } else {
            let (classes, facts) = LibraryClasses::open(&stdlib_inputs).unwrap_or_else(|e| {
                note!("brolgac: {e}");
                process::exit(1);
            });
            (Some(classes), facts)
        };
    let library_bytes = || -> Result<Vec<Vec<u8>>, brolgac::CompilerError> {
        match &library {
            Some(classes) => Ok(classes
                .read_all()
                .map_err(brolga_frontend::FrontendError::from)?),
            None => Ok(Vec::new()),
        }
    };
    let mut loaded = (classpath.is_some() || !inputs.is_empty()).then(|| {
        brolgac::classpath::Classpath::load_program(
            classpath.as_deref().unwrap_or_default(),
            &inputs,
        )
    });
    if !check_only && !run_jit {
        let read = inputs
            .iter()
            .chain(classpath.iter().flatten())
            .chain(loaded.iter().flat_map(|cp| &cp.followed_manifest_entries))
            .chain(loaded.iter().flat_map(|cp| &cp.wildcard_jars))
            .chain(&project.file);
        if let Some(input) = input_overwritten_by(&output, read) {
            usage_error(&format!(
                "-o {} would overwrite an input of this build: {}",
                output.display(),
                input.display()
            ));
        }
    }
    let mut findings = FindingOutput::new(check_format);
    // Every class that is too new is named before the build stops.
    let mut newer_classes = false;
    let named_classes = loaded.iter().flat_map(|cp| {
        cp.classes
            .iter()
            .filter(|class| cp.class_files.contains(&class.source))
    });
    for class in named_classes {
        let fallback = class.source.display().to_string();
        // A class of the library's own name is set aside, as on the class path.
        if let Some(finding) = brolga_frontend::newer_class_finding(&class.bytes, &fallback)
            && !brolga_frontend::is_library_class(&finding.location.class)
        {
            findings.report(&finding, || {
                brolgac::explain::format_finding(&finding, &brolgac::explain::Parents::new())
            });
            newer_classes = true;
        }
    }
    if let Some(cp) = &loaded {
        for problem in &cp.problems {
            note!("brolgac: {problem}");
        }
        for entry in &cp.followed_manifest_entries {
            note!(
                "brolgac: followed manifest Class-Path entry {}",
                entry.display()
            );
        }
        if cp.refused() {
            // Each problem is on stderr above.
            findings.finish(
                BuildOutcome::Failed,
                Some("the class path holds an archive the compiler refuses".to_owned()),
            );
            process::exit(1);
        }
    }
    if newer_classes {
        findings.refuse(1);
    }
    if let (Some(jar), Some(fault)) = (&jar, loaded.as_ref().and_then(|cp| cp.launch_fault)) {
        note!("brolgac: {}", jar_option::cannot_start(jar, fault));
        process::exit(2);
    }
    if let (Some(jar), Some(cp)) = (&jar, &loaded)
        && cp.main_class.is_none()
    {
        note!(
            "brolgac: {}",
            jar_option::no_main_class(jar, main_class.as_deref())
        );
        process::exit(2);
    }
    let known = match &mut loaded {
        Some(cp) => {
            let (unloadable, facts) = Unloadable::take_from(cp);
            let set_aside: Vec<String> = unloadable.names().map(str::to_owned).collect();
            findings.unloadable = unloadable;
            KnownFacts::new(0, facts).without(set_aside)
        }
        None => KnownFacts::default(),
    };
    let classpath_binaries: Vec<Vec<u8>> = loaded
        .as_ref()
        .map(|cp| cp.classes.iter().map(|c| c.bytes.clone()).collect())
        .unwrap_or_default();
    // A check of one class file looks at every method unless something asks for an entry.
    if main_class.is_none() && !(check_only && lone_class) {
        main_class = loaded.as_ref().and_then(|cp| cp.main_class.clone());
    }
    if loaded.is_some() && main_class.is_none() && !check_only {
        usage_error("no --main, and the class path is not a single jar with a Main-Class");
    }
    // The class every build needs, when only the class path could supply it.
    if let (Some(entry), Some(cp)) = (&main_class, &loaded)
        && !cp
            .classes
            .iter()
            .any(|class| class.name == entry.replace('.', "/"))
        && let Some(finding) = findings.unloadable.finding(&entry.replace('.', "/"))
    {
        let finding = finding.clone();
        findings.refuse_for(&[finding]);
    }
    // A check without an entry class covers every class, so every defect stops it.
    if check_only && main_class.is_none() {
        let defects: Vec<_> = findings.unloadable.defects().cloned().collect();
        if !defects.is_empty() {
            findings.refuse_for(&defects);
        }
    }

    if check_only {
        // Check mode lifts library classes from their bytes, read through the index.
        let stdlib_binaries =
            library_bytes().unwrap_or_else(|e| findings.fail(format!("brolgac: {e}")));
        if stdlib_binaries.is_empty() && classpath_binaries.is_empty() {
            note!("no .class files found in input path(s)");
            process::exit(2);
        }
        let mut program_binaries = classpath_binaries;
        let services = plan_services(
            &program_binaries,
            &|| Ok(stdlib_binaries.clone()),
            loaded.as_ref(),
            &mut findings,
        );
        program_binaries.extend(services.classes);
        let bundles = plan_bundles(
            &program_binaries,
            &|| Ok(stdlib_binaries.clone()),
            loaded.as_ref(),
            &mut findings,
        );
        program_binaries.extend(bundles.classes);
        let why_request = why_target.clone().map(|target| brolgac::why::WhyRequest {
            target: Some(target),
            ranked: None,
            names: generated_names(&services.names, &bundles.names),
        });
        if let Some(query) = &throws_query {
            print_warnings(&services.findings);
            let entry = main_class
                .as_deref()
                .expect("--throws requires --main, checked above");
            match check_throws_with_stdlib(
                &program_binaries,
                known,
                &stdlib_binaries,
                entry,
                query,
                &findings.unloadable,
            ) {
                Ok((report, _)) => {
                    print_report(&report.format_json());
                    if report.refuses_build() {
                        let status = report
                            .class_path_findings()
                            .iter()
                            .find_map(brolgac::unloadable::input_status)
                            .unwrap_or(EXIT_UNSUPPORTED);
                        process::exit(status);
                    } else if !report.is_ok() {
                        process::exit(1);
                    }
                }
                Err(e) => {
                    note!("check failed: {e}");
                    for finding in findings.unloadable.explain(e.findings()) {
                        note!(
                            "{}",
                            brolgac::explain::format_finding(
                                &finding,
                                &brolgac::explain::Parents::new()
                            )
                        );
                    }
                    process::exit(findings.status(&e));
                }
            }
            return;
        }
        // With `--main`, check only what a normal compile would lower; otherwise every method.
        let report = match &main_class {
            Some(entry) => check_reachable_program_with_sections(
                &program_binaries,
                known,
                &stdlib_binaries,
                entry,
                CheckSections {
                    performance: check_performance,
                    exceptions: check_exceptions,
                    why: why_request.as_ref(),
                    resources: resource_source(loaded.as_ref()).map(|cp| brolgac::Resources {
                        provider: cp,
                        selection: resource_selection,
                    }),
                },
            ),
            None if why_target.is_some() => {
                usage_error("--why needs --main, the entry point its chains start from")
            }
            None => check_program_bytes_with_stdlib(&program_binaries, &stdlib_binaries),
        };
        // Settings and service findings accompany the check and its resource report.
        let report = report.map(|mut report| {
            report.project_overrides = project.overrides.clone();
            report.class_path_findings.extend(services.findings);
            let why = findings.unloadable.behind(&report);
            report.class_path_findings.extend(why);
            report
        });
        match report {
            Ok(report) => {
                match check_format {
                    CheckOutputFormat::Text => print_report(&report.format_text()),
                    CheckOutputFormat::Json => print_report(&report.format_json()),
                }
                if report.refuses_build() {
                    let status = report
                        .class_path_findings
                        .iter()
                        .find_map(brolgac::unloadable::input_status)
                        .unwrap_or(EXIT_UNSUPPORTED);
                    process::exit(status);
                }
            }
            Err(e) => {
                // An error that is a finding is listed as one, as a build lists it.
                match e.finding() {
                    Some(_) => {
                        findings.hierarchy =
                            brolgac::explain::hierarchy_from_bytes(&program_binaries);
                        findings.report_all(e.findings());
                        findings.finish(BuildOutcome::Refused, None);
                    }
                    None if findings.is_json() => {
                        findings.finish(BuildOutcome::Failed, Some(format!("check failed: {e}")));
                    }
                    None => note!("check failed: {e}"),
                }
                process::exit(findings.status(&e));
            }
        }
        return;
    }

    // A class path whose every file was set aside still has a main class to report as absent.
    if classpath_binaries.is_empty() && findings.unloadable.is_empty() {
        note!(
            "brolgac: no class files to compile. -cp takes jars and folders of .class files; \
             compile Java source first with `javac -d <folder>`"
        );
        process::exit(2);
    }
    let mut binaries = classpath_binaries;
    let services = plan_services(&binaries, &library_bytes, loaded.as_ref(), &mut findings);
    for finding in &services.findings {
        findings.report(finding, || {
            brolgac::explain::format_finding(finding, &brolgac::explain::Parents::new())
        });
    }
    binaries.extend(services.classes);
    let bundles = plan_bundles(&binaries, &library_bytes, loaded.as_ref(), &mut findings);
    binaries.extend(bundles.classes);
    if let Some(request) = &mut opt_config.why {
        request.names = generated_names(&services.names, &bundles.names);
    }
    let indexed = library.as_ref().map(|classes| IndexedLibrary {
        classes,
        facts: library_facts,
    });
    let runtime = runtime.unwrap_or_else(|| match brolgac::install::files_dir(&compiler_path()) {
        Ok(dir) => dir.join("libbrolga_rt.a"),
        Err(e) => findings.fail(format!("brolgac: {e}")),
    });

    let resources = resource_source(loaded.as_ref()).map(|cp| brolgac::Resources {
        provider: cp,
        selection: resource_selection,
    });

    if run_jit {
        let entry = main_class.expect("a run has a main class");
        // The test cache takes programs named without an option, which is how the tests give
        // them theirs.
        let cacheable = named_only
            && resources.is_none()
            && findings.unloadable.is_empty()
            && !dump_ir
            && !print_stats;
        let result = run_through_test_jit_cache(
            cacheable,
            &library_bytes,
            &binaries,
            &entry,
            &opt_config,
            settings,
            &program_args,
        )
        .unwrap_or_else(|| {
            run_program_jit_with_resources(
                indexed,
                &binaries,
                known,
                &entry,
                opt_config,
                settings,
                resources,
                &program_args,
            )
        });

        match result {
            Ok((exit_code, artifacts)) => {
                for finding in &artifacts.warnings {
                    findings.report(finding, || {
                        brolgac::explain::format_finding(finding, &brolgac::explain::Parents::new())
                    });
                }
                print_resource_plan(&artifacts.resources);
                if print_stats {
                    note!("{:#?}", artifacts.opt_stats);
                }
                if dump_ir {
                    print_ir(&artifacts);
                }
                if exit_code != 0 {
                    process::exit(exit_code);
                }
            }
            Err(e) => {
                if e.finding().is_some() {
                    let mut hierarchy_bytes = binaries.clone();
                    hierarchy_bytes.extend(library_bytes().unwrap_or_default());
                    let parents = brolgac::explain::hierarchy_from_bytes(&hierarchy_bytes);
                    for finding in &findings.unloadable.explain(e.findings()) {
                        note!("{}", brolgac::explain::format_finding(finding, &parents));
                    }
                } else {
                    note!("JIT execution failed: {e}");
                }
                process::exit(findings.status(&e));
            }
        }
        return;
    }

    if print_timings {
        brolgac::watch_codegen_verification();
    }
    let entry = main_class.expect("a build has a main class");
    let record = project.record(Some(&entry), target, target_cpu);
    let result = compile_program_to_executable_retaining(
        indexed,
        &binaries,
        known,
        &entry,
        &runtime,
        &output,
        opt_config,
        settings,
        resources,
        record.as_bytes(),
    );

    match result {
        Ok((artifacts, retained)) => {
            for finding in &artifacts.warnings {
                findings.report(finding, || {
                    brolgac::explain::format_finding(finding, &brolgac::explain::Parents::new())
                });
            }
            print_resource_plan(&artifacts.resources);
            if print_stats {
                note!("{:#?}", artifacts.opt_stats);
            }
            // One `timing <phase> <seconds>` line per stage, for scripts/compile_budget.py,
            // then whether code generation verified, for scripts/dist_check.py.
            if print_timings {
                for phase in Phase::ALL {
                    let seconds = artifacts.phase_times.total(phase).as_secs_f64();
                    note!("timing {} {seconds:.6}", phase.name());
                }
                let verified = if brolgac::codegen_was_verified() {
                    "yes"
                } else {
                    "no"
                };
                note!("generated code verified: {verified}");
            }
            if dump_ir {
                print_ir(&artifacts);
            }
            if findings.is_json() {
                findings.why = artifacts.why.clone();
            } else {
                write_to(Stream::Err, &artifacts.why.format_text());
            }
            findings.finish(BuildOutcome::Built, None);
            exit_without_freeing(retained);
        }
        Err(e) => {
            if e.finding().is_some() {
                let mut hierarchy_bytes = binaries.clone();
                hierarchy_bytes.extend(library_bytes().unwrap_or_default());
                findings.hierarchy = brolgac::explain::hierarchy_from_bytes(&hierarchy_bytes);
            }
            let failure = match &e {
                brolgac::CompilerError::NoCCompiler(_) => format!("brolgac: {e}"),
                _ => format!("compilation failed: {e}"),
            };
            match e.finding() {
                Some(_) => {
                    findings.report_all(e.findings());
                    findings.finish(BuildOutcome::Refused, None);
                }
                None if findings.is_json() => findings.finish(BuildOutcome::Failed, Some(failure)),
                None => note!("{failure}"),
            }
            if e.finding().is_some() {
                note!(
                    "brolgac: --check in place of -o lists everything in the program that does \
                     not compile"
                );
            }
            process::exit(findings.status(&e));
        }
    }
}

/// The status of a build, a run or a check that `error` stopped.
fn failure_status(error: &brolgac::CompilerError) -> i32 {
    if error.finding().is_some() {
        EXIT_UNSUPPORTED
    } else {
        1
    }
}

/// Ends the process without freeing `retained`, which would cost a few percent of a compile and
/// change nothing the process does. Called last, once every output is written.
fn exit_without_freeing(retained: Retained<'_>) -> ! {
    // `process::exit` runs no destructor, and `retained` stays reachable from this frame.
    std::hint::black_box(&retained);
    process::exit(0)
}

/// Reads the project file `choice` names and puts the command line's settings over it. With
/// `report`, prints where they came from. A bad file ends the build. `named_main`, the class that
/// what is named starts, counts as given when the file has a `main` and `--main` is not given.
fn resolve_project(
    choice: ProjectChoice,
    mut cli: ProgramTable,
    named_main: &dyn Fn() -> Option<String>,
    report: bool,
) -> Project {
    // macOS cannot name a folder whose parent this user cannot search, and no system names one that
    // is gone.
    let cwd = env::current_dir();
    let path = match choice {
        ProjectChoice::Discover => {
            let cwd = cwd.as_ref().unwrap_or_else(|e| {
                note!("brolgac: cannot search the current folder for brolga.toml: {e}");
                process::exit(2);
            });
            project::discover(cwd).unwrap_or_else(|e| {
                note!("brolgac: {e}");
                process::exit(2);
            })
        }
        ProjectChoice::File(path) => Some(path),
        ProjectChoice::Ignore => return Project::resolve(None, &cli),
    };
    let file = path.map(|path| {
        let table = project::load(&path).unwrap_or_else(|e| {
            note!("brolgac: {e}");
            process::exit(2);
        });
        if report && path.parent() != cwd.as_deref().ok() {
            note!("brolgac: project file {}", path.display());
        }
        (path, table)
    });
    // What is named is read for this only when there is a `main` to replace.
    if cli.main.is_none() && file.as_ref().is_some_and(|(_, table)| table.main.is_some()) {
        cli.main = named_main();
    }
    let project = Project::resolve(file, &cli);
    if report {
        for line in project.report() {
            note!("brolgac: {line}");
        }
    }
    project
}

/// What a `--run` compile and run returns.
type JitResult = Result<(i32, brolgac::CompileArtifacts), brolgac::CompilerError>;

/// Runs a `cacheable` program through the test build's JIT cache (`brolgac::jit_cache`) when
/// `BROLGAC_TEST_JIT_CACHE` names its folder. The cache takes the whole library's class files.
#[cfg(feature = "test-jit-cache")]
fn run_through_test_jit_cache(
    cacheable: bool,
    library: &dyn Fn() -> Result<Vec<Vec<u8>>, brolgac::CompilerError>,
    binaries: &[Vec<u8>],
    entry: &str,
    opt_config: &OptConfig,
    settings: brolgac::ProgramSettings,
    program_args: &[OsString],
) -> Option<JitResult> {
    let root = std::env::var_os("BROLGAC_TEST_JIT_CACHE").filter(|_| cacheable)?;
    Some(library().and_then(|mut all| {
        all.extend_from_slice(binaries);
        brolgac::jit_cache::run(
            Path::new(&root),
            &all,
            entry,
            opt_config,
            settings,
            program_args,
        )
    }))
}

/// Release and dist builds have no JIT cache.
#[cfg(not(feature = "test-jit-cache"))]
fn run_through_test_jit_cache(
    _: bool,
    _: &dyn Fn() -> Result<Vec<Vec<u8>>, brolgac::CompilerError>,
    _: &[Vec<u8>],
    _: &str,
    _: &OptConfig,
    _: brolgac::ProgramSettings,
    _: &[OsString],
) -> Option<JitResult> {
    None
}

/// Lists what the binary embeds from the class path, one line each, for the build log.
fn print_resource_plan(plan: &brolgac::ResourcePlan) {
    for line in plan.lines() {
        note!("brolgac: {line}");
    }
}

#[cfg(test)]
mod tests {
    use brolgac::project::ProjectSetting;

    use super::*;
    use crate::cli::ValueKind;

    /// What an option sets (decision record 0017).
    #[derive(Debug, PartialEq, Eq)]
    enum OptionKind {
        /// Changes what the program does. It lives in `brolga.toml`, and the option overrides it.
        Project(ProjectSetting),
        /// Changes time, memory, binary size or diagnostics, never what the program prints.
        Build,
        /// The standard library or runtime, which come with the compiler, not the project.
        Toolchain,
        /// What this invocation does, or which project file it reads.
        Mode,
    }

    fn kind(option: CliOption) -> OptionKind {
        match option {
            CliOption::Main => OptionKind::Project(ProjectSetting::Main),
            CliOption::Classpath | CliOption::Jar => OptionKind::Project(ProjectSetting::Classpath),
            CliOption::Resources => OptionKind::Project(ProjectSetting::Resources),
            CliOption::EnableAssertions => OptionKind::Project(ProjectSetting::Assertions),
            CliOption::MaxHeap => OptionKind::Project(ProjectSetting::MaxHeap),
            CliOption::StackSize => OptionKind::Project(ProjectSetting::StackSize),
            CliOption::Output
            | CliOption::OptJava
            | CliOption::Target
            | CliOption::TargetCpu
            | CliOption::TrapProofs
            | CliOption::NoStrip
            | CliOption::OptStats
            | CliOption::DumpIr
            | CliOption::Timings
            | CliOption::Why
            | CliOption::SizeDrivers
            | CliOption::VerifyEachPass
            | CliOption::VerifyCodegen
            | CliOption::Jobs => OptionKind::Build,
            CliOption::Stdlib | CliOption::Runtime => OptionKind::Toolchain,
            CliOption::Run
            | CliOption::Check
            | CliOption::Perf
            | CliOption::CheckExceptions
            | CliOption::Throws
            | CliOption::ThrowsAll
            | CliOption::Format
            | CliOption::Project
            | CliOption::NoProject
            | CliOption::Explain
            | CliOption::AgentsGuide
            | CliOption::Help
            | CliOption::Version
            | CliOption::Notices
            | CliOption::Settings
            | CliOption::BuildStdlib
            | CliOption::BuiltinClasses
            | CliOption::BuiltinCalls => OptionKind::Mode,
        }
    }

    /// What `--help` lists in its option column: each name with the words written after `=`,
    /// as `--x=a|b`. Continuation lines sit deeper and mention options in prose, so they are
    /// skipped.
    fn help_flags() -> Vec<(String, Vec<String>)> {
        let mut flags = Vec::new();
        for line in help().lines() {
            let indent = line.len() - line.trim_start().len();
            if indent > 4 || !line.trim_start().starts_with('-') {
                continue;
            }
            for token in line.split_whitespace() {
                let token = token.trim_end_matches(',');
                if token.starts_with('<') {
                    continue;
                }
                if !token.starts_with('-') {
                    break;
                }
                match token.split_once('=') {
                    Some((name, values)) if !values.starts_with('<') => flags.push((
                        name.to_owned(),
                        values.split('|').map(str::to_owned).collect(),
                    )),
                    Some((name, _)) => flags.push((name.to_owned(), Vec::new())),
                    None => flags.push((token.to_owned(), Vec::new())),
                }
            }
        }
        flags
    }

    #[test]
    fn the_help_explains_how_to_pass_arguments_to_a_program_under_run() {
        let help = help();
        assert!(
            help.contains("--run -- one two"),
            "--help does not show --run with program arguments"
        );
    }

    #[test]
    fn every_option_is_in_the_help_and_every_flag_there_parses() {
        let flags = help_flags();
        for (name, words) in &flags {
            let option = CliOption::lookup(name)
                .unwrap_or_else(|| panic!("--help lists `{name}`, which does not parse"));
            let accepted: Vec<&str> = match option.value_kind() {
                ValueKind::OneOf(choices) => choices.iter().map(|(word, _)| *word).collect(),
                _ => Vec::new(),
            };
            assert_eq!(
                &accepted, words,
                "--help lists the wrong words for `{name}`"
            );
        }
        for option in CliOption::ALL {
            for spelling in option.spellings() {
                assert!(
                    flags.iter().any(|(name, _)| name == spelling),
                    "`{spelling}` ({option:?}) is missing from --help"
                );
            }
        }
    }

    /// `--help` writes every long option's value as `--name=<value>`, never `--name <value>`.
    #[test]
    fn the_help_shows_one_form_of_a_value() {
        for line in help().lines() {
            let indent = line.len() - line.trim_start().len();
            if indent > 4 {
                continue;
            }
            let tokens: Vec<&str> = line.split_whitespace().collect();
            for pair in tokens.windows(2) {
                let name = pair[0].trim_end_matches(',');
                assert!(
                    !(name.starts_with("--") && !name.contains('=') && pair[1].starts_with('<')),
                    "`{} {}` in --help is not written as --name=<value>",
                    pair[0],
                    pair[1]
                );
            }
        }
    }

    /// The command line can override every setting the project file holds, and nothing else
    /// counts as a project setting.
    #[test]
    fn project_options_cover_every_project_setting() {
        for setting in ProjectSetting::ALL {
            assert!(
                CliOption::ALL
                    .into_iter()
                    .any(|option| kind(option) == OptionKind::Project(setting)),
                "no option sets {setting:?}"
            );
        }
    }
}
