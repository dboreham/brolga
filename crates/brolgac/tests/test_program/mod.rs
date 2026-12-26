//! Supervision for child processes that execute compiled Java.
use std::{
    cell::OnceCell,
    ffi::OsStr,
    fmt,
    fs::{self, File, Permissions},
    hash::{DefaultHasher, Hash, Hasher},
    io::{self, Read, Seek},
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{
            fs::PermissionsExt,
            process::{CommandExt, ExitStatusExt},
        },
    },
    path::{Path, PathBuf},
    process::{Child, Command, ExitStatus, Output, Stdio},
    sync::{
        Arc, OnceLock,
        atomic::{AtomicBool, AtomicU64, Ordering},
        mpsc,
    },
    time::{Duration, Instant},
};

use crate::platform::{self, ProcessHandle};

const KIB_PER_MIB: u64 = 1024;
const BYTES_PER_MIB: u64 = 1024 * KIB_PER_MIB;
const OUTPUT_LIMIT_MIB: u64 = 64;
const OUTPUT_LIMIT: u64 = OUTPUT_LIMIT_MIB * BYTES_PER_MIB;
const LAUNCH_FAILED: i32 = 125;
const SAMPLE_INTERVAL: Duration = Duration::from_millis(5);

/// The wall-clock backstop as a multiple of the CPU-time limit.
const WALL_PER_CPU: u32 = 10;

/// The limits on a program's time count what the program does, not how long a busy machine
/// takes to schedule it, so a loaded host cannot fail a correct program.
#[derive(Clone, Copy)]
pub struct RunLimits {
    pub memory_mib: u64,
    pub address_space_mib: u64,
    /// CPU time of the whole process, which the kernel counts and enforces.
    pub cpu_time: Duration,
    /// How long the program may go without using any CPU time, which catches a hang.
    pub idle_time: Duration,
}

impl RunLimits {
    pub const DEFAULT: Self = Self {
        memory_mib: 768,
        address_space_mib: 2048,
        cpu_time: Duration::from_secs(120),
        idle_time: Duration::from_secs(60),
    };

    /// The wall-clock time after which a program is stopped whatever it is doing, for one that
    /// keeps using a little CPU and never finishes.
    fn wall_backstop(&self) -> Duration {
        self.cpu_time * WALL_PER_CPU
    }

    pub fn for_command(cmd: &Command) -> Self {
        let stress = cmd
            .get_envs()
            .find_map(|(key, value)| (key == "JRT_GC_STRESS").then_some(value))
            .map_or_else(
                || std::env::var_os("JRT_GC_STRESS"),
                |value| value.map(ToOwned::to_owned),
            );
        let mut limits = Self::DEFAULT;
        if stress.is_some_and(|value| !matches!(value.to_string_lossy().trim(), "" | "0")) {
            // Every allocation collects, so the longest programs take minutes on a slow core.
            limits.cpu_time = Duration::from_secs(600);
        }
        limits
    }
}

/// Which limit on a program's time stopped it.
#[derive(Debug, PartialEq, Eq, Clone, Copy)]
pub enum TimeLimit {
    /// The program used up its CPU time.
    Cpu,
    /// The program used no CPU time for the whole duration.
    Idle,
    /// The program ran for the whole duration, whatever it was doing.
    Wall,
}

#[derive(Debug, PartialEq, Eq)]
pub enum LimitExceeded {
    Memory {
        fixture: String,
        mib: u64,
    },
    Time {
        fixture: String,
        limit: TimeLimit,
        duration: Duration,
    },
    AddressSpace {
        fixture: String,
        mib: u64,
    },
    Output {
        fixture: String,
    },
}

