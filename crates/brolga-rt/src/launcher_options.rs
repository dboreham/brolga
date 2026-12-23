//! `JAVA_TOOL_OPTIONS`, read when the program starts as the JVM reads it.
//!
//! The variable holds options separated by white space, with `'` and `"` quoting a stretch of
//! text. `-Dname=value` sets a system property. `-Xmx` and `-XX:MaxHeapSize=` set the heap
//! limit, and `-Xss` and `-XX:ThreadStackSize=` the stack size.
//!
//! Any other option ends the program before `main`, with the JVM's message for that form of
//! option, because this runtime cannot tell a JVM flag it lacks from a typo. One more line names
//! `-XX:+IgnoreUnrecognizedVMOptions`. With that flag anywhere in the variable (the last
//! `+` or `-` setting counts, as on the JVM) every such option is skipped, with one line on
//! stderr for each. An option that would set a heap limit in a spelling this runtime cannot
//! honour is refused whatever the flag says, because skipping it would remove a limit.
//!
//! The JVM's `Picked up` line goes to stderr first.
//!
//! A process that runs with elevated privileges (set-user-ID, set-group-ID or file
//! capabilities) ignores the variable, so it cannot be used to change what such a program does.
//! See [`crate::privilege`].

#[cfg(unix)]
use std::os::unix::ffi::OsStrExt;
use std::{io::Write, sync::OnceLock};

#[cfg(windows)]
use crate::platform::OsStrExt;

use crate::{limits, privilege};

pub const VARIABLE: &str = "JAVA_TOOL_OPTIONS";

/// Properties the JVM defines for itself and keeps whatever `-D` says. The list is what
/// OpenJDK 25.0.5.1 keeps, found by setting each property it defines on the command line.
const FIXED_PROPERTIES: &[&str] = &[
    "java.class.path",
    "java.class.version",
    "java.runtime.name",
    "java.runtime.version",
    "java.specification.name",
    "java.specification.vendor",
    "java.specification.version",
    "java.vendor",
    "java.vendor.url",
    "java.vendor.url.bug",
    "java.version",
    "java.version.date",
    "java.vm.compressedOopsMode",
    "java.vm.info",
    "java.vm.name",
    "java.vm.specification.name",
    "java.vm.specification.vendor",
    "java.vm.specification.version",
    "java.vm.vendor",
    "java.vm.version",
    "jdk.debug",
    "native.encoding",
    "sun.boot.library.path",
    "sun.java.command",
    "sun.java.launcher",
    "sun.jnu.encoding",
    "sun.management.compiler",
];

/// Flags that set the heap limit from the machine's memory. The JVM honours them, and a program
/// that ignored them would run without a limit.
const LIMITING_FLAGS: &[&[u8]] = &[
    b"-XX:MaxRAM",
    b"-XX:MinRAMPercentage",
    b"-XX:MinRAMFraction",
];

/// The flag that makes the JVM, and this runtime, skip the options they do not recognize.
const IGNORE_FLAG: &[u8] = b"IgnoreUnrecognizedVMOptions";

/// The line printed after the JVM's message for an option that the flag would skip.
pub const IGNORE_HINT: &str = "brolgac: add -XX:+IgnoreUnrecognizedVMOptions to JAVA_TOOL_OPTIONS \
                               to start anyway, skipping the options this runtime does not handle";

/// What the variable asks for.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct Options {
    /// `-D` options as (name, value), in order, without the fixed properties.
    pub properties: Vec<(Vec<u8>, Vec<u8>)>,
    pub max_heap: Option<usize>,
    pub stack_size: Option<usize>,
    /// The options skipped because `-XX:+IgnoreUnrecognizedVMOptions` is set, in order.
    pub skipped: Vec<Vec<u8>>,
}

impl Options {
    /// The value the last `-D` option gave `name`, if any did.
    pub fn property(&self, name: &[u8]) -> Option<&[u8]> {
        self.properties
            .iter()
            .rev()
            .find(|(key, _)| key == name)
            .map(|(_, value)| value.as_slice())
    }
}

