#!/usr/bin/env python3
"""Runs OpenJDK's jtreg regression tests through brolgac, unread (decision record 0014).

  jtreg_run.py fetch --dest DIR
      A blobless clone of OpenJDK at the commit pinned in tests/jtreg/pin.toml, sparse to the
      test groups below.
  jtreg_run.py select --src DIR --out DIR
      Chooses tests from their @test header tags and a text scan of their sources. Writes
      summary.md (counts per group, per drop reason and per admitted JIT flag), selected.tsv
      (relative paths) and selected.json (the actions the run step needs).
  jtreg_run.py selftest
      Checks the source scan.
  jtreg_run.py run --src DIR --selection DIR --out DIR [--jobs N]
                   [--brolgac B --runtime R [--stdlib DIR]] [--group G] [--shard K/N]
      Runs each selected test: javac, the JVM baseline and both binaries in the container,
      brolgac on the host. Writes results.tsv and summary.md. A release compiler cannot build
      its library, so it takes the one it shipped with: --stdlib PREFIX/lib/brolgac/stdlib.
      --group keeps one group's tests. --shard K/N keeps every Nth test, starting at the Kth
      (1-based), so a long selection runs as N separate jobs. Both apply in selection order.

Nothing here prints test source. Results carry outcomes, relative paths and the first line of
our own error output only.
"""

import argparse
import concurrent.futures
import dataclasses
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import tomllib
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
from corpus_run import IMAGE, SANDBOX_MEMORY, SANDBOX_PIDS, SANDBOX_TMPFS, EXIT_UNSUPPORTED  # noqa: E402

PIN = Path(__file__).resolve().parent.parent / "tests" / "jtreg" / "pin.toml"

# Each group is a root and, optionally, the directories under it that belong to the group.
GROUPS = {
    "compiler": ("test/hotspot/jtreg/compiler", None),
    "lang": ("test/jdk/java/lang", [
        "String", "StringBuilder", "Character", "Integer", "Long", "Math", "StrictMath",
        "Boolean", "Enum", "Record",
    ]),
    "util": ("test/jdk/java/util", [
        "ArrayList", "LinkedList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet",
        "TreeMap", "TreeSet", "ArrayDeque", "PriorityQueue", "Collections", "List", "Map",
        "AbstractList", "AbstractMap", "AbstractCollection", "Arrays", "Objects", "Optional",
        "BitSet", "Formatter", "regex",
    ]),
    "math": ("test/jdk/java/math", None),
    "concurrent": ("test/jdk/java/util/concurrent", None),
    "threads": ("test/jdk/java/lang", ["Thread", "ThreadGroup", "ThreadLocal", "InheritableThreadLocal"]),
}

# `Runtime.getRuntime()` may be followed only by `.availableProcessors()`, which reads one number and
# starts nothing. Any other use (exec, halt, hooks, loading) and every method reference drops the test.
RUNTIME_ACCESS = re.compile(
    r"\bRuntime\s*::\s*getRuntime\b"
    r"|\bRuntime\s*\.\s*getRuntime\b(?!\s*\(\s*\)\s*\.\s*availableProcessors\s*\(\s*\))"
)

# A test whose sources mention any of these is dropped unread, so socket, process and file
# tests never run. The last pattern catches File classes reached through `import java.io.*`.
SCAN = [
    ("java.net", re.compile(r"java\.net\b")),
    ("java.nio.channels", re.compile(r"java\.nio\.channels\b")),
    ("ProcessBuilder", re.compile(r"\bProcessBuilder\b")),
    ("Runtime.getRuntime", RUNTIME_ACCESS),
    ("ProcessHandle", re.compile(r"\bProcessHandle\b")),
    ("java.io.File", re.compile(r"java\.io\.File")),
    ("java.nio.file", re.compile(r"java\.nio\.file\b")),
    ("System.load", re.compile(r"\bSystem\s*\.\s*load")),
    ("sun.*", re.compile(r"\bsun\.")),
    ("jdk.internal.*", re.compile(r"\bjdk\.internal\.")),
    ("File class name", re.compile(r"\b(File|RandomAccessFile|FileChannel|Files|Paths?)\b")),
]