impl fmt::Display for LimitExceeded {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Memory { fixture, mib } => {
                write!(f, "{fixture} exceeded its {mib} MiB resident memory limit")
            }
            Self::Output { fixture } => {
                write!(
                    f,
                    "{fixture} exceeded its {OUTPUT_LIMIT_MIB} MiB output limit"
                )
            }
            Self::AddressSpace { fixture, mib } => {
                write!(f, "{fixture} exhausted its {mib} MiB address-space limit")
            }
            Self::Time {
                fixture,
                limit: TimeLimit::Cpu,
                duration,
            } => write!(f, "{fixture} exceeded its {duration:?} CPU-time limit"),
            Self::Time {
                fixture,
                limit: TimeLimit::Idle,
                duration,
            } => write!(f, "{fixture} used no CPU time for {duration:?}"),
            Self::Time {
                fixture,
                limit: TimeLimit::Wall,
                duration,
            } => write!(f, "{fixture} exceeded its {duration:?} wall-clock limit"),
        }
    }
}

/// Runs a fixture with stdin supplied through this interface.
pub trait TestProgram {
    fn test_output(&mut self, fixture: &str) -> Output {
        self.test_output_with_input(fixture, Stdio::null())
    }

    fn test_output_with_input(&mut self, fixture: &str, input: Stdio) -> Output;

    fn test_output_with_clean_environment(&mut self, fixture: &str) -> Output;
}

impl TestProgram for Command {
    fn test_output_with_input(&mut self, fixture: &str, input: Stdio) -> Output {
        let limits = RunLimits::for_command(self);
        run_with_limits(self, fixture, input, limits).unwrap_or_else(|limit| panic!("{limit}"))
    }

    fn test_output_with_clean_environment(&mut self, fixture: &str) -> Output {
        let limits = RunLimits::for_command(self);
        run(self, fixture, limits, Capture::CleanEnvironment)
            .unwrap_or_else(|limit| panic!("{limit}"))
    }
}

pub fn merged_output(cmd: &mut Command, fixture: &str) -> (ExitStatus, Vec<u8>) {
    let limits = RunLimits::for_command(cmd);
    let output =
        run(cmd, fixture, limits, Capture::Merged).unwrap_or_else(|limit| panic!("{limit}"));
    (output.status, output.stdout)
}

pub fn run_with_limits(
    cmd: &mut Command,
    fixture: &str,
    input: Stdio,
    limits: RunLimits,
) -> Result<Output, LimitExceeded> {
    run(cmd, fixture, limits, Capture::Separate(input))
}

/// A program's stdout as an interactive driver reads it, counted against the output limit.
pub struct CountedStdout {
    pipe: io::PipeReader,
    read: Arc<AtomicU64>,
}

impl AsFd for CountedStdout {
    fn as_fd(&self) -> BorrowedFd<'_> {
        self.pipe.as_fd()
    }
}

impl Read for CountedStdout {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.pipe.read(buf)?;
        self.read.fetch_add(n as u64, Ordering::Relaxed);
        Ok(n)
    }
}

/// Drives a program over real stdin and stdout pipes while the same watcher used for ordinary
/// fixtures enforces its limits. Stderr still uses the supervisor's capture file.
pub fn interactive_output<T: Send>(
    cmd: &Command,
    fixture: &str,
    drive: impl FnOnce(CountedStdout, io::PipeWriter, &dyn Fn()) -> T + Send,
) -> (T, Output) {
    signalled_output(cmd, fixture, |output, input, stop, _| {
        drive(output, input, stop)
    })
}

/// [`interactive_output`] for a driver that also sends the program signals, with its fourth
/// argument. A signal sent after the program ended is dropped.
pub fn signalled_output<T: Send>(
    cmd: &Command,
    fixture: &str,
    drive: impl FnOnce(CountedStdout, io::PipeWriter, &dyn Fn(), &dyn Fn(libc::c_int)) -> T + Send,
) -> (T, Output) {
    let (output, child_output) = io::pipe().expect("test stdout pipe");
    signalled_output_over(cmd, fixture, (output.into(), child_output.into()), drive)
}

/// [`signalled_output`] with standard output on a channel the caller made, given as the end to
/// read and the end the program writes.
pub fn signalled_output_over<T: Send>(
    cmd: &Command,
    fixture: &str,
    channel: (OwnedFd, OwnedFd),
    drive: impl FnOnce(CountedStdout, io::PipeWriter, &dyn Fn(), &dyn Fn(libc::c_int)) -> T + Send,
) -> (T, Output) {
    let (child_input, input) = io::pipe().expect("test stdin pipe");
    driven_output(
        cmd,
        fixture,
        child_input.into(),
        channel,
        |output, stop, signal| drive(output, input, stop, signal),
    )
}