/// Why the variable cannot be used. The JVM refuses to start for each of these.
#[derive(Debug, PartialEq, Eq)]
pub enum OptionsError {
    UnmatchedQuote,
    /// An option the runtime does not handle, other than a `-XX:` one. The flag skips it.
    UnrecognizedOption(Vec<u8>),
    /// A `-XX:` option the runtime does not handle, as the name and value after the sign. The
    /// flag skips it.
    UnrecognizedVmOption(Vec<u8>),
    /// A heap limit in a spelling the JVM does not accept, which the flag does not skip.
    UnrecognizedLimit(Vec<u8>),
    InvalidMaxHeap(Vec<u8>),
    InvalidStackSize(Vec<u8>),
    /// A `-XX:` option with no value, or a value that is no number.
    ImproperOption(Vec<u8>),
    /// A `-XX:` flag named with neither `+` nor `-`.
    MissingSetting(Vec<u8>),
    /// An option that limits the heap, which this runtime cannot apply.
    UnsupportedLimit(Vec<u8>),
}

impl OptionsError {
    /// Whether `-XX:+IgnoreUnrecognizedVMOptions` would let the program start.
    fn skippable(&self) -> bool {
        matches!(
            self,
            Self::UnrecognizedOption(_) | Self::UnrecognizedVmOption(_)
        )
    }

    /// The JVM's message for it.
    fn message(&self) -> Vec<u8> {
        match self {
            Self::UnmatchedQuote => format!("Unmatched quote in {VARIABLE}").into_bytes(),
            Self::UnrecognizedOption(token) | Self::UnrecognizedLimit(token) => {
                [b"Unrecognized option: ", token.as_slice()].concat()
            }
            Self::UnrecognizedVmOption(option) => {
                [b"Unrecognized VM option '", option.as_slice(), b"'"].concat()
            }
            Self::MissingSetting(option) => [
                b"Missing +/- setting for VM option '",
                option.as_slice(),
                b"'",
            ]
            .concat(),
            Self::InvalidMaxHeap(token) => {
                [b"Invalid maximum heap size: ", token.as_slice()].concat()
            }
            Self::InvalidStackSize(token) => {
                [b"Invalid thread stack size: ", token.as_slice()].concat()
            }
            Self::ImproperOption(option) => {
                [b"Improperly specified VM option '", option.as_slice(), b"'"].concat()
            }
            Self::UnsupportedLimit(token) => [
                b"brolgac does not support ".as_slice(),
                token.as_slice(),
                b", which would limit the heap; set the limit with -Xmx".as_slice(),
            ]
            .concat(),
        }
    }
}

/// Splits the value into options. White space separates them; a quote of either kind, up to
/// its partner, keeps white space and the other kind of quote in the option, and may start
/// inside one. An empty pair of quotes is an empty option.
pub fn split(value: &[u8]) -> Result<Vec<Vec<u8>>, OptionsError> {
    let mut tokens = Vec::new();
    let mut current: Option<Vec<u8>> = None;
    let mut quote: Option<u8> = None;
    for &byte in value {
        match (quote, byte) {
            (Some(open), _) if byte == open => quote = None,
            (Some(_), _) => current.get_or_insert_with(Vec::new).push(byte),
            (None, b'\'' | b'"') => {
                quote = Some(byte);
                current.get_or_insert_with(Vec::new);
            }
            (None, b' ' | b'\t' | b'\n' | 0x0b | 0x0c | b'\r') => tokens.extend(current.take()),
            (None, _) => current.get_or_insert_with(Vec::new).push(byte),
        }
    }
    if quote.is_some() {
        return Err(OptionsError::UnmatchedQuote);
    }
    tokens.extend(current);
    Ok(tokens)
}

/// Whether the tokens turn `-XX:+IgnoreUnrecognizedVMOptions` on. The last `+` or `-` setting
/// counts, wherever it stands among the options.
fn ignores_unrecognized(tokens: &[Vec<u8>]) -> bool {
    tokens
        .iter()
        .rev()
        .find_map(|token| match token.strip_prefix(b"-XX:")? {
            [b'+', name @ ..] if name == IGNORE_FLAG => Some(true),
            [b'-', name @ ..] if name == IGNORE_FLAG => Some(false),
            _ => None,
        })
        .unwrap_or(false)
}

