//! What the optimizer proves and removes, and the aborts that follow when a proof is wrong.

use std::{
    fs,
    path::{Path, PathBuf},
    process::Command,
};

use brolgac::{CompileArtifacts, OptConfig, ProgramSettings, ProofChecks, VerifyIr};
use tempfile::TempDir;

use super::common::{
    Invocation, IrText, JIT_STDLIB, assert_class_dir_parity_all_modes, assert_class_dir_parity_in,
    assert_differential_parity, assert_differential_parity_with_opts,
    assert_fixture_parity_all_modes, assert_fixture_parity_keeping_every_body,
    assert_fixture_parity_keeping_ir, assert_fixture_parity_release, assert_jit_cli_parity,
    assert_multi_source_differential_parity, assert_reachability_fixture, classes_with_stdlib,
    collect_files_with_ext, compile_java_stages, compile_program_to_executable_with_options,
    compile_program_to_executable_with_opts, extract_func_ir, fixture, fixtures_dir,
    javac_class_dir, javac_with_stdlib, javac_with_stdlib_release, method_code,
    optimized_with_every_body, optimizer_runs, runtime_staticlib, stdlib_classes, stdlib_dir,
    test_build, workspace_root,
};
use crate::test_program::TestProgram;

#[test]
fn composed_callbacks_preserve_calls_exceptions_and_class_identity() {
    assert_fixture_parity_all_modes("ComposedCallbacks", &[]);
}

#[test]
fn class_comparisons_use_header_metadata_and_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("ClassCompare");
    for artifacts in [&unopt, &opt] {
        for method in ["same", "different", "collectBetween"] {
            let symbol = brolga_frontend::mangle_method_symbol(
                "ClassCompare",
                method,
                "(Ljava/lang/Object;Ljava/lang/Object;)Z",
            );
            let ir = extract_func_ir(artifacts.jrt_ir(), &symbol);
            assert_eq!(ir.matches("jrt.load_field").count(), 2, "{ir}");
            assert!(!ir.contains("jrt_object_get_class"), "{ir}");
            for load in ir.lines().filter(|line| line.contains("jrt.load_field")) {
                assert!(load.contains("i64"), "metadata must be an integer: {load}");
            }
        }
        let symbol = brolga_frontend::mangle_method_symbol(
            "ClassCompare",
            "shared",
            "(Ljava/lang/Object;Ljava/lang/Object;)V",
        );
        let shared = extract_func_ir(artifacts.jrt_ir(), &symbol);
        assert!(shared.contains("jrt_object_get_class"), "{shared}");
        let join = extract_func_ir(
            artifacts.jrt_ir(),
            &brolga_frontend::mangle_method_symbol(
                "ClassCompare",
                "join",
                "(ZLjava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z",
            ),
        );
        assert!(join.matches("jrt_object_get_class").count() >= 2, "{join}");
        let proven = extract_func_ir(
            artifacts.jrt_ir(),
            &brolga_frontend::mangle_method_symbol("ClassCompare", "proven", "()Z"),
        );
        assert_eq!(proven.matches("jrt.load_field").count(), 2, "{proven}");
        for load in proven
            .lines()
            .filter(|line| line.contains("jrt.load_field"))
        {
            assert!(load.contains("\"checked\""), "{load}");
        }
        let collect = extract_func_ir(
            artifacts.jrt_ir(),
            &brolga_frontend::mangle_method_symbol(
                "ClassCompare",
                "collect",
                "(Ljava/lang/Object;)Ljava/lang/Object;",
            ),
        );
        assert!(collect.contains("jrt_gc_collect"), "{collect}");
    }
    if optimizer_runs() {
        let inlined = extract_func_ir(
            opt.jrt_ir(),
            &brolga_frontend::mangle_method_symbol(
                "ClassCompare",
                "viaInline",
                "(Ljava/lang/Object;Ljava/lang/Object;)Z",
            ),
        );
        assert_eq!(inlined.matches("jrt.load_field").count(), 2, "{inlined}");
        assert!(!inlined.contains("jrt_object_get_class"), "{inlined}");
    }
}

#[test]
fn primitive_array_tests_compare_one_class_record_and_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("PrimitiveArrayTests");
    for artifacts in [&unopt, &opt] {
        let ir_of = |method: &str, descriptor: &str| {
            let symbol =
                brolga_frontend::mangle_method_symbol("PrimitiveArrayTests", method, descriptor);
            extract_func_ir(artifacts.jrt_ir(), &symbol).to_owned()
        };
        let literals = ir_of("literal", "(I)Ljava/lang/Class;");
        assert_eq!(
            literals.matches("jrt.const_primitive_class").count(),
            9,
            "{literals}"
        );
        assert!(!literals.contains("jrt.call_runtime"), "{literals}");
    }
}

#[test]
fn class_literal_comparisons_use_header_metadata_and_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("ClassLiteralCompare");
    let ir_of = |artifacts: &CompileArtifacts, method: &str, descriptor: &str| {
        let symbol =
            brolga_frontend::mangle_method_symbol("ClassLiteralCompare", method, descriptor);
        extract_func_ir(artifacts.jrt_ir(), &symbol).to_owned()
    };
    let compares_words = |ir: &str, count: usize| {
        assert_eq!(ir.matches("jrt.load_field").count(), count, "{ir}");
        assert_eq!(ir.matches("jrt.class_word").count(), count, "{ir}");
        assert_eq!(ir.matches("jrt.icmp").count(), count, "{ir}");
        assert!(!ir.contains("jrt_object_get_class"), "{ir}");
        assert!(!ir.contains("jrt.const_primitive_class"), "{ir}");
        assert!(!ir.contains("jrt.const_class"), "{ir}");
    };
    let object = "(Ljava/lang/Object;)Z";
    let shape = "(LClassLiteralCompare$Shape;)Z";
    for artifacts in [&unopt, &opt] {
        for method in [
            "same",
            "different",
            "literalFirst",
            "literalFirstDifferent",
            "never",
            "later",
            "splitLines",
        ] {
            compares_words(&ir_of(artifacts, method, object), 1);
        }
        compares_words(&ir_of(artifacts, "branch", "(Ljava/lang/Object;)I"), 2);
        for method in ["ofInterface", "interfaceLiteral"] {
            compares_words(&ir_of(artifacts, method, shape), 1);
        }
        // Inlined boxing adds loads and integer comparisons of its own here.
        let primitives = ir_of(artifacts, "primitives", "()V");
        assert_eq!(
            primitives.matches("jrt.class_word").count(),
            4,
            "{primitives}"
        );
        assert!(!primitives.contains("jrt_object_get_class"), "{primitives}");
        assert!(
            !primitives.contains("jrt.const_primitive_class"),
            "{primitives}"
        );

        let literals = ir_of(artifacts, "twoLiterals", "()Z");
        assert_eq!(literals.matches("jrt.const_class").count(), 2, "{literals}");
        for (method, descriptor) in [
            ("kept", object),
            ("chosenLiteral", "(Ljava/lang/Object;Z)Z"),
        ] {
            let ir = ir_of(artifacts, method, descriptor);
            assert!(ir.contains("jrt_object_get_class"), "{ir}");
            assert!(!ir.contains("jrt.class_word"), "{ir}");
        }
    }
    if optimizer_runs() {
        for method in [
            "literalArgument",
            "primitiveArgument",
            "returnedType",
            "returnedLiteral",
            "returnedPrimitive",
        ] {
            compares_words(&ir_of(&opt, method, object), 1);
        }
    }
}

/// No class can override `getClass`, so `super.getClass()` selects the method `this.getClass()`
/// does and takes the same fast paths. The instructions differ, and so does the receiver check of
/// an interface's `I.super.getClass()`.
#[test]
fn super_calls_of_object_methods_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("SuperObjectMethods");
    let ir_of = |artifacts: &CompileArtifacts, class: &str, method: &str, descriptor: &str| {
        let class = format!("SuperObjectMethods${class}");
        let symbol = brolga_frontend::mangle_method_symbol(&class, method, descriptor);
        extract_func_ir(artifacts.jrt_ir(), &symbol).to_owned()
    };
    let object = "(Ljava/lang/Object;)Z";
    for artifacts in [&unopt, &opt] {
        for (class, method, descriptor, literals) in [
            ("Child", "isChild", "()Z", 1),
            ("Child", "isNotChild", "()Z", 1),
            ("Child", "isParent", "()Z", 1),
            ("Child", "sameAs", object, 0),
            ("Child", "reversed", object, 0),
            ("Child", "twice", "()Z", 0),
            ("Tagged", "isLeaf", "()Z", 1),
            ("Tagged", "sameClassAs", object, 0),
        ] {
            let ir = ir_of(artifacts, class, method, descriptor);
            assert_eq!(ir.matches("jrt.load_field").count(), 2 - literals, "{ir}");
            assert_eq!(ir.matches("jrt.class_word").count(), literals, "{ir}");
            assert!(!ir.contains("jrt_object_get_class"), "{ir}");
        }
        let alone = ir_of(artifacts, "Child", "alone", "()Ljava/lang/Class;");
        assert!(alone.contains("jrt_object_get_class"), "{alone}");
    }
}

#[test]
fn interface_class_comparisons_use_header_metadata_and_match_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("ClassPairCompare");
    let shapes = "(LClassPairCompare$Shape;LClassPairCompare$Shape;)Z";
    for artifacts in [&unopt, &opt] {
        for (method, descriptor) in [
            ("same", shapes),
            ("different", shapes),
            (
                "interfaceFirst",
                "(LClassPairCompare$Shape;Ljava/lang/Object;)Z",
            ),
            (
                "interfaceSecond",
                "(Ljava/lang/Object;LClassPairCompare$Shape;)Z",
            ),
            (
                "serializables",
                "(Ljava/io/Serializable;Ljava/io/Serializable;)Z",
            ),
            (
                "cloneables",
                "(Ljava/lang/Cloneable;Ljava/lang/Cloneable;)Z",
            ),
            ("runnables", "(Ljava/lang/Runnable;Ljava/lang/Runnable;)Z"),
            (
                "sequences",
                "(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Z",
            ),
            ("ordered", shapes),
            (
                "orderedMixed",
                "(LClassPairCompare$Shape;Ljava/lang/Object;)Z",
            ),
            (
                "orderedOtherWay",
                "(Ljava/lang/Object;LClassPairCompare$Shape;)Z",
            ),
        ] {
            let symbol =
                brolga_frontend::mangle_method_symbol("ClassPairCompare", method, descriptor);
            let ir = extract_func_ir(artifacts.jrt_ir(), &symbol);
            assert_eq!(ir.matches("jrt.load_field").count(), 2, "{ir}");
            assert!(!ir.contains("jrt_object_get_class"), "{ir}");
        }
        let symbol = brolga_frontend::mangle_method_symbol("ClassPairCompare", "kept", shapes);
        let kept = extract_func_ir(artifacts.jrt_ir(), &symbol);
        assert!(kept.contains("jrt_object_get_class"), "{kept}");
    }
    if optimizer_runs() {
        let symbol =
            brolga_frontend::mangle_method_symbol("ClassPairCompare", "inlinedKept", shapes);
        let inlined = extract_func_ir(opt.jrt_ir(), &symbol);
        assert_eq!(
            inlined.matches("jrt_object_get_class").count(),
            2,
            "{inlined}"
        );
    }
}

/// A comparison that loads headers throws what its two interface calls would: each order of the
/// calls, a null receiver, a receiver that lost the interface, and a class literal on either side.
#[test]
fn interface_class_comparisons_of_null_and_skewed_receivers_match_openjdk() {
    let root = fixtures_dir().join("staged").join("SkewedClassPair");
    let stages: Vec<Vec<PathBuf>> = ["stage1", "stage2"]
        .iter()
        .map(|stage| {
            let mut sources = Vec::new();
            collect_files_with_ext(&root.join(stage), "java", &mut sources);
            sources.sort();
            sources
        })
        .collect();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&stages, workdir.path());
    let (unopt, opt) = assert_class_dir_parity_in(
        workdir.path(),
        "SkewedClassPair",
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::KeepWithEveryBody,
    );
    let kind = "LKind;";
    let object = "Ljava/lang/Object;";
    for artifacts in [&unopt, &opt] {
        for (method, parameters, literals, checks) in [
            ("interfaces", [kind, kind].concat(), 0, 2),
            ("interfaceThenVirtual", [kind, object].concat(), 0, 1),
            ("virtualThenInterface", [object, kind].concat(), 0, 1),
            ("literalFirst", kind.to_owned(), 1, 1),
            ("literalSecond", kind.to_owned(), 1, 1),
        ] {
            let symbol = brolga_frontend::mangle_method_symbol(
                "SkewedClassPair",
                method,
                &format!("({parameters})Z"),
            );
            let ir = extract_func_ir(artifacts.jrt_ir(), &symbol);
            assert_eq!(ir.matches("jrt.class_word").count(), literals, "{ir}");
            assert_eq!(ir.matches("jrt.load_field").count(), 2 - literals, "{ir}");
            assert_eq!(ir.matches("jrt.check_receiver").count(), checks, "{ir}");
            assert!(!ir.contains("jrt_object_get_class"), "{ir}");
        }
    }
}

#[test]
fn multiply_high_is_one_instruction_and_matches_openjdk() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("MultiplyHigh");
    let symbol =
        |class: &str, method: &str| brolga_frontend::mangle_method_symbol(class, method, "(JJ)J");
    let takes_one = |artifacts: &CompileArtifacts, class: &str, method: &str, kind: &str| {
        let ir = extract_func_ir(artifacts.jrt_ir(), &symbol(class, method));
        assert_eq!(ir.matches(kind).count(), 1, "{ir}");
        assert_eq!(ir.matches("jrt.binop").count(), 1, "{ir}");
        assert!(!ir.contains("jrt.call"), "{ir}");
    };
    for artifacts in [&unopt, &opt] {
        takes_one(artifacts, "MultiplyHigh", "signed", "\"mulhi\"");
        takes_one(artifacts, "MultiplyHigh", "unsigned", "\"umulhi\"");
        // Method references take the instruction too, so nothing reaches `Math`'s own bodies.
        for method in ["multiplyHigh", "unsignedMultiplyHigh"] {
            let body = symbol("java/lang/Math", method);
            assert!(!artifacts.jrt_ir().contains(&body), "{body}");
        }
    }
    // `StrictMath` calls `Math`, so its methods take the one instruction, and so does a caller
    // they are inlined into.
    takes_one(&unopt, "java/lang/StrictMath", "multiplyHigh", "\"mulhi\"");
    takes_one(
        &unopt,
        "java/lang/StrictMath",
        "unsignedMultiplyHigh",
        "\"umulhi\"",
    );
    if optimizer_runs() {
        takes_one(&opt, "MultiplyHigh", "strictSigned", "\"mulhi\"");
        takes_one(&opt, "MultiplyHigh", "strictUnsigned", "\"umulhi\"");
    }
}

#[test]
fn inline_call_exceptions_match_openjdk() {
    let artifacts = assert_differential_parity("InlineCallExceptions");
    if optimizer_runs() {
        let through = brolga_frontend::mangle_method_symbol(
            "InlineCallExceptions",
            "through",
            "(LInlineCallExceptions$Receiver;)I",
        );
        let ir = extract_func_ir(artifacts.java_ir(), &through);
        assert!(ir.contains("java.null_check"), "{ir}");
        assert!(!ir.contains("java.invoke_special"), "{ir}");
    }
    assert!(
        artifacts.jrt_ir().contains("jrt.array_length"),
        "String.isEmpty should be expanded inline\n{}",
        artifacts.jrt_ir()
    );
}

#[test]
fn inlined_throws_match_openjdk() {
    assert_fixture_parity_all_modes("InlinedThrows", &[]);
}

/// A callee over the size limits that calls nothing is inlined where it runs often: in a method
/// a loop calls, and in the methods that one calls. Elsewhere it stays a call.
#[test]
fn inlined_often_run_leaves_match_openjdk() {
    assert_fixture_parity_all_modes("InlinedOftenLeaf", &[]);
    let opt = assert_differential_parity("InlinedOftenLeaf");
    if !optimizer_runs() {
        return;
    }
    let calls_grad = |name: &str, descriptor: &str| {
        let sym = brolga_frontend::mangle_method_symbol("InlinedOftenLeaf", name, descriptor);
        extract_func_ir(opt.java_ir(), &sym).contains("\"grad\"")
    };
    assert!(!calls_grad("cell", "(IDDD)D"));
    assert!(!calls_grad("corner", "(ID)D"));
    assert!(calls_grad("once", "(ID)D"));
}

/// A larger callee with a switch, a loop, a class initialization and a division that can throw,
/// inlined where it runs often, prints and traces as on the JVM.
#[test]
fn inlined_often_run_leaf_that_throws_matches_openjdk() {
    assert_fixture_parity_all_modes("InlinedOftenLeafThrows", &[]);
    let opt = assert_differential_parity("InlinedOftenLeafThrows");
    if !optimizer_runs() {
        return;
    }
    let sym = brolga_frontend::mangle_method_symbol("InlinedOftenLeafThrows", "run", "(I)I");
    assert!(!extract_func_ir(opt.java_ir(), &sym).contains("\"wide\""));
}

/// A method over the size limits is inlined into its one call where the call runs often and
/// handles a new object, and prints and traces as on the JVM. Each other method keeps its call.
#[test]
fn a_large_method_with_one_call_is_inlined_there() {
    assert_fixture_parity_all_modes("SoleCaller", &[]);
    let opt = assert_differential_parity("SoleCaller");
    if !optimizer_runs() {
        return;
    }
    let calls = |host: &str, descriptor: &str, callee: &str| {
        let sym = brolga_frontend::mangle_method_symbol("SoleCaller", host, descriptor);
        extract_func_ir(opt.java_ir(), &sym).contains(&format!("\"{callee}\""))
    };
    for (host, callee) in [
        ("takenHost", "taken"),
        ("madeHost", "made"),
        ("throwingHost", "throwing"),
    ] {
        assert!(!calls(host, "(I)I", callee), "{host} still calls {callee}");
    }
    assert!(!calls("builtHost", "(I)I", "<init>"));
    for (host, callee) in [
        // Two calls, one of them through a method reference in the second.
        ("twoSitesHost", "twoSites"),
        ("referencedHost", "referenced"),
        // A method handle that was looked up by name calls it too.
        ("lookedUpHost", "lookedUp"),
        // The call does not run often, or passes and returns no new object.
        ("onceHost", "once"),
        ("plainHost", "plain"),
        // The caller is on a cycle of calls, or the callee is.
        ("recursiveHost", "fromRecursive"),
        ("lambdaHost", "fromLambdaRecursive"),
        ("selfHost", "recursive"),
        // The call is on the way to a throw.
        ("checkHost", "beforeThrow"),
        // A class initializer calls it too, or a table names it.
        ("initializedHost", "initializedToo"),
        ("tableHost", "inTable"),
    ] {
        assert!(
            calls(host, "(I)I", callee),
            "{host} no longer calls {callee}"
        );
    }
    let visit = brolga_frontend::mangle_method_symbol("SoleCaller$Node", "visit", "(I)I");
    assert!(extract_func_ir(opt.java_ir(), &visit).contains("\"fromVirtuallyRecursive\""));
    // A chain of single callers stops at the caller's limit.
    let link = |n: u32| {
        let sym = brolga_frontend::mangle_method_symbol(
            "SoleCaller",
            &format!("link{n}"),
            "(LSoleCaller$P;)I",
        );
        extract_func_ir(opt.java_ir(), &sym)
    };
    assert!(!link(0).contains("\"link1\""));
    assert!((2..30).any(|n| link(0).contains(&format!("\"link{n}\""))));
}

/// Proof checks watch a returned object wherever it goes, and the same calls are taken with them
/// as without.
#[test]
fn proof_checks_leave_the_taken_calls_as_they_are() {
    assert_fixture_parity_all_modes("SoleCallerChecks", &[]);
    if !optimizer_runs() {
        return;
    }
    let [trusted, trapping] = [ProofChecks::Trust, ProofChecks::Trap].map(|proof_checks| {
        let opts = OptConfig {
            proof_checks,
            ..OptConfig::all_enabled()
        };
        assert_differential_parity_with_opts("SoleCallerChecks", opts)
    });
    // Where the result is widened to another type or comes out of an inlined wrapper, the call
    // is left, with the checks and without.
    for (name, taken) in [
        ("Param", true),
        ("Accessor", true),
        ("Method", true),
        ("Private", true),
        ("Constructor", true),
        ("Compare", true),
        ("Interface", false),
        ("Instance", false),
        ("Cast", false),
        ("Wrapped", false),
    ] {
        let host = format!("{}Host", name.to_lowercase());
        let sym = brolga_frontend::mangle_method_symbol("SoleCallerChecks", &host, "(I)I");
        let callee = format!("\"for{name}\"");
        for (build, artifacts) in [("without", &trusted), ("with", &trapping)] {
            let calls = extract_func_ir(artifacts.java_ir(), &sym).contains(&callee);
            assert_eq!(calls, !taken, "{host} {build} proof checks");
        }
    }
}

