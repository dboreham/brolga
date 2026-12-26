#!/usr/bin/env python3
"""Runs the full verification: the four suites and both corpus tools, in parallel where safe.

Parts, and what each runs:
  build          cargo test --workspace --no-run, and the runtime staticlib (test-runtime profile)
  static         fmt, clippy, clippy for macOS on Apple silicon (`just macos-check`), classlib lint
                 and selftest, the selftests of the corpus runner, the compile budget, this script, the change tier's table, the nightly record, the
                 fuzz generators, the licence list and the release probes' table, the status
                 page's evidence files and the ziggurat tables and their selftest
  check          every test binary, and the doctests. It then derives the two samples below
                 from what the differential tests compiled. It fails when a test in UNOPT_SAMPLE
                 compiles nothing, when that list lacks more than 10 tests, or when a test in
                 NOTRAP_SAMPLE has left the first 36 places. The summary names the tests
                 UNOPT_SAMPLE lacks
  gc-stress      under JRT_GC_STRESS=1, the test binaries that execute compiled Java code: the
                 differential tests and the runtime's unit tests
  asan           the runtime built and tested with AddressSanitizer, then the differential tests
                 linked against it
  unopt          with BROLGAC_TEST_BUILD=unopt, the Java optimizer off: every differential test
                 that compiled something only with it on when the list was pasted (UNOPT_SAMPLE)
  notrap         a sample of 18 with BROLGAC_TEST_BUILD=notrap: proofs trusted, as in a release
                 compiler (NOTRAP_SAMPLE)
  miri           the runtime's tests under Miri, Stacked Borrows and Tree Borrows, each split
                 across MIRI_SHARDS processes from one build. This part and asan run on the
                 nightly toolchain pinned in nightly-toolchain.toml
  release        the release compiler and runtime, for the corpus tools
  corpus-check   scripts/corpus_check.py, compared with tests/corpus/baseline.md
  corpus-run     scripts/corpus_run.py --trap-proofs --verify-codegen, compared with
                 tests/corpus/run-baseline.md
  compile-budget scripts/compile_budget.py, which counts the instructions the release compiler
                 spends on four programs against this machine's budget. It skips, and says why,
                 on a machine with no budget or no usable perf.
  tz-tables      scripts/tz_tables.py --check: the committed zone table and zone names against
                 what the tz database and CLDR give
  week-tables    scripts/week_tables.py --check: the committed week rules against CLDR
  text-tables    scripts/text_tables.py --check: the committed locale data against CLDR
  unicode-tables scripts/unicode_tables.py --check: the runtime's committed character tables
                 against the Unicode Character Database. The four table parts skip when their
                 upstream files are not cached (scripts/data_fetch.py downloads them).
  dist           scripts/dist_check.py: clippy with the `dist` feature, then a release archive
                 built, unpacked and moved, whose compiler must build the same bytes as the
                 development compiler

check, gc-stress, asan, unopt and notrap run the test binaries `build` made, so they share one
build and run side by side. unopt and notrap run principle 1's other build configurations on
fixed samples, because running every test in both adds about 107 s to verify. All five share one compile cache
(`crates/brolgac/tests/compile_cache`): each program compiles once per configuration, and each
part links it against its own runtime. Its `jit` folder holds the test build's cache of
`brolgac --run` compiles (`crates/brolgac/src/jit_cache.rs`), which the parts share the same way.
The cache folder is created empty under target/ at the start and removed at the end, so no entry
outlives the run. miri, the ASan runtime and the
corpus tools build in their own target folders and start at once. The corpus tools and the compile budget wait for the release build. dist starts at once too: its release build has its own target folder, and it reuses the release part's development compiler. A part that
fails does not stop the others.

Tests that sandbox a program with bwrap skip those cases where bwrap cannot run, and each skip
writes a line starting "SKIP bwrap: " to its part's log. The summary marks such a part PASS* and
names it on a line of its own. Where bwrap runs, any such line fails its part.

Verify runs offline: it sets CARGO_NET_OFFLINE=true and exits at the start when a locked crate,
the target for macOS, the pinned nightly toolchain, Miri's standard library or the corpus container
image is not already local. `just online-checks` fetches the crates and the image, with the corpus and data caches, and
builds Miri's standard library; the message for a missing toolchain or target gives the rustup
command that installs it. A cold corpus cache, or the table parts' missing files, say which script fetches
them.

usage: verify.py [--out DIR] [--jobs N] [--cache DIR] [--test-threads N] [--check-test-threads N]
                 [--suites-only | --parts NAMES | --change] [--base REV | --changed FILE]

--change is the change tier: only the parts the changed paths need, by the table in
scripts/guards/verify_tier.py. The paths are what differs from --base (default: where HEAD left main),
or the lines of --changed FILE on a checkout without .git. Either option without --change runs
every part and ends by saying whether the change tier would have seen each failure.

gc-stress and asan run in full when no changed paths are given, and for a change to the runtime, the
collector or code generation. Any other change runs them, in the change tier and in the full run, on
the differential tests it adds, edits or gives a fixture to (scripts/changed_tests.py), and asan then
skips the runtime's own tests. GitHub runs both in full after the merge
(.github/workflows/stress-suite.yml). A changed fixture that no differential test names is reported.

Each part's log is DIR/<part>.log (default target/verify, emptied first). Run it under `nice`.
Exits 0 when every part passes.

A part whose output is lost to a full drive or quota fails, and the summary names the path and the
error. A drive that fills before the parts start ends the run with that one line.
"""

import argparse
import concurrent.futures
import contextlib
import ctypes
import errno
import io
import json
import os
import pathlib
import re
import resource
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import tomllib
import traceback
import types
import unittest.mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.append(str(pathlib.Path(__file__).resolve().parents[1]))
import changed_tests  # noqa: E402
import compile_budget  # noqa: E402
import corpus_run  # noqa: E402
import build_config_sample  # noqa: E402
from build_config_sample import TEST_FEATURES  # noqa: E402
import nightly  # noqa: E402
import text_tables  # noqa: E402
import tz_tables  # noqa: E402
import unicode_tables  # noqa: E402
import verify_tier  # noqa: E402
import week_tables  # noqa: E402
from verify_samples import NOTRAP_SAMPLE, UNOPT_SAMPLE  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parents[2]
BWRAP_SKIP = "SKIP bwrap: "
# The errors a write gives when its drive or quota is full.
FULL_DRIVE = (errno.ENOSPC, errno.EDQUOT)
ASAN_RUSTFLAGS = "-Z sanitizer=address -C force-frame-pointers=yes --cfg jrt_frame_pointers --cfg jrt_asan"


