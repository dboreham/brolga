//! Whether the helpers in `tests/platform` answer truly on the system this runs on. The other test
//! binaries supervise their programs with them, so run this first on a new system:
//!
//! `cargo test -p brolgac --test platform_helpers`
//!
//! A subject process is this binary run again for one test, with [`ROLE`] set, so that the parent
//! knows what the subject did and can check what each helper says about it.

mod platform;

use platform::ProcessHandle;
use std::{
    io::{BufRead, BufReader, Read, Write},
    os::{
        fd::{AsFd, AsRawFd},
        unix::process::{CommandExt, ExitStatusExt},
    },
    process::{Child, Command, Stdio},
    time::{Duration, Instant},
};

const ROLE: &str = "BROLGA_PLATFORM_ROLE";

/// What a subject allocates and then frees, in MiB.
const SUBJECT_MIB: u64 = 96;

/// The CPU time a subject uses before it reports, in milliseconds.
const SUBJECT_CPU_MS: u64 = 500;

const WAIT: Duration = Duration::from_secs(30);

/// Starts this binary again for the test `test`, and returns it with the rest of the line that
/// follows `ready ` on its standard error.
fn start_role(test: &str) -> (Child, ProcessHandle, String) {
    let mut command = Command::new(std::env::current_exe().expect("this test binary"));
    command
        .args(["--exact", test, "--nocapture", "--test-threads=1"])
        .env(ROLE, test)
        .stdin(Stdio::piped())
        .stdout(Stdio::null())
        .stderr(Stdio::piped());
    platform::end_with_starting_thread(&mut command);
    let mut child = command.spawn().expect("start the subject");
    let handle = ProcessHandle::open(child.id()).expect("`ProcessHandle::open` refuses a child");
    let mut lines = BufReader::new(child.stderr.take().expect("piped")).lines();
    let mut said = Vec::new();
    for line in &mut lines {
        let line = line.expect("read from the subject");
        if let Some(rest) = line.strip_prefix("ready ") {
            return (child, handle, rest.to_owned());
        }
        said.push(line);
    }
    let status = child.wait().expect("reap the subject");
    panic!("the subject ended before it was ready, with {status}: {said:?}");
}

fn in_role(test: &str) -> bool {
    std::env::var(ROLE).is_ok_and(|role| role == test)
}

/// Waits until `look` gives what `holds` accepts, and fails with what `helper` last said.
fn wait_for<T: std::fmt::Debug>(
    helper: &str,
    expected: &str,
    look: impl Fn() -> T,
    holds: impl Fn(&T) -> bool,
) {
    let deadline = Instant::now() + WAIT;
    loop {
        let saw = look();
        if holds(&saw) {
            return;
        }
        assert!(
            Instant::now() < deadline,
            "`{helper}` is wrong: {expected}, and it last said {saw:?}"
        );
        std::thread::sleep(Duration::from_millis(5));
    }
}

fn cpu_time_ms() -> u64 {
    let mut time = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: The call writes one `timespec` through a pointer to a local.
    let read = unsafe { libc::clock_gettime(libc::CLOCK_PROCESS_CPUTIME_ID, &mut time) };
    assert_eq!(read, 0, "clock_gettime");
    let seconds = u64::try_from(time.tv_sec).expect("a CPU time");
    let nanos = u64::try_from(time.tv_nsec).expect("a CPU time");
    seconds * 1000 + nanos / 1_000_000
}

/// Holds a known amount of memory for a moment, uses a known amount of CPU, reports, and waits
/// for its standard input to close.
fn be_the_subject() {
    let bytes = usize::try_from(SUBJECT_MIB * 1024 * 1024).expect("a small size");
    let mut memory = vec![0_u8; bytes];
    for page in memory.chunks_mut(1024) {
        page[0] = 1;
    }
    drop(std::hint::black_box(memory));
    while cpu_time_ms() < SUBJECT_CPU_MS {
        std::hint::black_box((0..10_000_u64).map(std::hint::black_box).sum::<u64>());
    }
    eprintln!("ready {}", cpu_time_ms());
    std::io::stdin()
        .read_to_end(&mut Vec::new())
        .expect("wait for the parent");
}

