#!/usr/bin/env python3
"""Run every runnable corpus program on OpenJDK and as a native binary, and compare the two.

For each entry in a unit's `runs` in tests/corpus/manifest.toml this:
  1. compiles the program from its main class with `javac -proc:none`, on the host;
  2. runs it twice on the JVM inside the sandbox container;
  3. checks the methods reachable from the main class with `brolgac --check --main`, and
     compiles the program with `brolgac`, on the host;
  4. runs the native binary twice inside the sandbox container;
  5. compares stdout and the exit code;
  6. for each of the run's `modes`, builds or runs it that way once more, inside the container,
     and compares again: unopt (Java optimizer off), jit (`brolgac --run`, with the compiler and
     library mounted read-only) and gc-stress (JRT_GC_STRESS=1, with `stress_args` if given).

Third-party code, as Java or as a native binary, runs only inside the container, with no network,
a read-only root, no capabilities, no new privileges, pid and memory limits, user 65534, and the
program mounted read-only. Each container run has a wall-clock timeout.

The exit status of every run is written beside its output, in <side>-<run>.status. A container
that does not start is tried once more. If it fails again the program's outcome is
`container-fail`, and nothing from it is compared. A run that prints more than the limit on one
stream is killed, and the outcome is `output-limit`. For a native run that differs from the JVM's,
what Docker's own log holds is saved in <side>-<run>.logs.stdout and .logs.stderr.

usage: corpus_run.py --out DIR [--cache DIR] [--only NAME ...] [--jobs N]
                     [--brolgac BIN --runtime LIB [--stdlib DIR]] [--perf]

Without --brolgac it builds the compiler from this checkout, and without --stdlib the compiler
builds the library. A release compiler cannot, so it takes the library it shipped with:
  --brolgac PREFIX/bin/brolgac --runtime PREFIX/lib/brolgac/libbrolga_rt.a
  --stdlib PREFIX/lib/brolgac/stdlib

DIR must not exist yet. Two runs over the same inputs give byte-identical summaries.
Output:
  DIR/summary.md, DIR/summary.json   one outcome per program
  DIR/work/<source>/<run>/           classes, logs, outputs, exit statuses and the native binary
  DIR/perf.md, DIR/perf.json         with --perf: performance findings counted by kind across
                                     every program that compiles. The summaries do not change.
"""

import argparse
import concurrent.futures
import contextlib
import faulthandler
import io
import itertools
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from collections import Counter

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402

REPO = corpus_lib.REPO

# ubuntu:26.04, pulled 2026-12-03. Same glibc as the build host, so native binaries run unchanged.
IMAGE = "ubuntu@sha256:a8417def3fc37c2d8cf513fe69ef871d415a45a27847779fae461c5047710edd"
RUN_TIMEOUT_SECONDS = 60
COMPILE_TIMEOUT_SECONDS = 600
SANDBOX_MEMORY = "2g"
SANDBOX_PIDS = "256"
SANDBOX_CPUS = "2"
SANDBOX_TMPFS = "64m"
DOCKER = "docker"
# The start time Docker records for a container that never started.
NEVER_STARTED = "0001-01-01T00:00:00Z"
START_ATTEMPTS = 2
# The most of one stream that is held. Corpus programs print far less.
OUTPUT_LIMIT = 16 << 20
DETAIL_WIDTH = 160

EXIT_UNSUPPORTED = corpus_lib.EXIT_UNSUPPORTED

OUTCOMES = [
    "pass",
    "javac-fail",
    "jvm-fail",
    "compile-gap",
    "compiler-crash",
    "run-mismatch",
    "run-crash",
    "timeout",
    "output-limit",
    "container-fail",
]
BUG_OUTCOMES = {"compiler-crash", "run-mismatch", "run-crash", "output-limit"}
RUN_JAVAC_FLAGS = [f for f in corpus_lib.JAVAC_FLAGS if f != "-implicit:none"] + ["-implicit:class"]
PACKAGE_RE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.MULTILINE)
THREAD_ID_RE = re.compile(r"thread '([^']*)' \(\d+\)")
ADDRESS_RE = re.compile(r"0x[0-9a-fA-F]{6,}")
_container_ids = itertools.count()
# Every container carries this label, so whoever started the run can remove what a stopped run
# left. verify.py sets its own run's name; a run started by hand is named after this process.
CONTAINER_OWNER = os.environ.get("BROLGAC_CONTAINER_OWNER") or f"corpus-run-{os.getpid()}"


# ---------------------------------------------------------------------------------------------
# Sandbox


class Execution:
    def __init__(self, exit_code, stdout, stderr, timed_out, oom_killed=False, overflowed=False):
        self.exit_code = exit_code
        self.stdout = stdout
        self.stderr = stderr
        self.timed_out = timed_out
        self.oom_killed = oom_killed
        # Set when a stream passed OUTPUT_LIMIT, so stdout or stderr is cut short.
        self.overflowed = overflowed
        # The `docker logs` result for a run that differed from the one it was checked against.
        self.logs = None

    def status(self):
        if self.overflowed:
            return f"{self.exit_code} (printed more than {OUTPUT_LIMIT} bytes on one stream)"
        if self.timed_out:
            return f"{self.exit_code} (killed at the timeout)"
        if self.oom_killed:
            return f"{self.exit_code} (out of memory)"
        return str(self.exit_code)

    def same_as(self, other):
        return (self.exit_code, self.stdout) == (other.exit_code, other.stdout)


class ContainerStartError(Exception):
    """Docker did not run the program in a container, so there is no run to compare."""


