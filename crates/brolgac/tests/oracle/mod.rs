//! The JVM whose behaviour the tests compare against.
//!
//! A JVM run can hang on a race that has nothing to do with the code under test, and a hung run
//! blocks the whole suite. Every run started here has a time limit, [`TIME_LIMIT`]. When it
//! passes, the JVM is asked for a thread dump with SIGQUIT, then killed, and the test fails with
//! the dump in its message.

#![allow(
    dead_code,
    reason = "each test crate that includes this module uses part of it"
)]

use std::{
    ffi::OsStr,
    fmt, fs,
    io::{self, Read},
    path::Path,
    process::{Child, Command, CommandArgs, ExitStatus, Output, Stdio},
    sync::{Arc, Mutex, mpsc},
    thread::{self, JoinHandle},
    time::{Duration, Instant},
};

use crate::platform;

/// Keeps a JVM off `/tmp/hsperfdata_<user>`. A starting JVM locks the files there to find stale
/// ones, so another that starts at the same moment can find its own new file locked, and then
/// warns on stdout.
pub const NO_PERF_DATA: &str = "-XX:-UsePerfData";

/// Virtual threads on one carrier, so they run in the order the ready queue holds them, as a
/// compiled program's tasks do.
pub const ONE_CARRIER: [&str; 2] = [
    "-Djdk.virtualThreadScheduler.parallelism=1",
    "-Djdk.virtualThreadScheduler.maxPoolSize=1",
];

/// A compiled program may call the restricted methods of `java.lang.foreign` freely. Without this a
/// JVM warns on stderr at the first such call.
pub const NATIVE_ACCESS: &str = "--enable-native-access=ALL-UNNAMED";

/// How long one JVM run may take before the test that started it fails.
pub const TIME_LIMIT: Duration = Duration::from_secs(600);

/// How long a JVM that was sent SIGQUIT gets to print its thread dump.
const DUMP_WAIT: Duration = Duration::from_secs(10);

const DUMP_START: &[u8] = b"Full thread dump";

/// The line a thread dump ends with, before the heap summary.
const DUMP_END: &[u8] = b"JNI global refs:";

/// Most of the end of each stream that a failure message quotes.
const QUOTED_OUTPUT: usize = 4096;

/// `java` from `PATH`, with [`NO_PERF_DATA`], [`ONE_CARRIER`] and [`NATIVE_ACCESS`].
pub fn java() -> Java {
    let mut command = Command::new("java");
    command
        .arg(NO_PERF_DATA)
        .args(ONE_CARRIER)
        .arg(NATIVE_ACCESS);
    Java::wrap(command)
}

/// A JVM command line. Every way of running it is limited by [`TIME_LIMIT`].
pub struct Java {
    command: Command,
    stdin_set: bool,
    limit: Duration,
}

impl Java {
    /// A command that starts a JVM somewhere below itself, such as a sandbox or `taskset`.
    pub fn wrap(command: Command) -> Self {
        Self {
            command,
            stdin_set: false,
            limit: TIME_LIMIT,
        }
    }

    /// Replaces [`TIME_LIMIT`] for this command, for a run that must end sooner.
    pub fn limit(&mut self, limit: Duration) -> &mut Self {
        self.limit = limit;
        self
    }

    pub fn arg(&mut self, arg: impl AsRef<OsStr>) -> &mut Self {
        self.command.arg(arg);
        self
    }

    pub fn args<I, S>(&mut self, args: I) -> &mut Self
    where
        I: IntoIterator<Item = S>,
        S: AsRef<OsStr>,
    {
        self.command.args(args);
        self
    }

    pub fn env(&mut self, key: impl AsRef<OsStr>, value: impl AsRef<OsStr>) -> &mut Self {
        self.command.env(key, value);
        self
    }

    pub fn envs<I, K, V>(&mut self, vars: I) -> &mut Self
    where
        I: IntoIterator<Item = (K, V)>,
        K: AsRef<OsStr>,
        V: AsRef<OsStr>,
    {
        self.command.envs(vars);
        self
    }