#[test]
fn the_helpers_describe_a_child_from_its_start_to_its_end() {
    const NAME: &str = "the_helpers_describe_a_child_from_its_start_to_its_end";
    if in_role(NAME) {
        be_the_subject();
        return;
    }
    let (mut child, handle, cpu_ms) = start_role(NAME);
    let pid = child.id();
    let cpu_ms: u64 = cpu_ms.parse().expect("the subject's CPU time");
    let own = std::process::id();

    assert!(
        platform::processes().contains(&(pid, own)),
        "`processes` is wrong: it does not list the child {pid} under {own}"
    );

    let program = std::env::current_exe().expect("this test binary");
    let file = program
        .file_name()
        .and_then(|name| name.to_str())
        .expect("a UTF-8 file name");
    let name = platform::process_name(pid);
    assert!(
        name.as_deref()
            .is_some_and(|name| name.len() >= file.len().min(15) && file.starts_with(name)),
        "`process_name` is wrong: it said {name:?} for a program of the file {file}"
    );
    let executable = platform::executable(pid)
        .unwrap_or_else(|err| panic!("`executable` is wrong: it failed with {err}"));
    assert_eq!(
        executable.canonicalize().expect("the path it gave"),
        program.canonicalize().expect("this test binary"),
        "`executable` is wrong: it said {executable:?}"
    );

    let arguments = platform::arguments(pid)
        .unwrap_or_else(|| panic!("`arguments` is wrong: nothing for a running child"));
    assert_eq!(
        arguments[1..]
            .iter()
            .map(|one| String::from_utf8_lossy(one))
            .collect::<Vec<_>>(),
        ["--exact", NAME, "--nocapture", "--test-threads=1"],
        "`arguments` is wrong"
    );

    wait_for(
        "process_state",
        "the child waits to read, so it is `S`",
        || platform::process_state(pid),
        |&state| state == Some('S'),
    );
    // The state above is that of the child's first thread. The one that reads can take longer.
    wait_for(
        "waiting_report",
        "every thread of the child sleeps",
        || platform::waiting_report(pid),
        |waiting| {
            !waiting.is_empty()
                && waiting
                    .split("; ")
                    .all(|thread| thread.contains(platform::SLEEPING_THREAD))
        },
    );

    let peaks = platform::memory_peaks(pid);
    let (resident, address_space) =
        peaks.unwrap_or_else(|| panic!("`memory_peaks` is wrong: nothing for a running child"));
    let held = SUBJECT_MIB * 1024;
    assert!(
        (held..1024 * 1024).contains(&resident),
        "`memory_peaks` is wrong: the child held {held} KiB and freed it, and the peak is \
         {resident} KiB"
    );
    assert!(
        address_space.is_none_or(|kib| kib >= held),
        "`memory_peaks` is wrong: an address space of {address_space:?} KiB holds no {held} KiB"
    );

    // Ticks are 10 ms.
    let ticks = platform::cpu_ticks(pid);
    let used = cpu_ms / 10;
    assert!(
        ticks.is_some_and(|ticks| (used.saturating_sub(5)..used + 20).contains(&ticks)),
        "`cpu_ticks` is wrong: the child used {cpu_ms} ms of CPU, and it said {ticks:?}"
    );

    assert!(
        !handle.exited_within(Duration::ZERO),
        "`exited_within` is wrong: the child still waits to read"
    );
    drop(child.stdin.take());
    assert!(
        handle.exited_within(WAIT),
        "`exited_within` is wrong: the child's input is closed and it has not ended"
    );
    let state = platform::process_state(pid);
    assert_eq!(
        state,
        Some('Z'),
        "`process_state` is wrong: an ended child that is not reaped is `Z`"
    );

    let status = handle.reap(&mut child).expect("reap the child");
    assert!(status.success(), "the subject failed: {status}");
    let state = platform::process_state(pid);
    assert_eq!(
        state, None,
        "`process_state` is wrong: the child is reaped, so it is gone"
    );
    let name = platform::process_name(pid);
    assert_eq!(name, None, "`process_name` is wrong: the child is gone");
    let ticks = platform::cpu_ticks(pid);
    assert_eq!(ticks, None, "`cpu_ticks` is wrong: the child is gone");
    assert!(
        platform::processes().iter().all(|&(other, _)| other != pid),
        "`processes` is wrong: it lists the reaped child {pid}"
    );
    assert!(
        platform::executable(pid).is_err(),
        "`executable` is wrong: it names a program for the reaped child {pid}"
    );
    assert!(
        handle.exited_within(Duration::ZERO),
        "`exited_within` is wrong: the child is reaped"
    );
    handle.signal(libc::SIGKILL);
}

