//! Strings, characters, numbers, formatting, regular expressions and other value classes.

use std::{
    fs,
    path::PathBuf,
    process::{Command, Stdio},
};

use brolgac::OptConfig;
use tempfile::TempDir;

use super::common::{
    CachedJavac, assert_fixture_parity_all_modes, assert_fixture_parity_with_stdin,
    collect_files_with_ext, compile_and_run_classpath, compile_program_to_executable_with_opts,
    java_classpath, javac_command, run_fixture_natively, run_tool, runtime_staticlib, stdin_file,
    stdlib_classes, under_asan, under_gc_stress, workspace_root,
};
use crate::{oracle, regex_battery, test_program};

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
fn number_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("NumberParsing", &[]);
}

#[test]
fn float_parsing_matches_openjdk() {
    assert_fixture_parity_all_modes("FloatParsing", &[]);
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

/// The group lookups by name refuse a null name, a name that no group has and a result with no
/// match as the JVM does.
#[test]
fn match_result_group_names_match_the_jvm() {
    assert_fixture_parity_all_modes("MatchResultNames", &[]);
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
fn big_number_edges_match_openjdk() {
    assert_fixture_parity_all_modes("BigNumberEdges", &[]);
}

#[test]
fn format_specifiers_match_openjdk() {
    assert_fixture_parity_all_modes("FormatSpecifiers", &[]);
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
