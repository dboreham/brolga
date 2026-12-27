//! The command line grammar: the options brolgac accepts, the value each takes, and the reader
//! that turns an argument list into them.
//!
//! Every option that takes a value accepts `--name value` and `--name=value` through one code
//! path, [`ArgParser`]. An option gets both forms by declaring its [`ValueKind`]; no option
//! parses its own arguments. Single-dash options (`-o`, `-cp`) keep the separate form only.
//!
//! Arguments are OS strings. A value that names a file ([`ValueKind::Path`]) and an input accept
//! any bytes. Option names, fixed-set words and text values must be UTF-8, and any other bytes
//! there are an [`ArgError`].

use std::{
    ffi::{OsStr, OsString},
    fmt,
    os::unix::ffi::OsStrExt,
    path::PathBuf,
};

/// Every option brolgac accepts. Arguments are parsed through this enum and never matched as
/// strings, and the tests classify each variant with an exhaustive match, so a new option does
/// not compile under `cargo test` until it is classified as a project setting, a build
/// setting, a toolchain input or a mode (decision record 0017).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CliOption {
    Classpath,
    Jar,
    Main,
    Stdlib,
    Resources,
    Output,
    Runtime,
    Run,
    Check,
    Explain,
    AgentsGuide,
    Perf,
    CheckExceptions,
    Throws,
    ThrowsAll,
    Format,
    Why,
    SizeDrivers,
    EnableAssertions,
    MaxHeap,
    StackSize,
    OptJava,
    Target,
    TargetCpu,
    TrapProofs,
    NoStrip,
    OptStats,
    DumpIr,
    Timings,
    VerifyEachPass,
    VerifyCodegen,
    Jobs,
    Project,
    NoProject,
    Help,
    Version,
    Notices,
    Settings,
    BuildStdlib,
    BuiltinClasses,
    BuiltinCalls,
}

/// A value from the fixed set an option accepts.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Choice {
    ResourcesReferenced,
    ResourcesAll,
    FormatText,
    FormatJson,
    OptJavaOn,
    OptJavaOff,
    TargetCpuBaseline,
    TargetCpuNative,
    CheckExceptionsImmediate,
    CheckExceptionsTransitive,
}

/// What follows an option's name.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ValueKind {
    /// Nothing; the option is a flag.
    None,
    /// Any non-empty UTF-8 text.
    Free,
    /// Any non-empty path, in any bytes.
    Path,
    /// One of these words.
    OneOf(&'static [(&'static str, Choice)]),
    /// Nothing, or a count above 0 after `=`. A separate argument is never its value.
    InlineCount,
}

impl ValueKind {
    /// The words a [`ValueKind::OneOf`] accepts, as `a or b`.
    fn expected(self) -> Option<String> {
        if self == ValueKind::InlineCount {
            return Some("a number above 0".to_owned());
        }
        let ValueKind::OneOf(choices) = self else {
            return None;
        };
        let words: Vec<&str> = choices.iter().map(|(word, _)| *word).collect();
        Some(match words.split_last() {
            Some((last, [])) => (*last).to_owned(),
            Some((last, init)) => format!("{} or {last}", init.join(", ")),
            None => unreachable!("a fixed set has at least one word"),
        })
    }
}

impl CliOption {
    pub const ALL: [CliOption; 41] = [
        CliOption::Classpath,
        CliOption::Jar,
        CliOption::Main,
        CliOption::Stdlib,
        CliOption::Resources,
        CliOption::Output,
        CliOption::Runtime,
        CliOption::Run,
        CliOption::Check,
        CliOption::Explain,
        CliOption::AgentsGuide,
        CliOption::Perf,
        CliOption::CheckExceptions,
        CliOption::Throws,
        CliOption::ThrowsAll,
        CliOption::Format,
        CliOption::Why,
        CliOption::SizeDrivers,
        CliOption::EnableAssertions,
        CliOption::MaxHeap,
        CliOption::StackSize,
        CliOption::OptJava,
        CliOption::Target,
        CliOption::TargetCpu,
        CliOption::TrapProofs,
        CliOption::NoStrip,
        CliOption::OptStats,
        CliOption::DumpIr,
        CliOption::Timings,
        CliOption::VerifyEachPass,
        CliOption::VerifyCodegen,
        CliOption::Jobs,
        CliOption::Project,
        CliOption::NoProject,
        CliOption::Help,
        CliOption::Version,
        CliOption::Notices,
        CliOption::Settings,
        CliOption::BuildStdlib,
        CliOption::BuiltinClasses,
        CliOption::BuiltinCalls,
    ];