/// A caller that C calls back into is on a cycle of calls, and takes nothing.
#[test]
fn a_caller_that_c_calls_back_into_takes_nothing() {
    if !cfg!(target_arch = "x86_64") {
        return;
    }
    assert_fixture_parity_all_modes("SoleCallerCallbacks", &[]);
    let opt = assert_differential_parity("SoleCallerCallbacks");
    if !optimizer_runs() {
        return;
    }
    for name in ["Direct", "Bound", "Lambda", "Itself", "Apart"] {
        let host = format!("{}Host", name.to_lowercase());
        let sym = brolga_frontend::mangle_method_symbol("SoleCallerCallbacks", &host, "(I)I");
        let calls = extract_func_ir(opt.java_ir(), &sym).contains(&format!("\"for{name}\""));
        assert_eq!(calls, name != "Apart", "{host}");
    }
}

#[test]
fn loop_spill_slots_match_openjdk() {
    assert_fixture_parity_all_modes("LoopSpillSlots", &[]);
}

/// Every record the loop makes through its factory method is scalar-replaced.
#[test]
fn records_in_a_floating_point_loop_match_openjdk_without_allocating() {
    let opt = assert_differential_parity_with_opts("Orbit", OptConfig::all_enabled());
    if !optimizer_runs() {
        return;
    }
    let main = brolga_frontend::mangle_method_symbol("Orbit", "main", "([Ljava/lang/String;)V");
    let ir = extract_func_ir(opt.java_ir(), &main);
    assert!(!ir.contains("java.new"), "{ir}");
    assert!(!ir.contains("Orbit$Vec"), "{ir}");
}

#[test]
fn opt_cha_inline_and_escape_sra_snapshot() {
    // Verify unoptimized and optimized binaries both match OpenJDK 25.
    let unopt = assert_differential_parity_with_opts("OptVirtualAndEscape", OptConfig::disabled());
    let opt = assert_differential_parity_with_opts("OptVirtualAndEscape", OptConfig::all_enabled());
    if !optimizer_runs() {
        return;
    }

    assert!(opt.opt_stats.calls_devirtualized > 0, "{:?}", opt.opt_stats);
    assert!(opt.opt_stats.calls_inlined > 0, "{:?}", opt.opt_stats);
    assert!(
        opt.opt_stats.allocs_scalar_replaced > 0,
        "{:?}",
        opt.opt_stats
    );

    let loop_before = extract_func_ir(unopt.java_ir(), "computeMetricLoop");
    assert!(loop_before.contains("java.new"), "{loop_before}");
    assert!(
        loop_before.contains("java.invoke_interface"),
        "{loop_before}"
    );

    let loop_after = extract_func_ir(opt.java_ir(), "computeMetricLoop");
    assert!(
        !loop_after.contains("java.new"),
        "EA/SRA must eliminate Vec2 allocation inside computeMetricLoop:\n{loop_after}"
    );
    assert!(
        !loop_after.contains("java.invoke_interface"),
        "CHA + inlining must eliminate interface dispatch inside computeMetricLoop:\n{loop_after}"
    );
    assert!(
        !loop_after.contains("java.invoke_special"),
        "inlining must eliminate constructor and normSq calls inside computeMetricLoop:\n{loop_after}"
    );
}

#[test]
fn escape_follows_single_edges_and_stops_at_joins() {
    let opt = assert_differential_parity_with_opts("EscapeSingleEdge", OptConfig::all_enabled());
    if !optimizer_runs() {
        return;
    }

    // The inlined `make` passes its allocation to the return block along one edge.
    let single = extract_func_ir(opt.java_ir(), "singleReturn");
    assert!(!single.contains("java.new"), "{single}");
    assert!(!single.contains("java.invoke"), "{single}");

    // Each of these callees' returns meet at a block with two incoming edges.
    for func in ["twoFresh", "freshOrShared", "twoReturns"] {
        let joined = extract_func_ir(opt.java_ir(), func);
        assert!(
            !joined.contains("java.invoke"),
            "{func} must be fully inlined:\n{joined}"
        );
        assert!(
            joined.contains("java.new"),
            "{func} must keep its allocation:\n{joined}"
        );
    }
}

/// A comparison of an allocation with its alias through an inlined return folds whatever order
/// the walk visits the uses in. The use lists differ with the decision log on and off, and in
/// trust and trap builds.
#[test]
fn escape_comparison_does_not_depend_on_use_order() {
    use brolgac::ProofChecks;

    let with = |proof_checks| OptConfig {
        proof_checks,
        ..OptConfig::all_enabled()
    };
    for entry in ["EscapeCompareLogOrder", "EscapeCompareTrapOrder"] {
        let trust = assert_differential_parity_with_opts(entry, with(ProofChecks::Trust));
        let trap = assert_differential_parity_with_opts(entry, with(ProofChecks::Trap));
        if !optimizer_runs() {
            continue;
        }
        for (mode, opt) in [("trust", &trust), ("trap", &trap)] {
            let main = extract_func_ir(opt.java_ir(), &format!("{entry}__main"));
            assert!(!main.contains("java.new"), "{entry} {mode}:\n{main}");
        }
        assert_eq!(trust.opt_stats, trap.opt_stats, "{entry}");

        let (_workdir, binaries) = javac_with_stdlib(&[fixture(&format!("{entry}.java"))]);
        let decisions = |proof_checks| {
            brolgac::testing::optimizer_decisions(&binaries, entry, &with(proof_checks)).unwrap()
        };
        let logged = decisions(ProofChecks::Trust);
        assert!(
            !logged
                .iter()
                .any(|l| l.starts_with(&format!("escape {entry}.main"))),
            "{entry}: {logged:#?}"
        );
        assert_eq!(logged, decisions(ProofChecks::Trap), "{entry}");
    }
}

#[test]
fn opt_null_check_elimination_and_npe_soundness_snapshot() {
    let unopt = assert_differential_parity_with_opts("OptJSpecifyNullness", OptConfig::disabled());
    let opt =
        assert_differential_parity_with_opts("OptJSpecifyNullness", optimized_with_every_body());
    if !optimizer_runs() {
        return;
    }

    assert!(
        opt.opt_stats.null_checks_eliminated > 0,
        "{:?}",
        opt.opt_stats
    );

    // Dominating branch refinement (`if (a == null) ...`) proves `a` non-null on the fallthrough
    // path, while JVM `this` proves receiver accesses in `valueViaThis` non-null.
    let via_this_before = extract_func_ir(unopt.jrt_ir(), "valueViaThis");
    assert!(via_this_before.contains("\"checked\""), "{via_this_before}");
    let via_this_after = extract_func_ir(opt.jrt_ir(), "valueViaThis");
    assert!(
        !via_this_after.contains("\"checked\"") && via_this_after.contains("\"nonnull\""),
        "JVM `this` dereference must be proven nonnull:\n{via_this_after}"
    );

    let safe_after = extract_func_ir(opt.jrt_ir(), "safeNullable");
    assert!(
        safe_after.contains("\"nonnull\""),
        "branch-refined `a != null` dereference must be marked nonnull:\n{safe_after}"
    );

    // JSpecify annotations are never trusted as facts: parameters, fields, and virtual returns
    // keep their null checks so null values throw NPE instead of crashing.
    for fn_name in ["sumNonNull", "boundaryTarget", "callProducer", "readBox"] {
        let ir = extract_func_ir(opt.jrt_ir(), fn_name);
        assert!(
            ir.contains("\"checked\""),
            "unproven @NullMarked dereference in {fn_name} must retain its null check:\n{ir}"
        );
    }
}

/// A bounds check is removed only on a length test of the same SSA values. A local reassigned
/// on one side of a diamond after the copy the test read keeps its check; see
/// `BoundsCheckSlots.java`.
/// Covered ops inside `try` that the optimizer erases leave no exception check, and a handler
/// left with no predecessor is removed. Verification after each pass checks the rule; this test
/// checks that the fixture reaches each erasure.
#[test]
fn erased_ops_in_try_take_their_exception_checks_with_them() {
    assert_differential_parity_with_opts("CheckExceptionPlacement", OptConfig::disabled());
    let opt =
        assert_differential_parity_with_opts("CheckExceptionPlacement", OptConfig::all_enabled());
    if !optimizer_runs() {
        return;
    }
    for name in [
        "guardInTry",
        "guardAloneInBlock",
        "castInTry",
        "scalarInTry",
    ] {
        let ir = extract_func_ir(opt.java_ir(), &format!("CheckExceptionPlacement__{name}_"));
        assert!(
            !ir.contains("java.check_exception") && !ir.contains("java.catch_exception"),
            "{name} keeps an exception check or handler:\n{ir}"
        );
    }
    // `Object.<init>` is erased, and the allocation, which may throw `OutOfMemoryError`, keeps
    // the check right after it.
    let ir = extract_func_ir(opt.java_ir(), "CheckExceptionPlacement__newObjectInTry_");
    let ops: Vec<&str> = ir.lines().map(str::trim).collect();
    assert!(!ir.contains("java.invoke_special"), "{ir}");
    // An allocation in a handler outside any `try` is scalar-replaced, and its check goes too.
    let ir = extract_func_ir(
        opt.java_ir(),
        "CheckExceptionPlacement__newScalarInHandler_",
    );
    assert!(!ir.contains("java.new "), "{ir}");
    assert!(
        ops.windows(2)
            .any(|w| w[0].contains("java.new ") && w[1].starts_with("java.check_exception")),
        "{ir}"
    );
    assert!(opt.opt_stats.type_checks_eliminated > 0);
    assert!(opt.opt_stats.allocs_scalar_replaced > 0);
}

#[test]
fn bounds_checks_follow_values_not_slots() {
    assert_differential_parity_with_opts("BoundsCheckSlots", OptConfig::disabled());
    let opt = assert_differential_parity_with_opts("BoundsCheckSlots", optimized_with_every_body());
    if !optimizer_runs() {
        return;
    }
    let accesses = |name: &str| -> Vec<String> {
        extract_func_ir(opt.jrt_ir(), name)
            .lines()
            .filter(|l| l.contains("jrt.array_load") || l.contains("jrt.array_store"))
            .map(str::to_owned)
            .collect()
    };
    for name in [
        "staleArray",
        "staleIndex",
        "staleIncrement",
        "staleWrite",
        "staleNull",
        "bumpBeforeRead",
        "nestedStale",
    ] {
        // `checked` keeps both checks, `nonnull` keeps the bounds check.
        let found = accesses(name);
        assert!(
            found.iter().any(|l| !l.contains("\"inbounds\"")),
            "{name} must keep its bounds check: {found:#?}"
        );
    }
    for name in [
        "sameArray",
        "sameIndex",
        "countedLoop",
        "sameWrite",
        "nestedTested",
    ] {
        let found = accesses(name);
        assert!(
            !found.is_empty() && found.iter().all(|l| l.contains("\"inbounds\"")),
            "{name} must have its bounds check removed: {found:#?}"
        );
    }
}

#[test]
fn opt_bounds_and_type_check_elimination_snapshot() {
    let unopt = assert_differential_parity_with_opts("OptBoundsAndTypes", OptConfig::disabled());
    let opt =
        assert_differential_parity_with_opts("OptBoundsAndTypes", optimized_with_every_body());
    if !optimizer_runs() {
        return;
    }

    assert!(
        opt.opt_stats.bounds_checks_eliminated > 0,
        "{:?}",
        opt.opt_stats
    );
    assert!(
        opt.opt_stats.type_checks_eliminated > 0,
        "{:?}",
        opt.opt_stats
    );

    let fill_before = extract_func_ir(unopt.jrt_ir(), "fillAndSum");
    assert!(fill_before.contains("jrt.array_load"), "{fill_before}");
    assert!(fill_before.contains("\"checked\""), "{fill_before}");

    let fill_after = extract_func_ir(opt.jrt_ir(), "fillAndSum");
    assert!(
        fill_after.contains("\"inbounds\""),
        "counted loops must mark array accesses inbounds:\n{fill_after}"
    );
    assert!(
        !fill_after.contains("jrt.array_load")
            || !fill_after.contains("jrt.array_load int")
            || !fill_after.lines().any(|l| (l.contains("jrt.array_load")
                || l.contains("jrt.array_store"))
                && l.contains("\"checked\"")),
        "counted loop array accesses must not remain checked:\n{fill_after}"
    );

    let nocast_after = extract_func_ir(opt.jrt_ir(), "noCastNeeded");
    assert!(
        !nocast_after.contains("jrt.checkcast_class"),
        "dominating instanceof Leaf must eliminate redundant checkcast:\n{nocast_after}"
    );

    let exact_after = extract_func_ir(opt.jrt_ir(), "exactTypeChecks");
    assert!(
        !exact_after.contains("jrt.instanceof_class")
            && !exact_after.contains("jrt.checkcast_class"),
        "exact allocation type must fold instanceof and checkcast:\n{exact_after}"
    );
}

/// The class file for `Bad` in `InterfaceCastTrust`, which `javac` cannot produce. `up` casts
/// its `Derived` parameter to `Base` and `isOther` tests it against `Other`; each recurses once
/// per `depth`, so the inliner leaves it alone and the parameter's declared type is all the
/// optimizer knows. `run` and `runIsOther` pass them a `Both`, which implements neither `Derived`
/// nor `Base`. The verifier treats an interface as `Object`, so it accepts those calls.
fn interface_misuse_class() -> Vec<u8> {
    use ristretto_classfile::{
        ClassAccessFlags, ClassFile, ConstantPool, Method, MethodAccessFlags,
        attributes::{Attribute, Instruction},
    };
    let mut cp = ConstantPool::default();
    let this_class = cp.add_class("Bad").expect("constant pool");
    let super_class = cp.add_class("java/lang/Object").expect("constant pool");
    let code_name = cp.add_utf8("Code").expect("constant pool");
    let both = cp.add_class("Both").expect("constant pool");
    let base = cp.add_class("Base").expect("constant pool");
    let other = cp.add_class("Other").expect("constant pool");
    let bad = this_class;
    let both_init = cp
        .add_method_ref(both, "<init>", "()V")
        .expect("constant pool");
    let up = cp
        .add_method_ref(bad, "up", "(LDerived;I)Ljava/lang/Object;")
        .expect("constant pool");
    let is_other = cp
        .add_method_ref(bad, "isOther", "(LDerived;I)Z")
        .expect("constant pool");
    let mut method = |name: &str, descriptor: &str, max_stack: u16, code: Vec<Instruction>| {
        let name_index = cp.add_utf8(name).expect("constant pool");
        let descriptor_index = cp.add_utf8(descriptor).expect("constant pool");
        Method {
            access_flags: MethodAccessFlags::STATIC,
            name_index,
            descriptor_index,
            attributes: vec![Attribute::Code {
                name_index: code_name,
                max_stack,
                max_locals: 2,
                code,
                exception_table: Vec::new(),
                attributes: Vec::new(),
            }],
        }
    };
    // `if (depth > 0) return self(d, depth - 1); return <body>;`, with byte offsets: the test
    // at byte 1 branches to the body at byte 12.
    let recursive = |call: u16, body: [Instruction; 2], ret: Instruction| {
        vec![
            Instruction::Iload_1,
            Instruction::Ifle(11),
            Instruction::Aload_0,
            Instruction::Iload_1,
            Instruction::Iconst_1,
            Instruction::Isub,
            Instruction::Invokestatic(call),
            ret.clone(),
            Instruction::Aload_0,
            body[0].clone(),
            body[1].clone(),
        ]
    };
    let misuse = |call: u16, ret: Instruction| {
        vec![
            Instruction::New(both),
            Instruction::Dup,
            Instruction::Invokespecial(both_init),
            Instruction::Iconst_0,
            Instruction::Invokestatic(call),
            ret,
        ]
    };
    let methods = vec![
        method(
            "up",
            "(LDerived;I)Ljava/lang/Object;",
            3,
            recursive(
                up,
                [Instruction::Checkcast(base), Instruction::Areturn],
                Instruction::Areturn,
            ),
        ),
        method(
            "isOther",
            "(LDerived;I)Z",
            3,
            recursive(
                is_other,
                [Instruction::Instanceof(other), Instruction::Ireturn],
                Instruction::Ireturn,
            ),
        ),
        method(
            "run",
            "()Ljava/lang/Object;",
            4,
            misuse(up, Instruction::Areturn),
        ),
        method(
            "runIsOther",
            "()Z",
            4,
            misuse(is_other, Instruction::Ireturn),
        ),
    ];
    let class_file = ClassFile {
        constant_pool: cp,
        access_flags: ClassAccessFlags::SUPER,
        this_class,
        super_class,
        methods,
        ..ClassFile::default()
    };
    let mut bytes = Vec::new();
    class_file
        .to_bytes(&mut bytes)
        .expect("class file serializes");
    bytes
}

/// A cast or `instanceof` that rests only on a declared interface type is not folded, because a
/// class file that is not `javac` output can break that type. With the folds in place, the cast
/// returned the object and `instanceof` answered false, where OpenJDK throws and answers true.
#[test]
fn a_declared_interface_type_does_not_fold_a_cast_or_instanceof() {
    let workdir = javac_class_dir(&[fixture("InterfaceCastTrust.java")]);
    fs::write(workdir.path().join("Bad.class"), interface_misuse_class())
        .expect("Bad.class is writable");

    let (_, opt) = assert_class_dir_parity_in(
        workdir.path(),
        "InterfaceCastTrust",
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::Keep,
    );

    if optimizer_runs() {
        let up = extract_func_ir(opt.jrt_ir(), "Bad__up_");
        assert!(up.contains("jrt.checkcast"), "{up}");
        let is_other = extract_func_ir(opt.jrt_ir(), "Bad__isOther_");
        assert!(is_other.contains("jrt.instanceof"), "{is_other}");
    }
}

/// A class of straight-line methods, each `(access, name, descriptor, code)`, built by hand for
/// what `javac` cannot produce. `code` takes the constant pool and the class's own index.
fn hand_built_class(
    name: &str,
    access_flags: ristretto_classfile::ClassAccessFlags,
    methods: &[HandBuiltMethod<'_>],
) -> Vec<u8> {
    use ristretto_classfile::{ClassFile, ConstantPool, Method, attributes::Attribute};

    let mut cp = ConstantPool::default();
    let this_class = cp.add_class(name).expect("constant pool");
    let super_class = cp.add_class("java/lang/Object").expect("constant pool");
    let code_name = cp.add_utf8("Code").expect("constant pool");
    let methods = methods
        .iter()
        .map(|(access_flags, name, descriptor, code)| {
            let code = code(&mut cp, this_class);
            Method {
                access_flags: *access_flags,
                name_index: cp.add_utf8(name).expect("constant pool"),
                descriptor_index: cp.add_utf8(descriptor).expect("constant pool"),
                attributes: vec![Attribute::Code {
                    name_index: code_name,
                    max_stack: 1,
                    max_locals: 1,
                    code,
                    exception_table: Vec::new(),
                    attributes: Vec::new(),
                }],
            }
        })
        .collect();
    // An interface has a private method only from class file version 52.
    let class_file = ClassFile {
        version: ristretto_classfile::JAVA_25,
        constant_pool: cp,
        access_flags,
        this_class,
        super_class,
        methods,
        ..ClassFile::default()
    };
    let mut bytes = Vec::new();
    class_file
        .to_bytes(&mut bytes)
        .expect("class file serializes");
    bytes
}

type HandBuiltMethod<'a> = (
    ristretto_classfile::MethodAccessFlags,
    &'a str,
    &'a str,
    &'a dyn Fn(
        &mut ristretto_classfile::ConstantPool<'static>,
        u16,
    ) -> Vec<ristretto_classfile::attributes::Instruction>,
);

