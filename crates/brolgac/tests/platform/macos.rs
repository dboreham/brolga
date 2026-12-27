//! The macOS forms: libproc, `waitid`, `kill` and extended attributes.
//!
//! The process calls are declared in `<libproc.h>`, their records and flavors in
//! `<sys/proc_info.h>` and `<sys/resource.h>`. `<libproc.h>` says that its interfaces may change in
//! a later release, and Apple offers no other call for another process's memory peak.
//!
//! Supervision here is weaker than on Linux:
//!
//! - No kernel limit bounds a program's memory. The supervisor and the watcher sample its physical
//!   footprint, so a program can pass a limit by what it allocates between two samples.
//! - Only the program's own footprint is sampled, not that of the processes it starts.
//! - The watcher ends a program's process group. A process that leaves the group survives.
//! - Nothing holds a process that the test run did not start, so none below a child is signalled by
//!   its pid.

use std::{
    ffi::{CStr, CString, OsStr},
    fs,
    hash::{DefaultHasher, Hash, Hasher},
    io,
    mem::{size_of, zeroed},
    os::{
        fd::{AsFd, AsRawFd, BorrowedFd, OwnedFd},
        unix::{
            ffi::OsStrExt,
            fs::PermissionsExt,
            process::{CommandExt, ExitStatusExt},
        },
    },
    path::{Path, PathBuf},
    process::{Child, Command, ExitStatus, Stdio},
    ptr,
    sync::{Arc, Mutex, MutexGuard, OnceLock},
    time::{Duration, Instant},
};

/// `<sys/proc_info.h>`, which `libc` does not carry.
const PROC_PIDLISTTHREADS: libc::c_int = 6;

const BYTES_PER_KIB: u64 = 1024;
const NANOS_PER_TICK: u128 = 10_000_000;

/// How often [`ProcessHandle::exited_within`] looks.
const EXIT_POLL: Duration = Duration::from_millis(1);

fn last_errno() -> libc::c_int {
    io::Error::last_os_error().raw_os_error().unwrap_or(0)
}

fn native(pid: u32) -> libc::pid_t {
    libc::pid_t::try_from(pid).expect("a pid fits in pid_t")
}

fn failed(call: &str, pid: u32) -> ! {
    let err = io::Error::last_os_error();
    panic!("{call} of process {pid}: {err}")
}

/// Reads one record with `proc_pidinfo`. None when no process has the pid, or no thread has the
/// handle `arg`.
///
/// # Safety
///
/// `T` must be the record of `flavor`, and valid when all zero.
unsafe fn pid_info<T>(pid: u32, flavor: libc::c_int, arg: u64, call: &str) -> Option<T> {
    // SAFETY: The caller says that an all-zero `T` is valid.
    let mut record: T = unsafe { zeroed() };
    let size = libc::c_int::try_from(size_of::<T>()).expect("a record fits in int");
    // SAFETY: `record` has room for `size` bytes.
    let read =
        unsafe { libc::proc_pidinfo(native(pid), flavor, arg, (&raw mut record).cast(), size) };
    if read == size {
        return Some(record);
    }
    if read == 0 && last_errno() == libc::ESRCH {
        return None;
    }
    failed(call, pid)
}

/// The short record of `pid`, which names a zombie too. None when it is gone.
fn short_info(pid: u32) -> Option<libc::proc_bsdshortinfo> {
    // A nonzero argument asks for zombies as well.
    // SAFETY: The record matches the flavor and holds only integers.
    unsafe {
        pid_info(
            pid,
            libc::PROC_PIDT_SHORTBSDINFO,
            1,
            "proc_pidinfo(PROC_PIDT_SHORTBSDINFO)",
        )
    }
}

/// None when no process has the pid.
fn rusage(pid: u32) -> Option<libc::rusage_info_v4> {
    // SAFETY: The record holds only integers.
    let mut usage: libc::rusage_info_v4 = unsafe { zeroed() };
    // SAFETY: The flavor names the record passed. The call takes its address, though the
    // parameter's type is a pointer to a pointer.
    let rc = unsafe {
        libc::proc_pid_rusage(
            native(pid),
            libc::RUSAGE_INFO_V4,
            (&raw mut usage).cast::<libc::rusage_info_t>(),
        )
    };
    if rc == 0 {
        return Some(usage);
    }
    if last_errno() == libc::ESRCH {
        return None;
    }
    failed("proc_pid_rusage", pid)
}

/// The peak physical footprint of `pid` in KiB. macOS keeps no peak of the address space. The
/// kernel also answers for a program that has ended and is not reaped.
pub fn memory_peaks(pid: u32) -> Option<(u64, Option<u64>)> {
    let peak = rusage(pid)?.ri_lifetime_max_phys_footprint;
    assert!(
        peak > 0,
        "proc_pid_rusage gives process {pid} a peak footprint of 0"
    );
    Some((peak.div_ceil(BYTES_PER_KIB), None))
}

/// CPU time the process has used, in units of 10 ms, with that of the children it has waited for.
/// None when the process is gone.
#[expect(
    deprecated,
    reason = "libc has the timebase call, and the crate it points to would be a new one"
)]
pub fn cpu_ticks(pid: u32) -> Option<u64> {
    let usage = rusage(pid)?;
    let mut base = libc::mach_timebase_info { numer: 0, denom: 0 };
    // SAFETY: The call writes one record through a pointer to a local.
    let rc = unsafe { libc::mach_timebase_info(&mut base) };
    assert!(
        rc == 0 && base.denom != 0,
        "mach_timebase_info returned {rc}"
    );
    let units = u128::from(usage.ri_user_time)
        + u128::from(usage.ri_system_time)
        + u128::from(usage.ri_child_user_time)
        + u128::from(usage.ri_child_system_time);
    let nanos = units * u128::from(base.numer) / u128::from(base.denom);
    Some(u64::try_from(nanos / NANOS_PER_TICK).expect("CPU time fits in u64"))
}