    /// The names of the option, without a value.
    pub fn spellings(self) -> &'static [&'static str] {
        match self {
            CliOption::Classpath => &["-cp", "--classpath", "--class-path"],
            CliOption::Jar => &["-jar"],
            CliOption::Main => &["--main"],
            CliOption::Stdlib => &["--stdlib"],
            CliOption::Resources => &["--resources"],
            CliOption::Output => &["-o"],
            CliOption::Runtime => &["--runtime"],
            CliOption::Run => &["--run"],
            CliOption::Check => &["--check"],
            CliOption::Explain => &["--explain"],
            CliOption::AgentsGuide => &["--agents.md"],
            CliOption::Perf => &["--perf"],
            CliOption::CheckExceptions => &["--check-exceptions"],
            CliOption::Throws => &["--throws"],
            CliOption::ThrowsAll => &["--throws-all"],
            CliOption::Format => &["--format"],
            CliOption::Why => &[brolgac::why::WHY_OPTION],
            CliOption::SizeDrivers => &[brolgac::why::SIZE_DRIVERS_OPTION],
            CliOption::EnableAssertions => &["-ea", "--enable-assertions"],
            CliOption::MaxHeap => &["--max-heap"],
            CliOption::StackSize => &["--stack-size"],
            CliOption::OptJava => &["--opt-java"],
            CliOption::Target => &["--target"],
            CliOption::TargetCpu => &["--target-cpu"],
            CliOption::TrapProofs => &["--trap-proofs"],
            CliOption::NoStrip => &["--no-strip"],
            CliOption::OptStats => &["--opt-stats"],
            CliOption::DumpIr => &["--dump-ir"],
            CliOption::Timings => &["--timings"],
            CliOption::VerifyEachPass => &["--verify-each-pass"],
            CliOption::VerifyCodegen => &["--verify-codegen"],
            CliOption::Jobs => &["-j", "--jobs"],
            CliOption::Project => &["--project"],
            CliOption::NoProject => &["--no-project"],
            CliOption::Help => &["-h", "--help"],
            CliOption::Version => &["--version"],
            CliOption::Notices => &["--notices"],
            CliOption::Settings => &["--settings"],
            CliOption::BuildStdlib => &["--build-stdlib"],
            CliOption::BuiltinClasses => &["--builtin-classes"],
            CliOption::BuiltinCalls => &["--builtin-calls"],
        }
    }

    /// What follows the option's name.
    pub fn value_kind(self) -> ValueKind {
        match self {
            CliOption::Main
            | CliOption::MaxHeap
            | CliOption::StackSize
            | CliOption::Throws
            | CliOption::Why
            | CliOption::Target
            | CliOption::Jobs => ValueKind::Free,
            CliOption::SizeDrivers => ValueKind::InlineCount,
            CliOption::Classpath
            | CliOption::Jar
            | CliOption::Stdlib
            | CliOption::Output
            | CliOption::Runtime
            | CliOption::Project
            | CliOption::Settings
            | CliOption::BuildStdlib => ValueKind::Path,
            CliOption::Resources => ValueKind::OneOf(&[
                ("referenced", Choice::ResourcesReferenced),
                ("all", Choice::ResourcesAll),
            ]),
            CliOption::Format => {
                ValueKind::OneOf(&[("text", Choice::FormatText), ("json", Choice::FormatJson)])
            }
            CliOption::OptJava => {
                ValueKind::OneOf(&[("on", Choice::OptJavaOn), ("off", Choice::OptJavaOff)])
            }
            CliOption::TargetCpu => ValueKind::OneOf(&[
                ("baseline", Choice::TargetCpuBaseline),
                ("native", Choice::TargetCpuNative),
            ]),
            CliOption::CheckExceptions => ValueKind::OneOf(&[
                ("immediate", Choice::CheckExceptionsImmediate),
                ("transitive", Choice::CheckExceptionsTransitive),
            ]),
            CliOption::Run
            | CliOption::Check
            | CliOption::Explain
            | CliOption::AgentsGuide
            | CliOption::Perf
            | CliOption::ThrowsAll
            | CliOption::EnableAssertions
            | CliOption::TrapProofs
            | CliOption::NoStrip
            | CliOption::OptStats
            | CliOption::DumpIr
            | CliOption::Timings
            | CliOption::VerifyEachPass
            | CliOption::VerifyCodegen
            | CliOption::NoProject
            | CliOption::Help
            | CliOption::Version
            | CliOption::Notices
            | CliOption::BuiltinClasses
            | CliOption::BuiltinCalls => ValueKind::None,
        }
    }

    /// Whether the option may appear more than once. Each other option that takes a value is an
    /// error the second time, since the second value would silently replace the first.
    pub fn repeatable(self) -> bool {
        matches!(self, CliOption::Classpath | CliOption::Stdlib)
    }

    /// The option whose name is exactly `name`.
    pub fn lookup(name: &str) -> Option<CliOption> {
        CliOption::ALL
            .into_iter()
            .find(|option| option.spellings().contains(&name))
    }
}

