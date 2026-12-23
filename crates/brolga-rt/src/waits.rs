//! The system calls behind waits, ticks and writes, which differ between Linux and macOS.
//! Both sides export the same names. `build.rs` sets `macos_waits` on macOS, and on Linux in the
//! build whose tests run the macOS side there.

/// A descriptor and the events it is waited for, in the form `poll` takes, which both have.
pub(crate) type Source = libc::pollfd;

// The macOS side's alarm. It names no system, so its tests run on Linux too.
#[cfg(any(macos_waits, test))]
mod alarm;

#[cfg(all(any(target_os = "linux", windows), not(macos_waits)))]
mod linux;
#[cfg(all(any(target_os = "linux", windows), not(macos_waits)))]
pub(crate) use linux::*;

#[cfg(macos_waits)]
mod macos;
#[cfg(macos_waits)]
pub(crate) use macos::*;

// The unit tests of the macOS side, in a build whose program uses the Linux one.
#[cfg(all(test, target_os = "linux", not(macos_waits)))]
#[path = "waits/macos.rs"]
#[allow(dead_code, reason = "only its own tests call it")]
mod macos_on_linux;