    pub fn env_remove(&mut self, key: impl AsRef<OsStr>) -> &mut Self {
        self.command.env_remove(key);
        self
    }

    pub fn current_dir(&mut self, dir: impl AsRef<Path>) -> &mut Self {
        self.command.current_dir(dir);
        self
    }

    pub fn stdin(&mut self, stdin: impl Into<Stdio>) -> &mut Self {
        self.stdin_set = true;
        self.command.stdin(stdin);
        self
    }

    /// For [`Self::spawn`]. The methods that collect output set their own pipes.
    pub fn stdout(&mut self, stdout: impl Into<Stdio>) -> &mut Self {
        self.command.stdout(stdout);
        self
    }

    /// For [`Self::spawn`]. The methods that collect output set their own pipes.
    pub fn stderr(&mut self, stderr: impl Into<Stdio>) -> &mut Self {
        self.command.stderr(stderr);
        self
    }

    pub fn get_args(&self) -> CommandArgs<'_> {
        self.command.get_args()
    }

    /// The bare command, for a helper that runs it with its own supervision.
    pub fn into_command(self) -> Command {
        self.command
    }

    /// Runs the JVM to its end, with standard input closed unless set. Fails the test when it
    /// does not end within the limit.
    pub fn output(&mut self) -> io::Result<Output> {
        match self.try_output()? {
            Ok(output) => Ok(output),
            Err(hang) => panic!("{hang}"),
        }
    }

    /// [`Self::output`], returning the hang for a test that has more to say about it.
    pub fn try_output(&mut self) -> io::Result<Result<Output, Hang>> {
        self.close_stdin_by_default();
        let child = self
            .command
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()?;
        Ok(Run::start(child, self.limit, self.label())
            .finish()
            .into_output())
    }

    /// Starts the JVM with the streams as set. [`Running::wait`] and
    /// [`Running::wait_with_output`] fail the test when it does not end within [`TIME_LIMIT`].
    /// The thread dump of a JVM that does not end goes to its standard output, where the test
    /// reads it.
    pub fn spawn(&mut self) -> io::Result<Running> {
        let child = self.command.spawn()?;
        let watch = Watch::start(child.id(), self.limit, None, self.label());
        Ok(Running { child, watch })
    }

    /// [`Self::spawn`] for a JVM whose standard output the test sends somewhere `snapshot` can
    /// read, such as a file, so that the failure message can quote the thread dump.
    pub fn spawn_with_output(
        &mut self,
        snapshot: impl Fn() -> Vec<u8> + Send + 'static,
    ) -> io::Result<Running> {
        let child = self.command.spawn()?;
        let watch = Watch::start(
            child.id(),
            self.limit,
            Some(Box::new(snapshot)),
            self.label(),
        );
        Ok(Running { child, watch })
    }

    fn close_stdin_by_default(&mut self) {
        if !self.stdin_set {
            self.command.stdin(Stdio::null());
        }
    }

    fn label(&self) -> String {
        format!("{:?}", self.command)
    }
}

/// A JVM started by [`Java::spawn`].
pub struct Running {
    child: Child,
    watch: Watch,
}

impl std::ops::Deref for Running {
    type Target = Child;

    fn deref(&self) -> &Child {
        &self.child
    }
}

impl std::ops::DerefMut for Running {
    fn deref_mut(&mut self) -> &mut Child {
        &mut self.child
    }
}

impl Running {
    /// Waits for the JVM. Fails the test when the time limit had to end it.
    pub fn wait(self) -> io::Result<ExitStatus> {
        match self.wait_or_hang()? {
            Ok(status) => Ok(status),
            Err(hang) => panic!("{hang}"),
        }
    }

    /// [`Self::wait`], returning the hang for a test that has more to say about it.
    pub fn wait_or_hang(self) -> io::Result<Result<ExitStatus, Hang>> {
        let Self { mut child, watch } = self;
        wait_until_exited(child.id());
        let hang = watch.finish();
        let status = child.wait()?;
        Ok(hang.map_or(Ok(status), Err))
    }