/// What an option was given.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Value {
    None,
    Text(String),
    Path(PathBuf),
    Choice(Choice),
    Count(usize),
}

/// An option as written, with its value.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Parsed {
    pub option: CliOption,
    /// The name as written, for messages.
    pub spelling: String,
    pub value: Value,
}

impl Parsed {
    /// The text of an option whose [`ValueKind`] is [`ValueKind::Free`].
    pub fn text(self) -> String {
        match self.value {
            Value::Text(text) => text,
            other => unreachable!("{:?} holds {other:?}, not text", self.option),
        }
    }

    /// The path of an option whose [`ValueKind`] is [`ValueKind::Path`].
    pub fn path(self) -> PathBuf {
        match self.value {
            Value::Path(path) => path,
            other => unreachable!("{:?} holds {other:?}, not a path", self.option),
        }
    }

    /// The count of an option whose [`ValueKind`] is [`ValueKind::InlineCount`], if given.
    pub fn count(&self) -> Option<usize> {
        match self.value {
            Value::Count(count) => Some(count),
            Value::None => None,
            ref other => unreachable!("{:?} holds {other:?}, not a count", self.option),
        }
    }

    /// The word of an option whose [`ValueKind`] is [`ValueKind::OneOf`].
    pub fn choice(&self) -> Choice {
        match self.value {
            Value::Choice(choice) => choice,
            ref other => unreachable!("{:?} holds {other:?}, not a choice", self.option),
        }
    }
}

/// One argument of the command line.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Arg {
    /// A class file or folder.
    Input(PathBuf),
    Option(Parsed),
    /// Everything after the first `--`, which belongs to the program and is never read as an
    /// option. It is the last argument the parser yields.
    ProgramArgs(Vec<OsString>),
}

/// Why an argument cannot be read.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ArgError {
    UnknownOption(String),
    TakesNoValue {
        spelling: String,
    },
    MissingValue {
        spelling: String,
        kind: ValueKind,
    },
    EmptyValue {
        spelling: String,
    },
    /// The next argument starts with `-`, so it is taken for an option, not a value.
    ValueLooksLikeOption {
        spelling: String,
        found: String,
        kind: ValueKind,
    },
    UnsupportedValue {
        spelling: String,
        found: String,
        kind: ValueKind,
    },
    /// A text value that is not valid UTF-8; `found` shows it with the bad bytes replaced.
    NotUtf8 {
        spelling: String,
        found: String,
    },
    Repeated {
        spelling: String,
    },
}