/// The handles of the threads of `pid`, or None when it is gone.
fn thread_handles(pid: u32) -> Result<Option<Vec<u64>>, io::Error> {
    let mut handles = vec![0_u64; 64];
    loop {
        let size = libc::c_int::try_from(size_of_val(&handles[..])).expect("a list fits in int");
        // A list with no thread also reads as 0 bytes, and then sets no error.
        // SAFETY: `__error` points at this thread's `errno`.
        unsafe { *libc::__error() = 0 };
        // SAFETY: `handles` has room for `size` bytes.
        let read = unsafe {
            libc::proc_pidinfo(
                native(pid),
                PROC_PIDLISTTHREADS,
                0,
                handles.as_mut_ptr().cast(),
                size,
            )
        };
        if read <= 0 {
            return match last_errno() {
                0 => Ok(Some(Vec::new())),
                libc::ESRCH => Ok(None),
                _ => Err(io::Error::last_os_error()),
            };
        }
        if read < size {
            let count = usize::try_from(read).expect("a positive size") / size_of::<u64>();
            handles.truncate(count);
            return Ok(Some(handles));
        }
        handles.resize(handles.len() * 2, 0);
    }
}

/// The record of the thread of `pid` with `handle`, or None when the thread has ended.
fn thread_info(pid: u32, handle: u64) -> Option<libc::proc_threadinfo> {
    // SAFETY: The record matches the flavor and holds only integers.
    unsafe {
        pid_info(
            pid,
            libc::PROC_PIDTHREADINFO,
            handle,
            "proc_pidinfo(PROC_PIDTHREADINFO)",
        )
    }
}

/// The state of `pid` as Linux letters it, such as `S` for asleep and `Z` for a zombie. None when
/// it is gone.
///
/// A process is asleep only when every one of its threads waits. `X` is a process that has no
/// thread left and is not yet a zombie.
pub fn process_state(pid: u32) -> Option<char> {
    let status = short_info(pid)?.pbsi_status;
    if status == libc::SZOMB {
        return Some('Z');
    }
    if status == libc::SSTOP {
        return Some('T');
    }
    let handles = thread_handles(pid).unwrap_or_else(|err| {
        panic!("proc_pidinfo(PROC_PIDLISTTHREADS) of process {pid}: {err}")
    })?;
    let states: Vec<libc::c_int> = handles
        .into_iter()
        .filter_map(|handle| thread_info(pid, handle))
        .map(|thread| thread.pth_run_state)
        .collect();
    Some(if states.is_empty() {
        'X'
    } else if states.iter().all(|&s| s == libc::TH_STATE_WAITING) {
        'S'
    } else if states.contains(&libc::TH_STATE_UNINTERRUPTIBLE) {
        'D'
    } else {
        'R'
    })
}

/// What [`waiting_report`] says of each thread that sleeps.
pub const SLEEPING_THREAD: &str = " waiting";

/// What each thread of `pid` is doing, for a report that the process makes no progress. macOS
/// does not say what a thread waits for.
pub fn waiting_report(pid: u32) -> String {
    let handles = match thread_handles(pid) {
        Ok(Some(handles)) => handles,
        Ok(None) => return "the process is gone".to_owned(),
        Err(err) => return format!("proc_pidinfo(PROC_PIDLISTTHREADS): {err}"),
    };
    let threads: Vec<String> = handles
        .into_iter()
        .filter_map(|handle| thread_info(pid, handle))
        .map(|thread| {
            let state = match thread.pth_run_state {
                libc::TH_STATE_RUNNING => "running",
                libc::TH_STATE_STOPPED => "stopped",
                libc::TH_STATE_WAITING => "waiting",
                libc::TH_STATE_UNINTERRUPTIBLE => "waiting uninterruptibly",
                libc::TH_STATE_HALTED => "halted",
                _ => "in an unknown state",
            };
            format!("thread {:?} {state}", text(&thread.pth_name))
        })
        .collect();
    threads.join("; ")
}

/// The text of a NUL-padded field.
fn text(field: &[libc::c_char]) -> String {
    let bytes: Vec<u8> = field
        .iter()
        .map(|&c| c.cast_unsigned())
        .take_while(|&c| c != 0)
        .collect();
    String::from_utf8_lossy(&bytes).into_owned()
}

/// Whether [`processes`] has a form here.
pub const LISTS_PROCESSES: bool = true;

/// Whether the host's own runtime has the waits of macOS.
pub const HOST_WAITS_ARE_MACOS: bool = true;

/// Whether a test that opens thousands of loopback connections can leave none for the others. The
/// system has 16,384 ports for connections, and one that is closed keeps its port for 30 seconds.
pub const PORTS_RUN_OUT: bool = true;

/// Whether a connection to a server whose queue is full is reset. The queue holds 128 at most.
pub const QUEUE_RESETS: bool = true;

/// What a program reads as `os.name`.
pub const OS_NAME: &str = "Mac OS X";

/// Every pid from `proc_listallpids`.
fn all_pids() -> Vec<u32> {
    let mut pids: Vec<libc::pid_t> = vec![0; 4096];
    loop {
        let size = libc::c_int::try_from(size_of_val(&pids[..])).expect("a list fits in int");
        // SAFETY: `pids` has room for `size` bytes.
        let count = unsafe { libc::proc_listallpids(pids.as_mut_ptr().cast(), size) };
        // The system always has processes, so none means that the call failed.
        assert!(
            count > 0,
            "proc_listallpids: {}",
            io::Error::last_os_error()
        );
        let count = usize::try_from(count).expect("a positive count");
        if count < pids.len() {
            pids.truncate(count);
            return pids
                .into_iter()
                .filter_map(|pid| u32::try_from(pid).ok())
                .collect();
        }
        pids.resize(pids.len() * 2, 0);
    }
}

