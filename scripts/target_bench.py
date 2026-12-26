#!/usr/bin/env python3
"""Benchmarks shaped like the targets, on brolgac, OpenJDK and, when given, GraalVM Native Image.

Two programs in tests/benchmarks/targets:

  handler  RequestHandler, JSON requests on standard input and answers on standard output. The driver
           sends one request, waits for its answer and sends the next. Reported: the time from starting
           the process to its first answer, resident memory when the first answer and the last one have
           arrived, the heap in use after System.gc() at end of input, and the time of each later request
           as the driver sees it, pipes included. An `echo` column runs a static C program that only
           copies its input, echo.c, the same way: what starting a process and a round trip cost. It is
           a baseline only, as it sends the request back and not the handler's answer.
  frames   FrameLoop, a fixed-timestep game loop, once for each --world size. The program times each
           step itself. Reported: the median, 99.9th percentile and longest step, the number of steps
           with a collection, the longest step without one, and the heap in use after System.gc() at
           the end.

A step "with a collection" is a step after which less heap was in use than before it. That is all the
driver sees of a collection on every runtime, and it is a stand-in: a collection that frees less than
the step allocated does not show, two in one step count once, and one that falls between two steps'
timers is put on the later step or lost. So the longest step with no fall in heap use may hold a
collection, and it also holds whatever else was slow, the runtime's own work included.

Memory is in MiB (1,048,576 bytes), resident memory and heap alike.

Columns:

  brolgac       a release build at its defaults
  java          OpenJDK with default options, on one core, where it picks its own collector and heap
  java-heap     the same with -Xms and -Xmx at brolgac's peak resident memory, at least 8 MiB. That
                limits the heap alone: it is neither brolgac's heap nor an equal total of memory
  java-cores    OpenJDK with default options on every core
  native-image  the binary --ni-handler or --ni-frames names, on one core

Each configuration runs --runs times after one discarded run, taking turns in an order that varies
which one it follows, and every figure is the median of the runs with the lowest and highest beside
it. Everything but java-cores is pinned to --core, the driver too. Every run's output must be what
`java` printed, and echo's its input. A run that is incomplete in any way stops the driver, and the
results of an earlier run in --out are removed before a new one starts. JAVA_TOOL_OPTIONS,
_JAVA_OPTIONS, JDK_JAVA_OPTIONS and JRT_* variables are not passed on to a measured program.

The JVM's collector and heap come from its own log (-Xlog:gc), which also gives the pauses logged while
the program was in its loop, System.gc() left out. The collector must be Serial, G1 or Parallel, whose
pauses the driver can read. The JVM also gets -XX:-UsePerfData, which stops it writing its statistics
file.

--frame-ms paces FrameLoop's steps, with the process asleep in between. A step is timed from when it
starts, so a late wake-up is not in its time. The count of long steps keeps its fixed limit of 16.7 ms
whatever --frame-ms is. --pause-at and --pause-ms make one request or step longer, to see that it shows
up: the table then has a row for it, because the longest one hides a pause shorter than what happens
anyway. The request or step has to be a measured one, so not the first request.

usage: target_bench.py --out DIR [--program handler|frames ...] [--world MB ...] [--runs N]
                       [--requests N] [--steps N] [--frame-ms MS] [--core N] [--configs NAME ...]
                       [--pause-at N --pause-ms MS] [--brolgac PATH --runtime PATH]
                       [--ni-handler PATH] [--ni-frames PATH] [--build-only]
       target_bench.py selftest

Without --brolgac the release compiler and runtime are built first. --build-only compiles and prints
the native-image commands for the classes. Run it on a quiet machine. Output: a table per program on
standard output, DIR/results.md, and DIR/results.json with every run.
"""

import argparse
import collections
import contextlib
import dataclasses
import gc
import io
import itertools
import json
import math
import os
import pathlib
import random
import re
import select
import shutil
import signal
import statistics
import subprocess
import sys
import tempfile
import time

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402

REPO = corpus_lib.REPO
SOURCES = REPO / "tests" / "benchmarks" / "targets"
CLASSES = {"handler": "RequestHandler", "frames": "FrameLoop"}
CONFIGS = ["brolgac", "java", "java-heap", "java-cores", "native-image"]
# A step over this is counted as long, however the steps are paced.
LONG_STEP_MS = 1000 / 60
# A step past this one is not the program's first few seconds.
WARM_STEP = 600
MIN_HEAP_MIB = 8
# The collectors whose pauses the JVM's log gives in lines this driver reads.
COLLECTORS = {"Serial", "G1", "Parallel"}
# Read by the `java` launcher or its virtual machine, so a measured program does not get them.
JAVA_OPTION_VARIABLES = {"JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"}
# No program here takes this long to print its next line, a paced loop of many steps included.
READ_TIMEOUT_S = 900


# ---------------------------------------------------------------------------------------------
# Processes


def measured_env():
    """The environment of a measured program: the caller's without what would change its runtime."""
    kept = {name: value for name, value in os.environ.items()
            if name not in JAVA_OPTION_VARIABLES and not name.startswith("JRT_")}
    return {**kept, "LC_ALL": "C.UTF-8"}


