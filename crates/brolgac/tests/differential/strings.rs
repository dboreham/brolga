//! Strings, characters, numbers, formatting, regular expressions and other value classes.

use std::cell::RefCell;
use std::collections::BTreeSet;
use std::{
    fs,
    path::PathBuf,
    process::{Command, Stdio},
};

use brolgac::OptConfig;
use tempfile::TempDir;

use super::common::{
    CachedJavac, assert_fixture_parity_all_modes, assert_fixture_parity_keeping_ir,
    assert_fixture_parity_with_stdin, build_fixture_natively, collect_files_with_ext,
    compile_and_run_classpath, compile_program_to_executable_with_opts, java_classpath,
    javac_command, run_fixture_natively, run_tool, runtime_staticlib, stdin_file, stdlib_classes,
    stdlib_dir, under_asan, under_gc_stress, workspace_root,
};
use crate::{
    oracle, regex_battery,
    test_program::{self, TestProgram},
};

/// Which `StringBuffer` methods take the buffer's monitor, and whether their callbacks run under
/// it, row for row against the JVM's lock map.
#[test]
fn string_buffer_locks_what_the_jvm_locks() {
    assert_fixture_parity_all_modes("LockMapBuffer", &[]);
}

/// A `StringBuffer` append or insert whose argument's callback yields halfway runs under the
/// buffer's monitor, so another thread that reads or appends sees only whole appends.
#[test]
fn string_buffer_appends_stay_whole_when_a_callback_yields() {
    assert_fixture_parity_all_modes("BufferAppendYields", &[]);
}

/// Calls that read a `StringBuffer` argument wait for its monitor as the JVM's do, except
/// `compareTo`, which locks only the receiver.
#[test]
fn string_buffer_readers_wait_for_its_monitor() {
    assert_fixture_parity_all_modes("BufferReaders", &[]);
}

#[test]
fn explanation_replacements_match_openjdk() {
    assert_fixture_parity_all_modes("ExplanationReplacements", &[]);
}

#[test]
fn most_used_lang_members_match_openjdk() {
    assert_fixture_parity_all_modes("MembersLang", &[]);
}

#[test]
fn lang_math_matches_openjdk() {
    assert_fixture_parity_all_modes("LangMath", &[]);
}

#[test]
fn lang_boxes_match_openjdk() {
    assert_fixture_parity_all_modes("LangBoxes", &[]);
}

#[test]
fn string_surrogates_match_openjdk() {
    assert_fixture_parity_all_modes("StringSurrogates", &[]);
}

#[test]
fn string_members_match_openjdk() {
    assert_fixture_parity_all_modes("StringMembers", &[]);
}

/// Literals share identity across classes, constants, dynamic interning and class names,
/// including a weak reference kept after a literal's first execution.
#[test]
fn literals_keep_identity_and_lifetime_across_sources() {
    assert_fixture_parity_all_modes("LiteralIdentity", &[]);
}

/// The first `intern()` of a string returns that string, and a later equal string returns it
/// too, with a collection on every allocation as well.
#[test]
fn string_intern_returns_the_first_string_as_on_the_jvm() {
    assert_fixture_parity_all_modes("StringInternIdentity", &[]);
    assert_fixture_parity_all_modes("StringInternIdentity", &[("JRT_GC_STRESS", "1")]);
}

/// A string from every source hashes as on the JVM, before and after a collection. Under stress
/// each collection computes every stored hash again.
#[test]
fn a_string_from_every_source_hashes_as_on_the_jvm() {
    for stress in ["0", "1"] {
        assert_fixture_parity_with_stdin(
            "StringStoredHash",
            &[
                ("STORED_HASH", "from the environment"),
                ("JRT_GC_STRESS", stress),
            ],
            Some(b"a line\nanother line\n\nf5a5a608\n"),
        );
    }
}

#[test]
fn string_builder_members_match_openjdk() {
    assert_fixture_parity_all_modes("StringBuilderMembers", &[]);
}

#[test]
fn documented_library_methods_match_openjdk() {
    assert_fixture_parity_all_modes("DocumentedMethods", &[]);
}

#[test]
fn number_text_matches_openjdk() {
    assert_fixture_parity_all_modes("NumberText", &[]);
}

#[test]
fn number_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("NumberParsing", &[]);
}

#[test]
fn what_a_matcher_holds_between_match_operations_matches_openjdk() {
    assert_fixture_parity_all_modes("MatcherState", &[]);
}

#[test]
fn float_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("FloatParsing", &[]);
}

#[test]
fn long_decimal_numerals_match_openjdk() {
    assert_fixture_parity_all_modes("LongDecimals", &[]);
}

#[test]
fn character_properties_match_openjdk_for_every_code_point() {
    assert_fixture_parity_all_modes("CharacterChecksum", &[]);
    assert_fixture_parity_all_modes("CharacterAscii", &[]);
}

#[test]
fn character_unicode_block_matches_openjdk() {
    assert_fixture_parity_all_modes("CharacterUnicodeBlock", &[]);
}

fn assert_links_no_character_table(ir: &str) {
    for call in [
        "jrt_string_to_upper_case",
        "jrt_string_to_lower_case",
        "jrt_string_equals_ignore_case",
        "jrt_char_to_upper_case",
        "jrt_char_to_lower_case",
        "jrt_char_type",
    ] {
        // Quoted, so the record of a removed method, `jnative_unused_jrt_…`, does not count.
        assert!(!ir.contains(&format!("\"{call}")), "calls {call}\n{ir}");
    }
}

#[test]
fn code_point_messages_match_openjdk() {
    assert_fixture_parity_all_modes("CodePointMessages", &[]);
}

#[test]
fn charset_names_match_openjdk() {
    assert_fixture_parity_all_modes("CharsetNames", &[]);
}

#[test]
fn coders_of_array_buffers_match_openjdk_and_their_other_buffers() {
    assert_fixture_parity_all_modes("CoderBlocks", &[]);
}

#[test]
fn readers_and_writers_code_text_that_arrives_in_pieces_as_openjdk_does() {
    assert_fixture_parity_all_modes("CoderStreams", &[]);
}

/// Looking a charset up by name links no character table.
#[test]
fn only_a_program_that_uses_case_or_properties_links_tables_beside_a_charset_name() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("CharsetsByNameWithoutCharacterTables");
    assert_links_no_character_table(optimized.jrt_ir());
}

/// Checking a code point and reading escapes link no character table, messages included.
#[test]
fn only_a_program_that_uses_case_or_properties_links_the_character_tables() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("CodePointsWithoutCharacterTables");
    assert_links_no_character_table(optimized.jrt_ir());
}

#[test]
fn boxes_and_primitive_types_match_openjdk() {
    assert_fixture_parity_all_modes("BoxesAndTypes", &[]);
}

/// Integer `/` and `%` are inline Cranelift code with explicit zero and `MIN / -1` handling, so
/// every edge is checked in every mode, caught and uncaught.
#[test]
fn integer_division_matches_openjdk() {
    for fixture in [
        "IntDivision",
        "IntDivisionUncaught",
        "LongRemainderUncaughtConstant",
    ] {
        assert_fixture_parity_all_modes(fixture, &[]);
    }
}

#[test]
fn base64_codec_match_openjdk() {
    assert_fixture_parity_all_modes("Base64Codec", &[]);
}

#[test]
fn float_arithmetic_bits_match_openjdk() {
    assert_fixture_parity_all_modes("FloatArithmeticBits", &[]);
}

#[test]
fn strict_math_fdlibm_matches_openjdk() {
    assert_fixture_parity_all_modes("StrictMathFdlibm", &[]);
}

