//! Names the lifter and the library share for `MessageFormat` patterns. A constructor,
//! `applyPattern` or static `format` call with a constant pattern goes to a library entry that
//! builds only what the pattern can name: no date subformats, or only `date` and `time` ones. So
//! such a program links no date formatting, list formatting or `java.time` it does not name.
//! Every other call keeps the JDK entry, which links all of them.

pub const MESSAGE_FORMAT: &str = "java/text/MessageFormat";

/// The constructors that take a pattern first, each with the date-free and the dates-only
/// constructor it becomes: the same parameters and a trailing `Void` or `Boolean`, passed `null`.
pub const CONSTRUCTORS: [(&str, &str, &str); 2] = [
    (
        "(Ljava/lang/String;)V",
        "(Ljava/lang/String;Ljava/lang/Void;)V",
        "(Ljava/lang/String;Ljava/lang/Boolean;)V",
    ),
    (
        "(Ljava/lang/String;Ljava/util/Locale;)V",
        "(Ljava/lang/String;Ljava/util/Locale;Ljava/lang/Void;)V",
        "(Ljava/lang/String;Ljava/util/Locale;Ljava/lang/Boolean;)V",
    ),
];

pub const APPLY_PATTERN: &str = "applyPattern";
pub const APPLY_PATTERN_DESCRIPTOR: &str = "(Ljava/lang/String;)V";
/// The date-free `applyPattern`, with the same descriptor.
pub const DATE_FREE_APPLY_PATTERN: &str = "__jrtApplyPattern";
/// The dates-only `applyPattern`, with the same descriptor.
pub const DATES_APPLY_PATTERN: &str = "__jrtApplyDatePattern";

pub const FORMAT: &str = "format";
pub const FORMAT_DESCRIPTOR: &str = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;";
/// The date-free static `format`, with the same descriptor.
pub const DATE_FREE_FORMAT: &str = "__jrtFormat";
/// The dates-only static `format`, with the same descriptor.
pub const DATES_FORMAT: &str = "__jrtFormatDates";

/// The element types that build `date` or `time` subformats.
const DATE_TYPES: [&str; 2] = ["date", "time"];

/// The element types that build list or `java.time` subformats.
const NEWER_TYPES: [&str; 19] = [
    "list",
    "dtf_date",
    "dtf_time",
    "dtf_datetime",
    "basic_iso_date",
    "iso_local_date",
    "iso_offset_date",
    "iso_date",
    "iso_local_time",
    "iso_offset_time",
    "iso_time",
    "iso_local_date_time",
    "iso_offset_date_time",
    "iso_zoned_date_time",
    "iso_date_time",
    "iso_ordinal_date",
    "iso_week_date",
    "iso_instant",
    "rfc_1123_date_time",
];

/// What the subformats of a pattern may need beyond numbers and choices.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Needs {
    Nothing,
    /// `date` or `time` subformats only.
    Dates,
    /// A list or `java.time` subformat.
    Newer,
}

/// What a pattern may build, at any depth of nested choice patterns.
///
/// The library reads an element's type as the text between the element's first two top-level
/// commas, or between its first comma and its closing brace, trimmed of characters up to
/// U+0020 and upper-cased in the root locale. That gives one of the type names only from the
/// characters `folded` reads as its letters. A choice result's nested pattern is text of the
/// pattern with quotes removed. So a pattern that builds such a subformat contains, once its
/// quotes are removed, a comma, then characters up to U+0020, then the name, then characters up
/// to U+0020, then a comma or a closing brace. Removing quotes keeps every such run intact,
/// since the run holds no quote. A pattern may contain such a run and build nothing, and then
/// only costs size.
pub fn needs(pattern: &[u16]) -> Needs {
    let units: Vec<u16> = pattern
        .iter()
        .copied()
        .filter(|&u| u != u16::from(b'\''))
        .flat_map(folded)
        .collect();
    let blank = |u: &u16| *u <= 0x20;
    let mut result = Needs::Nothing;
    for (start, _) in units
        .iter()
        .enumerate()
        .filter(|&(_, &u)| u == u16::from(b','))
    {
        let rest = &units[start + 1..];
        let rest = &rest[rest.iter().take_while(|u| blank(u)).count()..];
        let is_type = |name: &&str| {
            let Some((word, after)) = rest.split_at_checked(name.len()) else {
                return false;
            };
            let same = word
                .iter()
                .zip(name.bytes())
                .all(|(&u, b)| u8::try_from(u).is_ok_and(|u| u.eq_ignore_ascii_case(&b)));
            let end = after.iter().find(|u| !blank(u));
            same && end.is_some_and(|&u| u == u16::from(b',') || u == u16::from(b'}'))
        };
        if NEWER_TYPES.iter().any(is_type) {
            return Needs::Newer;
        }
        if DATE_TYPES.iter().any(is_type) {
            result = Needs::Dates;
        }
    }
    result
}

/// The units `unit` stands for in a type name: the letters it upper-cases to, for the characters
/// outside ASCII that upper-case to ASCII letters of one, and otherwise itself.
fn folded(unit: u16) -> impl Iterator<Item = u16> {
    let letters: &[u8] = match unit {
        0x0131 => b"i",
        0x017F => b"s",
        0xFB00 => b"ff",
        0xFB05 | 0xFB06 => b"st",
        _ => b"",
    };
    let itself = letters.is_empty().then_some(unit);
    letters.iter().map(|&b| u16::from(b)).chain(itself)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn of(pattern: &str) -> Needs {
        needs(&pattern.encode_utf16().collect::<Vec<_>>())
    }

    #[test]
    fn date_and_time_elements_need_dates() {
        for pattern in [
            "{0,date}",
            "{0,time,short}",
            "at {1, DATE ,yyyy}",
            "{0,\tTime\n}",
            "{0,choice,0#none|1#{1,date}}",
            "{0,choice,1#{1,d'a'te}}",
            "{0,'date'}",
        ] {
            assert_eq!(of(pattern), Needs::Dates, "{pattern}");
        }
    }

    #[test]
    fn text_that_reads_as_an_element_counts_conservatively() {
        assert_eq!(of("hours,time}"), Needs::Dates);
        assert_eq!(of("{0,number,date}"), Needs::Dates);
    }

    #[test]
    fn list_and_java_time_elements_need_the_newer_formats() {
        for pattern in [
            "{0,list}",
            "{0, List ,or}",
            "{0,dtf_date,full}",
            "{0,ISO_WEEK_DATE}",
            "{0,l\u{131}st}",
            "{0,li\u{FB06}}",
            "{0,iso_o\u{FB00}set_date}",
            "{0,i\u{17F}o_date}",
            "{0,date} {1,list}",
            "{0,choice,1#{1,l'i'st}}",
        ] {
            assert_eq!(of(pattern), Needs::Newer, "{pattern}");
        }
    }

    #[test]
    fn other_patterns_are_date_free() {
        for pattern in [
            "{0} has {1,number} items",
            "{0,choice,0#none|1#one}",
            "time: {0}, date: {1}",
            "{0,dates}",
            "{0,daté}",
            "{0,lists}",
            "{0,iso_wee\u{212A}_date}",
            "a, list of things",
            "",
        ] {
            assert_eq!(of(pattern), Needs::Nothing, "{pattern}");
        }
    }
}
