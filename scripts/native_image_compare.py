#!/usr/bin/env python3
"""Compares OpenJDK 25, brolgac and GraalVM Community Edition Native Image on the same programs.

For each program this compiles the sources once with javac, then builds a native binary with
brolgac and with Native Image in three settings, and runs all of them:

  java        OpenJDK 25 on the classes, no build step
  java-multicore  the same, run on every core instead of one: the JIT compiler and GC threads then
              do not share the program's core
  brolgac     brolgac at its defaults (it targets the host CPU's features)
  ni          native-image at its defaults
  ni-capped   the ni binary at the smallest positive -Xmx found: whole-MiB bisection, then the
              one-byte boundary; three consecutive runs must exit 0 and match the JVM's output
  ni-native   native-image -march=native, the CPU setting brolgac uses
  ni-quick    native-image -Ob, its quickest build

Three parts, chosen with --part (all of them by default):

  programs  for each program in PROGRAMS: build wall and CPU time and peak memory over BUILDS builds
            (javac reported separately), binary size unstripped and stripped, run time over RUNS runs
            after WARMUP, peak memory at run time, and the stdout checksum, which must match the JVM's
  growth    build time and peak memory against program size, with a fitted line, for every corpus
            program: those scripts/corpus_run.py runs, and the applications. `brolgac` and `ni` only.
            The size is the number of methods of the program and its jars that can be reached from its
            main class, as `brolgac --check` counts them. A program one side cannot build is listed
            with the reason. Nothing is executed in this part
  rebuild   the time to build REBUILD_PROGRAM again after a one-line edit, a new edit each time

Every time is a median with its spread: the 10th and 90th percentiles for runs, the fastest and
slowest for builds. One build of the first program on each side, before any is measured, fills the
file cache.

Where each part runs:
  - javac and brolgac run on the host. They compile third-party code but never execute it.
  - native-image runs only in the GraalVM container, because a build can execute class
    initializers. The container has no network, a read-only root, no capabilities, no new
    privileges and user 65534, as scripts/corpus_run.py's does, with the memory limit raised to
    BUILD_MEMORY and the pid limit to BUILD_PIDS, because the builder is a JVM with a thread per
    core. It sees every core, as a user's build would.
  - Every program run happens in corpus_run.py's container image with the same restrictions.
    On the homepage OpenJDK sees every core, while brolgac and Native Image use RUN_CORE.
    Other java runs use RUN_CORE, and java-multicore sees every core. All use C.UTF-8.
    Timing happens inside the container with a static helper (native_image_compare/measure.c),
    so container start-up is excluded from every figure.

This script never pulls GRAAL_IMAGE: run `docker pull <GRAAL_IMAGE>` once beforehand.
Fetch the pinned corpus sources with `scripts/guards/corpus_fetch.py` before measuring.

Results go to tests/benchmarks/native-image/results.json and results.md, stamped with the brolgac
commit, the GraalVM image digest and `native-image --version`.

usage: native_image_compare.py [--commit SHA] [--cache DIR] [--part PART ...] [--only NAME ...]
                               [--site-programs] [--configs NAME ...] [--warmup N] [--runs N] [--builds N]
                               [--out DIR] [--results DIR] [--update]
       native_image_compare.py --list
       native_image_compare.py --render [--results DIR]
       native_image_compare.py --annotate-lines [--results DIR] [--cache DIR]
       native_image_compare.py --site-data [--results DIR]
       native_image_compare.py selftest

--commit is needed when the tree is not a git checkout. Run it under `nice` on a quiet machine:
build times use every core. A full run takes hours. --update splits it: the rows measured now
replace those of the same name in results.json and the others stay, and it refuses when the machine,
the JDK, the GraalVM image, the brolgac commit or a setting is not the one in the file. --list prints
the names --only takes, by part. --render writes results.md again from results.json. --site-data
writes the homepage JSON only when every selected program is present with matching output.
"""

import argparse
import dataclasses
import datetime
import hashlib
import json
import os
import pathlib
import re
import shutil
import statistics
import subprocess
import sys
import time

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
import corpus_run  # noqa: E402

REPO = corpus_lib.REPO
HERE = REPO / "scripts" / "native_image_compare"
DRIVERS = REPO / "tests" / "benchmarks" / "native-image" / "drivers"
RESULTS = REPO / "tests" / "benchmarks" / "native-image"
SCHEMA_VERSION = 2

# GraalVM CE for JDK 25 from its official registry: tag 25i6, the same digest as
# 25i6-25.0.5.1-ol10-20261124. Looked up and pulled 2026-12-04.
GRAAL_IMAGE = ("ghcr.io/graalvm/native-image-community"
               "@sha256:821333cda14e1f820a6905960f2ff415c6c8ef9fa4ee0978e5b04083bbea0feb")
RUN_IMAGE = corpus_run.IMAGE
BUILD_MEMORY = "12g"
BUILD_PIDS = "4096"
RUN_MEMORY = corpus_run.SANDBOX_MEMORY
RUN_PIDS = corpus_run.SANDBOX_PIDS
RUN_CORE = "8"
RUN_LOCALE = "C.UTF-8"
BUILD_CONTAINER = (f"no network, read-only root, no capabilities, no new privileges, user 65534, "
                   f"memory {BUILD_MEMORY}, pids {BUILD_PIDS}, all cores, /tmp a tmpfs that allows exec")
RUN_CONTAINER = (f"`{RUN_IMAGE.split('@')[0]}` pinned by digest, no network, read-only root, no "
                 f"capabilities, no new privileges, user 65534, memory {RUN_MEMORY}, pids {RUN_PIDS}, "
                 f"core {RUN_CORE} only (java-multicore and site java: every core), LC_ALL={RUN_LOCALE}")
REQUIRED_OUTPUTS = {
    "grammatica": ("GrammarAnalyzer.java", "GrammarParser.java", "GrammarTokenizer.java", "GrammarConstants.java"),
    "kanzi": ("text.knz",),
}
# The one line of Kanzi's output that differs from run to run.
KANZI_TIMING = re.compile(rb"^(Compressed /input/text\.txt: .*) in [0-9]+ ms$", re.M)
CONFIGS = ["java", "java-multicore", "brolgac", "ni", "ni-capped", "ni-native", "ni-quick"]
# The initial upper bound comes from brolgac's peak; the search also tests below it.
CAPPED_START_FACTOR = 2
JAVA_CONFIGS = {"java", "java-multicore"}
PARTS = ["programs", "growth", "rebuild"]
GROWTH_CONFIGS = ["brolgac", "ni"]
# The rebuild part edits one line of this program's driver.
REBUILD_PROGRAM = "snakeyaml"
REBUILD_LINE = "    private static final int RECORDS = 200;\n"
NI_FLAGS = {"ni": [], "ni-native": ["-march=native"], "ni-quick": ["-Ob"]}
NOTES = [
    "Native Image here is GraalVM Community Edition. Oracle GraalVM has a stronger optimizer and "
    "profile-guided optimization, which this comparison does not use.",
    "Native Image supports far more of Java than brolgac (reflection with configuration, threads, "
    "the whole JDK library). Part of brolgac's faster build is doing less.",
]


# ---------------------------------------------------------------------------------------------
# What the functions below read


@dataclasses.dataclass(frozen=True, kw_only=True)
class Context:
    """What building a program's classes and running it need. compare_builds.py uses it too, so make
    one with `context`, and give a new field no default."""
    cache: pathlib.Path
    helper: pathlib.Path             # the measuring helper, compiled
    jdk: pathlib.Path
    jdk_conf: pathlib.Path
    annotations: pathlib.Path        # the compiled test annotations
    jars: dict
    inputs: dict                     # the folder mounted at /input, by input kind
    warmup: int
    runs: int
    site_programs: bool              # whether java runs on every core


@dataclasses.dataclass(frozen=True, kw_only=True)
class Comparison(Context):
    """What this script's own run adds: one compiler and what to measure with it."""
    out: pathlib.Path
    configs: list
    builds: int
    brolgac: pathlib.Path
    runtime: pathlib.Path
    stdlib: pathlib.Path


def context(cache, out, programs, warmup, runs, site_programs=False):
    """A Context for `programs`, with what it has to make written into the existing folder `out`."""
    inputs = program_inputs(cache, out, programs)
    helper = out / "measure"
    subprocess.run(["cc", "-static", "-O2", "-o", str(helper), str(HERE / "measure.c")], check=True)
    jdk = pathlib.Path(shutil.which("java")).resolve().parents[1]
    annotations = out / "annotations"
    javac(helper, out, "annotations",
          ["-d", str(annotations), *map(str, corpus_lib.java_files_under(REPO / "tests" / "annotations"))])
    return Context(cache=cache, helper=helper, jdk=jdk, jdk_conf=(jdk / "lib" / "jvm.cfg").resolve().parent,
                   annotations=annotations, jars=corpus_lib.jars_by_name(corpus_lib.load_manifest()),
                   inputs=inputs, warmup=warmup, runs=runs, site_programs=site_programs)


