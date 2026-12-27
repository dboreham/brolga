//! How long collections stop the program. When `BROLGA_GC_PAUSE_REPORT` names a file at start-up,
//! every collection is timed, and an exit that runs `atexit` handlers writes there the number of
//! collections, the longest and the 99.9th percentile in nanoseconds. A program that a signal or
//! the runtime ends with `_exit` writes nothing. When the file is a FIFO, the exit waits until
//! something reads it. An empty value leaves timing off.

#[cfg(not(target_os = "linux"))]
use libc::open;
#[cfg(target_os = "linux")]
use libc::open64 as open;

use std::ffi::CString;
use std::fmt::Write;
use std::sync::OnceLock;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

const VAR: &str = "BROLGA_GC_PAUSE_REPORT";

/// Each power of two of nanoseconds has this many buckets, so a bucket's bounds differ by at most
/// one part in 32.
const SPLIT_BITS: u32 = 5;
const SPLIT: usize = 1 << SPLIT_BITS;
const BUCKETS: usize = (u64::BITS - SPLIT_BITS + 1) as usize * SPLIT;

/// The pauses recorded so far. It has a fixed size, because a collection must not allocate.
struct Histogram {
    buckets: [AtomicU64; BUCKETS],
    longest: AtomicU64,
}

static PAUSES: Histogram = Histogram::new();

/// The file to write, set only when pauses are measured.
struct ReportTo {
    path: CString,
    owner: libc::pid_t,
}

static REPORT_TO: OnceLock<ReportTo> = OnceLock::new();

fn bucket_of(nanos: u64) -> usize {
    if nanos < SPLIT as u64 {
        return nanos as usize;
    }
    let shift = nanos.ilog2() - SPLIT_BITS;
    (shift as usize + 1) * SPLIT + ((nanos >> shift) as usize & (SPLIT - 1))
}

/// The longest pause that `bucket` holds.
fn upper_bound(bucket: usize) -> u64 {
    if bucket < SPLIT {
        return bucket as u64;
    }
    let shift = bucket / SPLIT - 1;
    let low = (SPLIT + bucket % SPLIT) as u64;
    (low << shift) + ((1 << shift) - 1)
}

#[derive(Debug, PartialEq, Eq)]
struct Summary {
    collections: u64,
    longest: u64,
    p999: u64,
}

impl Histogram {
    const fn new() -> Self {
        Histogram {
            buckets: [const { AtomicU64::new(0) }; BUCKETS],
            longest: AtomicU64::new(0),
        }
    }

    fn record(&self, nanos: u64) {
        self.buckets[bucket_of(nanos)].fetch_add(1, Ordering::Relaxed);
        self.longest.fetch_max(nanos, Ordering::Relaxed);
    }

    /// The percentile is the nearest rank, rounded up to its bucket's bound but never above the
    /// longest pause. With fewer than 1,000 pauses it is the longest.
    fn summary(&self) -> Summary {
        let count = |b: &AtomicU64| b.load(Ordering::Relaxed);
        let collections: u64 = self.buckets.iter().map(count).sum();
        let longest = self.longest.load(Ordering::Relaxed);
        let rank = (collections * 999).div_ceil(1000);
        let mut seen = 0;
        let p999 = self
            .buckets
            .iter()
            .position(|b| {
                seen += count(b);
                seen >= rank
            })
            .map_or(0, |bucket| upper_bound(bucket).min(longest));
        Summary {
            collections,
            longest,
            p999,
        }
    }
}

/// Reads the switch. Compiled `main` calls this once, before any Java code runs.
pub(crate) fn arm() {
    let Some(path) = crate::privilege::own_variable(VAR) else {
        return;
    };
    if path.is_empty() {
        return;
    }
    // SAFETY: An environment value cannot contain NUL; this appends the terminator.
    let path = unsafe { CString::from_vec_unchecked(path.into_encoded_bytes()) };
    // SAFETY: `getpid` has no preconditions.
    let owner = unsafe { libc::getpid() };
    #[cfg(target_os = "macos")]
    drop(std::io::stderr().lock());
    if REPORT_TO.set(ReportTo { path, owner }).is_ok() {
        // SAFETY: `write_report` is an `extern "C" fn()` that does not unwind.
        let registered = unsafe { libc::atexit(write_report) };
        assert_eq!(registered, 0, "the C library takes an exit handler");
    }
}