/// Every running process with its parent's pid.
///
/// A process that may not be inspected is left out, since it is none that this run started.
pub fn processes() -> Vec<(u32, u32)> {
    let mut found = Vec::new();
    for pid in all_pids().into_iter().filter(|&pid| pid != 0) {
        // SAFETY: The record holds only integers.
        let mut info: libc::proc_bsdshortinfo = unsafe { zeroed() };
        let size = libc::c_int::try_from(size_of::<libc::proc_bsdshortinfo>())
            .expect("a record fits in int");
        // SAFETY: `info` has room for `size` bytes, and matches the flavor.
        let read = unsafe {
            libc::proc_pidinfo(
                native(pid),
                libc::PROC_PIDT_SHORTBSDINFO,
                1,
                (&raw mut info).cast(),
                size,
            )
        };
        if read == size {
            found.push((pid, info.pbsi_ppid));
        } else if !(read == 0 && matches!(last_errno(), libc::ESRCH | libc::EPERM)) {
            failed("proc_pidinfo(PROC_PIDT_SHORTBSDINFO)", pid);
        }
    }
    let own = std::process::id();
    assert!(
        found.iter().any(|&(pid, _)| pid == own),
        "proc_listallpids and proc_pidinfo do not list this process"
    );
    found
}

/// What `pid` was started with, its name first. None when it is gone, is ending or belongs to
/// another user.
pub fn arguments(pid: u32) -> Option<Vec<Vec<u8>>> {
    let mut query = [libc::CTL_KERN, libc::KERN_PROCARGS2, native(pid)];
    // <sys/sysctl.h>: no process has more than `kern.argmax`, which is 1 MiB.
    let mut record = vec![0_u8; 1 << 20];
    let mut len = record.len();
    // SAFETY: `query` holds three numbers, and `record` has room for `len` bytes.
    let status = unsafe {
        libc::sysctl(
            query.as_mut_ptr(),
            3,
            record.as_mut_ptr().cast(),
            &raw mut len,
            ptr::null_mut(),
            0,
        )
    };
    if status != 0 {
        // The call says EINVAL for a process that is gone and for one of another user, and EIO for
        // one that is ending.
        let errno = last_errno();
        assert!(
            matches!(errno, libc::EINVAL | libc::EIO),
            "sysctl(KERN_PROCARGS2) of {pid}: errno {errno}"
        );
        return None;
    }
    record.truncate(len);
    // The number of arguments, the path of the program, NULs up to a boundary, the arguments.
    let (count, rest) = record.split_first_chunk::<4>()?;
    let count = usize::try_from(i32::from_ne_bytes(*count)).ok()?;
    let path = rest.iter().position(|&byte| byte == 0)?;
    let start = path + rest[path..].iter().position(|&byte| byte != 0)?;
    Some(
        rest[start..]
            .split(|&byte| byte == 0)
            .take(count)
            .map(<[u8]>::to_vec)
            .collect(),
    )
}

/// The command name of `pid`, or None when it is gone.
pub fn process_name(pid: u32) -> Option<String> {
    short_info(pid).map(|info| text(&info.pbsi_comm))
}

/// The program file `pid` runs.
pub fn executable(pid: u32) -> io::Result<PathBuf> {
    let size = u32::try_from(libc::PROC_PIDPATHINFO_MAXSIZE).expect("a positive size");
    let mut path = vec![0_u8; usize::try_from(size).expect("a size")];
    // SAFETY: `path` has room for `size` bytes.
    let length = unsafe { libc::proc_pidpath(native(pid), path.as_mut_ptr().cast(), size) };
    if length <= 0 {
        let err = io::Error::last_os_error();
        return Err(io::Error::new(
            err.kind(),
            format!("proc_pidpath of process {pid}: {err}"),
        ));
    }
    path.truncate(usize::try_from(length).expect("a positive length"));
    Ok(PathBuf::from(OsStr::from_bytes(&path)))
}

/// Whether the child `pid` has ended, without reaping it.
fn has_ended(pid: u32) -> io::Result<bool> {
    loop {
        // SAFETY: An all-zero `siginfo_t` is a valid value. The call leaves it that way when no
        // child has ended.
        let mut info: libc::siginfo_t = unsafe { zeroed() };
        let options = libc::WEXITED | libc::WNOHANG | libc::WNOWAIT;
        // SAFETY: `waitid` writes one `siginfo_t` through a pointer to a local.
        if unsafe { libc::waitid(libc::P_PID, pid, &mut info, options) } == 0 {
            return Ok(info.si_pid != 0);
        }
        let err = io::Error::last_os_error();
        if err.kind() != io::ErrorKind::Interrupted {
            return Err(err);
        }
    }
}

/// A child process. Its pid names it until [`reap`](Self::reap) collects it, after which the
/// handle and its clones send nothing to that pid.
pub struct ProcessHandle {
    pid: u32,
    /// Held while the pid is used or freed, so that no signal can follow the reap.
    reaped: Arc<Mutex<bool>>,
}

impl ProcessHandle {
    /// Watches `pid`, a child that has not been reaped.
    pub fn open(pid: u32) -> io::Result<Self> {
        has_ended(pid)?;
        Ok(Self {
            pid,
            reaped: Arc::new(Mutex::new(false)),
        })
    }

    pub fn try_clone(&self) -> io::Result<Self> {
        Ok(Self {
            pid: self.pid,
            reaped: Arc::clone(&self.reaped),
        })
    }

