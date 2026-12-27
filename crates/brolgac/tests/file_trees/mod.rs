//! The `Files` methods that write, against the JVM, comparing what they leave on disk as well as
//! what they print.

use std::{
    ffi::CString,
    fs,
    os::unix::{
        ffi::OsStrExt,
        fs::{MetadataExt, PermissionsExt, symlink},
        process::CommandExt,
    },
    path::{Path, PathBuf},
    process::Command,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use brolgac::OptConfig;
use tempfile::TempDir;

use crate::{
    ScratchDir, assert_same_output, compile_program_to_executable_with_opts, fixtures_dir, oracle,
    platform::{self, on_linux},
    run_tool, runtime_staticlib, stdlib_classes,
    test_program::TestProgram,
};

/// One step in building a case's starting tree. A path starting `other/` is on another file system.
#[derive(Clone, Copy)]
enum Make {
    File(&'static str, &'static str),
    Dir(&'static str),
    Link(&'static str, &'static str),
    HardLink(&'static str, &'static str),
    Mode(&'static str, u32),
    /// Seconds since the epoch, which may be negative, and nanoseconds.
    Modified(&'static str, i64, u32),
    /// An extended attribute, skipped where the file system has none.
    Tag(&'static str),
    Fifo(&'static str),
}

use Make::{Dir, Fifo, File, HardLink, Link, Mode, Modified, Tag};

const TAG: &str = "user.brolgac-test";

/// Times before this are ones a case set, so a snapshot shows them exactly.
const SET_BY_A_CASE: i64 = 1_500_000_000;

/// What a case leaves on disk.
#[derive(Clone, Copy, PartialEq)]
enum Leaves {
    WhatTheJvmLeaves,
    /// The call fails as on the JVM, which has already removed or overwritten the target. Here
    /// nothing changes: every entry is the one that was there, not a new one like it.
    EverythingAsItWas,
}

use Leaves::{EverythingAsItWas, WhatTheJvmLeaves};

struct Case {
    call: String,
    tree: &'static [Make],
    leaves: Leaves,
}

/// The tree every combination of source, target and option runs on.
const MATRIX: &[Make] = &[
    File("f", "F"),
    Mode("f", 0o776),
    Modified("f", 981_173_106, 123_456_789),
    Tag("f"),
    HardLink("hf", "f"),
    File("g", "G"),
    Dir("e"),
    Mode("e", 0o770),
    Modified("e", 1_012_709_106, 0),
    Dir("n"),
    File("n/x", "X"),
    Link("lf", "f"),
    Link("lg", "g"),
    Link("le", "e"),
    Link("dl", "nowhere"),
    Link("ln", "n"),
];

/// Files and folders the process may not read, list or write.
const LOCKED: &[Make] = &[
    File("s", "S"),
    File("t", "T"),
    Dir("ro"),
    File("ro/s", "ROS"),
    File("ro/t", "ROT"),
    Dir("ro/sd"),
    File("unreadable", "U"),
    Mode("unreadable", 0),
    Dir("empty"),
    Dir("full"),
    File("full/x", "X"),
    Dir("unlistable"),
    Mode("unlistable", 0o300),
    Dir("unlistablefull"),
    File("unlistablefull/x", "X"),
    Dir("unlistablefull/sub"),
    File("unlistablefull/sub/y", "Y"),
    Mode("unlistablefull", 0o300),
    Link("intofull", "unlistablefull/x"),
    Link("tofull", "unlistablefull"),
    Link("circle", "circle"),
    Dir("closed"),
    File("closed/t", "T"),
    Mode("closed", 0),
    Mode("ro", 0o555),
];

const TWO_FILE_SYSTEMS: &[Make] = &[
    File("s", "S"),
    File("t", "T"),
    Dir("empty"),
    Dir("full"),
    File("full/x", "X"),
    Link("l", "s"),
    File("other/s", "OS"),
    Mode("other/s", 0o6750),
    Modified("other/s", 981_173_106, 123_456_789),
    Tag("other/s"),
    File("other/t", "OT"),
    Dir("other/empty"),
    Mode("other/empty", 0o750),
    Modified("other/empty", 1_012_709_106, 5),
    Dir("other/full"),
    File("other/full/x", "X"),
    Link("other/l", "nowhere"),
    File("other/unreadable", "U"),
    Mode("other/unreadable", 0),
    Dir("other/unlistable"),
    Mode("other/unlistable", 0o300),
    Dir("other/ro"),
    File("other/ro/s", "ROS"),
    Dir("other/ro/sd"),
    Link("other/ro/l", "x"),
    Mode("other/ro", 0o555),
    Dir("unlistable"),
    Modified("unlistable", 1_012_709_106, 7),
    Mode("unlistable", 0o300),
    Dir("unlistablefull"),
    File("unlistablefull/x", "X"),
    Mode("unlistablefull", 0o300),
    Dir("other/unlistablefull"),
    File("other/unlistablefull/x", "X"),
    Mode("other/unlistablefull", 0o300),
    Dir("ro"),
    File("ro/t", "T"),
    Mode("ro", 0o555),
];

/// Files and folders of the caller's own, to copy with their attributes.
const ATTRIBUTES: &[Make] = &[
    File("own", "x"),
    Mode("own", 0o4751),
    File("groupid", "x"),
    Mode("groupid", 0o2640),
    File("tagged", "x"),
    Tag("tagged"),
    // An extended attribute cannot be set on a file that may not be written.
    File("readonly", "x"),
    Tag("readonly"),
    Mode("readonly", 0o444),
    Dir("dir"),
    Modified("dir", 1_012_709_106, 7),
    Mode("dir", 0o2751),
    File("t", "T"),
];

/// Sources that are reached through the target.
const THROUGH_THE_TARGET: &[Make] = &[
    Dir("d"),
    File("d/x", "X"),
    Link("ld", "d"),
    File("f", "F"),
    Link("b", "f"),
    Link("a", "b"),
    Dir("e"),
];

const STREAM: &[Make] = &[
    File("t", "T"),
    Dir("empty"),
    Dir("full"),
    File("full/x", "X"),
    Link("l", "t"),
    Link("dl", "nowhere"),
];

const BEFORE_1970: &[Make] = &[
    File("fraction", "F"),
    Modified("fraction", -100, 500_000_000),
    File("whole", "W"),
    Modified("whole", -100, 0),
    File("t", "T"),
];

fn matrix() -> Vec<Case> {
    let sources = ["f", "hf", "e", "n", "lf", "le", "dl", "absent"];
    let targets = [
        "new", "f", "g", "e", "n", "lf", "lg", "dl", "no/child", "n/new", "g/child",
    ];
    let copies = [
        "",
        " REPLACE_EXISTING",
        " COPY_ATTRIBUTES",
        " NOFOLLOW_LINKS",
        " REPLACE_EXISTING NOFOLLOW_LINKS",
        " REPLACE_EXISTING COPY_ATTRIBUTES",
        " COPY_ATTRIBUTES NOFOLLOW_LINKS",
    ];
    let moves = [
        "",
        " REPLACE_EXISTING",
        " ATOMIC_MOVE",
        " ATOMIC_MOVE REPLACE_EXISTING",
    ];
    let mut calls = Vec::new();
    for source in sources {
        for target in targets {
            for options in copies {
                calls.push(format!("copy {source} {target}{options}"));
            }
            for options in moves {
                calls.push(format!("move {source} {target}{options}"));
            }
        }
    }
    for options in ["", " REPLACE_EXISTING", " ATOMIC_MOVE"] {
        calls.push(format!("move n n/x{options}"));
        calls.push(format!("move n n{options}"));
    }
    calls.push("copy n n/x".to_owned());
    calls.push("copy n n/x REPLACE_EXISTING".to_owned());
    for operation in ["copy", "move"] {
        for options in [
            "ATOMIC_MOVE",
            "COPY_ATTRIBUTES",
            "NOFOLLOW_LINKS",
            "CUSTOM",
            "NULL",
            "ATOMIC_MOVE COPY_ATTRIBUTES",
            "ATOMIC_MOVE CUSTOM",
            "CUSTOM ATOMIC_MOVE",
            "REPLACE_EXISTING REPLACE_EXISTING",
        ] {
            calls.push(format!("{operation} f new {options}"));
        }
        calls.push(format!("{operation} absent new CUSTOM"));
        calls.push(format!("{operation} f f CUSTOM"));
    }
    calls
        .into_iter()
        .map(|call| {
            // The JVM deletes the target, then fails because the source went with it or the
            // rename is impossible.
            let leaves = match call.as_str() {
                "copy lf lf REPLACE_EXISTING"
                | "copy lf lf REPLACE_EXISTING COPY_ATTRIBUTES"
                | "move n n/x REPLACE_EXISTING" => EverythingAsItWas,
                _ => WhatTheJvmLeaves,
            };
            Case {
                call,
                tree: MATRIX,
                leaves,
            }
        })
        .collect()
}

fn on(tree: &'static [Make], leaves: Leaves, calls: &[&str]) -> impl Iterator<Item = Case> {
    calls.iter().map(move |call| Case {
        call: (*call).to_owned(),
        tree,
        leaves,
    })
}

fn failures() -> Vec<Case> {
    let mut cases = Vec::new();
    // A name one byte longer than a file system takes.
    let long = "n".repeat(256);
    cases.extend(["full", "empty"].map(|source| Case {
        call: format!("move other/{source} {long}"),
        tree: TWO_FILE_SYSTEMS,
        leaves: WhatTheJvmLeaves,
    }));
    cases.extend(on(
        LOCKED,
        WhatTheJvmLeaves,
        &[
            "copy unreadable new",
            "copy unreadable t",
            "copy unreadable t REPLACE_EXISTING",
            "copy unreadable unreadable",
            "copy unreadable full REPLACE_EXISTING",
            "move unreadable new",
            "move unreadable t REPLACE_EXISTING",
            "move unreadable full REPLACE_EXISTING",
            "copy unlistable new",
            "copy unlistable new COPY_ATTRIBUTES",
            // A writable target in a folder that is not.
            "copy s ro/t REPLACE_EXISTING",
            "move s ro/t REPLACE_EXISTING",
            "stream - ro/t REPLACE_EXISTING",
            "copy s ro/new",
            "move s ro/new",
            "move ro/s ro/t REPLACE_EXISTING",
            "move ro/s new",
            "move ro/s full REPLACE_EXISTING",
            "copy s unlistable REPLACE_EXISTING",
            "copy s unlistablefull REPLACE_EXISTING",
            "move s unlistable REPLACE_EXISTING",
            "move s unlistablefull REPLACE_EXISTING",
            "copy s empty/. REPLACE_EXISTING",
            "move s empty/. REPLACE_EXISTING",
            "copy s empty/.. REPLACE_EXISTING",
            "move s empty/.. REPLACE_EXISTING",
            "copy empty full REPLACE_EXISTING",
            "move full full/inside",
            "move full/x full REPLACE_EXISTING",
            // A source under a file.
            "copy s/child new",
            "copy s/child t REPLACE_EXISTING",
            "move s/child new",
            "move s/child t REPLACE_EXISTING",
            "move s/child new ATOMIC_MOVE",
            // A folder that may not be written is refused before the target is looked at.
            "move ro new",
            "move ro t",
            "move ro t REPLACE_EXISTING",
            "move ro ro",
            "move ro closed/new",
            "move ro new ATOMIC_MOVE",
            // A copy that names the source on macOS, where the JVM tries a clone first.
            "copy s closed/t COPY_ATTRIBUTES",
            "copy s closed/new REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy s ro/new COPY_ATTRIBUTES",
            "copy s ro/t REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy s t/under COPY_ATTRIBUTES",
            "copy s circle/under COPY_ATTRIBUTES",
            // A source inside a folder that cannot be listed, so the folder is not empty.
            "copy unlistablefull/x unlistablefull REPLACE_EXISTING",
            "move unlistablefull/x unlistablefull REPLACE_EXISTING",
            "copy unlistablefull/sub/y unlistablefull REPLACE_EXISTING",
            "move unlistablefull/sub/y unlistablefull REPLACE_EXISTING",
            "copy intofull unlistablefull REPLACE_EXISTING",
            "move intofull unlistablefull REPLACE_EXISTING",
            "copy tofull/x unlistablefull REPLACE_EXISTING",
            "move tofull/x unlistablefull REPLACE_EXISTING",
            // Targets that cannot be looked up, which is not the same as absent.
            "copy s closed/t",
            "copy s closed/t REPLACE_EXISTING",
            "copy s closed/new",
            "move s closed/t",
            "move s closed/t REPLACE_EXISTING",
            "stream - closed/t REPLACE_EXISTING",
            "stream - closed/t",
            "stream - ro/new",
            "stream - ro/new REPLACE_EXISTING",
            "stream - ro/t",
            "stream - ro/sd REPLACE_EXISTING",
            "stream - unlistable",
            "stream - unlistable REPLACE_EXISTING",
            "stream - unlistablefull REPLACE_EXISTING",
            "copy s t/under REPLACE_EXISTING",
            "move s t/under",
            "copy s circle/under",
            "move s circle/under REPLACE_EXISTING",
            "stream - circle/under REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        LOCKED,
        EverythingAsItWas,
        &[
            "move ro/s t REPLACE_EXISTING",
            "move ro/s empty REPLACE_EXISTING",
            "move ro/sd t REPLACE_EXISTING",
            "copy /proc/self/mem t REPLACE_EXISTING",
            // A source reached through an empty folder that cannot be listed.
            "copy unlistable/../s unlistable REPLACE_EXISTING",
            "move unlistable/../s unlistable REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        TWO_FILE_SYSTEMS,
        WhatTheJvmLeaves,
        &[
            "move other/s new",
            "move other/s t",
            "move other/s t REPLACE_EXISTING",
            "move other/s empty REPLACE_EXISTING",
            "move other/s full REPLACE_EXISTING",
            "move other/s l REPLACE_EXISTING",
            "move s other/t REPLACE_EXISTING",
            "move other/empty new",
            "move other/empty t REPLACE_EXISTING",
            "move other/empty empty REPLACE_EXISTING",
            "move other/full new",
            // A folder that is not empty is reported before what is wrong with a new target, and
            // after what is wrong with an old one.
            "move other/full ro/new",
            "move other/full ro/t REPLACE_EXISTING",
            "move other/full missing/new",
            "move other/full t/new",
            "move other/unlistable ro/new",
            "move other/unlistablefull new",
            "move other/unlistablefull ro/new",
            "move other/full full REPLACE_EXISTING",
            "move other/full t",
            "move other/l new",
            "move other/l t REPLACE_EXISTING",
            "move other/absent new",
            "move other/s new ATOMIC_MOVE",
            "move other/absent new ATOMIC_MOVE",
            "move other/s t ATOMIC_MOVE",
            "copy other/s new",
            "copy other/s new COPY_ATTRIBUTES",
            "copy other/empty new COPY_ATTRIBUTES",
            "copy other/l new NOFOLLOW_LINKS COPY_ATTRIBUTES",
            "copy other/s t REPLACE_EXISTING COPY_ATTRIBUTES",
            "move other/unreadable new",
            "move other/unlistable new",
            "move s other/ro/new",
            "move s other/ro/s REPLACE_EXISTING",
            "move other/ro/s new",
            "move other/ro/s full REPLACE_EXISTING",
            "move other/s unlistable REPLACE_EXISTING",
            "move other/s unlistablefull REPLACE_EXISTING",
            "move other/empty unlistable REPLACE_EXISTING",
            "move other/empty unlistablefull REPLACE_EXISTING",
            "move other/l unlistable REPLACE_EXISTING",
            "move other/l unlistablefull REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        TWO_FILE_SYSTEMS,
        EverythingAsItWas,
        &[
            "move other/unreadable t REPLACE_EXISTING",
            "move other/unlistable t REPLACE_EXISTING",
            "move other/ro/s t REPLACE_EXISTING",
            "move other/ro/s empty REPLACE_EXISTING",
            "move other/ro/sd t REPLACE_EXISTING",
            "move other/ro/l t REPLACE_EXISTING",
            "move other/ro/s unlistable REPLACE_EXISTING",
            "move other/ro/sd unlistable REPLACE_EXISTING",
            "move other/ro/l unlistable REPLACE_EXISTING",
            "move other/unreadable unlistable REPLACE_EXISTING",
            "move other/full unlistable REPLACE_EXISTING",
            "move other/full t REPLACE_EXISTING",
            "move other/full empty REPLACE_EXISTING",
            "move other/full l REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        THROUGH_THE_TARGET,
        WhatTheJvmLeaves,
        &[
            "move a b REPLACE_EXISTING",
            // Nothing of a folder is needed once the link that leads to it is gone.
            "copy ld ld REPLACE_EXISTING",
            "copy ld ld REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy e/../d e REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        THROUGH_THE_TARGET,
        EverythingAsItWas,
        &[
            "copy ld/x ld REPLACE_EXISTING",
            "copy ld/x ld REPLACE_EXISTING COPY_ATTRIBUTES",
            "move ld/x ld REPLACE_EXISTING",
            "copy a b REPLACE_EXISTING",
            "copy e/../f e REPLACE_EXISTING",
            "move e/../f e REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        STREAM,
        WhatTheJvmLeaves,
        &[
            "stream - new",
            "stream - t",
            "stream - t REPLACE_EXISTING",
            "stream - l",
            "stream - l REPLACE_EXISTING",
            "stream - dl",
            "stream - dl REPLACE_EXISTING",
            "stream - empty REPLACE_EXISTING",
            "stream - full REPLACE_EXISTING",
            "stream - no/child",
            "stream - t COPY_ATTRIBUTES",
            "stream - t NULL",
            "copy /dev/null new",
            // A new target keeps what arrived.
            "failing-stream - new",
            "failing-stream - new REPLACE_EXISTING",
            "throwing-stream - new",
            "error-stream - new",
        ],
    ));
    cases.extend(on(
        STREAM,
        EverythingAsItWas,
        &[
            "failing-stream - t REPLACE_EXISTING",
            "failing-stream - l REPLACE_EXISTING",
            "failing-stream - empty REPLACE_EXISTING",
            "throwing-stream - t REPLACE_EXISTING",
            "throwing-stream - l REPLACE_EXISTING",
            "error-stream - t REPLACE_EXISTING",
            "error-stream - empty REPLACE_EXISTING",
        ],
    ));
    cases.extend(on(
        BEFORE_1970,
        WhatTheJvmLeaves,
        &[
            "copy fraction new COPY_ATTRIBUTES",
            "copy fraction new",
            "copy whole new COPY_ATTRIBUTES",
            "move fraction new",
        ],
    ));
    cases.extend(on(
        BEFORE_1970,
        if on_linux("Linux only: no file there gets a time before 1970 with a fraction") {
            EverythingAsItWas
        } else {
            WhatTheJvmLeaves
        },
        &["copy fraction t REPLACE_EXISTING COPY_ATTRIBUTES"],
    ));
    cases.retain(|case| {
        !case.call.contains("/proc/")
            || on_linux(
                "needs a macOS port: `/proc/self/mem` makes a read fail after the file opens",
            )
    });
    cases
}

fn attributes() -> Vec<Case> {
    on(
        ATTRIBUTES,
        WhatTheJvmLeaves,
        &[
            "copy own new COPY_ATTRIBUTES",
            "copy groupid new COPY_ATTRIBUTES",
            "copy tagged new COPY_ATTRIBUTES",
            "copy readonly new COPY_ATTRIBUTES",
            "copy dir new COPY_ATTRIBUTES",
            "copy own t REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy own new",
            "copy dir new",
            // Another user's files, whose owner a copy cannot keep: plain, set-uid, set-gid, and
            // directories, one of them set-gid and one sticky.
            "copy /etc/hostname new COPY_ATTRIBUTES",
            "copy /usr/bin/passwd new COPY_ATTRIBUTES",
            "copy /usr/bin/chage new COPY_ATTRIBUTES",
            "copy /usr/bin/passwd t REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy /usr/share new COPY_ATTRIBUTES",
            "copy /var/mail new COPY_ATTRIBUTES",
            "copy /tmp new COPY_ATTRIBUTES",
            "copy /bin new COPY_ATTRIBUTES NOFOLLOW_LINKS",
        ],
    )
    .collect()
}

fn c_path(path: &Path) -> CString {
    CString::new(path.as_os_str().as_bytes()).expect("path without NUL")
}

fn modified_at(seconds: i64, nanos: u32) -> SystemTime {
    let whole = Duration::from_secs(seconds.unsigned_abs());
    let base = if seconds < 0 {
        UNIX_EPOCH - whole
    } else {
        UNIX_EPOCH + whole
    };
    base + Duration::from_nanos(u64::from(nanos))
}

fn build(tree: &[Make], here: &Path, there: &Path) {
    let at = |path: &str| match path.strip_prefix("other/") {
        Some(rest) => there.join(rest),
        None => here.join(path),
    };
    for step in tree {
        match *step {
            File(path, contents) => fs::write(at(path), contents).expect("write"),
            Dir(path) => fs::create_dir(at(path)).expect("create dir"),
            Link(path, to) => symlink(to, at(path)).expect("symlink"),
            HardLink(path, to) => fs::hard_link(at(to), at(path)).expect("hard link"),
            Mode(path, mode) => {
                fs::set_permissions(at(path), fs::Permissions::from_mode(mode)).expect("chmod")
            }
            Modified(path, seconds, nanos) => fs::File::open(at(path))
                .and_then(|f| f.set_modified(modified_at(seconds, nanos)))
                .expect("set time"),
            Fifo(path) => {
                let path = c_path(&at(path));
                // SAFETY: `path` is a NUL-terminated string.
                let rc = unsafe { libc::mkfifo(path.as_ptr(), 0o666) };
                assert_eq!(rc, 0, "mkfifo: {}", std::io::Error::last_os_error());
            }
            Tag(path) => {
                if let Err(error) = platform::set_attribute(&at(path), TAG, b"y") {
                    assert_eq!(
                        error.raw_os_error(),
                        Some(libc::ENOTSUP),
                        "setxattr: {error}"
                    );
                }
            }
        }
    }
}

/// Runs `look` with the owner permissions `needed` added to `path`, then puts its mode back.
fn with_access<T>(path: &Path, mode: u32, needed: u32, look: impl FnOnce() -> T) -> T {
    if mode & needed == needed {
        return look();
    }
    let set = |mode: u32| {
        fs::set_permissions(path, fs::Permissions::from_mode(mode & 0o7777)).expect("chmod")
    };
    set(mode | needed);
    let result = look();
    set(mode);
    result
}

/// One line per entry under `path`: kind, mode, owner, contents or link target, and any time a
/// case set. With `identity`, also the inode and the exact time, which tell an entry from a new
/// one like it. `written` names the folders where temporary names come and go, whose times change.
fn describe(path: &Path, name: &str, identity: Option<&[String]>, lines: &mut Vec<String>) {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return;
    };
    let mut line = format!("{name} {:o} {}:{}", meta.mode(), meta.uid(), meta.gid());
    if let Some(written) = identity {
        line += &format!(" inode {}", meta.ino());
        if !written.iter().any(|w| w == name) {
            line += &format!(" at {}.{:09}", meta.mtime(), meta.mtime_nsec());
        }
    }
    if meta.is_symlink() {
        let to = fs::read_link(path).expect("read link");
        lines.push(format!("{line} -> {}", to.display()));
        return;
    }
    if meta.mtime() < SET_BY_A_CASE {
        line += &format!(" modified {}.{:09}", meta.mtime(), meta.mtime_nsec());
    }
    if platform::has_attribute(path, TAG) {
        line += " tagged";
    }
    if meta.is_file() {
        let bytes = with_access(path, meta.mode(), 0o400, || fs::read(path)).expect("read");
        // A program's bytes are compared by length and sum.
        if bytes.len() > 100 {
            let sum: u64 = bytes.iter().map(|&b| u64::from(b)).sum();
            line += &format!(" {} bytes, sum {sum}", bytes.len());
        } else {
            line += &format!(" {:?}", String::from_utf8_lossy(&bytes));
        }
    }
    lines.push(line);
    if meta.is_dir() {
        with_access(path, meta.mode(), 0o500, || {
            let mut names: Vec<String> = fs::read_dir(path)
                .expect("list")
                .map(|e| e.expect("entry").file_name().into_string().expect("UTF-8"))
                .collect();
            names.sort();
            for child in names {
                describe(
                    &path.join(&child),
                    &format!("{name}/{child}"),
                    identity,
                    lines,
                );
            }
        });
    }
}

/// A folder on a different file system from `dir`, so that no rename reaches it.
fn on_another_file_system(dir: &Path) -> TempDir {
    let device = |path: &Path| fs::metadata(path).ok().map(|m| m.dev());
    let candidate = [
        PathBuf::from("/dev/shm"),
        PathBuf::from(env!("CARGO_TARGET_TMPDIR")),
    ]
    .into_iter()
    .find(|path| device(path).is_some_and(|d| Some(d) != device(dir)))
    .expect("a second file system: neither /dev/shm nor the build folder is one");
    tempfile::Builder::new()
        .prefix("brolgac-other-")
        .tempdir_in(candidate)
        .expect("scratch dir on the other file system")
}

/// The folder `other/` stands for, on a different file system from `dir` where the system has a
/// known one.
///
/// macOS has none, so there it is on `volume`, which [`second_volume`] made and which must stay until
/// the folder is gone.
fn other_folder(dir: &Path, volume: Option<&platform::Volume>) -> ScratchDir {
    ScratchDir(match volume {
        Some(volume) => tempfile::tempdir_in(volume.path()).expect("a folder on the volume"),
        None => on_another_file_system(dir),
    })
}

/// The volume for [`other_folder`], on macOS.
fn second_volume() -> Option<platform::Volume> {
    platform::Volume::small("APFS")
}

/// What a run printed, and each case's tree before and after.
struct Run {
    output: std::process::Output,
    before: Vec<Snapshot>,
    after: Vec<Snapshot>,
}

/// One case's two folders, as [`describe`] reports them without and with identity.
struct Snapshot {
    shape: Vec<String>,
    identity: Vec<String>,
}

fn run(cases: &[Case], program: impl FnOnce(&Path) -> std::process::Output) -> Run {
    let volume = second_volume();
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let here = dir.0.path();
    let other = other_folder(here, volume.as_ref());
    let there = other.0.path();
    symlink(there, here.join("other")).expect("link to the other file system");
    let folders: Vec<(PathBuf, PathBuf)> = (0..cases.len())
        .map(|n| (here.join(format!("c{n}")), there.join(format!("c{n}"))))
        .collect();
    let mut calls = String::new();
    for (case, (near, far)) in cases.iter().zip(&folders) {
        fs::create_dir(near).expect("case dir");
        fs::create_dir(far).expect("case dir");
        build(case.tree, near, far);
        calls += &case.call;
        calls.push('\n');
    }
    fs::write(here.join("cases"), calls).expect("write cases");
    let snapshot = || -> Vec<Snapshot> {
        cases
            .iter()
            .zip(&folders)
            .map(|(case, (near, far))| {
                let written = written_folders(&case.call);
                let of = |identity: Option<&[String]>| {
                    let mut lines = Vec::new();
                    describe(near, ".", identity, &mut lines);
                    describe(far, "other", identity, &mut lines);
                    lines
                };
                Snapshot {
                    shape: of(None),
                    identity: of(Some(&written)),
                }
            })
            .collect()
    };
    let before = snapshot();
    let output = program(here);
    let after = snapshot();
    Run {
        output,
        before,
        after,
    }
}

/// The two folders of a case and the folder of the call's target, as [`describe`] names them.
fn written_folders(call: &str) -> Vec<String> {
    let target = call.split(' ').nth(2).expect("a target");
    let mut written = vec![".".to_owned(), "other".to_owned()];
    if let Some((parent, _)) = target.rsplit_once('/') {
        written.push(if parent == "other" || parent.starts_with("other/") {
            parent.to_owned()
        } else {
            format!("./{parent}")
        });
    }
    written
}

/// A fixture compiled for the JVM and natively, with the optimizer off and on.
struct Program {
    name: &'static str,
    classes: TempDir,
    executables: Vec<(&'static str, PathBuf)>,
    /// The `LC_ALL` every run gets, or the test's own locale.
    locale: Option<&'static str>,
}

impl Program {
    fn compile(name: &'static str) -> Self {
        let classes = TempDir::new().expect("temp dir");
        let source = fixtures_dir().join(format!("{name}.java"));
        run_tool(
            classes.path(),
            "javac",
            &[
                "-encoding",
                "utf-8",
                "-d",
                ".",
                source.to_str().expect("UTF-8 path"),
            ],
        );
        let mut binaries = stdlib_classes().to_vec();
        for entry in fs::read_dir(classes.path()).expect("classes") {
            let path = entry.expect("entry").path();
            if path.extension().is_some_and(|e| e == "class") {
                binaries.push(fs::read(path).expect("class file"));
            }
        }
        let executables = [
            ("unopt", OptConfig::disabled()),
            ("opt", OptConfig::all_enabled()),
        ]
        .into_iter()
        .map(|(label, config)| {
            let exe = classes.path().join(format!("{name}-{label}"));
            compile_program_to_executable_with_opts(
                &binaries,
                name,
                runtime_staticlib(),
                &exe,
                config,
            )
            .expect("brolgac compilation failed");
            (label, exe)
        })
        .collect();
        Self {
            name,
            classes,
            executables,
            locale: None,
        }
    }

    /// Runs under a locale whose file names are UTF-8, whatever the test runs under.
    fn with_utf8_file_names(mut self) -> Self {
        self.locale = Some("C.UTF-8");
        self
    }

    fn localized(&self, mut command: Command) -> Command {
        if let Some(locale) = self.locale {
            command.env("LC_ALL", locale);
        }
        command
    }

    fn on_the_jvm(&self, dir: &Path, umask: libc::mode_t) -> std::process::Output {
        let mut java = oracle::java();
        java.arg("-Dstdout.encoding=UTF-8")
            .arg("-cp")
            .arg(self.classes.path())
            .arg(self.name);
        let java = self.localized(java.into_command());
        let output = oracle::Java::wrap(under_umask(&java, umask))
            .current_dir(dir)
            .output()
            .expect("failed to run java");
        assert!(
            output.status.success(),
            "{}",
            String::from_utf8_lossy(&output.stderr)
        );
        output
    }

    fn natively(&self, exe: &Path, dir: &Path, umask: libc::mode_t) -> std::process::Output {
        under_umask(&self.localized(Command::new(exe)), umask)
            .current_dir(dir)
            .test_output(self.name)
    }
}

/// `command`, run by a shell that sets this umask first. The test runner rebuilds a command from
/// its program and arguments, so the umask travels as part of them.
fn under_umask(command: &Command, umask: libc::mode_t) -> Command {
    let mut shell = Command::new("sh");
    shell
        .arg("-c")
        .arg(format!("umask {umask:03o} && exec \"$@\""))
        .arg("sh")
        .arg(command.get_program())
        .args(command.get_args());
    for (name, value) in command.get_envs() {
        match value {
            Some(value) => shell.env(name, value),
            None => shell.env_remove(name),
        };
    }
    shell
}

const UMASK: libc::mode_t = 0o022;

fn check(program: &Program, cases: &[Case], umask: libc::mode_t) {
    let jvm = run(cases, |dir| program.on_the_jvm(dir, umask));
    for (label, exe) in &program.executables {
        let label = format!("{label}, umask {umask:03o}");
        let native = run(cases, |dir| program.natively(exe, dir, umask));
        assert_same_output(&label, &native.output, &jvm.output);

        let mut wrong = Vec::new();
        for (n, case) in cases.iter().enumerate() {
            let (ours, theirs) = (&native.after[n], &jvm.after[n]);
            let problem = match case.leaves {
                WhatTheJvmLeaves if ours.shape != theirs.shape => {
                    Some(("differs from the JVM", &theirs.shape, &ours.shape))
                }
                EverythingAsItWas if ours.identity != native.before[n].identity => Some((
                    "changed the tree",
                    &native.before[n].identity,
                    &ours.identity,
                )),
                EverythingAsItWas if theirs.shape == jvm.before[n].shape => Some((
                    "is listed as differing, but the JVM changes nothing",
                    &theirs.shape,
                    &ours.shape,
                )),
                _ => None,
            };
            if let Some((what, expected, actual)) = problem {
                wrong.push(format!(
                    "case {n} `{}` {what}\n  expected {expected:#?}\n  actual {actual:#?}",
                    case.call
                ));
            }
        }
        assert!(
            wrong.is_empty(),
            "{label}: {} cases\n{}",
            wrong.len(),
            wrong[..wrong.len().min(8)].join("\n")
        );
    }
}

/// Every pairing of a file, hard link, directory, link and missing path as source and target, with
/// every set of options.
#[test]
fn files_copy_and_move_match_openjdk() {
    check(&Program::compile("FilesCopyMove"), &matrix(), UMASK);
}

/// Permissions, two file systems, sources reached through the target and streams that fail. Where
/// the JVM loses the target on a failure, we keep it.
#[test]
fn files_copy_and_move_failures_keep_the_target() {
    check(&Program::compile("FilesCopyMove"), &failures(), UMASK);
}

/// `COPY_ATTRIBUTES` where the owner carries over and where it cannot, under umasks that leave
/// the group and others some access, none, and nobody any.
#[test]
fn files_copy_attributes_matches_openjdk() {
    let program = Program::compile("FilesCopyMove");
    for umask in [0o022, 0o077, 0o777] {
        check(&program, &attributes(), umask);
    }
}

const MORE: &[Make] = &[
    Dir("d"),
    Link("dangling", "nowhere"),
    Dir("readonly"),
    Mode("readonly", 0o555),
    File("unreadable", "U"),
    Mode("unreadable", 0),
    Dir("times"),
    File("times/nanos", ""),
    Modified("times/nanos", 981_173_106, 123_456_789),
    File("times/whole", ""),
    Modified("times/whole", 981_173_106, 0),
    File("times/tenth", ""),
    Modified("times/tenth", 981_173_106, 100_000_000),
    File("times/micro", ""),
    Modified("times/micro", 981_173_106, 1_000),
    File("times/epoch", ""),
    Modified("times/epoch", 0, 0),
    File("times/before", ""),
    Modified("times/before", -1, 999_999_999),
    File("times/old", ""),
    Modified("times/old", -2_166_000_000, 250_000_000),
    File("times/millisecond", ""),
    Modified("times/millisecond", -2, 998_500_000),
    File("times/later", ""),
    Modified("times/later", 7_258_118_400, 0),
    Link("times/link", "nanos"),
    Dir("w"),
    Dir("w/a"),
    Dir("w/a/b"),
    Dir("w/c"),
    File("w/a/f", "1"),
    File("w/a/b/g", "2"),
    Link("w/a/lf", "f"),
    Link("w/a/b/up", ".."),
    Link("w/c/toa", "../a"),
    Link("w/c/dangling", "nowhere"),
    Dir("self"),
    Link("self/me", "."),
    Link("circle", "circle"),
    Dir("holder"),
    Link("holder/circle", "circle"),
    Dir("beneath"),
    File("beneath/file", ""),
    Link("beneath/under", "file/child"),
    Dir("denied"),
    Dir("denied/open"),
    Dir("denied/locked"),
    File("denied/locked/f", ""),
    Mode("denied/locked", 0),
    Dir("unsearchable"),
    File("unsearchable/f", ""),
    Mode("unsearchable", 0o600),
];

/// `text` with every temporary name's random number replaced.
fn without_random_numbers(text: &str) -> String {
    let mut out = String::new();
    let mut digits = String::new();
    for c in text.chars().chain(['\0']) {
        if c.is_ascii_digit() {
            digits.push(c);
            continue;
        }
        out += if digits.len() >= 12 { "N" } else { &digits };
        digits.clear();
        out.push(c);
    }
    out.pop();
    out
}

/// Creating files and temporary files, with the permissions they get, then times, walks, lines and
/// copies to and from streams.
#[test]
fn files_create_walk_and_lines_match_openjdk() {
    let program = Program::compile("FilesMore");
    let shows_later_changes = on_linux(
        "Linux only: a folder that changes after a walk returned it shows the change there",
    );
    let run = |launch: &dyn Fn(&Path) -> std::process::Output| {
        let dir = ScratchDir(TempDir::new().expect("scratch dir"));
        build(MORE, dir.0.path(), dir.0.path());
        let mut output = launch(dir.0.path());
        if !shows_later_changes {
            let text = String::from_utf8(output.stdout).expect("UTF-8 output");
            let lines = text.split_inclusive('\n');
            let lines = lines.filter(|line| !line.starts_with("walk skips what has gone "));
            output.stdout = lines.collect::<String>().into_bytes();
        }
        let mut tree = Vec::new();
        describe(dir.0.path(), ".", None, &mut tree);
        let mut tree: Vec<String> = tree.iter().map(|l| without_random_numbers(l)).collect();
        tree.sort();
        (output, tree)
    };
    let (jvm, jvm_tree) = run(&|dir| program.on_the_jvm(dir, UMASK));
    for (label, exe) in &program.executables {
        let (native, tree) = run(&|dir| program.natively(exe, dir, UMASK));
        assert_same_output(label, &native, &jvm);
        assert_eq!(tree, jvm_tree, "{label}: files left behind");
    }
}

/// Folders of links, loops and entries that cannot be read, to walk.
const WALK: &[Make] = &[
    Dir("w"),
    Dir("w/a"),
    Dir("w/a/b"),
    Dir("w/c"),
    File("w/a/f", "1"),
    File("w/a/b/g", "22"),
    Link("w/a/lf", "f"),
    Link("w/a/b/up", ".."),
    Link("w/c/toa", "../a"),
    Link("w/c/dangling", "nowhere"),
    Dir("w/self"),
    Link("w/self/me", "."),
    Link("circle", "circle"),
    Link("loop", "loop2"),
    Link("loop2", "loop"),
    Dir("w/denied"),
    Dir("w/denied/open"),
    Dir("w/denied/locked"),
    File("w/denied/locked/f", ""),
    Link("w/denied/tolocked", "locked"),
    Mode("w/denied/locked", 0),
    Dir("w/unsearchable"),
    File("w/unsearchable/f", ""),
    Mode("w/unsearchable", 0o600),
    File("w/noread", "x"),
    Mode("w/noread", 0),
    Dir("special"),
    Fifo("special/pipe"),
    File("special/plain", "p"),
    Dir("flat"),
    Dir("flat/d1"),
    Dir("flat/d2"),
    File("flat/d1/a", ""),
    File("flat/d1/b", ""),
    File("flat/d2/a", ""),
    File("flat/d2/b", ""),
    File("flat/f1", "1"),
    File("flat/f2", "2"),
    Link("flat/l1", "f1"),
    Dir("v"),
    Dir("v/d1"),
    File("v/f1", "1"),
    File("v/f2", "2"),
    File("v/f3", "3"),
    File("v/d1/x", ""),
    Dir("v2"),
    Dir("v2/d1"),
    Dir("v2/d2"),
    Dir("v2/d3"),
    Dir("v2/d4"),
    Dir("v2/d5"),
    File("v2/d1/x", ""),
    File("v2/d2/x", ""),
    File("v2/d3/x", ""),
    File("v2/d4/x", ""),
    File("v2/d5/x", ""),
    Dir("v3"),
    Dir("v3/sw"),
    File("v3/sw/in", ""),
    File("v3/g1", "1"),
    File("v3/g2", ""),
    Dir("v4"),
    File("v4/h1", ""),
    File("v4/h2", ""),
    File("v4/h3", ""),
    Dir("keep"),
    File("keep/precious", "gold"),
    Dir("del"),
    Dir("del/sub"),
    File("del/a", ""),
    File("del/sub/b", ""),
    Link("del/tokeep", "../keep"),
    Link("del/sub/tofile", "../../keep/precious"),
    Dir("t"),
    Dir("closed"),
    Dir("closed/inner"),
    File("closed/inner/f", ""),
    Link("t/lnk", "../closed/inner"),
    Mode("closed", 0),
    Dir("outside"),
    File("outside/victim", "v"),
    Dir("fdel"),
    Dir("fdel/sub"),
    File("fdel/a", ""),
    File("fdel/sub/b", ""),
    Link("fdel/toout", "../outside"),
    Link("fdel/sub/tofile", "../../keep/precious"),
];

/// Files of every kind and mode, to ask about and to change.
const PERMISSIONS: &[Make] = &[
    File("f", "hello"),
    Mode("f", 0o640),
    Modified("f", 981_173_106, 123_456_789),
    HardLink("hf", "f"),
    Dir("d"),
    Mode("d", 0o750),
    Link("lf", "f"),
    Link("ld", "d"),
    Link("dangling", "nowhere"),
    Link("circle", "circle"),
    File("unreadable", "U"),
    Mode("unreadable", 0),
    Dir("locked"),
    File("locked/f", ""),
    Mode("locked", 0),
    Dir("empty"),
    Fifo("pipe"),
    Mode("pipe", 0o600),
    File("old", "o"),
    Modified("old", -100, 500_000_000),
    File("readonly", "r"),
    Mode("readonly", 0o444),
    File("exec", "e"),
    Mode("exec", 0o755),
    File("noexec", "n"),
    Mode("noexec", 0o644),
    File("ownwrite", "w"),
    Mode("ownwrite", 0o200),
    File("setuid", "s"),
    Mode("setuid", 0o4755),
    Dir("sticky"),
    Mode("sticky", 0o1777),
];

/// Links and the folders to make them in, one of the folders on another file system.
const LINKS: &[Make] = &[
    File("f", "hello"),
    Mode("f", 0o640),
    HardLink("hf", "f"),
    Dir("d"),
    Mode("d", 0o750),
    Link("lf", "f"),
    Link("ld", "d"),
    Link("dangling", "nowhere"),
    Link("circle", "circle"),
    File("g", "G"),
    File("unreadable", "U"),
    Mode("unreadable", 0),
    Dir("locked"),
    File("locked/f", ""),
    Mode("locked", 0),
    Dir("empty"),
    Fifo("pipe"),
    Mode("pipe", 0o600),
    Dir("readonly"),
    Mode("readonly", 0o555),
    File("other/f", "O"),
    Link("other/lf", "f"),
    Dir("other/d"),
];

/// Runs `name` on the JVM and natively, each in a folder built from `tree`, under every umask, and
/// requires the same output and the same tree afterwards.
fn fixture_matches_openjdk(name: &'static str, tree: &'static [Make], umasks: &[libc::mode_t]) {
    program_matches_openjdk(&Program::compile(name), tree, umasks);
}

fn program_matches_openjdk(program: &Program, tree: &'static [Make], umasks: &[libc::mode_t]) {
    program_matches_openjdk_in(program, tree, umasks, &|text| text);
}

/// [`program_matches_openjdk`] in the part of each standard output that `compared` gives.
fn program_matches_openjdk_in(
    program: &Program,
    tree: &'static [Make],
    umasks: &[libc::mode_t],
    compared: &dyn Fn(String) -> String,
) {
    let run = |umask: libc::mode_t,
               launch: &dyn Fn(&Path, libc::mode_t) -> std::process::Output| {
        let volume = second_volume();
        let dir = ScratchDir(TempDir::new().expect("scratch dir"));
        let other = other_folder(dir.0.path(), volume.as_ref());
        symlink(other.0.path(), dir.0.path().join("other")).expect("link to the other file system");
        build(tree, dir.0.path(), other.0.path());
        let mut output = launch(dir.0.path(), umask);
        let text = String::from_utf8(output.stdout).expect("UTF-8 output");
        output.stdout = compared(text).into_bytes();
        let mut lines = Vec::new();
        describe(dir.0.path(), ".", None, &mut lines);
        describe(other.0.path(), "other", None, &mut lines);
        // The link to the other file system names a folder that differs from run to run.
        lines.retain(|line| !line.starts_with("./other "));
        let mut lines: Vec<String> = lines.iter().map(|l| without_random_numbers(l)).collect();
        lines.sort();
        (output, lines)
    };
    for &umask in umasks {
        let (jvm, jvm_tree) = run(umask, &|dir, umask| program.on_the_jvm(dir, umask));
        for (label, exe) in &program.executables {
            let (native, native_tree) = run(umask, &|dir, umask| program.natively(exe, dir, umask));
            let label = format!("{label}, umask {umask:03o}");
            assert_same_output(&label, &native, &jvm);
            assert_eq!(native_tree, jvm_tree, "{label}: the tree left behind");
        }
    }
}

/// `walkFileTree` and `Files.find`: every result at every callback, links followed and not,
/// loops, entries that cannot be read and entries that change during the walk.
#[test]
fn files_walk_file_tree_and_find_match_openjdk() {
    fixture_matches_openjdk("FilesWalkTree", WALK, &[UMASK]);
}

/// What `walk`, `find` and `walkFileTree` say when the tree changes under them, and when an opened
/// folder cannot be read.
#[test]
fn walks_of_a_changing_tree_match_openjdk() {
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = preload_library(tools.0.path(), "fail_reads");
    let preload = library.to_str().expect("UTF-8 path");
    let asan = asan_options_with_preload();
    let mut envs = vec![
        ("LD_PRELOAD", preload),
        ("ASAN_OPTIONS", &asan),
        ("FAIL_READDIR", "fails-to-read"),
    ];
    if on_linux(
        "Linux only: a folder that changes before its entries are read shows the change there",
    ) {
        envs.push(("SHOWS_LATER_CHANGES", "1"));
    }
    crate::assert_fixture_parity_all_modes("FilesWalkGone", &envs);
}

/// `ASAN_OPTIONS` for a program with a preloaded library. An ASan build checks that its runtime
/// loads first, which such a library breaks.
fn asan_options_with_preload() -> String {
    match std::env::var("ASAN_OPTIONS") {
        Ok(options) => format!("{options}:verify_asan_link_order=0"),
        Err(_) => "verify_asan_link_order=0".to_owned(),
    }
}

/// Attributes, views, the string form of both, time stamps and owners.
#[test]
fn files_attributes_match_openjdk() {
    let every_time_matches = on_linux(
        "Linux only: a time one nanosecond before 1970 or before 1677 reads back as on the JVM",
    );
    let compared = |text: String| {
        if every_time_matches {
            return text;
        }
        // The JVM on macOS stores the current time for the first (`FileDifferences548` has what we
        // store), and gives the start of the range, which the second becomes, in microseconds.
        text.split_inclusive('\n')
            .filter(|line| {
                !line.starts_with("set 1969-12-31T23:59:59.999999999Z ")
                    && !line.starts_with("negative 1969-12-31T23:59:59.999999999Z ")
            })
            .collect::<String>()
            .replace(
                "1677-09-21T00:12:43.145224192Z",
                "1677-09-21T00:12:43.145224Z",
            )
    };
    let program = Program::compile("FilesAttributes");
    program_matches_openjdk_in(&program, PERMISSIONS, &[UMASK], &compared);
}

/// Permissions, access checks, and initial attributes of created files and folders, under umasks
/// that leave the group and others some access, none, and write access too.
#[test]
fn files_permissions_match_openjdk() {
    fixture_matches_openjdk("FilesPermissions", PERMISSIONS, &[0o022, 0o077, 0o002]);
}

/// Symbolic and hard links, `isSameFile` and `isHidden`.
#[test]
fn files_links_match_openjdk() {
    fixture_matches_openjdk("FilesLinks", LINKS, &[UMASK]);
}

/// A program with its output piped, which a watchdog kills when the deadline passes. The
/// deadline runs from the start through every read and wait, so a program that hangs or ignores
/// a signal fails the test instead of stopping it.
struct Supervised {
    child: std::process::Child,
    output: std::io::BufReader<std::process::ChildStdout>,
    stop_watchdog: Option<std::sync::mpsc::Sender<()>>,
    watchdog: Option<std::thread::JoinHandle<bool>>,
}

impl Supervised {
    fn start(command: &mut Command, deadline: Duration) -> Self {
        let mut child = crate::common::dies_with_test(command)
            .stdout(std::process::Stdio::piped())
            .spawn()
            .expect("start the program");
        let output = std::io::BufReader::new(child.stdout.take().expect("piped output"));
        let pid = libc::pid_t::try_from(child.id()).expect("a pid");
        let (stop_watchdog, stopped) = std::sync::mpsc::channel::<()>();
        let watchdog = std::thread::spawn(move || {
            let overdue =
                stopped.recv_timeout(deadline) == Err(std::sync::mpsc::RecvTimeoutError::Timeout);
            if overdue {
                // SAFETY: The child is reaped only after this thread has been joined.
                unsafe { libc::kill(pid, libc::SIGKILL) };
            }
            overdue
        });
        Self {
            child,
            output,
            stop_watchdog: Some(stop_watchdog),
            watchdog: Some(watchdog),
        }
    }

    /// Starts `exe` with `args` and waits for its first line, which says it is about to begin.
    fn start_ready(exe: &Path, args: &[&std::ffi::OsStr], deadline: Duration) -> Self {
        Self::start_ready_with(exe, args, deadline, &[], None)
    }

    /// [`Self::start_ready`] with `envs` set and, when given, a library loaded first.
    fn start_ready_with(
        exe: &Path,
        args: &[&std::ffi::OsStr],
        deadline: Duration,
        envs: &[(&str, &str)],
        preload: Option<&Path>,
    ) -> Self {
        let mut command = Command::new(exe);
        command.args(args).envs(envs.iter().copied());
        if let Some(library) = preload {
            command
                .env("LD_PRELOAD", library)
                .env("ASAN_OPTIONS", asan_options_with_preload());
        }
        let mut program = Self::start(&mut command, deadline);
        assert_eq!(program.line(), "ready", "{args:?}");
        program
    }

    /// The next line of output, or an empty string at its end.
    fn line(&mut self) -> String {
        use std::io::BufRead;

        let mut line = String::new();
        self.output.read_line(&mut line).expect("read a line");
        line.trim_end().to_owned()
    }

    /// Whether the program has exited, without reaping it.
    fn has_exited(&self) -> bool {
        let pid = libc::id_t::try_from(self.child.id()).expect("a pid");
        // SAFETY: An all-zero `siginfo_t` is a valid value, and `waitid` writes only to it.
        let mut info: libc::siginfo_t = unsafe { std::mem::zeroed() };
        // SAFETY: `WNOWAIT` leaves the child unreaped, and `WNOHANG` returns at once.
        let rc = unsafe {
            libc::waitid(
                libc::P_PID,
                pid,
                &mut info,
                libc::WEXITED | libc::WNOHANG | libc::WNOWAIT,
            )
        };
        assert_eq!(rc, 0, "{}", std::io::Error::last_os_error());
        // SAFETY: `waitid` filled `info`, and `si_pid` is zero until the child has exited.
        unsafe { info.si_pid() != 0 }
    }

    fn rest(&mut self) -> Vec<String> {
        std::iter::from_fn(|| Some(self.line()))
            .take_while(|line| !line.is_empty())
            .collect()
    }

    fn signal(&self, signal: libc::c_int) {
        let pid = libc::pid_t::try_from(self.child.id()).expect("a pid");
        // SAFETY: The child is not reaped until `finish`.
        assert_eq!(unsafe { libc::kill(pid, signal) }, 0);
    }

    /// Waits for the program to exit and reaps it. Returns its status, and whether the watchdog
    /// had to kill it.
    fn finish(mut self) -> (std::process::ExitStatus, bool) {
        let pid = libc::id_t::try_from(self.child.id()).expect("a pid");
        loop {
            // SAFETY: An all-zero `siginfo_t` is a valid value, and `waitid` writes only to it.
            let mut info: libc::siginfo_t = unsafe { std::mem::zeroed() };
            // SAFETY: `WNOWAIT` leaves the child unreaped, so the watchdog's pid stays its own.
            let rc =
                unsafe { libc::waitid(libc::P_PID, pid, &mut info, libc::WEXITED | libc::WNOWAIT) };
            if rc == 0 {
                break;
            }
            assert_eq!(
                std::io::Error::last_os_error().kind(),
                std::io::ErrorKind::Interrupted
            );
        }
        self.stop_watchdog.take();
        let overdue = self
            .watchdog
            .take()
            .expect("a watchdog")
            .join()
            .expect("watchdog");
        (self.child.wait().expect("reap the program"), overdue)
    }
}

impl Drop for Supervised {
    fn drop(&mut self) {
        if let Some(watchdog) = self.watchdog.take() {
            let _ = self.child.kill();
            self.stop_watchdog.take();
            let _ = watchdog.join();
            let _ = self.child.wait();
        }
    }
}

const PROGRAM_DEADLINE: Duration = Duration::from_secs(30);

/// A program that never prints, and one that ignores what it is told, both end at the deadline.
#[test]
fn a_program_that_hangs_is_stopped_at_its_deadline() {
    let started = std::time::Instant::now();
    let mut command = Command::new("sh");
    command.args(["-c", "exec sleep 1000"]);
    let mut silent = Supervised::start(&mut command, Duration::from_millis(300));
    assert_eq!(silent.line(), "", "no output before the kill");
    let (status, overdue) = silent.finish();
    assert!(overdue && !status.success());

    let mut command = Command::new("sh");
    command.args(["-c", "trap '' TERM; echo ready; while :; do sleep 1; done"]);
    let mut stubborn = Supervised::start(&mut command, Duration::from_secs(15));
    assert_eq!(stubborn.line(), "ready");
    stubborn.signal(libc::SIGTERM);
    let (status, overdue) = stubborn.finish();
    assert!(overdue && !status.success());
    assert!(started.elapsed() < Duration::from_secs(60));
}

/// The names in `dir`, sorted.
fn names(dir: &Path) -> Vec<String> {
    let mut names: Vec<String> = fs::read_dir(dir)
        .expect("list the folder")
        .map(|e| e.expect("entry").file_name().to_string_lossy().into_owned())
        .collect();
    names.sort();
    names
}

/// A signal that stops the program while it replaces a target must not leave the target under a
/// temporary name, whichever of the three signals it is and whether the program has a hook.
/// The program stops at a different point in its loop each time.
#[test]
fn a_signal_does_not_strand_the_target_under_a_temporary_name() {
    let program = Program::compile("FilesMoveRaces");
    let signals = [
        (libc::SIGTERM, 40u64),
        (libc::SIGINT, 10),
        (libc::SIGHUP, 10),
    ];
    let volume = second_volume();
    for (label, exe) in &program.executables {
        for (mode, hook) in [("swap", false), ("swap-hook", true), ("swap-across", false)] {
            for (signal, trials) in signals {
                for trial in 0..trials {
                    let what = format!("{label}, {mode}, signal {signal}, trial {trial}");
                    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
                    let other = other_folder(dir.0.path(), volume.as_ref());
                    let mut args = vec![mode.as_ref(), dir.0.path().as_os_str()];
                    if mode == "swap-across" {
                        args.push(other.0.path().as_os_str());
                    }
                    let mut command = Command::new(exe);
                    command.args(&args);
                    // SAFETY: `signal` is async-signal-safe. The test sends these signals to
                    // the child, which must not inherit an ignored disposition from its runner.
                    unsafe {
                        command.pre_exec(|| {
                            for signal in [libc::SIGTERM, libc::SIGINT, libc::SIGHUP] {
                                if libc::signal(signal, libc::SIG_DFL) == libc::SIG_ERR {
                                    return Err(std::io::Error::last_os_error());
                                }
                            }
                            Ok(())
                        });
                    }
                    let mut program = Supervised::start(&mut command, PROGRAM_DEADLINE);
                    assert_eq!(program.line(), "ready", "{args:?}");
                    std::thread::sleep(Duration::from_micros(200 + trial * 137 % 1000));
                    program.signal(signal);
                    let said = program.rest();
                    let (status, overdue) = program.finish();
                    assert!(!overdue, "{what}: the program ignored the signal");
                    assert_eq!(status.code(), Some(128 + signal), "{what}");
                    if hook {
                        assert_eq!(said, ["target present"], "{what}");
                    }
                    let in_dir = names(dir.0.path());
                    if mode == "swap-across" {
                        // The copy a signal cut short may stay beside the target, as a partial
                        // file under a temporary name. The old target may not.
                        assert!(in_dir.iter().all(|n| n == "s"), "{what}: {in_dir:?}");
                        let there = names(other.0.path());
                        assert!(there.iter().any(|n| n == "t"), "{what}: {there:?}");
                        let content = fs::read(other.0.path().join("t")).expect("the target");
                        assert!(
                            content == b"old" || content == b"new",
                            "{what}: {content:?}"
                        );
                    } else {
                        assert!(
                            in_dir.iter().any(|n| n == "t")
                                && in_dir.iter().all(|n| n == "t" || n == "s"),
                            "{what}: the folder holds {in_dir:?}"
                        );
                    }
                }
            }
        }
    }
}

/// A copy from a stream that replaces a file keeps the old one when the new one cannot be written
/// whole, here for a file size limit, and when a signal ends the program while it waits for the
/// stream. What a signal cuts short may stay beside the target under a temporary name.
#[test]
fn a_copy_from_a_stream_cut_short_keeps_the_old_target() {
    let program = Program::compile("FilesMoveRaces");
    for (label, exe) in &program.executables {
        let dir = ScratchDir(TempDir::new().expect("scratch dir"));
        let (source, target) = (dir.0.path().join("source"), dir.0.path().join("target"));
        let args = ["stream".as_ref(), source.as_os_str(), target.as_os_str()];
        fs::write(&source, [1; 200_000]).expect("source");
        fs::write(&target, "OLD").expect("target");
        let mut command = Command::new(exe);
        command.args(args);
        // SAFETY: `setrlimit` is async-signal-safe and reads only `limit`.
        unsafe {
            command.pre_exec(|| {
                let limit = libc::rlimit {
                    rlim_cur: 65536,
                    rlim_max: 65536,
                };
                if libc::setrlimit(libc::RLIMIT_FSIZE, &limit) != 0 {
                    return Err(std::io::Error::last_os_error());
                }
                Ok(())
            });
        }
        let output = command.output().expect("run the copy");
        let said = String::from_utf8_lossy(&output.stderr);
        assert_eq!(output.status.code(), Some(1), "{label}: {said}");
        assert!(said.contains("File too large"), "{label}: {said}");
        assert_eq!(names(dir.0.path()), ["source", "target"], "{label}");
        assert_eq!(fs::read(&target).expect("target"), b"OLD", "{label}");

        for signal in [libc::SIGTERM, libc::SIGINT, libc::SIGHUP] {
            let what = format!("{label}, signal {signal}");
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let (source, target) = (dir.0.path().join("source"), dir.0.path().join("target"));
            let name = std::ffi::CString::new(source.as_os_str().as_encoded_bytes()).expect("path");
            // SAFETY: `name` is a NUL-terminated path.
            let rc = unsafe { libc::mkfifo(name.as_ptr(), 0o666) };
            assert_eq!(rc, 0, "mkfifo: {}", std::io::Error::last_os_error());
            fs::write(&target, "OLD").expect("target");
            let mut command = Command::new(exe);
            command.args(["stream".as_ref(), source.as_os_str(), target.as_os_str()]);
            // SAFETY: `signal` is async-signal-safe. The child must not inherit an ignored
            // disposition from the test runner.
            unsafe {
                command.pre_exec(move || {
                    if libc::signal(signal, libc::SIG_DFL) == libc::SIG_ERR {
                        return Err(std::io::Error::last_os_error());
                    }
                    Ok(())
                });
            }
            let mut program = Supervised::start(&mut command, PROGRAM_DEADLINE);
            assert_eq!(program.line(), "ready", "{what}");
            // Both ends stay open, so the stream has not ended when the signal arrives.
            let mut feed = fs::OpenOptions::new()
                .read(true)
                .write(true)
                .open(&source)
                .expect("open the pipe");
            std::io::Write::write_all(&mut feed, b"PART").expect("feed the stream");
            let started = std::time::Instant::now();
            let copy = loop {
                let written = names(dir.0.path())
                    .into_iter()
                    .find(|n| n.starts_with(".brolga-tmp-"))
                    .map(|n| dir.0.path().join(n));
                if let Some(copy) = written
                    && fs::read(&copy).expect("the unfinished copy") == b"PART"
                {
                    break copy;
                }
                assert!(started.elapsed() < Duration::from_secs(60), "{what}");
                std::thread::sleep(Duration::from_millis(1));
            };
            assert_eq!(fs::read(&target).expect("target"), b"OLD", "{what}");
            program.signal(signal);
            let (status, overdue) = program.finish();
            assert!(!overdue, "{what}: the program ignored the signal");
            assert_eq!(status.code(), Some(128 + signal), "{what}");
            assert_eq!(fs::read(&target).expect("target"), b"OLD", "{what}");
            assert_eq!(
                fs::read(&copy).expect("the unfinished copy"),
                b"PART",
                "{what}"
            );
        }
    }
}

const SIZE: u64 = 128 << 20;

/// A source with its first and last bytes marked and a mode that is not the default.
fn marked_source(path: &Path) {
    use std::io::{Seek, SeekFrom, Write};

    let mut file = fs::File::create(path).expect("source");
    file.set_len(SIZE).expect("size");
    file.write_all(b"FIRSTFIR").expect("first bytes");
    file.seek(SeekFrom::Start(SIZE - 8)).expect("seek");
    file.write_all(b"LASTLAST").expect("last bytes");
    fs::set_permissions(path, fs::Permissions::from_mode(0o640)).expect("mode");
}

/// Whether `path` is a complete copy of what [`marked_source`] makes.
fn is_marked_copy(path: &Path) -> bool {
    use std::io::{Read, Seek, SeekFrom};

    let meta = fs::metadata(path).expect("the copy");
    let mut file = fs::File::open(path).expect("open the copy");
    let (mut first, mut last) = ([0u8; 8], [0u8; 8]);
    file.read_exact(&mut first).expect("first bytes");
    file.seek(SeekFrom::Start(SIZE - 8)).expect("seek");
    file.read_exact(&mut last).expect("last bytes");
    meta.len() == SIZE
        && meta.mode() & 0o7777 == 0o640
        && &first == b"FIRSTFIR"
        && &last == b"LASTLAST"
}

/// What stands at a target before a move replaces it.
#[derive(Clone, Copy, Debug)]
enum Target {
    Absent,
    File,
    /// A directory that cannot be listed and holds a file, so only removing it shows that.
    UnlistableDirectory,
}

/// When another process saves a file over the source of a move to another file system.
#[derive(Clone, Copy, Debug)]
enum Save {
    Never,
    /// Once the copy has begun and before the move takes the source away.
    BeforeTheSourceIsTaken,
    /// Once the move has set the source aside to look at it.
    AfterTheSourceIsTaken,
}

/// A file that another process saves over the source of a move to another file system, while the
/// move copies it, is not removed. The move says so. A new target keeps the copy. An old target
/// stays as it was, and the copy waits beside it under the name the failure gives. A file saved
/// once the source is set aside is not the move's, so it stays and the move goes on.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails or holds Linux's `renameat2` and `statx`"
)]
fn a_move_across_file_systems_leaves_a_file_saved_over_its_source() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    let signal = tools.0.path().join("signal");
    let signal_name = signal.to_str().expect("UTF-8 signal path");
    let (source, saved) = (other.0.path().join("source"), other.0.path().join("saved"));
    let target = dir.0.path().join("target");
    // Moves a fresh source, with `save` ordered by the preloaded library, and returns what the
    // program printed after `ready` and the inode of the old target.
    let move_it = |exe: &Path, kind: Target, save: Save, what: &str| {
        marked_source(&source);
        for entry in fs::read_dir(dir.0.path()).expect("list the target folder") {
            let path = entry.expect("entry").path();
            if fs::symlink_metadata(&path).expect("entry kind").is_dir() {
                fs::set_permissions(&path, fs::Permissions::from_mode(0o700)).expect("unlock");
                fs::remove_dir_all(&path).expect("remove the old directory");
            } else {
                fs::remove_file(&path).expect("remove the old file");
            }
        }
        match kind {
            Target::Absent => {}
            Target::File => fs::write(&target, "OLD-TARGET").expect("old target"),
            Target::UnlistableDirectory => {
                fs::create_dir(&target).expect("old directory");
                fs::write(target.join("x"), "OLD-X").expect("file inside");
                fs::set_permissions(&target, fs::Permissions::from_mode(0o300)).expect("lock");
            }
        }
        let old_inode = fs::symlink_metadata(&target).ok().map(|m| m.ino());
        let mut args = vec!["across".as_ref(), source.as_os_str(), target.as_os_str()];
        if !matches!(kind, Target::Absent) {
            args.push("REPLACE_EXISTING".as_ref());
        }
        let hold = match save {
            Save::Never => None,
            Save::BeforeTheSourceIsTaken => Some("WAIT_RENAMEAT2_READY"),
            Save::AfterTheSourceIsTaken => Some("WAIT_RENAMEAT2_DONE"),
        };
        let envs: Vec<(&str, &str)> = hold
            .map(|hold| [("WAIT_RENAMEAT2_SOURCE", "source"), (hold, signal_name)])
            .into_iter()
            .flatten()
            .collect();
        let mut program = Supervised::start_ready_with(
            exe,
            &args,
            Duration::from_secs(180),
            &envs,
            hold.map(|_| library.as_path()),
        );
        let its_turn = || match save {
            Save::Never => true,
            Save::BeforeTheSourceIsTaken => fs::read_dir(dir.0.path())
                .expect("list the target folder")
                .any(|e| {
                    e.expect("entry")
                        .metadata()
                        .is_ok_and(|m| m.len() >= 1 << 20)
                }),
            Save::AfterTheSourceIsTaken => !source.exists(),
        };
        let started = std::time::Instant::now();
        while !its_turn() {
            assert!(
                !program.has_exited(),
                "{what}: the move ended before the save"
            );
            assert!(
                started.elapsed() < Duration::from_secs(60),
                "{what}: the move did not come as far as the save"
            );
            std::thread::sleep(Duration::from_micros(200));
        }
        if hold.is_some() {
            fs::write(&saved, "SAVED").expect("write the saved file");
            fs::rename(&saved, &source).expect("save over the source");
            fs::write(&signal, "saved").expect("signal that the file is saved");
        }
        let said = program.rest();
        let (status, overdue) = program.finish();
        assert!(status.success() && !overdue, "{what}");
        if hold.is_some() {
            fs::remove_file(&signal).expect("remove the signal");
        }
        (said, old_inode)
    };
    let in_order = |first: &str, second: &Path| {
        let second = second.file_name().expect("a name").to_string_lossy();
        let mut both = vec![first.to_owned(), second.into_owned()];
        both.sort();
        both
    };
    // The old directory, at `path`, is the one the move found, with its mode and its contents.
    let is_old_directory = |path: &Path, old_inode: Option<u64>, what: &str| {
        let now = fs::symlink_metadata(path).expect("old directory");
        assert_eq!(Some(now.ino()), old_inode, "{what}");
        assert_eq!(now.mode() & 0o7777, 0o300, "{what}");
        assert_eq!(
            fs::read_to_string(path.join("x")).expect("old contents"),
            "OLD-X",
            "{what}"
        );
        fs::set_permissions(path, fs::Permissions::from_mode(0o700)).expect("unlock");
        assert_eq!(names(path), ["x"], "{what}");
    };
    let saved_file_stays = |what: &str| {
        assert_eq!(
            fs::read_to_string(&source).expect("the saved file stays"),
            "SAVED",
            "{what}"
        );
    };
    for (label, exe) in &program.executables {
        for kind in [Target::Absent, Target::File, Target::UnlistableDirectory] {
            let what = format!("{label}, {kind:?}, no save");
            if !matches!(kind, Target::UnlistableDirectory) {
                assert_eq!(
                    move_it(exe, kind, Save::Never, &what).0,
                    ["moved"],
                    "{what}"
                );
                assert!(
                    names(other.0.path()).is_empty(),
                    "{what}: the source stays after a plain move"
                );
                assert!(is_marked_copy(&target), "{what}");
            }

            let what = format!("{label}, {kind:?}, saved before the source is taken");
            let (said, old_inode) = move_it(exe, kind, Save::BeforeTheSourceIsTaken, &what);
            saved_file_stays(&what);
            assert_eq!(names(other.0.path()), ["source"], "{what}");
            let [threw] = said.as_slice() else {
                panic!("{what}: printed {said:?}")
            };
            let reason = threw.strip_prefix("threw ").expect("a reason");
            if matches!(kind, Target::Absent) {
                assert_eq!(
                    reason,
                    "was replaced during the move, so it was left in place; the copy is at the target",
                    "{what}"
                );
                assert_eq!(names(dir.0.path()), ["target"], "{what}");
                assert!(is_marked_copy(&target), "{what}");
            } else {
                let prefix = "was replaced during the move, so it was left in place; the old target is back and a complete copy is at ";
                let kept = PathBuf::from(
                    reason
                        .strip_prefix(prefix)
                        .unwrap_or_else(|| panic!("{what}: {reason}")),
                );
                assert_eq!(kept.parent(), Some(dir.0.path()), "{what}");
                assert_eq!(names(dir.0.path()), in_order("target", &kept), "{what}");
                assert!(is_marked_copy(&kept), "{what}");
                if matches!(kind, Target::File) {
                    let now = fs::symlink_metadata(&target).expect("old target").ino();
                    assert_eq!(Some(now), old_inode, "{what}");
                    assert_eq!(
                        fs::read_to_string(&target).expect("old contents"),
                        "OLD-TARGET",
                        "{what}"
                    );
                } else {
                    is_old_directory(&target, old_inode, &what);
                }
            }

            let what = format!("{label}, {kind:?}, saved after the source is taken");
            let (said, old_inode) = move_it(exe, kind, Save::AfterTheSourceIsTaken, &what);
            saved_file_stays(&what);
            assert!(is_marked_copy(&target), "{what}");
            if !matches!(kind, Target::UnlistableDirectory) {
                assert_eq!(said, ["moved"], "{what}");
                assert_eq!(names(other.0.path()), ["source"], "{what}");
                assert_eq!(names(dir.0.path()), ["target"], "{what}");
                continue;
            }
            // The old directory cannot be removed, and the source cannot go back to its name.
            assert_eq!(said.len(), 5, "{what}: {said:?}");
            assert_eq!(said[0], "threw null", "{what}");
            let set_aside = |original: &Path| {
                let at = said[1..]
                    .chunks(2)
                    .find(|pair| {
                        pair[1]
                            .strip_prefix("suppressed-other ")
                            .expect("other tag")
                            == original.to_str().expect("UTF-8 path")
                    })
                    .unwrap_or_else(|| panic!("{what}: {original:?} aside is not in {said:?}"));
                PathBuf::from(at[0].strip_prefix("suppressed-file ").expect("file tag"))
            };
            let (source_aside, target_aside) = (set_aside(&source), set_aside(&target));
            assert_ne!(source_aside, target_aside, "{what}");
            assert_eq!(source_aside.parent(), source.parent(), "{what}");
            assert_eq!(target_aside.parent(), target.parent(), "{what}");
            assert_eq!(
                names(other.0.path()),
                in_order("source", &source_aside),
                "{what}"
            );
            assert_eq!(
                names(dir.0.path()),
                in_order("target", &target_aside),
                "{what}"
            );
            assert!(is_marked_copy(&source_aside), "{what}");
            is_old_directory(&target_aside, old_inode, &what);
            fs::remove_file(&source_aside).expect("remove the validated source aside");
        }
    }
}

/// A source whose path is a few bytes under the system's limit moves to another file system as
/// it would without the rename that checks it, which needs no longer path than a name.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a second file system and a path near Linux's 4096-byte limit"
)]
fn a_move_of_a_source_near_the_path_limit_still_moves() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let mut long = other.0.path().to_path_buf();
    while long.as_os_str().len() + 201 < 4080 {
        long.push("d".repeat(200));
    }
    let room = 4088 - long.as_os_str().len() - 1;
    long.push("e".repeat(room));
    long.push("f");
    assert!(long.as_os_str().len() >= 4088, "{}", long.as_os_str().len());
    fs::create_dir_all(long.parent().expect("a parent")).expect("deep folders");
    let target = dir.0.path().join("target");
    for (label, exe) in &program.executables {
        for replace in [false, true] {
            let what = format!("{label}, replace {replace}");
            fs::write(&long, "LONG").expect("source");
            let _ = fs::remove_file(&target);
            let mut args = vec!["across".as_ref(), long.as_os_str(), target.as_os_str()];
            if replace {
                fs::write(&target, "old").expect("old target");
                args.push("REPLACE_EXISTING".as_ref());
            }
            let mut program = Supervised::start_ready(exe, &args, PROGRAM_DEADLINE);
            assert_eq!(program.rest(), ["moved"], "{what}");
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}");
            assert_eq!(
                fs::read_to_string(&target).expect("target"),
                "LONG",
                "{what}"
            );
            assert!(!long.exists(), "{what}");
            assert_eq!(names(dir.0.path()), ["target"], "{what}");
        }
    }
}

/// What another process does to the source of a move to another file system while it copies.
#[derive(Clone, Copy, Debug)]
enum Meanwhile {
    /// Removes it, so the source name holds nothing.
    Removes,
    /// Saves a file over it and makes its folder read-only, so the move cannot set that file
    /// aside to look at it.
    SavesAndLocks,
}

/// Runs `across` on a fresh marked source while `meanwhile` happens once the copy has begun.
/// Returns what the program printed after `ready`, or None when the copy finished first.
fn move_while(
    exe: &Path,
    source: &Path,
    target_dir: &Path,
    old_target: bool,
    meanwhile: Meanwhile,
    failing: Option<(&Path, &[(&str, &str)])>,
) -> Option<Vec<String>> {
    marked_source(source);
    let ready = failing.and_then(|(_, envs)| {
        envs.iter()
            .find(|(name, _)| *name == "WAIT_RENAMEAT2_READY")
            .map(|(_, path)| Path::new(path))
    });
    if let Some(ready) = ready
        && ready.exists()
    {
        fs::remove_file(ready).expect("remove the earlier signal");
    }
    let target = target_dir.join("target");
    for entry in fs::read_dir(target_dir).expect("list the target folder") {
        fs::remove_file(entry.expect("entry").path()).expect("remove the earlier file");
    }
    if old_target {
        fs::write(&target, "OLD-TARGET").expect("old target");
    }
    let mut args = vec!["across".as_ref(), source.as_os_str(), target.as_os_str()];
    if old_target {
        args.push("REPLACE_EXISTING".as_ref());
    }
    let (library, envs) = failing.map_or((None, &[][..]), |(library, envs)| (Some(library), envs));
    let mut program =
        Supervised::start_ready_with(exe, &args, Duration::from_secs(180), envs, library);
    let started = std::time::Instant::now();
    let mut acted = false;
    loop {
        let copying = fs::read_dir(target_dir)
            .expect("list the target folder")
            .any(|e| {
                e.expect("entry")
                    .metadata()
                    .is_ok_and(|m| m.len() >= 1 << 20)
            });
        if copying {
            let folder = source.parent().expect("a folder");
            match meanwhile {
                Meanwhile::Removes => acted = fs::remove_file(source).is_ok(),
                Meanwhile::SavesAndLocks => {
                    let saved = folder.join("saved");
                    fs::write(&saved, "SAVED").expect("write the saved file");
                    fs::rename(&saved, source).expect("save over the source");
                    fs::set_permissions(folder, fs::Permissions::from_mode(0o555))
                        .expect("lock the folder");
                    acted = true;
                }
            }
            if let Some(ready) = ready {
                fs::write(ready, "ready").expect("signal that the source changed");
            }
            break;
        }
        if program.has_exited() {
            break;
        }
        assert!(started.elapsed() < Duration::from_secs(60), "no copy began");
        std::thread::sleep(Duration::from_micros(200));
    }
    let said = program.rest();
    let (status, overdue) = program.finish();
    assert!(status.success() && !overdue);
    if let Some(ready) = ready
        && ready.exists()
    {
        fs::remove_file(ready).expect("remove the signal");
    }
    if let Meanwhile::SavesAndLocks = meanwhile {
        let folder = source.parent().expect("a folder");
        fs::set_permissions(folder, fs::Permissions::from_mode(0o700)).expect("unlock the folder");
    }
    (acted && said != ["moved"]).then_some(said)
}

#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails Linux's `opendir`"
)]
fn a_move_whose_folder_cannot_be_counted_keeps_it() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    let (source, target) = (other.0.path().join("source"), dir.0.path().join("target"));
    for (label, exe) in &program.executables {
        for (envs, said) in [
            (&[][..], "moved"),
            (
                &[("FAIL_HELD_LISTING", "1")][..],
                "threw Input/output error",
            ),
        ] {
            let what = format!("{label}, {said}");
            fs::create_dir(&source).expect("an empty source folder");
            let args = ["across".as_ref(), source.as_os_str(), target.as_os_str()];
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                Duration::from_secs(180),
                envs,
                Some(&library),
            );
            assert_eq!(program.rest(), [said], "{what}");
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}");
            let (kept, gone) = if envs.is_empty() {
                (&target, &source)
            } else {
                (&source, &target)
            };
            assert!(kept.is_dir(), "{what}");
            assert!(!gone.exists(), "{what}");
            fs::remove_dir(kept).expect("remove the folder for the next run");
        }
    }
}