extern "C" fn write_report() {
    let destination = REPORT_TO.get().expect("armed before exit");
    // SAFETY: `getpid` has no preconditions.
    if destination.owner != unsafe { libc::getpid() } {
        return;
    }
    let Summary {
        collections,
        longest,
        p999,
    } = PAUSES.summary();
    let mut text = crate::stack_text::StackText::<128>::new();
    append_field(&mut text, "collections ", collections);
    append_field(&mut text, "longest_ns ", longest);
    append_field(&mut text, "p999_ns ", p999);
    let text = text.as_str().as_bytes();
    let len = text.len();
    // SAFETY: The prepared path is NUL-terminated; the mode is supplied for O_CREAT.
    let fd = unsafe {
        open(
            destination.path.as_ptr(),
            libc::O_WRONLY | libc::O_CREAT | libc::O_TRUNC | libc::O_CLOEXEC,
            0o666 as libc::c_uint,
        )
    };
    if fd < 0 {
        report_write_error();
        return;
    }
    let mut written = 0;
    while written < len {
        // SAFETY: `fd` is open, and this slice is initialized report text.
        let count = unsafe { libc::write(fd, text[written..len].as_ptr().cast(), len - written) };
        if count < 0 {
            // SAFETY: The platform returns this thread's valid errno location.
            if unsafe { *crate::platform::errno_location() } == libc::EINTR {
                continue;
            }
            report_write_error();
            break;
        }
        if count == 0 {
            crate::report(format_args!(
                "{VAR}: cannot write the report: write returned no bytes"
            ));
            break;
        }
        written += count.unsigned_abs();
    }
    // SAFETY: This handler owns the descriptor returned by `open`.
    unsafe { libc::close(fd) };
}

/// Shares the field formatter across the three labels without duplicating its code.
#[inline(never)]
fn append_field(text: &mut crate::stack_text::StackText<128>, label: &str, value: u64) {
    let mut digits = crate::stack_text::IntegerText::new();
    write!(digits, "{value}").expect("a u64 fits 20 bytes");
    text.write_str(label)
        .and_then(|()| text.write_str(digits.as_str()))
        .and_then(|()| text.write_str("\n"))
        .expect("the report fits 128 bytes");
}

fn report_write_error() {
    // SAFETY: The platform returns this thread's valid errno location.
    let code = unsafe { *crate::platform::errno_location() };
    crate::report(format_args!(
        "{VAR}: cannot write the report: OS error {code}"
    ));
}

/// Times one collection, from this call until the result is dropped.
pub(crate) fn measure() -> Option<Pause> {
    REPORT_TO.get().map(|_| Pause(Instant::now()))
}

pub(crate) struct Pause(Instant);

impl Drop for Pause {
    fn drop(&mut self) {
        let nanos = u64::try_from(self.0.elapsed().as_nanos()).expect("a pause is under 584 years");
        PAUSES.record(nanos);
    }
}

#[cfg(test)]
mod tests {
    use std::os::unix::ffi::OsStringExt;

    use super::*;

