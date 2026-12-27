//! The processor count that `Runtime.availableProcessors` reports.
//!
//! It is the number of processors in the affinity mask, or fewer when a cgroup v2 `cpu.max`
//! quota allows less time than that. A quota counts rounded up, and the tightest one on the
//! process's cgroup or any above it applies.

use crate::cgroup;
use std::{ffi::CStr, sync::OnceLock};

/// At least 1. Read at the first call.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_available_processors() -> i32 {
    static COUNT: OnceLock<i32> = OnceLock::new();
    *COUNT.get_or_init(count)
}

#[cfg(not(miri))]
fn count() -> i32 {
    let allowed = affinity();
    let quota = cgroup_quota(cgroup::read_start);
    let count = quota.map_or(allowed, |quota| allowed.min(quota)).max(1);
    i32::try_from(count).expect("a processor count fits in an int")
}

/// Miri has no affinity mask and no cgroup.
#[cfg(miri)]
fn count() -> i32 {
    1
}

/// The processors this thread may run on.
#[cfg(not(miri))]
fn affinity() -> u64 {
    crate::platform::available_processors()
}

/// The tightest quota on this process's cgroup and those above it, in processors.
fn cgroup_quota(read: impl Fn(&CStr, &mut [u8]) -> Result<usize, cgroup::Unread>) -> Option<u64> {
    cgroup::tightest("cpu.max", quota, read).ok().flatten()
}

/// The processors a `cpu.max` file allows, or `None` when it sets no quota. The file holds the
/// quota, or `max`, then the period.
fn quota(cpu_max: &str) -> Option<u64> {
    let (quota, period) = cpu_max.trim().split_once(' ')?;
    let quota: u64 = quota.parse().ok()?;
    let period: u64 = period.parse().ok().filter(|&period| period > 0)?;
    Some(quota.div_ceil(period))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_quota_counts_rounded_up() {
        assert_eq!(quota("50000 100000\n"), Some(1));
        assert_eq!(quota("100000 100000\n"), Some(1));
        assert_eq!(quota("250000 100000\n"), Some(3));
        assert_eq!(quota("301000 100000\n"), Some(4));
        assert_eq!(quota("max 100000\n"), None);
        assert_eq!(quota("100000 0\n"), None);
        assert_eq!(quota(""), None);
    }

    #[test]
    fn the_tightest_quota_up_to_the_root_applies() {
        let files = [
            ("/sys/fs/cgroup/cpu.max", "800000 100000"),
            ("/sys/fs/cgroup/a/cpu.max", "200000 100000"),
            ("/sys/fs/cgroup/a/b/cpu.max", "max 100000"),
            ("/sys/fs/cgroup/a/b/c/cpu.max", "500000 100000"),
            // Above the mount, so never read.
            ("/sys/fs/cpu.max", "100000 100000"),
        ];
        let read = |group: &'static str| {
            move |file: &CStr, into: &mut [u8]| {
                let text = if file == c"/proc/self/cgroup" {
                    format!("0::{group}\n")
                } else {
                    let found = files
                        .iter()
                        .find(|(path, _)| path.as_bytes() == file.to_bytes())
                        .ok_or(cgroup::Unread::Absent)?;
                    found.1.to_string()
                };
                into[..text.len()].copy_from_slice(text.as_bytes());
                Ok(text.len())
            }
        };
        assert_eq!(cgroup_quota(read("/a/b/c")), Some(2));
        assert_eq!(cgroup_quota(read("/")), Some(8));
        // A folder without the file, as when the cpu controller is not enabled there.
        assert_eq!(cgroup_quota(read("/missing/child")), Some(8));
        assert_eq!(cgroup_quota(|_, _| Err(cgroup::Unread::Absent)), None);
    }
}