class Process:
    """A child with pipes for standard input and output and a file for standard error."""

    def __init__(self, argv, cpus, stderr):
        child_in, self.stdin = os.pipe()
        self.stdout, child_out = os.pipe()
        self.stderr = stderr
        errors = os.open(stderr, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o644)
        actions = [(os.POSIX_SPAWN_DUP2, child_in, 0), (os.POSIX_SPAWN_DUP2, child_out, 1),
                   (os.POSIX_SPAWN_DUP2, errors, 2)]
        env = measured_env()
        own = os.sched_getaffinity(0)
        # The child inherits the affinity its parent has while it starts.
        os.sched_setaffinity(0, cpus)
        try:
            self.started = time.perf_counter_ns()
            # posix_spawn does not copy this process, so it costs little beside the child's exec.
            # Python ignores SIGPIPE, and a child would inherit that.
            self.pid = os.posix_spawn(argv[0], argv, env, file_actions=actions, setsigdef=[signal.SIGPIPE])
        finally:
            os.sched_setaffinity(0, own)
            for fd in (child_in, child_out, errors):
                os.close(fd)
        self.buffer = b""
        self.status = None

    def send(self, data):
        try:
            while data:
                data = data[os.write(self.stdin, data):]
        except BrokenPipeError:
            raise SystemExit(f"the program stopped reading, see {self.stderr}") from None

    def line(self):
        """The next line of standard output, or None at its end."""
        while (end := self.buffer.find(b"\n")) < 0:
            if not select.select([self.stdout], [], [], READ_TIMEOUT_S)[0]:
                raise SystemExit(f"no output in {READ_TIMEOUT_S} s, see {self.stderr}")
            chunk = os.read(self.stdout, 1 << 16)
            if not chunk:
                return None
            self.buffer += chunk
        line, self.buffer = self.buffer[:end + 1], self.buffer[end + 1:]
        return line

    def memory_mib(self):
        """Resident memory now, counted over the page tables, and its peak so far."""
        try:
            rollup = pathlib.Path(f"/proc/{self.pid}/smaps_rollup").read_text()
            status = pathlib.Path(f"/proc/{self.pid}/status").read_text()
        except OSError:
            rollup = status = ""
        now = re.search(r"^Rss:\s+(\d+) kB", rollup, re.M)
        peak = re.search(r"^VmHWM:\s+(\d+) kB", status, re.M)
        if not now or not peak:
            raise SystemExit(f"the program was gone before its memory could be read, see {self.stderr}")
        # The kernel's peak counter is approximate and can read below an exact count.
        return int(now[1]) / 1024, max(int(now[1]), int(peak[1])) / 1024

    def finish(self):
        """Closes standard input, waits, and returns what was left on standard output."""
        os.close(self.stdin)
        self.stdin = None
        rest = []
        while (line := self.line()) is not None:
            rest.append(line)
        _, status, usage = os.wait4(self.pid, 0)
        self.status = os.waitstatus_to_exitcode(status)
        self.cpu_s = usage.ru_utime + usage.ru_stime
        if self.status != 0:
            raise SystemExit(f"exit {self.status}, see {self.stderr}")
        return b"".join(rest) + self.buffer

    def close(self):
        if self.status is None:
            with contextlib.suppress(ProcessLookupError):
                os.kill(self.pid, signal.SIGKILL)
            os.waitpid(self.pid, 0)
        for fd in (self.stdin, self.stdout):
            if fd is not None:
                os.close(fd)


@contextlib.contextmanager
def running(argv, cpus, stderr):
    process = Process(argv, cpus, stderr)
    try:
        yield process
    finally:
        process.close()


@contextlib.contextmanager
def no_collector():
    """This driver's own collector off, so that it adds no pause to a request it times."""
    gc.collect()
    gc.disable()
    try:
        yield
    finally:
        gc.enable()


# ---------------------------------------------------------------------------------------------
# Figures


def percentile(values, p):
    """The nearest-rank percentile: the smallest value with at least p% of the values at or below it."""
    ordered = sorted(values)
    return ordered[max(0, math.ceil(p * len(ordered) / 100 - 1e-9) - 1)]


def requests(count):
    """The request lines, the same every time."""
    rng = random.Random(156)
    notes = ["", "leave at the door", "gift — café \"x\" \\ é", "ring twice\nthen wait"]
    lines = []
    for number in range(1, count + 1):
        customer = f"c{rng.randrange(200)}"
        roll = rng.random()
        if roll < 0.7:
            items = [{"sku": f"p{rng.randrange(2000)}", "qty": rng.randrange(1, 9)}
                     for _ in range(rng.randrange(1, 9))]
            if rng.random() < 0.01:
                items.append({"sku": "gone", "qty": 1})
            request = {"id": number, "op": "order", "customer": customer, "items": items,
                       "note": rng.choice(notes)}
        elif roll < 0.9:
            request = {"id": number, "op": "history", "customer": customer}
        else:
            request = {"id": number, "op": "search", "category": rng.choice(["home", "garden", "kitchen", "tools"]),
                       "text": rng.choice(["red", "lamp", "rope 1", "folding", "7"])}
        lines.append((json.dumps(request, ensure_ascii=False, separators=(",", ":")) + "\n").encode())
    return lines


def program_figures(stderr, shape):
    """The lines a program wrote to standard error. `shape` gives each line's name and how many numbers
    follow it: every name but `step` comes exactly once, and no other line is allowed. Returns the
    numbers by name, and those of the `step` lines in order."""
    text = stderr.read_text(errors="replace")
    once, steps = {}, []
    if text and not text.endswith("\n"):
        raise SystemExit(f"standard error breaks off inside a line, see {stderr}")
    for line in text.splitlines():
        name, *values = line.split(" ")
        if name not in shape:
            raise SystemExit(f"unexpected line on standard error: {line[:200]!r}, see {stderr}")
        if len(values) != shape[name] or not all(re.fullmatch(r"[0-9]+", v) for v in values):
            raise SystemExit(f"invalid value on standard error: {line[:200]!r}, see {stderr}")
        numbers = [int(v) for v in values]
        if name == "step":
            steps.append(numbers)
        elif name in once:
            raise SystemExit(f"repeated `{name}` line on standard error, see {stderr}")
        else:
            once[name] = numbers
    if missing := sorted(shape.keys() - once.keys() - {"step"}):
        raise SystemExit(f"missing `{'`, `'.join(missing)}` on standard error, see {stderr}")
    if once["loop"][1] < once["loop"][0]:
        raise SystemExit(f"invalid value: the loop ends before it starts, see {stderr}")
    return once, steps


