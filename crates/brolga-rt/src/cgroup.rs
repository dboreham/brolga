//! The cgroup v2 files of this process's group and the groups above it. A system with only
//! cgroup v1, a mixed one whose memory controller is v1, and one without `/sys/fs/cgroup` have
//! no such files, so they set no limit here.

#[cfg(not(target_os = "linux"))]
use libc::open;
#[cfg(target_os = "linux")]
use libc::open64 as open;
use std::ffi::CStr;

/// Where the cgroup v2 hierarchy is mounted.
const ROOT: &[u8] = b"/sys/fs/cgroup";

/// The file that names this process's groups.
const MEMBERSHIP: &CStr = c"/proc/self/cgroup";

/// The room for the membership file, and then for the path of one file.
const LONGEST: usize = 4096;

/// Why a file gave nothing.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Unread {
    /// It is not there, or cannot be read at all.
    Absent,
    /// The process or the system has no descriptor or memory for it now.
    Busy,
}

impl Unread {
    /// Why the call that just failed did.
    fn last() -> Self {
        match std::io::Error::last_os_error().raw_os_error() {
            Some(libc::EMFILE | libc::ENFILE | libc::ENOMEM) => Self::Busy,
            _ => Self::Absent,
        }
    }
}

/// Whether the call that just failed was interrupted by a signal.
fn interrupted() -> bool {
    std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted
}

/// Reads the start of the file at `path` into `into`, without the heap, and returns how many
/// bytes it read.
pub(crate) fn read_start(path: &CStr, into: &mut [u8]) -> Result<usize, Unread> {
    let file = loop {
        // SAFETY: `path` is a string that ends in NUL.
        let file = unsafe { open(path.as_ptr(), libc::O_RDONLY | libc::O_CLOEXEC) };
        if file >= 0 {
            break file;
        }
        if !interrupted() {
            return Err(Unread::last());
        }
    };
    let mut length = 0;
    let result = loop {
        let rest = &mut into[length..];
        if rest.is_empty() {
            break Ok(length);
        }
        // SAFETY: `file` is open, and the call writes at most `rest.len()` bytes into `rest`.
        let read = unsafe { libc::read(file, rest.as_mut_ptr().cast(), rest.len()) };
        match usize::try_from(read) {
            Ok(0) => break Ok(length),
            Ok(read) => length += read,
            Err(_) if interrupted() => {}
            Err(_) => break Err(Unread::last()),
        }
    };
    // SAFETY: `file` was opened above and nothing else holds it.
    unsafe { libc::close(file) };
    result
}

/// The tightest value `parse` finds in `file` on this process's group or any above it, or
/// [`Unread::Busy`] when a file could not be read for now. Nothing here takes heap, because a
/// collection may ask when the system has refused memory, and one buffer holds every path,
/// because a collection may run with little stack below it. A group whose path does not fit is
/// taken to set nothing.
pub(crate) fn tightest(
    file: &str,
    parse: impl Fn(&str) -> Option<u64>,
    read: impl Fn(&CStr, &mut [u8]) -> Result<usize, Unread>,
) -> Result<Option<u64>, Unread> {
    let mut path = [0; LONGEST];
    let length = match read(MEMBERSHIP, &mut path) {
        Ok(length) => length,
        Err(Unread::Absent) => return Ok(None),
        Err(Unread::Busy) => return Err(Unread::Busy),
    };
    // Where the group's path starts and how long it is.
    let mut at = 0;
    let group = path[..length].split(|&b| b == b'\n').find_map(|line| {
        let start = at;
        at += line.len() + 1;
        let group = line.strip_prefix(b"0::")?;
        Some((start + 3, group.len()))
    });
    let Some((start, group)) = group else {
        return Ok(None);
    };
    let mut end = ROOT.len() + group;
    if end > path.len() {
        return Ok(None);
    }
    path.copy_within(start..start + group, ROOT.len());
    path[..ROOT.len()].copy_from_slice(ROOT);
    let mut tightest: Option<u64> = None;
    // Each folder from the group up to the root, by cutting the path at its last `/`. The
    // file's name is written after the folder, over what is no longer needed.
    loop {
        while path[..end].ends_with(b"/") {
            end -= 1;
        }
        let total = end + 1 + file.len() + 1;
        let Some(name) = path.get_mut(end..total) else {
            return Ok(None);
        };
        name[0] = b'/';
        name[1..=file.len()].copy_from_slice(file.as_bytes());
        name[file.len() + 1] = 0;
        let mut text = [0; 64];
        let name = CStr::from_bytes_until_nul(&path[..total]).expect("a NUL was just written");
        let value = match read(name, &mut text) {
            Ok(length) => std::str::from_utf8(&text[..length]).ok().and_then(&parse),
            Err(Unread::Absent) => None,
            Err(Unread::Busy) => return Err(Unread::Busy),
        };
        tightest = tightest.into_iter().chain(value).min();
        if end <= ROOT.len() {
            return Ok(tightest);
        }
        end = path[..end]
            .iter()
            .rposition(|&b| b == b'/')
            .expect("the path starts at the mount");
    }
}

