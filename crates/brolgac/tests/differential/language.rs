//! Language semantics, class loading and initialization, lambdas, enums and class-file linkage.

use std::{fs, path::Path, process::Command};

use brolgac::opt::ProofChecks;
use brolgac::{Assertions, CompileArtifacts, OptConfig, ProgramSettings};
use tempfile::TempDir;

use super::common::{
    ISO_8859_15_LOCALE, Invocation, IrText, assert_class_dir_parity_all_modes,
    assert_class_dir_parity_in, assert_differential_parity, assert_fixture_parity_all_modes,
    assert_fixture_parity_keeping_every_body, assert_fixture_parity_keeping_ir,
    assert_fixture_parity_with_stdin, assert_reachability_fixture, assert_same_output,
    collect_files_with_ext, compile_java_stages, compile_program_to_executable_with_opts,
    extract_func_ir, fixture, fixtures_dir, iso_8859_15_locale_is_installed, javac_class_dir,
    javac_sources_dir, javac_with_stdlib, jit_repeats_plain_run, join_rethrowing, method_code,
    optimizer_runs, replace_first_instruction, run_fixture_natively, run_tool, runtime_staticlib,
    spawn_in_test, stdlib_classes, stdlib_dir, workspace_root,
};
use crate::{oracle, test_program::TestProgram};

/// Names that resemble the library's internal package, and calls into library classes that use
/// it, run as they do on the JVM.
#[test]
fn names_resembling_the_internal_package_match_openjdk() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    let source = fixtures_dir().join("findings/GlueNameLookalikes.java");
    compile_java_stages(&[vec![source]], workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "GlueNameLookalikes", &[], None);
}

