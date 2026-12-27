//! What `-jar` accepts, and what brolgac says when it refuses.

use std::{
    ffi::{OsStr, OsString},
    fs,
    io::Read,
    path::{Path, PathBuf},
};

use brolgac::classpath::Classpath;

/// The first bytes of a class file.
const CLASS_MAGIC: [u8; 4] = [0xCA, 0xFE, 0xBA, 0xBE];

/// `word` as a shell reads it back, quoted only when it has to be.
fn shell_word(word: &OsStr) -> String {
    let word = word.to_string_lossy();
    let plain = !word.is_empty()
        && word
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || "_./:=+@%,-".contains(c));
    if plain {
        word.into_owned()
    } else {
        format!("'{}'", word.replace('\'', r"'\''"))
    }
}

/// The end of a sentence that says to run `brolgac -cp` on `entries`, with `--main` unless
/// `main` is `None`. An entry that a class path cannot hold, or that is not text, leaves the
/// command out and says what to do about it.
fn command(entries: &[&Path], main: Option<Option<&str>>) -> String {
    let unwritable = entries
        .iter()
        .find(|entry| entry.to_str().is_none_or(|text| text.contains(':')));
    if let Some(entry) = unwritable {
        return format!(
            ". -cp cannot name {}: rename it, or link to it by a name in UTF-8 without a ':'.",
            entry.display()
        );
    }
    let mut joined = OsString::new();
    for (index, entry) in entries.iter().enumerate() {
        if index > 0 {
            joined.push(":");
        }
        joined.push(entry);
    }
    let main = main.map_or_else(String::new, |main| format!(" {}", main_argument(main)));
    format!(":\n  brolgac -cp {}{main}", shell_word(&joined))
}

/// The `--main` argument naming `main`, or the placeholder.
fn main_argument(main: Option<&str>) -> String {
    match main {
        Some(main) => shell_word(OsStr::new(&format!("--main={}", main.replace('/', ".")))),
        None => "--main=<class>".to_owned(),
    }
}

/// Why `jar` is not a file `-jar` can read. A file that is some other kind of thing than a jar
/// is left to the class path to refuse.
pub fn refusal(jar: &Path) -> Option<String> {
    let shown = jar.display();
    let unreadable = |e| format!("cannot read the jar {shown}: {e}");
    let meta = match fs::metadata(jar) {
        Ok(meta) => meta,
        Err(e) => return Some(unreadable(e)),
    };
    if meta.is_dir() {
        return Some(format!(
            "-jar takes a jar file, and {shown} is a folder. Pass it with -cp and name the \
             class{}",
            command(&[jar], Some(None))
        ));
    }
    // Opening a FIFO would wait for a writer.
    if !meta.is_file() {
        return None;
    }
    let mut magic = Vec::new();
    if let Err(e) = fs::File::open(jar).and_then(|file| file.take(4).read_to_end(&mut magic)) {
        return Some(unreadable(e));
    }
    (magic == CLASS_MAGIC).then(|| {
        format!(
            "-jar takes a jar file, and {shown} is a class file. Pass its folder with -cp and \
             name the class:\n  brolgac -cp <folder> --main=<class>"
        )
    })
}

/// The class `jar` starts, as `--main` writes it.
pub fn main_class(jar: &Path) -> Option<String> {
    Classpath::load(&[jar.to_path_buf()])
        .main_class
        .map(|name| name.replace('/', "."))
}

/// Why `-jar` cannot be given beside `-cp`, with the command that says what was meant.
pub fn beside_class_path(jar: &Path, class_path: &[PathBuf], main: Option<&str>) -> String {
    let loaded = Classpath::load(&[jar.to_path_buf()]);
    let entries: Vec<&Path> = std::iter::once(jar)
        .chain(class_path.iter().map(PathBuf::as_path))
        .collect();
    format!(
        "-jar and -cp cannot be combined, because `java -jar` ignores -cp. Put the jar on the \
         class path and name the class{}",
        command(&entries, Some(main.or(loaded.main_class.as_deref())))
    )
}

/// Why `-jar` cannot be given beside class files or folders.
pub fn beside_inputs() -> String {
    "-jar takes the whole program from the jar, so it cannot be combined with class files or \
     folders. Arguments for the program go after `--`, with --run"
        .to_owned()
}

/// Why `-jar` cannot start `jar`, whose classes `-cp` can still read.
pub fn cannot_start(jar: &Path, fault: &str) -> String {
    format!(
        "{}: `java -jar` cannot start it: {fault}. Pass it with -cp and name the class{}",
        jar.display(),
        command(&[jar], Some(None))
    )
}

/// Why a jar without `Main-Class` cannot be given to `-jar`.
pub fn no_main_class(jar: &Path, main: Option<&str>) -> String {
    format!(
        "{} has no Main-Class line in its manifest, so -jar cannot start it (`java -jar` says \
         \"no main manifest attribute\"). Pass it with -cp and name the class{}",
        jar.display(),
        command(&[jar], Some(main))
    )
}
