#!/usr/bin/env python3
"""Runs the probes behind a release's behaviour claims against an unpacked release archive.

usage: release_probes.py PREFIX [--out DIR] [--only NAME]... [--sudo]
       release_probes.py selftest
       release_probes.py refusal-members

PREFIX is the unpacked archive, the folder that holds bin/brolgac. Each probe is one of these,
and prints PASS when what happened is what the table below expects:

  SAME         the JVM and the built program give the same exit status, standard output and
               standard error, and the JVM ends with the status the probe names;
  DIFFERENT    they differ, and the built program says what the probe expects it to say;
  REFUSED      the build fails, writes no executable and names the cause;
  NATIVE ONLY  the JVM has nothing to compare with, so only the built program's output is read;
  others       a check of the compiler's command line, named after what it shows.

Each side of a comparison runs in a scratch folder of its own, with an environment that holds only
PATH, HOME, LANG=C.UTF-8, TZ=UTC and what the probe sets.

Builds pass --verify-codegen, except DefaultBuild's, which shows that the compiler as shipped
builds a program.

The privileged probes run a copy of a program that starts with more privilege than its caller. By
default the copy is set-group-ID for a second group of the caller, and the probes are reported as
SKIPPED, with the reason, where the machine cannot make one. --sudo makes the copy set-user-ID
nobody instead, calling sudo once and letting it ask for the password. On macOS each pass has more
than one copy. docs/releases/RELEASING.md says which passes a release needs and what --sudo does as
root.

--only runs the probes of that name. --out keeps the builds and outputs in DIR, which must not
exist; otherwise they go to a temporary folder that is removed when every probe passes.

To see what a fix changed, run the script against the previous release's archive too.

Needs java and javac 25, a C compiler, localedef for the locale probes, and strace for the probe
that fails one system call.

On macOS it needs neither localedef nor strace. The language settings choose the default locale
there, so the locale probes pass a language in the program's arguments, and the rest expects a Mac
whose first language is US English. A probe that can't run there is printed as NOT ON MACOS with its
reason, and counts neither as passed nor as failed."""

# macOS has Python 3.9, which can't evaluate the annotations below.
from __future__ import annotations

import argparse
import contextlib
import difflib
import functools
import hashlib
import itertools
import json
import os
import pathlib
import platform
import pwd
import re
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import threading
import time
import tomllib
from dataclasses import dataclass, field

sys.dont_write_bytecode = True

SCRIPT = pathlib.Path(__file__).resolve()
ROOT = SCRIPT.parent.parent
OWN = "tests/release-probes"
TIMEOUT = 600
# How long a program that printed `ready` gets to reach its wait before the signal arrives.
SETTLE = 0.3
MACOS = sys.platform == "darwin"


def own(name):
    return f"{OWN}/{name}.java"


def fixture(name):
    return f"tests/fixtures/{name}.java"


HELLO = "tests/budget/Hello.java"


class ProbeError(Exception):
    """A step the probe depends on did not work, so it has no result."""


@dataclass
class Ran:
    status: int
    out: bytes
    err: bytes

    def text(self):
        return (self.out + self.err).decode("utf-8", "replace")


@dataclass
class Outcome:
    verdict: str
    expected: str
    problems: list = field(default_factory=list)
    notes: list = field(default_factory=list)


def run(cmd, cwd, env):
    try:
        done = subprocess.run(cmd, cwd=cwd, env=env, stdin=subprocess.DEVNULL, capture_output=True,
                              timeout=TIMEOUT)
    except subprocess.TimeoutExpired:
        raise ProbeError(f"{cmd[0]} did not end in {TIMEOUT} s")
    return Ran(done.returncode, done.stdout, done.stderr)


def run_signalled(cmd, cwd, env, report=b"", settle=SETTLE):
    """Runs a program that prints `ready` when it waits to be ended, and sends it SIGTERM then.
    With `report`, the signal also waits until standard error holds it, and a program that has
    ended by then is no result, since no signal reached it."""
    with subprocess.Popen(cmd, cwd=cwd, env=env, bufsize=0, stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE) as child:
        watchdog = threading.Timer(TIMEOUT, child.kill)
        watchdog.start()
        try:
            seen, seen_err = b"", b""
            while not seen.endswith(b"ready\n"):
                byte = child.stdout.read(1)
                if not byte:
                    break
                seen += byte
            while report not in seen_err:
                byte = child.stderr.read(1)
                if not byte:
                    break
                seen_err += byte
            time.sleep(settle)
            # `send_signal` says nothing about an ended process. An ungated program may end first.
            if report and child.poll() is not None:
                raise ProbeError(f"{cmd[0]} ended with status {child.returncode} before it was signalled")
            child.send_signal(signal.SIGTERM)
            out, err = child.communicate()
        finally:
            watchdog.cancel()
    return Ran(child.returncode, seen + out, seen_err + err)


def under(limit, cmd):
    """`cmd` started under a `ulimit` setting."""
    return ["bash", "-c", f'ulimit {limit} && exec "$0" "$@"', *cmd]


def excerpt(ran, lines=2):
    head = ran.text().splitlines()[:lines]
    return f"({ran.status}) " + " | ".join(line[:200] for line in head)


def diff_head(jvm, native, lines=10):
    """The first lines of the difference between two runs, and at least one where they differ."""
    found = []
    if jvm.status != native.status:
        found.append(f"exit status: jvm {jvm.status}, native {native.status}")
    for stream in ("out", "err"):
        raw = [getattr(ran, stream) for ran in (jvm, native)]
        a, b = (text.decode("utf-8", "replace").splitlines() for text in raw)
        lines_differ = [line[:200] for line in difflib.unified_diff(a, b, f"jvm std{stream}",
                                                                    f"native std{stream}", lineterm="", n=0)]
        if raw[0] != raw[1] and not lines_differ:
            lines_differ = [f"std{stream} differs in its line ends or in bytes that are no UTF-8"]
        found += lines_differ
    return found[:lines]


def missing(shows, ran, side):
    return [f"the {side} output does not show: {text!r}" for text in shows if text not in ran.text()]


class Context:
    def __init__(self, brolgac, out):
        self.brolgac = brolgac
        self.out = out
        self.built = {}
        # Numbers the build folders, so a build that failed leaves no name to collide with.
        self.numbers = itertools.count()
        self._locales = None
        self._verify = None

    def env(self, extra, locales=False):
        base = {"PATH": os.environ["PATH"], "HOME": os.environ["HOME"], "TZ": "UTC"}
        if locales:
            base["LOCPATH"] = str(self.locales())
        else:
            base["LANG"] = "C.UTF-8"
        return {**base, **extra}

    def locales(self):
        """The locales the locale probes name, built once, so none depends on the machine's."""
        if self._locales is None:
            folder = self.folder(f"locales-{next(self.numbers)}")
            names = [(name, "UTF-8") for name in ("de_DE", "en_CA", "en_GB", "en_US", "fr_FR", "tr_TR")]
            for name, charset in [*names, ("en_US", "ISO-8859-15")]:
                made = folder / f"{name}.{charset}"
                # -c writes the locale despite warnings, so the files are the test of success.
                done = run(["localedef", "-c", "-i", name, "-f", charset, str(made)], folder, self.env({}))
                if not (made / "LC_CTYPE").is_file():
                    raise ProbeError(f"localedef did not build {made.name}: {done.text()[:300]}")
            self._locales = folder
        return self._locales

    def folder(self, name):
        """A new folder under the output folder."""
        made = self.out / name
        made.mkdir(parents=True)
        return made

    def classes(self, source, javac_flags=()):
        key = ("classes", source, tuple(javac_flags))
        if key not in self.built:
            folder = self.folder(f"build/{next(self.numbers)}-{pathlib.Path(source).stem}")
            done = run(["javac", "-nowarn", "-proc:none", *javac_flags, "-d", str(folder), str(ROOT / source)],
                       folder, self.env({}))
            if done.status != 0:
                raise ProbeError(f"javac failed: {done.text()[:600]}")
            self.built[key] = folder
        return self.built[key]

    def verify(self):
        """The options that make a build verify its generated code. An archive from before
        `--verify-codegen` has none, and verifies every build."""
        if self._verify is None:
            shown = run([self.brolgac, "--help"], self.out, self.env({}))
            self._verify = ("--verify-codegen",) if "--verify-codegen" in shown.text() else ()
        return self._verify

    def compile(self, classes, main, output, flags=()):
        return run([self.brolgac, "-cp", str(classes), "--main", main, *self.verify(), *flags,
                    "-o", str(output)], output.parent, self.env({}))

    def program(self, source, javac_flags=(), flags=()):
        key = ("program", source, tuple(javac_flags), tuple(flags))
        if key not in self.built:
            classes = self.classes(source, javac_flags)
            main = pathlib.Path(source).stem
            output = self.folder(f"build/{next(self.numbers)}-{main}") / "program"
            built(self.compile(classes, main, output, flags))
            self.built[key] = output
        return self.built[key]


def built(done):
    """Ends the probe when a build it goes on to use did not work."""
    if done.status != 0:
        raise ProbeError(f"the build failed with status {done.status}: {done.text()[:600]}")


def unlock(folder):
    """Gives the owner access to everything under `folder` again, so it can be removed."""
    for parent, folders, files in os.walk(folder):
        for name in folders + files:
            path = os.path.join(parent, name)
            if not os.path.islink(path):
                os.chmod(path, 0o755 if name in folders else 0o644)


@dataclass
class Probe:
    name: str
    source: str

    def sources(self):
        return [self.source]


@dataclass
class Compared(Probe):
    """A probe that runs on the JVM and natively."""

    env: dict = field(default_factory=dict)
    locales: bool = False
    jvm_flags: tuple = ()
    build_flags: tuple = ()
    javac_flags: tuple = ()
    jvm_args: tuple = ()
    native_args: tuple = ()
    # Fills the scratch folder of each side before its run.
    setup: object = None
    # A `ulimit` setting for each side.
    jvm_limit: str = ""
    native_limit: str = ""
    signalled: bool = False
    # What the built program's standard error holds before it is signalled. The JVM is not held.
    native_report: bytes = b""
    # Text the JVM's output must hold, so that two runs that both miss the point do not pass.
    jvm_shows: tuple = ()

    def both(self, ctx):
        classes = ctx.classes(self.source, self.javac_flags)
        program = ctx.program(self.source, self.javac_flags, self.build_flags)
        main = pathlib.Path(self.source).stem
        jvm = ["java", *self.jvm_flags, "-cp", str(classes), main, *self.jvm_args]
        native = [str(program), *self.native_args]
        sides = []
        for side, cmd, limit in (("on-jvm", jvm, self.jvm_limit), ("on-bin", native, self.native_limit)):
            folder = ctx.folder(f"run/{self.name}/{side}")
            if self.setup:
                self.setup(folder)
            report = self.native_report if side == "on-bin" else b""
            start = functools.partial(run_signalled, report=report) if self.signalled else run
            try:
                ran = start(under(limit, cmd) if limit else cmd, folder, ctx.env(self.env, self.locales))
            finally:
                unlock(folder)
            (folder.parent / f"{side}.out").write_bytes(ran.out)
            (folder.parent / f"{side}.err").write_bytes(ran.err)
            sides.append(ran)
        return sides


@dataclass
class Same(Compared):
    status: int = 0

    def run(self, ctx):
        jvm, native = self.both(ctx)
        return judge_same(jvm, native, self.status, self.jvm_shows)


def judge_same(jvm, native, status, jvm_shows=()):
    outcome = Outcome("SAME" if jvm == native else "DIFFERENT", "SAME")
    if jvm != native:
        outcome.problems += diff_head(jvm, native)
    if jvm.status != status:
        outcome.problems.append(f"the JVM ended with status {jvm.status}, not {status}: {excerpt(jvm, 4)}")
    outcome.problems += missing(jvm_shows, jvm, "JVM's")
    return outcome


@dataclass
class Differs(Compared):
    shows: tuple = ()
    jvm_status: int = 0
    native_status: int = 1
    # Text the built program's output must not hold.
    absent: tuple = ()
    # Makes a line of figures from the two outputs.
    report: object = None
    # The whole standard output of each side, where a substring would not tell them apart.
    jvm_out: bytes | None = None
    native_out: bytes | None = None

    def run(self, ctx):
        jvm, native = self.both(ctx)
        outcome = judge_differs(jvm, native, self.shows, self.jvm_status, self.native_status, self.jvm_shows)
        outcome.problems += [f"the native output shows: {text!r}" for text in self.absent if text in native.text()]
        outcome.problems += judge_streams(jvm, native, self.jvm_out, self.native_out, self.native_report)
        if self.report:
            outcome.notes.append(self.report(jvm.out.decode(), native.out.decode()))
        return outcome