# The sanitizer build names its target explicitly.
ASAN_TARGET = nightly.host_triple()
# macOS on Apple silicon, which every change must compile for.
MACOS_TARGET = "aarch64-apple-darwin"
# The runtime feature that runs the macOS waits on Linux, for the differential tests of that path.
MACOS_WAITS = ["--features", "test-macos-waits"]
PR_SET_CHILD_SUBREAPER = 36

# Set when a signal stops the run. No new command starts after it.
STOPPING = threading.Event()


def launch(argv, **kwargs):
    """Runs one command with subprocess.run, unless the run is stopping."""
    if STOPPING.is_set():
        raise RuntimeError("verify is stopping")
    return subprocess.run(argv, **kwargs)


def live_descendants():
    """Every process below this one that has not exited, read from /proc."""
    children = {}
    for entry in os.scandir("/proc"):
        if not entry.name.isdigit():
            continue
        try:
            stat = pathlib.Path(entry.path, "stat").read_text()
        except (FileNotFoundError, ProcessLookupError):
            continue
        state, ppid = stat.rsplit(")", 1)[1].split()[:2]
        if state != "Z":
            children.setdefault(int(ppid), []).append(int(entry.name))
    found, todo = [], [os.getpid()]
    while todo:
        for pid in children.get(todo.pop(), []):
            found.append(pid)
            todo.append(pid)
    return found


def stop_descendants():
    """Ends every process below this one: SIGTERM, then SIGKILL for any left after 10 s.

    Gives up 5 s after that and returns the pids still alive, such as a process in uninterruptible
    sleep. Returns an empty list when every process has gone.
    """
    start = time.monotonic()
    quiet = 0
    while quiet < 2:
        pids = live_descendants()
        elapsed = time.monotonic() - start
        if pids and elapsed > 15:
            return pids
        quiet = 0 if pids else quiet + 1
        for pid in pids:
            try:
                os.kill(pid, signal.SIGTERM if elapsed < 10 else signal.SIGKILL)
            except ProcessLookupError:
                pass
        time.sleep(0.2)
    return []


def remove_containers(owner):
    """Force-removes every container labelled `brolgac.owner=<owner>`, repeating until none is
    listed twice in a row or 8 s pass, since a `docker run` stopped mid-create can leave a
    container that appears late. Returns how many it removed and the names still listed."""
    if shutil.which("docker") is None:
        return 0, []
    start = time.monotonic()
    quiet = 0
    removed = set()
    while quiet < 2:
        listed = subprocess.run(["docker", "ps", "--all", "--filter", f"label=brolgac.owner={owner}",
                                 "--format", "{{.Names}}"], capture_output=True, text=True)
        names = listed.stdout.split()
        if names and time.monotonic() - start > 8:
            return len(removed), names
        quiet = 0 if names else quiet + 1
        if names:
            subprocess.run(["docker", "rm", "--force", *names], capture_output=True)
            removed.update(names)
        time.sleep(0.3)
    return len(removed), []


def remove_tree(path):
    """Removes a folder whose processes may still be deleting their own files in it.

    A test stopped mid-run can leave a directory with mode 000 (`JavaIoFiles` makes one), so every
    directory gets its owner's permissions back first, top-down, before the walk enters it.
    Symbolic links are skipped: neither the chmod pass nor `rmtree` acts on what a link points
    to. Callers run this after every process that could swap a directory for a link has exited.
    """
    def skip_missing(_function, _path, error):
        if not isinstance(error, FileNotFoundError):
            raise error

    for root, dirs, _files in os.walk(path):
        for name in dirs:
            child = os.path.join(root, name)
            if os.path.islink(child):
                continue
            try:
                os.chmod(child, 0o700)
            except FileNotFoundError:
                pass
    shutil.rmtree(path, onexc=skip_missing)


def count_skips(log, prefix):
    """How many skips of one kind a part's log reports. Tests run side by side, so a skip line can
    start in the middle of another test's line."""
    return log.count(prefix)


def limited_cgroup(proc=pathlib.Path("/proc/self/cgroup"), root=pathlib.Path("/sys/fs/cgroup")):
    """The cgroup this run has to itself, as under `systemd-run --scope -p MemoryMax=...`, or None.
    A cgroup with no memory limit is shared with the rest of the session."""
    if not proc.exists():
        return None
    for line in proc.read_text().splitlines():
        if line.startswith("0::/"):
            cgroup = root / line[len("0::/"):]
            limit = cgroup / "memory.max"
            if limit.exists() and limit.read_text().strip() != "max":
                return cgroup
    return None


class MemoryPeak(threading.Thread):
    """Samples the memory of every process in a cgroup. It counts anonymous memory, because
    `memory.peak` also counts file pages, which the kernel keeps up to the limit."""

    INTERVAL_SECONDS = 1

    def __init__(self, cgroup):
        super().__init__(daemon=True)
        self.cgroup = cgroup
        self.limit = int((cgroup / "memory.max").read_text())
        self.peak = 0
        self.sample()

    def sample(self):
        for line in (self.cgroup / "memory.stat").read_text().splitlines():
            name, value = line.split()
            if name == "anon":
                self.peak = max(self.peak, int(value))
                return
        raise ValueError(f"{self.cgroup}/memory.stat has no anon line")

    def run(self):
        while True:
            time.sleep(self.INTERVAL_SECONDS)
            self.sample()

    def line(self):
        return f"{'memory':<14} {'PEAK':<6} {self.peak / 2**30:>7.1f} GiB of a {self.limit / 2**30:.1f} GiB limit"


def skip_kinds(has_bwrap):
    """Each kind of skip: its prefix, what one skip is, whether its need is met here, and the two
    reasons a summary line gives."""
    return [
        (BWRAP_SKIP, "bwrap case group", has_bwrap, "bwrap cannot run here", "bwrap runs here"),
    ]


def skip_report(name, log, kinds):
    """(fails the part, summary line) for each kind of skip a part's log reports. A skip fails its
    part where what it lacked is present."""
    report = []
    for prefix, what, present, missing, exists in kinds:
        skips = count_skips(log, prefix)
        if skips:
            skipped = f"{skips} {what}{'' if skips == 1 else 's'} skipped"
            report.append((True, f"{name} failed: {skipped}, but {exists}") if present
                          else (False, f"* {name} ran reduced: {skipped}, {missing}"))
    return report


def bwrap_works():
    """Whether bwrap can sandbox a program here: the differential tests' probe, which mounts /usr and the root-level links into it."""
    args = ["bwrap", "--ro-bind", "/usr", "/usr"]
    for path in ["/bin", "/sbin", "/lib", "/lib32", "/lib64", "/libx32"]:
        if os.path.islink(path):
            args += ["--symlink", os.readlink(path), path]
        elif os.path.exists(path):
            args += ["--ro-bind", path, path]
    args += ["--dev", "/dev", "--proc", "/proc", "--tmpfs", "/tmp", "--tmpfs", "/etc", "true"]
    try:
        return subprocess.run(args, capture_output=True).returncode == 0
    except FileNotFoundError:
        return False