/// A move whose source name holds nothing when it fails keeps the complete copy, and says where.
/// The target name holds the complete copy for a new target, and the old target for an existing
/// one, with the copy beside it. A move whose source name holds another file that it cannot set
/// aside leaves that file and removes its copy.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails or holds Linux's `renameat2` and `statx`"
)]
fn a_move_whose_source_vanishes_keeps_its_copy() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    let source = other.0.path().join("source");
    let target = dir.0.path().join("target");
    let ready = tools.0.path().join("ready");
    let ready_name = ready.to_str().expect("UTF-8 signal path");
    for (label, exe) in &program.executables {
        for old_target in [false, true] {
            let what = format!("{label}, old target {old_target}");

            // Removed meanwhile.
            let said = move_while(
                exe,
                &source,
                dir.0.path(),
                old_target,
                Meanwhile::Removes,
                Some((
                    &library,
                    &[
                        ("WAIT_RENAMEAT2_SOURCE", "source"),
                        ("WAIT_RENAMEAT2_READY", ready_name),
                    ],
                )),
            )
            .unwrap_or_else(|| panic!("{what}: the source was not removed during the move"));
            let [threw] = said.as_slice() else {
                panic!("{what}: printed {said:?}")
            };
            let marker = if old_target {
                "was removed during the move; the old target is back and a complete copy is at "
            } else {
                "; nothing could be read at the source name, so the complete copy was kept at "
            };
            let (reason, kept) = threw
                .strip_prefix("threw ")
                .and_then(|r| r.split_once(marker))
                .unwrap_or_else(|| panic!("{what}: {threw}"));
            assert!(old_target || !reason.is_empty(), "{what}");
            let kept = PathBuf::from(kept);
            assert!(
                names(other.0.path()).is_empty(),
                "{what}: the source stays gone"
            );
            assert!(is_marked_copy(&kept), "{what}: {kept:?}");
            if old_target {
                assert_eq!(kept.parent(), Some(dir.0.path()), "{what}");
                assert_ne!(kept, target, "{what}");
                assert_eq!(
                    fs::read_to_string(&target).expect("old target"),
                    "OLD-TARGET",
                    "{what}"
                );
                let mut expected = vec![
                    "target".to_owned(),
                    kept.file_name()
                        .expect("a name")
                        .to_string_lossy()
                        .into_owned(),
                ];
                expected.sort();
                assert_eq!(names(dir.0.path()), expected, "{what}");
            } else {
                assert_eq!(kept, target, "{what}");
                assert_eq!(names(dir.0.path()), ["target"], "{what}");
            }

            // Saved over and locked meanwhile.
            let said = move_while(
                exe,
                &source,
                dir.0.path(),
                old_target,
                Meanwhile::SavesAndLocks,
                Some((
                    &library,
                    &[
                        ("WAIT_RENAMEAT2_SOURCE", "source"),
                        ("WAIT_RENAMEAT2_READY", ready_name),
                    ],
                )),
            )
            .unwrap_or_else(|| panic!("{what}: the save did not land during the move"));
            assert_eq!(said.len(), 1, "{what}: {said:?}");
            assert!(said[0].starts_with("threw "), "{what}: {said:?}");
            assert_eq!(names(other.0.path()), ["source"], "{what}");
            assert_eq!(
                fs::read_to_string(&source).expect("saved file"),
                "SAVED",
                "{what}"
            );
            if old_target {
                assert_eq!(names(dir.0.path()), ["target"], "{what}");
                assert_eq!(
                    fs::read_to_string(&target).expect("old target"),
                    "OLD-TARGET",
                    "{what}"
                );
            } else {
                assert!(names(dir.0.path()).is_empty(), "{what}");
            }
        }
    }
}