def capture(cmd, timeout=None, stop=None):
    """Runs cmd and holds at most OUTPUT_LIMIT bytes of each stream it prints.

    Past that limit, or past the timeout, `stop` is called once, or else cmd is killed. Both pipes
    are read to their end all the while, because `docker kill` does not return while output
    nobody reads backs up behind the container.
    """
    proc = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    overflowed = threading.Event()

    def drain(stream, held):
        with stream:
            while chunk := stream.read1(1 << 16):
                room = OUTPUT_LIMIT - len(held)
                held += chunk[:room]
                if len(chunk) > room:
                    overflowed.set()

    stdout, stderr = bytearray(), bytearray()
    readers = [threading.Thread(target=drain, args=pair, daemon=True)
               for pair in ((proc.stdout, stdout), (proc.stderr, stderr))]
    for reader in readers:
        reader.start()
    deadline = None if timeout is None else time.monotonic() + timeout
    timed_out = False
    while proc.poll() is None:
        timed_out = not overflowed.is_set() and deadline is not None and time.monotonic() >= deadline
        if timed_out or overflowed.is_set():
            (stop or proc.kill)()
            proc.wait()
        else:
            overflowed.wait(0.01)
    for reader in readers:
        reader.join()
    return Execution(proc.returncode, bytes(stdout), bytes(stderr), timed_out, overflowed=overflowed.is_set())


def container_state(name):
    """What the Docker daemon records about a container, or None if it has no such container."""
    inspected = subprocess.run([DOCKER, "inspect", "--type", "container", "--format", "{{json .State}}", name],
                               capture_output=True)
    return json.loads(inspected.stdout) if inspected.returncode == 0 else None


def start_problem(state, exit_code, stderr):
    """Why `docker run`'s result is not the program's, or None if it is."""
    if state is None or state["StartedAt"] == NEVER_STARTED:
        reason = (state or {}).get("Error") or stderr.decode(errors="replace")
        return f"docker run exit {exit_code}: {' '.join(corpus_lib.first_lines(reason, 1))}"
    if state["Status"] != "exited" or state["ExitCode"] != exit_code:
        return f"docker run exit {exit_code}, but the container is {state['Status']} with exit {state['ExitCode']}"
    return None


def sandbox(ctx, workdir, argv, expected=None, mounts=(), env=()):
    """Runs argv in a fresh locked-down container with workdir mounted read-only at /work.
    `mounts` are more host paths mounted read-only at the same path, and `env` holds
    (name, value) pairs set in the container.

    The one writable place is a small tmpfs at /tmp, which programs that write files use. It
    holds no executables and disappears with the container.

    The container outlives `docker run` so that its state can be read, and is removed here.
    Its log is read too if the run differs from `expected`, to show output that did not reach
    the pipes. Raises ContainerStartError if it did not start.
    """
    name = f"jcl-corpus-{os.getpid()}-{next(_container_ids)}"
    cmd = [
        DOCKER, "run", "--name", name, "--init", "--log-driver", "json-file",
        "--label", f"brolgac.owner={CONTAINER_OWNER}",
        "--network", "none",
        "--read-only",
        "--cap-drop", "ALL",
        "--security-opt", "no-new-privileges",
        "--pids-limit", SANDBOX_PIDS,
        "--memory", SANDBOX_MEMORY,
        "--cpus", SANDBOX_CPUS,
        "--user", "65534:65534",
        "--tmpfs", f"/tmp:rw,noexec,nosuid,nodev,size={SANDBOX_TMPFS}",
        "-v", f"{workdir}:/work:ro",
        "-v", f"{ctx.jdk}:{ctx.jdk}:ro",
        "-v", f"{ctx.jdk_conf}:{ctx.jdk_conf}:ro",
        *(arg for path in mounts for arg in ("-v", f"{path}:{path}:ro")),
        *(arg for name, value in env for arg in ("-e", f"{name}={value}")),
        "-w", "/work",
        IMAGE, *argv,
    ]
    try:
        run = capture(cmd, RUN_TIMEOUT_SECONDS, lambda: subprocess.run([DOCKER, "kill", name], capture_output=True))
        state = container_state(name)
        problem = start_problem(state, run.exit_code, run.stderr)
        if problem is None:
            run.oom_killed = state["OOMKilled"]
            if expected is not None and not run.overflowed and not run.same_as(expected):
                run.logs = capture([DOCKER, "logs", name], RUN_TIMEOUT_SECONDS)
    finally:
        subprocess.run([DOCKER, "rm", "--force", name], capture_output=True)
    if problem is not None:
        raise ContainerStartError(problem)
    return run


def run_once(ctx, workdir, argv, status_file, expected=None, mounts=(), env=()):
    """Runs argv, in a second container if the first does not start. Every attempt's result goes
    in `status_file`."""
    log = []
    for attempt in range(1, START_ATTEMPTS + 1):
        try:
            execution = sandbox(ctx, workdir, argv, expected, mounts, env)
        except ContainerStartError as e:
            log.append(f"container did not start: {e}\n")
            status_file.write_text("".join(log))
            if attempt == START_ATTEMPTS:
                raise
            print(f"{status_file}: the container did not start: {e}", file=sys.stderr, flush=True)
        else:
            log.append(f"exit {execution.status()}\n")
            if execution.logs is not None and execution.logs.exit_code != 0:
                log.append(f"docker logs exit {execution.logs.exit_code}\n")
            status_file.write_text("".join(log))
            return execution


def run_twice(ctx, workdir, argv, label, work, expected=None):
    """Runs argv twice and keeps both outputs, so nondeterministic output is detected."""
    runs = []
    for i in (1, 2):
        execution = run_once(ctx, workdir, argv, work / f"{label}-{i}.status", expected)
        (work / f"{label}-{i}.stdout").write_bytes(execution.stdout)
        (work / f"{label}-{i}.stderr").write_bytes(execution.stderr)
        if execution.logs is not None:
            (work / f"{label}-{i}.logs.stdout").write_bytes(execution.logs.stdout)
            (work / f"{label}-{i}.logs.stderr").write_bytes(execution.logs.stderr)
        runs.append(execution)
    return runs


# ---------------------------------------------------------------------------------------------
# Building one program


def package_of(path):
    match = PACKAGE_RE.search(path.read_text(encoding="utf-8", errors="replace"))
    return match.group(1) if match else ""


class StagingError(Exception):
    """A unit whose inputs cannot be staged safely; it fails, and the other units still run."""