def failed_tests(log):
    """The tests libtest lists as failed. A run that died without that list names none."""
    lists = re.findall(r"^failures:\n((?:    \S+\n)+)", log, re.M)
    return {name for block in lists for name in block.split()}


def comparison(tier, focus, failed):
    """What a full run says about the change tier, whose parts are a subset of its own: whether
    the tier would have seen the failure. `failed` maps each failed part to its failed tests, and
    a part in `focus` sees only a failure of a test it runs there."""
    if not failed:
        return "change tier comparison: both pass"
    seen = [name for name, tests in failed.items() if name in tier and (name not in focus or tests & set(focus[name]))]
    if seen:
        return f"change tier comparison: both fail ({', '.join(seen)})"
    return f"change tier comparison: MISSED, the change tier passes and the full run fails: {', '.join(failed)}"


def shortened(lines, separator="; "):
    """The first five of `lines`, and how many more there are."""
    more = f", and {len(lines) - 5} more" if len(lines) > 5 else ""
    return f"{separator.join(lines[:5])}{more}"


def change_tier(args):
    """(parts, focus, notes): the parts the change needs, the tests to which each focused part is
    narrowed, and what to report about changes that select no test. Prints why when the parts are
    all of them."""
    if args.changed:
        paths, ranges = verify_tier.parse_changed(args.changed.read_text())
    else:
        paths, ranges = verify_tier.changed(args.base)
    chosen, causes = verify_tier.select(paths)
    tests, notes = changed_tests.select(paths, ranges, REPO)
    if chosen is verify_tier.EVERYTHING:
        memory = verify_tier.memory_causes(paths)
        if memory:
            print(f"change tier: every part, because {shortened(causes)}", flush=True)
            print(f"change tier: gc-stress and asan in full, because of {shortened(memory, ', ')}", flush=True)
            return set(PARTS), {}, notes
        chosen = set(PARTS) - set(verify_tier.FOCUSED)
    focus = {name: tests for name in verify_tier.FOCUSED if name not in chosen} if tests else {}
    chosen = with_needs(chosen | focus.keys())
    left_out = [name for name in PARTS if name not in chosen]
    print(f"change tier: {len(paths)} changed paths; leaves out {', '.join(left_out)}", flush=True)
    if focus:
        print(f"change tier: {' and '.join(focus)} run only {shortened(tests, ', ')}", flush=True)
    return chosen, focus, notes


def full_drive_selftest(scratch):
    """A part whose output is lost fails with one line and the summary still prints. /dev/full
    fails every write the way a full drive does."""
    full = Part("build", scratch)
    full.log.close()
    full.log = open("/dev/full", "w")
    timed(full, lambda p: p.run(["false"]))
    line = f"cannot write {full.log_path}: {os.strerror(errno.ENOSPC)}"
    assert not full.ok and full.lost == line, full.lost

    (scratch / "static.log").mkdir()
    unopened = Part("static", scratch)
    timed(unopened, lambda p: p.run(["true"]))
    assert not unopened.ok and unopened.lost.startswith(f"cannot write {unopened.log_path}: "), unopened.lost

    message = f"error: failed to write /b/x.rlib: {os.strerror(errno.ENOSPC)} (os error 28)"
    child = timed(Part("release", scratch), lambda p: (p.write(message + "\n"), p.run(["false"])))
    assert child.lost == message, child.lost
    passing = timed(Part("check", scratch), lambda p: p.write(message + "\n"))
    assert passing.ok and passing.lost is None, "a passing part that prints the message failed"

    def raising(_part):
        raise OSError(errno.EDQUOT, os.strerror(errno.EDQUOT), "/b/y")
    quota = timed(Part("miri", scratch), raising)
    assert quota.lost == f"cannot write /b/y: {os.strerror(errno.EDQUOT)}", quota.lost

    with unittest.mock.patch("os.statvfs", return_value=types.SimpleNamespace(f_blocks=9, f_bavail=0)):
        silent = timed(Part("dist", scratch), lambda p: None)
    assert not silent.ok and silent.lost == f"cannot write {silent.log_path}: {os.strerror(errno.ENOSPC)}"

    printed = io.StringIO()
    with contextlib.redirect_stdout(printed):
        ok = summarize([full, unopened, passing], skip_kinds(False), None, {}, [])
    assert not ok, "the summary passed a run that lost output"
    assert f"build failed: {line}\n" in printed.getvalue(), printed.getvalue()
    assert "check          PASS" in printed.getvalue(), printed.getvalue()


def memory_selftest(scratch):
    """The peak is the highest sample, and a cgroup without a limit is not measured."""
    proc = scratch / "cgroup"
    proc.write_text("0::/user.slice/run.scope\n")
    cgroup = scratch / "user.slice" / "run.scope"
    cgroup.mkdir(parents=True)
    (cgroup / "memory.max").write_text("max\n")
    assert limited_cgroup(proc, scratch) is None, "a cgroup without a limit was measured"
    assert limited_cgroup(scratch / "missing", scratch) is None
    (cgroup / "memory.max").write_text(f"{24 * 2**30}\n")
    assert limited_cgroup(proc, scratch) == cgroup
    stat = cgroup / "memory.stat"
    stat.write_text(f"anon {2 * 2**30}\nfile {20 * 2**30}\n")
    memory = MemoryPeak(cgroup)
    for gib in (9, 4):
        stat.write_text(f"anon {gib * 2**30}\nfile {20 * 2**30}\n")
        memory.sample()
    assert memory.line() == "memory         PEAK       9.0 GiB of a 24.0 GiB limit", memory.line()


def macos_selftest():
    """A run without the target for macOS ends with the command that installs it, every change
    selects the part that has the check, and the recipe `macos-check` runs the same command."""
    def rustup(installed):
        return unittest.mock.patch("subprocess.run", return_value=types.SimpleNamespace(stdout=installed))
    with rustup(f"x86_64-unknown-linux-gnu\n{MACOS_TARGET}\n"):
        require_macos_target()
    with rustup("x86_64-unknown-linux-gnu\n"):
        try:
            require_macos_target()
        except SystemExit as e:
            assert f"`rustup target add {MACOS_TARGET}`" in str(e), e
        else:
            raise AssertionError("a missing target went unnoticed")
    assert "static" in verify_tier.ALWAYS, "a change can leave out the check for macOS"
    assert " ".join(macos_check()) in (REPO / "justfile").read_text(), "`just macos-check` runs another command"