/// [`signalled_output`] for a program whose standard input and output are both `terminal`. The
/// driver reads what appears at `controller`, and types by writing to a copy of it that it keeps.
pub fn terminal_output<T: Send>(
    cmd: &Command,
    fixture: &str,
    controller: OwnedFd,
    terminal: OwnedFd,
    drive: impl FnOnce(CountedStdout, &dyn Fn(libc::c_int)) -> T + Send,
) -> (T, Output) {
    let input = terminal.try_clone().expect("share the terminal");
    driven_output(
        cmd,
        fixture,
        input,
        (controller, terminal),
        |output, _, signal| drive(output, signal),
    )
}

fn driven_output<T: Send>(
    cmd: &Command,
    fixture: &str,
    child_input: OwnedFd,
    (output, child_output): (OwnedFd, OwnedFd),
    drive: impl FnOnce(CountedStdout, &dyn Fn(), &dyn Fn(libc::c_int)) -> T + Send,
) -> (T, Output) {
    let stop = &AtomicBool::new(false);
    let read = Arc::new(AtomicU64::new(0));
    let output = CountedStdout {
        pipe: output.into(),
        read: Arc::clone(&read),
    };
    let (started, running) = mpsc::channel::<ProcessHandle>();
    std::thread::scope(|scope| {
        let driver = scope.spawn(move || {
            let program = OnceCell::new();
            let signal = |signal| {
                let program = program.get_or_init(|| running.recv().expect("the program started"));
                program.signal(signal);
            };
            drive(output, &|| stop.store(true, Ordering::Relaxed), &signal)
        });
        let out = run(
            cmd,
            fixture,
            RunLimits::for_command(cmd),
            Capture::Interactive(
                child_input.into(),
                child_output.into(),
                stop,
                &read,
                started,
            ),
        )
        .unwrap_or_else(|limit| panic!("{limit}"));
        let transcript = driver
            .join()
            .unwrap_or_else(|panic| std::panic::resume_unwind(panic));
        // The program can exit before the driver has read the last of its output.
        if read.load(Ordering::Relaxed) > OUTPUT_LIMIT {
            let fixture = fixture.to_owned();
            panic!("{}", LimitExceeded::Output { fixture });
        }
        (transcript, out)
    })
}

enum Capture<'a> {
    Separate(Stdio),
    /// The last field receives a handle on the program once it has started.
    Interactive(
        Stdio,
        Stdio,
        &'a AtomicBool,
        &'a AtomicU64,
        mpsc::Sender<ProcessHandle>,
    ),
    Merged,
    CleanEnvironment,
}