/// Builds the library that fails chosen calls (`fail_calls.c`) in `dir`.
fn fail_calls_library(dir: &Path) -> PathBuf {
    preload_library(dir, "fail_calls")
}

/// Builds `tests/file_trees/<name>.c` into a library to load ahead of the C library.
fn preload_library(dir: &Path, name: &str) -> PathBuf {
    let library = dir.join(format!("{name}.so"));
    let source = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!("tests/file_trees/{name}.c"));
    let built = Command::new("cc")
        .args(["-shared", "-fPIC", "-O1", "-o"])
        .arg(&library)
        .arg(source)
        .arg("-ldl")
        .status()
        .expect("run cc");
    assert!(built.success(), "cc builds {name}.c");
    library
}

/// The text after `marker` in `reason`, up to `until` or its end.
fn between<'a>(reason: &'a str, marker: &str, until: &str) -> &'a str {
    let rest = reason
        .split_once(marker)
        .unwrap_or_else(|| panic!("{reason:?} lacks {marker:?}"))
        .1;
    rest.split_once(until).map_or(rest, |(head, _)| head)
}

/// A source that vanished has no location, so a failed undo names none for it. The old target and
/// the copy are named where they are. The old target is at its temporary name, and the copy is at
/// the target when withdrawing it failed and under its own temporary name when restoring the old
/// target failed.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails or holds Linux's `renameat2` and `statx`"
)]
fn a_move_names_no_source_when_it_vanished_and_an_undo_fails() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    let source = other.0.path().join("source");
    let target = dir.0.path().join("target");
    let source_name = source.to_str().expect("UTF-8 source path");
    let ready = tools.0.path().join("ready");
    let ready_name = ready.to_str().expect("UTF-8 signal path");
    for (label, exe) in &program.executables {
        // The fourth call withdraws the copy, and the fifth puts the old target back.
        for (failing, copy_at_target) in [("4", true), ("5", false)] {
            let what = format!("{label}, renameat2 {failing} fails");
            let said = move_while(
                exe,
                &source,
                dir.0.path(),
                true,
                Meanwhile::Removes,
                Some((
                    &library,
                    &[
                        ("FAIL_RENAMEAT2", failing),
                        ("WAIT_RENAMEAT2_MISSING", source_name),
                        ("WAIT_RENAMEAT2_SOURCE", "source"),
                        ("WAIT_RENAMEAT2_READY", ready_name),
                    ],
                )),
            )
            .unwrap_or_else(|| panic!("{what}: the source was not removed during the move"));
            // The undo that failed is reported beside the reason, naming what it left aside.
            let [threw, stuck, beside] = said.as_slice() else {
                panic!("{what}: printed {said:?}")
            };
            assert_eq!(
                beside,
                &format!("suppressed-other {}", target.display()),
                "{what}"
            );
            let stuck = PathBuf::from(stuck.strip_prefix("suppressed-file ").expect("a name"));
            let reason = threw.strip_prefix("threw ").expect("a reason");
            assert!(
                reason.starts_with("was removed during the move; "),
                "{what}: {reason}"
            );
            assert!(
                !reason.contains("what was at the source"),
                "{what}: {reason}"
            );
            let old = PathBuf::from(between(
                reason,
                "the old target is at ",
                " and a complete copy",
            ));
            let copy = PathBuf::from(between(reason, " and a complete copy is at ", "\n"));
            assert_eq!(
                fs::read_to_string(&old).expect("the old target is there"),
                "OLD-TARGET",
                "{what}"
            );
            assert_ne!(old, target, "{what}");
            assert!(is_marked_copy(&copy), "{what}: {copy:?}");
            assert_eq!(copy == target, copy_at_target, "{what}: {copy:?}");
            // The copy's temporary name when it could not go back there, else the old target's.
            assert_eq!(stuck == old, !copy_at_target, "{what}: {stuck:?}");
            assert!(names(other.0.path()).is_empty(), "{what}");
            let mut expected = vec![
                old.file_name()
                    .expect("old target name")
                    .to_string_lossy()
                    .into_owned(),
                copy.file_name()
                    .expect("copy name")
                    .to_string_lossy()
                    .into_owned(),
            ];
            expected.sort();
            assert_eq!(names(dir.0.path()), expected, "{what}");
        }
    }
}