    fn reaped(&self) -> MutexGuard<'_, bool> {
        self.reaped.lock().expect("no holder of the pid panics")
    }

    /// Sends `signal`. A signal to a process that has been reaped is dropped.
    pub fn signal(&self, signal: libc::c_int) {
        let reaped = self.reaped();
        if *reaped {
            return;
        }
        // SAFETY: `kill` takes both arguments by value. The child is not reaped while the lock is
        // held, so the pid is its own.
        let sent = unsafe { libc::kill(native(self.pid), signal) };
        let err = io::Error::last_os_error();
        drop(reaped);
        if sent != 0 {
            assert_eq!(
                err.raw_os_error(),
                Some(libc::ESRCH),
                "signal a test program: {err}"
            );
        }
    }

    /// Waits up to `timeout` for the process to exit, and returns whether it has.
    pub fn exited_within(&self, timeout: Duration) -> bool {
        let deadline = Instant::now() + timeout;
        loop {
            let reaped = self.reaped();
            let ended = *reaped || has_ended(self.pid).expect("waitid on a test program");
            drop(reaped);
            if ended {
                return true;
            }
            if Instant::now() >= deadline {
                return false;
            }
            std::thread::sleep(EXIT_POLL);
        }
    }

    /// Collects the status of `child`, the process this handle watches. It waits under the lock,
    /// so the child must have been killed or have ended.
    pub fn reap(&self, child: &mut Child) -> io::Result<ExitStatus> {
        assert_eq!(child.id(), self.pid, "the handle watches this child");
        let mut reaped = self.reaped();
        let status = child.wait()?;
        *reaped = true;
        Ok(status)
    }
}

/// No handle names a process that this one did not start, so none is given.
pub fn hold_child(_pid: u32, _parent: u32, _held: &ProcessHandle) -> Option<ProcessHandle> {
    None
}

/// The group to end for the descendants of `root` that nothing holds: the one `root` leads, unless
/// it is this process's own. Until `root` is reaped its pid, and so the group's id, names nothing
/// else.
pub fn unheld_group(root: u32) -> Option<libc::pid_t> {
    let group = native(root);
    // SAFETY: `getpgrp` takes no memory.
    let own = unsafe { libc::getpgrp() };
    short_info(root)
        .filter(|info| info.pbsi_pgid == root && group != own)
        .map(|_| group)
}

/// How long an ended leader may take to show as a zombie.
const ZOMBIE_WAIT: Duration = Duration::from_secs(1);

/// Sends SIGKILL to the group that `leader`, an unreaped child, leads.
///
/// `killpg` passes over zombies here and fails when it finds nothing else, as it does once the
/// program has ended and left nothing running.
pub fn kill_group(leader: &Child) -> io::Result<()> {
    // SAFETY: killpg takes both arguments by value.
    if unsafe { libc::killpg(native(leader.id()), libc::SIGKILL) } == 0 {
        return Ok(());
    }
    let err = io::Error::last_os_error();
    if matches!(err.raw_os_error(), Some(libc::ESRCH | libc::EPERM)) {
        let deadline = Instant::now() + ZOMBIE_WAIT;
        while Instant::now() < deadline {
            if has_ended(leader.id())? {
                return Ok(());
            }
            std::thread::sleep(EXIT_POLL);
        }
    }
    Err(io::Error::new(err.kind(), format!("killpg: {err}")))
}

/// Has the program `cmd` starts end when this process does. The program leads a process group of
/// its own, which a watcher in that group ends.
pub fn end_with_starting_thread(cmd: &mut Command) {
    watch(cmd, None);
}

/// The launcher sets no address-space limit, because macOS refuses one below what a process
/// already maps.
pub fn address_space_limit(_mib: u64) -> Option<u64> {
    None
}

/// Adds the watcher to a launch: it ends the program when this process ends, and when the
/// program's footprint passes `bound_mib`, whether or not this process is running then.
pub fn supervise_launch(cmd: &mut Command, bound_mib: Option<u64>) {
    watch(
        cmd,
        bound_mib.map(|mib| mib * BYTES_PER_KIB * BYTES_PER_KIB),
    );
}

/// How long a launch waits for its watcher.
const READY_DEADLINE: Duration = Duration::from_secs(30);

/// One wait of the deadline, which is a count of these and so needs no clock after `fork`.
const READY_SLICE_MS: libc::c_int = 100;

const WATCHER_FLAGS: &[&str] = &["-std=gnu11", "-O2", "-Wall", "-Wextra", "-Werror"];

/// The watcher, built from `watcher.c` once for each source.
fn watcher_path() -> &'static Path {
    static PATH: OnceLock<PathBuf> = OnceLock::new();
    PATH.get_or_init(|| {
        let source = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/platform/watcher.c");
        let dir = Path::new(env!("CARGO_TARGET_TMPDIR"));
        fs::create_dir_all(dir).expect("create test build scratch");
        let mut key = DefaultHasher::new();
        include_bytes!("watcher.c").hash(&mut key);
        std::env::consts::ARCH.hash(&mut key);
        WATCHER_FLAGS.hash(&mut key);
        let path = dir.join(format!("watcher-{:016x}", key.finish()));
        if !path.is_file() {
            let staging = tempfile::NamedTempFile::new_in(dir)
                .expect("stage the watcher")
                .into_temp_path();
            let built = Command::new("cc")
                .args(WATCHER_FLAGS)
                .arg(source)
                .arg("-o")
                .arg(&staging)
                .output()
                .expect("invoke cc for the watcher");
            assert!(
                built.status.success(),
                "could not compile the watcher: {}",
                String::from_utf8_lossy(&built.stderr),
            );
            fs::set_permissions(&staging, fs::Permissions::from_mode(0o700))
                .expect("make the watcher executable");
            staging.persist(&path).expect("publish the watcher");
        }
        path
    })
}

