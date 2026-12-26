//! Whole programs: JIT runs, generated fuzz programs.

use std::{
    fs,
    path::Path,
    process::{Command, Stdio},
};

use brolgac::{CompileArtifacts, CompilerError, OptConfig};
use tempfile::TempDir;

use super::common::{
    CachedJavac, JIT_STDLIB, assert_jit_cli_parity, classes_with_stdlib, collect_files_with_ext,
    compile_java_stages, compile_program_to_executable_with_opts, fixture, javac_command,
    log_compile, runtime_staticlib, spawn_in_test, stdlib_classes, stdlib_dir, test_build,
    workspace_root,
};
use crate::{
    oracle,
    test_program::{self, TestProgram},
};

#[cfg(feature = "test-jit-cache")]
use super::common::{
    assert_same_output, javac_with_stdlib, jit_repeats_plain_run, join_rethrowing,
};
#[cfg(feature = "test-jit-cache")]
use brolgac::{ProgramSettings, VerifyCodegen};
#[cfg(feature = "test-jit-cache")]
use std::path::PathBuf;

fn run_program_jit_with_opts(
    class_binaries: &[Vec<u8>],
    entry_class: &str,
    opt_config: OptConfig,
) -> Result<(i32, CompileArtifacts), CompilerError> {
    let opt_config = test_build(opt_config);
    brolgac::run_program_jit_with_opts(class_binaries, entry_class, opt_config.clone())
        .inspect(|(_, artifacts)| log_compile(class_binaries, entry_class, &opt_config, artifacts))
}

#[test]
fn jit_run_matches_openjdk() {
    let fixtures = workspace_root().join("tests").join("fixtures");
    assert_jit_cli_parity(&[fixtures.join("SmokeExit.java")], "SmokeExit", &[]);
    assert_jit_cli_parity(
        &[fixtures.join("RecordsAndSwitches.java")],
        "RecordsAndSwitches",
        &[],
    );
    assert_jit_cli_parity(
        &[fixtures.join("GcStackMapStress.java")],
        "GcStackMapStress",
        &[],
    );
    // Cooperative programs that start no task: the inline lock paths read the runtime's monitor
    // globals, and a synchronized method that cannot throw has no exit handler.
    for name in ["WaitWithoutTasks", "SyncNoThrow"] {
        assert_jit_cli_parity(&[fixtures.join(format!("tasks/{name}.java"))], name, &[]);
    }
}

/// `--run` compiles the same code with the codegen verifier off and on. The cache keeps an entry
/// for each, and a run reads and writes only the entry of its own setting.
#[cfg(feature = "test-jit-cache")]
#[test]
fn jit_cache_keeps_one_entry_per_verifier_setting() {
    use std::{collections::BTreeMap, os::unix::fs::MetadataExt};

    if jit_repeats_plain_run() {
        return;
    }
    // Lambdas and method references, so that the code holds trampolines.
    let entry = "PrimitiveStreamBridges";
    let (_work, classes) = javac_with_stdlib(&[fixture(&format!("{entry}.java"))]);
    let cache = TempDir::new().expect("cache folder");
    let run = |verify_codegen| {
        let opt = OptConfig {
            verify_codegen,
            ..test_build(OptConfig::all_enabled())
        };
        let (exit_code, _) = brolgac::jit_cache::run(
            cache.path(),
            &classes,
            entry,
            &opt,
            ProgramSettings::default(),
            &[],
        )
        .expect("a run through the cache");
        assert_eq!(exit_code, 0);
    };
    // Each entry with its inode and length, which change when a compile writes it.
    let entries = || -> BTreeMap<PathBuf, (u64, u64)> {
        fs::read_dir(cache.path())
            .expect("read the cache folder")
            .map(|e| e.expect("cache folder entry").path())
            .filter(|p| p.extension().is_some_and(|x| x == "jit"))
            .map(|p| {
                let meta = fs::metadata(&p).expect("entry metadata");
                (p, (meta.ino(), meta.len()))
            })
            .collect()
    };

    run(VerifyCodegen::Off);
    let off_only = entries();
    assert_eq!(off_only.len(), 1);
    let off = off_only.keys().next().expect("one entry").clone();
    run(VerifyCodegen::On);
    let both = entries();
    assert_eq!(both.len(), 2, "each setting has its own entry");
    let on = both
        .keys()
        .find(|p| **p != off)
        .expect("a second entry")
        .clone();
    let recorded = brolgac::jit_cache::recorded_module(&off);
    assert!(
        brolgac::jit_cache::recorded_module(&on) == recorded,
        "the verifier changed the recorded code or its relocations"
    );

    run(VerifyCodegen::Off);
    run(VerifyCodegen::On);
    assert_eq!(entries(), both, "warm runs write nothing");

    // A damaged entry is replaced by the next run that reads it, which shows whose it is.
    for (own, other, path) in [
        (VerifyCodegen::Off, VerifyCodegen::On, &off),
        (VerifyCodegen::On, VerifyCodegen::Off, &on),
    ] {
        fs::write(path, b"damaged").expect("damage the entry");
        run(other);
        assert_eq!(fs::read(path).expect("read the entry"), b"damaged");
        run(own);
        assert!(
            brolgac::jit_cache::recorded_module(path) == recorded,
            "a whole entry again"
        );
    }
}

