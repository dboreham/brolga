#!/usr/bin/env python3
"""Runs the RandomDistributions fixture at large sample sizes, on the JVM and on a brolgac build,
and checks that its power is what the report says (issue 206, decision 0097).

  scripts/random_run.py --out DIR [--stream 31 --ks 27 --forced 27] [--jobs 4]
                        [--brolgac B --runtime R [--stdlib DIR]] [--only NAME ...]

This is a manual job outside both verify tiers, like the jtreg run. The sizes the fixture uses in
`just verify` are cut to fit the unoptimized AddressSanitizer build's CPU limit; here the optimized
build and the JVM run the same checks at sizes (powers of two, as arguments) where far smaller
errors show.

Each variant is compiled by javac and run on the JVM and on a build of this checkout:

  default   the fixture as committed. The JVM runs its own sampler, this build runs ours. Both must
            pass every check.
  copy      the fixture with `Source` overridden to call a copy of jstdlib's Ziggurat and
            ZigguratTables in package `mutant`, unchanged. Both runtimes run the same sampler and
            both must pass. It shows the harness itself is sound.
  others    the same copy with one deliberate error (MUTANTS below). A mutant is caught when at
            least one check prints FAIL. Each runs on both runtimes, since a copy of our sampler
            is ordinary Java code on a JVM.

Output, in DIR (which must not exist yet): results.md, results.tsv, logs/<variant>.<runtime>.log.
Each run takes minutes at the default sizes and a few GB of memory (the Kolmogorov-Smirnov and
slow-path samples are sorted in memory); run it on a build host under its job lock.
"""

import argparse
import concurrent.futures
import dataclasses
import enum
import pathlib
import re
import shutil
import subprocess
import sys
import time

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402

FIXTURE = corpus_lib.REPO / "tests" / "fixtures" / "RandomDistributions.java"
LIBRARY = corpus_lib.REPO / "jstdlib" / "java" / "util" / "random"
PACKAGE = "mutant"
MAIN = f"{PACKAGE}.RandomDistributions"

# The fixture's `Source` calls the default samplers; the copy's variants call the copy instead.
SOURCE_ANCHOR = "        long state;\n        int force = -1;\n"
SOURCE_HOOKS = (SOURCE_ANCHOR
                + "\n        public double nextGaussian() {\n            return Ziggurat.gaussian(this);\n        }\n"
                + "\n        public double nextExponential() {\n            return Ziggurat.exponential(this);\n        }\n")

LINE_PATTERN = re.compile(r"^(?P<name>.+): (?P<result>pass|FAIL(?: (?P<detail>.*))?)$")


class Runtime(enum.Enum):
    JVM = "jvm"
    NATIVE = "native"


@dataclasses.dataclass(frozen=True)
class Edit:
    file: str
    old: str
    new: str


@dataclasses.dataclass(frozen=True)
class Variant:
    name: str
    description: str
    edits: tuple[Edit, ...] = ()
    # The fixture as committed, not the copy of the sampler.
    committed: bool = False


def sampler(old, new):
    return (Edit("Ziggurat.java", old, new),)


NORMAL_WEDGE = "if (y <= Math.exp(-x * x / 2)) {"
EXPONENTIAL_WEDGE = "if (y <= Math.exp(-x)) {"
ALIAS_PICK = "return (draw >>> 8) < threshold[slot] ? slot : alias[slot];"
NORMAL_TAIL_RETURN = "return edge + x;"
MARSAGLIA = "if (y + y >= x * x) {"
EXPONENTIAL_SHIFT = "shift += ZigguratTables.EXPONENTIAL_LENGTH[0];"
NORMAL_RECTANGLE = "unit(u) * ZigguratTables.NORMAL_LENGTH[slot]"
EXPONENTIAL_RECTANGLE = "return shift + unit(u) * ZigguratTables.EXPONENTIAL_LENGTH[slot];"