fn watch(cmd: &mut Command, bound: Option<u64>) {
    watch_with(cmd, watcher_path(), bound, READY_DEADLINE);
}

fn watch_with(cmd: &mut Command, watcher: &Path, bound: Option<u64>, deadline: Duration) {
    cmd.process_group(0);
    let start = Start {
        watcher: c_string(watcher.as_os_str().as_bytes()),
        test: native(std::process::id()),
        test_text: c_string(std::process::id().to_string().as_bytes()),
        bound_text: c_string(bound.unwrap_or(0).to_string().as_bytes()),
        slices: deadline
            .as_millis()
            .div_ceil(READY_SLICE_MS.unsigned_abs().into())
            .try_into()
            .expect("a deadline in slices"),
        // The program's own standard error is lost when its launch fails.
        log: io::stderr()
            .as_fd()
            .try_clone_to_owned()
            .expect("copy standard error"),
    };
    // SAFETY: Between fork and exec the closure makes bare system calls only. It allocates no
    // memory and takes no lock.
    unsafe { cmd.pre_exec(move || start.run()) };
}

/// What starting a watcher needs, made before the fork.
struct Start {
    watcher: CString,
    test: libc::pid_t,
    test_text: CString,
    bound_text: CString,
    slices: u32,
    /// A copy of the test run's standard error, for this launch and its watcher.
    log: OwnedFd,
}

/// What the ready pipe said.
enum Ready {
    Yes,
    Closed,
    Late,
    Failed {
        call: &'static [u8],
        error: libc::c_int,
    },
}

impl Start {
    /// Runs between fork and exec, in the process that becomes the program.
    fn run(&self) -> io::Result<()> {
        let errno = || io::Error::from_raw_os_error(last_errno());
        // SAFETY: These calls take no memory.
        let program = unsafe { libc::getpid() };
        // SAFETY: As above.
        if unsafe { libc::getpgrp() } != program {
            self.report(b"the program does not lead its process group");
            return Err(io::Error::from_raw_os_error(libc::EPERM));
        }
        let mut ready = [0; 2];
        // SAFETY: `ready` has room for the two descriptors.
        if unsafe { libc::pipe(ready.as_mut_ptr()) } != 0 {
            self.report(b"pipe failed");
            return Err(errno());
        }
        // The watcher inherits this copy, which is not close-on-exec, and reports to it.
        // SAFETY: `dup` takes a descriptor by value.
        let report_to = unsafe { libc::dup(self.log.as_raw_fd()) };
        if report_to == -1 {
            self.report(b"dup failed");
            return Err(errno());
        }
        let mut ready_text = [0; 12];
        let ready_text = decimal(ready[1].unsigned_abs(), &mut ready_text);
        let mut report_text = [0; 12];
        let report_text = decimal(report_to.unsigned_abs(), &mut report_text);
        let arguments: [*const libc::c_char; 6] = [
            self.watcher.as_ptr(),
            self.test_text.as_ptr(),
            self.bound_text.as_ptr(),
            ready_text.as_ptr().cast(),
            report_text.as_ptr().cast(),
            ptr::null(),
        ];
        let environment: [*const libc::c_char; 1] = [ptr::null()];
        let mut middle = 0;
        // SAFETY: The path and arguments are NUL-terminated, both lists end in null, and there
        // are no file actions or attributes.
        let spawned = unsafe {
            libc::posix_spawn(
                &mut middle,
                self.watcher.as_ptr(),
                ptr::null(),
                ptr::null(),
                arguments.as_ptr().cast(),
                environment.as_ptr().cast(),
            )
        };
        // SAFETY: Both descriptors are this process's own.
        unsafe {
            libc::close(ready[1]);
            libc::close(report_to);
        }
        if spawned != 0 {
            self.report(b"posix_spawn of the watcher failed");
            return Err(io::Error::from_raw_os_error(spawned));
        }
        let answer = self.await_ready(ready[0]);
        // SAFETY: The descriptor is this process's own.
        unsafe { libc::close(ready[0]) };
        // A watcher that may still hold the pipe is ended before it is waited for.
        if matches!(answer, Ready::Late | Ready::Failed { .. }) {
            end_watcher(program);
        }
        let mut status = 0;
        // SAFETY: `status` is a live local.
        while unsafe { libc::waitpid(middle, &mut status, 0) } == -1 {
            if last_errno() != libc::EINTR {
                self.report(b"waitpid for the watcher failed");
                return Err(errno());
            }
        }
        match answer {
            Ready::Yes => {}
            Ready::Closed => {
                self.report(b"no watcher started");
                return Err(io::Error::from_raw_os_error(libc::ECHILD));
            }
            Ready::Late => {
                self.report(b"the watcher did not report ready in time");
                return Err(io::Error::from_raw_os_error(libc::ETIMEDOUT));
            }
            Ready::Failed { call, error } => {
                let mut error_text = [0; 12];
                let digits = decimal(error.unsigned_abs(), &mut error_text);
                self.report_parts(&[
                    call,
                    b" of the watcher's ready pipe failed with error ",
                    &digits[..digits.len() - 1],
                ]);
                return Err(io::Error::from_raw_os_error(error));
            }
        }
        // A test that ended before the watcher registered may have left its pid to another
        // process.
        // SAFETY: `getppid` takes no memory.
        if unsafe { libc::getppid() } != self.test {
            // SAFETY: `_exit` is async-signal-safe.
            unsafe { libc::_exit(1) };
        }
        Ok(())
    }