/// The bytes a `memory.max` file allows, or `None` when it holds `max`.
fn memory_max(text: &str) -> Option<u64> {
    text.trim().parse().ok()
}

/// The tightest memory limit, in bytes.
pub(crate) fn memory_limit(
    read: impl Fn(&CStr, &mut [u8]) -> Result<usize, Unread>,
) -> Result<Option<u64>, Unread> {
    tightest("memory.max", memory_max, read)
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use std::{
        ffi::{CString, OsStr},
        fs,
        os::unix::ffi::{OsStrExt, OsStringExt},
        path::{Path, PathBuf},
    };

    /// A folder that stands for the machine's root, holding the files given by absolute path.
    pub(crate) struct Machine(PathBuf);

    impl Machine {
        pub(crate) fn new(name: &str, files: &[(&str, &str)]) -> Self {
            let root = std::env::temp_dir().join(format!("jrt-{name}-{}", std::process::id()));
            for (file, text) in files {
                let path = root.join(file.trim_start_matches('/'));
                fs::create_dir_all(path.parent().expect("below the root")).expect("folder");
                fs::write(path, text).expect("file");
            }
            Self(root)
        }

        pub(crate) fn read(&self) -> impl Fn(&CStr, &mut [u8]) -> Result<usize, Unread> {
            let root = self.0.clone();
            move |file, into| {
                let file = Path::new(OsStr::from_bytes(&file.to_bytes()[1..]));
                let path = root.join(file).into_os_string().into_vec();
                read_start(&CString::new(path).expect("a path has no NUL"), into)
            }
        }
    }

    impl Drop for Machine {
        fn drop(&mut self) {
            // A machine with no files made no folder.
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    const GIB: u64 = 1 << 30;

    /// A machine's name, its files, and the limit they set.
    type Case = (
        &'static str,
        &'static [(&'static str, &'static str)],
        Option<u64>,
    );

    #[test]
    #[cfg_attr(miri, ignore = "reads files")]
    fn the_tightest_memory_limit_up_to_the_root_applies() {
        let cases: [Case; 9] = [
            (
                "own-group",
                &[
                    ("/proc/self/cgroup", "0::/a/b\n"),
                    ("/sys/fs/cgroup/a/b/memory.max", "1073741824\n"),
                ],
                Some(GIB),
            ),
            (
                "parent",
                &[
                    ("/proc/self/cgroup", "0::/a/b\n"),
                    ("/sys/fs/cgroup/a/memory.max", "1073741824\n"),
                    ("/sys/fs/cgroup/a/b/memory.max", "max\n"),
                ],
                Some(GIB),
            ),
            (
                "tighter-child",
                &[
                    ("/proc/self/cgroup", "0::/a/b\n"),
                    ("/sys/fs/cgroup/memory.max", "2147483648\n"),
                    ("/sys/fs/cgroup/a/b/memory.max", "1073741824\n"),
                ],
                Some(GIB),
            ),
            (
                "namespace-root",
                &[
                    ("/proc/self/cgroup", "0::/\n"),
                    ("/sys/fs/cgroup/memory.max", "1073741824\n"),
                ],
                Some(GIB),
            ),
            (
                "none",
                &[
                    ("/proc/self/cgroup", "0::/a\n"),
                    ("/sys/fs/cgroup/a/memory.max", "max\n"),
                ],
                None,
            ),
            (
                "v1",
                &[
                    ("/proc/self/cgroup", "4:memory:/a\n1:name=systemd:/a\n"),
                    (
                        "/sys/fs/cgroup/memory/a/memory.limit_in_bytes",
                        "1073741824\n",
                    ),
                ],
                None,
            ),
            (
                "mixed",
                &[
                    ("/proc/self/cgroup", "4:memory:/a\n0::/a\n"),
                    (
                        "/sys/fs/cgroup/memory/a/memory.limit_in_bytes",
                        "1073741824\n",
                    ),
                    ("/sys/fs/cgroup/unified/a/cgroup.procs", "1\n"),
                ],
                None,
            ),
            ("not-mounted", &[("/proc/self/cgroup", "0::/a\n")], None),
            ("no-proc", &[], None),
        ];
        for (name, files, expected) in cases {
            let machine = Machine::new(name, files);
            assert_eq!(memory_limit(machine.read()), Ok(expected), "{name}");
        }
    }

    #[test]
    fn a_file_that_cannot_be_opened_for_now_is_not_one_that_is_missing() {
        let busy_at = |file: &'static CStr| {
            move |path: &CStr, into: &mut [u8]| {
                if path == file {
                    return Err(Unread::Busy);
                }
                let text: &[u8] = match path {
                    path if path == MEMBERSHIP => b"0::/a\n",
                    path if path == c"/sys/fs/cgroup/a/memory.max" => b"1073741824\n",
                    _ => return Err(Unread::Absent),
                };
                into[..text.len()].copy_from_slice(text);
                Ok(text.len())
            }
        };
        for file in [MEMBERSHIP, c"/sys/fs/cgroup/memory.max"] {
            assert_eq!(memory_limit(busy_at(file)), Err(Unread::Busy));
        }
        assert_eq!(memory_limit(busy_at(c"/none")), Ok(Some(GIB)));
    }
}