def selftest():
    """Checks count_skips on interleaved output, and that remove_tree removes a tree holding a mode-000 directory and file, a link to a
    directory outside it and a dangling link, and leaves the link's target untouched."""
    with tempfile.TemporaryDirectory() as scratch:
        scratch = pathlib.Path(scratch)
        outside = scratch / "outside"
        outside.mkdir()
        (outside / "keep").write_text("keep")
        outside.chmod(0o500)
        tree = scratch / "tree"
        (tree / "locked" / "inner").mkdir(parents=True)
        (tree / "locked" / "inner" / "f").write_text("x")
        (tree / "lockedfile").write_text("x")
        (tree / "lockedfile").chmod(0)
        (tree / "locked" / "inner").chmod(0)
        (tree / "locked").chmod(0)
        (tree / "dirlink").symlink_to(outside, target_is_directory=True)
        (tree / "dangling").symlink_to(scratch / "missing")
        remove_tree(tree)
        assert not tree.exists() and not tree.is_symlink(), "remove_tree left the tree"
        assert (outside / "keep").read_text() == "keep", "remove_tree reached through a link"
        assert outside.stat().st_mode & 0o777 == 0o500, "remove_tree changed a link's target"
        outside.chmod(0o700)
    named = set(verify_tier.ALWAYS).union(*(parts for _, parts in verify_tier.RULES if parts))
    assert named <= set(PARTS), f"verify_tier names parts that do not exist: {sorted(named - set(PARTS))}"
    assert comparison({"static"}, {}, {}) == "change tier comparison: both pass"
    assert comparison({"static"}, {}, {"static": set(), "miri": set()}) == "change tier comparison: both fail (static)"
    assert comparison({"static"}, {}, {"miri": set()}).startswith("change tier comparison: MISSED")
    focus = {"asan": ["a::x"]}
    assert comparison({"asan"}, focus, {"asan": {"a::x", "a::y"}}) == "change tier comparison: both fail (asan)"
    assert comparison({"asan"}, focus, {"asan": {"a::y"}}).startswith("change tier comparison: MISSED")
    log = "failures:\n\n---- a::x stdout ----\nboom\n\nfailures:\n    a::x\n    b::y\n\ntest result: FAILED.\n"
    assert failed_tests(log) == {"a::x", "b::y"}, failed_tests(log)
    log = "test a ... SKIP bwrap: a: 3 cases: bwrap fails: x\nok\nSKIP bwrap: b: 1 case: bwrap fails: x\n"
    assert count_skips(log, BWRAP_SKIP) == 2, "count_skips missed an interleaved line"
    assert count_skips("test bwrap_zone ... ok\n", BWRAP_SKIP) == 0, "count_skips counted a pass"
    log = "test z ... SKIP bwrap: z: 28 /etc/localtime cases: bwrap fails: x\nok\n"
    assert skip_report("gc-stress", log, skip_kinds(False)) == [
        (False, "* gc-stress ran reduced: 1 bwrap case group skipped, bwrap cannot run here")]
    assert skip_report("gc-stress", log, skip_kinds(True)) == [
        (True, "gc-stress failed: 1 bwrap case group skipped, but bwrap runs here")]
    with tempfile.TemporaryDirectory() as scratch:
        full_drive_selftest(pathlib.Path(scratch))
    with tempfile.TemporaryDirectory() as scratch:
        memory_selftest(pathlib.Path(scratch))
    macos_selftest()
    print("verify selftest: ok")

# Every part, in the order the summary lists them.
PARTS = ["build", "static", "check", "gc-stress", "asan", "unopt", "notrap", "miri", "release", "corpus-check",
         "corpus-run", "compile-budget", "tz-tables", "week-tables", "text-tables", "unicode-tables", "dist"]

# The part whose output a part uses.
NEEDS = {
    "check": "build", "gc-stress": "build", "asan": "build", "unopt": "build", "notrap": "build",
    "corpus-check": "release", "corpus-run": "release", "compile-budget": "release",
}


def with_needs(names):
    """`names` and every part they use."""
    return set(names) | {NEEDS[n] for n in names if n in NEEDS}


# What --suites-only skips: everything that needs a container runtime or a release build.
SUITES_ONLY_LEAVES_OUT = {"release", "corpus-check", "corpus-run", "compile-budget", "dist"}


def part_list(text):
    """The `--parts` argument: part names separated by commas."""
    names = text.split(",")
    unknown = [n for n in names if n not in PARTS]
    if unknown:
        raise argparse.ArgumentTypeError(f"no part named {', '.join(unknown)}; the parts are {', '.join(PARTS)}")
    return names


# Workspace crates the tests build at opt-level 2. `cargo remove` in any member deletes the
# brolgac entry without a word, and the suites then run the compiler unoptimized.
OPTIMIZED_TEST_PACKAGES = ["brolgac", "brolga-frontend", "brolga-rt"]


class Part:
    """One part's log, its outcome, and its wall time."""

    def __init__(self, name, out):
        self.name = name
        self.log_path = out / f"{name}.log"
        self.ok = True
        self.lost = None  # the summary's line when a full drive or a failed write lost output
        self.skipped = False
        self.note = None  # a line the summary repeats whatever the part's outcome
        self.seconds = 0.0
        self.lock = threading.Lock()
        try:
            self.log = open(self.log_path, "w")
        except OSError as e:
            self.log = open(os.devnull, "w")
            self.cannot_write(self.log_path, e)

    def lose(self, line):
        """Fails the part, keeping the first line that says why its output was lost."""
        self.ok = False
        self.lost = self.lost or line

    def cannot_write(self, path, error):
        self.lose(f"cannot write {path}: {error.strerror}")

    def write(self, text):
        """Appends to the log and flushes, so that a failed write raises here."""
        with self.lock:
            try:
                self.log.write(text)
                self.log.flush()
            except OSError as e:
                self.cannot_write(self.log_path, e)

    def append(self, line):
        """Adds a line to the closed log."""
        try:
            with open(self.log_path, "a") as log:
                log.write(line + "\n")
        except OSError as e:
            self.cannot_write(self.log_path, e)

    def close(self):
        try:
            self.log.close()
        except OSError as e:
            self.cannot_write(self.log_path, e)

    def text(self):
        """The log so far. It is empty when the log could not be opened."""
        return self.log_path.read_text(errors="replace") if self.log_path.is_file() else ""

    def run(self, argv, env=None, cwd=REPO):
        """Runs one command into the log. Returns whether it succeeded."""
        self.write(f"$ {' '.join(map(str, argv))}\n")
        status = launch(argv, cwd=cwd, env={**os.environ, **(env or {})},
                                stdout=self.log, stderr=subprocess.STDOUT).returncode
        if status != 0:
            self.ok = False
            self.write(f"exit {status}\n")
        return status == 0


