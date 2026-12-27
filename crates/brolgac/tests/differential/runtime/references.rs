//! `java.lang.ref` against the JVM. No fixture's output depends on when a collection runs.

use std::{
    fs,
    process::{Command, Output},
};

use brolga_frontend::mangle_method_symbol;
use brolgac::{Limits, OptConfig, ProgramSettings, ProofChecks, Symbols};

use crate::test_program::TestProgram as _;

use super::super::common::{
    assert_differential_parity_with_opts, assert_fixture_parity_all_modes,
    assert_fixture_parity_keeping_ir, assert_fixture_parity_with_args,
    compile_program_to_executable_with_opts, extract_func_ir, fixture, javac_with_stdlib,
    optimizer_runs, runtime_staticlib, test_build, under_asan, under_gc_stress,
};
use super::{
    ModalFixture, SignalCase, Step, assert_fixture_parity_with_settings, assert_signal_parity,
    when_ready,
};

#[test]
fn references_are_cleared_and_queued_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ReferenceClearing", &[]);
}

/// Under `gc-stress` every allocation collects, so a referent that lost its root is cleared.
#[test]
fn references_to_reachable_objects_stay() {
    assert_fixture_parity_all_modes("ReferenceKept", &[]);
}

/// A debug build of the compiler checks what it proved by default, which keeps arguments live
/// for longer and hides a missing fence. This build trusts its proofs, as a release build does.
#[test]
fn references_to_reachable_objects_stay_where_proofs_are_trusted() {
    let trusted = OptConfig {
        proof_checks: ProofChecks::Trust,
        ..OptConfig::all_enabled()
    };
    assert_differential_parity_with_opts("ReferenceKept", test_build(trusted));
}

#[test]
fn references_to_one_object_are_cleared_together() {
    assert_fixture_parity_all_modes("ReferenceAtomicity", &[]);
}

/// The program allocates four times its heap maximum in queues and references it drops.
#[test]
fn dropped_queues_do_not_keep_their_pending_references() {
    let settings = ProgramSettings {
        limits: Limits {
            max_heap: Some(16 << 20),
            stack_size: None,
        },
        ..Default::default()
    };
    assert_fixture_parity_with_settings("ReferenceDroppedQueues", settings);
}

#[test]
fn remove_waits_and_ends_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ReferenceRemove", &[]);
}

#[test]
fn remove_ends_as_on_the_jvm_in_a_program_without_threads() {
    assert_fixture_parity_all_modes("ReferenceRemoveAlone", &[]);
}

#[test]
fn remove_calls_no_override_of_poll() {
    assert_fixture_parity_all_modes("ReferenceRemoveIgnoresPoll", &[]);
    assert_fixture_parity_all_modes("ReferenceRemoveIgnoresPollAlone", &[]);
}

/// Stress mode collects inside the wait, after the caller's look at its queue.
#[test]
fn remove_loses_no_wake_up_to_a_collection_as_it_begins_to_wait() {
    assert_fixture_parity_all_modes("ReferenceRemoveWake", &[("JRT_GC_STRESS", "1")]);
}

/// Stress mode collects at every allocation whoever waits, so it shows nothing here.
#[test]
fn sleeping_collects_nothing_while_no_thread_waits_in_remove() {
    if under_gc_stress() {
        return;
    }
    assert_fixture_parity_all_modes("ReferenceRemoveIdle", &[]);
}

/// No `System.gc()` and nothing else to run: only the collection `remove` itself makes can end
/// these waits. A JVM makes none while nothing allocates, so only the native side runs.
#[test]
fn remove_collects_when_nothing_else_can_end_the_wait() {
    for (name, expected) in [
        (
            "ReferenceRemoveAtRest",
            "nothing else runs: true\ndropped after the last collection: true\n\
             beside a sleeper, after little: true\nbeside a sleeper, after much: true\n",
        ),
        (
            "ReferenceRemoveAtRestAlone",
            "dropped: true\ndropped, timed: true\ndropped after the last collection: true\n",
        ),
    ] {
        // A collection at each allocation clears a dropped reference however little there was.
        let expected = if under_gc_stress() {
            expected.replace("after little: true", "after little: false")
        } else {
            expected.to_owned()
        };
        for (build, out) in native_builds(name) {
            assert_eq!(out.status.code(), Some(0), "{name} {build}: {out:?}");
            assert_eq!(
                String::from_utf8_lossy(&out.stdout),
                expected,
                "{name} {build}"
            );
        }
    }
}