/// When setting the old target aside fails before the copy has moved, the copy is named at the
/// temporary name it still has, and the target is the old target.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails or holds Linux's `renameat2` and `statx`"
)]
fn a_move_names_the_copy_where_it_is_when_the_old_target_cannot_be_set_aside() {
    let program = Program::compile("FilesMoveRaces");
    let dir = ScratchDir(TempDir::new().expect("scratch dir"));
    let other = ScratchDir(on_another_file_system(dir.0.path()));
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    let source = other.0.path().join("source");
    let target = dir.0.path().join("target");
    let source_name = source.to_str().expect("UTF-8 source path");
    for (label, exe) in &program.executables {
        let said = move_while(
            exe,
            &source,
            dir.0.path(),
            true,
            Meanwhile::Removes,
            // Keep the injected rename waiting until the source has been removed.
            Some((
                &library,
                &[
                    ("FAIL_RENAMEAT2", "1"),
                    ("WAIT_RENAMEAT2_MISSING", source_name),
                    ("FAIL_STATX", "8"),
                ],
            )),
        )
        .unwrap_or_else(|| panic!("{label}: the source was not removed during the move"));
        let [threw] = said.as_slice() else {
            panic!("{label}: printed {said:?}")
        };
        let kept = PathBuf::from(between(threw, "so the complete copy was kept at ", "\n"));
        assert_ne!(kept, target, "{label}: {threw}");
        assert!(is_marked_copy(&kept), "{label}: {kept:?}");
        assert!(names(other.0.path()).is_empty(), "{label}");
        let mut expected = vec![
            "target".to_owned(),
            kept.file_name()
                .expect("copy name")
                .to_string_lossy()
                .into_owned(),
        ];
        expected.sort();
        assert_eq!(names(dir.0.path()), expected, "{label}");
        assert_eq!(
            fs::read_to_string(&target).expect("the old target"),
            "OLD-TARGET",
            "{label}"
        );
    }
}

/// Runs the fixture with the library preloaded, stops it where `point` says, runs `act` and lets it
/// go on. Returns how it ended and what it printed after `ready`.
fn run_held(
    exe: &Path,
    library: &Path,
    args: &[&std::ffi::OsStr],
    point: Hold,
    envs: &[(&str, &str)],
    act: impl FnOnce(&Supervised),
) -> (std::process::ExitStatus, Vec<String>) {
    let signals = ScratchDir(TempDir::new().expect("scratch dir"));
    let (reached, ready) = (
        signals.0.path().join("reached"),
        signals.0.path().join("ready"),
    );
    let reached_name = reached.to_str().expect("UTF-8 signal path");
    let ready_name = ready.to_str().expect("UTF-8 signal path");
    let mut all = match point {
        Hold::Restriction => vec![
            ("FAIL_FCHMOD", "1"),
            ("WAIT_FCHMOD_REACHED", reached_name),
            ("WAIT_FCHMOD_READY", ready_name),
        ],
        Hold::SetAside(held) => vec![
            ("WAIT_RENAMEAT2_SOURCE", held),
            ("WAIT_RENAMEAT2_REACHED", reached_name),
            ("WAIT_RENAMEAT2_READY", ready_name),
        ],
        Hold::Creation => vec![
            ("WAIT_MKDIRAT_REACHED", reached_name),
            ("WAIT_MKDIRAT_READY", ready_name),
        ],
        Hold::Removal => vec![
            ("WAIT_UNLINK_ASIDE_REACHED", reached_name),
            ("WAIT_UNLINK_ASIDE_READY", ready_name),
        ],
    };
    all.extend_from_slice(envs);
    let mut program =
        Supervised::start_ready_with(exe, args, PROGRAM_DEADLINE, &all, Some(library));
    let started = std::time::Instant::now();
    while !reached.exists() {
        assert!(!program.has_exited(), "it ended before {point:?}");
        assert!(started.elapsed() < Duration::from_secs(60), "{point:?}");
        std::thread::sleep(Duration::from_micros(200));
    }
    act(&program);
    fs::write(&ready, "ready").expect("let it go on");
    let said = program.rest();
    let (status, overdue) = program.finish();
    assert!(!overdue, "{said:?}");
    (status, said)
}