def check_full_drive(part):
    """Fails a finished part whose commands ran out of space. They write their logs and files
    themselves, so verify sees this only in a failed part's log or in the drive having no free
    block left."""
    if not part.ok:
        for line in part.text().splitlines():
            if any(os.strerror(code) in line for code in FULL_DRIVE):
                part.lose(line.strip())
                return
    drive = os.statvfs(part.log_path.parent)
    # A filesystem with no size limit reports no blocks at all.
    if drive.f_blocks and not drive.f_bavail:
        part.lose(f"cannot write {part.log_path}: {os.strerror(errno.ENOSPC)}")


def timed(part, body):
    """Runs a part's body, recording its wall time. An error fails only this part."""
    start = time.monotonic()
    try:
        body(part)
    except Exception as e:
        part.ok = False
        if isinstance(e, OSError) and e.errno in FULL_DRIVE:
            part.cannot_write(e.filename or part.log_path, e)
        part.write(traceback.format_exc())
    finally:
        part.seconds = time.monotonic() - start
        part.close()
        check_full_drive(part)
    return part


def build_tests(part):
    """Builds every test binary and returns them as (package directory, target name, executable)."""
    cmd = ["cargo", "test", "--workspace", "--no-run", *TEST_FEATURES,
           "--message-format=json-render-diagnostics"]
    proc = launch(cmd, cwd=REPO, capture_output=True, text=True)
    part.write(f"$ {' '.join(cmd)}\n{proc.stderr}")
    if proc.returncode != 0:
        part.ok = False
        return []
    binaries = []
    for line in proc.stdout.splitlines():
        message = json.loads(line)
        if message.get("reason") == "compiler-artifact" and message["profile"]["test"]:
            binaries.append((pathlib.Path(message["manifest_path"]).parent, message["target"]["name"],
                             message["executable"]))
    part.write("".join(f"test binary: {e}\n" for _, _, e in binaries))
    # The differential tests link against this; building it here keeps the test processes
    # from running cargo against each other.
    part.run(["cargo", "build", "--profile", "test-runtime", "-p", "brolga-rt"])
    target = pathlib.Path(os.environ.get("CARGO_TARGET_DIR", REPO / "target"))
    part.run(["cargo", "build", "--profile", "test-runtime", "-p", "brolga-rt", *MACOS_WAITS,
              "--target-dir", str(target / "macos-waits")])
    return binaries


def run_tests(part, binaries, env=None):
    """Runs test binaries side by side, each from its package directory, as cargo test does."""
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(binaries) or 1) as pool:
        list(pool.map(lambda b: part.run([b[2]], env=env, cwd=b[0]), binaries))


def run_sample(part, binary, names, env):
    """Runs the tests `names` of one test binary, failing the part when one no longer exists."""
    listed = launch([binary[2], "--exact", "--list", "--format", "terse", *names],
                            cwd=binary[0], capture_output=True, text=True, check=True).stdout
    found = {line.removesuffix(": test") for line in listed.splitlines() if line.endswith(": test")}
    missing = sorted(set(names) - found)
    if missing:
        part.ok = False
        part.write(f"asked for tests that do not exist: {', '.join(missing)}\n")
        return
    part.run([binary[2], "--exact", *names], env=env, cwd=binary[0])


def compare_samples(part, log):
    """Fails the check part when the pasted samples do not hold for what its tests compiled."""
    if not part.ok:
        return
    by_test = build_config_sample.read_log(log)
    lacking = build_config_sample.unopt_lacking(by_test, UNOPT_SAMPLE)
    if lacking:
        part.note = build_config_sample.lacking_line(lacking)
        part.write(f"{part.note}\n")
    lines = build_config_sample.differences(by_test, UNOPT_SAMPLE, NOTRAP_SAMPLE)
    if lines:
        part.ok = False
        part.write("".join(f"{line}\n" for line in lines)
                   + "run `just build-config-sample` and paste the lists into scripts/verify_samples.py\n")


def check_sample_compiles(part, names, log):
    """Fails a sample's part when one of its tests compiled nothing, so ran nothing of its own."""
    if not part.ok:
        return
    silent = sorted(set(names) - set(build_config_sample.read_log(log)))
    if silent:
        part.ok = False
        part.write(f"sampled tests compiled nothing: {', '.join(silent)}\n")


def macos_check():
    """The command that checks the project, its tests among it, for macOS. It links nothing, so it
    needs no Mac. The recipe `macos-check` runs the same one."""
    return ["cargo", "clippy", "--workspace", "--all-targets", *TEST_FEATURES, "--target", MACOS_TARGET,
            "--", "-D", "warnings"]


def check_static(part):
    part.run(["cargo", "fmt", "--all", "--", "--check"])
    part.run(["cargo", "clippy", "--workspace", "--all-targets", *TEST_FEATURES, "--", "-D", "warnings"])
    part.run(["cargo", "clippy", "-p", "brolga-rt", "--all-targets", *MACOS_WAITS, "--", "-D", "warnings"])
    part.run(macos_check())
    part.run([sys.executable, "scripts/guards/classlib_import.py", "lint"])
    part.run([sys.executable, "scripts/guards/classlib_import.py", "selftest"])
    part.run([sys.executable, "scripts/corpus_run.py", "selftest"])
    part.run([sys.executable, "scripts/corpus_check.py", "selftest"])
    part.run([sys.executable, "scripts/corpus_apps.py", "selftest"])
    part.run([sys.executable, "scripts/member_tests.py", "selftest"])
    part.run([sys.executable, "scripts/compile_budget.py", "selftest"])
    part.run([sys.executable, "scripts/build_config_sample.py", "selftest"])
    part.run([sys.executable, "scripts/guards/verify.py", "selftest"])
    part.run([sys.executable, "scripts/guards/verify_tier.py", "selftest"])
    part.run([sys.executable, "scripts/guards/recalled_code.py", "selftest"])
    part.run([sys.executable, "scripts/guards/recalled_code.py", "check-verdicts"])
    part.run([sys.executable, "scripts/guards/recalled_merge.py", "selftest"])
    part.run([sys.executable, "scripts/online_checks.py", "selftest"])
    part.run([sys.executable, "scripts/guards/main_verify.py", "selftest"])
    part.run([sys.executable, "scripts/fuzz_generators.py", "selftest"])
    part.run([sys.executable, "scripts/third_party.py", "selftest"])
    part.run([sys.executable, "scripts/idea.py", "selftest"])
    part.run([sys.executable, "scripts/guards/outside_items.py", "selftest"])
    part.run([sys.executable, "scripts/guards/github_wait.py", "selftest"])
    part.run([sys.executable, "scripts/agent_signal.py", "selftest"])
    part.run([sys.executable, "scripts/guards/bot_endorsement.py", "selftest"])
    part.run([sys.executable, "scripts/native_image_compare.py", "selftest"])
    part.run([sys.executable, "scripts/compare_builds.py", "selftest"])
    part.run([sys.executable, "scripts/target_bench.py", "selftest"])
    part.run([sys.executable, "scripts/guards/weaker_check.py", "selftest"])
    part.run([sys.executable, "scripts/guards/github_checks.py", "selftest"])
    part.run([sys.executable, "scripts/guards/public_surface.py", "selftest"])
    part.run([sys.executable, "scripts/guards/public_surface.py", "compiler"])
    part.run([sys.executable, "scripts/web_page.py", "selftest"])
    part.run([sys.executable, "scripts/release_probes.py", "selftest"])
    part.run([sys.executable, "scripts/status.py", "--check-evidence"])
    part.run([sys.executable, "scripts/status.py", "selftest"])
    part.run([sys.executable, "scripts/ziggurat_tables.py", "--check"])
    part.run([sys.executable, "scripts/ziggurat_tables.py", "selftest"])


