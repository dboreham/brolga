//! The default locale: what follows the machine, and what a missing locale reports.

use std::{fs, process::Command};

use brolgac::OptConfig;
use tempfile::TempDir;

use super::common::{
    assert_fixture_parity_all_modes, collect_files_with_ext, compile_and_run_classpath,
    compile_java_stages, compile_program_to_executable_with_opts, fixtures_dir, java_classpath,
    locale_environment, locales_take_effect, run_fixture_natively, run_tool, runtime_staticlib,
    stdlib_classes,
};
use crate::{
    oracle,
    platform::{LANGUAGE_FROM_ENVIRONMENT, LANGUAGE_SETTINGS},
    test_program::TestProgram,
};

#[test]
fn locale_builder_and_iso_countries_match_jvm() {
    assert_fixture_parity_all_modes("LocaleBuilder", &[]);
}

#[test]
fn locale_constructors_fold_ascii_only() {
    assert_fixture_parity_all_modes("LocaleCtorCase491", &[]);
}

#[test]
fn locale_extensions_keep_identity_and_canonical_tags() {
    assert_fixture_parity_all_modes("LocaleExtensionIdentity", &[]);
}

#[test]
fn locale_builder_extension_keys_and_underscore_types_match_jvm() {
    assert_fixture_parity_all_modes("BuilderState", &[]);
}

#[test]
fn locale_tag_extensions_and_variants_match_jvm() {
    assert_fixture_parity_all_modes("LocaleTagExtensions491", &[]);
    assert_fixture_parity_all_modes("LocaleTagState491", &[]);
    assert_fixture_parity_all_modes("LocaleLegacy491", &[]);
    assert_fixture_parity_all_modes("LocaleLegacyMutations491", &[]);
}

#[test]
fn unicode_locale_keys_refuse_only_services_needing_missing_data() {
    assert_locale_environments("LocaleKeyServices", &[("TZ=UTC", Lacks::NOTHING)]);
}

#[test]
fn currency_keys_never_select_another_currency() {
    assert_locale_environments("CurrencyKeys", &[("TZ=UTC", Lacks::NOTHING)]);
    assert_locale_environments("CurrencySetterState", &[("TZ=UTC", Lacks::NOTHING)]);
    assert_fixture_parity_all_modes("CurrencyKeysNoOp", &[]);
    assert_fixture_parity_all_modes("CurrencyKeyFallback", &[]);
}

#[test]
fn setting_the_same_currency_keeps_a_formatters_custom_symbol() {
    assert_fixture_parity_all_modes("CurrencySymbolState", &[]);
}

#[test]
fn a_symbols_subclass_can_change_the_formatters_currency() {
    assert_fixture_parity_all_modes("CurrencySymbolSubclass", &[]);
}

#[test]
fn numeric_region_keys_keep_the_currency_with_an_unmatched_script() {
    assert_fixture_parity_all_modes("CurrencyNumericRegionSymbol", &[]);
}

#[test]
fn a_root_locale_currency_refusal_names_its_unicode_keys() {
    let message = run_fixture_natively("CurrencyRootMessage", &[], &[]);
    assert!(message.contains("und-u-cu-eur"), "{message}");
}

#[test]
fn region_overrides_keep_only_matching_number_data() {
    assert_locale_environments("CurrencyRegionNumbers", &[("TZ=UTC", Lacks::NOTHING)]);
}

#[test]
fn region_overrides_select_the_exponent_symbol() {
    assert_fixture_parity_all_modes("LocaleRegionSymbols", &[]);
}

#[test]
fn currency_text_uses_root_data_for_unmatched_scripts() {
    assert_fixture_parity_all_modes("ScriptCurrencyData", &[]);
}

/// A symbol or name the library has no data for is the currency code, and no locale makes either
/// call throw. The locales without data are ones where the JVM prints the code too.
#[test]
fn currency_symbols_and_names_fall_back_to_the_code_without_data() {
    assert_fixture_parity_all_modes("CurrencyNoData", &[]);
}

