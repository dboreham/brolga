//! Compares the regex battery's output from OpenJDK and from a native binary, line by line.
//!
//! Each line holds everything observable about one case. Lines may differ only where the
//! library reports a construct as unsupported, or in where a syntax error of a pattern with a
//! quotation is counted. The number of such lines is pinned per kind, so a fix or a regression
//! in any kind shows up as a changed count.

use std::{collections::BTreeMap, fmt::Write as _, fs, path::Path};

/// Constructs the library parses but reports with UnsupportedOperationException.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub enum Construct {
    Grapheme,
    GraphemeBoundary,
    CharacterName,
    CanonEq,
}

impl Construct {
    /// How the construct's UnsupportedOperationException message begins, as the battery encodes it.
    fn message(self) -> &'static str {
        match self {
            Construct::Grapheme => "\\u005cX:",
            Construct::GraphemeBoundary => "\\u005cb{g}:",
            Construct::CharacterName => "\\u005cN{...}:",
            Construct::CanonEq => "Pattern.CANON_EQ",
        }
    }

    const ALL: [Construct; 4] = [
        Construct::Grapheme,
        Construct::GraphemeBoundary,
        Construct::CharacterName,
        Construct::CanonEq,
    ];
}

/// Why a line may differ. A kind with a construct ends, on our side, in an unsupported-construct
/// report or in a syntax error that only an unsupported construct can cause.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub enum Allowance {
    /// The JVM compiles the pattern; we parse all of it and report the construct.
    Unsupported(Construct),
    /// The same, reached through String.matches, replaceAll or split.
    UnsupportedViaString(Construct),
    /// The JVM rejects an unknown \N{name}; without the name list we report \N{...} instead.
    UnknownCharacterName,
    /// The same, when the pattern also has a later syntax error, which we report instead.
    UnknownCharacterNameLaterError,
    /// A range whose end is \N{name}, legal or not depending on the name's code point.
    CharacterNameRangeEnd,
    /// The same, when the pattern also has a later syntax error, which we report instead.
    CharacterNameRangeEndLaterError,
    /// Under CANON_EQ the JVM's syntax error quotes its rewritten pattern; the description agrees.
    CanonEqRewrittenQuote,
    /// Under CANON_EQ the JVM parsed its rewritten text and found a different syntax error.
    CanonEqRewrittenOtherError,
    /// Under CANON_EQ the JVM judged a lookbehind in its rewritten pattern.
    CanonEqRewrittenLookBehind,
    /// The pattern is valid as written, and only the JVM's CANON_EQ rewrite of it is not.
    CanonEqRewrittenOnly,
    /// A syntax error in a pattern with a quotation: we count the index in the pattern as given,
    /// which getPattern returns, and the JVM counts it elsewhere. All else agrees.
    QuotationIndex,
    /// The same, for an unknown property whose name the JVM gives with escapes of its own.
    QuotationPropertyName,
}

impl Allowance {
    /// The unsupported construct behind this kind of difference, if one is.
    pub fn construct(self) -> Option<Construct> {
        Some(match self {
            Allowance::QuotationIndex | Allowance::QuotationPropertyName => return None,
            Allowance::Unsupported(c) | Allowance::UnsupportedViaString(c) => c,
            Allowance::UnknownCharacterName
            | Allowance::UnknownCharacterNameLaterError
            | Allowance::CharacterNameRangeEnd
            | Allowance::CharacterNameRangeEndLaterError => Construct::CharacterName,
            Allowance::CanonEqRewrittenQuote
            | Allowance::CanonEqRewrittenOtherError
            | Allowance::CanonEqRewrittenLookBehind
            | Allowance::CanonEqRewrittenOnly => Construct::CanonEq,
        })
    }
}

/// Allowance counts for every case in cases.tsv.
pub const PINNED: &[(Allowance, usize)] = &[
    (Allowance::Unsupported(Construct::Grapheme), 293),
    (Allowance::Unsupported(Construct::GraphemeBoundary), 774),
    (Allowance::Unsupported(Construct::CharacterName), 372),
    (Allowance::Unsupported(Construct::CanonEq), 1296),
    (Allowance::UnsupportedViaString(Construct::Grapheme), 15),
    (
        Allowance::UnsupportedViaString(Construct::GraphemeBoundary),
        99,
    ),
    (
        Allowance::UnsupportedViaString(Construct::CharacterName),
        28,
    ),
    (Allowance::UnsupportedViaString(Construct::CanonEq), 15),
    (Allowance::UnknownCharacterName, 41),
    (Allowance::UnknownCharacterNameLaterError, 10),
    (Allowance::CharacterNameRangeEnd, 2),
    (Allowance::CharacterNameRangeEndLaterError, 5),
    (Allowance::CanonEqRewrittenQuote, 171),
    (Allowance::CanonEqRewrittenOtherError, 8),
    (Allowance::CanonEqRewrittenLookBehind, 10),
    (Allowance::CanonEqRewrittenOnly, 0),
    (Allowance::QuotationIndex, 7110),
    (Allowance::QuotationPropertyName, 4),
];

