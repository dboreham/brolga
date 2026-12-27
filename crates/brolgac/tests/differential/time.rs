//! Dates, times, zones, calendars and the logging that stamps them.

use std::{
    fs,
    path::{Path, PathBuf},
    process::Command,
};

use brolgac::{CompileArtifacts, Limits, OptConfig, ProgramSettings};
use tempfile::TempDir;

use super::common::{
    Invocation, IrText, assert_class_dir_parity_in, assert_fixture_parity_all_modes,
    assert_same_output, collect_files_with_ext, compile_and_run_classpath, compile_java_stages,
    compile_program_to_executable_with_opts, fixtures_dir, java_classpath, locale_environment,
    locales_take_effect, run_fixture_natively, run_tool, runtime_staticlib, stdlib_classes,
    stdlib_dir, under_asan, under_gc_stress,
};
use crate::{
    oracle,
    platform::{LANGUAGE_FROM_ENVIRONMENT, on_linux},
    test_program::TestProgram,
};

/// A `Clock` subclass the program moves by hand drives a sliding-window limiter and expiring
/// entries, and `java.time` reads the same clock.
#[test]
fn a_fraction_is_parsed_as_on_openjdk() {
    assert_fixture_parity_all_modes("FractionParsing", &[]);
}

#[test]
fn a_hand_driven_clock_runs_window_and_expiry_logic_like_openjdk() {
    assert_fixture_parity_all_modes("ManualClockWindows", &[]);
}

#[test]
fn logging_source_text_matches_openjdk() {
    assert_fixture_parity_all_modes("LoggingSourceText", &[]);
}

#[test]
fn logging_matches_openjdk() {
    for zone in ["America/Los_Angeles", "Asia/Kathmandu"] {
        assert_fixture_parity_all_modes("LoggingBasics", &[("TZ", zone)]);
    }
}

/// Prefixes of the functions a program links when it uses `java.time`, `TimeZone` and its name
/// tables, the default zone's lookup, the zone tables, or the `java.time` zone of logging.
const ZONE_FUNCTIONS: [&str; 5] = [
    "jm_java_time_",
    "jm_java_util_TimeZone",
    "jm_java_util_DefaultZone_",
    "jm_brolga_internal_Zone",
    "jm_brolga_internal_JavaTimeLogZone_",
];

/// Compiles a logging fixture once, runs it in all three modes under each zone in `TZ`, and
/// returns whether it links `java.time` or zone names: whether any function `ZONE_FUNCTIONS`
/// names survives reachability, with and without the Java optimizer alike.
fn logging_fixture_links_zones(class_name: &str, zones: &[&str]) -> bool {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let envs: Vec<[(&str, &str); 1]> = zones.iter().map(|zone| [("TZ", *zone)]).collect();
    let invocations: Vec<Invocation<'_>> = envs
        .iter()
        .map(|env| Invocation {
            env,
            ..Default::default()
        })
        .collect();
    let (unopt, opt) = assert_class_dir_parity_in(
        workdir.path(),
        class_name,
        &invocations,
        Default::default(),
        None,
        IrText::Keep,
    );
    let links = |artifacts: &CompileArtifacts| {
        let ir = artifacts.java_ir_before_opt();
        ZONE_FUNCTIONS.iter().any(|prefix| ir.contains(prefix))
    };
    assert_eq!(links(&unopt), links(&opt), "{class_name}");
    links(&opt)
}

/// `%tc`, `%tZ` and the time under `%s` and the other conversions in `SimpleFormatter`'s format,
/// in the zone `TZ` gives and in zones `TimeZone.setDefault` sets, which the default format
/// follows too.
#[test]
fn logging_formats_print_the_zone_and_the_zoned_time_like_openjdk() {
    for fixture in ["LoggingTc", "LoggingTz", "LoggingTime"] {
        assert!(logging_fixture_links_zones(
            fixture,
            &["America/Los_Angeles", "UTC"]
        ));
    }
    assert!(logging_fixture_links_zones(
        "LoggingZones",
        &[
            "America/Los_Angeles",
            "Asia/Kathmandu",
            "UTC",
            "Europe/Dublin"
        ]
    ));
}

/// A program that logs with the default format, or with a constant format that needs neither the
/// zone's name nor the time as an object, links no `java.time` class and no zone names.
#[test]
fn logging_without_the_zone_links_no_java_time() {
    assert!(!logging_fixture_links_zones(
        "LoggingNoZone",
        &["America/Los_Angeles", "Asia/Kathmandu"]
    ));
}

/// A literal format key whose value comes from a ternary or a `switch` reaches
/// `System.setProperty` through a merge of the branches, and still links the zone.
#[test]
fn logging_format_with_a_branched_value_matches_openjdk() {
    assert!(logging_fixture_links_zones(
        "LoggingBranchedFormat",
        &["America/Los_Angeles", "UTC"]
    ));
}

/// The default format follows `TimeZone.setDefault` in a program that never sets the format,
/// which the call alone switches to `java.time`'s zone.
#[test]
fn logging_default_format_follows_set_default_like_openjdk() {
    assert!(logging_fixture_links_zones(
        "LoggingSetDefault",
        &["America/Los_Angeles", "Asia/Kathmandu"]
    ));
}

/// The first record of a format that needs zone data the program does not have prints this
/// notice on standard error, and every record prints in the default format, so no record is lost.
const UNLINKED_NOTICE: &str = "SimpleFormatter: zone data not linked, using default format\n  \
    link: System.setProperty(\"java.util.logging.SimpleFormatter.format\", ...) or \
    TimeZone.setDefault\n";

/// Each way of setting a format that the zone cannot serve keeps every record: a method
/// reference to `System.setProperty` or `System.setProperties`, `System.setProperties` itself,
/// `System.getProperties().setProperty`, a key the compiler cannot read, a `-D` option, and a
/// format locale without zone names, chosen by the program or by the environment. Each prints
/// the notice once, and a null `System.err` or one whose writes throw loses no record either.
#[test]
fn logging_formats_without_zone_data_keep_every_record() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    let class_name = "LoggingZoneFallback";
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut class_paths = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut class_paths);
    for path in &class_paths {
        class_binaries.push(fs::read(path).expect("read fixture class"));
    }
    let exe_path = workdir.path().join(class_name);
    compile_program_to_executable_with_opts(
        &class_binaries,
        class_name,
        runtime_staticlib(),
        &exe_path,
        OptConfig::all_enabled(),
    )
    .unwrap_or_else(|e| panic!("{class_name} compilation failed: {e}"));
    let run = |route: &str, env: &[(&str, &str)]| {
        let out = Command::new(&exe_path)
            .env("TZ", "America/Los_Angeles")
            .args(LANGUAGE_FROM_ENVIRONMENT)
            .env("LOGGING_ROUTE", route)
            .env("LC_ALL", "C.UTF-8")
            .envs(env.iter().copied())
            .test_output(class_name);
        assert!(out.status.success(), "{route} {env:?}: {out:?}");
        String::from_utf8(out.stdout).expect("UTF-8 output")
    };
    let records = "handlers: 1\n\
                   Dec 31, 1969 4:00:00 PM Source\nINFO: one\n\
                   Nov 14, 2023 2:13:20 PM Source\nINFO: two\n\
                   Dec 31, 1959 4:00:00 PM Source\nINFO: three\n\
                   -- standard error\n";
    let logged = "Jul 03, 2024 2:46:40 AM Source main\nINFO: four\n\
                  Jul 03, 2024 2:46:40 AM Source main\nINFO: five\n";
    let option = r#"-Djava.util.logging.SimpleFormatter.format="[%1$tZ] %5$s%n""#;
    for route in [
        "method-reference",
        "bifunction",
        "set-properties",
        "set-properties-call",
        "get-properties",
        "run-time-key",
        "option",
    ] {
        let tool_options = if route == "option" { option } else { "" };
        let env = [("JAVA_TOOL_OPTIONS", tool_options)];
        assert_eq!(
            run(route, &env),
            format!("{records}{UNLINKED_NOTICE}{logged}"),
            "{route}"
        );
    }
    for err in ["null", "throws"] {
        assert_eq!(
            run("method-reference", &[("LOGGING_ERR", err)]),
            format!("{records}{logged}"),
            "LOGGING_ERR={err}"
        );
    }
    let fix = "  fix: Locale.setDefault(Locale.US)\n";
    let c_utf8: &[(&str, &str)] = &[("LC_ALL", "C.UTF-8")];
    // The build machine may lack en_GB, so the environment names a test locale.
    let british = locale_environment("LC_ALL=en_GB.UTF-8");
    let british: Vec<(&str, &str)> = british
        .iter()
        .map(|(name, value)| (name.as_str(), value.as_str()))
        .collect();
    for (route, env, notice) in [
        (
            "locale",
            c_utf8,
            format!("SimpleFormatter: no zone names for de_DE, using default format\n{fix}"),
        ),
        (
            "format-locale",
            c_utf8,
            format!("SimpleFormatter: no zone names for en_GB, using default format\n{fix}"),
        ),
        (
            "root-locale",
            c_utf8,
            format!("SimpleFormatter: no zone names for ROOT, using default format\n{fix}"),
        ),
        (
            "environment-locale",
            british.as_slice(),
            "SimpleFormatter: no zone names for en_GB, using default format\n  \
             fix: LC_ALL=C.UTF-8 or Locale.setDefault(Locale.US)\n"
                .to_owned(),
        ),
    ] {
        if route == "environment-locale" && !locales_take_effect("LC_ALL=en_GB.UTF-8") {
            continue;
        }
        let stdout = run(route, env);
        assert_eq!(stdout.matches(&notice).count(), 1, "{route}: {stdout}");
        assert_eq!(
            stdout.matches("SimpleFormatter:").count(),
            1,
            "{route}: {stdout}"
        );
        for message in ["one", "two", "three", "four", "five"] {
            assert_eq!(
                stdout.matches(&format!(": {message}\n")).count(),
                1,
                "{route}: {stdout}"
            );
        }
    }
}

