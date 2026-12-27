//! The HTTP relays under `tests/fixtures/packages/relay/`: one with a single thread, and one with a
//! virtual thread per connection. A stub upstream and a scripted client run on the JVM, and only
//! the relay between them changes from run to run.

use std::{
    fs,
    io::{BufRead, BufReader, Read},
    path::{Path, PathBuf},
    process::{Command, Output, Stdio},
    thread,
    time::{Duration, Instant},
};

use brolgac::OptConfig;
use tempfile::TempDir;

use super::super::common::{
    collect_files_with_ext, compile_program_to_executable_with_opts, fixtures_dir,
    javac_with_stdlib, jit_arguments, jit_repeats_plain_run, join_rethrowing, runtime_staticlib,
    spawn_in_test, under_asan, under_gc_stress,
};
use crate::{
    oracle, platform,
    test_program::{self, RunLimits, TestProgram},
};

const BLOCKING: &str = "Relay";
const VIRTUAL: &str = "RelayThreads";
const DRAINING: &str = "DrainingRelay";

/// How long a JVM beside the relay may take. The relay itself runs under the suite's supervisor.
const HELPER_LIMIT: Duration = Duration::from_secs(300);

struct Programs {
    classes: TempDir,
    binaries: Vec<Vec<u8>>,
}

fn programs() -> Programs {
    let mut sources = Vec::new();
    collect_files_with_ext(&fixtures_dir().join("packages/relay"), "java", &mut sources);
    sources.sort();
    let (classes, binaries) = javac_with_stdlib(&sources);
    Programs { classes, binaries }
}