/// Where the JVM has data the library lacks, the library prints the code and the JVM its text.
/// The JVM's text is in the fixture's header.
#[test]
fn currency_text_without_data_is_the_code_where_the_jvm_has_text() {
    let expected = [
        "fr-FR USD symbol USD name USD",
        "fr-FR XXX symbol XXX name XXX",
        "de USD symbol USD name USD",
        "de XXX symbol XXX name XXX",
        "ja-JP USD symbol USD name USD",
        "ja-JP XXX symbol XXX name XXX",
        "en-GB USD symbol USD name US Dollar",
        "en-GB XXX symbol XXX name Unknown Currency",
    ];
    assert_eq!(
        run_fixture_natively("CurrencyNoDataDifferences", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// Currency text falls back to the code, but a formatted amount does not: for a locale without
/// data the number format and the symbols still throw, where the JVM formats the amount.
#[test]
fn formatted_amounts_without_data_still_throw_where_the_jvm_formats() {
    let expected = [
        "de-DE format throws UnsupportedOperationException",
        "de-DE symbols throws UnsupportedOperationException",
        "en-GB format throws UnsupportedOperationException",
        "en-GB symbols throws UnsupportedOperationException",
        "fr-FR format throws UnsupportedOperationException",
        "fr-FR symbols throws UnsupportedOperationException",
    ];
    assert_eq!(
        run_fixture_natively("CurrencyFormatNoData", &[], &[]).trim_end(),
        expected.join("\n")
    );
}

/// The default locales an environment selects that the library has no data for.
#[derive(Clone, Copy)]
struct Lacks {
    format: bool,
    display: bool,
}

impl Lacks {
    const NOTHING: Lacks = Lacks {
        format: false,
        display: false,
    };
    const FORMAT: Lacks = Lacks {
        format: true,
        display: false,
    };
    const DISPLAY: Lacks = Lacks {
        format: false,
        display: true,
    };
    const BOTH: Lacks = Lacks {
        format: true,
        display: true,
    };
}

/// A fixture line `[K] label | result`, where K is the first letter of the locale the result
/// depends on: `N`one, `F`ormat default, `D`isplay default, or a locale the program `M`ade
/// that the library has no data for.
fn split_line(line: &str) -> Option<(char, &str, &str)> {
    let rest = line.strip_prefix('[')?;
    let kind = rest.chars().next()?;
    let rest = rest.get(kind.len_utf8()..)?.strip_prefix("] ")?;
    let (label, result) = rest.split_once(" | ")?;
    Some((kind, label, result))
}

/// Compiles the fixture once and runs it and the JVM under each environment. A line that
/// differs must name the same call, must report `UnsupportedOperationException`, and must depend
/// on a locale the environment lacks data for. Returns how many lines did, not counting those
/// that name a locale the program made, and fails with every mismatch found.
fn assert_locale_environments(class_name: &str, environments: &[(&str, Lacks)]) -> usize {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join(format!("{class_name}.java"))]],
        workdir.path(),
    );
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut app_classes = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut app_classes);
    app_classes.sort();
    for path in &app_classes {
        class_binaries.push(fs::read(path).expect("failed to read .class file"));
    }
    let exe_path = workdir.path().join(format!("{class_name}.exe"));
    compile_program_to_executable_with_opts(
        &class_binaries,
        class_name,
        runtime_staticlib(),
        &exe_path,
        OptConfig::all_enabled(),
    )
    .unwrap_or_else(|e| panic!("compilation of {class_name} failed: {e}"));

    let mut unsupported = 0;
    let mut failures = Vec::new();
    let from_environment = environments
        .iter()
        .filter(|(settings, _)| locales_take_effect(settings))
        .map(|(settings, lacks)| {
            // Where the system settings choose, the environment changes nothing.
            let lacks = if LANGUAGE_SETTINGS.is_empty() {
                *lacks
            } else {
                Lacks::NOTHING
            };
            let what = format!("{class_name} under [{settings}]");
            (what, Vec::new(), locale_environment(settings), lacks)
        });
    // A class that is run with locales the library lacks also runs with such languages.
    let lacking = environments
        .iter()
        .any(|(_, lacks)| lacks.format && lacks.display);
    let from_settings = LANGUAGE_SETTINGS
        .iter()
        .filter(|[languages, _]| lacking && languages.starts_with("(de"))
        .map(|[languages, formats]| {
            let arguments = vec!["-AppleLanguages", *languages, "-AppleLocale", *formats];
            let what = format!("{class_name} with {languages} and {formats}");
            (what, arguments, locale_environment(""), Lacks::BOTH)
        });
    for (what, arguments, env, lacks) in from_environment.chain(from_settings) {
        let jvm = oracle::java()
            .arg("-cp")
            .arg(workdir.path())
            .arg(class_name)
            .args(&arguments)
            .envs(env.iter().map(|(n, v)| (n, v)))
            .output()
            .expect("failed to invoke java");
        let built = Command::new(&exe_path)
            .args(&arguments)
            .envs(env.iter().map(|(n, v)| (n, v)))
            .test_output(&what);
        if built.status.code() != jvm.status.code() {
            failures.push(format!(
                "{what}: exit code\n--- jvm stderr ---\n{}\n--- stderr ---\n{}",
                String::from_utf8_lossy(&jvm.stderr),
                String::from_utf8_lossy(&built.stderr),
            ));
            continue;
        }
        if built.stderr != jvm.stderr {
            failures.push(format!(
                "{what}: stderr\n  jvm : {}\n  here: {}",
                String::from_utf8_lossy(&jvm.stderr),
                String::from_utf8_lossy(&built.stderr)
            ));
        }
        let jvm_out = String::from_utf8(jvm.stdout).expect("UTF-8 output");
        let built_out = String::from_utf8(built.stdout).expect("UTF-8 output");
        let jvm_lines: Vec<&str> = jvm_out.lines().collect();
        let built_lines: Vec<&str> = built_out.lines().collect();
        if built_lines.len() != jvm_lines.len() {
            failures.push(format!("{what}: line count"));
            continue;
        }
        for (jvm_line, built_line) in jvm_lines.iter().zip(&built_lines) {
            if jvm_line == built_line {
                continue;
            }
            let kind = split_line(jvm_line).map(|(kind, _, _)| kind);
            let allowed = split_line(jvm_line).is_some_and(|(kind, label, _)| {
                let needs_data = match kind {
                    'F' => lacks.format,
                    'D' => lacks.display,
                    'M' => true,
                    _ => false,
                };
                needs_data
                    && split_line(built_line).is_some_and(|(_, built_label, result)| {
                        built_label == label && result == "THROWS UnsupportedOperationException"
                    })
            });
            if allowed {
                if kind != Some('M') {
                    unsupported += 1;
                }
            } else {
                failures.push(format!(
                    "{what}: a line differs without being an unsupported-locale error\n  jvm : {jvm_line}\n  here: {built_line}"
                ));
            }
        }
    }
    assert!(failures.is_empty(), "{}", failures.join("\n"));
    unsupported
}