fn run(
    cmd: &Command,
    fixture: &str,
    limits: RunLimits,
    capture: Capture<'_>,
) -> Result<Output, LimitExceeded> {
    static PEAKS_READABLE: OnceLock<()> = OnceLock::new();
    PEAKS_READABLE.get_or_init(|| {
        assert!(
            platform::memory_peaks(std::process::id()).is_some(),
            "test supervision requires a process's peak memory"
        );
    });

    let merge = matches!(capture, Capture::Merged);
    let clear_env = matches!(capture, Capture::CleanEnvironment);
    // Files let both streams make progress while the parent checks the child.
    let stdout = tempfile::tempfile().expect("create test stdout");
    let stderr = if merge {
        stdout.try_clone().expect("share stdout with stderr")
    } else {
        tempfile::tempfile().expect("create test stderr")
    };
    let capture_stdout = || Stdio::from(stdout.try_clone().expect("duplicate test stdout"));
    let (input, output, stop, piped, started_sender) = match capture {
        Capture::Separate(input) => (input, capture_stdout(), None, None, None),
        Capture::Interactive(input, output, stop, read, started) => {
            (input, output, Some(stop), Some(read), Some(started))
        }
        Capture::Merged | Capture::CleanEnvironment => {
            (Stdio::null(), capture_stdout(), None, None, None)
        }
    };
    let too_much_output = || {
        output_exceeded(&stdout, &stderr, merge)
            || piped.is_some_and(|read| read.load(Ordering::Relaxed) > OUTPUT_LIMIT)
    };

    let cgroup = MemoryCgroup::new(limits.memory_mib);
    // AddressSanitizer reserves far more than any program's bound.
    let bound = std::env::var_os("JRT_LINK_ASAN")
        .is_none()
        .then_some(limits.address_space_mib);
    let address_space = bound.and_then(platform::address_space_limit);
    let mut launch = launch_command(
        cmd,
        limits.cpu_time,
        address_space,
        cgroup.as_ref(),
        clear_env,
    );
    platform::supervise_launch(&mut launch, bound);
    // A group of its own, so that ending the program also ends what it started.
    launch
        .process_group(0)
        .stdin(input)
        .stdout(output)
        .stderr(stderr.try_clone().expect("duplicate test stderr"));

    let started = Instant::now();
    let child = launch
        .spawn()
        .unwrap_or_else(|err| panic!("could not start {fixture}: {err}"));
    drop(launch);
    let mut child = RunningChild::new(child);
    let pid = child.id();
    let handle = child
        .watch()
        .unwrap_or_else(|err| panic!("could not watch {fixture}: {err}"));
    if let Some(sender) = started_sender {
        // A driver that sends no signal has already dropped the other end, or never reads it.
        let _ = sender.send(handle.try_clone().expect("share the program's handle"));
    }

    let memory_kib = limits.memory_mib * KIB_PER_MIB;
    let mut cpu_ticks = 0;
    let mut last_cpu_use = started;
    let mut rss = 0;
    let mut virtual_kib = 0;
    let memory_exceeded = || LimitExceeded::Memory {
        fixture: fixture.to_owned(),
        mib: limits.memory_mib,
    };
    let mut launched = false;
    let exceeded = loop {
        launched = launched || output_len(&stderr) != 0;
        let sample = if launched {
            platform::memory_peaks(pid)
        } else {
            None
        };
        if let Some((sample_rss, sample_virtual)) = sample {
            rss = rss.max(sample_rss);
            if let Some(sample_virtual) = sample_virtual {
                virtual_kib = virtual_kib.max(sample_virtual);
            }
        }
        let exceeded = if sample.is_some_and(|(sample_rss, _)| sample_rss > memory_kib) {
            Some(memory_exceeded())
        } else if too_much_output() {
            Some(LimitExceeded::Output {
                fixture: fixture.to_owned(),
            })
        } else {
            None
        };
        if exceeded.is_some() {
            child.kill();
            break exceeded;
        }
        if handle.exited_within(SAMPLE_INTERVAL) {
            // Some systems still give the peak of a program that has ended, which counts what it
            // took after the last sample.
            let last = (output_len(&stderr) != 0)
                .then(|| platform::memory_peaks(pid))
                .flatten();
            if let Some((last_rss, _)) = last {
                rss = rss.max(last_rss);
            }
            break (rss > memory_kib).then(memory_exceeded);
        }
        if stop.is_some_and(|stop| stop.load(Ordering::Relaxed)) {
            child.kill();
            break None;
        }
        if launched
            && let Some(ticks) = platform::cpu_ticks(pid)
            && ticks != cpu_ticks
        {
            cpu_ticks = ticks;
            last_cpu_use = Instant::now();
        }
        let time_limit = if launched && last_cpu_use.elapsed() >= limits.idle_time {
            Some((TimeLimit::Idle, limits.idle_time))
        } else if started.elapsed() >= limits.wall_backstop() {
            Some((TimeLimit::Wall, limits.wall_backstop()))
        } else {
            None
        };
        if let Some((limit, duration)) = time_limit {
            if limit == TimeLimit::Idle {
                eprintln!("{fixture} is idle: {}", platform::waiting_report(pid));
            }
            child.kill();
            break Some(LimitExceeded::Time {
                fixture: fixture.to_owned(),
                limit,
                duration,
            });
        }
    };
    let status = child.reap();
    let elapsed = started.elapsed();
    let exceeded = exceeded.or_else(|| {
        if cgroup.as_ref().is_some_and(MemoryCgroup::limit_hit) {
            Some(memory_exceeded())
        } else if status.signal() == Some(libc::SIGPROF) {
            Some(LimitExceeded::Time {
                fixture: fixture.to_owned(),
                limit: TimeLimit::Cpu,
                duration: limits.cpu_time,
            })
        } else if too_much_output() {
            Some(LimitExceeded::Output {
                fixture: fixture.to_owned(),
            })
        } else {
            None
        }
    });
    if let Some(limit) = exceeded {
        log_run(cmd, fixture, elapsed, rss, Some(&limit));
        return Err(limit);
    }

    let mut stdout = read_output(stdout);
    let mut stderr = if merge {
        Vec::new()
    } else {
        read_output(stderr)
    };
    let launch_stream = if merge { &mut stdout } else { &mut stderr };
    if launch_stream.first() == Some(&0) {
        launch_stream.remove(0);
    }
    if status.code() == Some(LAUNCH_FAILED) {
        let diagnostic = String::from_utf8_lossy(launch_stream);
        assert!(
            !diagnostic.starts_with("brolgac fixture launcher:"),
            "{fixture}: {diagnostic}"
        );
    }
    let exceeded = address_space
        .filter(|&mib| allocation_refused(status, launch_stream, mib * KIB_PER_MIB, virtual_kib))
        .map(|mib| LimitExceeded::AddressSpace {
            fixture: fixture.to_owned(),
            mib,
        });
    log_run(cmd, fixture, elapsed, rss, exceeded.as_ref());
    if let Some(limit) = exceeded {
        return Err(limit);
    }
    Ok(Output {
        status,
        stdout,
        stderr,
    })
}