#[derive(Clone, Copy)]
enum Build<'a> {
    Jvm,
    Native(&'a Path),
    Jit(&'a [PathBuf]),
}

/// A process that is killed when the test is done with it, also by a panic.
struct Stub(Option<oracle::Running>);

impl Drop for Stub {
    fn drop(&mut self) {
        if let Some(mut running) = self.0.take() {
            // It serves until it is killed; either call fails only if it has ended already.
            let _ = running.kill();
            let _ = running.wait();
        }
    }
}

/// The line a program writes into `file` once it listens.
fn ready_line(file: &Path, ended: impl Fn() -> bool, what: &str) -> String {
    let deadline = Instant::now() + HELPER_LIMIT;
    loop {
        if let Ok(text) = fs::read_to_string(file)
            && let Some(line) = text.strip_suffix('\n')
        {
            return line.to_owned();
        }
        assert!(
            !ended() && Instant::now() < deadline,
            "{what} never listened"
        );
        thread::sleep(Duration::from_millis(5));
    }
}

#[derive(Clone)]
struct Exchange {
    client: String,
    upstream: String,
    relay: Output,
}

/// The upstream of one exchange, and where the relay under test and the client find each other.
struct Around {
    dir: TempDir,
    log: PathBuf,
    port_file: PathBuf,
    /// The relay's arguments.
    arguments: Vec<String>,
    _upstream: Stub,
}

fn around(programs: &Programs, name: &str, group: &str, options: &[&str]) -> Around {
    let dir = TempDir::new().expect("scratch dir");
    let ports = dir.path().join("upstream-port");
    let log = dir.path().join("upstream-log");
    let mut upstream = oracle::java();
    upstream
        .arg("-cp")
        .arg(programs.classes.path())
        .arg("relay.Upstream")
        .arg(&ports)
        .stdin(Stdio::null())
        .stdout(fs::File::create(&log).expect("create the upstream's log"));
    let upstream = Stub(Some(upstream.spawn().expect("start the upstream")));
    let ports = ready_line(&ports, || false, &format!("{name}: the upstream"));
    let ports: Vec<&str> = ports.split(' ').collect();
    let [open, refusing, deaf] = ports[..] else {
        panic!("{name}: three ports, not {ports:?}");
    };
    let target = match group {
        "absent" => refusing,
        "deaf" => deaf,
        _ => open,
    };

    let port_file = dir.path().join("relay-port");
    let mut arguments = vec![
        target.to_owned(),
        port_file.to_str().expect("a UTF-8 path").to_owned(),
        "--log".to_owned(),
    ];
    arguments.extend(options.iter().map(|&option| option.to_owned()));
    Around {
        dir,
        log,
        port_file,
        arguments,
        _upstream: upstream,
    }
}

/// The relay `main` on the JVM.
fn jvm_relay(programs: &Programs, main: &str, arguments: &[String]) -> oracle::Java {
    let mut java = oracle::java();
    java.arg("-cp")
        .arg(programs.classes.path())
        .arg(format!("relay.{main}"));
    for argument in arguments {
        java.arg(argument);
    }
    java
}

/// The command that runs the relay `main` compiled to `build`.
fn our_relay(build: Build<'_>, main: &str, arguments: &[String]) -> Command {
    let mut command = match build {
        Build::Jvm => unreachable!("the JVM's relay is `jvm_relay`"),
        Build::Native(exe) => Command::new(exe),
        Build::Jit(inputs) => {
            let mut command = Command::new(env!("CARGO_BIN_EXE_brolgac"));
            command
                .args(inputs)
                .args(["--main", &format!("relay/{main}"), "--run", "--"]);
            command
        }
    };
    command.args(arguments);
    command
}

fn client(programs: &Programs, port: &str, group: &str) -> oracle::Java {
    let mut java = oracle::java();
    java.arg("-cp")
        .arg(programs.classes.path())
        .arg("relay.Client")
        .arg(port)
        .arg(group);
    java
}

/// One group of the client's scenarios against one build of a relay, with an upstream of its own.
fn exchange(
    programs: &Programs,
    build: Build<'_>,
    main: &str,
    name: &str,
    group: &str,
    options: &[&str],
) -> Exchange {
    let around = around(programs, name, group, options);
    let port_file = &around.port_file;
    let arguments = &around.arguments;
    let (client, relay) = thread::scope(|scope| {
        let relay = scope.spawn(|| match build {
            Build::Jvm => jvm_relay(programs, main, arguments)
                .limit(HELPER_LIMIT)
                .output()
                .expect("run the relay on the JVM"),
            Build::Native(_) | Build::Jit(_) => our_relay(build, main, arguments).test_output(name),
        });
        let port = ready_line(port_file, || relay.is_finished(), name);
        let client = client(programs, &port, group)
            .limit(HELPER_LIMIT)
            .output()
            .expect("run the client");
        (client, join_rethrowing(relay))
    });
    assert!(
        client.status.success(),
        "{name}: the client failed\n{}{}\n--- relay ---\n{}{}",
        String::from_utf8_lossy(&client.stdout),
        String::from_utf8_lossy(&client.stderr),
        String::from_utf8_lossy(&relay.stdout),
        String::from_utf8_lossy(&relay.stderr),
    );
    Exchange {
        client: String::from_utf8(client.stdout).expect("UTF-8 transcript"),
        upstream: fs::read_to_string(&around.log).expect("read the upstream's log"),
        relay,
    }
}

/// [`exchange`] in which the relay gets `SIGTERM` when the client says so. The upstream's record
/// is left out: how far a request got when the relay ends is not fixed.
fn signalled_exchange(
    programs: &Programs,
    build: Build<'_>,
    main: &str,
    name: &str,
    group: &str,
    options: &[&str],
) -> Exchange {
    let around = around(programs, name, group, options);
    // The client's transcript, with the signal sent at the line that asks for it.
    let drive = |signal: &dyn Fn()| {
        let port = ready_line(&around.port_file, || false, name);
        let mut java = client(programs, &port, group);
        java.stdin(Stdio::null()).stdout(Stdio::piped());
        let mut stub = Stub(Some(java.spawn().expect("start the client")));
        let running = stub.0.as_mut().expect("the client runs");
        let mut output = BufReader::new(running.stdout.take().expect("stdout is piped"));
        let mut transcript = String::new();
        loop {
            let mut line = String::new();
            let read = output.read_line(&mut line).expect("read the client");
            assert!(read > 0, "{name}: the client ended early\n{transcript}");
            transcript.push_str(&line);
            if line == "signal now\n" {
                break;
            }
        }
        // The client's first request is in progress once upstream has it.
        let deadline = Instant::now() + HELPER_LIMIT;
        while !fs::read_to_string(&around.log)
            .expect("read the upstream's log")
            .contains(": GET /never ")
        {
            assert!(Instant::now() < deadline, "{name}: upstream never got it");
            thread::sleep(Duration::from_millis(5));
        }
        signal();
        output
            .read_to_string(&mut transcript)
            .expect("read the client");
        let ended = stub.0.take().expect("the client runs");
        let status = ended.wait().expect("wait for the client");
        assert!(status.success(), "{name}: the client failed\n{transcript}");
        transcript
    };
    let (client, relay) = match build {
        Build::Jvm => {
            let mut java = jvm_relay(programs, main, &around.arguments);
            java.stdin(Stdio::null())
                .stdout(Stdio::piped())
                .stderr(Stdio::piped());
            let relay = java.spawn().expect("start the relay on the JVM");
            let pid = libc::pid_t::try_from(relay.id()).expect("a pid fits in pid_t");
            let client = drive(&|| {
                // SAFETY: The child is not reaped before this call, so the pid is its own.
                assert_eq!(unsafe { libc::kill(pid, libc::SIGTERM) }, 0);
            });
            (client, relay.wait_with_output().expect("the relay ends"))
        }
        Build::Native(_) | Build::Jit(_) => {
            let command = our_relay(build, main, &around.arguments);
            let ((client, stdout), mut relay) = test_program::signalled_output(
                &command,
                name,
                |mut output, _input, _stop, signal| {
                    let client = drive(&|| signal(libc::SIGTERM));
                    let mut stdout = Vec::new();
                    output.read_to_end(&mut stdout).expect("read the relay");
                    (client, stdout)
                },
            );
            relay.stdout = stdout;
            (client, relay)
        }
    };
    Exchange {
        client,
        upstream: String::new(),
        relay,
    }
}

fn assert_same_exchange(name: &str, ours: &Exchange, jvm: &Exchange) {
    assert_eq!(ours.client, jvm.client, "{name}: what the client received");
    assert_eq!(
        ours.upstream, jvm.upstream,
        "{name}: what the upstream received"
    );
    assert_eq!(
        String::from_utf8_lossy(&ours.relay.stdout),
        String::from_utf8_lossy(&jvm.relay.stdout),
        "{name}: the relay's output"
    );
    assert_eq!(
        String::from_utf8_lossy(&ours.relay.stderr),
        String::from_utf8_lossy(&jvm.relay.stderr),
        "{name}: the relay's errors"
    );
    assert_eq!(
        ours.relay.status.code(),
        jvm.relay.status.code(),
        "{name}: the relay's status"
    );
}

/// How one exchange with one build of a relay is run.
type Run = fn(&Programs, Build<'_>, &str, &str, &str, &[&str]) -> Exchange;

/// Runs a group of scenarios with the relay `main` on the JVM, unoptimized, optimized and in the
/// JIT, all at once, and has `check` look at each run against the JVM's.
fn assert_builds_agree(
    main: &str,
    group: &str,
    options: &[&str],
    run: Run,
    check: impl Fn(&str, &Exchange, Option<&Exchange>),
) {
    let programs = programs();
    let programs = &programs;
    thread::scope(|scope| {
        let jvm = spawn_in_test(scope, move || {
            let name = format!("{main} {group} on the JVM");
            let jvm = run(programs, Build::Jvm, main, &name, group, options);
            (name, jvm)
        });
        let native = |label: &'static str, opt: OptConfig| {
            spawn_in_test(scope, move || {
                let dir = TempDir::new().expect("scratch dir");
                let exe = dir.path().join("relay");
                compile_program_to_executable_with_opts(
                    &programs.binaries,
                    &format!("relay/{main}"),
                    runtime_staticlib(),
                    &exe,
                    opt,
                )
                .unwrap_or_else(|e| panic!("{label} compilation of the relay failed: {e}"));
                let name = format!("{main} {group} {label}");
                let ours = run(programs, Build::Native(&exe), main, &name, group, options);
                (name, ours)
            })
        };
        let unopt = native("AOT unoptimized", OptConfig::disabled());
        let opt = native("AOT optimized", OptConfig::all_enabled());
        let jit = (!jit_repeats_plain_run()).then(|| {
            scope.spawn(move || {
                let mut classes = Vec::new();
                collect_files_with_ext(programs.classes.path(), "class", &mut classes);
                let inputs = jit_arguments(classes);
                let name = format!("{main} {group} JIT");
                let ours = run(programs, Build::Jit(&inputs), main, &name, group, options);
                (name, ours)
            })
        });
        let (jvm_name, jvm) = join_rethrowing(jvm);
        check(&jvm_name, &jvm, None);
        for build in [Some(unopt), Some(opt), jit].into_iter().flatten() {
            let (name, ours) = join_rethrowing(build);
            check(&name, &ours, Some(&jvm));
        }
    });
}

/// The same transcript, record, output and status as on the JVM. `expected` is in the JVM's
/// transcript, so that a group that stopped early cannot pass.
fn assert_relay_parity(main: &str, group: &str, options: &[&str], expected: &str) {
    assert_relay_parity_of(main, group, options, expected, Exchange::clone);
}

/// [`assert_relay_parity`] of what `compared` leaves of each exchange.
fn assert_relay_parity_of(
    main: &str,
    group: &str,
    options: &[&str],
    expected: &str,
    compared: impl Fn(&Exchange) -> Exchange,
) {
    assert_builds_agree(main, group, options, exchange, |name, ours, jvm| {
        let Some(jvm) = jvm else {
            assert!(ours.client.contains(expected), "{}", ours.client);
            assert!(
                ours.client.contains("quit: HTTP/1.1 200"),
                "{}",
                ours.client
            );
            assert!(ours.relay.status.success(), "{:?}", ours.relay);
            return;
        };
        let (ours, jvm) = (compared(ours), compared(jvm));
        if main == BLOCKING {
            assert_same_exchange(name, &ours, &jvm);
        } else {
            // Connections run at once, so only what each of them says has an order.
            assert_same_exchange(name, &ordered(&ours), &ordered(&jvm));
        }
    });
}

/// `exchange` with the lines of the upstream's record and of the relay's output sorted, and the
/// upstream's numbering of its connections left out.
fn ordered(exchange: &Exchange) -> Exchange {
    let sorted = |text: &str| {
        let mut lines: Vec<&str> = text
            .lines()
            .map(|line| {
                line.strip_prefix("connection ")
                    .and_then(|rest| rest.split_once(": "))
                    .map_or(line, |(_, request)| request)
            })
            .collect();
        lines.sort_unstable();
        lines.join("\n")
    };
    let mut relay = exchange.relay.clone();
    relay.stdout = sorted(&String::from_utf8_lossy(&relay.stdout)).into_bytes();
    Exchange {
        client: exchange.client.clone(),
        upstream: sorted(&exchange.upstream),
        relay,
    }
}

/// Keep-alive, pipelining, small pieces, chunked bodies, malformed and oversized requests.
#[test]
fn a_relay_answers_good_and_bad_requests_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(main, "requests", &[], "a byte at a time: HTTP/1.1 200 OK");
    }
}

