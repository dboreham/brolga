//! Language semantics, class loading and initialization, lambdas, enums and class-file linkage.

use std::{
    fs,
    path::{Path, PathBuf},
    process::Command,
};

use brolga_frontend::shown_names::CONCATENATION;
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

/// `MethodType.dropParameterTypes` refuses a range with the JVM's message.
#[test]
fn method_type_drop_refuses_a_range_as_on_openjdk() {
    assert_fixture_parity_all_modes("MethodTypeDrop", &[]);
}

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
fn float_min_max_clamp_and_narrowed_operations_match_openjdk() {
    assert_fixture_parity_all_modes("FloatOps", &[]);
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
fn interface_method_slots_and_diamond_inheritance_match_openjdk() {
    assert_fixture_parity_all_modes("InterfaceMethodSlots", &[]);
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
                line.contains(&format!("\"{CONCATENATION}\""))
                    && line.contains(&format!("\"{name}\""))
            };
            if builder_call("concat") {
                assert!(!open, "concat runs inside a builder");
                builders += 1;
            } else if builder_call("newBuilder") {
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
/// keeps every member that the name could be. With every argument constant, the build holds no
/// search of the arguments either.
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
        let searches = ir.contains("jm_brolga_internal_Lookups__key__");
        assert_eq!(searches, keeps_others, "{fixture}: {ir}");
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

/// A `newUpdater` on a class of the JDK that no constant names ends with an `Error` that names
/// the field, and a private field of one that a constant names is reported as not found.
#[test]
fn a_field_updater_on_a_computed_jdk_class_ends_with_an_error_naming_it() {
    let printed = run_fixture_natively("FieldUpdaterJdkClass", &[], &[]);
    assert_eq!(
        printed,
        "java.lang.NoSuchFieldException: value\n\
         this standard library cannot look up java.util.concurrent.atomic.AtomicInteger.value on \
         a class of the JDK that is only known at run time\n"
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
            !ir.contains("java.invoke_static builtin.string \"brolga/"),
            "{method}\n{ir}"
        );
    }
}

/// `VarHandle`s of array elements: every element type and access mode.
#[test]
fn array_element_handles_match_openjdk() {
    assert_fixture_parity_all_modes("ArrayHandleModes", &[]);
}

/// The same accesses through handles of array classes that only the run knows.
#[test]
fn computed_array_element_handles_match_openjdk() {
    assert_fixture_parity_all_modes("ArrayHandleVirtual", &[]);
}

/// What the factory and the handles of array elements refuse, in what order, and convert.
#[test]
fn array_element_handles_refuse_and_convert_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ArrayHandleRefusals", &[]);
}

/// Views of a `ByteBuffer`: every type, byte order and access mode on every kind of heap buffer.
#[test]
fn a_byte_buffer_view_reads_writes_and_refuses_as_on_the_jvm() {
    assert_fixture_parity_all_modes("BufferViewModes", &[]);
}

#[test]
fn a_byte_buffer_view_answers_and_converts_as_on_the_jvm() {
    assert_fixture_parity_all_modes("BufferViewRefusals", &[]);
}