    /// Waits for the JVM and collects what it wrote to the pipes it was started with. Fails the
    /// test when the time limit had to end it.
    pub fn wait_with_output(self) -> io::Result<Output> {
        let Self { mut child, watch } = self;
        let stdout = child
            .stdout
            .take()
            .map(|pipe| Capture::default().read(pipe));
        let stderr = child
            .stderr
            .take()
            .map(|pipe| Capture::default().read(pipe));
        let done = Run {
            child,
            watch,
            stdout,
            stderr,
        }
        .finish();
        match done.into_output() {
            Ok(output) => Ok(output),
            Err(hang) => panic!("{hang}"),
        }
    }
}

/// What a JVM that outran its limit was doing.
#[derive(Debug)]
pub struct Hang {
    what: String,
    limit: Duration,
    report: String,
    stdout: Vec<u8>,
    stderr: Vec<u8>,
}

impl Hang {
    /// The thread dump the JVM printed, or why there is none.
    pub fn thread_dump(&self) -> &str {
        &self.report
    }

    /// What the JVM had written to standard output before it was stopped.
    pub fn stdout(&self) -> &[u8] {
        &self.stdout
    }
}

impl fmt::Display for Hang {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "the JVM did not end within {:?}: {}\n{}",
            self.limit, self.what, self.report
        )?;
        // The thread dump is in the report already, and it is the end of standard output.
        let dump_at = self
            .stdout
            .windows(DUMP_START.len())
            .position(|window| window == DUMP_START)
            .unwrap_or(self.stdout.len());
        for (name, bytes) in [
            ("stdout", &self.stdout[..dump_at]),
            ("stderr", &self.stderr[..]),
        ] {
            let text = String::from_utf8_lossy(bytes);
            let from = text
                .char_indices()
                .rev()
                .nth(QUOTED_OUTPUT)
                .map_or(0, |(at, _)| at);
            write!(f, "\n--- end of {name} ---\n{}", &text[from..])?;
        }
        Ok(())
    }
}

/// What a stream holds so far, readable while the run is still going.
type Snapshot = Box<dyn Fn() -> Vec<u8> + Send>;

/// Bytes a stream has produced so far, readable while the run is still going.
#[derive(Clone, Default)]
struct Capture(Arc<Mutex<Vec<u8>>>);

impl Capture {
    fn snapshot(&self) -> Vec<u8> {
        self.0
            .lock()
            .expect("nothing panics while holding the lock")
            .clone()
    }

    fn snapshotter(&self) -> Snapshot {
        let capture = self.clone();
        Box::new(move || capture.snapshot())
    }

    /// Copies `pipe` into this capture until it closes.
    fn read(&self, mut pipe: impl Read + Send + 'static) -> Reader {
        let bytes = self.clone();
        let thread = thread::spawn(move || {
            let mut buffer = [0; 8192];
            loop {
                match pipe.read(&mut buffer) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => bytes
                        .0
                        .lock()
                        .expect("nothing panics while holding the lock")
                        .extend_from_slice(&buffer[..n]),
                }
            }
        });
        Reader(thread, self.clone())
    }
}

struct Reader(JoinHandle<()>, Capture);

impl Reader {
    fn join(self) -> Vec<u8> {
        self.0.join().expect("the stream reader panicked");
        self.1.snapshot()
    }
}

/// A run whose output the harness collects.
struct Run {
    child: Child,
    watch: Watch,
    stdout: Option<Reader>,
    stderr: Option<Reader>,
}

struct Done {
    status: ExitStatus,
    stdout: Vec<u8>,
    stderr: Vec<u8>,
    hang: Option<Hang>,
}

impl Run {
    /// Takes the pipes of `child`, which both streams must have.
    fn start(mut child: Child, limit: Duration, what: String) -> Self {
        let output = Capture::default();
        let stdout = child.stdout.take().map(|pipe| output.read(pipe));
        let stderr = child
            .stderr
            .take()
            .map(|pipe| Capture::default().read(pipe));
        let watch = Watch::start(child.id(), limit, Some(output.snapshotter()), what);
        Self {
            child,
            watch,
            stdout,
            stderr,
        }
    }