#[test]
fn a_relay_answers_for_a_chunked_slow_or_broken_upstream_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(
            main,
            "upstream",
            &["--wait", "3000"],
            "/never: HTTP/1.1 504 Gateway Timeout",
        );
    }
}

#[test]
fn a_relay_answers_for_an_absent_upstream_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(main, "absent", &[], "still none: HTTP/1.1 502 Bad Gateway");
    }
}

#[test]
fn a_relay_drops_an_idle_client_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(
            main,
            "idle",
            &["--idle", "1000"],
            "half a request: HTTP/1.1 408 Request Timeout",
        );
    }
}

#[test]
fn a_relay_serves_on_after_a_client_leaves_mid_answer_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(
            main,
            "leaving",
            &[],
            "the whole big answer: HTTP/1.1 200 OK",
        );
    }
}

#[test]
fn a_relay_answers_many_clients_at_once_as_on_openjdk() {
    // A hundred clients take minutes on a small machine when every allocation collects.
    let (group, expected) = if under_gc_stress() {
        ("few", "19 second of two: HTTP/1.1 200 OK")
    } else {
        ("many", "99 second of two: HTTP/1.1 200 OK")
    };
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(main, group, &[], expected);
    }
}

#[test]
fn a_relay_serves_on_beside_clients_that_leave_early_as_on_openjdk() {
    // A client can be gone before the relay accepts it, and the relay says so if it gets it at all.
    let gets_the_gone = platform::on_linux(
        "needs a macOS expectation: `accept` passes over a connection that was reset while it \
         waited, which OpenJDK returns",
    );
    let compared = |exchange: &Exchange| {
        let mut compared = exchange.clone();
        if !gets_the_gone {
            let output = String::from_utf8_lossy(&compared.relay.stdout).into_owned();
            let kept = output.lines().filter(|&line| line != "client gone");
            compared.relay.stdout = kept.collect::<Vec<_>>().join("\n").into_bytes();
        }
        compared
    };
    for main in [BLOCKING, VIRTUAL] {
        let expected = "after they left: HTTP/1.1 200 OK";
        // Leave time for scheduling and collection while these clients depart.
        assert_relay_parity_of(
            main,
            "early",
            &["--wait", "600000", "--head", "600000", "--body", "600000"],
            expected,
            compared,
        );
    }
}