/// Where [`run_held`] stops the program.
#[derive(Clone, Copy, Debug)]
enum Hold<'a> {
    /// Before it renames this name to a temporary one.
    SetAside(&'a str),
    /// Before it removes a temporary name.
    Removal,
    /// Before it makes a folder.
    Creation,
    /// Before it restricts the file or folder it made to its owner, which then fails.
    Restriction,
}

/// An empty source folder and a target path on two file systems, and the library that stops a
/// move between them.
struct FolderMove {
    program: Program,
    dir: ScratchDir,
    other: ScratchDir,
    tools: ScratchDir,
    library: PathBuf,
}

impl FolderMove {
    fn new() -> Self {
        let program = Program::compile("FilesMoveRaces");
        let dir = ScratchDir(TempDir::new().expect("scratch dir"));
        let other = ScratchDir(on_another_file_system(dir.0.path()));
        let tools = ScratchDir(TempDir::new().expect("scratch dir"));
        // Elsewhere only tests that load none of it run.
        let library = if on_linux("needs a macOS port: a preloaded library holds Linux's calls") {
            fail_calls_library(tools.0.path())
        } else {
            PathBuf::new()
        };
        Self {
            program,
            dir,
            other,
            tools,
            library,
        }
    }

    fn source(&self) -> PathBuf {
        self.other.0.path().join("source")
    }

    fn target(&self) -> PathBuf {
        self.dir.0.path().join("target")
    }

    /// Removes everything in the two folders.
    fn clear(&self) {
        for folder in [self.dir.0.path(), self.other.0.path()] {
            for name in names(folder) {
                let path = folder.join(name);
                if fs::symlink_metadata(&path).expect("entry kind").is_dir() {
                    fs::set_permissions(&path, fs::Permissions::from_mode(0o700)).expect("unlock");
                    fs::remove_dir_all(&path).expect("remove a folder");
                } else {
                    fs::remove_file(&path).expect("remove a file");
                }
            }
        }
    }
}

/// The inode and mode of what is at `path` itself.
fn identity(path: &Path) -> Option<(u64, u32)> {
    fs::symlink_metadata(path).ok().map(|m| (m.ino(), m.mode()))
}

/// A folder that holds `x` and can be written and entered and not read.
fn unreadable_folder_with_a_file(path: &Path) {
    fs::create_dir(path).expect("folder");
    fs::write(path.join("x"), "OLD-X").expect("file inside");
    fs::set_permissions(path, fs::Permissions::from_mode(0o300)).expect("lock");
}

fn assert_unreadable_folder_is_whole(path: &Path, what: &str) {
    fs::set_permissions(path, fs::Permissions::from_mode(0o700)).expect("unlock");
    assert_eq!(names(path), ["x"], "{what}");
    assert_eq!(
        fs::read_to_string(path.join("x")).expect("old contents"),
        "OLD-X",
        "{what}"
    );
}

fn across<'a>(source: &'a Path, target: &'a Path, replace: bool) -> Vec<&'a std::ffi::OsStr> {
    let mut args = vec!["across".as_ref(), source.as_os_str(), target.as_os_str()];
    if replace {
        args.push("REPLACE_EXISTING".as_ref());
    }
    args
}

/// A folder that gains a file after a move to another file system has counted it stays with that
/// file, and whatever stood at the target is there again. No temporary name is left.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_folder_saved_into_during_its_move_keeps_the_old_target() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        let kinds = [
            None,
            Some("file"),
            Some("link"),
            Some("folder"),
            Some("unreadable"),
        ];
        for old in kinds {
            let what = format!("{label}, old target {old:?}");
            fs::create_dir(&source).expect("an empty source folder");
            match old {
                None => {}
                Some("file") => fs::write(&target, "OLD-TARGET").expect("old target"),
                Some("link") => symlink("nowhere", &target).expect("old target"),
                Some("folder") => fs::create_dir(&target).expect("old target"),
                Some(_) => unreadable_folder_with_a_file(&target),
            }
            let (old_target, old_source) = (identity(&target), identity(&source));
            let args = across(&source, &target, old.is_some());
            let (status, said) = run_held(
                exe,
                &moved.library,
                &args,
                Hold::SetAside("source"),
                &[],
                |_| {
                    fs::write(source.join("saved"), "SAVED").expect("save into the source");
                },
            );
            assert!(status.success(), "{what}");
            assert_eq!(said, ["threw null"], "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_eq!(identity(&source), old_source, "{what}");
            assert_eq!(names(&source), ["saved"], "{what}");
            assert_eq!(names(moved.other.0.path()), ["source"], "{what}");
            let left: &[&str] = if old.is_some() { &["target"] } else { &[] };
            assert_eq!(names(moved.dir.0.path()), left, "{what}");
            match old {
                Some("file") => assert_eq!(
                    fs::read_to_string(&target).expect("old contents"),
                    "OLD-TARGET",
                    "{what}"
                ),
                Some("link") => assert_eq!(
                    fs::read_link(&target).expect("old link"),
                    Path::new("nowhere"),
                    "{what}"
                ),
                Some("unreadable") => assert_unreadable_folder_is_whole(&target, &what),
                _ => {}
            }
            moved.clear();
        }
    }
}

/// A file saved into a folder after a move has found it empty, and before the move has made the
/// copy, stays in the source, and nothing changes at the target.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `mkdir` and `mkdirat`"
)]
fn a_file_saved_after_a_moves_first_look_at_its_folder_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        for replace in [false, true] {
            let what = format!("{label}, replace {replace}");
            fs::create_dir(&source).expect("an empty source folder");
            if replace {
                fs::write(&target, "OLD-TARGET").expect("old target");
            }
            let (old_target, old_source) = (identity(&target), identity(&source));
            let args = across(&source, &target, replace);
            let (status, said) = run_held(exe, &moved.library, &args, Hold::Creation, &[], |_| {
                fs::write(source.join("saved"), "SAVED").expect("save into the source")
            });
            assert!(status.success(), "{what}");
            assert_eq!(said, ["threw null"], "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_eq!(identity(&source), old_source, "{what}");
            assert_eq!(names(&source), ["saved"], "{what}");
            let left: &[&str] = if replace { &["target"] } else { &[] };
            assert_eq!(names(moved.dir.0.path()), left, "{what}");
            moved.clear();
        }
    }
}

/// A file saved over a new target during a move that then fails stays, when the volume gives it
/// the copy's inode number and times and it is not as long as the copy. One as long as the copy
/// cannot be told from it, which also shows that the reported numbers are the ones compared.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library changes what Linux's `statx` reports"
)]
fn a_file_saved_with_the_copys_numbers_is_told_from_it_by_its_length() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let numbers = moved.tools.0.path().join("numbers");
    let numbers_name = numbers.to_str().expect("UTF-8 path");
    for (label, exe) in &moved.program.executables {
        for (saved, stays) in [("SAVED!", true), ("SAVED", false)] {
            let what = format!("{label}, {saved}");
            fs::write(&source, "MOVED").expect("source");
            let args = across(&source, &target, false);
            // The source cannot be set aside, so the move fails and takes its copy away.
            let (status, said) = run_held(
                exe,
                &moved.library,
                &args,
                Hold::SetAside("source"),
                &[("FAIL_RENAMEAT2", "2"), ("SAME_STAT_AS", numbers_name)],
                |_| {
                    let copy = fs::symlink_metadata(&target).expect("the copy");
                    let born = copy
                        .created()
                        .expect("a creation time")
                        .duration_since(UNIX_EPOCH)
                        .expect("after 1970");
                    let written = format!(
                        "{} {} {} {} {}",
                        copy.ino(),
                        born.as_secs(),
                        born.subsec_nanos(),
                        copy.mtime(),
                        copy.mtime_nsec()
                    );
                    fs::remove_file(&target).expect("remove the copy");
                    fs::write(&target, saved).expect("save over the target");
                    fs::write(&numbers, written).expect("the copy's numbers");
                },
            );
            assert!(status.success(), "{what}: {said:?}");
            assert_eq!(
                fs::read_to_string(&source).expect("source"),
                "MOVED",
                "{what}"
            );
            if stays {
                assert_eq!(names(moved.dir.0.path()), ["target"], "{what}: {said:?}");
                assert_eq!(fs::read_to_string(&target).expect("saved"), saved, "{what}");
            } else {
                assert!(names(moved.dir.0.path()).is_empty(), "{what}: {said:?}");
            }
            fs::remove_file(&numbers).expect("remove the numbers");
            moved.clear();
        }
    }
}

/// A signal that arrives while a refused folder move is putting things back ends the program with
/// the old target and the source at their names, and no copy under a temporary name.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_signal_during_a_refused_folder_move_leaves_no_temporary_name() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        fs::create_dir(&source).expect("an empty source folder");
        fs::write(&target, "OLD-TARGET").expect("old target");
        let args = across(&source, &target, true);
        let (status, said) = run_held(
            exe,
            &moved.library,
            &args,
            Hold::SetAside("source"),
            &[],
            |program| {
                fs::write(source.join("saved"), "SAVED").expect("save into the source");
                program.signal(libc::SIGTERM);
            },
        );
        assert!(said.is_empty(), "{label}: {said:?}");
        assert_eq!(status.code(), Some(128 + libc::SIGTERM), "{label}");
        assert_eq!(names(moved.dir.0.path()), ["target"], "{label}");
        assert_eq!(
            fs::read_to_string(&target).expect("old contents"),
            "OLD-TARGET",
            "{label}"
        );
        assert_eq!(names(moved.other.0.path()), ["source"], "{label}");
        assert_eq!(names(&source), ["saved"], "{label}");
        moved.clear();
    }
}

/// A file saved into the new folder before a failed move takes it back cannot be removed with it.
/// The exception names the temporary name that holds it, in either order of removal.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_copy_that_gains_a_file_before_it_is_removed_is_named() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        for old in ["file", "unreadable"] {
            let what = format!("{label}, old {old}");
            fs::create_dir(&source).expect("an empty source folder");
            if old == "file" {
                fs::write(&target, "OLD-TARGET").expect("old target");
            } else {
                unreadable_folder_with_a_file(&target);
            }
            let old_target = identity(&target);
            let args = across(&source, &target, true);
            let (status, said) = run_held(
                exe,
                &moved.library,
                &args,
                Hold::SetAside("source"),
                &[],
                |_| {
                    if old == "file" {
                        fs::write(source.join("saved"), "SAVED").expect("save into the source");
                    }
                    fs::write(target.join("new"), "NEW").expect("save into the new folder");
                },
            );
            assert!(status.success(), "{what}");
            let [threw, file, other_file] = said.as_slice() else {
                panic!("{what}: printed {said:?}")
            };
            assert_eq!(threw, "threw null", "{what}");
            let kept = PathBuf::from(file.strip_prefix("suppressed-file ").expect("file tag"));
            assert_eq!(
                other_file.strip_prefix("suppressed-other "),
                target.to_str(),
                "{what}"
            );
            assert_eq!(kept.parent(), Some(moved.dir.0.path()), "{what}");
            assert_eq!(
                fs::read_to_string(kept.join("new")).expect("the saved file"),
                "NEW",
                "{what}"
            );
            assert_eq!(identity(&target), old_target, "{what}");
            assert_eq!(names(moved.dir.0.path()).len(), 2, "{what}");
            moved.clear();
        }
    }
}

/// The order of removal is chosen for what is set aside. An old target that gains a file, or
/// becomes another kind, after the move looked at it is put back, and the source stays.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn an_old_target_that_changes_before_it_is_set_aside_leaves_everything() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let empty = moved.tools.0.path().join("empty");
    fs::create_dir(&empty).expect("an empty folder");
    for (label, exe) in &moved.program.executables {
        // The first rename of an old folder sets it aside to see that the source is reachable
        // without it, so the change comes before the second.
        for (change, skip, said_it) in [
            ("gains a file", "1", "threw null"),
            ("file becomes a folder", "0", "threw Is a directory"),
            ("folder becomes a link", "1", "threw Not a directory"),
        ] {
            let what = format!("{label}, {change}");
            fs::create_dir(&source).expect("an empty source folder");
            if change == "file becomes a folder" {
                fs::write(&target, "OLD-TARGET").expect("old target");
            } else {
                fs::create_dir(&target).expect("old target");
            }
            let old_source = identity(&source);
            let mut changed = None;
            let args = across(&source, &target, true);
            let envs = [("WAIT_RENAMEAT2_SKIP", skip)];
            let (status, said) = run_held(
                exe,
                &moved.library,
                &args,
                Hold::SetAside("target"),
                &envs,
                |_| {
                    match change {
                        "gains a file" => fs::write(target.join("x"), "X").expect("save"),
                        "file becomes a folder" => {
                            fs::remove_file(&target).expect("remove the old file");
                            fs::create_dir(&target).expect("new folder");
                            fs::write(target.join("x"), "X").expect("save");
                        }
                        _ => {
                            fs::remove_dir(&target).expect("remove the old folder");
                            symlink(&empty, &target).expect("new link");
                        }
                    }
                    changed = identity(&target);
                },
            );
            assert!(status.success(), "{what}");
            assert_eq!(said, [said_it], "{what}");
            assert_eq!(identity(&target), changed, "{what}");
            assert_eq!(identity(&source), old_source, "{what}");
            assert!(names(&source).is_empty(), "{what}");
            if change != "folder becomes a link" {
                assert_eq!(names(&target), ["x"], "{what}");
            }
            assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
            moved.clear();
        }
    }
}

/// An old file that cannot be looked at once it is aside still goes after the source, so a source
/// that is then refused finds the file there to put back.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails Linux's `statx`"
)]
fn a_failed_look_at_an_old_file_still_removes_the_source_first() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        fs::create_dir(&source).expect("an empty source folder");
        fs::write(&target, "OLD-TARGET").expect("old target");
        let args = across(&source, &target, true);
        // The first look at a temporary name is at the source, and the second at the old target.
        let envs = [("FAIL_STATX_ASIDE", "2")];
        let (status, said) = run_held(
            exe,
            &moved.library,
            &args,
            Hold::SetAside("source"),
            &envs,
            |_| {
                fs::write(source.join("saved"), "SAVED").expect("save into the source");
            },
        );
        assert!(status.success(), "{label}");
        assert_eq!(said, ["threw null"], "{label}");
        assert_eq!(
            fs::read_to_string(&target).expect("old contents"),
            "OLD-TARGET",
            "{label}"
        );
        assert_eq!(names(moved.dir.0.path()), ["target"], "{label}");
        assert_eq!(names(&source), ["saved"], "{label}");
        moved.clear();
    }
}

/// A source that goes away just after a refused move put it back does not make the move say that
/// it kept a copy, which it had already removed.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_source_that_vanishes_once_it_is_back_leaves_no_claim_of_a_kept_copy() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        fs::create_dir(&source).expect("an empty source folder");
        fs::write(&target, "OLD-TARGET").expect("old target");
        let args = across(&source, &target, true);
        let envs = [("AWAY_AFTER_RESTORE", "source")];
        let (status, said) = run_held(
            exe,
            &moved.library,
            &args,
            Hold::SetAside("source"),
            &envs,
            |_| {
                fs::write(source.join("saved"), "SAVED").expect("save into the source");
            },
        );
        assert!(status.success(), "{label}");
        assert_eq!(said, ["threw null"], "{label}");
        assert_eq!(names(moved.dir.0.path()), ["target"], "{label}");
        assert_eq!(names(moved.other.0.path()), ["source-away"], "{label}");
        moved.clear();
    }
}

/// Only removing an old folder that cannot be listed shows that it holds a file, so it is removed
/// before the source, and both stay. That order also holds when a listing fails for another reason.
/// An empty one is gone if the source gains a file at that moment, and the new folder is at the
/// target.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a second file system is `/dev/shm`"
)]
fn an_old_folder_that_cannot_be_listed_is_removed_before_the_source() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let target_name = target.to_str().expect("UTF-8 target path");
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for failing in [false, true] {
            if failing && !on_linux("needs a macOS port: a preloaded library fails Linux's calls") {
                continue;
            }
            let what = format!("{label}, listing fails {failing}");
            fs::create_dir(&source).expect("an empty source folder");
            unreadable_folder_with_a_file(&target);
            if failing {
                fs::set_permissions(&target, fs::Permissions::from_mode(0o700)).expect("mode");
            }
            let (old_target, old_source) = (identity(&target), identity(&source));
            // The old folder is listed where it was set aside, under a name the test cannot know.
            let envs: &[(&str, &str)] = if failing {
                &[("FAIL_LISTING", target_name), ("FAIL_ASIDE_LISTING", "1")]
            } else {
                &[]
            };
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                envs,
                failing.then_some(moved.library.as_path()),
            );
            assert_eq!(program.rest(), ["threw null"], "{what}");
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_eq!(identity(&source), old_source, "{what}");
            assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
            assert_eq!(names(moved.other.0.path()), ["source"], "{what}");
            assert_unreadable_folder_is_whole(&target, &what);
            moved.clear();
        }

        if !on_linux("needs a macOS port: a preloaded library holds Linux's `renameat2`") {
            continue;
        }
        let what = format!("{label}, empty");
        fs::create_dir(&source).expect("an empty source folder");
        fs::set_permissions(&source, fs::Permissions::from_mode(0o750)).expect("mode");
        fs::create_dir(&target).expect("old target");
        fs::set_permissions(&target, fs::Permissions::from_mode(0o300)).expect("lock");
        let old_source = identity(&source);
        // The first rename of the old folder sets it aside to see that the source is reachable.
        let (status, said) = run_held(
            exe,
            &moved.library,
            &args,
            Hold::SetAside("source"),
            &[],
            |_| {
                fs::write(source.join("saved"), "SAVED").expect("save into the source");
            },
        );
        assert!(status.success(), "{what}");
        assert_eq!(said, ["threw null"], "{what}");
        assert_eq!(identity(&source), old_source, "{what}");
        assert_eq!(names(&source), ["saved"], "{what}");
        assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
        let new = fs::symlink_metadata(&target).expect("the new folder");
        assert_eq!(new.mode() & 0o7777, 0o750, "{what}");
        assert!(names(&target).is_empty(), "{what}");
        moved.clear();
    }
}

/// The start of 2000, long before any copy is made.
fn year_2000() -> SystemTime {
    std::time::UNIX_EPOCH + Duration::from_secs(946_684_800)
}

fn set_modified(path: &Path, time: SystemTime) {
    fs::File::open(path)
        .expect("open")
        .set_modified(time)
        .expect("set the time");
}

/// A copy inside one folder, which on APFS is a clone, has the source's creation time once it has
/// the attributes. A refused one is still taken back. It needs one volume only.
#[test]
fn a_refused_clone_is_taken_back() {
    let program = Program::compile("FilesMoveRaces");
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let linux =
        on_linux("Linux only: a preloaded library reports creation times as APFS does itself");
    let library = linux.then(|| fail_calls_library(tools.0.path()));
    let envs: &[(&str, &str)] = if linux {
        &[("BIRTH_FOLLOWS_MODIFIED", "1")]
    } else {
        &[]
    };
    for (label, exe) in &program.executables {
        for time in [std::time::UNIX_EPOCH, year_2000()] {
            let what = format!("{label}, {time:?}");
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let (source, target) = (dir.0.path().join("source"), dir.0.path().join("target"));
            fs::write(&source, "SOURCE").expect("source");
            set_modified(&source, time);
            unreadable_folder_with_a_file(&target);
            let old_target = identity(&target);
            let args = [
                "copy".as_ref(),
                source.as_os_str(),
                target.as_os_str(),
                "REPLACE_EXISTING".as_ref(),
                "COPY_ATTRIBUTES".as_ref(),
            ];
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                envs,
                library.as_deref(),
            );
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            assert_eq!(said, ["threw null"], "{what}");
            assert_eq!(names(dir.0.path()), ["source", "target"], "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_unreadable_folder_is_whole(&target, &what);
        }
    }
}

/// A new folder that another takes the place of before it gets the source's attributes leaves that
/// one as it was, under either kind of name, and the source stays.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `statx` and `/proc`"
)]
fn a_folder_that_takes_a_new_folders_place_gets_no_attributes() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        for old in [false, true] {
            let what = format!("{label}, old target {old}");
            fs::create_dir(&source).expect("source folder");
            fs::set_permissions(&source, fs::Permissions::from_mode(0o755)).expect("mode");
            if old {
                fs::write(&target, "OLD-TARGET").expect("old target");
            }
            let (old_target, old_source) = (identity(&target), identity(&source));
            let args = across(&source, &target, old);
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                &[("SWAP_AFTER_FCHMOD", "1")],
                Some(&moved.library),
            );
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            assert!(
                said[0].starts_with("threw the new folder"),
                "{what}: {said:?}"
            );
            assert_eq!(identity(&source), old_source, "{what}");
            let there: Vec<String> = names(moved.dir.0.path())
                .into_iter()
                .filter(|name| !name.ends_with("-away") && !(old && name == "target"))
                .collect();
            let [theirs] = there.as_slice() else {
                panic!("{what}: {there:?}")
            };
            let theirs = moved.dir.0.path().join(theirs);
            let mode = fs::symlink_metadata(&theirs).expect("theirs").mode();
            assert_eq!(mode & 0o7777, 0o750, "{what}");
            if old {
                assert_eq!(identity(&target), old_target, "{what}");
                let named = format!("suppressed-file {}", theirs.display());
                assert!(said.contains(&named), "{what}: {said:?}");
            } else {
                assert_eq!(theirs, target, "{what}");
            }
            moved.clear();
        }
    }
}