#[test]
fn smoke_zero_matches_openjdk() {
    let artifacts = assert_differential_parity("SmokeZero");
    assert!(
        artifacts.java_ir().contains("java.return"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.const_i32"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.return"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn smoke_exit_bipush_matches_openjdk() {
    let artifacts = assert_differential_parity("SmokeExit");
    assert!(
        artifacts.java_ir().contains("java.const_int"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.invoke_static"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.call_runtime"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt_exit"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn smoke_exit_sipush_matches_openjdk() {
    let artifacts = assert_differential_parity("SmokeExitLarge");
    assert!(
        artifacts.java_ir().contains("java.const_int"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt_exit"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn fibonacci_matches_openjdk() {
    let artifacts = assert_differential_parity("Fibonacci");
    assert!(
        artifacts.java_ir().contains("java.invoke_static"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.call "),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn primes_and_collatz_match_openjdk() {
    let artifacts = assert_differential_parity("Primes");
    assert!(
        artifacts.java_ir().contains("java.cond_br"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.cond_br"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn control_flow_switches_and_ternary_match_openjdk() {
    let artifacts = assert_differential_parity("ControlFlow");
    assert!(
        artifacts.java_ir().contains("java.switch"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.switch"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn comparisons_of_long_values_match_openjdk() {
    assert_fixture_parity_all_modes("LongCompares", &[]);
}

#[test]
fn primitives_and_bitwise_match_openjdk() {
    let artifacts = assert_differential_parity("PrimitivesAndBitwise");
    assert!(
        artifacts.java_ir().contains("java.unaryop"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.binop"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn static_fields_and_clinit_match_openjdk() {
    let artifacts = assert_differential_parity("StaticFields");
    assert!(
        artifacts.java_ir().contains("java.static_field"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.put_static"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.global"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.store_global"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn objects_and_fields_match_openjdk() {
    let artifacts = assert_differential_parity("ObjectsAndFields");
    assert!(
        artifacts.java_ir().contains("java.new"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.get_field"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains(
            "jrt.alloc_object builtin.string \"jmeta_Node\" size builtin.integer <24: ui32>"
        ),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.load_field"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn inheritance_and_vtables_match_openjdk() {
    let artifacts = assert_differential_parity("InheritanceAndVtables");
    assert!(
        artifacts.java_ir().contains("java.invoke_virtual"),
        "{}",
        artifacts.java_ir()
    );
    // `Square.area`'s `super.area()` lifts to `invoke_special`; the inliner may then remove it.
    assert!(
        artifacts
            .java_ir_before_opt()
            .contains("java.invoke_special"),
        "{}",
        artifacts.java_ir_before_opt()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.vtable_call"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn arrays_and_strings_match_openjdk() {
    let artifacts = assert_differential_parity("ArraysAndStrings");
    assert!(
        artifacts.java_ir().contains("java.new_array"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.const_string"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts
            .jrt_ir()
            .contains("jrt.alloc_array builtin.string \"jmeta__5bI\"[")
            && artifacts
                .jrt_ir()
                .contains("] elem_size builtin.integer <4: ui32>"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.const_string"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn interfaces_and_itables_match_openjdk() {
    let artifacts = assert_differential_parity("InterfacesAndItables");
    assert!(
        artifacts.java_ir().contains("java.invoke_interface"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.itable_call"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn type_checks_euler_and_interfaces_match_openjdk() {
    let artifacts = assert_differential_parity("TypeChecks");
    assert!(
        artifacts.java_ir().contains("java.instanceof"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.checkcast"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.instanceof_class"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.instanceof_iface"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn exceptions_and_unwinding_match_openjdk() {
    let artifacts = assert_differential_parity("Exceptions");
    assert!(
        artifacts.java_ir().contains("java.throw"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.java_ir().contains("java.check_exception"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.check_exception"),
        "{}",
        artifacts.jrt_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt.unwind_return"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn helpful_null_pointer_messages_match_openjdk() {
    assert_fixture_parity_all_modes("NullMessages", &[]);
}

#[test]
fn null_pointer_messages_name_locals_the_class_file_names() {
    let classes = javac_class_dir(&[fixture("NullMessages.java")]);
    assert_class_dir_parity_all_modes(classes.path(), "NullMessages", &[], None);
}

/// A JVM describes the library's own code here, which is not this library's, so the exception
/// has no message.
#[test]
fn a_null_argument_to_a_library_method_gives_no_message() {
    let (workdir, binaries) = javac_with_stdlib(&[fixture("NullMessagesLibrary.java")]);
    let exe = workdir.path().join("NullMessagesLibrary");
    compile_program_to_executable_with_opts(
        &binaries,
        "NullMessagesLibrary",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .expect("the fixture compiles");
    let run = Command::new(&exe).output().expect("the program runs");
    assert!(run.status.success(), "{run:?}");
    assert_eq!(
        String::from_utf8_lossy(&run.stdout),
        "builder: null\ncompareTo: null\ncontains: null\ntreeMap: null\naddAll: null\n\
         sort: null\n"
    );
}

#[test]
fn a_place_proven_non_null_stores_no_message() {
    if !optimizer_runs() {
        return;
    }
    let (workdir, binaries) = javac_with_stdlib(&[fixture("NullMessagesProven.java")]);
    let exe = workdir.path().join("NullMessagesProven");
    // A build that traps removed checks names the call in the check's report.
    let trusting = OptConfig {
        proof_checks: ProofChecks::Trust,
        ..OptConfig::all_enabled()
    };
    compile_program_to_executable_with_opts(
        &binaries,
        "NullMessagesProven",
        runtime_staticlib(),
        &exe,
        trusting,
    )
    .expect("the fixture compiles");
    let binary = std::fs::read(&exe).expect("the executable is readable");
    let holds = |text: &str| binary.windows(text.len()).any(|w| w == text.as_bytes());
    assert!(
        holds("checkedCounter"),
        "the check that remains has its text"
    );
    assert!(
        !holds("provenOnlyCounter"),
        "a proven field access has none"
    );
    assert!(!holds("Holder.provenOnlyCall()"), "a proven call has none");
}

#[test]
fn language_forms_match_openjdk() {
    assert_fixture_parity_all_modes("LanguageForms", &[]);
}

#[test]
fn flexible_constructor_bodies_match_openjdk() {
    assert_fixture_parity_all_modes("FlexibleConstructorBodies", &[]);
}

#[test]
fn module_import_declarations_match_openjdk() {
    assert_fixture_parity_all_modes("ModuleImports", &[]);
}

#[test]
fn unnamed_variables_match_openjdk() {
    assert_fixture_parity_all_modes("UnnamedVariables", &[]);
}

#[test]
fn records_and_pattern_switches_match_openjdk() {
    let artifacts = assert_differential_parity("RecordsAndSwitches");
    assert!(
        artifacts.java_ir().contains("java.instanceof"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt_sb_finish"),
        "{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn lambdas_and_string_concat_match_openjdk() {
    let artifacts = assert_differential_parity("LambdasAndConcat");
    assert!(
        artifacts.java_ir().contains("$$Lambda$"),
        "{}",
        artifacts.java_ir()
    );
    assert!(
        artifacts.jrt_ir().contains("jrt_sb_finish"),
        "{}",
        artifacts.jrt_ir()
    );
}

/// [`assert_class_dir_parity_all_modes`] with assertions enabled or disabled on both sides:
/// `java -ea` against programs compiled with assertions.
fn assert_class_dir_parity_with_assertions(
    class_dir: &Path,
    entry: &str,
    env: &[(&str, &str)],
    stdin: Option<&Path>,
    assertions: Assertions,
) -> (CompileArtifacts, CompileArtifacts) {
    let settings = ProgramSettings {
        assertions,
        ..Default::default()
    };
    assert_class_dir_parity_in(
        class_dir,
        entry,
        &[Invocation {
            env,
            stdin,
            ..Default::default()
        }],
        settings,
        None,
        IrText::Drop,
    )
}

#[test]
fn multi_dimensional_arrays_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_ir("MultiArrays");
    for artifacts in [&unopt, &opt] {
        assert!(
            artifacts.jrt_ir().contains("jrt.multi_new_array"),
            "{}",
            artifacts.jrt_ir()
        );
    }
}

/// `Object.toString` prints what `hashCode()` returns, whether the class overrides it, inherits
/// an override, allocates in it or throws from it.
#[test]
fn object_to_string_uses_the_hash_code_method_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ObjectToStringHash", &[]);
    assert_fixture_parity_all_modes("ObjectToStringHash", &[("JRT_GC_STRESS", "1")]);
}

/// A `toString()` that throws inside a concatenation or a record's `toString` must not leave a
/// string builder unfinished, because nothing would ever release it. So every reference is
/// converted to text before the builder is made, and no `toString` call sits between a builder's
/// creation and its `finish`.
#[test]
fn a_throwing_to_string_never_runs_while_a_string_builder_is_open() {
    let (unopt, opt) = assert_fixture_parity_keeping_ir("ConcatThrowingToString");
    assert_fixture_parity_all_modes("ConcatThrowingToString", &[("JRT_GC_STRESS", "1")]);
    for artifacts in [&unopt, &opt] {
        let ir = artifacts.java_ir_before_opt();
        let mut open = false;
        let mut builders = 0;
        for line in ir.lines() {
            if line.contains("builtin.func @") {
                assert!(!open, "a function ends with a builder open");
            }
            let builder_call = |name: &str| {
                line.contains("\"__jrt/StringBuilder\"") && line.contains(&format!("\"{name}\""))
            };
            if builder_call("newBuilder") {
                open = true;
                builders += 1;
            } else if builder_call("finish") {
                open = false;
            } else if open {
                assert!(
                    !line.contains("\"toString\""),
                    "a toString call runs inside a builder: {line}"
                );
            }
        }
        assert!(builders >= 4, "{builders} builders in {ir}");
    }
}

#[test]
fn multi_dimensional_arrays_survive_collection_on_every_allocation() {
    assert_fixture_parity_all_modes("MultiArrayGcStress", &[]);
    assert_fixture_parity_all_modes("MultiArrayGcStress", &[("JRT_GC_STRESS", "1")]);
    assert_fixture_parity_all_modes("MultiArrays", &[("JRT_GC_STRESS", "1")]);
}

#[test]
fn main_receives_command_line_arguments() {
    assert_fixture_parity_all_modes("MainArgs", &[]);

    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join("MainArgs.java")]],
        workdir.path(),
    );
    let args = ["one", "two words", "", "--flag=3"];
    let jvm_out = oracle::java()
        .arg("-cp")
        .arg(workdir.path())
        .arg("MainArgs")
        .args(args)
        .output()
        .expect("failed to invoke java");
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    class_binaries.push(fs::read(workdir.path().join("MainArgs.class")).expect("MainArgs.class"));
    for (label, opt_config) in [
        ("unoptimized", OptConfig::disabled()),
        ("optimized", OptConfig::all_enabled()),
    ] {
        let exe_path = workdir.path().join(format!("MainArgs-{label}"));
        compile_program_to_executable_with_opts(
            &class_binaries,
            "MainArgs",
            runtime_staticlib(),
            &exe_path,
            opt_config,
        )
        .unwrap_or_else(|e| panic!("{label} compilation failed: {e}"));
        for env in [&[][..], &[("JRT_GC_STRESS", "1")][..]] {
            let native_out = Command::new(&exe_path)
                .args(args)
                .envs(env.iter().copied())
                .test_output("MainArgs");
            assert_same_output(&format!("MainArgs {label} {env:?}"), &native_out, &jvm_out);
        }
    }
}

#[test]
fn builtin_exception_constructors_match_openjdk() {
    assert_fixture_parity_all_modes("ExceptionConstructors", &[]);
}

#[test]
fn lang_throwables_match_openjdk() {
    assert_fixture_parity_all_modes("LangThrowables", &[]);
}

#[test]
fn array_stores_match_openjdk() {
    assert_fixture_parity_all_modes("ArrayStores", &[]);
}

#[test]
fn runtime_call_exceptions_reach_the_caller() {
    assert_fixture_parity_all_modes("RuntimeCallExceptions", &[]);
}

#[test]
fn array_types_match_openjdk() {
    assert_fixture_parity_all_modes("ArrayTypes", &[]);
}

#[test]
fn array_object_methods_match_openjdk() {
    assert_fixture_parity_all_modes("ArrayObjectMethods", &[]);
}

#[test]
fn assert_statements_match_openjdk_with_and_without_ea() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join("AssertStatements.java")]],
        workdir.path(),
    );
    for assertions in [Assertions::Disabled, Assertions::Enabled] {
        assert_class_dir_parity_with_assertions(
            workdir.path(),
            "AssertStatements",
            &[],
            None,
            assertions,
        );
    }
}

/// `findStatic`, `findVirtual`, `bindTo` and `invokeExact` answer as the JVM does.
#[test]
fn method_handle_lookups_match_openjdk() {
    assert_fixture_parity_all_modes("MethodHandleLookups", &[]);
}

/// A call through a handle is one every analysis sees.
#[test]
fn a_call_through_a_method_handle_is_a_call_to_every_analysis() {
    assert_fixture_parity_all_modes("MethodHandleAnalyses", &[]);
}

/// A constant name, a computed one and one that is constant on some path only answer as the JVM
/// does, side by side.
#[test]
fn method_handle_lookups_by_constant_and_computed_names_match_openjdk() {
    assert_fixture_parity_all_modes("MethodHandleNames", &[]);
}

/// A lookup by a constant name keeps the member of that name alone, and one by a computed name
/// keeps every member that the name could be.
#[test]
fn a_lookup_by_a_constant_name_keeps_only_that_method() {
    for (fixture, keeps_others) in [("LookupOneName", false), ("LookupAnyName", true)] {
        let (_, opt) = assert_fixture_parity_keeping_every_body(fixture);
        if !optimizer_runs() {
            continue;
        }
        let ir = opt.jrt_ir();
        let holds = |method: &str| ir.contains(&format!("jm_{fixture}_24Many__{method}"));
        assert!(holds("first"), "{fixture}: {ir}");
        assert_eq!(holds("second"), keeps_others, "{fixture}");
        assert_eq!(holds("third"), keeps_others, "{fixture}");
    }
}

/// A field handle's access on no object throws what the JVM throws when a value also has the
/// wrong class.
#[test]
fn a_var_handle_access_on_no_object_with_a_wrong_value_matches_openjdk() {
    assert_fixture_parity_all_modes("VarHandleNullReceiver", &[]);
}

/// A write on a path that throws does not reach the code after it, so a null message still
/// names the parameter there.
#[test]
fn a_null_message_after_a_path_that_writes_and_throws_matches_openjdk() {
    assert_fixture_parity_all_modes("NullParameterAfterThrow", &[]);
}

/// A lookup that matches a public JDK method the library lacks ends there with an `Error` that
/// names it, where a JVM finds the method.
#[test]
fn a_lookup_of_a_method_the_library_lacks_ends_with_an_error_naming_it() {
    let printed = run_fixture_natively("LibraryLacksLookup", &[], &[]);
    assert_eq!(
        printed,
        "this standard library has no handle of java.lang.System.runFinalization()void, which the JDK \
         has, so the lookup on java.lang.System cannot answer\n\
         this standard library has no handle of java.lang.invoke.MethodHandles.lookup()Lookup, \
         which the JDK has, so the lookup on java.lang.invoke.MethodHandles cannot answer\n\
         this standard library has no handle of java.lang.Object.clone()Object, which the JDK has, so the \
         lookup on java.lang.Object cannot answer\n\
         this standard library has no handle of java.lang.ClassLoader.findClass(String)Class, which the \
         JDK has, so the lookup on java.lang.ClassLoader cannot answer\n\
         refused\n"
    );
}

/// A lookup of a public JDK field the library lacks ends there with an `Error` that names it,
/// where a JVM finds the field.
#[test]
fn a_lookup_of_a_field_the_library_lacks_ends_with_an_error_naming_it() {
    let printed = run_fixture_natively("LibraryLacksFieldLookup", &[], &[]);
    assert_eq!(
        printed,
        "this standard library has no field java.util.logging.Logger.global, which the JDK has, \
         so the lookup on java.util.logging.Logger cannot answer\n\
         this standard library has no field java.lang.invoke.MethodHandles$Lookup.MODULE, which \
         the JDK has, so the lookup on java.lang.invoke.MethodHandles$Lookup cannot answer\n\
         this standard library cannot look up java.util.logging.Logger.global on a class of the \
         JDK that is only known at run time\n"
    );
}

/// Views of a `byte[]`: every type, byte order and offset, and what is thrown.
#[test]
fn a_byte_array_view_reads_and_writes_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ByteViewAccess", &[]);
}

/// A field of the program named like a constant of `ByteOrder` is read for what it holds.
#[test]
fn a_program_field_named_like_a_byte_order_keeps_its_own_order() {
    assert_fixture_parity_all_modes("ByteViewOrder", &[]);
}

/// A read or write through a handle in a `static final` field becomes the load or store itself,
/// and an element read on both sides of a write is read twice.
#[test]
fn a_byte_array_view_in_a_static_field_is_read_and_written_in_place() {
    let (_, opt) = assert_fixture_parity_keeping_ir("ByteViewFacts");
    if !optimizer_runs() {
        return;
    }
    for method in ["intWrite", "shortWrite", "longWrite", "conditional", "loop"] {
        let ir = extract_func_ir(opt.java_ir(), &format!("ByteViewFacts__{method}_"));
        assert_eq!(ir.matches("java.view_store").count(), 1, "{method}\n{ir}");
        assert_eq!(ir.matches("java.array_get").count(), 2, "{method}\n{ir}");
        assert!(
            !ir.contains("java.invoke_static builtin.string \"brolga"),
            "{method}\n{ir}"
        );
    }
}

/// Views whose type and order are computed, every access mode, and the sites' conversions.
#[test]
fn a_computed_byte_array_view_answers_and_refuses_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ByteViewHandles", &[]);
}

/// A write through a view is a write of the array's elements to every analysis.
#[test]
fn a_write_through_a_byte_array_view_changes_the_elements_read_after_it() {
    assert_fixture_parity_all_modes("ByteViewFacts", &[]);
}

/// `VarHandle`s of fields: every access mode on every field type, and what a JVM throws.
#[test]
fn var_handle_access_modes_match_openjdk() {
    assert_fixture_parity_all_modes("VarHandleModes", &[]);
}

/// The same accesses through handles that the build cannot resolve.
#[test]
fn a_var_handle_held_at_run_time_matches_openjdk() {
    assert_fixture_parity_all_modes("VarHandleVirtual", &[]);
}

#[test]
fn var_handle_conversions_match_openjdk() {
    assert_fixture_parity_all_modes("VarHandleConversions", &[]);
}

#[test]
fn bad_var_handle_arguments_throw_what_openjdk_throws() {
    assert_fixture_parity_all_modes("VarHandleBadArguments", &[]);
}

#[test]
fn computed_var_handle_lookups_match_openjdk() {
    assert_fixture_parity_all_modes("VarHandleSearch", &[]);
}

/// A lookup on a class known only at run time can mean a field of any class, and hundreds of
/// classes can be the one that looks. The search of 1,600 classes needs more constants than one
/// class file holds.
#[test]
fn a_var_handle_lookup_can_search_thousands_of_classes() {
    use std::fmt::Write;

    const CLASSES: usize = 1600;
    // Every fourth class can be the one that looks.
    let look = |i: usize| match i % 4 {
        0 => "static MethodHandles.Lookup look() { return MethodHandles.lookup(); }",
        _ => "",
    };
    let mut source = String::from(
        "import java.lang.invoke.MethodHandles;
public class ManyClasses {
    public static void main(String[] args) throws Exception {
        Object[] objects = {new C0(), new C799(), new C1599(), new Lacks()};
        for (Object object : objects) {
            try {
                System.out.println((int) C4.look()
                        .findStaticVarHandle(object.getClass(), \"f\", int.class).get());
            } catch (NoSuchFieldException e) {
                System.out.println(e.getMessage());
            }
        }
    }
",
    );
    source.push_str("    static class Lacks {}\n");
    for i in 0..CLASSES {
        writeln!(
            source,
            "    static class C{i} {{ static int f = {i}; {} }}",
            look(i)
        )
        .expect("a string");
    }
    source.push_str("}\n");
    let folder = TempDir::new().expect("temp dir");
    let file = folder.path().join("ManyClasses.java");
    fs::write(&file, source).expect("write the program");
    let classes = javac_class_dir(&[file]);
    assert_class_dir_parity_all_modes(classes.path(), "ManyClasses", &[], None);
}

/// Virtual threads that share fields through handles.
#[test]
fn var_handle_accesses_of_virtual_threads_match_openjdk() {
    assert_fixture_parity_all_modes("VarHandleThreads", &[]);
}

/// A field that only a handle writes: no pass that reads the writes of a field may miss it.
#[test]
fn a_write_through_a_var_handle_is_a_write_to_every_analysis() {
    assert_fixture_parity_all_modes("VarHandleFacts", &[]);
}

#[test]
fn var_handles_of_narrow_and_floating_fields_match_openjdk() {
    assert_fixture_parity_all_modes("VarHandleEdges", &[]);
}

/// Which fields a lookup may have, by the class that looks and the package it is in.
#[test]
fn var_handle_field_access_matches_openjdk() {
    let root = fixtures_dir().join("packages").join("VarHandleAccess");
    let mut sources = Vec::new();
    collect_files_with_ext(&root, "java", &mut sources);
    sources.sort();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&[sources], workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "b/Main", &[], None);
}

/// Which members a lookup may have, by the class that looks and the package it is in.
#[test]
fn method_handle_access_matches_openjdk() {
    let root = fixtures_dir().join("packages").join("HandleAccess");
    let mut sources = Vec::new();
    collect_files_with_ext(&root, "java", &mut sources);
    sources.sort();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&[sources], workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "b/B", &[], None);
}

#[test]
fn enum_pattern_switches_match_openjdk() {
    assert_fixture_parity_all_modes("EnumPatternSwitches", &[]);
}

/// `javac` gives the constants of a pattern switch on a `Character`, a `Byte` or a `Short` as `int`
/// labels, as it does for an `Integer`.
#[test]
fn constants_of_a_pattern_switch_on_a_box_match_openjdk() {
    assert_fixture_parity_all_modes("SwitchBoxLabels", &[]);
}

/// A package-private method is overridden only from its own run-time package (JVMS §5.4.5), in
/// the shapes of j2cl's `packageprivatemethods` test.
#[test]
fn package_private_overrides_match_openjdk() {
    let root = fixtures_dir()
        .join("packages")
        .join("PackagePrivateOverrides");
    let mut sources = Vec::new();
    collect_files_with_ext(&root, "java", &mut sources);
    sources.sort();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&[sources], workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "PackagePrivateOverrides", &[], None);
}

/// Package-private methods overridden across two packages and called from each.
#[test]
fn cross_package_dispatch_matches_openjdk() {
    let root = fixtures_dir().join("packages").join("CrossPackageDispatch");
    let mut sources = Vec::new();
    collect_files_with_ext(&root, "java", &mut sources);
    sources.sort();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&[sources], workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "p/Main", &[], None);
}

/// Every shape of `main` the launcher accepts: instance or static, with or without the argument
/// array, declared or inherited, and which one it picks when a class has several.
#[test]
fn every_kind_of_main_launches_as_on_the_jvm() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    // The launcher also runs a package-private `main` of a superclass in another package.
    let base = workdir.path().join("PackageBase.java");
    fs::write(
        &base,
        "package launchpkg; public class PackageBase { void main() { \
         System.out.println(\"PackageBase.main on \" + getClass().getName()); } }",
    )
    .expect("failed to write source");
    let sub = workdir.path().join("LaunchPackageParent.java");
    fs::write(
        &sub,
        "class LaunchPackageParent extends launchpkg.PackageBase {}",
    )
    .expect("failed to write source");
    compile_java_stages(
        &[vec![fixtures_dir().join("LaunchShapes.java"), base, sub]],
        workdir.path(),
    );
    let classes = workdir.path();
    std::thread::scope(|scope| {
        let launches = [
            "LaunchShapes",
            "LaunchInstance",
            "LaunchInstanceNoArguments",
            "LaunchStaticNoArguments",
            "LaunchArgumentsWin",
            "LaunchSkipsUnusable",
            "LaunchInherited",
            "LaunchOverride",
            "LaunchInheritedStatic",
            "LaunchPackageParent",
            "LaunchDefault",
            "LaunchSuperclassFirst",
            "LaunchInterface",
            "LaunchAbstractStatic",
            "LaunchRecord",
            "LaunchEnum",
            "LaunchConstructorThrows",
            "LaunchMainThrows",
        ]
        .map(|entry| {
            spawn_in_test(scope, move || {
                assert_class_dir_parity_all_modes(classes, entry, &[], None);
            })
        });
        for launch in launches {
            join_rethrowing(launch);
        }
    });
}

#[test]
fn compact_source_files_match_openjdk() {
    let stdin: &[u8] = b"Ada\nthree\nto\nfourteen\n\ncaf\xc3\xa9\n";
    assert_fixture_parity_with_stdin("CompactSource", &[], Some(stdin));
}

#[test]
fn lambdas_box_and_unbox_byte_short_and_char() {
    assert_fixture_parity_all_modes("LambdaNarrowBoxing", &[]);
}

#[test]
fn lambda_adaptations_match_openjdk() {
    assert_fixture_parity_all_modes("LambdaAdaptations", &[]);
}

#[test]
fn small_exceptions_match_openjdk() {
    assert_fixture_parity_all_modes("SmallExceptions", &[]);
}

/// A lambda class whose interface has a default method and a printing initializer initializes
/// that interface at the site's first evaluation, as on the JVM. Its instance field is not a
/// singleton field, because another class in its initialization closure has an initializer, so
/// the site keeps its guard.
#[test]
fn lambda_interface_initialization_matches_openjdk() {
    assert_fixture_parity_all_modes("LambdaInterfaceInit", &[]);
}

#[test]
fn function_interfaces_match_openjdk() {
    assert_fixture_parity_all_modes("FunctionInterfaces", &[]);
}

#[test]
fn lambda_markers_and_bridges_match_openjdk() {
    assert_fixture_parity_all_modes("LambdaMarkers", &[]);
}

/// Each lambda or method reference that captures nothing gives one object per site, as on the
/// JVM: through inlined copies of the site, in initializers that are pure, in progress or
/// failing, and in the library. The optimizer proves each such class's instance field.
#[test]
fn lambda_identity_matches_openjdk() {
    let (_, opt) = assert_fixture_parity_all_modes("LambdaIdentity", &[]);
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.singleton_fields >= 12, "{:#?}", opt.opt_stats);
}

/// In `gaps/` because javac's `$deserializeLambda$` calls `SerializedLambda`, which only
/// deserialization reaches.
#[test]
fn serializable_lambdas_match_openjdk() {
    assert_reachability_fixture(
        fixture("gaps/SerializableLambdas.java"),
        "SerializableLambdas",
    );
}

#[test]
fn class_initialization_triggers_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitTriggers.java"), "ClassInitTriggers");
}

#[test]
fn class_initialization_cycles_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitCycles.java"), "ClassInitCycles");
}

#[test]
fn class_initialization_errors_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitErrors.java"), "ClassInitErrors");
}

/// The cases an independent conformance review of JLS 12.4 found sound: triggers, predecessors,
/// cycles, failures and retries, handlers, barriers, method references, nested classes and enum
/// switches, each compared with the JVM.
#[test]
fn class_initialization_controls_match_openjdk() {
    assert_fixture_parity_all_modes("ClassInitControls", &[]);
}

/// A constructor reference initializes its class before it converts its arguments, so a null
/// that fails to unbox, a failed cast and a failing initializer arrive in the JVM's order. A
/// static method reference still converts first.
#[test]
fn constructor_references_initialize_their_class_before_converting_arguments() {
    assert_fixture_parity_all_modes("ClassInitCtorRefs", &[]);
}

/// A lambda evaluated while its interface is being initialized is an instance, not null, and
/// stays the site's one instance.
#[test]
fn a_lambda_evaluated_during_interface_initialization_is_not_null() {
    assert_fixture_parity_all_modes("ClassInitLambdaReentry", &[]);
}

/// The cause a later use of a failed class carries names the retrying thread, including a
/// shutdown hook, and stops where the JVM's message buffer stops.
#[test]
fn a_failed_class_records_the_thread_and_a_bounded_message_as_the_jvm_does() {
    assert_fixture_parity_all_modes("ClassInitFailureRecord", &[]);
}

#[test]
fn lambda_class_names_match_openjdk() {
    assert_fixture_parity_all_modes("LambdaClassNames", &[]);
}

#[test]
fn indy_link_per_instruction_matches_openjdk() {
    assert_fixture_parity_all_modes("IndyLinkPerInstruction", &[]);
}

#[test]
fn enum_constants_during_init_match_openjdk() {
    assert_fixture_parity_all_modes("EnumConstantsDuringInit", &[]);
}

#[test]
fn enum_constants_after_failure_match_openjdk() {
    assert_fixture_parity_all_modes("EnumConstantsAfterFailure", &[]);
}

#[test]
fn enum_constants_null_after_failure_match_openjdk() {
    assert_fixture_parity_all_modes("EnumConstantsNullAfterFailure", &[]);
}

#[test]
fn enum_constants_null_then_init_match_openjdk() {
    assert_fixture_parity_all_modes("EnumConstantsNullThenInit", &[]);
}

#[test]
fn enum_labels_through_the_constant_table_match_openjdk() {
    assert_fixture_parity_all_modes("EnumLabelVia", &[]);
}

#[test]
fn enum_label_table_shared_by_sites_match_openjdk() {
    assert_fixture_parity_all_modes("EnumLabelSites", &[]);
}

#[test]
fn enum_labels_before_constants_assigned_match_openjdk() {
    assert_fixture_parity_all_modes("EnumLabelInConstructor", &[]);
}

#[test]
fn enum_labels_without_a_table_match_openjdk() {
    assert_fixture_parity_all_modes("EnumLabelOrder", &[]);
}

/// Enums reached only through the library paths to the enum registry keep their constants.
#[test]
fn enum_constants_of_untouched_enums_match_openjdk() {
    assert_fixture_parity_all_modes("EnumConstantsUntouched", &[]);
}

#[test]
fn entry_init_error_matches_openjdk() {
    for kind in ["oom", "soe", "none"] {
        assert_fixture_parity_all_modes("EntryInitError", &[("ENTRY_ERROR", kind)]);
    }
}

#[test]
fn linkage_errors_match_openjdk() {
    assert_fixture_parity_all_modes("LinkageErrors", &[]);
}

/// Program arguments decode as the JVM decodes them: in the locale's codeset, with invalid and
/// truncated UTF-8 replaced, empty arguments kept, and a long list passed whole, ahead of time
/// and under the JIT. The ISO-8859-15 locale runs only on a machine that has it installed.
#[test]
fn program_arguments_match_openjdk() {
    use std::{ffi::OsString, os::unix::ffi::OsStringExt};

    let tmp = TempDir::new().expect("temp dir");
    let source = workspace_root().join("tests/fixtures/ProgramArguments.java");
    run_tool(
        tmp.path(),
        "javac",
        &["-d", ".", source.to_str().expect("UTF-8 path")],
    );
    let mut binaries = stdlib_classes().to_vec();
    binaries.push(fs::read(tmp.path().join("ProgramArguments.class")).expect("class file"));

    let every_high_byte: Vec<u8> = (0x80..=0xff).collect();
    let samples: Vec<OsString> = [
        &b""[..],
        &every_high_byte,
        b"\xa4uro \xbd \xa6\xa8 \xb4\xb8 \xbc\xbe",
        b"plain",
        b"caf\xc3\xa9",
        b"bad\xff\xfe",
        b"\xe2\x82",
        b"\xf0\x9f\x98\x80",
        b"\xed\xa0\x80",
        b"tab\tnl\n",
        b"",
    ]
    .iter()
    .map(|b| OsString::from_vec(b.to_vec()))
    .collect();
    let long: Vec<OsString> = (0..20_000)
        .map(|i| OsString::from(format!("a{i}")))
        .collect();

    for (label, config) in [
        ("unopt", OptConfig::disabled()),
        ("opt", OptConfig::all_enabled()),
    ] {
        let exe = tmp.path().join(format!("args-{label}"));
        compile_program_to_executable_with_opts(
            &binaries,
            "ProgramArguments",
            runtime_staticlib(),
            &exe,
            config,
        )
        .expect("brolgac compilation failed");
        let mut locales = vec!["C.UTF-8", "C"];
        if iso_8859_15_locale_is_installed() {
            locales.push(ISO_8859_15_LOCALE);
        } else {
            eprintln!("SKIP locale: {ISO_8859_15_LOCALE} is not installed");
        }
        for locale in locales {
            for args in [&samples, &long, &Vec::new()] {
                let jvm = oracle::java()
                    .current_dir(tmp.path())
                    .env("LC_ALL", locale)
                    .args(["-cp", ".", "ProgramArguments"])
                    .args(args)
                    .output()
                    .expect("failed to run java");
                let native = Command::new(&exe)
                    .env("LC_ALL", locale)
                    .args(args)
                    .test_output("ProgramArguments");
                assert_same_output(
                    &format!("{label} LC_ALL={locale} with {} arguments", args.len()),
                    &native,
                    &jvm,
                );
            }
        }
        // Decoding allocates a string per argument; collect at every allocation once.
        let jvm = oracle::java()
            .current_dir(tmp.path())
            .env("LC_ALL", "C.UTF-8")
            .args(["-cp", ".", "ProgramArguments"])
            .args(&samples)
            .output()
            .expect("failed to run java");
        let native = Command::new(&exe)
            .env("LC_ALL", "C.UTF-8")
            .env("JRT_GC_STRESS", "1")
            .args(&samples)
            .test_output("ProgramArguments");
        assert_same_output(&format!("{label} under GC stress"), &native, &jvm);
    }

    if jit_repeats_plain_run() {
        return;
    }
    let none: Vec<OsString> = Vec::new();
    let mut runs = vec![
        ("C.UTF-8", &samples),
        ("C", &samples),
        ("C.UTF-8", &long),
        ("C.UTF-8", &none),
    ];
    if iso_8859_15_locale_is_installed() {
        runs.push((ISO_8859_15_LOCALE, &samples));
    }
    for (locale, args) in runs {
        let jvm = oracle::java()
            .current_dir(tmp.path())
            .env("LC_ALL", locale)
            .args(["-cp", ".", "ProgramArguments"])
            .args(args)
            .output()
            .expect("failed to run java");
        let jit = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .env("LC_ALL", locale)
            .arg("--no-project")
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("-cp")
            .arg(tmp.path())
            .args(["--main", "ProgramArguments", "--run", "--"])
            .args(args)
            .test_output("ProgramArguments");
        assert_same_output(
            &format!("JIT LC_ALL={locale} with {} arguments", args.len()),
            &jit,
            &jvm,
        );
    }
}

/// A value of `int` type leaves the operand stack as a `byte`, `char`, `short` or `boolean` at a
/// return and at a `putstatic`, and the JVM narrows it there. `javac` writes the narrowing
/// instruction itself, so the class file here replaces the constant a method pushes with an
/// `int` that does not fit, as another compiler or a bytecode tool may.
#[test]
fn an_int_leaving_the_stack_is_narrowed_to_the_declared_type() {
    use ristretto_classfile::attributes::Instruction::{
        Bipush, Iconst_1, Iconst_2, Ior, Ishl, Sipush,
    };

    let dir = javac_sources_dir(&[(
        "NarrowEdges.java",
        r#"
public class NarrowEdges {
    static byte sb; static char sc; static short ss; static boolean sz;
    byte ib; char ic; short is; boolean iz;

    static byte rb() { return 1; }
    static char rc() { return 1; }
    static short rs() { return 1; }
    static boolean rz() { return true; }

    static void putB() { sb = 1; }
    static void putC() { sc = 1; }
    static void putS() { ss = 1; }
    static void putZ() { sz = true; }

    void putInstance() { ib = 1; ic = 1; is = 1; iz = true; }

    public static void main(String[] args) {
        System.out.println("return byte " + (rb() + 0));
        System.out.println("return char " + (rc() + 0));
        System.out.println("return short " + (rs() + 0));
        System.out.println("return boolean " + (rz() ? "true" : "false"));
        putB(); putC(); putS(); putZ();
        System.out.println("static byte " + (sb + 0));
        System.out.println("static char " + (sc + 0));
        System.out.println("static short " + (ss + 0));
        System.out.println("static boolean " + (sz ? "true" : "false"));
        NarrowEdges e = new NarrowEdges();
        e.putInstance();
        System.out.println("instance " + (e.ib + 0) + " " + (e.ic + 0) + " " + (e.is + 0)
            + " " + (e.iz ? "true" : "false"));
    }
}
"#,
    )]);
    // 255 is -1 as a byte, -1 is 65535 as a char, 65537 is 1 as a short, and 2 is false.
    let byte = [Sipush(255)];
    let char = [Iconst_1, Sipush(-1), Ior];
    let short = [Iconst_1, Bipush(16), Ishl, Iconst_1, Ior];
    let boolean = [Iconst_2];
    for (method, descriptor, value) in [
        ("rb", "()B", &byte[..]),
        ("rc", "()C", &char[..]),
        ("rs", "()S", &short[..]),
        ("rz", "()Z", &boolean[..]),
        ("putB", "()V", &byte[..]),
        ("putC", "()V", &char[..]),
        ("putS", "()V", &short[..]),
        ("putZ", "()V", &boolean[..]),
    ] {
        replace_first_instruction(
            dir.path(),
            "NarrowEdges",
            method,
            descriptor,
            Iconst_1,
            value,
        );
    }
    assert_class_dir_parity_all_modes(dir.path(), "NarrowEdges", &[], None);
}

/// The JVM narrows a `byte`, `char`, `short` or `boolean` at `putfield` and leaves a call argument
/// as the full `int` the caller pushed, so a callee sees `511` in a `byte` parameter. `javac`
/// never writes such a call, so the class file here replaces the constant each caller pushes. The
/// four kinds go through a static call, a virtual call, an interface call, a lambda's captured
/// argument and `putfield`, and a callee that compares its parameter against the range of its
/// declared type shows that the optimizer assumes no such range.
#[test]
fn a_call_argument_is_not_narrowed_and_a_putfield_is() {
    use ristretto_classfile::attributes::Instruction::{
        Bipush, Iconst_0, Iconst_1, Iconst_2, Ior, Ishl, Sipush,
    };

    let dir = javac_sources_dir(&[(
        "NarrowArgs.java",
        r#"
import java.util.function.IntSupplier;

public class NarrowArgs {
    interface Take { int b(byte v); int c(char v); int s(short v); int z(boolean v); }

    static class Impl implements Take {
        public int b(byte v) { return v; }
        public int c(char v) { return v; }
        public int s(short v) { return v; }
        public int z(boolean v) { return v ? 1 : 0; }
    }

    byte fb; char fc; short fs; boolean fz;

    // A callee that tests the range its parameter type implies.
    static int rb(byte v) { return v > 127 ? 1 : 0; }
    static int rc(char v) { return v < 0 ? 1 : 0; }
    static int rs(short v) { return v > 32767 ? 1 : 0; }
    static int rangeB() { return rb((byte) 0); }
    static int rangeC() { return rc((char) 0); }
    static int rangeS() { return rs((short) 0); }

    static int sb(byte v) { return v; }
    static int sc(char v) { return v; }
    static int ss(short v) { return v; }
    static int sz(boolean v) { return v ? 1 : 0; }

    int vb(byte v) { return v; }
    int vc(char v) { return v; }
    int vs(short v) { return v; }
    int vz(boolean v) { return v ? 1 : 0; }

    static int staticB() { return sb((byte) 0); }
    static int staticC() { return sc((char) 0); }
    static int staticS() { return ss((short) 0); }
    static int staticZ() { return sz(false); }

    static int virtualB(NarrowArgs n) { return n.vb((byte) 0); }
    static int virtualC(NarrowArgs n) { return n.vc((char) 0); }
    static int virtualS(NarrowArgs n) { return n.vs((short) 0); }
    static int virtualZ(NarrowArgs n) { return n.vz(false); }

    static int interfaceB(Take t) { return t.b((byte) 0); }
    static int interfaceC(Take t) { return t.c((char) 0); }
    static int interfaceS(Take t) { return t.s((short) 0); }
    static int interfaceZ(Take t) { return t.z(false); }

    static int lambdaB() { byte v = 0; IntSupplier f = () -> sb(v); return f.getAsInt(); }
    static int lambdaC() { char v = 0; IntSupplier f = () -> sc(v); return f.getAsInt(); }
    static int lambdaS() { short v = 0; IntSupplier f = () -> ss(v); return f.getAsInt(); }
    static int lambdaZ() { boolean v = false; IntSupplier f = () -> sz(v); return f.getAsInt(); }

    static NarrowArgs putFields() {
        NarrowArgs n = new NarrowArgs();
        n.fb = 0;
        n.fc = 0;
        n.fs = 0;
        n.fz = false;
        return n;
    }

    public static void main(String[] args) {
        NarrowArgs n = new NarrowArgs();
        Take t = new Impl();
        System.out.println("static " + staticB() + " " + staticC() + " " + staticS() + " " + staticZ());
        System.out.println("virtual " + virtualB(n) + " " + virtualC(n) + " " + virtualS(n) + " " + virtualZ(n));
        System.out.println("interface " + interfaceB(t) + " " + interfaceC(t) + " " + interfaceS(t) + " " + interfaceZ(t));
        System.out.println("range " + rangeB() + " " + rangeC() + " " + rangeS());
        System.out.println("lambda " + lambdaB() + " " + lambdaC() + " " + lambdaS() + " " + lambdaZ());
        NarrowArgs p = putFields();
        System.out.println("putfield " + (p.fb + 0) + " " + (p.fc + 0) + " " + (p.fs + 0) + " " + (p.fz ? "true" : "false"));
    }
}
"#,
    )]);
    // 511 is -1 as a byte, -1 is 65535 as a char, 65537 is 1 as a short, and 2 is false.
    let byte = [Sipush(511)];
    let char = [Iconst_1, Sipush(-1), Ior];
    let short = [Iconst_1, Bipush(16), Ishl, Iconst_1, Ior];
    let boolean = [Iconst_2];
    let kinds = [
        ("B", &byte[..]),
        ("C", &char[..]),
        ("S", &short[..]),
        ("Z", &boolean[..]),
    ];
    for (kind, value) in &kinds[..3] {
        replace_first_instruction(
            dir.path(),
            "NarrowArgs",
            &format!("range{kind}"),
            "()I",
            Iconst_0,
            value,
        );
    }
    for (prefix, descriptor) in [
        ("static", "()I"),
        ("virtual", "(LNarrowArgs;)I"),
        ("interface", "(LNarrowArgs$Take;)I"),
        ("lambda", "()I"),
    ] {
        for (kind, value) in kinds {
            replace_first_instruction(
                dir.path(),
                "NarrowArgs",
                &format!("{prefix}{kind}"),
                descriptor,
                Iconst_0,
                value,
            );
        }
    }
    for (_, value) in kinds {
        replace_first_instruction(
            dir.path(),
            "NarrowArgs",
            "putFields",
            "()LNarrowArgs;",
            Iconst_0,
            value,
        );
    }
    assert_class_dir_parity_all_modes(dir.path(), "NarrowArgs", &[], None);
}

/// `bastore` into a `boolean[]` keeps the low bit of the `int` it stores, and into a `byte[]` the
/// low eight bits. The array's kind is known from the allocation, from a parameter's descriptor,
/// and not after two branches meet, so each of those three paths stores `2`.
#[test]
fn bastore_keeps_the_low_bit_of_a_boolean_array_element() {
    use ristretto_classfile::attributes::Instruction::{Iconst_1, Iconst_2};

    let dir = javac_sources_dir(&[(
        "BooleanStores.java",
        r#"
public class BooleanStores {
    static String fromAllocation() {
        boolean[] a = new boolean[2];
        a[0] = true;
        return a[0] ? "set" : "clear";
    }

    static String fromParameter(boolean[] a) {
        a[0] = true;
        return a[0] ? "set" : "clear";
    }

    static String afterJoin(boolean[] x, boolean[] y, boolean pick) {
        boolean[] a = pick ? x : y;
        a[0] = true;
        return a[0] ? "set" : "clear";
    }

    static int byteControl(byte[] b) {
        b[0] = 1;
        return b[0];
    }

    public static void main(String[] args) {
        System.out.println(fromAllocation());
        System.out.println(fromParameter(new boolean[1]));
        System.out.println(afterJoin(new boolean[1], new boolean[1], args.length == 0));
        System.out.println(afterJoin(new boolean[1], new boolean[1], args.length != 0));
        System.out.println(byteControl(new byte[1]));
    }
}
"#,
    )]);
    for (method, descriptor) in [
        ("fromAllocation", "()Ljava/lang/String;"),
        ("fromParameter", "([Z)Ljava/lang/String;"),
        ("afterJoin", "([Z[ZZ)Ljava/lang/String;"),
        ("byteControl", "([B)I"),
    ] {
        replace_first_instruction(
            dir.path(),
            "BooleanStores",
            method,
            descriptor,
            Iconst_1,
            &[Iconst_2],
        );
    }
    assert_class_dir_parity_all_modes(dir.path(), "BooleanStores", &[], None);
}

/// The verifier accepts a local that holds a new object before its constructor runs and has the
/// constructor initialize every alias (JVMS 4.10.1.2). The compiler refuses the shape with a
/// finding, because the null-check pass assumes an object is initialized wherever it is used.
#[test]
fn a_local_alias_of_an_uninitialized_object_runs_on_the_jvm_and_is_refused_here() {
    use brolga_frontend::FindingKind;
    use ristretto_classfile::{
        ClassFile,
        attributes::Instruction::{Aload_0, Areturn, Astore_0, Dup, Invokespecial, New},
    };

    let dir = javac_sources_dir(&[(
        "Alias.java",
        "public class Alias { static Object make(Object unused) { return new Object(); } \
         public static void main(String[] args) { System.out.println(make(null) != null); } }",
    )]);
    let path = dir.path().join("Alias.class");
    let mut class =
        ClassFile::from_bytes(&fs::read(&path).expect("read the class")).expect("parse the class");
    {
        let (code, _) = method_code(&mut class, "make", "(Ljava/lang/Object;)Ljava/lang/Object;");
        assert!(
            matches!(code.as_slice(), [New(_), Dup, Invokespecial(_), Areturn]),
            "{code:?}"
        );
        // new; astore_0; aload_0; invokespecial <init>; aload_0; areturn
        code[1] = Astore_0;
        code.insert(2, Aload_0);
        code.insert(4, Aload_0);
    }
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    fs::write(&path, bytes).expect("write the class");

    let jvm = oracle::java()
        .arg("-cp")
        .arg(dir.path())
        .arg("Alias")
        .output()
        .expect("failed to invoke java");
    assert_eq!(
        (
            jvm.status.success(),
            String::from_utf8_lossy(&jvm.stdout).trim()
        ),
        (true, "true"),
        "{}",
        String::from_utf8_lossy(&jvm.stderr)
    );

    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    classes.push(fs::read(&path).expect("read the class"));
    let exe = dir.path().join("alias");
    let refused = compile_program_to_executable_with_opts(
        &classes,
        "Alias",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .expect_err("the alias is refused");
    assert_eq!(
        refused.finding().map(|f| &f.kind),
        Some(&FindingKind::ObjectUsedBeforeConstructor {
            class: "java/lang/Object".to_owned()
        }),
        "{refused}"
    );
}

/// A pattern switch's restart index is in `0..=labels`, and `SwitchBootstraps` throws an
/// `IndexOutOfBoundsException` for any other. `javac` only passes `0` and the index of a failed
/// guard, so the class file here replaces the initial `0` with an index that is out of range or
/// legal but not zero, in a `typeSwitch` and in an `enumSwitch` (which answers a null selector
/// before it checks the index).
#[test]
fn a_switch_restart_index_out_of_range_throws_as_on_the_jvm() {
    use ristretto_classfile::attributes::Instruction::{Iconst_0, Iconst_2, Iconst_3, Iconst_m1};

    let mut source = String::from(
        r#"
public class RestartIndexes {
    enum E { A, B }
"#,
    );
    let restarts = [
        ("Below", "m1"),
        ("Zero", "0"),
        ("Last", "2"),
        ("Above", "3"),
    ];
    for (name, _) in restarts {
        source.push_str(&format!(
            "    static int type{name}(Object o) {{ return switch (o) {{ case String s -> 1; \
             case Integer i -> 2; default -> 0; }}; }}\n\
             static int enum{name}(E e) {{ return switch (e) {{ case A -> 1; \
             case E x when x == E.B -> 2; case E x -> 3; }}; }}\n"
        ));
    }
    source.push_str(
        r#"
    static String show(java.util.function.IntSupplier call) {
        try {
            return String.valueOf(call.getAsInt());
        } catch (IndexOutOfBoundsException e) {
            return "IOOBE " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        Object[] selectors = {"s", 7, 2.5, null};
        E[] constants = {E.A, E.B, null};
"#,
    );
    for (name, _) in restarts {
        source.push_str(&format!(
            "        for (Object o : selectors) {{ System.out.println(\"type{name} \" + o + \" \" \
             + show(() -> type{name}(o))); }}\n\
             for (E e : constants) {{ System.out.println(\"enum{name} \" + e + \" \" \
             + show(() -> enum{name}(e))); }}\n"
        ));
    }
    source.push_str("    }\n}\n");
    let dir = javac_sources_dir(&[("RestartIndexes.java", &source)]);
    for (name, restart) in restarts {
        let value = match restart {
            "m1" => Iconst_m1,
            "0" => Iconst_0,
            "2" => Iconst_2,
            _ => Iconst_3,
        };
        for (method, descriptor) in [
            (format!("type{name}"), "(Ljava/lang/Object;)I"),
            (format!("enum{name}"), "(LRestartIndexes$E;)I"),
        ] {
            replace_first_instruction(
                dir.path(),
                "RestartIndexes",
                &method,
                descriptor,
                Iconst_0,
                std::slice::from_ref(&value),
            );
        }
    }
    assert_class_dir_parity_all_modes(dir.path(), "RestartIndexes", &[], None);
}

/// `ObjectMethods` takes the components to compare from the getter handles and ignores the name
/// list, which only `toString` prints. A class file whose `equals` site names the components
/// `a;a` still compares `a` and `b`, as the JVM does, while `toString` keeps the names it has.
#[test]
fn a_record_equals_reads_its_getter_handles_not_the_name_list() {
    use ristretto_classfile::{
        ClassFile,
        attributes::{Attribute, Instruction},
    };

    let dir = javac_sources_dir(&[(
        "RecordHandles.java",
        r#"
public class RecordHandles {
    record Pair(int a, int b) {}

    public static void main(String[] args) {
        Pair p = new Pair(1, 2);
        System.out.println(p.equals(new Pair(1, 2)));
        System.out.println(p.equals(new Pair(1, 3)));
        System.out.println(p.equals(new Pair(9, 2)));
        System.out.println(p + " " + p.hashCode());
    }
}
"#,
    )]);
    let path = dir.path().join("RecordHandles$Pair.class");
    let mut class =
        ClassFile::from_bytes(&fs::read(&path).expect("read the class")).expect("parse the class");
    let shared = {
        let (code, _) = method_code(&mut class, "equals", "(Ljava/lang/Object;)Z");
        code.iter()
            .find_map(|i| match i {
                Instruction::Invokedynamic(site) => Some(*site),
                _ => None,
            })
            .expect("equals is an invokedynamic")
    };
    let bootstrap_index = match class.constant_pool.try_get_invoke_dynamic(shared) {
        Ok((bootstrap, _)) => *bootstrap,
        Err(error) => panic!("not an invokedynamic constant: {error}"),
    };
    let wrong_names = class.constant_pool.add_string("a;a").expect("add");
    let own_bootstrap = {
        let methods = class
            .attributes
            .iter_mut()
            .find_map(|a| match a {
                Attribute::BootstrapMethods { methods, .. } => Some(methods),
                _ => None,
            })
            .expect("a record has bootstrap methods");
        let mut own = methods[usize::from(bootstrap_index)].clone();
        own.arguments[1] = wrong_names;
        methods.push(own);
        u16::try_from(methods.len() - 1).expect("few bootstrap methods")
    };
    let own_site = class
        .constant_pool
        .add_invoke_dynamic(
            own_bootstrap,
            "equals",
            "(LRecordHandles$Pair;Ljava/lang/Object;)Z",
        )
        .expect("add");
    {
        let (code, _) = method_code(&mut class, "equals", "(Ljava/lang/Object;)Z");
        for instruction in code.iter_mut() {
            if matches!(instruction, Instruction::Invokedynamic(_)) {
                *instruction = Instruction::Invokedynamic(own_site);
            }
        }
    }
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    fs::write(&path, bytes).expect("write the class");
    assert_class_dir_parity_all_modes(dir.path(), "RecordHandles", &[], None);
}

#[test]
fn get_class_through_a_missing_jdk_interface_runs() {
    assert_differential_parity("MissingJdkInterfaceReceiver");
}

/// A helper keeps the classes of its callers when the program looks up only other overloads of
/// its name.
#[test]
fn a_lookup_of_another_overload_is_no_handle_of_a_helper() {
    assert_fixture_parity_all_modes("HelperOtherOverload", &[]);
}

/// A method type made with `List.of` is as known as one made with class literals.
#[test]
fn a_list_method_type_of_another_overload_is_no_handle_of_a_helper() {
    assert_fixture_parity_all_modes("HelperListOverload", &[]);
}

/// A `Class[]` that a call can write to is not read, even while another reference to it stays on
/// the stack, so the method type is unknown and the helper's lookup is refused. `javac` writes no
/// such code, and a JVM runs it.
#[test]
fn a_method_type_of_an_array_that_a_call_was_given_is_unknown() {
    use ristretto_classfile::{ClassFile, attributes::Instruction};

    let dir = javac_class_dir(&[fixtures_dir().join("HelperArrayMutation.java")]);
    let path = dir.path().join("HelperArrayMutation.class");
    let class =
        ClassFile::from_bytes(&fs::read(&path).expect("read the class")).expect("parse the class");
    let pool = &class.constant_pool;
    let method = |wanted: &str, of: &str| {
        (1..u16::MAX)
            .find(|&index| {
                pool.try_get_method_ref(index)
                    .is_ok_and(|(_, name_and_type)| {
                        let (name, descriptor) = pool
                            .try_get_name_and_type(*name_and_type)
                            .expect("a method reference");
                        let text = |i| pool.try_get_utf8(i).expect("a name").to_rust_string();
                        text(*name) == wanted && text(*descriptor).starts_with(of)
                    })
            })
            .expect("the class calls the method")
    };
    let mutate = method("mutate", "([Ljava/lang/Class;)V");
    let method_type = method("methodType", "(Ljava/lang/Class;[Ljava/lang/Class;)");
    // The first `methodType` call is `main`'s, of the array.
    replace_first_instruction(
        dir.path(),
        "HelperArrayMutation",
        "main",
        "([Ljava/lang/String;)V",
        Instruction::Invokestatic(method_type),
        &[
            Instruction::Dup,
            Instruction::Invokestatic(mutate),
            Instruction::Invokestatic(method_type),
        ],
    );

    let jvm = oracle::java()
        .arg("-cp")
        .arg(dir.path())
        .arg("HelperArrayMutation")
        .output()
        .expect("failed to invoke java");
    assert_eq!(
        String::from_utf8_lossy(&jvm.stdout),
        "A\nB\n",
        "{}",
        String::from_utf8_lossy(&jvm.stderr)
    );

    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    for name in [
        "HelperArrayMutation",
        "HelperArrayMutation$A",
        "HelperArrayMutation$B",
    ] {
        classes.push(fs::read(dir.path().join(format!("{name}.class"))).expect("read the class"));
    }
    let refused = compile_program_to_executable_with_opts(
        &classes,
        "HelperArrayMutation",
        runtime_staticlib(),
        &dir.path().join("program"),
        OptConfig::all_enabled(),
    )
    .expect_err("the helper's class is not known");
    assert_eq!(
        refused.finding().map(|f| &f.kind),
        Some(&brolga_frontend::FindingKind::DynamicMethodLookup {
            method: "findStatic".to_owned()
        }),
        "{refused}"
    );
}

#[test]
fn methods_of_very_different_sizes_match_the_jvm() {
    assert_fixture_parity_all_modes("CompileThreadsUneven", &[]);
}

/// Two references to one array stop being known as such where paths join and only one path kept
/// the second. A call given that second reference can still write to the array.
#[test]
fn a_joined_array_alias_given_to_a_call_is_unknown() {
    use ristretto_classfile::{ClassFile, attributes::Instruction};

    let dir = javac_class_dir(&[fixtures_dir().join("HelperArrayMutation.java")]);
    let path = dir.path().join("HelperArrayMutation.class");
    let class =
        ClassFile::from_bytes(&fs::read(&path).expect("read the class")).expect("parse the class");
    let pool = &class.constant_pool;
    let method = |wanted: &str, of: &str| {
        (1..u16::MAX)
            .find(|&index| {
                pool.try_get_method_ref(index)
                    .is_ok_and(|(_, name_and_type)| {
                        let (name, descriptor) = pool
                            .try_get_name_and_type(*name_and_type)
                            .expect("a method reference");
                        let text = |i| pool.try_get_utf8(i).expect("a name").to_rust_string();
                        text(*name) == wanted && text(*descriptor).starts_with(of)
                    })
            })
            .expect("the class calls the method")
    };
    let mutate = method("mutate", "([Ljava/lang/Class;)V");
    let class_index = (1..u16::MAX)
        .find(|&i| {
            pool.try_get_class(i)
                .is_ok_and(|n| n.to_str_lossy() == "java/lang/Class")
        })
        .expect("Class constant");
    let method_type = method("methodType", "(Ljava/lang/Class;[Ljava/lang/Class;)");
    // The first `methodType` call is `main`'s, of the array.
    replace_first_instruction(
        dir.path(),
        "HelperArrayMutation",
        "main",
        "([Ljava/lang/String;)V",
        Instruction::Invokestatic(method_type),
        &[
            Instruction::Dup,
            Instruction::Iconst_0,
            Instruction::Ifeq(8),
            Instruction::Pop,
            Instruction::Iconst_1,
            Instruction::Anewarray(class_index),
            Instruction::Invokestatic(mutate),
            Instruction::Invokestatic(method_type),
        ],
    );

    // Supply the verifier frame for the inserted join while retaining the Java 25 version.
    use ristretto_classfile::attributes::{Attribute, StackFrame, VerificationType};
    let mut edited = ClassFile::from_bytes(&fs::read(&path).expect("read edited class"))
        .expect("parse edited class");
    let map_name = edited
        .constant_pool
        .add_utf8("StackMapTable")
        .expect("add name");
    let mut object = |name: &str| VerificationType::Object {
        cpool_index: edited.constant_pool.add_class(name).expect("add class"),
    };
    let locals = vec![object("[Ljava/lang/String;")];
    let stack = vec![
        object("java/lang/invoke/MethodHandles$Lookup"),
        object("java/lang/Class"),
        object("java/lang/String"),
        object("java/lang/Class"),
        object("[Ljava/lang/Class;"),
        object("[Ljava/lang/Class;"),
    ];
    let pool = edited.constant_pool.clone();
    for method in &mut edited.methods {
        if pool
            .try_get_utf8(method.name_index)
            .expect("method name")
            .to_str_lossy()
            != "main"
        {
            continue;
        }
        for attr in &mut method.attributes {
            if let Attribute::Code {
                max_stack,
                attributes,
                code,
                ..
            } = attr
            {
                *max_stack = 16;
                let target = code
                    .iter()
                    .position(|i| *i == Instruction::Ifeq(8))
                    .expect("inserted branch")
                    + 4;
                let offset = brolga_frontend::finding::CodeOffsets::new(code).byte_offset(target);
                attributes.clear();
                attributes.push(Attribute::StackMapTable {
                    name_index: map_name,
                    frames: vec![StackFrame::FullFrame {
                        frame_type: 255,
                        offset_delta: u16::try_from(offset).expect("short code"),
                        locals: locals.clone(),
                        stack: stack.clone(),
                    }],
                });
            }
        }
    }
    let mut bytes = Vec::new();
    edited.to_bytes(&mut bytes).expect("serialize edited class");
    fs::write(&path, bytes).expect("write edited class");

    let jvm = oracle::java()
        .arg("-cp")
        .arg(dir.path())
        .arg("HelperArrayMutation")
        .output()
        .expect("failed to invoke java");
    assert_eq!(
        String::from_utf8_lossy(&jvm.stdout),
        "A\nB\n",
        "{}",
        String::from_utf8_lossy(&jvm.stderr)
    );

    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    for name in [
        "HelperArrayMutation",
        "HelperArrayMutation$A",
        "HelperArrayMutation$B",
    ] {
        classes.push(fs::read(dir.path().join(format!("{name}.class"))).expect("read the class"));
    }
    let refused = match compile_program_to_executable_with_opts(
        &classes,
        "HelperArrayMutation",
        runtime_staticlib(),
        &dir.path().join("program"),
        OptConfig::all_enabled(),
    ) {
        Err(error) => error,
        Ok(_) => {
            let native = std::process::Command::new(dir.path().join("program"))
                .output()
                .expect("run native reproducer");
            panic!(
                "a possible alias escaped but compilation accepted it; native status: {}, stdout: {}, stderr: {}",
                native.status,
                String::from_utf8_lossy(&native.stdout),
                String::from_utf8_lossy(&native.stderr)
            );
        }
    };
    assert_eq!(
        refused.finding().map(|f| &f.kind),
        Some(&brolga_frontend::FindingKind::DynamicMethodLookup {
            method: "findStatic".to_owned()
        }),
        "{refused}"
    );
}

/// `List.of` with zero to ten arguments gives a known method type. With an array it doesn't.
#[test]
fn fixed_list_factory_arities_distinguish_helper_overloads() {
    assert_fixture_parity_all_modes("HelperListArities", &[]);
}

#[test]
fn method_handles_shared_by_lookups_match_openjdk() {
    assert_fixture_parity_all_modes("LookupsSharedAndRepeated", &[]);
}

#[test]
fn a_constant_lookup_finds_an_overload_beside_one_the_library_lacks() {
    let output = run_fixture_natively("LookupBesideMissingOverload", &[], &[]);
    let lines: Vec<&str> = output.lines().collect();
    assert_eq!(lines.len(), 3, "{output}");
    assert!(
        lines[0].contains("no handle of java.lang.System.runFinalization"),
        "{output}"
    );
    assert_eq!(lines[1], "true", "{output}");
    assert!(
        lines[2].contains("no handle of java.util.concurrent.Executors.callable"),
        "{output}"
    );
}

#[test]
fn lookups_find_program_methods_whatever_their_names() {
    assert_fixture_parity_all_modes("LookupOfInternalLookingNames", &[]);
}

#[test]
fn branches_on_compared_longs_and_floats_match_openjdk() {
    assert_fixture_parity_all_modes("ThreeWayBranches", &[]);
}

#[test]
fn compared_and_converted_values_keep_their_other_uses() {
    assert_fixture_parity_all_modes("CompareAndConvertValues", &[]);
}