def copy_resources(checkout, folder, dest):
    """Copies the resource folder `folder`, relative to `checkout`, into dest. A symlink in any
    component from the checkout root down, or anywhere inside the folder, fails the unit, because
    copying would read its target, which may be any file on the host, into the sandbox."""
    if checkout.is_symlink():
        raise StagingError(f"the checkout {checkout} is a symlink")
    path = checkout
    for part in pathlib.PurePosixPath(folder).parts:
        path = path / part
        if part == ".." or path.is_symlink():
            raise StagingError(f"resource folder {folder} has a symlink or `..` component: {path}")
    links = [p for p in path.rglob("*") if p.is_symlink()]
    if links:
        raise StagingError(f"resource folder {folder} holds a symlink: {links[0]}")
    shutil.copytree(path, dest, dirs_exist_ok=True)


def stage_unit(checkout, unit, dest):
    """Copies the unit's files into dest/src, each in the folder its package declares, and the
    unit's resource folders into dest/resources."""
    for folder in unit.get("resources", []):
        copy_resources(checkout, folder, dest / "resources")
    files = corpus_lib.unit_sources(checkout, unit, dest / "renamed")
    src = dest / "src"
    for f in files:
        target = src.joinpath(*package_of(f).split(".")) / f.name if package_of(f) else src / f.name
        if target.exists():
            raise SystemExit(f"{unit['name']}: two included files map to {target.relative_to(src)}")
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(f, target)
    return src


def find_entry(main, roots):
    relative = pathlib.Path(*main.split(".")).with_suffix(".java")
    for root in roots:
        if (root / relative).is_file():
            return root / relative
    raise SystemExit(f"no source for main class {main} in {[str(r) for r in roots]}")


def count_findings(report):
    return sum(len(m["findings"]) for c in report["program_classes"] for m in c["methods"])


def first_difference(expected, actual):
    exp_lines = expected.decode("utf-8", errors="replace").split("\n")
    act_lines = actual.decode("utf-8", errors="replace").split("\n")
    for i in range(max(len(exp_lines), len(act_lines))):
        exp = exp_lines[i] if i < len(exp_lines) else "<end of output>"
        act = act_lines[i] if i < len(act_lines) else "<end of output>"
        if exp != act:
            return f"stdout line {i + 1}: expected {clip(exp)!r}, got {clip(act)!r}"
    return None


def clip(text):
    return text if len(text) <= DETAIL_WIDTH else text[:DETAIL_WIDTH] + "..."


def stderr_head(execution, scrub_paths):
    text = corpus_lib.scrub(execution.stderr.decode("utf-8", errors="replace"), scrub_paths)
    text = THREAD_ID_RE.sub(r"thread '\1'", ADDRESS_RE.sub("0x...", text))
    lines = corpus_lib.first_lines(text, 1)
    return clip(lines[0]) if lines else "no stderr"


IDENTITY_HASH = re.compile(r"([A-Za-z_$][\w$.\[;]*)@[0-9a-f]{1,16}\b")


def scrub_identity_hashes(detail):
    """Replaces the hash in Object.toString() text (`Foo@1b6d3586`), which depends on addresses
    and differs between runs, so the summary is the same for the same inputs."""
    return None if detail is None else IDENTITY_HASH.sub(r"\1@<hash>", detail)


