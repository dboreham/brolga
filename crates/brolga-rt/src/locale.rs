//! The default locales the environment selects, read as the JVM reads them: `LC_MESSAGES` for
//! the default and display locale and `LC_CTYPE` for the format locale, each overridden by
//! `LC_ALL` and falling back to `LANG`. A `-D` option in `JAVA_TOOL_OPTIONS` that names a locale
//! part (`user.language`, `user.script`, `user.country` or `user.variant`, each also with a
//! `.display` or `.format` suffix) changes it, as it does on the JVM.
//!
//! On macOS the first preferred language of the system settings comes before those variables, for
//! every category, and `-D` options change it in the same way.

#[cfg(target_os = "macos")]
mod macos;

#[cfg(unix)]
use std::os::unix::ffi::OsStringExt;
use std::{ffi::CStr, sync::OnceLock};

#[cfg(windows)]
use crate::platform::OsStringExt;

use crate::{gc::JrtObjectHeader, host, launcher_options};

/// The parts of a locale, spelled as the `user.*` system properties spell them.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Parts<'a> {
    language: &'a [u8],
    script: &'a [u8],
    country: &'a [u8],
    variant: &'a [u8],
}

const US_ENGLISH: Parts<'static> = Parts {
    language: b"en",
    script: b"",
    country: b"US",
    variant: b"",
};

impl<'a> Parts<'a> {
    /// Reads a name of the form `language_COUNTRY.codeset@modifier`.
    fn parse(name: &'a [u8]) -> Self {
        let (name, modifier) = split_at_first(name, b'@');
        let has_codeset = name.contains(&b'.');
        let (name, _codeset) = split_at_first(name, b'.');
        let script = match modifier {
            b"latin" | b"iqtelif" => &b"Latn"[..],
            b"cyrillic" => b"Cyrl",
            b"devanagari" => b"Deva",
            _ => b"",
        };
        let variant: &[u8] = if modifier == b"nynorsk" { b"NY" } else { b"" };
        if name == b"C" || name == b"POSIX" {
            // The bare C locale is US English. With a codeset or a modifier it is English of no
            // country, and the modifier still names a script or a variant.
            if !has_codeset && modifier.is_empty() {
                return US_ENGLISH;
            }
            return Parts {
                country: b"",
                script,
                variant,
                ..US_ENGLISH
            };
        }
        let (language, country) = split_at_first(name, b'_');
        Parts {
            language: with_old_code(language),
            script,
            country,
            variant,
        }
    }

    /// Reads a language of the macOS settings, `language-Script-COUNTRY` with the last two
    /// optional. A missing country is that of `formats`, the name of the locale that the settings
    /// give for formats, without the changes after its `@`. Anything after the country is left out:
    /// the JVM cuts such a name in odd places, and the settings offer none.
    #[cfg(target_os = "macos")]
    fn of_system(name: &'a [u8], formats: &'a [u8]) -> Self {
        let is_country = |part: &&[u8]| match part.len() {
            2 => part.iter().all(u8::is_ascii_alphabetic),
            3 => part.iter().all(u8::is_ascii_digit),
            _ => false,
        };
        let mut parts = name.split(|&byte| byte == b'-').peekable();
        let language = parts.next().unwrap_or_default();
        let script = parts
            .next_if(|part| part.len() == 4)
            .filter(|script| SCRIPTS_THE_JVM_KEEPS.contains(script));
        let country = parts.next().filter(is_country);
        let (formats, _) = split_at_first(formats, b'@');
        let of_formats = || formats.split(|&byte| byte == b'_').skip(1).find(is_country);
        Parts {
            language: with_old_code(language),
            script: script.unwrap_or_default(),
            country: country.or_else(of_formats).unwrap_or_default(),
            variant: b"",
        }
    }

    /// Fills each part this locale lacks from `other`.
    fn or(self, other: Parts<'a>) -> Self {
        let pick = |mine: &'a [u8], theirs: &'a [u8]| if mine.is_empty() { theirs } else { mine };
        Parts {
            language: pick(self.language, other.language),
            script: pick(self.script, other.script),
            country: pick(self.country, other.country),
            variant: pick(self.variant, other.variant),
        }
    }
}