def tz_tables_check(part):
    table_check(part, tz_tables.check)


def week_tables_check(part):
    table_check(part, week_tables.check)


def text_tables_check(part):
    table_check(part, text_tables.check)


def unicode_tables_check(part):
    table_check(part, unicode_tables.check)


def table_check(part, check):
    passed, skipped, message = check()
    part.ok = passed
    part.skipped = skipped
    part.write(f"skipped: {message}\n" if skipped else f"{message}\n")


def asan_runtime(part, test):
    env = {"RUSTFLAGS": ASAN_RUSTFLAGS}
    cargo = ["cargo", f"+{nightly.pin().channel}"]
    common = ["-p", "brolga-rt", "--target", ASAN_TARGET, "--target-dir"]
    part.run([*cargo, "build", *common, "target/asan"], env=env)
    part.run([*cargo, "build", *common, "target/asan-macos-waits", *MACOS_WAITS], env=env)
    if test:
        part.run([*cargo, "test", *common, "target/asan"], env=env)


MIRI_FLAGS = ["-Zmiri-strict-provenance", "-Zmiri-strict-provenance -Zmiri-tree-borrows"]

# Miri interprets on one host thread, so each borrow model's tests are split across this many
# processes. The build is shared because MIRIFLAGS only reaches the interpreter.
MIRI_SHARDS = 4


def miri(part):
    cargo = ["cargo", f"+{nightly.pin().channel}", "miri", "test", "-p", "brolga-rt"]
    if not part.run([*cargo, "--no-run"]):
        return
    listed = launch([*cargo, "--", "--list", "--format", "terse"],
                    cwd=REPO, capture_output=True, text=True, check=True).stdout
    names = sorted(line.removesuffix(": test") for line in listed.splitlines()
                   if line.endswith(": test"))
    runs = [(flags, names[i::MIRI_SHARDS]) for flags in MIRI_FLAGS for i in range(MIRI_SHARDS)]
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(runs)) as pool:
        list(pool.map(lambda r: part.run([*cargo, "--", "--exact", *r[1]], env={"MIRIFLAGS": r[0]}),
                      runs))


def budget(part, target, out, cache):
    reason = compile_budget.skip_reason()
    if reason:
        part.skipped = True
        part.write(f"skipped: {reason}\n")
        return
    part.run([sys.executable, "scripts/compile_budget.py", "--brolgac", str(target / "brolgac"),
              "--runtime", str(target / "libbrolga_rt.a"), "--out", str(out / part.name),
              *(["--cache", str(cache)] if cache else [])])


def release_tools(parts, out, jobs, cache):
    """Builds the release compiler once, then runs the corpus tools and the budget side by side,
    those of them that `parts` holds."""
    release_part = parts["release"]
    users = [parts[n] for n in ("corpus-check", "corpus-run", "compile-budget") if n in parts]
    timed(release_part, lambda p: p.run(["cargo", "build", "--release", "-p", "brolgac", "-p", "brolga-rt"]))
    if not release_part.ok:
        for part in users:
            part.ok = False
            part.write("not run: the release build failed\n")
            part.close()
        return
    target = pathlib.Path(os.environ.get("CARGO_TARGET_DIR", REPO / "target")) / "release"
    compiler = ["--brolgac", str(target / "brolgac"), *(["--cache", str(cache)] if cache else [])]

    def one(part, script, extra, baseline):
        dest = out / part.name
        if part.run([sys.executable, f"scripts/{script}", "--out", str(dest), "--jobs", str(jobs),
                     *compiler, *extra]):
            part.run(["diff", str(dest / "summary.md"), f"tests/corpus/{baseline}"])
        if part.ok:
            shutil.rmtree(dest / "work")

    bodies = {
        "corpus-check": lambda p: one(p, "corpus_check.py", ["--exclude-tier", "apps"], "baseline.md"),
        "corpus-run": lambda p: one(
            p, "corpus_run.py",
            ["--runtime", str(target / "libbrolga_rt.a"), "--trap-proofs", "--verify-codegen"],
            "run-baseline.md"),
        "compile-budget": lambda p: budget(p, target, out, cache),
    }
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        for f in [pool.submit(timed, part, bodies[part.name]) for part in users]:
            f.result()


def check_test_profile():
    """Exits unless the root manifest builds each of `OPTIMIZED_TEST_PACKAGES` at opt-level 2."""
    with open(REPO / "Cargo.toml", "rb") as manifest:
        packages = tomllib.load(manifest).get("profile", {}).get("test", {}).get("package", {})
    missing = [name for name in OPTIMIZED_TEST_PACKAGES if packages.get(name, {}).get("opt-level") != 2]
    if missing:
        raise SystemExit("Cargo.toml must set opt-level = 2 under "
                         + ", ".join(f"[profile.test.package.{name}]" for name in missing)
                         + " (cargo remove deletes the brolgac entry)")


def require_nightly():
    """Exits, naming the toolchain, when the pinned nightly or one of its components is not
    installed."""
    pinned = nightly.pin()
    missing = pinned.missing(ASAN_TARGET)
    if missing:
        raise SystemExit(f"verify runs offline and {missing} (pinned in {nightly.PIN.name}) is not installed; "
                         f"run `{pinned.install_command()}` once with the network on.")