/// How a token that names the ignore flag reads, or `None` when it names something else.
fn ignore_flag_spelling(token: &[u8]) -> Option<Result<(), OptionsError>> {
    let setting = token.strip_prefix(b"-XX:")?;
    if setting.starts_with(IGNORE_FLAG) {
        return Some(Err(OptionsError::MissingSetting(setting.to_vec())));
    }
    let named = setting
        .strip_prefix(b"+")
        .or_else(|| setting.strip_prefix(b"-"))?;
    match named.strip_prefix(IGNORE_FLAG)? {
        [] => Some(Ok(())),
        [b'=', ..] => Some(Err(OptionsError::ImproperOption(named.to_vec()))),
        _ => None,
    }
}

/// The error for an option no branch of [`interpret`] handles.
fn unrecognized(token: &[u8]) -> OptionsError {
    match token.strip_prefix(b"-XX:") {
        Some(option) => OptionsError::UnrecognizedVmOption(
            option
                .strip_prefix(b"+")
                .or_else(|| option.strip_prefix(b"-"))
                .unwrap_or(option)
                .to_vec(),
        ),
        None => OptionsError::UnrecognizedOption(token.to_vec()),
    }
}

/// The options the tokens ask for.
pub fn interpret(tokens: &[Vec<u8>]) -> Result<Options, OptionsError> {
    let mut options = Options::default();
    let skip_unrecognized = ignores_unrecognized(tokens);
    for token in tokens {
        if let Some(definition) = token.strip_prefix(b"-D") {
            let (name, value) = match definition.iter().position(|&b| b == b'=') {
                Some(at) => (&definition[..at], &definition[at + 1..]),
                None => (definition, &b""[..]),
            };
            if !FIXED_PROPERTIES
                .iter()
                .any(|fixed| fixed.as_bytes() == name)
            {
                options.properties.push((name.to_vec(), value.to_vec()));
            }
        } else if let Some(size) = token
            .strip_prefix(b"-Xmx")
            .or_else(|| token.strip_prefix(b"-XX:MaxHeapSize="))
        {
            options.max_heap = Some(
                size_of(size)
                    .filter(|&bytes| bytes > 0)
                    .ok_or_else(|| OptionsError::InvalidMaxHeap(token.clone()))?,
            );
        } else if let Some(spelling) = ignore_flag_spelling(token) {
            // `ignores_unrecognized` has applied the flag; only its spelling is checked here.
            spelling?;
        } else if token == b"-XX:MaxHeapSize" {
            return Err(OptionsError::ImproperOption(b"MaxHeapSize".to_vec()));
        } else if let Some(size) = token.strip_prefix(b"-Xss") {
            options.stack_size =
                Some(size_of(size).ok_or_else(|| OptionsError::InvalidStackSize(token.clone()))?);
        } else if let Some(kilobytes) = token.strip_prefix(b"-XX:ThreadStackSize=") {
            options.stack_size = Some(
                size_of(kilobytes)
                    .filter(|_| {
                        !matches!(
                            kilobytes.last(),
                            Some(b'k' | b'K' | b'm' | b'M' | b'g' | b'G' | b't' | b'T')
                        )
                    })
                    .and_then(|count| count.checked_mul(1 << 10))
                    .ok_or_else(|| OptionsError::ImproperOption(token[4..].to_vec()))?,
            );
        } else if [b"-xmx".as_slice(), b"-xss"]
            .iter()
            .any(|name| token.to_ascii_lowercase().starts_with(name))
        {
            // Only the exact spellings are options. The JVM refuses the others, and skipping one
            // here would drop a limit.
            return Err(OptionsError::UnrecognizedLimit(token.clone()));
        } else if LIMITING_FLAGS.iter().any(|flag| token.starts_with(flag)) {
            return Err(OptionsError::UnsupportedLimit(token.clone()));
        } else if skip_unrecognized {
            options.skipped.push(token.clone());
        } else {
            return Err(unrecognized(token));
        }
    }
    Ok(options)
}

