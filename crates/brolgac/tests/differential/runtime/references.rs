//! `java.lang.ref` against the JVM. No fixture's output depends on when a collection runs.

use std::fs;

use brolga_frontend::mangle_method_symbol;
use brolgac::{Limits, OptConfig, ProgramSettings, ProofChecks, Symbols};

use super::super::common::{
    assert_differential_parity_with_opts, assert_fixture_parity_all_modes,
    assert_fixture_parity_keeping_ir, compile_program_to_executable_with_opts, extract_func_ir,
    fixture, javac_with_stdlib, optimizer_runs, runtime_staticlib, test_build, under_asan,
};
use super::assert_fixture_parity_with_settings;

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