/// A file saved over a move's source between two looks at it, with the source's inode number, is
/// not taken for the source: a failed undo says that it is not the file.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `statx`"
)]
fn a_file_saved_over_a_source_with_its_number_is_not_taken_for_it() {
    let program = Program::compile("FilesMoveRaces");
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let library = fail_calls_library(tools.0.path());
    for (label, exe) in &program.executables {
        let dir = ScratchDir(TempDir::new().expect("scratch dir"));
        let [source, target, new] = ["source", "target", "new"].map(|name| dir.0.path().join(name));
        fs::write(&source, "SOURCE").expect("source");
        unreadable_folder_with_a_file(&target);
        // The two are told apart by the second they were created in.
        std::thread::sleep(Duration::from_millis(1100));
        fs::write(&new, "SAVED").expect("the other file");
        let (old_target, theirs) = (identity(&target), identity(&new));
        let envs = [
            ("SAVE_OVER_SOURCE", source.to_str().expect("UTF-8 path")),
            ("SAVE_OVER_WITH", new.to_str().expect("UTF-8 path")),
        ];
        let args = across(&source, &target, true);
        let mut program =
            Supervised::start_ready_with(exe, &args, PROGRAM_DEADLINE, &envs, Some(&library));
        let said = program.rest();
        let (status, overdue) = program.finish();
        assert!(status.success() && !overdue, "{label}: {said:?}");
        let named = format!("suppressed-file {}", source.display());
        assert!(said.contains(&named), "{label}: {said:?}");
        assert_eq!(identity(&source), theirs, "{label}");
        assert_eq!(identity(&target), old_target, "{label}");
        assert_unreadable_folder_is_whole(&target, label);
    }
}

/// A move to another file system, or a copy, that is refused once its copy has the source's times
/// still knows the copy, also where setting an earlier time moves the creation time back. macOS
/// does that itself, and on Linux a preloaded library reports it.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a second file system is `/dev/shm`"
)]
fn a_refused_copy_with_an_earlier_time_is_taken_back() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let linux =
        on_linux("Linux only: a preloaded library reports creation times as APFS does itself");
    let plants: &[&[(&str, &str)]] = if linux {
        &[
            &[],
            &[("BIRTH_FOLLOWS_MODIFIED", "1")],
            &[("NUMBER_CHANGES_WITH_CONTENT", "1")],
        ]
    } else {
        &[&[]]
    };
    // A creation time moved back to 0 is still a creation time.
    let times = [std::time::UNIX_EPOCH, year_2000()];
    for (label, exe) in &moved.program.executables {
        for (&envs, time) in plants.iter().flat_map(|p| times.map(|time| (p, time))) {
            for (kind, old) in [
                ("file", Some("file")),
                ("folder", Some("file")),
                ("file", None),
                ("folder", None),
                ("folder", Some("unreadable")),
                ("copied file", Some("unreadable")),
                ("copied folder", Some("unreadable")),
            ] {
                let what = format!("{label}, {envs:?}, {time:?}, {kind}, old {old:?}");
                make_source(&source, kind.trim_start_matches("copied "));
                set_modified(&source, time);
                match old {
                    None => {}
                    Some("file") => fs::write(&target, "OLD-TARGET").expect("old target"),
                    Some(_) => unreadable_folder_with_a_file(&target),
                }
                let (old_target, old_source) = (identity(&target), identity(&source));
                // A full old folder refuses by itself, and otherwise the source cannot be removed.
                let locked = old != Some("unreadable");
                let mode = if locked { 0o500 } else { 0o700 };
                fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(mode))
                    .expect("mode");
                let args = if kind.starts_with("copied ") {
                    vec![
                        "copy".as_ref(),
                        source.as_os_str(),
                        target.as_os_str(),
                        "REPLACE_EXISTING".as_ref(),
                        "COPY_ATTRIBUTES".as_ref(),
                    ]
                } else {
                    across(&source, &target, old.is_some())
                };
                let mut program = Supervised::start_ready_with(
                    exe,
                    &args,
                    PROGRAM_DEADLINE,
                    envs,
                    linux.then_some(moved.library.as_path()),
                );
                let said = program.rest();
                let (status, overdue) = program.finish();
                fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                    .expect("unlock");
                assert!(status.success() && !overdue, "{what}: {said:?}");
                assert_eq!(said.len(), 1, "{what}: {said:?}");
                assert!(said[0].starts_with("threw "), "{what}: {said:?}");
                assert_eq!(identity(&source), old_source, "{what}");
                assert_eq!(identity(&target), old_target, "{what}");
                let left: &[&str] = if old.is_some() { &["target"] } else { &[] };
                assert_eq!(names(moved.dir.0.path()), left, "{what}");
                if old == Some("unreadable") {
                    assert_unreadable_folder_is_whole(&target, &what);
                }
                moved.clear();
            }
        }
    }
}

/// Another program's file that got the inode number of a new target stays, although its earlier
/// time within the same second passes for the copy's: its creation time does not. Where that time
/// has moved back before the copy's, it may be the copy, and the exception names it.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_file_with_the_number_of_a_removed_copy_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let args = across(&source, &target, false);
    let numbers = moved.tools.0.path().join("numbers");
    let numbers_name = numbers.to_str().expect("UTF-8 path");
    for (label, exe) in &moved.program.executables {
        for planted in [false, true] {
            for kind in ["file", "folder"] {
                let what = format!("{label}, planted {planted}, {kind}");
                make_source(&source, kind);
                set_modified(&source, year_2000() + Duration::from_millis(500));
                fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500))
                    .expect("lock");
                let mut envs = vec![("NUMBER_TAKEN", numbers_name)];
                if planted {
                    envs.push(("BIRTH_FOLLOWS_MODIFIED", "1"));
                }
                let mut there = None;
                let hold = Hold::SetAside("target");
                let (status, said) = run_held(exe, &moved.library, &args, hold, &envs, |_| {
                    let copy = fs::symlink_metadata(&target).expect("the copy").ino();
                    // Creation times come from a clock that moves every few milliseconds.
                    std::thread::sleep(Duration::from_millis(20));
                    let new = target.with_file_name("another");
                    make_source(&new, kind);
                    set_modified(&new, year_2000());
                    fs::rename(&new, &target).expect("save over the copy");
                    there = identity(&target);
                    let own = there.expect("the saved file").0;
                    fs::write(&numbers, format!("{own} {copy}")).expect("the numbers");
                });
                fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                    .expect("unlock");
                assert!(status.success(), "{what}");
                let named = format!("suppressed-file {}", target.display());
                assert_eq!(said.contains(&named), planted, "{what}: {said:?}");
                assert_eq!(identity(&target), there, "{what}");
                assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                fs::remove_file(&numbers).expect("forget the numbers");
                moved.clear();
            }
        }
    }
}

/// A folder source is gone by the time the old target is deleted. When that fails, the new folder
/// is complete at the target, and the exception names where the old target is.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails Linux's `unlinkat`"
)]
fn a_folder_move_that_cannot_delete_the_old_target_names_where_it_is() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        fs::create_dir(&source).expect("an empty source folder");
        fs::set_permissions(&source, fs::Permissions::from_mode(0o750)).expect("mode");
        fs::write(&target, "OLD-TARGET").expect("old target");
        let args = across(&source, &target, true);
        let mut program = Supervised::start_ready_with(
            exe,
            &args,
            PROGRAM_DEADLINE,
            &[("FAIL_UNLINK_ASIDE", "1")],
            Some(&moved.library),
        );
        let said = program.rest();
        let (status, overdue) = program.finish();
        assert!(status.success() && !overdue, "{label}");
        let [threw, at, file, other_file] = said.as_slice() else {
            panic!("{label}: printed {said:?}")
        };
        assert_eq!(threw, "threw Input/output error", "{label}");
        let aside = PathBuf::from(at.strip_prefix("at ").expect("the path"));
        assert_eq!(
            file.strip_prefix("suppressed-file "),
            aside.to_str(),
            "{label}"
        );
        assert_eq!(
            other_file.strip_prefix("suppressed-other "),
            target.to_str(),
            "{label}"
        );
        assert_eq!(aside.parent(), Some(moved.dir.0.path()), "{label}");
        assert_eq!(
            fs::read_to_string(&aside).expect("the old target"),
            "OLD-TARGET",
            "{label}"
        );
        let new = fs::symlink_metadata(&target).expect("the new folder");
        assert!(new.is_dir(), "{label}");
        assert_eq!(new.mode() & 0o7777, 0o750, "{label}");
        assert!(names(&target).is_empty(), "{label}");
        assert!(names(moved.other.0.path()).is_empty(), "{label}");
        moved.clear();
    }
}

/// Saves over whatever is at `target`, as another program does: makes the file, folder or link
/// beside it and renames that over it. Returns what is then there.
fn save_over(target: &Path, saved: Saved) -> Option<(u64, u32)> {
    let new = target.with_file_name("another");
    match saved {
        Saved::File => fs::write(&new, "SAVED").expect("new file"),
        Saved::Folder => fs::create_dir(&new).expect("new folder"),
        Saved::Link => symlink("another-text", &new).expect("new link"),
    }
    fs::rename(&new, target).expect("save over the target");
    identity(target)
}

#[derive(Clone, Copy, Debug)]
enum Saved {
    File,
    Folder,
    Link,
}

/// A source of one of the kinds a move or copy makes anew.
fn make_source(source: &Path, kind: &str) {
    match kind {
        "file" => fs::write(source, "SOURCE").expect("source file"),
        "link" => symlink("source-text", source).expect("source link"),
        _ => fs::create_dir(source).expect("source folder"),
    }
}

/// What can be saved over a copy of a `kind` source by one rename, the same kind among them.
fn saves_over(kind: &str) -> &'static [Saved] {
    match kind {
        "file" => &[Saved::File],
        "link" => &[Saved::File, Saved::Link],
        _ => &[Saved::Folder],
    }
}

/// The one temporary name in `folder`.
fn temporary_in(folder: &Path, what: &str) -> PathBuf {
    let found: Vec<String> = names(folder)
        .into_iter()
        .filter(|name| name.starts_with(".brolga-tmp-"))
        .collect();
    let [name] = found.as_slice() else {
        panic!("{what}: temporary names {found:?}")
    };
    folder.join(name)
}

/// A move over an existing target that fails after its copy is there leaves what another program
/// saved over the copy at the target, and says where the old target is. Without such a save the
/// old target is back.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_save_over_the_target_of_a_failing_move_stays_there() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "link", "folder"] {
            // What fails the move, and the old target.
            for (cause, old) in [("locked source", "file"), ("full old folder", "unreadable")] {
                let saves = saves_over(kind).iter().copied().map(Some);
                for saved in saves.chain([None]) {
                    let what = format!("{label}, {kind}, {cause}, saved {saved:?}");
                    make_source(&source, kind);
                    if old == "file" {
                        fs::write(&target, "OLD-TARGET").expect("old target");
                    } else {
                        unreadable_folder_with_a_file(&target);
                    }
                    let (old_target, old_source) = (identity(&target), identity(&source));
                    let locked = cause == "locked source";
                    if locked {
                        fs::set_permissions(
                            moved.other.0.path(),
                            fs::Permissions::from_mode(0o500),
                        )
                        .expect("lock");
                    }
                    let mut there = None;
                    let hold = Hold::SetAside("source");
                    let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                        there = saved.and_then(|saved| save_over(&target, saved));
                    });
                    fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                        .expect("unlock");
                    assert!(status.success(), "{what}");
                    assert!(said[0].starts_with("threw "), "{what}: {said:?}");
                    assert_eq!(identity(&source), old_source, "{what}");
                    assert_eq!(names(moved.other.0.path()), ["source"], "{what}");
                    let old_at = if saved.is_some() {
                        assert_eq!(identity(&target), there, "{what}");
                        assert_eq!(names(moved.dir.0.path()).len(), 2, "{what}");
                        let aside = temporary_in(moved.dir.0.path(), &what);
                        let named = format!("suppressed-file {}", aside.display());
                        assert!(said.contains(&named), "{what}: {said:?}");
                        aside
                    } else {
                        assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                        assert_eq!(said.len(), 1, "{what}: {said:?}");
                        target.clone()
                    };
                    assert_eq!(identity(&old_at), old_target, "{what}");
                    if old == "unreadable" {
                        assert_unreadable_folder_is_whole(&old_at, &what);
                    }
                    moved.clear();
                }
            }
        }
    }
}

/// A move to a new target that fails removes the copy it made there, and not what another program
/// has saved over it since. A file saved into a copied folder keeps the folder, which the
/// exception names.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_save_over_a_new_target_of_a_failing_move_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let args = across(&source, &target, false);
    for (label, exe) in &moved.program.executables {
        // The source cannot be removed, or its time cannot be set on the copy.
        for (cause, kind) in [
            ("locked source", "file"),
            ("locked source", "link"),
            ("locked source", "folder"),
            ("old time", "file"),
            ("old time", "folder"),
        ] {
            let saves = saves_over(kind).iter().copied().map(Some);
            for saved in saves.chain([None]) {
                let what = format!("{label}, {kind}, {cause}, saved {saved:?}");
                make_source(&source, kind);
                let locked = cause == "locked source";
                let held = if locked {
                    fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500))
                        .expect("lock");
                    "source"
                } else {
                    let before_1970 = std::time::UNIX_EPOCH - Duration::from_millis(1500);
                    fs::File::open(&source)
                        .expect("open the source")
                        .set_modified(before_1970)
                        .expect("set the source's time");
                    "target"
                };
                let old_source = identity(&source);
                let mut there = None;
                let hold = Hold::SetAside(held);
                let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                    there = saved.and_then(|saved| save_over(&target, saved));
                });
                fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                    .expect("unlock");
                assert!(status.success(), "{what}");
                assert_eq!(said.len(), 1, "{what}: {said:?}");
                assert!(said[0].starts_with("threw "), "{what}: {said:?}");
                assert_eq!(identity(&source), old_source, "{what}");
                if saved.is_some() {
                    assert_eq!(identity(&target), there, "{what}");
                    assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                } else {
                    assert!(names(moved.dir.0.path()).is_empty(), "{what}");
                }
                moved.clear();
            }
        }

        let what = format!("{label}, a file saved into the new folder");
        fs::create_dir(&source).expect("source folder");
        fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500)).expect("lock");
        let hold = Hold::SetAside("source");
        let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
            fs::write(target.join("new"), "NEW").expect("save into the new folder");
        });
        fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
            .expect("unlock");
        assert!(status.success(), "{what}");
        let named = format!("suppressed-file {}", target.display());
        assert!(said.contains(&named), "{what}: {said:?}");
        assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
        assert_eq!(names(&target), ["new"], "{what}");
        moved.clear();
    }
}

/// A new target whose temporary name would pass the system's path limit is still removed when the
/// move fails, as the JVM removes it.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: the fixture's lengths are Linux's `PATH_MAX`"
)]
fn a_failing_move_removes_its_new_target_near_the_path_limit() {
    let moved = FolderMove::new();
    let source = moved.source();
    let mut long = moved.dir.0.path().to_path_buf();
    while long.as_os_str().len() + 201 < 4080 {
        long.push("d".repeat(200));
    }
    long.push("e".repeat(4088 - long.as_os_str().len() - 1));
    let target = long.join("t");
    let args = across(&source, &target, false);
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "folder"] {
            let what = format!("{label}, {kind}");
            fs::create_dir_all(&long).expect("deep folders");
            make_source(&source, kind);
            fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500))
                .expect("lock");
            let hold = Hold::SetAside("source");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {});
            fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                .expect("unlock");
            assert!(status.success(), "{what}");
            assert_eq!(said.len(), 1, "{what}: {said:?}");
            assert!(said[0].starts_with("threw "), "{what}: {said:?}");
            assert!(names(&long).is_empty(), "{what}: {:?}", names(&long));
            moved.clear();
        }
    }
}

/// A file that another program has written to since the move made it is not removed. The
/// exception names it.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_new_target_written_to_during_a_failing_move_stays() {
    use std::io::Write;

    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let args = across(&source, &target, false);
    for (label, exe) in &moved.program.executables {
        fs::write(&source, "SOURCE").expect("source file");
        fs::File::open(&source)
            .expect("open the source")
            .set_modified(std::time::UNIX_EPOCH + Duration::from_secs(946_684_800))
            .expect("set the source's time");
        fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500)).expect("lock");
        let hold = Hold::SetAside("source");
        let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
            let mut new = fs::File::options()
                .append(true)
                .open(&target)
                .expect("open the new target");
            new.write_all(b"MORE").expect("write to it");
        });
        fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
            .expect("unlock");
        assert!(status.success(), "{label}");
        let named = format!("suppressed-file {}", target.display());
        assert!(said.contains(&named), "{label}: {said:?}");
        assert_eq!(names(moved.dir.0.path()), ["target"], "{label}");
        assert_eq!(
            fs::read_to_string(&target).expect("the new target"),
            "SOURCEMORE",
            "{label}"
        );
        moved.clear();
    }
}

/// A copy that replaces an old folder takes its name before the folder turns out to hold a file.
/// What another program saves over the copy by then stays at the target, and the exception names
/// where the old folder is. Without such a save the folder is back and the copy is gone. A second
/// save can get the copy's inode number, as it does on ext4; its creation time still tells it from
/// the copy. An empty folder saved that way is kept as a file is.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `unlinkat`"
)]
fn a_save_over_a_copy_that_replaces_stays_there() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let (from, to) = (source.as_os_str(), target.as_os_str());
    for (label, exe) in &moved.program.executables {
        for (kind, options) in [
            ("file", vec!["REPLACE_EXISTING"]),
            ("file", vec!["REPLACE_EXISTING", "COPY_ATTRIBUTES"]),
            ("link", vec!["REPLACE_EXISTING", "NOFOLLOW_LINKS"]),
            ("folder", vec!["REPLACE_EXISTING"]),
            ("folder", vec!["REPLACE_EXISTING", "COPY_ATTRIBUTES"]),
            ("file", vec![]),
        ] {
            // No options stands for the copy from a stream.
            let mut args: Vec<&std::ffi::OsStr> = match options.is_empty() {
                true => vec!["stream".as_ref(), from, to],
                false => vec!["copy".as_ref(), from, to],
            };
            args.extend(options.iter().map(std::ffi::OsStr::new));
            // A second save can be given the inode number that the first one freed.
            let saves = saves_over(kind)
                .iter()
                .flat_map(|&saved| [Some((saved, 1)), Some((saved, 2))]);
            for saved in saves.chain([None]) {
                let what = format!("{label}, {kind} {options:?}, saved {saved:?}");
                make_source(&source, kind);
                unreadable_folder_with_a_file(&target);
                let old_target = identity(&target);
                let mut there = None;
                let (status, said) =
                    run_held(exe, &moved.library, &args, Hold::Removal, &[], |_| {
                        // Creation times come from a clock that moves every few milliseconds.
                        std::thread::sleep(Duration::from_millis(20));
                        for _ in 0..saved.map_or(0, |(_, times)| times) {
                            there = saved.and_then(|(saved, _)| save_over(&target, saved));
                        }
                    });
                assert!(status.success(), "{what}");
                assert_eq!(said[0], "threw null", "{what}");
                let old_at = if saved.is_some() {
                    assert_eq!(identity(&target), there, "{what}");
                    assert_eq!(names(moved.dir.0.path()).len(), 2, "{what}");
                    let aside = temporary_in(moved.dir.0.path(), &what);
                    let named = format!("suppressed-file {}", aside.display());
                    assert!(said.contains(&named), "{what}: {said:?}");
                    aside
                } else {
                    assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                    assert_eq!(said.len(), 1, "{what}: {said:?}");
                    target.clone()
                };
                assert_eq!(identity(&old_at), old_target, "{what}");
                assert_unreadable_folder_is_whole(&old_at, &what);
                moved.clear();
            }
        }
    }
}