    fn finish(mut self) -> Done {
        wait_until_exited(self.child.id());
        let hang = self.watch.finish();
        let status = self.child.wait().expect("reap the JVM");
        Done {
            status,
            stdout: self.stdout.map(Reader::join).unwrap_or_default(),
            stderr: self.stderr.map(Reader::join).unwrap_or_default(),
            hang,
        }
    }
}

impl Done {
    fn into_output(self) -> Result<Output, Hang> {
        match self.hang {
            None => Ok(Output {
                status: self.status,
                stdout: self.stdout,
                stderr: self.stderr,
            }),
            Some(mut hang) => {
                hang.stdout = self.stdout;
                hang.stderr = self.stderr;
                Err(hang)
            }
        }
    }
}

/// The time limit of one run. A thread waits for the limit and then stops the JVM; finishing the
/// watch first cancels that.
struct Watch {
    done: mpsc::Sender<()>,
    thread: JoinHandle<Option<Hang>>,
    started: Instant,
    what: String,
}

impl Watch {
    fn start(pid: u32, limit: Duration, output: Option<Snapshot>, what: String) -> Self {
        let (done, deadline) = mpsc::channel::<()>();
        let label = what.clone();
        let thread = thread::spawn(move || {
            if deadline.recv_timeout(limit) != Err(mpsc::RecvTimeoutError::Timeout) {
                return None;
            }
            let stopped = stop(pid, || output.as_ref().map(|snapshot| snapshot()));
            Some(Hang {
                what: label,
                limit,
                report: stopped.report,
                stdout: Vec::new(),
                stderr: Vec::new(),
            })
        });
        Self {
            done,
            thread,
            started: Instant::now(),
            what,
        }
    }

    /// Ends the watch, which must happen before the JVM is reaped, so that the pid the watch may
    /// signal is still the JVM's. Returns the hang when the watch had to stop the JVM.
    fn finish(self) -> Option<Hang> {
        let Self {
            done,
            thread,
            started,
            what,
        } = self;
        drop(done);
        let hang = thread.join().expect("the time limit thread panicked");
        log_run(&what, started.elapsed(), hang.is_some());
        hang
    }
}

/// Waits until the child `pid` has exited, without reaping it, so that its pid stays its own.
pub fn wait_until_exited(pid: u32) {
    loop {
        // SAFETY: An all-zero `siginfo_t` is a valid value.
        let mut info: libc::siginfo_t = unsafe { std::mem::zeroed() };
        // SAFETY: `waitid` writes one `siginfo_t` through a pointer to a local.
        let result =
            unsafe { libc::waitid(libc::P_PID, pid, &mut info, libc::WEXITED | libc::WNOWAIT) };
        if result == -1 && io::Error::last_os_error().kind() == io::ErrorKind::Interrupted {
            continue;
        }
        assert_eq!(
            result,
            0,
            "wait for the JVM: {}",
            io::Error::last_os_error()
        );
        return;
    }
}

/// What [`stop`] found.
pub struct Stopped {
    /// How many JVM processes were running under the one stopped.
    pub jvms: usize,
    /// The thread dump, or why there is none.
    pub report: String,
}

/// A process and the ones below it, each held where its pid can be, so that a signal reaches no
/// process that took over a pid.
pub struct Tree {
    /// The root and each descendant held, in the order a walk from the root meets them.
    held: Vec<(u32, platform::ProcessHandle)>,
    /// Listed descendants that nothing holds, which get no signal of their own.
    unheld: Vec<u32>,
    /// The group that ends them, decided while the root runs.
    group: Option<libc::pid_t>,
}

impl Tree {
    /// Holds `root`, an unreaped child of this process, and what `list`, pairs of a pid and its
    /// parent's, puts under it.
    pub fn hold(root: u32, list: &[(u32, u32)]) -> Self {
        let handle = platform::ProcessHandle::open(root)
            .unwrap_or_else(|err| panic!("hold process {root}: {err}"));
        let mut tree = Self {
            held: vec![(root, handle)],
            unheld: Vec::new(),
            group: platform::unheld_group(root),
        };
        let mut pids = vec![root];
        let mut next = 0;
        while next < pids.len() {
            let parent = pids[next];
            next += 1;
            for &(pid, _) in list.iter().filter(|&&(_, p)| p == parent) {
                pids.push(pid);
                let child = tree
                    .handle(parent)
                    .and_then(|held| platform::hold_child(pid, parent, held));
                match child {
                    Some(child) => tree.held.push((pid, child)),
                    None => tree.unheld.push(pid),
                }
            }
        }
        tree
    }