/// The `Bad` and `Special` of `InterfaceReceiverTrust`. `Bad` hands its `Object` parameter to a
/// method that declares `Greets`, and calls two `Object` methods on it through `Greets`.
/// `Special.call` runs `invokespecial` on its parameter for a private method of its own. The
/// verifier treats an interface as `Object`, so it accepts all of these.
fn interface_receiver_classes() -> [(&'static str, Vec<u8>); 2] {
    use ristretto_classfile::{ClassAccessFlags, MethodAccessFlags, attributes::Instruction};

    let bad = hand_built_class(
        "Bad",
        ClassAccessFlags::SUPER,
        &[
            (
                MethodAccessFlags::STATIC,
                "pass",
                "(Ljava/lang/Object;)I",
                &|cp, _| {
                    let main = cp
                        .add_class("InterfaceReceiverTrust")
                        .expect("constant pool");
                    let takes = cp
                        .add_method_ref(main, "takes", "(LGreets;)I")
                        .expect("constant pool");
                    vec![
                        Instruction::Aload_0,
                        Instruction::Invokestatic(takes),
                        Instruction::Ireturn,
                    ]
                },
            ),
            (
                MethodAccessFlags::STATIC,
                "classOf",
                "(Ljava/lang/Object;)Ljava/lang/Object;",
                &|cp, _| {
                    let greets = cp.add_class("Greets").expect("constant pool");
                    let get_class = cp
                        .add_interface_method_ref(greets, "getClass", "()Ljava/lang/Class;")
                        .expect("constant pool");
                    vec![
                        Instruction::Aload_0,
                        Instruction::Invokeinterface(get_class, 1),
                        Instruction::Areturn,
                    ]
                },
            ),
            (
                MethodAccessFlags::STATIC,
                "text",
                "(Ljava/lang/Object;)Ljava/lang/String;",
                &|cp, _| {
                    let greets = cp.add_class("Greets").expect("constant pool");
                    let to_string = cp
                        .add_interface_method_ref(greets, "toString", "()Ljava/lang/String;")
                        .expect("constant pool");
                    vec![
                        Instruction::Aload_0,
                        Instruction::Invokeinterface(to_string, 1),
                        Instruction::Areturn,
                    ]
                },
            ),
        ],
    );
    let special = hand_built_class(
        "Special",
        ClassAccessFlags::INTERFACE | ClassAccessFlags::ABSTRACT,
        &[
            (MethodAccessFlags::PRIVATE, "secret", "()I", &|_, _| {
                vec![Instruction::Iconst_5, Instruction::Ireturn]
            }),
            (
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                "call",
                "(Ljava/lang/Object;)I",
                &|cp, this_class| {
                    let secret = cp
                        .add_interface_method_ref(this_class, "secret", "()I")
                        .expect("constant pool");
                    vec![
                        Instruction::Aload_0,
                        Instruction::Invokespecial(secret),
                        Instruction::Ireturn,
                    ]
                },
            ),
        ],
    );
    [("Bad", bad), ("Special", special)]
}

/// A receiver is not taken to implement an interface because a parameter, or the instruction's
/// owner, says so. Each call that gets an unrelated object throws what OpenJDK throws.
#[test]
fn an_unrelated_object_where_an_interface_is_declared_throws_like_openjdk() {
    let workdir = javac_class_dir(&[fixture("InterfaceReceiverTrust.java")]);
    for (name, bytes) in interface_receiver_classes() {
        fs::write(workdir.path().join(format!("{name}.class")), bytes)
            .expect("the class file is writable");
    }
    let (_, opt) = assert_class_dir_parity_in(
        workdir.path(),
        "InterfaceReceiverTrust",
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::KeepWithEveryBody,
    );
    if optimizer_runs() {
        // `Impl` is the one implementer, so the call is direct and the check comes with it.
        let takes = extract_func_ir(opt.jrt_ir(), "InterfaceReceiverTrust__takes_");
        assert!(takes.contains("jrt.check_receiver"), "{takes}");
        assert!(!takes.contains("jrt.itable_call"), "{takes}");
    }
}

#[test]
fn a_receiver_that_lost_its_interface_throws_like_openjdk() {
    assert_staged_fixture_parity_all_modes("SkewedReceiver", "SkewedReceiver");
}

/// The one implementer left has the receiver's own layout, so a direct call to it would run and
/// print a wrong answer.
#[test]
fn a_skewed_receiver_does_not_get_the_remaining_implementers_method() {
    assert_staged_fixture_parity_all_modes("SkewedSameShape", "SkewedSameShape");
}

/// The one implementer left is inlined behind a null check, and the receiver check stays ahead
/// of its body.
#[test]
fn an_inlined_call_still_checks_a_skewed_receiver() {
    let root = fixtures_dir().join("staged").join("SkewedInlinedReceiver");
    let stages: Vec<Vec<PathBuf>> = ["stage1", "stage2"]
        .iter()
        .map(|stage| {
            let mut sources = Vec::new();
            collect_files_with_ext(&root.join(stage), "java", &mut sources);
            sources.sort();
            sources
        })
        .collect();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&stages, workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), "SkewedInlinedReceiver", &[], None);
    if !optimizer_runs() {
        return;
    }
    let (_, opt) = assert_class_dir_parity_in(
        workdir.path(),
        "SkewedInlinedReceiver",
        &[Invocation::default()],
        Default::default(),
        None,
        IrText::Keep,
    );
    let through = extract_func_ir(opt.jrt_ir(), "SkewedInlinedReceiver__through_");
    assert!(through.contains("jrt.check_receiver"), "{through}");
    assert!(through.contains("jrt.null_check"), "{through}");
    assert!(!through.contains("jrt.call "), "{through}");
}

/// A null receiver of an inlined call throws where the call was, whatever ran before it.
#[test]
fn inlined_calls_on_null_receivers_throw_like_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_ir("InlinedNullReceivers");
    if !optimizer_runs() {
        return;
    }
    for wrapper in [
        "branchInLoop",
        "nextIteration",
        "afterLoad",
        "afterCall",
        "callAsArgument",
    ] {
        let symbol = format!("InlinedNullReceivers__{wrapper}_");
        let ir = extract_func_ir(opt.java_ir(), &symbol);
        assert!(ir.contains("java.null_check"), "{wrapper}\n{ir}");
        assert!(!ir.contains("java.invoke_special"), "{wrapper}\n{ir}");
    }
}

/// With two implementers left the call dispatches through the itable, which misses.
#[test]
fn a_skewed_receiver_of_an_interface_with_two_implementers_throws_like_openjdk() {
    assert_staged_fixture_parity_all_modes("SkewedTwoImplementers", "SkewedTwoImplementers");
}

/// An interface call misses its itable slot when the receiver's table holds another interface
/// there, ends before it, or no table holds the interface, and each miss throws like OpenJDK.
#[test]
fn an_itable_slot_miss_throws_like_openjdk() {
    assert_staged_fixture_parity_all_modes("ItableSlotMisses", "ItableSlotMisses");
}

/// Default, private and `Object` methods, method references, array stores, `instanceof`, a
/// comparator the library calls, and the order of the arguments, the null check and the
/// receiver check.
#[test]
fn every_use_of_a_skewed_interface_receiver_matches_openjdk() {
    assert_staged_fixture_parity_all_modes("SkewedInterfaceUses", "SkewedInterfaceUses");
}

/// In a program that tracks monitors, a failed receiver check inside a synchronized method or
/// block throws the JVM's error and releases the monitor.
#[test]
fn a_skewed_receiver_inside_synchronized_code_throws_and_releases_the_monitor() {
    assert_staged_fixture_parity_all_modes("SyncSkewedReceiver", "SyncSkewedReceiver");
}

/// An initializer whose array store the JVM refuses is not run early as one that cannot throw.
#[test]
fn a_class_initializer_that_stores_a_skewed_value_fails_on_first_use() {
    assert_staged_fixture_parity_all_modes("SkewedInitializer", "SkewedInitializer");
}

/// A parameter of interface type that is a call receiver keeps its null check, although every
/// caller passes a lambda or a method reference. The check is read off the call on `source`
/// itself, because `lookup` has other checked operations.
#[test]
fn an_interface_parameter_used_as_a_receiver_keeps_its_null_check() {
    let (_, opt) = assert_fixture_parity_keeping_ir("InterfaceParameterNullCheck");
    if !optimizer_runs() {
        return;
    }
    let lookup = extract_func_ir(opt.jrt_ir(), "InterfaceParameterNullCheck__lookup__");
    assert!(
        lookup.lines().any(|l| l.contains("jrt.itable_call")
            && l.contains("jmeta_java_util_function_Function")
            && l.contains("\"checked\"")),
        "the call on `source` must keep its null check:\n{lookup}"
    );
}

#[test]
fn a_receiver_whose_implementers_need_many_id_ranges_is_checked_by_the_runtime() {
    let (_, opt) = assert_fixture_parity_keeping_ir("InterfaceReceiverRanges");
    if !optimizer_runs() {
        return;
    }
    let ir = opt.jrt_ir();
    assert!(
        ir.contains(r#""jmeta_InterfaceReceiverRanges_24I"builtin.vec []"#),
        "the check has no inline range\n{ir}"
    );
}

/// The optimizer proves the arrays' types, so the unoptimized build is the one that checks them.
#[test]
fn arrays_pass_the_receiver_check_of_cloneable_and_serializable() {
    let (unopt, _) = assert_fixture_parity_keeping_ir("InterfaceReceiverArrays");
    let ir = unopt.jrt_ir();
    for meta in ["jmeta_java_lang_Cloneable", "jmeta_java_io_Serializable"] {
        assert!(
            ir.lines()
                .any(|l| l.contains("jrt.check_receiver") && l.contains(meta)),
            "no run-time check of {meta}\n{ir}"
        );
    }
}

#[test]
fn opt_type_fact_merge_removes_safe_and_keeps_unsafe_checks() {
    let opt = assert_differential_parity_with_opts("TypeFactMerge", optimized_with_every_body());
    let _trap = assert_differential_parity_with_opts(
        "TypeFactMerge",
        OptConfig {
            proof_checks: ProofChecks::Trap,
            ..OptConfig::all_enabled()
        },
    );
    if !optimizer_runs() {
        return;
    }

    fn ref_stores(ir: &str) -> Vec<&str> {
        ir.lines()
            .filter(|l| l.contains("jrt.array_store") && l.contains("\"ref\""))
            .collect()
    }

    let box_arr = extract_func_ir(opt.jrt_ir(), "boxIntoIntegerArray");
    let box_stores = ref_stores(box_arr);
    assert!(
        !box_stores.is_empty() && box_stores.iter().all(|l| l.contains("\"untyped\"")),
        "inlined Integer.valueOf stores into Integer[] must be store-safe:\n{box_arr}"
    );

    let box_cast = extract_func_ir(opt.jrt_ir(), "boxCastToInteger");
    assert!(
        !box_cast.contains("jrt.checkcast_class"),
        "inlined Integer.valueOf cast to Integer must be eliminated:\n{box_cast}"
    );

    let same_exact = extract_func_ir(opt.jrt_ir(), "sameExactClass");
    let same_stores = ref_stores(same_exact);
    assert!(
        !same_exact.contains("jrt.checkcast_class")
            && !same_exact.contains("jrt.instanceof_class")
            && !same_stores.is_empty()
            && same_stores.iter().all(|l| l.contains("\"untyped\"")),
        "same exact class across branches must eliminate cast, instanceof, and store check:\n{same_exact}"
    );

    let common_super = extract_func_ir(opt.jrt_ir(), "commonSuperclass");
    let common_stores = ref_stores(common_super);
    assert!(
        !common_super.contains("jrt.checkcast_class")
            && !common_super.contains("jrt.instanceof_class")
            && !common_stores.is_empty()
            && common_stores.iter().all(|l| l.contains("\"untyped\"")),
        "common superclass across branches must eliminate cast, instanceof, and store check:\n{common_super}"
    );

    let disagree_cast = extract_func_ir(opt.jrt_ir(), "disagreeEdgesCast");
    assert!(
        disagree_cast.contains("jrt.checkcast_class"),
        "disagreeing branch types must keep checkcast:\n{disagree_cast}"
    );

    let disagree_store = extract_func_ir(opt.jrt_ir(), "disagreeEdgesStore");
    let disagree_stores = ref_stores(disagree_store);
    assert!(
        disagree_stores
            .iter()
            .any(|l| l.contains("\"typechecked\"")),
        "disagreeing branch types must keep array store check:\n{disagree_store}"
    );

    let null_io = extract_func_ir(opt.jrt_ir(), "nullEdgeInstanceOf");
    assert!(
        null_io.contains("jrt.instanceof_class"),
        "null on one branch must keep instanceof:\n{null_io}"
    );

    let null_cast = extract_func_ir(opt.jrt_ir(), "nullEdgeCast");
    assert!(
        null_cast.contains("jrt.checkcast_class"),
        "null on one branch must keep checkcast:\n{null_cast}"
    );

    let loop_cast = extract_func_ir(opt.jrt_ir(), "loopCarriedCast");
    assert!(
        loop_cast.contains("jrt.checkcast_class"),
        "loop-carried value must keep checkcast:\n{loop_cast}"
    );

    let loop_store = extract_func_ir(opt.jrt_ir(), "loopCarriedStore");
    let loop_stores = ref_stores(loop_store);
    assert!(
        loop_stores.iter().any(|l| l.contains("\"typechecked\"")),
        "loop-carried value must keep array store check:\n{loop_store}"
    );
}

#[test]
fn inline_casts_and_alloc_matches_openjdk() {
    let unopt = assert_differential_parity_with_opts("InlineCastsAndAlloc", OptConfig::disabled());
    let opt = assert_differential_parity_with_opts("InlineCastsAndAlloc", OptConfig::all_enabled());

    for artifacts in [&unopt, &opt] {
        assert!(
            artifacts.jrt_ir().contains("jrt.alloc_object"),
            "{}",
            artifacts.jrt_ir()
        );
        assert!(
            artifacts.jrt_ir().contains("jrt.instanceof_class"),
            "{}",
            artifacts.jrt_ir()
        );
        assert!(
            artifacts.jrt_ir().contains("jrt.checkcast_class"),
            "{}",
            artifacts.jrt_ir()
        );
        assert!(
            artifacts.jrt_ir().contains("jrt.instanceof_iface"),
            "{}",
            artifacts.jrt_ir()
        );
        assert!(
            artifacts.jrt_ir().contains("jrt.checkcast_iface"),
            "{}",
            artifacts.jrt_ir()
        );
    }

    let fixtures = workspace_root().join("tests").join("fixtures");
    assert_jit_cli_parity(
        &[fixtures.join("InlineCastsAndAlloc.java")],
        "InlineCastsAndAlloc",
        &[],
    );
}

#[test]
fn inline_array_alloc_matches_openjdk() {
    let unopt = assert_differential_parity_with_opts("InlineArrayAlloc", OptConfig::disabled());
    let opt = assert_differential_parity_with_opts("InlineArrayAlloc", OptConfig::all_enabled());

    for artifacts in [&unopt, &opt] {
        assert!(
            artifacts
                .jrt_ir()
                .contains("jrt.alloc_array builtin.string \"jmeta__5bB\"[")
                && artifacts
                    .jrt_ir()
                    .contains("] elem_size builtin.integer <1: ui32>"),
            "{}",
            artifacts.jrt_ir()
        );
        assert!(
            artifacts
                .jrt_ir()
                .contains("jrt.alloc_array builtin.string \"jmeta__5bLArrayElem_3b\"[")
                && artifacts
                    .jrt_ir()
                    .contains("] elem_size builtin.integer <8: ui32>"),
            "{}",
            artifacts.jrt_ir()
        );
    }

    let fixtures = workspace_root().join("tests").join("fixtures");
    assert_jit_cli_parity(
        &[fixtures.join("InlineArrayAlloc.java")],
        "InlineArrayAlloc",
        &[],
    );
}

/// Runs the fixture in `tests/fixtures/staged/<name>/`, whose `stage1` sources are compiled
/// first and whose `stage2` sources are then compiled over them, in all three modes.
fn assert_staged_fixture_parity_all_modes(name: &str, entry: &str) {
    let root = fixtures_dir().join("staged").join(name);
    let stages: Vec<Vec<PathBuf>> = ["stage1", "stage2", "stage3"]
        .iter()
        .filter(|stage| *stage != &"stage3" || root.join(stage).is_dir())
        .map(|stage| {
            let mut sources = Vec::new();
            collect_files_with_ext(&root.join(stage), "java", &mut sources);
            sources.sort();
            sources
        })
        .collect();
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(&stages, workdir.path());
    assert_class_dir_parity_all_modes(workdir.path(), entry, &[], None);
}

/// `super.hashCode()` and its like, compiled when no superclass declared the method, run the
/// override a superclass has gained since, and `Object`'s once a superclass has lost it. One
/// that selects a method made abstract since throws `AbstractMethodError` when it runs.
#[test]
fn super_calls_run_the_override_added_after_compilation() {
    assert_staged_fixture_parity_all_modes("SuperOfObject", "SuperOfObject");
}

#[test]
fn member_resolution_through_supertypes_matches_openjdk() {
    assert_fixture_parity_all_modes("MemberResolution", &[]);
}

#[test]
fn field_lookup_order_after_separate_compilation_matches_openjdk() {
    assert_staged_fixture_parity_all_modes("FieldLookupOrder", "FieldLookupOrder");
}

/// Classes compiled against an earlier shape of their supertypes: interface methods added, a
/// default removed or now in conflict, an override that is not public. Each call that selects
/// no method throws the JVM's linkage error at the call, with HotSpot's message and frames.
#[test]
fn empty_table_entries_throw_linkage_errors_like_openjdk() {
    assert_staged_fixture_parity_all_modes("EmptySlots", "EmptySlots");
}

/// Selection per receiver class and resolved method where package-private methods split what
/// one slot would hold, the order of the access and abstract checks, `new` of a class that
/// became abstract or an interface, and a conflict message over shared superinterfaces.
#[test]
fn slot_selection_after_separate_compilation_matches_openjdk() {
    assert_staged_fixture_parity_all_modes("SlotSelection", "SlotSelection");
}

/// Callers compiled before a class became an interface or the reverse, and before methods and
/// fields changed between static and instance. Each such instruction throws the JVM's
/// `IncompatibleClassChangeError` when it runs, after its operands are evaluated and before any
/// class is initialized.
#[test]
fn changed_member_kinds_throw_like_openjdk() {
    assert_staged_fixture_parity_all_modes("ChangedMembers", "ChangedMembers");
}

#[test]
fn unused_classes_with_a_wrong_supertype_match_openjdk() {
    assert_staged_fixture_parity_all_modes("UnusedStaleClasses", "UnusedStaleClasses");
}

/// A program carries classes whose supertypes are not on the class path and never uses them,
/// beside used classes that lack only an interface this class library does not have.
#[test]
fn unused_classes_with_a_missing_supertype_match_openjdk() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    let source = fixtures_dir().join("findings/UnusedOrphanClasses.java");
    compile_java_stages(&[vec![source]], workdir.path());
    for entry in fs::read_dir(workdir.path()).expect("class folder") {
        let entry = entry.expect("class file");
        if entry.file_name().to_string_lossy().starts_with("Gone") {
            fs::remove_file(entry.path()).expect("remove class");
        }
    }
    assert_class_dir_parity_all_modes(workdir.path(), "UnusedOrphanClasses", &[], None);
}

#[test]
fn absent_types_that_are_never_tested_match_openjdk() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    let source = fixtures_dir().join("findings/AbsentTypeUses.java");
    compile_java_stages(&[vec![source]], workdir.path());
    fs::remove_file(workdir.path().join("Gone.class")).expect("remove class");
    assert_class_dir_parity_all_modes(workdir.path(), "AbsentTypeUses", &[], None);
}

#[test]
fn monitors_null_check_only_match_openjdk() {
    let (unopt, _opt) = assert_fixture_parity_keeping_ir("Monitors");
    assert!(
        unopt.java_ir().contains("java.monitor_enter")
            && unopt.java_ir().contains("java.monitor_exit"),
        "{}",
        unopt.java_ir()
    );
    assert!(
        unopt.jrt_ir().contains("jrt.null_check"),
        "{}",
        unopt.jrt_ir()
    );
}

#[test]
fn load_elimination_matches_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_ir("LoadElimination");
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.loads_eliminated > 0, "{:?}", opt.opt_stats);
    assert!(opt.opt_stats.loads_hoisted > 0, "{:?}", opt.opt_stats);

    // `fixed` is written only by constructors on `this`, so its three loads around a call merge
    // into one. The load of `moving` after the store to it reads the stored value.
    let stable = extract_func_ir(opt.java_ir(), "stableFieldAcrossCalls");
    assert_eq!(stable.matches("\"fixed\"").count(), 1, "{stable}");
    assert_eq!(stable.matches("\"moving\"").count(), 2, "{stable}");
}

#[test]
fn array_store_checks_are_elided_only_where_proven() {
    let opt = assert_differential_parity_with_opts("ArrayStores", optimized_with_every_body());
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.store_checks_elided > 0, "{:?}", opt.opt_stats);

    // `Square` is final, so a `Square[]` holds exactly `Square`s and a `Square` always fits.
    let fill = extract_func_ir(opt.jrt_ir(), "_fill_");
    assert!(fill.contains("\"untyped\""), "{fill}");
    assert!(!fill.contains("\"typechecked\""), "{fill}");

    // An `Object[]` parameter may be any reference array, so its stores keep the check.
    let store = extract_func_ir(opt.jrt_ir(), "_store_");
    assert!(store.contains("\"typechecked\""), "{store}");
}