/// The test build's cache of `--run` compiles (`brolgac::jit_cache`). Runs with no cache, from an
/// empty one and from a warm one print the same bytes as each other and as the JVM. A GC stress
/// run takes the plain run's entry. A damaged entry is a miss that the compile replaces, and two
/// runs racing on one key both succeed. The cache is compiled in only with the `test-jit-cache`
/// feature, which `scripts/guards/verify.py` passes, so a plain `cargo test` does not run this.
#[cfg(feature = "test-jit-cache")]
#[test]
fn jit_cache_runs_print_what_uncached_runs_print() {
    use std::os::unix::fs::MetadataExt;

    if jit_repeats_plain_run() {
        return;
    }
    let entry = "RecordsAndSwitches";
    let classes = TempDir::new().expect("class directory");
    compile_java_stages(&[vec![fixture(&format!("{entry}.java"))]], classes.path());
    let jvm = oracle::java()
        .arg("-cp")
        .arg(classes.path())
        .arg(entry)
        .output()
        .expect("failed to invoke java");
    let mut inputs = Vec::new();
    collect_files_with_ext(stdlib_dir(), "class", &mut inputs);
    collect_files_with_ext(classes.path(), "class", &mut inputs);
    inputs.sort();

    let run = |cache: Option<&Path>, env: &[(&str, &str)], label: &str| {
        let mut cmd = Command::new(env!("CARGO_BIN_EXE_brolgac"));
        cmd.args(&inputs)
            .args(["--main", entry, "--run"])
            .env_remove("BROLGAC_TEST_JIT_CACHE")
            .envs(env.iter().copied());
        if let Some(cache) = cache {
            cmd.env("BROLGAC_TEST_JIT_CACHE", cache);
        }
        let what = format!("{entry} JIT {label}");
        let out = cmd.test_output(&what);
        assert_same_output(&what, &out, &jvm);
        out
    };
    let only_entry = |cache: &Path| {
        let entries: Vec<PathBuf> = fs::read_dir(cache)
            .expect("read the cache folder")
            .map(|e| e.expect("cache folder entry").path())
            .filter(|p| p.extension().is_some_and(|x| x == "jit"))
            .collect();
        assert_eq!(entries.len(), 1, "one entry in {}", cache.display());
        let meta = fs::metadata(&entries[0]).expect("entry metadata");
        (entries[0].clone(), meta.ino(), meta.len())
    };
    let same = |label: &str, a: &std::process::Output, b: &std::process::Output| {
        assert_eq!(a.status.code(), b.status.code(), "{label}: exit code");
        assert_eq!(a.stdout, b.stdout, "{label}: stdout");
        assert_eq!(a.stderr, b.stderr, "{label}: stderr");
    };

    let off = run(None, &[], "without a cache");
    let cache = TempDir::new().expect("cache folder");
    same("cold", &run(Some(cache.path()), &[], "cold"), &off);
    let (path, inode, len) = only_entry(cache.path());
    same("warm", &run(Some(cache.path()), &[], "warm"), &off);
    let stress = [("JRT_GC_STRESS", "1")];
    same(
        "warm under stress",
        &run(Some(cache.path()), &stress, "warm under stress"),
        &run(None, &stress, "under stress without a cache"),
    );
    assert_eq!(
        only_entry(cache.path()),
        (path.clone(), inode, len),
        "hits leave the entry"
    );

    let whole = fs::read(&path).expect("read the entry");
    fs::write(&path, &whole[..whole.len() / 2]).expect("truncate the entry");
    same(
        "truncated",
        &run(Some(cache.path()), &[], "truncated"),
        &off,
    );
    let (_, replaced, _) = only_entry(cache.path());
    assert_ne!(replaced, inode, "the compile replaced the entry");
    same("replaced", &run(Some(cache.path()), &[], "replaced"), &off);
    assert_eq!(
        only_entry(cache.path()).1,
        replaced,
        "the replacement is a whole entry"
    );

    let race = TempDir::new().expect("cache folder");
    std::thread::scope(|scope| {
        let runs: Vec<_> = (0..2)
            .map(|i| {
                let (run, race) = (&run, race.path());
                scope.spawn(move || run(Some(race), &[], &format!("racing {i}")))
            })
            .collect();
        for r in runs {
            same("racing", &join_rethrowing(r), &off);
        }
    });
    only_entry(race.path());
}