# `@run main` options that keep a test: a separate VM changes nothing for a native binary.
RUN_OPTIONS_KEPT = re.compile(r"othervm|timeout=\d+")

# VM options that only steer HotSpot's compilers. The JVM baseline gets them; the native binary
# has no JIT, so it ignores them. Heap, stack, agent and native-library flags are not here.
JIT_FLAGS = re.compile(r"-Xbatch|-Xcomp|-Xint|-Xmixed|-XX:(?!\S*(Heap|Stack|Agent|Library|Native))\S+")

TAG = re.compile(r"^@([A-Za-z]+)(/\S*)?\s*(.*)$")
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.M)
# javac -verbose names a source as SimpleFileObject[/path] or, when found on the source path,
# DirectoryFileObject[/root:relative/path].
PARSED = re.compile(r"\[parsing started \w+\[(/tests/[^\]]+)\]\]")

JAVAC_FLAGS = [f for f in corpus_lib.JAVAC_FLAGS if f != "-implicit:none"] + ["-implicit:class", "-verbose"]
COMPILE_TIMEOUT = 120
RUN_TIMEOUT = 30

# How long the host waits past a container's own kill limit before killing the docker client, and
# how long any docker call is allowed. Nothing in the harness waits without a bound.
HOST_GRACE = 30
DOCKER_CALL_TIMEOUT = 30
NATIVE_HEAP = "512m"  # the JVM's default under the container's 2 GiB limit

OUTCOMES = ["pass", "unsupported", "compile-fail", "trap", "differs-on", "fail", "timeout", "crash",
            "baseline-fail", "javac-fail", "scan-drop", "harness-error"]
TRAP = re.compile(r"^brolgac: (an? \S+.* the optimizer removed failed|a call the optimizer devirtualized|"
                  r"called .*reachability analysis removed|allocated an object of class|"
                  r"dispatched a call on an object of class)", re.M)


@dataclasses.dataclass(frozen=True)
class Pin:
    repository: str
    tag: str
    commit: str


def load_pin():
    """The pinned OpenJDK commit. Exits, naming the file and the key, when either is missing."""
    if not PIN.is_file():
        sys.exit(f"the jtreg pin is missing: {PIN}")
    table = tomllib.loads(PIN.read_text(encoding="utf-8"))
    values = {}
    for field in dataclasses.fields(Pin):
        value = table.get(field.name)
        if not isinstance(value, str) or not value:
            sys.exit(f"{PIN}: no {field.name}")
        values[field.name] = value
    if not re.fullmatch(r"[0-9a-f]{40}", values["commit"]):
        sys.exit(f"{PIN}: commit must be a full commit id, not {values['commit']!r}")
    return Pin(**values)


@dataclasses.dataclass
class Run:
    cls: str
    args: list
    vm: list


# ---------------------------------------------------------------------------------------------
# Headers and selection


def header_blocks(text):
    """The comment blocks that hold an @test tag, each as a list of (name, options, value)."""
    blocks = []
    for comment in re.findall(r"/\*(.*?)\*/", text, re.S):
        lines = [re.sub(r"^\s*\*?\s?", "", line) for line in comment.splitlines()]
        tags = []
        for line in lines:
            m = TAG.match(line.strip())
            if m:
                tags.append([m.group(1), m.group(2) or "", m.group(3)])
            elif tags:
                tags[-1][2] += " " + line.strip()
        if any(name == "test" for name, _, _ in tags):
            blocks.append([(n, o, v.strip()) for n, o, v in tags])
    return blocks