    /// Exit handlers must keep the exit status under refusal, including when writing fails.
    #[test]
    #[cfg_attr(miri, ignore = "starts processes and forks")]
    fn reports_survive_refusal_and_belong_to_the_arming_process() {
        const CHILD: &str = "BROLGA_TEST_PAUSE_EXIT";
        if let Ok(mode) = std::env::var(CHILD) {
            if mode == "fork" {
                static OWNER: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(0);
                extern "C" fn finish_child() {
                    // SAFETY: `getpid` has no preconditions. Only the forked child ends here.
                    if unsafe { libc::getpid() } != OWNER.load(Ordering::Relaxed) {
                        // SAFETY: The report handler has returned; skip the test harness's
                        // exit handlers, whose other threads did not survive the fork.
                        unsafe { libc::_exit(0) };
                    }
                }
                // SAFETY: `getpid` has no preconditions, and the handler cannot unwind.
                unsafe {
                    OWNER.store(libc::getpid(), Ordering::Relaxed);
                    assert_eq!(libc::atexit(finish_child), 0);
                }
            }
            arm();
            if mode == "fork" {
                // SAFETY: This child test runs alone and the forked child only calls exit.
                let pid = unsafe { libc::fork() };
                assert!(pid >= 0);
                if pid == 0 {
                    // SAFETY: Runs the inherited exit handler, which must ignore this PID.
                    unsafe { libc::exit(0) };
                }
                let mut status = 0;
                // SAFETY: `pid` is our child and `status` is writable.
                assert_eq!(unsafe { libc::waitpid(pid, &mut status, 0) }, pid);
                assert_eq!(status, 0);
                let path = crate::privilege::own_variable(VAR).unwrap();
                assert!(!std::path::Path::new(&path).exists());
            }
            if mode != "zero" {
                PAUSES.record(u64::MAX);
            }
            crate::rust_heap::refusing(|| {
                // SAFETY: Runs exit handlers without returning or unwinding.
                unsafe { libc::exit(7) }
            });
        }
        let exe = std::env::current_exe().unwrap();
        let dir = std::env::temp_dir().join(format!("brolga-pauses-{}", std::process::id()));
        std::fs::create_dir(&dir).unwrap();
        for mode in [
            "file",
            "zero",
            "non-utf8",
            "open-error",
            "write-error",
            "fork",
            "empty",
            "unset",
        ] {
            if matches!(mode, "write-error" | "non-utf8") && !cfg!(target_os = "linux") {
                continue;
            }
            let path = if mode == "non-utf8" {
                dir.join(std::ffi::OsString::from_vec(vec![b'n', 0xff]))
            } else {
                dir.join(mode)
            };
            let mut command = std::process::Command::new(&exe);
            command
                .args([
                    "--exact",
                    "pauses::tests::reports_survive_refusal_and_belong_to_the_arming_process",
                    "--nocapture",
                    "--test-threads=1",
                ])
                .env(CHILD, mode)
                .env_remove(VAR);
            match mode {
                "empty" => {
                    command.env(VAR, "");
                }
                "unset" => {}
                "open-error" => {
                    command.env(VAR, path.join("missing"));
                }
                "write-error" => {
                    command.env(VAR, "/dev/full");
                }
                _ => {
                    command.env(VAR, &path);
                }
            }
            let out = command.output().unwrap();
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert_eq!(out.status.code(), Some(7), "{mode}: {stderr}");
            if matches!(mode, "open-error" | "write-error") {
                assert!(
                    stderr.contains("cannot write the report"),
                    "{mode}: {stderr}"
                );
            } else {
                assert!(stderr.is_empty(), "{mode}: {stderr}");
            }
            if matches!(mode, "file" | "fork" | "zero" | "non-utf8") {
                let expected = if mode == "zero" {
                    "collections 0\nlongest_ns 0\np999_ns 0\n"
                } else {
                    "collections 1\nlongest_ns 18446744073709551615\np999_ns 18446744073709551615\n"
                };
                assert_eq!(std::fs::read_to_string(path).unwrap(), expected);
            }
        }
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn buckets_cover_every_length_within_one_part_in_32() {
        let mut previous = 0;
        for bucket in 1..BUCKETS {
            let high = upper_bound(bucket);
            assert_eq!(bucket_of(previous + 1), bucket);
            assert_eq!(bucket_of(high), bucket);
            assert!(high - (previous + 1) <= (previous + 1) / 32);
            previous = high;
        }
        assert_eq!(previous, u64::MAX);
    }

    #[test]
    fn a_summary_gives_the_longest_and_the_nearest_rank() {
        let pauses = Histogram::new();
        assert_eq!(
            pauses.summary(),
            Summary {
                collections: 0,
                longest: 0,
                p999: 0
            }
        );
        for _ in 0..1998 {
            pauses.record(10);
        }
        pauses.record(20);
        pauses.record(1_000_000);
        // Rank 1998 of 2000 is the last of the short pauses.
        assert_eq!(
            pauses.summary(),
            Summary {
                collections: 2000,
                longest: 1_000_000,
                p999: 10
            }
        );
        // Rank 1999 of 2001, then rank 2000 of 2002.
        pauses.record(1_000_000);
        assert_eq!(pauses.summary().p999, 20);
        pauses.record(1_000_000);
        assert_eq!(pauses.summary().p999, 1_000_000);
    }
}
