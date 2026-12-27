//! The library methods that compile a regular expression from an argument. The lifter sends a
//! call whose expression is a constant to one of two variants: a search for the text, when the
//! expression matches only that text, and otherwise one that keeps the compiled pattern.

const STRING: &str = "java/lang/String";
const PATTERN: &str = "java/util/regex/Pattern";

/// What a variant calls in place of `Pattern.compile(String)`, with the same descriptor.
const KEPT: &str = "__jrtKept";

/// A method that takes a regular expression, and the variants of it, which have its descriptor.
pub struct RegexCall {
    owner: &'static str,
    name: &'static str,
    descriptor: &'static str,
    /// The variant that keeps the compiled pattern.
    pub kept: &'static str,
    /// The variant that searches for plain text and never names `Pattern`.
    pub plain: &'static str,
    /// Where the expression is among the call's operands, the receiver included.
    pub expression: usize,
    /// Where the replacement string is, for a call that has one.
    pub replacement: Option<usize>,
}

const fn string_call(
    name: &'static str,
    descriptor: &'static str,
    kept: &'static str,
    plain: &'static str,
) -> RegexCall {
    RegexCall {
        owner: STRING,
        name,
        descriptor,
        kept,
        plain,
        expression: 1,
        replacement: None,
    }
}

const fn replacing_call(name: &'static str, kept: &'static str, plain: &'static str) -> RegexCall {
    RegexCall {
        replacement: Some(2),
        ..string_call(
            name,
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            kept,
            plain,
        )
    }
}

const CALLS: [RegexCall; 7] = [
    string_call(
        "matches",
        "(Ljava/lang/String;)Z",
        "__jrtMatches",
        "__jrtPlainMatches",
    ),
    string_call(
        "split",
        "(Ljava/lang/String;)[Ljava/lang/String;",
        "__jrtSplit",
        "__jrtPlainSplit",
    ),
    string_call(
        "split",
        "(Ljava/lang/String;I)[Ljava/lang/String;",
        "__jrtSplit",
        "__jrtPlainSplit",
    ),
    string_call(
        "splitWithDelimiters",
        "(Ljava/lang/String;I)[Ljava/lang/String;",
        "__jrtSplitWithDelimiters",
        "__jrtPlainSplitWithDelimiters",
    ),
    replacing_call("replaceAll", "__jrtReplaceAll", "__jrtPlainReplaceAll"),
    replacing_call(
        "replaceFirst",
        "__jrtReplaceFirst",
        "__jrtPlainReplaceFirst",
    ),
    RegexCall {
        owner: PATTERN,
        name: "matches",
        descriptor: "(Ljava/lang/String;Ljava/lang/CharSequence;)Z",
        kept: "__jrtMatches",
        plain: "__jrtPlainMatches",
        expression: 0,
        replacement: None,
    },
];

/// The text that `expression` matches, when it matches that text and nothing else: the one rule
/// for which constants need no engine. It follows `Pattern`'s documentation: characters without
/// a construct of their own, a backslash before an ASCII character that is neither letter nor
/// digit, and `\Q...\E`. An empty text, an unclosed `\Q` and a surrogate without its partner
/// beside it in the expression stay with the engine, which matches whole code points.
pub fn literal_text(expression: &[u16]) -> Option<Vec<u16>> {
    if char::decode_utf16(expression.iter().copied()).any(|c| c.is_err()) {
        return None;
    }
    let ascii = |unit: u16| u8::try_from(unit).ok().filter(u8::is_ascii);
    let mut text = Vec::with_capacity(expression.len());
    let mut units = expression.iter().copied();
    while let Some(unit) = units.next() {
        match ascii(unit) {
            Some(b'\\') => match ascii(units.next()?)? {
                b'Q' => loop {
                    let quoted = units.next()?;
                    if ascii(quoted) == Some(b'\\') && units.clone().next() == Some(u16::from(b'E'))
                    {
                        units.next();
                        break;
                    }
                    text.push(quoted);
                },
                escaped if !escaped.is_ascii_alphanumeric() => text.push(u16::from(escaped)),
                _ => return None,
            },
            Some(b'.' | b'[' | b'(' | b')' | b'*' | b'+' | b'?' | b'{' | b'|' | b'^' | b'$') => {
                return None;
            }
            _ => text.push(unit),
        }
    }
    (!text.is_empty()).then_some(text)
}

/// Whether a replacement string stands for itself: `$` and `\` are its only special characters.
pub fn is_literal_replacement(replacement: &[u16]) -> bool {
    !replacement
        .iter()
        .any(|&unit| unit == u16::from(b'$') || unit == u16::from(b'\\'))
}

/// The name the program wrote for a call, or `compile` for the helper that stands for it.
pub(crate) fn written_name<'a>(owner: &str, name: &'a str) -> &'a str {
    if is_helper(owner, name) {
        return "compile";
    }
    CALLS
        .iter()
        .find(|call| call.owner == owner && (call.kept == name || call.plain == name))
        .map_or(name, |call| call.name)
}

pub(crate) fn is_helper(owner: &str, name: &str) -> bool {
    (owner, name) == (PATTERN, KEPT)
}

/// The call that takes a regular expression, if this is one.
pub fn regex_call(owner: &str, name: &str, descriptor: &str) -> Option<&'static RegexCall> {
    CALLS
        .iter()
        .find(|call| (call.owner, call.name, call.descriptor) == (owner, name, descriptor))
}

/// Whether `name` is a variant that searches for plain text.
pub(crate) fn is_plain(name: &str) -> bool {
    CALLS.iter().any(|call| call.plain == name)
}

#[cfg(test)]
mod tests {
    use super::literal_text;

    fn literal(expression: &str) -> Option<String> {
        let units: Vec<u16> = expression.encode_utf16().collect();
        literal_text(&units).map(|text| String::from_utf16(&text).expect("the text is paired"))
    }

    #[test]
    fn plain_expressions_give_their_text() {
        for (expression, text) in [
            (",", ","),
            (": ", ": "),
            ("]}-&", "]}-&"),
            ("\\.", "."),
            ("\\\\", "\\"),
            ("a\\|b", "a|b"),
            ("\\Q.*\\E", ".*"),
            ("x\\Q\\\\Ey", "x\\y"),
            ("\\Q\\E\\\\E\\Q\\E", "\\E"),
            ("\u{1F600}", "\u{1F600}"),
        ] {
            assert_eq!(literal(expression).as_deref(), Some(text), "{expression}");
        }
    }

    #[test]
    fn anything_else_stays_with_the_engine() {
        for expression in [
            "", "\\Q\\E", ".", "a+", "a*", "a?", "a|b", "(a)", "a)", "[a]", "a{2}", "^a", "a$",
            "\\t", "\\d", "\\1", "\\0", "\\E", "\\", "\\Qa", "\\\u{e9}",
        ] {
            assert_eq!(literal(expression), None, "{expression}");
        }
    }

    #[test]
    fn a_surrogate_without_its_partner_stays_with_the_engine() {
        let quote = |unit: u16| {
            let mut quoted: Vec<u16> = "\\Q".encode_utf16().collect();
            quoted.push(unit);
            quoted.extend("\\E".encode_utf16());
            quoted
        };
        assert_eq!(literal_text(&[0xD83D]), None);
        assert_eq!(literal_text(&[0xDE00]), None);
        assert_eq!(literal_text(&[quote(0xD83D), quote(0xDE00)].concat()), None);
    }
}