/// `name`'s output, compiled with and without the Java optimizer.
fn native_builds(name: &str) -> Vec<(&'static str, Output)> {
    native_builds_with(name, &[])
}

fn native_builds_with(name: &str, args: &[&str]) -> Vec<(&'static str, Output)> {
    let (workdir, binaries) = javac_with_stdlib(&[fixture(&format!("{name}.java"))]);
    [("unoptimized", false), ("optimized", true)]
        .into_iter()
        .map(|(build, opt_java)| {
            let exe = workdir.path().join(format!("{name}-{build}"));
            let opt = OptConfig {
                opt_java,
                ..OptConfig::all_enabled()
            };
            compile_program_to_executable_with_opts(
                &binaries,
                name,
                runtime_staticlib(),
                &exe,
                test_build(opt),
            )
            .unwrap_or_else(|e| panic!("compilation of {name} failed: {e}"));
            (build, Command::new(&exe).args(args).test_output(name))
        })
        .collect()
}

/// The JVM waits for good, so only the native side runs.
#[test]
fn a_remove_that_nothing_can_end_is_reported_as_a_deadlock() {
    for (name, expected) in [
        (
            "ReferenceRemoveDeadlock",
            &[
                "Deadlock: no runnable threads",
                "  \"main\" #1 waiting in ReferenceQueue.remove",
                "      at ReferenceRemoveDeadlock.forever(ReferenceRemoveDeadlock.java:12)",
            ][..],
        ),
        (
            "ReferenceRemoveDeadlockThreads",
            &[
                "Deadlock: no runnable threads",
                "  \"main\" #1 waiting to join \"cleaner\" #2",
                "      at ReferenceRemoveDeadlockThreads.main(ReferenceRemoveDeadlockThreads.java:21)",
                "  \"cleaner\" #2 waiting in ReferenceQueue.remove",
                "      at ReferenceRemoveDeadlockThreads.lambda$main$0(ReferenceRemoveDeadlockThreads.java:14)",
            ][..],
        ),
    ] {
        for (build, out) in native_builds(name) {
            assert_eq!(out.status.code(), Some(1), "{name} {build}: {out:?}");
            assert_eq!(String::from_utf8_lossy(&out.stdout), "waiting\n");
            let err = String::from_utf8_lossy(&out.stderr);
            assert_eq!(err.lines().collect::<Vec<_>>(), expected, "{name} {build}");
        }
    }
}

#[test]
fn a_stop_signal_during_a_remove_runs_the_hooks() {
    let settled = |mode| SignalCase {
        steps: vec![
            Step::Await("ready"),
            Step::Settle,
            Step::Signal(libc::SIGTERM),
        ],
        ..when_ready(mode, libc::SIGTERM)
    };
    assert_signal_parity(
        &ModalFixture::new("ReferenceRemoveSignal"),
        &[settled("untimed"), settled("timed")],
    );
}

#[test]
fn cleaner_calls_behave_as_on_the_jvm() {
    assert_fixture_parity_all_modes("CleanerContract", &[]);
}

/// Under `gc-stress` every allocation collects, so a registration that lost its root is lost.
#[test]
fn cleaner_runs_the_actions_of_dropped_objects() {
    assert_fixture_parity_all_modes("CleanerCollected", &[]);
}

/// A JVM's cleaner falls behind in such a loop, so only the native side runs.
#[test]
fn register_lets_the_cleaner_keep_up_with_a_loop_that_never_blocks() {
    // Under stress every registration collects, so a fiftieth of the rounds has to do.
    let args: &[&str] = if under_gc_stress() { &["50"] } else { &[] };
    for (build, out) in native_builds_with("CleanerNeverBlocks", args) {
        assert_eq!(out.status.code(), Some(0), "{build}: {out:?}");
        assert_eq!(
            String::from_utf8_lossy(&out.stdout),
            "most ran in the loop true\nheap stayed small true\nchain complete true\n",
            "{build}"
        );
    }
}

#[test]
fn a_cleaner_holds_up_no_exit() {
    for mode in [
        "return",
        "exit",
        "exit-in-action",
        "exit-in-clean",
        "blocked-action",
    ] {
        assert_fixture_parity_with_args("CleanerExit", &[mode]);
    }
}