/// Environments for which every line must be the JVM's.
fn exactly(environments: &[&'static str]) -> Vec<(&'static str, Lacks)> {
    environments
        .iter()
        .map(|settings| (*settings, Lacks::NOTHING))
        .collect()
}

#[test]
fn default_locale_and_user_properties_match_openjdk_under_each_environment() {
    let environments = [
        "",
        "LANG=C",
        "LANG=POSIX",
        "LANG=",
        "LANG=C.UTF-8",
        "LANG=en_US.UTF-8",
        "LANG=en_GB.UTF-8",
        "LANG=de_DE.UTF-8",
        "LANG=fr_FR.UTF-8",
        "LANG=tr_TR.UTF-8",
        "LANG=th_TH.UTF-8",
        "LANG=zh_TW.UTF-8",
        "LANG=he_IL.UTF-8",
        "LANG=sr_RS.UTF-8",
        "LANG=sr_RS.UTF-8@latin",
        "LANG=no_NO.UTF-8@nynorsk",
        "LC_ALL=fr_FR.UTF-8",
        "LC_ALL=fr_FR.UTF-8 LANG=de_DE.UTF-8",
        "LC_ALL=de_DE.UTF-8 LC_CTYPE=fr_FR.UTF-8 LC_MESSAGES=en_GB.UTF-8",
        "LC_CTYPE=fr_FR.UTF-8",
        "LC_MESSAGES=fr_FR.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=fr_FR.UTF-8",
        "LANG=de_DE.UTF-8 LC_MESSAGES=fr_FR.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=C.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=C",
        "LANG=de_DE.UTF-8 LC_MESSAGES=C.UTF-8",
        "LANG=sr_RS.UTF-8@latin LC_CTYPE=de_DE.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=sr_RS.UTF-8@latin",
        "LANG=de_DE.UTF-8 LC_MESSAGES=no_NO.UTF-8@nynorsk",
        "LANG=he_IL.UTF-8 LC_CTYPE=he_IL.UTF-8",
        "LANG=en_US.UTF-8 LC_NUMERIC=de_DE.UTF-8 LC_TIME=de_DE.UTF-8 LANGUAGE=fr_FR",
        "LANG=it_IT.UTF-8",
        "LC_ALL=it_IT.UTF-8 LANG=de_DE.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=it_IT.UTF-8",
        "LANG=de_DE.UTF-8 LC_NUMERIC=it_IT.UTF-8",
        "LC_ALL=de_DE.UTF-8 LC_NUMERIC=it_IT.UTF-8",
        "LANG=nonsense",
        "LANG=de-DE",
        "LANG=xx_YY.UTF-8",
        // A locale the machine lacks makes every default `en_US`, and the standard streams'
        // encoding follows the same decision.
        "LANG=C.UTF-8 LC_TIME=xx_YY.UTF-8",
        "LANG=C.UTF-8 LC_NUMERIC=xx_YY.UTF-8",
        "LANG=de_DE.UTF-8 LC_TIME=xx_YY.UTF-8",
        "LC_CTYPE=C.UTF-8 LC_MESSAGES=xx_YY.UTF-8",
        "LC_ALL=C.UTF-8 LC_TIME=xx_YY.UTF-8",
        // A modifier on the C locale still chooses a script or a variant.
        "LANG=C.UTF-8@latin",
        "LC_CTYPE=C.UTF-8@latin",
        "LC_MESSAGES=C.UTF-8@cyrillic",
        "LANG=C.UTF-8@nynorsk",
        "LC_ALL=C.UTF-8@nynorsk LANG=de_DE.UTF-8",
        "LANG=C@latin",
    ];
    assert_locale_environments("DefaultLocale", &exactly(&environments));
}

/// macOS takes the default locale from its settings. `LC_ALL` names another language, which the JVM
/// ignores there, and `-D` options change the locale as they do elsewhere.
#[test]
fn the_default_locale_follows_the_language_settings_as_on_openjdk() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join("DefaultLocale.java")]],
        workdir.path(),
    );
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    class_binaries.push(
        fs::read(workdir.path().join("DefaultLocale.class")).expect("failed to read .class file"),
    );
    let exe_path = workdir.path().join("locale.exe");
    compile_program_to_executable_with_opts(
        &class_binaries,
        "DefaultLocale",
        runtime_staticlib(),
        &exe_path,
        OptConfig::all_enabled(),
    )
    .expect("compilation of DefaultLocale failed");
    for [languages, formats] in LANGUAGE_SETTINGS {
        let arguments = ["-AppleLanguages", languages, "-AppleLocale", formats];
        for options in ["", "-Duser.language=fr -Duser.country.format=BE"] {
            let what = format!("{languages} {formats} [{options}]");
            let env = [("LC_ALL", "fr_FR.UTF-8"), ("JAVA_TOOL_OPTIONS", options)];
            let jvm = oracle::java()
                .arg("-cp")
                .arg(workdir.path())
                .arg("DefaultLocale")
                .args(arguments)
                .envs(env)
                .output()
                .expect("failed to invoke java");
            assert!(jvm.status.success(), "{what}");
            let built = Command::new(&exe_path)
                .args(arguments)
                .envs(env)
                .test_output(&what);
            assert_eq!(
                String::from_utf8_lossy(&built.stdout),
                String::from_utf8_lossy(&jvm.stdout),
                "{what}"
            );
        }
    }
}