/// A record's time through `setMillis` and `setInstant`, and a subclass's `getInstant`, which
/// `SimpleFormatter` asks.
#[test]
fn log_record_times_match_openjdk() {
    assert!(logging_fixture_links_zones(
        "LoggingRecordInstant",
        &["America/Los_Angeles"]
    ));
}

/// A log record infers its source class and method from the call, as OpenJDK does: direct and
/// wrapped calls, nested classes, constructors, class initializers, `Logger` subclasses,
/// `System.Logger`, frames of a program's own `System.Logger` classes, and records read outside a
/// call.
#[test]
fn log_records_infer_their_caller_as_openjdk_does() {
    for fixture in ["LoggingCallers", "LoggingSystemLoggerFrames"] {
        assert_fixture_parity_all_modes(fixture, &[]);
    }
}

#[test]
fn deep_log_record_source_matches_openjdk() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join("LoggingDeepSource.java")]],
        workdir.path(),
    );
    assert_class_dir_parity_in(
        workdir.path(),
        "LoggingDeepSource",
        &[Invocation::default()],
        ProgramSettings {
            limits: Limits {
                max_heap: None,
                stack_size: Some(8 << 20),
            },
            ..Default::default()
        },
        None,
        IrText::Drop,
    );
}

#[test]
fn system_logger_matches_openjdk() {
    for fixture in [
        "SystemLogger",
        "SystemLoggerNoCaller",
        "ResourceBundleLogging",
    ] {
        assert_fixture_parity_all_modes(fixture, &[]);
    }
}

/// Period.parse's numbers at their limits, what each refusal carries, and which of two faults in
/// one text is reported.
#[test]
fn period_numbers_are_refused_as_the_jvm_refuses_them() {
    assert_fixture_parity_all_modes("TimePeriodNumbers", &[]);
}

/// Formatter.formatMessage: what it asks of a program's record and bundle, what a failure of
/// each call leads to, and that it holds no monitor.
#[test]
fn format_message_asks_and_fails_as_the_jvm_does() {
    assert_fixture_parity_all_modes("LoggingFormatCalls", &[]);
}

/// java.time's dates, local times and durations, with the English text tables, every chronology's
/// era names both ways, and the Duration and Period parsers on generated text. The zone does not
/// matter to them, so one rule-free `TZ` is enough.
#[test]
fn java_time_dates_and_local_times_match_openjdk() {
    for fixture in ["TimeDates", "TimeLocal", "TimeParsers", "TimeEras"] {
        assert_fixture_parity_all_modes(fixture, &[("TZ", "UTC")]);
    }
}

/// `InstantSource` and the members java.time gained after Java 8: `LocalDate.datesUntil`, the
/// `epochSecond` family, `isIsoBased`, `Era.range`, `ofDateAdjuster` and the rest that
/// `scripts/stdlib_api.py` once listed as missing. Zone rules print the same in any default zone.
#[test]
fn java_time_members_after_java_8_match_openjdk() {
    for fixture in [
        "TimeInstantSource",
        "TimeLaterMembers",
        "TimeDayPeriods",
        "TimeLocalizedBy",
        "TimeLocalizedByZone",
    ] {
        assert_fixture_parity_all_modes(fixture, &[("TZ", "UTC")]);
    }
}

#[test]
fn every_temporal_answers_every_field_like_openjdk() {
    assert_fixture_parity_all_modes("TemporalFieldGrid", &[]);
}

#[test]
fn most_used_time_members_match_openjdk() {
    assert_fixture_parity_all_modes("MembersTime", &[]);
}

/// Every region zone's rules, as a checksum per zone, the full rules of zones with unusual
/// shapes, gaps and overlaps, and zone ID parsing. The default zone does not matter to them.
/// Under GC stress, where every allocation collects, and under ASan, whose runtime is a debug
/// build, only every 100th zone's checksum runs: all 604 take minutes per mode there.
#[test]
fn java_time_region_zones_match_openjdk() {
    let stress = std::env::var("JRT_GC_STRESS").is_ok_and(|v| !matches!(v.trim(), "" | "0"));
    let step = if stress || under_asan() { "100" } else { "1" };
    assert_fixture_parity_all_modes("TimeZones", &[("TZ", "UTC"), ("TIMEZONES_STEP", step)]);
}

/// The JVM's own `java` binary. A version manager's shim on `PATH` may not run inside bwrap.
fn real_java() -> PathBuf {
    let out = oracle::java()
        .args(["-XshowSettings:properties", "-version"])
        .output()
        .expect("failed to invoke java");
    let settings = String::from_utf8_lossy(&out.stderr);
    let home = settings
        .lines()
        .find_map(|line| line.trim().strip_prefix("java.home = "))
        .expect("java prints java.home");
    PathBuf::from(home).join("bin").join("java")
}

/// One default-zone case: `TZ`, unset when `None`, and bwrap arguments that lay out `/etc` (an
/// empty tmpfs to start with) and `/usr/share/zoneinfo` inside [`sandbox`]. A case without bwrap
/// arguments runs directly on the host.
struct ZoneCase {
    label: String,
    tz: Option<String>,
    bwrap: Option<Vec<String>>,
}

/// Why bwrap cannot sandbox a program on this machine, or `None` when it can.
/// `scripts/guards/verify.py` runs the same probe.
fn bwrap_unavailable() -> Option<String> {
    if !on_linux("needs a macOS port: `bwrap` gives a run its own `/etc` and zone files") {
        return Some("this system has no bwrap".to_owned());
    }
    let probe = sandbox(&[]).arg("true").output();
    match probe {
        Err(e) => Some(format!("bwrap does not start: {e}")),
        Ok(out) if !out.status.success() => Some(format!(
            "bwrap fails: {}",
            String::from_utf8_lossy(&out.stderr).trim()
        )),
        Ok(_) => None,
    }
}