#[test]
fn jit_in_process_repeated_execution() {
    const CHILD: &str = "BROLGAC_TEST_REPEATED_JIT_CLASSES";
    const CASES: [&str; 2] = ["PrimitivesAndBitwise", "GcStackMapStress"];

    if let Some(classes) = std::env::var_os(CHILD) {
        // Both runs share a process so the second run tests runtime reset. On aarch64 each run
        // reserves a large JIT arena, and the program's address-space limit holds only one, so
        // the second run also needs the first to have freed its own.
        for entry in CASES {
            let binaries = classes_with_stdlib(&Path::new(&classes).join(entry));
            let (exit_code, _) =
                run_program_jit_with_opts(&binaries, entry, OptConfig::all_enabled())
                    .expect("in-process JIT run failed");
            assert_eq!(exit_code, 0, "unexpected JIT exit code for {entry}");
        }
        return;
    }

    let classes = TempDir::new().expect("class directories for both runs");
    for entry in CASES {
        let out = classes.path().join(entry);
        fs::create_dir(&out).expect("create fixture class directory");
        compile_java_stages(&[vec![fixture(&format!("{entry}.java"))]], &out);
    }
    let out = Command::new(std::env::current_exe().expect("test binary path"))
        .args(["--exact", "programs::jit_in_process_repeated_execution"])
        .env(CHILD, classes.path())
        .env(JIT_STDLIB, stdlib_dir())
        .test_output("PrimitivesAndBitwise and GcStackMapStress (repeated JIT)");
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(
        out.status.success() && stdout.contains("\ntest result: ok. 1 passed;"),
        "expected exactly one passing repeated JIT test, got {}\n{stdout}\n{}",
        out.status,
        String::from_utf8_lossy(&out.stderr),
    );
}

/// Seeds of the differential fuzzer (`crates/brolga-fuzz`). Each is a generated program, run on
/// the JVM and compiled with the optimizer on and off. Long runs are `just fuzz`.
const FUZZ_SEEDS: &[u64] = &[
    0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25,
    26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49,
];

/// Percent of method bodies in the fuzz seeds that must run to their end on the JVM.
const FUZZ_BODIES_ENDED_FLOOR: f64 = 35.0;

/// Percent of class and enum initializers in the fuzz seeds that must not fail on the JVM.
const FUZZ_INIT_SURVIVED_FLOOR: f64 = 85.0;