VARIANTS = (
    Variant("default", "the fixture as committed: the JVM's sampler on the JVM, this checkout's on the build",
            committed=True),
    Variant("copy", "a copy of this checkout's sampler, unchanged"),
    Variant("normal-wedge-100-accepts-all", "one normal wedge (piece 100) accepts every point",
            sampler(NORMAL_WEDGE, "if (piece == 100 || y <= Math.exp(-x * x / 2)) {")),
    Variant("normal-wedge-1-accepts-all", "the outermost normal wedge (piece 1) accepts every point",
            sampler(NORMAL_WEDGE, "if (piece == 1 || y <= Math.exp(-x * x / 2)) {")),
    Variant("normal-wedge-100-times-1.2", "one normal wedge accepts under 1.2 times the density",
            sampler(NORMAL_WEDGE, "if (y <= (piece == 100 ? 1.2 : 1.0) * Math.exp(-x * x / 2)) {")),
    Variant("normal-wedges-times-1.01", "every normal wedge accepts under 1.01 times the density",
            sampler(NORMAL_WEDGE, "if (y <= 1.01 * Math.exp(-x * x / 2)) {")),
    Variant("exponential-wedge-100-accepts-all", "one exponential wedge (piece 100) accepts every point",
            sampler(EXPONENTIAL_WEDGE, "if (piece == 100 || y <= Math.exp(-x)) {")),
    Variant("exponential-wedges-times-1.01", "every exponential wedge accepts under 1.01 times the density",
            sampler(EXPONENTIAL_WEDGE, "if (y <= 1.01 * Math.exp(-x)) {")),
    Variant("alias-thresholds-minus-1-in-128", "every alias threshold lowered by 1/128 of itself",
            sampler(ALIAS_PICK, "return (draw >>> 8) < threshold[slot] - (threshold[slot] >> 7) ? slot : alias[slot];")),
    Variant("alias-thresholds-minus-1-in-1024", "every alias threshold lowered by 1/1024 of itself",
            sampler(ALIAS_PICK, "return (draw >>> 8) < threshold[slot] - (threshold[slot] >> 10) ? slot : alias[slot];")),
    Variant("normal-tail-excess-1.01", "the normal tail's excess over the edge scaled by 1.01",
            sampler(NORMAL_TAIL_RETURN, "return edge + 1.01 * x;")),
    Variant("normal-tail-excess-1.05", "the normal tail's excess over the edge scaled by 1.05",
            sampler(NORMAL_TAIL_RETURN, "return edge + 1.05 * x;")),
    Variant("marsaglia-test-without-doubling", "the normal tail keeps a pair when y >= x*x instead of 2y >= x*x",
            sampler(MARSAGLIA, "if (y >= x * x) {")),
    Variant("exponential-tail-shift-1.001", "the exponential tail adds 1.001 times the widest length",
            sampler(EXPONENTIAL_SHIFT, "shift += 1.001 * ZigguratTables.EXPONENTIAL_LENGTH[0];")),
    Variant("exponential-tail-shift-1.01", "the exponential tail adds 1.01 times the widest length",
            sampler(EXPONENTIAL_SHIFT, "shift += 1.01 * ZigguratTables.EXPONENTIAL_LENGTH[0];")),
    Variant("exponential-second-tail-adds-nothing", "after a second tail draw the shift is one length, not two",
            sampler(EXPONENTIAL_SHIFT, "shift = ZigguratTables.EXPONENTIAL_LENGTH[0];")),
    Variant("normal-rectangles-times-0.9999", "normal layer rectangles are 0.9999 times too long",
            sampler(NORMAL_RECTANGLE, "unit(u) * 0.9999 * ZigguratTables.NORMAL_LENGTH[slot]")),
    Variant("normal-rectangles-times-0.9995", "normal layer rectangles are 0.9995 times too long",
            sampler(NORMAL_RECTANGLE, "unit(u) * 0.9995 * ZigguratTables.NORMAL_LENGTH[slot]")),
    Variant("exponential-rectangles-times-0.9995", "exponential layer rectangles are 0.9995 times too long",
            sampler(EXPONENTIAL_RECTANGLE,
                    "return shift + unit(u) * 0.9995 * ZigguratTables.EXPONENTIAL_LENGTH[slot];")),
    # Smaller errors, to find where the checks stop seeing them.
    Variant("normal-wedge-100-times-1.01", "one normal wedge accepts under 1.01 times the density",
            sampler(NORMAL_WEDGE, "if (y <= (piece == 100 ? 1.01 : 1.0) * Math.exp(-x * x / 2)) {")),
    Variant("normal-wedges-times-1.001", "every normal wedge accepts under 1.001 times the density",
            sampler(NORMAL_WEDGE, "if (y <= 1.001 * Math.exp(-x * x / 2)) {")),
    Variant("exponential-wedges-times-1.001", "every exponential wedge accepts under 1.001 times the density",
            sampler(EXPONENTIAL_WEDGE, "if (y <= 1.001 * Math.exp(-x)) {")),
    Variant("alias-thresholds-minus-1-in-8192", "every alias threshold lowered by 1/8192 of itself",
            sampler(ALIAS_PICK, "return (draw >>> 8) < threshold[slot] - (threshold[slot] >> 13) ? slot : alias[slot];")),
    Variant("normal-tail-excess-1.001", "the normal tail's excess over the edge scaled by 1.001",
            sampler(NORMAL_TAIL_RETURN, "return edge + 1.001 * x;")),
    Variant("exponential-tail-shift-1.0001", "the exponential tail adds 1.0001 times the widest length",
            sampler(EXPONENTIAL_SHIFT, "shift += 1.0001 * ZigguratTables.EXPONENTIAL_LENGTH[0];")),
    Variant("normal-rectangles-times-0.99995", "normal layer rectangles are 0.99995 times too long",
            sampler(NORMAL_RECTANGLE, "unit(u) * 0.99995 * ZigguratTables.NORMAL_LENGTH[slot]")),
    Variant("normal-rectangles-times-0.99999", "normal layer rectangles are 0.99999 times too long",
            sampler(NORMAL_RECTANGLE, "unit(u) * 0.99999 * ZigguratTables.NORMAL_LENGTH[slot]")),
    Variant("exponential-rectangles-times-0.99995", "exponential layer rectangles are 0.99995 times too long",
            sampler(EXPONENTIAL_RECTANGLE,
                    "return shift + unit(u) * 0.99995 * ZigguratTables.EXPONENTIAL_LENGTH[slot];")),
    Variant("exponential-rectangles-times-0.99999", "exponential layer rectangles are 0.99999 times too long",
            sampler(EXPONENTIAL_RECTANGLE,
                    "return shift + unit(u) * 0.99999 * ZigguratTables.EXPONENTIAL_LENGTH[slot];")),
)