def run_program(ctx, source, unit, run_entry):
    name, main = run_entry["name"], run_entry["main"]
    args = run_entry.get("args", [])
    expected_exit = run_entry.get("exit_code", 0)
    # `assertions = true` runs the program with assertions enabled on both sides, as `java -ea` does.
    enable_assertions = ["-ea"] if run_entry.get("assertions", False) else []
    work = ctx.out / "work" / source["name"] / name
    work.mkdir(parents=True)
    staged = ctx.staged[(source["name"], unit["name"])]
    scrub_paths = [(work, "<work>"), (staged, "<staged>"), (ctx.cache, "<cache>"), (REPO, "<repo>")]
    result = {"source": source["name"], "unit": unit["name"], "name": name, "main": main, "args": args}

    def done(outcome, detail=None, **extra):
        result.update(outcome=outcome, detail=scrub_identity_hashes(detail), **extra)
        return result

    roots = [staged] + [REPO / d for d in unit.get("drivers", [])] + [REPO / s for s in unit.get("stubs", [])]
    classes = work / "classes"
    classes.mkdir()
    cmd = [
        "javac", *RUN_JAVAC_FLAGS,
        "-sourcepath", os.pathsep.join(str(r) for r in roots),
        "-d", str(classes),
        str(find_entry(main, roots)),
        *(str(staged / f) for f in run_entry.get("sources", [])),
    ]
    if corpus_lib.cached_javac(cmd, classes, work / "javac.log") != 0:
        log = corpus_lib.scrub((work / "javac.log").read_text(), scrub_paths)
        errors = [line for line in log.splitlines() if ": error: " in line]
        return done("javac-fail", clip(errors[0]) if errors else "javac failed")
    result["classes"] = len(list(classes.rglob("*.class")))

    # Resources sit beside the classes on both class paths; staged files are outside /work.
    resources = staged.parent / "resources"
    classpath = "/work/classes"
    if resources.is_dir():
        shutil.copytree(resources, work / "resources")
        classpath += ":/work/resources"

    def container_failed(side, error):
        return done("container-fail", clip(f"{side}: {corpus_lib.scrub(str(error), scrub_paths)}"))

    try:
        jvm = run_twice(ctx, work, [str(ctx.jdk / "bin" / "java"), corpus_lib.NO_PERF_DATA, *enable_assertions,
                                    "-cp", classpath, main, *args], "jvm", work)
    except ContainerStartError as e:
        return container_failed("JVM", e)

    def over_limit(side):
        return done("output-limit", f"the {side} run printed more than {OUTPUT_LIMIT} bytes on one stream")

    if any(r.overflowed for r in jvm):
        return over_limit("JVM")
    if any(r.timed_out for r in jvm):
        return done("jvm-fail", f"the JVM run timed out after {RUN_TIMEOUT_SECONDS} s")
    if not jvm[0].same_as(jvm[1]):
        return done("jvm-fail", "the two JVM runs printed different output")
    if jvm[0].exit_code != expected_exit:
        return done("jvm-fail", f"JVM exit {jvm[0].exit_code}, expected {expected_exit}: "
                                f"{stderr_head(jvm[0], scrub_paths)}")

    entry = main.replace(".", "/")
    check_cmd = [str(ctx.brolgac), "--no-project", "--check", "--format=json", "--main", entry,
                 *(["--perf"] if ctx.perf else []), "--stdlib", str(ctx.stdlib), str(classes)]
    try:
        check = subprocess.run(check_cmd, capture_output=True, timeout=COMPILE_TIMEOUT_SECONDS)
    except subprocess.TimeoutExpired:
        return done("compiler-crash", f"--check did not finish in {COMPILE_TIMEOUT_SECONDS} s")
    (work / "check.json").write_bytes(check.stdout)
    (work / "check.stderr").write_bytes(check.stderr)
    report = corpus_lib.check_report(check)
    if report is None:
        head = stderr_head(Execution(check.returncode, b"", check.stderr, False), scrub_paths)
        return done("compiler-crash", f"--check exit {check.returncode}: {head}")
    result["check_findings"] = count_findings(report)

    binary = work / "bin"
    if resources.is_dir():
        inputs = ["-cp", f"{classes}:{work / 'resources'}", "--stdlib", str(ctx.stdlib)]
    else:
        inputs = ["--stdlib", str(ctx.stdlib), str(classes)]
    compile_cmd = [
        str(ctx.brolgac), "--no-project", *inputs, *enable_assertions,
        *(["--trap-proofs"] if ctx.trap_proofs else []),
        *(["--verify-codegen"] if ctx.verify_codegen else []),
        "--main", entry,
        "-o", str(binary), "--runtime", str(ctx.runtime),
    ]
    try:
        compiled = subprocess.run(compile_cmd, capture_output=True, timeout=COMPILE_TIMEOUT_SECONDS)
    except subprocess.TimeoutExpired:
        return done("compiler-crash", f"compilation did not finish in {COMPILE_TIMEOUT_SECONDS} s")
    (work / "compile.stderr").write_bytes(compiled.stderr)
    if compiled.returncode in (0, EXIT_UNSUPPORTED):
        # The reachable check is clean exactly when the program compiles.
        result["check_agrees"] = (result["check_findings"] == 0) == (compiled.returncode == 0)
    if compiled.returncode != 0:
        head = stderr_head(Execution(compiled.returncode, b"", compiled.stderr, False), scrub_paths)
        if compiled.returncode == EXIT_UNSUPPORTED:
            return done("compile-gap", head.removeprefix("compilation failed: unsupported construct: "))
        return done("compiler-crash", f"compile exit {compiled.returncode}: {head}")

    try:
        native = run_twice(ctx, work, ["/work/bin", *args], "native", work, expected=jvm[0])
    except ContainerStartError as e:
        return container_failed("native", e)
    if any(r.overflowed for r in native):
        return over_limit("native")
    statuses = (f"[exit status: JVM {', '.join(r.status() for r in jvm)}; "
                f"native {', '.join(r.status() for r in native)}]")
    if any(r.timed_out for r in native):
        return done("timeout", f"the native run timed out after {RUN_TIMEOUT_SECONDS} s {statuses}")
    crashed = [r for r in native if r.exit_code >= 128]
    if crashed:
        return done("run-crash", f"signal {crashed[0].exit_code - 128}: "
                                 f"{stderr_head(crashed[0], scrub_paths)} {statuses}")
    if not native[0].same_as(native[1]):
        return done("run-mismatch", f"the two native runs printed different output {statuses}")
    difference = first_difference(jvm[0].stdout, native[0].stdout)
    if difference is not None:
        return done("run-mismatch", f"{difference} {statuses}")
    if native[0].exit_code != jvm[0].exit_code:
        return done("run-mismatch", f"exit {native[0].exit_code}, expected {jvm[0].exit_code}: "
                                    f"{stderr_head(native[0], scrub_paths)} {statuses}")

    mode_inputs = ["-cp", f"/work/classes:/work/resources"] if resources.is_dir() else ["/work/classes"]
    for mode in run_entry.get("modes", []):
        failure = run_mode(ctx, work, mode, run_entry, entry, compile_cmd, mode_inputs, jvm[0],
                           [*enable_assertions, "-cp", classpath, main], scrub_paths)
        if failure is not None:
            outcome, detail = failure
            return done(outcome, f"{mode}: {detail}")
    return done("pass", **({"modes": run_entry["modes"]} if run_entry.get("modes") else {}))