#[test]
fn a_relay_answers_a_client_that_sends_slowly_as_on_openjdk() {
    assert_relay_parity(BLOCKING, "slow", &[], "after 9: HTTP/1.1 200 OK");
    assert_relay_parity(VIRTUAL, "slow-beside", &[], "beside 9: HTTP/1.1 200 OK");
}

#[test]
fn a_relay_answers_while_a_request_waits_for_its_upstream_as_on_openjdk() {
    assert_relay_parity(
        VIRTUAL,
        "stuck-beside",
        &["--wait", "60000"],
        "held: HTTP/1.1 200 OK",
    );
    assert_relay_parity(
        BLOCKING,
        "stuck",
        &["--wait", "3000"],
        "behind 4: HTTP/1.1 200 OK",
    );
}

#[test]
fn a_relay_drops_a_client_that_takes_no_answer_as_on_openjdk() {
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(
            main,
            "unread",
            &["--idle", "1000"],
            "the unread answer was cut short",
        );
    }
}

#[test]
fn a_relay_ends_on_a_stop_signal_while_requests_run_as_on_openjdk() {
    // The blocking relay never gets to the other two, so their ends are resets.
    for (main, group, other) in [
        (BLOCKING, "signal", ": java.net.SocketException"),
        (VIRTUAL, "signal-beside", " rest: \n"),
    ] {
        assert_builds_agree(main, group, &[], signalled_exchange, |name, ours, jvm| {
            let Some(jvm) = jvm else {
                for end in [
                    "busy rest: \n",
                    &format!("half{other}"),
                    &format!("idle{other}"),
                ] {
                    assert!(ours.client.contains(end), "{end}: {}", ours.client);
                }
                return;
            };
            assert_same_exchange(name, &ordered(ours), &ordered(jvm));
        });
    }
}