/// Runs of class tests load the class id once, and the first matching case still wins.
#[test]
fn class_switches_with_nested_guards_match_openjdk() {
    assert_fixture_parity_all_modes("ClassSwitchNestedGuards", &[]);
}

#[test]
fn class_switches_match_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_ir("ClassSwitch");
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.class_switches > 0, "{:?}", opt.opt_stats);
    for name in [
        "_hierarchy_",
        "_withNull_",
        "_guarded_",
        "_chain_",
        "_chainValue_",
    ] {
        let ir = extract_func_ir(opt.jrt_ir(), name);
        assert!(ir.contains("jrt.class_switch"), "{name}: {ir}");
    }
}

#[test]
fn null_to_string_matches_openjdk() {
    assert_fixture_parity_all_modes("NullToString", &[]);
}

#[test]
fn nonnull_returns_match_openjdk() {
    assert_fixture_parity_all_modes("NonnullReturns", &[]);
}

#[test]
fn nonnull_inference_matches_openjdk() {
    assert_fixture_parity_all_modes("NonnullInference", &[]);
}

/// Inference proves a method through the methods it calls, declines a method that can return
/// null, and declines recursion, whose call to itself it has not yet proven when it reads it.
#[test]
fn inference_proves_through_calls_and_declines_null_paths_and_cycles() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "NonnullInference";
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("NonnullInference.java")]);
    let outcome =
        brolgac::testing::nonnull_return_outcome(&binaries, entry, &OptConfig::all_enabled())
            .unwrap();
    let mut failures = Vec::new();
    for (owner, name, desc) in [
        (entry, "fresh", "(I)Ljava/lang/StringBuilder;"),
        (entry, "described", "(I)Ljava/lang/StringBuilder;"),
        (entry, "pick", "(Z)Ljava/lang/Object;"),
        (entry, "fail", "(Ljava/lang/String;)Ljava/lang/String;"),
        ("NonnullInference$Square", "name", "()Ljava/lang/String;"),
        ("NonnullInference$Base", "label", "()Ljava/lang/String;"),
    ] {
        let f = mangle_method_symbol(owner, name, desc);
        if !outcome.proven.contains(&f) {
            failures.push(format!(
                "{f} is not proven, at {:?}",
                outcome.unproven.get(&f)
            ));
        }
    }
    for (owner, name, desc) in [
        (entry, "maybe", "(Z)Ljava/lang/String;"),
        (entry, "countdown", "(I)Ljava/lang/String;"),
        (entry, "show", "(Ljava/lang/Object;)Ljava/lang/String;"),
        ("NonnullInference$Hole", "name", "()Ljava/lang/String;"),
        ("NonnullInference$Derived", "label", "()Ljava/lang/String;"),
        ("NonnullInference$A", "m", "()Ljava/lang/String;"),
        ("NonnullInference$J", "m", "()Ljava/lang/String;"),
    ] {
        let f = mangle_method_symbol(owner, name, desc);
        if !outcome.unproven.contains_key(&f) {
            failures.push(format!("{f} must not be proven"));
        }
    }
    assert!(failures.is_empty(), "{failures:#?}");
}

#[test]
fn nonnull_slots_match_openjdk() {
    assert_fixture_parity_all_modes("NonnullSlots", &[]);
}

/// A local slot is non-null where control joins only when every predecessor leaves a non-null
/// value in it. A store of null before a throwing call reaches the handler, and a store inside a
/// loop is declined rather than guessed. Without inlining, the store and the throwing call share a
/// block, so the handler's predecessor is the block that stored.
#[test]
fn slot_facts_prove_joins_and_decline_null_paths_and_loops() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "NonnullSlots";
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("NonnullSlots.java")]);
    let sym = |name: &str, desc: &str| mangle_method_symbol(entry, name, desc);
    let mut failures = Vec::new();
    for inline in [true, false] {
        let config = OptConfig {
            inline,
            ..OptConfig::all_enabled()
        };
        let outcome = brolgac::testing::nonnull_return_outcome(&binaries, entry, &config).unwrap();
        for name in ["bothStoreNonnull", "handlerSeesNonnull"] {
            let f = sym(name, "(Z)Ljava/lang/String;");
            if !outcome.proven.contains(&f) {
                failures.push(format!(
                    "inline {inline}: {f} is not proven, at {:?}",
                    outcome.unproven.get(&f)
                ));
            }
        }
        for (name, desc) in [
            ("oneStoresNull", "(Z)Ljava/lang/String;"),
            ("handlerSeesNull", "(Z)Ljava/lang/String;"),
            ("afterLoop", "(I)Ljava/lang/String;"),
        ] {
            let f = sym(name, desc);
            if !outcome.unproven.contains_key(&f) {
                failures.push(format!("inline {inline}: {f} must not be proven"));
            }
        }
    }
    assert!(failures.is_empty(), "{failures:#?}");
}

/// The library methods that stood on the hand list of non-null returns until the null-check pass
/// proved the fact itself. Each must still be proven, or its callers lose the fact.
#[test]
fn library_methods_once_listed_are_proven_nonnull_returning() {
    use brolga_frontend::mangle_method_symbol;

    let must_prove = [
        ("java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;"),
        ("java/lang/Long", "valueOf", "(J)Ljava/lang/Long;"),
        ("java/lang/Float", "valueOf", "(F)Ljava/lang/Float;"),
        ("java/lang/Double", "valueOf", "(D)Ljava/lang/Double;"),
        (
            "java/util/Optional",
            "of",
            "(Ljava/lang/Object;)Ljava/util/Optional;",
        ),
        (
            "java/util/Optional",
            "or",
            "(Ljava/util/function/Supplier;)Ljava/util/Optional;",
        ),
        (
            "java/util/Set",
            "of",
            "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Set;",
        ),
        (
            "java/lang/String",
            "chars",
            "()Ljava/util/stream/IntStream;",
        ),
        (
            "java/util/Arrays",
            "stream",
            "([Ljava/lang/Object;)Ljava/util/stream/Stream;",
        ),
        (
            "java/lang/String",
            "toLowerCase",
            "(Ljava/util/Locale;)Ljava/lang/String;",
        ),
    ];
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("NonnullReturns.java")]);
    let outcome = brolgac::testing::nonnull_return_outcome(
        &binaries,
        "NonnullReturns",
        &OptConfig::all_enabled(),
    )
    .unwrap();
    let failures: Vec<String> = must_prove
        .iter()
        .map(|&(owner, name, desc)| mangle_method_symbol(owner, name, desc))
        .filter(|sym| !outcome.proven.contains(sym))
        .map(|sym| match outcome.unproven.get(&sym) {
            Some(at) => format!("{sym}: could not prove the return at {at}"),
            None => format!("{sym}: not compiled"),
        })
        .collect();
    assert!(failures.is_empty(), "{failures:#?}");
}

/// A function marked non-null-returning that returns null aborts, naming the method, with proof
/// checks trapping: through its own return check when it stays a call, and through the check the
/// inliner leaves at its returns when it is inlined.
#[test]
fn wrong_nonnull_return_aborts_and_names_the_method() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "NonnullInference";
    let maybe = mangle_method_symbol(entry, "maybe", "(Z)Ljava/lang/String;");
    let (workdir, binaries) = javac_with_stdlib(&[fixture("NonnullInference.java")]);
    let exe = workdir.path().join(entry);
    for inline in [false, true] {
        let compiled = brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks: brolgac::ProofChecks::Trap,
                inline,
                keep_ir_text: true,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                nonnull_returns: &[maybe.as_str()],
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed");
        let java_ir = compiled.java_ir();
        assert_eq!(
            java_ir.contains("java.nonnull_return_check"),
            inline,
            "inline {inline}: {java_ir}"
        );
        let out = Command::new(&exe).test_output(entry);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "inline {inline}: {out:?}"
        );
        assert!(
            stderr.contains(&format!(
                "brolgac: {maybe} returned null, which the optimizer proved it never does"
            )),
            "inline {inline}: {stderr}"
        );
    }
}

/// A static field wrongly treated as a singleton field aborts at the read with proof checks
/// trapping, naming the field. Trusting the same fact prints a wrong answer, so the fact reaches
/// the program.
#[test]
fn wrong_singleton_field_aborts_and_names_the_field() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_field_symbol;

    let entry = "SingletonFieldTrap";
    let field = mangle_field_symbol(entry, "unset", "Ljava/lang/Runnable;");
    let (workdir, binaries) = javac_with_stdlib(&[fixture("SingletonFieldTrap.java")]);
    let exe = workdir.path().join(entry);
    let compile = |proof_checks| {
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                singleton_fields: &[(field.as_str(), "unset", entry)],
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed");
        Command::new(&exe).test_output(entry)
    };

    let trusted = compile(brolgac::ProofChecks::Trust);
    assert!(trusted.status.success(), "{trusted:?}");
    assert_eq!(String::from_utf8_lossy(&trusted.stdout), "set\n");

    let trapped = compile(brolgac::ProofChecks::Trap);
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{trapped:?}");
    assert!(
        stderr.contains(&format!(
            "brolgac: {field} held null, which the optimizer proved it never does"
        )),
        "{stderr}"
    );
}

/// A call on a field that only ever gets one class of object goes straight to that class's
/// method, and a type test of it folds. A field that any store, or the runtime, gives another
/// value keeps its dispatch.
#[test]
fn a_field_holding_one_class_devirtualizes_its_calls_and_folds_its_type_tests() {
    let entry = "ExactFields";
    let (unopt, opt) = assert_fixture_parity_keeping_ir(entry);
    assert_eq!(unopt.opt_stats.exact_fields, 0);
    if !optimizer_runs() {
        return;
    }
    let ir = opt.java_ir();
    let devirtualized = |kind: &str, owner: &str, method: &str, result: &str| {
        ir.contains(&format!(
            "java.dispatch_call \"{kind}\" \"{entry}${owner}\" \"{method}\" \"(){result}\""
        ))
    };
    let string = "Ljava/lang/String;";
    for method in ["kept", "late", "fixed"] {
        assert!(
            devirtualized("virtual", "Animal", method, string),
            "{method}"
        );
    }
    assert!(devirtualized("interface", "Sound", "say", string));
    for method in [
        "mixed", "passed", "copied", "replaced", "byLambda", "byInner",
    ] {
        assert!(
            !devirtualized("virtual", "Animal", method, string),
            "{method}"
        );
    }
    // Both `println`s stay dispatched on the streams the runtime can replace.
    assert!(
        !ir.contains(
            "\"java/io/PrintStream\" \"println\" \"(Ljava/lang/String;)V\" \"java/io/PrintStream\""
        ),
        "a stream field got a fact"
    );

    let body = |method: &str| {
        extract_func_ir(
            ir,
            &brolga_frontend::mangle_method_symbol(entry, method, &format!("(){string}")),
        )
    };
    let kept = body("keptChecks");
    assert!(!kept.contains("= java.instanceof "), "{kept}");
    assert!(!kept.contains("= java.checkcast "), "{kept}");
    for method in ["lateChecks", "mixedChecks"] {
        let body = body(method);
        assert!(body.contains("= java.instanceof "), "{body}");
    }
    assert!(!body("soundCall").contains("java.check_receiver"));
    // `keptPet`, `sound`, `latePet`, `fixedPet` and `source`, at least.
    assert!(opt.opt_stats.exact_fields >= 5, "{:#?}", opt.opt_stats);
}

/// A field wrongly given one class aborts with proof checks trapping, at a devirtualized call,
/// a folded `instanceof` and a removed cast. Trusting the same fact prints a wrong answer, so
/// the fact reaches the program.
#[test]
fn a_wrong_field_class_aborts_at_the_call_the_test_and_the_cast() {
    use std::os::unix::process::ExitStatusExt;

    let entry = "ExactFieldTrap";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("ExactFieldTrap.java")]);
    let exe = workdir.path().join(entry);
    let compile = |proof_checks| {
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                exact_fields: &[(
                    "ExactFieldTrap$Box",
                    "shape",
                    "LExactFieldTrap$Shape;",
                    "ExactFieldTrap$Square",
                )],
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed")
    };
    let run = |arg: &str| Command::new(&exe).arg(arg).test_output(entry);

    compile(brolgac::ProofChecks::Trust);
    for (arg, wrong) in [
        ("call", "square\n"),
        ("test", "false\n"),
        ("cast", "false\n"),
    ] {
        let out = run(arg);
        assert!(out.status.success(), "{arg}: {out:?}");
        assert_eq!(String::from_utf8_lossy(&out.stdout), wrong, "{arg}");
    }

    compile(brolgac::ProofChecks::Trap);
    for (arg, message) in [
        ("call", "a call the optimizer devirtualized in"),
        (
            "test",
            "an instanceof check the optimizer folded gave the wrong result",
        ),
        ("cast", "a cast check the optimizer removed failed"),
    ] {
        let out = run(arg);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(out.status.signal(), Some(libc::SIGABRT), "{arg}: {out:?}");
        assert!(stderr.contains(message), "{arg}: {stderr}");
    }
}

/// A class wrongly treated as ready, whose guard the compiler then erases, aborts at its first
/// use when proof checks trap, naming the function and the class. Trusting the same fact reads
/// the static before its initializer ran, so the fact reaches the program.
#[test]
fn erased_class_initialization_guard_aborts_and_names_the_class() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "ClassInitGuardTrap";
    let late = "ClassInitGuardTrap$Late";
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    let guard_of_late = format!("java.init_class builtin.string \"{late}\"");
    let (workdir, binaries) = javac_with_stdlib(&[fixture("ClassInitGuardTrap.java")]);
    let exe = workdir.path().join(entry);
    let compile = |proof_checks, ready_classes: &[&str]| {
        let compiled = brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                keep_ir_text: true,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                ready_classes,
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed");
        (
            compiled.java_ir().to_owned(),
            Command::new(&exe).test_output(entry),
        )
    };

    let (ir, honest) = compile(brolgac::ProofChecks::Trap, &[]);
    assert!(honest.status.success(), "{honest:?}");
    assert_eq!(
        String::from_utf8_lossy(&honest.stdout),
        "Late initialized\n7\n"
    );
    assert!(ir.contains(&guard_of_late), "{ir}");

    let (ir, trusted) = compile(brolgac::ProofChecks::Trust, &[late]);
    assert!(trusted.status.success(), "{trusted:?}");
    assert_eq!(String::from_utf8_lossy(&trusted.stdout), "0\n");
    assert!(!ir.contains(&guard_of_late), "{ir}");
    assert!(!ir.contains("java.init_class_check"), "{ir}");

    let (ir, trapped) = compile(brolgac::ProofChecks::Trap, &[late]);
    assert!(!ir.contains(&guard_of_late), "{ir}");
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{trapped:?}");
    assert!(
        stderr.contains(&format!("in {main} (class {late})"))
            && stderr.contains("before its initialization began"),
        "{stderr}"
    );
}

/// A comparison with null that the optimizer folded on a wrong non-null fact aborts when proof
/// checks trap. `maybe` returns null but is trusted as a listed native would be, so it carries no
/// return check, and only the check the fold leaves behind can catch the wrong fact.
#[test]
fn wrong_fact_behind_a_folded_null_comparison_aborts() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "NonnullInference";
    let maybe = mangle_method_symbol(entry, "maybe", "(Z)Ljava/lang/String;");
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    let (workdir, binaries) = javac_with_stdlib(&[fixture("NonnullInference.java")]);
    let exe = workdir.path().join(entry);
    for inline in [false, true] {
        let compiled = brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks: brolgac::ProofChecks::Trap,
                inline,
                keep_ir_text: true,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                trusted_as_native: &[maybe.as_str()],
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed");
        let java_ir = compiled.java_ir();
        assert!(
            java_ir.contains("java.nonnull_fold_check"),
            "inline {inline}: {java_ir}"
        );
        let out = Command::new(&exe).test_output(entry);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "inline {inline}: {out:?}"
        );
        assert!(
            stderr.contains(&format!(
                "brolgac: a null comparison the optimizer folded met a null value in {main}"
            )),
            "inline {inline}: {stderr}"
        );
    }
}

/// The null-check pass trusts its native list without proof, so each entry must be a method with
/// no Java body: declared `native` in the library, or on the synthetic concatenation class, which has
/// no class file.
#[test]
fn trusted_nonnull_returns_are_native() {
    use ristretto_classfile::{ClassFile, MethodAccessFlags};

    let classes: Vec<ClassFile> = stdlib_classes()
        .iter()
        .map(|bytes| ClassFile::from_bytes(bytes).expect("parse a library class"))
        .collect();
    for m in brolga_frontend::hierarchy::NATIVE_NONNULL_RETURNS {
        let named = |c: &&ClassFile| c.class_name().is_ok_and(|n| n.to_rust_string() == m.owner);
        let Some(class) = classes.iter().find(named) else {
            assert!(
                m.owner == brolga_frontend::shown_names::CONCATENATION,
                "{} has no class file",
                m.owner
            );
            continue;
        };
        let utf8 = |i: u16| {
            class
                .constant_pool
                .try_get_utf8(i)
                .expect("a name")
                .to_rust_string()
        };
        let method = class
            .methods
            .iter()
            .find(|x| utf8(x.name_index) == m.name && utf8(x.descriptor_index) == m.descriptor)
            .unwrap_or_else(|| {
                panic!(
                    "{}.{}{} is not in the library",
                    m.owner, m.name, m.descriptor
                )
            });
        assert!(
            method.access_flags.contains(MethodAccessFlags::NATIVE),
            "{}.{}{} is trusted to return non-null but has a Java body",
            m.owner,
            m.name,
            m.descriptor
        );
        assert_eq!(
            method.access_flags.contains(MethodAccessFlags::STATIC),
            m.is_static,
            "{}.{}{}",
            m.owner,
            m.name,
            m.descriptor
        );
    }
}

/// Program class binaries only, for check mode, which takes `jstdlib` separately.
fn program_binaries(all: &[Vec<u8>]) -> &[Vec<u8>] {
    &all[stdlib_classes().len()..]
}

#[test]
fn unreachable_gaps_compile_and_run() {
    assert_reachability_fixture(fixture("gaps/UnreachableGaps.java"), "UnreachableGaps");
}

#[test]
fn method_reachable_only_through_virtual_dispatch() {
    assert_reachability_fixture(fixture("ReachVirtualOnly.java"), "ReachVirtualOnly");
}

#[test]
fn method_reachable_only_through_interface_dispatch() {
    assert_reachability_fixture(fixture("ReachInterfaceOnly.java"), "ReachInterfaceOnly");
}

#[test]
fn a_cause_s_to_string_is_reachable_through_what_sets_it() {
    assert_reachability_fixture(fixture("ReachCauseToString.java"), "ReachCauseToString");
}

#[test]
fn method_reachable_only_through_lambda() {
    assert_reachability_fixture(fixture("ReachLambdaOnly.java"), "ReachLambdaOnly");
}

#[test]
fn method_reachable_only_from_class_initializer() {
    assert_reachability_fixture(fixture("ReachClinitOnly.java"), "ReachClinitOnly");
}

#[test]
fn class_initialization_guard_facts_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitGuards.java"), "ClassInitGuards");
}

/// A way out of a loop reads a class that the loop made ready. Peeling gives the way out two
/// iterations it can be reached from, so no single guard dominates it.
#[test]
fn a_class_made_ready_in_a_loop_is_ready_on_every_way_out() {
    assert_fixture_parity_all_modes("ClassInitLoopExits", &[]);
}

/// Code below a stack check that passed stays within half of the stack reserve. The program
/// asks for more stack than the thread has, so the limit sits at the top of the reserve, and
/// every level of its recursion runs the runtime's deep paths with a collection at each
/// allocation. It runs on a 512 KB thread stack and on two small ones, where the reserve scales
/// down. Test builds of the runtime report how far below the limit the stack was written, and
/// the reserve.
#[test]
fn stack_reserve_holds_the_deepest_path_below_a_check() {
    let (workdir, binaries) = javac_with_stdlib(&[fixture("StackReserve.java")]);
    let exe = workdir.path().join("StackReserve");
    compile_program_to_executable_with_options(
        &binaries,
        "StackReserve",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
        ProgramSettings::default(),
    )
    .expect("brolgac compilation failed");
    let report = workdir.path().join("high-water");
    // ASan's fake stacks would move frames off the stack being measured.
    let asan = match std::env::var("ASAN_OPTIONS") {
        Ok(options) => format!("{options}:detect_stack_use_after_return=0"),
        Err(_) => "detect_stack_use_after_return=0".to_owned(),
    };
    for stack_kb in [512, 256, 128, 112] {
        // The environment's strings sit on the stack above `main`, so the child gets only the
        // variables it needs and the smallest stack leaves the same room on every machine.
        let out = Command::new("/bin/sh")
            .arg("-c")
            .arg(format!("ulimit -s {stack_kb} && exec \"$0\""))
            .arg(&exe)
            .env("BROLGA_STACK_SIZE", "1g")
            .env("JRT_GC_STRESS", "1")
            .env("JRT_STACK_HIGH_WATER", &report)
            .env("ASAN_OPTIONS", &asan)
            .test_output_with_clean_environment("StackReserve");
        let stdout = String::from_utf8_lossy(&out.stdout);
        assert!(
            out.status.success() && stdout.ends_with("done\n"),
            "{stack_kb} KB stack: {}\n{stdout}\n{}",
            out.status,
            String::from_utf8_lossy(&out.stderr)
        );
        let written = fs::read_to_string(&report).expect("the runtime writes the report at exit");
        let [depth, reserve]: [usize; 2] = written
            .split(' ')
            .map(|n| n.parse().expect("the report holds two byte counts"))
            .collect::<Vec<_>>()
            .try_into()
            .expect("the report holds the depth and the reserve");
        eprintln!(
            "{stack_kb} KB stack: deepest write below the stack limit {depth} bytes of a \
             {reserve}-byte reserve"
        );
        // The fixture's chains of compiled frames that do not check are a few frames long, so
        // what lies below the limit is mostly the runtime's.
        assert!(
            depth <= brolga_rt::limits::RUNTIME_STACK,
            "{stack_kb} KB stack: {depth} bytes below the limit, more than `RUNTIME_STACK`"
        );
    }
}