    /// Waits for the watcher's byte. Every turn uses up one slice, however it ends.
    fn await_ready(&self, pipe: libc::c_int) -> Ready {
        let mut wait = libc::pollfd {
            fd: pipe,
            events: libc::POLLIN,
            revents: 0,
        };
        for _ in 0..self.slices {
            // SAFETY: One `pollfd` is passed.
            match unsafe { libc::poll(&mut wait, 1, READY_SLICE_MS) } {
                0 => continue,
                -1 if last_errno() == libc::EINTR => continue,
                -1 => {
                    return Ready::Failed {
                        call: b"poll",
                        error: last_errno(),
                    };
                }
                _ => {}
            }
            let mut byte = 0_u8;
            // SAFETY: `byte` has room for one byte.
            match unsafe { libc::read(pipe, (&raw mut byte).cast(), 1) } {
                1 => return Ready::Yes,
                0 => return Ready::Closed,
                _ if last_errno() == libc::EINTR => {}
                _ => {
                    return Ready::Failed {
                        call: b"read",
                        error: last_errno(),
                    };
                }
            }
        }
        Ready::Late
    }

    /// Writes a line to the test run's standard error with `write` alone.
    fn report(&self, what: &[u8]) {
        self.report_parts(&[what]);
    }

    fn report_parts(&self, what: &[&[u8]]) {
        let start: &[u8] = b"tests/platform watcher: ";
        for part in [start].iter().chain(what).chain([&b"\n".as_slice()]) {
            // SAFETY: `part` is live for its length.
            unsafe { libc::write(self.log.as_raw_fd(), part.as_ptr().cast(), part.len()) };
        }
    }
}

/// The digits of `number` and a NUL, written at the end of `into`, which starts all zero.
fn decimal(mut number: u32, into: &mut [u8; 12]) -> &[u8] {
    let mut at = into.len() - 1;
    loop {
        at -= 1;
        into[at] = b'0' + u8::try_from(number % 10).expect("a digit");
        number /= 10;
        if number == 0 {
            return &into[at..];
        }
    }
}

/// Ends a watcher that did not report ready. This process leaves its group and ends what stayed.
/// The group's id is this process's pid, so it names no other group.
fn end_watcher(program: libc::pid_t) {
    // SAFETY: These calls take no memory.
    let left = unsafe { libc::setpgid(0, libc::getpgid(libc::getppid())) } == 0;
    // A group that cannot be left is ended with this process in it.
    let group = if left { -program } else { 0 };
    // SAFETY: A negative pid names a group, and 0 the caller's own.
    unsafe { libc::kill(group, libc::SIGKILL) };
}

/// How many bytes a pipe holds once a write that waits has filled it. macOS cannot be asked. A new
/// pipe holds less and grows up to this, unless the system is short of room for pipes.
pub fn pipe_capacity(_fd: BorrowedFd<'_>) -> usize {
    64 * 1024
}

/// Loads `library` into the program that is added to `cmd` next. macOS takes the variable away
/// from a program of its own, such as `env` or `sh`, so another `env` sets it as the last step.
pub fn preload(cmd: &mut Command, library: &Path) {
    let mut setting = std::ffi::OsString::from("DYLD_INSERT_LIBRARIES=");
    setting.push(library);
    cmd.arg("env").arg(setting);
}

/// Writes to the pipe `write`, which is left not blocking, until it is full.
fn write_until_full(write: &mut fs::File) {
    use std::io::Write;

    // SAFETY: `F_SETFL` changes only the flags of a pipe that the caller holds open.
    let set = unsafe { libc::fcntl(write.as_raw_fd(), libc::F_SETFL, libc::O_NONBLOCK) };
    assert_eq!(set, 0, "{}", io::Error::last_os_error());
    // Single bytes at the end, since a longer write is refused while some room is left.
    for size in [4096, 1] {
        let refused = loop {
            if let Err(refused) = write.write_all(&vec![b'.'; size]) {
                break refused;
            }
        };
        assert_eq!(refused.kind(), io::ErrorKind::WouldBlock, "{refused}");
    }
}

/// Whether `fd` is a socket, whose connection ends when the caller closes it. After a `shutdown`
/// macOS takes the bytes of later writes for as long as another process has a copy of `fd`. Without
/// one, a writer fills the socket and then waits until the last copy is closed.
pub fn end_connection(fd: BorrowedFd<'_>) -> bool {
    use std::os::unix::fs::FileTypeExt;

    let file = fs::File::from(fd.try_clone_to_owned().expect("share the socket"));
    file.metadata()
        .expect("the descriptor is open")
        .file_type()
        .is_socket()
}

/// Fills the new pipe from `write` to `read` until it has room for `room` more bytes. A pipe
/// holds 65536 bytes, and only 512 once a few hundred are open, so it is filled and then drained.
pub fn fill_pipe(read: BorrowedFd<'_>, write: BorrowedFd<'_>, room: usize) {
    use std::io::Read;

    let mut write = fs::File::from(write.try_clone_to_owned().expect("share the pipe"));
    write_until_full(&mut write);
    // SAFETY: As in `write_until_full`. A new pipe has no flags to keep.
    let set = unsafe { libc::fcntl(write.as_raw_fd(), libc::F_SETFL, 0) };
    assert_eq!(set, 0, "{}", io::Error::last_os_error());
    let mut held: libc::c_int = 0;
    // SAFETY: `FIONREAD` writes one `int`.
    let asked = unsafe { libc::ioctl(read.as_raw_fd(), libc::FIONREAD, &raw mut held) };
    assert_eq!(asked, 0, "{}", io::Error::last_os_error());
    let held = usize::try_from(held).expect("a byte count");
    assert!(
        room <= held,
        "a pipe of {held} bytes has no room for {room}"
    );
    let read = read.try_clone_to_owned().expect("share the pipe");
    fs::File::from(read)
        .read_exact(&mut vec![0; room])
        .expect("drain the pipe");
}