def program_inputs(cache, out, programs):
    """Checks or writes the input files that `programs` read."""
    inputs = {}
    if any(p.input_kind == "grammatica" for p in programs):
        grammar = cache / "sources/grammatica/src/grammar/grammar.grammar"
        if not grammar.is_file():
            raise SystemExit("grammatica grammar is missing; run scripts/guards/corpus_fetch.py --only grammatica")
        if hashlib.sha256(grammar.read_bytes()).hexdigest() != "7dc5d2b0bf5a4d63b1b335ca1b45f31e110fd0cd276d19844c80f38a3ec3075a":
            raise SystemExit("grammatica grammar differs from the measured pinned input")
        inputs["grammatica"] = grammar.parent
    if any(p.input_kind == "kanzi" for p in programs):
        folder = out / "kanzi-input"
        folder.mkdir()
        size = 6_000_000
        with (folder / "text.txt").open("wb") as stream:
            index = 0
            while stream.tell() < size:
                line = f"Record {index:08d}: the cranes gather beside the river at dawn; value {index % 997}.\n".encode()
                stream.write(line[:size - stream.tell()])
                index += 1
        inputs["kanzi"] = folder
    return inputs


# ---------------------------------------------------------------------------------------------
# Programs


@dataclasses.dataclass(frozen=True)
class Program:
    name: str
    shape: str
    source: str
    args: tuple
    build: object  # (work folder) -> Built
    input_kind: str = ""
    site_name: str = ""


@dataclasses.dataclass
class Built:
    classes: pathlib.Path            # what brolgac compiles
    classpath: list                  # what java and native-image load: classes plus annotations
    main: str                        # binary name, with slashes
    javac: dict                      # the javac measurement
    jars: list = dataclasses.field(default_factory=list)  # the program's own jars
    sources: list = dataclasses.field(default_factory=list)  # Java source given to javac


def source_lines(files):
    """Count nonblank Java lines with source outside comments, including library sources."""
    total = 0
    for path in sorted(set(files)):
        source = path.read_text()
        block = False
        text_block = False
        text_escape = False
        for line in source.splitlines():
            code = []
            quote = None
            escape = False
            i = 0
            while i < len(line):
                pair = line[i:i + 2]
                if block:
                    if pair == "*/":
                        block = False
                        i += 2
                    else:
                        i += 1
                elif text_block:
                    if line.startswith('"""', i) and not text_escape:
                        code.append('"""')
                        text_block = False
                        i += 3
                    else:
                        code.append(line[i])
                        text_escape = line[i] == "\\" and not text_escape
                        i += 1
                elif quote:
                    code.append(line[i])
                    if escape:
                        escape = False
                    elif line[i] == "\\":
                        escape = True
                    elif line[i] == quote:
                        quote = None
                    i += 1
                elif pair == "//":
                    break
                elif pair == "/*":
                    block = True
                    i += 2
                elif line.startswith('"""', i):
                    code.append('"""')
                    text_block = True
                    text_escape = False
                    i += 3
                else:
                    code.append(line[i])
                    if line[i] in ('"', "'"):
                        quote = line[i]
                    i += 1
            total += bool("".join(code).strip())
            text_escape = False
    return total


def compiled_sources(classes, roots):
    """Find the source of each class javac actually emitted, including nested classes."""
    files = set()
    for cls in classes.rglob("*.class"):
        relative = cls.relative_to(classes)
        source = relative.with_name(relative.stem.split("$")[0] + ".java")
        matches = [root / source for root in roots if (root / source).is_file()]
        if not matches:
            details = subprocess.run(["javap", "-verbose", str(cls)], capture_output=True, text=True, check=True).stdout
            names = [line.split('SourceFile: "', 1)[1].split('"', 1)[0]
                     for line in details.splitlines() if 'SourceFile: "' in line]
            if len(names) != 1:
                raise SystemExit(f"{cls}: no unique SourceFile attribute")
            matches = [root / relative.parent / names[0] for root in roots
                       if (root / relative.parent / names[0]).is_file()]
        if not matches:
            raise SystemExit(f"{cls}: no matching source in {roots}")
        files.add(matches[0])
    return sorted(files)


def measure_host(helper, argv, out, name, warmup=0, runs=1):
    """Runs argv on the host under the helper and returns its measured runs."""
    json_path, stdout_path = out / f"{name}.json", out / f"{name}.stdout"
    json_path.unlink(missing_ok=True)
    with open(out / f"{name}.stderr", "w") as stderr:
        status = subprocess.run([str(helper), str(warmup), str(runs), str(stdout_path), str(json_path), *argv],
                                stderr=stderr).returncode
    samples = [json.loads(line) for line in json_path.read_text().splitlines()]
    if status != 0:
        raise SystemExit(f"{name} failed, see {out / f'{name}.stderr'}")
    return samples


def javac(helper, work, name, args):
    samples = measure_host(helper, ["javac", *args], work, f"{name}-javac")
    return summarize_builds(samples)


def build_simple(sources, main, annotations=False):
    def build(work, ctx):
        classes = work / "classes"
        extra = [ctx.annotations] if annotations else []
        files = sources(ctx)
        result = javac(ctx.helper, work, "program",
                       ["-nowarn", *(["-cp", str(ctx.annotations)] if annotations else []), "-d", str(classes),
                        *map(str, files)])
        return Built(classes, [classes, *extra], main, result, sources=files)
    return build


def build_corpus(source_name, unit_name, main, driver=None):
    def build(work, ctx):
        source = next(s for s in corpus_lib.load_manifest()["source"] if s["name"] == source_name)
        unit = next(u for u in source["unit"] if u["name"] == unit_name)
        checkout = corpus_lib.source_dir(ctx.cache, source)
        if not checkout.is_dir():
            raise SystemExit(f"{source_name} is not fetched into {ctx.cache}; run scripts/guards/corpus_fetch.py first")
        staged = corpus_run.stage_unit(checkout, unit, work / "staged")
        roots = ([DRIVERS / driver] if driver else []) + [staged] + \
            [REPO / d for d in unit.get("drivers", [])] + [REPO / s for s in unit.get("stubs", [])]
        classes = work / "classes"
        result = javac(ctx.helper, work, "program",
                       [*corpus_run.RUN_JAVAC_FLAGS, "-sourcepath", os.pathsep.join(map(str, roots)),
                        "-d", str(classes), str(corpus_run.find_entry(main, roots))])
        files = compiled_sources(classes, roots)
        return Built(classes, [classes], main.replace(".", "/"), result, sources=files)
    return build


def build_app(source_name):
    def build(work, ctx):
        name, source, unit, entry = next(g for g in growth_programs() if g[0] == source_name)
        return build_growth_classes(ctx, source, unit, entry, work)
    return build


PROGRAMS = [
    Program("hello", "startup", "tests/budget/Hello.java", (),
            build_simple(lambda ctx: [REPO / "tests" / "budget" / "Hello.java"], "Hello")),
    Program("snakeyaml", "YAML load and dump, the largest program", "snakeyaml-engine YamlLoop", ("40",),
            build_corpus("snakeyaml-engine", "core", "YamlLoop", "snakeyaml-engine")),
    Program("ablation", "optimizer ablation benchmark", "tests/benchmarks/BenchAblation.java", (),
            build_simple(lambda ctx: [REPO / "tests" / "benchmarks" / "BenchAblation.java"], "BenchAblation",
                         annotations=True)),
    Program("fannkuchredux", "small benchmark", "benchmarksgame fannkuchredux-2", ("10",),
            build_corpus("benchmarksgame", "fannkuchredux-2", "fannkuchredux")),
    Program("storage", "allocation-heavy", "are-we-fast-yet Storage", ("400",),
            build_corpus("are-we-fast-yet", "benchmarks", "RunStorageLoop", "are-we-fast-yet")),
    Program("havlak", "collections-heavy (the suite's own)", "are-we-fast-yet Havlak", ("150",),
            build_corpus("are-we-fast-yet", "benchmarks", "RunHavlakLoop", "are-we-fast-yet")),
    Program("minimal-json", "java.util collections and strings", "minimal-json", ("300",),
            build_corpus("minimal-json", "core", "JsonLoop", "minimal-json")),
    Program("nbody", "double arithmetic in a nested loop", "benchmarksgame nbody-1", ("2000000",),
            build_corpus("benchmarksgame", "nbody-1", "nbody")),
    Program("exp4j", "largest corpus program", "exp4j", ("2000",),
            build_corpus("exp4j", "core", "Exp4jLoop", "exp4j")),
    Program("commons-cli", "option parser driver", "commons-cli ParseOptions", (),
            build_corpus("commons-cli", "core", "ParseOptions"), site_name="commons-cli/ParseOptions"),
    Program("jbock", "command parser driver", "jbock ParseCommand", (),
            build_corpus("jbock", "core", "ParseCommand"), site_name="jbock/ParseCommand"),
    Program("gson", "JSON streaming driver", "gson StreamJson", (),
            build_corpus("gson", "core", "StreamJson"), site_name="gson/StreamJson"),
    Program("grammatica", "parser generator", "grammatica", ("/input/grammar.grammar", "--javaoutput", "/out"),
            build_app("grammatica"), "grammatica", "grammatica"),
    Program("kanzi", "single-threaded file compression", "kanzi", ("--compress", "--input=/input/text.txt",
            "--output=/out/text.knz", "--force", "--jobs=1", "--verbose=0"),
            build_app("kanzi"), "kanzi", "kanzi"),
    Program("orbit", "short-lived records in a floating-point loop", "tests/benchmarks/BenchOrbit.java", (),
            build_simple(lambda ctx: [REPO / "tests" / "benchmarks" / "BenchOrbit.java"], "BenchOrbit")),
    Program("orbit-static", "orbit with no value live across a call after the loop",
            "tests/benchmarks/BenchOrbitStatic.java", (),
            build_simple(lambda ctx: [REPO / "tests" / "benchmarks" / "BenchOrbitStatic.java"], "BenchOrbitStatic")),
]


