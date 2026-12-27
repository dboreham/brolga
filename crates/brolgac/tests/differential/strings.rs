//! Strings, characters, numbers, formatting, regular expressions and other value classes.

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

/// Every report names a method the program called, and never the variant or the helper that
/// the library has for a constant expression.
#[test]
fn no_report_shows_the_methods_behind_a_constant_regex() {
    let work = TempDir::new().expect("failed to create temp dir");
    fs::write(
        work.path().join("Reports.java"),
        r#"import java.util.regex.Pattern;

public class Reports {
    public static void main(String[] args) {
        constant();
        chosen(args[0]);
    }

    static void constant() {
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
    let brolgac = |args: &[&str]| {
        let out = Command::new(env!("CARGO_BIN_EXE_brolgac"))
            .current_dir(work.path())
            .args(["-cp", ".", "--main", "Reports"])
            .arg("--stdlib")
            .arg(stdlib_dir())
            .arg("--runtime")
            .arg(runtime_staticlib())
            .args(args)
            .output()
            .expect("failed to run brolgac");
        let text = format!(
            "{}{}",
            String::from_utf8_lossy(&out.stdout),
            String::from_utf8_lossy(&out.stderr)
        );
        // A query that names several methods fails and still prints its answer.
        let ambiguous = text.contains("\"ambiguous_method\"");
        assert!(out.status.success() || ambiguous, "{args:?}: {text}");
        assert!(!text.contains("__jrt"), "{args:?}: {text}");
        text
    };
    for format in ["--format=text", "--format=json"] {
        brolgac(&["--check", "--perf", format]);
        brolgac(&["-o", "reports", "--size-drivers=100", format]);
        for target in ["java.util.regex.RegexParser", "java.util.regex.Pattern"] {
            let why = format!("--why={target}");
            brolgac(&["--check", &why, format]);
        }
    }
    brolgac(&["--check", "--check-exceptions=transitive"]);
    brolgac(&["--check", "--throws-all"]);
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
}

/// Without a library, the finding names the call as the program wrote it.
#[test]
fn a_regex_call_without_a_library_is_named_as_written() {
    let work = TempDir::new().expect("failed to create temp dir");
    fs::write(
        work.path().join("Bare.java"),
        "public class Bare { public static void main(String[] args) { \
         System.out.println(\"a\".matches(\"a+\")); } }",
    )
    .expect("failed to write the source");
    run_tool(work.path(), "javac", &["-d", ".", "Bare.java"]);
    let class = fs::read(work.path().join("Bare.class")).expect("failed to read the class");
    let text = brolgac::check_program_bytes_with_stdlib(&[class], &[])
        .expect("the check completes")
        .format_text();
    assert!(text.contains("java.lang.String.matches(String)"), "{text}");
    assert!(!text.contains("__jrt"), "{text}");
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