# A correct sampler passes every check, so these two must; the rest are mutants.
CONTROLS = ("default", "copy")


@dataclasses.dataclass(frozen=True)
class Failure:
    check: str
    detail: str


@dataclasses.dataclass(frozen=True)
class Outcome:
    variant: str
    runtime: Runtime
    exit_code: int
    passed: int
    failures: tuple[Failure, ...]
    seconds: float

    @property
    def completed(self):
        """True when the program ran to its end: it exits 0, or 1 after printing a failing check."""
        return self.exit_code == 0 or (self.exit_code == 1 and bool(self.failures))

    @property
    def caught(self):
        return self.completed and bool(self.failures)


def replace_once(text, old, new, where):
    assert text.count(old) == 1, f"{where}: {old!r} occurs {text.count(old)} times"
    return text.replace(old, new)


def write_sources(variant, directory):
    """Writes the variant's sources under `directory`; returns the main class name and the files."""
    source = FIXTURE.read_text()
    if variant.committed:
        directory.mkdir(parents=True)
        (directory / FIXTURE.name).write_text(source)
        return "RandomDistributions", [directory / FIXTURE.name]
    package_dir = directory / PACKAGE
    package_dir.mkdir(parents=True)
    fixture = "package " + PACKAGE + ";\n\n" + replace_once(source, SOURCE_ANCHOR, SOURCE_HOOKS, FIXTURE.name)
    texts = {FIXTURE.name: fixture}
    for name in ("Ziggurat.java", "ZigguratTables.java"):
        text = (LIBRARY / name).read_text()
        text = replace_once(text, "package java.util.random;", f"package {PACKAGE};\n\nimport java.util.random.RandomGenerator;", name)
        texts[name] = text
    for edit in variant.edits:
        texts[edit.file] = replace_once(texts[edit.file], edit.old, edit.new, f"{variant.name}: {edit.file}")
    files = []
    for name, text in texts.items():
        (package_dir / name).write_text(text)
        files.append(package_dir / name)
    return MAIN, files