#[test]
fn erroneous_classes_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitErroneous.java"), "ClassInitErroneous");
}

/// A guard dominated by a guard on the same class is erased; one dominated only by a guard on a
/// subclass, an instance of the class or entry to one of its methods stays.
#[test]
fn guards_dominated_by_the_same_class_are_erased() {
    use brolga_frontend::mangle_method_symbol;
    use brolgac::testing::{WrongAnalysis, class_init_outcome};

    let entry = "ClassInitErroneous";
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("ClassInitErroneous.java")]);
    let outcome = class_init_outcome(&binaries, entry, WrongAnalysis::default()).unwrap();
    let nested = |name: &str| format!("{entry}${name}");
    let expected = [
        (nested("Escaped"), "sum", "(I)I", nested("Escaped"), 1),
        (nested("Healthy"), "sum", "(I)I", nested("Healthy"), 1),
        (
            entry.to_owned(),
            "subclassThenParent",
            "(I)I",
            nested("Child"),
            1,
        ),
        (
            entry.to_owned(),
            "subclassThenParent",
            "(I)I",
            nested("Parent"),
            1,
        ),
        (
            entry.to_owned(),
            "parentThenParent",
            "(I)I",
            nested("HealthyParent"),
            1,
        ),
        (nested("Base"), "<init>", "()V", nested("Base"), 1),
        (
            entry.to_owned(),
            "labelAfterRead",
            "(Ljava/lang/Object;)I",
            nested("Color"),
            1,
        ),
        (
            nested("SelfReading"),
            "<clinit>",
            "()V",
            nested("SelfReading"),
            0,
        ),
    ];
    for (owner, method, descriptor, guarded, count) in expected {
        let symbol = mangle_method_symbol(&owner, method, descriptor);
        let guards = outcome.function_guards.get(&symbol);
        let found = guards.and_then(|g| g.get(&guarded)).copied().unwrap_or(0);
        assert_eq!(
            found, count,
            "guards on {guarded} in {owner}.{method}: {guards:?}"
        );
    }
}

/// A guard that arrives with an inlined body is erased under a guard of its class, and stays
/// where only a branch, a subclass's guard or a path that did not fail leads to it.
#[test]
fn guards_that_arrive_with_inlined_bodies_are_erased_under_a_guard_of_their_class() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "InlinedClassInitGuards";
    let (_, opt) = assert_fixture_parity_keeping_ir(entry);
    if !optimizer_runs() {
        return;
    }
    let nested = |name: &str| format!("{entry}${name}");
    for (owner, method, descriptor, guarded, count) in [
        (entry, "straight", "()I", "Late", 1),
        (entry, "callerFirst", "()I", "Late", 1),
        (entry, "calleeFirst", "()I", "Late", 1),
        (entry, "oneBranch", "(Z)I", "Branch", 2),
        (entry, "subclassThenParent", "()I", "Child", 1),
        (entry, "subclassThenParent", "()I", "Parent", 1),
        (entry, "failing", "()I", "Failing", 1),
        (entry, "afterTry", "()I", "TryFailing", 2),
        (entry, "insideTry", "(I)I", "Late", 1),
        (&nested("First"), "<clinit>", "()V", "Second", 1),
        (&nested("Second"), "<clinit>", "()V", "First", 1),
    ] {
        let symbol = mangle_method_symbol(owner, method, descriptor);
        let ir = extract_func_ir(opt.java_ir(), &symbol);
        assert!(
            !ir.contains("java.invoke_static builtin.string \"InlinedClassInitGuards$Reads\""),
            "{method} must inline its reads, or no guard arrives with them:\n{ir}"
        );
        let guard = format!("java.init_class builtin.string \"{}\"", nested(guarded));
        let found = ir
            .lines()
            .filter(|line| line.trim() == format!("{guard};"))
            .count();
        assert_eq!(
            found, count,
            "guards on {guarded} in {owner}.{method}:\n{ir}"
        );
    }
}

/// A guard erased after inlining under a guard that does not dominate it aborts at its class's
/// first use when proof checks trap, naming the function and the class. Trusting the same fact
/// reads the static before its initializer ran.
#[test]
fn a_guard_erased_after_inlining_on_a_wrong_fact_aborts_and_names_the_class() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "InlinedClassInitGuards";
    let branch = "InlinedClassInitGuards$Branch";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("InlinedClassInitGuards.java")]);
    let exe = workdir.path().join(entry);
    let function = mangle_method_symbol(entry, "oneBranch", "(Z)I");
    let run = |proof_checks, guards_erased_by_order: &[&str]| {
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                guards_erased_by_order,
                ..Default::default()
            },
        )
        .expect("compilation with a wrong fact must succeed");
        Command::new(&exe).test_output(entry)
    };

    let honest = run(ProofChecks::Trap, &[]);
    assert!(honest.status.success(), "{honest:?}");
    assert!(
        String::from_utf8_lossy(&honest.stdout).starts_with("Branch initialized\nbranch 3 6\n"),
        "{honest:?}"
    );

    // `main` holds the inlined body of `oneBranch`, and the method itself is compiled too.
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    let planted = [main.as_str(), function.as_str()];
    let trusted = run(ProofChecks::Trust, &planted);
    let stdout = String::from_utf8_lossy(&trusted.stdout);
    assert!(
        !stdout.starts_with("Branch initialized\nbranch 3 6\n"),
        "{trusted:?}"
    );

    let trapped = run(ProofChecks::Trap, &planted);
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{trapped:?}");
    assert!(
        stderr.contains(&format!("(class {branch})"))
            && stderr.contains("before its initialization began"),
        "{stderr}"
    );
}

/// An object no call keeps lives in the frame, and every way of keeping one leaves it on the heap,
/// also when every allocation collects.
#[test]
fn an_object_a_call_only_reads_lives_in_the_frame() {
    let (_, opt) = assert_fixture_parity_all_modes("FrameObjects", &[]);
    if optimizer_runs() {
        assert!(opt.opt_stats.allocs_in_frame > 0, "{:?}", opt.opt_stats);
    }
    assert_fixture_parity_all_modes("FrameObjects", &[("JRT_GC_STRESS", "1")]);
}

/// The object a waiting thread holds across switches and collections lies in its frame.
#[test]
fn a_waiting_threads_object_lies_in_its_frame() {
    let (_, opt) = assert_fixture_parity_keeping_ir("FrameBorrows");
    if optimizer_runs() {
        let sites: Vec<&str> = opt
            .jrt_ir()
            .lines()
            .filter(|line| {
                line.contains("jrt.alloc_object") && line.contains("jmeta_FrameBorrows_24Held")
            })
            .collect();
        assert!(!sites.is_empty());
        assert!(
            sites.iter().all(|line| line.contains("in_frame")),
            "{sites:?}"
        );
    }
    assert_fixture_parity_all_modes("FrameBorrows", &[("JRT_GC_STRESS", "1")]);
}

/// Recursion with a boxed key in every frame still fits the default stack, and a function that
/// calls itself directly, or through another, keeps its objects on the heap.
#[test]
fn recursion_with_a_boxed_key_in_every_frame_fits_the_default_stack() {
    let (_, opt) = assert_fixture_parity_keeping_ir("FrameRecursion");
    if optimizer_runs() {
        // `pong` is inlined into `ping`, which then calls itself.
        for name in ["direct", "ping"] {
            let symbol = brolga_frontend::mangle_method_symbol("FrameRecursion", name, "(I)J");
            let ir = extract_func_ir(opt.jrt_ir(), &symbol);
            // The box is allocated here, so the cycle is what keeps it on the heap.
            assert!(ir.contains("jmeta_java_lang_Long"), "{ir}");
            assert!(!ir.contains("in_frame"), "{ir}");
        }
    }
}

/// Frame allocation that takes a method's parameter as never kept, when it is, fails the build's
/// verification instead of leaving a static pointing into a dead frame.
#[test]
fn a_wrong_summary_for_a_frame_object_fails_verification() {
    use brolga_frontend::mangle_method_symbol;

    if !optimizer_runs() {
        return;
    }

    let entry = "FrameObjects";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("FrameObjects.java")]);
    let exe = workdir.path().join(entry);
    let function = mangle_method_symbol(entry, "keepsAtTheEnd", "(LFrameObjects$Cell;I)I");
    let error = brolgac::testing::compile_program_removing(
        &binaries,
        entry,
        runtime_staticlib(),
        &exe,
        OptConfig {
            verify_ir: VerifyIr::EachPass,
            ..OptConfig::all_enabled()
        },
        brolgac::testing::WrongAnalysis {
            params_assumed_borrowed: &[function.as_str()],
            ..Default::default()
        },
    )
    .expect_err("verification must reject the frame object");
    let message = error.to_string();
    assert!(
        message.contains("puts a `FrameObjects$Cell` in its frame that may outlive it"),
        "{message}"
    );
}

/// The raw bit casts keep every bit, and a method's own calls of them are instructions.
#[test]
fn raw_bit_casts_keep_every_bit_and_are_instructions() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "RawBitCasts";
    let (_, opt) = assert_fixture_parity_keeping_ir(entry);
    for (descriptor, casts) in [
        ("(I[F)I", ["bits2f", "f2bits"]),
        ("(J[D)J", ["bits2d", "d2bits"]),
    ] {
        let symbol = mangle_method_symbol(entry, "through", descriptor);
        let ir = extract_func_ir(opt.java_ir(), &symbol);
        assert!(!ir.contains("java.invoke_static"), "{ir}");
        for cast in casts {
            assert!(
                ir.contains(&format!("java.unaryop builtin.string \"{cast}\"")),
                "{ir}"
            );
        }
    }
}

/// A check or an initializer that a first iteration, or one branch, skipped still runs later.
#[test]
fn a_check_that_one_path_skipped_still_runs_on_the_next() {
    assert_fixture_parity_all_modes("LoopAndReceiverPaths", &[]);
}

/// A loop is peeled when its first iteration gives the rest something, a value proven non-null or
/// a class ready, and left when it gives nothing or a value the loop computes is read after it.
/// Counted by the comparisons with the loop's bound and the accesses, which the copy doubles.
#[test]
fn loops_are_peeled_where_a_first_iteration_gives_the_rest_something() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "PeeledLoops";
    let (_, opt) = assert_fixture_parity_keeping_ir(entry);
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.loops_peeled > 0, "{:?}", opt.opt_stats);
    let box_and_int = "(LPeeledLoops$Box;I)I";
    let count = |method: &str, descriptor: &str, op: &str| {
        let symbol = mangle_method_symbol(entry, method, descriptor);
        extract_func_ir(opt.java_ir(), &symbol).matches(op).count()
    };
    // Its bound is not the length, so the loop has a copy without checks beside the peeled
    // iteration.
    assert_eq!(count("uncaught", box_and_int, "java.array_get "), 3);
    assert_eq!(count("twoLatches", box_and_int, "java.array_get "), 2);
    assert_eq!(
        count("nested", "(LPeeledLoops$Box;II)I", "java.array_get "),
        3,
        "only the inner loop is peeled, and it has a copy without checks"
    );
    // Every loop that runs what could make a fact from its first iteration stale is peeled, or
    // its cases would test nothing: the close, and the call that lets another thread run, are
    // there twice.
    let close = "\"interface\" \"java/lang/foreign/Arena\" \"close\"";
    let arena_loop = "(Ljava/lang/foreign/Arena;Ljava/lang/foreign/MemorySegment;II)";
    assert_eq!(count("closedByBody", &format!("{arena_loop}V"), close), 2);
    assert_eq!(count("closedByCallee", &format!("{arena_loop}V"), close), 2);
    assert_eq!(
        count("closedBetweenReads", &format!("{arena_loop}I"), close),
        2
    );
    let run = "\"java/lang/Runnable\".builtin.string \"run\"";
    let yielding = "(Ljava/lang/foreign/MemorySegment;II)V";
    assert_eq!(count("closedAtYield", yielding, run), 2);
    assert_eq!(count("stopped", box_and_int, run), 2);
    assert_eq!(count("loud", "(I)I", "java.icmp "), 2);
    assert_eq!(count("lastSeen", box_and_int, "java.array_get "), 1);
    assert_eq!(count("unguarded", "([I)I", "java.array_get "), 1);
    assert_eq!(count("counted", "([I)I", "java.array_get "), 2);
    // The counter's first value reaches the peeled iteration as a constant, and both accesses
    // stay proven in bounds.
    let symbol = mangle_method_symbol(entry, "counted", "([I)I");
    let lowered = extract_func_ir(opt.jrt_ir(), &symbol);
    let loads: Vec<&str> = lowered
        .lines()
        .filter(|line| line.contains("jrt.array_load "))
        .collect();
    assert_eq!(loads.len(), 2, "{lowered}");
    assert!(
        loads.iter().all(|line| line.contains("\"inbounds\"")),
        "{lowered}"
    );
}

/// Load elimination that keeps a value loaded in a loop's peeled iteration across a write the
/// loop makes aborts where the load stood when proof checks trap. Trusting the same fact prints
/// other sums than the true ones.
#[test]
fn a_load_kept_across_a_write_a_loop_makes_aborts_where_it_stood() {
    use brolga_frontend::mangle_method_symbol;
    use std::os::unix::process::ExitStatusExt;

    let entry = "PeeledLoops";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("PeeledLoops.java")]);
    let symbol = mangle_method_symbol(
        entry,
        "closedByCallee",
        "(Ljava/lang/foreign/Arena;Ljava/lang/foreign/MemorySegment;II)V",
    );
    let planted = [symbol.as_str()];
    let run = |name: &str, loop_writes_ignored, proof_checks| {
        let exe = workdir.path().join(name);
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                loop_writes_ignored,
                ..Default::default()
            },
        )
        .expect("compilation must succeed");
        Command::new(&exe).test_output(entry)
    };
    let honest = run("honest", &[], ProofChecks::Trap);
    assert_eq!(honest.status.code(), Some(0), "{honest:?}");
    let expected = "closer 1 n 2 at 0: closed after 1 sum 10\n";
    assert!(String::from_utf8_lossy(&honest.stdout).contains(expected));

    let trapped = run("trapped", &planted, ProofChecks::Trap);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{trapped:?}");
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert!(
        stderr.contains("a load the optimizer removed would have given another value")
            && stderr.contains("closedByCallee")
            && stderr.contains("static field PeeledLoops.sum"),
        "{stderr}"
    );

    let trusted = run("trusted", &planted, ProofChecks::Trust);
    assert_ne!(trusted.stdout, honest.stdout, "{trusted:?}");
}

/// A load of a field from a static's object becomes the field's value where only the object's
/// constructors write it and the `new` gives it a constant, and stays everywhere else.
#[test]
fn fields_of_a_static_s_object_that_its_new_makes_constant_are_not_loaded() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "ConstantFields";
    let (_, opt) = assert_fixture_parity_keeping_ir(entry);
    if !optimizer_runs() {
        return;
    }
    let body = |method: &str, descriptor: &str| {
        let symbol = mangle_method_symbol(entry, method, descriptor);
        extract_func_ir(opt.java_ir(), &symbol).to_owned()
    };
    // Under trapping proofs each replaced load is loaded all the same, inside its check.
    let loads = |method: &str, descriptor: &str| {
        body(method, descriptor).matches("java.get_field ").count()
    };
    assert_eq!(loads("square", "()I"), 0);
    assert_eq!(loads("moons", "()I"), 0);
    // `ONE.level` is written by `raise`, and `other` holds more than one object.
    assert_eq!(loads("gauges", "()I"), 2);
    // Neither a computed value nor one written on one path is a constant.
    assert_eq!(loads("computed", "()I"), 2);
    // Another object's constructor writes `FIRST.rank`.
    assert_eq!(loads("peers", "()I"), 1);
    // A field written twice on the way through the constructor is left to its load.
    assert_eq!(loads("twice", "()I"), 1);
    // Handles write both fields of `MAIN` and the static `spare`.
    assert_eq!(loads("dials", "()I"), 3);
    // The read of a static before its store still throws.
    assert!(body("size", "()I").contains("java.null_check "));
}

/// Constant fields that overlook a write make the load check abort when proof checks trap.
/// Trusting them gives the value from construction.
#[test]
fn a_constant_field_that_was_written_again_aborts_where_it_was_read() {
    use brolga_frontend::mangle_method_symbol;
    use std::os::unix::process::ExitStatusExt;

    let entry = "ConstantFields";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("ConstantFields.java")]);
    let symbol = mangle_method_symbol("ConstantFields$Gauge", "raise", "()V");
    let planted = [symbol.as_str()];
    let run = |name: &str, field_writes_unwatched, proof_checks| {
        let exe = workdir.path().join(name);
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                field_writes_unwatched,
                ..Default::default()
            },
        )
        .expect("compilation must succeed");
        Command::new(&exe).test_output(entry)
    };
    let honest = run("honest", &[], ProofChecks::Trap);
    assert_eq!(honest.status.code(), Some(0), "{honest:?}");
    assert!(String::from_utf8_lossy(&honest.stdout).contains("gauges 10420\n"));

    let trapped = run("trapped", &planted, ProofChecks::Trap);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{trapped:?}");
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert!(
        stderr.contains("a load the optimizer removed would have given another value")
            && stderr.contains("Gauge.level"),
        "{stderr}"
    );

    let trusted = run("trusted", &planted, ProofChecks::Trust);
    assert!(
        !String::from_utf8_lossy(&trusted.stdout).contains("gauges 10420\n"),
        "{trusted:?}"
    );
}

/// Writes `source` as `<class_name>.java` in a new folder and checks it against the JVM with all
/// optimizations on.
fn assert_generated_parity(class_name: &str, source: &str) {
    let dir = TempDir::new().expect("failed to create temp dir");
    let path = dir.path().join(format!("{class_name}.java"));
    fs::write(&path, source).expect("write generated source");
    assert_multi_source_differential_parity(&[path], class_name, OptConfig::all_enabled());
}

/// Seventeen replaced allocations of a class with 4,096 fields need more local slot numbers than
/// a `u16` holds. The allocations that do not fit stay allocations, and no two fields share a
/// slot.
#[test]
fn scalar_replacement_past_the_slot_limit_matches_openjdk() {
    let fields: Vec<String> = (0..4096).map(|i| format!("v{i}")).collect();
    let source = format!(
        "public class DistinctCells {{
    static class Cell {{ int {}; }}
    public static void main(String[] args) {{
        Cell first = new Cell();
        first.v0 = 41;
        {}
        Cell last = new Cell();
        last.v0 = 73;
        System.out.println(first.v0);
    }}
}}
",
        fields.join(", "),
        "new Cell();\n".repeat(15)
    );
    assert_generated_parity("DistinctCells", &source);
}

/// A caller whose locals reach the top of the `u16` slot range inlines a callee whose slots must
/// not wrap onto the caller's. Locals assigned in loops keep their slots through local
/// promotion.
#[test]
fn inlining_past_the_slot_limit_matches_openjdk() {
    let locals: String = (0..32766)
        .map(|i| format!("        long a{i};\n"))
        .collect();
    let source = format!(
        "public class ManyLocals {{
    static int add(int x, int y) {{
        int t = 0;
        for (int k = 0; k < y; k++) {{
            t += x;
        }}
        return t;
    }}
    static int run(int n) {{
{locals}        int r = n;
        for (int i = 1; i < 4; i++) {{
            r += add(r, i);
        }}
        return r;
    }}
    public static void main(String[] args) {{
        System.out.println(run(41));
    }}
}}
"
    );
    assert_generated_parity("ManyLocals", &source);
}

#[test]
fn class_initialization_bounds_match_openjdk() {
    assert_reachability_fixture(fixture("ClassInitBounds.java"), "ClassInitBounds");
}