/// macOS makes smaller pipes once a few hundred are open, so some are held here.
#[test]
fn a_filled_pipe_has_the_room_asked_for() {
    // SAFETY: Both calls read or write one live `rlimit`.
    unsafe {
        let mut limit: libc::rlimit = std::mem::zeroed();
        assert_eq!(libc::getrlimit(libc::RLIMIT_NOFILE, &mut limit), 0);
        limit.rlim_cur = limit.rlim_cur.max(limit.rlim_max.min(2048));
        assert_eq!(libc::setrlimit(libc::RLIMIT_NOFILE, &limit), 0);
    }
    let mut held = Vec::new();
    for others in [0, 400] {
        while held.len() < others {
            held.push(std::io::pipe().expect("a pipe"));
        }
        for room in [0, 1, 100] {
            let (read, write) = std::io::pipe().expect("a pipe");
            platform::fill_pipe(read.as_fd(), write.as_fd(), room);
            // SAFETY: `F_SETFL` changes only the flags of the pipe made here.
            let set = unsafe { libc::fcntl(write.as_raw_fd(), libc::F_SETFL, libc::O_NONBLOCK) };
            assert_eq!(set, 0);
            let fits = std::iter::repeat_with(|| (&write).write(b"x"))
                .take_while(Result::is_ok)
                .count();
            assert_eq!(fits, room, "with {others} other pipes open");
        }
    }
}

#[test]
fn a_signal_reaches_a_child_and_an_ended_group_can_be_killed() {
    let mut command = Command::new("sleep");
    command.arg("60");
    platform::end_with_starting_thread(&mut command);
    let mut child = command.spawn().expect("start sleep");
    let handle = ProcessHandle::open(child.id()).expect("watch sleep");
    handle
        .try_clone()
        .expect("share the handle")
        .signal(libc::SIGTERM);
    assert!(
        handle.exited_within(WAIT),
        "`ProcessHandle::signal` is wrong: SIGTERM did not end a sleeping child"
    );
    let status = handle.reap(&mut child).expect("reap sleep");
    assert_eq!(status.signal(), Some(libc::SIGTERM), "{status}");

    // A group that holds nothing but its ended leader.
    let mut child = Command::new("true")
        .process_group(0)
        .spawn()
        .expect("start true");
    let handle = ProcessHandle::open(child.id()).expect("watch true");
    assert!(handle.exited_within(WAIT), "`true` did not end");
    platform::kill_group(&child)
        .unwrap_or_else(|err| panic!("`kill_group` is wrong on an ended group: {err}"));
    assert!(handle.reap(&mut child).expect("reap true").success());
}

#[test]
fn a_program_ends_when_the_process_that_started_it_is_killed() {
    const NAME: &str = "a_program_ends_when_the_process_that_started_it_is_killed";
    if in_role(NAME) {
        let mut command = Command::new("sleep");
        command
            .arg("60")
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        platform::end_with_starting_thread(&mut command);
        let mut program = command.spawn().expect("start sleep");
        eprintln!("ready {}", program.id());
        std::io::stdin()
            .read_to_end(&mut Vec::new())
            .expect("wait for the parent");
        // Reached only when the parent gave up without killing this process.
        program.kill().expect("end sleep");
        program.wait().expect("reap sleep");
        return;
    }
    let (mut starter, handle, pid) = start_role(NAME);
    let pid: u32 = pid.parse().expect("the program's pid");
    let running = || platform::process_state(pid).filter(|&state| state != 'Z');
    assert!(
        running().is_some(),
        "`process_state` is wrong: the program {pid} has just started and it says it is gone"
    );
    handle.signal(libc::SIGKILL);
    handle.reap(&mut starter).expect("reap the starter");
    wait_for(
        "end_with_starting_thread",
        "the process that started the program was killed, so the program ends",
        running,
        Option::is_none,
    );
}