def split_run(value):
    """`@run main[/opts] [vm options] Class [args]` as (kind, vm options, class, args)."""
    words = value.split()
    kind, rest = (words[0] if words else ""), words[1:]
    vm = []
    while rest and rest[0].startswith("-"):
        vm.append(rest.pop(0))
    return kind, vm, (rest[0] if rest else None), rest[1:]


def tag_reason(tags):
    """Why the header excludes the test, or None when its actions are plain `main` runs."""
    for name, options, value in tags:
        if name == "ignore":
            return "@ignore"
        if name in ("requires", "key", "library", "enablePreview"):
            return "@" + name
        if name == "modules" and "/" in value:
            return "@modules exporting internals"
        if name == "run":
            kind, vm, cls, _ = split_run(value)
            if not kind.startswith("main"):
                return "@run " + (kind.split("/")[0] or "empty")
            if any(not RUN_OPTIONS_KEPT.fullmatch(o) for o in kind.split("/")[1:] if o):
                return "@run main with an action option"
            if any(not JIT_FLAGS.fullmatch(w) for w in vm):
                return "@run main with VM options other than JIT flags"
            if cls is None:
                return "@run main without a class"
            if "--enable-preview" in value:
                return "--enable-preview"
        if name == "compile":
            if options or any(w.startswith("-") for w in value.split()):
                return "@compile with options"
        if name == "build" and "/" in value:
            return "@build outside the test directory"
    return None


def scan_reason(sources):
    for label, pattern in SCAN:
        for source in sources:
            if pattern.search(source.read_text(errors="replace")):
                return "mentions " + label
    return None


def flag_name(flag):
    """`-XX:+TieredCompilation` and `-XX:CompileCommand=...` as `-XX:TieredCompilation` and
    `-XX:CompileCommand`, so the report counts flags, not settings."""
    return re.sub(r"^(-XX:)[+-]?([^=:]+).*$", r"\1\2", flag)


def test_actions(test_file, tags, src):
    """The source root, the extra sources to compile, and the runs, from a kept test's header."""
    text = test_file.read_text(errors="replace")
    m = PACKAGE.search(text)
    package = m.group(1) if m else ""
    root = test_file.parent
    for _ in package.split(".") if package else []:
        root = root.parent
    extra, runs = [], []
    for name, _, value in tags:
        if name == "build":
            for cls in value.split():
                candidate = root / (cls.replace(".", "/") + ".java")
                if candidate.is_file():
                    extra.append(candidate)
        elif name == "compile":
            extra += [test_file.parent / w for w in value.split()]
        elif name == "run":
            _, vm, cls, args = split_run(value)
            runs.append(Run(cls, args, vm))
    if not runs:
        runs = [Run((package + "." if package else "") + test_file.stem, [], [])]
    rel = lambda p: str(p.relative_to(src))
    return {"root": rel(root), "file": rel(test_file), "extra": sorted({rel(p) for p in extra}),
            "runs": [dataclasses.asdict(r) for r in runs]}


def group_files(src, group):
    root, dirs = GROUPS[group]
    base = src / root
    roots = [base] if dirs is None else [base / d for d in dirs]
    missing = [d for d in (dirs or []) if not (base / d).is_dir()]
    files = sorted(f for r in roots if r.is_dir() for f in r.rglob("*.java"))
    return files, missing


def cmd_fetch(args):
    pin = load_pin()
    dest = Path(args.dest)
    if dest.exists():
        sys.exit(f"{dest} exists")
    dest.mkdir(parents=True)
    git = lambda *a: subprocess.run(["git", "-C", str(dest), *a], check=True)
    git("init", "-q")
    git("remote", "add", "origin", pin.repository)
    git("sparse-checkout", "set", "--no-cone", *[root + "/" for root, _ in GROUPS.values()])
    git("fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", pin.commit)
    git("checkout", "-q", pin.commit)
    print(f"fetched {pin.tag} ({pin.commit}) into {dest}")