def require_macos_target():
    """Exits, naming the command, when the standard library for `MACOS_TARGET` is not installed."""
    installed = subprocess.run(["rustup", "target", "list", "--installed"], cwd=REPO, capture_output=True, text=True,
                               check=True).stdout.split()
    if MACOS_TARGET not in installed:
        raise SystemExit(f"verify runs offline and the target {MACOS_TARGET} is not installed; "
                         f"run `rustup target add {MACOS_TARGET}` once with the network on.")


def require_miri_sysroot():
    """Exits, naming the command, when Miri's standard library is not built and the local crates
    cannot build it."""
    command = nightly.pin().miri_setup_command()
    setup = subprocess.run(command, cwd=REPO, capture_output=True, text=True)
    if setup.returncode != 0:
        raise SystemExit(f"verify runs offline and Miri's standard library is not set up; "
                         f"run `just online-checks`, or `{' '.join(command)}`, once with the network on."
                         f"\n{setup.stderr.strip()}")


def require_offline_inputs(chosen):
    """Exits, naming the input, when a locked crate, the target for macOS, the pinned nightly, Miri's
    standard library or the container image is missing and a chosen part needs it."""
    if "static" in chosen:
        require_macos_target()
    if chosen & {"asan", "miri"}:
        require_nightly()
    if "miri" in chosen:
        require_miri_sysroot()
    fetched = subprocess.run(["cargo", "fetch", "--locked"], cwd=REPO, capture_output=True, text=True)
    if fetched.returncode != 0:
        raise SystemExit(f"verify runs offline and a locked crate is not in the local cargo registry; "
                         f"run `just online-checks` once with the network on.\n{fetched.stderr.strip()}")
    if "corpus-run" not in chosen or shutil.which("docker") is None:
        return
    image = subprocess.run(["docker", "image", "inspect", corpus_run.IMAGE], capture_output=True, text=True)
    if image.returncode != 0:
        raise SystemExit(f"verify runs offline and the container image {corpus_run.IMAGE} is not present; "
                         f"run `just online-checks` once with the network on.\n{image.stderr.strip()}")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=pathlib.Path, default=REPO / "target" / "verify")
    parser.add_argument("--jobs", type=int, default=8, help="parallel programs per corpus tool")
    parser.add_argument("--cache", type=pathlib.Path, help="corpus cache, passed to both corpus tools")
    parser.add_argument("--test-threads", type=int, default=8,
                        help="threads per test binary (RUST_TEST_THREADS)")
    parser.add_argument("--check-test-threads", type=int, default=12,
                        help="threads per test binary in the check part, which runs every test "
                             "in full and so sets the total once the other parts are lighter")
    parser.add_argument("--suites-only", action="store_true",
                        help="run the four suites and skip the release build, both corpus tools and "
                             "the compile budget, for a machine with no container runtime")
    narrow = parser.add_mutually_exclusive_group()
    narrow.add_argument("--parts", type=part_list,
                        help="run only these parts, separated by commas, with the builds they use")
    narrow.add_argument("--change", action="store_true",
                        help="run only the parts the changed paths need (scripts/guards/verify_tier.py)")
    since = parser.add_mutually_exclusive_group()
    since.add_argument("--base", help="the changed paths are what differs from this revision")
    since.add_argument("--changed", type=pathlib.Path, help="a file listing the changed paths, one a line")
    args = parser.parse_args()
    check_test_profile()
    os.environ["CARGO_NET_OFFLINE"] = "true"
    tier, focus, args.notes = change_tier(args) if args.change or args.base or args.changed else (None, {}, [])
    chosen = tier if args.change else with_needs(args.parts or PARTS)
    if tier and not args.parts:
        chosen -= set(verify_tier.FOCUSED) - tier
    # A part named in --parts runs in full.
    args.focus, args.tier_focus = {} if args.parts else focus, focus
    if args.suites_only:
        chosen -= SUITES_ONLY_LEAVES_OUT
    require_offline_inputs(chosen)
    args.tier = tier if tier and not args.change and not args.parts and not args.suites_only else None
    out = args.out.resolve()
    os.environ["RUST_TEST_THREADS"] = str(args.test_threads)
    # Tests abort compiled programs on purpose. A core limit of exactly one byte makes the
    # kernel skip the core pipe (apport on Ubuntu), which takes about a second per abort; zero
    # does not.
    resource.setrlimit(resource.RLIMIT_CORE, (1, 1))
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)

    start = time.monotonic()
    cgroup = limited_cgroup()
    memory = MemoryPeak(cgroup) if cgroup else None
    if memory:
        memory.start()
    (REPO / "target").mkdir(exist_ok=True)
    compile_cache = pathlib.Path(tempfile.mkdtemp(prefix="verify-compile-cache-", dir=REPO / "target"))
    # The run's temporary files go in one folder of its own under the system temp folder, which
    # is a RAM disk on some machines. The run fails if it leaves anything there, and the folder
    # is removed at the end and on SIGINT, SIGTERM or SIGHUP.
    try:
        run_tmp = pathlib.Path(tempfile.mkdtemp(prefix="brolgac-verify-"))
    except OSError:
        remove_tree(compile_cache)
        raise
    os.environ["TMPDIR"] = str(run_tmp)
    # The corpus runner labels its containers with this, so a stopped run can remove them.
    os.environ["BROLGAC_CONTAINER_OWNER"] = run_tmp.name
    # A process whose parent dies is re-parented to this one, so stopping the run still finds it.
    if ctypes.CDLL(None, use_errno=True).prctl(PR_SET_CHILD_SUBREAPER, 1, 0, 0, 0) != 0:
        raise OSError(ctypes.get_errno(), "prctl(PR_SET_CHILD_SUBREAPER) failed")

    def stop(signum, _frame):
        # A second signal must not restart the stop.
        for other in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            signal.signal(other, signal.SIG_IGN)
        STOPPING.set()
        name = signal.Signals(signum).name
        left = stop_descendants()
        if left:
            print(f"stopped by {name}; processes still alive after SIGKILL: {left}", flush=True)
        # Containers are the docker daemon's children, not ours, so stopping the processes
        # above does not stop them.
        removed, containers = remove_containers(run_tmp.name)
        if removed:
            print(f"stopped by {name}; removed {removed} containers", flush=True)
        if containers:
            print(f"stopped by {name}; containers still listed: {containers}", flush=True)
        try:
            remove_tree(compile_cache)
            remove_tree(run_tmp)
            print(f"stopped by {name}; removed {run_tmp}", flush=True)
        except OSError as e:
            print(f"stopped by {name}; could not remove {run_tmp}: {e}", flush=True)
        os._exit(128 + signum)

    for signum in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        # A signal the caller ignores, such as SIGHUP under nohup, stays ignored.
        if signal.getsignal(signum) is not signal.SIG_IGN:
            signal.signal(signum, stop)
    try:
        ok = run_parts(args, chosen, out, compile_cache)
        leaks = sorted(os.listdir(run_tmp))
    finally:
        remove_tree(compile_cache)
        remove_tree(run_tmp)
    print(f"{'tmp':<14} {'FAIL' if leaks else 'PASS':<6} {len(leaks):>6} left in {run_tmp}")
    for name in leaks[:20]:
        print(f"    {name}")
    ok = ok and not leaks
    if memory:
        print(memory.line())
    subset = f"  ({len(chosen)} of {len(PARTS)} parts)" if len(chosen) < len(PARTS) else ""
    print(f"{'total':<14} {'PASS' if ok else 'FAIL':<6} {time.monotonic() - start:>7.1f}s{subset}")
    sys.exit(0 if ok else 1)