def handler_run(argv, cpus, stderr, lines, echo):
    """One run of the handler, or of echo: its figures, its answers, each later request's time, and the
    clock at both ends of its loop."""
    took, answers = [], []

    def answered(answer):
        if answer is None:
            raise SystemExit(f"the program stopped answering after {len(answers)} of {len(lines)} requests, "
                             f"see {stderr}")
        answers.append(answer)

    with no_collector(), running(argv, cpus, stderr) as process:
        process.send(lines[0])
        answer = process.line()
        first = time.perf_counter_ns() - process.started
        answered(answer)
        rss_first, peak_first = process.memory_mib()
        for line in lines[1:]:
            start = time.perf_counter_ns()
            process.send(line)
            answer = process.line()
            took.append(time.perf_counter_ns() - start)
            answered(answer)
        rss_last, peak_last = process.memory_mib()
        rest = process.finish()
    if rest:
        raise SystemExit(f"{len(rest)} bytes on standard output after the last of {len(lines)} answers: "
                         f"{rest[:100]!r}")
    output = b"".join(answers)
    live, loop = None, None
    if echo:
        if output != b"".join(lines):
            raise SystemExit("the output is not the input")
    else:
        once, _ = program_figures(stderr, {"live": 1, "customers": 1, "loop": 2})
        live, loop = once["live"][0] / (1 << 20), tuple(once["loop"])
    figures = {
        "first_ms": first / 1e6,
        "rss_first_mib": rss_first,
        "rss_last_mib": rss_last,
        "peak_mib": max(peak_first, peak_last),
        "median_us": percentile(took, 50) / 1e3,
        "p999_us": percentile(took, 99.9) / 1e3,
        "longest_ms": max(took) / 1e6,
        # Request numbers count from 1, and the first request is timed as the first answer.
        "longest_at": took.index(max(took)) + 2,
        "live_mib": live,
        "cpu_s": process.cpu_s,
    }
    return figures, output, took, loop


def frame_figures(stderr, steps):
    """The figures FrameLoop wrote to standard error, for a run of `steps` steps."""
    one, timed = program_figures(stderr, {"load": 1, "before": 1, "step": 2, "live": 1, "loop": 2})
    if len(timed) != steps:
        raise SystemExit(f"{len(timed)} steps timed, {steps} asked for, see {stderr}")
    took = [t for t, _ in timed]
    used = [u for _, u in timed]
    fell = [after < before for before, after in zip([one["before"][0], *used], used)]
    no_fall = [t for t, f in zip(took, fell) if not f]
    warm = took[WARM_STEP:]
    return {
        "load_ms": one["load"][0] / 1e6,
        "median_ms": percentile(took, 50) / 1e6,
        "p999_ms": percentile(took, 99.9) / 1e6,
        "longest_ms": max(took) / 1e6,
        "longest_at": took.index(max(took)) + 1,
        "longest_warm_ms": max(warm) / 1e6 if warm else None,
        "longest_no_fall_ms": max(no_fall) / 1e6 if no_fall else None,
        "heap_falls": sum(fell),
        "long_steps": sum(t > LONG_STEP_MS * 1e6 for t in took),
        "live_mib": one["live"][0] / (1 << 20),
    }, took, tuple(one["loop"])


PAUSE = re.compile(r"\[(\d+)ns\] GC\(\d+\) (Pause .*?) (\d+\.\d+)ms")


def jvm_log(text, loop):
    """The collector and heap the JVM's log names, and the pauses it lists between the two times."""
    def stated(pattern, what):
        found = re.search(pattern, text, re.M)
        if not found:
            raise SystemExit(f"the JVM's log does not name {what}")
        return found[1]

    collector = stated(r"\] Using (\w[\w ]*)$", "its collector")
    if collector not in COLLECTORS:
        raise SystemExit(f"the JVM's log names the collector {collector!r}, whose pauses this driver does not read")
    initial = stated(r"Heap Initial Capacity: (\S+)", "the initial heap")
    largest = stated(r"Heap Max Capacity: (\S+)", "the largest heap")
    pauses = []
    for line in text.splitlines():
        if "Pause" not in line:
            continue
        found = PAUSE.fullmatch(line)
        if not found:
            raise SystemExit(f"cannot read a pause line of the JVM's log: {line[:200]!r}")
        if loop[0] <= int(found[1]) <= loop[1] and "System.gc" not in found[2]:
            pauses.append(float(found[3]))
    return {"collector": collector, "heap": f"{initial} to {largest}", "gc_pauses": len(pauses),
            "gc_longest_ms": max(pauses, default=0.0)}


def frames_run(argv, cpus, stderr, args, steps):
    """One run of the frame loop: its figures, its output, each step's time and the loop's two ends."""
    with running([*argv, *args], cpus, stderr) as process:
        out = []
        while (line := process.line()) != b"done\n":
            if line is None:
                process.finish()
                raise SystemExit(f"the program ended early, with no `done` line, see {stderr}")
            out.append(line)
        _, peak = process.memory_mib()
        rest = process.finish()
    if rest:
        raise SystemExit(f"{len(rest)} bytes on standard output after the end line `done`: {rest[:100]!r}")
    figures, took, loop = frame_figures(stderr, steps)
    figures["peak_mib"] = peak
    figures["cpu_s"] = process.cpu_s
    return figures, b"".join(out), took, loop


# ---------------------------------------------------------------------------------------------
# Configurations