#[test]
fn big_decimal_sqrt_matches_openjdk() {
    assert_fixture_parity_all_modes("BigDecimalSqrt", &[]);
}

#[test]
fn big_decimal_extreme_scales_match_openjdk() {
    assert_fixture_parity_all_modes("BigDecimalExtremeScales", &[]);
}

#[test]
fn big_decimal_near_the_scale_limits_matches_openjdk() {
    assert_fixture_parity_all_modes("BigDecimalNearScaleLimits", &[]);
}

#[test]
fn regex_semantics_match_openjdk() {
    assert_fixture_parity_all_modes("RegexSemantics", &[]);
}

/// `Pattern.compile` reports unknown flags as the JVM does.
#[test]
fn regex_flags_matches_openjdk() {
    assert_fixture_parity_all_modes("RegexFlags", &[]);
}

#[test]
fn regex_lookbehind_over_supplementary_characters_matches_openjdk() {
    assert_fixture_parity_all_modes("RegexLookbehindSupplementary", &[]);
}

/// Where the JVM's lookbehind contradicts the documentation, the answer is checked against the
/// same body matched forward, within one program.
#[test]
fn regex_lookbehind_agrees_with_a_forward_match() {
    let out = run_fixture_natively("RegexLookbehindDocumented", &[], &[]);
    let lines: Vec<&str> = out.lines().collect();
    assert!(
        matches!(lines.as_slice(), ["captured 2 at 2", checked] if checked.starts_with("checked ")),
        "{out}"
    );
}

#[test]
fn regex_groups_that_a_match_goes_back_on_match_openjdk() {
    assert_fixture_parity_all_modes("RegexGroupSpans", &[]);
}

/// Where the JVM keeps an earlier span of a group than the documentation allows, the answer is
/// checked against the same pattern written out, within one program.
#[test]
fn regex_a_group_holds_what_it_matched_last() {
    let out = run_fixture_natively("RegexGroupSpansDocumented", &[], &[]);
    assert_eq!(out.trim_end(), "checked 11");
}

/// The group lookups by name refuse a null name, a name that no group has and a result with no
/// match as the JVM does.
#[test]
fn match_result_group_names_match_the_jvm() {
    assert_fixture_parity_all_modes("MatchResultNames", &[]);
}

#[test]
fn refused_floating_point_text_has_the_message_it_has_on_openjdk() {
    assert_fixture_parity_all_modes("ParseDoubleMessages", &[]);
}

#[test]
fn regex_calls_with_a_kept_pattern_match_openjdk() {
    assert_fixture_parity_all_modes("KeptPatterns", &[]);
}