/// A stream that closes what it writes to, fails with part written or keeps it, over an old folder
/// that turns out to hold a file, leaves the folder and nothing of the copy.
#[test]
fn a_stream_that_is_refused_by_an_old_folder_leaves_no_copy() {
    let program = Program::compile("FilesMoveRaces");
    for (label, exe) in &program.executables {
        for (kind, expected) in [
            // The stream's own file is still open and reads the source's first byte.
            ("closes", vec!["threw null", "its file reads 83"]),
            ("fails", vec!["threw cut short"]),
            ("keeps", vec!["threw null", "a late write was refused"]),
        ] {
            let what = format!("{label}, a stream that {kind}");
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let (source, target) = (dir.0.path().join("source"), dir.0.path().join("target"));
            fs::write(&source, "SOURCE").expect("source");
            unreadable_folder_with_a_file(&target);
            let old_target = identity(&target);
            let args = [
                "stream".as_ref(),
                source.as_os_str(),
                target.as_os_str(),
                kind.as_ref(),
            ];
            let mut program = Supervised::start_ready(exe, &args, PROGRAM_DEADLINE);
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            assert_eq!(said, expected, "{what}");
            assert_eq!(names(dir.0.path()), ["source", "target"], "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_unreadable_folder_is_whole(&target, &what);
        }
    }
}

/// A copy from a stream has its temporary name for as long as the stream takes. What another program
/// saves there meanwhile is not taken for the copy: when the old folder then turns out to hold a
/// file, the saved file stays at the target.
#[test]
fn a_save_over_a_copy_while_the_stream_is_read_stays() {
    let program = Program::compile("FilesMoveRaces");
    let tools = ScratchDir(TempDir::new().expect("scratch dir"));
    let linux =
        on_linux("Linux only: a preloaded library reports creation times as APFS does itself");
    let library = linux.then(|| fail_calls_library(tools.0.path()));
    let envs: &[(&str, &str)] = if linux {
        &[("BIRTH_FOLLOWS_MODIFIED", "1")]
    } else {
        &[]
    };
    for (label, exe) in &program.executables {
        // A copy of the pipe itself with its attributes is given its times before it is refused.
        for (preserve, save) in [(false, true), (false, false), (true, true), (true, false)] {
            let what = format!("{label}, preserve {preserve}, saved {save}");
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let (source, target) = (dir.0.path().join("source"), dir.0.path().join("target"));
            let name = c_path(&source);
            // SAFETY: `name` is a NUL-terminated path.
            let rc = unsafe { libc::mkfifo(name.as_ptr(), 0o666) };
            assert_eq!(rc, 0, "mkfifo: {}", std::io::Error::last_os_error());
            // SAFETY: `name` is a NUL-terminated path, and both times are omitted or given.
            let rc = unsafe {
                let omit = libc::timespec {
                    tv_sec: 0,
                    tv_nsec: libc::UTIME_OMIT,
                };
                let old = libc::timespec {
                    tv_sec: 946_684_800,
                    tv_nsec: 0,
                };
                libc::utimensat(libc::AT_FDCWD, name.as_ptr(), [omit, old].as_ptr(), 0)
            };
            assert_eq!(rc, 0, "utimensat: {}", std::io::Error::last_os_error());
            unreadable_folder_with_a_file(&target);
            let old_target = identity(&target);
            let mut args = vec![
                if preserve { "copy" } else { "stream" }.as_ref(),
                source.as_os_str(),
                target.as_os_str(),
            ];
            if preserve {
                args.extend(["REPLACE_EXISTING", "COPY_ATTRIBUTES"].map(std::ffi::OsStr::new));
            }
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                envs,
                library.as_deref(),
            );
            // Both ends stay open, so the stream does not end before the save.
            let mut feed = fs::OpenOptions::new()
                .read(true)
                .write(true)
                .open(&source)
                .expect("open the pipe");
            std::io::Write::write_all(&mut feed, b"PART").expect("feed the stream");
            let started = std::time::Instant::now();
            let copy = loop {
                let written = names(dir.0.path())
                    .into_iter()
                    .find(|n| n.starts_with(".brolga-tmp-"))
                    .map(|n| dir.0.path().join(n));
                // A copy first sets the old folder aside and puts it back, under such a name too.
                if let Some(copy) = written
                    && fs::read(&copy).is_ok_and(|read| read == b"PART")
                {
                    break copy;
                }
                assert!(started.elapsed() < Duration::from_secs(60), "{what}");
                std::thread::sleep(Duration::from_millis(1));
            };
            let there = save.then(|| {
                // Creation times come from a clock that moves every few milliseconds.
                std::thread::sleep(Duration::from_millis(20));
                save_over(&copy, Saved::File)
            });
            drop(feed);
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            assert_eq!(
                said.first().map(String::as_str),
                Some("threw null"),
                "{what}"
            );
            let old_at = match there {
                Some(there) => {
                    assert_eq!(identity(&target), there, "{what}: {said:?}");
                    assert_eq!(fs::read(&target).expect("theirs"), b"SAVED", "{what}");
                    let aside = temporary_in(dir.0.path(), &what);
                    let named = format!("suppressed-file {}", aside.display());
                    assert!(said.contains(&named), "{what}: {said:?}");
                    aside
                }
                None => {
                    assert_eq!(names(dir.0.path()), ["source", "target"], "{what}");
                    assert_eq!(said.len(), 1, "{what}: {said:?}");
                    target.clone()
                }
            };
            assert_eq!(identity(&old_at), old_target, "{what}");
            assert_unreadable_folder_is_whole(&old_at, &what);
        }
    }
}

/// A copy to a new target writes it in place and removes it when it fails, unless another program
/// has saved over it by then. Reading this process's memory from its start fails.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: `/proc/self/mem`, and a preloaded library holds Linux's `renameat2`"
)]
fn a_save_over_a_new_target_of_a_failing_copy_stays() {
    let moved = FolderMove::new();
    let target = moved.target();
    for (label, exe) in &moved.program.executables {
        for preserve in [false, true] {
            let mut args: Vec<&std::ffi::OsStr> = vec![
                "copy".as_ref(),
                "/proc/self/mem".as_ref(),
                target.as_os_str(),
            ];
            if preserve {
                args.push("COPY_ATTRIBUTES".as_ref());
            }
            for saved in [Some(Saved::File), None] {
                let what = format!("{label}, preserve {preserve}, saved {saved:?}");
                let mut there = None;
                let hold = Hold::SetAside("target");
                let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                    there = saved.and_then(|saved| save_over(&target, saved));
                });
                assert!(status.success(), "{what}");
                assert_eq!(said, ["threw Input/output error"], "{what}");
                if saved.is_some() {
                    assert_eq!(identity(&target), there, "{what}");
                    assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                } else {
                    assert!(names(moved.dir.0.path()).is_empty(), "{what}");
                }
                moved.clear();
            }
        }
    }
}

/// What another program writes into a copy in place, which keeps the copy's inode number and
/// creation time, is not removed. The exception names the file.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2` and `unlinkat`"
)]
fn a_write_in_place_over_a_copy_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let (from, to) = (source.as_os_str(), target.as_os_str());
    let write_in_place = || {
        // Modification times come from a clock that moves every few milliseconds.
        std::thread::sleep(Duration::from_millis(20));
        fs::write(&target, "SAVED").expect("write into the copy");
    };
    for (label, exe) in &moved.program.executables {
        // A copy that replaces an old folder, which turns out to hold a file.
        for options in [
            vec!["copy", "REPLACE_EXISTING"],
            vec!["copy", "REPLACE_EXISTING", "COPY_ATTRIBUTES"],
            vec!["stream"],
        ] {
            let what = format!("{label}, {options:?}");
            let mut args: Vec<&std::ffi::OsStr> = vec![options[0].as_ref(), from, to];
            args.extend(options[1..].iter().map(std::ffi::OsStr::new));
            make_source(&source, "file");
            unreadable_folder_with_a_file(&target);
            let old_target = identity(&target);
            let (status, said) = run_held(exe, &moved.library, &args, Hold::Removal, &[], |_| {
                write_in_place();
            });
            assert!(status.success(), "{what}");
            assert_eq!(said[0], "threw null", "{what}");
            let aside = temporary_in(moved.dir.0.path(), &what);
            assert_eq!(
                fs::read_to_string(&aside).expect("theirs"),
                "SAVED",
                "{what}"
            );
            let named = format!("suppressed-file {}", aside.display());
            assert!(said.contains(&named), "{what}: {said:?}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_unreadable_folder_is_whole(&target, &what);
            moved.clear();
        }

        // A new target of a copy or move that fails: reading this process's memory from its
        // start fails, and a time before 1970 with a fraction cannot be set.
        for (mode, option, old_time) in [
            ("copy", None, false),
            ("copy", Some("COPY_ATTRIBUTES"), true),
            ("across", None, true),
        ] {
            let what = format!("{label}, a new target, {mode} {option:?}, old time {old_time}");
            let read_from = if old_time {
                make_source(&source, "file");
                let before_1970 = std::time::UNIX_EPOCH - Duration::from_millis(1500);
                fs::File::open(&source)
                    .expect("open the source")
                    .set_modified(before_1970)
                    .expect("set the source's time");
                from
            } else {
                "/proc/self/mem".as_ref()
            };
            let mut args: Vec<&std::ffi::OsStr> = vec![mode.as_ref(), read_from, to];
            args.extend(option.map(std::ffi::OsStr::new));
            let hold = Hold::SetAside("target");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                write_in_place();
            });
            assert!(status.success(), "{what}");
            let named = format!("suppressed-file {}", target.display());
            assert!(said.contains(&named), "{what}: {said:?}");
            assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
            assert_eq!(
                fs::read_to_string(&target).expect("theirs"),
                "SAVED",
                "{what}"
            );
            moved.clear();
        }
    }
}

/// A file or folder that another program makes in the place of a new target, once that is removed,
/// stays, also with the same inode number and an earlier time within the second of the source's.
/// One saved in place with an odd second just before the copy's time stays too, and is named: a
/// file system with coarse times cuts a time down to an even second only.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_save_with_an_earlier_time_over_a_new_target_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let args = across(&source, &target, false);
    let whole = std::time::UNIX_EPOCH + Duration::from_secs(946_684_800);
    for (label, exe) in &moved.program.executables {
        for (kind, remade) in [
            ("file", true),
            ("folder", true),
            ("file", false),
            ("folder", false),
        ] {
            let what = format!("{label}, {kind}, remade {remade}");
            make_source(&source, kind);
            fs::File::open(&source)
                .expect("open the source")
                .set_modified(whole + Duration::from_millis(500))
                .expect("set the source's time");
            fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o500))
                .expect("lock");
            let mut there = None;
            let hold = Hold::SetAside("source");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                // Creation times come from a clock that moves every few milliseconds.
                std::thread::sleep(Duration::from_millis(20));
                if remade {
                    if kind == "file" {
                        fs::remove_file(&target).expect("remove the new target");
                        fs::write(&target, "SAVED").expect("make it anew");
                    } else {
                        fs::remove_dir(&target).expect("remove the new target");
                        fs::create_dir(&target).expect("make it anew");
                    }
                } else if kind == "file" {
                    fs::write(&target, "SAVED").expect("write in place");
                }
                let saved_at = if remade {
                    whole
                } else {
                    whole - Duration::from_secs(1)
                };
                fs::File::open(&target)
                    .expect("open the saved file")
                    .set_modified(saved_at)
                    .expect("set an earlier time");
                there = identity(&target);
            });
            fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                .expect("unlock");
            assert!(status.success(), "{what}");
            assert!(said[0].starts_with("threw "), "{what}: {said:?}");
            let named = [
                format!("suppressed-file {}", target.display()),
                "suppressed-other null".to_owned(),
            ];
            let named: &[String] = if remade { &[] } else { &named };
            assert_eq!(&said[1..], named, "{what}");
            assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
            assert_eq!(identity(&target), there, "{what}");
            moved.clear();
        }
    }
}

/// When a new file or folder cannot be restricted to its owner, what was made is removed, and what
/// another program has saved over it by then stays.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails `fchmod`"
)]
fn a_save_over_a_file_that_cannot_be_restricted_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let (from, to) = (source.as_os_str(), target.as_os_str());
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "folder"] {
            for (mode, option) in [("copy", "COPY_ATTRIBUTES"), ("across", "")] {
                // A new target that another program saves over, one that it leaves alone, and a
                // copy under a temporary name beside an old target.
                for (saved, replace) in [(true, false), (false, false), (false, true)] {
                    let what = format!("{label}, {kind}, {mode}, saved {saved}, replace {replace}");
                    make_source(&source, kind);
                    if replace {
                        fs::write(&target, "OLD-TARGET").expect("old target");
                    }
                    let (old_target, old_source) = (identity(&target), identity(&source));
                    let mut args: Vec<&std::ffi::OsStr> = vec![mode.as_ref(), from, to];
                    if !option.is_empty() {
                        args.push(option.as_ref());
                    }
                    if replace {
                        args.push("REPLACE_EXISTING".as_ref());
                    }
                    let mut there = None;
                    let hold = Hold::Restriction;
                    let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                        if saved {
                            let saved = match kind {
                                "file" => Saved::File,
                                _ => Saved::Folder,
                            };
                            there = save_over(&target, saved);
                        }
                    });
                    assert!(status.success(), "{what}");
                    assert_eq!(said, ["threw Operation not permitted"], "{what}");
                    assert_eq!(identity(&source), old_source, "{what}");
                    if saved {
                        assert_eq!(identity(&target), there, "{what}");
                    } else {
                        assert_eq!(identity(&target), old_target, "{what}");
                    }
                    let left: &[&str] = if saved || replace { &["target"] } else { &[] };
                    assert_eq!(names(moved.dir.0.path()), left, "{what}");
                    moved.clear();
                }
            }
        }
    }
}

/// What was made and cannot be looked at is left at a new target, which the exception names. Under
/// a temporary name, which no other program uses, it is removed.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails Linux's `statx`"
)]
fn a_new_file_that_cannot_be_looked_at_is_left_only_at_the_target() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "folder"] {
            for replace in [false, true] {
                let what = format!("{label}, {kind}, replace {replace}");
                make_source(&source, kind);
                if replace {
                    fs::write(&target, "OLD-TARGET").expect("old target");
                }
                let old_target = identity(&target);
                let args = across(&source, &target, replace);
                let failing = if replace {
                    "/.brolga-tmp-"
                } else {
                    target.to_str().expect("UTF-8 target path")
                };
                let envs = [("FAIL_STATX_OF", failing)];
                let mut program = Supervised::start_ready_with(
                    exe,
                    &args,
                    PROGRAM_DEADLINE,
                    &envs,
                    Some(&moved.library),
                );
                let said = program.rest();
                let (status, overdue) = program.finish();
                assert!(status.success() && !overdue, "{what}");
                assert_eq!(said[0], "threw Input/output error", "{what}: {said:?}");
                if replace {
                    assert_eq!(said.len(), 1, "{what}: {said:?}");
                    assert_eq!(identity(&target), old_target, "{what}");
                    assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                } else {
                    let named = format!("suppressed-file {}", target.display());
                    assert!(said.contains(&named), "{what}: {said:?}");
                    assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
                }
                moved.clear();
            }
        }
    }
}

/// A folder that another program makes in the place of a new, empty target folder stays when the
/// attributes of that folder cannot be set, also with the same inode number.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_folder_made_anew_over_a_new_target_folder_stays() {
    let moved = FolderMove::new();
    let (source, target) = (moved.source(), moved.target());
    let (from, to) = (source.as_os_str(), target.as_os_str());
    for (label, exe) in &moved.program.executables {
        for (mode, option) in [("copy", Some("COPY_ATTRIBUTES")), ("across", None)] {
            let what = format!("{label}, {mode}");
            make_source(&source, "folder");
            let before_1970 = std::time::UNIX_EPOCH - Duration::from_millis(1500);
            fs::File::open(&source)
                .expect("open the source")
                .set_modified(before_1970)
                .expect("set the source's time");
            let mut args: Vec<&std::ffi::OsStr> = vec![mode.as_ref(), from, to];
            args.extend(option.map(std::ffi::OsStr::new));
            let mut there = None;
            let hold = Hold::SetAside("target");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                fs::remove_dir(&target).expect("remove the new folder");
                // Creation times come from a clock that moves every few milliseconds.
                std::thread::sleep(Duration::from_millis(20));
                fs::create_dir(&target).expect("another folder");
                fs::set_permissions(&target, fs::Permissions::from_mode(0o711)).expect("its mode");
                there = identity(&target);
            });
            assert!(status.success(), "{what}");
            assert_eq!(said.len(), 1, "{what}: {said:?}");
            assert_eq!(identity(&target), there, "{what}");
            assert_eq!(names(moved.dir.0.path()), ["target"], "{what}");
            moved.clear();
        }
    }
}

/// A move inside one file system whose undo brings another program's save back to the source's
/// name says so.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `unlinkat`"
)]
fn a_move_says_when_what_it_brought_back_is_not_the_source() {
    let moved = FolderMove::new();
    let (source, target) = (moved.dir.0.path().join("source"), moved.target());
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "link", "folder"] {
            let saves = saves_over(kind).iter().copied().map(Some);
            for saved in saves.chain([None]) {
                let what = format!("{label}, {kind}, saved {saved:?}");
                make_source(&source, kind);
                unreadable_folder_with_a_file(&target);
                let (old_target, old_source) = (identity(&target), identity(&source));
                let mut there = None;
                let (status, said) =
                    run_held(exe, &moved.library, &args, Hold::Removal, &[], |_| {
                        there = saved.and_then(|saved| save_over(&target, saved));
                    });
                assert!(status.success(), "{what}");
                if saved.is_some() {
                    let back = format!("suppressed-file {}", source.display());
                    let from = format!("suppressed-other {}", target.display());
                    assert_eq!(said, ["threw null".to_owned(), back, from], "{what}");
                    assert_eq!(identity(&source), there, "{what}");
                } else {
                    assert_eq!(said, ["threw null"], "{what}");
                    assert_eq!(identity(&source), old_source, "{what}");
                }
                assert_eq!(identity(&target), old_target, "{what}");
                assert_unreadable_folder_is_whole(&target, &what);
                moved.clear();
            }
        }
    }
}

/// `java.io.File` gives the name of the file it lists also on a volume that finds no file by the
/// composed name, or another one. The JVM lists the composed name there (decision 0077), so there
/// is no comparison with it. HFS+ has old Unicode tables, and Linux has none.
#[test]
fn a_listed_name_is_the_files_where_the_composed_one_is_not() {
    let program = Program::compile("ListedNamesApart");
    let volume = platform::Volume::small("HFS+");
    let scratch = TempDir::new().expect("scratch dir");
    let root = volume
        .as_ref()
        .map_or_else(|| scratch.path().to_owned(), platform::Volume::path);
    let name = "true false
listed true true
canonical true true
second true
2 names true true
folder true true true false
";
    let expected = format!("{name}{name}composed {}\n", volume.is_some());
    for (number, (label, exe)) in program.executables.iter().enumerate() {
        let folder = root.join(number.to_string());
        fs::create_dir(&folder).expect("a folder on the volume");
        let output = Command::new(exe)
            .arg(&folder)
            .env("LC_ALL", "C.UTF-8")
            .test_output(label);
        assert!(output.status.success(), "{label}: {output:?}");
        assert_eq!(String::from_utf8_lossy(&output.stdout), expected, "{label}");
    }
}

/// A move to another volume keeps a file's resource fork, also when nobody may write the file, or
/// fails and leaves the source and the target as they were (decision 0168). The JVM deletes the
/// source of a fork that does not fit, so there is no comparison with it. The volumes are smaller
/// than the large fork, and only macOS can make them.
#[test]
fn a_move_to_a_small_volume_keeps_the_resource_fork_or_the_source() {
    let mut program = None;
    let small: Vec<u8> = (0..300_u32).map(|i| (i % 251) as u8).collect();
    let large = small.repeat(30_000);
    for file_system in ["HFS+", "ExFAT"] {
        let Some(volume) = platform::Volume::small(file_system) else {
            return;
        };
        let program = program.get_or_insert_with(|| Program::compile("MoveToVolume"));
        let sources = TempDir::new().expect("scratch dir");
        // The system keeps folders of its own at the top of a volume.
        let folder = volume.path().join("folder");
        fs::create_dir(&folder).expect("a folder on the volume");
        let (source, target) = (sources.path().join("source"), folder.join("target"));
        for (label, exe) in &program.executables {
            // HFS+ refuses to say whether a folder has a fork, which is not a fork that is lost.
            fs::create_dir(&target).expect("a folder to move back");
            let output = Command::new(exe)
                .args([&target, &source])
                .test_output(&format!("{label}, a folder from {file_system}"));
            assert_eq!(
                output.stdout, b"moved\n",
                "{label}, {file_system}: {output:?}"
            );
            assert!(
                !target.exists(),
                "{label}, {file_system}: the folder is still there"
            );
            fs::remove_dir(&source).expect("the folder arrived");
            for (fork, mode, replaces) in [
                (&small, 0o644, false),
                (&small, 0o444, false),
                (&small, 0o644, true),
                (&large, 0o644, false),
                (&large, 0o444, true),
            ] {
                let what = format!(
                    "{label}, {file_system}, a fork of {} bytes, mode {mode:o}, replacing {replaces}",
                    fork.len()
                );
                fs::write(&source, "new").expect("the source");
                fs::write(source.join("..namedfork/rsrc"), fork).expect("its fork");
                fs::set_permissions(&source, fs::Permissions::from_mode(mode)).expect("its mode");
                if replaces {
                    fs::write(&target, "old").expect("the old target");
                }
                let before = names(&folder);
                let mut command = Command::new(exe);
                command.args([&source, &target]);
                command.args(replaces.then_some("replace"));
                let output = command.test_output(&what);
                let said = String::from_utf8_lossy(&output.stdout);
                if fork.len() == small.len() {
                    assert_eq!(said, "moved\n", "{what}: {output:?}");
                    assert!(!source.exists(), "{what}: the source is still there");
                    assert_eq!(fs::read(&target).expect("the target"), b"new", "{what}");
                    assert!(volume.resource_fork(&target) == *fork, "{what}: the fork");
                    fs::remove_file(&target).expect("the target goes");
                } else {
                    assert_eq!(said, "failed\n", "{what}: {output:?}");
                    assert_eq!(fs::read(&source).expect("the source"), b"new", "{what}");
                    assert!(volume.resource_fork(&source) == *fork, "{what}: the fork");
                    assert_eq!(names(&folder), before, "{what}: {output:?}");
                    if replaces {
                        assert_eq!(
                            fs::read(&target).expect("the target"),
                            b"old",
                            "{what}: {output:?}"
                        );
                        fs::remove_file(&target).expect("the target goes");
                    }
                    fs::remove_file(&source).expect("the source goes");
                }
                assert!(names(&folder).is_empty(), "{what}: {:?}", names(&folder));
            }
        }
    }
}

/// The names under `folder`, each with what macOS keeps about it, and a file's contents.
fn mac_details(volume: &platform::Volume, folder: &Path, name: &str, lines: &mut Vec<String>) {
    // The system adds a companion to a file with attributes on ExFAT. A companion has none itself.
    if name.contains("/._") {
        return;
    }
    let meta = fs::symlink_metadata(folder).expect("an entry");
    let details = volume.details(folder, |seconds| seconds > SET_BY_A_CASE);
    lines.push(format!("{name} {details}"));
    if meta.is_file() && meta.mode() & 0o400 != 0 {
        let text = String::from_utf8_lossy(&fs::read(folder).expect("read")).into_owned();
        lines.push(format!("{name} holds {text:?}"));
    }
    if meta.is_dir() {
        // A folder that cannot be listed gets its mode back with the time it had.
        let listed = with_access(folder, meta.mode(), 0o500, || {
            let mut names: Vec<_> = fs::read_dir(folder)
                .expect("list")
                .map(|e| e.expect("entry").file_name().into_string().expect("UTF-8"))
                .collect();
            names.sort();
            names
        });
        for child in listed {
            let path = folder.join(&child);
            with_access(folder, meta.mode(), 0o500, || {
                mac_details(volume, &path, &format!("{name}/{child}"), lines);
            });
        }
    }
}

/// The steps that give the source of a case what only macOS keeps.
const MAC_SOURCES: &[(&str, &[&[&str]])] = &[
    ("flags", &[&["/usr/bin/chflags", "nodump,hidden,opaque"]]),
    ("uchg", &[&["/usr/bin/chflags", "uchg,hidden"]]),
    ("uappnd", &[&["/usr/bin/chflags", "uappnd"]]),
    ("marked", &[QUARANTINE]),
    (
        "marked and read-only",
        &[QUARANTINE, &["/bin/chmod", "444"]],
    ),
    (
        "list",
        &[&["/bin/chmod", "+a", "everyone deny delete_child"]],
    ),
    ("fork", &[]),
    ("set-id", &[&["/bin/chmod", "6755"]]),
];