/// The scripts that stay in the default locale on macOS. The JVM leaves out any other, found by
/// asking it for each script of ISO 15924.
#[cfg(target_os = "macos")]
const SCRIPTS_THE_JVM_KEEPS: [&[u8]; 10] = [
    b"Arab", b"Cyrl", b"Deva", b"Ethi", b"Hans", b"Hant", b"Latn", b"Sund", b"Syrc", b"Tfng",
];

/// The properties keep the withdrawn ISO 639 codes for Hebrew and Indonesian.
fn with_old_code(language: &[u8]) -> &[u8] {
    match language {
        b"he" => b"iw",
        b"id" => b"in",
        other => other,
    }
}

/// Splits around the first `separator`; the second part is empty when there is none.
fn split_at_first(text: &[u8], separator: u8) -> (&[u8], &[u8]) {
    match text.iter().position(|&b| b == separator) {
        Some(i) => (&text[..i], &text[i + 1..]),
        None => (text, b""),
    }
}

/// The variable that names a category's locale, and its value. An empty variable counts as unset.
fn setting(
    category: &'static str,
    var: &impl Fn(&str) -> Option<Vec<u8>>,
) -> Option<(&'static str, Vec<u8>)> {
    ["LC_ALL", category, "LANG"]
        .into_iter()
        .find_map(|name| Some((name, var(name).filter(|value| !value.is_empty())?)))
}

/// The parts of a locale in the order the properties list them.
fn fields(parts: Parts<'_>) -> [&[u8]; 4] {
    [parts.language, parts.script, parts.country, parts.variant]
}

/// The display and then the format locale, each as language, script, country, variant and the
/// `NAME=value` setting that chose it, every field followed by a NUL. The setting is empty when
/// no variable chose the locale, and when an option changed a part of it.
///
/// `installed` says whether the machine has every locale the environment names. The JVM stays in
/// US English when it lacks one, even one of a category that Java never reads.
///
/// `property` gives the value a `-D` option set for a system property, if one did. A part is the
/// category's own property, else the shared one, and the shared one is the environment's display
/// locale unless an option set it. The format locale also keeps the environment's own parts where
/// they differ from the display locale's.
fn block(
    installed: bool,
    var: impl Fn(&str) -> Option<Vec<u8>>,
    property: impl Fn(&str) -> Option<Vec<u8>>,
) -> Vec<u8> {
    let chosen = |category| setting(category, &var).filter(|_| installed);
    let display = chosen("LC_MESSAGES");
    let format = chosen("LC_CTYPE");
    fn parts<'a>(setting: &'a Option<(&str, Vec<u8>)>) -> Parts<'a> {
        match setting {
            Some((_, value)) => Parts::parse(value),
            None => US_ENGLISH,
        }
    }
    let environment_display = parts(&display);
    let environment_format = parts(&format).or(environment_display);
    block_of(
        environment_display,
        environment_format,
        [&display, &format],
        property,
    )
}