def commit_of(src):
    return subprocess.run(["git", "-C", str(src), "rev-parse", "HEAD"], check=True,
                          capture_output=True, text=True).stdout.strip()


def cmd_select(args):
    src, out = Path(args.src), Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    rows, selected, reasons_all, flags = [], [], {}, {}
    for group in GROUPS:
        files, missing = group_files(src, group)
        reasons, total = {}, 0
        for f in files:
            blocks = header_blocks(f.read_text(errors="replace"))
            if not blocks:
                continue
            same_dir = [f] + sorted(p for p in f.parent.glob("*.java") if p != f)
            scanned = scan_reason(same_dir)
            for i, tags in enumerate(blocks):
                total += 1
                reason = tag_reason(tags) or scanned
                if reason:
                    reasons[reason] = reasons.get(reason, 0) + 1
                    continue
                entry = {"group": group, "index": i, **test_actions(f, tags, src)}
                selected.append(entry)
                for name in sorted({flag_name(v) for r in entry["runs"] for v in r["vm"]}):
                    flags.setdefault(name, {}).setdefault(group, 0)
                    flags[name][group] += 1
        kept = sum(1 for s in selected if s["group"] == group)
        jit = sum(1 for s in selected if s["group"] == group and any(r["vm"] for r in s["runs"]))
        rows.append((group, total, kept, jit, missing))
        for r, n in reasons.items():
            reasons_all.setdefault(r, {})[group] = n
    (out / "selected.json").write_text(json.dumps(selected, indent=1))
    with open(out / "selected.tsv", "w") as fh:
        for s in selected:
            fh.write(f"{s['group']}\t{s['file']}\t{s['index']}\n")
    groups = list(GROUPS)
    lines = ["# jtreg selection", "", f"- Repository: {load_pin().repository}, commit `{commit_of(src)}`", ""]
    lines += ["| Group | Tests | Kept | of which need JIT flags | Dropped |", "|---|---|---|---|---|"]
    for group, total, kept, jit, _ in rows:
        lines.append(f"| {group} | {total} | {kept} | {jit} | {total - kept} |")
    t = [sum(r[i] for r in rows) for i in (1, 2, 3)]
    lines.append(f"| total | {t[0]} | {t[1]} | {t[2]} | {t[0] - t[1]} |")
    lines += ["", "Dropped, by the first reason that applies:", "",
              "| Reason | " + " | ".join(groups) + " |", "|---" * (len(groups) + 1) + "|"]
    for r in sorted(reasons_all, key=lambda r: -sum(reasons_all[r].values())):
        lines.append(f"| {r} | " + " | ".join(str(reasons_all[r].get(g, 0)) for g in groups) + " |")
    lines += ["", "JIT flags allowed: `-Xbatch`, `-Xcomp`, `-Xint`, `-Xmixed`, and `-XX:` flags whose "
              "name does not contain Heap, Stack, Agent, Library or Native. Kept tests that use each:", "",
              "| Flag | " + " | ".join(groups) + " |", "|---" * (len(groups) + 1) + "|"]
    for name in sorted(flags, key=lambda n: (-sum(flags[n].values()), n)):
        lines.append(f"| `{name}` | " + " | ".join(str(flags[name].get(g, 0)) for g in groups) + " |")
    for group, _, _, _, missing in rows:
        if missing:
            lines += ["", f"- {group}: no directory for " + ", ".join(missing)]
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print((out / "summary.md").read_text())


# ---------------------------------------------------------------------------------------------
# Running


@dataclasses.dataclass
class Ctx:
    src: Path
    out: Path
    jdk: Path
    jdk_conf: Path
    brolgac: Path
    runtime: Path
    stdlib: Path
    run_timeout: int


@dataclasses.dataclass
class Exec:
    code: int
    stderr: bytes
    timed_out: bool


def source_path(parsed):
    """The /tests path of a source named in javac's -verbose output."""
    base, sep, relative = parsed.partition(":")
    return base + "/" + relative if sep else base


