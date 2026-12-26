//! TCP sockets, as `java.net` calls them.
//!
//! A socket is named by a handle that goes stale at its close, so a call that comes late finds
//! nothing, also once the system has given the descriptor's number to something else.
//!
//! In a program that can wait for I/O beside other threads ([`crate::poller::paths`]) sockets do
//! not block, and a call that has to wait parks its task in the poller. Elsewhere a call blocks,
//! as every other call of such a program does.
//!
//! A call returns a negated error number, or one of [`CLOSED`], [`TIMED_OUT`] and
//! [`INTERRUPTED`], when it fails. An address crosses as the 4 or 16 bytes of the Java array, a
//! port and a scope id.

#[cfg(target_os = "linux")]
mod blocking;
#[cfg_attr(target_os = "linux", path = "linux.rs")]
#[cfg_attr(not(target_os = "linux"), path = "refused.rs")]
mod entries;
#[cfg(unix)]
mod interfaces;
#[cfg(target_os = "linux")]
mod names;
#[cfg(target_os = "linux")]
pub(crate) mod sys;

pub use entries::*;
#[cfg(unix)]
pub use interfaces::jrt_interface_scope;

/// [`interfaces::jrt_interface_scope`] where the runtime has no sockets: no interface has the
/// name.
///
/// # Safety
///
/// None: `name` is not read.
#[cfg(windows)]
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_interface_scope(
    _name: *mut crate::gc::JrtObjectHeader,
    _kind: i32,
) -> i32 {
    -1
}
#[cfg(target_os = "linux")]
pub use names::*;

/// The handle was closed, before the call or while it waited.
pub const CLOSED: i32 = -10_001;
/// The call's time passed.
pub const TIMED_OUT: i32 = -10_002;
/// The virtual thread was interrupted before the call could finish.
pub const INTERRUPTED: i32 = -10_003;

/// The socket options of [`jrt_net_set_option`] and [`jrt_net_get_option`].
pub const OPTION_REUSE_ADDRESS: i32 = 1;
pub const OPTION_NO_DELAY: i32 = 2;
pub const OPTION_KEEP_ALIVE: i32 = 3;
/// Seconds, or -1 for a close that does not wait.
pub const OPTION_LINGER: i32 = 4;
pub const OPTION_REUSE_PORT: i32 = 5;
pub const OPTION_OOB_INLINE: i32 = 6;
/// The buffer sizes are half what Linux reports, which counts its own bookkeeping.
pub const OPTION_SEND_BUFFER: i32 = 7;
pub const OPTION_RECEIVE_BUFFER: i32 = 8;
pub const OPTION_TRAFFIC_CLASS: i32 = 9;
/// What [`jrt_net_get_option`] takes a failure's code from, which no option's value reaches.
pub const OPTION_FAILED: i64 = -1_000_000;