@dataclasses.dataclass(frozen=True, kw_only=True)
class Setup:
    java: str
    classes: pathlib.Path
    binaries: dict          # program -> brolgac's binary
    native_images: dict     # program -> the binary given
    echo: pathlib.Path      # echo.c, compiled
    core: set
    every_core: set


def command(setup, config, program, stderr, heap_mib):
    """The command and the CPUs of one run, and where the JVM logs."""
    if config == "brolgac":
        return [str(setup.binaries[program])], setup.core, None
    if config == "native-image":
        return [str(setup.native_images[program])], setup.core, None
    if config == "echo":
        return [str(setup.echo)], setup.core, None
    log = stderr.with_suffix(".gc.log")
    log.unlink(missing_ok=True)
    heap = [f"-Xms{heap_mib}m", f"-Xmx{heap_mib}m"] if config == "java-heap" else []
    # One file however long the log gets: a rotated log would lose its first pauses.
    argv = [setup.java, corpus_lib.NO_PERF_DATA, f"-Xlog:gc,gc+init:file={log}:timenanos:filecount=0", *heap,
            "-cp", str(setup.classes), CLASSES[program]]
    return argv, setup.every_core if config == "java-cores" else setup.core, log


def one_run(setup, work, config, program, label, heap_mib, *, lines=None, args=()):
    stderr = work / f"{config}-{label}.stderr"
    argv, cpus, log = command(setup, config, program, stderr, heap_mib)
    if program == "handler":
        echo = config == "echo"
        figures, output, took, loop = handler_run(argv if echo else [*argv, *args], cpus, stderr, lines, echo)
    else:
        figures, output, took, loop = frames_run(argv, cpus, stderr, list(args), argument(args, "steps"))
    if log:
        if not log.is_file():
            raise SystemExit(f"the JVM wrote no log at {log}")
        figures |= jvm_log(log.read_text(errors="replace"), loop)
    return figures, output, took


def argument(args, name):
    """The number of the program argument `name=N`, or None without one."""
    return next((int(a.removeprefix(f"{name}=")) for a in args if a.startswith(f"{name}=")), None)


def planted_index(program, planted, count):
    """Where request or step `planted` is among the times of a run of `count`: a handler's first request
    is not there."""
    first = 2 if program == "handler" else 1
    if not first <= planted <= count:
        what = "request" if program == "handler" else "step"
        raise SystemExit(f"a pause at {what} {planted} is in no figure: measured are {what}s {first} to {count}")
    return planted - first


def turns(configs, runs):
    """The order of the configurations in each repetition. Each order is the one whose neighbours, the
    join with the repetition before included, have followed each other least, then the one that puts
    each configuration in the places it has had least. Ties go to the order as given."""
    followed, placed = collections.Counter(), collections.Counter()
    last, orders = None, []
    for _ in range(runs):
        def cost(order):
            return (sum(followed[pair] for pair in itertools.pairwise((last, *order))),
                    sum(placed[config, place] for place, config in enumerate(order)))

        order = min(itertools.permutations(configs), key=cost)
        followed.update(itertools.pairwise((last, *order)))
        placed.update((config, place) for place, config in enumerate(order))
        last = order[-1]
        orders.append(list(order))
    return orders


def measure(setup, work, program, configs, runs, *, lines=None, args=()):
    """Every configuration's runs of one program, taking turns, and the heap java-heap was given."""
    work.mkdir(parents=True, exist_ok=True)
    planted = argument(args, "pause-at")
    count = len(lines) if program == "handler" else argument(args, "steps")
    index = None if planted is None else planted_index(program, planted, count)
    reference = None
    heap_mib = MIN_HEAP_MIB
    results = {config: [] for config in configs}

    def run(config, label):
        nonlocal reference, heap_mib
        try:
            figures, output, took = one_run(setup, work, config, program, label, heap_mib, lines=lines, args=args)
            if config != "echo":
                if reference is None:
                    reference = output
                check_output(config, output, reference, work)
        except SystemExit as e:
            raise SystemExit(f"{work.name}, {config}, {label}: {e}") from None
        # echo plants nothing, so it has no such figure.
        if index is not None and config != "echo":
            figures["planted_ms"] = took[index] / 1e6
        print(f"  {config} {label}: longest {figures['longest_ms']:.2f} ms", file=sys.stderr, flush=True)
        return figures, took

    # The discarded runs: `java` for the reference output, then brolgac for the size of its heap.
    for config in ["java", *(c for c in ["brolgac"] if c in configs)]:
        figures, _ = run(config, "warmup")
        if config == "brolgac":
            heap_mib = max(MIN_HEAP_MIB, math.ceil(figures["peak_mib"]))
    for config in configs:
        if config not in ("java", "brolgac"):
            run(config, "warmup")
    for number, order in enumerate(turns(configs, runs)):
        for config in order:
            figures, took = run(config, f"run{number}")
            results[config].append(figures)
            (work / f"{config}-run{number}.times").write_text("".join(f"{t}\n" for t in took))
    return results, heap_mib


def check_output(config, output, reference, work):
    if output != reference:
        (work / f"{config}.differs").write_bytes(output)
        (work / "java.expected").write_bytes(reference)
        raise SystemExit(f"{config}'s output is not java's: compare {work / f'{config}.differs'} and "
                         f"{work / 'java.expected'}")


def clear_results(out):
    """Removes what an earlier run measured into `out`."""
    patterns = ["*.stderr", "*.gc.log", "*.times", "*.differs", "java.expected"]
    stale = [out / "results.md", out / "results.json"]
    for folder in [out / "handler", *out.glob("frames-*")]:
        stale += [path for pattern in patterns for path in folder.glob(pattern)]
    for path in stale:
        path.unlink(missing_ok=True)


