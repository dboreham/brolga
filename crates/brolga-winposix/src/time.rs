//! Clocks and sleeps.

use std::mem;

use libc::c_int;
use windows_sys::Win32::{
    Foundation::WAIT_OBJECT_0,
    System::{
        Performance::{QueryPerformanceCounter, QueryPerformanceFrequency},
        SystemInformation::GetSystemTimePreciseAsFileTime,
        Threading::WaitForSingleObject,
    },
};

use crate::{errno::fail, signals::wake_event, timespec};

pub type clockid_t = c_int;
pub type timer_t = *mut libc::c_void;

pub const CLOCK_REALTIME: clockid_t = 0;
pub const CLOCK_MONOTONIC: clockid_t = 1;

/// 100 ns units between 1601 and 1970.
const EPOCH_GAP: u64 = 116_444_736_000_000_000;

pub unsafe fn clock_gettime(clock: clockid_t, now: *mut timespec) -> c_int {
    let (seconds, nanos) = match clock {
        CLOCK_MONOTONIC => {
            let (mut count, mut frequency) = (0i64, 0i64);
            // SAFETY: Both calls write one integer, and neither fails on a supported system.
            unsafe {
                QueryPerformanceCounter(&mut count);
                QueryPerformanceFrequency(&mut frequency);
            }
            let rest = count % frequency;
            (count / frequency, rest * 1_000_000_000 / frequency)
        }
        CLOCK_REALTIME => {
            // SAFETY: A zeroed `FILETIME` is valid, and the call fills it.
            let time = unsafe {
                let mut time = mem::zeroed();
                GetSystemTimePreciseAsFileTime(&mut time);
                time
            };
            let ticks = (u64::from(time.dwHighDateTime) << 32 | u64::from(time.dwLowDateTime))
                .wrapping_sub(EPOCH_GAP);
            (
                (ticks / 10_000_000) as i64,
                (ticks % 10_000_000 * 100) as i64,
            )
        }
        _ => return fail(crate::EINVAL),
    };
    // SAFETY: The caller's `timespec`.
    unsafe {
        (*now).tv_sec = seconds;
        (*now).tv_nsec = nanos as _;
    }
    0
}

/// The milliseconds a wait for `limit` takes, rounded up so that it never ends early.
pub(crate) fn millis_of(limit: &timespec) -> u32 {
    let millis = (limit.tv_sec as u128) * 1000 + (limit.tv_nsec as u128).div_ceil(1_000_000);
    // The largest value means no limit, so a longer wait is cut to the one below it.
    u32::try_from(millis)
        .unwrap_or(u32::MAX - 1)
        .min(u32::MAX - 1)
}

/// Sleeps for `request`, or until a signal is delivered, which gives `EINTR`. A wait counts
/// in milliseconds.
pub unsafe fn nanosleep(request: *const timespec, remaining: *mut timespec) -> c_int {
    // SAFETY: The caller's `timespec`.
    let request = unsafe { *request };
    if request.tv_sec < 0 || !(0..1_000_000_000).contains(&request.tv_nsec) {
        return fail(crate::EINVAL);
    }
    // SAFETY: A zeroed `timespec` is valid, and the clock fills it.
    let start = unsafe {
        let mut start: timespec = mem::zeroed();
        clock_gettime(CLOCK_MONOTONIC, &mut start);
        start
    };
    // SAFETY: The event lives as long as the process.
    if unsafe { WaitForSingleObject(wake_event(), millis_of(&request)) } != WAIT_OBJECT_0 {
        return 0;
    }
    if !remaining.is_null() {
        // SAFETY: As for `start`, and the caller's `remaining`.
        unsafe {
            let mut now: timespec = mem::zeroed();
            clock_gettime(CLOCK_MONOTONIC, &mut now);
            let total = request.tv_sec as i128 * 1_000_000_000 + request.tv_nsec as i128;
            let spent = (now.tv_sec - start.tv_sec) as i128 * 1_000_000_000
                + (now.tv_nsec as i128 - start.tv_nsec as i128);
            let left = (total - spent).max(0);
            (*remaining).tv_sec = (left / 1_000_000_000) as _;
            (*remaining).tv_nsec = (left % 1_000_000_000) as _;
        }
    }
    fail(crate::EINTR)
}