/// The small launcher installs the limits and execs the fixture. Spawning it needs no
/// pre-exec closure, so Rust can use posix_spawn without forking the large test process.
fn launch_command(
    cmd: &Command,
    cpu_time: Duration,
    address_space_mib: Option<u64>,
    cgroup: Option<&MemoryCgroup>,
    clear_env: bool,
) -> Command {
    let mut launch = Command::new(launcher_path());
    if clear_env {
        launch.env_clear();
    }
    if let Some(dir) = cmd.get_current_dir() {
        launch.current_dir(dir);
    }
    for (key, value) in cmd.get_envs() {
        match value {
            Some(value) => launch.env(key, value),
            None => launch.env_remove(key),
        };
    }
    if let Some(group) = cgroup {
        launch.arg(group.dir.join("cgroup.procs"));
    } else {
        launch.arg(OsStr::new(""));
    }
    launch
        .arg((address_space_mib.unwrap_or(0) * BYTES_PER_MIB).to_string())
        .arg(cpu_time.as_micros().to_string())
        .arg(cmd.get_program())
        .args(cmd.get_args());
    launch
}

const LAUNCHER_FLAGS: &[&str] = &["-std=gnu11", "-O2", "-Wall", "-Wextra", "-Werror"];

fn launcher_key(flags: &[&str]) -> u64 {
    let mut key = DefaultHasher::new();
    include_bytes!("launcher.c").hash(&mut key);
    include_bytes!("../platform/launcher.h").hash(&mut key);
    std::env::consts::ARCH.hash(&mut key);
    flags.hash(&mut key);
    key.finish()
}

fn launcher_path() -> &'static Path {
    static PATH: OnceLock<PathBuf> = OnceLock::new();
    PATH.get_or_init(|| {
        let source = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/test_program/launcher.c");
        let dir = Path::new(env!("CARGO_TARGET_TMPDIR"));
        fs::create_dir_all(dir).expect("create test build scratch");
        let key = launcher_key(LAUNCHER_FLAGS);
        let path = dir.join(format!("fixture-launcher-{key:016x}"));
        if !path.is_file() {
            // Only `cc` holds the file open for writing. A child that another thread starts would
            // inherit a descriptor held here, and running the launcher would fail with `ETXTBSY`.
            let staging = tempfile::NamedTempFile::new_in(dir)
                .expect("stage the fixture launcher")
                .into_temp_path();
            let built = Command::new("cc")
                .args(LAUNCHER_FLAGS)
                .arg(source)
                .arg("-o")
                .arg(&staging)
                .output()
                .expect("invoke cc for the fixture launcher");
            assert!(
                built.status.success(),
                "could not compile the fixture launcher: {}",
                String::from_utf8_lossy(&built.stderr),
            );
            fs::set_permissions(&staging, Permissions::from_mode(0o700))
                .expect("make the fixture launcher executable");
            staging
                .persist(&path)
                .expect("publish the fixture launcher");
        }
        path
    })
}