# ---------------------------------------------------------------------------------------------
# Tables


def spread(values, digits):
    values = [v for v in values if v is not None]
    if not values:
        return "—"
    median = f"{statistics.median(values):,.{digits}f}"
    if len(values) == 1 or f"{min(values):,.{digits}f}" == f"{max(values):,.{digits}f}":
        return median
    return f"{median} ({min(values):,.{digits}f}–{max(values):,.{digits}f})"


def words(values):
    return " / ".join(sorted({v for v in values if v is not None})) or "—"


def rows(program, requests_count):
    if program == "handler":
        return [("Time to first answer, ms", "first_ms", 2),
                ("Resident, MiB, read when the first answer arrived", "rss_first_mib", 1),
                (f"Resident, MiB, read when answer {requests_count:,} arrived, before end of input",
                 "rss_last_mib", 1),
                ("Peak resident, MiB, up to the later of those reads", "peak_mib", 1),
                ("Request, median, µs", "median_us", 1),
                ("Request, 99.9th percentile, µs", "p999_us", 1),
                ("Request, longest, ms", "longest_ms", 2),
                ("Number of the longest request, median of the runs' numbers", "longest_at", 0),
                ("JVM log: pauses logged while in the loop", "gc_pauses", 0),
                ("JVM log: longest of them, ms", "gc_longest_ms", 2),
                ("Heap in use, MiB, after System.gc() at end of input", "live_mib", 2),
                ("CPU time of the whole run, s", "cpu_s", 2),
                ("Collector", "collector", None),
                ("Heap", "heap", None)]
    return [("Step, median, ms", "median_ms", 2),
            ("Step, 99.9th percentile, ms", "p999_ms", 2),
            ("Step, longest, ms", "longest_ms", 2),
            ("Number of the longest step, median of the runs' numbers", "longest_at", 0),
            (f"Step, longest after step {WARM_STEP}, ms", "longest_warm_ms", 2),
            ("Step, longest with no fall in heap use, ms", "longest_no_fall_ms", 2),
            (f"Steps over {LONG_STEP_MS:.1f} ms (a fixed limit)", "long_steps", 0),
            ("Steps with a collection (heap in use fell)", "heap_falls", 0),
            ("JVM log: pauses logged while in the loop", "gc_pauses", 0),
            ("JVM log: longest of them, ms", "gc_longest_ms", 2),
            ("Heap in use, MiB, after System.gc() at the end", "live_mib", 1),
            ("Peak resident, MiB, read after the loop and its System.gc()", "peak_mib", 0),
            ("Loading the world, ms", "load_ms", 0),
            ("CPU time of the whole run, s", "cpu_s", 2),
            ("Collector", "collector", None),
            ("Heap", "heap", None)]


FRAMES_NOTE = ("A step with a collection is one after which less heap was in use than before it. A collection "
               "that frees less than its step allocated does not show, two in one step count once, and one "
               "between two steps' timers is put on the later step or lost.")


def table(title, program, results, requests_count):
    names = list(results)
    out = [f"### {title}", "",
           "| | " + " | ".join(names) + " |",
           "| --- |" + " ---: |" * len(names)]
    planted = [("The planted one, ms", "planted_ms", 2)] if any(
        "planted_ms" in r for runs in results.values() for r in runs) else []
    for label, key, digits in [*planted, *rows(program, requests_count)]:
        cells = []
        for name in names:
            values = [r.get(key) for r in results[name]]
            cells.append(words(values) if digits is None else spread(values, digits))
        out.append(f"| {label} | " + " | ".join(cells) + " |")
    if program == "frames":
        out += ["", FRAMES_NOTE]
    return "\n".join(out) + "\n"


def heap_limits(results, heap_mib):
    """What a table's heading says of java-heap's limits: those asked for and those its log names."""
    if "java-heap" not in results:
        return ""
    got = words([run["heap"] for run in results["java-heap"]])
    return f" (java-heap: -Xms and -Xmx {heap_mib} MiB asked, heap {got} by its log)"


# ---------------------------------------------------------------------------------------------
# Building


def compile_classes(out, programs):
    classes = out / "classes"
    shutil.rmtree(classes, ignore_errors=True)
    classes.mkdir(parents=True)
    subprocess.run(["javac", "-d", str(classes), *(str(SOURCES / f"{CLASSES[p]}.java") for p in programs)],
                   check=True)
    return classes


def compile_echo(out):
    echo = out / "echo"
    subprocess.run(["cc", "-static", "-O2", "-o", str(echo), str(SOURCES / "echo.c")], check=True)
    return echo


def compile_brolgac(out, classes, programs, compiler, runtime):
    if compiler is None:
        subprocess.run(["cargo", "build", "--release", "-q", "-p", "brolgac", "-p", "brolga-rt"], cwd=REPO,
                       check=True)
        target = pathlib.Path(os.environ.get("CARGO_TARGET_DIR", REPO / "target")) / "release"
        compiler, runtime = target / "brolgac", target / "libbrolga_rt.a"
    stdlib = out / "stdlib"
    shutil.rmtree(stdlib, ignore_errors=True)
    subprocess.run([str(compiler), "--build-stdlib", str(stdlib)], check=True, capture_output=True)
    binaries = {}
    for program in programs:
        binaries[program] = out / CLASSES[program]
        subprocess.run([str(compiler), "--no-project", "--stdlib", str(stdlib), "--runtime", str(runtime),
                        "--main", CLASSES[program], str(classes), "-o", str(binaries[program])], check=True)
    return binaries


