//! `System.console` on a real terminal, which the other tests' pipes never give a program.

use std::{
    fs::File,
    io::{Read, Write},
    os::fd::{AsFd, AsRawFd, FromRawFd, OwnedFd},
    path::PathBuf,
    process::{Command, ExitStatus, Stdio},
    time::Duration,
};

use brolgac::OptConfig;
use tempfile::TempDir;

use crate::{
    assert_fixture_parity_all_modes, common::dies_with_test,
    compile_program_to_executable_with_opts, fixtures_dir, oracle, run_tool, runtime_staticlib,
    stdlib_classes, test_program,
};

/// What the test does when the program shows a prompt.
#[derive(Clone, Copy)]
enum Answer {
    /// Types this. `\x04` is Ctrl-D.
    Type(&'static str),
    /// Sends SIGTERM.
    Terminate,
    /// Sends SIGTERM, and types this once the shutdown has begun.
    TerminateThenType(&'static str),
}
use Answer::{Terminate, TerminateThenType, Type};

/// The prompts, in order, and what the test does at each.
type Session = [(&'static str, Answer)];

const PROMPTS: &Session = &[
    ("name? ", Type("Ada Lovelace\n")),
    ("password 1? ", Type("hunter2\n")),
    ("again? ", Type("é中\n")),
    ("end? ", Type("\x04")),
    ("last? ", Type("\x04")),
];

/// A new pseudo-terminal: the side the test holds, and the side the program gets.
pub(crate) fn open_terminal() -> (OwnedFd, OwnedFd) {
    let (mut controller, mut terminal) = (0, 0);
    // SAFETY: Both descriptors are written to live ints, and null asks for no name and the
    // default settings.
    let rc = unsafe {
        libc::openpty(
            &mut controller,
            &mut terminal,
            std::ptr::null_mut(),
            std::ptr::null_mut(),
            std::ptr::null_mut(),
        )
    };
    assert_eq!(rc, 0, "openpty: {}", std::io::Error::last_os_error());
    for fd in [controller, terminal] {
        // SAFETY: `fd` is a descriptor openpty just returned.
        let rc = unsafe { libc::fcntl(fd, libc::F_SETFD, libc::FD_CLOEXEC) };
        assert_eq!(rc, 0);
    }
    // SAFETY: openpty returned two new descriptors that nothing else owns.
    unsafe {
        (
            OwnedFd::from_raw_fd(controller),
            OwnedFd::from_raw_fd(terminal),
        )
    }
}

fn echoes(terminal: &OwnedFd) -> bool {
    // SAFETY: A zeroed termios is a valid value for tcgetattr to overwrite.
    let mut settings: libc::termios = unsafe { std::mem::zeroed() };
    // SAFETY: The descriptor is open and `settings` is a live termios.
    let rc = unsafe { libc::tcgetattr(terminal.as_raw_fd(), &mut settings) };
    assert_eq!(rc, 0);
    settings.c_lflag & libc::ECHO != 0
}

/// What has appeared on the terminal so far.
pub(crate) struct Screen<R> {
    output: R,
    seen: Vec<u8>,
    matched: usize,
}

impl<R: Read + AsFd> Screen<R> {
    pub(crate) fn new(output: R) -> Self {
        Self {
            output,
            seen: Vec::new(),
            matched: 0,
        }
    }

    /// Reads once. False when the program has closed the terminal.
    fn read_more(&mut self) -> bool {
        let mut ready = libc::pollfd {
            fd: self.output.as_fd().as_raw_fd(),
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: One live pollfd.
        let rc = unsafe { libc::poll(&mut ready, 1, 60_000) };
        assert_eq!(
            rc,
            1,
            "the terminal went quiet after {:?}",
            String::from_utf8_lossy(&self.seen)
        );
        let mut buf = [0; 4096];
        match self.output.read(&mut buf) {
            Ok(0) => false,
            Ok(n) => {
                self.seen.extend_from_slice(&buf[..n]);
                true
            }
            // Linux reports a terminal nobody has open as an I/O error.
            Err(e) if e.raw_os_error() == Some(libc::EIO) => false,
            Err(e) => panic!("reading the terminal: {e}"),
        }
    }

    /// All that has appeared once the program has closed the terminal.
    pub(crate) fn rest(mut self) -> String {
        while self.read_more() {}
        String::from_utf8_lossy(&self.seen).into_owned()
    }

    /// The side of the terminal the screen reads.
    pub(crate) fn output(&self) -> &R {
        &self.output
    }

    pub(crate) fn wait_for(&mut self, text: &str) {
        loop {
            let found = self.seen[self.matched..]
                .windows(text.len())
                .position(|w| w == text.as_bytes());
            if let Some(at) = found {
                self.matched += at + text.len();
                return;
            }
            assert!(
                self.read_more(),
                "the program ended before {text:?}: {:?}",
                String::from_utf8_lossy(&self.seen)
            );
        }
    }

    /// Answers every prompt, and returns all that appeared.
    fn converse(mut self, keyboard: &mut File, session: &Session, terminate: &dyn Fn()) -> String {
        let mut type_in = |text: &str| keyboard.write_all(text.as_bytes()).expect("type");
        for (prompt, answer) in session {
            self.wait_for(prompt);
            // The JVM may still be switching echo off when its prompt appears.
            std::thread::sleep(Duration::from_millis(200));
            match answer {
                Type(text) => type_in(text),
                Terminate => terminate(),
                TerminateThenType(text) => {
                    terminate();
                    // The hooks have time to reach the terminal before the line ends.
                    std::thread::sleep(Duration::from_millis(400));
                    type_in(text);
                }
            }
        }
        while self.read_more() {}
        String::from_utf8(self.seen).expect("UTF-8 on the terminal")
    }
}

struct Program {
    main_class: &'static str,
    classes: TempDir,
    executables: Vec<(&'static str, PathBuf)>,
}

fn compile(main_class: &'static str) -> Program {
    let classes = TempDir::new().expect("temp dir");
    let source = fixtures_dir().join(format!("{main_class}.java"));
    run_tool(
        classes.path(),
        "javac",
        &["-d", ".", source.to_str().expect("UTF-8 path")],
    );
    let mut binaries = stdlib_classes().to_vec();
    binaries.push(
        std::fs::read(classes.path().join(format!("{main_class}.class"))).expect("class file"),
    );
    let executables = [
        ("unopt", OptConfig::disabled()),
        ("opt", OptConfig::all_enabled()),
    ]
    .into_iter()
    .map(|(label, config)| {
        let exe = classes.path().join(format!("console-{label}"));
        compile_program_to_executable_with_opts(
            &binaries,
            main_class,
            runtime_staticlib(),
            &exe,
            config,
        )
        .expect("brolgac compilation failed");
        (label, exe)
    })
    .collect();
    Program {
        main_class,
        classes,
        executables,
    }
}

/// Runs the program on the JVM, and returns its screen and how it ended.
fn on_the_jvm(program: &Program, mode: &str, session: &Session) -> (String, ExitStatus) {
    let (controller, terminal) = open_terminal();
    let mut keyboard = File::from(controller.try_clone().expect("copy"));
    let share = || Stdio::from(terminal.try_clone().expect("copy"));
    let mut command = oracle::java();
    command
        .arg("-cp")
        .arg(program.classes.path())
        .arg(program.main_class)
        .env("LC_ALL", "C.UTF-8")
        .env("MODE", mode)
        .stdin(share())
        .stdout(share())
        .stderr(share());
    let mut command = command.into_command();
    dies_with_test(&mut command);
    let mut command = oracle::Java::wrap(command);
    let child = command.spawn().expect("failed to run java");
    // The screen ends only once nobody holds the program's side.
    drop(command);
    drop(terminal);
    let pid = i32::try_from(child.id()).expect("a process id");
    // SAFETY: `kill` reads no memory, and the child is not yet waited for.
    let terminate = || assert_eq!(unsafe { libc::kill(pid, libc::SIGTERM) }, 0);
    let screen = Screen::new(File::from(controller)).converse(&mut keyboard, session, &terminate);
    match child.wait_or_hang().expect("java") {
        Ok(status) => (screen, status),
        Err(hang) => panic!("{hang}\n--- the terminal ---\n{screen}"),
    }
}

/// Runs the program on a terminal compiled and on the JVM, and returns what both showed.
fn assert_terminal_parity(program: &Program, mode: &str, session: &Session) -> String {
    let (jvm, jvm_status) = on_the_jvm(program, mode, session);
    for (label, exe) in &program.executables {
        let what = format!("{} {mode} {label}", program.main_class);
        let (controller, terminal) = open_terminal();
        let mut keyboard = File::from(controller.try_clone().expect("copy"));
        let mut command = Command::new(exe);
        command.env("LC_ALL", "C.UTF-8").env("MODE", mode);
        let (screen, output) = test_program::terminal_output(
            &command,
            &what,
            controller,
            terminal,
            |screen, signal| {
                let terminate = || signal(libc::SIGTERM);
                Screen::new(screen).converse(&mut keyboard, session, &terminate)
            },
        );
        let stderr = String::from_utf8_lossy(&output.stderr);
        assert_eq!(screen, jvm, "{what}: on the terminal\n{stderr}");
        assert_eq!(output.status.code(), jvm_status.code(), "{what}: {stderr}");
    }
    jvm
}

#[test]
fn the_console_on_a_terminal_matches_openjdk() {
    let jvm = assert_terminal_parity(&compile("ConsolePrompts"), "", PROMPTS);
    assert!(
        jvm.contains("password 1? \r\n"),
        "the JVM showed the password: {jvm:?}"
    );
}

/// A prompted read holds the console until its line ends, so a second hook's prompt, a hook's
/// prompt beside `main`'s and a hook's print all wait for it. The signal turns echo back on under
/// the password `main` reads, and `main` still gets its line.
#[test]
fn hooks_share_the_terminal_as_on_openjdk() {
    let program = compile("ConsoleShutdown");
    let modes: &[(&str, &Session)] = &[
        (
            "twoHooks",
            &[
                ("ready? ", Terminate),
                ("first? ", Type("one\n")),
                ("second? ", Type("two\n")),
            ],
        ),
        (
            "mainThenHook",
            &[
                ("first? ", TerminateThenType("one\n")),
                ("second? ", Type("two\n")),
            ],
        ),
        ("hookAwaits", &[("first? ", TerminateThenType("one\n"))]),
        ("hookPrints", &[("first? ", TerminateThenType("one\n"))]),
    ];
    for (mode, session) in modes {
        assert_terminal_parity(&program, mode, session);
    }
}

/// A program interrupted while a password is typed leaves the terminal echoing again.
#[test]
fn an_interrupted_password_prompt_restores_echo() {
    let program = compile("ConsolePrompts");
    let (_, exe) = &program.executables[1];
    let (controller, terminal) = open_terminal();
    let settings = controller.try_clone().expect("copy");
    let still_open = terminal.try_clone().expect("copy");
    let mut keyboard = File::from(controller.try_clone().expect("copy"));
    let (_, output) = test_program::terminal_output(
        &Command::new(exe),
        "ConsolePrompts",
        controller,
        terminal,
        |screen, signal| {
            let mut screen = Screen::new(screen);
            screen.wait_for("name? ");
            keyboard.write_all(b"x\n").expect("type");
            screen.wait_for("password 1? ");
            assert!(!echoes(&settings), "echo is on while the password is read");
            signal(libc::SIGINT);
        },
    );
    assert_eq!(output.status.code(), Some(128 + libc::SIGINT));
    assert!(echoes(&still_open), "echo stayed off");
}

/// With pipes in place of a terminal there is no console, as on the JVM.
#[test]
fn there_is_no_console_without_a_terminal() {
    assert_fixture_parity_all_modes("ConsolePrompts", &[]);
}