SITE_SELECTION = json.loads((REPO / "docs/site/program-selection.json").read_text())
for site_name in SITE_SELECTION:
    if site_name in {p.site_name for p in PROGRAMS}:
        continue
    source_name, run_name = site_name.split("/", 1)
    source = next(s for s in corpus_lib.load_manifest()["source"] if s["name"] == source_name)
    unit, entry = next((u, e) for u in source["unit"] for e in u.get("runs", []) if e["name"] == run_name)
    PROGRAMS.append(Program(site_name, "corpus driver", site_name,
                            tuple(entry.get("args", [])),
                            lambda work, ctx, source=source, unit=unit, entry=entry:
                                build_growth_classes(ctx, source, unit, entry, work), site_name=site_name))


# ---------------------------------------------------------------------------------------------
# Building


def summarize_builds(samples):
    """The median of each figure, with the lowest and the highest."""
    figures = {"wall_s": [s["wall"] for s in samples], "cpu_s": [s["user"] + s["sys"] for s in samples],
               "peak_mb": [s["maxrss_kb"] / 1024 for s in samples]}
    summary = {"builds": len(samples)}
    for name, values in figures.items():
        summary |= {name: statistics.median(values), f"{name}_min": min(values), f"{name}_max": max(values)}
    return summary


def sizes(binary, work):
    stripped = work / f"{binary.name}.stripped"
    subprocess.run(["strip", "-o", str(stripped), str(binary)], check=True)
    return {"unstripped_mb": binary.stat().st_size / 1e6, "stripped_mb": stripped.stat().st_size / 1e6}


def load_average():
    return float(pathlib.Path("/proc/loadavg").read_text().split()[0])


def brolgac_inputs(stdlib, built):
    """The program's classes as an argument, or with its jars as a class path."""
    options = ["--no-project", "--stdlib", str(stdlib), "--main", built.main]
    if built.jars or built.classes.suffix == ".jar":
        return [*options, "-cp", os.pathsep.join(map(str, [built.classes, *built.jars]))]
    return [*options, str(built.classes)]


def build_brolgac(ctx, built, work, builds=None):
    binary = work / "brolgac.bin"
    # `--no-strip`, because `sizes` reports the binary both with symbols and without.
    samples = measure_host(ctx.helper, [str(ctx.brolgac), "--no-strip", *brolgac_inputs(ctx.stdlib, built), "-o", str(binary),
                                        "--runtime", str(ctx.runtime)], work, "brolgac-build", runs=builds or ctx.builds)
    return binary, summarize_builds(samples)


def writable_folder(path):
    """A folder the container's user 65534 can write to."""
    path.mkdir(parents=True)
    path.chmod(0o777)
    return path


def build_native_image(ctx, built, work, config, builds=None):
    out = writable_folder(work / f"{config}-out")
    mounts = [f"{c}:/cp/{i}:ro" for i, c in enumerate(built.classpath)]
    cmd = [
        "docker", "run", "--rm", "--init",
        "--network", "none", "--read-only", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
        "--pids-limit", BUILD_PIDS, "--memory", BUILD_MEMORY, "--user", "65534:65534",
        # The builder compiles and runs a small C program in /tmp to find struct offsets.
        "--tmpfs", "/tmp:exec", "-e", "HOME=/tmp", "-w", "/out",
        "-v", f"{out}:/out", "-v", f"{ctx.helper}:/measure:ro",
        *(arg for m in mounts for arg in ("-v", m)),
        "--entrypoint", "/measure", GRAAL_IMAGE,
        "0", str(builds or ctx.builds), "/out/build.log", "/out/build.json",
        "native-image", "-cp", ":".join(f"/cp/{i}" for i in range(len(mounts))),
        *NI_FLAGS[config], built.main.replace("/", "."), "-o", "/out/bin",
    ]
    with open(work / f"{config}-docker.log", "w") as log:
        status = subprocess.run(cmd, stdout=log, stderr=subprocess.STDOUT).returncode
    build_log = (out / "build.log").read_text(errors="replace") if (out / "build.log").exists() else ""
    if status != 0:
        errors = [line for line in build_log.splitlines() if "Error" in line or "error" in line]
        return None, {"failed": errors[0] if errors else f"exit {status}, see {work}"}
    samples = [json.loads(line) for line in (out / "build.json").read_text().splitlines()]
    binary = work / f"{config}.bin"
    shutil.copyfile(out / "bin", binary)
    binary.chmod(0o755)
    return binary, summarize_builds(samples)


# ---------------------------------------------------------------------------------------------
# Running


def percentiles(values):
    """The 10th and the 90th percentile."""
    if len(values) == 1:
        return values[0], values[0]
    tenths = statistics.quantiles(values, n=10, method="inclusive")
    return tenths[0], tenths[-1]


def sandbox(pinned=True):
    """The start of the command for every program run, so that all sides get one sandbox and one
    locale."""
    return ["docker", "run", "--rm", "--init", "--network", "none", "--read-only", "--cap-drop", "ALL",
            "--security-opt", "no-new-privileges", "--pids-limit", RUN_PIDS, "--memory", RUN_MEMORY,
            *(["--cpuset-cpus", RUN_CORE] if pinned else []), "--user", "65534:65534",
            "-e", f"LC_ALL={RUN_LOCALE}"]


def input_mount(ctx, input_kind):
    return ["-v", f"{ctx.inputs[input_kind]}:/input:ro"] if input_kind else []


def output_digests(out, input_kind):
    """The checksums of what the last launch in `out` printed and of the files it wrote."""
    measured = (out / "stdout", out / "runs.json")
    files = {p.relative_to(out).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
             for p in out.rglob("*") if p.is_file() and p not in measured}
    stdout = (out / "stdout").read_bytes()
    if input_kind == "kanzi":
        stdout = KANZI_TIMING.sub(rb"\1 in <elapsed> ms", stdout)
    return {"stdout_md5": hashlib.md5(stdout).hexdigest(),
            "artifacts_sha256": hashlib.sha256(json.dumps(files, sort_keys=True).encode()).hexdigest()}


def run_in_container(ctx, built, work, config, binary, args, warmup=None, runs=None, label=None, input_kind=""):
    out = work / f"{label or config}-run"
    if out.exists():
        shutil.rmtree(out)
    writable_folder(out)
    if config in JAVA_CONFIGS:
        argv = [str(ctx.jdk / "bin" / "java"), corpus_lib.NO_PERF_DATA,
                "-cp", ":".join(f"/cp/{i}" for i in range(len(built.classpath))), built.main.replace("/", "."), *args]
        mounts = [f"{c}:/cp/{i}:ro" for i, c in enumerate(built.classpath)]
    else:
        argv = ["/program", *args]
        mounts = [f"{binary}:/program:ro"]
    cmd = [
        *sandbox(pinned=config != "java-multicore" and not (ctx.site_programs and config == "java")),
        "-v", f"{out}:/out", "-v", f"{ctx.helper}:/measure:ro",
        "-v", f"{ctx.jdk}:{ctx.jdk}:ro", "-v", f"{ctx.jdk_conf}:{ctx.jdk_conf}:ro",
        *(arg for m in mounts for arg in ("-v", m)), *input_mount(ctx, input_kind),
        "-w", "/out", "--entrypoint", "/measure", RUN_IMAGE,
        str(ctx.warmup if warmup is None else warmup), str(ctx.runs if runs is None else runs),
        "/out/stdout", "/out/runs.json", *argv,
    ]
    with open(work / f"{label or config}-run.log", "w") as log:
        status = subprocess.run(cmd, stdout=log, stderr=subprocess.STDOUT).returncode
    samples = [json.loads(line) for line in (out / "runs.json").read_text().splitlines()]
    if status != 0:
        return {"failed": f"exit {samples[-1]['status'] if samples else status}, "
                          f"see {work / f'{label or config}-run.log'}"}
    for name in REQUIRED_OUTPUTS.get(input_kind, ()):
        artifact = out / name
        if not artifact.is_file() or artifact.stat().st_size == 0:
            return {"failed": f"missing or empty output {name} after the last launch"}
    walls = [s["wall"] * 1000 for s in samples]
    low, high = percentiles(walls)
    return {
        "median_ms": statistics.median(walls),
        "min_ms": min(walls),
        "p10_ms": low,
        "p90_ms": high,
        "peak_mb": max(s["maxrss_kb"] for s in samples) / 1024,
        "peak_mb_median": statistics.median(s["maxrss_kb"] for s in samples) / 1024,
        **output_digests(out, input_kind),
    }