impl fmt::Display for ArgError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let expected = |kind: &ValueKind| {
            kind.expected()
                .map(|words| format!(" (expected {words})"))
                .unwrap_or_default()
        };
        match self {
            ArgError::UnknownOption(arg) => write!(f, "unknown option `{arg}`"),
            ArgError::TakesNoValue { spelling } => write!(f, "`{spelling}` takes no value"),
            ArgError::MissingValue { spelling, kind } => {
                write!(f, "`{spelling}` needs a value{}", expected(kind))
            }
            ArgError::EmptyValue { spelling } => {
                write!(f, "`{spelling}` needs a value that is not empty")
            }
            ArgError::ValueLooksLikeOption {
                spelling,
                found,
                kind,
            } => {
                write!(
                    f,
                    "`{spelling}` needs a value{}, but the next argument `{found}` starts with `-`",
                    expected(kind)
                )?;
                if spelling.starts_with("--") {
                    write!(f, "; to pass it as the value, write `{spelling}={found}`")?;
                }
                Ok(())
            }
            ArgError::UnsupportedValue {
                spelling,
                found,
                kind,
            } => write!(
                f,
                "unsupported value `{found}` for `{spelling}`{}",
                expected(kind)
            ),
            ArgError::NotUtf8 { spelling, found } => {
                write!(f, "`{spelling}` needs a UTF-8 value, not `{found}`")
            }
            ArgError::Repeated { spelling } => {
                write!(f, "`{spelling}` is given more than once")
            }
        }
    }
}

/// Reads an argument list one argument at a time. Stops being useful after its first error.
pub struct ArgParser<'a> {
    /// The arguments before the first `--`.
    args: &'a [OsString],
    /// The arguments after the first `--`, when there is one.
    program_args: Option<&'a [OsString]>,
    next: usize,
    seen: Vec<CliOption>,
}

impl<'a> ArgParser<'a> {
    pub fn new(args: &'a [OsString]) -> ArgParser<'a> {
        let (args, program_args) = match args.iter().position(|arg| arg == "--") {
            Some(at) => (&args[..at], Some(&args[at + 1..])),
            None => (args, None),
        };
        ArgParser {
            args,
            program_args,
            next: 0,
            seen: Vec::new(),
        }
    }

    fn read(&mut self, arg: &'a OsStr) -> Result<Arg, ArgError> {
        let bytes = arg.as_bytes();
        // Only `--name=value` and `-j<number>`, as `make` takes it, have an inline value; `=` in
        // another single-dash option or an input belongs to the text.
        let split = bytes
            .starts_with(b"--")
            .then(|| bytes.iter().position(|b| *b == b'='))
            .flatten();
        let (name, inline) = match split {
            Some(at) => (&bytes[..at], Some(&bytes[at + 1..])),
            // A sign is let through so that the count's own message refuses it.
            None if bytes.starts_with(b"-j")
                && bytes
                    .get(2)
                    .is_some_and(|b| b.is_ascii_digit() || matches!(b, b'-' | b'+')) =>
            {
                (&bytes[..2], Some(&bytes[2..]))
            }
            None => (bytes, None),
        };
        let (name, inline) = (OsStr::from_bytes(name), inline.map(OsStr::from_bytes));
        let Some(option) = name.to_str().and_then(CliOption::lookup) else {
            if bytes.starts_with(b"-") {
                return Err(ArgError::UnknownOption(arg.to_string_lossy().into_owned()));
            }
            return Ok(Arg::Input(PathBuf::from(arg)));
        };
        let spelling = name.to_string_lossy().into_owned();
        let kind = option.value_kind();
        if kind == ValueKind::None {
            if inline.is_some() {
                return Err(ArgError::TakesNoValue { spelling });
            }
            return Ok(Arg::Option(Parsed {
                option,
                spelling,
                value: Value::None,
            }));
        }
        if !option.repeatable() && self.seen.contains(&option) {
            return Err(ArgError::Repeated { spelling });
        }
        self.seen.push(option);
        if kind == ValueKind::InlineCount && inline.is_none() {
            return Ok(Arg::Option(Parsed {
                option,
                spelling,
                value: Value::None,
            }));
        }
        let raw = match inline {
            Some(value) => value,
            None => {
                let Some(found) = self.args.get(self.next) else {
                    return Err(ArgError::MissingValue { spelling, kind });
                };
                if found.as_bytes().starts_with(b"-") {
                    return Err(ArgError::ValueLooksLikeOption {
                        spelling,
                        found: found.to_string_lossy().into_owned(),
                        kind,
                    });
                }
                self.next += 1;
                found.as_os_str()
            }
        };
        if raw.is_empty() {
            return Err(ArgError::EmptyValue { spelling });
        }
        let value = match kind {
            ValueKind::Path => Value::Path(PathBuf::from(raw)),
            ValueKind::Free => match raw.to_str() {
                Some(text) => Value::Text(text.to_owned()),
                None => {
                    return Err(ArgError::NotUtf8 {
                        spelling,
                        found: raw.to_string_lossy().into_owned(),
                    });
                }
            },
            ValueKind::OneOf(choices) => {
                let choice = raw
                    .to_str()
                    .and_then(|raw| choices.iter().find(|(word, _)| *word == raw));
                match choice {
                    Some((_, choice)) => Value::Choice(*choice),
                    None => {
                        return Err(ArgError::UnsupportedValue {
                            spelling,
                            found: raw.to_string_lossy().into_owned(),
                            kind,
                        });
                    }
                }
            }
            ValueKind::InlineCount => {
                match raw.to_str().and_then(|raw| raw.parse::<usize>().ok()) {
                    Some(count) if count > 0 => Value::Count(count),
                    _ => {
                        return Err(ArgError::UnsupportedValue {
                            spelling,
                            found: raw.to_string_lossy().into_owned(),
                            kind,
                        });
                    }
                }
            }
            ValueKind::None => unreachable!("flags returned above"),
        };
        Ok(Arg::Option(Parsed {
            option,
            spelling,
            value,
        }))
    }
}

impl Iterator for ArgParser<'_> {
    type Item = Result<Arg, ArgError>;