def judge_streams(jvm, native, jvm_out, native_out, native_report):
    """The exact standard output of each side, where one is given, and a report that the built
    program writes once to standard error and the JVM never does."""
    problems = [f"the {side} standard output is not {wanted!r}"
                for side, ran, wanted in (("JVM's", jvm, jvm_out), ("native", native, native_out))
                if wanted is not None and ran.out != wanted]
    if native_report:
        counts = native.err.count(native_report), jvm.err.count(native_report)
        if counts != (1, 0):
            problems.append(f"{native_report!r} is on standard error {counts[0]} times natively and "
                            f"{counts[1]} on the JVM, not once and never")
    return problems


def judge_differs(jvm, native, shows, jvm_status, native_status, jvm_shows=()):
    outcome = Outcome("SAME" if jvm == native else "DIFFERENT", "DIFFERENT")
    outcome.notes = [f"jvm    {excerpt(jvm)}", f"native {excerpt(native)}"]
    if jvm == native:
        outcome.problems.append("the two agree, so the difference this probe records is gone")
    if jvm.status != jvm_status:
        outcome.problems.append(f"the JVM ended with status {jvm.status}, not {jvm_status}")
    # More than one status, where the system chooses between them.
    allowed = native_status if isinstance(native_status, tuple) else (native_status,)
    if native.status not in allowed:
        outcome.problems.append(f"the built program ended with status {native.status}, "
                                f"not {' or '.join(map(str, allowed))}")
    outcome.problems += missing(shows, native, "native") + missing(jvm_shows, jvm, "JVM's")
    return outcome


@dataclass
class NativeOnly(Probe):
    shows: tuple = ()
    env: dict = field(default_factory=dict)
    locales: bool = False
    status: int = 0
    args: tuple = ()

    def run(self, ctx):
        program = ctx.program(self.source)
        ran = run([str(program), *self.args], ctx.folder(f"run/{self.name}"), ctx.env(self.env, self.locales))
        outcome = Outcome("NATIVE ONLY", "NATIVE ONLY", missing(self.shows, ran, "native"))
        if ran.status != self.status:
            outcome.problems.append(f"ended with status {ran.status}, not {self.status}: {excerpt(ran, 4)}")
        return outcome


@dataclass
class Refused(Probe):
    names: str | tuple[str, ...] = ""
    required_absence: str = ""

    def run(self, ctx):
        main = pathlib.Path(self.source).stem
        output = ctx.folder(f"run/{self.name}") / "program"
        done = ctx.compile(ctx.classes(self.source), main, output)
        outcome = Outcome("REFUSED" if done.status != 0 else "BUILDS", "REFUSED")
        outcome.notes = [excerpt(done, 1)]
        if done.status != 3:
            outcome.problems.append(f"the build ended with status {done.status}, not 3")
        if output.exists():
            outcome.problems.append("an executable was written")
        expected = [self.names] if isinstance(self.names, str) else self.names
        outcome.problems += missing(expected, done, "compiler's")
        return outcome


@dataclass
class NotOnMacos(Probe):
    """A probe that can't run on macOS, and why. The table holds it only there."""

    reason: str


@dataclass
class Check:
    """A probe that is a procedure of its own."""

    name: str
    verdict: str
    procedure: object
    used: tuple = ()

    def sources(self):
        return list(self.used)

    def run(self, ctx):
        problems = []
        self.procedure(ctx, ctx.folder(f"run/{self.name}"), problems)
        return Outcome(self.verdict if not problems else "NOT " + self.verdict, self.verdict, problems)


def expect(problems, ran, status, *shows):
    if ran.status != status:
        problems.append(f"ended with status {ran.status}, not {status}: {excerpt(ran, 4)}")
    problems += missing(shows, ran, "compiler's")


def unknown_option(ctx, folder, problems):
    done = run([ctx.brolgac, "--module-path", "x"], folder, ctx.env({}))
    expect(problems, done, 2, "unknown option `--module-path`")


def failed_link(ctx, folder, problems):
    classes = ctx.classes(HELLO)
    kept = folder / "kept"
    built(ctx.compile(classes, "Hello", kept))
    before = hashlib.sha256(kept.read_bytes()).hexdigest(), kept.stat().st_ino
    fake = folder / "fake-cc"
    fake.mkdir()
    (fake / "cc").write_text('#!/bin/sh\necho "fake cc fails" >&2\nexit 1\n')
    (fake / "cc").chmod(0o755)
    env = ctx.env({"PATH": f"{fake}:{os.environ['PATH']}"})
    done = run([ctx.brolgac, "-cp", str(classes), "--main", "Hello", *ctx.verify(), "-o", str(kept)],
               folder, env)
    expect(problems, done, 1, "fake cc fails")
    if (hashlib.sha256(kept.read_bytes()).hexdigest(), kept.stat().st_ino) != before:
        problems.append("the second build changed the output it could not link")


MODULAR = tuple(f"{OWN}/modular/{name}.java" for name in
                ("module-info", "app/Greeter", "app/English", "app/Main"))


def modular_provides(ctx, folder, problems):
    """A modular jar's `provides` is warned about, and the program then behaves as `java -cp` does."""
    env = ctx.env({})
    for cmd in (["javac", "-proc:none", "-d", "classes", *(str(ROOT / source) for source in MODULAR)],
                ["jar", "--create", "--file", "app.jar", "-C", "classes", "."]):
        done = run(cmd, folder, env)
        if done.status != 0:
            raise ProbeError(f"{cmd[0]} failed: {done.text()[:600]}")
    done = ctx.compile("app.jar", "app.Main", folder / "modular")
    built(done)
    expect(problems, done, 0, "module app provides app.Greeter with app.English")
    native = run([str(folder / "modular")], folder, env)
    on_class_path = run(["java", "-cp", "app.jar", "app.Main"], folder, env)
    on_module_path = run(["java", "-p", "app.jar", "-m", "app/app.Main"], folder, env)
    if native != on_class_path:
        problems.extend(diff_head(on_class_path, native))
    expect(problems, on_class_path, 0, "providers 0")
    expect(problems, on_module_path, 0, "providers 1")


READS = own("ReadsResource")


def unreadable_file(ctx, folder, problems):
    classes = folder / "classes"
    shutil.copytree(ctx.classes(READS), classes)
    secret = classes / "secret.txt"
    secret.write_text("data\n")
    secret.chmod(0)
    try:
        done = run([ctx.brolgac, "-cp", "classes", "--main", "ReadsResource", "-o", "reads"],
                   folder, ctx.env({}))
    finally:
        secret.chmod(0o644)
    expect(problems, done, 1, "cannot read classes/secret.txt on the class path: Permission denied")


def not_utf8(ctx, folder, problems):
    classes = str(ctx.classes(HELLO))
    for args, status, shows in (
            (["-cp", classes, "--main", b"\xff", "-o", "a"], 2, "`--main` needs a UTF-8 value"),
            (["-cp", b"\xff", "--main", "Hello", "-o", "b"], 2, "does not exist")):
        done = run([ctx.brolgac, *args], folder, ctx.env({}))
        expect(problems, done, status, shows)
        if "panicked" in done.text():
            problems.append(f"the compiler panicked: {excerpt(done, 4)}")


def unsearchable_folder(ctx, folder, problems):
    """A folder above the build that cannot be searched may hold a brolga.toml."""
    project = folder / "top"
    inside = project / "sub"
    shutil.copytree(ctx.classes(HELLO), inside / "c")
    (project / "brolga.toml").write_text('[program]\nmax-heap = "1k"\n')
    # The shell starts inside the folder and then takes the permission away.
    cmd = ["sh", "-c", 'chmod 000 .. && exec "$0" "$@"', ctx.brolgac, "-cp", "c", "--main", "Hello",
           "-o", str(folder / "program")]
    try:
        done = run(cmd, inside, ctx.env({}))
    finally:
        project.chmod(0o755)
    expect(problems, done, 2, "cannot search", "for brolga.toml: Permission denied")


def default_build(ctx, folder, problems):
    """The one probe that builds as a user does, with no option added."""
    classes = ctx.classes(HELLO)
    program = folder / "program"
    built(run([ctx.brolgac, "-cp", str(classes), "--main", "Hello", "-o", str(program)],
              folder, ctx.env({})))
    jvm = run(["java", "-cp", str(classes), "Hello"], folder, ctx.env({}))
    native = run([str(program)], folder, ctx.env({}))
    if native != jvm:
        problems.extend(diff_head(jvm, native))


def compile_java(ctx, folder, classes, files):
    """Compiles `files`, a mapping of file name to source text, into `classes`."""
    folder.mkdir()
    for name, text in files.items():
        (folder / name).write_text(text)
    done = run(["javac", "-nowarn", "-proc:none", "-cp", str(classes), "-d", str(classes),
                *(str(folder / name) for name in files)], folder, ctx.env({}))
    if done.status != 0:
        raise ProbeError(f"javac failed: {done.text()[:600]}")


def both_classes(ctx, folder, classes, main):
    """Runs `main` from `classes` on the JVM and as a built program."""
    jvm = run(["java", "-cp", str(classes), main], folder, ctx.env({}))
    built(ctx.compile(classes, main, folder / "program"))
    return jvm, run([str(folder / "program")], folder, ctx.env({}))


def skewed_classes(ctx, folder, first, second):
    """Compiles `first` together, then replaces the classes of `second` alone, as a newer library
    jar does."""
    classes = folder / "classes"
    classes.mkdir()
    compile_java(ctx, folder / "first", classes, first)
    compile_java(ctx, folder / "second", classes, second)
    return classes


def version_skew(first, second, error, native_status, shows):
    """The JVM throws `error` on skewed classes, and the built program shows `shows`."""

    def procedure(ctx, folder, problems):
        jvm, native = both_classes(ctx, folder, skewed_classes(ctx, folder, first, second), "Main")
        expect(problems, jvm, 1, error)
        expect(problems, native, native_status, shows)

    return procedure


def refused_skew(first, second, error, *shows):
    """The JVM throws `error` on skewed classes, and the build is refused with a report that holds
    each of `shows`."""

    def procedure(ctx, folder, problems):
        classes = skewed_classes(ctx, folder, first, second)
        expect(problems, run(["java", "-cp", str(classes), "Main"], folder, ctx.env({})), 1, error)
        output = folder / "program"
        expect(problems, ctx.compile(classes, "Main", output), 3, *shows)
        if output.exists():
            problems.append("an executable was written")

    return procedure


# `Greeter` stops implementing `Greets`. The compiler may call an interface method directly when
# one implementer is left, and looks it up when two are, so each case has its own probe.
GREETER_V1 = {
    "Greets.java": "public interface Greets { String greet(); }\n",
    "Greeter.java": "public class Greeter implements Greets { public String greet() { return \"hello\"; } }\n",
    "Other.java": "public class Other implements Greets { public String greet() { return \"other\"; } }\n",
    "Third.java": "public class Third implements Greets { public String greet() { return \"third\"; } }\n",
    "Main.java": """public class Main {
    static Greets pick(int n) {
        if (n == 1) return new Other();
        return n == 2 ? new Third() : new Greeter();
    }
    public static void main(String[] args) { System.out.println(pick(args.length).greet()); }
}
""",
}
GREETER_V2 = {"Greeter.java": "public class Greeter { public String greet() { return \"hello\"; } }\n"}
LOST = "java.lang.IncompatibleClassChangeError"

SKEW_TWO_IMPLEMENTERS = version_skew(GREETER_V1, GREETER_V2, LOST, 1, LOST)

SKEW_ONE_IMPLEMENTER = version_skew(
    {**GREETER_V1, "Third.java": "public class Third {}\n", "Main.java": """public class Main {
    static Greets pick(int n) { if (n > 0) return new Other(); return new Greeter(); }
    public static void main(String[] args) { System.out.println(pick(args.length).greet()); }
}
"""}, GREETER_V2, LOST, 1, LOST)