/// A bwrap sandbox that sees `/usr`, the root-level links into it, `dirs` read-only, and its own
/// `/dev`, `/proc`, `/tmp` and empty `/etc`. Nothing else from the host is mounted, so mounts that
/// other jobs make and remove meanwhile, such as containers' under `/tmp`, stay out of its setup.
fn sandbox(dirs: &[&Path]) -> Command {
    let mut command = Command::new("bwrap");
    command.args(["--die-with-parent", "--ro-bind", "/usr", "/usr"]);
    for path in ["/bin", "/sbin", "/lib", "/lib32", "/lib64", "/libx32"] {
        match fs::symlink_metadata(path) {
            Ok(meta) if meta.is_symlink() => {
                let target = fs::read_link(path).expect("read a root-level link");
                command.arg("--symlink").arg(target).arg(path);
            }
            Ok(_) => {
                command.args(["--ro-bind", path, path]);
            }
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => panic!("{path}: {e}"),
        }
    }
    command.args([
        "--dev", "/dev", "--proc", "/proc", "--tmpfs", "/tmp", "--tmpfs", "/etc",
    ]);
    for dir in dirs {
        command.arg("--ro-bind").arg(dir).arg(dir);
    }
    command
}

/// The first line a sandboxed program writes to stderr. A shell prints it once bwrap has set the
/// sandbox up and then becomes the program, so its absence means bwrap itself failed.
const SANDBOX_READY: &str = "bwrap sandbox ready\n";

/// Arguments that end a [`sandbox`] command: the program and its arguments follow them.
const SANDBOX_READY_EXEC: [&str; 3] = [
    "/bin/sh",
    "-c",
    "printf 'bwrap sandbox ready\\n' >&2; exec \"$0\" \"$@\"",
];

/// The output of a program run through [`SANDBOX_READY_EXEC`], without the ready line. Fails as a
/// harness failure naming bwrap when the line is missing.
fn sandbox_output(what: &str, out: std::process::Output) -> std::process::Output {
    let stderr = out
        .stderr
        .strip_prefix(SANDBOX_READY.as_bytes())
        .unwrap_or_else(|| {
            panic!(
                "{what}: harness failure: bwrap did not set up the sandbox (exit {:?})\n--- stderr ---\n{}",
                out.status.code(),
                String::from_utf8_lossy(&out.stderr)
            )
        })
        .to_vec();
    std::process::Output { stderr, ..out }
}

/// Reports cases skipped for want of bwrap. It writes to stderr directly, so the line shows even
/// when the test harness captures output. `scripts/guards/verify.py` reads these lines from its logs.
fn skip_bwrap(part: &str, reason: &str) {
    use std::io::Write as _;
    writeln!(std::io::stderr(), "SKIP bwrap: {part}: {reason}").expect("write to stderr");
}

/// Copies host zone files into a new zoneinfo folder, in order, each `(name, source)` under its
/// name; `source` ending in `->` makes a symbolic link to the rest instead.
fn zoneinfo_of(root: &Path, name: &str, files: &[(&str, &str)]) -> String {
    let dir = root.join(name);
    for (file, source) in files {
        let path = dir.join(file);
        fs::create_dir_all(path.parent().expect("a file has a parent")).expect("mkdir zoneinfo");
        match source.strip_prefix("-> ") {
            Some(target) => std::os::unix::fs::symlink(target, &path).expect("symlink"),
            None => {
                fs::copy(Path::new("/usr/share/zoneinfo").join(source), &path).expect("copy zone");
            }
        }
    }
    dir.display().to_string()
}