def machine():
    model = re.search(r"model name\s*:\s*(.*)", pathlib.Path("/proc/cpuinfo").read_text())
    governor = pathlib.Path("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")
    version = subprocess.run(["java", "-version"], capture_output=True, text=True, check=True,
                             env=measured_env()).stderr
    return (f"{model[1] if model else '?'}, {os.cpu_count()} CPUs, governor "
            f"{governor.read_text().strip() if governor.exists() else '?'}, {version.splitlines()[0]}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--program", nargs="+", choices=list(CLASSES), default=list(CLASSES))
    parser.add_argument("--world", nargs="+", type=int, default=[8, 50, 200, 800])
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--requests", type=int, default=10_000)
    parser.add_argument("--steps", type=int, default=3600)
    parser.add_argument("--frame-ms", type=float, default=0)
    parser.add_argument("--core", type=int, default=8)
    parser.add_argument("--configs", nargs="+", choices=CONFIGS)
    parser.add_argument("--pause-at", type=int, default=0)
    parser.add_argument("--pause-ms", type=int, default=0)
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--runtime", type=pathlib.Path)
    parser.add_argument("--ni-handler", type=pathlib.Path)
    parser.add_argument("--ni-frames", type=pathlib.Path)
    parser.add_argument("--build-only", action="store_true")
    args = parser.parse_args(argv)
    out = args.out.resolve()
    if not args.build_only:
        clear_results(out)
    if (args.brolgac is None) != (args.runtime is None):
        parser.error("--brolgac and --runtime go together")
    if args.requests < 2 or args.runs < 1 or args.steps < 1:
        parser.error("--requests needs 2 or more, --runs and --steps 1 or more")
    if args.pause_at < 0 or args.pause_ms < 0 or (args.pause_at == 0) != (args.pause_ms == 0):
        parser.error("--pause-at and --pause-ms go together, both above 0")
    if args.pause_at:
        for program in args.program:
            try:
                planted_index(program, args.pause_at, args.requests if program == "handler" else args.steps)
            except SystemExit as e:
                parser.error(str(e))
    configs = args.configs or CONFIGS
    if "java-heap" in configs and "brolgac" not in configs:
        parser.error("java-heap takes its heap from brolgac's memory, so it needs brolgac")
    out.mkdir(parents=True, exist_ok=True)
    every_core = os.sched_getaffinity(0)
    if args.core not in every_core:
        parser.error(f"this process may not run on CPU {args.core}")
    native_images = {p: path.resolve() for p, path in [("handler", args.ni_handler), ("frames", args.ni_frames)]
                     if path}
    for path in native_images.values():
        if not path.is_file():
            parser.error(f"no file {path}")

    classes = compile_classes(out, args.program)
    binaries = {}
    if "brolgac" in configs:
        binaries = compile_brolgac(out, classes, args.program, args.brolgac, args.runtime)
    if args.build_only:
        for program in args.program:
            print(f"native-image -cp {classes} {CLASSES[program]} -o {out / f'ni-{program}'}")
        return
    setup = Setup(java=shutil.which("java"), classes=classes, binaries=binaries, native_images=native_images,
                  echo=compile_echo(out), core={args.core}, every_core=every_core)
    pause = [f"pause-at={args.pause_at}", f"pause-ms={args.pause_ms}"] if args.pause_at else []

    pinned = f"Pinned to CPU {args.core}, the driver too"
    if "java-cores" in configs:
        pinned += f", except java-cores, which is not pinned: it could use {len(every_core)} CPUs"
    report = [f"Machine: {machine()}. {pinned}. Each figure is from {args.runs} runs, after one discarded."
              + (f" Planted pause: {args.pause_ms} ms at {args.pause_at}." if pause else ""), ""]
    raw = {}
    os.sched_setaffinity(0, {args.core})
    try:
        for program in args.program:
            chosen = [c for c in configs if c != "native-image" or program in native_images]
            if program == "handler":
                print("handler", file=sys.stderr, flush=True)
                results, heap_mib = measure(setup, out / "handler", program, ["echo", *chosen], args.runs,
                                           lines=requests(args.requests), args=pause)
                raw["handler"] = results
                report.append(table(f"Request handler, {args.requests:,} requests{heap_limits(results, heap_mib)}",
                                    program, results, args.requests))
                continue
            for world in args.world:
                print(f"frames, world {world}", file=sys.stderr, flush=True)
                program_args = [f"world={world}", f"steps={args.steps}", f"frame-ms={args.frame_ms}", *pause]
                results, heap_mib = measure(setup, out / f"frames-{world}", program, chosen, args.runs,
                                           args=program_args)
                raw[f"frames-{world}"] = results
                paced = (f", a step each {args.frame_ms} ms (a late wake-up is not in a step's time)" if args.frame_ms
                         else ", back to back")
                report.append(table(f"Frame loop, {world} MB world, {args.steps:,} steps{paced}"
                                    f"{heap_limits(results, heap_mib)}", program, results, args.requests))
    finally:
        os.sched_setaffinity(0, every_core)
    text = "\n".join(report)
    (out / "results.md").write_text(text)
    (out / "results.json").write_text(json.dumps(raw, indent=1) + "\n")
    print(text)


# ---------------------------------------------------------------------------------------------
# Self test


def holds(condition, detail):
    """An assertion of the self test, which `python -O` keeps."""
    if not condition:
        raise AssertionError(detail)


def refused(what, expected, action):
    """`action` stops the driver with a message that has `expected` in it."""
    try:
        with contextlib.redirect_stderr(io.StringIO()) as printed:
            action()
    except SystemExit as e:
        message = f"{e}\n{printed.getvalue()}"
        holds(all(part in message for part in expected), f"{what}: refused with {message!r}, not {expected}")
        return
    raise AssertionError(f"{what}: accepted")