#[test]
fn calls_that_use_the_default_locale_print_what_openjdk_prints_or_report_missing_data() {
    // Locales with data print exactly what the JVM does. A locale the machine lacks gives US
    // English, so those environments belong here too.
    let supported = [
        "",
        "LANG=C",
        "LANG=POSIX",
        "LANG=C.UTF-8",
        "LANG=en_US.UTF-8",
        "LANG=it_IT.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=it_IT.UTF-8",
        "LANG=de_DE.UTF-8 LC_TIME=xx_YY.UTF-8",
    ];
    assert_eq!(
        assert_locale_environments("DefaultLocaleCalls", &exactly(&supported)),
        0,
        "a locale with data reported missing data"
    );
    // The others print the JVM's text, or report that the library lacks the data of the locale
    // the call depends on. The Turkish default is left out: `toUpperCase()` ignores the default
    // locale (the status page's Locales row says so), and it would differ from the JVM's here.
    let unsupported = [
        ("LANG=en_GB.UTF-8", Lacks::BOTH),
        ("LANG=de_DE.UTF-8", Lacks::BOTH),
        ("LANG=fr_FR.UTF-8", Lacks::BOTH),
        ("LANG=th_TH.UTF-8", Lacks::BOTH),
        ("LANG=ar_EG.UTF-8", Lacks::BOTH),
        ("LANG=zh_TW.UTF-8", Lacks::BOTH),
        ("LANG=he_IL.UTF-8", Lacks::BOTH),
        ("LANG=sr_RS.UTF-8@latin", Lacks::BOTH),
        ("LC_ALL=de_DE.UTF-8", Lacks::BOTH),
        // The format locale is `en_DE`: English with the display locale's country.
        ("LANG=de_DE.UTF-8 LC_CTYPE=C.UTF-8", Lacks::BOTH),
        ("LANG=en_US.UTF-8 LC_CTYPE=de_DE.UTF-8", Lacks::FORMAT),
        ("LC_MESSAGES=de_DE.UTF-8", Lacks::DISPLAY),
        // Only the display locale lacks data: names throw, and formatting works.
        (
            "LC_MESSAGES=de_DE.UTF-8 LC_CTYPE=en_US.UTF-8",
            Lacks::DISPLAY,
        ),
    ];
    let reported = assert_locale_environments("DefaultLocaleCalls", &unsupported);
    assert!(
        reported > 0
            || !unsupported
                .iter()
                .any(|(settings, _)| locales_take_effect(settings)),
        "no call reported missing data, so the test checks nothing"
    );
}