/// `ZoneId.systemDefault()` from `TZ` and from `/etc/localtime`, against OpenJDK under the same
/// environment. The `TZ` cases run both programs on the host. The `/etc/localtime` cases run them
/// in bwrap with a private `/etc` and, where a case needs one, a private `/usr/share/zoneinfo`;
/// where bwrap cannot run, they are skipped with a `SKIP bwrap:` line. The cases follow
/// tests/probes/DefaultZone.sh.
#[test]
fn java_time_default_zone_matches_openjdk() {
    assert_fixture_parity_all_modes("TimeDefaultZone", &[("TZ", "Europe/Paris")]);
    let workdir = TempDir::new().expect("failed to create temp dir");
    let class_name = "TimeDefaultZone";
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut class_paths = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut class_paths);
    for path in &class_paths {
        class_binaries.push(fs::read(path).expect("read fixture class"));
    }
    let exe = workdir.path().join(class_name);
    compile_program_to_executable_with_opts(
        &class_binaries,
        class_name,
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .unwrap_or_else(|e| panic!("{class_name} compilation failed: {e}"));
    let java = real_java();
    let zones = workdir.path().join("zones");
    let z = "/usr/share/zoneinfo";
    let args = |list: &[&str]| list.iter().map(|a| a.to_string()).collect::<Vec<_>>();
    let link = |text: &str| args(&["--symlink", text, "/etc/localtime"]);

    let mut cases = Vec::new();
    for tz in [
        "",
        ":Europe/Paris",
        "posix/Europe/Paris",
        "Europe/Paris",
        "America/Buenos_Aires",
        "Asia/Calcutta",
        "SystemV/EST5",
        "Etc/GMT+5",
        "EST5EDT",
        "UTC",
        "GMT",
        "GMT0",
        "UCT",
        "EST",
        "PST",
        ":PST",
        "UT",
        "Z",
        "utc",
        "UTC0",
        "garbage!",
        "Mars/Base",
        "Europe/paris",
        "GMT+5",
        "GMT-14",
        "GMT+0530",
        "GMT+5:30",
        "GMT+053",
        "GMT+05:30:15",
        "GMT+5:30:15",
        "GMT+05:30:00",
        "GMT+005",
        "GMT+18",
        "GMT-23",
        "GMT+0",
        "GMT-00:00",
        "GMT+24",
        "GMT+19",
        "GMT+5:3",
        "GMT+05:60",
        "GMT+053015",
        "GMT+",
        "gmt+5",
        "UTC+5",
        "<+03>-3",
        "<+053045>-5:30:45",
        "<+0001>-0:00:59",
        "<-1830>18:30",
        "CET-1CEST,M3.5.0,M10.5.0/3",
        "/usr/share/zoneinfo/Asia/Tokyo",
        "./Asia/Tokyo",
        "Asia//Tokyo",
        "Asia/Tokyo/",
        "::Asia/Tokyo",
        "posix/posix/Asia/Tokyo",
        ":posix/Asia/Tokyo",
        "posix/EST",
        "posix/GMT+5",
        " Asia/Tokyo",
        "posixrules",
        "localtime",
    ] {
        cases.push(ZoneCase {
            label: format!("TZ={tz:?}"),
            tz: Some(tz.to_owned()),
            bwrap: None,
        });
    }
    let tokyo_copy = zoneinfo_of(&zones, "copy", &[("tokyo", "Asia/Tokyo")]) + "/tokyo";
    let sydney_copy = zoneinfo_of(&zones, "copy2", &[("sydney", "Australia/Sydney")]) + "/sydney";
    let junk = zones.join("junk");
    fs::write(&junk, "not a zone file\n").expect("write junk");
    let junk = junk.display().to_string();
    let own = |name: &str, files: &[(&str, &str)]| zoneinfo_of(&zones, name, files);
    let with = |dir: String, localtime: &str| {
        args(&[
            "--ro-bind",
            &dir,
            z,
            "--ro-bind",
            localtime,
            "/etc/localtime",
        ])
    };
    let localtime_cases: Vec<(&str, Vec<String>)> = vec![
        ("link to Asia/Tokyo", link(&format!("{z}/Asia/Tokyo"))),
        ("relative link", link("../usr/share/zoneinfo/Europe/Rome")),
        (
            "link to posix/Asia/Tokyo",
            link(&format!("{z}/posix/Asia/Tokyo")),
        ),
        ("link to US/Pacific", link(&format!("{z}/US/Pacific"))),
        (
            "dangling link through zoneinfo/",
            link("/x/zoneinfo/Asia/Tokyo"),
        ),
        (
            "dangling link without zoneinfo/",
            link("/nowhere/Europe/Paris"),
        ),
        ("link with //", link(&format!("{z}//Asia/Tokyo"))),
        (
            "link with a trailing slash",
            link(&format!("{z}/Asia/Tokyo/")),
        ),
        ("link ending /.", link(&format!("{z}/Asia/Tokyo/."))),
        (
            "link with .. before zoneinfo/",
            link("/etc/zoneinfo/Asia/../../zoneinfo/Asia/Tokyo"),
        ),
        (
            "link with two zoneinfo/",
            link("/etc/zoneinfo/a/zoneinfo/Asia/Tokyo"),
        ),
        (
            "link through myzoneinfo/",
            link("/etc/myzoneinfo/Asia/Tokyo"),
        ),
        ("link to EST", link(&format!("{z}/EST"))),
        ("link to GMT+5", link("/etc/zoneinfo/GMT+5")),
        ("link to Mars/Base", link("/etc/zoneinfo/Mars/Base")),
        ("link to a directory", link(&format!("{z}/Asia"))),
        ("link to a copy outside zoneinfo", link(&tokyo_copy)),
        (
            "chain of links",
            args(&[
                "--symlink",
                "/etc/x",
                "/etc/localtime",
                "--symlink",
                &format!("{z}/Asia/Tokyo"),
                "/etc/x",
            ]),
        ),
        (
            "regular copy of Asia/Tokyo",
            args(&["--ro-bind", &tokyo_copy, "/etc/localtime"]),
        ),
        ("junk file", args(&["--ro-bind", &junk, "/etc/localtime"])),
        ("missing", Vec::new()),
        (
            "copy matching two names",
            with(
                own(
                    "two",
                    &[("Asia/Tokyo", "Asia/Tokyo"), ("Japan", "Asia/Tokyo")],
                ),
                &tokyo_copy,
            ),
        ),
        (
            "copy matching only an invalid name",
            with(
                own("invalid", &[("Asia/Aaa", "Australia/Sydney")]),
                &sydney_copy,
            ),
        ),
        (
            "copy matching only posix/",
            with(
                own("posix", &[("posix/Asia/Tokyo", "Asia/Tokyo")]),
                &tokyo_copy,
            ),
        ),
        (
            "copy among skipped names",
            with(
                own(
                    "skipped",
                    &[
                        ("Asia/Tokyo", "Asia/Tokyo"),
                        (".tokyo", "Asia/Tokyo"),
                        ("posixrules", "Asia/Tokyo"),
                        ("Sub/localtime", "Asia/Tokyo"),
                        (".hidden/Tokyo", "Asia/Tokyo"),
                    ],
                ),
                &tokyo_copy,
            ),
        ),
        (
            "copy behind a linked directory",
            with(
                own(
                    "linked",
                    &[("Asia/Tokyo", "Asia/Tokyo"), ("Zlink", "-> Asia")],
                ),
                &tokyo_copy,
            ),
        ),
        (
            "copy behind a loop",
            with(
                own("loop", &[("Asia/Tokyo", "Asia/Tokyo"), ("loop", "-> .")]),
                &tokyo_copy,
            ),
        ),
        (
            "copy with no match",
            with(own("none", &[("Asia/Seoul", "Asia/Seoul")]), &tokyo_copy),
        ),
    ];
    match bwrap_unavailable() {
        None => {
            for (label, bwrap) in localtime_cases {
                cases.push(ZoneCase {
                    label: format!("TZ unset, /etc/localtime {label}"),
                    tz: None,
                    bwrap: Some(bwrap),
                });
            }
        }
        Some(reason) => skip_bwrap(
            "java_time_default_zone_matches_openjdk",
            &format!("{} /etc/localtime cases: {reason}", localtime_cases.len()),
        ),
    }

    let class_dir = workdir.path().display().to_string();
    let java_home = java
        .parent()
        .and_then(Path::parent)
        .expect("java sits in <java.home>/bin");
    for case in &cases {
        let command = |program: &Path, program_args: &[&str]| {
            let mut command = match &case.bwrap {
                None => Command::new(program),
                Some(layout) => {
                    let mut command = sandbox(&[java_home, workdir.path()]);
                    command.args(layout).args(SANDBOX_READY_EXEC).arg(program);
                    command
                }
            };
            command.args(program_args);
            match &case.tz {
                Some(tz) => command.env("TZ", tz),
                None => command.env_remove("TZ"),
            };
            command
        };
        let sandboxed = |side: &str, out: std::process::Output| match case.bwrap {
            None => out,
            Some(_) => sandbox_output(&format!("{}, {side}", case.label), out),
        };
        let jvm = oracle::Java::wrap(command(
            &java,
            &[oracle::NO_PERF_DATA, "-cp", &class_dir, class_name],
        ))
        .output()
        .expect("failed to invoke java");
        let jvm = sandboxed("JVM", jvm);
        let ours = sandboxed("native", command(&exe, &[]).test_output(class_name));
        assert_same_output(&case.label, &ours, &jvm);
    }
}

/// Whether `posix/` is dropped depends on the system, not on the name of it that a program is told.
#[test]
fn a_zone_name_is_read_the_same_under_another_os_name() {
    for name in ["-Dos.name=Linux", "-Dos.name=\"Mac OS X\""] {
        let env = [("TZ", "posix/Asia/Tokyo"), ("JAVA_TOOL_OPTIONS", name)];
        assert_fixture_parity_all_modes("TimeDefaultZone", &env);
    }
}

/// Offsets, instants and every `now()` form, under each kind of `TZ` that needs no zone rules.
#[test]
fn java_time_offsets_and_now_match_openjdk() {
    for zone in ["UTC", "Etc/UTC", "GMT+5", "GMT-03:30"] {
        assert_fixture_parity_all_modes("TimeOffsets", &[("TZ", zone)]);
    }
}

/// Every `FormatStyle` pattern in the four locales that have date-time text, printed and parsed.
#[test]
fn java_time_localized_styles_match_openjdk() {
    assert_fixture_parity_all_modes("TimeLocalizedStyles", &[("TZ", "UTC")]);
}

#[test]
fn script_sensitive_date_text_is_correct_or_refused() {
    assert_fixture_parity_all_modes("ScriptDateData", &[("TZ", "UTC")]);
}

#[test]
fn script_date_text_keeps_shared_values_and_refuses_missing_values() {
    assert_fixture_parity_all_modes("ScriptDateReview", &[("TZ", "UTC")]);
}

#[test]
fn script_date_text_covers_zone_and_text_values() {
    assert_fixture_parity_all_modes("ScriptDateRound3", &[("TZ", "UTC")]);
    assert_fixture_parity_all_modes(
        "RootZone384",
        &[("TZ", "UTC"), ("ROOT_ZONE_CASES", "offsets")],
    );
}

#[test]
fn environment_script_uses_the_same_date_data_rule() {
    for settings in ["LANG=C.UTF-8@latin", "LC_CTYPE=C.UTF-8@cyrillic"] {
        let env = locale_environment(settings);
        let pairs: Vec<_> = env
            .iter()
            .map(|(name, value)| (name.as_str(), value.as_str()))
            .collect();
        assert_fixture_parity_all_modes("ScriptDateDefault", &pairs);
    }
}