SKEW_FINAL = version_skew(
    {"Config.java": "public class Config { public static int limit; }\n",
     "Main.java": """public class Main {
    public static void main(String[] args) { Config.limit = 5; System.out.println("limit " + Config.limit); }
}
"""},
    {"Config.java": "public class Config { public static final int limit; static { limit = 1; } }\n"},
    "java.lang.IllegalAccessError", 0, "limit 5")

SKEW_PRIVATE = refused_skew(
    {"Config.java": "public class Config { public static int limit() { return 5; } }\n",
     "Main.java": """public class Main {
    public static void main(String[] args) { System.out.println("limit " + Config.limit()); }
}
"""},
    {"Config.java": "public class Config { private static int limit() { return 1; } }\n"},
    "java.lang.IllegalAccessError", "error[UnprovenAccess]: Main.main",
    "this class may not access Config.limit(),")


UNBALANCED = (own("UnbalancedMonitors"), own("RewriteLocks"))


def unbalanced_monitors(ctx, folder, problems):
    classes = folder / "classes"
    shutil.copytree(ctx.classes(UNBALANCED[0]), classes)
    done = run(["java", "-cp", str(ctx.classes(UNBALANCED[1])), "RewriteLocks", str(classes / "Locks.class")],
               folder, ctx.env({}))
    if done.status != 0:
        raise ProbeError(f"RewriteLocks failed: {done.text()[:600]}")
    jvm = run(["java", "-cp", str(classes), "UnbalancedMonitors"], folder, ctx.env({}))
    expect(problems, jvm, 0, "enter only: threw", "exit only: threw")
    output = folder / "program"
    done = ctx.compile(classes, "UnbalancedMonitors", output)
    expect(problems, done, 3, "unstructured locking: a return while a lock is held")
    if output.exists():
        problems.append("an executable was written")


def strace(*options):
    """The start of a command that runs a program with system calls tampered with."""
    if not shutil.which("strace"):
        raise ProbeError("strace is not installed")
    return ["strace", "-f", "-qq", "-o", "/dev/null", *options]


def with_calls(ctx, variables):
    """The environment in which macOS loads tests/release-probes/calls.c into a program, which
    makes the system calls that `variables` name slow or fail, as strace does on Linux. macOS
    drops the variable for its own programs, so `java` can't be the one in /usr/bin."""
    library = ctx.out / "calls.dylib"
    if not library.exists():
        done = run(["cc", "-dynamiclib", "-o", str(library), str(ROOT / OWN / "calls.c")], ctx.out, ctx.env({}))
        if done.status != 0:
            raise ProbeError(f"cc did not build calls.c: {done.text()[:300]}")
    return ctx.env({"DYLD_INSERT_LIBRARIES": str(library), **variables})


@contextlib.contextmanager
def other_file_system():
    """A folder on another file system than the output folder's."""
    if not MACOS:
        with tempfile.TemporaryDirectory(prefix="release-probe-", dir="/dev/shm") as folder:
            yield folder
        return
    home = tempfile.mkdtemp(prefix="release-probe-")
    image, mounted = f"{home}/volume.dmg", f"{home}/mounted"
    os.mkdir(mounted)
    try:
        hdiutil("create", "-quiet", "-size", "5m", "-volname", "probe", "-fs", "APFS", image)
        hdiutil("attach", "-quiet", "-nobrowse", "-noautoopen", "-mountpoint", mounted, image)
        try:
            yield mounted
        finally:
            hdiutil("detach", "-quiet", "-force", mounted)
    finally:
        # Removing the folder would empty a volume that is still mounted there.
        if os.path.ismount(mounted):
            raise ProbeError(f"a volume is still mounted on {mounted}; detach it and remove {home}")
        shutil.rmtree(home)


def hdiutil(verb, *args):
    done = subprocess.run(["/usr/bin/hdiutil", verb, *args], capture_output=True, text=True)
    if done.returncode != 0:
        raise ProbeError(f"hdiutil {verb} {args[-1]} failed: {done.stderr[:300]}")


LISTING = own("ListingFails")


def listing_failure(ctx, folder, problems):
    """The second read of a directory fails, after its entries have been read."""
    classes = ctx.classes(LISTING)
    program = ctx.program(LISTING)
    listed = folder.resolve() / "listed"
    listed.mkdir()
    (listed / "a").write_text("x")
    fail = ("-P", str(listed), "-e", "inject=getdents64:error=EIO:when=2")
    start, env = strace(*fail) if not MACOS else [], ctx.env({})
    if MACOS:
        env = with_calls(ctx, {"PROBE_FAIL_LISTING": str(listed)})
    jvm = run([*start, "java", "-cp", str(classes), "ListingFails", str(listed)], folder, env)
    native = run([*start, str(program), str(listed)], folder, env)
    expect(problems, jvm, 0, "file a\n", "postVisitDirectory with the failure")
    expect(problems, native, 0, "postVisitDirectory with the failure")
    if "file a" in native.text():
        problems.append(f"the built program visited entries of the failed directory: {excerpt(native, 4)}")


def locked_files(folder):
    """A file and a folder nobody may open, and a link that loops."""
    (folder / "locked").write_bytes(b"secret")
    (folder / "locked").chmod(0)
    (folder / "lockeddir").mkdir(mode=0)
    (folder / "loop").symlink_to("loop")


def random_access_folder(folder):
    locked_files(folder)
    (folder / "lnk").symlink_to("f.bin")


def link_tree(folder):
    """The folder `FilePathResolution` documents."""
    (folder / "real/sub").mkdir(parents=True)
    (folder / "other").mkdir()
    (folder / "real/f.txt").write_bytes(b"hello")
    for target, link in (("real", "ln"), ("ln", "ln2"), ("real/sub", "ln3"), ("real/sub/..", "up"),
                         ("../..", "real/sub/up"), ("nowhere", "dangling"), ("dangling", "tonowhere"),
                         ("loop2", "loop1"), ("loop1", "loop2"), ("self", "self")):
        (folder / link).symlink_to(target)
    (folder / "abs").symlink_to(folder.resolve() / "real")
    (folder / "noexec").mkdir(mode=0)


def pipe_folder(folder):
    os.mkfifo(folder / "pipe")


ABSENT = own("AbsentClass")


def absent_class(ctx, folder, problems):
    """The JVM loads a class when the code that names it runs; a build needs every one."""
    classes = folder / "classes"
    shutil.copytree(ctx.classes(ABSENT), classes)
    (classes / "Left.class").unlink()
    ran = run(["java", "-cp", str(classes), "AbsentClass"], folder, ctx.env({}))
    expect(problems, ran, 0, "ran")
    done = ctx.compile(classes, "AbsentClass", folder / "program")
    expect(problems, done, 3, "Left")


INVALID_CLASS = own("InvalidClass006")
UNSEEDED_RANDOM = fixture("UnseededRandom")
MOVE_RACES = fixture("FilesMoveRaces")
WRITE_WINDOW = fixture("WriteWindow")
RAW_ENUM_SET = own("RawEnumSet")
REGEX_SIGNAL_DELAY = own("RegexSignalDelay006")
CONCURRENT_ABSENT = (
    ("ForkJoinPool", own("ConcurrentAbsent"), "java.util.concurrent.ForkJoinPool"),
    ("CyclicBarrier", own("CyclicBarrierAbsent"), "java.util.concurrent.CyclicBarrier"),
    ("Phaser", own("PhaserAbsent"), "java.util.concurrent.Phaser"),
    ("Exchanger", own("ExchangerAbsent"), "java.util.concurrent.Exchanger"),
)


# The exact library API (or program native method) each refusal needs to remain absent.
# `check_mode.rs::release_refusals_still_name_missing_apis` checks these in `just check`.
REFUSAL_ABSENCES = {
    "Acls": "class java/nio/file/attribute/AclFileAttributeView",
    "ScheduledExecutors": "method java/util/concurrent/Executors.newScheduledThreadPool",
    "DelayedExecutor": "method java/util/concurrent/CompletableFuture.delayedExecutor",
    "ModuleQueries": "method java/lang/Class.getModule",
    "ClassFileApi": "method java/lang/classfile/ClassFile.of",
    "ClassLoading": "method java/lang/Class.forName",
    "FileChannels": "method java/nio/channels/FileChannel.open",
    "FlightRecorder": "class jdk/jfr/Recording",
    "Foreign": "method java/lang/foreign/Arena.ofAuto",
    "HijrahDates": "class java/time/chrono/HijrahDate",
    "Jmx": "method java/lang/management/ManagementFactory.getRuntimeMXBean",
    "Rmi": "class java/rmi/registry/LocateRegistry",
    "Observable": "class java/util/Observable",
    "Kdf": "method javax/crypto/KDF.getInstance",
    "Kem": "method javax/crypto/KEM.getInstance",
    "LibraryCallsNative": "native LibraryCallsNative$Task.run",
    "MethodHandle": "method java/lang/invoke/MethodHandles.publicLookup",
    "MissingJdkSuper": "super java/util/concurrent/ForkJoinPool",
    "MlDsa": "method java/security/KeyPairGenerator.getInstance",
    "NativeMethod": "native NativeMethod.probe",
    "Reflection": "method java/lang/Class.getDeclaredMethods",
    "Security": "method java/lang/System.getSecurityManager",
    "Serialization": "class java/io/ObjectOutputStream",
    "Socket": "method java/net/Socket.getChannel",
    "Watching": "class java/nio/file/WatchEvent$Kind",
    "SoftRef": "class java/lang/ref/SoftReference",
    "ConcurrentAbsent[ForkJoinPool]": "class java/util/concurrent/ForkJoinPool",
    "ConcurrentAbsent[CyclicBarrier]": "class java/util/concurrent/CyclicBarrier",
    "ConcurrentAbsent[Phaser]": "class java/util/concurrent/Phaser",
    "ConcurrentAbsent[Exchanger]": "class java/util/concurrent/Exchanger",
}


def invalid_class(ctx, folder, problems):
    """A JVM-unverifiable interface field can panic the compiler."""
    classes = folder / "classes"
    shutil.copytree(ctx.classes(INVALID_CLASS), classes)
    field_class = classes / "InvalidClass006I.class"
    field_data = bytearray(field_class.read_bytes())
    def u2(at):
        return int.from_bytes(field_data[at:at + 2], "big")
    at = 8
    count = u2(at)
    at += 2
    entry = 1
    while entry < count:
        tag = field_data[at]
        at += 1
        if tag == 1:
            size = u2(at)
            at += 2 + size
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            at += 4
        elif tag in (5, 6):
            at += 8
            entry += 1
        elif tag in (7, 8, 16, 19, 20):
            at += 2
        elif tag == 15:
            at += 3
        else:
            raise ProbeError(f"unexpected constant-pool tag {tag}")
        entry += 1
    at += 6  # class flags, this class, superclass
    interfaces = u2(at)
    at += 2 + interfaces * 2
    if u2(at) != 1:
        raise ProbeError("expected one interface field")
    at += 2
    access = u2(at)
    if not access & 0x0008:
        raise ProbeError("interface field is not static before the edit")
    field_data[at:at + 2] = (access & ~0x0008).to_bytes(2, "big")
    field_class.write_bytes(field_data)

    source = classes / "InvalidClass006.class"
    original = source.read_bytes()
    pattern = rb"\xbb..\x59\xb7..\x4b\xb2..\xac"
    matches = list(re.finditer(pattern, original, re.DOTALL))
    if len(matches) != 1:
        raise ProbeError(f"expected one field-read sequence, found {len(matches)}")
    code = matches[0].group()
    # Replace astore_0; getstatic with nop; getfield, leaving the receiver on stack.
    changed = code[:7] + b"\x00\xb4" + code[9:]
    source.write_bytes(original[:matches[0].start()] + changed + original[matches[0].end():])
    jvm = run(["java", "-cp", str(classes), "InvalidClass006"], folder, ctx.env({}))
    (folder / "jvm.out").write_bytes(jvm.out)
    (folder / "jvm.err").write_bytes(jvm.err)
    if jvm.status == 0 or "ClassFormatError" not in jvm.text():
        problems.append(f"the JVM did not reject the changed class: {excerpt(jvm)}")
    output = folder / "program"
    built_native = ctx.compile(classes, "InvalidClass006", output)
    (folder / "build.out").write_bytes(built_native.out)
    (folder / "build.err").write_bytes(built_native.err)
    if built_native.status != 101 or "no entry found for key" not in built_native.text():
        problems.append(f"the compiler did not show the known panic: {excerpt(built_native)}")
    if output.exists():
        problems.append("the panicking compiler wrote an executable")