    fn handle(&self, pid: u32) -> Option<&platform::ProcessHandle> {
        self.held
            .iter()
            .find(|&&(held, _)| held == pid)
            .map(|(_, handle)| handle)
    }

    pub fn holds(&self, pid: u32) -> bool {
        self.handle(pid).is_some()
    }

    /// Sends `signal` to each process held. One that has been reaped gets none.
    pub fn signal(&self, signal: libc::c_int) {
        self.held
            .iter()
            .for_each(|(_, handle)| handle.signal(signal));
    }

    /// Kills each process held, then the group of the rest. The root must still be unreaped.
    pub fn kill(&self) {
        self.signal(libc::SIGKILL);
        if let Some(group) = self.group {
            // It fails on a group that holds only ended processes, which need no signal.
            // SAFETY: `killpg` takes both arguments by value.
            unsafe { libc::killpg(group, libc::SIGKILL) };
        }
    }
}

/// Stops the process `root`, which must not have been reaped, and what is under it, after asking
/// each JVM among them for a thread dump. `output` returns what the run's standard output holds so
/// far, or `None` when the caller reads that stream itself. With it the dump comes from SIGQUIT,
/// which prints it there. Without it, the dump of `root` comes from `jcmd`, which does not use the
/// JVM's streams. A process that cannot be held gets no signal and no dump.
pub fn stop(root: u32, output: impl Fn() -> Option<Vec<u8>>) -> Stopped {
    // Without a process list the next lines panic, so the process the caller waits for ends first.
    if !platform::LISTS_PROCESSES {
        send(root, libc::SIGKILL);
    }
    let tree = Tree::hold(root, &platform::processes());
    let is_jvm = |pid: u32| platform::process_name(pid).is_some_and(|name| name == "java");
    let held: Vec<(u32, &platform::ProcessHandle)> = tree
        .held
        .iter()
        .filter(|&&(pid, _)| is_jvm(pid))
        .map(|(pid, handle)| (*pid, handle))
        .collect();
    let unheld: Vec<u32> = tree.unheld.iter().copied().filter(|&p| is_jvm(p)).collect();
    let mut report = Vec::new();
    if !held.is_empty() && output().is_some() {
        held.iter().for_each(|(_, jvm)| jvm.signal(libc::SIGQUIT));
        report.push(await_dumps(held.len(), &output));
    } else {
        report.extend(held.iter().map(|&(pid, _)| {
            // `jcmd` signals by pid, which only `root` is sure to keep.
            let dump = if pid == root {
                jcmd_thread_dump(pid)
            } else {
                Err("it is not the process the test started".to_owned())
            };
            match dump {
                Ok(dump) => format!("--- thread dump of pid {pid} ---\n{dump}"),
                Err(why) => format!("no thread dump of pid {pid}: {why}"),
            }
        }));
    }
    report.extend(unheld.iter().map(|pid| {
        format!("no thread dump of pid {pid}: nothing holds it, so no signal goes to it")
    }));
    tree.kill();
    let jvms = held.len() + unheld.len();
    Stopped {
        jvms,
        report: if jvms == 0 {
            "no JVM process was running under it, so there is no thread dump".to_owned()
        } else {
            report.join("\n")
        },
    }
}