#[test]
fn a_relay_with_a_shutdown_hook_ends_its_requests_on_a_stop_signal_as_on_openjdk() {
    assert_builds_agree(
        DRAINING,
        "drain",
        &["--wait", "2000"],
        signalled_exchange,
        |name, ours, jvm| {
            let Some(jvm) = jvm else {
                let expected = "finished after the signal: HTTP/1.1 200 OK";
                assert!(ours.client.contains(expected), "{}", ours.client);
                assert!(ours.client.contains("refused\n"), "{}", ours.client);
                let relay = String::from_utf8_lossy(&ours.relay.stdout);
                assert!(relay.contains("drained true\n"), "{relay}");
                return;
            };
            assert_same_exchange(name, &ordered(ours), &ordered(jvm));
        },
    );
}

/// The table in `relay.Walk`: method, body form and how the connection ends for what a relay
/// accepts, one case for each reason it refuses a request and for each way upstream's reply ends,
/// and every control character and blank in every part of a request and of a reply.
#[test]
fn a_relay_treats_every_case_of_the_table_as_on_openjdk() {
    // With a collection at every allocation a relay on a small machine takes seconds to read what
    // upstream has sent.
    let wait = if under_gc_stress() { "10000" } else { "1500" };
    // Each case takes a port, and another for its request to the upstream.
    let table = if platform::PORTS_RUN_OUT {
        "small-table"
    } else {
        "table"
    };
    // The groups differ in their limits or their upstream, and all run at once.
    let groups: [(&str, &[&str], &str); 3] = [
        (
            table,
            &["--wait", wait],
            "GET /stall, next: HTTP/1.1 200 OK",
        ),
        // Only these wait for the idle limit, which is short for them.
        (
            "silent",
            &["--idle", "200"],
            "waiting for 100: HTTP/1.1 408 Request Timeout",
        ),
        (
            "deaf",
            &["--wait", "1500"],
            "not read 1: HTTP/1.1 504 Gateway Timeout",
        ),
    ];
    thread::scope(|scope| {
        for main in [BLOCKING, VIRTUAL] {
            for (group, options, expected) in groups {
                spawn_in_test(scope, move || {
                    assert_relay_parity(main, group, options, expected);
                });
            }
        }
    });
}