def unseeded_random(ctx, folder, problems):
    """Unseeded generator choices change between runs; explicit seeds are repeatable."""
    program = ctx.program(UNSEEDED_RANDOM)
    data = folder / "previous.txt"
    for repeat in (0, 1):
        ran = run([str(program), str(data)], folder, ctx.env({}))
        (folder / f"run-{repeat}.out").write_bytes(ran.out)
        (folder / f"run-{repeat}.err").write_bytes(ran.err)
        if ran.status != 0:
            problems.append(f"unseeded run {repeat} failed: {excerpt(ran)}")
        if repeat:
            problems += missing(("Math repeats false", "StrictMath repeats false",
                                 "Random repeats false"), ran, "native")


def install_host(ctx, folder, problems):
    """The unpacked archive runs on the documented Linux and glibc baseline, or on macOS 15 or newer."""
    if MACOS:
        version = platform.mac_ver()[0]
        if platform.machine() != "arm64" or int(version.partition(".")[0]) < 15:
            problems.append(f"host is macOS {version} on {platform.machine()}, not 15 or newer on arm64")
        return starts(ctx, folder, problems)
    if platform.system() != "Linux" or platform.machine() != "x86_64":
        problems.append(f"host is {platform.system()} {platform.machine()}, not Linux x86_64")
    libc, version = platform.libc_ver()
    numbers = tuple(int(part) for part in version.split(".") if part.isdecimal())
    if libc != "glibc" or numbers < (2, 39):
        problems.append(f"host libc is {libc} {version}, below glibc 2.39")
    starts(ctx, folder, problems)


def starts(ctx, folder, problems):
    shown = run([ctx.brolgac, "--version"], folder, ctx.env({}))
    manifest = tomllib.loads((ROOT / "Cargo.toml").read_text())
    version = manifest["workspace"]["package"]["version"]
    if shown.status != 0 or f"brolgac {version}" not in shown.text():
        problems.append(f"the unpacked compiler did not start: {excerpt(shown)}")


def write_window(ctx, folder, problems):
    """One signal lets a blocked large stream write finish and its hook run."""
    program = ctx.program(WRITE_WINDOW)
    ran = run_signalled([str(program)], folder,
                        ctx.env({"MODE": "largeheld", "TARGET": "standard"}))
    (folder / "native.out").write_bytes(ran.out)
    (folder / "native.err").write_bytes(ran.err)
    if ran.status != 143:
        problems.append(f"the blocked write ended with {ran.status}, not 143: {excerpt(ran)}")
    problems += missing(("ready\n", "MARK", "hook\n", "hook done\n"), ran, "native")


def move_source_race(ctx, folder, problems):
    """A save over a copied source survives the later move cleanup. The move gives the source a name
    of its own before it removes it, so the delay is on every removal and not on the source's name.
    That name is there before and after the save, or the save came at another time."""
    program = ctx.program(MOVE_RACES)
    source = folder.resolve() / "source"
    source.write_text("first\n")
    with other_file_system() as other:
        if os.stat(other).st_dev == os.stat(folder).st_dev:
            raise ProbeError(f"{other if MACOS else '/dev/shm'} and the output folder are one file system")
        target = pathlib.Path(other) / "target"
        slow, env = [], ctx.env({})
        if MACOS:
            env = with_calls(ctx, {"PROBE_SLOW_UNLINK": str(source.parent)})
        else:
            slow = strace("-e", "inject=unlink,unlinkat:delay_enter=3000000")
        cmd = [*slow, str(program), "across", str(source), str(target)]
        with subprocess.Popen(cmd, cwd=folder, env=env, stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE) as child:
            deadline = time.monotonic() + 60
            while not (target.exists() and target.read_text() == "first\n"):
                if time.monotonic() > deadline or child.poll() is not None:
                    child.kill()
                    raise ProbeError("the copied target was not seen while the program ran")
                time.sleep(0.01)
            time.sleep(0.5)
            saved = folder / "saved"
            saved.write_text("second\n")
            before = list(source.parent.glob(".brolga-tmp-*"))
            saved.rename(source)
            if not before or list(source.parent.glob(".brolga-tmp-*")) != before:
                raise ProbeError("the save did not come while the move was removing the source")
            out, err = child.communicate(timeout=TIMEOUT)
        ran = Ran(child.returncode, out, err)
        (folder / "native.out").write_bytes(out)
        (folder / "native.err").write_bytes(err)
        expect(problems, ran, 0, "moved")
        if not source.exists() or source.read_text() != "second\n" or target.read_text() != "first\n":
            problems.append(f"later save was lost: source there: {source.exists()}, "
                            f"target holds {target.read_text()!r}")


def concurrent_absent(ctx, folder, problems):
    """Each missing concurrency API has its own build and refusal diagnostic."""
    for label, source, diagnostic in CONCURRENT_ABSENT:
        name = f"ConcurrentAbsent[{label}]"
        outcome = Refused(name, source, names=diagnostic,
                          required_absence=REFUSAL_ABSENCES[name]).run(ctx)
        (folder / f"{label}.txt").write_text("\n".join(outcome.notes + outcome.problems) + "\n")
        problems.extend(f"{label}: {problem}" for problem in outcome.problems)


def regex_signal_delay(ctx, folder, problems):
    """A signal waits behind bounded String regex backtracking before its hook runs."""
    program = ctx.program(REGEX_SIGNAL_DELAY)
    expired = threading.Event()
    with subprocess.Popen([str(program)], cwd=folder, env=ctx.env({}), stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE, bufsize=0) as child:
        def stop():
            if child.poll() is None:
                expired.set()
                child.kill()

        watchdog = threading.Timer(60, stop)
        watchdog.start()
        try:
            seen = child.stdout.readline()
            if seen != b"ready\n":
                problems.append(f"the match did not announce readiness: {seen!r}")
            time.sleep(0.5)
            if child.poll() is not None:
                problems.append("the match ended before the signal")
            else:
                child.send_signal(signal.SIGTERM)
            signalled_at = time.monotonic()
            hook_at = None
            while line := child.stdout.readline():
                seen += line
                if b"hook ran" in line and hook_at is None:
                    hook_at = time.monotonic()
            try:
                rest, err = child.communicate(timeout=1)
            except subprocess.TimeoutExpired:
                expired.set()
                child.kill()
                rest, err = child.communicate()
            seen += rest
        finally:
            watchdog.cancel()
    (folder / "native.out").write_bytes(seen)
    (folder / "native.err").write_bytes(err)
    if hook_at is not None:
        (folder / "timing.txt").write_text(f"signal_to_hook_s={hook_at - signalled_at:.3f}\n")
    if expired.is_set():
        problems.append("the bounded match exceeded the hard timeout of 60 seconds")
    if child.returncode != 143:
        problems.append(f"the signalled match ended with {child.returncode}, not 143")
    if hook_at is None:
        problems.append("the hook did not run")
    elif hook_at - signalled_at < 1.0:
        problems.append(f"the hook ran only {hook_at - signalled_at:.2f} s after the signal")
    if b"match finished false\nhook ran\n" not in seen:
        problems.append("the hook was not printed after the bounded match finished")


def language(tag, formats="en_US"):
    """The arguments with which macOS takes `tag` for the first preferred language, on both sides."""
    args = ("-AppleLanguages", f"({tag})", "-AppleLocale", formats)
    return {"jvm_args": args, "native_args": args}


def default_locale(variable, value):
    """Makes `value`, such as en_GB.UTF-8, the default locale of both sides."""
    if MACOS:
        return language(value.partition(".")[0].replace("_", "-"))
    return {"env": {variable: value}, "locales": True}


def add_macos_locales(add):
    for tag, formats, shown in (
            ("en-US", "en_US", "en_US"), ("en-GB", "en_US", "en_GB"), ("de-DE", "en_US", "de_DE"),
            ("fr-FR", "en_US", "fr_FR"), ("tr-TR", "en_US", "tr_TR"), ("en-CA", "en_US", "en_CA"),
            ("de", "fr_CA", "de_CA"), ("zh-Hant-TW", "en_US", "zh_TW_#Hant")):
        # The JVM ignores the variable, which names another locale, and so must the built program.
        other = "de_DE.UTF-8" if tag == "fr-FR" else "fr_FR.UTF-8"
        add(Same(f"DefaultLocale[{tag} {formats}]", fixture("DefaultLocale"), env={"LC_ALL": other},
                 **language(tag, formats), jvm_shows=(f"[{shown}] language=",)))
    for tag, shown in (("de-DE", "de_DE"), ("en-GB", "en_GB")):
        add(NativeOnly(f"DefaultLocaleMessage[{tag}]", fixture("DefaultLocaleMessage"),
                       args=language(tag)["native_args"], shows=(
                           f"format | number formatting data for locale {shown}. The locale {shown} comes from "
                           f"the system settings (AppleLanguages={tag}). Run the program with "
                           'JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US -Duser.script=", '
                           "or call Locale.setDefault(Locale.US) in it.", "US | 3")))
    add(NativeOnly("DefaultLocaleMessage[en-US]", fixture("DefaultLocaleMessage"),
                   args=language("en-US")["native_args"], shows=("format | 3\n", "US | 3")))


def add_linux_locales(add):
    for label, env, shown in (
            ("nothing set", {}, "en_US"),
            ("LC_ALL=C", {"LC_ALL": "C"}, "en_US"),
            ("LC_ALL=C.UTF-8", {"LC_ALL": "C.UTF-8"}, "en"),
            ("LC_ALL=en_US.UTF-8", {"LC_ALL": "en_US.UTF-8"}, "en_US"),
            ("LC_ALL=en_GB.UTF-8", {"LC_ALL": "en_GB.UTF-8"}, "en_GB"),
            ("LANG=de_DE.UTF-8", {"LANG": "de_DE.UTF-8"}, "de_DE"),
            ("LANG=fr_FR.UTF-8", {"LANG": "fr_FR.UTF-8"}, "fr_FR"),
            ("LANG=tr_TR.UTF-8", {"LANG": "tr_TR.UTF-8"}, "tr_TR"),
            ("LANG=en_CA.UTF-8", {"LANG": "en_CA.UTF-8"}, "en_CA"),
            ("LANG=xx_XX.UTF-8", {"LANG": "xx_XX.UTF-8"}, "en_US")):
        add(Same(f"DefaultLocale[{label}]", fixture("DefaultLocale"), env=env, locales=True,
                 jvm_shows=(f"[{shown}] language=",)))
    for variable in ("LANG", "LC_ALL", "LC_CTYPE"):
        add(NativeOnly(f"DefaultLocaleMessage[{variable}=de_DE.UTF-8]", fixture("DefaultLocaleMessage"),
                       env={variable: "de_DE.UTF-8"}, locales=True, shows=(
                           "format | number formatting data for locale de_DE. The locale de_DE comes from "
                           f"the environment ({variable}=de_DE.UTF-8). Run the program with LC_ALL=C.UTF-8, "
                           "or call Locale.setDefault(Locale.US) in it.", "US | 3")))
    add(NativeOnly("DefaultLocaleMessage[LC_ALL=en_GB.UTF-8]", fixture("DefaultLocaleMessage"),
                   env={"LC_ALL": "en_GB.UTF-8"}, locales=True, shows=(
                       "The locale en_GB comes from the environment (LC_ALL=en_GB.UTF-8)", "US | 3")))
    add(NativeOnly("DefaultLocaleMessage[LC_ALL=C.UTF-8]", fixture("DefaultLocaleMessage"),
                   env={"LC_ALL": "C.UTF-8"}, locales=True, shows=("format | 3\n", "US | 3")))