def run_parts(args, chosen, out, compile_cache):
    """Runs the chosen parts, prints a line per part, and returns whether all passed."""
    jit_cache = compile_cache / "jit"
    jit_cache.mkdir()
    cache_env = {"BROLGAC_TEST_COMPILE_CACHE": str(compile_cache),
                 "BROLGAC_TEST_JIT_CACHE": str(jit_cache)}
    # --suites-only lists what it leaves out as skipped.
    left_out = SUITES_ONLY_LEAVES_OUT & set(args.parts or PARTS) if args.suites_only else set()
    parts = {name: Part(name, out) for name in PARTS if name in chosen | left_out}
    asan_lib = REPO / "target" / "asan" / ASAN_TARGET / "debug" / "libbrolga_rt.a"
    asan_macos_lib = REPO / "target" / "asan-macos-waits" / ASAN_TARGET / "debug" / "libbrolga_rt.a"
    built = threading.Event()
    binaries = []

    def build(part):
        try:
            binaries.extend(build_tests(part))
        finally:
            built.set()

    def after_build(part, body):
        """Runs `body` once the test binaries exist; fails the part when they do not."""
        built.wait()
        if not parts["build"].ok:
            part.ok = False
            part.write("not run: the build failed\n")
            return
        body(part)

    def stats_log(name):
        return (out / f"{name}-compiles.jsonl").resolve()

    def check(part):
        log = stats_log("check")
        env = {**cache_env, "RUST_TEST_THREADS": str(args.check_test_threads),
               "BROLGAC_TEST_STATS_LOG": str(log)}

        def body(p):
            run_tests(p, binaries, env)
            compare_samples(p, log)
            p.run(["cargo", "test", "--workspace", "--doc", *TEST_FEATURES])
        after_build(part, body)

    def differential():
        return next(b for b in binaries if b[1] == "differential")

    def run_focused(part, env):
        """Runs only the change's own tests, where the part is narrowed to them."""
        tests = args.focus[part.name]
        part.note = f"{part.name} ran only the change's own tests: {shortened(tests, ', ')}"
        run_sample(part, differential(), tests, env)

    def gc_stress(part):
        env = {"JRT_GC_STRESS": "1", **cache_env}
        after_build(part, lambda p: run_focused(p, env) if p.name in args.focus else run_tests(
            p, [b for b in binaries if b[1] in ("differential", "brolga_rt")], env))

    def asan(part):
        focused = part.name in args.focus
        asan_runtime(part, test=not focused)
        if part.ok:
            env = {"JRT_RUNTIME_LIB": str(asan_lib), "JRT_MACOS_WAITS_LIB": str(asan_macos_lib),
                   "JRT_LINK_ASAN": "1", **cache_env}
            after_build(part, lambda p: run_focused(p, env) if focused else run_tests(p, [differential()], env))

    def build_config(name, sample):
        log = stats_log(name)

        def body(p):
            run_sample(p, differential(), sample,
                       {"BROLGAC_TEST_BUILD": name, "BROLGAC_TEST_STATS_LOG": str(log), **cache_env})
            check_sample_compiles(p, sample, log)

        def run(part):
            after_build(part, body)
        return run

    bodies = {
        "build": build,
        "static": check_static,
        "check": check,
        "gc-stress": gc_stress,
        "asan": asan,
        "unopt": build_config("unopt", UNOPT_SAMPLE),
        "notrap": build_config("notrap", NOTRAP_SAMPLE),
        "miri": miri,
        "tz-tables": tz_tables_check,
        "week-tables": week_tables_check,
        "text-tables": text_tables_check,
        "unicode-tables": unicode_tables_check,
        "dist": lambda p: p.run([sys.executable, "scripts/dist_check.py"]),
    }
    for name in left_out:
        parts[name].skipped = True
        parts[name].write("skipped: --suites-only\n")
        parts[name].close()
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(PARTS)) as pool:
        futures = [pool.submit(timed, parts[n], bodies[n]) for n in parts if n in bodies and n not in left_out]
        if "release" in chosen:
            futures.append(pool.submit(release_tools, parts, out, args.jobs, args.cache))
        for f in futures:
            f.result()

    return summarize(list(parts.values()), skip_kinds(bwrap_works()), args.tier, args.tier_focus, args.notes)


def summarize(parts, kinds, tier, tier_focus, notes):
    """Prints a line per part and why any failed or ran reduced, and returns whether all passed."""
    reduced = []
    marked = set()
    for part in parts:
        for failed, line in skip_report(part.name, part.text(), kinds):
            reduced.append(line)
            if failed:
                part.ok = False
                part.append(line)
            else:
                marked.add(part.name)

    print(f"{'part':<14} {'result':<6} {'wall':>8}  log")
    for part in parts:
        result = ("FAIL" if not part.ok else "SKIP" if part.skipped
                  else "PASS*" if part.name in marked else "PASS")
        print(f"{part.name:<14} {result:<6} {part.seconds:>7.1f}s  {part.log_path}")
    for part in parts:
        if part.lost:
            print(f"{part.name} failed: {part.lost}")
        elif part.skipped:
            print(f"{part.name} skipped: {part.text().removeprefix('skipped: ').strip()}")
    for line in reduced:
        print(line)
    for part in parts:
        if part.note:
            print(part.note)
    if notes:
        print(shortened(notes, "\n"))
    if tier:
        print(comparison(tier, tier_focus, {p.name: failed_tests(p.text()) for p in parts if not p.ok}))
    return all(p.ok for p in parts)


if __name__ == "__main__":
    try:
        main()
    except OSError as e:
        # The drive filled outside any part, so there is no summary to print.
        if e.errno not in FULL_DRIVE:
            raise
        raise SystemExit(f"verify cannot write {e.filename or 'a file'}: {e.strerror}")