/// Allowance counts for every 25th case, the sample GC stress and ASan runs use.
pub const PINNED_SAMPLE: &[(Allowance, usize)] = &[
    (Allowance::Unsupported(Construct::Grapheme), 9),
    (Allowance::Unsupported(Construct::GraphemeBoundary), 28),
    (Allowance::Unsupported(Construct::CharacterName), 17),
    (Allowance::Unsupported(Construct::CanonEq), 51),
    (Allowance::UnsupportedViaString(Construct::Grapheme), 2),
    (
        Allowance::UnsupportedViaString(Construct::GraphemeBoundary),
        6,
    ),
    (Allowance::UnsupportedViaString(Construct::CharacterName), 0),
    (Allowance::UnsupportedViaString(Construct::CanonEq), 1),
    (Allowance::UnknownCharacterName, 1),
    (Allowance::UnknownCharacterNameLaterError, 1),
    (Allowance::CharacterNameRangeEnd, 0),
    (Allowance::CharacterNameRangeEndLaterError, 1),
    (Allowance::CanonEqRewrittenQuote, 6),
    (Allowance::CanonEqRewrittenOtherError, 0),
    (Allowance::CanonEqRewrittenLookBehind, 1),
    (Allowance::CanonEqRewrittenOnly, 0),
    (Allowance::QuotationIndex, 279),
    (Allowance::QuotationPropertyName, 1),
];

/// The sampling step GC stress and ASan runs use.
pub const SAMPLE_STEP: usize = 25;

const CANON_EQ: u32 = 0x80;
const COMPILE_UOE: &str = " !compile java.lang.UnsupportedOperationException: \"";
const COMPILE_PSE: &str = " !compile java.util.regex.PatternSyntaxException: \"";
const STRING_UOE: &str = " !string java.lang.UnsupportedOperationException: ";
const STRING_PSE: &str = " !string java.util.regex.PatternSyntaxException";
const UNKNOWN_NAME: &str = "Unknown character name [";

pub struct Case<'a> {
    flags: u32,
    /// The pattern as cases.tsv writes it, escapes included.
    pattern: &'a str,
}

impl<'a> Case<'a> {
    fn parse(line: &'a str) -> Self {
        let mut fields = line.split('\t');
        let flags = fields
            .next()
            .expect("case flags")
            .parse()
            .expect("numeric case flags");
        let pattern = fields.next().expect("case pattern");
        Case { flags, pattern }
    }

    fn canon_eq(&self) -> bool {
        self.flags & CANON_EQ != 0
    }
}

/// The construct a compile-time UnsupportedOperationException in `line` reports.
fn compile_uoe(line: &str) -> Option<Construct> {
    let message = &line[line.find(COMPILE_UOE)? + COMPILE_UOE.len()..];
    Construct::ALL
        .into_iter()
        .find(|c| message.starts_with(c.message()))
}

/// The first construct whose message key appears anywhere in `text`.
fn construct_mentioned(text: &str) -> Option<Construct> {
    let keys = [
        (Construct::Grapheme, "\\u005cX:"),
        (Construct::GraphemeBoundary, "\\u005cb{g}:"),
        (Construct::CharacterName, "\\u005cN{"),
        (Construct::CanonEq, "Pattern.CANON_EQ"),
    ];
    keys.into_iter()
        .find(|(_, key)| text.contains(key))
        .map(|(c, _)| c)
}

/// A compile error's exception class and description, without its index or quoted pattern.
fn compile_error(line: &str) -> Option<(&str, &str)> {
    let start = line.find(" !compile ")? + " !compile ".len();
    let rest = &line[start..];
    let colon = rest.find(": \"")?;
    let class = &rest[..colon];
    let message = &rest[colon + 3..];
    let end = [message.find("\\u000a"), message.find('"')]
        .into_iter()
        .flatten()
        .min()?;
    let mut description = &message[..end];
    if let Some(at) = description.rfind(" near index ") {
        let index = &description[at + " near index ".len()..];
        if !index.is_empty() && index.bytes().all(|b| b.is_ascii_digit()) {
            description = &description[..at];
        }
    }
    Some((class, description))
}