def probes():
    every = []
    add = every.append

    # What works.
    add(Same("Closed", own("Closed")))
    add(Same("MessageDate", own("MessageDate")))
    add(Same("MessageTime", own("MessageTime")))
    add(Same("AsyncFuture", own("AsyncFuture"), jvm_shows=("1",)))
    add(Same("Executor", own("Executor")))
    add(Same("Scoped", own("Scoped"), jvm_shows=("x\n",)))
    # Dropped inheritable thread locals of a live thread are freed: 40 MB pass through 8 MB.
    add(Same("RetainedInheritable006", own("RetainedInheritable006"), jvm_shows=("finished",),
             jvm_flags=("-Xmx8m",), env={"BROLGA_MAX_HEAP": "8m"}))
    add(Same("MapDefaultCalls", fixture("MapDefaultCalls")))
    add(Same("TreeMapRangeCompare", fixture("TreeMapRangeCompare")))
    add(Same("LoggingTc", fixture("LoggingTc"), jvm_shows=("[Tue Nov 14 22:13:20 UTC 2023] hello",)))
    add(Same("LoggingTime", fixture("LoggingTime"),
             jvm_shows=("time=2023-11-14T22:13:20.123Z[UTC] message=hello",)))
    add(Same("LoggingTz", fixture("LoggingTz"), jvm_shows=("[UTC] hello",)))
    add(Same("LoggingCallers", fixture("LoggingCallers"),
             jvm_shows=("LoggingCallers wrapperFormatted: formatted in a helper",)))

    # Builds, then differs.
    add(Differs("BritishNumberAndDate", own("BritishNumberAndDate"),
                shows=("number formatting data for locale en_GB",)))
    add(Differs("BritishMessageDate", own("BritishMessageDate"), **default_locale("LC_ALL", "en_GB.UTF-8"),
                shows=("date formatting data for locale en_GB",)))
    add(Differs("MessageDateLocale", "tests/status/MessageDateLocale.java", native_status=0,
                shows=("date formatting data for locale en_GB",)))
    add(Differs("CurrencyNames", own("CurrencyNames"), native_status=0, shows=("USD\n",), native_out=b"USD\nUSD\n"))
    if MACOS:
        add(Same("DefaultLocaleDate", own("DefaultLocaleDate"), **language("en-US"), jvm_shows=("en_US 12/11/26",)))
    else:
        add(Same("DefaultLocaleDate", own("DefaultLocaleDate"), jvm_shows=("en 12/11/26",)))
    add(Differs("FrenchDate", own("FrenchDate"), shows=("Date-time text for locale fr_FR",)))
    add(Differs("FrenchNumber", own("FrenchNumber"), shows=("number formatting data for locale fr_FR",)))
    add(Differs("LocaleExtension", own("LocaleExtension"),
                shows=("UnsupportedOperationException: localized date and time formatting for locale en_US_#u-rg-gbzzzz",)))
    add(Differs("LocaleExtensions006", own("LocaleExtensions006"),
                shows=("en-US-u-nu-thai|en-US-u-nu-thai|true|en-US", "x-abc|x-abc|true|und",
                       "equals|en-US|en-US-u-nu-thai|false", "UnsupportedOperationException: localized date and time formatting"),
                jvm_shows=("en-US-u-nu-thai|en-US-u-nu-thai|true|en-US", "x-abc|x-abc|true|und",
                           "equals|en-US|en-US-u-nu-thai|false")))
    add(Differs("LoggingMessageDate", own("LoggingMessageDate"), native_status=0,
                shows=("UnsupportedOperationException: date elements in log messages",)))
    add(Differs("LoggingZoneOption", "tests/status/LoggingZoneOption.java", native_status=0,
                env={"JAVA_TOOL_OPTIONS": '-Djava.util.logging.SimpleFormatter.format="[%1$tZ] %5$s%n"'},
                shows=("INFO: hello", "zone data not linked, using default format"), jvm_shows=("[UTC] hello",)))
    add(Differs("MaxMemory", own("MaxMemory"), native_status=0, shows=("maxMemory ",)))
    add(Differs("OtherCharset", own("OtherCharset"), shows=("UnsupportedCharsetException: windows-1252",)))
    add(Same("RawEnumSet", RAW_ENUM_SET, jvm_shows=("of rejected\nrange rejected\n",)))
    add(Differs("SystemProperty", own("SystemProperty"), jvm_flags=("-Dgreeting=hi",),
                native_args=("-Dgreeting=hi",), native_status=0, shows=("greeting=null",),
                jvm_shows=("greeting=hi",)))
    add(Differs("ZoneNameParsing", own("ZoneNameParsing"), native_status=0,
                shows=("Time-zone names for locale en_GB",)))
    add(Differs("DateGaps", fixture("DateGaps"), native_status=0,
                shows=("a end rule that can fall in the next or the previous year",
                       "a start rule that can fall in the next or the previous year",
                       "SimpleDateFormat.setNumberFormat with another number format is not in this build")))
    add(Differs("FinalSigma", "tests/status/FinalSigma.java", native_status=0,
                shows=("0041 0030 03A3 -> 0061 0030 03C3",),
                jvm_shows=("0041 0030 03A3 -> 0061 0030 03C2",)))
    add(Same("FormatTime", own("FormatTime"), jvm_shows=("date March", "long January")))
    add(Differs("CurrencyNuProbe", own("CurrencyNuProbe"),
                shows=("en-Dsrt-US-u-nu-latn|en-Dsrt-US-u-nu-latn|format=US$\u00a01.00|parse=1/8/-1",
                       "UnsupportedOperationException: number formatting for locale en_US_#Dsrt_u-nu-arab"),
                jvm_shows=("en-Dsrt-US-u-nu-arab|en-Dsrt-US-u-nu-arab|format=١٫٠٠\u00a0US$|parse=null/0/0",)))
    add(Same("Error819", own("Error819"), jvm_shows=("en-US $x.xx null 0 0",)))
    add(Differs("Update819", own("Update819"), native_status=0,
                shows=("root parse PS=java.lang.UnsupportedOperationException\n",),
                jvm_shows=("root parse PS=null/1/1/America/Los_Angeles\n",)))
    add(Differs("Zone819", own("Zone819"), native_status=0,
                shows=("rootSymbols [ bogus] java.lang.UnsupportedOperationException\n",),
                jvm_shows=("rootSymbols [ bogus] null 0 1\n",)))
    add(Same("ZoneState387Probe", own("ZoneState387Probe"),
             jvm_shows=("reformat|en-US|America/New_York|false|yyyy-MM-dd z|2024-01-01 GMT|14|-1|"
                        "America/New_York|1704067200000|2023-12-31 EST",)))
    add(Same("StockOrder385", own("StockOrder385"), jvm_shows=("z z|GMT PST|7|-1|America/Los_Angeles|28800000",)))

    add(Differs("FarZones", own("FarZones"), native_status=0, shows=("Africa/Windhoek offset minutes",)))
    add(Same("FarZonesJavaTime", own("FarZonesJavaTime")))
    add(Differs("RootZoneNames", own("RootZoneNames"), native_status=0,
                shows=("zone rows unsupported\n", "zone name unsupported\n"),
                jvm_shows=("zone rows true\n", "zone name true\n")))
    add(Differs("WeekOfWeekYear", own("WeekOfWeekYear"), native_status=0, shows=("thai 1\n", "minguo 1\n"),
                jvm_shows=("thai 53\n", "minguo 53\n")))

    add(Check("SkewedInterfaceTwoImplementers", "SAME", SKEW_TWO_IMPLEMENTERS))
    add(Check("SkewedInterfaceOneImplementer", "SAME", SKEW_ONE_IMPLEMENTER))

    # Known defects, and what a release lacks of a feature it has.
    add(Check("SkewedFinalWrite", "WRITES", SKEW_FINAL))
    add(Check("SkewedPrivateCall", "REFUSED", SKEW_PRIVATE))
    add(Check("RegexSignalDelay006", "DELAYED HOOK", regex_signal_delay, (REGEX_SIGNAL_DELAY,)))
    add(Check("InvalidClass006", "INVALID CLASS GAP", invalid_class, (INVALID_CLASS,)))
    add(Check("UnseededRandom", "VARIES", unseeded_random, (UNSEEDED_RANDOM,)))
    add(Check("InstallHost", "RUNS", install_host))
    add(Check("WriteWindow", "HOOK RUNS", write_window, (WRITE_WINDOW,)))
    add(Check("MoveSourceRace", "SOURCE SURVIVES", move_source_race, (MOVE_RACES,)))
    add(Check("ListingFailure", "DIFFERS", listing_failure, (LISTING,)))

    # Threads and executors.
    def differs(name, shows, jvm_shows=(), native_status=0, **kw):
        add(Differs(name, own(name), shows=shows, jvm_shows=jvm_shows, native_status=native_status, **kw))

    differs("ThreadsTakeTurns", ("while main computed: false",), ("while main computed: true",))
    # At the limit of CPU time Linux sends SIGKILL, and macOS sends SIGXCPU first.
    differs("SpinOnFlag", (), ("seen",), native_status=(-9, -signal.SIGXCPU) if MACOS else -9, native_limit="-t 2", absent=("seen",))
    add(NativeOnly("WaiterOrder", own("WaiterOrder"), shows=("lock 1 2 3\n", "monitor 1 2 3\n")))
    differs("ThreadIds", ("main 1\n", "first 2\n", "Thread[#2,Thread-0,5,main]"))
    differs("LockBlocker", ("await java.util.concurrent.locks.", "lock java.util.concurrent.locks.ReentrantLock\n"),
            ("NonfairSync", "ConditionObject"))
    add(Same("AwaitNanosFarPast", own("AwaitNanosFarPast"), jvm_shows=("Long.MIN_VALUE: true",)))
    add(Same("ChmLookupRestarts", own("ChmLookupRestarts"), jvm_shows=("equals calls: 1\n",)))
    # Both end through the hook. Only the built program first reports that every thread waits.
    differs("HookAllWaiting", (), jvm_status=143, native_status=143, signalled=True,
            native_report=b"Deadlock: no runnable threads", jvm_out=b"ready\nhook ran\n",
            native_out=b"ready\nhook ran\n")
    differs("UnreachableExecutor", ("worker ended: false", "Deadlock: no runnable threads"),
            ("worker ended: true",), native_status=1)
    add(Same("ShutdownInterrupts", own("ShutdownInterrupts"),
             jvm_shows=("idle: true\nterminated: true\ninterrupt was called: true\n",)))
    add(Same("NullThreadFactory", own("NullThreadFactory"), jvm_shows=("accepted, queued: 1\n",)))
    add(Same("WrappingThreadFactory", own("WrappingThreadFactory"), jvm_shows=("terminated: false",)))
    differs("FactorySameThread", ("terminated before the first task ended: false",),
            ("terminated before the first task ended: true",))
    differs("FactoryHashThrows", ("terminated: true",))
    add(Same("CommonPoolCondition", own("CommonPoolCondition"), jvm_shows=("the signalling task ran",)))
    differs("ExecutorNames", (),
            jvm_out=b"java.util.concurrent.Executors$AutoShutdownDelegatedExecutorService\n",
            native_out=b"java.util.concurrent.Executors$SingleThread\n")
    differs("ConcurrentOrder", ("[zebra, apple, mango, kiwi, banana]",))
    differs("LibraryLogSource", ("hello",), ("forEach: hello",))
    # An implicit NullPointerException has no message here. One that code wrote keeps its own.
    add(Same("ImplicitNpeMessage", own("ImplicitNpeMessage"), jvm_shows=(
        'field write: [Cannot assign field "value" because "ImplicitNpeMessage.node" is null]',
        'unboxing: [Cannot invoke "java.lang.Integer.intValue()" because "ImplicitNpeMessage.boxed" is null]',
        "explicit: [own text]", "explicit none: <null>")))
    add(Differs("ThreadOtherStack", "tests/status/ThreadOtherStack.java", native_status=0,
                shows=("frames: false\n",), jvm_shows=("frames: true\n",),
                native_out=b"frames: false\n", jvm_out=b"frames: true\n"))
    add(Differs("CurrencySymbol", own("CurrencySymbol"), native_status=0, shows=("USD\n",), native_out=b"USD\n"))
    differs("LocaleDisplayName", ("UnsupportedOperationException",), native_status=1)
    differs("BlockingPipe", ("ready",), ("read 7",), native_status=143, signalled=True, absent=("read 7",),
            setup=pipe_folder)
    add(Same("OpenWindow", fixture("OpenWindow"), env={"OPEN_WINDOW_PATH": "pipe"},
             setup=pipe_folder, signalled=True, status=143, jvm_shows=("ready\nhook ran",)))

    # Shutdown hooks while another thread is at work.
    for name, status, printed in (
            ("HookWaitsForMain", 143, "main's last work\nhook done\n"),
            ("HookJoinsHook", 0, "first hook done\nsecond hook ran after the join\n"),
            ("HookReadsLocked", 143, "hook read 1 1\n"),
            ("HookReadsHalfInit", 143, "hook read 1 1\n")):
        add(Same(name, own(name), status=status, signalled=status == 143, jvm_shows=(printed,)))

    # A full address space, thread groups, the listing of all stack traces, file stores and
    # relative paths have differential tests and no probe here:
    # runtime::a_deep_call_with_the_address_space_full_throws_and_runs_hooks,
    # runtime::thread_groups_and_stack_trace_listing_match_openjdk,
    # io::file_store_matches_openjdk and io::default_file_system_members_match_openjdk.
    # What does not build.
    for name, names in (
            ("Acls", "java.nio.file.attribute.AclFileAttributeView"),
            ("ScheduledExecutors", "Executors.newScheduledThreadPool("),
            ("DelayedExecutor", "CompletableFuture.delayedExecutor("),
            ("ModuleQueries", "Class.getModule("),
            ("ClassFileApi", "ClassFile.of("),
            ("ClassLoading", "Class.forName("),
            ("FileChannels", "FileChannel.open("),
            ("FlightRecorder", "jdk.jfr.Recording"),
            ("Foreign", "Arena.ofAuto("),
            ("HijrahDates", "HijrahDate.from("),
            ("Jmx", "ManagementFactory.getRuntimeMXBean("),
            ("Rmi", "LocateRegistry.getRegistry("),
            ("Observable", "java.util.Observable"),
            ("Kdf", "KDF.getInstance("),
            ("Kem", "KEM.getInstance("),
            ("LibraryCallsNative", ("error[NativeMethod]", "LibraryCallsNative$Task.run()")),
            ("MethodHandle", "MethodHandles.publicLookup("),
            ("MissingJdkSuper", "extends the JDK class java/util/concurrent/ForkJoinPool"),
            ("MlDsa", "KeyPairGenerator.getInstance("),
            ("NativeMethod", ("error[NativeMethod]", "NativeMethod.probe()")),
            ("Reflection", "Class.getDeclaredMethods("),
            ("Security", "System.getSecurityManager("),
            ("Serialization", "java.io.ObjectOutputStream"),
            ("Socket", "Socket.getChannel("),
            ("Watching", "java.nio.file.WatchEvent$Kind"),
            ("SoftRef", "java.lang.ref.SoftReference")):
        source = f"tests/status/{name}.java" if name in {"ScheduledExecutors", "DelayedExecutor", "ModuleQueries", "Rmi", "Observable"} else own(name)
        add(Refused(name, source, names=names, required_absence=REFUSAL_ABSENCES[name]))
    add(Check("AbsentClass", "REFUSED", absent_class, (ABSENT,)))
    add(Check("ConcurrentAbsent", "REFUSED ALL", concurrent_absent,
              tuple(source for _, source, _ in CONCURRENT_ABSENT)))
    add(Check("UnbalancedMonitors", "REFUSED", unbalanced_monitors, UNBALANCED))

    # The compiler's command line.
    add(Check("DefaultBuild", "SAME", default_build, (HELLO,)))
    add(Check("ModulePathOption", "REFUSED", unknown_option))
    add(Check("FailedLink", "OUTPUT KEPT", failed_link, (HELLO,)))
    add(Check("ModularProvides", "WARNED", modular_provides, MODULAR))
    add(Check("UnreadableClassPathFile", "NAMED", unreadable_file, (READS,)))
    add(Check("ArgumentNotUtf8", "REPORTED", not_utf8, (HELLO,)))
    add(Check("UnsearchableFolder", "NAMED", unsearchable_folder, (HELLO,)))

    # Library and runtime.
    for name in ("LocksOneThread", "LocksBoundaries", "BigDecimalNearScaleLimits", "RandomGeneratorDefaults",
                 "RandomSequences", "RandomDistributions", "TimeLocalizedStyles", "TimeLaterMembers",
                 "TimeDayPeriods", "TimeInstantSource", "TimeLocalizedBy", "DateParsing",
                 "CalendarBuilders", "SimpleTimeZones", "ConcatThrowingToString", "ObjectToStringHash",
                 "StringInternIdentity", "Latin9Charset"):
        add(Same(name, fixture(name)))
    add(Same("TimeLocalizedTemplates", fixture("TimeLocalizedTemplates"), env={"TEMPLATE_STEP": "1"}))
    add(Same("ArraySizeLimit", fixture("ArraySizeLimit"), jvm_flags=("-Xmx64m",),
             build_flags=("--max-heap", "64m")))
    add(Same("StripParity", fixture("StripParity"), status=1))
    add(Same("ShutdownHooks[exitDeepInHook]", fixture("ShutdownHooks"), env={"MODE": "exitDeepInHook"},
             status=27))
    for name in ("InvokeSpecialNull", "InvokeSpecialNullTrap"):
        add(Same(name, fixture(name), javac_flags=("--release", "8")))
    add(Same("FileRandomAccess", fixture("FileRandomAccess"), setup=random_access_folder))
    add(Same("FilePathResolution", fixture("FilePathResolution"), setup=link_tree))
    if MACOS:
        add(NotOnMacos("SystemMemoryBuffers", fixture("SystemMemoryBuffers"),
                       "macOS 27.2 refuses the address-space limit (ulimit -v 64000), because a process "
                       "maps more than that when it starts"))
        for limit in ("unlimited", "274877906944"):
            add(NotOnMacos(f"StackLimit[{limit}]", HELLO,
                           "macOS 27.2 allows no stack limit above 65520 KB, which StackLimit[65520] covers"))
    else:
        add(Same("SystemMemoryBuffers", fixture("SystemMemoryBuffers"), jvm_flags=("-Xmx16m", "-XX:+UseSerialGC"),
                 native_limit="-v 64000"))
    for limit in ("8192", "65520") if MACOS else ("8192", "unlimited", "274877906944"):
        add(Same(f"StackLimit[{limit}]", HELLO, jvm_limit=f"-s {limit}", native_limit=f"-s {limit}"))

    # Programs that wait to be signalled.
    for mode in ("nanos", "time", "until", "writeNanos", "writeTime"):
        add(Same(f"LocksSignalled[{mode}]", fixture("LocksSignalled"), env={"MODE": mode}, signalled=True,
                 status=143))
    add(Same("SyncPoll[exit]", fixture("SyncPoll"), env={"MODE": "exit"}, status=27))
    for mode in ("spin", "throwing", "calling"):
        add(Same(f"SyncPoll[{mode}]", fixture("SyncPoll"), env={"MODE": mode}, signalled=True, status=143))

    waits = "would wait for another thread, which these locks do not support yet"
    add(NativeOnly("LocksWouldWait", fixture("LocksWouldWait"), shows=(
        f"await: java.lang.Error: Condition.await {waits}",
        f"write lock while reading: java.lang.Error: ReentrantReadWriteLock.WriteLock.lock {waits}")))

    # The default locale that the environment sets, or on macOS the language settings.
    add_macos_locales(add) if MACOS else add_linux_locales(add)

    # The line holds the encoding of standard output, then the default charset, which stays UTF-8.
    for value, charset in (("C.UTF-8", "UTF-8"), ("C", "US-ASCII" if MACOS else "ANSI_X3.4-1968")):
        add(Same(f"Encoding[LC_ALL={value}]", own("Encoding"), env={"LC_ALL": value},
                 jvm_shows=(f"{charset} UTF-8",)))
    if MACOS:
        # The system has this locale, under a name of its own.
        add(Same("Latin9Locale", fixture("Latin9Locale"), env={"LC_ALL": "en_US.ISO8859-15"},
                 jvm_shows=("native.encoding=ISO8859-15",)))
    else:
        add(Same("Latin9Locale", fixture("Latin9Locale"), env={"LC_ALL": "en_US.ISO-8859-15"}, locales=True,
                 jvm_shows=("native.encoding=ISO-8859-15",)))
    add(Same("LocaleCaseMapping", fixture("LocaleCaseMapping"), **default_locale("LANG", "tr_TR.UTF-8")))
    return every