def parse(output):
    passed, failures = 0, []
    for line in output.splitlines():
        m = LINE_PATTERN.match(line)
        if m is None:
            continue
        if m["result"] == "pass":
            passed += 1
        else:
            failures.append(Failure(m["name"], m["detail"] or ""))
    return passed, tuple(failures)


@dataclasses.dataclass
class Context:
    out: pathlib.Path
    brolgac: pathlib.Path
    runtime: pathlib.Path
    stdlib: pathlib.Path
    arguments: list[str]
    timeout: float


def prepare(ctx, variant):
    """Compiles `variant` with javac and with brolgac; returns (main, classes folder, binary)."""
    work = ctx.out / "work" / variant.name
    main, files = write_sources(variant, work / "src")
    classes = work / "classes"
    classes.mkdir()
    log = work / "build.log"
    if corpus_lib.run(["javac", *corpus_lib.JAVAC_FLAGS, "-d", str(classes), *map(str, files)], log) != 0:
        raise SystemExit(f"javac failed for {variant.name}:\n{log.read_text()}")
    binary = work / "run"
    command = [str(ctx.brolgac), "--no-project", "--verify-codegen", "--stdlib", str(ctx.stdlib),
               str(classes), "--main", main,
               "-o", str(binary), "--runtime", str(ctx.runtime)]
    if corpus_lib.run(command, log) != 0:
        raise SystemExit(f"brolgac failed for {variant.name}:\n{log.read_text()}")
    return main, classes, binary


def execute(ctx, variant, runtime, main, classes, binary):
    command = (["java", "-cp", str(classes), main] if runtime is Runtime.JVM else [str(binary)]) + ctx.arguments
    log = ctx.out / "logs" / f"{variant.name}.{runtime.value}.log"
    started = time.monotonic()
    try:
        done = subprocess.run(command, capture_output=True, text=True, timeout=ctx.timeout)
        code, stdout, stderr = done.returncode, done.stdout, done.stderr
    except subprocess.TimeoutExpired as e:
        code, stdout, stderr = -1, (e.stdout or b"").decode(errors="replace"), f"timed out after {ctx.timeout} s\n"
    seconds = time.monotonic() - started
    log.write_text(stdout + stderr)
    passed, failures = parse(stdout)
    return Outcome(variant.name, runtime, code, passed, failures, seconds)


def run_variant(ctx, variant):
    main, classes, binary = prepare(ctx, variant)
    print(f"built {variant.name}", flush=True)
    outcomes = []
    for runtime in Runtime:
        outcome = execute(ctx, variant, runtime, main, classes, binary)
        print(f"{variant.name} on {runtime.value}: {summary(outcome)} in {outcome.seconds:.0f} s", flush=True)
        outcomes.append(outcome)
    return outcomes


def summary(outcome):
    if not outcome.completed:
        return f"DID NOT COMPLETE (exit {outcome.exit_code})"
    if outcome.caught:
        return f"caught by {len(outcome.failures)} of {outcome.passed + len(outcome.failures)} checks"
    return f"all {outcome.passed} checks pass"


def strongest(outcome, count=3):
    """The first few failing checks, with the statistic each printed."""
    return "; ".join(f"{f.check} ({f.detail})" for f in outcome.failures[:count]) + (
        f"; and {len(outcome.failures) - count} more" if len(outcome.failures) > count else "")