const QUARANTINE: &[&str] = &[
    "/usr/bin/xattr",
    "-w",
    "com.apple.quarantine",
    "0081;5f000000;Browser;",
];

/// Copies and moves keep the flags, times, extended attributes, quarantine mark, resource fork and
/// access control list that the JVM keeps, in one volume and to another of each kind, and fail with
/// its messages. A locked copy gets its lock last, so one that fails leaves nothing behind.
#[test]
fn copies_and_moves_on_macos_keep_what_the_jvm_keeps() {
    let mut program = None;
    // The first volume is only there for its helpers.
    for (file_system, across) in [
        ("APFS", false),
        ("APFS", true),
        ("HFS+", true),
        ("ExFAT", true),
    ] {
        let Some(volume) = platform::Volume::small(file_system) else {
            return;
        };
        let program = program.get_or_insert_with(|| Program::compile("FilesCopyMove"));
        let to = if across { "other/" } else { "" };
        let mut cases: Vec<(&str, String)> = Vec::new();
        for &(source, _) in MAC_SOURCES {
            for call in [
                format!("copy s {to}new"),
                format!("copy s {to}new COPY_ATTRIBUTES"),
                format!("copy s {to}t REPLACE_EXISTING COPY_ATTRIBUTES"),
                format!("move s {to}new"),
            ] {
                cases.push((source, call));
            }
        }
        // The JVM deletes the old target before it finds that it cannot move a locked file.
        for source in ["flags", "marked", "fork"] {
            cases.push((source, format!("move s {to}t REPLACE_EXISTING")));
        }
        for call in [
            "copy s {}full REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy s {}no/child COPY_ATTRIBUTES",
            "copy s {}no/child",
            "copy s {}loop/child REPLACE_EXISTING COPY_ATTRIBUTES",
            "copy s {}t/child COPY_ATTRIBUTES",
            "copy s {}readonly/new COPY_ATTRIBUTES",
            "copy s {}closed/new COPY_ATTRIBUTES",
            "copy s {}locked REPLACE_EXISTING",
            "move s {}locked REPLACE_EXISTING",
            "write - {}locked",
            "delete - {}locked",
            "move s S",
            "move s S REPLACE_EXISTING",
            "move s S ATOMIC_MOVE",
            "copy s S COPY_ATTRIBUTES",
            "copy past {}new COPY_ATTRIBUTES",
            "move past {}new",
            "copy large {}new COPY_ATTRIBUTES",
        ] {
            // ExFAT keeps no modes, and nothing in a folder is out of reach there.
            let modes = ["full", "readonly", "closed"]
                .iter()
                .any(|n| call.contains(n));
            if !(modes && file_system == "ExFAT") {
                cases.push(("uchg", call.replace("{}", to)));
            }
        }
        // An image of 5 MiB cannot take the large fork, and the scratch folder can.
        cases.retain(|(_, call)| across || !call.contains("large"));

        let run = |launch: &dyn Fn(&Path) -> std::process::Output| {
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let here = dir.0.path();
            let there = tempfile::tempdir_in(volume.path()).expect("a folder on the volume");
            let there = ScratchDir(there);
            let there = there.0.path();
            symlink(there, here.join("other")).expect("link to the volume");
            let mut calls = String::new();
            for (n, (kind, call)) in cases.iter().enumerate() {
                let (near, far) = (here.join(format!("c{n}")), there.join(format!("c{n}")));
                for folder in [&near, &far] {
                    fs::create_dir(folder).expect("case folder");
                }
                mac_case(
                    &volume,
                    kind,
                    &near,
                    if across { &far } else { &near },
                    call,
                );
                calls += &format!("{call}\n");
            }
            fs::write(here.join("cases"), calls).expect("write cases");
            let output = launch(here);
            let mut after = Vec::new();
            for (n, (kind, call)) in cases.iter().enumerate() {
                let mut lines = vec![format!("{kind}: {call}")];
                for (folder, name) in [(here, "near"), (there, "far")] {
                    let folder = folder.join(format!("c{n}"));
                    mac_details(&volume, &folder, name, &mut lines);
                    // A locked file cannot be cleaned up.
                    for name in ["s", "S", "new", "t", "locked"] {
                        let path = folder.join(name);
                        if fs::symlink_metadata(&path).is_ok() {
                            volume.change(&["/usr/bin/chflags", "0"], &path);
                        }
                    }
                }
                after.push(lines);
            }
            (output, after)
        };
        let (said, theirs) = run(&|dir| program.on_the_jvm(dir, UMASK));
        for (label, exe) in &program.executables {
            let what = format!("{label}, {file_system}, another volume: {across}");
            let (output, ours) = run(&|dir| program.natively(exe, dir, UMASK));
            assert_same_output(&what, &output, &said);
            for (ours, theirs) in ours.iter().zip(&theirs) {
                assert_eq!(ours, theirs, "{what}");
            }
        }
    }
}

/// Builds one case of [`copies_and_moves_on_macos_keep_what_the_jvm_keeps`]: the source `s` of this
/// `kind` in `near`, and what `call` names in `far`.
fn mac_case(volume: &platform::Volume, kind: &str, near: &Path, far: &Path, call: &str) {
    let write = |path: PathBuf, text: &str| {
        fs::write(&path, text).expect("write");
        path
    };
    let modified = |path: &Path, seconds, nanos| {
        fs::File::open(path)
            .and_then(|f| f.set_modified(modified_at(seconds, nanos)))
            .expect("set time");
    };
    let source = write(near.join("s"), "S");
    platform::set_attribute(&source, "org.brolga.note", b"kept").expect("an attribute");
    if kind == "fork" {
        fs::write(source.join("..namedfork/rsrc"), "f".repeat(3000)).expect("a resource fork");
    }
    modified(&source, 981_173_106, 123_456_789);
    let (_, steps) = MAC_SOURCES
        .iter()
        .find(|(name, _)| *name == kind)
        .expect("a kind of source");
    for step in *steps {
        volume.change(step, &source);
    }
    if call.contains("past") {
        modified(&write(near.join("past"), "P"), -2, 500_000_000);
    }
    if call.contains("large") {
        let large = write(near.join("large"), "L");
        fs::write(large.join("..namedfork/rsrc"), vec![b'f'; 8 << 20]).expect("a resource fork");
    }
    write(far.join("t"), "T");
    if call.contains("locked") {
        volume.change(
            &["/usr/bin/chflags", "uchg"],
            &write(far.join("locked"), "K"),
        );
    }
    if call.contains("loop") {
        symlink("loop", far.join("loop")).expect("symlink");
    }
    for (name, mode) in [("full", 0o300), ("readonly", 0o555), ("closed", 0)] {
        if call.contains(name) {
            let folder = far.join(name);
            fs::create_dir(&folder).expect("a folder");
            write(folder.join("x"), "X");
            fs::set_permissions(&folder, fs::Permissions::from_mode(mode)).expect("its mode");
        }
    }
}

/// A folder that holds only `._x` is not empty, so nothing replaces it (decision 0168). On macOS the
/// JVM's does, because the system removes such a folder together with `._x`.
#[test]
fn a_folder_that_holds_only_a_companion_file_is_not_replaced() {
    let program = Program::compile("FilesCopyMove");
    for (label, exe) in &program.executables {
        let dir = TempDir::new().expect("scratch dir");
        let mut calls = String::new();
        for (n, call) in ["copy f", "copy d", "move f", "move d"].iter().enumerate() {
            let folder = dir.path().join(format!("c{n}"));
            fs::create_dir_all(folder.join("t")).expect("the target");
            fs::create_dir(folder.join("d")).expect("a source folder");
            fs::write(folder.join("f"), "F").expect("a source file");
            fs::write(folder.join("t/._x"), "X").expect("the companion");
            calls += &format!("{call} t REPLACE_EXISTING\n");
        }
        fs::write(dir.path().join("cases"), calls).expect("write cases");
        let output = program.natively(exe, dir.path(), UMASK);
        let said = String::from_utf8_lossy(&output.stdout);
        assert_eq!(said.lines().count(), 4, "{label}: {output:?}");
        for (n, line) in said.lines().enumerate() {
            let folder = dir.path().join(format!("c{n}"));
            let refused = format!("java.nio.file.DirectoryNotEmptyException: c{n}/t");
            assert!(line.ends_with(&refused), "{label}: {line}");
            assert_eq!(names(&folder), ["d", "f", "t"], "{label}: {line}");
            let kept = fs::read(folder.join("t/._x")).expect("the companion");
            assert_eq!(kept, b"X", "{label}: {line}");
        }
    }
}

/// Copies and moves replace targets whose path or name leaves no room for a longer name beside them,
/// and a folder renamed or replaced while a stream is read gets the copy where it went.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: the fixture's lengths are Linux's `PATH_MAX`"
)]
fn targets_near_the_path_limit_are_replaced_as_on_the_jvm() {
    let program = Program::compile("FilesDeepTargets").with_utf8_file_names();
    program_matches_openjdk(&program, &[], &[UMASK]);
}

/// A folder under `top` whose path is so long that no temporary name fits beside a file in it,
/// and a path of one more name still does.
fn folder_near_the_path_limit(top: &Path) -> PathBuf {
    let mut long = top.to_path_buf();
    while long.as_os_str().len() + 201 < 4080 {
        long.push("d".repeat(200));
    }
    long.push("e".repeat(4088 - long.as_os_str().len() - 1));
    long
}

/// A copy or move that fails near the path limit keeps the old target and leaves nothing beside
/// it: a source that cannot be read, and an old folder that turns out to hold a file.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: `/proc/self/mem` and Linux's `PATH_MAX`"
)]
fn a_failing_copy_near_the_path_limit_leaves_the_target() {
    let moved = FolderMove::new();
    let source = moved.source();
    let long = folder_near_the_path_limit(moved.dir.0.path());
    let target = long.join("t");
    let unreadable = Path::new("/proc/self/mem");
    for (label, exe) in &moved.program.executables {
        fs::create_dir_all(&long).expect("deep folders");
        for (mode, from, replace) in [
            ("copy", unreadable, true),
            ("copy", unreadable, false),
            ("copy", source.as_path(), true),
            ("stream", source.as_path(), true),
            ("across", source.as_path(), true),
        ] {
            let what = format!("{label}, {mode} from {from:?}, replace {replace}");
            let fails_to_read = from == unreadable;
            fs::write(&source, "SOURCE").expect("source");
            if !fails_to_read {
                unreadable_folder_with_a_file(&target);
            } else if replace {
                fs::write(&target, "OLD-TARGET").expect("old target");
            }
            let old_target = identity(&target);
            let mut args = vec![mode.as_ref(), from.as_os_str(), target.as_os_str()];
            if replace && mode != "stream" {
                args.push("REPLACE_EXISTING".as_ref());
            }
            let mut program = Supervised::start_ready(exe, &args, PROGRAM_DEADLINE);
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            let expected = if fails_to_read {
                "threw Input/output error"
            } else {
                "threw null"
            };
            assert_eq!(said, [expected], "{what}");
            assert_eq!(identity(&target), old_target, "{what}");
            assert_eq!(fs::read_to_string(&source).expect("source"), "SOURCE");
            if replace {
                assert_eq!(names(&long), ["t"], "{what}");
            } else {
                assert!(names(&long).is_empty(), "{what}: {:?}", names(&long));
            }
            if !fails_to_read {
                assert_unreadable_folder_is_whole(&target, &what);
                fs::remove_dir_all(&target).expect("remove the old folder");
            } else if replace {
                assert_eq!(fs::read_to_string(&target).expect("old"), "OLD-TARGET");
                fs::remove_file(&target).expect("remove the old target");
            }
        }
        moved.clear();
    }
}

/// Renames `folder` to `moved` and puts a new folder in its place, with another file at `t` and
/// at each temporary name that `folder` held. Returns what the new folder holds.
fn replace_with_decoys(folder: &Path, moved: &Path) -> Vec<(String, Option<(u64, u32)>)> {
    let mut decoys: Vec<String> = names(folder);
    decoys.retain(|name| name.starts_with(".brolga-tmp-"));
    assert!(!decoys.is_empty(), "a temporary name in {folder:?}");
    decoys.push("t".to_owned());
    fs::rename(folder, moved).expect("rename the folder");
    fs::create_dir(folder).expect("a new folder");
    for name in &decoys {
        fs::write(folder.join(name), "DECOY").expect("a decoy");
    }
    names(folder)
        .into_iter()
        .map(|name| {
            let held = identity(&folder.join(&name));
            (name, held)
        })
        .collect()
}

/// Every file of [`replace_with_decoys`] is as it was made, and there is no other.
fn assert_decoys_stay(folder: &Path, decoys: &[(String, Option<(u64, u32)>)], what: &str) {
    assert_eq!(names(folder).len(), decoys.len(), "{what}");
    for (name, held) in decoys {
        let path = folder.join(name);
        assert_eq!(identity(&path), *held, "{what}: {name}");
        assert_eq!(
            fs::read(&path).expect("a decoy"),
            b"DECOY",
            "{what}: {name}"
        );
    }
}

/// The target's folder is renamed while a stream is read, and another folder takes its path with
/// files at the same names. The copy and its cleanup stay in the folder that was renamed.
#[test]
fn a_folder_replaced_while_a_stream_is_read_keeps_its_files() {
    let program = Program::compile("FilesMoveRaces");
    for (label, exe) in &program.executables {
        for refused in [false, true] {
            let what = format!("{label}, refused {refused}");
            let dir = ScratchDir(TempDir::new().expect("scratch dir"));
            let (source, folder) = (dir.0.path().join("source"), dir.0.path().join("in"));
            let (moved, target) = (dir.0.path().join("moved"), folder.join("t"));
            let name = c_path(&source);
            // SAFETY: `name` is a NUL-terminated path.
            let rc = unsafe { libc::mkfifo(name.as_ptr(), 0o666) };
            assert_eq!(rc, 0, "mkfifo: {}", std::io::Error::last_os_error());
            fs::create_dir(&folder).expect("folder");
            if refused {
                unreadable_folder_with_a_file(&target);
            } else {
                fs::write(&target, "OLD-TARGET").expect("old target");
            }
            let old_target = identity(&target);
            let args = ["stream".as_ref(), source.as_os_str(), target.as_os_str()];
            let mut program = Supervised::start_ready(exe, &args, PROGRAM_DEADLINE);
            let mut feed = fs::OpenOptions::new()
                .read(true)
                .write(true)
                .open(&source)
                .expect("open the pipe");
            std::io::Write::write_all(&mut feed, b"PART").expect("feed the stream");
            let started = std::time::Instant::now();
            while !names(&folder).iter().any(|n| {
                n.starts_with(".brolga-tmp-")
                    && fs::read(folder.join(n)).expect("the unfinished copy") == b"PART"
            }) {
                assert!(started.elapsed() < Duration::from_secs(60), "{what}");
                std::thread::sleep(Duration::from_millis(1));
            }
            let decoys = replace_with_decoys(&folder, &moved);
            drop(feed);
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            let new = moved.join("t");
            if refused {
                assert_eq!(said, ["threw null"], "{what}");
                assert_eq!(identity(&new), old_target, "{what}");
                assert_unreadable_folder_is_whole(&new, &what);
            } else {
                assert_eq!(said, ["copied"], "{what}");
                assert_eq!(fs::read(&new).expect("the copy"), b"PART", "{what}");
            }
            assert_eq!(names(&moved), ["t"], "{what}");
            assert_decoys_stay(&folder, &decoys, &what);
        }
    }
}

/// The same for a move to another file system, held once its copy is complete: it goes on in the
/// folder that was renamed, also to take the copy back when the source cannot be removed.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_folder_replaced_during_a_move_keeps_its_files() {
    let moved = FolderMove::new();
    let source = moved.source();
    let folder = moved.dir.0.path().join("in");
    let renamed = moved.dir.0.path().join("moved");
    let target = folder.join("t");
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for refused in [false, true] {
            let what = format!("{label}, refused {refused}");
            fs::write(&source, "SOURCE").expect("source");
            fs::create_dir(&folder).expect("folder");
            fs::write(&target, "OLD-TARGET").expect("old target");
            let old_target = identity(&target);
            if refused {
                let locked = fs::Permissions::from_mode(0o500);
                fs::set_permissions(moved.other.0.path(), locked).expect("lock");
            }
            let mut decoys = Vec::new();
            let hold = Hold::SetAside("source");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                decoys = replace_with_decoys(&folder, &renamed);
            });
            fs::set_permissions(moved.other.0.path(), fs::Permissions::from_mode(0o700))
                .expect("unlock");
            assert!(status.success(), "{what}");
            let new = renamed.join("t");
            if refused {
                assert_eq!(said.len(), 1, "{what}: {said:?}");
                assert!(said[0].starts_with("threw "), "{what}: {said:?}");
                assert_eq!(identity(&new), old_target, "{what}");
                assert_eq!(fs::read_to_string(&source).expect("source"), "SOURCE");
            } else {
                assert_eq!(said, ["moved"], "{what}");
                assert_eq!(fs::read_to_string(&new).expect("the copy"), "SOURCE");
                assert!(!source.exists(), "{what}");
            }
            assert_eq!(names(&renamed), ["t"], "{what}");
            assert_decoys_stay(&folder, &decoys, &what);
            moved.clear();
        }
    }
}

/// A move inside one file system has the target's folder held once it has set a folder or a link
/// aside. That folder is renamed then, and another takes its path with a file at the target's
/// name. The move replaces the target in the folder that was renamed.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library holds Linux's `renameat2`"
)]
fn a_folder_replaced_during_a_move_within_a_file_system_keeps_its_files() {
    let moved = FolderMove::new();
    let source = moved.dir.0.path().join("source");
    let folder = moved.dir.0.path().join("in");
    let renamed = moved.dir.0.path().join("moved");
    let target = folder.join("t");
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for (kind, old) in [("file", "link"), ("file", "folder"), ("folder", "folder")] {
            let what = format!("{label}, a {kind} over a {old}");
            make_source(&source, kind);
            let brought = identity(&source);
            fs::create_dir(&folder).expect("folder");
            if old == "link" {
                symlink("nowhere", &target).expect("old link");
            } else {
                fs::create_dir(&target).expect("old folder");
            }
            let hold = Hold::SetAside("t");
            let (status, said) = run_held(exe, &moved.library, &args, hold, &[], |_| {
                fs::rename(&folder, &renamed).expect("rename the folder");
                fs::create_dir(&folder).expect("a new folder");
                fs::write(&target, "DECOY").expect("a decoy");
            });
            assert!(status.success(), "{what}");
            assert_eq!(said, ["moved"], "{what}");
            assert_eq!(identity(&renamed.join("t")), brought, "{what}");
            assert_eq!(names(&renamed), ["t"], "{what}");
            assert_eq!(names(&folder), ["t"], "{what}");
            assert_eq!(fs::read(&target).expect("the decoy"), b"DECOY", "{what}");
            assert!(!source.exists(), "{what}");
            moved.clear();
        }
    }
}

/// A move inside one file system takes the target's name over a folder that cannot be listed, the
/// folder turns out to hold a file, and the source cannot be moved back. The exception says where
/// the source is and where the old folder is.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails Linux's `renameat2`"
)]
fn a_move_that_cannot_be_undone_names_the_source_and_the_old_target() {
    let moved = FolderMove::new();
    let source = moved.dir.0.path().join("source");
    let target = moved.target();
    let args = across(&source, &target, true);
    for (label, exe) in &moved.program.executables {
        for kind in ["file", "folder"] {
            let what = format!("{label}, {kind}");
            make_source(&source, kind);
            let brought = identity(&source);
            unreadable_folder_with_a_file(&target);
            let old_target = identity(&target);
            // The calls set the old folder aside and put it back, set it aside again, move the
            // source to the target, and then fail to move it back.
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                &[("FAIL_RENAMEAT2", "5")],
                Some(&moved.library),
            );
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            let aside = temporary_in(moved.dir.0.path(), &what);
            assert_eq!(
                said,
                [
                    "threw null".to_owned(),
                    format!("suppressed-file {}", target.display()),
                    format!("suppressed-other {}", source.display()),
                    format!("suppressed-file {}", aside.display()),
                    format!("suppressed-other {}", target.display()),
                ],
                "{what}"
            );
            assert_eq!(identity(&target), brought, "{what}");
            assert_eq!(identity(&aside), old_target, "{what}");
            assert_unreadable_folder_is_whole(&aside, &what);
            assert!(!source.exists(), "{what}");
            moved.clear();
        }
    }
}

/// The root folder cannot be deleted. A copy or a move onto it says so, whether the folder can be
/// listed or not.
#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS port: a preloaded library fails the listing"
)]
fn a_target_that_is_the_root_is_refused() {
    let moved = FolderMove::new();
    let source = moved.source();
    let root = Path::new("/");
    for (label, exe) in &moved.program.executables {
        for (mode, listable) in ["stream", "copy", "across"]
            .into_iter()
            .flat_map(|mode| [(mode, true), (mode, false)])
        {
            let what = format!("{label}, {mode}, listable {listable}");
            let failing: &[(&str, &str)] = match listable {
                true => &[],
                false => &[("FAIL_LISTING", "/")],
            };
            fs::write(&source, "SOURCE").expect("source");
            let mut args = vec![mode.as_ref(), source.as_os_str(), root.as_os_str()];
            if mode != "stream" {
                args.push("REPLACE_EXISTING".as_ref());
            }
            let mut program = Supervised::start_ready_with(
                exe,
                &args,
                PROGRAM_DEADLINE,
                failing,
                Some(&moved.library),
            );
            let said = program.rest();
            let (status, overdue) = program.finish();
            assert!(status.success() && !overdue, "{what}: {said:?}");
            assert_eq!(said, ["threw Device or resource busy"], "{what}");
            assert_eq!(fs::read_to_string(&source).expect("source"), "SOURCE");
            moved.clear();
        }
    }
}