#[test]
fn objects_made_or_reset_under_one_default_locale_read_the_right_one_after_it_changes() {
    let environments = [
        ("", Lacks::NOTHING),
        ("LC_ALL=C.UTF-8", Lacks::NOTHING),
        ("LC_ALL=de_DE.UTF-8", Lacks::BOTH),
        ("LANG=en_GB.UTF-8", Lacks::BOTH),
        ("LC_CTYPE=de_DE.UTF-8", Lacks::FORMAT),
    ];
    let reported = assert_locale_environments("LocaleTransitions", &environments);
    assert!(
        reported > 0
            || !environments.iter().any(|(settings, lacks)| {
                (lacks.format || lacks.display) && locales_take_effect(settings)
            }),
        "no call reported missing data, so the test checks nothing"
    );
}

#[test]
fn programs_that_need_no_locale_data_print_the_same_under_every_default_locale() {
    let environments = [
        "",
        "LANG=de_DE.UTF-8",
        "LANG=tr_TR.UTF-8",
        "LANG=th_TH.UTF-8",
        "LANG=zh_TW.UTF-8",
        "LANG=he_IL.UTF-8",
        "LANG=en_GB.UTF-8",
        "LANG=sr_RS.UTF-8@latin",
        "LANG=C.UTF-8",
        "LANG=it_IT.UTF-8",
        "LC_ALL=fr_FR.UTF-8",
        "LANG=de_DE.UTF-8 LC_CTYPE=C.UTF-8",
        "LANG=en_US.UTF-8 LC_CTYPE=de_DE.UTF-8",
    ];
    assert_locale_environments("DefaultLocaleFree", &exactly(&environments));
}

#[test]
fn case_mapping_follows_the_default_locale_and_the_locale_argument_for_tr_az_and_lt() {
    let environments = [
        "",
        "LANG=tr_TR.UTF-8",
        "LC_ALL=az_AZ.UTF-8",
        "LANG=lt_LT.UTF-8",
        "LC_MESSAGES=tr_TR.UTF-8 LANG=en_US.UTF-8",
        "LC_CTYPE=tr_TR.UTF-8 LANG=en_US.UTF-8",
    ];
    assert_locale_environments("LocaleCaseMapping", &exactly(&environments));
}