#[test]
fn a_relay_gives_up_peers_that_send_a_byte_at_a_time_as_on_openjdk() {
    let options = [
        "--idle", "2000", "--wait", "1000", "--head", "1000", "--body", "1500", "--drain", "1000",
    ];
    for main in [BLOCKING, VIRTUAL] {
        assert_relay_parity(main, "trickle", &options, "after them: HTTP/1.1 200 OK");
    }
}

#[test]
fn a_relay_at_its_connection_limit_serves_the_next_client_later_as_on_openjdk() {
    assert_relay_parity(
        VIRTUAL,
        "limit",
        &["--connections", "2"],
        "the third: HTTP/1.1 200 OK",
    );
}

/// `relay.FlakyRelay` is both relays on a socket whose first three accepts fail.
#[test]
fn a_relay_accepts_again_after_a_failed_accept_as_on_openjdk() {
    for main in ["FlakyRelay", "FlakyRelay$Blocking"] {
        assert_builds_agree(main, "once", &[], exchange, |name, ours, jvm| {
            let relay = String::from_utf8_lossy(&ours.relay.stdout);
            assert_eq!(
                relay.matches("accept failed\n").count(),
                3,
                "{name}: {relay}"
            );
            assert!(!relay.contains("without a pause"), "{name}: {relay}");
            let expected = "once: HTTP/1.1 200 OK";
            assert!(ours.client.contains(expected), "{name}: {}", ours.client);
            if let Some(jvm) = jvm {
                assert_same_exchange(name, &ordered(ours), &ordered(jvm));
            }
        });
    }
}

/// `relay.SendRace`: a write and its time limit that end together agree on the socket.
#[test]
fn a_relay_write_and_its_time_limit_agree_on_the_socket_as_on_openjdk() {
    let programs = programs();
    let expected = "every write and its socket agree\n";
    let jvm = jvm_relay(&programs, "SendRace", &[])
        .limit(HELPER_LIMIT)
        .output()
        .expect("run on the JVM");
    assert!(jvm.status.success(), "{jvm:?}");
    assert_eq!(String::from_utf8_lossy(&jvm.stdout), expected);
    for (label, opt) in [
        ("unoptimized", OptConfig::disabled()),
        ("optimized", OptConfig::all_enabled()),
    ] {
        let dir = TempDir::new().expect("scratch dir");
        let exe = dir.path().join("race");
        compile_program_to_executable_with_opts(
            &programs.binaries,
            "relay/SendRace",
            runtime_staticlib(),
            &exe,
            opt,
        )
        .unwrap_or_else(|e| panic!("{label} compilation failed: {e}"));
        let ours = our_relay(Build::Native(&exe), "SendRace", &[]).test_output(label);
        assert!(ours.status.success(), "{label}: {ours:?}");
        assert_eq!(String::from_utf8_lossy(&ours.stdout), expected, "{label}");
    }
}