fn size_of(text: &[u8]) -> Option<usize> {
    limits::parse_size(std::str::from_utf8(text).ok()?)
}

/// Parses the variable's value.
pub fn parse(value: &[u8]) -> Result<Options, OptionsError> {
    interpret(&split(value)?)
}

/// Reads the variable, prints the JVM's `Picked up` line and a line for each skipped option, and
/// ends the process with the JVM's message when the value cannot be used. A message for an option
/// that the flag would skip is followed by [`IGNORE_HINT`].
fn read_environment() -> Options {
    let Some(value) = privilege::own_variable(VARIABLE) else {
        return Options::default();
    };
    let value = value.as_bytes();
    let mut stderr = std::io::stderr().lock();
    let mut write = |parts: &[&[u8]]| {
        for part in parts {
            // A closed stderr loses the message, as it does for the JVM.
            let _ = stderr.write_all(part);
        }
    };
    write(&[format!("Picked up {VARIABLE}: ").as_bytes(), value, b"\n"]);
    match parse(value) {
        Ok(options) => {
            for option in &options.skipped {
                write(&[
                    format!("brolgac: skipped {VARIABLE} option: ").as_bytes(),
                    option,
                    b"\n",
                ]);
            }
            options
        }
        Err(error) => {
            write(&[
                &error.message(),
                b"\nError: Could not create the Java Virtual Machine.\n",
                b"Error: A fatal exception has occurred. Program will exit.\n",
            ]);
            if error.skippable() {
                write(&[IGNORE_HINT.as_bytes(), b"\n"]);
            }
            std::process::exit(1);
        }
    }
}

static OPTIONS: OnceLock<Options> = OnceLock::new();