/// Rust reports a refused runtime allocation before aborting. A fixture can deliberately catch
/// its own Java heap exhaustion, so ordinary Java exception exits keep their original status.
fn allocation_refused(status: ExitStatus, stderr: &[u8], limit_kib: u64, peak_kib: u64) -> bool {
    status.signal() == Some(libc::SIGABRT)
        && std::str::from_utf8(stderr).is_ok_and(|text| {
            text.lines().any(|line| {
                line.strip_prefix("memory allocation of ")
                    .and_then(|size| size.strip_suffix(" bytes failed"))
                    .and_then(|size| size.parse::<u64>().ok())
                    .is_some_and(|bytes| peak_kib.saturating_add(bytes.div_ceil(1024)) >= limit_kib)
            })
        })
}

/// A dedicated child cgroup protects resident memory even when the monitor is descheduled.
struct MemoryCgroup {
    dir: PathBuf,
}

impl MemoryCgroup {
    fn new(memory_mib: u64) -> Option<Self> {
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let root = std::env::var_os("BROLGAC_TEST_CGROUP")?;
        let dir = Path::new(&root).join(format!(
            "fixture-{}-{}",
            std::process::id(),
            NEXT.fetch_add(1, Ordering::Relaxed),
        ));
        fs::create_dir(&dir).expect("create fixture cgroup inside delegated root");
        let group = Self { dir };
        fs::write(
            group.dir.join("memory.max"),
            (memory_mib * BYTES_PER_MIB).to_string(),
        )
        .expect("set fixture cgroup memory.max");
        fs::write(group.dir.join("memory.swap.max"), b"0")
            .expect("disable swap for fixture cgroup");
        fs::write(group.dir.join("memory.oom.group"), b"1")
            .expect("keep each fixture's processes together on OOM");
        Some(group)
    }

    fn limit_hit(&self) -> bool {
        let events = fs::read_to_string(self.dir.join("memory.events.local"))
            .expect("read fixture cgroup memory events");
        events.lines().any(|line| {
            line.strip_prefix("oom ")
                .is_some_and(|count| count.parse::<u64>().expect("count of cgroup OOM events") > 0)
        })
    }

    fn remove(&self) -> io::Result<()> {
        let kill = self.dir.join("cgroup.kill");
        if kill.try_exists()? {
            fs::write(kill, b"1")?;
            // Killed descendants can take time to exit and empty the cgroup.
            let deadline = Instant::now() + Duration::from_secs(1);
            while Instant::now() < deadline {
                let removed = fs::remove_dir(&self.dir);
                if !matches!(&removed, Err(err) if err.raw_os_error() == Some(libc::EBUSY)) {
                    return removed;
                }
                std::thread::sleep(SAMPLE_INTERVAL);
            }
        }
        fs::remove_dir(&self.dir)
    }
}

impl Drop for MemoryCgroup {
    fn drop(&mut self) {
        let removed = self.remove();
        if !std::thread::panicking() {
            removed.expect("remove fixture cgroup");
        }
    }
}

fn output_exceeded(stdout: &File, stderr: &File, merge: bool) -> bool {
    if merge {
        output_len(stdout) > OUTPUT_LIMIT + 1
    } else {
        output_len(stdout) > OUTPUT_LIMIT || output_len(stderr) > OUTPUT_LIMIT + 1
    }
}

fn output_len(file: &File) -> u64 {
    file.metadata().expect("stat test output").len()
}

