//! What the tests need from the operating system. Only this module asks which system it runs on.
//!
//! A test says that it needs Linux in one of two ways:
//!
//! - a whole test carries `#[cfg_attr(not(target_os = "linux"), ignore = "<reason>")]`
//! - a step inside a test that runs elsewhere sits behind `on_linux("<reason>")`
//!
//! A reason is `<kind>: <why>`, and the kind is one of:
//!
//! - `Linux only`, for what no macOS test could do
//! - `needs a macOS port`, where the test reaches the program by Linux's means
//! - `needs a macOS expectation`, where the expected result is Linux's
//!
//! `tests/platform_gates.rs` checks the form and lists every one.
//!
//! The process helpers have a Linux form in `linux.rs` and a macOS form in `macos.rs`, which says
//! where its supervision is weaker. A helper without a form panics by name and never reads a
//! made-up value. Elsewhere `unported.rs` stands in, where the two helpers that no result depends on
//! do nothing. `tests/platform_helpers.rs` checks the forms of the system it runs on.

#![allow(
    dead_code,
    unused_imports,
    reason = "each test crate that includes this module uses part of it"
)]

use std::{collections::BTreeSet, io::Write as _, sync::Mutex};

#[cfg(target_os = "linux")]
mod linux;
#[cfg(target_os = "macos")]
mod macos;
#[cfg(not(any(target_os = "linux", target_os = "macos")))]
mod unported;

#[cfg(target_os = "linux")]
use linux as os;
#[cfg(target_os = "macos")]
use macos as os;
#[cfg(not(any(target_os = "linux", target_os = "macos")))]
use unported as os;

pub use os::{
    HOST_WAITS_ARE_MACOS, LANGUAGE_FROM_ENVIRONMENT, LANGUAGE_SETTINGS, LISTS_PROCESSES, OS_NAME,
    PORTS_RUN_OUT, ProcessHandle, QUEUE_RESETS, SLEEPING_THREAD, Volume, address_space_limit,
    arguments, cpu_ticks, end_connection, end_with_starting_thread, executable, fill_pipe,
    full_stream, has_attribute, hold_child, kill_group, memory_peaks, pipe_capacity, preload,
    process_name, process_state, processes, release_unused_heap, seqpacket_pair, set_attribute,
    supervise_launch, unheld_group, waiting_report,
};

/// Whether a step that needs Linux runs here. Elsewhere it reports the skip once for each reason,
/// straight to standard error so that the line shows when the test harness captures output.
pub fn on_linux(reason: &'static str) -> bool {
    static REPORTED: Mutex<BTreeSet<&str>> = Mutex::new(BTreeSet::new());

    let linux = cfg!(target_os = "linux");
    if !linux && REPORTED.lock().expect("reported skips").insert(reason) {
        let thread = std::thread::current();
        let test = thread.name().unwrap_or("a test");
        writeln!(std::io::stderr(), "SKIP platform: {test}: {reason}").expect("write to stderr");
    }
    linux
}