# The privileged probes. A privileged program ignores the runtime's variables and prints no
# backtrace. Each has a control run without the privilege, which shows the setup can see the thing
# the privileged run must not do.
PRIVILEGED = own("Privileged")
RUNTIME_VARIABLES = ("BROLGA_MAX_HEAP", "BROLGA_STACK_SIZE", "JRT_GC_STRESS", "JAVA_TOOL_OPTIONS")
LINUX_PRIVILEGED = ("PrivilegedVariables", "PrivilegedBacktrace")
MACOS_PRIVILEGED = ("PrivilegedVariables", "PrivilegedRemoved")
PRIVILEGED_PROBES = MACOS_PRIVILEGED if MACOS else LINUX_PRIVILEGED
BACKTRACE = {"RUST_BACKTRACE": "full"}
# What a privileged program on macOS removes from its environment. No address space limit makes the
# runtime's own allocation fail there, so the program says which of them it still has.
REMOVED = {"RUST_BACKTRACE": "full", "PATH_LOCALE": "/var/empty"}
# Starts a program and passes its own raised id on. macOS clears its flag for that program, so only
# the ids still show the privilege.
WRAPPER = "#include <unistd.h>\nint main(int c, char **v) { return c < 2 ? 2 : execv(v[1], v + 1); }\n"


def privileged_cases(limit):
    """(name, variables, ulimit) of each run."""
    return [*((name, {name: "not-a-value"}, "") for name in RUNTIME_VARIABLES),
            ("backtrace", BACKTRACE, f"-v {limit}")]


def allocation_failure_limit(ctx, program, folder):
    """An address space limit in KiB under which the runtime's own allocation fails, and the
    unprivileged program prints a backtrace for it. It depends on the size of the program. Such
    limits can span only a few pages, so the search tries every page."""
    for limit in range(2000, 64001, 4):
        text = run(under(f"-v {limit}", [str(program)]), folder, ctx.env(BACKTRACE)).text()
        if "memory allocation of " in text and "stack backtrace:" in text:
            return limit
    raise ProbeError("no address space limit made the program print a backtrace without privileges")


def variable_controls(ctx, program, folder):
    """What the unprivileged program does wrong: each bad variable has to stop it."""
    return [f"control: the program did not notice a bad {name}" for name in RUNTIME_VARIABLES
            if run([str(program)], folder, ctx.env({name: "not-a-value"})).status == 0]


def judge_privileged(mechanism, limit, controls, results):
    """The outcomes of both privileged probes. `results` maps each case's name to its privileged
    run, and `controls` lists what was wrong with the unprivileged runs."""
    variables = Outcome("IGNORED", "IGNORED", list(controls))
    backtrace = Outcome("NO BACKTRACE", "NO BACKTRACE")
    for name in RUNTIME_VARIABLES:
        if results[name].status != 0:
            variables.problems.append(f"{mechanism} read {name}: {excerpt(results[name], 4)}")
    ran = results["backtrace"]
    if "memory allocation of " not in ran.text():
        backtrace.problems.append(f"{mechanism}: no allocation failed under ulimit -v {limit}: {excerpt(ran, 4)}")
    if "stack backtrace:" in ran.text() or "0x" in ran.text():
        backtrace.problems.append(f"{mechanism} printed a backtrace: {excerpt(ran, 6)}")
    variables.notes.append(f"{mechanism} copy")
    backtrace.notes.append(f"ulimit -v {limit}; {mechanism} {excerpt(ran, 3)}")
    for outcome, failed in ((variables, "READ"), (backtrace, "BACKTRACE")):
        if outcome.problems:
            outcome.verdict = failed
    return dict(zip(LINUX_PRIVILEGED, (variables, backtrace)))


def macos_cases():
    """(name, variables, arguments) of each run on macOS."""
    return [*((name, {name: "not-a-value"}, []) for name in RUNTIME_VARIABLES),
            ("removed", REMOVED, list(REMOVED))]


def judge_macos(controls, plain, runs, notes=()):
    """The outcomes of both privileged probes on macOS. `plain` is the unprivileged run of the
    removed variables. `runs` maps each way to raise the privilege to its runs by case."""
    variables = Outcome("IGNORED", "IGNORED", list(controls), [*runs, *notes])
    removed = Outcome("REMOVED", "REMOVED", [], [*runs, *notes])
    kept = missing([f"{name}={value}" for name, value in REMOVED.items()], plain, "control")
    removed.problems += kept
    for way, results in runs.items():
        for name in RUNTIME_VARIABLES:
            if results[name].status != 0:
                variables.problems.append(f"{way}: read {name}: {excerpt(results[name], 4)}")
        gone = [f"{name}=null" for name in REMOVED]
        removed.problems += missing(gone, results["removed"], way)
    for outcome, failed in ((variables, "READ"), (removed, "KEPT")):
        if outcome.problems:
            outcome.verdict = failed
    return dict(zip(MACOS_PRIVILEGED, (variables, removed)))