fn read_output(mut file: File) -> Vec<u8> {
    file.rewind().expect("rewind test output");
    let mut bytes = Vec::new();
    file.read_to_end(&mut bytes).expect("read test output");
    bytes
}

fn log_run(
    cmd: &Command,
    fixture: &str,
    elapsed: Duration,
    rss_kib: u64,
    exceeded: Option<&LimitExceeded>,
) {
    use std::io::Write as _;

    let Some(path) = std::env::var_os("BROLGAC_TEST_RUN_LOG") else {
        return;
    };
    let line = serde_json::json!({
        "fixture": fixture,
        "program": Path::new(cmd.get_program()).file_name().expect("command name").to_string_lossy(),
        "wall_ns": elapsed.as_nanos() as u64,
        "rss_kib": rss_kib,
        "asan": std::env::var_os("JRT_LINK_ASAN").is_some(),
        "gc_stress": std::env::var_os("JRT_GC_STRESS").is_some(),
        "build": std::env::var("BROLGAC_TEST_BUILD").ok(),
        "exceeded": exceeded.map(ToString::to_string),
    });
    fs::OpenOptions::new()
        .append(true)
        .create(true)
        .open(path)
        .expect("open test run measurements")
        .write_all(format!("{line}\n").as_bytes())
        .expect("write test run measurement");
}

/// Owns the child until it has been reaped, including if supervision panics. The child leads a
/// process group, which is only signalled while the child is unreaped: until then its pid, and so
/// the group's id, cannot belong to anything else.
struct RunningChild {
    child: Option<Child>,
    /// Reaps the child once it watches it, so that no handle signals the pid after that.
    handle: Option<ProcessHandle>,
}

impl RunningChild {
    fn new(child: Child) -> Self {
        Self {
            child: Some(child),
            handle: None,
        }
    }

    fn id(&self) -> u32 {
        self.child.as_ref().expect("live child").id()
    }

    /// A handle on the child, to wait for it and signal it.
    fn watch(&mut self) -> io::Result<ProcessHandle> {
        let handle = ProcessHandle::open(self.id())?;
        self.handle = Some(handle.try_clone()?);
        Ok(handle)
    }

    fn kill(&mut self) {
        let child = self.child.as_ref().expect("live child");
        platform::kill_group(child).expect("kill test program");
    }

    fn wait(&mut self) -> io::Result<ExitStatus> {
        let child = self.child.as_mut().expect("live child");
        let status = match &self.handle {
            Some(handle) => handle.reap(child),
            None => child.wait(),
        };
        self.child = None;
        status
    }

    /// Ends whatever the program left running, then collects its status.
    fn reap(&mut self) -> ExitStatus {
        self.kill();
        self.wait().expect("reap test program")
    }
}

impl Drop for RunningChild {
    fn drop(&mut self) {
        if let Some(child) = &self.child {
            let _ = platform::kill_group(child);
            let _ = self.wait();
        }
    }
}

#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "needs a macOS expectation: no address-space limit is set there to run out of"
)]
fn merged_capture_reports_allocation_refusal() {
    if std::env::var_os("JRT_LINK_ASAN").is_some() {
        return;
    }
    let mut cmd = Command::new("sh");
    cmd.args([
        "-c",
        "ulimit -c 0; echo 'memory allocation of 2147483648 bytes failed' >&2; kill -ABRT $$",
    ]);
    let result = run(&cmd, "merged refusal", RunLimits::DEFAULT, Capture::Merged);
    assert!(
        matches!(result, Err(LimitExceeded::AddressSpace { .. })),
        "{result:?}"
    );
}

#[test]
fn interactive_stop_kills_the_child() {
    let (_, out) = interactive_output(
        Command::new("sleep").arg("3"),
        "interactive stop",
        |_, _, stop| stop(),
    );
    assert_eq!(out.status.signal(), Some(libc::SIGKILL));
}

#[test]
#[cfg_attr(
    not(target_os = "linux"),
    ignore = "Linux only: cgroups hold each program's processes"
)]
fn fixture_cgroup_kills_background_child() {
    if std::env::var_os("BROLGAC_TEST_CGROUP")
        .is_some_and(|root| Path::new(&root).join("cgroup.kill").exists())
    {
        let out = Command::new("sh")
            .args(["-c", "sleep 5 &"])
            .test_output("forking fixture");
        assert!(out.status.success());
    }
}