def sandbox(ctx, work, argv, writable, env=()):
    """Runs argv in a fresh locked-down container: the test tree read-only at /tests, the test's
    work folder at /work (writable only for javac), the JDK read-only, nothing else.

    `timeout -s KILL` inside the container ends the program at the limit. If the container has
    not exited HOST_GRACE seconds later, the host kills it and then the docker client, each call
    bounded, and records a `docker kill` that hangs."""
    limit = COMPILE_TIMEOUT if writable else ctx.run_timeout
    name = f"jcl-jtreg-{os.getpid()}-{time.monotonic_ns()}"
    cmd = ["docker", "run", "--rm", "--name", name, "--init",
           "--network", "none", "--read-only", "--cap-drop", "ALL",
           "--security-opt", "no-new-privileges", "--pids-limit", SANDBOX_PIDS,
           "--memory", SANDBOX_MEMORY, "--cpus", "2", "--user", "65534:65534",
           "--tmpfs", f"/tmp:rw,noexec,nosuid,nodev,size={SANDBOX_TMPFS}",
           "-v", f"{ctx.src}:/tests:ro",
           "-v", f"{work}:/work:{'rw' if writable else 'ro'}",
           "-v", f"{ctx.jdk}:{ctx.jdk}:ro", "-v", f"{ctx.jdk_conf}:{ctx.jdk_conf}:ro",
           *[a for k, v in env for a in ("-e", f"{k}={v}")],
           "-w", "/work", IMAGE, "timeout", "-s", "KILL", str(limit), *argv]
    start = time.monotonic()
    proc = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        stdout, stderr = proc.communicate(timeout=limit + HOST_GRACE)
    except subprocess.TimeoutExpired:
        try:
            subprocess.run(["docker", "kill", name], capture_output=True, timeout=DOCKER_CALL_TIMEOUT)
        except subprocess.TimeoutExpired:
            record_docker_hang(ctx, name, argv)
        proc.kill()
        stdout, stderr = proc.communicate(timeout=DOCKER_CALL_TIMEOUT)
        return Exec(-9, b"the container outlived its kill limit", True)
    if proc.returncode in (125, 126, 127) and b"docker" in stderr:
        raise RuntimeError(f"the container did not start: {stderr.decode(errors='replace').strip()}")
    timed_out = proc.returncode == 124 and time.monotonic() - start >= limit
    return Exec(proc.returncode, stdout + stderr if writable else stderr, timed_out)


def record_docker_hang(ctx, name, argv):
    """A `docker kill` that does not return is a daemon fault, reported to the reviewer."""
    try:
        version = subprocess.run(["docker", "version", "--format", "{{.Server.Version}}"], capture_output=True,
                                 text=True, timeout=DOCKER_CALL_TIMEOUT).stdout.strip()
    except subprocess.TimeoutExpired:
        version = "docker version did not answer"
    with open(ctx.out / "docker-hangs.txt", "a") as fh:
        fh.write(f"{time.strftime('%Y-%m-%dT%H:%M:%S')}\tdocker kill {name} did not return in "
                 f"{DOCKER_CALL_TIMEOUT} s\tserver {version}\t--init yes\t{Path(argv[0]).name}\n")


def first_line(data, ctx):
    text = data.decode("utf-8", errors="replace")
    for path, label in ((ctx.out, "<out>"), (ctx.src, "<tests>")):
        text = text.replace(str(path), label)
    for line in text.splitlines():
        if line.strip():
            return line.strip()[:200]
    return ""