/// A handle of array elements or of a buffer view in a `static final` field becomes the load or
/// store itself, and an element read on both sides of a write is read twice.
#[test]
fn an_indexed_handle_in_a_static_field_is_read_and_written_in_place() {
    let (_, opt) = assert_fixture_parity_keeping_ir("IndexedHandleFacts");
    if !optimizer_runs() {
        return;
    }
    let cases = [
        ("intWrite", "java.array_set", 2, "java.array_get"),
        ("wordWrite", "java.array_set", 2, "java.array_get"),
        ("viewWrite", "java.view_store", 2, "java.array_get"),
        ("viewRead", "java.view_load", 1, "java.view_load"),
    ];
    for (method, access, reads, read) in cases {
        let ir = extract_func_ir(opt.java_ir(), &format!("IndexedHandleFacts__{method}_"));
        assert_eq!(ir.matches(access).count(), 1, "{method}\n{ir}");
        assert_eq!(ir.matches(read).count(), reads, "{method}\n{ir}");
        assert!(
            !ir.contains("java.invoke_static builtin.string \"brolga/")
                && !ir.contains("java/nio/ByteBufferViews\""),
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

/// Reachability removes exact dispatch before either optimizer configuration runs.
#[test]
fn plain_var_handles_have_no_exact_dispatch() {
    let (unopt, opt) = assert_fixture_parity_keeping_ir("VarHandlePlainFlow");
    for artifacts in [&unopt, &opt] {
        let ir = artifacts.java_ir_before_opt();
        for mode in ["get", "set", "compareAndSet"] {
            let body = extract_func_ir(ir, &format!("VarHandle_240__access_24{mode}_"));
            assert!(!body.contains("hasInvokeExactBehavior"), "{body}");
        }
        assert!(!ir.contains("exact$get"), "{ir}");
    }
}

#[test]
fn exact_var_handles_survive_escapes_and_late_creation() {
    assert_exact_var_handle_dispatch("VarHandleExactFlow");
}

#[test]
fn exact_var_handles_from_a_method_reference_keep_dispatch() {
    assert_exact_var_handle_dispatch("VarHandleExactReference");
}

#[test]
fn exact_var_handles_from_a_method_handle_keep_dispatch() {
    assert_exact_var_handle_dispatch("VarHandleExactMethodHandle");
}

#[test]
fn exact_var_handles_from_a_computed_lookup_keep_dispatch() {
    assert_exact_var_handle_dispatch("VarHandleExactComputed");
}

fn assert_exact_var_handle_dispatch(fixture: &str) {
    let (unopt, opt) = assert_fixture_parity_keeping_ir(fixture);
    for artifacts in [&unopt, &opt] {
        let ir = artifacts.java_ir_before_opt();
        assert!(ir.contains("exact$get"), "{ir}");
    }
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

/// Which fields each `newUpdater` accepts, and what it throws for the others.
#[test]
fn field_updater_checks_match_openjdk() {
    assert_fixture_parity_all_modes("FieldUpdaterChecks", &[]);
}

#[test]
fn field_updater_operations_match_openjdk() {
    assert_fixture_parity_all_modes("FieldUpdaterOperations", &[]);
}

/// `newUpdater` called through a class that inherits it, and through one that hides it.
#[test]
fn an_inherited_new_updater_matches_openjdk() {
    assert_fixture_parity_all_modes("FieldUpdaterInherited", &[]);
}

/// Virtual and platform threads that race on fields through updaters.
#[test]
fn field_updaters_of_racing_threads_match_openjdk() {
    assert_fixture_parity_all_modes("FieldUpdaterThreads", &[]);
}

/// A field that only an updater writes: no pass that reads the writes of a field may miss it.
#[test]
fn a_write_through_a_field_updater_is_a_write_to_every_analysis() {
    assert_fixture_parity_all_modes("FieldUpdaterFacts", &[]);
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

/// Which fields of another package a class may have an updater for, and which objects it takes.
#[test]
fn field_updater_access_across_packages_matches_openjdk() {
    let root = fixtures_dir().join("packages").join("FieldUpdaterAccess");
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
fn a_constant_lookup_answers_as_a_computed_one_does() {
    assert_fixture_parity_all_modes("LookupConstantAndComputed", &[]);
}

#[test]
fn a_lookup_by_a_name_that_changes_on_the_way_finds_the_last_one() {
    assert_fixture_parity_all_modes("LookupConstantFlow", &[]);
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

#[test]
fn types_and_class_objects_share_the_reflect_interfaces() {
    assert_fixture_parity_all_modes("ReflectTypes", &[]);
}

#[test]
fn modifier_reads_every_bit_as_the_jvm_does() {
    assert_fixture_parity_all_modes("ReflectModifier", &[]);
}

#[test]
fn class_objects_report_what_their_classes_declare() {
    assert_fixture_parity_all_modes("ClassKinds", &[]);
}

#[test]
fn library_classes_list_the_interfaces_the_jdk_declares() {
    assert_fixture_parity_all_modes("ClassLibraryInterfaces", &[]);
}

#[test]
fn reflect_array_reads_writes_and_refuses_as_the_jvm_does() {
    assert_fixture_parity_all_modes("ReflectArray", &[]);
}

#[test]
fn reflect_array_refuses_wrong_arguments_in_the_jvm_order() {
    assert_fixture_parity_all_modes("ReflectArrayOrder", &[]);
}

/// Compiles `staged/MissingOuter`, lets `change` alter the class files, and compares each
/// entry class with the JVM.
fn assert_outer_class_parity(change: impl FnOnce(&Path)) {
    let root = fixtures_dir().join("staged/MissingOuter");
    let stage = |name: &str, files: &[&str]| -> Vec<PathBuf> {
        files
            .iter()
            .map(|file| root.join(name).join("p").join(file))
            .collect()
    };
    let dir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[
            stage(
                "stage1",
                &["MissingOuter.java", "MissingOuterNames.java", "Stubs.java"],
            ),
            stage("stage2", &["Out.java"]),
        ],
        dir.path(),
    );
    change(dir.path());
    for entry in ["p/MissingOuter", "p/MissingOuterNames"] {
        assert_class_dir_parity_all_modes(dir.path(), entry, &[], None);
    }
}

#[test]
fn nesting_questions_about_a_class_whose_outer_class_is_missing_throw_as_on_a_jvm() {
    assert_outer_class_parity(|dir| {
        fs::remove_file(dir.join("p/Out.class")).expect("remove the outer class");
    });
}

#[test]
fn nesting_questions_about_a_class_whose_outer_class_lacks_its_superclass_throw() {
    assert_outer_class_parity(|dir| {
        fs::remove_file(dir.join("p/Base.class")).expect("remove the superclass");
    });
}

#[test]
fn nesting_questions_about_a_class_whose_outer_class_extends_an_interface_throw() {
    assert_outer_class_parity(|dir| {
        let base = fixtures_dir().join("staged/MissingOuter/changed/p/Base.java");
        compile_java_stages(&[vec![base]], dir);
    });
}

#[test]
fn writes_through_reflect_array_are_seen_by_later_reads() {
    assert_fixture_parity_all_modes("ReflectArrayWrites", &[]);
}

#[test]
fn arrays_made_from_a_class_object_are_checked_like_any_other() {
    assert_fixture_parity_all_modes("ReflectArrayClasses", &[]);
    assert_fixture_parity_all_modes("ReflectArrayClasses", &[("JRT_GC_STRESS", "1")]);
}

#[test]
fn a_fixture_that_asks_for_no_class_metadata_runs_as_on_the_jvm() {
    assert_fixture_parity_all_modes("ClassMetadataUnused", &[]);
}

#[test]
fn class_value_computes_once_and_again_after_a_remove() {
    assert_fixture_parity_all_modes("ClassValues", &[]);
}

#[test]
fn generic_types_of_classes_match_the_jvm() {
    assert_fixture_parity_all_modes("GenericTypes", &[]);
}

#[test]
fn a_type_reference_reads_its_type_argument() {
    assert_fixture_parity_all_modes("TypeReference", &[]);
}

/// Signatures that `javac` does not write, each given to a class of its own in place of
/// `LBox<LMark;>;`. `Lost` and `Gone` are deleted after compiling.
const FAULTY_SIGNATURES: &[&str] = &[
    // Missing classes and variables.
    "LBox<LNope;>;LJ;",
    "LNope;LJ;",
    "LNope<LBase;>;LJ;",
    "LBox<+LNope;>;LJ;",
    "LBox<[LNope;>;LJ;",
    "LBox<LBase;>;LNope;",
    "LBox<LBase;>;LI<LNope;>;",
    "<A:LNope;>Ljava/lang/Object;LJ;",
    "<A:Ljava/lang/Object;B::LI<LNope;>;>Ljava/lang/Object;LJ;",
    "LBox<LGone;>;LJ;",
    "LBox<LOrphan;>;LJ;",
    "LBox<[LOrphan;>;LJ;",
    "<A:LOrphan;>Ljava/lang/Object;",
    "<A:Ljava/lang/Object;>LBox<TQ;>;",
    "<A:TQ;>Ljava/lang/Object;",
    "LBox<[TA;>;",
    "L;",
    "LBox<L/Base;>;",
    // Wrong counts, and which fault comes first.
    "LBox<LTwo<LBase;>;>;",
    "LBox<LTwo<LBase;LBase;LBase;>;>;",
    "LNotGeneric<LBase;>;",
    "Ljava/lang/Object;LI<LBase;LBase;>;",
    "LBox<LTwo<LNope;>;>;",
    "LBox<LTwo<LBase;>;LNope;>;",
    "LBox<LBase;LNope;>;LNope2;",
    "Ljava/lang/Object;LNope;LI<LBox<LBase;LBase;>;>;",
    "Ljava/lang/Object;LI<LBox<LBase;LBase;>;>;LNope;",
    "LOuter<LBase;LBase;>.Nope;",
    "LOuter<LBase;>.Inner<LNope;LBase;>;",
    "LOuter<LNope;>.Nope2;",
    "LOuter<LBase;>.Nope<LNope2;>;",
    // Member types.
    "LBox<LOuter<LBase;>.Inner<LBase;>;>;",
    "LBox<LOuter<LBase;>.Inner;>;",
    "LBox<LOuter<LBase;>.Plain;>;",
    "LBox<LOuter<*>.Inner<*>;>;",
    "LBox<LOuter$Inner<LBase;>;>;",
    "LBox<LOuter$Plain;>;",
    "LBox<[LOuter<LBase;>.Plain;>;",
    "LBox<[LOuter$Inner;>;",
    "LOuter<LBase;>.Plain.Nope;",
    // What the JVM accepts beyond the grammar.
    "Ljava/lang/Object;xyz",
    "Ljava/lang/Object;LJ;<",
    "<>Ljava/lang/Object;",
    "<A>Ljava/lang/Object;",
    "<A::LJ;B>Ljava/lang/Object;",
    "<A:TB;B:LBase;>Ljava/lang/Object;",
    "<A:Ljava/lang/Object;A:LBase;>LBox<TA;>;",
    "LBox<[I>;",
    "LBox<[[LBox<*>;>;",
    // Only asking a wildcard for a bound reads it.
    "LBox<+LNope;>;",
    "LBox<-LNope;>;",
    "LBox<+[LNope;>;",
    "LBox<+LTwo<LBase;>;>;",
    "LBox<+TQ;>;",
    "LOuter<-LNope;>.Nope2;",
    "LBox<LBase;+LNope;>;",
    "LBox<LOuter<+LNope;>.Plain;>;",
    // What it refuses.
    "",
    "[I",
    "TA;",
    "LBox<>;",
    "LBox<I>;",
    "LBox<[V>;",
    "LBox<+*>;",
    "<A:>Ljava/lang/Object;",
    "<A:B>Ljava/lang/Object;",
    "<A;>Ljava/lang/Object;",
    "LOuter.Plain;",
    "LBox<LBa se;>;",
    "Ljava/lang/Object;LJ",
    "Ljava/lang/Object;LI<>;",
    "LBox<LBase;>",
];

/// Writes `new` where the class file at `path` has the constant `old`.
fn replace_utf8(path: &Path, old: &str, new: &str) {
    use ristretto_classfile::{ClassFile, Constant};

    let mut class =
        ClassFile::from_bytes(&fs::read(path).expect("read the class")).expect("parse the class");
    let written = (1..class.constant_pool.len())
        .filter_map(|at| u16::try_from(at).ok())
        .find(|&at| {
            class
                .constant_pool
                .try_get_utf8(at)
                .is_ok_and(|text| text.to_rust_string() == old)
        })
        .expect("javac wrote the constant");
    class
        .constant_pool
        .set(written, Constant::utf8(new))
        .expect("replace the constant");
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    fs::write(path, bytes).expect("write the class");
}

/// The JDK's exception for each comes from the call that returns the faulty part, the program
/// builds, and the check reports nothing.
#[test]
fn faulty_generic_signatures_throw_as_on_the_jvm() {
    // Array dimensions on both sides of 255, and nesting at the compiler's bound.
    let mut signatures: Vec<String> = FAULTY_SIGNATURES.iter().map(|s| (*s).to_owned()).collect();
    for dimensions in [254, 255, 256, 300] {
        let array = "[".repeat(dimensions);
        for element in ["LBase;", "I", "LBox<*>;", "LNope;"] {
            signatures.push(format!("LBox<{array}{element}>;"));
        }
        signatures.push(format!("<A:Ljava/lang/Object;>LBox<{array}TA;>;"));
        signatures.push(format!("<A:{array}I>Ljava/lang/Object;"));
        signatures.push(format!("LBox<+{array}LBase;>;"));
    }
    signatures.push(format!("{}LBase;{}", "LBox<".repeat(100), ">;".repeat(100)));
    signatures.push(format!("{}LBase;{}", "LBox<+".repeat(50), ">;".repeat(50)));
    let count = signatures.len();
    let templates: String = (0..count)
        .map(|i| format!("class C{i} extends Box<Mark> {{}}\n"))
        .collect();
    let literals: Vec<String> = (0..count).map(|i| format!("C{i}.class")).collect();
    let source = format!(
        r#"import java.lang.reflect.*;
class Base {{}}
class Mark {{}}
class Box<T> {{}}
class Two<K, V> {{}}
class NotGeneric {{}}
interface I<T> {{}}
interface J {{}}
class Outer<O> {{ class Inner<N> {{}} class Plain {{}} }}
class Lost {{}}
class Orphan extends Lost {{}}
class Gone {{}}
{templates}
public class GenericFaults {{
    static String describe(Type type) {{
        if (type instanceof Class<?> c) return c.getName();
        if (type instanceof ParameterizedType p) {{
            String out = "P(" + describe(p.getOwnerType()) + "," + describe(p.getRawType());
            for (Type argument : p.getActualTypeArguments()) out += "," + describe(argument);
            return out + ")";
        }}
        if (type instanceof GenericArrayType a) return "A(" + describe(a.getGenericComponentType()) + ")";
        if (type instanceof WildcardType w) {{
            return "W(" + bound(w, true) + "/" + bound(w, false) + ")";
        }}
        return type == null ? "null" : "V(" + ((TypeVariable<?>) type).getName() + ")";
    }}
    static String bound(WildcardType w, boolean upper) {{
        try {{ return all(upper ? w.getUpperBounds() : w.getLowerBounds()); }}
        catch (Throwable e) {{ return e.getClass().getName() + " " + e.getMessage(); }}
    }}
    static String all(Type[] types) {{
        String out = "";
        for (Type type : types) out += describe(type) + " ";
        return out;
    }}
    static void fault(Throwable e) {{
        String out = e.getClass().getName();
        // The JVM's message for a refused signature quotes its parser.
        if (!(e instanceof GenericSignatureFormatError)) out += ": " + e.getMessage();
        if (e instanceof TypeNotPresentException t) {{
            Throwable cause = t.getCause();
            out += " " + t.typeName() + " " + (cause == null ? null : cause.getClass().getName());
        }}
        System.out.println(out);
    }}
    public static void main(String[] args) {{
        Class<?>[] classes = {{ {literals} }};
        for (int i = 0; i < classes.length; i++) {{
            Class<?> c = classes[i];
            System.out.println("case " + i);
            try {{ System.out.println("S " + describe(c.getGenericSuperclass())); }}
            catch (Throwable e) {{ fault(e); }}
            try {{ System.out.println("I " + all(c.getGenericInterfaces())); }}
            catch (Throwable e) {{ fault(e); }}
            try {{
                for (TypeVariable<?> v : c.getTypeParameters()) {{
                    System.out.println("T " + v);
                    try {{ System.out.println("B " + all(v.getBounds())); }}
                    catch (Throwable e) {{ fault(e); }}
                }}
            }} catch (Throwable e) {{ fault(e); }}
        }}
    }}
}}
"#,
        literals = literals.join(", "),
    );
    let dir = javac_sources_dir(&[("GenericFaults.java", &source)]);
    for name in ["Lost", "Gone"] {
        fs::remove_file(dir.path().join(format!("{name}.class"))).expect("delete the class");
    }
    for (i, signature) in signatures.iter().enumerate() {
        replace_utf8(
            &dir.path().join(format!("C{i}.class")),
            "LBox<LMark;>;",
            signature,
        );
    }
    assert_class_dir_parity_all_modes(dir.path(), "GenericFaults", &[], None);

    let mut paths = Vec::new();
    collect_files_with_ext(dir.path(), "class", &mut paths);
    paths.sort();
    let program: Vec<Vec<u8>> = paths
        .iter()
        .map(|path| fs::read(path).expect("read a class"))
        .collect();
    let report = brolgac::check_reachable_program_bytes_with_stdlib(
        &program,
        stdlib_classes(),
        "GenericFaults",
    )
    .expect("the check runs");
    assert!(!report.refuses_build(), "{report:?}");
}

/// What `javac` writes for the enclosing method of each class `S0`, `S1` and so on, and what
/// replaces it: faults in every place of a method signature, and what the JVM reads past.
const METHOD_SIGNATURES: &[&str] = &[
    "",
    "BROKEN",
    "Ljava/lang/Object;",
    "<",
    "(",
    "()",
    "<T:Ljava/lang/Object;>BROKEN",
    "<T:Ljava/lang/Object;>",
    "<T:>()V",
    "<T:Ljava/lang/Object;>(",
    "<T:Ljava/lang/Object;>()",
    "<T:Ljava/lang/Object;>(Q)V",
    "<T:Ljava/lang/Object;>(V)V",
    "<T:Ljava/lang/Object;>()[V",
    "<T:Ljava/lang/Object;>()LBox<>;",
    "<T:Ljava/lang/Object;>()LBox<I>;",
    "<T:Ljava/lang/Object;>()V^",
    "<T:Ljava/lang/Object;>()V^I",
    "<T:Ljava/lang/Object;>()V^[LNope;",
    "<T:LNope;>()V",
    "()V",
    "()BROKEN",
    "<>()V",
    "<T:Ljava/lang/Object;>()V",
    "<T:Ljava/lang/Object;>()Vxyz",
    "<T:Ljava/lang/Object;>([I)[[J",
    "<T:Ljava/lang/Object;>(LNope;TQ;)LNope;^LNope;^TQ;",
    "<T:Ljava/lang/Object;>()VV",
    "<T:Ljava/lang/Object;>()V^TT;junk",
];

/// Enclosing scopes whose classes are missing or cannot be loaded. `Lost`, `LostI`, `Lost2`,
/// `Gone` and `Decl` are deleted after compiling, and `Renamed` and `Recast` lose the method
/// and the constructor that their local classes name.
const SCOPE_CLASSES: &str = r#"
class Box<T> {}
interface I<T> {}
class Lost {}
interface LostI {}
class Lost2 {}
class Unloadable extends Lost {}
class Outer<U> extends Lost {
    class In extends Box<U> {}
    class Own<V> extends Box<V> {}
    <M> void get() {
        class L extends Box<U> {}
        class N extends Box<M> {}
        class O<Z> extends Box<Z> {}
    }
}
class OuterI<U> implements LostI {
    class In extends Box<U> {}
    <M> void get() { class L extends Box<U> {} class N extends Box<M> {} }
}
class Gone<U> {
    class In extends Box<U> {}
    class Own<V> extends Box<V> {}
    class Str extends Box<String> implements I<U> {}
    <M> void get() {
        class L extends Box<U> {}
        class N<X extends M> extends Box<String> {}
        class W extends Box<I<? extends M>> {}
        class S extends Box<String> {}
    }
}
class Top { static class Mid extends Lost { <M> void get() { class L extends Box<M> {} } } }
class Returned { <M> Lost2 get(Lost a) { class L extends Box<M> {} return null; } }
class Taken { <M> void get(Lost a) { class L extends Box<M> {} } }
class Arrayed<U> { <M> void get(Lost[][] a) { class L extends Box<U> {} } }
class Unlinked { <M> void get(Unloadable a) { class L extends Box<M> {} } }
class Thrown { <M> void get() throws Exception { class L extends Box<M> {} } }
class Built<U> { Built(Lost a) { class L extends Box<U> {} } }
class Sibling<U> { <M> void get() { class L extends Box<M> {} } void other(Lost a) {} }
class Initialized<U> { Object o = new Box<U>() {}; void other(Lost a) {} }
class Renamed<U> { <M> void getx() { class L extends Box<M> {} } }
class Recast<U> { Recast(int a) { class L extends Box<U> {} } }
class Decl<O> { class Inner<N> {} class Plain {} static class Nest<N> {} }
class D1 extends Box<Decl<String>.Inner<Integer>> {}
class D2 extends Box<Decl<String>.Plain> {}
class D3 extends Box<Decl.Nest<String>> {}
class D4 extends Box<Decl<String>.Inner<Integer>[]> {}
class D5 extends Box<Decl<?>.Inner<?>> {}
class D6 extends Box<Decl.Plain[]> {}
class D7<T extends Decl.Nest<String>> implements I<Decl.Nest<String>> {}
"#;

/// The classes that each question is asked of.
const SCOPE_NAMES: &[&str] = &[
    "Outer$In",
    "Outer$Own",
    "Outer$1L",
    "Outer$1N",
    "Outer$1O",
    "OuterI$In",
    "OuterI$1L",
    "OuterI$1N",
    "Gone$In",
    "Gone$Own",
    "Gone$Str",
    "Gone$1L",
    "Gone$1N",
    "Gone$1W",
    "Gone$1S",
    "Top$Mid$1L",
    "Returned$1L",
    "Taken$1L",
    "Arrayed$1L",
    "Unlinked$1L",
    "Thrown$1L",
    "Built$1L",
    "Sibling$1L",
    "Initialized$1",
    "Renamed$1L",
    "Recast$1L",
    "D1",
    "D2",
    "D3",
    "D4",
    "D5",
    "D6",
    "D7",
];

/// Each question of a class whose variables or types are found through its enclosing scopes.
#[test]
fn generic_types_through_faulty_scopes_throw_as_on_the_jvm() {
    let count = METHOD_SIGNATURES.len();
    let scopes: String = (0..count)
        .map(|i| {
            format!(
                "class S{i}<U> {{ <T> void get() {{ class L extends Box<T> {{}} \
                 class M extends Box<U> {{}} class B<X extends T> {{}} \
                 class H implements I<U> {{}} class P extends Box<String> {{}} }} }}\n"
            )
        })
        .collect();
    let names: Vec<String> = (0..count)
        .flat_map(|i| ["L", "M", "B", "H", "P"].map(|class| format!("S{i}$1{class}")))
        .chain(SCOPE_NAMES.iter().map(|name| (*name).to_owned()))
        .collect();
    // Java cannot name a local class outside its method, so `main` takes the literal of a
    // placeholder, whose name is then replaced.
    let placeholders: String = (0..names.len())
        .map(|i| format!("class Z{i} {{}}\n"))
        .collect();
    let literals: Vec<String> = (0..names.len()).map(|i| format!("Z{i}.class")).collect();
    let literals = literals.join(", ");
    let source = format!(
        r#"import java.lang.reflect.*;
{SCOPE_CLASSES}
{scopes}
{placeholders}
public class GenericScopeFaults {{
    static String describe(Type type) {{
        if (type instanceof ParameterizedType p) {{
            String out = "P(" + describe(p.getOwnerType()) + "," + describe(p.getRawType());
            for (Type argument : p.getActualTypeArguments()) out += "," + describe(argument);
            return out + ")";
        }}
        if (type instanceof GenericArrayType a) return "A(" + describe(a.getGenericComponentType()) + ")";
        if (type instanceof WildcardType w) return "W(" + bound(w) + ")";
        return type == null ? "null" : type.getTypeName();
    }}
    static String bound(WildcardType w) {{
        try {{ return all(w.getUpperBounds()); }}
        catch (Throwable e) {{ return e.getClass().getName() + " " + e.getMessage(); }}
    }}
    static String all(Type[] types) {{
        String out = "";
        for (Type type : types) out += describe(type) + " ";
        return out;
    }}
    static void fault(Throwable e) {{
        String out = e.getClass().getName();
        // The JVM's message for a refused signature quotes its parser.
        if (!(e instanceof GenericSignatureFormatError)) out += ": " + e.getMessage();
        Throwable cause = e.getCause();
        if (cause != null) out += " / " + cause.getClass().getName() + " " + cause.getMessage();
        System.out.println(out);
    }}
    static void ask(Class<?> c) {{
        System.out.println(c.getName());
        try {{ System.out.println("S " + describe(c.getGenericSuperclass())); }}
        catch (Throwable e) {{ fault(e); }}
        try {{ System.out.println("I " + all(c.getGenericInterfaces())); }}
        catch (Throwable e) {{ fault(e); }}
        try {{
            for (TypeVariable<?> v : c.getTypeParameters()) {{
                System.out.println("T " + v);
                try {{ System.out.println("B " + all(v.getBounds())); }}
                catch (Throwable e) {{ fault(e); }}
            }}
        }} catch (Throwable e) {{ fault(e); }}
    }}
    public static void main(String[] args) {{
        for (Class<?> c : new Class<?>[] {{ {literals} }}) ask(c);
    }}
}}
"#
    );
    let dir = javac_sources_dir(&[("GenericScopeFaults.java", &source)]);
    let class = |name: &str| dir.path().join(format!("{name}.class"));
    for (i, name) in names.iter().enumerate() {
        replace_utf8(&class("GenericScopeFaults"), &format!("Z{i}"), name);
        fs::remove_file(class(&format!("Z{i}"))).expect("delete the placeholder");
    }
    for (i, signature) in METHOD_SIGNATURES.iter().enumerate() {
        replace_utf8(
            &class(&format!("S{i}")),
            "<T:Ljava/lang/Object;>()V",
            signature,
        );
    }
    replace_utf8(&class("Renamed$1L"), "getx", "gety");
    replace_utf8(&class("Recast$1L"), "(I)V", "(J)V");
    for name in ["Lost", "LostI", "Lost2", "Gone", "Decl"] {
        fs::remove_file(class(name)).expect("delete the class");
    }
    assert_class_dir_parity_all_modes(dir.path(), "GenericScopeFaults", &[], None);
}

/// The constant pool index that a damaged class file holds in one slot of an attribute.
#[derive(Clone, Debug)]
enum Damaged {
    Index(u16),
    Utf8(String),
    Class(String),
    /// A method's name and descriptor.
    Method(String, String),
}

#[derive(Clone, Copy, Debug)]
enum AttributeSlot {
    EnclosingClass,
    EnclosingMethod,
    /// The class's own entry of `InnerClasses`.
    InnerClass,
    InnerOuter,
    InnerName,
    NestHost,
    FirstNestMember,
    ClassSignature,
    /// The `Signature` of the first method that has one.
    MethodSignature,
}

fn damage(path: &Path, slot: AttributeSlot, value: &Damaged) {
    use ristretto_classfile::{ClassFile, Constant, attributes::Attribute};

    let mut class =
        ClassFile::from_bytes(&fs::read(path).expect("read the class")).expect("parse the class");
    let pool = &mut class.constant_pool;
    let mut utf8 = |text: &str| pool.add(Constant::utf8(text)).expect("add a constant");
    let index = match value {
        Damaged::Index(index) => *index,
        Damaged::Utf8(text) => utf8(text),
        Damaged::Class(name) => {
            let name = utf8(name);
            pool.add(Constant::Class(name)).expect("add a constant")
        }
        Damaged::Method(name, descriptor) => {
            let (name, descriptor) = (utf8(name), utf8(descriptor));
            pool.add(Constant::NameAndType {
                name_index: name,
                descriptor_index: descriptor,
            })
            .expect("add a constant")
        }
    };
    let own = class
        .class_name()
        .expect("the class's name")
        .to_rust_string();
    let pool = &class.constant_pool;
    let mut done = false;
    for attribute in &mut class.attributes {
        match (slot, attribute) {
            (AttributeSlot::EnclosingClass, Attribute::EnclosingMethod { class_index, .. }) => {
                *class_index = index;
            }
            (AttributeSlot::EnclosingMethod, Attribute::EnclosingMethod { method_index, .. }) => {
                *method_index = index;
            }
            (
                AttributeSlot::NestHost,
                Attribute::NestHost {
                    host_class_index, ..
                },
            ) => {
                *host_class_index = index;
            }
            (AttributeSlot::FirstNestMember, Attribute::NestMembers { class_indexes, .. }) => {
                class_indexes[0] = index;
            }
            (
                AttributeSlot::ClassSignature,
                Attribute::Signature {
                    signature_index, ..
                },
            ) => {
                *signature_index = index;
            }
            (
                AttributeSlot::InnerClass | AttributeSlot::InnerOuter | AttributeSlot::InnerName,
                Attribute::InnerClasses { classes, .. },
            ) => {
                let entry = classes
                    .iter_mut()
                    .find(|entry| {
                        pool.try_get_class(entry.class_info_index)
                            .is_ok_and(|name| name.to_rust_string() == own)
                    })
                    .expect("the class has an entry for itself");
                match slot {
                    AttributeSlot::InnerClass => entry.class_info_index = index,
                    AttributeSlot::InnerOuter => entry.outer_class_info_index = index,
                    _ => entry.name_index = index,
                }
            }
            _ => continue,
        }
        done = true;
    }
    if matches!(slot, AttributeSlot::MethodSignature) {
        let signature = class
            .methods
            .iter_mut()
            .flat_map(|method| &mut method.attributes)
            .find_map(|attribute| match attribute {
                Attribute::Signature {
                    signature_index, ..
                } => Some(signature_index),
                _ => None,
            });
        *signature.expect("a method has a signature") = index;
        done = true;
    }
    assert!(done, "{own} has no such attribute");
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    fs::write(path, bytes).expect("write the class");
}

struct Case {
    /// Source of its classes.
    source: String,
    /// The classes asked about.
    subjects: Vec<String>,
    /// The class file, the slot and what it holds.
    damage: Vec<(String, AttributeSlot, Damaged)>,
    /// The method name that replaces `getq` in every class file of the case.
    renamed: Option<&'static str>,
}

/// One case for each way of damaging each attribute that generic types, or the classes' metadata,
/// are read from.
fn attribute_cases() -> Vec<Case> {
    use AttributeSlot::*;
    use Damaged::{Class, Index, Method, Utf8};

    let mut cases: Vec<Case> = Vec::new();
    let mut add = |source: &dyn Fn(usize) -> String,
                   subjects: &[&str],
                   damage: &[(&str, AttributeSlot, Damaged)],
                   renamed: Option<&'static str>| {
        let n = cases.len();
        let number = |text: &str| text.replace('#', &n.to_string());
        let value = |value: &Damaged| match value {
            Class(name) => Class(number(name)),
            Utf8(text) => Utf8(number(text)),
            Method(name, descriptor) => Method(number(name), number(descriptor)),
            other => other.clone(),
        };
        cases.push(Case {
            source: source(n),
            subjects: subjects.iter().map(|s| number(s)).collect(),
            damage: damage
                .iter()
                .map(|(file, slot, v)| (number(file), *slot, value(v)))
                .collect(),
            renamed,
        });
    };
    let local =
        |n: usize| format!("class E{n}<U> {{ <M> void get() {{ class L extends Box<M> {{}} }} }}");
    let member = |n: usize| {
        format!(
            "class I{n}<U> {{ class In<V> extends Box<U> {{}} \
             static class Ref extends Box<I{n}<String>.In<Integer>> {{}} }}"
        )
    };
    let nested = |n: usize| format!("class N{n}<U> {{ class In extends Box<U> {{}} }}");
    let generic = |n: usize| {
        format!(
            "class G{n} extends Box<String> {{ <M> void get() {{ class L extends Box<M> {{}} }} }}"
        )
    };
    let class_names = [
        "",
        "a(",
        "<",
        ";",
        "/",
        "a/",
        "a//b",
        "a.b",
        "[",
        "[I",
        "[[I",
        "[LNope;",
        "[LBox;",
        "java/lang/Object",
        "Nope",
    ];
    let method_names = [
        "", "a(", "a(b", "get(", "<", ";", "/", ".", "[", "<x>", "<init>", "<clinit>", "zz",
    ];
    let dimensions = |count: usize| "[".repeat(count);
    let descriptors: Vec<String> = [
        "",
        "BROKEN",
        "(",
        "()",
        "(I",
        "(Q)V",
        "(L)V",
        "(L;)V",
        "([)V",
        "()VV",
        "()V()",
        "Q",
        "V",
        ")V",
        "I",
        "LNope;",
        "[[I",
        "()I",
        "(I)V",
        "(LNope;)V",
        "()LNope;",
        "()[LNope;",
    ]
    .iter()
    .map(|d| (*d).to_owned())
    .chain([
        format!("({}I)V", dimensions(300)),
        format!("({}I)V", dimensions(65_000)),
        format!("{}I", dimensions(65_000)),
    ])
    .collect();

    // EnclosingMethod: the class, with and without a method.
    let own = "E#$1L";
    let enclosing = [
        Index(0),
        Index(u16::MAX),
        Utf8("x".into()),
        Class(own.into()),
    ]
    .into_iter()
    .chain(class_names.iter().map(|name| Class((*name).into())));
    for class in enclosing {
        for method in [None, Some(Index(0))] {
            let mut damage = vec![(own, EnclosingClass, class.clone())];
            damage.extend(method.map(|method| (own, EnclosingMethod, method)));
            add(&local, &[own], &damage, None);
        }
    }
    // EnclosingMethod: the method's index, name and descriptor.
    for index in [Index(u16::MAX), Utf8("x".into())] {
        add(&local, &[own], &[(own, EnclosingMethod, index)], None);
    }
    for name in method_names {
        for descriptor in ["()V", "(I)V", "I"] {
            let method = Method(name.into(), descriptor.into());
            add(&local, &[own], &[(own, EnclosingMethod, method)], None);
        }
    }
    for descriptor in &descriptors {
        for name in ["get", "<init>", "<clinit>"] {
            let method = Method(name.into(), descriptor.clone());
            add(&local, &[own], &[(own, EnclosingMethod, method)], None);
        }
    }
    // A constructor is found by its parameters, and its variables with it.
    for descriptor in ["()I", "()LNope;"] {
        let source =
            |n: usize| format!("class K{n} {{ <C> K{n}() {{ class L extends Box<C> {{}} }} }}");
        let method = Method("<init>".into(), descriptor.into());
        add(
            &source,
            &["K#$1L"],
            &[("K#$1L", EnclosingMethod, method)],
            None,
        );
    }
    // A method whose own name holds `(`.
    let parenthesis =
        |n: usize| format!("class Q{n} {{ <M> void getq() {{ class L extends Box<M> {{}} }} }}");
    for name in ["g(t", "g(", "(", "g()V"] {
        add(&parenthesis, &["Q#$1L"], &[], Some(name));
    }

    // Classes that enclose themselves or each other.
    let three = |n: usize| {
        format!(
            "class C{n}<U> {{ <M> void get() {{ class L extends Box<M> {{}} \
             class K extends Box<U> {{}} class J extends Box<U> {{}} }} }}"
        )
    };
    let [l, k, j] = ["C#$1L", "C#$1K", "C#$1J"];
    let to = |from: &'static str, class: &str, method: Option<(&str, &str)>| {
        let method = method.map_or(Index(0), |(name, d)| Method(name.into(), d.into()));
        [
            (from, EnclosingClass, Class(class.into())),
            (from, EnclosingMethod, method),
        ]
    };
    let clinit = Some(("<clinit>", "()V"));
    let constructor = Some(("<init>", "(LC#;)V"));
    for method in [None, clinit] {
        add(&three, &[l], &to(l, l, method), None);
        add(
            &three,
            &[l, k],
            &[to(l, k, method), to(k, l, method)].concat(),
            None,
        );
        let ring = [to(l, k, method), to(k, j, method), to(j, l, method)].concat();
        add(&three, &[l, k, j], &ring, None);
        // Into a class that encloses itself.
        add(
            &three,
            &[l],
            &[to(l, k, method), to(k, k, method)].concat(),
            None,
        );
    }
    add(&three, &[l], &to(l, l, constructor), None);
    let ring = [to(l, k, constructor), to(k, l, constructor)].concat();
    add(&three, &[l, k], &ring, None);
    // A loop through both attributes.
    let mixed = |n: usize| {
        format!(
            "class M{n}<U> {{ class In extends Box<U> {{}} void get() {{ class L extends Box<U> {{}} }} }}"
        )
    };
    let mut damage = to("M#$1L", "M#$In", None).to_vec();
    damage.push(("M#$In", InnerOuter, Class("M#$1L".into())));
    add(&mixed, &["M#$1L", "M#$In"], &damage, None);
    // Member classes that are members of each other.
    let members = |n: usize| {
        format!("class P{n}<U> {{ class A extends Box<U> {{ class B extends Box<U> {{}} }} }}")
    };
    let outer = [("P#$A", InnerOuter, Class("P#$A$B".into()))];
    add(&members, &["P#$A", "P#$A$B"], &outer, None);

    // InnerClasses.
    let own = "I#$In";
    let subjects = [own, "I#$Ref"];
    let indices = [Index(0), Index(u16::MAX), Utf8("x".into())];
    let related = class_names.iter().map(|name| Class((*name).into()));
    let related: Vec<Damaged> = related
        .chain([Class(own.into()), Class("I#".into())])
        .collect();
    for slot in [InnerClass, InnerOuter] {
        for value in indices.iter().chain(&related) {
            add(&member, &subjects, &[(own, slot, value.clone())], None);
        }
    }
    let simple = ["", "a(", "<", ";", "/", "Nope"].map(|name| Utf8(name.into()));
    for value in [Index(0), Index(u16::MAX), Class("x".into())]
        .into_iter()
        .chain(simple)
    {
        add(&member, &subjects, &[(own, InnerName, value)], None);
    }

    // NestHost and NestMembers.
    let hosts = [Class("N#$In".into()), Class("N#".into())];
    let values = indices
        .iter()
        .cloned()
        .chain(related.iter().take(class_names.len()).cloned());
    for value in values.chain(hosts) {
        for (file, slot) in [("N#$In", NestHost), ("N#", FirstNestMember)] {
            add(
                &nested,
                &["N#$In", "N#"],
                &[(file, slot, value.clone())],
                None,
            );
        }
    }
    let both = [
        ("N#$In", NestHost, Class("N#$In".into())),
        ("N#", FirstNestMember, Class("N#".into())),
    ];
    add(&nested, &["N#$In", "N#"], &both, None);

    // Signature.
    let signatures = [
        "",
        "(",
        "<",
        ";",
        "/",
        "L;",
        "La(;",
        "LBox<La(;>;",
        "LBox<L<;>;",
        "LBox<L;;>;",
        "LBox<L/;>;",
        "LBox<L;>;",
        "LBox<Ta(;>;",
        "LBox<T;>;",
        "LBox<LG#;>;",
        "LG#;",
        "<(:Ljava/lang/Object;>LBox<T(;>;",
        "<:Ljava/lang/Object;>LBox<T;>;",
        "<T:TT;>LBox<TT;>;",
        "<A:TB;B:TA;>LBox<TA;>;",
        "<T:LG#;>LBox<TT;>;",
    ];
    let signatures = signatures.iter().map(|text| Utf8((*text).into()));
    let long = [
        format!("LBox<{}I>;", dimensions(65_000)),
        format!("LBox<{}LG#;{}>;", "LBox<".repeat(5000), ">;".repeat(5000)),
    ];
    let signatures = [Index(0), Index(u16::MAX), Class("x".into())]
        .into_iter()
        .chain(signatures)
        .chain(long.map(Utf8));
    for value in signatures {
        add(
            &generic,
            &["G#", "G#$1L"],
            &[("G#", ClassSignature, value.clone())],
            None,
        );
        add(
            &generic,
            &["G#$1L"],
            &[("G#", MethodSignature, value)],
            None,
        );
    }
    cases
}

/// The source of a program that asks each of `subjects` for its generic types, compiled into
/// `dir` beside the classes it asks.
fn write_asker(dir: &Path, subjects: &[&String]) {
    // Java cannot name a local class outside its method, so each literal is of a placeholder,
    // whose name is then replaced.
    let placeholders: String = (0..subjects.len())
        .map(|i| format!("class Z{i} {{}}\n"))
        .collect();
    let asks: String = subjects
        .iter()
        .enumerate()
        .map(|(i, name)| {
            format!(
                "static void c{i}() {{ System.out.println(\"# {name}\"); \
                 try {{ ask(Z{i}.class); }} catch (Throwable e) {{ \
                 System.out.println(\"LOAD \" + e.getClass().getName()); }} }}\n"
            )
        })
        .collect();
    let calls: String = (0..subjects.len()).map(|i| format!("c{i}();\n")).collect();
    let source = format!(
        r#"import java.lang.invoke.*;
import java.lang.reflect.*;
{placeholders}
public class Asker {{
    static String describe(Type type) {{
        if (type instanceof ParameterizedType p) {{
            String out = "P(" + describe(p.getOwnerType()) + "," + describe(p.getRawType());
            for (Type argument : p.getActualTypeArguments()) out += "," + describe(argument);
            return out + ")";
        }}
        return type == null ? "null" : type.getTypeName();
    }}
    static void fault(String question, Throwable e) {{
        String out = question + " " + e.getClass().getName();
        // The JVM's message for a refused signature quotes its parser.
        if (!(e instanceof GenericSignatureFormatError)) out += ": " + e.getMessage();
        System.out.println(out);
    }}
    static void ask(Class<?> c) {{
        try {{ System.out.println("S " + describe(c.getGenericSuperclass())); }}
        catch (Throwable e) {{ fault("S", e); }}
        try {{ System.out.println("I " + c.getGenericInterfaces().length); }}
        catch (Throwable e) {{ fault("I", e); }}
        try {{
            String out = "T";
            for (TypeVariable<?> variable : c.getTypeParameters()) out += " " + variable;
            System.out.println(out);
        }} catch (Throwable e) {{ fault("T", e); }}
    }}
    static void target() {{ System.out.println("looked up"); }}
{asks}
    public static void main(String[] args) throws Throwable {{
        // A method handle lookup reads nest hosts.
        MethodHandles.lookup()
                .findStatic(Asker.class, "target", MethodType.methodType(void.class))
                .invokeExact();
{calls}
    }}
}}
"#
    );
    let built = javac_sources_dir(&[("Asker.java", &source)]);
    let main = built.path().join("Asker.class");
    for (i, name) in subjects.iter().enumerate() {
        replace_utf8(&main, &format!("Z{i}"), name);
    }
    for entry in fs::read_dir(built.path()).expect("list the classes") {
        let path = entry.expect("list the classes").path();
        let name = path.file_name().expect("a file name").to_string_lossy();
        if name.starts_with("Asker") {
            fs::copy(&path, dir.join(&*name)).expect("copy the class");
        }
    }
}

/// What the program printed for each subject.
fn answers(output: &[u8]) -> std::collections::BTreeMap<String, String> {
    String::from_utf8_lossy(output)
        .split("# ")
        .skip(1)
        .map(|block| {
            let (name, answer) = block.split_once('\n').expect("a name ends its line");
            (name.to_owned(), answer.to_owned())
        })
        .collect()
}

/// Classes that hold every attribute `javac` writes for a class, a field, a method, its code and
/// a record component.
const EVERY_ATTRIBUTE: &str = r#"
import java.lang.annotation.*;
import java.util.List;

@Retention(RetentionPolicy.RUNTIME) @interface Seen { int value() default 3; }
@Retention(RetentionPolicy.CLASS) @interface Unseen { }
@Target(ElementType.TYPE_USE) @Retention(RetentionPolicy.RUNTIME) @interface SeenType { }
@Target(ElementType.TYPE_USE) @Retention(RetentionPolicy.CLASS) @interface UnseenType { }

@Seen @Unseen @Deprecated
class Every<T extends @SeenType @UnseenType Object> {
    private static int hidden = 7;
    @Seen @Unseen @Deprecated static final int CONSTANT = 5;
    @Seen @Unseen List<@SeenType @UnseenType String> list;
    static class Member { static int read() { return hidden; } }
    @Seen @Unseen @Deprecated
    <U> int run(@Seen @Unseen U given, List<@SeenType @UnseenType U> more) throws java.io.IOException {
        class Local { int get() { return hidden; } }
        for (U u : more) if (u == given) return 1;
        return new Local().get();
    }
}
class Lambda { java.util.function.IntSupplier one = () -> 1; }
record Pair<V>(@Seen @Unseen List<@SeenType @UnseenType V> first, int second) { Pair { } }
sealed interface Shape permits Round { }
final class Round implements Shape { }
public class Main {
    public static void main(String[] args) { System.out.println(Every.Member.read()); }
}
"#;

/// Class files that hold one attribute twice, or both nest attributes, each in the versions
/// around the first in which a JVM reads the attribute, with a label for each.
fn repeated_attributes(dir: &Path) -> Vec<(String, Vec<u8>)> {
    use ristretto_classfile::{ClassFile, Version, attributes::Attribute};

    /// Every list of attributes in the class file.
    fn places<'a>(class: &'a mut ClassFile<'_>) -> Vec<(&'static str, &'a mut Vec<Attribute>)> {
        let mut places = Vec::new();
        for field in &mut class.fields {
            places.push(("field", &mut field.attributes));
        }
        for method in &mut class.methods {
            places.push(("method", &mut method.attributes));
        }
        places.push(("class", &mut class.attributes));
        places
    }
    /// The lists inside `attribute`.
    fn inner(attribute: &mut Attribute) -> Vec<(&'static str, &mut Vec<Attribute>)> {
        match attribute {
            Attribute::Code { attributes, .. } => vec![("code", attributes)],
            Attribute::Record { records, .. } => records
                .iter_mut()
                .map(|component| ("component", &mut component.attributes))
                .collect(),
            _ => Vec::new(),
        }
    }
    let kind = |attribute: &Attribute| {
        let text = format!("{attribute:?}");
        text.split([' ', '{', '('])
            .next()
            .expect("a name")
            .to_owned()
    };

    let bytes_of = |class: &ClassFile| {
        let mut bytes = Vec::new();
        class.to_bytes(&mut bytes).expect("serialize the class");
        bytes
    };

    let mut paths = Vec::new();
    collect_files_with_ext(dir, "class", &mut paths);
    paths.sort();
    let mut repeated = Vec::new();
    let mut seen = std::collections::BTreeSet::new();
    for path in paths {
        let file = path
            .file_stem()
            .expect("a name")
            .to_string_lossy()
            .into_owned();
        let bytes = fs::read(&path).expect("read the class");
        let parse = || ClassFile::from_bytes(&bytes).expect("parse the class");
        // Each place is found by its index, then the attribute by its index in the place.
        let mut original = parse();
        let mut found = Vec::new();
        for (p, (place, list)) in places(&mut original).into_iter().enumerate() {
            for (i, attribute) in list.iter_mut().enumerate() {
                found.push((p, None, i, place, kind(attribute)));
                for (q, (place, list)) in inner(attribute).into_iter().enumerate() {
                    for (j, attribute) in list.iter().enumerate() {
                        found.push((p, Some((i, q)), j, place, kind(attribute)));
                    }
                }
            }
        }
        for (p, within, i, place, name) in found {
            if !seen.insert((place, name.clone())) {
                continue;
            }
            // The JVM reads these in older files than JVMS table 4.7-A says, and the parser of
            // class files follows the table. Nothing here uses them.
            let early = name == "MethodParameters" || name.ends_with("TypeAnnotations");
            for major in [45, 48, 49, 50, 51, 52, 53, 54, 55, 59, 60, 61, 69] {
                if early && major < 52 {
                    continue;
                }
                let mut class = parse();
                let (_, list) = places(&mut class).swap_remove(p);
                let list = match within {
                    Some((outer, q)) => inner(&mut list[outer]).swap_remove(q).1,
                    None => list,
                };
                list.push(list[i].clone());
                class.version = Version::from(major, 0).expect("a version");
                repeated.push((format!("{file} {place} {name} {major}"), bytes_of(&class)));
            }
        }
    }
    let nest = |class: &ClassFile| {
        let nest = |a: &&Attribute| {
            matches!(
                a,
                Attribute::NestHost { .. } | Attribute::NestMembers { .. }
            )
        };
        class
            .attributes
            .iter()
            .find(nest)
            .expect("a nest attribute")
            .clone()
    };
    for (file, first) in [("Every.class", false), ("Every$Member.class", true)] {
        for major in [54, 55, 69] {
            let bytes = fs::read(dir.join(file)).expect("read the class");
            let mut class = ClassFile::from_bytes(&bytes).expect("parse the class");
            let pool = &mut class.constant_pool;
            let mut utf8 = |text: &str| {
                pool.add(ristretto_classfile::Constant::utf8(text))
                    .expect("add a constant")
            };
            let (host, members) = (utf8("NestHost"), utf8("NestMembers"));
            let own = class.this_class;
            let other = match nest(&class) {
                Attribute::NestHost { .. } => Attribute::NestMembers {
                    name_index: members,
                    class_indexes: vec![own],
                },
                _ => Attribute::NestHost {
                    name_index: host,
                    host_class_index: own,
                },
            };
            let at = if first { 0 } else { class.attributes.len() };
            class.attributes.insert(at, other);
            class.version = Version::from(major, 0).expect("a version");
            repeated.push((
                format!("{file} both nest attributes {major}"),
                bytes_of(&class),
            ));
        }
    }
    repeated
}

/// A class file that holds an attribute twice is refused exactly where the JVM refuses to define
/// the class: for each attribute, in each place, in the class file versions that know it.
#[test]
fn a_repeated_attribute_is_refused_where_the_jvm_refuses_it() {
    let dir = javac_sources_dir(&[("Main.java", EVERY_ATTRIBUTE)]);
    let files = tempfile::tempdir().expect("a folder");
    let mut ours = Vec::new();
    let cases = repeated_attributes(dir.path());
    for (i, (_, bytes)) in cases.iter().enumerate() {
        fs::write(files.path().join(format!("{i:04}")), bytes).expect("write the class");
        let class = ristretto_classfile::ClassFile::from_bytes(bytes).expect("parse the class");
        ours.push(match brolga_frontend::ClassFacts::from_class_file(&class) {
            Err(brolga_frontend::FrontendError::DamagedClass { .. }) => "refused",
            _ => "taken",
        });
    }
    let loader = javac_sources_dir(&[(
        "Defines.java",
        r#"
import java.nio.file.*;
public class Defines extends ClassLoader {
    public static void main(String[] args) throws Exception {
        try (var files = Files.list(Path.of(args[0]))) {
            for (Path file : files.sorted().toList()) {
                byte[] bytes = Files.readAllBytes(file);
                String result = "taken";
                try {
                    new Defines().defineClass(null, bytes, 0, bytes.length);
                } catch (ClassFormatError e) {
                    String m = e.getMessage();
                    result = m.startsWith("Multiple ") || m.startsWith("Duplicate ") || m.startsWith("Conflicting ")
                            ? "refused" : "refused before";
                }
                System.out.println(result);
            }
        }
    }
}
"#,
    )]);
    let classpath = std::env::join_paths([loader.path(), dir.path()]).expect("a class path");
    let jvm = oracle::java()
        .arg("-cp")
        .arg(classpath)
        .arg("Defines")
        .arg(files.path())
        .output()
        .expect("run the JVM");
    assert!(jvm.status.success(), "{jvm:?}");
    // An older JVM's class files lack some constants of these, which the JVM refuses first.
    let theirs = String::from_utf8_lossy(&jvm.stdout);
    let theirs: Vec<&str> = theirs.lines().collect();
    assert_eq!(theirs.len(), cases.len());
    let compared = |answers: &[&str]| -> Vec<String> {
        let rows = cases.iter().zip(answers).zip(&theirs);
        rows.filter(|(_, jvm)| **jvm != "refused before")
            .map(|(((label, _), answer), _)| format!("{label}: {answer}"))
            .collect()
    };
    let (ours, theirs) = (compared(&ours), compared(&theirs));
    let refused = theirs.iter().filter(|row| row.ends_with("refused")).count();
    assert!(refused > 100, "{refused} of {} refused", theirs.len());
    assert_eq!(ours, theirs);
}

/// Every attribute that generic types and class metadata are read from, damaged in every way:
/// no input panics the compiler, a class the build refuses is one the JVM refuses to load, and
/// what builds answers as on the JVM but for the differences listed.
#[test]
fn damaged_nesting_and_signature_attributes_answer_as_on_the_jvm() {
    let cases = attribute_cases();
    let sources: String = cases
        .iter()
        .map(|case| case.source.clone() + "\n")
        .collect();
    let dir = javac_sources_dir(&[("Cases.java", &format!("class Box<T> {{}}\n{sources}"))]);
    let class = |name: &str| dir.path().join(format!("{name}.class"));
    let mut refused = Vec::new();
    // Refused for the nest host they name.
    let mut hosts = Vec::new();
    let mut subjects = Vec::new();
    for case in &cases {
        if let Some(name) = case.renamed {
            let local = &case.subjects[0];
            let (outer, _) = local.split_once('$').expect("a local class");
            replace_utf8(&class(outer), "getq", name);
            replace_utf8(&class(local), "getq", name);
        }
        for (file, slot, value) in &case.damage {
            damage(&class(file), *slot, value);
        }
        let unreadable = case.damage.iter().find(|(file, ..)| {
            let bytes = fs::read(class(file)).expect("read the class");
            ristretto_classfile::ClassFile::from_bytes(&bytes)
                .ok()
                .is_none_or(|cf| brolga_frontend::ClassFacts::from_class_file(&cf).is_err())
        });
        match unreadable {
            Some((file, slot, _)) => {
                refused.push(file.clone());
                if matches!(slot, AttributeSlot::NestHost) {
                    hosts.push(file.clone());
                }
            }
            None => subjects.extend(&case.subjects),
        }
    }

    // The JVM refuses to load each class that the build refuses.
    let loader = javac_sources_dir(&[(
        "Loads.java",
        "public class Loads { public static void main(String[] args) {\n\
         for (String name : args) try { Class.forName(name, false, Loads.class.getClassLoader()); \
         System.out.println(name); } catch (ClassFormatError e) {} \
         catch (ClassNotFoundException e) { throw new AssertionError(e); } } }\n",
    )]);
    let classpath = std::env::join_paths([loader.path(), dir.path()]).expect("a class path");
    let loaded = oracle::java()
        .arg("-cp")
        .arg(classpath)
        .arg("Loads")
        .args(&refused)
        .output()
        .expect("run the JVM");
    assert!(loaded.status.success(), "{loaded:?}");
    assert_eq!(
        String::from_utf8_lossy(&loaded.stdout),
        "",
        "refused here alone"
    );
    let hosts: Vec<Vec<u8>> = hosts
        .iter()
        .map(|file| fs::read(class(file)).expect("read the class"))
        .collect();
    assert!(!hosts.is_empty());
    for file in &refused {
        fs::remove_file(class(file)).expect("delete the class");
    }

    write_asker(dir.path(), &subjects);
    let jvm = oracle::java()
        .arg("-cp")
        .arg(dir.path())
        .arg("Asker")
        .output()
        .expect("run the JVM");
    assert!(jvm.status.success(), "{jvm:?}");
    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut paths = Vec::new();
    collect_files_with_ext(dir.path(), "class", &mut paths);
    paths.sort();
    classes.extend(
        paths
            .iter()
            .map(|path| fs::read(path).expect("read a class")),
    );
    let exe = dir.path().join("program");
    for host in hosts {
        let program: Vec<Vec<u8>> = classes.iter().cloned().chain([host]).collect();
        let built = compile_program_to_executable_with_opts(
            &program,
            "Asker",
            runtime_staticlib(),
            &exe,
            OptConfig::all_enabled(),
        );
        assert!(built.is_err(), "a nest host index that names no class");
    }
    compile_program_to_executable_with_opts(
        &classes,
        "Asker",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .expect("brolgac compilation failed");
    let run = Command::new(&exe).test_output("Asker");
    assert!(run.status.success(), "{run:?}");

    let (jvm, run) = (answers(&jvm.stdout), answers(&run.stdout));
    assert_eq!(jvm.len(), subjects.len());
    assert_eq!(run.len(), subjects.len());
    let differences: std::collections::BTreeSet<&str> = subjects
        .iter()
        .filter(|name| jvm[**name] != run[**name])
        .map(|name| name.as_str())
        .collect();
    // What stays different, by why. Anything else is a failure.
    let mut kinds = std::collections::BTreeMap::new();
    for name in &differences {
        let (jvm, here) = (&jvm[*name], &run[*name]);
        let kind = if jvm.contains("java.lang.ClassFormatError") {
            // An illegal class or method name, `(L;)V`, more than 255 dimensions, or an array as
            // the outer class: the JVM does not load the class, which builds and answers here.
            "a class the JVM refuses to load"
        } else if jvm.contains("java.lang.IncompatibleClassChangeError") {
            // The JVM checks that an outer class lists its member. No such check is made here.
            "InnerClasses entries that disagree"
        } else if jvm.contains("java.lang.StackOverflowError") && name.starts_with('G') {
            // A signature nested past the JVM's stack, or past 255 dimensions: here the
            // documented limits answer.
            "a signature too deep for the JVM"
        } else {
            panic!("{name}: the JVM says {jvm:?}, the program {here:?}");
        };
        kinds.entry(kind).or_insert_with(Vec::new).push(*name);
    }
    let counts: Vec<(&str, usize)> = kinds.iter().map(|(k, v)| (*k, v.len())).collect();
    assert_eq!(
        counts,
        [
            ("InnerClasses entries that disagree", 4),
            ("a class the JVM refuses to load", 93),
            ("a signature too deep for the JVM", 2),
        ],
        "{kinds:?}"
    );

    subjects.retain(|name| !differences.contains(name.as_str()));
    write_asker(dir.path(), &subjects);
    assert_class_dir_parity_all_modes(dir.path(), "Asker", &[], None);
}

/// Every kind of type compared with itself, with an equal one and with others while a bound's
/// class is missing, and a wildcard with a program's own, which shows what is asked in what
/// order.
#[test]
fn generic_types_compare_as_on_the_jvm_while_a_class_is_missing() {
    // Each pair of classes writes the same superclass.
    let shapes = [
        "Box<? extends Lost>",
        "Box<? super Lost>",
        "Two<String, ? extends Lost>",
        "Box<? extends Lost>[]",
        "Outer<String>.In<? extends Lost>",
        "Box<? extends Box<? extends Lost>>",
        "Box<? extends String>",
        "Box<? super Integer>",
    ];
    let classes: String = shapes
        .iter()
        .enumerate()
        .map(|(i, shape)| {
            format!("class A{i} extends Box<{shape}> {{}}\nclass B{i} extends Box<{shape}> {{}}\n")
        })
        .collect();
    let pairs: Vec<String> = (0..shapes.len())
        .map(|i| format!("{{A{i}.class, B{i}.class}}"))
        .collect();
    let pairs = pairs.join(", ");
    let source = format!(
        r#"import java.lang.reflect.*;
import java.util.function.Supplier;
class Box<T> {{}}
class Two<A, B> {{}}
class Lost {{}}
class Outer<U> {{ class In<V> {{}} }}
{classes}
class Variables<T extends Lost> extends Box<T> {{}}
public class GenericEquality {{
    record Mine(Type[] upper, Type[] lower) implements WildcardType {{
        public Type[] getUpperBounds() {{ System.out.println("  upper asked"); return upper.clone(); }}
        public Type[] getLowerBounds() {{ System.out.println("  lower asked"); return lower.clone(); }}
    }}
    static void say(String question, Supplier<Object> answer) {{
        try {{ System.out.println(question + " " + answer.get()); }}
        catch (Throwable e) {{ System.out.println(question + " " + e.getClass().getName() + " " + e.getMessage()); }}
    }}
    static Type argument(Class<?> c) {{
        return ((ParameterizedType) c.getGenericSuperclass()).getActualTypeArguments()[0];
    }}
    static Type wildcard(Type type) {{
        if (type instanceof GenericArrayType array) type = array.getGenericComponentType();
        Type[] arguments = ((ParameterizedType) type).getActualTypeArguments();
        return arguments[arguments.length - 1];
    }}
    static void compare(String name, Type a, Type b) {{
        say(name + " self", () -> a.equals(a));
        say(name + " other", () -> a.equals(b));
        say(name + " reversed", () -> b.equals(a));
        say(name + " objects", () -> java.util.Objects.equals(a, a));
        say(name + " arrays", () -> java.util.Arrays.equals(new Type[] {{a}}, new Type[] {{a}}));
        say(name + " null", () -> a.equals(null));
        say(name + " string", () -> a.equals("x"));
        say(name + " hash", () -> a.hashCode() == a.hashCode());
    }}
    public static void main(String[] args) {{
        Class<?>[][] pairs = {{ {pairs} }};
        Type[] wildcards = new Type[pairs.length];
        for (int i = 0; i < pairs.length; i++) {{
            Type a = argument(pairs[i][0]), b = argument(pairs[i][1]);
            compare("type " + i, a, b);
            wildcards[i] = wildcard(a);
            compare("wildcard " + i, wildcards[i], wildcard(b));
        }}
        for (int i = 0; i < wildcards.length; i++) {{
            for (int j = 0; j < wildcards.length; j++) {{
                Type a = wildcards[i], b = wildcards[j];
                say(i + " to " + j, () -> a.equals(b));
            }}
        }}
        Type[][][] own = {{
            {{ {{Object.class}}, {{}} }}, {{ {{Object.class}}, {{Integer.class}} }},
            {{ {{String.class}}, {{}} }}, {{ {{Integer.class}}, {{String.class}} }}, {{ {{}}, {{}} }},
        }};
        for (int i = 0; i < wildcards.length; i++) {{
            for (Type[][] bounds : own) {{
                Type a = wildcards[i];
                say(i + " to own", () -> a.equals(new Mine(bounds[0], bounds[1])));
            }}
        }}
        TypeVariable<?> variable = Variables.class.getTypeParameters()[0];
        compare("variable", variable, argument(Variables.class));
        compare("class", String.class, String.class);
    }}
}}
"#
    );
    let dir = javac_sources_dir(&[("GenericEquality.java", &source)]);
    fs::remove_file(dir.path().join("Lost.class")).expect("delete the class");
    assert_class_dir_parity_all_modes(dir.path(), "GenericEquality", &[], None);
}

/// Each class in a static context that names a type variable of an outer scope, which `javac`
/// does not write: the JVM finds it whether or not the class is static.
#[test]
fn generic_variables_are_found_past_static_contexts_as_on_the_jvm() {
    // `javac` writes `Mark`, which each class file then replaces by a variable.
    let outer = |name: &str| {
        format!(
            r#"class {name}<U> {{
    static class Nested extends Box<Mark> {{}}
    static class Bounded<V extends Box<Mark>> {{}}
    class Inner extends Box<Mark> {{}}
    record Rec() implements Supplier<Mark> {{ public Mark get() {{ return null; }} }}
    enum En implements Supplier<Mark> {{ ; public Mark get() {{ return null; }} }}
    interface Itf extends Supplier<Mark> {{}}
    static class Deep {{ class In extends Box<Mark> {{}} static class Two extends Box<Mark> {{}} }}
    class Mid {{ static class Low extends Box<Mark> {{}} }}
    static Object initialized;
    static Object field = new Box<Mark>() {{}};
    static {{ class L extends Box<Mark> {{}} initialized = L.class; }}
    static <M> Object[] stat() {{
        class L extends Box<Mark> {{}}
        record R() implements Supplier<Mark> {{ public Mark get() {{ return null; }} }}
        interface F extends Supplier<Mark> {{}}
        enum E implements Supplier<Mark> {{ ; public Mark get() {{ return null; }} }}
        return new Object[] {{L.class, new Box<Mark>() {{}}.getClass(), R.class, F.class, E.class}};
    }}
    static List<Class<?>> all() {{
        List<Class<?>> all = new ArrayList<>(List.of(Nested.class, Bounded.class, {name}.Inner.class,
                Rec.class, En.class, Itf.class, {name}.Deep.In.class, Deep.Two.class, {name}.Mid.Low.class,
                (Class<?>) initialized, field.getClass()));
        for (Object c : stat()) all.add((Class<?>) c);
        return all;
    }}
}}
"#
        )
    };
    let source = format!(
        r#"import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;
class Box<T> {{}}
class Mark {{}}
{classes_u}
{methods_m}
public class GenericStatics {{
    static void ask(Class<?> c, TypeVariable<?> wanted) {{
        try {{
            Type type = c.getTypeParameters().length > 0 ? c.getTypeParameters()[0].getBounds()[0]
                    : c.getSuperclass() == Box.class ? c.getGenericSuperclass()
                    : c.getGenericInterfaces()[0];
            ParameterizedType parameterized = (ParameterizedType) type;
            Type[] arguments = parameterized.getActualTypeArguments();
            Type found = arguments[arguments.length - 1];
            System.out.println(c.getName() + " " + found + " " + wanted.equals(found));
        }} catch (Throwable e) {{
            System.out.println(c.getName() + " " + e.getClass().getName() + " " + e.getMessage());
        }}
    }}
    public static void main(String[] args) {{
        for (Class<?> c : O.all()) ask(c, O.class.getTypeParameters()[0]);
        for (Class<?> c : P.all()) ask(c, P.class.getTypeParameters()[0]);
    }}
}}
"#,
        classes_u = outer("O"),
        methods_m = outer("P"),
    );
    let dir = javac_sources_dir(&[("GenericStatics.java", &source)]);
    let mut paths = Vec::new();
    collect_files_with_ext(dir.path(), "class", &mut paths);
    let mut replaced = 0;
    for path in paths {
        let name = path.file_name().expect("a file name").to_string_lossy();
        // `O` names its class's variable, `P` the variable of a method that only some see.
        let variable = match name.split_once('$') {
            Some(("O", _)) => "<TU;>",
            Some(("P", _)) => "<TM;>",
            _ => continue,
        };
        replaced += usize::from(replace_in_constants(&path, "<LMark;>", variable));
    }
    // Every class of `all`, for each of the two.
    assert_eq!(replaced, 32);
    assert_class_dir_parity_all_modes(dir.path(), "GenericStatics", &[], None);
}

/// Replaces `old` by `new` wherever a UTF-8 constant of the class file holds it, and whether
/// any did.
fn replace_in_constants(path: &Path, old: &str, new: &str) -> bool {
    use ristretto_classfile::{ClassFile, Constant};

    let mut class =
        ClassFile::from_bytes(&fs::read(path).expect("read the class")).expect("parse the class");
    let found: Vec<(u16, String)> = (1..class.constant_pool.len())
        .filter_map(|at| u16::try_from(at).ok())
        .filter_map(|at| {
            let text = class.constant_pool.try_get_utf8(at).ok()?.to_rust_string();
            text.contains(old).then(|| (at, text.replace(old, new)))
        })
        .collect();
    for (at, text) in &found {
        class
            .constant_pool
            .set(*at, Constant::utf8(text.as_str()))
            .expect("replace the constant");
    }
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    fs::write(path, bytes).expect("write the class");
    !found.is_empty()
}

/// Where this build leaves the JVM: an interface has no generic superclass even where its
/// signature cannot be read, and types nest at most 100 deep.
#[test]
fn generic_signatures_keep_the_documented_null_and_bound_their_nesting() {
    let source = r#"
class Box<T> {}
class Mark {}
interface Faulty<T> {}
class Deep extends Box<Mark> {}
class Suffixed extends Box<Integer> {}
public class GenericBounds {
    static void ask(Class<?> c) {
        try { System.out.println(c.getGenericSuperclass() == null ? "null" : "a type"); }
        catch (Throwable e) { System.out.println(e.getClass().getSimpleName() + ": " + e.getMessage()); }
    }
    public static void main(String[] args) {
        ask(Faulty.class);
        ask(Deep.class);
        ask(Suffixed.class);
    }
}
"#;
    let dir = javac_sources_dir(&[("GenericBounds.java", source)]);
    let class = |name: &str| dir.path().join(format!("{name}.class"));
    replace_utf8(
        &class("Faulty"),
        "<T:Ljava/lang/Object;>Ljava/lang/Object;",
        "BROKEN",
    );
    // Deeper than any thread's stack would take one level at a time.
    replace_utf8(
        &class("Deep"),
        "LBox<LMark;>;",
        &format!("{}LMark;{}", "LBox<".repeat(9000), ">;".repeat(9000)),
    );
    replace_utf8(
        &class("Suffixed"),
        "LBox<Ljava/lang/Integer;>;",
        &format!("LBox<LMark;>{};", ".C".repeat(30_000)),
    );
    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut paths = Vec::new();
    collect_files_with_ext(dir.path(), "class", &mut paths);
    paths.sort();
    classes.extend(
        paths
            .iter()
            .map(|path| fs::read(path).expect("read a class")),
    );
    let exe = dir.path().join("program");
    compile_program_to_executable_with_opts(
        &classes,
        "GenericBounds",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .expect("brolgac compilation failed");
    let run = Command::new(&exe).test_output("GenericBounds");
    let deep = "GenericSignatureFormatError: brolgac reads type arguments nested at most 100 deep";
    assert_eq!(
        String::from_utf8_lossy(&run.stdout),
        format!("null\n{deep}\n{deep}\n")
    );
}

/// The table holds each type variable's name after its length, which only a program that asks
/// for a generic type has.
#[test]
fn only_programs_that_ask_for_generic_types_carry_the_table() {
    let entry = b"\x04Zqzq";
    let build = |main: &str, body: &str| {
        let source = format!(
            "class Zq<Zqzq> {{}}\npublic class {main} {{ public static void main(String[] a) {{ \
             java.lang.reflect.Type type = Zq.class; System.out.println({body}); }} }}\n"
        );
        let dir = javac_sources_dir(&[(&format!("{main}.java"), &source)]);
        let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
        for class in ["Zq", main] {
            let path = dir.path().join(format!("{class}.class"));
            classes.push(fs::read(path).expect("read the class"));
        }
        let exe = dir.path().join("program");
        compile_program_to_executable_with_opts(
            &classes,
            main,
            runtime_staticlib(),
            &exe,
            OptConfig::all_enabled(),
        )
        .expect("brolgac compilation failed");
        fs::read(&exe).expect("read the program")
    };
    let holds = |bytes: &[u8]| bytes.windows(entry.len()).any(|window| window == entry);
    assert!(!holds(&build("NamesType", "type.getTypeName()")));
    assert!(holds(&build(
        "AsksVariables",
        "((Class<?>) type).getTypeParameters().length"
    )));
}

/// No call reaches `Type`'s default method here, so `Class`'s table is installed without it.
#[test]
fn class_objects_are_types_where_no_type_method_is_called() {
    assert_fixture_parity_all_modes("ReflectClassOnly", &[]);
}

/// A type test carries the interface's id alone, so each program asks one question and nothing
/// else in it names a reflection interface.
#[test]
fn a_class_object_is_a_type_where_one_type_test_is_all_that_asks() {
    for name in [
        "LoneTypeTest",
        "LoneGenericDeclarationTest",
        "LoneAnnotatedElementTest",
    ] {
        assert_fixture_parity_all_modes(name, &[]);
    }
}

#[test]
fn class_objects_are_types_by_every_route() {
    assert_fixture_parity_all_modes("ReflectClassRoutes", &[]);
}