def run_capped(ctx, built, work, binary, args, brolgac_peak_mb, expected, input_kind=""):
    """Bisect whole-MiB limits; verify both sides of the final boundary."""
    tried = []
    outcomes = {}

    def completes(xmx):
        if xmx in outcomes:
            return outcomes[xmx]
        checks = []
        for attempt in range(3):
            probe = run_in_container(ctx, built, work, "ni", binary, [f"-Xmx{xmx}m", *args],
                                     warmup=0, runs=1, label=f"ni-capped-{xmx}m-{attempt}",
                                     input_kind=input_kind)
            checks.append("failed" not in probe and probe["stdout_md5"] == expected["stdout_md5"] and
                          probe["artifacts_sha256"] == expected["artifacts_sha256"])
            if not checks[-1]:
                break
        ok = len(checks) == 3 and all(checks)
        tried.append({"xmx_mb": xmx, "completed": ok, "runs": checks})
        outcomes[xmx] = ok
        return ok

    low = 0
    high = max(1, round(CAPPED_START_FACTOR * brolgac_peak_mb))
    while not completes(high):
        low, high = high, high * 2
        if high > 2048:
            raise SystemExit(f"Native Image did not complete at a heap up to {low} MiB, see {work}")
    while high - low > 1:
        mid = (low + high) // 2
        if completes(mid):
            high = mid
        else:
            low = mid
    bisection_limit = high
    # Bisection assumes monotonicity. Check every lower whole-MiB limit so a
    # successful island below a failed probe cannot be called "smallest".
    for candidate in range(1, high):
        if completes(candidate):
            high = candidate
            break
    nonmonotonic = high != bisection_limit
    byte_checks = []
    for attempt in range(3):
        probe = run_in_container(ctx, built, work, "ni", binary, ["-Xmx1", *args], warmup=0, runs=1,
                                 label=f"ni-capped-1byte-{attempt}", input_kind=input_kind)
        byte_checks.append("failed" not in probe and probe["stdout_md5"] == expected["stdout_md5"] and
                           probe["artifacts_sha256"] == expected["artifacts_sha256"])
        if not byte_checks[-1]:
            break
    byte_completes = len(byte_checks) == 3 and all(byte_checks)
    tried.append({"xmx_bytes": 1, "completed": byte_completes, "runs": byte_checks})
    if byte_completes:
        # No smaller positive integer byte count exists. Zero is a special
        # value, not a positive cap; record its observed behavior separately.
        below = {"xmx_mb": 0, "completed": completes(0), "not_positive_cap": True}
        cap_arg = "-Xmx1"
        nonmonotonic = nonmonotonic or high > 1
    else:
        if high == 1:
            raise SystemExit(f"sub-MiB cap boundary needs a finer search, see {work}")
        assert not completes(high - 1)
        below = {"xmx_mb": high - 1, "completed": False}
        cap_arg = f"-Xmx{high}m"
    assert completes(high)
    run = run_in_container(ctx, built, work, "ni", binary, [cap_arg, *args], label="ni-capped",
                           input_kind=input_kind)
    run["grid_xmx_mb"] = high
    if byte_completes:
        run["xmx_bytes"] = 1
    else:
        run["xmx_mb"] = high
    run["below"] = below
    run["nonmonotonic"] = nonmonotonic
    run["tried"] = tried
    return run


def container_overhead(ctx, work):
    """Seconds from `docker run` to exit for a command that does nothing, which every figure excludes."""
    out = writable_folder(work / "overhead")
    start = time.monotonic()
    subprocess.run(["docker", "run", "--rm", "--init", "--network", "none", "--read-only", "--cap-drop", "ALL",
                    "--security-opt", "no-new-privileges", "--user", "65534:65534", "-v", f"{out}:/out",
                    "-v", f"{ctx.helper}:/measure:ro", "--entrypoint", "/measure", RUN_IMAGE,
                    "0", "1", "/out/stdout", "/out/runs.json", "/bin/true"], check=True)
    return time.monotonic() - start


# ---------------------------------------------------------------------------------------------
# One program


def compare_program(ctx, program):
    work = ctx.out / program.name
    work.mkdir(parents=True)
    print(f"{program.name}: javac", flush=True)
    built = program.build(work, ctx)
    row = {"name": program.name, "shape": program.shape, "source": program.source, "args": list(program.args),
           "lines": source_lines(built.sources),
           "javac": built.javac, "configs": {}}
    binaries = {}
    for config in ctx.configs:
        if config in JAVA_CONFIGS or config == "ni-capped":
            row["configs"][config] = {}
            continue
        print(f"{program.name}: build {config}", flush=True)
        load = load_average()
        if config == "brolgac":
            binary, build = build_brolgac(ctx, built, work)
        else:
            binary, build = build_native_image(ctx, built, work, config)
        build["load_average"] = [load, load_average()]
        entry = {"build": build}
        if binary is not None:
            entry["size"] = sizes(binary, work)
            binaries[config] = binary
        row["configs"][config] = entry
    for config in ctx.configs:
        if config == "ni-capped":
            continue
        if config not in JAVA_CONFIGS and config not in binaries:
            continue
        print(f"{program.name}: run {config}", flush=True)
        row["configs"][config]["run"] = run_in_container(ctx, built, work, config, binaries.get(config),
                                                         program.args, input_kind=program.input_kind)
    expected = row["configs"].get("java", {}).get("run", {}).get("stdout_md5")
    if "ni-capped" in ctx.configs:
        print(f"{program.name}: run ni-capped", flush=True)
        brolgac_peak = row["configs"]["brolgac"]["run"]["peak_mb"]
        row["configs"]["ni-capped"]["run"] = run_capped(ctx, built, work, binaries["ni"], program.args,
                                                        brolgac_peak, row["configs"]["java"]["run"],
                                                        program.input_kind)
    for config, entry in row["configs"].items():
        if "run" in entry and "stdout_md5" in entry["run"]:
            entry["run"]["matches_java"] = (entry["run"]["stdout_md5"] == expected and
                entry["run"]["artifacts_sha256"] == row["configs"]["java"]["run"]["artifacts_sha256"])
    return row


def failed_program_configs(rows):
    """Build, run and output failures that make a measurement command unsuccessful."""
    return [f"{row['name']}/{config}" for row in rows for config, entry in row["configs"].items()
            if entry.get("build", {}).get("failed") or entry.get("run", {}).get("failed") or
            (config != "ni-capped" and "run" not in entry) or
            entry.get("run", {}).get("matches_java") is False]


# ---------------------------------------------------------------------------------------------
# Growth


def growth_programs():
    """(name, source, unit, main class) of every corpus program: the ones corpus_run.py executes, and
    the applications, which are only compiled."""
    found = []
    for source in corpus_lib.load_manifest()["source"]:
        for unit in source["unit"]:
            for entry in unit.get("runs", []):
                found.append((f"{source['name']}/{entry['name']}", source, unit, entry))
            if source["tier"] == "apps":
                found.append((source["name"], source, unit, {"main": unit["main"]}))
    names = [name for name, *_ in found]
    assert len(names) == len(set(names)), "two corpus programs have one name"
    return found


def annotate_source_lines(results, cache):
    """Compile pinned sources to find the classes counted in measured growth rows."""
    import tempfile
    sources = {name: (source, unit, entry) for name, source, unit, entry in growth_programs()}
    with tempfile.TemporaryDirectory() as tmp:
        root = pathlib.Path(tmp)
        ctx = context(cache.resolve(), root, [], warmup=0, runs=1)
        for index, row in enumerate(results["growth"]):
            if not all("wall_s" in row["configs"].get(c, {}) for c in GROWTH_CONFIGS):
                continue
            source, unit, entry = sources[row["name"]]
            work = root / str(index)
            work.mkdir()
            built = build_growth_classes(ctx, source, unit, entry, work)
            row["lines"] = source_lines(built.sources)


def write_site_data(results, site=None):
    """Write homepage data only from one complete, clean run of the selected programs."""
    program_names = {p.site_name: p.name for p in PROGRAMS if p.site_name}
    wanted = {"hello", *(program_names[name] for name in SITE_SELECTION)}
    rows = results["programs"]
    names = [row["name"] for row in rows]
    if len(names) != len(set(names)):
        raise SystemExit("site data has duplicate program names")
    if set(names) != wanted:
        raise SystemExit(f"site data needs exactly {len(wanted)} selected programs, including hello")
    if results.get("growth") != [] or results.get("rebuild") is not None:
        raise SystemExit("site data needs a programs-only run")
    settings = results["settings"]
    for key, expected in (("warmup", 3), ("runs", 30), ("builds", 5),
                          ("configs", ["java", "brolgac", "ni"])):
        if settings.get(key) != expected:
            raise SystemExit(f"site data needs {key}={expected}")
    placement = settings.get("run_placement")
    if placement != {"java": "all available CPUs", "brolgac": f"CPU {RUN_CORE}",
                     "ni": f"CPU {RUN_CORE}"}:
        raise SystemExit("site data needs OpenJDK on all CPUs and native programs on one CPU")
    if settings.get("run_locale") != "C.UTF-8":
        raise SystemExit("site data needs a shared C.UTF-8 locale")
    if (settings.get("build_container") != BUILD_CONTAINER or settings.get("run_container") != RUN_CONTAINER or
            results.get("graalvm", {}).get("image") != GRAAL_IMAGE or
            settings.get("native_image_flags", {}).get("ni") != []):
        raise SystemExit("site data needs the pinned build and run containers and default Native Image build")
    expected_args = {p.name: list(p.args) for p in PROGRAMS if p.name in wanted}
    by_name = {}
    for row in rows:
        name = row["name"]
        if "measured" in row or results.get("merged"):
            raise SystemExit(f"{name}: site data cannot use a merged run")
        if row.get("args") != expected_args[name]:
            raise SystemExit(f"{name}: site data has different arguments")
        if not isinstance(row.get("lines"), int) or row["lines"] <= 0:
            raise SystemExit(f"{name}: site data lacks a source-line count")
        configs = row.get("configs", {})
        if set(configs) != {"java", "brolgac", "ni"}:
            raise SystemExit(f"{name}: site data needs all three runtimes")
        reference = configs["java"].get("run", {})
        for config in ("java", "brolgac", "ni"):
            entry = configs[config]
            run = entry.get("run", {})
            if entry.get("failed") or run.get("failed") or run.get("matches_java") is not True:
                raise SystemExit(f"{name}/{config}: site data needs a successful matching run")
            if not all(run.get(key) is not None for key in ("median_ms", "peak_mb_median",
                                                              "stdout_md5", "artifacts_sha256")):
                raise SystemExit(f"{name}/{config}: site data lacks run figures or checksums")
            if (run["stdout_md5"], run["artifacts_sha256"]) != (reference.get("stdout_md5"),
                                                                   reference.get("artifacts_sha256")):
                raise SystemExit(f"{name}/{config}: stdout or output files differ from OpenJDK")
            if config != "java":
                build = entry.get("build", {})
                if build.get("failed") or build.get("builds") != 5 or build.get("wall_s") is None:
                    raise SystemExit(f"{name}/{config}: site data needs five successful builds")
        by_name[name] = row
    jdk = re.match(r'openjdk version "(\d+)\.', results["jdk"])
    if not jdk:
        raise SystemExit("site data needs an OpenJDK version")
    cpu = re.sub(r"^\d+(?:st|nd|rd|th) Gen ", "", results["machine"]["cpu"])
    cpu = cpu.replace("Intel(R) Core(TM)", "Intel Core")
    article = "an" if cpu.startswith("Intel") else "a"
    stamp = {"commit": results["brolgac_commit"], "date": results["generated"],
             "machine": results["machine"]["cpu"], "run_placement": placement,
             "run_locale": "C.UTF-8"}
    programs = []
    for name in SITE_SELECTION:
        row = by_name[program_names[name]]
        configs = row["configs"]
        programs.append({"name": name, "lines": row["lines"],
                         "java_mib": configs["java"]["run"]["peak_mb_median"],
                         "brolga_mib": configs["brolgac"]["run"]["peak_mb_median"],
                         "java_ms": configs["java"]["run"]["median_ms"],
                         "brolga_ms": configs["brolgac"]["run"]["median_ms"],
                         "same_stdout": True,
                         "brolga_build_s": configs["brolgac"]["build"]["wall_s"],
                         "ni_build_s": configs["ni"]["build"]["wall_s"]})
    def bar(name):
        c = by_name[program_names[name]]["configs"]
        return {"program": name,
                "run_ms": {"brolga": c["brolgac"]["run"]["median_ms"],
                           "java": c["java"]["run"]["median_ms"]},
                "native_image_ms": c["ni"]["run"]["median_ms"]}
    figures = {**stamp, "measured": f"Measured {stamp['date']}, OpenJDK {jdk[1]} on {article} {cpu}.",
               "hello_run_ms": by_name["hello"]["configs"]["brolgac"]["run"]["median_ms"],
               "race_slower": 30, "tool": bar("grammatica")}
    program_text = json.dumps({**stamp, "programs": programs}, indent=2) + "\n"
    figure_text = json.dumps(figures, indent=2) + "\n"
    site = REPO / "docs/site" if site is None else site
    (site / "programs.json").write_text(program_text)
    (site / "figures.json").write_text(figure_text)