/// The options in force. The first call reads the environment, so the program's startup makes
/// it before anything can print.
pub fn options() -> &'static Options {
    OPTIONS.get_or_init(read_environment)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bytes(text: &str) -> Vec<u8> {
        text.as_bytes().to_vec()
    }

    fn pieces(value: &str) -> Vec<String> {
        split(value.as_bytes())
            .expect("the value splits")
            .into_iter()
            .map(|t| String::from_utf8(t).expect("a test token is UTF-8"))
            .collect()
    }

    #[test]
    fn white_space_separates_options() {
        assert_eq!(pieces("-Dx=1 -Dy=2"), ["-Dx=1", "-Dy=2"]);
        assert_eq!(
            pieces("  -Dx=1\t-Dy=2\n-Dz=3\r\x0b\x0c-Dw=4  "),
            ["-Dx=1", "-Dy=2", "-Dz=3", "-Dw=4"]
        );
        assert!(pieces("").is_empty());
        assert!(pieces("   ").is_empty());
    }

    #[test]
    fn quotes_keep_white_space_and_vanish() {
        assert_eq!(pieces("-Dx='a b'"), ["-Dx=a b"]);
        assert_eq!(pieces("-Dx=\"a b\""), ["-Dx=a b"]);
        assert_eq!(pieces("-Dx=a'b c'd"), ["-Dx=ab cd"]);
        assert_eq!(pieces("-Dx='a\"b'"), ["-Dx=a\"b"]);
        assert_eq!(pieces("-Dx='a'\"b c\""), ["-Dx=ab c"]);
        assert_eq!(pieces("-Dx=a''b"), ["-Dx=ab"]);
        assert_eq!(pieces("-Dx=a\\ b"), ["-Dx=a\\", "b"]);
    }

    #[test]
    fn an_empty_pair_of_quotes_is_an_empty_option() {
        assert_eq!(pieces("''"), [""]);
        assert_eq!(pieces("\"\" -Dx=1"), ["", "-Dx=1"]);
    }

    #[test]
    fn a_quote_left_open_is_an_error() {
        assert_eq!(split(b"-Dx='open"), Err(OptionsError::UnmatchedQuote));
        assert_eq!(split(b"-Dx=\"open'"), Err(OptionsError::UnmatchedQuote));
    }

    #[test]
    fn a_definition_splits_at_the_first_equals_sign() {
        let options = parse(b"-Dx=1 -Dy -Dz= -Dw=a=b -D=v -D").expect("the options parse");
        assert_eq!(
            options.properties,
            [
                (bytes("x"), bytes("1")),
                (bytes("y"), bytes("")),
                (bytes("z"), bytes("")),
                (bytes("w"), bytes("a=b")),
                (bytes(""), bytes("v")),
                (bytes(""), bytes("")),
            ]
        );
    }

    #[test]
    fn the_properties_the_jvm_fixes_are_left_out() {
        let options =
            parse(b"-Djava.version=1 -Duser.name=zed -Djava.vm.name=x -Djava.io.tmpdir=/v")
                .expect("the options parse");
        assert_eq!(
            options.properties,
            [
                (bytes("user.name"), bytes("zed")),
                (bytes("java.io.tmpdir"), bytes("/v")),
            ]
        );
    }

    #[test]
    fn sizes_use_the_jvm_syntax_and_the_last_one_wins() {
        let options = parse(b"-Xmx64m -Xmx1g -Xss2M -Xss0").expect("the options parse");
        assert_eq!(options.max_heap, Some(1 << 30));
        assert_eq!(options.stack_size, Some(0));
        for bad in [
            "-Xmx",
            "-Xmx0",
            "-Xmx-1",
            "-Xmx64x",
            "-Xmx1.5g",
            "-Xmx64m-Dx=1",
        ] {
            assert_eq!(
                parse(bad.as_bytes()),
                Err(OptionsError::InvalidMaxHeap(bytes(bad))),
                "{bad}"
            );
        }
        assert_eq!(
            parse(b"-Xss"),
            Err(OptionsError::InvalidStackSize(bytes("-Xss")))
        );
    }

    #[test]
    fn an_option_the_runtime_does_not_handle_is_refused_in_the_jvms_words() {
        for (token, error) in [
            ("-Xms8m", OptionsError::UnrecognizedOption(bytes("-Xms8m"))),
            ("-ea", OptionsError::UnrecognizedOption(bytes("-ea"))),
            (
                "--bogus",
                OptionsError::UnrecognizedOption(bytes("--bogus")),
            ),
            ("-", OptionsError::UnrecognizedOption(bytes("-"))),
            ("plain", OptionsError::UnrecognizedOption(bytes("plain"))),
            ("''", OptionsError::UnrecognizedOption(bytes(""))),
            (
                "-XX:+UseG1GC",
                OptionsError::UnrecognizedVmOption(bytes("UseG1GC")),
            ),
            (
                "-XX:-Bogus",
                OptionsError::UnrecognizedVmOption(bytes("Bogus")),
            ),
            (
                "-XX:BogusSize=3",
                OptionsError::UnrecognizedVmOption(bytes("BogusSize=3")),
            ),
            (
                "-XX:+Bogus=3",
                OptionsError::UnrecognizedVmOption(bytes("Bogus=3")),
            ),
            ("-XX:", OptionsError::UnrecognizedVmOption(bytes(""))),
            (
                "-XX:+IgnoreUnrecognizedVMOptionsX",
                OptionsError::UnrecognizedVmOption(bytes("IgnoreUnrecognizedVMOptionsX")),
            ),
        ] {
            assert_eq!(interpreted(token), Err(error), "{token}");
        }
        assert_eq!(
            parse(b"-Dx=1 y=1"),
            Err(OptionsError::UnrecognizedOption(bytes("y=1")))
        );
        assert!(parse(b"-Dx=1 -XX:+Bogus -Xbogus").unwrap_err().skippable());
    }

    #[test]
    fn the_ignore_flag_skips_every_option_in_order_wherever_it_stands() {
        let skipped = [bytes("-Xms8m"), bytes("-XX:+UseG1GC"), bytes("word")];
        for value in [
            "-XX:+IgnoreUnrecognizedVMOptions -Xms8m -XX:+UseG1GC word",
            "-Xms8m -XX:+UseG1GC -XX:+IgnoreUnrecognizedVMOptions word",
            "-Xms8m -XX:+UseG1GC word -XX:+IgnoreUnrecognizedVMOptions",
            "-XX:-IgnoreUnrecognizedVMOptions -Xms8m -XX:+UseG1GC word -XX:+IgnoreUnrecognizedVMOptions",
        ] {
            let options = interpreted(value).unwrap();
            assert_eq!(options.skipped, skipped, "{value}");
        }
        let options = interpreted("-XX:+IgnoreUnrecognizedVMOptions -Dx=1 -Xmx64m -Xbogus")
            .expect("they parse");
        assert_eq!(options.max_heap, Some(64 << 20));
        assert_eq!(options.properties, [(bytes("x"), bytes("1"))]);
        assert_eq!(options.skipped, [bytes("-Xbogus")]);
    }

    #[test]
    fn the_last_setting_of_the_ignore_flag_counts() {
        for value in [
            "-XX:-IgnoreUnrecognizedVMOptions -Xbogus",
            "-XX:+IgnoreUnrecognizedVMOptions -XX:-IgnoreUnrecognizedVMOptions -Xbogus",
            "-Xbogus -XX:+IgnoreUnrecognizedVMOptions -XX:-IgnoreUnrecognizedVMOptions",
        ] {
            assert_eq!(
                interpreted(value),
                Err(OptionsError::UnrecognizedOption(bytes("-Xbogus"))),
                "{value}"
            );
        }
        let options = interpreted(
            "-XX:-IgnoreUnrecognizedVMOptions -XX:+IgnoreUnrecognizedVMOptions -Xbogus",
        )
        .unwrap();
        assert_eq!(options.skipped, [bytes("-Xbogus")]);
    }

    #[test]
    fn the_ignore_flag_in_a_form_the_jvm_refuses_is_refused() {
        assert_eq!(
            interpreted("-XX:IgnoreUnrecognizedVMOptions"),
            Err(OptionsError::MissingSetting(bytes(
                "IgnoreUnrecognizedVMOptions"
            )))
        );
        assert_eq!(
            interpreted("-XX:IgnoreUnrecognizedVMOptions=1"),
            Err(OptionsError::MissingSetting(bytes(
                "IgnoreUnrecognizedVMOptions=1"
            )))
        );
        for token in [
            "-XX:+IgnoreUnrecognizedVMOptions=1",
            "-XX:-IgnoreUnrecognizedVMOptions=1",
        ] {
            assert_eq!(
                interpreted(token),
                Err(OptionsError::ImproperOption(bytes(
                    "IgnoreUnrecognizedVMOptions=1"
                ))),
                "{token}"
            );
        }
    }

    #[test]
    fn the_ignore_flag_does_not_skip_a_limit_or_a_bad_value() {
        let flag = "-XX:+IgnoreUnrecognizedVMOptions";
        for token in ["-xmx64m", "-XMX64m", "-xss512k"] {
            assert_eq!(
                interpreted(&format!("{flag} {token}")),
                Err(OptionsError::UnrecognizedLimit(bytes(token))),
                "{token}"
            );
            assert!(!OptionsError::UnrecognizedLimit(bytes(token)).skippable());
        }
        for token in [
            "-XX:MaxRAMPercentage=10",
            "-XX:MaxRAM=1g",
            "-XX:MinRAMPercentage=50",
            "-XX:MinRAMFraction=2",
        ] {
            assert_eq!(
                interpreted(&format!("{token} {flag}")),
                Err(OptionsError::UnsupportedLimit(bytes(token))),
                "{token}"
            );
        }
        assert_eq!(
            interpreted(&format!("{flag} -Xmx0")),
            Err(OptionsError::InvalidMaxHeap(bytes("-Xmx0")))
        );
        assert_eq!(
            interpreted(&format!("{flag} -XX:MaxHeapSize")),
            Err(OptionsError::ImproperOption(bytes("MaxHeapSize")))
        );
        assert_eq!(
            interpreted(&format!("{flag} -Xss")),
            Err(OptionsError::InvalidStackSize(bytes("-Xss")))
        );
        assert_eq!(
            parse(b"-Xmx0 -XX:+Bogus"),
            Err(OptionsError::InvalidMaxHeap(bytes("-Xmx0"))),
            "an earlier error is the one reported"
        );
        assert_eq!(
            parse(b"-XX:+Bogus -Xmx0"),
            Err(OptionsError::UnrecognizedVmOption(bytes("Bogus"))),
            "an earlier unknown option is the one reported"
        );
    }

    #[test]
    fn an_error_reads_as_the_jvm_words_it() {
        assert_eq!(
            OptionsError::UnmatchedQuote.message(),
            bytes("Unmatched quote in JAVA_TOOL_OPTIONS")
        );
        assert_eq!(
            OptionsError::UnrecognizedOption(bytes("y=1")).message(),
            bytes("Unrecognized option: y=1")
        );
        assert_eq!(
            OptionsError::UnrecognizedVmOption(bytes("Bogus=3")).message(),
            bytes("Unrecognized VM option 'Bogus=3'")
        );
        assert_eq!(
            OptionsError::MissingSetting(bytes("IgnoreUnrecognizedVMOptions")).message(),
            bytes("Missing +/- setting for VM option 'IgnoreUnrecognizedVMOptions'")
        );
        assert_eq!(
            OptionsError::InvalidMaxHeap(bytes("-Xmx64x")).message(),
            bytes("Invalid maximum heap size: -Xmx64x")
        );
        assert_eq!(
            OptionsError::InvalidStackSize(bytes("-Xss")).message(),
            bytes("Invalid thread stack size: -Xss")
        );
    }

    fn interpreted(value: &str) -> Result<Options, OptionsError> {
        parse(value.as_bytes())
    }

    #[test]
    fn the_other_spellings_of_a_limit_set_it() {
        assert_eq!(
            interpreted("-XX:MaxHeapSize=64m").unwrap().max_heap,
            Some(64 << 20)
        );
        assert_eq!(
            interpreted("-Xmx64m -XX:MaxHeapSize=128m")
                .unwrap()
                .max_heap,
            Some(128 << 20)
        );
        assert_eq!(
            interpreted("-XX:MaxHeapSize=128m -Xmx64m")
                .unwrap()
                .max_heap,
            Some(64 << 20)
        );
        assert_eq!(
            interpreted("-XX:ThreadStackSize=512").unwrap().stack_size,
            Some(512 << 10)
        );
        assert_eq!(
            interpreted("-XX:ThreadStackSize=0").unwrap().stack_size,
            Some(0)
        );
        assert_eq!(
            interpreted("-Xmx0x4000000").unwrap().max_heap,
            Some(64 << 20)
        );
    }

    #[test]
    fn a_limit_spelled_wrongly_is_refused_as_the_jvm_refuses_it() {
        assert_eq!(
            interpreted("-XX:MaxHeapSize="),
            Err(OptionsError::InvalidMaxHeap(bytes("-XX:MaxHeapSize=")))
        );
        assert_eq!(
            interpreted("-XX:MaxHeapSize=0"),
            Err(OptionsError::InvalidMaxHeap(bytes("-XX:MaxHeapSize=0")))
        );
        assert_eq!(
            interpreted("-XX:MaxHeapSize"),
            Err(OptionsError::ImproperOption(bytes("MaxHeapSize")))
        );
        assert_eq!(
            interpreted("-XX:ThreadStackSize=abc"),
            Err(OptionsError::ImproperOption(bytes("ThreadStackSize=abc")))
        );
        assert_eq!(
            interpreted("-XX:ThreadStackSize=1m"),
            Err(OptionsError::ImproperOption(bytes("ThreadStackSize=1m")))
        );
        for token in ["-xmx64m", "-XMX64m", "-xss512k"] {
            assert_eq!(
                interpreted(token),
                Err(OptionsError::UnrecognizedLimit(bytes(token)))
            );
        }
    }

    #[test]
    fn a_flag_that_limits_the_heap_from_memory_is_refused_by_name() {
        for token in [
            "-XX:MaxRAMPercentage=10",
            "-XX:MaxRAM=1g",
            "-XX:MinRAMPercentage=50",
        ] {
            assert_eq!(
                interpreted(token),
                Err(OptionsError::UnsupportedLimit(bytes(token)))
            );
        }
    }
}