def macos_commands(folder, program, copies):
    """The command of each way to start `program` with more privilege. `copies` holds the way's name,
    the bytes of the file that raises the privilege, its owner, group and mode. A file other than
    the program is the wrapper, which starts a plain copy."""
    plain = folder / "plain"
    plain.write_bytes(program)
    plain.chmod(0o755)
    commands = {}
    for number, (way, data, owner, group, mode) in enumerate(copies):
        copy = folder / f"copy-{number}"
        copy.write_bytes(data)
        os.chown(copy, owner, group)
        # After chown, which clears the bit.
        copy.chmod(mode)
        commands[way] = [str(copy)] if data == program else [str(copy), str(plain)]
    return commands


def macos_wrapper(folder):
    """The wrapper, built with the C compiler that brolgac links with."""
    source, built = folder / "wrapper.c", folder / "wrapper"
    source.write_text(WRAPPER)
    done = subprocess.run(["cc", "-o", str(built), str(source)], capture_output=True, text=True)
    if done.returncode != 0:
        raise ProbeError(f"cc did not build the wrapper: {done.stderr[:300]}")
    return built


def macos_controls(ctx, program, folder):
    return (variable_controls(ctx, program, folder),
            run([str(program), *REMOVED], folder, ctx.env(REMOVED)))


def second_group(gid, groups):
    """A group the caller is in other than its own, or None. Running a set-group-ID program of the
    caller's own group changes no identity, so the kernel would not set AT_SECURE."""
    return min((group for group in groups if group != gid), default=None)


def setgid_obstacle(group, mount_flags, status):
    """Why a set-group-ID copy would not be privileged here, or None. `mount_flags` are those of
    the copy's file system and `status` is the text of /proc/self/status."""
    if group is None:
        return "the caller is in no second group"
    if mount_flags & os.ST_NOSUID:
        return f"{SETGID_PARENT} is mounted nosuid"
    if "NoNewPrivs:\t1" in status:
        return "this process has no_new_privs set"
    return None


# Not the scratch folder, because the system temporary folder is often mounted nosuid.
SETGID_PARENT = "/var/tmp"


def run_setgid(ctx):
    """The outcomes of the privileged probes with a set-group-ID copy, or the reason this machine
    cannot make one."""
    group = second_group(os.getgid(), os.getgroups())
    status = "" if MACOS else pathlib.Path("/proc/self/status").read_text()
    obstacle = setgid_obstacle(group, os.statvfs(SETGID_PARENT).f_flag, status)
    if obstacle:
        return obstacle
    program = ctx.program(PRIVILEGED)
    folder = ctx.folder("run/privileged")
    if MACOS:
        return run_setgid_macos(ctx, program, folder, group)
    limit = allocation_failure_limit(ctx, program, folder)
    with tempfile.TemporaryDirectory(prefix="release-probe-setgid-", dir=SETGID_PARENT) as work:
        copy = pathlib.Path(work) / "program"
        shutil.copyfile(program, copy)
        try:
            os.chown(copy, -1, group)
        except OSError as error:
            return f"cannot give a file to group {group}: {error.strerror}"
        # After chown, which clears the bit. Without group execute the bit changes no identity.
        copy.chmod(0o2750)
        results = {}
        for name, variables, ulimit in privileged_cases(limit):
            cmd = under(ulimit, [str(copy)]) if ulimit else [str(copy)]
            results[name] = run(cmd, folder, ctx.env(variables))
    return judge_privileged("set-group-ID", limit, variable_controls(ctx, program, folder), results)


def run_setgid_macos(ctx, program, folder, group):
    wrapper = macos_wrapper(folder)
    data = program.read_bytes()
    with tempfile.TemporaryDirectory(prefix="release-probe-setgid-", dir=SETGID_PARENT) as work:
        try:
            commands = macos_commands(pathlib.Path(work), data, [
                ("set-group-ID copy", data, -1, group, 0o2750),
                ("set-group-ID wrapper", wrapper.read_bytes(), -1, group, 0o2750)])
        except PermissionError as error:
            return f"cannot give a file to group {group}: {error.strerror}"
        runs = {way: {name: run([*cmd, *arguments], folder, ctx.env(variables))
                      for name, variables, arguments in macos_cases()}
                for way, cmd in commands.items()}
    note = "the caller is in the group, so this tests only the comparison of ids, not issetugid()"
    return judge_macos(*macos_controls(ctx, program, folder), runs, [note])


def run_setuid(ctx):
    """The outcomes of the privileged probes with a set-user-ID copy, with one call to sudo."""
    program = ctx.program(PRIVILEGED)
    folder = ctx.folder("run/privileged")
    if MACOS:
        controls, plain = macos_controls(ctx, program, folder)
        runs = {way: ran_by_root(results)
                for way, results in sudo_step(program, macos_wrapper(folder)).items()}
        return judge_macos(controls, plain, runs)
    limit = allocation_failure_limit(ctx, program, folder)
    controls = variable_controls(ctx, program, folder)
    return judge_privileged("set-user-ID", limit, controls, ran_by_root(sudo_step(program, limit)))


def ran_by_root(results):
    return {name: Ran(r["status"], r["out"].encode(), r["err"].encode()) for name, r in results.items()}


def sudo_step(program, extra):
    """What `privileged_step` prints for `program` and its other argument."""
    # sudo asks for the password on the terminal. Nothing here reads or passes one. With -k it
    # ignores a cached ticket and leaves none, so the programs the other probes run cannot use it.
    with interrupt_held():
        step = subprocess.run(["sudo", "-k", "--", sys.executable, "-I", str(SCRIPT), "privileged-step",
                               str(program), str(extra)], stdout=subprocess.PIPE)
    if step.returncode != 0:
        raise ProbeError(f"the sudo step ended with status {step.returncode}")
    return json.loads(step.stdout)


@contextlib.contextmanager
def interrupt_held():
    """Holds Ctrl-C back until the block ends. sudo gets the interrupt too, and killing sudo would
    take the terminal away from a root step that is still removing its folder."""
    seen = []
    before = signal.signal(signal.SIGINT, lambda number, frame: seen.append(number))
    try:
        yield
    finally:
        signal.signal(signal.SIGINT, before)
    if seen:
        raise KeyboardInterrupt


# The signals that ask the root step to end. sudo relays them to it.
ENDING_SIGNALS = (signal.SIGHUP, signal.SIGINT, signal.SIGQUIT, signal.SIGTERM)


def ignore_ending_signals():
    for number in ENDING_SIGNALS:
        signal.signal(number, signal.SIG_IGN)


@contextlib.contextmanager
def removed_at_end(parent):
    """A new folder under `parent`, removed also when a signal ends the process inside the block."""

    def leave(number, frame):
        # A second signal must not cut the removal short.
        ignore_ending_signals()
        sys.exit(128 + number)

    for number in ENDING_SIGNALS:
        signal.signal(number, leave)
    work = pathlib.Path(tempfile.mkdtemp(prefix="release-probe-setuid-", dir=parent))
    try:
        yield work
    finally:
        ignore_ending_signals()
        shutil.rmtree(work)


PROGRAM_CAP = 64 << 20


def read_program(path, uid, cap=PROGRAM_CAP):
    """The bytes of the program at `path`. Root reads it, so it must be a regular file that user
    `uid` owns, not a link to one, and no larger than `cap`."""
    try:
        # Non-blocking, so opening a FIFO does not wait for a writer.
        descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except OSError as error:
        sys.exit(f"cannot open {path}: {error.strerror}")
    found = os.fstat(descriptor)
    if not stat.S_ISREG(found.st_mode) or found.st_uid != uid:
        sys.exit(f"{path} is not a regular file of user {uid}")
    with os.fdopen(descriptor, "rb") as file:
        data = file.read(cap + 1)
    if len(data) > cap:
        sys.exit(f"{path} is larger than {cap} bytes")
    return data


def macos_step(program, wrapper):
    """Runs as root under sudo, as `privileged_step` does on Linux. macOS can't start a program
    through a descriptor. So the folder lets the user who called sudo reach the files in it, and
    nobody, as whom the wrapper starts the plain copy."""
    uid, gid = int(os.environ["SUDO_UID"]), int(os.environ["SUDO_GID"])
    if os.geteuid() != 0 or uid == 0:
        sys.exit("run release_probes.py --sudo as an ordinary user")
    caller, nobody = pwd.getpwuid(uid).pw_name, pwd.getpwnam("nobody")
    if nobody.pw_gid in os.getgrouplist(caller, gid):
        sys.exit("the caller is in the group of nobody, so no copy would set issetugid()")
    data, wrapper = read_program(program, uid), read_program(wrapper, uid)
    runs = {}
    with removed_at_end("/var/tmp") as work:
        for user in (caller, "nobody"):
            subprocess.run(["/bin/chmod", "+a", f"user:{user} allow search", str(work)], check=True)
        commands = macos_commands(work, data, [
            ("set-user-ID copy", data, nobody.pw_uid, nobody.pw_gid, 0o4755),
            ("set-user-ID wrapper", wrapper, nobody.pw_uid, nobody.pw_gid, 0o4755),
            ("set-group-ID copy, caller not in the group", data, 0, nobody.pw_gid, 0o2755)])
        for way, cmd in commands.items():
            runs[way] = {name: run_as(uid, gid, [*cmd, *arguments], variables)
                         for name, variables, arguments in macos_cases()}
    print(json.dumps(runs))


def run_as(uid, gid, cmd, variables, descriptors=()):
    """One run of the root step, as the user who called sudo."""
    done = subprocess.run(cmd, cwd="/", env={"PATH": "/usr/bin:/bin", **variables}, user=uid,
                          group=gid, extra_groups=[], pass_fds=descriptors,
                          stdin=subprocess.DEVNULL, capture_output=True, timeout=60)
    return {"status": done.returncode, "out": done.stdout.decode("utf-8", "replace"),
            "err": done.stderr.decode("utf-8", "replace")}


def privileged_step(program, limit):
    """Runs as root under sudo. It copies `program` into a folder only root can enter, makes the
    copy set-user-ID nobody, runs it as the user who called sudo, prints the results as JSON and
    removes the folder."""
    uid, gid = int(os.environ["SUDO_UID"]), int(os.environ["SUDO_GID"])
    if os.geteuid() != 0 or uid == 0:
        sys.exit("run release_probes.py --sudo as an ordinary user")
    nobody = pwd.getpwnam("nobody")
    data = read_program(program, uid)
    results = {}
    with removed_at_end("/var/tmp") as work:
        copy = work / "program"
        copy.write_bytes(data)
        os.chown(copy, nobody.pw_uid, nobody.pw_gid)
        # After chown, which clears the bit.
        copy.chmod(0o4755)
        # The caller cannot enter the folder, so each run goes through this descriptor, and no
        # other user can reach the set-user-ID file.
        descriptor = os.open(copy, os.O_PATH)
        path = f"/proc/self/fd/{descriptor}"
        for name, variables, ulimit in privileged_cases(limit):
            cmd = under(ulimit, [path]) if ulimit else [path]
            results[name] = run_as(uid, gid, cmd, variables, [descriptor])
    print(json.dumps(results))


def show(name, outcome):
    ok = not outcome.problems
    print(f"{'PASS' if ok else 'FAIL'} {name}: {outcome.verdict}, expected {outcome.expected}")
    for line in outcome.notes + outcome.problems:
        print(f"     {line}")
    sys.stdout.flush()
    return ok


def wanted(name, only):
    return not only or any(name == o or name.startswith(f"{o}[") for o in only)