def build_growth_classes(ctx, source, unit, entry, work):
    """The program's classes, as corpus_run.py or corpus_check.py compiles them."""
    checkout = corpus_lib.source_dir(ctx.cache, source)
    classes = work / "classes"
    main = entry["main"].replace(".", "/")
    if source["tier"] != "apps":
        staged = corpus_run.stage_unit(checkout, unit, work / "staged")
        roots = [staged, *(REPO / d for d in unit.get("drivers", [])), *(REPO / s for s in unit.get("stubs", []))]
        result = javac(ctx.helper, work, "program",
                       [*corpus_run.RUN_JAVAC_FLAGS, "-sourcepath", os.pathsep.join(map(str, roots)), "-d", str(classes),
                        str(corpus_run.find_entry(entry["main"], roots)),
                        *(str(staged / f) for f in entry.get("sources", []))])
        files = compiled_sources(classes, roots)
        return Built(classes, [classes], main, result, sources=files)
    jars = [corpus_lib.jar_path(ctx.cache, ctx.jars[name]) for name in unit.get("jars", [])]
    if unit.get("binary"):
        files = corpus_lib.unit_sources(checkout, unit, work / "renamed")
        return Built(corpus_lib.binary_path(ctx.cache, source), [corpus_lib.binary_path(ctx.cache, source), *jars],
                     main, None, jars, files)
    files = corpus_lib.unit_sources(checkout, unit, work / "renamed")
    corpus_lib.write_argfile(work / "sources.txt", files)
    result = javac(ctx.helper, work, "program",
                   [*corpus_lib.JAVAC_FLAGS, "-d", str(classes), *unit.get("javac_args", []),
                    *(["-sourcepath", os.pathsep.join(str(checkout / p) for p in unit["sourcepath"])]
                      if unit.get("sourcepath") else []),
                    *(["-cp", os.pathsep.join(map(str, jars))] if jars else []), f"@{work / 'sources.txt'}"])
    return Built(classes, [classes, *jars], main, result, jars, files)


def measure_growth(ctx, name, source, unit, entry):
    work = ctx.out / "growth" / name
    work.mkdir(parents=True)
    print(f"growth {name}", flush=True)
    built = build_growth_classes(ctx, source, unit, entry, work)
    row = {"name": name, "configs": {}, "lines": source_lines(built.sources)}
    check = subprocess.run([str(ctx.brolgac), "--check", "--format=json", *brolgac_inputs(ctx.stdlib, built)],
                           capture_output=True)
    (work / "check.json").write_bytes(check.stdout)
    (work / "check.stderr").write_bytes(check.stderr)
    summary = json.loads(check.stdout).get("summary") if check.stdout else None
    if summary is None:
        raise SystemExit(f"{name}: --check exit {check.returncode} gave no summary, see {work / 'check.stderr'}")
    row["methods"] = summary["program_methods_total"]
    if check.returncode == corpus_lib.EXIT_UNSUPPORTED:
        findings = summary["program_findings"] + summary["stdlib_findings"]
        row["refused"] = f"brolgac refuses it: {findings} finding{'s' if findings != 1 else ''}"
        return row
    if check.returncode != 0:
        raise SystemExit(f"{name}: --check exit {check.returncode}, see {work / 'check.stderr'}")
    load = load_average()
    row["configs"]["brolgac"] = build_brolgac(ctx, built, work)[1]
    row["configs"]["ni"] = build_native_image(ctx, built, work, "ni")[1]
    row["load_average"] = [load, load_average()]
    return row


def fit(points):
    """The least-squares line through (x, y) points: slope, intercept and r squared."""
    xs, ys = zip(*points)
    slope, intercept = statistics.linear_regression(xs, ys)
    mean = statistics.fmean(ys)
    total = sum((y - mean) ** 2 for y in ys)
    left = sum((y - slope * x - intercept) ** 2 for x, y in points)
    return {"slope": slope, "intercept": intercept, "r_squared": 1 - left / total if total else 1.0}


def growth_fits(rows):
    """One line per side and figure, over the programs that both sides build."""
    both = [r for r in rows if all("wall_s" in r["configs"].get(c, {}) for c in GROWTH_CONFIGS)]
    if len({r["methods"] for r in both}) < 2:
        return {}, both
    return {c: {figure: fit([(r["methods"], r["configs"][c][figure]) for r in both])
                for figure in ("wall_s", "cpu_s", "peak_mb")} for c in GROWTH_CONFIGS}, both


# ---------------------------------------------------------------------------------------------
# Rebuild


def measure_rebuild(ctx):
    """Builds REBUILD_PROGRAM once, then edits one line, compiles that file and builds again, for
    ctx.builds edits. Each side's output folder keeps what its earlier build left."""
    program = next(p for p in PROGRAMS if p.name == REBUILD_PROGRAM)
    work = ctx.out / "rebuild"
    work.mkdir(parents=True)
    print(f"rebuild {program.name}", flush=True)
    built = program.build(work, ctx)
    drivers = list((DRIVERS / "snakeyaml-engine").rglob(f"{built.main}.java"))
    assert len(drivers) == 1, f"one driver of {REBUILD_PROGRAM} holds its main class"
    source = drivers[0].read_text()
    assert source.count(REBUILD_LINE) == 1, f"{drivers[0]} holds the line that the rebuild edits once"
    edited = work / "edited" / drivers[0].name
    edited.parent.mkdir()
    samples = {"javac": [], **{c: [] for c in GROWTH_CONFIGS}}
    build_brolgac(ctx, built, work, builds=1)
    for i in range(1, ctx.builds + 1):
        edited.write_text(source.replace(REBUILD_LINE, REBUILD_LINE.replace("200", str(200 + i))))
        samples["javac"] += measure_host(ctx.helper, ["javac", *corpus_run.RUN_JAVAC_FLAGS, "-cp", str(built.classes),
                                                      "-d", str(built.classes), str(edited)], work, "edit-javac")
        step = work / f"edit-{i}"
        step.mkdir()
        for config in GROWTH_CONFIGS:
            if config == "brolgac":
                _, build = build_brolgac(ctx, built, work, builds=1)
            else:
                _, build = build_native_image(ctx, built, step, config, builds=1)
            if "failed" in build:
                raise SystemExit(f"rebuild {program.name}: {config} failed: {build['failed']}")
            samples[config].append({"wall": build["wall_s"], "user": build["cpu_s"], "sys": 0,
                                    "maxrss_kb": build["peak_mb"] * 1024})
    return {"name": program.name, "edit": REBUILD_LINE.strip(),
            **{name: summarize_builds(values) for name, values in samples.items()}}


# ---------------------------------------------------------------------------------------------
# Output


def brolgac_commit(given):
    if given:
        return given
    head = subprocess.run(["git", "-C", str(REPO), "rev-parse", "HEAD"], capture_output=True, text=True)
    if head.returncode != 0:
        raise SystemExit("this tree is not a git checkout; pass --commit SHA")
    dirty = subprocess.run(["git", "-C", str(REPO), "status", "--porcelain"], capture_output=True, text=True).stdout
    return head.stdout.strip() + ("-dirty" if dirty.strip() else "")