/// The JVM's cleaner thread notices this only after a timed wait, so only the native side runs.
#[test]
fn a_dropped_cleaners_thread_ends_once_its_last_action_has_completed() {
    for (build, out) in native_builds("CleanerEnds") {
        assert_eq!(out.status.code(), Some(0), "{build}: {out:?}");
        assert_eq!(
            String::from_utf8_lossy(&out.stdout),
            concat!(
                "waiting true\ncleaned\nended true\n",
                "waiting true\nclean threw from the action\nended after the throw true\n",
                "waiting true\nended during the action false\n",
                "slow action ends\nended after the action true\n",
                "waiting true\nanother cleaned\nended during the action false\n",
                "slow action ends\nended after the action true\n",
            ),
            "{build}"
        );
    }
}

/// A program with references of its own, and none of a `Cleaner`, links nothing of it.
#[test]
fn only_a_program_that_uses_a_cleaner_links_it() {
    let linked = |fixture_name| {
        defined_symbols(fixture_name)
            .iter()
            .any(|symbol| symbol.contains("Cleaner"))
    };
    for without in ["SmokeZero", "ReferenceRemove"] {
        assert!(!linked(without), "{without}");
    }
    assert!(linked("CleanerCollected"));
}

/// The names of the symbols `fixture`'s executable defines.
fn defined_symbols(fixture_name: &str) -> Vec<String> {
    use object::{Object, ObjectSymbol};
    let (workdir, binaries) = javac_with_stdlib(&[fixture(&format!("{fixture_name}.java"))]);
    let exe = workdir.path().join(fixture_name);
    let kept = OptConfig {
        symbols: Symbols::Kept,
        ..test_build(OptConfig::all_enabled())
    };
    compile_program_to_executable_with_opts(
        &binaries,
        fixture_name,
        runtime_staticlib(),
        &exe,
        kept,
    )
    .unwrap_or_else(|e| panic!("compilation of {fixture_name} failed: {e}"));
    let bytes = fs::read(&exe).expect("read the executable");
    let file = object::File::parse(&*bytes).expect("the executable is an object file");
    file.symbols()
        .filter(|s| s.is_definition())
        .map(|s| s.name().expect("a symbol name is UTF-8").to_owned())
        .collect()
}

/// Under AddressSanitizer every instrumented global stays linked, with what it points to. The
/// entry points are not matched: a runtime with debug assertions links every one of them.
#[test]
fn only_a_program_that_constructs_a_reference_links_the_collectors_part() {
    let collector = |symbol: &String| {
        symbol.contains("JRT_REFERENCE_PATHS")
            || symbol.contains("10references7process")
            || symbol.contains("10references12keep_pending")
    };
    let without: Vec<String> = defined_symbols("SmokeZero")
        .into_iter()
        .filter(collector)
        .collect();
    assert!(without.is_empty() || under_asan(), "{without:?}");
    let with = defined_symbols("ReferenceAtomicity");
    assert!(with.iter().any(collector));
}

/// `get()` stays a call of the runtime, which no pass forwards or moves, and a reference nothing
/// reads is still made, so that it is registered.
#[test]
fn the_optimizer_keeps_the_registration_and_the_reading_of_a_referent() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("ReferenceLoops");
    if !optimizer_runs() {
        return;
    }
    let main = mangle_method_symbol("ReferenceLoops", "main", "([Ljava/lang/String;)V");
    let ir = extract_func_ir(optimized.jrt_ir(), &main);
    assert!(ir.contains("jrt_reference_get"), "{ir}");
    assert!(ir.contains("jrt_reference_init"), "{ir}");
    // The referents are not replaced by their fields, so their arrays are still allocated.
    let java = extract_func_ir(optimized.java_ir(), &main);
    assert!(java.matches("java.new").count() >= 3, "{java}");
}

/// `enqueue()` clears the referent before it links the reference, with no allocation between, so
/// that no collection can hand the reference over a second time.
#[test]
fn enqueue_clears_before_it_links() {
    let (unoptimized, _) = assert_fixture_parity_keeping_ir("ReferenceClearing");
    let enqueue = mangle_method_symbol("java/lang/ref/Reference", "enqueue", "()Z");
    let ir = extract_func_ir(unoptimized.java_ir(), &enqueue);
    let at = |needle: &str| {
        ir.find(needle)
            .unwrap_or_else(|| panic!("{needle} in {ir}"))
    };
    let clear = at("erase");
    let link = at("add");
    assert!(at("drain") < clear && clear < link, "{ir}");
    assert!(!ir[clear..link].contains("java.new"), "{ir}");
}