/// A stream that refuses every write. A pipe that is full and does not block does so here.
pub fn full_stream() -> fs::File {
    use std::io::PipeReader;

    // The reader stays open, so that the pipe is full and not broken.
    static FULL: OnceLock<(PipeReader, fs::File)> = OnceLock::new();
    let (_, writer) = FULL.get_or_init(|| {
        let (reader, writer) = io::pipe().expect("a pipe");
        let mut writer = fs::File::from(OwnedFd::from(writer));
        write_until_full(&mut writer);
        (reader, writer)
    });
    writer.try_clone().expect("share the pipe")
}

/// The access control lists of macOS, from `sys/acl.h`.
const ACL_TYPE_EXTENDED: libc::c_int = 0x100;

// SAFETY: The declarations are those of `sys/acl.h`.
unsafe extern "C" {
    fn acl_get_link_np(path: *const libc::c_char, kind: libc::c_int) -> *mut libc::c_void;
    fn acl_free(object: *mut libc::c_void) -> libc::c_int;
}

/// The extended attribute `name` of `path` itself, which is empty when it has none.
fn attribute(path: &CStr, name: &str) -> Vec<u8> {
    let name = c_string(name.as_bytes());
    let (path, name) = (path.as_ptr(), name.as_ptr());
    let options = libc::XATTR_NOFOLLOW;
    // SAFETY: Both names are C strings, and a null value of no length asks for the size.
    let size = unsafe { libc::getxattr(path, name, ptr::null_mut(), 0, 0, options) };
    let mut value = vec![0; usize::try_from(size).unwrap_or(0)];
    if !value.is_empty() {
        let room = value.as_mut_ptr().cast();
        // SAFETY: Both names are C strings, and `value` holds that many writable bytes.
        let read = unsafe { libc::getxattr(path, name, room, value.len(), 0, options) };
        assert_eq!(read, size, "{}", io::Error::last_os_error());
    }
    value
}

/// A volume of 5 MiB in a file, mounted until this is dropped.
pub struct Volume {
    /// Holds the file and the folder it is mounted on.
    home: tempfile::TempDir,
}

impl Volume {
    /// Makes and mounts a volume of `file_system`, as `hdiutil create -fs` names it.
    pub fn small(file_system: &str) -> Option<Self> {
        let volume = Self {
            home: tempfile::tempdir().expect("a folder for the volume"),
        };
        let image = volume.home.path().join("volume.dmg");
        fs::create_dir(volume.path()).expect("a folder to mount on");
        let mut create = Command::new("/usr/bin/hdiutil");
        // `-ov` writes over what a failed attempt may have left.
        create
            .args(["create", "-ov", "-size", "5m", "-volname", "brolgac"])
            .args(["-fs", file_system])
            .arg(&image);
        let mut attach = Command::new("/usr/bin/hdiutil");
        attach
            .args(["attach", "-nobrowse", "-noautoopen", "-mountpoint"])
            .arg(volume.path())
            .arg(&image);
        for step in [create, attach] {
            Self::run_hdiutil(step);
        }
        Some(volume)
    }

    /// Runs `step`, and once more if it fails: `hdiutil create` failed once on GitHub's macOS 26, for
    /// a reason that wasn't recorded. The panic after the second failure holds what both said.
    fn run_hdiutil(mut step: Command) {
        let mut said = String::new();
        for wait in [Some(Duration::from_secs(2)), None] {
            let output = step.output().expect("run hdiutil");
            if output.status.success() {
                return;
            }
            let error = String::from_utf8_lossy(&output.stderr);
            said += &format!("\n{}: {}", output.status, error.trim());
            if let Some(wait) = wait {
                std::thread::sleep(wait);
            }
        }
        panic!("{step:?} failed twice:{said}");
    }

    /// The folder it is mounted on.
    pub fn path(&self) -> PathBuf {
        self.home.path().join("mounted")
    }

    /// The resource fork of `file`, which is empty when it has none.
    pub fn resource_fork(&self, file: &Path) -> Vec<u8> {
        attribute(
            &c_string(file.as_os_str().as_bytes()),
            "com.apple.ResourceFork",
        )
    }

    /// Runs one of the system's tools, such as `chflags`, on `file`.
    pub fn change(&self, tool: &[&str], file: &Path) {
        let mut command = Command::new(tool[0]);
        command.args(&tool[1..]).arg(file);
        let status = command.status().expect("run a system tool");
        assert!(status.success(), "{command:?}: {status}");
    }