def run_test(ctx, i, test):
    # javac runs as nobody, so the folders it writes into are open to every user.
    work = ctx.out / "work" / str(i)
    (work / "classes").mkdir(parents=True)
    work.chmod(0o777)
    (work / "classes").chmod(0o777)
    done = lambda outcome, detail="": (outcome, detail)

    sources = ["/tests/" + test["file"], *["/tests/" + e for e in test["extra"]]]
    javac = sandbox(ctx, work, [str(ctx.jdk / "bin" / "javac"), *JAVAC_FLAGS,
                                "-sourcepath", "/tests/" + test["root"], "-d", "/work/classes", *sources],
                    writable=True)
    if javac.timed_out:
        return done("javac-fail", "timed out")
    if javac.code != 0:
        # -verbose fills stderr with progress lines, so the detail is javac's first error: a source
        # error carries a file prefix, and a command-line error (exit 2) starts the line.
        errors = [line for line in javac.stderr.splitlines() if b": error: " in line or line.startswith(b"error: ")]
        return done("javac-fail", f"exit {javac.code}: {first_line(errors[0], ctx)}" if errors else f"exit {javac.code}")
    scanned = {test["file"]} | {str(p.relative_to(ctx.src)) for p in (ctx.src / test["file"]).parent.glob("*.java")}
    parsed = [source_path(p)[len("/tests/"):] for p in PARSED.findall(javac.stderr.decode(errors="replace"))]
    implicit = [ctx.src / p for p in parsed if p not in scanned]
    reason = scan_reason(implicit)
    if reason:
        return done("scan-drop", f"an implicitly compiled source {reason}")

    for r in test["runs"]:
        jvm = sandbox(ctx, work, [str(ctx.jdk / "bin" / "java"), corpus_lib.NO_PERF_DATA, "-ea", "-esa", *r["vm"],
                                  "-cp", "/work/classes", r["cls"], *r["args"]], writable=False)
        if jvm.timed_out or jvm.code != 0:
            return done("baseline-fail", "timed out" if jvm.timed_out else f"exit {jvm.code}")

    stdlib_args = ["--stdlib", str(ctx.stdlib)]
    results = {}
    for cls in dict.fromkeys(r["cls"] for r in test["runs"]):
        entry = cls.replace(".", "/")
        try:
            check = subprocess.run([str(ctx.brolgac), "--no-project", "--check", "--format=json", "--main", entry, *stdlib_args,
                                    "-cp", str(work / "classes")], capture_output=True, timeout=COMPILE_TIMEOUT)
        except subprocess.TimeoutExpired:
            return done("compile-fail", "--check timed out")
        if corpus_lib.check_report(check) is None:
            return done("compile-fail", f"--check exit {check.returncode}: {first_line(check.stderr, ctx)}")
        for opt in ("on", "off"):
            binary = work / f"bin-{entry.replace('/', '.')}-{opt}"
            try:
                c = subprocess.run([str(ctx.brolgac), "--no-project", "-cp", str(work / "classes"), *stdlib_args, "-ea",
                                    "--opt-java=" + opt, "--verify-each-pass", "--trap-proofs",
                                    "--verify-codegen", "--main", entry,
                                    "--runtime", str(ctx.runtime), "-o", str(binary)],
                                   capture_output=True, timeout=COMPILE_TIMEOUT)
            except subprocess.TimeoutExpired:
                return done("compile-fail", f"optimizer {opt}: compile timed out")
            if c.returncode == EXIT_UNSUPPORTED:
                return done("unsupported", first_line(c.stderr, ctx).removeprefix(
                    "compilation failed: unsupported construct: "))
            if c.returncode != 0:
                return done("compile-fail", f"optimizer {opt}: exit {c.returncode}: {first_line(c.stderr, ctx)}")
    for opt in ("on", "off"):
        failed = None
        for r in test["runs"]:
            name = f"bin-{r['cls']}-{opt}"
            n = sandbox(ctx, work, ["/work/" + name, *r["args"]], writable=False,
                        env=[("BROLGA_MAX_HEAP", NATIVE_HEAP)])
            if n.timed_out or n.code != 0:
                failed = n
                break
        results[opt] = failed
    on, off = results["on"], results["off"]
    if on is None and off is None:
        return done("pass")
    worst = on or off
    line = first_line(worst.stderr, ctx)
    if TRAP.search(worst.stderr.decode(errors="replace")):
        return done("trap", line)
    if worst.timed_out:
        return done("timeout", f"optimizer {'on' if on else 'off'}: no exit within {ctx.run_timeout} s")
    if worst.code >= 128:
        return done("crash", f"signal {worst.code - 128}: {line}")
    if off is None:
        return done("differs-on", f"exit {on.code}: {line}")
    return done("fail", f"exit {worst.code}: {line}")