/// The variant that keeps a compiled pattern is linked where an expression is a constant, and
/// not where only the program chooses it. The fixture's output is the same either way.
#[test]
fn only_a_regex_call_with_a_constant_expression_keeps_its_pattern() {
    let symbol = brolga_frontend::mangle_method_symbol(
        "java/lang/String",
        "__jrtMatches",
        "(Ljava/lang/String;)Z",
    );
    for (expression, kept) in [("\"a+\"", true), ("args[0]", false)] {
        let work = TempDir::new().expect("failed to create temp dir");
        fs::write(
            work.path().join("Call.java"),
            format!(
                "public class Call {{ public static void main(String[] args) {{ \
                 System.out.println(\"aa\".matches({expression})); }} }}"
            ),
        )
        .expect("failed to write the source");
        run_tool(work.path(), "javac", &["-d", ".", "Call.java"]);
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work.path())
            .args(["-cp", ".", "--main", "Call", "--dump-ir", "-o", "call"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        let ir = String::from_utf8_lossy(&out.stdout);
        // A method that nothing reaches leaves only a `jrt.removed_method` line.
        let linked = ir
            .lines()
            .any(|line| line.contains(&symbol) && !line.contains("jrt.removed_method"));
        assert_eq!(linked, kept, "{expression}");
    }
}

/// Every method that takes a regular expression, with plain and other expressions, each written
/// in the call and chosen at run time.
#[test]
fn regex_calls_with_plain_text_match_openjdk() {
    assert_fixture_parity_all_modes("PlainSplit", &[]);
}

/// A constant expression that matches only its own text links no engine, whatever the method.
/// One chosen by the program, and a replacement that has to be read, still do.
#[test]
fn only_a_regex_call_that_needs_the_engine_links_it() {
    let parser = brolga_frontend::mangle_method_symbol(
        "java/util/regex/RegexParser",
        "parse",
        "()Ljava/util/regex/Rx;",
    );
    for (calls, engine) in [
        (
            r#"a.split(",").length + a.split("\\.", 2).length + a.splitWithDelimiters(": ", 0).length
               + a.replaceAll("\\Q+\\E", "-") + a.replaceFirst("ab", "") + a.matches("\\|")
               + java.util.regex.Pattern.matches("a", a)"#,
            false,
        ),
        ("a.split(a).length", true),
        (r#"a.replaceAll(",", "$0")"#, true),
        (r#"a.replaceFirst(",", a)"#, true),
    ] {
        let work = TempDir::new().expect("failed to create temp dir");
        fs::write(
            work.path().join("Plain.java"),
            format!(
                "public class Plain {{ public static void main(String[] args) {{ \
                 String a = args[0]; System.out.println(\"\" + {calls}); }} }}"
            ),
        )
        .expect("failed to write the source");
        run_tool(work.path(), "javac", &["-d", ".", "Plain.java"]);
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work.path())
            .args(["-cp", ".", "--main", "Plain", "--dump-ir", "-o", "plain"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .output()
            .expect("failed to run brolgac");
        assert!(
            out.status.success(),
            "{}",
            String::from_utf8_lossy(&out.stderr)
        );
        let ir = String::from_utf8_lossy(&out.stdout);
        let linked = ir
            .lines()
            .any(|line| line.contains(&parser) && !line.contains("jrt.removed_method"));
        assert_eq!(linked, engine, "{calls}");
    }
}

/// Traces and walks through calls that the compiler sends to other methods name what the source
/// calls, as the JVM's do.
#[test]
fn traces_name_the_methods_the_source_calls() {
    assert_fixture_parity_all_modes("WrittenNames", &[]);
}

/// Traces have as many frames of a public method's name as the JVM's, where the library's
/// method reaches a helper of its own.
#[test]
fn traces_count_a_methods_frames_as_the_jvm_does() {
    assert_fixture_parity_all_modes("HelperFrames", &[]);
}

/// A program builds and walks its stack where a frame table row names another class than the
/// method's own.
#[test]
fn a_walk_has_the_class_of_every_shown_owner() {
    assert_fixture_parity_all_modes("ShownOwners", &[]);
}

/// A trace that the program prints, or that ends a thread, has as many frames of each method
/// the source calls as the JVM's, and none of our own names. The rest of a library trace is
/// ours, so the two are not compared whole.
#[test]
fn printed_and_uncaught_traces_name_the_methods_the_source_calls() {
    let (workdir, exe) = build_fixture_natively("PrintedNames");
    // The last call ends the main thread, so both runs fail.
    let traces = |command: &mut Command| {
        let out = command
            .current_dir(workdir.path())
            .output()
            .expect("failed to run the fixture");
        assert_eq!(out.status.code(), Some(1), "{out:?}");
        String::from_utf8(out.stderr).expect("UTF-8 traces")
    };
    let jvm = traces(Command::new("java").args(["-cp", ".", "PrintedNames"]));
    let native = traces(&mut Command::new(exe));
    assert!(!native.contains("__"), "{native}");
    for method in [
        "java.lang.String.matches",
        "java.lang.String.format",
        "java.text.MessageFormat.applyPattern",
        "java.lang.Iterable.forEach",
        "java.util.stream.ReferencePipeline.forEach",
        "PrintedNames$Temporal.isSupported",
    ] {
        let frames = |text: &str| text.matches(&format!("{method}(")).count();
        assert_eq!(frames(&native), frames(&jvm), "{method}:\n{native}\n{jvm}");
    }
    let heads = |text: &str| {
        text.lines()
            .filter(|line| !line.starts_with('\t'))
            .map(str::to_owned)
            .collect::<Vec<_>>()
    };
    assert_eq!(heads(&native), heads(&jvm));
}

/// Every `__jrt` method of the library has its row in the table of shown names, every row has a
/// method, and each method a row names is a public one of the JDK: one the class declares, or
/// for a step one it may inherit.
#[test]
fn every_library_method_of_our_own_is_in_the_table_of_shown_names() {
    use brolga_frontend::shown_names::{NAMES, PREFIX, Stands, shown, stands};
    use ristretto_classfile::ClassFile;

    let mut used = vec![false; NAMES.len()];
    let mut written = String::new();
    for bytes in stdlib_classes() {
        let class = ClassFile::from_bytes(bytes).expect("parse a library class");
        let owner = class
            .class_name()
            .expect("a class has a name")
            .to_rust_string();
        let utf8 = |i: u16| {
            class
                .constant_pool
                .try_get_utf8(i)
                .expect("a name")
                .to_rust_string()
        };
        for method in &class.methods {
            let name = utf8(method.name_index);
            if !name.starts_with(PREFIX) {
                continue;
            }
            let descriptor = utf8(method.descriptor_index);
            let found = stands(&owner, &name).unwrap_or_else(|| {
                panic!("{owner}.{name} needs a row in brolga_frontend::shown_names::NAMES")
            });
            // A variant of a call has no row: its own table answers for it.
            if let Some(row) = NAMES
                .iter()
                .position(|(n, only, _)| *n == name && only.is_none_or(|o| o == owner))
            {
                used[row] = true;
            }
            if !matches!(found, Stands::Step | Stands::Uncalled) {
                let shown = shown(&owner, &name, &descriptor);
                written.push_str(&format!(
                    "{} {} {} {}\n",
                    shown.owner, shown.name, shown.descriptor, shown.step
                ));
            }
        }
    }
    let unused: Vec<_> = NAMES
        .iter()
        .zip(&used)
        .filter(|(_, used)| !**used)
        .collect();
    assert!(unused.is_empty(), "rows with no method: {unused:?}");

    let work = TempDir::new().expect("failed to create temp dir");
    fs::write(work.path().join("methods.txt"), written).expect("failed to write the list");
    fs::write(
        work.path().join("Declared.java"),
        r#"import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public class Declared {
    public static void main(String[] args) throws Exception {
        for (String line : Files.readAllLines(Path.of("methods.txt"))) {
            String[] parts = line.split(" ");
            Class<?> owner;
            try {
                owner = Class.forName(parts[0].replace('/', '.'));
            } catch (ClassNotFoundException e) {
                // A step may be in a class that is the library's own.
                if (parts[3].equals("true")) {
                    continue;
                }
                throw e;
            }
            MethodType type = MethodType.fromMethodDescriptorString(parts[2], null);
            Class<?>[] parameters = type.parameterArray();
            boolean found;
            if (parts[1].equals("<init>")) {
                owner.getConstructor(parameters);
                found = type.returnType() == void.class;
            } else {
                // `getMethods` is the public ones, inherited too.
                found = Arrays.stream(owner.getMethods()).anyMatch(m ->
                        m.getName().equals(parts[1]) && m.getReturnType() == type.returnType()
                                && Arrays.equals(m.getParameterTypes(), parameters)
                                && (parts[3].equals("true") || m.getDeclaringClass() == owner));
            }
            if (!found) {
                throw new AssertionError("the JDK has no " + line);
            }
        }
    }
}
"#,
    )
    .expect("failed to write the source");
    run_tool(work.path(), "java", &["Declared.java"]);
}

/// The kind of method that a report's text names, by its name.
fn method_category(name: &str) -> &'static str {
    match name {
        "" => "none",
        "<init>" => "constructor",
        _ if name.starts_with("lambda$") => "lambda",
        _ => "named",
    }
}

/// Checks each method name in a JSON report, and adds to `seen` the field that held it, as
/// `object.key`, with the kind of method.
fn walk_method_names(
    value: &serde_json::Value,
    object: &str,
    seen: &mut BTreeSet<(String, &'static str)>,
) {
    use serde_json::Value;
    let Value::Object(fields) = value else {
        for item in value.as_array().into_iter().flatten() {
            walk_method_names(item, object, seen);
        }
        return;
    };
    let mut saw = |key: &str, category| seen.insert((format!("{object}.{key}"), category));
    if fields.contains_key("bytecode_offset") {
        // A finding's location always has both, and both are empty without a method.
        let name = value["method_name"].as_str().expect("a method name");
        let descriptor = value["method_descriptor"].as_str().expect("a descriptor");
        assert_eq!(name.is_empty(), descriptor.is_empty(), "{value}");
        saw("method_name", method_category(name));
    } else {
        // Everywhere else a step with no name leaves the keys out.
        for key in ["name", "method", "descriptor", "method_name"] {
            assert_ne!(fields.get(key), Some(&Value::from("")), "{object}: {value}");
        }
        for key in ["name", "method", "method_name"] {
            if let Some(name) = fields.get(key).and_then(Value::as_str) {
                saw(key, method_category(name));
            }
        }
        let call = fields
            .get("type")
            .is_some_and(|t| t == "PassedToCall" || t == "Call");
        if (call && !fields.contains_key("name"))
            || (matches!(
                object,
                "site" | "declared" | "callees" | "declaring_callees"
            ) && !fields.contains_key("method"))
        {
            saw(if call { "name" } else { "method" }, "none");
        }
        // These hold a method as text, or a class where there is no method.
        for key in ["callee", "to", "via", "target"] {
            if let Some(text) = fields.get(key).and_then(Value::as_str)
                && let Some((before, _)) = text.split_once('(')
            {
                let name = before.rsplit('.').next().expect("a split has a part");
                saw(key, method_category(name));
            }
        }
    }
    for (key, item) in fields {
        walk_method_names(item, key, seen);
    }
}

/// Every report names a method the program called, and never the method that the library has
/// in its place. Every JSON field that holds a method's name is read, for a method with a
/// name, a step of the library with none, a class, a lambda and a constructor.
#[test]
fn no_report_shows_the_methods_of_our_own() {
    let work = TempDir::new().expect("failed to create temp dir");
    fs::write(
        work.path().join("Reports.java"),
        r#"import java.lang.invoke.MethodHandles;
import java.text.MessageFormat;
import java.io.IOException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.ResourceBundle;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public class Reports {
    static final class Walked extends AbstractList<String> {
        public String get(int index) {
            return "x";
        }

        public int size() {
            return 1;
        }

        @Override
        public Spliterator<String> spliterator() {
            return super.spliterator();
        }
    }

    static final class Plain extends AbstractList<String> {
        public String get(int index) {
            return "x";
        }

        public int size() {
            return 1;
        }
    }

    static final class Held {
        int value;
    }

    static final class Made {
        static Object kept;
        final int value;

        Made(int count) throws IOException {
            for (int i = 0; i < count; i++) {
                kept = new Held();
                System.out.println("made " + new ArrayList<>(List.of("a")).stream().count());
            }
            if (count > 7) {
                throw new IllegalStateException();
            }
            value = count;
        }

        Made(Held held) {
            // The inliner leaves a constructor with a handler, so `held` is passed to it.
            try {
                kept = Integer.valueOf(reads / held.value);
            } catch (ArithmeticException e) {
                reads++;
            }
            kept = held;
            value = held.value;
        }
    }

    static final class Lambdas {}

    static int reads;

    static void declaring() throws IOException {}

    static void relays() throws IOException {
        declaring();
        new Made(9);
    }

    // The second read of `reads` comes after a concatenation, a step with no name.
    static void repeated() {
        for (int i = 0; i < 3; i++) {
            int before = reads;
            String text = "x" + before + i;
            System.out.println(text + (before + reads));
            reads += text.length();
        }
    }

    // The inliner leaves a method with a handler, so the call stands between the two reads.
    static void touch() {
        try {
            reads += 10 / reads;
        } catch (ArithmeticException e) {
            reads++;
        }
    }

    static void touched() {
        for (int i = 0; i < 3; i++) {
            int before = reads;
            touch();
            System.out.println(before + reads);
        }
    }

    static void shapes(int count) {
        Runnable lambda = () -> {
            for (int i = 0; i < count; i++) {
                Made.kept = new Held();
                System.out.println(new ArrayList<>(List.of("b")).stream().count());
            }
            System.out.println(new Lambdas());
            throw new UnsupportedOperationException();
        };
        for (int i = 0; i < count; i++) {
            System.out.println(new Made(new Held()).value);
            System.out.println((Object) new Plain().spliterator());
            lambda.run();
        }
    }

    public static void main(String[] args) {
        try {
            relays();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        repeated();
        touched();
        shapes(args.length);
        for (int i = 0; i < args.length; i++) {
            constant();
            chosen(args[0]);
            others(args);
        }
    }

    static void others(String[] args) {
        System.out.println(new String());
        System.out.println(new String(new byte[] {65, 66}));
        System.out.println(new String(new char[] {'a'}, 0, 1));
        System.out.println(MessageFormat.format("{0} files", args.length));
        MessageFormat format = new MessageFormat("{0}");
        format.applyPattern("{0} folders");
        System.out.println(format.format(new Object[] {args.length}));
        System.out.println(ResourceBundle.getBundle("none" + args.length));
        System.out.println(MethodHandles.lookup().lookupClass());
        System.out.println(new TreeSet<>(List.of("a")).stream().count());
        System.out.println(new Walked().stream().count());
        System.out.println("ab".chars().count());
        Logger.getGlobal().log(java.util.logging.Level.INFO, "{0}", args.length);
    }

    // Declares what concatenation, the only thing here that calls, never throws.
    static String joined(Object o, int i, long j, float f, double d, boolean z, char c)
            throws IOException {
        return "of " + o + i + j + f + d + z + c + "s".repeat(i);
    }

    static void constant() {
        try {
            System.out.println(joined(null, 1, 2, 3, 4, true, 'c'));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        System.out.println("a".matches("a+"));
        System.out.println("a b".split(" +").length);
        System.out.println("a b".split(" +", 2).length);
        System.out.println("a b".splitWithDelimiters(" +", 0).length);
        System.out.println("aa".replaceAll("a+", "b"));
        System.out.println("aa".replaceFirst("a+", "b"));
        System.out.println(Pattern.matches("a+", "aa"));
        System.out.println("a".matches("a"));
        System.out.println("a b".split(" ").length);
        System.out.println("a b".split(" ", 2).length);
        System.out.println("a b".splitWithDelimiters(" ", 0).length);
        System.out.println("aa".replaceAll("a", "b"));
        System.out.println("aa".replaceFirst("a", "b"));
        System.out.println(Pattern.matches("a", "aa"));
    }

    static void chosen(String regex) {
        System.out.println("a".matches(regex));
        System.out.println(Pattern.matches(regex, "aa"));
    }
}
"#,
    )
    .expect("failed to write the source");
    run_tool(work.path(), "javac", &["-d", ".", "Reports.java"]);
    let seen = RefCell::new(BTreeSet::new());
    let run = |classes: &str, status: i32, args: &[&str]| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work.path())
            .args(["-cp", classes])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .args(args)
            .output()
            .expect("failed to run brolgac");
        let stdout = String::from_utf8_lossy(&out.stdout);
        if let Ok(report) = serde_json::from_str(&stdout) {
            walk_method_names(&report, "report", &mut seen.borrow_mut());
        }
        let text = format!("{}{}", stdout, String::from_utf8_lossy(&out.stderr));
        // A query that names several methods fails and still prints its answer.
        let ambiguous = text.contains("\"ambiguous_method\"");
        assert!(
            out.status.code() == Some(status) || ambiguous,
            "{args:?}: {text}"
        );
        assert!(!text.contains("__jrt"), "{args:?}: {text}");
        // A step with no name gives its class alone.
        for empty in ["\"name\": \"\"", "\"method\": \"\"", ".("] {
            assert!(!text.contains(empty), "{args:?} has {empty}: {text}");
        }
        text
    };
    let brolgac = |args: &[&str]| run(".", 0, &[&["--main", "Reports"], args].concat());
    for format in ["--format=text", "--format=json"] {
        brolgac(&["--check", "--perf", format]);
        let sizes = brolgac(&["-o", "reports", "--size-drivers=100", format]);
        for member in ["applyPattern", "getBundle", "lookup"] {
            assert!(sizes.contains(member), "{member}: {sizes}");
        }
        for target in [
            "java.util.regex.RegexParser",
            "java.util.regex.Pattern",
            "java.util.Spliterators",
            "java.text.MessageFormat",
            "java.util.TreeSet",
            "Reports$Made",
            "Reports$Held",
            "Reports$Lambdas",
        ] {
            let why = format!("--why={target}");
            brolgac(&["--check", &why, format]);
        }
    }
    for format in ["--format=text", "--format=json"] {
        let report = brolgac(&["--check", "--check-exceptions=transitive", format]);
        assert!(report.contains("joined"), "{report}");
        // Concatenation declares nothing, so `joined` needs no closed world to lack a throw.
        // Only `relays` has callees that declare what it cannot throw.
        assert!(!report.contains("java.lang.String.<"), "{report}");
    }
    brolgac(&["--check", "--throws-all"]);
    brolgac(&["--check", "--throws=java.lang.String.<init>"]);
    let query = |method: &str| -> serde_json::Value {
        let text = brolgac(&["--check", &format!("--throws={method}")]);
        serde_json::from_str(&text).expect("a query answers in JSON")
    };
    for method in [
        "java.lang.String.matches",
        "java.lang.String.splitWithDelimiters",
        "java.lang.String.replaceAll",
        "java.lang.String.replaceFirst",
        "java.util.regex.Pattern.matches",
        "java.util.regex.Pattern.compile(Ljava/lang/String;)Ljava/util/regex/Pattern;",
        "java.lang.String.<init>([B)V",
        // The front end passes this constructor an argument of its own.
        "java.text.MessageFormat.<init>(Ljava/lang/String;)V",
        "java.text.MessageFormat.applyPattern(Ljava/lang/String;)V",
        "java.text.MessageFormat.format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;",
        "java.util.ResourceBundle.getBundle(Ljava/lang/String;)Ljava/util/ResourceBundle;",
        "java.lang.invoke.MethodHandles.lookup",
        "java.util.Collection.stream",
    ] {
        let answer = query(method);
        assert_eq!(answer["status"], "ok", "{method}: {answer}");
    }
    // One candidate for each overload that the program can name.
    let split = query("java.lang.String.split");
    assert_eq!(
        split["error"]["candidates"].as_array().map(Vec::len),
        Some(2),
        "{split}"
    );

    // A refused build, where a finding's kind names a method too: a method, a constructor and
    // a lambda each call a `native` one.
    fs::create_dir_all(work.path().join("refused")).expect("a folder for classes");
    fs::write(
        work.path().join("Refused.java"),
        r#"public class Refused {
    static native void missing();

    Refused() {
        missing();
    }

    static void named() {
        missing();
    }

    public static void main(String[] args) {
        named();
        new Refused();
        Runnable lambda = () -> missing();
        lambda.run();
    }
}
"#,
    )
    .expect("failed to write the source");
    run_tool(work.path(), "javac", &["-d", "refused", "Refused.java"]);
    // And a class in a reserved package, whose finding has no method.
    fs::create_dir_all(work.path().join("patch/java/util")).expect("a folder for sources");
    fs::write(
        work.path().join("patch/java/util/Reserved.java"),
        "package java.util; public class Reserved {}",
    )
    .expect("failed to write the source");
    run_tool(
        work.path(),
        "javac",
        &[
            "--patch-module",
            "java.base=patch",
            "-d",
            "reserved",
            "patch/java/util/Reserved.java",
        ],
    );
    for args in [&["--check"][..], &["-o", "refused.bin"]] {
        let args = [args, &["--main", "Refused", "--format=json"]].concat();
        run("refused", 3, &args);
    }
    // Only a check of everything names a class the program never reaches. A refused class path
    // ends a run with status 1.
    run("reserved", 1, &["--check", "--format=json"]);

    // An object passed to a step with no name. It takes a program of its own: what else a
    // program builds decides whether the default `spliterator` of `Plain` is inlined.
    fs::create_dir_all(work.path().join("passed")).expect("a folder for classes");
    fs::write(
        work.path().join("Passed.java"),
        r#"import java.util.*;

public class Passed {
    static final class Plain extends AbstractList<String> {
        public String get(int index) {
            return "x";
        }

        public int size() {
            return 1;
        }
    }

    public static void main(String[] args) {
        System.out.println(new Plain().spliterator().estimateSize());
        System.out.println(new LinkedList<>(List.of("a")).stream().count());
        System.out.println(new ArrayDeque<>(List.of("a")).stream().count());
    }
}
"#,
    )
    .expect("failed to write the source");
    run_tool(work.path(), "javac", &["-d", "passed", "Passed.java"]);
    run(
        "passed",
        0,
        &["--main", "Passed", "--check", "--perf", "--format=json"],
    );

    let seen = seen.into_inner();
    let mut expected = BTreeSet::new();
    for (field, categories) in [
        // Locations: of findings, escapes, loads, chains and size drivers.
        (
            "location.method_name",
            &["named", "none", "lambda", "constructor"][..],
        ),
        ("at.method_name", &["named", "lambda", "constructor"]),
        // `--perf`: what an allocation is passed to, and what may write between two loads.
        ("use.name", &["named", "none", "constructor"]),
        ("killer.name", &["named", "none", "constructor"]),
        // `--throws`. No program names a lambda's method in a query, so no candidate is one.
        ("methods.method", &["named", "lambda", "constructor"]),
        ("site.method", &["named", "none", "lambda", "constructor"]),
        ("declared.method", &["named", "lambda", "constructor"]),
        ("callees.method", &["named", "lambda", "constructor"]),
        ("candidates.method", &["named", "constructor"]),
        ("declaring_callees.method", &["named", "constructor"]),
        // The check report's list of methods, and a finding's kind.
        ("methods.name", &["named", "lambda", "constructor"]),
        ("kind.name", &["named"]),
        // Text: chains and size drivers.
        ("chain.to", &["named", "lambda", "constructor"]),
        ("references.callee", &["named", "constructor"]),
    ] {
        expected.extend(categories.iter().map(|&c| (field.to_owned(), c)));
    }
    let missing: Vec<_> = expected.difference(&seen).collect();
    assert!(
        missing.is_empty(),
        "not shown: {missing:?}\nshown: {seen:?}"
    );
}

/// Without a library, a finding names the call as the program wrote it, in the text and in the
/// JSON fields.
#[test]
fn a_replaced_call_without_a_library_is_named_as_written() {
    let work = TempDir::new().expect("failed to create temp dir");
    fs::write(
        work.path().join("Bare.java"),
        r#"public class Bare {
    public static void main(String[] args) {
        System.out.println("a".matches("a+"));
        System.out.println(new String(new byte[2]));
        System.out.println(java.text.MessageFormat.format("x", 1));
        System.out.println(java.lang.invoke.MethodHandles.lookup());
    }
}
"#,
    )
    .expect("failed to write the source");
    run_tool(work.path(), "javac", &["-d", ".", "Bare.java"]);
    let class = fs::read(work.path().join("Bare.class")).expect("failed to read the class");
    let report =
        brolgac::check_program_bytes_with_stdlib(&[class], &[]).expect("the check completes");
    let (text, json) = (report.format_text(), report.format_json());
    for call in [
        "java.lang.String.matches(String)",
        "String.<init>(byte[])",
        "MessageFormat.format(String, Object[])",
        "MethodHandles.lookup()",
    ] {
        assert!(text.contains(call), "{call}: {text}");
    }
    for field in [
        r#""name": "<init>""#,
        r#""descriptor": "([B)V""#,
        r#""name": "lookup""#,
        r#""owner": "java/lang/invoke/MethodHandles""#,
    ] {
        assert!(json.contains(field), "{field}: {json}");
    }
    assert!(
        !text.contains("__jrt") && !json.contains("__jrt"),
        "{text}{json}"
    );
}

/// A program may name its package `__jrt` and a class `StringBuilder`. Its methods keep their
/// frames, and each is counted by itself.
#[test]
fn a_programs_class_in_a_package_named_like_ours_is_its_own() {
    let work = TempDir::new().expect("failed to create temp dir");
    // A native method refuses a build, so the run has an empty method in its place.
    let checked = r#"package __jrt;

public class StringBuilder {
    static native void missing();

    static void finish(long x) {
        throw new IllegalStateException("" + x);
    }

    static void bad() {
        missing();
    }

    static void alsoBad() {
        missing();
    }

    public static void main(String[] args) {
        try {
            finish(3);
        } catch (IllegalStateException e) {
            for (var frame : e.getStackTrace()) {
                System.out.println(frame.getClassName() + "." + frame.getMethodName());
            }
        }
        if (args.length > 0) {
            bad();
            alsoBad();
        }
    }
}
"#;
    let brolgac = |source: &str, args: &[&str]| {
        fs::write(work.path().join("StringBuilder.java"), source)
            .expect("failed to write the source");
        run_tool(work.path(), "javac", &["-d", ".", "StringBuilder.java"]);
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work.path())
            .args(["-cp", ".", "--main", "__jrt.StringBuilder"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .args(args)
            .output()
            .expect("failed to run brolgac");
        String::from_utf8_lossy(&out.stdout).into_owned()
    };
    let run = checked.replace("static native void missing();", "static void missing() {}");
    assert_eq!(
        brolgac(&run, &["--run"]),
        "__jrt.StringBuilder.finish\n__jrt.StringBuilder.main\n"
    );
    // Of the methods `main` reaches, only the two that call the native method have findings.
    let report = brolgac(checked, &["--check"]);
    assert!(report.contains("Program methods: 2/4 clean"), "{report}");
}

#[test]
fn enum_value_of_names_match_openjdk() {
    assert_fixture_parity_all_modes("EnumValueOfNames", &[]);
}

#[test]
fn big_numbers_match_openjdk() {
    assert_fixture_parity_all_modes("BigNumbers", &[]);
}

#[test]
fn big_integer_mod_pow_matches_openjdk() {
    assert_fixture_parity_all_modes("BigModPow", &[]);
}

#[test]
fn big_number_edges_match_openjdk() {
    assert_fixture_parity_all_modes("BigNumberEdges", &[]);
}

#[test]
fn format_specifiers_match_openjdk() {
    assert_fixture_parity_all_modes("FormatSpecifiers", &[]);
}

#[test]
fn the_end_of_the_previous_match_is_where_openjdk_has_it() {
    assert_fixture_parity_all_modes("GAnchor", &[]);
}

#[test]
fn a_field_position_is_left_as_on_openjdk() {
    // Every position, or one in seven under GC stress and ASan.
    let step = if under_gc_stress() || under_asan() {
        "7"
    } else {
        "1"
    };
    assert_fixture_parity_all_modes("FieldPositions", &[("POSITION_STEP", step)]);
}

#[test]
fn text_formats_match_openjdk() {
    assert_fixture_parity_all_modes("TextFormats", &[]);
}

#[test]
fn a_message_formats_to_pattern_reads_back_as_the_same_format() {
    // All of the generated cases, or one in two hundred under GC stress and ASan.
    let step = if under_gc_stress() || under_asan() {
        "200"
    } else {
        "1"
    };
    assert_fixture_parity_all_modes("MessagePatterns", &[("MESSAGE_STEP", step)]);
}

#[test]
fn list_formats_match_openjdk() {
    assert_fixture_parity_all_modes("ListFormats", &[]);
}

/// A list pattern takes no date element, so formatting lists links no date formatting.
#[test]
fn standard_list_formats_link_no_date_formatting() {
    let (_, optimized) = assert_fixture_parity_keeping_ir("ListFormatsStandard");
    let ir = optimized.java_ir_before_opt();
    assert!(!ir.contains("jm_java_text_SimpleDateFormat_"));
    assert!(!ir.contains("jm_java_time_format_DateTimeFormatter_"));
}

/// Custom list patterns take bare placeholders only, as the documentation's grammar has it. The
/// lines where the JVM accepts what that grammar does not are listed one by one.
#[test]
fn list_patterns_take_bare_placeholders_only() {
    assert_differs_only_where_listed(
        "ListElements",
        include_str!("../../../../tests/fixtures/ListElements.differs"),
    );
    assert_differs_only_where_listed(
        "ListGrammar",
        include_str!("../../../../tests/fixtures/ListGrammar.differs"),
    );
}

/// Every format type and style of `MessageFormat`'s table, on constant and computed patterns.
#[test]
fn message_format_styles_match_openjdk() {
    assert_fixture_parity_all_modes("MessageStyles", &[]);
}

#[test]
fn choice_format_arrays_are_copied_as_openjdk_copies_them() {
    assert_fixture_parity_all_modes("ChoiceArrays", &[]);
}

#[test]
fn choice_format_subclasses_match_openjdk_on_constant_and_computed_patterns() {
    assert_fixture_parity_all_modes("ChoiceSubclasses", &[]);
}

/// Compares a fixture's output with the JVM's, where exactly the lines `listed` differ. Each is
/// listed as the library's line after `< ` and the JVM's after `> `, so a change of either shows.
fn assert_differs_only_where_listed(class_name: &str, listed: &str) {
    let (workdir, exe) = build_fixture_natively(class_name);
    let jvm = java_classpath(workdir.path(), ".", class_name);
    let out = Command::new(exe).test_output(class_name);
    assert!(out.status.success(), "{out:?}");
    let shown = String::from_utf8(out.stdout).expect("UTF-8 output");
    assert_eq!(shown.lines().count(), jvm.lines().count(), "{class_name}");
    let differing: String = shown
        .lines()
        .zip(jvm.lines())
        .filter(|(ours, theirs)| ours != theirs)
        .map(|(ours, theirs)| format!("< {ours}\n> {theirs}\n"))
        .collect();
    assert_eq!(differing, listed, "{class_name}");
}

/// The lines where the library's `parse` answers differently from the JVM's are listed one by one:
/// it gives the list `format` wrote where the JVM reads another, or a `ParseException`.
#[test]
fn list_format_parsing_differs_from_openjdk_only_where_listed() {
    assert_differs_only_where_listed(
        "ListParseCategories",
        include_str!("../../../../tests/fixtures/ListParseCategories.differs"),
    );
}

/// Delimiters at the start, at the end, doubled and alone. Where the lines differ, the library
/// refuses the text or returns a list that `format` writes as that text.
#[test]
fn list_format_parsing_of_stray_delimiters_differs_from_openjdk_only_where_listed() {
    assert_differs_only_where_listed(
        "ListParseEdges",
        include_str!("../../../../tests/fixtures/ListParseEdges.differs"),
    );
}

/// A shorter list that writes only the start of the text does not count beside one that writes all.
#[test]
fn list_format_parsing_counts_only_lists_that_write_the_whole_text() {
    assert_differs_only_where_listed(
        "ListParseWhole",
        include_str!("../../../../tests/fixtures/ListParseWhole.differs"),
    );
}

#[test]
fn list_format_parsing_with_empty_delimiters_differs_from_openjdk_only_where_listed() {
    assert_differs_only_where_listed(
        "ListParseSeparators",
        include_str!("../../../../tests/fixtures/ListParseSeparators.differs"),
    );
}

#[test]
fn list_format_parsing_limits_the_elements_like_openjdk() {
    assert_fixture_parity_all_modes("ListParseLimit", &[]);
}

#[test]
fn parse_positions_of_lists_messages_and_choices_match_openjdk() {
    assert_fixture_parity_all_modes("MessageParsePositions", &[]);
}

#[test]
fn choice_formats_changed_in_their_message_format_like_openjdk() {
    assert_fixture_parity_all_modes("MessageLeaks", &[("TZ", "UTC")]);
}

/// Custom `java.time` patterns take the message's locale, as `MessageFormat`'s table says; the JVM
/// takes the default locale.
#[test]
fn message_custom_time_patterns_take_the_message_locale() {
    assert_differs_only_where_listed(
        "MessageCustomLocales",
        include_str!("../../../../tests/fixtures/MessageCustomLocales.differs"),
    );
}

#[test]
fn list_format_formats_one_copy_of_a_changing_list() {
    // The JVM never asks this list for an array, so the lines are the ones one copy each gives.
    assert_eq!(
        run_fixture_natively("ListChanging", &[], &[]),
        "e0 | 1\ne0 and e1 | 2\ne0, e1, and e2 | 3\ne0, e1, e2, and e3 | 4\n"
    );
}

#[test]
fn choice_formats_that_leave_a_message_keep_their_elements() {
    assert_fixture_parity_all_modes("MessageTransfer", &[]);
}

/// Every call out of `format` and `parse` calls every method that changes the message.
#[test]
fn messages_changed_by_their_own_callbacks_format_like_openjdk() {
    assert_fixture_parity_all_modes("MessageReentry", &[]);
}

#[test]
fn message_format_set_locale_keeps_its_subformats() {
    assert_fixture_parity_all_modes("MessageSetLocale", &[]);
}

#[test]
fn message_and_choice_parsing_match_openjdk() {
    assert_fixture_parity_all_modes("MessageParsing", &[]);
    assert_fixture_parity_all_modes("ChoiceParsing", &[]);
}

#[test]
fn text_format_equality_matches_openjdk() {
    assert_fixture_parity_all_modes("FormatEquals", &[]);
}

#[test]
fn text_format_clones_match_openjdk() {
    assert_fixture_parity_all_modes("FormatClones", &[("TZ", "UTC")]);
}

#[test]
fn text_formats_given_null_match_openjdk() {
    assert_fixture_parity_all_modes("FormatNulls", &[("TZ", "UTC")]);
}

/// Where the JVM throws `NullPointerException` for a null name, the library mostly reads or refuses
/// the text; the rest are a standalone month name, a zone name, two hashes and three setters.
#[test]
fn text_formats_given_null_differ_from_openjdk_only_where_listed() {
    assert_differs_only_where_listed(
        "FormatNullDifferences",
        include_str!("../../../../tests/fixtures/FormatNullDifferences.differs"),
    );
}

#[test]
fn message_format_refuses_the_compact_number_styles() {
    assert_eq!(
        run_fixture_natively("MessageCompact", &[], &[]),
        include_str!("../../../../tests/fixtures/MessageCompact.out")
    );
}

#[test]
fn log_messages_refuse_date_list_and_compact_elements() {
    assert_eq!(
        run_fixture_natively("MessageLogElements", &[], &[]),
        include_str!("../../../../tests/fixtures/MessageLogElements.out")
    );
}

#[test]
fn list_format_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("ListParsing", &[]);
}

/// A locale without list data, a text with more than one reading and delimiters the JDK reads as
/// regular expressions are refused.
#[test]
fn list_format_refusals_name_what_is_missing() {
    let shown = run_fixture_natively("ListRefusals", &[], &[]);
    let lines: Vec<&str> = shown.trim_end().lines().collect();
    let expected = [
        "list formatting data for locale fr_FR",
        "list formatting data for locale fr_FR",
        "null 0 ListFormat cannot tell how to read text with an empty element",
        "null 0 ListFormat cannot tell how to read text that two lists format as",
        "null 0 ListFormat cannot tell how to read text with a delimiter inside an element",
        "patterns with '|'",
        "patterns with '.'",
        "patterns with '\''",
        "a(b",
    ];
    assert_eq!(lines.len(), expected.len(), "{shown}");
    for (line, part) in lines.iter().zip(expected) {
        assert!(line.contains(part), "{shown}");
    }
}

#[test]
fn quoted_message_patterns_match_openjdk() {
    assert_fixture_parity_all_modes("MessageQuoting", &[]);
}

#[test]
fn message_patterns_keep_the_affixes_of_a_decimal_format() {
    assert_fixture_parity_all_modes("MessageAffixes", &[]);
}

/// The JVM writes some subformats so that they read back otherwise: an empty date pattern as
/// `{0,date,}`, a suffix starting with `E` bare, and two quoted specials in a row with their
/// apostrophe doubled twice. Here the empty pattern is left unnamed, as `MessageFormat.toPattern`
/// documents, and the others are written to read back.
#[test]
fn message_patterns_the_jvm_cannot_read_back_differ_from_openjdk_where_intended() {
    let expected = [
        "<{0}> | <> | false",
        "<{0,date,'  '}> | <  > | true",
        "<{0,number,#0'E';-#0}> | <12E> | true",
        "<{0,number,#0;-#0'E'}> | <-12E> | true",
        "<{0,number,#0'E''';-#0}> | <12E'> | true",
        "<{0,number,#0;-#0'E'''}> | <-12E'> | true",
        "<{0,number,#0'E{';-#0}> | <12E{> | true",
        "<{0,number,#0;-#0'E{'}> | <-12E{> | true",
        "<{0,number,#0'E'}> | <12E> | true",
        "<{0,number,'#''#'#0}> | <#'#12> | true",
        "<{0,number,#0'#''#'}> | <-12#'#> | true",
        "<{0,number,#0'%''-'}> | <-12%'-> | true",
    ];
    assert_eq!(
        run_fixture_natively("MessageUnwritable", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

#[test]
fn a_decimal_format_subclass_sees_the_calls_it_sees_on_openjdk() {
    assert_fixture_parity_all_modes("DecimalFormatCalls", &[]);
}

#[test]
fn class_names_match_openjdk() {
    assert_fixture_parity_all_modes("ClassNames", &[]);
}

/// A class whose own declared name contains `$` reports the JVM's simple and canonical names, as
/// do its arrays and the classes nested in a local or anonymous one.
#[test]
fn class_names_follow_declared_names_that_contain_a_dollar() {
    assert_fixture_parity_all_modes("ClassNamesDollar", &[]);
}

#[test]
fn class_queries_match_openjdk() {
    assert_fixture_parity_all_modes("ClassQueries", &[]);
}

#[test]
fn cast_messages_match_openjdk() {
    assert_fixture_parity_all_modes("CastMessages", &[]);
}

/// Runs `cmd` with `input` on standard input and returns its standard output, which must be
/// UTF-8, after checking it exited cleanly.
fn run_with_input(cmd: &mut oracle::Java, input: &str, what: &str) -> String {
    let mut child = cmd
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap_or_else(|e| panic!("failed to start {what}: {e}"));
    let mut stdin = child.stdin.take().expect("piped stdin");
    let input = input.to_owned();
    let writer = std::thread::spawn(move || {
        use std::io::Write as _;
        stdin
            .write_all(input.as_bytes())
            .expect("failed to write cases");
    });
    let out = child
        .wait_with_output()
        .expect("failed to wait for the battery");
    writer.join().expect("case writer panicked");
    assert!(
        out.status.success(),
        "{what} failed with {}\n{}",
        out.status,
        String::from_utf8_lossy(&out.stderr)
    );
    String::from_utf8(out.stdout).expect("battery output is ASCII")
}

/// Every case in tests/regex-battery, run on OpenJDK and natively and compared line by line.
/// Under GC stress and ASan only every 25th case runs. Stress collects at every allocation, and
/// ASan instruments only the runtime, whose entry points the sample reaches as the whole battery
/// does.
#[test]
fn regex_battery_matches_openjdk() {
    let dir = workspace_root().join("tests").join("regex-battery");
    let all = fs::read_to_string(dir.join("cases.tsv")).expect("failed to read cases.tsv");
    let mode = if under_gc_stress() {
        "-stress"
    } else if under_asan() {
        "-asan"
    } else {
        ""
    };
    let sampled = !mode.is_empty();
    let step = if sampled {
        regex_battery::SAMPLE_STEP
    } else {
        1
    };
    let cases: Vec<&str> = all.lines().step_by(step).collect();
    let input: String = cases.iter().map(|c| format!("{c}\n")).collect();

    let workdir = TempDir::new().expect("failed to create temp dir");
    let javac = javac_command()
        .arg("-d")
        .arg(workdir.path())
        .arg(dir.join("RegexBattery.java"))
        .cached_output()
        .expect("failed to invoke javac");
    assert!(
        javac.status.success(),
        "javac failed for RegexBattery: {}",
        String::from_utf8_lossy(&javac.stderr)
    );
    let jvm = run_with_input(
        oracle::java()
            .arg("-Xss8m")
            .arg("-cp")
            .arg(workdir.path())
            .arg("RegexBattery"),
        &input,
        "the JVM battery",
    );

    let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut class_paths = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut class_paths);
    class_paths.sort();
    for p in &class_paths {
        classes.push(fs::read(p).expect("failed to read RegexBattery classes"));
    }
    let exe = workdir.path().join("regex-battery");
    compile_program_to_executable_with_opts(
        &classes,
        "RegexBattery",
        runtime_staticlib(),
        &exe,
        OptConfig::all_enabled(),
    )
    .expect("brolgac compilation failed");
    let stdin_path = workdir.path().join("regex-battery-input");
    fs::write(&stdin_path, input).expect("write regex battery cases");
    let mut command = Command::new(&exe);
    let limits = test_program::RunLimits::for_command(&command);
    let native = test_program::run_with_limits(
        &mut command,
        "RegexBattery",
        stdin_file(Some(&stdin_path)),
        limits,
    )
    .unwrap_or_else(|limit| panic!("{limit}"));
    assert!(
        native.status.success(),
        "RegexBattery failed with {}\n{}",
        native.status,
        String::from_utf8_lossy(&native.stderr),
    );
    let ours = String::from_utf8(native.stdout).expect("battery output is ASCII");

    let jvm: Vec<&str> = jvm.lines().collect();
    let ours: Vec<&str> = ours.lines().collect();
    let report = regex_battery::compare(&cases, &jvm, &ours);
    let target_dir = std::env::var_os("CARGO_TARGET_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|| workspace_root().join("target"));
    fs::create_dir_all(&target_dir).expect("failed to create target dir");
    let diff_path = target_dir.join(format!("regex-battery{mode}-diffs.txt"));
    let pinned = if sampled {
        regex_battery::PINNED_SAMPLE
    } else {
        regex_battery::PINNED
    };
    report.check(&cases, &jvm, &ours, pinned, &diff_path);
    let summary_path = target_dir.join(format!("regex-battery{mode}-summary.json"));
    report.write_summary(all.lines().count(), step, &summary_path);
}

#[test]
fn hex_format_matches_openjdk() {
    assert_fixture_parity_all_modes("HexFormats", &[]);
}

/// A `static final String` constant read with `getstatic` from code compiled against a version
/// of the class where it was not a constant, as code compiled against the JDK reads
/// `File.separator`. The field must hold its `ConstantValue` string before any static
/// initializer runs, also when read through a subclass.
#[test]
fn string_constant_fields_read_by_getstatic_match_openjdk() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    fs::create_dir_all(work.join("before")).expect("dir");
    fs::write(
        work.join("before/Lib.java"),
        "public class Lib { public static final String NAME = \"x\".trim(); }",
    )
    .expect("write");
    fs::write(
        work.join("before/Sub.java"),
        "public class Sub extends Lib {}",
    )
    .expect("write");
    fs::write(
        work.join("before/User.java"),
        r#"
public class User {
    static final String EARLY = Lib.NAME + "!";
    public static void main(String[] args) {
        System.out.println(Lib.NAME + " " + Sub.NAME + " " + EARLY);
        System.out.println(java.io.File.separator + java.io.File.pathSeparator);
        System.out.println(Lib.NAME == "constant");
    }
}
"#,
    )
    .expect("write");
    run_tool(
        work,
        "javac",
        &[
            "-d",
            "classes",
            "before/Lib.java",
            "before/Sub.java",
            "before/User.java",
        ],
    );
    // Lib now declares NAME as a constant; User still reads it with getstatic.
    fs::create_dir_all(work.join("after")).expect("dir");
    fs::write(
        work.join("after/Lib.java"),
        "public class Lib { public static final String NAME = \"constant\"; }",
    )
    .expect("write");
    run_tool(work, "javac", &["-d", "classes", "after/Lib.java"]);
    let jvm = java_classpath(work, "classes", "User");
    assert_eq!(jvm, "constant constant constant!\n/:\ntrue\n");
    assert_eq!(
        compile_and_run_classpath(work, "classes", Some("User")),
        jvm
    );
}

#[test]
fn a_number_parse_ends_and_fails_where_openjdks_does() {
    assert_fixture_parity_all_modes("DecimalFormatPositions", &[]);
}

#[test]
fn decimal_formats_are_equal_where_openjdks_are() {
    assert_fixture_parity_all_modes("DecimalFormatEquals", &[]);
}

/// A malformed number's message keeps an unpaired surrogate of the input, as the JVM's does.
#[test]
fn number_format_messages_keep_unpaired_surrogates() {
    assert_fixture_parity_all_modes("NumberFormatSurrogates", &[]);
}

/// A program that never asks for a simple or canonical name carries no declared-name data. The
/// data for a class `Zq` is its name, the two lengths and the two names, so the program that asks
/// has those bytes and the one that does not has not.
#[test]
fn only_programs_that_report_class_names_carry_declared_names() {
    let declared = b"Zq\x02\x00\x00\x00\x02\x00\x00\x00ZqZq";
    let build = |main: &str, body: &str| {
        let workdir = TempDir::new().expect("failed to create temp dir");
        let source = workdir.path().join(format!("{main}.java"));
        fs::write(
            &source,
            format!(
                "class Zq {{}}\npublic class {main} {{ public static void main(String[] a) {{ System.out.println({body}); }} }}\n"
            ),
        )
        .expect("write the source");
        let javac = javac_command()
            .arg("-d")
            .arg(workdir.path())
            .arg(&source)
            .cached_output()
            .expect("failed to invoke javac");
        assert!(javac.status.success(), "javac failed for {main}");
        let mut classes: Vec<Vec<u8>> = stdlib_classes().to_vec();
        let mut class_paths = Vec::new();
        collect_files_with_ext(workdir.path(), "class", &mut class_paths);
        class_paths.sort();
        for p in &class_paths {
            classes.push(fs::read(p).expect("failed to read the classes"));
        }
        let exe = workdir.path().join("program");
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
    let holds = |bytes: &[u8]| {
        bytes
            .windows(declared.len())
            .any(|window| window == declared)
    };
    assert!(!holds(&build("AsksName", "Zq.class.getName()")));
    assert!(holds(&build("AsksSimple", "Zq.class.getSimpleName()")));
    assert!(holds(&build(
        "AsksCanonical",
        "Zq.class.getCanonicalName()"
    )));
}

/// A malformed number's message keeps the ends of a long input, as the JVM's does, and holds no
/// more of the heap however long the input is.
#[test]
fn number_format_messages_cap_a_long_input_like_openjdk() {
    assert_fixture_parity_all_modes("NumberFormatMessageCap", &[]);
}

#[test]
fn every_index_of_form_matches_openjdk() {
    assert_fixture_parity_all_modes("TextSearch", &[]);
}

#[test]
fn string_natives_reached_through_char_sequence_run() {
    assert_fixture_parity_all_modes("NativeThroughCharSequence", &[]);
}

#[test]
fn natives_reached_through_object_run() {
    assert_fixture_parity_all_modes("NativeThroughObject", &[]);
}

#[test]
fn string_natives_reached_through_method_references_run() {
    assert_fixture_parity_all_modes("NativeThroughMethodRef", &[]);
}

#[test]
fn primality_answers_hold_for_numbers_built_to_pass_fixed_bases() {
    assert_fixture_parity_all_modes("PrimeChecks", &[]);
}

#[test]
fn comparing_and_coding_at_every_length_matches_openjdk() {
    assert_fixture_parity_all_modes("BulkText", &[]);
}

#[test]
fn comparing_and_coding_around_a_block_matches_openjdk() {
    assert_fixture_parity_all_modes("BulkTextEdges", &[]);
}

#[test]
fn date_conversions_blame_what_is_no_date_like_openjdk() {
    assert_fixture_parity_all_modes("FormatDateArguments", &[]);
}

/// 31 conversions, three forms each and 20 types.
#[test]
fn date_conversions_take_every_date_type_like_openjdk() {
    assert_fixture_parity_all_modes("FormatDateTypes", &[]);
}

/// The concatenations of a method share one stack array.
#[test]
fn a_deep_recursion_with_many_concatenations_fits_the_stack() {
    assert_fixture_parity_all_modes("ConcatRecursion", &[]);
}

#[test]
fn concatenation_pieces_match_openjdk() {
    assert_fixture_parity_all_modes("ConcatPieces", &[]);
}

#[test]
fn concatenation_total_length_overflow_matches_openjdk() {
    assert_fixture_parity_all_modes("ConcatLengthOverflow", &[]);
}
