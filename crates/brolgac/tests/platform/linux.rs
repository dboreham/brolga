//! The Linux forms: procfs, pidfds, `prctl` and extended attributes.

use std::{
    ffi::CString,
    fs, io,
    os::{
        fd::{AsRawFd, BorrowedFd, FromRawFd, OwnedFd},
        unix::{ffi::OsStrExt, process::CommandExt},
    },
    path::{Path, PathBuf},
    process::{Child, Command, ExitStatus},
    time::Duration,
};

fn proc_file(pid: u32, name: &str) -> PathBuf {
    Path::new("/proc").join(pid.to_string()).join(name)
}

/// The fields of a `stat` line after the command name, the first being the state. The name sits in
/// parentheses and can hold anything, so this reads from the last one.
fn stat_fields(stat: &str) -> Option<impl Iterator<Item = &str>> {
    stat.rfind(')')
        .map(|end| stat[end + 1..].split_whitespace())
}

/// Has the program `cmd` starts get SIGKILL when the thread that starts it ends. The kernel
/// watches that thread, so it must wait for the program.
pub fn end_with_starting_thread(cmd: &mut Command) {
    let test = std::process::id();
    // SAFETY: The closure calls only `prctl`, `getppid` and `_exit`, which are async-signal-safe.
    unsafe {
        cmd.pre_exec(move || {
            let signal = libc::c_ulong::try_from(libc::SIGKILL).expect("a signal number fits");
            if libc::prctl(libc::PR_SET_PDEATHSIG, signal) != 0 {
                return Err(io::Error::last_os_error());
            }
            // The test may have ended before the call took effect.
            if u32::try_from(libc::getppid()).ok() != Some(test) {
                libc::_exit(1);
            }
            Ok(())
        })
    };
}

/// Sends SIGKILL to the group that `leader`, an unreaped child, leads.
pub fn kill_group(leader: &Child) -> io::Result<()> {
    let group = libc::pid_t::try_from(leader.id()).expect("a pid fits in pid_t");
    // SAFETY: killpg takes both arguments by value.
    match unsafe { libc::killpg(group, libc::SIGKILL) } {
        0 => Ok(()),
        _ => Err(io::Error::last_os_error()),
    }
}

/// The address-space limit the launcher gives a program bounded to `mib`.
pub fn address_space_limit(mib: u64) -> Option<u64> {
    Some(mib)
}

/// Nothing to add to a launch: the launcher sets the limit and the parent-death signal itself.
pub fn supervise_launch(_cmd: &mut Command, _bound_mib: Option<u64>) {}

/// A child process held by a pidfd, which names that process and no other that takes its pid.
pub struct ProcessHandle(OwnedFd);

impl ProcessHandle {
    /// Watches `pid`, a child that has not been reaped.
    pub fn open(pid: u32) -> io::Result<Self> {
        // SAFETY: The kernel takes a PID and flags by value.
        let fd = unsafe { libc::syscall(libc::SYS_pidfd_open, libc::c_long::from(pid), 0) };
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: A successful pidfd_open returns a new owned file descriptor.
        let fd = unsafe { OwnedFd::from_raw_fd(fd.try_into().expect("fd fits in int")) };
        Ok(Self(fd))
    }

    pub fn try_clone(&self) -> io::Result<Self> {
        self.0.try_clone().map(Self)
    }

    /// Sends `signal`. A signal to a process that has been reaped is dropped.
    pub fn signal(&self, signal: libc::c_int) {
        if let Err(err) = self.send(signal) {
            assert_eq!(
                err.raw_os_error(),
                Some(libc::ESRCH),
                "signal a test program: {err}"
            );
        }
    }

    /// Whether the process has yet to be reaped, so that its pid is still its own.
    fn unreaped(&self) -> bool {
        match self.send(0) {
            Ok(()) => true,
            Err(err) if err.raw_os_error() == Some(libc::ESRCH) => false,
            Err(err) => panic!("pidfd_send_signal: {err}"),
        }
    }