/// The purity rule's work bound: a small table stays pure, a large array and a doubling chain of
/// helpers do not.
#[test]
fn purity_bounds_the_work_of_an_initializer() {
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("ClassInitBounds.java")]);
    let outcome = brolgac::testing::class_init_outcome(
        &binaries,
        "ClassInitBounds",
        brolgac::testing::WrongAnalysis::default(),
    )
    .expect("the fixture compiles");
    assert!(
        outcome.pure.contains("ClassInitBounds$Small"),
        "{:?}",
        outcome.pure
    );
    for class in ["ClassInitBounds$Large", "ClassInitBounds$Doubling"] {
        assert!(!outcome.pure.contains(class), "{class} is pure");
        assert!(
            outcome.guards.contains_key(class),
            "{class} lost its guards"
        );
    }
}

#[test]
fn method_reachable_only_from_runtime_callback() {
    assert_reachability_fixture(fixture("ReachCallbackOnly.java"), "ReachCallbackOnly");
}

/// Compiles `source` with the reachable methods `removed` dropped and the classes
/// `uninstantiated_classes` treated as never instantiated after the analysis, as a wrong analysis
/// would, and runs the binary.
fn run_with_wrong_analysis(
    source: &str,
    entry_class: &str,
    removed: &[&str],
    uninstantiated_classes: &[&str],
) -> std::process::Output {
    run_wrong(
        source,
        entry_class,
        brolgac::testing::WrongAnalysis {
            removed_methods: removed,
            uninstantiated_classes,
            unchecked_tables: true,
            ..Default::default()
        },
        brolgac::ProofChecks::for_build(),
        &[],
    )
}

/// Compiles the fixture `source` with the analysis broken as `wrong` says and proof checks set
/// to `proof_checks`, and runs it with `args`.
fn run_wrong(
    source: &str,
    entry_class: &str,
    wrong: brolgac::testing::WrongAnalysis<'_>,
    proof_checks: brolgac::ProofChecks,
    args: &[&str],
) -> std::process::Output {
    let opt = OptConfig {
        proof_checks,
        ..OptConfig::all_enabled()
    };
    let (workdir, binaries) = javac_with_stdlib(&[fixture(source)]);
    run_binaries_wrong(&workdir, &binaries, entry_class, wrong, opt, args)
}

/// Compiles `binaries` into `workdir` with `opt` and the analysis made wrong as `wrong` says,
/// and runs the result with `args`.
fn run_binaries_wrong(
    workdir: &TempDir,
    binaries: &[Vec<u8>],
    entry_class: &str,
    wrong: brolgac::testing::WrongAnalysis<'_>,
    opt: OptConfig,
    args: &[&str],
) -> std::process::Output {
    let exe = workdir.path().join(entry_class);
    brolgac::testing::compile_program_removing(
        binaries,
        entry_class,
        runtime_staticlib(),
        &exe,
        opt,
        wrong,
    )
    .expect("compilation with a broken analysis must succeed");
    Command::new(&exe).args(args).test_output(entry_class)
}

/// With every check in `main` marked proven, as a wrong optimizer would, each access the JVM
/// rejects aborts and names the function and the kind of check.
#[test]
fn trapped_removed_checks_abort_and_name_the_check() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "RemovedCheckTrap";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("RemovedCheckTrap.java")]);
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    let exe = workdir.path().join(entry);
    brolgac::testing::compile_program_removing(
        &binaries,
        entry,
        runtime_staticlib(),
        &exe,
        OptConfig {
            proof_checks: brolgac::ProofChecks::Trap,
            ..OptConfig::all_enabled()
        },
        brolgac::testing::WrongAnalysis {
            checks_proven_in: &[&main],
            ..Default::default()
        },
    )
    .expect("compilation with proven checks must succeed");

    let out = Command::new(&exe).test_output(entry);
    assert!(out.status.success(), "{out:?}");
    assert_eq!(String::from_utf8_lossy(&out.stdout), "no access\n");

    for (args, expected) in [
        (
            &["a"][..],
            format!("an array bounds check the optimizer removed failed in {main}"),
        ),
        (
            &["a", "b"][..],
            format!("a null check the optimizer removed failed in {main}"),
        ),
        (
            &["a", "b", "c"][..],
            format!("an array store type check the optimizer removed failed in {main}"),
        ),
        (
            &["a", "b", "c", "d"][..],
            format!("a cast check the optimizer removed failed in {main}"),
        ),
        (
            &["a", "b", "c", "d", "e"][..],
            format!("an instanceof check the optimizer folded gave the wrong result in {main}"),
        ),
    ] {
        let out = Command::new(&exe).args(args).test_output(entry);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "{args:?}: {stderr}"
        );
        assert!(stderr.contains(&expected), "{args:?}: {stderr}");
    }
}

/// The receiver check an inlined call leaves behind is dropped where load elimination or peeling
/// shows that an access on every path proved the receiver, and kept where one did not.
#[test]
fn a_proven_receiver_of_an_inlined_call_is_not_tested_again() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "ProvenReceivers";
    let (_, opt) = assert_fixture_parity_keeping_every_body(entry);
    if !optimizer_runs() {
        return;
    }
    // The checks of one method that test, and those that only trapping proof checks make.
    let checks = |method: &str, descriptor: &str| {
        let symbol = mangle_method_symbol(entry, method, descriptor);
        let body = extract_func_ir(opt.jrt_ir(), &symbol);
        let marked = |mark: &str| {
            body.lines()
                .filter(|line| line.contains("jrt.null_check ") && line.contains(mark))
                .count()
        };
        (marked("\"checked\""), marked("\"nonnull\""))
    };
    assert_eq!(checks("twice", "(LProvenReceivers$Holder;)I"), (1, 1));
    assert_eq!(checks("onOnePath", "(LProvenReceivers$Holder;Z)I"), (2, 0));
    assert_eq!(checks("inLoop", "(LProvenReceivers$Box;I)I"), (1, 1));
}

/// With the receiver check of an inlined call marked proven, as a wrong optimizer would, a null
/// receiver aborts and names the check when proof checks trap.
#[test]
fn removed_receiver_check_of_an_inlined_call_aborts_and_names_the_check() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "InlinedReceiverTrap";
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    // The check under test is one of its own, not the one a call makes.
    let (_, opt) = assert_fixture_parity_keeping_ir(entry);
    if optimizer_runs() {
        let body = extract_func_ir(opt.jrt_ir(), &main);
        assert!(body.contains("jrt.null_check "), "{body}");
    }

    let (workdir, binaries) = javac_with_stdlib(&[fixture("InlinedReceiverTrap.java")]);
    let exe = workdir.path().join(entry);
    brolgac::testing::compile_program_removing(
        &binaries,
        entry,
        runtime_staticlib(),
        &exe,
        OptConfig {
            proof_checks: brolgac::ProofChecks::Trap,
            ..OptConfig::all_enabled()
        },
        brolgac::testing::WrongAnalysis {
            checks_proven_in: &[&main],
            ..Default::default()
        },
    )
    .expect("compilation with proven checks must succeed");

    let out = Command::new(&exe).arg("call").test_output(entry);
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert_eq!(out.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains(&format!(
            "a null check the optimizer removed failed in {main}"
        )),
        "{stderr}"
    );
}

/// A class file below version 55 calls a private method of another instance with `invokespecial`,
/// and the receiver can be null. The call checks it as the JVM does, in every build.
#[test]
fn invokespecial_on_another_instance_checks_its_receiver() {
    assert_fixture_parity_release("InvokeSpecialNull", 8);
}

/// With the receiver check of that call marked proven, as a wrong optimizer would, a null
/// receiver aborts and names the check when proof checks trap. Trusting the same fact runs the
/// method, so the fact reaches the program.
#[test]
fn removed_invokespecial_receiver_check_aborts_and_names_the_check() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "InvokeSpecialNullTrap";
    let (workdir, binaries) =
        javac_with_stdlib_release(&[fixture("InvokeSpecialNullTrap.java")], 8);
    let main = mangle_method_symbol(entry, "main", "([Ljava/lang/String;)V");
    let exe = workdir.path().join(entry);
    let run = |proof_checks, args: &[&str]| {
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                inline: false,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                checks_proven_in: &[&main],
                ..Default::default()
            },
        )
        .expect("compilation with proven checks must succeed");
        Command::new(&exe).args(args).test_output(entry)
    };

    let present = run(ProofChecks::Trap, &[]);
    assert!(present.status.success(), "{present:?}");
    assert_eq!(String::from_utf8_lossy(&present.stdout), "2\n");

    let trapped = run(ProofChecks::Trap, &["absent"]);
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains(&format!(
            "a null check the optimizer removed failed in {main}"
        )),
        "{stderr}"
    );

    let trusted = run(ProofChecks::Trust, &["absent"]);
    assert!(trusted.status.success(), "{trusted:?}");
    assert_eq!(String::from_utf8_lossy(&trusted.stdout), "2\n");
}

/// The trap changes only codegen. The optimizer's decision log, its findings, its counters and
/// the IR handed to codegen are the same with it on and off.
#[test]
fn trapping_proof_checks_leaves_optimizer_decisions_unchanged() {
    use brolgac::ProofChecks;

    let with = |proof_checks| OptConfig {
        proof_checks,
        ..OptConfig::all_enabled()
    };
    let perf_pairs = workspace_root().join("tests/perf/PerfPairs.java");
    for (source, entry) in [
        (perf_pairs, "PerfPairs"),
        (fixture("BoundsCheckSlots.java"), "BoundsCheckSlots"),
        (fixture("OptVirtualAndEscape.java"), "OptVirtualAndEscape"),
    ] {
        let (_workdir, binaries) = javac_with_stdlib(&[source]);
        let decisions = |proof_checks| {
            brolgac::testing::optimizer_decisions(&binaries, entry, &with(proof_checks)).unwrap()
        };
        let trust = decisions(ProofChecks::Trust);
        assert!(
            trust.iter().any(|l| l.starts_with("finding ")),
            "{entry}: {trust:#?}"
        );
        assert_eq!(trust, decisions(ProofChecks::Trap), "{entry}");
        if entry == "OptVirtualAndEscape" {
            assert!(
                trust
                    .iter()
                    .any(|l| l.starts_with("dispatch_check_dropped ")),
                "scalar replacement must log the dispatch checks it erases: {trust:#?}"
            );
        }
        let no_inline = OptConfig {
            inline: false,
            ..with(ProofChecks::Trust)
        };
        assert_ne!(
            trust,
            brolgac::testing::optimizer_decisions(&binaries, entry, &no_inline).unwrap(),
            "{entry}: the comparison must see a change in the optimizer"
        );
    }

    let (_workdir, binaries) = javac_with_stdlib(&[fixture("NonnullInference.java")]);
    let decisions = |proof_checks| {
        brolgac::testing::optimizer_decisions(&binaries, "NonnullInference", &with(proof_checks))
            .unwrap()
    };
    let trust = decisions(ProofChecks::Trust);
    assert!(
        trust.iter().any(|l| l.starts_with("nonnull_return ")),
        "{trust:#?}"
    );
    assert!(
        trust.iter().any(|l| l.starts_with("unproven_return ")),
        "{trust:#?}"
    );
    assert_eq!(trust, decisions(ProofChecks::Trap), "NonnullInference");

    for fixture in [
        "OptBoundsAndTypes",
        "TypeFactMerge",
        "OptVirtualAndEscape",
        "DevirtTrap",
        "NonnullInference",
        "LambdaIdentity",
    ] {
        let trust = assert_differential_parity_with_opts(fixture, with(ProofChecks::Trust));
        let trap = assert_differential_parity_with_opts(fixture, with(ProofChecks::Trap));
        assert_only_fact_checks_added(trust.java_ir(), trap.java_ir(), fixture);
        assert_only_fact_checks_added(trust.jrt_ir(), trap.jrt_ir(), fixture);
        assert_eq!(trust.opt_stats, trap.opt_stats, "{fixture}");
    }
}

/// `ir` without its load checks: each `java.load_check`, and each `jrt.load_check` with the load
/// before it, which is the one it compares. They go before values are renamed, since a check
/// uses a value where the trusting build does not.
fn without_load_checks(ir: &str) -> String {
    let mut lines: Vec<&str> = Vec::new();
    for line in ir.lines() {
        match line.split_whitespace().next() {
            Some("java.load_check") => {}
            Some("jrt.load_check") => {
                lines.pop().expect("a load stands before its check");
            }
            _ => lines.push(line),
        }
    }
    lines.join("\n")
}

/// Trap builds add argument checks at inlined calls, field checks at constructor exits and a
/// check where a class initialization guard was erased, which lower to plain check ops, and a
/// load with its check where a load was removed or moved. Every other line of `trap` must match
/// `trust` in order, with values
/// renamed by first appearance, since the checks change the order in which scalar replacement
/// creates values.
fn assert_only_fact_checks_added(trust: &str, trap: &str, fixture: &str) {
    const FACT_CHECKS: [&str; 8] = [
        "java.init_class_check",
        "jrt.init_class_check",
        "java.param_fact_check",
        "java.field_fact_check",
        "java.field_value_fact_check",
        "jrt.field_fact_check",
        "jrt.nonnull_param_check",
        "jrt.nonnull_field_check",
    ];
    let trust = renamed_values(trust);
    let trap = renamed_values(&without_load_checks(trap));
    let mut trust_lines = trust.lines().peekable();
    for line in trap.lines() {
        if trust_lines.peek() == Some(&line) {
            trust_lines.next();
            continue;
        }
        assert!(
            FACT_CHECKS.contains(&line.split_whitespace().next().unwrap_or_default()),
            "{fixture}: the trap build differs at {line:?}, expected {:?}",
            trust_lines.peek()
        );
    }
    assert_eq!(
        trust_lines.next(),
        None,
        "{fixture}: the trap build lacks a line"
    );
}

/// `ir` with each value name `vN` replaced by its rank of first appearance. A fact check only
/// uses values defined before it, so it never decides a rank.
fn renamed_values(ir: &str) -> String {
    let mut names: std::collections::HashMap<&str, usize> = std::collections::HashMap::new();
    let mut out = String::new();
    for line in ir.lines() {
        let mut rest = line;
        while let Some(at) = rest.find('v') {
            let starts_word = !rest[..at]
                .chars()
                .next_back()
                .is_some_and(|c| c.is_ascii_alphanumeric() || c == '_');
            let digits = rest[at + 1..]
                .find(|c: char| !c.is_ascii_digit())
                .unwrap_or(rest.len() - at - 1);
            out.push_str(&rest[..at]);
            if starts_word && digits > 0 {
                let name = &rest[at..at + 1 + digits];
                let next = names.len();
                let rank = *names.entry(name).or_insert(next);
                out.push_str(&format!("v#{rank}"));
                rest = &rest[at + 1 + digits..];
            } else {
                out.push('v');
                rest = &rest[at + 1..];
            }
        }
        out.push_str(rest);
        out.push('\n');
    }
    out
}

/// Methods reached only through a table, each removed as a wrong analysis would:
/// (fixture, entry class, class, method, descriptor).
const REMOVED_DISPATCHES: [(&str, &str, &str, &str, &str); 5] = [
    // Vtable slot.
    (
        "ReachVirtualOnly.java",
        "ReachVirtualOnly",
        "Cat",
        "sound",
        "()Ljava/lang/String;",
    ),
    // Itable slot of a class method.
    (
        "ReachInterfaceOnly.java",
        "ReachInterfaceOnly",
        "Casual",
        "greet",
        "(Ljava/lang/String;)Ljava/lang/String;",
    ),
    // Itable slot that inherits a default method.
    (
        "ReachInterfaceOnly.java",
        "ReachInterfaceOnly",
        "Greeter",
        "greetBoth",
        "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
    ),
    // `toString` called back by `println(Object)`.
    (
        "ReachCallbackOnly.java",
        "ReachCallbackOnly",
        "Point",
        "toString",
        "()Ljava/lang/String;",
    ),
    // Enum `values()` called back by `Class.getEnumConstants`.
    (
        "ReachCallbackOnly.java",
        "ReachCallbackOnly",
        "Color",
        "values",
        "()[LColor;",
    ),
];

/// The whole of stderr when a removed method is called.
fn removed_method_message(class: &str, name: &str, desc: &str) -> String {
    format!(
        "brolgac: called {class}.{name}{desc}, which reachability analysis removed as unreachable\n"
    )
}

#[test]
fn dispatch_to_removed_method_aborts_and_names_it() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    for (source, entry, class, name, desc) in REMOVED_DISPATCHES {
        let symbol = mangle_method_symbol(class, name, desc);
        let out = run_with_wrong_analysis(source, entry, &[&symbol], &[]);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "removed {class}.{name} must abort; status {:?}, stderr {stderr}",
            out.status
        );
        assert_eq!(stderr, removed_method_message(class, name, desc));
    }
}

/// The compiler finds the same mistakes itself, before there is a program to run.
#[test]
fn a_call_that_reaches_a_removed_method_stops_the_build() {
    use brolga_frontend::mangle_method_symbol;

    for (source, entry, class, name, desc) in REMOVED_DISPATCHES {
        let symbol = mangle_method_symbol(class, name, desc);
        let failure = std::panic::catch_unwind(|| {
            run_wrong(
                source,
                entry,
                brolgac::testing::WrongAnalysis {
                    removed_methods: &[&symbol],
                    ..Default::default()
                },
                brolgac::ProofChecks::for_build(),
                &[],
            )
        })
        .expect_err("the build stops");
        let message = failure
            .downcast_ref::<String>()
            .expect("the check formats its message");
        assert!(
            message.contains(&format!("reaches `{symbol}`")),
            "{class}.{name}: {message}"
        );
    }
}

/// The same dispatches under the JIT. Each case runs in a child copy of this test binary, since
/// the abort ends the process.
#[test]
fn jit_dispatch_to_removed_method_aborts_and_names_it() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    const CASE: &str = "BROLGAC_TEST_REMOVED_DISPATCH_CASE";
    const CLASSES: &str = "BROLGAC_TEST_REMOVED_DISPATCH_CLASSES";
    const TEST: &str = "optimizer::jit_dispatch_to_removed_method_aborts_and_names_it";
    if let Ok(case) = std::env::var(CASE) {
        let (_, entry, class, name, desc) = REMOVED_DISPATCHES[case.parse::<usize>().unwrap()];
        let symbol = mangle_method_symbol(class, name, desc);
        let classes = std::env::var_os(CLASSES).expect("fixture class directory");
        let binaries = classes_with_stdlib(Path::new(&classes));
        let result = brolgac::testing::run_program_jit_removing(
            &binaries,
            entry,
            OptConfig::all_enabled(),
            brolgac::testing::WrongAnalysis {
                removed_methods: &[&symbol],
                unchecked_tables: true,
                ..Default::default()
            },
        );
        panic!(
            "removed {class}.{name} returned under the JIT: {:?}",
            result.map(|r| r.0)
        );
    }
    for (case, (source, entry, class, name, desc)) in REMOVED_DISPATCHES.into_iter().enumerate() {
        let classes = javac_class_dir(&[fixture(source)]);
        let out = Command::new(std::env::current_exe().expect("test binary path"))
            .args(["--exact", TEST, "--nocapture", "--test-threads=1"])
            .env(CASE, case.to_string())
            .env(CLASSES, classes.path())
            .env(JIT_STDLIB, stdlib_dir())
            .test_output(&format!("{entry} (JIT removed {class}.{name})"));
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "removed {class}.{name} must abort under the JIT; status {:?}, stderr {stderr}",
            out.status
        );
        assert_eq!(stderr, removed_method_message(class, name, desc));
    }
}

#[test]
fn dispatch_on_uninstantiated_class_aborts_and_names_it() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    // `Cat` is instantiated and `Cat.sound` is reached only through its vtable. Treated as never
    // instantiated, `Cat`'s table entry for the removed `sound` points to the runtime's check.
    // With proof checks trapping, the compiled `new Cat` aborts first.
    let symbol = mangle_method_symbol("Cat", "sound", "()Ljava/lang/String;");
    for (proof_checks, message) in [
        (
            brolgac::ProofChecks::Trust,
            "on an object of class Cat, which reachability analysis found is never instantiated",
        ),
        (
            brolgac::ProofChecks::Trap,
            "allocated an object of class Cat, which reachability analysis counted as never \
             instantiated",
        ),
    ] {
        let out = run_wrong(
            "ReachVirtualOnly.java",
            "ReachVirtualOnly",
            brolgac::testing::WrongAnalysis {
                removed_methods: &[&symbol],
                uninstantiated_classes: &["Cat"],
                ..Default::default()
            },
            proof_checks,
            &[],
        );
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(
            out.status.signal(),
            Some(libc::SIGABRT),
            "{proof_checks:?}: Cat must abort; status {:?}, stderr {stderr}",
            out.status
        );
        assert!(stderr.contains(message), "{proof_checks:?}: {stderr}");
    }
}