def run_test_guarded(ctx, i, test):
    """A harness fault in one test becomes that test's outcome, so every test gets one."""
    try:
        return run_test(ctx, i, test)
    except Exception as e:  # noqa: BLE001
        return ("harness-error", f"{type(e).__name__}: {e}".splitlines()[0][:200])


def remove_work(ctx):
    """Deletes the work tree. javac's package folders belong to nobody, so a container running
    as nobody empties it first."""
    subprocess.run(["docker", "run", "--rm", "--network", "none", "--cap-drop", "ALL",
                    "--security-opt", "no-new-privileges", "--user", "65534:65534",
                    "-v", f"{ctx.out / 'work'}:/work:rw", IMAGE,
                    "find", "/work", "-mindepth", "1", "-delete"], capture_output=True)
    shutil.rmtree(ctx.out / "work")


def cmd_run(args):
    src, out = Path(args.src).resolve(), Path(args.out).resolve()
    selected = json.loads((Path(args.selection) / "selected.json").read_text())
    if args.only:
        selected = [t for t in selected if t["file"] == args.only]
    if args.group:
        selected = [t for t in selected if t["group"] == args.group]
    if args.shard:
        k, n = (int(v) for v in args.shard.split("/"))
        if not 1 <= k <= n:
            sys.exit(f"--shard {args.shard}: K must be between 1 and N")
        selected = selected[k - 1::n]
    if out.exists():
        sys.exit(f"{out} exists")
    out.mkdir(parents=True)
    java = Path(shutil.which("java")).resolve()
    jdk = java.parents[1]
    if bool(args.brolgac) != bool(args.runtime):
        sys.exit("--brolgac and --runtime go together")
    if args.stdlib and not args.brolgac:
        sys.exit("--stdlib needs --brolgac and --runtime")
    if args.brolgac:
        brolgac, runtime = Path(args.brolgac).resolve(), Path(args.runtime).resolve()
    else:
        release = corpus_lib.build_release(["brolgac", "brolga-rt"])
        brolgac, runtime = release / "brolgac", release / "libbrolga_rt.a"
    ctx = Ctx(src, out, jdk, (jdk / "lib" / "jvm.cfg").resolve().parent, brolgac, runtime,
              corpus_lib.library(brolgac, args.stdlib, out), args.run_timeout)
    results = [None] * len(selected)
    with concurrent.futures.ThreadPoolExecutor(args.jobs) as pool:
        futures = {pool.submit(run_test_guarded, ctx, i, t): i for i, t in enumerate(selected)}
        for n, f in enumerate(concurrent.futures.as_completed(futures), 1):
            i = futures[f]
            results[i] = f.result()
            print(f"[{n}/{len(selected)}] {selected[i]['file']}#{selected[i]['index']}: {results[i][0]}", flush=True)
    remove_work(ctx)
    with open(out / "results.tsv", "w") as fh:
        for t, (outcome, detail) in zip(selected, results):
            fh.write(f"{t['group']}\t{t['file']}\t{t['index']}\t{outcome}\t{detail}\n")
    real = sum(1 for r in results if r is not None and r[0] != "harness-error")
    groups = list(GROUPS)
    lines = ["# jtreg run", "", f"- Repository: {load_pin().repository}, commit `{commit_of(src)}`",
             f"- JVM: {subprocess.run([str(java), '-version'], capture_output=True, text=True).stderr.splitlines()[0]}",
             f"- Tests selected: {len(selected)}; with a real outcome: {real}; harness errors: {len(selected) - real}",
             f"- Limits: compile {COMPILE_TIMEOUT} s, each JVM or native run {ctx.run_timeout} s, killed inside the "
             f"container, the docker client {HOST_GRACE} s later",
             "",
             "| Outcome | " + " | ".join(groups) + " | total |", "|---" * (len(groups) + 2) + "|"]
    for o in OUTCOMES:
        counts = [sum(1 for t, r in zip(selected, results) if t["group"] == g and r[0] == o) for g in groups]
        if sum(counts):
            lines.append(f"| {o} | " + " | ".join(map(str, counts)) + f" | {sum(counts)} |")
    lines += ["", "| Test | Outcome | First line of our stderr |", "|---|---|---|"]
    for t, (o, d) in zip(selected, results):
        if o != "pass":
            lines.append(f"| `{t['file']}#{t['index']}` | {o} | {d.replace('|', '/')} |")
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines[:14 + len(OUTCOMES)]))
    if (out / "docker-hangs.txt").exists():
        print("docker kill hung; see docker-hangs.txt")
    if real != len(selected):
        sys.exit(f"{len(selected) - real} of {len(selected)} tests have no real outcome")