    /// What macOS keeps about `file` itself besides its contents: mode, flags, both times, extended
    /// attributes and the number of entries in its access control list. A time that `is_now` shows
    /// as such. The system puts `com.apple.provenance` on files as it likes, so that is left out.
    pub fn details(&self, file: &Path, is_now: impl Fn(i64) -> bool) -> String {
        use std::os::{
            macos::fs::MetadataExt as _,
            unix::fs::{MetadataExt as _, PermissionsExt as _},
        };

        let meta = fs::symlink_metadata(file).expect("the file");
        let time = |seconds: i64, nanos: i64| {
            if is_now(seconds) {
                "now".to_owned()
            } else {
                format!("{seconds}.{nanos:09}")
            }
        };
        let mut line = format!(
            "{:o} flags {:x} modified {} created {}",
            meta.permissions().mode(),
            meta.st_flags(),
            time(meta.mtime(), meta.mtime_nsec()),
            time(meta.st_birthtime(), meta.st_birthtime_nsec()),
        );
        let path = c_string(file.as_os_str().as_bytes());
        // SAFETY: `path` is a C string, and a null buffer of no length asks for the size.
        let size =
            unsafe { libc::listxattr(path.as_ptr(), ptr::null_mut(), 0, libc::XATTR_NOFOLLOW) };
        let mut listed = vec![0_u8; usize::try_from(size).unwrap_or(0)];
        // SAFETY: `path` is a C string and `listed` holds that many writable bytes.
        unsafe {
            let room = listed.as_mut_ptr().cast();
            libc::listxattr(path.as_ptr(), room, listed.len(), libc::XATTR_NOFOLLOW)
        };
        let listed = String::from_utf8_lossy(&listed);
        let mut names: Vec<&str> = listed.split_terminator('\0').collect();
        names.sort_unstable();
        for name in names {
            if name == "com.apple.provenance" {
                continue;
            }
            let value = attribute(&path, name);
            let mut value = if value.len() > 80 {
                format!("{} bytes", value.len())
            } else {
                String::from_utf8_lossy(&value).into_owned()
            };
            if name == "com.apple.quarantine" {
                // The mark is `flags;time;program;`, and some copies stamp it anew.
                let mut parts: Vec<&str> = value.split(';').collect();
                let seconds = parts.get(1).and_then(|t| i64::from_str_radix(t, 16).ok());
                if seconds.is_some_and(&is_now) {
                    parts[1] = "now";
                }
                value = parts.join(";");
            }
            line += &format!(" {name}: {value}");
        }
        // SAFETY: `path` is a C string.
        let list = unsafe { acl_get_link_np(path.as_ptr(), ACL_TYPE_EXTENDED) };
        if !list.is_null() {
            line += " with an access control list";
            // SAFETY: `list` came from the call above and is freed once.
            unsafe { acl_free(list) };
        }
        line
    }
}

impl Drop for Volume {
    fn drop(&mut self) {
        // The volume may not be mounted, when making it has failed.
        let _ = Command::new("/usr/bin/hdiutil")
            .args(["detach", "-quiet", "-force"])
            .arg(self.path())
            .status();
    }
}

/// macOS has no `SOCK_SEQPACKET` in the Unix domain.
pub fn seqpacket_pair() -> (OwnedFd, OwnedFd) {
    panic!("tests/platform has no macos form of `seqpacket_pair`")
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
    let c_path = c_string(path.as_os_str().as_bytes());
    let c_name = c_string(name.as_bytes());
    // SAFETY: Both strings are NUL-terminated, and a size of 0 writes nothing.
    let size = unsafe {
        libc::getxattr(
            c_path.as_ptr(),
            c_name.as_ptr(),
            ptr::null_mut(),
            0,
            0,
            libc::XATTR_NOFOLLOW,
        )
    };
    if size >= 0 {
        return true;
    }
    let err = io::Error::last_os_error();
    // A file this user cannot read does not show whether it has one, on Linux either.
    assert!(
        matches!(err.raw_os_error(), Some(libc::ENOATTR | libc::EACCES)),
        "getxattr of {}: {err}",
        path.display()
    );
    false
}

/// Trimming the heap only saves memory, so there is nothing to port.
pub fn release_unused_heap() {}

#[test]
fn a_program_over_its_bound_is_ended_without_the_supervisor() {
    let mut command = Command::new("dd");
    command
        .args(["if=/dev/zero", "of=/dev/null", "bs=256m", "count=100000"])
        .stderr(Stdio::null());
    supervise_launch(&mut command, Some(64));
    let mut child = command.spawn().expect("start dd under a watcher");
    let handle = ProcessHandle::open(child.id()).expect("watch dd");
    let ended = handle.exited_within(Duration::from_secs(10));
    handle.signal(libc::SIGKILL);
    let status = handle.reap(&mut child).expect("reap dd");
    assert!(
        ended,
        "the watcher left a program of 256 MiB running past a bound of 64 MiB"
    );
    assert_eq!(status.signal(), Some(libc::SIGKILL), "{status}");
}

#[test]
fn a_watcher_that_is_not_ready_fails_the_launch() {
    let dir = tempfile::tempdir().expect("a folder for a watcher");
    let hung = dir.path().join("hung");
    fs::write(&hung, "#!/bin/sh\nexec sleep 60\n").expect("write a watcher");
    fs::set_permissions(&hung, fs::Permissions::from_mode(0o700)).expect("make it executable");
    for (watcher, error) in [
        (hung.as_path(), libc::ETIMEDOUT),
        (Path::new("/usr/bin/false"), libc::ECHILD),
    ] {
        let mut command = Command::new("true");
        watch_with(&mut command, watcher, None, Duration::from_secs(2));
        let started = Instant::now();
        let failed = command.spawn().expect_err("the launch fails");
        assert_eq!(failed.raw_os_error(), Some(error), "{failed}");
        assert!(started.elapsed() < Duration::from_secs(30), "{failed}");
    }
}

/// The arguments with which a program takes its default locale from the environment, as the JVM
/// does when the settings name no language.
pub const LANGUAGE_FROM_ENVIRONMENT: &[&str] = &["-AppleLanguages", "()"];

/// The settings that choose the default locale: the preferred languages, and the locale of the
/// formats. A program that gets them as `-AppleLanguages` and `-AppleLocale` in its arguments
/// takes them in place of the user's.
pub const LANGUAGE_SETTINGS: &[[&str; 2]] = &[
    ["(en-US)", "en_US"],
    ["(de-CH, fr-FR)", "en_US"],
    ["(de)", "fr_CA"],
    ["(en)", "en_US@rg=dezzzz"],
    ["(en-GB)", "de_DE"],
    ["(es-419)", "es_MX"],
    ["(tr-TR)", "tr_TR"],
    ["(he-IL)", "he_IL"],
    ["(id)", "id_ID"],
    ["(zh-Hans)", "zh_Hant_TW"],
    ["(sr-Latn-RS)", "en_US"],
    ["(ff-Adlm-GN)", "en_US"],
    // No language at all.
    ["()", "fr_CA"],
];