/// With proof checks trapping, an object the runtime allocates of a class reachability counted
/// as never instantiated aborts and names the class.
#[test]
fn runtime_allocation_of_uncounted_class_aborts_and_names_it() {
    use std::os::unix::process::ExitStatusExt;

    let wrong = brolgac::testing::WrongAnalysis {
        uninstantiated_classes: &["java/lang/ArithmeticException"],
        ..Default::default()
    };
    let trust = run_wrong(
        "UncountedRuntimeAllocation.java",
        "UncountedRuntimeAllocation",
        wrong,
        brolgac::ProofChecks::Trust,
        &[],
    );
    assert!(trust.status.success(), "{trust:?}");
    assert_eq!(String::from_utf8_lossy(&trust.stdout), "caught / by zero\n");

    let trap = run_wrong(
        "UncountedRuntimeAllocation.java",
        "UncountedRuntimeAllocation",
        wrong,
        brolgac::ProofChecks::Trap,
        &[],
    );
    let stderr = String::from_utf8_lossy(&trap.stderr);
    assert_eq!(trap.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains(
            "allocated an object of class java/lang/ArithmeticException, which reachability \
             analysis counted as never instantiated"
        ),
        "{stderr}"
    );
}

/// With `TrapCircle` and `TrapCat` hidden from devirtualization, it sends calls on them to
/// `TrapSquare` and `TrapDog`. Trusted, the program prints the wrong value; trapped, each call
/// aborts naming the function it is in, the call, and the receiver's class, whether the target
/// was inlined or stayed a call.
#[test]
fn devirtualized_call_on_hidden_class_aborts_and_names_it() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "DevirtTrap";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("DevirtTrap.java")]);
    let exe = workdir.path().join(entry);
    let compile = |proof_checks| {
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks,
                keep_ir_text: true,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                hidden_from_cha: &["TrapCircle", "TrapCat"],
                ..Default::default()
            },
        )
        .expect("compilation with hidden classes must succeed")
    };
    let run = |args: &[&str]| Command::new(&exe).args(args).test_output(entry);

    let trusted = compile(brolgac::ProofChecks::Trust);
    let out = run(&["interface-small"]);
    assert!(out.status.success(), "{out:?}");
    assert!(
        String::from_utf8_lossy(&out.stdout).starts_with("4\n"),
        "the hidden class must get the wrong method when trusted: {out:?}"
    );

    let java_ir = trusted.java_ir();
    let wrapper = |name: &str, desc: &str| mangle_method_symbol(entry, name, desc);
    let cases = [
        (
            "interface-small",
            wrapper("interfaceSmall", "(LTrapShape;)I"),
            "TrapShape.area()I, devirtualized to TrapSquare.area",
            "TrapCircle",
            true,
        ),
        (
            "interface-large",
            wrapper("interfaceLarge", "(LTrapShape;)I"),
            "TrapShape.perimeter(I)I, devirtualized to TrapSquare.perimeter",
            "TrapCircle",
            false,
        ),
        (
            "virtual-small",
            wrapper("virtualSmall", "(LTrapAnimal;)I"),
            "TrapAnimal.legs()I, devirtualized to TrapDog.legs",
            "TrapCat",
            true,
        ),
        (
            "virtual-large",
            wrapper("virtualLarge", "(LTrapAnimal;)Ljava/lang/String;"),
            "TrapAnimal.describe(I)Ljava/lang/String;, devirtualized to TrapDog.describe",
            "TrapCat",
            false,
        ),
    ];
    for (_, caller, _, _, inlined) in &cases {
        let body = extract_func_ir(java_ir, caller);
        assert!(body.contains("java.dispatch_check"), "{body}");
        assert_eq!(
            !body.contains("java.invoke_special"),
            *inlined,
            "{caller} must {} its call:\n{body}",
            if *inlined { "inline" } else { "keep" }
        );
    }

    compile(brolgac::ProofChecks::Trap);
    let out = run(&[]);
    assert!(out.status.success(), "{out:?}");
    for (arg, caller, call, class, _) in cases {
        let out = run(&[arg]);
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert_eq!(out.status.signal(), Some(libc::SIGABRT), "{arg}: {stderr}");
        let expected = format!(
            "a call the optimizer devirtualized in {caller}: {call} dispatches to another method \
             on a receiver of class {class}"
        );
        assert!(stderr.contains(&expected), "{arg}: {stderr}");
    }
}

#[test]
fn devirt_trap_matches_openjdk() {
    assert_fixture_parity_all_modes("DevirtTrap", &[]);
}

#[test]
#[should_panic(expected = "but reachability analysis removed it")]
fn direct_call_to_removed_method_stops_compilation() {
    let symbol = brolga_frontend::mangle_method_symbol("Table", "build", "(I)[I");
    run_with_wrong_analysis("ReachClinitOnly.java", "ReachClinitOnly", &[&symbol], &[]);
}

#[test]
fn reachable_check_is_clean_exactly_when_compile_succeeds() {
    use brolgac::{
        CheckScope, check_program_bytes_with_stdlib, check_reachable_program_bytes_with_stdlib,
    };

    // Gaps only in code that cannot execute: the whole-input check reports them, the reachable
    // check does not, and the program compiles.
    let (workdir, binaries) = javac_with_stdlib(&[fixture("gaps/UnreachableGaps.java")]);
    let whole = check_program_bytes_with_stdlib(program_binaries(&binaries), stdlib_classes())
        .expect("check runs");
    assert_eq!(whole.scope, CheckScope::WholeInput);
    let flagged: Vec<String> = whole
        .program_classes
        .iter()
        .flat_map(|c| c.methods.iter().filter(|m| !m.findings.is_empty()))
        .map(|m| format!("{}.{}", m.findings[0].location.class, m.name))
        .collect();
    for method in [
        "UnreachableGaps.clock",
        "UnreachableGaps.describe",
        "SystemClock.now",
        "NeverInitialized.<clinit>",
        "NeverInitialized.elapsed",
    ] {
        assert!(
            flagged.iter().any(|m| m == method),
            "{method} not in {flagged:?}"
        );
    }
    let reachable = check_reachable_program_bytes_with_stdlib(
        program_binaries(&binaries),
        stdlib_classes(),
        "UnreachableGaps",
    )
    .expect("check runs");
    assert_eq!(
        reachable.scope,
        CheckScope::Reachable {
            entry_class: "UnreachableGaps".to_owned()
        }
    );
    assert_eq!(
        reachable.summary.program_findings,
        0,
        "{}",
        reachable.format_text()
    );
    assert_eq!(
        reachable.summary.stdlib_findings,
        0,
        "{}",
        reachable.format_text()
    );
    compile_program_to_executable_with_opts(
        &binaries,
        "UnreachableGaps",
        runtime_staticlib(),
        &workdir.path().join("UnreachableGaps"),
        OptConfig::all_enabled(),
    )
    .expect("a clean reachable check compiles");

    // A gap reachable only through dispatch, and one only from a class initializer: both modes
    // stop at the same finding.
    let src_dir = TempDir::new().expect("temp dir");
    let programs = [
        (
            "DispatchGap",
            "abstract class Clock { abstract long now(); }\n\
             class FixedClock extends Clock { long now() { return 1; } }\n\
             class SystemClock extends Clock { long now() { return Character.getName(65).length(); } }\n\
             public class DispatchGap {\n\
                 public static void main(String[] args) {\n\
                     Clock c = args.length > 0 ? new SystemClock() : new FixedClock();\n\
                     System.out.println(c.now());\n\
                 }\n\
             }\n",
            ("SystemClock", "now"),
        ),
        (
            "InitGap",
            "class Started { static final long AT = Character.getName(65).length(); static long at() { return AT; } }\n\
             public class InitGap {\n\
                 public static void main(String[] args) { System.out.println(Started.at() > 0); }\n\
             }\n",
            ("Started", "<clinit>"),
        ),
    ];
    for (entry, text, (class, method)) in programs {
        let src = src_dir.path().join(format!("{entry}.java"));
        fs::write(&src, text).expect("write source");
        let (workdir, binaries) = javac_with_stdlib(&[src]);
        let report = check_reachable_program_bytes_with_stdlib(
            program_binaries(&binaries),
            stdlib_classes(),
            entry,
        )
        .expect("check runs");
        let findings: Vec<_> = report
            .program_classes
            .iter()
            .flat_map(|c| c.methods.iter().flat_map(|m| m.findings.iter()))
            .collect();
        assert_eq!(findings.len(), 1, "{}", report.format_text());
        let err = compile_program_to_executable_with_opts(
            &binaries,
            entry,
            runtime_staticlib(),
            &workdir.path().join(entry),
            OptConfig::all_enabled(),
        )
        .err()
        .unwrap_or_else(|| panic!("{entry} must not compile"));
        let finding = err.finding().expect("compile stops at a finding");
        assert_eq!(finding, findings[0]);
        assert_eq!(
            (
                finding.location.class.as_str(),
                finding.location.method_name.as_str()
            ),
            (class, method)
        );
    }
}

#[test]
fn finding_in_inlined_code_names_the_inlined_method() {
    let src_dir = TempDir::new().expect("temp dir");
    let src = src_dir.path().join("InlinedGap.java");
    fs::write(
        &src,
        "public class InlinedGap {\n\
             public static void main(String[] args) {\n\
                 System.out.println(Stamp.of(args.length));\n\
             }\n\
         }\n\
         class Stamp {\n\
             static long of(int base) {\n\
                 return base + Character.getName(65).length();\n\
             }\n\
         }\n",
    )
    .expect("write source");
    let (workdir, binaries) = javac_with_stdlib(&[src]);
    let err = compile_program_to_executable_with_opts(
        &binaries,
        "InlinedGap",
        runtime_staticlib(),
        &workdir.path().join("InlinedGap"),
        OptConfig::all_enabled(),
    )
    .expect_err("Character.getName is unsupported");
    let location = &err.finding().expect("compile stops at a finding").location;
    assert_eq!(
        (location.class.as_str(), location.method_name.as_str()),
        ("Stamp", "of"),
        "{location:?}"
    );
    assert_eq!(location.bytecode_offset, Some(3), "{location:?}");
    assert_eq!(location.line, Some(8), "{location:?}");
}

/// A static field of a class missing from the program is the same finding with the optimizer on
/// as with it off. Load elimination leaves such a load where it is, in a loop or repeated.
#[test]
fn static_field_of_a_missing_class_is_the_same_finding_with_the_optimizer() {
    let (workdir, binaries) = javac_with_stdlib(&[fixture("findings/StaticOfMissingClass.java")]);
    let finding = |label: &str, config: OptConfig| {
        compile_program_to_executable_with_opts(
            &binaries,
            "StaticOfMissingClass",
            runtime_staticlib(),
            &workdir.path().join(format!("StaticOfMissingClass-{label}")),
            config,
        )
        .expect_err("MemoryType is not in the library")
        .finding()
        .expect("compile stops at a finding")
        .clone()
    };
    let unopt = finding("unopt", OptConfig::disabled());
    assert_eq!(
        unopt.kind,
        brolga_frontend::FindingKind::UnresolvedField {
            owner: "java/lang/management/MemoryType".to_owned(),
            name: "HEAP".to_owned(),
            descriptor: "Ljava/lang/management/MemoryType;".to_owned(),
            is_static: true,
            missing_class: Some("java/lang/management/MemoryType".to_owned()),
        },
        "{unopt:?}"
    );
    assert_eq!(finding("opt", OptConfig::all_enabled()), unopt);
}

/// A qualified enum label on an enum missing from the program is an unresolved field at the
/// label, with the optimizer on as with it off.
#[test]
fn enum_label_of_a_missing_class_is_the_same_finding_with_the_optimizer() {
    let (workdir, binaries) =
        javac_with_stdlib(&[fixture("findings/EnumLabelOfMissingClass.java")]);
    let finding = |label: &str, config: OptConfig| {
        compile_program_to_executable_with_opts(
            &binaries,
            "EnumLabelOfMissingClass",
            runtime_staticlib(),
            &workdir
                .path()
                .join(format!("EnumLabelOfMissingClass-{label}")),
            config,
        )
        .expect_err("MemoryType is not in the library")
        .finding()
        .expect("compile stops at a finding")
        .clone()
    };
    let unopt = finding("unopt", OptConfig::disabled());
    assert_eq!(
        unopt.kind,
        brolga_frontend::FindingKind::UnresolvedField {
            owner: "java/lang/management/MemoryType".to_owned(),
            name: "HEAP".to_owned(),
            descriptor: "Ljava/lang/management/MemoryType;".to_owned(),
            is_static: true,
            missing_class: Some("java/lang/management/MemoryType".to_owned()),
        },
        "{unopt:?}"
    );
    assert_eq!(
        (
            unopt.location.class.as_str(),
            unopt.location.method_name.as_str()
        ),
        ("EnumLabelOfMissingClass", "name"),
        "{unopt:?}"
    );
    assert_eq!(finding("opt", OptConfig::all_enabled()), unopt);
}

#[test]
fn field_facts_match_openjdk() {
    assert_fixture_parity_all_modes("FieldFacts", &[]);
}

/// Each rule proves its positive case and declines its negative ones: a null write, `this`
/// escaping, a superclass constructor reading an override, a read on a path that skips the store,
/// a delegated constructor that may not assign, a store through a local that may not hold `this`,
/// a static written outside its initializer or read
/// while it runs, a null argument, and a call the resolver cannot tie to one method.
#[test]
fn field_facts_prove_safe_fields_and_decline_each_hazard() {
    use brolga_frontend::mangle_method_symbol;

    let entry = "FieldFacts";
    let (_workdir, binaries) = javac_with_stdlib(&[fixture("FieldFacts.java")]);
    let outcome =
        brolgac::testing::field_fact_outcome(&binaries, entry, &OptConfig::all_enabled()).unwrap();
    let field = |class: &str, name: &str| format!("FieldFacts${class}.{name}");
    let mut failures = Vec::new();
    for f in [field("Box", "value"), field("Early", "label")] {
        if !outcome.fields.contains(&f) {
            failures.push(format!("{f} is not proven"));
        }
    }
    for f in [
        field("MaybeBox", "value"),
        field("Leak", "name"),
        field("Late", "label"),
        field("SelfRead", "text"),
        field("Delegating", "tag"),
        field("AliasStore", "f"),
        field("AliasMerge", "f"),
    ] {
        if outcome.fields.contains(&f) {
            failures.push(format!("{f} must not be proven"));
        }
    }
    for f in [field("Registry", "NAMES"), field("Broken", "VALUE")] {
        if !outcome.statics.contains(&f) {
            failures.push(format!("{f} is not proven"));
        }
    }
    for f in [
        field("Registry", "later"),
        field("Cycle", "VALUE"),
        "java/lang/System.out".to_owned(),
    ] {
        if outcome.statics.contains(&f) {
            failures.push(format!("{f} must not be proven"));
        }
    }
    let measure = mangle_method_symbol(entry, "measure", "(Ljava/lang/StringBuilder;)I");
    if !outcome.params.contains(&(measure.clone(), 0)) {
        failures.push(format!("{measure} parameter 0 is not proven"));
    }
    for (symbol, param) in [
        (
            mangle_method_symbol(entry, "absent", "(Ljava/lang/StringBuilder;)Z"),
            0,
        ),
        (
            mangle_method_symbol("FieldFacts$Outer", "secret", "(Ljava/lang/String;)V"),
            1,
        ),
    ] {
        if outcome.params.contains(&(symbol.clone(), param)) {
            failures.push(format!("{symbol} parameter {param} must not be proven"));
        }
    }
    assert!(failures.is_empty(), "{failures:#?}\n{outcome:#?}");
}

/// With one premise unchecked, the fact it guarded is wrong, and the proof check on the read or
/// at the method's entry aborts the scenario that breaks it, naming the field or parameter.
///
/// `streams` turns off `InertPrefix` too, because `System`'s initializer runs other code before
/// its stores and would block the fact on its own.
///
/// `EveryCallSeen` has no case. Devirtualization turns a nestmate's `invokevirtual` of a private
/// method into a direct call before the null-check pass runs, so `nestmate` gets its null
/// argument counted; `field_facts_prove_safe_fields_and_decline_each_hazard` checks that.
#[test]
fn each_unchecked_field_premise_trips_its_proof_check() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;
    use brolgac::FieldPremise;

    let absent = mangle_method_symbol("FieldFacts", "absent", "(Ljava/lang/StringBuilder;)Z");
    let held =
        |f: &str| format!("FieldFacts${f} held null, which the optimizer proved it never does");
    // A folded comparison with null can meet the wrong fact before the read's own check does,
    // when inlining puts the comparison beside the null store or call.
    let folded = "a null comparison the optimizer folded met a null value";
    let received = |p: usize, f: &str| {
        format!("parameter {p} of {f} received null, which the optimizer proved no call passes")
    };
    let cases = [
        (
            "written",
            &[FieldPremise::NonnullWrites][..],
            held("MaybeBox.value"),
        ),
        (
            "leak",
            &[FieldPremise::NoEscapeBeforeStore],
            held("Leak.name"),
        ),
        (
            "superRead",
            &[FieldPremise::SafeConstructorCalls],
            held("Late.label"),
        ),
        (
            "selfRead",
            &[FieldPremise::NoReadBeforeStore],
            held("SelfRead.text"),
        ),
        (
            "delegate",
            &[FieldPremise::StoreOnEveryPath],
            held("Delegating.tag"),
        ),
        (
            "aliasStore",
            &[FieldPremise::ExactReceiver],
            held("AliasStore.f"),
        ),
        (
            "aliasMerge",
            &[FieldPremise::ExactReceiver],
            held("AliasMerge.f"),
        ),
        (
            "staticCycle",
            &[FieldPremise::InertPrefix],
            format!(
                "{} held null, which the optimizer proved it never does",
                brolga_frontend::mangle_field_symbol(
                    "FieldFacts$Cycle",
                    "VALUE",
                    "LFieldFacts$Token;"
                )
            ),
        ),
        (
            "params",
            &[FieldPremise::NonnullArguments],
            received(0, &absent),
        ),
        (
            "streams",
            &[FieldPremise::NoRuntimeWrites, FieldPremise::InertPrefix],
            format!(
                "{} held null, which the optimizer proved it never does",
                brolga_frontend::mangle_field_symbol(
                    "java/lang/System",
                    "out",
                    "Ljava/io/PrintStream;"
                )
            ),
        ),
    ];
    let mut failures = Vec::new();
    let (workdir, binaries) = javac_with_stdlib(&[fixture("FieldFacts.java")]);
    for (scenario, premises, message) in cases {
        let out = run_binaries_wrong(
            &workdir,
            &binaries,
            "FieldFacts",
            brolgac::testing::WrongAnalysis {
                ignored_field_premises: premises,
                ..Default::default()
            },
            OptConfig {
                proof_checks: brolgac::ProofChecks::Trap,
                ..OptConfig::all_enabled()
            },
            &[scenario],
        );
        let stderr = String::from_utf8_lossy(&out.stderr);
        let caught = stderr.contains(&message) || stderr.contains(folded);
        if out.status.signal() != Some(libc::SIGABRT) || !caught {
            failures.push(format!(
                "{scenario} without {premises:?}: {:?}\n{stderr}",
                out.status
            ));
        }
    }
    assert!(failures.is_empty(), "{failures:#?}");
}

/// Replaces the program class `name` among `binaries` with what `patch` makes of it. Program
/// classes follow the library's, so the search runs from the end.
fn patch_class(
    binaries: &mut [Vec<u8>],
    name: &str,
    patch: impl FnOnce(&mut ristretto_classfile::ClassFile),
) {
    use ristretto_classfile::ClassFile;

    let named = |bytes: &Vec<u8>| {
        ClassFile::from_bytes(bytes)
            .is_ok_and(|c| c.class_name().is_ok_and(|n| n.to_rust_string() == name))
    };
    let at = binaries
        .iter()
        .rposition(named)
        .unwrap_or_else(|| panic!("no class {name}"));
    let mut class = ClassFile::from_bytes(&binaries[at]).expect("parse the class");
    patch(&mut class);
    let mut bytes = Vec::new();
    class.to_bytes(&mut bytes).expect("serialize the class");
    binaries[at] = bytes;
}

/// Writes each `(file name, text)` source into a temporary folder and compiles them with the
/// library, returning the class folder and the binaries.
fn javac_sources_with_stdlib(sources: &[(&str, &str)]) -> (TempDir, Vec<Vec<u8>>) {
    let src = TempDir::new().expect("temp dir");
    let paths: Vec<PathBuf> = sources
        .iter()
        .map(|(file, text)| {
            let path = src.path().join(file);
            fs::write(&path, text).expect("write source");
            path
        })
        .collect();
    javac_with_stdlib(&paths)
}