/// The pattern a PatternSyntaxException in the line's first section quotes.
fn quoted_pattern(line: &str) -> Option<&str> {
    let first = line.split(" | ").next()?;
    let message = &first[first.find(COMPILE_PSE)? + COMPILE_PSE.len()..];
    let quoted = &message[message.find("\\u000a")? + "\\u000a".len()..];
    let quoted = quoted.strip_suffix('"')?;
    if let Some(caret) = quoted.strip_suffix('^')
        && let Some(line_break) = caret.rfind("\\u000a")
        && caret[line_break + "\\u000a".len()..]
            .bytes()
            .all(|b| b == b' ')
    {
        return Some(&caret[..line_break]);
    }
    Some(quoted)
}

/// `line` without the index of any syntax error and without the caret line that marks it.
fn without_index(line: &str) -> String {
    const INDEX: &str = " near index ";
    let mut out = String::new();
    let mut rest = line;
    while let Some(at) = rest.find(INDEX) {
        out.push_str(&rest[..at]);
        rest = rest[at + INDEX.len()..].trim_start_matches(|c: char| c.is_ascii_digit());
    }
    out.push_str(rest);
    // The caret line ends a message: a line break, blanks or tabs, '^' and the closing quote.
    let mut pieces: Vec<&str> = out.split("^\"").collect();
    let last = pieces.pop().unwrap_or_default();
    let mut joined = String::new();
    for piece in pieces {
        let mut kept = piece.trim_end_matches(' ');
        while let Some(shorter) = kept.strip_suffix("\\u0009") {
            kept = shorter.trim_end_matches(' ');
        }
        match kept.strip_suffix("\\u000a") {
            Some(message) => joined.push_str(message),
            None => {
                joined.push_str(piece);
                joined.push('^');
            }
        }
        joined.push('"');
    }
    joined.push_str(last);
    joined
}

/// `line` without the name in any unknown-property description.
fn without_property_name(line: &str) -> String {
    line.split(" | ")
        .map(|section| {
            let unknown = [
                "Unknown character property name {",
                "Unknown Unicode property {",
            ]
            .iter()
            .find_map(|start| section.find(start).map(|at| at + start.len()));
            let Some(start) = unknown else {
                return section.to_owned();
            };
            let end = section[start..]
                .find("\\u000a")
                .map_or(section.len(), |at| start + at);
            format!("{}{}", &section[..start], &section[end..])
        })
        .collect::<Vec<_>>()
        .join(" | ")
}

/// Why `ours` may differ from `jvm` for `case`, or None for a real difference.
pub fn classify(case: &Case, jvm: &str, ours: &str) -> Option<Allowance> {
    let jvm_rejects = jvm.contains(" !compile ");
    let jvm_pse = jvm.contains(COMPILE_PSE);
    let ours_pse = ours.contains(COMPILE_PSE);
    let ours_uoe = compile_uoe(ours);
    if !jvm_rejects && let Some(construct) = ours_uoe {
        return Some(Allowance::Unsupported(construct));
    }
    if case.pattern.replace("\\\\", "\\").contains("\\Q") {
        let (j, o) = (without_index(jvm), without_index(ours));
        if j == o {
            return Some(Allowance::QuotationIndex);
        }
        if without_property_name(&j) == without_property_name(&o) {
            return Some(Allowance::QuotationPropertyName);
        }
    }
    if jvm.contains(UNKNOWN_NAME) && ours_uoe.is_some() {
        return Some(Allowance::UnknownCharacterName);
    }
    if jvm.contains(UNKNOWN_NAME) && ours_pse {
        return Some(Allowance::UnknownCharacterNameLaterError);
    }
    if jvm.contains("Illegal character range") && ours_uoe == Some(Construct::CharacterName) {
        return Some(Allowance::CharacterNameRangeEnd);
    }
    if jvm.contains("Illegal character range")
        && ours_pse
        && case.pattern.replace("\\\\", "\\").contains("\\N{")
    {
        return Some(Allowance::CharacterNameRangeEndLaterError);
    }
    if case.canon_eq() {
        if jvm_pse && compile_error(jvm) == compile_error(ours) {
            return Some(Allowance::CanonEqRewrittenQuote);
        }
        if let (Some(j), Some(o)) = (quoted_pattern(jvm), quoted_pattern(ours))
            && j != o
        {
            return Some(Allowance::CanonEqRewrittenOtherError);
        }
        if jvm.contains("Look-behind group does not have an obvious maximum length")
            && ours_uoe.is_some()
        {
            return Some(Allowance::CanonEqRewrittenLookBehind);
        }
        if jvm_pse && ours_uoe.is_some() {
            return Some(Allowance::CanonEqRewrittenOnly);
        }
    }
    let j: Vec<&str> = jvm.split(" | ").collect();
    let o: Vec<&str> = ours.split(" | ").collect();
    let only_string_differs = j.len() == o.len()
        && j.iter().zip(&o).all(|(x, y)| {
            x == y
                || x.starts_with("string:")
                    && (y.contains(STRING_UOE)
                        || x.contains(UNKNOWN_NAME) && y.contains(STRING_PSE))
        });
    if only_string_differs {
        return construct_mentioned(o[o.len() - 1]).map(Allowance::UnsupportedViaString);
    }
    None
}