    fn send(&self, signal: libc::c_int) -> io::Result<()> {
        // SAFETY: The call takes a descriptor and a signal by value, with no signal information.
        let sent = unsafe {
            libc::syscall(
                libc::SYS_pidfd_send_signal,
                self.0.as_raw_fd(),
                signal,
                std::ptr::null::<libc::siginfo_t>(),
                0,
            )
        };
        if sent == 0 {
            Ok(())
        } else {
            Err(io::Error::last_os_error())
        }
    }

    /// Waits up to `timeout` for the process to exit, and returns whether it has.
    pub fn exited_within(&self, timeout: Duration) -> bool {
        let mut event = libc::pollfd {
            fd: self.0.as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        let millis = timeout.as_millis().try_into().expect("a timeout in int");
        // SAFETY: poll receives one valid pollfd, and writes only to its revents field.
        let result = unsafe { libc::poll(&mut event, 1, millis) };
        if result == -1 {
            let err = io::Error::last_os_error();
            assert_eq!(err.kind(), io::ErrorKind::Interrupted, "poll child: {err}");
        }
        result == 1
    }

    /// Collects the status of `child`, the process this handle watches.
    pub fn reap(&self, child: &mut Child) -> io::Result<ExitStatus> {
        child.wait()
    }
}

/// A handle on `pid`, which the process list gave as a child of the process `parent`, itself held
/// by `held`. None when it is gone or can no longer be shown to be that child.
pub fn hold_child(pid: u32, parent: u32, held: &ProcessHandle) -> Option<ProcessHandle> {
    let child = match ProcessHandle::open(pid) {
        Ok(child) => child,
        // EINVAL means that the pid now names a thread of another process.
        Err(err) if matches!(err.raw_os_error(), Some(libc::ESRCH | libc::EINVAL)) => return None,
        Err(err) => panic!("pidfd_open of process {pid}: {err}"),
    };
    // The parent is read after the handle is taken. A parent that is unreaped after that read
    // still had its pid during it.
    let stat = fs::read_to_string(proc_file(pid, "stat")).ok()?;
    let listed = parent_field(&stat) == Some(parent);
    (listed && held.unreaped()).then_some(child)
}

/// Every descendant that can be signalled is held, so no group needs ending.
pub fn unheld_group(_root: u32) -> Option<libc::pid_t> {
    None
}

/// The peak resident memory and peak address space of `pid`, in KiB. None while the process has
/// no memory map, as exec and exit can leave it. `wait4` would not do, because its resident size
/// can include pages inherited from the test harness before exec.
pub fn memory_peaks(pid: u32) -> Option<(u64, Option<u64>)> {
    let status = fs::read_to_string(proc_file(pid, "status")).expect("read child status");
    let peak = |key: &str| {
        status
            .lines()
            .find_map(|line| line.strip_prefix(key))
            .map(|field| {
                field
                    .split_whitespace()
                    .next()
                    .expect("memory count")
                    .parse()
                    .expect("memory count is in KiB")
            })
    };
    peak("VmSize:").map(|_| {
        (
            peak("VmHWM:").expect("peak resident memory"),
            Some(peak("VmPeak:").expect("peak address space")),
        )
    })
}

/// CPU time the process has used, in clock ticks, with that of the children it has waited for.
/// None when the process is gone. Exec and exit can briefly leave the file unreadable.
pub fn cpu_ticks(pid: u32) -> Option<u64> {
    let stat = fs::read_to_string(proc_file(pid, "stat")).ok()?;
    let fields: Vec<&str> = stat_fields(&stat)?.collect();
    // After the name, the state is field 3, and user, system, and the children's two follow
    // from field 14.
    let at = |field: usize| fields.get(field - 3)?.parse::<u64>().ok();
    Some(at(14)? + at(15)? + at(16)? + at(17)?)
}

/// The state letter of `pid`, such as `S` for asleep and `Z` for a zombie. None when it is gone.
pub fn process_state(pid: u32) -> Option<char> {
    let stat = match fs::read_to_string(proc_file(pid, "stat")) {
        Ok(stat) => stat,
        // A process reaped between the open and the read gives `ESRCH`.
        Err(err)
            if err.kind() == io::ErrorKind::NotFound || err.raw_os_error() == Some(libc::ESRCH) =>
        {
            return None;
        }
        Err(err) => panic!("read the stat of process {pid}: {err}"),
    };
    let state = stat_fields(&stat).and_then(|mut fields| fields.next()?.chars().next());
    Some(state.unwrap_or_else(|| panic!("the stat of process {pid} has no state: {stat:?}")))
}

/// What [`waiting_report`] says of each thread that sleeps.
pub const SLEEPING_THREAD: &str = " S in ";

/// What each thread of `pid` is doing, for a report that the process makes no progress.
pub fn waiting_report(pid: u32) -> String {
    let read = |path: PathBuf| {
        fs::read_to_string(path)
            .unwrap_or_default()
            .trim()
            .to_owned()
    };
    let mut threads = Vec::new();
    for entry in fs::read_dir(proc_file(pid, "task"))
        .into_iter()
        .flatten()
        .flatten()
    {
        let task = entry.path();
        let stat = read(task.join("stat"));
        let state = stat_fields(&stat)
            .and_then(|mut fields| fields.next())
            .unwrap_or("?")
            .to_owned();
        threads.push(format!(
            "{} {state} in {}",
            entry.file_name().to_string_lossy(),
            read(task.join("wchan"))
        ));
    }
    threads.join("; ")
}

/// Whether [`processes`] has a form here.
pub const LISTS_PROCESSES: bool = true;

/// Whether the host's own runtime has the waits of macOS.
pub const HOST_WAITS_ARE_MACOS: bool = false;

/// Whether a test that opens thousands of loopback connections can leave none for the others.
pub const PORTS_RUN_OUT: bool = false;

/// Whether a connection to a server whose queue is full is reset. It waits here.
pub const QUEUE_RESETS: bool = false;

/// What a program reads as `os.name`.
pub const OS_NAME: &str = "Linux";

/// Every running process with its parent's pid.
pub fn processes() -> Vec<(u32, u32)> {
    let mut found = Vec::new();
    for entry in fs::read_dir("/proc").into_iter().flatten().flatten() {
        let Some(pid) = entry
            .file_name()
            .to_str()
            .and_then(|name| name.parse::<u32>().ok())
        else {
            continue;
        };
        let Ok(stat) = fs::read_to_string(entry.path().join("stat")) else {
            continue;
        };
        if let Some(parent) = parent_field(&stat) {
            found.push((pid, parent));
        }
    }
    found
}

/// The parent's pid, from the text of a `stat` file.
fn parent_field(stat: &str) -> Option<u32> {
    stat_fields(stat)?.nth(1)?.parse().ok()
}

/// What `pid` was started with, its name first. None when it is gone.
pub fn arguments(pid: u32) -> Option<Vec<Vec<u8>>> {
    let all = fs::read(proc_file(pid, "cmdline")).ok()?;
    let mut all: Vec<_> = all.split(|&byte| byte == 0).map(<[u8]>::to_vec).collect();
    // A NUL ends the last one too.
    all.pop();
    Some(all)
}

/// The command name of `pid`, or None when it is gone.
pub fn process_name(pid: u32) -> Option<String> {
    let name = fs::read_to_string(proc_file(pid, "comm")).ok()?;
    Some(name.trim().to_owned())
}

/// The program file `pid` runs.
pub fn executable(pid: u32) -> io::Result<PathBuf> {
    fs::read_link(proc_file(pid, "exe"))
}

/// How many bytes the pipe `fd` holds when full.
pub fn pipe_capacity(fd: BorrowedFd<'_>) -> usize {
    // SAFETY: `fd` is an open pipe end, and `F_GETPIPE_SZ` takes no argument.
    let capacity = unsafe { libc::fcntl(fd.as_raw_fd(), libc::F_GETPIPE_SZ) };
    assert!(capacity > 0, "the descriptor is a pipe");
    usize::try_from(capacity).expect("a positive capacity")
}

/// Loads `library` into the program that `cmd` starts.
pub fn preload(cmd: &mut Command, library: &Path) {
    cmd.env("LD_PRELOAD", library);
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

/// Ends the connection of the socket `fd`, whatever copies of the descriptor there are, so that the
/// next write to it fails. Returns false for anything but a socket.
pub fn end_connection(fd: BorrowedFd<'_>) -> bool {
    // SAFETY: `shutdown` takes no pointers, and `fd` is open.
    unsafe { libc::shutdown(fd.as_raw_fd(), libc::SHUT_RDWR) == 0 }
}

/// Fills the new pipe from `write` to `read` until it has room for `room` more bytes.
pub fn fill_pipe(_read: BorrowedFd<'_>, write: BorrowedFd<'_>, room: usize) {
    use std::io::Write;

    let size = pipe_capacity(write);
    let write = write.try_clone_to_owned().expect("share the pipe");
    fs::File::from(write)
        .write_all(&vec![b'.'; size - room])
        .expect("fill the pipe");
}

/// A stream that refuses every write.
pub fn full_stream() -> fs::File {
    fs::File::options()
        .write(true)
        .open("/dev/full")
        .expect("open /dev/full")
}

/// A connected pair of Unix `SOCK_SEQPACKET` sockets.
pub fn seqpacket_pair() -> (OwnedFd, OwnedFd) {
    let mut ends = [0; 2];
    // SAFETY: `ends` has room for the two descriptors.
    let made = unsafe {
        libc::socketpair(
            libc::AF_UNIX,
            libc::SOCK_SEQPACKET | libc::SOCK_CLOEXEC,
            0,
            ends.as_mut_ptr(),
        )
    };
    assert_eq!(made, 0, "socketpair: {}", io::Error::last_os_error());
    // SAFETY: Both are new descriptors with no other owner.
    ends.map(|fd| unsafe { OwnedFd::from_raw_fd(fd) }).into()
}

fn c_string(bytes: &[u8]) -> CString {
    CString::new(bytes).expect("no NUL inside")
}

/// Sets the extended attribute `name` on the file `path` leads to.
pub fn set_attribute(path: &Path, name: &str, value: &[u8]) -> io::Result<()> {
    let path = c_string(path.as_os_str().as_bytes());
    let name = c_string(name.as_bytes());
    // SAFETY: Both strings are NUL-terminated and `value` is live for its length.
    let rc = unsafe {
        libc::setxattr(
            path.as_ptr(),
            name.as_ptr(),
            value.as_ptr().cast(),
            value.len(),
            0,
        )
    };
    if rc == 0 {
        Ok(())
    } else {
        Err(io::Error::last_os_error())
    }
}

/// Whether `path` itself, a link not followed, has the extended attribute `name`.
pub fn has_attribute(path: &Path, name: &str) -> bool {
    let path = c_string(path.as_os_str().as_bytes());
    let name = c_string(name.as_bytes());
    // SAFETY: Both strings are NUL-terminated, and a size of 0 writes nothing.
    unsafe { libc::lgetxattr(path.as_ptr(), name.as_ptr(), std::ptr::null_mut(), 0) >= 0 }
}

/// Returns freed heap pages to the system. glibc keeps them in the arena of each long-lived
/// thread, so a test binary that frees much on many threads holds more than it uses.
pub fn release_unused_heap() {
    #[cfg(target_env = "gnu")]
    // SAFETY: glibc malloc_trim(0) has no Rust aliasing or lifetime preconditions.
    unsafe {
        libc::malloc_trim(0);
    }
}

/// The arguments with which a program takes its default locale from the environment. It does so
/// anyway here.
pub const LANGUAGE_FROM_ENVIRONMENT: &[&str] = &[];

/// The settings that choose the default locale. Here only the environment does.
pub const LANGUAGE_SETTINGS: &[[&str; 2]] = &[];