def report(ctx, variants, outcomes):
    by_key = {(o.variant, o.runtime): o for o in outcomes}
    lines = ["# RandomDistributions at large sizes", "",
             f"Arguments: `{' '.join(ctx.arguments)}`. Compiler: `{ctx.brolgac}`.", "",
             "Controls must pass on both runtimes. A mutant is caught when a check prints FAIL; the "
             "statistic shown is what the first failing checks printed.", "",
             "| Variant | What differs | JVM | Build |", "| --- | --- | --- | --- |"]
    for variant in variants:
        cells = []
        for runtime in Runtime:
            o = by_key[(variant.name, runtime)]
            if variant.name in CONTROLS:
                cells.append(("PASS" if o.completed and not o.failures else "**FAIL**") + f" ({o.seconds:.0f} s)"
                             + ("" if not o.failures else ": " + strongest(o)))
            elif not o.completed:
                cells.append(f"**did not complete** (exit {o.exit_code})")
            elif o.caught:
                cells.append(f"caught: {strongest(o)}")
            else:
                cells.append("**not caught**")
        lines.append(f"| `{variant.name}` | {variant.description} | {cells[0]} | {cells[1]} |")
    open(ctx.out / "results.md", "w").write("\n".join(lines) + "\n")
    with open(ctx.out / "results.tsv", "w") as f:
        f.write("variant\truntime\texit\tpassed\tfailed\tseconds\tfailing checks\n")
        for o in outcomes:
            f.write(f"{o.variant}\t{o.runtime.value}\t{o.exit_code}\t{o.passed}\t{len(o.failures)}\t{o.seconds:.1f}\t"
                    + "; ".join(f"{x.check} ({x.detail})" for x in o.failures) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=pathlib.Path, required=True, help="a folder that does not exist yet")
    parser.add_argument("--stream", type=int, default=31, help="stream samples, as a power of two (at most 31)")
    parser.add_argument("--ks", type=int, default=27, help="Kolmogorov-Smirnov samples, as a power of two (at most 27)")
    parser.add_argument("--forced", type=int, default=27, help="slow-path samples, as a power of two (at most 27)")
    parser.add_argument("--jobs", type=int, default=4, help="variants run side by side")
    parser.add_argument("--timeout", type=float, default=3600, help="seconds one run may take")
    parser.add_argument("--brolgac", type=pathlib.Path, help="default: a release build of this checkout")
    parser.add_argument("--runtime", type=pathlib.Path, help="libbrolga_rt.a; needed with --brolgac")
    parser.add_argument("--stdlib", type=pathlib.Path, help="a library folder from --build-stdlib; default: built here")
    parser.add_argument("--only", nargs="+", metavar="NAME", help="run only these variants, so a long run can be split into chunks")
    args = parser.parse_args()
    if args.out.exists():
        sys.exit(f"{args.out} exists; give a new folder")
    if bool(args.brolgac) != bool(args.runtime):
        sys.exit("--brolgac and --runtime go together")
    known = {v.name for v in VARIANTS}
    if args.only and not set(args.only) <= known:
        sys.exit(f"unknown variants: {sorted(set(args.only) - known)}")
    variants = [v for v in VARIANTS if not args.only or v.name in args.only]
    args.out.mkdir(parents=True)
    (args.out / "logs").mkdir()
    (args.out / "work").mkdir()
    if args.brolgac:
        brolgac, runtime = args.brolgac.resolve(), args.runtime.resolve()
    else:
        release = corpus_lib.build_release(["brolgac", "brolga-rt"])
        brolgac, runtime = release / "brolgac", release / "libbrolga_rt.a"
    stdlib = args.stdlib.resolve() if args.stdlib else corpus_lib.compile_stdlib(brolgac, args.out)
    ctx = Context(args.out.resolve(), brolgac, runtime, stdlib,
                  [f"stream={args.stream}", f"ks={args.ks}", f"forced={args.forced}"], args.timeout)
    outcomes = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        for result in pool.map(lambda v: run_variant(ctx, v), variants):
            outcomes.extend(result)
    report(ctx, variants, outcomes)
    shutil.rmtree(ctx.out / "work" / "stdlib-classes", ignore_errors=True)
    print((ctx.out / "results.md").read_text())
    bad = [o for o in outcomes if o.variant in CONTROLS and (not o.completed or o.failures)]
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