/// The pattern of every requested template of `ofLocalizedPattern` in the four locales that have
/// date-time text, then formatting, parsing and the exceptions. Under GC stress and ASan only every
/// 50th template of the sweeps is resolved.
#[test]
fn java_time_localized_templates_match_openjdk() {
    let step = if under_gc_stress() || under_asan() {
        "50"
    } else {
        "1"
    };
    assert_fixture_parity_all_modes(
        "TimeLocalizedTemplates",
        &[("TZ", "UTC"), ("TEMPLATE_STEP", step)],
    );
}

/// Zone names for every available ID in the four locales that have them. Under GC stress and
/// ASan only every 25th ID gets its lines.
#[test]
fn java_time_zone_text_matches_openjdk() {
    let step = if under_gc_stress() || under_asan() {
        "25"
    } else {
        "1"
    };
    assert_fixture_parity_all_modes("TimeZoneText", &[("TZ", "UTC"), ("ZONETEXT_STEP", step)]);
}

/// `java.util.Date` in several default zones, and `java.util.TimeZone` for every available ID,
/// under a region `TZ` and a three-letter one, whose deprecation warning goes to stderr. Under GC
/// stress and ASan the Date sweep's stride is 100 times longer, about 930 days, which still
/// crosses the 1582 cutover, the local mean times before 1900 and both halves of the year in every
/// zone; and only every 25th ID gets its line.
#[test]
fn java_util_date_and_time_zone_match_openjdk() {
    let light = under_gc_stress() || under_asan();
    let (date_step, zone_step) = if light { ("100", "25") } else { ("1", "1") };
    assert_fixture_parity_all_modes(
        "UtilDates",
        &[("TZ", "America/Los_Angeles"), ("UTILDATES_STEP", date_step)],
    );
    for zone in ["Europe/Paris", "PST"] {
        assert_fixture_parity_all_modes(
            "UtilTimeZones",
            &[("TZ", zone), ("UTILTZ_STEP", zone_step)],
        );
    }
}

/// Every zone ID's rules and `java.util.TimeZone` from 2100 to 3000 agree with OpenJDK's
/// `java.time`, which follows the tz rules there: transitions, gaps and overlaps, offsets and
/// daylight saving in sample years. `TimeZone` is compared too, except for decision 0062's three
/// pinned zones. Under GC stress and ASan only every 25th ID gets its line.
#[test]
fn zone_rules_and_time_zones_through_3000_match_openjdk() {
    let step = if under_gc_stress() || under_asan() {
        "25"
    } else {
        "1"
    };
    assert_fixture_parity_all_modes("TimeZonesTo3000", &[("TZ", "UTC"), ("TZ3000_STEP", step)]);
}

#[test]
fn date_parse_matches_openjdk() {
    assert_fixture_parity_all_modes("DateParsing", &[]);
}

#[test]
fn simple_time_zone_matches_openjdk() {
    assert_fixture_parity_all_modes("SimpleTimeZones", &[]);
}

#[test]
fn calendar_builder_and_java_time_bridges_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarBuilders", &[]);
}

#[test]
fn the_fields_a_calendar_counts_as_set_and_their_order_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarSetFields", &[]);
}

/// A clone has its own copy of the time zone, the fields and what is set.
#[test]
fn a_calendar_clone_shares_nothing_with_the_original() {
    assert_fixture_parity_all_modes("CalendarCloneZone", &[]);
}

/// getTimeInMillis leaves what the JVM leaves in the fields, so a later clear or set reads the same
/// values, and the constructors split an hour into AM_PM and HOUR as the JVM does.
#[test]
fn a_calendar_holds_pending_fields_as_openjdk() {
    assert_fixture_parity_all_modes("CalendarPendingCompare", &[]);
}

#[test]
fn calendar_week_dates_and_week_counts_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarWeekDates", &[]);
}

#[test]
fn calendar_dates_around_the_gregorian_change_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarCutover", &[]);
}

#[test]
fn calendar_add_and_roll_leave_the_fields_openjdk_leaves() {
    assert_fixture_parity_all_modes("CalendarAddRoll", &[]);
}

#[test]
fn calendar_long_bounds_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarLongBounds", &[]);
}

#[test]
fn calendar_and_formatter_zone_state_match_jvm() {
    assert_fixture_parity_all_modes("ZoneState", &[]);
}

#[test]
fn calendar_fields_after_a_zone_change_match_openjdk() {
    assert_fixture_parity_all_modes("CalendarZoneFields", &[]);
}

#[test]
fn a_failed_date_parse_reports_the_index_openjdk_reports() {
    assert_fixture_parity_all_modes("DateFormatPositions", &[]);
}

#[test]
fn date_formats_after_a_zone_was_parsed_match_openjdk() {
    assert_fixture_parity_all_modes("DateFormatZoneSequences", &[]);
}

#[test]
fn simple_date_format_letters_name_the_fields_openjdk_names() {
    assert_fixture_parity_all_modes("TextDateFieldLetters", &[]);
}

#[test]
fn java_util_calendar_matches_openjdk() {
    let stress = std::env::var("JRT_GC_STRESS").is_ok_and(|v| !matches!(v.trim(), "" | "0"));
    let light = stress || under_asan();
    let (zones, step): (&[&str], &str) = if light {
        (&["America/Los_Angeles"], "41")
    } else {
        (&["America/Los_Angeles", "Europe/Paris", "PST"], "1")
    };
    for zone in zones {
        assert_fixture_parity_all_modes("UtilCalendars", &[("TZ", zone), ("UTILCAL_STEP", step)]);
    }
}

#[test]
fn java_text_simple_date_format_matches_openjdk() {
    let stress = std::env::var("JRT_GC_STRESS").is_ok_and(|v| !matches!(v.trim(), "" | "0"));
    let step = if stress || under_asan() { "37" } else { "1" };
    assert_fixture_parity_all_modes(
        "TextDateFormats",
        &[("TZ", "America/Los_Angeles"), ("TEXTDATE_STEP", step)],
    );
}

/// The java.time calls this build refuses name the data they lack. Each message is pinned here, so
/// the work that brings that data must delete its lines, and the whole test with
/// tests/fixtures/TimeGaps.java once every call works.
#[test]
fn java_time_gaps_name_their_missing_data() {
    let localized = "threw java.lang.UnsupportedOperationException: Localized date-time formats \
        for locale fr_FR need locale data, which is not in this build yet";
    let text = |locale: &str| {
        format!(
            "threw java.lang.UnsupportedOperationException: Date-time text for locale {locale} \
             needs locale data, which is not in this build yet"
        )
    };
    let day_period = |locale: &str| {
        format!(
            "threw java.lang.UnsupportedOperationException: Day period text for locale {locale} \
             needs locale data, which is not in this build yet"
        )
    };
    let japanese = "threw java.lang.UnsupportedOperationException: The year length, day of year \
        and year-of-era range of a Japanese date after +292278993-12-31 are not supported, because \
        OpenJDK's results there come from an overflow and follow no documented rule";
    let expected = [
        format!("ofLocalizedDate fr: {localized}"),
        format!(
            "localized pattern en_CA: {}",
            localized.replace("fr_FR", "en_CA")
        ),
        format!("text fr: {}", text("fr_FR")),
        format!("text en_CA: {}", text("en_CA")),
        format!("day period fr: {}", day_period("fr_FR")),
        format!("day period text en_CA: {}", day_period("en_CA")),
        "zone name fr: threw java.lang.UnsupportedOperationException: Time-zone names for locale \
             fr_FR need locale data, which is not in this build yet"
            .to_owned(),
        "chronology name fr: threw java.lang.UnsupportedOperationException: Chronology names \
             for locale fr_FR need locale data, which is not in this build yet"
            .to_owned(),
        format!("japanese length past rule: {japanese}"),
        format!("japanese day of year past rule: {japanese}"),
        format!("japanese day-of-year range past rule: {japanese}"),
        format!("japanese year-of-era range past rule: {japanese}"),
    ];
    let actual = run_fixture_natively("TimeGaps", &[("TZ", "UTC")], &[]);
    assert_eq!(actual.lines().collect::<Vec<_>>(), expected);
}