def release_probes(args):
    brolgac = pathlib.Path(args.prefix).resolve() / "bin" / "brolgac"
    if not brolgac.is_file():
        sys.exit(f"{brolgac} is not there; PREFIX is the unpacked archive")
    every = [probe for probe in probes() if wanted(probe.name, args.only)]
    privileged = [name for name in PRIVILEGED_PROBES if wanted(name, args.only)]
    if not every and not privileged:
        sys.exit(f"no probe is named {', '.join(args.only)}")
    if args.out:
        out = pathlib.Path(args.out).resolve()
        if ":" in str(out):
            sys.exit(f"{out} has a colon, which splits a class path and a list of libraries")
        out.mkdir(parents=True)
    else:
        out = pathlib.Path(tempfile.mkdtemp(prefix="release-probes-"))
    ctx = Context(str(brolgac), out)
    for cmd in ([str(brolgac), "--version"], ["java", "-version"]):
        print(run(cmd, out, ctx.env({})).text().strip())

    failed, passed, skipped, not_here = [], 0, [], []

    def record(name, outcome):
        nonlocal passed
        if show(name, outcome):
            passed += 1
        else:
            failed.append(name)

    # First, so sudo asks for the password while whoever started the run is still there.
    if privileged:
        try:
            outcomes = run_setuid(ctx) if args.sudo else run_setgid(ctx)
        except ProbeError as error:
            outcomes = {name: Outcome("NO RESULT", "a result", [str(error)]) for name in PRIVILEGED_PROBES}
        for name in privileged:
            if isinstance(outcomes, str):
                skipped.append(name)
                print(f"SKIPPED {name}: {outcomes}")
            else:
                record(name, outcomes[name])
    for probe in every:
        if isinstance(probe, NotOnMacos):
            not_here.append(probe.name)
            print(f"NOT ON MACOS {probe.name}: {probe.reason}")
            continue
        try:
            outcome = probe.run(ctx)
        except ProbeError as error:
            outcome = Outcome("NO RESULT", "a result", [str(error)])
        record(probe.name, outcome)

    print(f"\n{passed} passed, {len(failed)} failed, {len(skipped)} skipped"
          + (f", {len(not_here)} not on macOS" if not_here else ""))
    if failed:
        print("FAILED: " + " ".join(failed))
    if skipped:
        print("SKIPPED: " + " ".join(skipped) + " (--sudo runs them with a set-user-ID copy)")
    if not args.out:
        if failed:
            print(f"builds and outputs are in {out}")
        else:
            shutil.rmtree(out)
    return 1 if failed else 0


def refusal_members():
    """The API each release refusal needs; consumed by the check-mode integration test."""
    refused = [probe for probe in probes() if isinstance(probe, Refused)]
    rows = [(probe.name, probe.source, probe.required_absence) for probe in refused]
    rows += [(f"ConcurrentAbsent[{label}]", source, REFUSAL_ABSENCES[f"ConcurrentAbsent[{label}]"])
             for label, source, _ in CONCURRENT_ABSENT]
    records = []
    for probe, source, required in rows:
        kind, api = required.split(" ", 1)
        if kind in ("method", "native"):
            owner, member = api.rsplit(".", 1)
        else:
            owner, member = api, ""
        records.append({"probe": probe, "source": source, "kind": kind,
                        "owner": owner, "member": member})
    return records


def selftest():
    every = probes()
    refusal_names = {probe.name for probe in every if isinstance(probe, Refused)}
    refusal_names |= {f"ConcurrentAbsent[{label}]" for label, _, _ in CONCURRENT_ABSENT}
    assert refusal_names == set(REFUSAL_ABSENCES), (
        f"refusal API list differs from probes: {sorted(refusal_names ^ set(REFUSAL_ABSENCES))}")
    assert all(record["owner"] and record["kind"] in {"class", "method", "native", "super"}
               for record in refusal_members())
    names = [probe.name for probe in every] + list(PRIVILEGED_PROBES)
    assert len(names) == len(set(names)), "two probes have one name"
    used = {source for probe in every for source in probe.sources()} | {PRIVILEGED}
    for source in sorted(used):
        assert (ROOT / source).is_file(), f"a probe names {source}, which is not there"
    own_sources = sorted((ROOT / OWN).rglob("*.java"))
    for source in own_sources:
        assert str(source.relative_to(ROOT)) in used, f"no probe runs {source.relative_to(ROOT)}"
    # One javac run over them all, so a source that does not compile shows before a release does.
    with tempfile.TemporaryDirectory() as classes:
        done = subprocess.run(["javac", "-nowarn", "-proc:none", "-d", classes,
                               *(str(s) for s in own_sources if s.name != "module-info.java")],
                              capture_output=True, text=True)
        assert done.returncode == 0, done.stderr

    a, b = Ran(0, b"x\n", b""), Ran(0, b"y\n", b"")
    assert not judge_same(a, a, 0).problems
    assert judge_same(a, b, 0).verdict == "DIFFERENT" and judge_same(a, b, 0).problems
    assert judge_same(a, a, 1).problems, "both sides ending wrongly is not a pass"
    assert judge_same(a, a, 0, ("z",)).problems
    assert judge_same(a, Ran(0, b"x\n", b"w"), 0).problems, "standard error is compared"
    for other in (b"x", b"x\r\n"):
        assert judge_same(a, Ran(0, other, b""), 0).problems, "a line's end is compared"
    assert judge_same(Ran(0, b"\xff\n", b""), Ran(0, b"\xfe\n", b""), 0).problems
    assert not judge_differs(a, b, ("y",), 0, 0).problems
    assert judge_differs(a, a, ("x",), 0, 0).problems
    assert judge_differs(a, b, ("z",), 0, 0).problems
    assert judge_differs(a, Ran(139, b"y\n", b""), ("y",), 0, 0).problems
    reported = Ran(0, b"y\n", b"wait\n")
    assert not judge_streams(a, reported, b"x\n", b"y\n", b"wait")
    assert judge_streams(a, reported, b"x", None, b""), "a prefix is not the whole output"
    assert judge_streams(a, reported, None, b"x\n", b"")
    for jvm, native in ((a, b), (reported, reported), (a, Ran(0, b"", b"wait\nwait\n"))):
        assert judge_streams(jvm, native, None, None, b"wait"), (jvm, native)
    selftest_signal()
    assert wanted("SyncPoll[spin]", ["SyncPoll"]) and not wanted("SyncPoll[spin]", ["Sync"])
    selftest_privileged()
    selftest_root_step()
    print("release_probes selftest: ok")


def selftest_signal():
    """A report-gated program must still be running when it is signalled."""
    # It prints what a passing run prints, and ends with the status of a signalled one.
    said = ("import os, signal, sys\n"
            "signal.signal(signal.SIGTERM, lambda *_: os._exit(143))\n"
            "print('ready\\nhook ran', flush=True)\n"
            "print('wait', file=sys.stderr, flush=True)\n")
    env = {"PATH": os.environ["PATH"]}
    ends = [sys.executable, "-c", said + "os._exit(143)"]
    waits = [sys.executable, "-c", said + "signal.pause()"]
    with tempfile.TemporaryDirectory() as folder:
        ran = run_signalled(waits, folder, env, b"wait")
        assert ran == Ran(143, b"ready\nhook ran\n", b"wait\n"), ran
        # A long settle, so the program has ended however busy the machine is.
        try:
            run_signalled(ends, folder, env, b"wait", settle=3)
        except ProbeError:
            pass
        else:
            raise AssertionError("a program that ended on its own passed for a signalled one")
        assert run_signalled(ends, folder, env).status == 143


def selftest_privileged():
    """The verdicts of the privileged probes and the choice to skip them."""
    quiet = Ran(0, b"100\n", b"")
    refused = Ran(134, b"", b"memory allocation of 4096 bytes failed\n")
    good = {name: quiet for name in RUNTIME_VARIABLES} | {"backtrace": refused}

    def verdicts(controls=(), **changed):
        outcomes = judge_privileged("set-group-ID", 4000, controls, good | changed)
        return tuple(outcomes[name].verdict for name in LINUX_PRIVILEGED)

    assert verdicts() == ("IGNORED", "NO BACKTRACE")
    assert verdicts(JRT_GC_STRESS=Ran(1, b"", b"bad value\n")) == ("READ", "NO BACKTRACE")
    assert verdicts(("control: the program did not notice a bad X",))[0] == "READ"
    for stderr in (b"memory allocation of 4096 bytes failed\nstack backtrace:\n",
                   b"memory allocation of 4096 bytes failed at 0x55\n", b"another failure\n"):
        assert verdicts(backtrace=Ran(134, b"", stderr)) == ("IGNORED", "BACKTRACE"), stderr

    kept = Ran(0, "".join(f"{name}={value}\n" for name, value in REMOVED.items()).encode(), b"")
    gone = Ran(0, "".join(f"{name}=null\n" for name in REMOVED).encode(), b"")
    fine = {name: quiet for name in RUNTIME_VARIABLES} | {"removed": gone}

    def macos_verdicts(plain=kept, controls=(), **changed):
        outcomes = judge_macos(controls, plain, {"copy": fine, "wrapper": fine | changed})
        return tuple(outcomes[name].verdict for name in MACOS_PRIVILEGED)

    assert macos_verdicts() == ("IGNORED", "REMOVED")
    assert macos_verdicts(BROLGA_MAX_HEAP=Ran(134, b"", b"bad value\n")) == ("READ", "REMOVED")
    assert macos_verdicts(controls=("control: the program did not notice a bad X",))[0] == "READ"
    assert macos_verdicts(removed=kept) == ("IGNORED", "KEPT")
    assert macos_verdicts(plain=gone) == ("IGNORED", "KEPT"), "the control must show the variables"

    assert second_group(1000, [1000]) is None and second_group(1000, []) is None
    assert second_group(1000, [1000, 27, 4]) == 4
    assert setgid_obstacle(4, 0, "NoNewPrivs:\t0\n") is None
    assert "second group" in setgid_obstacle(None, 0, "")
    assert "nosuid" in setgid_obstacle(4, os.ST_NOSUID, "")
    assert "no_new_privs" in setgid_obstacle(4, 0, "NoNewPrivs:\t1\n")


def selftest_root_step():
    """The parts of the root step that need no root."""
    user = os.getuid()
    with tempfile.TemporaryDirectory() as scratch:
        folder = pathlib.Path(scratch)
        program = folder / "program"
        program.write_bytes(b"x" * 10)
        (folder / "link").symlink_to("program")
        os.mkfifo(folder / "fifo")
        assert read_program(program, user, 10) == b"x" * 10
        for path, uid, cap in ((folder / "link", user, 10), (folder / "fifo", user, 10), (folder, user, 10),
                               ("/dev/zero", 0, 10), (program, user + 1, 10), (program, user, 9)):
            try:
                read_program(path, uid, cap)
            except SystemExit:
                continue
            raise AssertionError(f"root would read {path} for user {uid} up to {cap} bytes")

    hold = ("import sys, time; sys.path.insert(0, sys.argv[1]); import release_probes\n"
            "with release_probes.removed_at_end(sys.argv[2]) as work:\n"
            "    (work / 'program').write_text('x'); print('ready', flush=True); time.sleep(60)\n")
    with tempfile.TemporaryDirectory() as parent:
        for number in ENDING_SIGNALS:
            with subprocess.Popen([sys.executable, "-I", "-B", "-c", hold, str(SCRIPT.parent), parent],
                                  stdout=subprocess.PIPE) as child:
                assert child.stdout.readline() == b"ready\n"
                child.send_signal(number)
                status = child.wait(timeout=30)
            left = os.listdir(parent)
            assert status == 128 + number and not left, f"signal {number}: status {status}, left {left}"

    steps = []
    try:
        with interrupt_held():
            signal.raise_signal(signal.SIGINT)
            steps.append("finished")
    except KeyboardInterrupt:
        steps.append("interrupted")
    assert steps == ["finished", "interrupted"]


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return 0
    if sys.argv[1:] == ["refusal-members"]:
        print(json.dumps(refusal_members()))
        return 0
    if sys.argv[1:2] == ["privileged-step"]:
        if MACOS:
            macos_step(sys.argv[2], sys.argv[3])
        else:
            privileged_step(sys.argv[2], int(sys.argv[3]))
        return 0
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("prefix", help="the unpacked archive, the folder that holds bin/brolgac")
    ap.add_argument("--out", help="keep builds and outputs in this new folder")
    ap.add_argument("--only", action="append", default=[], help="run only the probes of this name")
    ap.add_argument("--sudo", action="store_true",
                    help="run the privileged probes with a set-user-ID copy, calling sudo once")
    return release_probes(ap.parse_args())


if __name__ == "__main__":
    sys.exit(main())