/// The clients fail when an answer is lost, so that the success of the tests above means
/// something: each way of losing one against the clients with threads, and every other group that
/// expects an answer against one.
#[test]
fn the_relay_clients_fail_when_answers_are_lost() {
    let programs = programs();
    let mut cases = Vec::new();
    for loss in [
        "closed",
        "cut-head",
        "cut-body",
        "status",
        "empty",
        "bad-length",
    ] {
        cases.extend([("many", loss), ("crowd", loss)]);
    }
    for group in [
        "requests",
        "upstream",
        "absent",
        "idle",
        "leaving",
        "early",
        "slow",
        "slow-beside",
        "stuck",
        "stuck-beside",
        "unread",
        "trickle",
        "limit",
        "once",
        "table",
        "silent",
        "deaf",
        "signal-beside",
        "drain",
    ] {
        cases.push((group, "closed"));
    }
    for (group, loss) in cases {
        let dir = TempDir::new().expect("scratch dir");
        let port_file = dir.path().join("port");
        // All connections lose, or for the crowd all but the first of the silent ones.
        let (from, to) = if group == "crowd" {
            ("2", "8")
        } else {
            ("1", "100000")
        };
        let mut java = oracle::java();
        java.arg("-cp")
            .arg(programs.classes.path())
            .arg("relay.Dropper")
            .arg(&port_file)
            .args([from, to, loss])
            .stdin(Stdio::null());
        let _dropper = Stub(Some(java.spawn().expect("start the dropper")));
        let port = ready_line(&port_file, || false, group);
        let mut java = client(&programs, &port, group);
        if group == "crowd" {
            fs::write(dir.path().join("idle-go"), "").expect("let the client go on");
            java.arg(dir.path()).args(["8", "3", "false"]);
        }
        let client = java.limit(HELPER_LIMIT).output().expect("run the client");
        assert!(
            !client.status.success(),
            "{group} passed with answers lost ({loss})\n{}",
            String::from_utf8_lossy(&client.stdout)
        );
    }
}

/// The peak resident memory, in KiB, of the process that was given `argument`.
fn peak_kib(argument: &str) -> u64 {
    platform::processes()
        .into_iter()
        .filter(|&(pid, _)| {
            platform::arguments(pid)
                .is_some_and(|all| all.iter().any(|one| one == argument.as_bytes()))
        })
        // A process that has ended since it was listed is not the relay.
        .filter_map(|(pid, _)| platform::memory_peaks(pid))
        .map(|(resident, _)| resident)
        .max()
        .expect("the relay is running")
}

/// Holds `silent` connections that say nothing and `kept` that have been answered, and returns the
/// exchange with the relay's peak memory in KiB while they are open.
fn crowd(
    programs: &Programs,
    build: Build<'_>,
    name: &str,
    silent: u32,
    kept: u32,
) -> (Exchange, u64) {
    let around = around(programs, name, "crowd", &["--idle", "600000"]);
    let port_file = around.port_file.to_str().expect("a UTF-8 path");
    let dir = around.dir.path();
    let (client, relay, peak) = thread::scope(|scope| {
        let relay = scope.spawn(|| match build {
            Build::Jvm => jvm_relay(programs, VIRTUAL, &around.arguments)
                .limit(HELPER_LIMIT)
                .output()
                .expect("run the relay on the JVM"),
            // Every waiting thread reserves a stack of address space, more than the default
            // limit of a test program holds.
            Build::Native(_) | Build::Jit(_) => {
                let mut relay = our_relay(build, VIRTUAL, &around.arguments);
                let limits = RunLimits {
                    address_space_mib: CROWD_ADDRESS_SPACE_MIB,
                    ..RunLimits::for_command(&relay)
                };
                test_program::run_with_limits(&mut relay, name, Stdio::null(), limits)
                    .unwrap_or_else(|limit| panic!("{limit}"))
            }
        });
        let port = ready_line(&around.port_file, || relay.is_finished(), name);
        let client = scope.spawn(move || {
            let mut java = client(programs, &port, "crowd");
            java.arg(dir).arg(silent.to_string()).arg(kept.to_string());
            java.arg(platform::QUEUE_RESETS.to_string());
            java.limit(HELPER_LIMIT).output().expect("run the client")
        });
        let open = around.dir.path().join("idle-open");
        let deadline = Instant::now() + HELPER_LIMIT;
        while !open.exists() && !client.is_finished() {
            assert!(Instant::now() < deadline, "{name}: never all open");
            thread::sleep(Duration::from_millis(5));
        }
        let peak = open.exists().then(|| peak_kib(port_file));
        fs::write(around.dir.path().join("idle-go"), "").expect("let the client go on");
        (join_rethrowing(client), join_rethrowing(relay), peak)
    });
    assert!(
        client.status.success(),
        "{name}: the client failed\n{}{}\n--- relay ---\n{}",
        String::from_utf8_lossy(&client.stdout),
        String::from_utf8_lossy(&client.stderr),
        String::from_utf8_lossy(&relay.stderr),
    );
    let exchange = Exchange {
        client: String::from_utf8(client.stdout).expect("UTF-8 transcript"),
        upstream: String::new(),
        relay,
    };
    (exchange, peak.expect("the client opened them all"))
}