def selftest():
    """Checks which `Runtime.getRuntime` mentions the scan keeps and which it drops."""
    kept = [
        "int n = Runtime.getRuntime().availableProcessors();",
        "int n = Runtime.getRuntime()\n    .availableProcessors();",
        "int n = Runtime . getRuntime ( ) . availableProcessors ( );",
        "int n = Runtime.getRuntime().availableProcessors() + Runtime.getRuntime().availableProcessors();",
        "int n = java.lang.Runtime.getRuntime().availableProcessors();",
        "class T {}",
    ]
    dropped = [
        "Runtime.getRuntime().exec(cmd);",
        "Runtime.getRuntime().halt(1);",
        "Runtime.getRuntime().addShutdownHook(t);",
        "Runtime rt = Runtime.getRuntime(); int n = rt.availableProcessors();",
        "int n = Runtime.getRuntime().availableProcessors() + Runtime.getRuntime().freeMemory();",
        "Supplier<Runtime> s = Runtime::getRuntime;",
        "import static java.lang.Runtime.getRuntime;",
        "Runtime.getRuntime().availableProcessorsAndMore();",
    ]
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "T.java"
        for text in kept:
            path.write_text(text)
            assert scan_reason([path]) is None, f"dropped a test it must keep: {text!r}"
        for text in dropped:
            path.write_text(text)
            assert scan_reason([path]) == "mentions Runtime.getRuntime", f"kept a test it must drop: {text!r}"
    print("jtreg_run selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    f = sub.add_parser("fetch")
    f.add_argument("--dest", required=True)
    s = sub.add_parser("select")
    s.add_argument("--src", required=True)
    s.add_argument("--out", required=True)
    r = sub.add_parser("run")
    r.add_argument("--src", required=True)
    r.add_argument("--selection", required=True, help="the select step's --out folder")
    r.add_argument("--out", required=True)
    r.add_argument("--jobs", type=int, default=12)
    r.add_argument("--brolgac")
    r.add_argument("--runtime")
    r.add_argument("--stdlib", type=Path, help="the compiler's library folder; default: built by it")
    r.add_argument("--only", help="run only the test at this relative path")
    r.add_argument("--group", choices=list(GROUPS), help="run only this group's tests")
    r.add_argument("--shard", help="K/N: run every Nth selected test, starting at the Kth")
    r.add_argument("--run-timeout", type=int, default=RUN_TIMEOUT, help="seconds per JVM or native run")
    args = ap.parse_args()
    {"fetch": cmd_fetch, "select": cmd_select, "run": cmd_run}[args.cmd](args)


if __name__ == "__main__":
    main()