#[test]
fn a_default_set_before_any_other_locale_use_is_the_one_case_mappings_follow() {
    let environments = ["", "LANG=tr_TR.UTF-8"];
    assert_locale_environments("LocaleSetFirst", &exactly(&environments));
    assert_locale_environments("LocaleSetCategoryFirst", &exactly(&environments));
}

/// A heap that a fixture can fill, and a default locale whose long variant then has no room.
/// The JVM does not read `BROLGA_MAX_HEAP`, so it runs with its usual heap.
fn no_room_for_the_default_locale(language: &str) -> [(&'static str, String); 2] {
    let variant = "a".repeat(60_000);
    [
        (
            "JAVA_TOOL_OPTIONS",
            format!("-Duser.language={language} -Duser.variant={variant}"),
        ),
        ("BROLGA_MAX_HEAP", "4m".to_owned()),
    ]
}

#[test]
fn setting_the_default_locale_does_not_need_the_environment_read() {
    let env = no_room_for_the_default_locale("tr");
    let env = env.each_ref().map(|(name, value)| (*name, value.as_str()));
    assert_fixture_parity_all_modes("LocaleSetFirstWithoutRoom", &env);
}

/// The JVM reads the environment before `main`, so only the compiled program can fail the read.
#[test]
fn a_set_default_that_throws_leaves_the_case_mappings_alone() {
    let env = no_room_for_the_default_locale("en");
    let env = env.each_ref().map(|(name, value)| (*name, value.as_str()));
    let out = run_fixture_natively("LocaleSetAfterFailedRead", &env, &[]);
    assert_eq!(out, "105\nout of memory\nnot set\n105\n65536\n");
}

#[test]
fn a_default_locale_without_data_throws_with_its_source_and_both_ways_out() {
    let workdir = TempDir::new().expect("failed to create temp dir");
    compile_java_stages(
        &[vec![fixtures_dir().join("DefaultLocaleMessage.java")]],
        workdir.path(),
    );
    let mut class_binaries: Vec<Vec<u8>> = stdlib_classes().to_vec();
    let mut app_classes = Vec::new();
    collect_files_with_ext(workdir.path(), "class", &mut app_classes);
    for path in &app_classes {
        class_binaries.push(fs::read(path).expect("failed to read .class file"));
    }
    let exe_path = workdir.path().join("message.exe");
    compile_program_to_executable_with_opts(
        &class_binaries,
        "DefaultLocaleMessage",
        runtime_staticlib(),
        &exe_path,
        OptConfig::all_enabled(),
    )
    .expect("compilation of DefaultLocaleMessage failed");
    let run = |settings: &str| {
        let output = Command::new(&exe_path)
            .args(LANGUAGE_FROM_ENVIRONMENT)
            .envs(locale_environment(settings))
            .test_output("DefaultLocaleMessage");
        assert!(output.status.success(), "{settings}");
        String::from_utf8(output.stdout).expect("UTF-8 output")
    };

    let way_out =
        "Run the program with LC_ALL=C.UTF-8, or call Locale.setDefault(Locale.US) in it.";
    let german = run("LANG=de_DE.UTF-8");
    let lines: Vec<&str> = german.lines().collect();
    assert_eq!(
        lines[0],
        format!(
            "format | number formatting data for locale de_DE. The locale de_DE comes from the environment (LANG=de_DE.UTF-8). {way_out}"
        )
    );
    assert!(
        lines[1].starts_with("scanner | number formatting data for locale de_DE")
            && lines[1].ends_with(&format!("(LANG=de_DE.UTF-8). {way_out}")),
        "{}",
        lines[1]
    );
    // A locale the program asked for, or set itself, is not from the environment.
    assert_eq!(
        lines[2],
        "explicit | number formatting data for locale de_DE"
    );
    assert_eq!(
        lines[7],
        "set by the program | number formatting data for locale de_DE"
    );
    assert_eq!(lines[8], "US | 3");

    // A localized offset reports the missing data itself, never a parse error. The default
    // locale is blamed on the environment, and a locale the program passed is not, even when
    // it equals the environment's.
    let british = run("LANG=en_GB.UTF-8");
    let lines: Vec<&str> = british.lines().collect();
    assert!(
        lines[3].starts_with("offset, default locale | Localized offsets for locale en_GB")
            && lines[3].contains("comes from the environment (LANG=en_GB.UTF-8)"),
        "{}",
        lines[3]
    );
    assert!(
        lines[4].starts_with(
            "offset, an equal locale the program passed | Localized offsets for locale en_GB"
        ) && !lines[4].contains("environment"),
        "{}",
        lines[4]
    );
    assert!(
        lines[5].starts_with("offset, another locale | Localized offsets for locale fr_FR")
            && !lines[5].contains("environment"),
        "{}",
        lines[5]
    );

    // The format locale takes its text from LC_CTYPE, and LC_ALL beats both.
    assert!(
        run("LANG=de_DE.UTF-8 LC_CTYPE=fr_FR.UTF-8")
            .contains("locale fr_FR comes from the environment (LC_CTYPE=fr_FR.UTF-8)")
    );
    assert!(
        run("LC_ALL=fr_FR.UTF-8 LC_CTYPE=de_DE.UTF-8")
            .contains("comes from the environment (LC_ALL=fr_FR.UTF-8)")
    );
    // The language of the macOS settings is not the environment's, and `LC_ALL` doesn't change it.
    for [languages, formats] in LANGUAGE_SETTINGS {
        let language = languages.trim_matches(['(', ')']);
        let language = language.split(',').next().expect("a language");
        if !language.starts_with("de") && language != "zh-Hans" {
            continue;
        }
        let run = |options: Option<&str>| {
            let output = Command::new(&exe_path)
                .args(["-AppleLanguages", languages, "-AppleLocale", formats])
                .env("LC_ALL", "C.UTF-8")
                .envs(options.map(|options| ("JAVA_TOOL_OPTIONS", options)))
                .test_output("DefaultLocaleMessage");
            assert!(output.status.success(), "{languages}");
            String::from_utf8(output.stdout).expect("UTF-8 output")
        };
        let said = run(None);
        let first = said.lines().next().expect("a line");
        assert!(
            first.contains(&format!(
                " comes from the system settings (AppleLanguages={language}). Run the program with \
                 JAVA_TOOL_OPTIONS=\"-Duser.language=en -Duser.country=US -Duser.script=\", or call \
                 Locale.setDefault(Locale.US) in it."
            )),
            "{first}"
        );
        // The advice is enough for a month's name too, which a script that stays would not have.
        let english = run(Some("-Duser.language=en -Duser.country=US -Duser.script="));
        assert!(english.starts_with("format | 3\n"), "{english}");
        assert!(english.contains("\nmonth | false\n"), "{english}");
    }
    // A locale the machine lacks gives US English, which has data.
    if locales_take_effect("LANG=it_IT.UTF-8") {
        assert!(run("LANG=it_IT.UTF-8").starts_with("format | 3\n"));
    }
}

/// A script-only locale and the root locale name the same properties file, and the bundle cache
/// keeps them apart whichever is asked for first. Each order runs in a fresh process.
#[test]
fn a_script_only_locale_and_the_root_locale_get_separate_bundles() {
    let tmp = TempDir::new().expect("temp dir");
    let work = tmp.path();
    let root = fixtures_dir().join("resourcebundle");
    let sources: Vec<String> = [
        "src/app/ScriptOnlyCold.java",
        "src/app/ScriptOnlyRootFirst.java",
    ]
    .iter()
    .map(|name| root.join(name).to_str().expect("UTF-8 path").to_owned())
    .collect();
    let mut javac_args = vec!["-d", "classes"];
    javac_args.extend(sources.iter().map(String::as_str));
    run_tool(work, "javac", &javac_args);
    let classpath = format!("classes:{}", root.join("res").display());
    for main in ["app.ScriptOnlyCold", "app.ScriptOnlyRootFirst"] {
        let jvm = java_classpath(work, &classpath, main);
        assert!(jvm.contains("und-Latn -> [und-Latn]"), "{jvm}");
        assert_eq!(
            compile_and_run_classpath(work, &classpath, Some(main)),
            jvm,
            "{main}"
        );
    }
}
