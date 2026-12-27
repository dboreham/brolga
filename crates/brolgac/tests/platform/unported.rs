//! Stubs for a system whose forms of the process helpers are not written.

use std::{
    io,
    os::fd::{BorrowedFd, OwnedFd},
    path::{Path, PathBuf},
    process::{Child, Command, ExitStatus},
    time::Duration,
};

fn unported(helper: &str) -> ! {
    panic!(
        "tests/platform has no {} form of `{helper}`",
        std::env::consts::OS
    )
}

/// No result depends on this. It keeps an interrupted test run from leaving programs behind.
pub fn end_with_starting_thread(_cmd: &mut Command) {}

pub fn kill_group(_leader: &Child) -> io::Result<()> {
    unported("kill_group")
}

pub fn address_space_limit(_mib: u64) -> Option<u64> {
    unported("address_space_limit")
}

pub fn supervise_launch(_cmd: &mut Command, _bound_mib: Option<u64>) {
    unported("supervise_launch")
}

/// A child process held so that its pid cannot name another.
pub struct ProcessHandle(());

impl ProcessHandle {
    pub fn open(_pid: u32) -> io::Result<Self> {
        unported("ProcessHandle::open")
    }

    pub fn try_clone(&self) -> io::Result<Self> {
        unported("ProcessHandle::try_clone")
    }

    pub fn signal(&self, _signal: libc::c_int) {
        unported("ProcessHandle::signal")
    }

    pub fn exited_within(&self, _timeout: Duration) -> bool {
        unported("ProcessHandle::exited_within")
    }

    pub fn reap(&self, _child: &mut Child) -> io::Result<ExitStatus> {
        unported("ProcessHandle::reap")
    }
}

pub fn memory_peaks(_pid: u32) -> Option<(u64, Option<u64>)> {
    unported("memory_peaks")
}

pub fn cpu_ticks(_pid: u32) -> Option<u64> {
    unported("cpu_ticks")
}

pub fn process_state(_pid: u32) -> Option<char> {
    unported("process_state")
}

pub fn waiting_report(_pid: u32) -> String {
    unported("waiting_report")
}

pub fn hold_child(_pid: u32, _parent: u32, _held: &ProcessHandle) -> Option<ProcessHandle> {
    unported("hold_child")
}

pub fn unheld_group(_root: u32) -> Option<libc::pid_t> {
    unported("unheld_group")
}

pub const SLEEPING_THREAD: &str = "";

pub const LISTS_PROCESSES: bool = false;

pub const HOST_WAITS_ARE_MACOS: bool = false;

pub const PORTS_RUN_OUT: bool = true;

pub const QUEUE_RESETS: bool = false;

pub const OS_NAME: &str = "";

pub fn processes() -> Vec<(u32, u32)> {
    unported("processes")
}

pub fn arguments(_pid: u32) -> Option<Vec<Vec<u8>>> {
    unported("arguments")
}

pub fn process_name(_pid: u32) -> Option<String> {
    unported("process_name")
}

pub fn executable(_pid: u32) -> io::Result<PathBuf> {
    unported("executable")
}

pub fn pipe_capacity(_fd: BorrowedFd<'_>) -> usize {
    unported("pipe_capacity")
}

pub fn preload(_cmd: &mut Command, _library: &Path) {
    unported("preload")
}

/// macOS alone can make a volume in a file without being the administrator.
pub enum Volume {}

impl Volume {
    pub fn small(_file_system: &str) -> Option<Self> {
        None
    }

    pub fn path(&self) -> PathBuf {
        match *self {}
    }

    pub fn resource_fork(&self, _file: &Path) -> Vec<u8> {
        match *self {}
    }

    pub fn change(&self, _tool: &[&str], _file: &Path) {
        match *self {}
    }

    pub fn details(&self, _file: &Path, _is_now: impl Fn(i64) -> bool) -> String {
        match *self {}
    }
}

pub fn end_connection(_fd: BorrowedFd<'_>) -> bool {
    unported("end_connection")
}

pub fn fill_pipe(_read: BorrowedFd<'_>, _write: BorrowedFd<'_>, _room: usize) {
    unported("fill_pipe")
}

pub fn full_stream() -> fs::File {
    unported("full_stream")
}

pub fn seqpacket_pair() -> (OwnedFd, OwnedFd) {
    unported("seqpacket_pair")
}

pub fn set_attribute(_path: &Path, _name: &str, _value: &[u8]) -> io::Result<()> {
    unported("set_attribute")
}

pub fn has_attribute(_path: &Path, _name: &str) -> bool {
    unported("has_attribute")
}

/// Trimming the heap only saves memory, so there is nothing to port.
pub fn release_unused_heap() {}

/// The arguments with which a program takes its default locale from the environment. It does so
/// anyway here.
pub const LANGUAGE_FROM_ENVIRONMENT: &[&str] = &[];

/// The settings that choose the default locale. None are known here.
pub const LANGUAGE_SETTINGS: &[[&str; 2]] = &[];
