//! Clocks and sleeps.

use std::mem;

use libc::c_int;
use windows_sys::Win32::{
    Foundation::{HANDLE, WAIT_OBJECT_0},
    System::{
        Performance::{QueryPerformanceCounter, QueryPerformanceFrequency},
        SystemInformation::GetSystemTimePreciseAsFileTime,
        Threading::{
            CREATE_WAITABLE_TIMER_HIGH_RESOLUTION, CreateWaitableTimerExW, INFINITE,
            SetWaitableTimer, TIMER_ALL_ACCESS, WaitForMultipleObjects,
        },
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

/// How a wait ended.
#[derive(PartialEq)]
pub(crate) enum Woke {
    /// A signal was delivered.
    Signal,
    /// The limit passed.
    Elapsed,
    /// One of the other handles was set.
    Source,
}

/// The calling thread's timer for the limits of its waits, or null on a system without
/// high-resolution timers (before Windows 10 version 1803). A wait's own limit counts in
/// clock interrupts, about 15.6 ms apart, which would make a sleep of one millisecond take
/// sixteen.
fn timer() -> HANDLE {
    thread_local! {
        // SAFETY: Creates an unnamed timer, which lives as long as the thread's process.
        static TIMER: HANDLE = unsafe {
            CreateWaitableTimerExW(
                std::ptr::null(),
                std::ptr::null(),
                CREATE_WAITABLE_TIMER_HIGH_RESOLUTION,
                TIMER_ALL_ACCESS,
            )
        };
    }
    TIMER.with(|timer| *timer)
}

/// Waits until a signal is delivered, one of `sources` is set, or `nanos` pass; forever when
/// `nanos` is `None`. At most 62 sources.
pub(crate) fn wait(sources: &[HANDLE], nanos: Option<i128>) -> Woke {
    let mut handles = vec![wake_event()];
    handles.extend_from_slice(sources);
    let mut millis = INFINITE;
    if let Some(nanos) = nanos {
        if nanos <= 0 {
            return Woke::Elapsed;
        }
        let timer = timer();
        // A negative time is an interval, in units of 100 ns.
        let due = -i64::try_from(nanos.div_euclid(100) + i128::from(nanos % 100 != 0))
            .unwrap_or(i64::MAX);
        // SAFETY: The timer is this thread's own, and `due` lives through the call.
        let set = !timer.is_null()
            && unsafe { SetWaitableTimer(timer, &due, 0, None, std::ptr::null(), 0) } != 0;
        if set {
            handles.push(timer);
        } else {
            // The largest value means no limit, so a longer wait is cut to the one below it.
            millis = u32::try_from((nanos + 999_999) / 1_000_000)
                .unwrap_or(INFINITE - 1)
                .min(INFINITE - 1);
        }
    }
    // SAFETY: Every handle is open: the event and the timer live as long as the process, and
    // the sources are the caller's.
    let woke = unsafe { WaitForMultipleObjects(handles.len() as u32, handles.as_ptr(), 0, millis) };
    let index = woke.wrapping_sub(WAIT_OBJECT_0) as usize;
    if index == 0 {
        Woke::Signal
    } else if index <= sources.len() {
        Woke::Source
    } else {
        Woke::Elapsed
    }
}

/// Sleeps for `request`, or until a signal is delivered, which gives `EINTR`.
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
    let nanos = request.tv_sec as i128 * 1_000_000_000 + request.tv_nsec as i128;
    if wait(&[], Some(nanos)) != Woke::Signal {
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