/// The SimpleTimeZone rules and the SimpleDateFormat number format this build refuses name the
/// call. Each message is pinned here, so the work that supports a call deletes its line, and the
/// whole test with tests/fixtures/DateGaps.java once every call works.
#[test]
fn date_gaps_name_the_call_they_refuse() {
    let year_end = |call: &str, which: &str| {
        format!(
            "threw java.lang.UnsupportedOperationException: {call}: a {which} rule that can fall \
             in the next or the previous year is not in this build, because OpenJDK's daylight \
             saving period for it follows no documented rule"
        )
    };
    let end = year_end("SimpleTimeZone.setEndRule", "end");
    let start = year_end("SimpleTimeZone.setStartRule", "start");
    let expected = [
        format!("end on or after December 28: {end}"),
        format!("start on or after December 28: {start}"),
        format!("end on or before January 3: {end}"),
        format!("start on or before January 3: {start}"),
        format!("end on the fifth Friday of December: {end}"),
        format!("end on the fifth Friday from the end of January: {end}"),
        format!(
            "constructor with such an end: {}",
            year_end("SimpleTimeZone constructor", "end")
        ),
        "setNumberFormat to another format: threw java.lang.UnsupportedOperationException: \
         SimpleDateFormat.setNumberFormat with another number format is not in this build, \
         because the formatter writes and reads digits itself"
            .to_owned(),
    ];
    let actual = run_fixture_natively("DateGaps", &[("TZ", "UTC")], &[]);
    assert_eq!(actual.lines().collect::<Vec<_>>(), expected);

    let mut root_expected = Vec::new();
    for pattern in ["z", "zzzz", "Z", "ZZZZ"] {
        for explicit in [false, true] {
            for input in [
                "EST",
                "EDT",
                "UTC",
                "PDT",
                "Kyiv (+1)",
                "bogus",
                " EST",
                " GMT",
                " GMT+01:30",
                " GMT+24:00",
                " GMT+5:30",
            ] {
                root_expected.push(format!("{pattern}|{explicit}|{input}=refused"));
            }
        }
    }
    for pattern in ["z", "zzzz", "Z", "ZZZZ"] {
        for explicit in [false, true] {
            for (default, own) in [
                ("UTC", "Asia/Tokyo"),
                ("UTC", "Europe/London"),
                ("Europe/London", "Asia/Tokyo"),
            ] {
                root_expected.push(format!(
                    "zone|{default}|{own}|{pattern}|{explicit}| GMT+01:30=refused|{own}"
                ));
            }
        }
    }
    let root = run_fixture_natively(
        "RootZone384",
        &[("TZ", "UTC"), ("ROOT_ZONE_CASES", "refusals")],
        &[],
    );
    assert_eq!(
        root.lines().map(str::to_owned).collect::<Vec<_>>(),
        root_expected
    );
}

#[test]
fn date_zone_daylight_matches_openjdk() {
    assert_fixture_parity_all_modes("DateZoneDaylight", &[]);
}

#[test]
fn date_zone_names_match_openjdk() {
    assert_fixture_parity_all_modes("DateZoneNames", &[]);
}

#[test]
fn root_zone_formatting_matches_openjdk() {
    assert_fixture_parity_all_modes("RootZoneFormat392", &[("TZ", "America/Los_Angeles")]);
}

#[test]
fn caller_zone_strings_match_openjdk() {
    assert_fixture_parity_all_modes("CallerZoneStrings", &[("TZ", "UTC")]);
}

/// Empty caller cells request locale zone names that this build does not supply.
#[test]
fn empty_caller_zone_strings_are_refused() {
    let expected = [
        "empty standard format=refused",
        "unread empty standard=WS",
        "empty before daylight=refused",
        "empty unchanged=true",
        "unread empty daylight=West standard",
        "empty daylight format=refused",
        "empty before short daylight=refused",
        "null standard format=refused",
        "null before daylight=refused",
        "null unchanged=true",
        "empty paired long=refused",
        "empty paired zone unchanged=true",
        "empty paired cell unchanged=true",
        "null paired short=refused",
        "null paired zone unchanged=true",
        "null paired cell unchanged=true",
        "unread later cell=parsed",
        "custom before later name=refused",
        "custom before later column=refused",
        "GMT bypass=parsed",
        "numeric bypass=parsed",
        "custom unchanged=true",
        "root empty=refused",
        "script empty=refused",
        "numeric format bypass=-0800",
        "numeric parse reads name=refused",
        "missing zone bypass=GMT+00:00",
    ];
    let actual = run_fixture_natively("CallerZoneStringGaps", &[("TZ", "UTC")], &[]);
    assert_eq!(actual.lines().collect::<Vec<_>>(), expected);
}

/// The texts of a parse whose fields disagree or do not make the type asked for.
#[test]
fn time_parse_messages_match_openjdk() {
    assert_fixture_parity_all_modes("TimeParseMessages", &[]);
}

/// Chronologies and zone rules providers that the class path's service files list are found as
/// `java -cp` finds them: zones registered when `ZoneRulesProvider` initializes, chronologies
/// instantiated again on every lookup that misses the built-in ones, in class path order. A
/// provider that is missing or fails to instantiate throws the JVM's error where the JVM throws
/// it. `--check` compiles the same class path.
#[test]
fn time_providers_match_java_cp() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("time-providers");
    let mut sources: Vec<String> = fs::read_dir(root.join("src/tp"))
        .expect("source dir")
        .map(|entry| entry.expect("entry").path().display().to_string())
        .collect();
    sources.sort();
    let mut args = vec!["-proc:none", "-d", "main"];
    args.extend(sources.iter().map(String::as_str));
    run_tool(work, "javac", &args);
    for listing in ["good", "broken", ""] {
        let classpath = if listing.is_empty() {
            "main".to_owned()
        } else {
            format!("main:{}", root.join(listing).display())
        };
        let jvm = java_classpath(work, &classpath, "tp.Main");
        assert!(jvm.contains("of Paris again"), "{jvm}");
        assert_eq!(
            compile_and_run_classpath(work, &classpath, Some("tp.Main")),
            jvm,
            "class path {classpath}"
        );
    }

    let good = format!("main:{}", root.join("good").display());
    let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
        .current_dir(work)
        .args(["--check", "-cp", &good, "--main", "tp.Main"])
        .arg("--stdlib")
        .arg(stdlib_dir())
        .output()
        .expect("failed to run brolgac");
    assert!(
        out.status.success(),
        "{}{}",
        String::from_utf8_lossy(&out.stdout),
        String::from_utf8_lossy(&out.stderr)
    );
}

#[test]
fn chronology_resolves_months_and_days_as_openjdk() {
    assert_fixture_parity_all_modes("TimeResolveDate", &[]);
}

#[test]
fn week_pattern_letters_and_aligned_weeks_match_openjdk() {
    assert_fixture_parity_all_modes("TimeWeekDates", &[]);
}

#[test]
fn week_letters_parse_next_to_numbers_like_openjdk() {
    assert_fixture_parity_all_modes("TimeWeekLetterParsing", &[]);
}

#[test]
fn week_letters_format_like_openjdk() {
    assert_fixture_parity_all_modes("TimeWeekLetterFormatting", &[]);
}

#[test]
fn week_letters_on_custom_values_format_like_openjdk() {
    assert_fixture_parity_all_modes("TimeWeekLetterCustomValues", &[]);
}

#[test]
fn wide_numbers_format_like_openjdk() {
    assert_fixture_parity_all_modes("TimeWideNumbers", &[]);
}