/// The [`block`] of the display and format locale that the machine gives, with the setting that
/// chose each.
fn block_of(
    environment_display: Parts<'_>,
    environment_format: Parts<'_>,
    settings: [&Option<(&'static str, Vec<u8>)>; 2],
    property: impl Fn(&str) -> Option<Vec<u8>>,
) -> Vec<u8> {
    let keys = [
        "user.language",
        "user.script",
        "user.country",
        "user.variant",
    ];
    let mut resolved = [Vec::new(), Vec::new()];
    // Whether an option, and not the environment, chose some part of each locale.
    let mut by_option = [false, false];
    for (at, key) in keys.into_iter().enumerate() {
        let (shown, formatted) = (
            fields(environment_display)[at],
            fields(environment_format)[at],
        );
        let shared = property(key);
        let own_display = property(&format!("{key}.display"));
        let own_format = property(&format!("{key}.format"));
        by_option[0] |= shared.is_some() || own_display.is_some();
        // The environment's own format part, where it has one, outranks the shared property.
        let environment_format_part = (formatted != shown).then(|| formatted.to_vec());
        by_option[1] |=
            own_format.is_some() || (shared.is_some() && environment_format_part.is_none());
        let shared = shared.unwrap_or_else(|| shown.to_vec());
        let own_format = own_format.or(environment_format_part);
        resolved[0].push(own_display.unwrap_or_else(|| shared.clone()));
        resolved[1].push(own_format.unwrap_or(shared));
    }

    let mut block = Vec::new();
    for ((parts, setting), by_option) in resolved.iter().zip(settings).zip(by_option) {
        for field in parts {
            block.extend_from_slice(field);
            block.push(0);
        }
        // An option's choice is not the environment's, so no variable gets the blame.
        if let Some((name, value)) = setting.as_ref().filter(|_| !by_option) {
            block.extend_from_slice(name.as_bytes());
            block.push(b'=');
            block.extend_from_slice(value);
        }
        block.push(0);
    }
    block
}

/// Whether the C library can load every locale the environment names. The process's own locale
/// is put back afterwards. The answer is found once, so the stream encoding and the default
/// locales always agree.
pub(crate) fn environment_locale_is_installed() -> bool {
    static INSTALLED: OnceLock<bool> = OnceLock::new();
    *INSTALLED.get_or_init(probe_environment_locale)
}

/// Whether a variable that decides the codeset is set. The JVM takes UTF-8 when none is, though
/// the C library then answers as for `C`.
#[cfg(target_os = "macos")]
pub(crate) fn selects_a_codeset() -> bool {
    ["LC_ALL", "LC_CTYPE", "LANG"]
        .into_iter()
        .any(|name| std::env::var_os(name).is_some_and(|value| !value.is_empty()))
}

fn probe_environment_locale() -> bool {
    // SAFETY: A null name only queries. Only one thread runs Java code, so no other thread uses
    // the process locale while it changes, and the result is copied before the next call.
    unsafe {
        let before = libc::setlocale(libc::LC_ALL, std::ptr::null());
        assert!(!before.is_null(), "setlocale reports the locale in force");
        let before = CStr::from_ptr(before).to_owned();
        let installed = !libc::setlocale(libc::LC_ALL, c"".as_ptr()).is_null();
        let restored = libc::setlocale(libc::LC_ALL, before.as_ptr());
        assert!(
            !restored.is_null(),
            "the locale that was in force can be selected again"
        );
        installed
    }
}

/// The value a `-D` option in `JAVA_TOOL_OPTIONS` gave a system property.
fn launcher_property(name: &str) -> Option<Vec<u8>> {
    launcher_options::options()
        .property(name.as_bytes())
        .map(<[u8]>::to_vec)
}

/// The [`block`] of this process. On macOS both locales are the language of the system settings,
/// and the environment counts only when the settings name none, as on the JVM. A privileged process
/// follows the environment alone: CoreFoundation decides by `issetugid` whether the caller may
/// choose the preferences it reads, and [`is_privileged`] covers more.
///
/// [`is_privileged`]: crate::privilege::is_privileged
fn process_block() -> Vec<u8> {
    #[cfg(target_os = "macos")]
    if !crate::privilege::is_privileged() {
        let macos::Settings { language, formats } = macos::settings();
        // A program argument can hold any text, and a language is ASCII.
        if !language.is_empty() && language.is_ascii() {
            let parts = Parts::of_system(language, formats);
            let setting = Some(("AppleLanguages", language.clone()));
            return block_of(parts, parts, [&setting, &setting], launcher_property);
        }
    }
    block(
        environment_locale_is_installed(),
        |name| std::env::var_os(name).map(OsStringExt::into_vec),
        launcher_property,
    )
}

/// The language of the default locale the environment and the `-D` options select.
pub(crate) fn environment_default_language() -> Vec<u8> {
    process_block()
        .split(|&b| b == 0)
        .next()
        .expect("a split yields a first field")
        .to_vec()
}

/// Copies the default locales into `buf` in the form [`block`] describes, and returns the
/// block's full length.
///
/// # Safety
/// `buf` must be a live `byte[]`; the Java caller passes a non-null one.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_default_locales(buf: *mut JrtObjectHeader) -> i32 {
    let block = process_block();
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { host::fill(buf, &block) }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The block for an environment, with `|` for each NUL.
    fn read(installed: bool, env: &[(&str, &str)]) -> String {
        read_with(installed, env, &[])
    }

    /// The same, with the `-D` options `defined` as (property, value).
    fn read_with(installed: bool, env: &[(&str, &str)], defined: &[(&str, &str)]) -> String {
        let lookup = |list: &[(&str, &str)], name: &str| {
            list.iter()
                .find(|(n, _)| *n == name)
                .map(|(_, v)| v.as_bytes().to_vec())
        };
        let block = block(
            installed,
            |name| lookup(env, name),
            |name| lookup(defined, name),
        );
        String::from_utf8(block)
            .expect("the test environment is UTF-8")
            .replace('\0', "|")
    }

    /// What the macOS settings `language` and `formats` select, as OpenJDK 25 answers.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_language_of_the_settings_takes_a_missing_country_from_the_formats() {
        let read = |language: &str, formats: &str| {
            let parts = Parts::of_system(language.as_bytes(), formats.as_bytes());
            assert_eq!(parts.variant, b"");
            [parts.language, parts.script, parts.country]
                .map(|part| std::str::from_utf8(part).expect("ASCII"))
                .join("|")
        };
        assert_eq!(read("de-CH", "en_US"), "de||CH");
        assert_eq!(read("de", "en_US"), "de||US");
        assert_eq!(read("es-419", "en_US"), "es||419");
        assert_eq!(read("en", "en_001"), "en||001");
        // A region chosen apart from the language is a change to the name, which the JVM ignores.
        assert_eq!(read("de", "en_US@rg=dezzzz"), "de||US");
        assert_eq!(read("zh-Hans", "zh_Hant_TW"), "zh|Hans|TW");
        assert_eq!(read("sr-Latn-RS", "en_US"), "sr|Latn|RS");
        // A script that the JVM leaves out.
        assert_eq!(read("ff-Adlm-GN", "en_US"), "ff||GN");
        assert_eq!(read("he", "he_IL"), "iw||IL");
        assert_eq!(read("id-ID", "en_US"), "in||ID");
        // Neither names a country, and what follows one is left out.
        assert_eq!(read("de", "fr"), "de||");
        assert_eq!(read("ca-ES-valencia", "en_US"), "ca||ES");
    }

    #[test]
    fn a_defined_property_replaces_a_part_of_both_locales() {
        let env = [("LANG", "en_US.UTF-8")];
        assert_eq!(
            read_with(true, &env, &[("user.language", "de")]),
            "de||US|||de||US|||"
        );
        assert_eq!(
            read_with(true, &env, &[("user.language", "fr"), ("user.country", "")]),
            "fr|||||fr|||||"
        );
        assert_eq!(
            read_with(
                true,
                &env,
                &[("user.script", "Latn"), ("user.variant", "X")]
            ),
            "en|Latn|US|X||en|Latn|US|X||"
        );
    }

    #[test]
    fn a_locale_an_option_changed_names_no_variable() {
        let env = [("LANG", "en_US.UTF-8"), ("LC_CTYPE", "fr_FR.UTF-8")];
        assert_eq!(
            read_with(true, &env, &[("user.language", "de")]),
            "de||US|||fr||FR||LC_CTYPE=fr_FR.UTF-8|"
        );
        assert_eq!(
            read_with(true, &env, &[("user.language.display", "de")]),
            "de||US|||fr||FR||LC_CTYPE=fr_FR.UTF-8|"
        );
    }

    #[test]
    fn a_category_property_changes_one_locale_only() {
        let env = [("LANG", "en_US.UTF-8")];
        assert_eq!(
            read_with(true, &env, &[("user.language.format", "fr")]),
            "en||US||LANG=en_US.UTF-8|fr||US|||"
        );
        assert_eq!(
            read_with(true, &env, &[("user.language.display", "de")]),
            "de||US|||en||US||LANG=en_US.UTF-8|"
        );
    }

    #[test]
    fn a_shared_property_keeps_the_environments_own_format_parts() {
        let env = [("LANG", "de_DE"), ("LC_CTYPE", "fr_FR")];
        assert_eq!(
            read_with(true, &env, &[("user.language", "it")]),
            "it||DE|||fr||FR||LC_CTYPE=fr_FR|"
        );
    }

    #[test]
    fn each_category_takes_lc_all_then_its_own_variable_then_lang() {
        assert_eq!(read(true, &[]), "en||US|||en||US|||");
        assert_eq!(
            read(
                true,
                &[("LANG", "de_DE.UTF-8"), ("LC_CTYPE", "fr_FR.UTF-8")]
            ),
            "de||DE||LANG=de_DE.UTF-8|fr||FR||LC_CTYPE=fr_FR.UTF-8|"
        );
        assert_eq!(
            read(true, &[("LANG", "de_DE"), ("LC_MESSAGES", "fr_FR")]),
            "fr||FR||LC_MESSAGES=fr_FR|de||DE||LANG=de_DE|"
        );
        assert_eq!(
            read(true, &[("LC_ALL", "ja_JP"), ("LC_CTYPE", "fr_FR")]),
            "ja||JP||LC_ALL=ja_JP|ja||JP||LC_ALL=ja_JP|"
        );
        assert_eq!(
            read(true, &[("LC_ALL", ""), ("LANG", "de_DE")]),
            "de||DE||LANG=de_DE|de||DE||LANG=de_DE|"
        );
    }

    #[test]
    fn a_missing_locale_gives_us_english_that_no_variable_chose() {
        assert_eq!(
            read(false, &[("LANG", "it_IT.UTF-8")]),
            "en||US|||en||US|||"
        );
    }

    #[test]
    fn the_format_locale_fills_its_gaps_from_the_display_locale() {
        assert_eq!(
            read(true, &[("LANG", "de_DE.UTF-8"), ("LC_CTYPE", "C.UTF-8")]),
            "de||DE||LANG=de_DE.UTF-8|en||DE||LC_CTYPE=C.UTF-8|"
        );
        assert_eq!(
            read(true, &[("LANG", "sr_RS@latin"), ("LC_CTYPE", "de_DE")]),
            "sr|Latn|RS||LANG=sr_RS@latin|de|Latn|DE||LC_CTYPE=de_DE|"
        );
    }

    #[test]
    fn names_parse_into_the_property_spellings() {
        let parts = |name: &'static str| {
            let p = Parts::parse(name.as_bytes());
            [p.language, p.script, p.country, p.variant]
                .map(|f| std::str::from_utf8(f).expect("ASCII"))
                .join(",")
        };
        assert_eq!(parts("C"), "en,,US,");
        assert_eq!(parts("POSIX"), "en,,US,");
        assert_eq!(parts("C.UTF-8"), "en,,,");
        assert_eq!(parts("C.utf8"), "en,,,");
        assert_eq!(parts("C.UTF-8@latin"), "en,Latn,,");
        assert_eq!(parts("C.UTF-8@nynorsk"), "en,,,NY");
        assert_eq!(parts("POSIX@cyrillic"), "en,Cyrl,,");
        assert_eq!(parts("de_DE.ISO-8859-1"), "de,,DE,");
        assert_eq!(parts("de_DE@euro"), "de,,DE,");
        assert_eq!(parts("sr_RS.UTF-8@latin"), "sr,Latn,RS,");
        assert_eq!(parts("uz_UZ@cyrillic"), "uz,Cyrl,UZ,");
        assert_eq!(parts("ks_IN@devanagari"), "ks,Deva,IN,");
        assert_eq!(parts("tt_RU@iqtelif"), "tt,Latn,RU,");
        assert_eq!(parts("no_NO.UTF-8@nynorsk"), "no,,NO,NY");
        assert_eq!(parts("he_IL.UTF-8"), "iw,,IL,");
        assert_eq!(parts("id_ID"), "in,,ID,");
        assert_eq!(parts("de-DE"), "de-DE,,,");
        assert_eq!(parts("xx"), "xx,,,");
    }
}