# What the stand-in programs below write when nothing is wrong with them.
FRAMES_ERR = "load 2\nbefore 100\nstep 5 150\nstep 6 90\nlive 80\nloop 5 9\n"
HANDLER_ERR = "live 80\ncustomers 1\nloop 5 9\n"
GC_LOG = ("[1ns] Using Serial\n[2ns] Heap Initial Capacity: 8M\n[2ns] Heap Max Capacity: 1G\n"
          "[4ns] GC(0) Pause Young (Allocation Failure) 1M->1M(8M) 9.000ms\n"
          "[6ns] GC(1) Pause Young (Allocation Failure) 1M->1M(8M) 2.500ms\n"
          "[8ns] GC(2) Pause Full (System.gc()) 1M->1M(8M) 7.000ms\n")


def stand_in(path, *, err, log=None, answer="cat", frames=False, tail="", end=""):
    """A shell script in a program's place. `answer` produces its standard output. With `log` it stands
    in for `java` and writes that where -Xlog says."""
    script = ["#!/bin/sh"]
    if log is not None:
        script += ['for a in "$@"; do case $a in -Xlog:*) f=${a#*file=}; cat "$0.log" > "${f%%:*}";; esac; done']
        path.with_name(f"{path.name}.log").write_text(log)
    path.with_name(f"{path.name}.err").write_text(err)
    path.with_name(f"{path.name}.tail").write_text(tail)
    script += [answer, 'cat "$0.err" >&2']
    if frames:
        # The program stays until its input ends, so that its memory can be read.
        script += ["echo done", 'cat "$0.tail"', "cat > /dev/null"]
    path.write_text("\n".join([*script, end]) + "\n")
    path.chmod(0o755)
    return path


def check_refusals(folder):
    """Every way a run is refused, each through `measure`, on shell scripts in the programs' places."""
    lines = requests(5)
    frames_good = {"err": FRAMES_ERR, "frames": True, "answer": "echo state"}
    handler_good = {"err": HANDLER_ERR}

    def case(what, program, expected, *, java=None, brolgac=None, echo=None, args=()):
        work = folder / what.replace(" ", "-")
        work.mkdir()
        good = frames_good if program == "frames" else handler_good
        setup = Setup(java=str(stand_in(work / "java", **{**good, "log": GC_LOG, **(java or {})})),
                      classes=work, binaries={program: stand_in(work / "brolgac", **{**good, **(brolgac or {})})},
                      native_images={}, echo=stand_in(work / "echo", **{"err": "", **(echo or {})}),
                      core=os.sched_getaffinity(0), every_core=os.sched_getaffinity(0))
        configs = ["echo"] if echo else ["brolgac"]

        def action():
            measure(setup, work / "out", program, configs, 1, lines=lines,
                    args=["steps=2", *args] if program == "frames" else list(args))

        if expected is None:
            with contextlib.redirect_stderr(io.StringIO()):
                action()
        else:
            refused(what, expected, action)

    def frames(what, expected, **fault):
        case(what, "frames", ["brolgac", expected], brolgac=fault)

    def handler(what, expected, **fault):
        case(what, "handler", ["brolgac", expected], brolgac=fault)

    case("frames as they should be", "frames", None)
    case("handler as it should be", "handler", None)
    case("echo as it should be", "handler", None, echo={"answer": "cat"})

    frames("fewer steps", "1 steps timed, 2 asked for", err=FRAMES_ERR.replace("step 6 90\n", ""))
    frames("more steps", "3 steps timed, 2 asked for", err=FRAMES_ERR.replace("step 6 90\n", "step 6 90\n" * 2))
    frames("a bad number", "invalid value", err=FRAMES_ERR.replace("step 6 90", "step six 90"))
    frames("a number short", "invalid value", err=FRAMES_ERR.replace("step 6 90", "step 6"))
    frames("a loop backwards", "invalid value", err=FRAMES_ERR.replace("loop 5 9", "loop 9 5"))
    frames("a repeated value", "repeated `live`", err=FRAMES_ERR + "live 80\n")
    frames("a line cut off", "breaks off", err=FRAMES_ERR[:-1])
    frames("a strange line", "unexpected line", err=FRAMES_ERR + "warning\n")
    for name in ["load", "before", "live", "loop"]:
        without = "".join(l for l in FRAMES_ERR.splitlines(True) if not l.startswith(f"{name} "))
        frames(f"no {name}", f"missing `{name}`", err=without)
    case("no done", "frames", ["brolgac", "no `done` line"], brolgac={"frames": False})
    frames("output after done", "after the end line", tail="more\n")
    frames("an unfinished line after done", "after the end line", tail="x")
    frames("other output", "not java's", answer="echo other")
    frames("a failed exit", "exit 3", end="exit 3")

    # Three answers, then standard output closes while the requests are still read.
    some = 'for i in 1 2 3; do IFS= read -r l; printf \'%s\\n\' "$l"; done; exec >&-; cat > /dev/null'
    handler("fewer answers", "stopped answering after 3 of 5", answer=some)
    handler("more answers", "after the last of 5 answers", answer="cat; echo extra")
    for name in ["live", "customers", "loop"]:
        without = "".join(l for l in HANDLER_ERR.splitlines(True) if not l.startswith(f"{name} "))
        handler(f"no {name} from the handler", f"missing `{name}`", err=without)
    handler("a repeated handler value", "repeated `loop`", err=HANDLER_ERR + "loop 5 9\n")
    case("echo that does not echo", "handler", ["echo", "not the input"],
         echo={"answer": "while IFS= read -r l; do echo x; done"})

    def log(what, expected, text):
        case(what, "frames", ["java", expected], java={"log": text})

    log("a pause in seconds", "cannot read a pause line", GC_LOG.replace("2.500ms", "2.500s"))
    log("a pause cut off", "cannot read a pause line", GC_LOG + "[9ns] GC(3) Pause Young (Alloc")
    log("no collector", "does not name its collector", GC_LOG.replace("Using Serial", "Serial"))
    log("an unknown collector", "whose pauses", GC_LOG.replace("Using Serial", "Using The Z Garbage Collector"))
    log("no initial heap", "the initial heap", GC_LOG.replace("Initial", "First"))
    log("no largest heap", "the largest heap", GC_LOG.replace("Max", "Top"))
    case("no log", "frames", ["java", "wrote no log"], java={"log": None})

    for program, where in [("handler", 1), ("handler", 6), ("frames", 0), ("frames", 3)]:
        case(f"a pause at {program} {where}", program, ["in no figure"], args=[f"pause-at={where}"])

    # The stand-in fails if any of these reaches it.
    names = [*sorted(JAVA_OPTION_VARIABLES), "JRT_SELFTEST"]
    saved = {name: os.environ.get(name) for name in names}
    os.environ.update(dict.fromkeys(names, "-Xint"))
    try:
        seen = "".join(f"${name}" for name in names)
        case("a clean environment", "frames", None, brolgac={"answer": f'[ -z "{seen}" ] || exit 9; echo state'})
    finally:
        for name, value in saved.items():
            if value is None:
                del os.environ[name]
            else:
                os.environ[name] = value