    fn next(&mut self) -> Option<Self::Item> {
        let Some(arg) = self.args.get(self.next) else {
            return self
                .program_args
                .take()
                .map(|rest| Ok(Arg::ProgramArgs(rest.to_vec())));
        };
        self.next += 1;
        Some(self.read(arg))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::ffi::OsStringExt;

    fn read(args: &[&str]) -> Result<Vec<Arg>, ArgError> {
        let args: Vec<OsString> = args.iter().map(OsString::from).collect();
        ArgParser::new(&args).collect()
    }

    /// Reads one argument built from raw bytes.
    fn read_bytes(bytes: &[u8]) -> Result<Vec<Arg>, ArgError> {
        ArgParser::new(&[OsString::from_vec(bytes.to_vec())]).collect()
    }

    /// Reads `option` followed by a separate value built from raw bytes.
    fn read_option_bytes(option: &str, bytes: &[u8]) -> Result<Vec<Arg>, ArgError> {
        ArgParser::new(&[OsString::from(option), OsString::from_vec(bytes.to_vec())]).collect()
    }

    /// Not valid UTF-8: a lone continuation byte after ASCII.
    const BAD: &[u8] = b"a\xFFb";

    #[test]
    fn jobs_takes_its_value_attached_separate_or_after_an_equals_sign() {
        let jobs = |spelling| arg(CliOption::Jobs, spelling, Value::Text("4".to_owned()));
        assert_eq!(read(&["-j4"]).unwrap(), [jobs("-j")]);
        assert_eq!(read(&["-j", "4"]).unwrap(), [jobs("-j")]);
        assert_eq!(read(&["--jobs=4"]).unwrap(), [jobs("--jobs")]);
        assert_eq!(read(&["--jobs", "4"]).unwrap(), [jobs("--jobs")]);
        assert!(read(&["-j4", "--jobs=2"]).is_err(), "given twice");
        assert!(read(&["-j"]).is_err(), "no value");
        for other in ["-jobs", "-jarapp.jar"] {
            assert_eq!(
                read(&[other]),
                Err(ArgError::UnknownOption(other.to_owned()))
            );
        }
    }

    fn arg(option: CliOption, spelling: &str, value: Value) -> Arg {
        Arg::Option(Parsed {
            option,
            spelling: spelling.to_owned(),
            value,
        })
    }

    fn text(option: CliOption, spelling: &str, text: &str) -> Arg {
        arg(option, spelling, Value::Text(text.to_owned()))
    }

    fn path(option: CliOption, spelling: &str, path: &str) -> Arg {
        arg(option, spelling, Value::Path(PathBuf::from(path)))
    }

    /// A value to give each free-text option; it holds both `=` and `.` to prove neither splits it.
    const SAMPLE_TEXT: &str = "a=b.c/d:e.jar";

    /// An option whose value is an inline count reads a bare spelling as no count, takes a count
    /// above 0 only after `=`, and leaves the next argument alone.
    #[test]
    fn an_inline_count_is_read_only_after_equals() {
        let options: Vec<CliOption> = CliOption::ALL
            .into_iter()
            .filter(|option| option.value_kind() == ValueKind::InlineCount)
            .collect();
        assert!(!options.is_empty());
        for option in options {
            for spelling in option.spellings() {
                assert_eq!(
                    read(&[spelling, "5"]),
                    Ok(vec![
                        arg(option, spelling, Value::None),
                        Arg::Input(PathBuf::from("5"))
                    ])
                );
                assert_eq!(
                    read(&[&format!("{spelling}=5")]),
                    Ok(vec![arg(option, spelling, Value::Count(5))])
                );
                for bad in ["0", "-1", "ten"] {
                    assert!(
                        matches!(
                            read(&[&format!("{spelling}={bad}")]),
                            Err(ArgError::UnsupportedValue { .. })
                        ),
                        "`{spelling}={bad}`"
                    );
                }
            }
        }
    }

    /// Every option that takes a value, in every spelling and with every value it accepts, reads
    /// the same in both forms. A new option is covered by declaring its `ValueKind`.
    #[test]
    fn every_value_option_accepts_both_forms() {
        let mut checked = 0;
        for option in CliOption::ALL {
            let values: Vec<(String, Value)> = match option.value_kind() {
                // `an_inline_count_is_read_only_after_equals` covers these.
                ValueKind::None | ValueKind::InlineCount => continue,
                ValueKind::Free => {
                    vec![(SAMPLE_TEXT.to_owned(), Value::Text(SAMPLE_TEXT.to_owned()))]
                }
                ValueKind::Path => {
                    vec![(
                        SAMPLE_TEXT.to_owned(),
                        Value::Path(PathBuf::from(SAMPLE_TEXT)),
                    )]
                }
                ValueKind::OneOf(choices) => choices
                    .iter()
                    .map(|(word, choice)| ((*word).to_owned(), Value::Choice(*choice)))
                    .collect(),
            };
            for spelling in option.spellings() {
                for (raw, value) in &values {
                    let expected = vec![arg(option, spelling, value.clone())];
                    let separate = read(&[spelling, raw]);
                    assert_eq!(separate, Ok(expected.clone()), "`{spelling} {raw}`");
                    let joined = format!("{spelling}={raw}");
                    if spelling.starts_with("--") {
                        assert_eq!(read(&[&joined]), Ok(expected), "`{joined}`");
                    } else {
                        assert_eq!(
                            read(&[&joined]),
                            Err(ArgError::UnknownOption(joined.clone())),
                            "`{joined}`"
                        );
                    }
                    checked += 1;
                }
            }
        }
        assert!(checked > 0, "no value option was checked");
    }

    #[test]
    fn a_flag_takes_no_value() {
        assert_eq!(
            read(&["--run=yes"]),
            Err(ArgError::TakesNoValue {
                spelling: "--run".to_owned()
            })
        );
        assert_eq!(
            read(&["--run"]),
            Ok(vec![arg(CliOption::Run, "--run", Value::None)])
        );
    }

    #[test]
    fn a_value_may_contain_equals_signs_and_start_with_anything_but_a_dash() {
        assert_eq!(
            read(&["--main=a=b=c"]),
            Ok(vec![text(CliOption::Main, "--main", "a=b=c")])
        );
        assert_eq!(
            read(&["-cp", "dir=x:y.jar"]),
            Ok(vec![path(CliOption::Classpath, "-cp", "dir=x:y.jar")])
        );
        assert_eq!(
            read(&["--classpath=-odd/dir"]),
            Ok(vec![path(CliOption::Classpath, "--classpath", "-odd/dir")])
        );
    }

    #[test]
    fn a_separate_value_that_starts_with_a_dash_is_an_error_naming_the_option() {
        let error = read(&["--main", "--check"]).unwrap_err();
        assert_eq!(
            error,
            ArgError::ValueLooksLikeOption {
                spelling: "--main".to_owned(),
                found: "--check".to_owned(),
                kind: ValueKind::Free,
            }
        );
        let message = error.to_string();
        assert!(
            message.contains("`--main`") && message.contains("--main=--check"),
            "{message}"
        );
        // A single-dash option has no `=` form to suggest.
        let error = read(&["-o", "-x"]).unwrap_err().to_string();
        assert!(
            error.contains("`-o`") && !error.contains("-o=-x"),
            "{error}"
        );
    }

    #[test]
    fn a_missing_value_is_an_error_naming_the_option() {
        for args in [&["--main"][..], &["-o"], &["a.class", "--stdlib"]] {
            let error = read(args).unwrap_err();
            assert!(
                matches!(error, ArgError::MissingValue { .. }),
                "{args:?}: {error:?}"
            );
            assert!(error.to_string().contains(args[args.len() - 1]), "{error}");
        }
    }

    #[test]
    fn a_bare_fixed_set_option_names_its_values() {
        let message = read(&["--check-exceptions"]).unwrap_err().to_string();
        assert!(message.contains("immediate or transitive"), "{message}");
        let message = read(&["--check-exceptions", "--main"])
            .unwrap_err()
            .to_string();
        assert!(message.contains("immediate or transitive"), "{message}");
    }

    #[test]
    fn an_empty_value_is_an_error_naming_the_option() {
        for args in [
            &["--main="][..],
            &["--main", ""],
            &["--format="],
            &["-o", ""],
        ] {
            let error = read(args).unwrap_err();
            assert!(
                matches!(error, ArgError::EmptyValue { .. }),
                "{args:?}: {error:?}"
            );
        }
        assert_eq!(
            read(&["--main="]).unwrap_err().to_string(),
            "`--main` needs a value that is not empty"
        );
    }

    #[test]
    fn a_value_outside_a_fixed_set_names_the_option_and_the_values() {
        let message = read(&["--check-exceptions=local"]).unwrap_err().to_string();
        assert_eq!(
            message,
            "unsupported value `local` for `--check-exceptions` (expected immediate or transitive)"
        );
        assert!(read(&["--format", "xml"]).is_err());
    }

    #[test]
    fn an_option_given_twice_is_an_error_unless_it_is_repeatable() {
        for args in [
            &["--main=A", "--main", "B"][..],
            &["-o", "a", "-o", "b"],
            &["--format=json", "--format=text"],
            &["--opt-java=on", "--opt-java=on"],
            &["--max-heap", "1m", "--max-heap=2m"],
        ] {
            let error = read(args).unwrap_err();
            assert!(
                matches!(error, ArgError::Repeated { .. }),
                "{args:?}: {error:?}"
            );
        }
        // Another spelling of the same option counts as a repeat.
        assert!(matches!(
            read(&["--classpath=a", "-cp", "b"]).map(|a| a.len()),
            Ok(2)
        ));
        assert!(matches!(
            read(&["--runtime=a", "--runtime", "b"]),
            Err(ArgError::Repeated { .. })
        ));
        assert_eq!(
            read(&["-cp", "a", "--classpath=b", "--stdlib=x", "--stdlib", "y"])
                .map(|args| args.len()),
            Ok(4)
        );
        // Flags may repeat.
        assert!(read(&["--check", "--check"]).is_ok());
    }

    #[test]
    fn the_old_exceptions_spellings_are_unknown_options() {
        for arg in [
            "--exceptions",
            "--exceptions=local",
            "--exceptions=whole-program",
        ] {
            assert_eq!(read(&[arg]), Err(ArgError::UnknownOption(arg.to_owned())));
        }
    }

    #[test]
    fn inputs_pass_through_with_any_equals_sign() {
        assert_eq!(
            read(&["dir/a=b.class"]),
            Ok(vec![Arg::Input(PathBuf::from("dir/a=b.class"))])
        );
        assert_eq!(
            read(&["--bogus=1"]),
            Err(ArgError::UnknownOption("--bogus=1".to_owned()))
        );
    }

    #[test]
    fn everything_after_the_first_separator_is_the_programs() {
        let program = |args: &[&str]| Arg::ProgramArgs(args.iter().map(OsString::from).collect());
        assert_eq!(
            read(&["a.class", "--run", "--", "--run", "--bogus", "--", "x"]),
            Ok(vec![
                Arg::Input(PathBuf::from("a.class")),
                arg(CliOption::Run, "--run", Value::None),
                program(&["--run", "--bogus", "--", "x"]),
            ])
        );
        assert_eq!(read(&["--"]), Ok(vec![program(&[])]));
    }

    #[test]
    fn a_separator_is_not_the_value_of_the_option_before_it() {
        let error = read(&["--main", "--", "x"]).unwrap_err();
        assert!(matches!(error, ArgError::MissingValue { .. }), "{error:?}");
    }

    #[test]
    fn spellings_are_unique_names() {
        let mut seen = std::collections::HashSet::new();
        for option in CliOption::ALL {
            for spelling in option.spellings() {
                assert!(!spelling.contains('='), "`{spelling}` holds a value");
                assert!(seen.insert(*spelling), "`{spelling}` names two options");
            }
        }
    }

    #[test]
    fn a_fixed_set_has_unique_words() {
        for option in CliOption::ALL {
            if let ValueKind::OneOf(choices) = option.value_kind() {
                let mut seen = std::collections::HashSet::new();
                for (word, _) in choices {
                    assert!(seen.insert(*word), "{option:?}: `{word}` is listed twice");
                }
            }
        }
    }

    #[test]
    fn a_path_value_and_an_input_accept_any_bytes() {
        let bad = PathBuf::from(OsString::from_vec(BAD.to_vec()));
        assert_eq!(
            read_option_bytes("-o", BAD),
            Ok(vec![arg(CliOption::Output, "-o", Value::Path(bad.clone()))])
        );
        let mut joined = b"--classpath=".to_vec();
        joined.extend_from_slice(BAD);
        assert_eq!(
            read_bytes(&joined),
            Ok(vec![arg(
                CliOption::Classpath,
                "--classpath",
                Value::Path(bad.clone())
            )])
        );
        assert_eq!(read_bytes(BAD), Ok(vec![Arg::Input(bad)]));
    }

    #[test]
    fn a_text_value_that_is_not_utf8_is_an_error_naming_the_option() {
        let shown = "a\u{FFFD}b".to_owned();
        let expected = ArgError::NotUtf8 {
            spelling: "--main".to_owned(),
            found: shown.clone(),
        };
        assert_eq!(read_option_bytes("--main", BAD), Err(expected.clone()));
        let mut joined = b"--main=".to_vec();
        joined.extend_from_slice(BAD);
        assert_eq!(read_bytes(&joined), Err(expected));
        assert_eq!(
            read_option_bytes("--max-heap", BAD)
                .unwrap_err()
                .to_string(),
            format!("`--max-heap` needs a UTF-8 value, not `{shown}`")
        );
        assert!(matches!(
            read_option_bytes("--throws", BAD),
            Err(ArgError::NotUtf8 { .. })
        ));
    }

    #[test]
    fn a_fixed_set_word_that_is_not_utf8_is_an_unsupported_value() {
        let error = read_option_bytes("--format", BAD).unwrap_err();
        assert!(
            matches!(&error, ArgError::UnsupportedValue { found, .. } if found == "a\u{FFFD}b"),
            "{error:?}"
        );
    }

    #[test]
    fn an_option_name_that_is_not_utf8_is_unknown() {
        let mut dashed = b"--".to_vec();
        dashed.extend_from_slice(BAD);
        assert_eq!(
            read_bytes(&dashed),
            Err(ArgError::UnknownOption("--a\u{FFFD}b".to_owned()))
        );
        dashed.extend_from_slice(b"=1");
        assert!(matches!(
            read_bytes(&dashed),
            Err(ArgError::UnknownOption(_))
        ));
    }

    #[test]
    fn a_separate_value_that_is_not_utf8_and_starts_with_a_dash_names_the_option() {
        let mut found = b"-".to_vec();
        found.extend_from_slice(BAD);
        let error = read_option_bytes("--main", &found).unwrap_err();
        assert!(
            matches!(&error, ArgError::ValueLooksLikeOption { found, .. } if found == "-a\u{FFFD}b"),
            "{error:?}"
        );
    }
}