def run_mode(ctx, work, mode, run_entry, entry, compile_cmd, inputs, jvm_run, jvm_args, scrub_paths):
    """Runs one more build mode of a program whose default build matched the JVM, once, and
    returns (outcome, detail) when it differs, else None. The default build ran twice, so
    output that changes between runs is already caught.

    unopt      compiled with the Java optimizer off
    jit        `brolgac --run` inside the container, with the compiler and library mounted
               read-only
    gc-stress  the default binary with a collection on every allocation, given `stress_args`
               when the run names them, against a JVM run with the same arguments
    """
    args = run_entry.get("args", [])
    mounts, env = (), ()
    if mode == "unopt":
        binary = work / "bin-unopt"
        cmd = [*compile_cmd, "--opt-java=off"]
        cmd[cmd.index("-o") + 1] = str(binary)
        try:
            compiled = subprocess.run(cmd, capture_output=True, timeout=COMPILE_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            return "compiler-crash", f"compilation did not finish in {COMPILE_TIMEOUT_SECONDS} s"
        (work / "compile-unopt.stderr").write_bytes(compiled.stderr)
        if compiled.returncode != 0:
            head = stderr_head(Execution(compiled.returncode, b"", compiled.stderr, False), scrub_paths)
            return "compiler-crash", f"compile exit {compiled.returncode}: {head}"
        argv = ["/work/bin-unopt", *args]
    elif mode == "jit":
        argv = [str(ctx.brolgac), "--no-project", *inputs, "--stdlib", str(ctx.stdlib),
                *(["-ea"] if run_entry.get("assertions", False) else []),
                *(["--verify-codegen"] if ctx.verify_codegen else []),
                "--main", entry, "--run", *args]
        mounts = (ctx.brolgac, ctx.stdlib)
    elif mode == "gc-stress":
        if "stress_args" in run_entry:
            args = run_entry["stress_args"]
            try:
                jvm_run = run_once(ctx, work, [str(ctx.jdk / "bin" / "java"), corpus_lib.NO_PERF_DATA, *jvm_args, *args],
                                   work / "jvm-gc-stress.status")
            except ContainerStartError as e:
                return "container-fail", clip(f"JVM: {corpus_lib.scrub(str(e), scrub_paths)}")
            (work / "jvm-gc-stress.stdout").write_bytes(jvm_run.stdout)
            if jvm_run.timed_out or jvm_run.overflowed or jvm_run.exit_code != run_entry.get("exit_code", 0):
                return "jvm-fail", f"the JVM run with stress_args exited {jvm_run.status()}"
        argv = ["/work/bin", *args]
        env = (("JRT_GC_STRESS", "1"),)
    else:
        raise AssertionError(f"unknown mode {mode}")
    try:
        execution = run_once(ctx, work, argv, work / f"{mode}.status", jvm_run, mounts, env)
    except ContainerStartError as e:
        return "container-fail", clip(f"{mode}: {corpus_lib.scrub(str(e), scrub_paths)}")
    (work / f"{mode}.stdout").write_bytes(execution.stdout)
    (work / f"{mode}.stderr").write_bytes(execution.stderr)
    status = f"[exit status: JVM {jvm_run.status()}; {mode} {execution.status()}]"
    if execution.overflowed:
        return "output-limit", f"printed more than {OUTPUT_LIMIT} bytes on one stream"
    if execution.timed_out:
        return "timeout", f"timed out after {RUN_TIMEOUT_SECONDS} s {status}"
    if execution.exit_code >= 128:
        return "run-crash", f"signal {execution.exit_code - 128}: {stderr_head(execution, scrub_paths)} {status}"
    difference = first_difference(jvm_run.stdout, execution.stdout)
    if difference is not None:
        return "run-mismatch", f"{difference} {status}"
    if execution.exit_code != jvm_run.exit_code:
        return "run-mismatch", f"exit {execution.exit_code}, expected {jvm_run.exit_code}: " \
                               f"{stderr_head(execution, scrub_paths)} {status}"
    return None


# ---------------------------------------------------------------------------------------------
# Summary


def md_cell(text):
    return "" if text is None else str(text).replace("|", "\\|").replace("\n", " ")


def md_table(header, rows):
    out = ["| " + " | ".join(header) + " |", "| " + " | ".join("---" for _ in header) + " |"]
    out += ["| " + " | ".join(md_cell(c) for c in row) + " |" for row in rows]
    return "\n".join(out)


def is_bug(result):
    return result["outcome"] in BUG_OUTCOMES and result.get("check_findings") == 0


def disagrees(result):
    return result.get("check_agrees") is False


def render_markdown(ctx, sources, results, not_run):
    out = [
        "# Corpus Run Baseline",
        "",
        "Each program is compiled from its main class with `javac -proc:none`, run on OpenJDK and "
        "as a native binary from `brolgac`, and the two are compared on stdout and exit code. "
        "Both run twice inside the sandbox container, so output that changes between runs is caught. "
        "`--check` runs with `--main`, so it covers the methods reachable from the main class, which "
        "are the methods the compiler lowers.",
        "",
        f"- JDK: `{ctx.jdk_version}`",
        f"- Container image: `{IMAGE}`",
        f"- Timeout per run: {RUN_TIMEOUT_SECONDS} s",
        "",
        "## Outcomes",
        "",
    ]
    rows, totals = [], Counter()
    for s in sources:
        counts = Counter(r["outcome"] for r in results if r["source"] == s["name"])
        totals.update(counts)
        skipped = len(not_run[s["name"]])
        totals["not run"] += skipped
        rows.append([s["name"], sum(counts.values())] + [counts[o] for o in OUTCOMES] + [skipped])
    rows.append(["**total**", sum(totals[o] for o in OUTCOMES)] + [totals[o] for o in OUTCOMES]
                + [totals["not run"]])
    out.append(md_table(["Source", "Programs", *OUTCOMES, "Not run"], rows))
    out += ["", "## Failures on Programs That `--check` Calls Clean", ""]
    bugs = [r for r in results if is_bug(r)]
    if bugs:
        out.append(md_table(["Program", "Outcome", "Detail"],
                            [[f"{r['source']}/{r['name']}", r["outcome"], r["detail"]] for r in bugs]))
    else:
        out.append("None.")
    out += ["", "## Programs Where `--check` and Compilation Disagree", ""]
    mismatched = [r for r in results if disagrees(r)]
    if mismatched:
        out.append(md_table(["Program", "Check findings", "Outcome", "Detail"],
                            [[f"{r['source']}/{r['name']}", r["check_findings"], r["outcome"], r["detail"]]
                             for r in mismatched]))
    else:
        out.append("None.")
    for s in sources:
        mine = [r for r in results if r["source"] == s["name"]]
        if not mine and not not_run[s["name"]]:
            continue
        out += ["", f"## {s['name']}", ""]
        if mine:
            columns = ["Program", "Outcome", "Check findings", "Detail"]
            cells = [[r["name"], r["outcome"], r.get("check_findings", ""), r["detail"]] for r in mine]
            if any(r.get("modes") for r in mine):
                # Only a run that passed in every mode it asked for carries its modes.
                columns.insert(2, "Modes passed")
                for row, r in zip(cells, mine):
                    row.insert(2, ", ".join(["opt", *r.get("modes", [])]) if r["outcome"] == "pass" else "")
            out.append(md_table(columns, cells))
        if not_run[s["name"]]:
            out += ["", "Not run:", ""]
            out += [f"- `{n['name']}`: {n['reason']}" for n in not_run[s["name"]]]
    return "\n".join(out).rstrip() + "\n"


# ---------------------------------------------------------------------------------------------


class Context:
    pass


def summarize_performance(results, out):
    """Counts the performance findings of every program whose check analyzed it, by kind.

    Program sites are in the program's own classes. Library sites are in the standard library,
    which every program shares, so a library site counts once for each program that reaches it.
    """
    rows = {}
    programs = []
    for r in sorted(results, key=lambda r: (r["source"], r["name"])):
        check_json = out / "work" / r["source"] / r["name"] / "check.json"
        if not check_json.is_file() or not check_json.stat().st_size:
            continue
        perf = json.loads(check_json.read_text()).get("performance")
        if perf is None or perf["status"] != "analyzed":
            continue
        programs.append(f"{r['source']}/{r['name']}")
        for f in perf["program_findings"]:
            row = rows.setdefault((f["category"], f["kind"]), {"programs": set(), "program": 0, "library": 0})
            row["programs"].add(programs[-1])
            row["program"] += 1
        for c in perf["library_summary"]:
            row = rows.setdefault((c["category"], c["kind"]), {"programs": set(), "program": 0, "library": 0})
            row["library"] += c["sites"]
    ranked = sorted(rows.items(), key=lambda kv: (kv[0][0] != "Unoptimized", -kv[1]["program"] - kv[1]["library"], kv[0]))
    table = [{"category": cat, "kind": kind, "programs_with_sites": len(v["programs"]),
              "program_sites": v["program"], "library_sites": v["library"]} for (cat, kind), v in ranked]
    (out / "perf.json").write_text(json.dumps({"programs": programs, "kinds": table}, indent=2, sort_keys=True) + "\n")
    lines = [
        "# Performance findings across the corpus",
        "",
        f"`brolgac --check --perf` over the {len(programs)} programs that compile. Program sites are in a program's own "
        "classes. Library sites are in the standard library and count once per program that reaches them. The "
        "`Unoptimized` rows rank this compiler's own optimization work.",
        "",
        "| Category | Kind | Programs with sites | Program sites | Library sites |",
        "| --- | --- | --- | --- | --- |",
    ]
    lines += [f"| {t['category']} | {t['kind']} | {t['programs_with_sites']} | {t['program_sites']} | {t['library_sites']} |"
              for t in table]
    (out / "perf.md").write_text("\n".join(lines) + "\n")
    print(f"wrote {out / 'perf.md'}")


# Stands in for `docker` in the selftest. Each `run` takes the next step of plan.json. Like the
# daemon, `kill` returns only once the container has stopped, and a printer that has not stopped
# cannot until what it has in flight is read.
FAKE_DOCKER = """
import json, os, pathlib, signal, sys, time

folder = pathlib.Path(__file__).parent
command, name = sys.argv[1], sys.argv[-1]


def record(name, status, exit_code, started="2000-01-01T00:00:00Z", error=""):
    state = {"Status": status, "ExitCode": exit_code, "StartedAt": started, "Error": error, "OOMKilled": False}
    (folder / f"{name}.state").write_text(json.dumps(state))


if command == "run":
    name = sys.argv[sys.argv.index("--name") + 1]
    with open(folder / "env.txt", "a") as env:
        env.writelines(sys.argv[i + 1] + "\\n" for i, a in enumerate(sys.argv) if a == "-e")
    plan = json.loads((folder / "plan.json").read_text())
    step = plan.pop(0)
    (folder / "plan.json").write_text(json.dumps(plan))
    if "start_error" in step:
        record(name, "created", 128, "0001-01-01T00:00:00Z", step["start_error"])
        sys.exit(step.get("exit", 125))

    def write(data):
        while data:
            data = data[os.write(1, data):]

    def killed(*_):
        if step.get("endless"):
            write(b"a" * (1 << 20))
        record(name, "exited", 137)
        os._exit(137)

    signal.signal(signal.SIGTERM, killed)
    (folder / f"{name}.pid").write_text(str(os.getpid()))
    output = step.get("stdout", "") + "a" * step.get("bytes", 0)
    (folder / f"{name}.log").write_text(step.get("logged", output))
    write(output.encode())
    while step.get("endless"):
        write(b"a" * (1 << 16))
        time.sleep(0.001)
    time.sleep(step.get("sleep", 0))
    # A kill that arrives while this process ends must not change the status that is on record.
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
    record(name, "exited", step.get("exit", 0))
    sys.exit(step.get("exit", 0))
elif command == "inspect":
    state = folder / f"{name}.state"
    if not state.is_file():
        sys.exit(1)
    print(state.read_text())
elif command == "logs":
    print((folder / f"{name}.log").read_text(), end="")
elif command == "kill":
    try:
        os.kill(int((folder / f"{name}.pid").read_text()), signal.SIGTERM)
    except ProcessLookupError:
        pass
    deadline = time.monotonic() + 60
    while not (folder / f"{name}.state").is_file() and time.monotonic() < deadline:
        time.sleep(0.01)
elif command == "rm":
    for kind in ("state", "log", "pid"):
        (folder / f"{name}.{kind}").unlink(missing_ok=True)
"""


def selftest_runs(tmp):
    """Checks, against a stand-in for docker, that every run's exit status is written and reaches
    the detail line, that a container which does not start is retried once and not compared, that
    Docker's log is saved for a native run that differs, and that output is bounded."""
    global DOCKER, RUN_TIMEOUT_SECONDS, OUTPUT_LIMIT
    fake = tmp / "docker"
    fake.write_text(f"#!{sys.executable}\n{FAKE_DOCKER}")
    fake.chmod(0o755)
    staged = tmp / "staged"
    staged.mkdir()
    (staged / "Main.java").write_text("")
    brolgac = tmp / "brolgac"
    brolgac.write_text(f"""#!{sys.executable}\nimport sys\nif "--check" in sys.argv: print('{{"program_classes": []}}')\n""")
    brolgac.chmod(0o755)
    ctx = Context()
    ctx.out, ctx.cache, ctx.jdk, ctx.jdk_conf = tmp / "run", tmp / "cache", tmp / "jdk", tmp / "conf"
    ctx.brolgac, ctx.runtime, ctx.stdlib = brolgac, tmp / "rt.a", tmp / "stdlib"
    ctx.perf = ctx.trap_proofs = ctx.verify_codegen = False
    ctx.staged = {("s", "u"): staged}

    def run(name, *steps, **entry):
        (tmp / "plan.json").write_text(json.dumps(list(steps)))
        (tmp / "env.txt").write_text("")
        result = run_program(ctx, {"name": "s"}, {"name": "u"}, {"name": name, "main": "Main", **entry})
        assert json.loads((tmp / "plan.json").read_text()) == [], f"{name}: not every step ran"
        assert not list(tmp.glob("*.state")), f"{name}: a container was not removed"
        work = ctx.out / "work" / "s" / name
        return result["outcome"], result["detail"], {p.stem: p.read_text() for p in work.glob("*.status")}

    def saved_logs(name):
        return {p.name: p.read_text() for p in (ctx.out / "work" / "s" / name).glob("*.logs.stdout")}

    real = DOCKER, RUN_TIMEOUT_SECONDS, OUTPUT_LIMIT, corpus_lib.cached_javac
    DOCKER, RUN_TIMEOUT_SECONDS, OUTPUT_LIMIT = str(fake), 2, 1 << 20
    corpus_lib.cached_javac = lambda cmd, classes, log: 0
    try:
        ok = {"stdout": "1\n"}
        no_start = {"start_error": "no space left on device"}

        outcome, detail, status = run("pass", ok, ok, ok, ok)
        assert (outcome, detail) == ("pass", None), (outcome, detail)
        assert status == {f"{side}-{i}": "exit 0\n" for side in ("jvm", "native") for i in (1, 2)}, status
        assert saved_logs("pass") == {}, saved_logs("pass")

        # Nothing reaches the pipe, and Docker's log shows that the program did print.
        outcome, detail, status = run("silent", ok, ok, ok, {"logged": "1\n"})
        assert outcome == "run-mismatch" and detail.endswith("[exit status: JVM 0, 0; native 0, 0]"), detail
        assert saved_logs("silent") == {"native-2.logs.stdout": "1\n"}, saved_logs("silent")

        outcome, detail, status = run("crash", ok, ok, {"exit": 139}, ok)
        assert outcome == "run-crash" and detail.endswith("native 139, 0]"), (outcome, detail)
        assert status["native-1"] == "exit 139\n", status

        # A program may itself exit with one of docker's own statuses.
        outcome, detail, status = run("exit-125", ok, ok, {"exit": 125}, {"exit": 125})
        assert outcome == "run-mismatch" and detail.endswith("native 125, 125]"), (outcome, detail)

        outcome, detail, status = run("hang", ok, ok, {"sleep": 30}, ok)
        assert outcome == "timeout" and detail.endswith("native 137 (killed at the timeout), 0]"), detail
        assert status["native-1"] == "exit 137 (killed at the timeout)\n", status

        outcome, detail, status = run("retried", ok, ok, no_start, ok, ok)
        assert outcome == "pass", (outcome, detail)
        assert status["native-1"] == ("container did not start: docker run exit 125: no space left on device\n"
                                      "exit 0\n"), status

        for name, steps, side in [("jvm-no-start", (no_start, no_start), "JVM"),
                                  ("native-no-start", (ok, ok, no_start, {**no_start, "exit": 127}), "native")]:
            outcome, detail, status = run(name, *steps)
            assert outcome == "container-fail" and detail.startswith(f"{side}: "), (outcome, detail)
            assert "no space left on device" in detail, detail
            assert status[f"{side.lower()}-1"].count("container did not start") == 2, status
        full = {"bytes": OUTPUT_LIMIT}
        outcome, detail, status = run("at-the-limit", full, full, full, full)
        assert outcome == "pass", (outcome, detail)

        for name, steps, side in [("endless", (ok, ok, {"endless": True}, ok), "native"),
                                  ("past-the-limit", (ok, ok, ok, {"bytes": OUTPUT_LIMIT + 1}), "native"),
                                  ("jvm-endless", ({"endless": True}, ok), "JVM")]:
            outcome, detail, status = run(name, *steps)
            assert outcome == "output-limit" and detail.startswith(f"the {side} run"), (name, outcome, detail)
            held = max(p.stat().st_size for p in (ctx.out / "work" / "s" / name).glob("*.stdout"))
            assert held == OUTPUT_LIMIT, (name, held)
        assert status["jvm-1"] == f"exit 137 (printed more than {OUTPUT_LIMIT} bytes on one stream)\n", status

        # Each mode runs once after the default build's two runs.
        outcome, detail, status = run("modes", ok, ok, ok, ok, ok, ok, ok, modes=["unopt", "jit", "gc-stress"])
        assert (outcome, detail) == ("pass", None), (outcome, detail)
        assert {k: v for k, v in status.items() if "-" not in k or k == "gc-stress"} == \
            {"unopt": "exit 0\n", "jit": "exit 0\n", "gc-stress": "exit 0\n"}, status
        assert (tmp / "env.txt").read_text() == "JRT_GC_STRESS=1\n", (tmp / "env.txt").read_text()

        outcome, detail, status = run("jit-differs", ok, ok, ok, ok, {"stdout": "2\n"}, modes=["jit"])
        assert outcome == "run-mismatch" and detail.startswith("jit: "), (outcome, detail)

        # stress_args replace the arguments, so the JVM runs again with them first.
        outcome, detail, status = run("stress-args", ok, ok, ok, ok, {"stdout": "3\n"}, {"stdout": "3\n"},
                                      modes=["gc-stress"], stress_args=["4"])
        assert (outcome, detail) == ("pass", None), (outcome, detail)
        assert status["jvm-gc-stress"] == "exit 0\n", status
    finally:
        DOCKER, RUN_TIMEOUT_SECONDS, OUTPUT_LIMIT, corpus_lib.cached_javac = real


def selftest():
    """Checks that copy_resources copies plain files and refuses a symlink inside the folder or
    in any component above it, up to the checkout root, and runs selftest_runs."""
    # A runner that stops reading a printer deadlocks, so the runs have a deadline. The retries
    # they provoke are printed to standard error.
    faulthandler.dump_traceback_later(60, exit=True, file=sys.__stderr__)
    with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stderr(io.StringIO()):
        selftest_runs(pathlib.Path(tmp))
    faulthandler.cancel_dump_traceback_later()
    finished = lambda code, out: corpus_lib.check_report(subprocess.CompletedProcess([], code, out))
    assert finished(0, '{"summary": {}}') is not None
    assert finished(EXIT_UNSUPPORTED, '{"summary": {}}') is not None
    assert finished(EXIT_UNSUPPORTED, '{"outcome": "refused"}') is None
    assert finished(1, "") is None
    with tempfile.TemporaryDirectory() as tmp:
        tmp = pathlib.Path(tmp)
        checkout = tmp / "checkout"
        (checkout / "res").mkdir(parents=True)
        (checkout / "res" / "a.txt").write_text("a")
        copy_resources(checkout, "res", tmp / "out")
        assert (tmp / "out" / "a.txt").read_text() == "a"
        (tmp / "secret").mkdir()
        (tmp / "secret" / "key").write_text("host file")
        (checkout / "res" / "sub").mkdir()
        (checkout / "res" / "sub" / "link").symlink_to(tmp / "secret" / "key")
        (checkout / "up").symlink_to(tmp / "secret")
        for folder in ["res", "up", "res/../up"]:
            try:
                copy_resources(checkout, folder, tmp / "out2")
            except StagingError as e:
                assert "symlink" in str(e), e
            else:
                raise AssertionError(f"copy_resources followed a symlink through {folder}")
        assert not (tmp / "out2").exists()
    print("corpus_run selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--only", nargs="+", default=[])
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--runtime", type=pathlib.Path)
    parser.add_argument("--stdlib", type=pathlib.Path, help="the compiler's library folder; default: built by it")
    parser.add_argument("--trap-proofs", action="store_true",
                        help="compile every program with --trap-proofs, so a wrong proof aborts the "
                             "program; a release compiler trusts its proofs otherwise")
    parser.add_argument("--verify-codegen", action="store_true",
                        help="compile every program with --verify-codegen, so CLIF that Cranelift's "
                             "verifier refuses fails the compile; a release compiler does not look "
                             "otherwise")
    parser.add_argument("--perf", action="store_true",
                        help="also report performance findings, in perf.md and perf.json")
    args = parser.parse_args()

    manifest = corpus_lib.load_manifest()
    sources = [s for s in corpus_lib.select_sources(manifest, args.only)
               if any(u.get("runs") or u.get("not_run") for u in s["unit"])]
    if args.out.exists():
        raise SystemExit(f"{args.out} exists; remove it or choose another --out")
    if (args.brolgac is None) != (args.runtime is None):
        raise SystemExit("--brolgac and --runtime go together")
    if args.stdlib and not args.brolgac:
        raise SystemExit("--stdlib needs --brolgac and --runtime")

    ctx = Context()
    ctx.perf = args.perf
    ctx.trap_proofs = args.trap_proofs
    ctx.verify_codegen = args.verify_codegen
    ctx.out = args.out.resolve()
    ctx.cache = args.cache.resolve()
    for source in sources:
        if not corpus_lib.source_dir(ctx.cache, source).is_dir():
            raise SystemExit(f"{source['name']} is not fetched; run scripts/guards/corpus_fetch.py first")
        for unit in source["unit"]:
            if unit.get("runs") and (unit.get("jars") or unit.get("sourcepath")):
                raise SystemExit(f"{source['name']}/{unit['name']}: runs with jars or sourcepath are not supported")
    java = shutil.which("java")
    if java is None:
        raise SystemExit("java is not on PATH")
    ctx.jdk = pathlib.Path(java).resolve().parents[1]
    ctx.jdk_conf = (ctx.jdk / "lib" / "jvm.cfg").resolve().parent
    version = subprocess.run([str(ctx.jdk / "bin" / "java"), corpus_lib.NO_PERF_DATA, "-version"], capture_output=True, text=True)
    ctx.jdk_version = version.stderr.splitlines()[0]
    if args.brolgac:
        ctx.brolgac, ctx.runtime = args.brolgac.resolve(), args.runtime.resolve()
    else:
        release = corpus_lib.build_release(["brolgac", "brolga-rt"])
        ctx.brolgac, ctx.runtime = release / "brolgac", release / "libbrolga_rt.a"
    ctx.out.mkdir(parents=True)
    ctx.stdlib = corpus_lib.library(ctx.brolgac, args.stdlib, ctx.out)

    ctx.staged = {}
    jobs = []
    not_run = {s["name"]: [] for s in sources}
    for source in sources:
        checkout = corpus_lib.source_dir(ctx.cache, source)
        for unit in source["unit"]:
            not_run[source["name"]] += unit.get("not_run", [])
            if not unit.get("runs"):
                continue
            dest = ctx.out / "work" / source["name"] / f"unit-{unit['name']}"
            try:
                ctx.staged[(source["name"], unit["name"])] = stage_unit(checkout, unit, dest)
            except StagingError as e:
                # Reported as javac-fail: the unit's inputs never reach either compiler.
                failed = {"outcome": "javac-fail", "detail": clip(f"staging refused: {e}")}
                jobs += [(source, unit, r, failed) for r in unit["runs"]]
                continue
            jobs += [(source, unit, r, None) for r in unit["runs"]]

    def staging_failure(source, unit, run_entry, failed):
        return {"source": source["name"], "unit": unit["name"], "name": run_entry["name"],
                "main": run_entry["main"], "args": run_entry.get("args", []), **failed}

    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futures = [pool.submit(run_program, ctx, s, u, r) if failed is None
                   else pool.submit(staging_failure, s, u, r, failed)
                   for s, u, r, failed in jobs]
        results = []
        for (source, _, run_entry, _), future in zip(jobs, futures):
            result = future.result()
            print(f"{source['name']}/{run_entry['name']}: {result['outcome']}", flush=True)
            results.append(result)

    summary = {"schema_version": 1, "image": IMAGE, "jdk": ctx.jdk_version, "results": results,
               "not_run": not_run}
    (ctx.out / "summary.json").write_text(json.dumps(summary, indent=2, sort_keys=True) + "\n")
    (ctx.out / "summary.md").write_text(render_markdown(ctx, sources, results, not_run))
    print(f"wrote {ctx.out / 'summary.md'}")
    if ctx.perf:
        summarize_performance(results, ctx.out)


if __name__ == "__main__":
    main()