#[test]
fn a_background_child_ends_with_its_program() {
    let out = Command::new("sh")
        .args(["-c", "sleep 5 & echo $!"])
        .test_output("forking program");
    let pid: u32 = String::from_utf8_lossy(&out.stdout)
        .trim()
        .parse()
        .expect("the background child's pid");
    // The orphan stays a zombie until its new parent collects it.
    let deadline = Instant::now() + Duration::from_secs(2);
    while platform::process_state(pid).is_some_and(|state| state != 'Z') {
        assert!(Instant::now() < deadline, "process {pid} outlived the run");
        std::thread::sleep(SAMPLE_INTERVAL);
    }
}

/// The test runs this binary again for itself, lets that run start a program under supervision,
/// and kills the run.
#[test]
fn a_supervised_program_ends_with_the_test_process() {
    const PID_FILE: &str = "BROLGA_SUPERVISED_PID_FILE";
    if let Some(file) = std::env::var_os(PID_FILE) {
        Command::new("sh")
            .args(["-c", "echo $$ >\"$0\"; exec sleep 60"])
            .arg(file)
            .test_output("orphaned program");
        return;
    }
    // Built here, so that the inner run finds it closed.
    launcher_path();
    let dir = tempfile::tempdir().expect("a folder for the pid");
    let file = dir.path().join("pid");
    let (_, module) = module_path!().split_once("::").expect("a module of a test");
    let mut inner = Command::new(std::env::current_exe().expect("the test binary"));
    inner
        .args(["--exact"])
        .arg(format!(
            "{module}::a_supervised_program_ends_with_the_test_process"
        ))
        .env(PID_FILE, &file)
        // A killed run leaves its cgroup behind.
        .env_remove("BROLGAC_TEST_CGROUP")
        .stdout(Stdio::null())
        .stderr(Stdio::null());
    platform::end_with_starting_thread(&mut inner);
    let mut inner = inner.spawn().expect("run the test binary again");
    let handle = ProcessHandle::open(inner.id()).expect("watch the inner run");

    let deadline = Instant::now() + Duration::from_secs(60);
    let pid: u32 = loop {
        let written = fs::read_to_string(&file).unwrap_or_default();
        if let Some(pid) = written.strip_suffix('\n') {
            break pid.parse().expect("the program's pid");
        }
        assert!(Instant::now() < deadline, "the program never started");
        std::thread::sleep(SAMPLE_INTERVAL);
    };
    let running = || platform::process_state(pid).is_some_and(|state| state != 'Z');
    assert!(
        running(),
        "the program {pid} ended before the run was killed"
    );
    handle.signal(libc::SIGKILL);
    handle.reap(&mut inner).expect("reap the inner run");
    let deadline = Instant::now() + Duration::from_secs(10);
    while running() {
        assert!(Instant::now() < deadline, "process {pid} outlived the run");
        std::thread::sleep(SAMPLE_INTERVAL);
    }
}

#[test]
fn a_background_child_does_not_hold_an_interactive_run() {
    let started = Instant::now();
    let mut cmd = Command::new("sh");
    cmd.args(["-c", "sleep 5 &"]);
    interactive_output(&cmd, "forking interactive", |mut out, _, _| {
        io::copy(&mut out, &mut io::sink()).expect("drain stdout")
    });
    assert!(started.elapsed() < Duration::from_secs(4));
}

#[test]
#[should_panic(expected = "big interactive exceeded its 64 MiB output limit")]
fn interactive_stdout_is_limited() {
    let mut cmd = Command::new("head");
    cmd.args(["-c", "100000000", "/dev/zero"]);
    interactive_output(&cmd, "big interactive", |mut out, _, _| {
        io::copy(&mut out, &mut io::sink()).expect("drain stdout")
    });
}

#[test]
fn launcher_cache_keys_include_flags() {
    assert_ne!(launcher_key(LAUNCHER_FLAGS), launcher_key(&["-O0"]));
}