#[test]
fn fuzz_seeds_match_openjdk() {
    use std::sync::Mutex;
    use std::sync::atomic::{AtomicUsize, Ordering};

    let started = std::time::Instant::now();
    let workers = std::thread::available_parallelism().map_or(4, |n| n.get());
    let next = AtomicUsize::new(0);
    let failures = Mutex::new(Vec::new());
    let coverage = Mutex::new(brolga_fuzz::Coverage::default());
    let times = Mutex::new(Vec::new());
    std::thread::scope(|scope| {
        for _ in 0..workers {
            spawn_in_test(scope, || {
                while let Some(&seed) = FUZZ_SEEDS.get(next.fetch_add(1, Ordering::Relaxed)) {
                    let t = std::time::Instant::now();
                    match fuzz_seed(seed) {
                        Ok(c) => coverage.lock().expect("coverage lock").add(c),
                        Err(f) => failures.lock().expect("failures lock").push(f),
                    }
                    times
                        .lock()
                        .expect("times lock")
                        .push((t.elapsed().as_secs_f64(), seed));
                }
            });
        }
    });
    let mut failures = failures.into_inner().expect("failures lock");
    failures.sort();
    let mut times = times.into_inner().expect("times lock");
    times.sort_by(|a, b| b.0.total_cmp(&a.0));
    let slowest: Vec<String> = times
        .iter()
        .take(3)
        .map(|(t, s)| format!("seed {s} {t:.1} s"))
        .collect();
    let coverage = coverage.into_inner().expect("coverage lock");
    eprintln!(
        "fuzz_seeds_match_openjdk: {} seeds in {:.1} s; slowest {}; method bodies ended {:.1}%, \
         initializers survived {:.1}%",
        FUZZ_SEEDS.len(),
        started.elapsed().as_secs_f64(),
        slowest.join(", "),
        coverage.bodies_ended_pct(),
        coverage.init_survived_pct()
    );
    assert!(
        failures.is_empty(),
        "generator {} seeds failed:\n{}",
        brolga_fuzz::GENERATOR_VERSION,
        failures.join("\n")
    );
    // Floors on how much of the generated code runs on the JVM, a little below what generator 5
    // reaches, so a generator change that leaves most code dead fails here.
    assert!(
        coverage.bodies_ended_pct() >= FUZZ_BODIES_ENDED_FLOOR,
        "only {:.1}% of method bodies ran to their end (floor {FUZZ_BODIES_ENDED_FLOOR}%)",
        coverage.bodies_ended_pct()
    );
    assert!(
        coverage.init_survived_pct() >= FUZZ_INIT_SURVIVED_FLOOR,
        "only {:.1}% of class and enum initializers survived (floor {FUZZ_INIT_SURVIVED_FLOOR}%)",
        coverage.init_survived_pct()
    );
}

/// Runs one fuzzer seed: how much of it ran on the JVM, or how it failed.
fn fuzz_seed(seed: u64) -> Result<brolga_fuzz::Coverage, String> {
    use std::{os::unix::process::ExitStatusExt, time::Duration};
    use test_program::{RunLimits, run_with_limits};

    let program = brolga_fuzz::generate(seed, &brolga_fuzz::Size::small(), None);
    let dir = TempDir::new().expect("failed to create temp dir");
    let src = dir.path().join("Main.java");
    fs::write(&src, program.source()).expect("failed to write the program");
    // The javac cache keys an existing folder by its contents and a missing one by its path, so
    // the output folder must exist for runs in different temporary folders to share an entry.
    let cls = dir.path().join("cls");
    fs::create_dir_all(&cls).expect("failed to create the class folder");
    let javac = javac_command()
        .arg("-d")
        .arg(&cls)
        .arg(&src)
        .cached_output()
        .expect("failed to invoke javac");
    if !javac.status.success() {
        return Err(format!(
            "seed {seed}: javac rejected the program (a generator bug): {}",
            String::from_utf8_lossy(&javac.stderr)
        ));
    }
    let limit = Duration::from_secs(10);
    let mut java = oracle::java();
    java.args([
        "-Xmx256m",
        "-XX:TieredStopAtLevel=1",
        "-XX:+UseSerialGC",
        "-XX:CICompilerCount=1",
        "-cp",
    ])
    .arg(&cls)
    .arg("Main");
    let jvm = match java
        .limit(limit)
        .try_output()
        .expect("failed to invoke java")
    {
        Ok(output) => output,
        Err(hang) => {
            return Err(format!(
                "seed {seed}: the JVM timed out (a generator bug)\n{hang}"
            ));
        }
    };
    let jvm_code = jvm
        .status
        .code()
        .unwrap_or_else(|| 128 + jvm.status.signal().expect("no exit code means a signal"));
    let mut app = Vec::new();
    collect_files_with_ext(&cls, "class", &mut app);
    app.sort();
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    for p in &app {
        class_binaries.push(fs::read(p).expect("failed to read a class file"));
    }
    for (label, opt) in [
        ("on", OptConfig::all_enabled()),
        ("off", OptConfig::disabled()),
    ] {
        let exe = dir.path().join(format!("main-{label}"));
        let compiled = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            compile_program_to_executable_with_opts(
                &class_binaries,
                "Main",
                runtime_staticlib(),
                &exe,
                opt,
            )
        }));
        match compiled {
            Err(_) => {
                return Err(format!(
                    "seed {seed}: optimizer {label}: the compiler panicked"
                ));
            }
            Ok(Err(e)) => return Err(format!("seed {seed}: optimizer {label}: {e}")),
            Ok(Ok(_)) => {}
        }
        // The JVM's maximum heap, as the fuzz driver sets it.
        let ran = run_with_limits(
            Command::new(&exe).env("BROLGA_MAX_HEAP", "256m"),
            &format!("fuzz seed {seed}, optimizer {label}"),
            Stdio::null(),
            RunLimits {
                cpu_time: limit,
                address_space_mib: 4096,
                ..RunLimits::DEFAULT
            },
        )
        .map_err(|limit| limit.to_string())?;
        let code = ran
            .status
            .code()
            .unwrap_or_else(|| 128 + ran.status.signal().expect("no exit code means a signal"));
        if ran.stdout != jvm.stdout || code != jvm_code {
            return Err(format!(
                "seed {seed}: optimizer {label} differs from the JVM\n--- jvm (exit {})\n{}--- ours (exit {code})\n{}",
                jvm_code,
                String::from_utf8_lossy(&jvm.stdout),
                String::from_utf8_lossy(&ran.stdout)
            ));
        }
    }
    Ok(program.coverage(&String::from_utf8_lossy(&jvm.stdout)))
}