/// The deep review's reproducer for a caught constructor call. `Sub(boolean)` puts `super(fail)`
/// in a handler range whose handler returns normally, which the JVM's verifier rejects. When
/// `Base(true)` throws, `Sub`'s constructor returns with `f` still null, so no fact may rest on
/// `super(...)` having run. The JVM cannot run the class, so the program built with the
/// optimizer off is the oracle.
#[test]
fn a_caught_superclass_constructor_call_anchors_nothing() {
    use std::os::unix::process::ExitStatusExt;

    use brolgac::FieldPremise;
    use ristretto_classfile::attributes::{ExceptionTableEntry, Instruction};

    let (workdir, mut binaries) = javac_sources_with_stdlib(&[
        (
            "Base.java",
            "public class Base { public final String f; public Base(boolean fail) { \
             if (fail) { throw new IllegalStateException(\"boom\"); } this.f = \"ok\"; } }",
        ),
        (
            "Sub.java",
            "public final class Sub extends Base { public Sub(boolean fail) { super(fail); } \
             public static void main(String[] args) { \
             System.out.println(\"good=\" + new Base(false).f.length()); \
             Sub s = new Sub(true); System.out.println(\"sub.f null=\" + (s.f == null)); \
             try { System.out.println(\"sub.f len=\" + s.f.length()); } \
             catch (NullPointerException e) { System.out.println(\"caught NPE\"); } } }",
        ),
    ]);
    patch_class(&mut binaries, "Sub", |class| {
        let (code, handlers) = method_code(class, "<init>", "(Z)V");
        assert!(
            matches!(
                code.as_slice(),
                [
                    Instruction::Aload_0,
                    Instruction::Iload_1,
                    Instruction::Invokespecial(_),
                    Instruction::Return
                ]
            ),
            "{code:?}"
        );
        // Bytes 0 to 5 hold the call; the handler at byte 6 drops the exception and returns.
        code.extend([Instruction::Pop, Instruction::Return]);
        handlers.push(ExceptionTableEntry {
            range_pc: 0..5,
            handler_pc: 6,
            catch_type: 0,
        });
    });
    let run = |wrong, opt| run_binaries_wrong(&workdir, &binaries, "Sub", wrong, opt, &[]);
    let expected = run(Default::default(), OptConfig::disabled());
    assert!(expected.status.success(), "{expected:?}");
    let expected = String::from_utf8_lossy(&expected.stdout).into_owned();
    assert!(expected.contains("sub.f null=true"), "{expected}");
    for proof_checks in [brolgac::ProofChecks::Trust, brolgac::ProofChecks::Trap] {
        let out = run(
            Default::default(),
            OptConfig {
                proof_checks,
                ..OptConfig::all_enabled()
            },
        );
        assert!(out.status.success(), "{proof_checks:?}: {out:?}");
        assert_eq!(
            String::from_utf8_lossy(&out.stdout),
            expected,
            "{proof_checks:?}"
        );
    }
    let mutated = run(
        brolgac::testing::WrongAnalysis {
            ignored_field_premises: &[FieldPremise::NormalCompletion],
            ..Default::default()
        },
        OptConfig {
            proof_checks: brolgac::ProofChecks::Trap,
            ..OptConfig::all_enabled()
        },
    );
    let stderr = String::from_utf8_lossy(&mutated.stderr);
    assert_eq!(mutated.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains("Base.f held null, which the optimizer proved it never does")
            || stderr.contains("a null comparison the optimizer folded met a null value"),
        "{stderr}"
    );
}

/// `EveryCallSeen` holds a parameter fact back while a dispatched call may reach the method
/// unseen. `javac` 25 calls a private method with `invokevirtual` even inside its own class, so
/// the test patches `Outer.direct` to `invokespecial`, as older compilers emit. With
/// devirtualization off, that call passing a string is the only one the gathering run sees, and
/// the nestmate's `invokevirtual` passing null is not.
#[test]
fn ignoring_every_call_seen_trips_its_proof_check() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;
    use brolgac::FieldPremise;
    use ristretto_classfile::attributes::Instruction;

    let (workdir, mut binaries) = javac_with_stdlib(&[fixture("FieldFacts.java")]);
    patch_class(&mut binaries, "FieldFacts$Outer", |class| {
        let (code, _) = method_code(class, "direct", "()V");
        let call = code
            .iter_mut()
            .find(|i| matches!(i, Instruction::Invokevirtual(_)))
            .expect("direct calls secret");
        let Instruction::Invokevirtual(method) = *call else {
            unreachable!()
        };
        *call = Instruction::Invokespecial(method);
    });
    let no_devirt = OptConfig {
        cha_devirt: false,
        proof_checks: brolgac::ProofChecks::Trap,
        ..OptConfig::all_enabled()
    };
    let run = |wrong, opt| {
        run_binaries_wrong(&workdir, &binaries, "FieldFacts", wrong, opt, &["nestmate"])
    };
    let expected = run(Default::default(), OptConfig::disabled());
    assert!(expected.status.success(), "{expected:?}");
    let honest = run(Default::default(), no_devirt.clone());
    assert!(honest.status.success(), "{honest:?}");
    assert_eq!(honest.stdout, expected.stdout);

    let mutated = run(
        brolgac::testing::WrongAnalysis {
            ignored_field_premises: &[FieldPremise::EveryCallSeen],
            ..Default::default()
        },
        no_devirt,
    );
    let stderr = String::from_utf8_lossy(&mutated.stderr);
    let secret = mangle_method_symbol("FieldFacts$Outer", "secret", "(Ljava/lang/String;)V");
    assert_eq!(mutated.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains(&format!(
            "parameter 1 of {secret} received null, which the optimizer proved no call passes"
        )) || stderr.contains("a null comparison the optimizer folded met a null value"),
        "{stderr}"
    );
}

#[test]
fn lambdas_over_library_supertypes_match_openjdk() {
    assert_fixture_parity_all_modes("LambdaLibraryTypes", &[]);
}

/// A `bastore` stores through the array's own kind when a type fact names it, so only a store
/// that cannot name its array pays for the run-time look at the array's class. The program's own
/// functions are the ones that carry the fixture's name.
#[test]
fn byte_stores_through_a_known_array_kind_need_no_run_time_check() {
    let (unopt, opt) = assert_fixture_parity_keeping_every_body("ByteStoreKinds");
    let own = |ir: &str| -> String {
        ir.split("builtin.func @")
            .filter(|func| {
                func.lines()
                    .next()
                    .is_some_and(|h| h.contains("ByteStoreKinds"))
            })
            .collect()
    };
    let before = own(unopt.jrt_ir());
    assert!(
        before.contains("byte_or_boolean"),
        "the unoptimized build keeps the run-time check\n{before}"
    );
    if !optimizer_runs() {
        return;
    }
    let after = own(opt.jrt_ir());
    assert!(!after.contains("byte_or_boolean"), "{after}");
}

#[test]
fn a_function_whose_every_call_was_inlined_is_not_compiled() {
    let entry = "UncalledFunctions";
    let (unopt, opt) = assert_fixture_parity_keeping_ir(entry);
    let inlined = [
        static_symbol(entry, "middle", "(I)I"),
        static_symbol(entry, "inner", "(I)I"),
        static_symbol("UncalledFunctions$Point", "<init>", "(II)V"),
        static_symbol(entry, "recover", "()V"),
        // Its only call is in `recover`, which is left out too.
        static_symbol(entry, "deep", "(I)I"),
    ];
    let compiled = |ir: &str, symbol: &str| ir.contains(&format!("builtin.func @{symbol}:"));
    let left_out = |ir: &str, symbol: &str| {
        ir.contains(&format!("jrt.uncalled_method builtin.string \"{symbol}\""))
    };
    for symbol in &inlined {
        assert!(
            compiled(unopt.jrt_ir(), symbol),
            "without inlining, {symbol} has its caller"
        );
        if optimizer_runs() {
            assert!(left_out(opt.jrt_ir(), symbol), "{symbol} is left out");
            assert!(!compiled(opt.jrt_ir(), symbol), "{symbol} is not lowered");
        }
    }
    let large = static_symbol(entry, "large", "(I)I");
    assert!(compiled(opt.jrt_ir(), &large), "{large} is still called");
}

fn static_symbol(class: &str, name: &str, descriptor: &str) -> String {
    brolga_frontend::mangle_method_symbol(class, name, descriptor)
}

/// Leaving out a function that something still names fails the compile, for each way a function
/// can be named.
#[test]
fn leaving_out_a_referenced_function_fails_the_compile() {
    let entry = "UncalledFunctions";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("UncalledFunctions.java")]);
    let exe = workdir.path().join(entry);
    let main = static_symbol(entry, "main", "([Ljava/lang/String;)V");
    let system = "java/lang/System";
    let thread = "java/lang/Thread";
    let color_values = static_symbol(
        "UncalledFunctions$Color",
        "values",
        "()[LUncalledFunctions$Color;",
    );
    // Each function, and a referrer the failure must report for it.
    let cases = [
        (
            static_symbol(entry, "large", "(I)I"),
            format!("a call in `{main}`"),
        ),
        (
            static_symbol("UncalledFunctions$Square", "area", "()I"),
            "the vtable of UncalledFunctions$Square".to_owned(),
        ),
        (
            static_symbol("UncalledFunctions$Hello", "greet", "()I"),
            "the itable of UncalledFunctions$Hello".to_owned(),
        ),
        // A method reference's closure.
        (
            static_symbol("UncalledFunctions$$Lambda$1", "run", "()V"),
            "the itable of UncalledFunctions$$Lambda$1".to_owned(),
        ),
        // A method the runtime calls back, from string concatenation.
        (
            static_symbol(
                "UncalledFunctions$Named",
                "toString",
                "()Ljava/lang/String;",
            ),
            "the vtable of UncalledFunctions$Named".to_owned(),
        ),
        (
            static_symbol("UncalledFunctions$Late", "<clinit>", "()V"),
            "the initialization record of UncalledFunctions$Late".to_owned(),
        ),
        // An initializer that runs before `main`.
        (
            static_symbol("UncalledFunctions$Squares", "<clinit>", "()V"),
            "a call in `main`".to_owned(),
        ),
        (main.clone(), "a call in `main`".to_owned()),
        (
            static_symbol(system, "__jrtUncaught", "(Ljava/lang/Throwable;)V"),
            "a call in `main`".to_owned(),
        ),
        (
            static_symbol(thread, "__jrtMainEnded", "()V"),
            "a call in `main`".to_owned(),
        ),
        (
            static_symbol("brolga/internal/ShutdownHooks", "__jrtRun", "()V"),
            "the shutdown hook runner registration".to_owned(),
        ),
        (
            static_symbol(thread, "__jrtRun", "(Ljava/lang/Thread;)V"),
            "the task runner registration".to_owned(),
        ),
        (
            static_symbol(
                "brolga/internal/ClassInitErrors",
                "thrown",
                "(Ljava/lang/Throwable;)Ljava/lang/Throwable;",
            ),
            "the class initialization helper registration".to_owned(),
        ),
        (
            color_values.clone(),
            "the enum values registration".to_owned(),
        ),
        // A devirtualized and inlined call keeps only its proof check.
        (
            static_symbol("UncalledFunctions$Only", "value", "()I"),
            format!("a dispatch check in `{main}`"),
        ),
    ];
    for (symbol, referrer) in cases {
        let failure = std::panic::catch_unwind(|| {
            brolgac::testing::compile_program_removing(
                &binaries,
                entry,
                runtime_staticlib(),
                &exe,
                OptConfig {
                    proof_checks: ProofChecks::Trap,
                    ..OptConfig::all_enabled()
                },
                brolgac::testing::WrongAnalysis {
                    left_out: &[symbol.as_str()],
                    ..Default::default()
                },
            )
            .map(|_| ())
        })
        .expect_err(&format!("leaving out {symbol} must fail the compile"));
        let message = failure
            .downcast_ref::<String>()
            .expect("an assertion panics with its message");
        let line = format!("{referrer} names `{symbol}`");
        assert!(message.contains(&line), "no `{line}` in: {message}");
    }
}

/// A gap in code that the optimizer would remove stops every build, as it stops the reachable
/// check. One fixture's gap is in a handler, and the other's is in a function that only a handler
/// calls.
#[test]
fn a_gap_the_optimizer_would_remove_stops_every_build() {
    use brolga_frontend::FindingKind;
    use brolgac::check_reachable_program_bytes_with_stdlib;

    for entry in ["GapInRemovedHandler", "GapInUncalledFunction"] {
        let (workdir, binaries) = javac_with_stdlib(&[fixture(&format!("findings/{entry}.java"))]);
        let check = check_reachable_program_bytes_with_stdlib(
            program_binaries(&binaries),
            stdlib_classes(),
            entry,
        )
        .expect("check runs");
        let listed: Vec<_> = check
            .program_classes
            .iter()
            .flat_map(|class| &class.methods)
            .flat_map(|method| method.findings.clone())
            .collect();
        assert!(
            matches!(
                &listed[..],
                [gap] if matches!(&gap.kind, FindingKind::UnresolvedMethod { name, .. } if name == "getDeclaredMethods")
            ),
            "{}",
            check.format_text()
        );

        for (label, config) in [
            ("unopt", OptConfig::disabled()),
            ("opt", OptConfig::all_enabled()),
        ] {
            let error = compile_program_to_executable_with_opts(
                &binaries,
                entry,
                runtime_staticlib(),
                &workdir.path().join(format!("{entry}-{label}")),
                config,
            )
            .expect_err("reflection is not supported");
            assert_eq!(error.findings(), listed, "{entry}, {label}");
        }
    }
}

/// The loops whose bounds are tested once before them throw where the JVM throws, with every
/// element before it written.
#[test]
fn a_loop_with_its_bounds_tested_before_it_runs_as_it_did() {
    let (_, opt) = assert_fixture_parity_keeping_every_body("LoopBounds");
    if optimizer_runs() {
        assert!(opt.opt_stats.loops_versioned > 0, "{:?}", opt.opt_stats);
    }
}

/// With the tests before a versioned loop allowing one element past the array, as a wrong
/// optimizer would, the copy's access of that element aborts when proof checks trap.
#[test]
fn a_loop_bound_tested_too_widely_aborts_at_the_access() {
    use std::os::unix::process::ExitStatusExt;

    use brolga_frontend::mangle_method_symbol;

    let entry = "LoopBoundsTrap";
    let (workdir, binaries) = javac_with_stdlib(&[fixture("LoopBoundsTrap.java")]);
    let fill = mangle_method_symbol(entry, "fill", "([JI)V");
    let planted = [fill.as_str()];
    let run = |name: &str, loop_bounds_widened, args: &[&str]| {
        let exe = workdir.path().join(name);
        brolgac::testing::compile_program_removing(
            &binaries,
            entry,
            runtime_staticlib(),
            &exe,
            OptConfig {
                proof_checks: ProofChecks::Trap,
                inline: false,
                ..OptConfig::all_enabled()
            },
            brolgac::testing::WrongAnalysis {
                loop_bounds_widened,
                ..Default::default()
            },
        )
        .expect("compilation must succeed");
        Command::new(&exe).args(args).test_output(entry)
    };
    let honest = run("honest", &[], &["past"]);
    assert_eq!(honest.status.code(), Some(0), "{honest:?}");
    assert_eq!(
        String::from_utf8_lossy(&honest.stdout),
        "Index 4 out of bounds for length 4\n3\n"
    );

    let trapped = run("trapped", &planted, &["past"]);
    let stderr = String::from_utf8_lossy(&trapped.stderr);
    assert_eq!(trapped.status.signal(), Some(libc::SIGABRT), "{stderr}");
    assert!(
        stderr.contains(&format!(
            "an array bounds check the optimizer removed failed in {fill}"
        )),
        "{stderr}"
    );
}

/// A function with a large frame checks the stack even where it cannot recurse. A thread that
/// calls a chain of them with its stack used up gets a `StackOverflowError`.
#[test]
fn a_chain_of_large_frames_at_the_end_of_a_stack_throws_instead_of_crashing() {
    // Sixteen frames of 2,500 longs are more than the 256 KB a thread keeps below its limit.
    const METHODS: usize = 16;
    const LONGS: usize = 2500;
    let class_name = "DeepBigFrames";
    let mut source = format!(
        "public class {class_name} {{
    static void dive(long[] data) {{
        try {{
            dive(data);
        }} catch (StackOverflowError deepest) {{
            try {{
                f0(data);
            }} catch (StackOverflowError expected) {{
            }}
        }}
    }}
    public static void main(String[] args) throws InterruptedException {{
        long[] data = new long[{LONGS}];
        Thread thread = new Thread(() -> {{
            dive(data);
            System.out.println(\"returned\");
        }});
        thread.start();
        thread.join();
    }}
"
    );
    for method in 0..METHODS {
        source += &format!("    static long f{method}(long[] data) {{\n");
        for i in 0..LONGS {
            source += &format!("        long v{i} = data[{i}];\n");
        }
        // The values are loaded before the call and used after it, so the frame holds them.
        if method + 1 < METHODS {
            source += &format!("        long sum = f{}(data);\n", method + 1);
        } else {
            source += "        long sum = 1;\n";
        }
        for i in 0..LONGS {
            source += &format!("        sum = 31 * sum + v{i};\n");
        }
        source += "        return sum;\n    }\n";
    }
    source += "}\n";
    let dir = TempDir::new().expect("failed to create temp dir");
    let path = dir.path().join(format!("{class_name}.java"));
    fs::write(&path, source).expect("failed to write the source");
    assert_multi_source_differential_parity(
        &[path],
        class_name,
        test_build(OptConfig::all_enabled()),
    );
}

/// A small `if` whose sides only compute becomes `jrt.select`. A side that could trap or touch
/// memory keeps its jump, and so does a multiplication or a value that the condition waits for.
#[test]
fn small_ifs_become_selects_and_match_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_every_body("IfSelect");
    if !optimizer_runs() {
        return;
    }
    assert!(opt.opt_stats.selects > 0, "{:?}", opt.opt_stats);
    for name in [
        "_count_",
        "_choose_",
        "_clamp_",
        "_bothSides_",
        "_swapped_",
        "_longs_",
        "_nested_",
        "_three_",
        "_search_",
    ] {
        let ir = extract_func_ir(opt.jrt_ir(), name);
        assert!(ir.contains("jrt.select"), "{name}: {ir}");
    }
    for name in ["_largest_", "_scaled_", "_divide_", "_outside_", "_field_"] {
        let ir = extract_func_ir(opt.jrt_ir(), name);
        assert!(!ir.contains("jrt.select"), "{name}: {ir}");
    }
    // A floating-point value stays behind its jump: x86-64 emits its `select` as one.
    let floats = opt
        .jrt_ir()
        .lines()
        .find(|line| line.contains("jrt.select") && line.contains("builtin.fp"));
    assert_eq!(floats, None);
}

/// The number of `jrt.select`s in each named method of a lowered program.
fn selects_in<'a, const N: usize>(jrt_ir: &str, names: [&'a str; N]) -> [(&'a str, usize); N] {
    names.map(|name| {
        let body = extract_func_ir(jrt_ir, name);
        (name, body.matches("jrt.select").count())
    })
}

/// A signal check or a throw beside a small `if` keeps its jump.
#[test]
fn small_ifs_beside_polls_and_throws_match_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_every_body("IfSelectStops");
    if !optimizer_runs() {
        return;
    }
    let names = [
        "_besideBackEdge_",
        "_continuing_",
        "_nestedThrow_",
        "_spinBesideBackEdge_",
        "_spinContinuing_",
        "_spinNestedThrow_",
    ];
    for name in names {
        let body = extract_func_ir(opt.jrt_ir(), name);
        assert!(body.contains("jrt.poll_signal"), "{name}: {body}");
    }
    // A check is at the head of its loop, so an `if` that jumps there from both sides converts.
    // The `if` around a throw stays, as does the one inside it.
    let expected = [1, 2, 1, 1, 2, 0];
    assert_eq!(selects_in(opt.jrt_ir(), names).map(|(_, n)| n), expected);
}

/// Locals that share a slot number, one that is never read again, and narrow values.
#[test]
fn selects_of_less_plain_locals_match_openjdk() {
    let (_, opt) = assert_fixture_parity_keeping_every_body("IfSelectLocals");
    if !optimizer_runs() {
        return;
    }
    let names = [
        "_reused_",
        "_temporaries_",
        "_unread_",
        "_unset_",
        "_booleans_",
        "_bytes_",
        "_chars_",
        "_shorts_",
        "_equalValues_",
    ];
    // `temporaries` writes three locals, and so keeps its jump. In `equalValues` only the two
    // constants are two values.
    let expected = [2, 0, 2, 2, 4, 1, 1, 1, 1];
    assert_eq!(selects_in(opt.jrt_ir(), names).map(|(_, n)| n), expected);
}
