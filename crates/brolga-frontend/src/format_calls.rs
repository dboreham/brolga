//! Names the lifter and the library share for format strings. A format method whose format is a
//! string constant with no `%t` or `%T` conversion goes to its `__jrt` twin, which never installs
//! date formatting. So such a program links none, whatever it boxes. Every other call keeps the
//! JDK entry, which installs it.

const STRING: &str = "java/lang/String";
const FORMATTER: &str = "java/util/Formatter";
const PRINT_STREAM: &str = "java/io/PrintStream";
const PRINT_WRITER: &str = "java/io/PrintWriter";
const CONSOLE: &str = "java/io/Console";

/// Every format method with a twin: its class, its name and the twin's, which takes the same
/// parameters.
const TWINS: [(&str, &str, &str); 11] = [
    (STRING, "format", "__jrtFormat"),
    (STRING, "formatted", "__jrtFormatted"),
    (FORMATTER, "format", "__jrtFormat"),
    (PRINT_STREAM, "format", "__jrtFormat"),
    (PRINT_STREAM, "printf", "__jrtPrintf"),
    (PRINT_WRITER, "format", "__jrtFormat"),
    (PRINT_WRITER, "printf", "__jrtPrintf"),
    (CONSOLE, "format", "__jrtFormat"),
    (CONSOLE, "printf", "__jrtPrintf"),
    (CONSOLE, "readLine", "__jrtReadLine"),
    (CONSOLE, "readPassword", "__jrtReadPassword"),
];

/// A format method's twin.
pub struct Twin {
    pub name: &'static str,
    /// Which operand of the call holds the format, counting a receiver.
    pub format: usize,
    /// The methods of the class that the twin goes past: a subclass that declares one of them
    /// keeps the JDK entry.
    pub skips: &'static [(&'static str, &'static str)],
}

const PRINTING: [(&str, &str); 4] = [
    ("format", "(Ljava/lang/String;[Ljava/lang/Object;)"),
    (
        "format",
        "(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)",
    ),
    ("printf", "(Ljava/lang/String;[Ljava/lang/Object;)"),
    (
        "printf",
        "(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)",
    ),
];

/// The twin of a call to `owner`'s `name` `descriptor`, or None when it takes no format.
/// `receiver` is whether the call has one.
pub fn twin(owner: &str, name: &str, descriptor: &str, receiver: bool) -> Option<Twin> {
    let &(_, _, twin) = TWINS
        .iter()
        .find(|(class, method, _)| *class == owner && *method == name)?;
    let format = if owner == STRING && name == "formatted" {
        0
    } else if descriptor.starts_with("(Ljava/lang/String;[Ljava/lang/Object;)") {
        usize::from(receiver)
    } else if descriptor.starts_with("(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)") {
        usize::from(receiver) + 1
    } else {
        return None;
    };
    let skips: &[_] = if owner == PRINT_STREAM || owner == PRINT_WRITER {
        &PRINTING
    } else {
        &[]
    };
    Some(Twin {
        name: twin,
        format,
        skips,
    })
}

/// The method the program calls, for a twin. Any other name is its own.
pub(crate) fn written_name<'a>(owner: &str, name: &'a str) -> &'a str {
    TWINS
        .iter()
        .find(|(class, _, twin)| (*class, *twin) == (owner, name))
        .map_or(name, |&(_, method, _)| method)
}

/// Whether a format may hold a date and time conversion: a `%`, then any characters an argument
/// index, flags, a width or a precision are written with, then `t` or `T`.
pub fn may_format_dates(format: &[u16]) -> bool {
    let is = |unit: u16, set: &str| set.bytes().any(|b| u16::from(b) == unit);
    format.iter().enumerate().any(|(at, &unit)| {
        is(unit, "%")
            && format[at + 1..]
                .iter()
                .find(|&&next| !is(next, "0123456789$<-#+ ,(."))
                .is_some_and(|&next| is(next, "tT"))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dates(format: &str) -> bool {
        may_format_dates(&format.encode_utf16().collect::<Vec<_>>())
    }

    #[test]
    fn every_twin_is_shown_as_its_method() {
        for (class, method, twin) in TWINS {
            assert_eq!(written_name(class, twin), method);
        }
    }

    #[test]
    fn a_date_conversion_is_found_behind_index_flags_and_width() {
        for format in [
            "%tF",
            "at %TB.",
            "%1$tY",
            "%<te",
            "%-12tc",
            "%.2tF",
            "%%tF",
            "100% then %s %th",
        ] {
            assert!(dates(format), "{format}");
        }
    }

    #[test]
    fn other_formats_hold_no_date_conversion() {
        for format in [
            "",
            "%s",
            "%d ms",
            "time: %8.3f t",
            "%n%%",
            "%",
            "tT",
            "%x%X",
        ] {
            assert!(!dates(format), "{format}");
        }
    }
}