def machine():
    model = next(line.split(":", 1)[1].strip() for line in pathlib.Path("/proc/cpuinfo").read_text().splitlines()
                 if line.startswith("model name"))
    memory_kb = next(int(line.split()[1]) for line in pathlib.Path("/proc/meminfo").read_text().splitlines()
                     if line.startswith("MemTotal"))
    return {"cpu": model, "logical_cpus": os.cpu_count(), "memory_gb": round(memory_kb / 1024 / 1024)}


def fmt(value, spec):
    return "—" if value is None else format(value, spec)


def spread(figures, name, spec, low=None, high=None):
    """`median (low–high)`, or a dash when the setting has no such figure."""
    if figures.get(name) is None:
        return "—"
    low, high = figures[low or f"{name}_min"], figures[high or f"{name}_max"]
    return f"{figures[name]:{spec}} ({low:{spec}}–{high:{spec}})"


def own_stamp(row):
    """Where a row added by a later --update run says when it was measured."""
    own = row.get("measured")
    return f" Measured on {own}." if own else ""


def growth_markdown(rows):
    fits, both = growth_fits(rows)
    lines = ["## Build time against program size", "",
             "Every corpus program that both sides build, smallest first. The size is the number of methods of the "
             "program and its jars that can be reached from its main class, as `brolgac --check` counts them. Methods "
             "of the Java library are not in it. Nothing is executed here.", ""]
    if fits:
        lines += ["The fitted lines, by least squares. r² is the part of the variation that the line explains.", "",
                  "| Setting | Build wall | r² | Build CPU | r² | Build peak memory | r² |",
                  "| --- | --- | ---: | --- | ---: | --- | ---: |"]
        for config, f in fits.items():
            wall, cpu, peak = f["wall_s"], f["cpu_s"], f["peak_mb"]
            lines.append(
                f"| `{config}` | {wall['intercept']:.2f} s + {wall['slope'] * 1000:.3f} s per 1,000 methods "
                f"| {wall['r_squared']:.2f} | {cpu['intercept']:.2f} s + {cpu['slope'] * 1000:.3f} s per 1,000 methods "
                f"| {cpu['r_squared']:.2f} | {peak['intercept']:.0f} MiB + {peak['slope'] * 1000:.1f} MiB per 1,000 methods "
                f"| {peak['r_squared']:.2f} |")
        lines.append("")
    lines += ["| Program | Lines | Methods | `brolgac` wall s | `brolgac` CPU s | `brolgac` peak MiB | `ni` wall s | `ni` CPU s "
              "| `ni` peak MiB |", "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for r in sorted(both, key=lambda r: (r["methods"], r["name"])):
        cells = [spread(r["configs"][c], figure, spec) for c in GROWTH_CONFIGS
                 for figure, spec in (("wall_s", ".2f"), ("cpu_s", ".2f"), ("peak_mb", ".0f"))]
        lines.append(f"| {r['name']} | {r['lines']:,} | {r['methods']:,} | {' | '.join(cells)} |")
    lines.append("")
    rest = sorted((r for r in rows if r not in both), key=lambda r: r["name"].lower())
    if rest:
        lines += [f"Not in the table or the fit: {len(rest)} program{'' if len(rest) == 1 else 's'}. A program that "
                  "`brolgac` refuses was not tried with Native Image.", "", "| Program | Methods | Why |", "| --- | ---: | --- |"]
        for r in rest:
            why = r.get("refused") or "; ".join(
                f"`{c}` failed: {b['failed']}" for c, b in r["configs"].items() if "failed" in b)
            lines.append(f"| {r['name']} | {r['methods']:,} | {why} |")
        lines.append("")
    return lines


def rebuild_markdown(row):
    lines = ["## Rebuild after a one-line edit", "",
             f"{row['name']}, built again after `{row['edit']}` changed its number, a new number each time. "
             f"Both sides build the whole program again.{own_stamp(row)}", "",
             "| Step | Wall s | CPU s | Peak MiB |", "| --- | ---: | ---: | ---: |"]
    for name, label in (("javac", "`javac` of the edited file"), *((c, f"`{c}`") for c in GROWTH_CONFIGS)):
        figures = row[name]
        lines.append(f"| {label} | {spread(figures, 'wall_s', '.2f')} | {spread(figures, 'cpu_s', '.2f')} "
                     f"| {spread(figures, 'peak_mb', '.0f')} |")
    return [*lines, ""]


FIXED = ("schema_version", "brolgac_commit", "jdk", "graalvm", "machine")


def merge_results(old, new):
    """The rows of `new` in place of the rows of the same name in `old`, which keeps its other rows and
    its order. Refuses to mix figures that do not compare."""
    changed = [k for k in FIXED if old.get(k) != new[k]]
    changed += ["settings"] if ({k: v for k, v in old["settings"].items() if k != "container_start_s"}
                               != {k: v for k, v in new["settings"].items() if k != "container_start_s"}) else []
    if changed:
        raise SystemExit(f"--update: results.json has another {', '.join(changed)}; run without --update to start again")
    merged = dict(old)
    merged["merged"] = True
    for part in ("programs", "growth"):
        rows = {r["name"]: {**r, "measured": r.get("measured", old["generated"])} for r in old[part]}
        for r in new[part]:
            rows[r["name"]] = {**r, "measured": new["generated"]}
        merged[part] = list(rows.values())
    if new["rebuild"]:
        merged["rebuild"] = {**new["rebuild"], "measured": new["generated"]}
    elif old["rebuild"]:
        merged["rebuild"] = {**old["rebuild"], "measured": old["rebuild"].get("measured", old["generated"])}
    return merged


def missing_names(results):
    """What a full run has and these results do not, by part."""
    wanted = {"programs": [p.name for p in PROGRAMS], "growth": [name for name, *_ in growth_programs()]}
    absent = {part: [n for n in names if n not in {r["name"] for r in results[part]}] for part, names in wanted.items()}
    absent["rebuild"] = [] if results["rebuild"] else [REBUILD_PROGRAM]
    return {part: names for part, names in absent.items() if names}


def write_markdown(results, path):
    s = results["settings"]
    lines = [
        "# OpenJDK, brolgac and GraalVM Native Image",
        "",
        f"Generated by `scripts/native_image_compare.py` on {results['generated']}. Do not edit by hand.",
        "",
        *(f"- {note}" for note in results["notes"]),
        "",
        "| Item | Value |",
        "| --- | --- |",
        f"| brolgac commit | `{results['brolgac_commit']}` |",
        f"| OpenJDK | `{results['jdk']}` |",
        f"| GraalVM image | `{results['graalvm']['image']}` |",
        f"| `native-image --version` | {'<br>'.join(f'`{v}`' for v in results['graalvm']['version'])} |",
        f"| Machine | {results['machine']['cpu']}, {results['machine']['logical_cpus']} logical CPUs, "
        f"{results['machine']['memory_gb']} GiB |",
        f"| Native Image settings | `ni`: defaults; `ni-capped`: the `ni` binary run with "
        f"the smallest positive `-Xmx` found with whole-MiB bisection and a one-byte boundary probe, "
        f"requiring three matching runs (`-Xmx0m` is not a positive cap); `ni-native`: `-march=native`; `ni-quick`: `-Ob` |",
        f"| Build container | {s['build_container']} |",
        f"| Run container | {s['run_container']} |",
        f"| Run time | median of {s['runs']} runs after {s['warmup']} warm-up runs, inside the container, with the 10th "
        "and 90th percentiles in brackets |",
        f"| Build time | median of {s['builds']} builds, with the fastest and the slowest in brackets |",
        f"| Container start | {s['container_start_s']:.2f} s per container, excluded from every figure |",
        f"| brolgac standard library | built once in {results['stdlib_build']['wall_s']:.1f} s wall, "
        f"{results['stdlib_build']['cpu_s']:.1f} s CPU (`--build-stdlib`), not counted per program |",
        "",
        "Build figures exclude javac, which every setting needs and which is listed per program. "
        "Peak memory is the largest single process. `java` has no build step and no binary.",
        "",
    ]
    for row in results["programs"]:
        j = row["javac"]
        lines += [
            f"## {row['name']}",
            "",
            f"{row['shape']}; {row['source']}; arguments `{' '.join(row['args'])}`. "
            f"javac: {j['wall_s']:.2f} s wall, {j['cpu_s']:.2f} s CPU, {j['peak_mb']:.0f} MiB.{own_stamp(row)}",
            "",
            "| Setting | Build wall s | Build CPU s | Build peak MiB | Binary MB | Stripped MB "
            "| Run median ms | Run peak MiB | Output matches java |",
            "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
        ]
        for config, entry in row["configs"].items():
            build, size, run = entry.get("build", {}), entry.get("size", {}), entry.get("run", {})
            failed = build.get("failed") or run.get("failed")
            if failed:
                lines.append(f"| `{config}` | failed: {failed} | | | | | | | |")
                continue
            cap = (f" (`-Xmx{run['xmx_bytes']}`)" if "xmx_bytes" in run else
                   f" (`-Xmx{run['xmx_mb']}m`)" if "xmx_mb" in run else "")
            lines.append(
                f"| `{config}`{cap} "
                f"| {spread(build, 'wall_s', '.2f')} | {spread(build, 'cpu_s', '.2f')} "
                f"| {spread(build, 'peak_mb', '.0f')} | {fmt(size.get('unstripped_mb'), '.1f')} "
                f"| {fmt(size.get('stripped_mb'), '.1f')} | {spread(run, 'median_ms', '.1f', 'p10_ms', 'p90_ms')} "
                f"| {fmt(run.get('peak_mb'), '.0f')} "
                f"| {'reference' if config == 'java' else 'yes' if run.get('matches_java') else 'NO'} |")
        lines.append("")
    if results["growth"]:
        lines += growth_markdown(results["growth"])
    if results["rebuild"]:
        lines += rebuild_markdown(results["rebuild"])
    if absent := missing_names(results):
        lines += ["## Not measured yet", "", *(f"- {part}: {', '.join(names)}" for part, names in absent.items()), ""]
    path.write_text("\n".join(lines))


# ---------------------------------------------------------------------------------------------


def sample_results():
    """Two small programs, three corpus programs and a rebuild, with figures that are easy to check."""
    def build(wall, peak):
        return summarize_builds([{"wall": wall * f, "user": wall * f, "sys": 0, "maxrss_kb": peak * 1024}
                                 for f in (0.9, 1.0, 1.2)])
    run = {"median_ms": 5.0, "min_ms": 4.0, "p10_ms": 4.5, "p90_ms": 6.5, "peak_mb": 3, "stdout_md5": "0", "matches_java": True}
    return {
        "schema_version": SCHEMA_VERSION, "generated": "2000-01-01", "brolgac_commit": "0" * 8, "jdk": "openjdk",
        "graalvm": {"image": "image", "version": ["v"]}, "machine": {"cpu": "cpu", "logical_cpus": 1, "memory_gb": 1},
        "settings": {"warmup": 1, "runs": 3, "builds": 3, "build_container": "b", "run_container": "r", "container_start_s": 0.1},
        "stdlib_build": build(1, 10), "notes": [],
        "programs": [{"name": n, "shape": "s", "source": "s", "args": [], "javac": build(1, 10),
                      "configs": {"java": {"run": run}, "brolgac": {"build": build(0.5, 20),
                                  "size": {"unstripped_mb": 2, "stripped_mb": 1}, "run": run}}} for n in ("hello", "nbody")],
        "growth": [{"name": n, "methods": m, "lines": m * 3,
                    "configs": {"brolgac": build(1 + m / 1000, 50 + m / 100), "ni": build(10, 900)}}
                   for n, m in (("small", 1000), ("middle", 2000), ("large", 4000))]
                  + [{"name": "refused", "methods": 9000, "configs": {}, "refused": "brolgac refuses it: 2 findings"},
                     {"name": "one-side", "methods": 8000,
                      "configs": {"brolgac": build(3, 60), "ni": {"failed": "Error: no main"}}}],
        "rebuild": {"name": "snakeyaml", "edit": "x = 1;", **{c: build(1, 10) for c in ("javac", *GROWTH_CONFIGS)}},
    }


def selftest():
    import copy
    import tempfile
    global run_in_container
    assert percentiles([float(v) for v in range(11)]) == (1.0, 9.0) and percentiles([3.0]) == (3.0, 3.0)
    line = fit([(0, 1.0), (10, 3.0), (20, 5.0)])
    assert abs(line["slope"] - 0.2) < 1e-12 and abs(line["intercept"] - 1) < 1e-12 and abs(line["r_squared"] - 1) < 1e-12
    assert fit([(0, 0.0), (1, 1.0), (2, 0.0)])["r_squared"] < 0.01, "a line through a peak explains nothing"
    with tempfile.TemporaryDirectory() as folder:
        def digests(files, input_kind=""):
            out = pathlib.Path(tempfile.mkdtemp(dir=folder))
            for name, content in {"stdout": b"", **files}.items():
                (out / name).parent.mkdir(exist_ok=True)
                (out / name).write_bytes(content)
            return output_digests(out, input_kind)

        assert digests({"runs.json": b"1"}) == digests({"runs.json": b"2"}), "the measurements are no output"
        for name in ("data/stdout", "data/runs.json"):
            assert digests({}) != digests({name: b""}), name
        assert digests({"ab": b"c"}) != digests({"a": b"bc"})
        line = b"Compressed /input/text.txt: 9 => 3 (33.33%%) in %d ms\n"
        assert digests({"stdout": line % 2}, "kanzi") == digests({"stdout": line % 3}, "kanzi")
        other = b"policy: retry in %d ms\n"
        assert digests({"stdout": other % 2}, "kanzi") != digests({"stdout": other % 3}, "kanzi")
    actual_run = run_in_container
    expected = {"stdout_md5": "stdout", "artifacts_sha256": "files"}
    try:
        for passing, limit, nonmonotonic, byte_ok in ((lambda size: size >= 1, 1, False, True),
                                                      (lambda size: size >= 7, 7, False, False),
                                                      (lambda size: size == 4 or size >= 7, 4, True, False),
                                                      (lambda size: size >= 7, 7, True, True)):
            def fake_run(_ctx, _built, _work, _config, _binary, arguments, **_kwargs):
                value = arguments[0].removeprefix("-Xmx")
                ok = byte_ok if value == "1" else passing(int(value.removesuffix("m")))
                return expected.copy() if ok else {"failed": "expected failure"}
            run_in_container = fake_run
            cap = run_capped(None, None, pathlib.Path("."), None, [], 5, expected)
            assert cap["grid_xmx_mb"] == limit
            assert cap.get("xmx_bytes", cap.get("xmx_mb")) == (1 if byte_ok else limit)
            assert cap["below"].get("not_positive_cap", False) == byte_ok
            assert cap["nonmonotonic"] == nonmonotonic
            assert all(len(row["runs"]) == 3 for row in cap["tried"] if row["completed"])
    finally:
        run_in_container = actual_run
    with tempfile.TemporaryDirectory() as tmp:
        src = pathlib.Path(tmp) / "Count.java"
        src.write_text('/* header */\nclass Count { // note\n  String url = "https://example.org";\n'
                       '  /* block\n     comment */ int n = 1;\n}\n')
        assert source_lines([src]) == 4
        src.write_text('class Count {\n  String text = """\n// text, not a comment\n'
                       '/* still text */\n""";\n}\n')
        assert source_lines([src]) == 6

    old = sample_results()
    fits, both = growth_fits(old["growth"])
    assert [r["name"] for r in both] == ["small", "middle", "large"], "a program one side lacks is not in the fit"
    assert abs(fits["brolgac"]["wall_s"]["slope"] * 1000 - 1) < 1e-9 and abs(fits["ni"]["wall_s"]["slope"]) < 1e-12

    later = copy.deepcopy(old) | {"generated": "2000-01-02"}
    later["programs"], later["growth"], later["rebuild"] = [later["programs"][1]], [later["growth"][1]], None
    later["growth"][0]["methods"] = 2500
    merged = merge_results(old, later)
    assert [r["name"] for r in merged["programs"]] == ["hello", "nbody"]
    assert merged["rebuild"]["measured"] == "2000-01-01"
    assert merged["merged"] and merged["programs"][0]["measured"] == "2000-01-01"
    assert merged["programs"][1]["measured"] == "2000-01-02"
    assert [r["methods"] for r in merged["growth"]] == [1000, 2500, 4000, 9000, 8000]
    same_day = copy.deepcopy(later)
    same_day["generated"] = old["generated"]
    assert all("measured" in row for row in merge_results(old, same_day)["programs"])
    for key, value in (("brolgac_commit", "1"), ("machine", {}), ("settings", {**old["settings"], "builds": 4})):
        try:
            merge_results(old, {**later, key: value})
        except SystemExit as refusal:
            assert key in str(refusal), refusal
        else:
            raise AssertionError(f"--update mixes results with another {key}")

    with tempfile.TemporaryDirectory() as tmp:
        page = pathlib.Path(tmp) / "results.md"
        write_markdown(merged, page)
        text = page.read_text()
    for expected in ("| `brolgac` | 0.50 (0.45–0.60) |", "| 5.0 (4.5–6.5) |", "Measured on 2000-01-02.", "| small | 3,000 | 1,000 |",
                     "| refused | 9,000 | brolgac refuses it: 2 findings |", "| one-side | 8,000 | `ni` failed: Error: no main |",
                     "r²", "## Rebuild after a one-line edit", "## Not measured yet", "- programs: snakeyaml, "):
        assert expected in text, f"results.md lacks {expected!r}:\n{text}"
    apps = [s["name"] for s in corpus_lib.load_manifest()["source"] if s["tier"] == "apps"]
    assert set(apps) <= {name for name, *_ in growth_programs()}, "every application is a growth program"
    driver = DRIVERS / "snakeyaml-engine" / "YamlLoop.java"
    assert driver.read_text().count(REBUILD_LINE) == 1, f"{driver} holds the line that the rebuild edits once"

    site_result = copy.deepcopy(old)
    site_result["generated"] = "2026-12-20"
    site_result["jdk"] = 'openjdk version "25.0.5.1" 2026-11-17'
    site_result["graalvm"]["image"] = GRAAL_IMAGE
    site_result["machine"]["cpu"] = "13th Gen Intel(R) Core(TM) i9-13900HX"
    site_result["settings"].update(warmup=3, runs=30, builds=5, configs=["java", "brolgac", "ni"],
                                   run_locale="C.UTF-8", run_container=RUN_CONTAINER,
                                   build_container=BUILD_CONTAINER, native_image_flags=NI_FLAGS,
                                   run_placement={"java": "all available CPUs", "brolgac": f"CPU {RUN_CORE}",
                                                  "ni": f"CPU {RUN_CORE}"})
    site_result["growth"], site_result["rebuild"] = [], None
    sample_run = {"median_ms": 1.0, "peak_mb_median": 3.0, "stdout_md5": "stdout",
                  "artifacts_sha256": "files", "matches_java": True}
    sample_build = {"builds": 5, "wall_s": 1.0}
    selected = {"hello", *(p.name for p in PROGRAMS if p.site_name in SITE_SELECTION)}
    site_result["programs"] = [
        {"name": p.name, "args": list(p.args), "lines": 10,
         "configs": {"java": {"run": copy.deepcopy(sample_run)},
                     "brolgac": {"build": copy.deepcopy(sample_build), "run": copy.deepcopy(sample_run)},
                     "ni": {"build": copy.deepcopy(sample_build), "run": copy.deepcopy(sample_run)}}}
        for p in PROGRAMS if p.name in selected
    ]
    with tempfile.TemporaryDirectory() as tmp:
        site = pathlib.Path(tmp)
        write_site_data(site_result, site)
        assert json.loads((site / "figures.json").read_text())["measured"] == (
            "Measured 2026-12-20, OpenJDK 25 on an Intel Core i9-13900HX.")
        assert "job" not in json.loads((site / "figures.json").read_text())
        assert any(p["name"] == "kanzi" for p in json.loads((site / "programs.json").read_text())["programs"])
        faults = []
        bad = copy.deepcopy(site_result)
        bad["programs"][0]["configs"]["brolgac"]["run"]["matches_java"] = False
        faults.append(("hello comparison", bad))
        bad = copy.deepcopy(site_result)
        bad["programs"][0]["configs"]["ni"]["build"] = {"failed": "build failed"}
        bad["programs"][0]["configs"]["ni"].pop("run")
        assert failed_program_configs(bad["programs"]) == ["hello/ni"]
        faults.append(("Native Image build", bad))
        bad = copy.deepcopy(site_result)
        bad["settings"]["warmup"] = 1
        faults.append(("warmup", bad))
        faults.append(("same-day merge", merge_results(site_result, copy.deepcopy(site_result))))
        bad = copy.deepcopy(site_result)
        bad["programs"].append(copy.deepcopy(bad["programs"][0]))
        faults.append(("duplicate", bad))
        bad = copy.deepcopy(site_result)
        bad["programs"][0]["args"] = ["different"]
        faults.append(("arguments", bad))
        bad = copy.deepcopy(site_result)
        bad["programs"][0]["configs"].pop("ni")
        faults.append(("missing runtime", bad))
        for label, bad in faults:
            (site / "figures.json").write_text("original figures")
            (site / "programs.json").write_text("original programs")
            try:
                write_site_data(bad, site)
            except SystemExit:
                pass
            else:
                raise AssertionError(f"site exporter accepted {label}")
            assert (site / "figures.json").read_text() == "original figures", label
            assert (site / "programs.json").read_text() == "original programs", label
    print("native_image_compare selftest: ok")


# ---------------------------------------------------------------------------------------------


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--commit", help="the brolgac commit, when the tree is not a git checkout")
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--part", nargs="+", default=PARTS, choices=PARTS)
    parser.add_argument("--only", nargs="*", help="names of programs and growth programs")
    parser.add_argument("--site-programs", action="store_true", help="measure the homepage program selection")
    parser.add_argument("--configs", nargs="*", default=CONFIGS, choices=CONFIGS)
    parser.add_argument("--warmup", type=int, default=3)
    parser.add_argument("--runs", type=int, default=30)
    parser.add_argument("--builds", type=int, default=5)
    parser.add_argument("--update", action="store_true", help="keep the rows of results.json that this run does not measure")
    parser.add_argument("--list", action="store_true", help="print the names --only takes")
    parser.add_argument("--render", action="store_true", help="only write results.md from results.json")
    parser.add_argument("--annotate-lines", action="store_true",
                        help="count pinned Java source lines for measured growth rows in results.json")
    parser.add_argument("--site-data", action="store_true",
                        help="write docs/site data from complete measured program results")
    parser.add_argument("--out", type=pathlib.Path, default=REPO / "target" / "native-image-compare",
                        help="work folder, replaced each run; an existing one must be empty or from this script")
    parser.add_argument("--results", type=pathlib.Path, default=RESULTS,
                        help="where results.json and results.md go")
    args = parser.parse_args()
    if args.list:
        print("\n".join([*(f"programs {p.name}" for p in PROGRAMS), *(f"growth {name}" for name, *_ in growth_programs())]))
        return
    if args.render:
        write_markdown(json.loads((args.results / "results.json").read_text()), args.results / "results.md")
        return
    if args.site_data:
        write_site_data(json.loads((args.results / "results.json").read_text()))
        return
    if args.annotate_lines:
        path = args.results / "results.json"
        results = json.loads(path.read_text())
        annotate_source_lines(results, args.cache)
        path.write_text(json.dumps(results, indent=2) + "\n")
        write_markdown(results, args.results / "results.md")
        return
    if "java" not in args.configs:
        raise SystemExit("java is the reference for the output checksums, so it must be in --configs")
    if "ni-capped" in args.configs and not {"ni", "brolgac"} <= set(args.configs):
        raise SystemExit("ni-capped runs the ni binary at a heap sized from brolgac's peak, so it needs both")

    commit = brolgac_commit(args.commit)
    wanted = set(args.only or [])
    if args.site_programs:
        args.part = ["programs"]
        site_names = {"hello", *(p.name for p in PROGRAMS if p.site_name in SITE_SELECTION)}
        if args.only:
            if outside := wanted - site_names:
                raise SystemExit(f"not a homepage program: {', '.join(sorted(outside))}")
        else:
            wanted = site_names
    programs = [p for p in PROGRAMS if "programs" in args.part and (not wanted or p.name in wanted)]
    growth = [g for g in growth_programs() if "growth" in args.part and (not wanted or g[0] in wanted)]
    if unknown := wanted - {p.name for p in programs} - {g[0] for g in growth}:
        raise SystemExit(f"unknown name(s) in {', '.join(args.part)}: {', '.join(sorted(unknown))}")
    if subprocess.run(["docker", "image", "inspect", GRAAL_IMAGE], capture_output=True).returncode != 0:
        raise SystemExit(f"the GraalVM image is not present; pull it once with: docker pull {GRAAL_IMAGE}")
    out = args.out.resolve()
    corpus_lib.replace_out(out)
    shared = context(args.cache.resolve(), out, programs, args.warmup, args.runs, args.site_programs)
    java = str(shared.jdk / "bin" / "java")
    jdk_version = subprocess.run([java, corpus_lib.NO_PERF_DATA, "-version"], capture_output=True, text=True).stderr.splitlines()[0]
    ni_version = subprocess.run(
        ["docker", "run", "--rm", "--network", "none", "--read-only", "--cap-drop", "ALL", "--security-opt",
         "no-new-privileges", "--user", "65534:65534", "--tmpfs", "/tmp", "-e", "HOME=/tmp", GRAAL_IMAGE,
         "--version"], capture_output=True, text=True, check=True).stdout.splitlines()

    release = corpus_lib.build_release(["brolgac", "brolga-rt"])
    brolgac = release / "brolgac"
    stdlib = measure_host(shared.helper, [str(brolgac), "--build-stdlib", str(out / "stdlib")], out, "stdlib-build")
    ctx = Comparison(**vars(shared), out=out, configs=args.configs, builds=args.builds, brolgac=brolgac,
                     runtime=release / "libbrolga_rt.a", stdlib=out / "stdlib")

    # One build on each side before any is measured, so that the first one does not pay for reading the
    # compilers from disk.
    first = ctx.out / "first"
    first.mkdir()
    built = PROGRAMS[0].build(first, ctx)
    build_brolgac(ctx, built, first, builds=1)
    build_native_image(ctx, built, first, "ni", builds=1)

    rows = [compare_program(ctx, p) for p in programs]
    growth_rows = [measure_growth(ctx, *g) for g in growth]
    rebuild = measure_rebuild(ctx) if "rebuild" in args.part else None

    results = {
        "schema_version": SCHEMA_VERSION,
        "generated": datetime.date.today().isoformat(),
        "brolgac_commit": commit,
        "jdk": jdk_version,
        "graalvm": {"image": GRAAL_IMAGE, "version": ni_version},
        "machine": machine(),
        "settings": {
            "warmup": ctx.warmup, "runs": ctx.runs, "builds": ctx.builds,
            "native_image_flags": NI_FLAGS,
            "build_container": BUILD_CONTAINER,
            "run_container": RUN_CONTAINER,
            "run_placement": {"java": "all available CPUs" if args.site_programs else f"CPU {RUN_CORE}",
                              "brolgac": f"CPU {RUN_CORE}", "ni": f"CPU {RUN_CORE}"},
            "run_locale": RUN_LOCALE,
            "container_start_s": container_overhead(ctx, ctx.out),
        },
        "stdlib_build": summarize_builds(stdlib),
        "notes": NOTES,
        "programs": rows,
        "growth": growth_rows,
        "rebuild": rebuild,
    }
    if args.configs != CONFIGS:
        results["settings"]["configs"] = args.configs
    args.results.mkdir(parents=True, exist_ok=True)
    if args.update and (args.results / "results.json").exists():
        results = merge_results(json.loads((args.results / "results.json").read_text()), results)
    (args.results / "results.json").write_text(json.dumps(results, indent=2) + "\n")
    write_markdown(results, args.results / "results.md")
    print(f"wrote {args.results / 'results.md'}")
    failed = failed_program_configs(rows)
    if failed:
        print(f"build, run or output comparison failed: {', '.join(failed)}")
        sys.exit(1)


if __name__ == "__main__":
    main()