/// `resolveDate` documents that the day of the week is the next or same one once the weeks are
/// added, and `WeekFields` that smart mode takes a week 53 into the following year. A JVM counts
/// the day of the week as days and refuses the week.
#[test]
fn week_dates_follow_the_documentation_where_openjdk_does_not() {
    let expected = [
        "1: 2024-02-12 | 2024-01-08",
        "4: 2024-02-08 | 2024-01-11",
        "7: 2024-02-11 | 2024-01-14",
        "8: 2024-02-19 | 2024-01-15",
        "15: 2024-02-26 | 2024-01-22",
        "0: 2024-02-04 | 2024-01-07",
        "-6: 2024-02-05 | 2024-01-01",
        "-7: 2024-01-28 | 2023-12-31",
        "-9223372036854775808: ArithmeticException | ArithmeticException",
        "9223372036854775807: ArithmeticException | ArithmeticException",
        "2025-02-05",
        "1: ThaiBuddhist BE 2567-02-12 | ThaiBuddhist BE 2567-01-08",
        "4: ThaiBuddhist BE 2567-02-08 | ThaiBuddhist BE 2567-01-11",
        "7: ThaiBuddhist BE 2567-02-11 | ThaiBuddhist BE 2567-01-14",
        "8: ThaiBuddhist BE 2567-02-19 | ThaiBuddhist BE 2567-01-15",
        "15: ThaiBuddhist BE 2567-02-26 | ThaiBuddhist BE 2567-01-22",
        "0: ThaiBuddhist BE 2567-02-04 | ThaiBuddhist BE 2567-01-07",
        "-6: ThaiBuddhist BE 2567-02-05 | ThaiBuddhist BE 2567-01-01",
        "-7: ThaiBuddhist BE 2567-01-28 | ThaiBuddhist BE 2566-12-31",
        "-9223372036854775808: ArithmeticException | ArithmeticException",
        "9223372036854775807: ArithmeticException | ArithmeticException",
        "ThaiBuddhist BE 2568-02-05",
        "1: Minguo ROC 113-02-12 | Minguo ROC 113-01-08",
        "4: Minguo ROC 113-02-08 | Minguo ROC 113-01-11",
        "7: Minguo ROC 113-02-11 | Minguo ROC 113-01-14",
        "8: Minguo ROC 113-02-19 | Minguo ROC 113-01-15",
        "15: Minguo ROC 113-02-26 | Minguo ROC 113-01-22",
        "0: Minguo ROC 113-02-04 | Minguo ROC 113-01-07",
        "-6: Minguo ROC 113-02-05 | Minguo ROC 113-01-01",
        "-7: Minguo ROC 113-01-28 | Minguo ROC 112-12-31",
        "-9223372036854775808: ArithmeticException | ArithmeticException",
        "9223372036854775807: ArithmeticException | ArithmeticException",
        "Minguo ROC 114-02-05",
        "1: Japanese Reiwa 6-02-12 | Japanese Reiwa 6-01-08",
        "4: Japanese Reiwa 6-02-08 | Japanese Reiwa 6-01-11",
        "7: Japanese Reiwa 6-02-11 | Japanese Reiwa 6-01-14",
        "8: Japanese Reiwa 6-02-19 | Japanese Reiwa 6-01-15",
        "15: Japanese Reiwa 6-02-26 | Japanese Reiwa 6-01-22",
        "0: Japanese Reiwa 6-02-04 | Japanese Reiwa 6-01-07",
        "-6: Japanese Reiwa 6-02-05 | Japanese Reiwa 6-01-01",
        "-7: Japanese Reiwa 6-01-28 | Japanese Reiwa 5-12-31",
        "-9223372036854775808: ArithmeticException | ArithmeticException",
        "9223372036854775807: ArithmeticException | ArithmeticException",
        "Japanese Reiwa 7-02-05",
        "2021-12-26",
    ];
    assert_eq!(
        run_fixture_natively("TimeWeekDatesDocumented", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// `JapaneseChronology.resolveDate` documents that strict mode refuses an aligned week whose day
/// is in another month or year, and that a named day is the next or same one. A JVM refuses the
/// fields in strict and smart mode.
#[test]
fn japanese_week_dates_follow_the_documentation() {
    // The fields, the strict answer, and the smart and lenient one.
    let cases = [
        ("2024-2 week 2 aligned 3", "Reiwa 6-02-10", "Reiwa 6-02-10"),
        ("2024-2 week 2 day 3", "Reiwa 6-02-14", "Reiwa 6-02-14"),
        ("2024-2 week 5 aligned 1", "Reiwa 6-02-29", "Reiwa 6-02-29"),
        ("2024-2 week 5 day 4", "Reiwa 6-02-29", "Reiwa 6-02-29"),
        (
            "2024-2 week 5 aligned 2",
            "refused: different month",
            "Reiwa 6-03-01",
        ),
        (
            "2024-2 week 5 day 3",
            "refused: different month",
            "Reiwa 6-03-06",
        ),
        ("2024 week 2 aligned 3", "Reiwa 6-01-10", "Reiwa 6-01-10"),
        ("2024 week 2 day 3", "Reiwa 6-01-10", "Reiwa 6-01-10"),
        ("2024 week 53 aligned 2", "Reiwa 6-12-31", "Reiwa 6-12-31"),
        ("2024 week 53 day 2", "Reiwa 6-12-31", "Reiwa 6-12-31"),
        (
            "2024 week 53 aligned 3",
            "refused: different year",
            "Reiwa 7-01-01",
        ),
        (
            "2024 week 53 day 3",
            "refused: different year",
            "Reiwa 7-01-01",
        ),
        (
            "2019-4 week 5 aligned 2",
            "Heisei 31-04-30",
            "Heisei 31-04-30",
        ),
        (
            "2019-4 week 5 day 3",
            "refused: different month",
            "Reiwa 1-05-01",
        ),
        ("2019 week 18 aligned 3", "Reiwa 1-05-02", "Reiwa 1-05-02"),
        ("2019 week 18 day 3", "Reiwa 1-05-01", "Reiwa 1-05-01"),
    ];
    let expected: Vec<String> = cases
        .iter()
        .flat_map(|(fields, strict, other)| {
            [("STRICT", strict), ("SMART", other), ("LENIENT", other)]
                .map(|(style, date)| format!("{fields} {style} {date}"))
        })
        .collect();
    assert_eq!(
        run_fixture_natively("TimeJapaneseWeeksDocumented", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

#[test]
fn japanese_lenient_week_dates_with_aligned_days_match_openjdk() {
    assert_fixture_parity_all_modes("TimeJapaneseAlignedDays", &[]);
}

#[test]
fn chronology_resolves_years_of_era_as_openjdk() {
    assert_fixture_parity_all_modes("TimeResolveEra", &[]);
}

#[test]
fn time_user_temporals_match_openjdk() {
    assert_fixture_parity_all_modes("TimeUserTemporals", &[]);
}

/// Runs a `MessageFormat` fixture under `TZ=America/Los_Angeles` in all three modes, and returns
/// which kinds of formatting the program links: whether any `SimpleDateFormat`, `ListFormat`,
/// `DateTimeFormatter` or `JapaneseDate` method survives reachability, with and without the Java
/// optimizer alike.
fn message_fixture_links(class_name: &str) -> [bool; 4] {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let (unopt, opt) = assert_class_dir_parity_in(
        workdir.path(),
        class_name,
        &[Invocation {
            env: &[("TZ", "America/Los_Angeles")],
            ..Default::default()
        }],
        Default::default(),
        None,
        IrText::Keep,
    );
    let links = |artifacts: &CompileArtifacts| {
        [
            "jm_java_text_SimpleDateFormat_",
            "jm_java_text_ListFormat_",
            "jm_java_time_format_DateTimeFormatter_",
            "jm_java_time_chrono_JapaneseDate_",
        ]
        .map(|symbol| artifacts.java_ir_before_opt().contains(symbol))
    };
    assert_eq!(links(&unopt), links(&opt), "{class_name}");
    links(&opt)
}

/// Whether the program links date formatting.
fn message_fixture_links_dates(class_name: &str) -> bool {
    message_fixture_links(class_name)[0]
}

/// `MessageFormat.parse` gives the arguments the JVM gives where one has no text after it or occurs
/// more than once.
#[test]
fn message_format_parses_repeated_arguments_as_on_openjdk() {
    assert_fixture_parity_all_modes("MessageFormatRepeated", &[]);
}

/// `MessageFormat` date and time elements, with patterns built at run time: every style and a
/// custom pattern, a `Date` and a `Long`, `toPattern`, parsing and the errors.
#[test]
fn message_format_date_and_time_elements_match_openjdk() {
    assert!(message_fixture_links_dates("MessageDates"));
}

/// A program whose `MessageFormat` patterns are all constants with no date or time element
/// behaves as on the JVM through every entry the compiler sends them to, and links no date
/// formatting.
#[test]
fn constant_date_free_message_patterns_link_no_date_formatting() {
    assert!(!message_fixture_links_dates("MessageDateFree"));
}

/// A plain `{n}` element given a `Date` formats it in the short date and time styles, through the
/// argument, though the pattern is constant and date-free.
#[test]
fn a_plain_message_element_formats_a_date_argument_like_openjdk() {
    assert!(message_fixture_links_dates("MessageDateArgument"));
}

/// Date-free constant patterns and date patterns in one program; subformats taken out of or put
/// into a message bring back date elements through choice patterns; a subclass's `applyPattern`
/// runs only when called.
#[test]
fn date_free_and_date_message_patterns_mix_like_openjdk() {
    assert!(message_fixture_links_dates("MessageDatesMixed"));
}

/// Log messages with parameters go through `MessageFormat` with a pattern read at run time; a
/// program that logs and makes no `Date` links no date formatting.
#[test]
fn log_message_parameters_link_no_date_formatting() {
    assert!(!message_fixture_links_dates("MessageLogging"));
}

/// A log message's plain `{n}` element given a `Date` formats it as `MessageFormat` does.
#[test]
fn a_log_message_formats_a_date_argument_like_openjdk() {
    assert!(message_fixture_links_dates("MessageLoggingDate"));
}

/// `MessageFormat` list and `java.time` elements with patterns built at run time, and constant
/// ones, including choices the program puts into a message whose own pattern has none.
#[test]
fn message_format_list_and_java_time_elements_match_openjdk() {
    // Printing a date's text fields links no calendar the program does not name.
    let [_, lists, _, japanese] = message_fixture_links("MessageTypes");
    assert_eq!([lists, japanese], [true, false]);
    let [_, lists, ..] = message_fixture_links("MessageTypesConstant");
    assert!(lists);
}

/// A program whose patterns name only `date` and `time`, or no such element, links neither
/// `ListFormat` nor `java.time`'s formatter.
#[test]
fn message_patterns_without_the_newer_elements_link_no_list_formatting() {
    assert_eq!(
        message_fixture_links("MessageDatesConstant"),
        [true, false, false, false]
    );
    let [_, lists, formatter, _] = message_fixture_links("MessageDateFree");
    assert_eq!([lists, formatter], [false, false]);
}

/// Custom zone IDs, the default zone made from them and zone names behave as on the JVM, and
/// link no regex engine.
#[test]
fn the_default_zone_links_no_regex_engine() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    let class_name = "TimeZoneCustomIds";
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let (unopt, opt) = assert_class_dir_parity_in(
        workdir.path(),
        class_name,
        &[Invocation {
            env: &[("TZ", "UTC")],
            ..Default::default()
        }],
        Default::default(),
        None,
        IrText::Keep,
    );
    for artifacts in [&unopt, &opt] {
        let ir = artifacts.java_ir_before_opt();
        assert!(ir.contains("jm_java_util_DefaultZone_"));
        assert!(!ir.contains("jm_java_util_regex_"));
    }
}

/// Every `%t` and `%T` conversion and every kind of argument, with the errors, gives what the JVM
/// gives.
#[test]
fn date_and_time_conversions_match_openjdk() {
    assert_fixture_parity_all_modes("FormatDates", &[("TZ", "UTC")]);
}

/// Every method that takes a format string prints dates as on the JVM, as do user streams that
/// override `format`, a method reference and `SimpleFormatter`.
#[test]
fn every_format_method_formats_dates_as_on_openjdk() {
    assert_fixture_parity_all_modes("FormatDateRoutes", &[("TZ", "UTC")]);
}

/// Each method that formats uses the default locale that it documents, and an argument that is a
/// calendar or a date and a `TemporalAccessor` too is read as the first.
#[test]
fn format_methods_use_their_documented_default_locale() {
    assert_fixture_parity_all_modes("FormatDefaultLocale", &[("TZ", "UTC")]);
}

/// What `format` and `printf` of `PrintStream` and `PrintWriter` ask of a subclass and of the
/// target below, their lock, closed and failing targets, and what a `Formattable` is given.
#[test]
fn format_targets_are_written_as_openjdk_writes_them() {
    assert_fixture_parity_all_modes("FormatTargets", &[]);
}

/// Whether a program links the date conversions, and whether it links a default zone.
fn format_fixture_links(class_name: &str) -> [bool; 2] {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let (unopt, opt) = assert_class_dir_parity_in(
        workdir.path(),
        class_name,
        &[Invocation {
            env: &[("TZ", "UTC")],
            ..Default::default()
        }],
        Default::default(),
        None,
        IrText::Keep,
    );
    let links = |artifacts: &CompileArtifacts| {
        [
            "jm_java_util_CalendarConversions_",
            "jm_java_util_DefaultZone_",
        ]
        .map(|symbol| artifacts.java_ir_before_opt().contains(symbol))
    };
    assert_eq!(links(&unopt), links(&opt), "{class_name}");
    links(&opt)
}

/// A program whose format strings are all constants without `%t` links no date conversion, though
/// it boxes longs and logs.
#[test]
fn constant_date_free_format_strings_link_no_date_conversions() {
    assert!(!format_fixture_links("FormatDateFree")[0]);
}

/// A format known only at run time links the conversions, and no default zone where the program
/// boxes no `long` and makes no `Date`.
#[test]
fn a_run_time_format_without_a_long_or_date_links_no_default_zone() {
    assert_eq!(
        format_fixture_links("FormatDateRuntimeNumbers"),
        [true, false]
    );
}

/// A date conversion of a date, a time or an offset links no default zone.
#[test]
fn constant_date_conversions_of_a_local_date_or_time_link_no_default_zone() {
    assert_eq!(format_fixture_links("FormatDateLocalDate"), [true, false]);
}

#[test]
fn zone_name_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("ZoneNameParse", &[("TZ", "UTC")]);
}

#[test]
fn zone_name_offsets_match_openjdk() {
    assert_fixture_parity_all_modes("ZoneNameOffsets", &[("TZ", "UTC")]);
}

/// Every offset style followed by every kind of element, read back, and what each reads from other texts.
#[test]
fn time_offset_patterns_match_openjdk() {
    assert_fixture_parity_all_modes("TimeOffsetPatterns", &[]);
}

/// Where a parse fails and what it says: fractions, invalid fields, day periods, quarters and zones.
#[test]
fn time_parse_faults_match_openjdk() {
    assert_fixture_parity_all_modes("TimeParseFaults", &[]);
}

/// Zone letters and `TimeZone` names for offsets under a second, under a minute and past 100 hours.
#[test]
fn zone_sign_limits_match_openjdk() {
    assert_fixture_parity_all_modes("ZoneSignLimits", &[]);
}

/// Counts of `B` and `v` letters that no pattern takes, and month names that are null.
#[test]
fn pattern_letter_counts_and_null_months_match_openjdk() {
    assert_fixture_parity_all_modes("PatternLetters", &[]);
}

#[test]
fn an_offset_as_the_zone_parses_and_prints_like_openjdk() {
    assert_fixture_parity_all_modes("OffsetZoneParsing", &[]);
}