pub struct Report {
    pub compared: usize,
    pub allowed: BTreeMap<Allowance, usize>,
    /// Indices of cases that differ outside the allowance.
    pub differing: Vec<usize>,
}

impl Report {
    /// Writes the counts as JSON for the status page: the battery's size, the cases compared,
    /// and the allowed differences per kind with the construct behind each.
    pub fn write_summary(&self, battery_cases: usize, sample_step: usize, path: &Path) {
        let allowed: Vec<serde_json::Value> = self
            .allowed
            .iter()
            .map(|(kind, cases)| {
                serde_json::json!({
                    "allowance": format!("{kind:?}"),
                    "construct": kind.construct().map_or("Index in a quotation".to_owned(), |c| format!("{c:?}")),
                    "cases": cases,
                })
            })
            .collect();
        let summary = serde_json::json!({
            "battery_cases": battery_cases,
            "sample_step": sample_step,
            "compared": self.compared,
            "allowed": allowed,
        });
        // Several test processes can run the battery at once, so the file appears whole.
        let staging = path.with_extension(format!("json.{}", std::process::id()));
        fs::write(&staging, format!("{summary:#}\n")).expect("failed to write battery summary");
        fs::rename(&staging, path).expect("failed to move battery summary into place");
    }
}

pub fn compare(cases: &[&str], jvm: &[&str], ours: &[&str]) -> Report {
    assert_eq!(jvm.len(), cases.len(), "the JVM printed one line per case");
    assert_eq!(
        ours.len(),
        cases.len(),
        "the native binary printed one line per case"
    );
    let mut allowed = BTreeMap::new();
    let mut differing = Vec::new();
    for (i, case) in cases.iter().enumerate() {
        if jvm[i] == ours[i] {
            continue;
        }
        match classify(&Case::parse(case), jvm[i], ours[i]) {
            Some(kind) => *allowed.entry(kind).or_insert(0) += 1,
            None => differing.push(i),
        }
    }
    Report {
        compared: cases.len(),
        allowed,
        differing,
    }
}

/// One case's differing sections, each cut to 600 chars.
pub fn describe(case: &str, jvm: &str, ours: &str) -> String {
    let mut out = format!("CASE {case}\n");
    let j: Vec<&str> = jvm.split(" | ").collect();
    let o: Vec<&str> = ours.split(" | ").collect();
    for (x, y) in j.iter().zip(&o) {
        if x != y {
            let cut = |s: &str| s.chars().take(600).collect::<String>();
            writeln!(out, "  JVM  {}\n  OURS {}", cut(x), cut(y)).expect("writing to a String");
        }
    }
    if j.len() != o.len() {
        writeln!(out, "  (section count {} vs {})", j.len(), o.len()).expect("writing to a String");
    }
    out
}

impl Report {
    /// Panics on any difference outside the allowance, after writing all of them to
    /// `diff_path`, and on any allowance count other than `pinned`.
    pub fn check(
        &self,
        cases: &[&str],
        jvm: &[&str],
        ours: &[&str],
        pinned: &[(Allowance, usize)],
        diff_path: &Path,
    ) {
        if !self.differing.is_empty() {
            let all: String = self
                .differing
                .iter()
                .map(|&i| describe(cases[i], jvm[i], ours[i]))
                .collect();
            fs::write(diff_path, &all).expect("failed to write regex battery differences");
            let first: String = self
                .differing
                .iter()
                .take(20)
                .map(|&i| describe(cases[i], jvm[i], ours[i]))
                .collect();
            panic!(
                "{} of {} regex battery cases differ from OpenJDK outside the allowance; all are in {}. First 20:\n{first}",
                self.differing.len(),
                self.compared,
                diff_path.display()
            );
        }
        let mismatched: Vec<String> = pinned
            .iter()
            .filter_map(|&(kind, expected)| {
                let actual = self.allowed.get(&kind).copied().unwrap_or(0);
                (actual != expected).then(|| format!("  {kind:?}: pinned {expected}, now {actual}"))
            })
            .collect();
        let unpinned: Vec<String> = self
            .allowed
            .iter()
            .filter(|(kind, _)| !pinned.iter().any(|(p, _)| p == *kind))
            .map(|(kind, n)| format!("  {kind:?}: not pinned, now {n}"))
            .collect();
        assert!(
            mismatched.is_empty() && unpinned.is_empty(),
            "regex battery allowance counts changed:\n{}",
            [mismatched, unpinned].concat().join("\n")
        );
    }
}