def check_figures(folder):
    """The figures from known numbers."""
    holds(percentile(range(1, 1001), 99.9) == 999 and percentile(range(1, 1001), 50) == 500, "percentile")
    holds(percentile([3], 99.9) == 3, "percentile of one")
    ms = 1_000_000
    stderr = folder / "figures.stderr"

    def figures(steps):
        stderr.write_text("load 2000000\nbefore 100\n" + "".join(f"step {t * ms} {u}\n" for t, u in steps)
                          + "live 83886080\nloop 5 9\n")
        return frame_figures(stderr, len(steps))

    shown, took, loop = figures([(1, 150), (20, 90), (3, 130), (2, 180)])
    holds((shown["longest_ms"], shown["longest_at"], shown["heap_falls"]) == (20, 2, 1), shown)
    holds((shown["longest_no_fall_ms"], shown["long_steps"], shown["live_mib"]) == (3, 1, 80), shown)
    holds(shown["longest_warm_ms"] is None, shown)
    holds(took == [ms, 20 * ms, 3 * ms, 2 * ms] and loop == (5, 9), (took, loop))
    # Step 600 is the last that "after step 600" leaves out.
    shown, _, _ = figures([(1, 100)] * 599 + [(50, 100), (30, 100)])
    holds((shown["longest_ms"], shown["longest_at"], shown["longest_warm_ms"]) == (50, 600, 30), shown)

    read = jvm_log(GC_LOG, (5, 9))
    holds(read == {"collector": "Serial", "heap": "8M to 1G", "gc_pauses": 1, "gc_longest_ms": 2.5}, read)
    holds(requests(50) == requests(50) and len(requests(50)) == 50, "requests")


def check_turns():
    for count in range(2, 7):
        names = [str(n) for n in range(count)]
        orders = turns(names, 5)
        holds(all(sorted(order) == names for order in orders), orders)
        sequence = [name for order in orders for name in order]
        for name in names:
            before = {a for a, b in itertools.pairwise(sequence) if b == name}
            holds(len(before) > 1, f"{name} always follows {before} in {orders}")


def check_stale(folder):
    out = folder / "stale"
    (out / "frames-8").mkdir(parents=True)
    old = [out / "results.md", out / "results.json", out / "frames-8" / "java-run0.times"]
    for path in old:
        path.write_text("old")
    refused("a run that fails at once", ["--runs"], lambda: main(["--out", str(out), "--runs", "0"]))
    holds(not any(path.exists() for path in old), "an earlier run's results are still there")


def check_programs(folder):
    """Both programs on `java` with a pause planted in one request and one step: the driver and they
    agree on what they write. Only the planted time's lower bound is relied on."""
    every_core = os.sched_getaffinity(0)
    plant = 30
    setup = Setup(java=shutil.which("java"), classes=compile_classes(folder, list(CLASSES)), binaries={},
                  native_images={}, echo=compile_echo(folder), core=every_core, every_core=every_core)
    results, _ = measure(setup, folder / "handler", "handler", ["echo", "java"], 1, lines=requests(100),
                         args=["pause-at=50", f"pause-ms={plant}"])
    run = results["java"][0]
    holds(run["planted_ms"] >= plant and run["longest_ms"] >= run["planted_ms"], run)
    holds("planted_ms" not in results["echo"][0] and run["first_ms"] > 0, results)
    holds(run["rss_first_mib"] > 1 and run["peak_mib"] >= max(run["rss_first_mib"], run["rss_last_mib"]), run)
    holds(run["live_mib"] > 0, run)
    results, _ = measure(setup, folder / "frames", "frames", ["java"], 1,
                         args=["world=1", "steps=60", "pause-at=40", f"pause-ms={plant}"])
    run = results["java"][0]
    holds(run["planted_ms"] >= plant and run["longest_ms"] >= run["planted_ms"] and run["long_steps"] >= 1, run)
    holds(run["live_mib"] > 0, run)
    shown = table("t", "frames", results, 0)
    holds("| The planted one, ms |" in shown and "| Step, longest, ms |" in shown, shown)


def selftest():
    """It needs `javac`, `java` and `cc`, and no compiler build."""
    with tempfile.TemporaryDirectory() as folder:
        folder = pathlib.Path(folder)
        check_figures(folder)
        check_turns()
        check_stale(folder)
        check_refusals(folder)
        with contextlib.redirect_stderr(io.StringIO()):
            check_programs(folder)
    print("target_bench selftest: ok")


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        selftest()
    else:
        main()