/// Open files a process of the crowd has besides its connections.
const SPARE_FILES: u64 = 64;

/// The address space the compiled relay is given, except under AddressSanitizer, which has no such
/// limit: every waiting thread reserves a stack of it.
const CROWD_ADDRESS_SPACE_MIB: u64 = 16 << 10;

/// The hard limits on open files and on address space, in bytes, of a process started here. The
/// JVM and a compiled program both raise their own limit on open files to it.
fn hard_limits() -> (u64, u64) {
    let none = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    let (mut files, mut space) = (none, none);
    // SAFETY: Each call writes one live `rlimit`.
    let status = unsafe {
        libc::getrlimit(libc::RLIMIT_NOFILE, &mut files)
            | libc::getrlimit(libc::RLIMIT_AS, &mut space)
    };
    assert_eq!(status, 0, "read the resource limits");
    (files.rlim_max, space.rlim_max)
}

/// The most a compiled relay may hold for each idle connection, above a fixed 32 MiB. It isn't
/// checked under AddressSanitizer, whose own memory counts as the program's.
const KIB_PER_IDLE_CONNECTION: u64 = 64;

#[test]
fn a_relay_holds_thousands_of_idle_connections_in_bounded_memory() {
    // A collection on every allocation looks at every waiting thread.
    let (silent, kept): (u32, u32) = if std::env::var_os("JRT_GC_STRESS").is_some() {
        (60, 20)
    } else if platform::PORTS_RUN_OUT {
        // Each connection takes a port, and so does its request to the upstream.
        (500, 65)
    } else if under_asan() {
        // As many as stay within the memory limit of a test program with the sanitizer's part.
        (1000, 125)
    } else {
        (4000, 500)
    };
    // The relay holds a file for each connection and one more for the upstream of each that has
    // asked: at most ten for each of `kept`, with eight silent ones beside it.
    let (files, address_space) = hard_limits();
    if address_space < CROWD_ADDRESS_SPACE_MIB << 20 {
        eprintln!(
            "SKIP: the crowd needs {CROWD_ADDRESS_SPACE_MIB} MiB of address space, and the hard \
             limit is {} MiB",
            address_space >> 20
        );
        return;
    }
    let fitting = u32::try_from(files.saturating_sub(SPARE_FILES) / 10).unwrap_or(u32::MAX);
    let kept = kept.min(fitting);
    let silent = silent.min(8 * kept);
    if kept == 0 {
        eprintln!("SKIP: the crowd needs more open files than the hard limit of {files} allows");
        return;
    }
    let programs = programs();
    let (jvm, jvm_peak) = crowd(&programs, Build::Jvm, "crowd on the JVM", silent, kept);
    let expected = format!("open {}, answered {kept}", silent + kept);
    assert!(jvm.client.contains(&expected), "{}", jvm.client);
    let all = format!("all {} answered", silent + kept);
    assert!(jvm.client.contains(&all), "{}", jvm.client);
    for (label, opt) in [
        ("unoptimized", OptConfig::disabled()),
        ("optimized", OptConfig::all_enabled()),
    ] {
        let dir = TempDir::new().expect("scratch dir");
        let exe = dir.path().join("relay");
        compile_program_to_executable_with_opts(
            &programs.binaries,
            &format!("relay/{VIRTUAL}"),
            runtime_staticlib(),
            &exe,
            opt,
        )
        .unwrap_or_else(|e| panic!("{label} compilation of the relay failed: {e}"));
        let name = format!("crowd {label}");
        let (ours, peak) = crowd(&programs, Build::Native(&exe), &name, silent, kept);
        assert_same_exchange(&name, &ordered(&ours), &ordered(&jvm));
        println!("{name}: peak {peak} KiB, on the JVM {jvm_peak} KiB");
        let bound = (32 << 10) + u64::from(silent + kept) * KIB_PER_IDLE_CONNECTION;
        assert!(
            under_asan() || peak < bound,
            "{name}: peak {peak} KiB, bound {bound} KiB"
        );
    }
}