/// Two programs run in one process, the second from the cache as the first run left it. The
/// first can register a hook and so makes the timers. A tick left over from it, which the host
/// has meanwhile given its default action, ends nothing in the second.
#[cfg(feature = "test-jit-cache")]
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "Linux only: macOS has no per-signal timer"
)]
fn a_tick_left_by_one_run_ends_nothing_in_the_next() {
    use brolga_rt::shutdown;
    use std::{
        os::unix::fs::MetadataExt,
        process::{Command, Stdio},
        sync::atomic::Ordering,
        time::{Duration, Instant},
    };
    use test_program::{RunLimits, run_with_limits};

    const CHILD: &str = "BROLGA_TWO_RUNS_CHILD";
    const NAME: &str = "programs::a_tick_left_by_one_run_ends_nothing_in_the_next";
    if jit_repeats_plain_run() {
        return;
    }
    if std::env::var_os(CHILD).is_none() {
        for (case, last, status) in [
            ("two", "survived the leftover tick", 128 + libc::SIGTERM),
            ("one", "no timer", 0),
        ] {
            // The case needs all three timers, and no timer is made for an ignored signal.
            // The test launcher starts it with the signals that stop it at their default actions.
            let mut command = Command::new(std::env::current_exe().expect("this test binary"));
            command
                .args(["--exact", NAME, "--nocapture", "--test-threads=1"])
                .env(CHILD, case);
            // The child's `javac` inherits the limit, and cannot start under the default.
            let limits = RunLimits {
                address_space_mib: 16384,
                ..RunLimits::DEFAULT
            };
            let what = format!("two runs, {case}");
            let child = run_with_limits(&mut command, &what, Stdio::null(), limits)
                .unwrap_or_else(|limit| panic!("{limit}"));
            let out = String::from_utf8_lossy(&child.stdout);
            let err = String::from_utf8_lossy(&child.stderr);
            assert!(out.contains(last), "{case}: {} {out}{err}", child.status);
            assert_eq!(child.status.code(), Some(status), "{case}: {out}{err}");
        }
        return;
    }

    let work = TempDir::new().expect("temp dir");
    let cache = work.path().join("cache");
    fs::create_dir(&cache).expect("the cache folder");
    let sources = [
        (
            "Hooked",
            "public class Hooked { public static void main(String[] args) throws Exception { \
             Runtime.getRuntime().addShutdownHook(new Thread(() -> {})); \
             new java.io.FileInputStream(args[0]).close(); } }",
        ),
        (
            "Plain",
            "public class Plain { public static void main(String[] args) throws Exception { \
             new java.io.FileOutputStream(args[1]).close(); \
             java.io.File sampled = new java.io.File(args[3]); \
             long end = System.nanoTime() + 30_000_000_000L; \
             while (!sampled.exists()) { \
             if (System.nanoTime() - end > 0) throw new AssertionError(\"no acknowledgement\"); \
             Thread.sleep(5); } \
             new java.io.FileOutputStream(args[2]).close(); } }",
        ),
    ];
    let classes: Vec<_> = sources
        .iter()
        .map(|(class, source)| {
            let path = work.path().join(format!("{class}.java"));
            fs::write(&path, source).expect("write the source");
            javac_with_stdlib(&[path])
        })
        .collect();
    let [regular, started, survived, sampled] = ["regular", "started", "survived", "sampled"]
        .map(|name| work.path().join(name).into_os_string());
    fs::write(&regular, b"A").expect("write the file");
    // The runs that no thread samples find their acknowledgement made.
    fs::write(&sampled, b"").expect("write the acknowledgement");
    let arguments = [regular, started.clone(), survived.clone(), sampled.clone()];
    let run = |program: usize| {
        let (exit_code, _) = brolgac::jit_cache::run(
            &cache,
            &classes[program].1,
            sources[program].0,
            &test_build(OptConfig::all_enabled()),
            ProgramSettings::default(),
            &arguments,
        )
        .expect("a run through the cache");
        assert_eq!(exit_code, 0);
    };
    let entries = || -> std::collections::BTreeMap<PathBuf, u64> {
        fs::read_dir(&cache)
            .expect("read the cache folder")
            .map(|e| e.expect("cache folder entry").path())
            .filter(|p| p.extension().is_some_and(|x| x == "jit"))
            .map(|p| {
                let inode = fs::metadata(&p).expect("entry metadata").ino();
                (p, inode)
            })
            .collect()
    };

    if std::env::var(CHILD).is_ok_and(|case| case == "one") {
        run(1);
        assert_eq!(shutdown::open_tick_state(), (0, false));
        println!("no timer");
        return;
    }
    // A miss for each, which writes the entries that the runs below replay.
    run(0);
    run(1);
    let written = entries();
    assert_eq!(written.len(), 2);
    for path in [&started, &survived, &sampled] {
        fs::remove_file(path).expect("remove the warm-up's mark");
    }

    run(0);
    assert_eq!(shutdown::open_tick_state(), (3, false));
    // SAFETY: `SIG_DFL` is a valid disposition.
    unsafe { libc::signal(libc::SIGTERM, libc::SIG_DFL) };
    let [first, second, acknowledgement] = [&started, &survived, &sampled].map(PathBuf::from);
    // Sets the tick while the second program runs, and reads what it left before the program
    // ends and its flags are reset.
    let tick = std::thread::spawn(move || {
        let wait = |what: &str, done: &dyn Fn() -> bool| {
            let end = Instant::now() + Duration::from_secs(20);
            while !done() {
                assert!(Instant::now() < end, "no {what} within 20 s");
                std::thread::sleep(Duration::from_millis(1));
            }
        };
        let exists = |path: &PathBuf| path.try_exists().expect("look for a mark");
        // The second program has made its first file once its installer has run.
        wait("first mark", &|| exists(&first));
        shutdown::leave_a_stale_tick(500);
        assert_eq!(shutdown::open_tick_state(), (3, true), "the tick is set");
        wait("end of the tick", &|| {
            shutdown::open_tick_state() == (3, false)
        });
        // Time for the handler to return.
        std::thread::sleep(Duration::from_millis(20));
        let polls = shutdown::JRT_POLL_REQUESTED.load(Ordering::SeqCst);
        let pending = shutdown::JRT_PENDING_SIGNAL.load(Ordering::SeqCst);
        assert!(!exists(&second), "the program waits to be let on");
        fs::write(&acknowledgement, b"").expect("let the program go on");
        (polls, pending)
    });
    // The second install unblocks a signal that the host blocked.
    // SAFETY: A zeroed set is filled before use.
    unsafe {
        let mut term: libc::sigset_t = std::mem::zeroed();
        libc::sigemptyset(&mut term);
        libc::sigaddset(&mut term, libc::SIGTERM);
        libc::pthread_sigmask(libc::SIG_BLOCK, &term, std::ptr::null_mut());
    }
    run(1);
    let (polls, pending) = tick.join().expect("the tick's thread");
    assert_eq!(entries(), written, "both runs replayed their entries");
    assert!(PathBuf::from(&survived).exists());
    assert_eq!((polls, pending), (0, 0), "a tick asks for nothing");
    println!("survived the leftover tick");
    // The signal ends the process before anything is dropped.
    drop(classes);
    drop(work);
    // A real signal still ends the process.
    // SAFETY: `raise` has no preconditions.
    unsafe { libc::raise(libc::SIGTERM) };
    unreachable!("the signal ended the process");
}
