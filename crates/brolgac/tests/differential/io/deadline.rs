//! Timed sockets whose peer becomes ready while the process is stopped.

use std::{
    io::{BufRead, BufReader, Read, Write},
    net::{TcpListener, TcpStream},
    os::fd::{AsFd, AsRawFd},
    process::{Command, Output, Stdio},
    thread,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

use brolgac::OptConfig;
use tempfile::TempDir;

use super::super::common::{
    assert_same_output, collect_files_with_ext, compile_program_to_executable_with_opts,
    fixtures_dir, javac_with_stdlib, jit_arguments, jit_repeats_plain_run, join_rethrowing,
    runtime_staticlib, spawn_in_test,
};
use crate::{oracle, platform, test_program};

fn line(output: &mut BufReader<impl Read + AsFd>) -> String {
    let until = Instant::now() + Duration::from_secs(30);
    let mut line = Vec::new();
    loop {
        if output.buffer().is_empty() {
            let left = until.saturating_duration_since(Instant::now());
            assert!(
                !left.is_zero(),
                "fixture did not finish its output line within 30 seconds"
            );
            let mut poll = libc::pollfd {
                fd: output.get_ref().as_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            };
            let millis = i32::try_from(left.as_millis().max(1)).expect("30 seconds fits in i32");
            // SAFETY: One live pollfd, whose descriptor is the fixture's output pipe.
            let ready = unsafe { libc::poll(&mut poll, 1, millis) };
            if ready < 0
                && std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted
            {
                continue;
            }
            assert!(
                ready > 0,
                "fixture did not produce its output line: {}",
                std::io::Error::last_os_error()
            );
        }
        let bytes = output.fill_buf().expect("read fixture");
        assert!(!bytes.is_empty(), "fixture ended early");
        let end = bytes.iter().position(|&byte| byte == b'\n');
        let count = end.map_or(bytes.len(), |at| at + 1);
        line.extend_from_slice(&bytes[..count]);
        output.consume(count);
        if end.is_some() {
            return String::from_utf8(line)
                .expect("UTF-8 fixture output")
                .trim_end()
                .to_owned();
        }
    }
}

fn wait_for(mut condition: impl FnMut() -> bool) {
    let until = Instant::now() + Duration::from_secs(30);
    while !condition() {
        assert!(
            Instant::now() < until,
            "socket fixture did not reach its handshake"
        );
        thread::sleep(Duration::from_millis(1));
    }
}

fn accept(listener: &TcpListener) -> TcpStream {
    listener
        .set_nonblocking(true)
        .expect("nonblocking listener");
    let mut peer = None;
    wait_for(|| match listener.accept() {
        Ok((stream, _)) => {
            peer = Some(stream);
            true
        }
        Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => false,
        Err(e) => panic!("accept fixture connection: {e}"),
    });
    peer.expect("the connection was accepted")
}

fn drive(
    output: impl Read + AsFd,
    mut input: impl Write,
    signal: &dyn Fn(i32),
    marker: &str,
) -> Vec<u8> {
    let listener = TcpListener::bind("127.0.0.1:0").expect("listen for fixture");
    listener
        .set_nonblocking(true)
        .expect("nonblocking listener");
    let port = listener.local_addr().expect("listener address").port();
    let mut output = BufReader::new(output);
    let mut transcript = String::new();
    let mut pid = None;
    for kind in ["read", "connect", "accept"] {
        for busy in [false, true] {
            for attempt in 0..20 {
                assert_eq!(line(&mut output), format!("prepare {kind} {busy}"));
                if pid.is_none() {
                    let found: Vec<_> = platform::processes()
                        .into_iter()
                        .filter_map(|(pid, _)| {
                            platform::arguments(pid)
                                .is_some_and(|args| args.iter().any(|a| a == marker.as_bytes()))
                                .then_some(pid)
                        })
                        .collect();
                    assert_eq!(found.len(), 1, "one fixture process has its unique marker");
                    pid = Some(found[0]);
                }
                while listener.accept().is_ok() {}
                // A full queue keeps connect pending until the process has been stopped.
                assert_eq!(
                    // SAFETY: The descriptor is this live TCP listener; listen changes its backlog.
                    unsafe {
                        libc::listen(
                            listener.as_raw_fd(),
                            if kind == "connect" { 0 } else { 128 },
                        )
                    },
                    0
                );
                let filler = (kind == "connect").then(|| {
                    TcpStream::connect(listener.local_addr().expect("address"))
                        .expect("fill backlog")
                });
                writeln!(input, "{port}").expect("send port");
                input.flush().expect("flush port");
                let peer = (kind == "read").then(|| accept(&listener));
                let armed = line(&mut output);
                let fields: Vec<_> = armed.split(' ').collect();
                assert_eq!(fields[0], "armed");
                let began: u128 = fields[1].parse().expect("fixture start milliseconds");
                signal(libc::SIGSTOP);
                let child = pid.expect("fixture pid");
                wait_for(|| platform::process_state(child) == Some('T'));
                let now = SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .expect("current epoch")
                    .as_millis();
                // A frozen process cannot end its wait while the supervisor checks setup age.
                if now.saturating_sub(began) > 500 {
                    signal(libc::SIGCONT);
                    let _ = line(&mut output);
                    writeln!(input, "retry").expect("retry stale setup");
                    input.flush().expect("flush retry");
                    assert!(
                        attempt < 19,
                        "could not stop an operation before its deadline"
                    );
                    continue;
                }
                let stopped = Instant::now();
                let mut ready = match kind {
                    "read" => peer.expect("read peer"),
                    "connect" => {
                        drop(accept(&listener));
                        drop(filler);
                        accept(&listener)
                    }
                    _ => {
                        let port: u16 = fields[2].parse().expect("accept port");
                        TcpStream::connect((std::net::Ipv4Addr::LOCALHOST, port))
                            .expect("connect to stopped listener")
                    }
                };
                ready
                    .write_all(b"*")
                    .expect("queue data while fixture is stopped");
                // Readiness has been established, and the entire remaining deadline passes stopped.
                thread::sleep(Duration::from_millis(1500).saturating_sub(stopped.elapsed()));
                signal(libc::SIGCONT);
                let result = line(&mut output);
                transcript.push_str(&result);
                transcript.push('\n');
                writeln!(input, "next").expect("next operation");
                input.flush().expect("flush next");
                break;
            }
        }
    }
    transcript.into_bytes()
}

struct Jvm(Option<oracle::Running>);
impl Drop for Jvm {
    fn drop(&mut self) {
        if let Some(mut child) = self.0.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
    }
}

fn jvm(classes: &std::path::Path) -> Output {
    let marker = TempDir::new().expect("JVM marker");
    let marker = marker.path().to_str().expect("UTF-8 marker");
    let child = oracle::java()
        .limit(Duration::from_secs(120))
        .arg("-Xmx128m")
        .arg("-cp")
        .arg(classes)
        .arg("SocketDeadline")
        .arg(marker)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("start JVM");
    let mut child = Jvm(Some(child));
    let running = child.0.as_mut().expect("JVM runs");
    let pid = libc::pid_t::try_from(running.id()).expect("pid fits");
    let signal = |number| {
        // SAFETY: The child is not reaped until after the driver, so the pid remains its own.
        assert_eq!(unsafe { libc::kill(pid, number) }, 0);
    };
    let transcript = drive(
        running.stdout.take().expect("stdout"),
        running.stdin.take().expect("stdin"),
        &signal,
        marker,
    );
    let mut out = child
        .0
        .take()
        .expect("JVM runs")
        .wait_with_output()
        .expect("wait for JVM");
    out.stdout = transcript;
    assert!(out.status.success(), "{out:?}");
    assert!(
        !String::from_utf8_lossy(&out.stdout).contains("Exception"),
        "{out:?}"
    );
    out
}

fn native(mut command: Command) -> Output {
    let marker = TempDir::new().expect("native marker");
    let marker = marker.path().to_str().expect("UTF-8 marker");
    command.arg(marker);
    let (transcript, mut out) =
        test_program::signalled_output(&command, "SocketDeadline", |output, input, _, signal| {
            drive(output, input, signal, marker)
        });
    out.stdout = transcript;
    out
}

#[test]
fn socket_deadlines_return_ready_reads_connects_and_accepts_after_a_stop() {
    if !platform::on_linux(
        "needs a macOS port: confirms SIGSTOP through /proc and fills a Linux listen queue",
    ) {
        return;
    }
    let (classes, binaries) = javac_with_stdlib(&[fixtures_dir().join("SocketDeadline.java")]);
    thread::scope(|scope| {
        let oracle = spawn_in_test(scope, || jvm(classes.path()));
        let run = |label, config| {
            let binaries = &binaries;
            spawn_in_test(scope, move || {
                let dir = TempDir::new().expect("executable dir");
                let exe = dir.path().join("deadline");
                compile_program_to_executable_with_opts(
                    binaries,
                    "SocketDeadline",
                    runtime_staticlib(),
                    &exe,
                    config,
                )
                .expect("compile socket fixture");
                (label, native(Command::new(exe)))
            })
        };
        let unopt = run("unoptimized", OptConfig::disabled());
        let opt = run("optimized", OptConfig::all_enabled());
        let jit = (!jit_repeats_plain_run()).then(|| {
            spawn_in_test(scope, || {
                let mut files = Vec::new();
                collect_files_with_ext(classes.path(), "class", &mut files);
                let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
                command.args(jit_arguments(files)).args([
                    "--main",
                    "SocketDeadline",
                    "--run",
                    "--",
                ]);
                ("JIT", native(command))
            })
        });
        let expected = join_rethrowing(oracle);
        for run in [Some(unopt), Some(opt), jit].into_iter().flatten() {
            let (label, actual) = join_rethrowing(run);
            assert_same_output(label, &actual, &expected);
        }
    });
}