/// The thread dump of the JVM `pid`, from the `jcmd` that sits beside its own `java`.
fn jcmd_thread_dump(pid: u32) -> Result<String, String> {
    let java = platform::executable(pid).map_err(|e| format!("its program: {e}"))?;
    let jcmd = java.with_file_name("jcmd");
    let run = |e: io::Error| format!("could not run {}: {e}", jcmd.display());
    // Files, so that a dump longer than a pipe holds cannot stop `jcmd`.
    let stdout = tempfile::tempfile().map_err(run)?;
    let stderr = tempfile::tempfile().map_err(run)?;
    let mut child = Command::new(&jcmd)
        .arg(pid.to_string())
        .arg("Thread.print")
        .stdin(Stdio::null())
        .stdout(stdout.try_clone().map_err(run)?)
        .stderr(stderr.try_clone().map_err(run)?)
        .spawn()
        .map_err(run)?;
    let deadline = Instant::now() + DUMP_WAIT;
    let status = loop {
        if let Some(status) = child.try_wait().map_err(run)? {
            break status;
        }
        if Instant::now() >= deadline {
            child.kill().map_err(run)?;
            child.wait().map_err(run)?;
            return Err(format!(
                "{} did not answer in {DUMP_WAIT:?}",
                jcmd.display()
            ));
        }
        thread::sleep(Duration::from_millis(50));
    };
    if status.success() {
        Ok(String::from_utf8_lossy(&read_written(&stdout)).into_owned())
    } else {
        Err(format!(
            "{} {status}: {}",
            jcmd.display(),
            String::from_utf8_lossy(&read_written(&stderr)).trim()
        ))
    }
}

/// The dumps of `count` JVMs from their shared standard output, as far as they arrive.
fn await_dumps(count: usize, output: &impl Fn() -> Option<Vec<u8>>) -> String {
    let deadline = Instant::now() + DUMP_WAIT;
    let complete = loop {
        let bytes = output().unwrap_or_default();
        if count_of(&bytes, DUMP_END) >= count {
            break true;
        }
        if Instant::now() >= deadline {
            break false;
        }
        thread::sleep(Duration::from_millis(50));
    };
    if complete {
        // The heap summary follows the thread dump a moment later.
        thread::sleep(Duration::from_millis(200));
    }
    let bytes = output().unwrap_or_default();
    match bytes
        .windows(DUMP_START.len())
        .position(|w| w == DUMP_START)
    {
        Some(from) => format!(
            "--- thread dump ---\n{}",
            String::from_utf8_lossy(&bytes[from..])
        ),
        None => format!(
            "no thread dump arrived within {DUMP_WAIT:?} of SIGQUIT; the JVM may be stopped at a \
             safepoint"
        ),
    }
}

fn count_of(bytes: &[u8], needle: &[u8]) -> usize {
    bytes.windows(needle.len()).filter(|w| *w == needle).count()
}

fn send(pid: u32, signal: libc::c_int) {
    let pid = libc::pid_t::try_from(pid).expect("a pid fits in pid_t");
    // SAFETY: `kill` takes both arguments by value. A process that has just ended is not an
    // error here.
    unsafe { libc::kill(pid, signal) };
}

/// What `file` holds now, read without moving the offset a program writes at.
pub fn read_written(file: &fs::File) -> Vec<u8> {
    use std::os::unix::fs::FileExt;

    let len = file.metadata().expect("stat test output").len();
    let mut bytes = vec![0; usize::try_from(len).expect("output fits in memory")];
    let read = file.read_at(&mut bytes, 0).expect("read test output");
    bytes.truncate(read);
    bytes
}

/// Appends the run's wall time to the file `BROLGAC_TEST_RUN_LOG` names, as `test_program` does
/// for compiled programs, so that the limit can be set against measured times.
fn log_run(what: &str, elapsed: Duration, hung: bool) {
    use std::io::Write as _;

    let Some(path) = std::env::var_os("BROLGAC_TEST_RUN_LOG") else {
        return;
    };
    let line = serde_json::json!({
        "program": "java",
        "oracle": true,
        "wall_ns": u64::try_from(elapsed.as_nanos()).expect("a run lasts under 584 years"),
        "hung": hung,
        "command": what,
    });
    fs::OpenOptions::new()
        .append(true)
        .create(true)
        .open(path)
        .expect("open test run measurements")
        .write_all(format!("{line}\n").as_bytes())
        .expect("write test run measurement");
}
