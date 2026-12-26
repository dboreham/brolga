#!/usr/bin/env python3
"""Fails when compiling a watched program costs more than this machine's recorded budget.

The measure is the number of user-space instructions retired by `brolgac` and the linker it runs,
counted by `perf stat`. Unlike wall or CPU time, the count does not change with machine load, so
the check can run beside the rest of `just verify`. Each program is compiled RUNS times and the
smallest count is compared with the budget. A count more than MARGIN above the budget fails. So
does one more than twice MARGIN below it, because a stale budget would hide a later regression.

Programs:
  hello      tests/budget/Hello.java, the fixed cost every program pays
  snakeyaml  the YAML load-and-dump benchmark: snakeyaml-engine from the corpus with
             tests/benchmarks/native-image/drivers/snakeyaml-engine/YamlLoop.java
  exp4j      the corpus program with the most classes of its own
  nbody-1    the corpus program that costs the most to compile; its NumberFormat call reaches DecimalFormat

Each failure prints where the time went: the share of compile time in each phase, from
`brolgac --timings`, beside the shares recorded with the budget. On a CPU with performance and
efficiency cores the runs are pinned to the performance cores, so that one run's phase times all
come from one kind of core. The instruction count is the same on both kinds.

The budget is a fact about one machine. It lives in tests/budget/compile-budget.toml, keyed by
the CPU model from /proc/cpuinfo. On a CPU with no budget, or without a usable `perf`, the check
skips with the reason and exits 0. A CPU entry with `needs_record` fails with that reason before
anything is measured, until `--record` on that machine replaces the entry.

To update the budget on purpose, run on the machine in question and commit the file with the
change that moved it, saying why in the commit:

    python3 scripts/compile_budget.py --record

usage: compile_budget.py [--brolgac BIN --runtime LIB] [--cache DIR] [--runs N] [--out DIR]
                         [--record]
       compile_budget.py selftest

Third-party corpus sources are compiled with `javac -proc:none` and `brolgac`, never executed.
"""

import argparse
import concurrent.futures
import contextlib
import dataclasses
import datetime
import io
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tomllib

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
import corpus_run  # noqa: E402

REPO = corpus_lib.REPO
BUDGET_FILE = REPO / "tests" / "budget" / "compile-budget.toml"
DEFAULT_MARGIN = 0.05
DEFAULT_RUNS = 3
PHASES = ["lift", "reach", "optimize", "print-ir", "lower", "codegen", "link"]
BENCHMARK_DRIVERS = REPO / "tests" / "benchmarks" / "native-image" / "drivers"


# ---------------------------------------------------------------------------------------------
# Machine


def cpu_model():
    """The CPU's model name, the key of its budget entry.

    x86-64 kernels print it in /proc/cpuinfo. aarch64 kernels print only part numbers there, so
    the name comes from lscpu, which decodes them (for example `Neoverse-V2`).
    """
    for line in pathlib.Path("/proc/cpuinfo").read_text().splitlines():
        if line.startswith("model name"):
            return line.split(":", 1)[1].strip()
    lscpu = subprocess.run(["lscpu"], capture_output=True, text=True, check=True,
                           env={**os.environ, "LC_ALL": "C"}).stdout
    for line in lscpu.splitlines():
        if line.startswith("Model name:"):
            return line.split(":", 1)[1].strip()
    raise SystemExit("neither /proc/cpuinfo nor lscpu names the CPU model")


def perf_problem():
    """Why `perf stat` cannot count this process's instructions, or None when it can."""
    if shutil.which("perf") is None:
        return "perf is not installed"
    proc = subprocess.run(["perf", "stat", "--no-scale", "-x,", "-e", "instructions:u", "--", "true"],
                          capture_output=True, text=True)
    if proc.returncode == 0 and instructions_in(proc.stderr) > 0:
        return None
    paranoid = pathlib.Path("/proc/sys/kernel/perf_event_paranoid").read_text().strip()
    return f"perf cannot count instructions (perf_event_paranoid is {paranoid}, at most 2 is needed)"


def load_budgets():
    with open(BUDGET_FILE, "rb") as f:
        return tomllib.load(f)


def skip_reason(recording=False):
    """Why the check cannot run on this machine, or None when it can."""
    problem = perf_problem()
    if problem:
        return problem
    if recording:
        return None
    if cpu_model() not in load_budgets().get("cpu", {}):
        return f"no compile budget for {cpu_model()!r}; record one with scripts/compile_budget.py --record"
    return None


# ---------------------------------------------------------------------------------------------
# Building inputs


@dataclasses.dataclass(frozen=True)
class Program:
    name: str
    roots: list  # class folders after the stdlib, as brolgac takes them
    main: str


def javac(args, log):
    if corpus_lib.run(["javac", *args], log) != 0:
        raise SystemExit(f"javac failed, see {log}")


def build_hello(work):
    classes = work / "hello"
    classes.mkdir()
    javac(["-d", str(classes), str(REPO / "tests" / "budget" / "Hello.java")], work / "hello-javac.log")
    return Program("hello", [classes], "Hello")


def build_corpus(work, cache, name, source_name, unit_name, main, driver=None):
    """Compiles a corpus unit from `main`, as scripts/corpus_run.py does. `driver` names a folder
    of BENCHMARK_DRIVERS that javac also reads, for a benchmark loop outside the manifest."""
    source = next(s for s in corpus_lib.load_manifest()["source"] if s["name"] == source_name)
    unit = next(u for u in source["unit"] if u["name"] == unit_name)
    checkout = corpus_lib.source_dir(cache, source)
    if not checkout.is_dir():
        raise SystemExit(f"{source_name} is not fetched into {cache}; run scripts/guards/corpus_fetch.py first")
    staged = corpus_run.stage_unit(checkout, unit, work / f"{name}-staged")
    roots = ([BENCHMARK_DRIVERS / driver] if driver else []) + [staged] + \
        [REPO / d for d in unit.get("drivers", [])] + [REPO / s for s in unit.get("stubs", [])]
    classes = work / name
    javac([*corpus_run.RUN_JAVAC_FLAGS, "-sourcepath", os.pathsep.join(map(str, roots)), "-d", str(classes),
           str(corpus_run.find_entry(main, roots))], work / f"{name}-javac.log")
    return Program(name, [classes], main.replace(".", "/"))


# ---------------------------------------------------------------------------------------------
# Measuring


@dataclasses.dataclass
class Measurement:
    instructions: int    # smallest count across runs
    cpu_seconds: float   # smallest task-clock across runs, informational
    phases: dict         # phase name -> smallest wall seconds across runs


def instructions_in(perf_output):
    """Sums the raw instruction counts. A hybrid CPU reports one counter per core type."""
    total = 0
    for line in perf_output.splitlines():
        fields = line.split(",")
        if len(fields) > 2 and "instructions" in fields[2] and fields[0][:1].isdigit():
            total += int(fields[0])
    return total


def performance_cores():
    """The kernel's CPU list for the performance cores of a hybrid Intel CPU, or None."""
    cpus = pathlib.Path("/sys/bus/event_source/devices/cpu_core/cpus")
    return cpus.read_text().strip() if cpus.exists() else None


def compile_once(brolgac, runtime, stdlib, program, output):
    cores = performance_cores()
    cmd = [*(["taskset", "-c", cores] if cores else []), "perf", "stat", "--no-scale", "-x,", "-e", "instructions:u,task-clock", "--",
           str(brolgac), "--no-project", "--stdlib", str(stdlib), *map(str, program.roots), "--main", program.main,
           "-o", str(output), "--runtime", str(runtime), "--timings"]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        raise SystemExit(f"{program.name} failed to compile:\n{proc.stderr}")
    phases, cpu_ms = {}, None
    for line in proc.stderr.splitlines():
        if line.startswith("timing "):
            _, phase, seconds = line.split()
            phases[phase] = float(seconds)
        elif ",task-clock," in line:
            cpu_ms = float(line.split(",")[0])
    if sorted(phases) != sorted(PHASES):
        raise SystemExit(f"{program.name}: brolgac --timings printed phases {sorted(phases)}")
    return instructions_in(proc.stderr), cpu_ms / 1000, phases


def measure(brolgac, runtime, stdlib, programs, runs, work):
    # One run per program at a time keeps the runs off each other's hyperthread siblings, which
    # would skew the phase times.
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(programs)) as pool:
        futures = {p.name: [pool.submit(compile_once, brolgac, runtime, stdlib, p, work / f"{p.name}-{i}.bin")
                            for i in range(runs)] for p in programs}
        results = {}
        for name, fs in futures.items():
            samples = [f.result() for f in fs]
            results[name] = Measurement(
                instructions=min(s[0] for s in samples),
                cpu_seconds=min(s[1] for s in samples),
                phases={ph: min(s[2][ph] for s in samples) for ph in PHASES})
        return results


# ---------------------------------------------------------------------------------------------
# Budget file


def shares(phases):
    total = sum(phases.values())
    return {ph: phases[ph] / total for ph in PHASES}


def write_budgets(budgets):
    lines = [
        "# Compile-time budget per machine, read by scripts/compile_budget.py.",
        "# `instructions` is the budget. `cpu_seconds` and `phases` (wall seconds per phase) are what",
        "# the recording run measured, for comparison when the budget fails.",
        "# Update with `python3 scripts/compile_budget.py --record` on the machine itself.",
        "",
        f"margin = {budgets['margin']}",
    ]
    for cpu, machine in sorted(budgets["cpu"].items()):
        key = json.dumps(cpu)
        lines += ["", f"[cpu.{key}]", f'recorded = "{machine["recorded"]}"']
        if "needs_record" in machine:
            lines.append(f"needs_record = {json.dumps(machine['needs_record'])}")
        for name, entry in machine["program"].items():
            phases = ", ".join(f'"{ph}" = {entry["phases"][ph]:.4f}' for ph in PHASES)
            lines += ["", f"[cpu.{key}.program.{name}]",
                      f"instructions = {entry['instructions']}",
                      f"cpu_seconds = {entry['cpu_seconds']:.3f}",
                      f"phases = {{ {phases} }}"]
    BUDGET_FILE.write_text("\n".join(lines) + "\n")


def record(results):
    budgets = load_budgets() if BUDGET_FILE.exists() else {"margin": DEFAULT_MARGIN, "cpu": {}}
    budgets.setdefault("cpu", {})[cpu_model()] = {
        "recorded": datetime.date.today().isoformat(),
        "program": {name: {"instructions": m.instructions, "cpu_seconds": m.cpu_seconds, "phases": m.phases}
                    for name, m in results.items()},
    }
    write_budgets(budgets)
    print(f"recorded the compile budget for {cpu_model()} in {BUDGET_FILE.relative_to(REPO)}")


def compare(results, budgets):
    """Prints each program against its budget and returns whether all are within it."""
    machine, margin = budgets["cpu"][cpu_model()], budgets["margin"]
    print(f"compile budget for {cpu_model()}, recorded {machine['recorded']}, margin {margin:.0%}")
    print(f"{'program':<9} {'instructions':>14} {'budget':>14} {'change':>8} {'cpu s':>7}  "
          + " ".join(f"{ph:>8}" for ph in PHASES))
    ok = True
    for name, m in results.items():
        budget = machine["program"].get(name)
        if budget is None:
            raise SystemExit(f"the budget for this CPU has no entry for {name}; record it with --record")
        change = m.instructions / budget["instructions"] - 1
        print(f"{name:<9} {m.instructions:>14,} {budget['instructions']:>14,} {change:>+8.1%} "
              f"{m.cpu_seconds:>7.2f}  " + " ".join(f"{m.phases[ph]:>8.3f}" for ph in PHASES))
        if change > margin:
            ok = False
            now, then = shares(m.phases), shares(budget["phases"])
            moved = sorted(PHASES, key=lambda ph: now[ph] - then[ph], reverse=True)
            print(f"  FAIL: {change:+.1%} over budget, limit {margin:+.0%}. Share of compile time, "
                  "recorded -> now: " + ", ".join(f"{ph} {then[ph]:.0%} -> {now[ph]:.0%}" for ph in moved))
        elif change < -2 * margin:
            ok = False
            print(f"  FAIL: {-change:.1%} under budget, limit {2 * margin:.0%}. The budget is stale, "
                  "and its slack would hide a later regression")
    if not ok:
        print("If the change is intended, record a new budget on this machine with "
              "`python3 scripts/compile_budget.py --record` and commit it with the reason.")
    return ok


def stale_record(budgets, cpu):
    """The failure for a CPU whose entry is marked `needs_record`, or None."""
    reason = budgets["cpu"].get(cpu, {}).get("needs_record")
    if reason is None:
        return None
    return (f"FAIL: the compile budget for {cpu} needs a new record: {reason}. "
            "Run `python3 scripts/compile_budget.py --record` on this machine and commit it.")


def selftest():
    phases = {ph: 1.0 for ph in PHASES}
    budgets = {"margin": 0.05, "cpu": {cpu_model(): {
        "recorded": "2000-01-01",
        "program": {"hello": {"instructions": 1000, "phases": phases}}}}}
    for instructions, within in ((1000, True), (1049, True), (1051, False), (901, True), (899, False)):
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            ok = compare({"hello": Measurement(instructions, 0.0, phases)}, budgets)
        assert ok == within, f"{instructions} against 1000: {printed.getvalue()}"
        assert ("--record" in printed.getvalue()) != within, printed.getvalue()
    marked = {"cpu": {"A": {"needs_record": "the program changed"}, "B": {}}}
    assert "the program changed" in stale_record(marked, "A")
    assert stale_record(marked, "B") is None and stale_record(marked, "C") is None
    print("compile_budget selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--runtime", type=pathlib.Path)
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--runs", type=int, default=DEFAULT_RUNS)
    parser.add_argument("--out", type=pathlib.Path, default=REPO / "target" / "compile-budget")
    parser.add_argument("--record", action="store_true", help="write this machine's budget")
    args = parser.parse_args()
    if (args.brolgac is None) != (args.runtime is None):
        raise SystemExit("--brolgac and --runtime go together")

    reason = skip_reason(recording=args.record)
    if reason:
        print(f"SKIP: {reason}")
        return
    stale = None if args.record else stale_record(load_budgets(), cpu_model())
    if stale:
        raise SystemExit(stale)
    if args.brolgac:
        brolgac, runtime = args.brolgac.resolve(), args.runtime.resolve()
    else:
        release = corpus_lib.build_release(["brolgac", "brolga-rt"])
        brolgac, runtime = release / "brolgac", release / "libbrolga_rt.a"

    out = args.out.resolve()
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    cache = args.cache.resolve()
    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
        stdlib = pool.submit(corpus_lib.compile_stdlib, brolgac, out)
        builds = [
            pool.submit(build_hello, out),
            pool.submit(build_corpus, out, cache, "snakeyaml", "snakeyaml-engine", "core", "YamlLoop",
                        "snakeyaml-engine"),
            pool.submit(build_corpus, out, cache, "exp4j", "exp4j", "core", "EvaluateExpressions"),
            pool.submit(build_corpus, out, cache, "nbody-1", "benchmarksgame", "nbody-1", "nbody"),
        ]
        programs = [b.result() for b in builds]
        stdlib = stdlib.result()
    results = measure(brolgac, runtime, stdlib, programs, args.runs, out)

    if args.record:
        record(results)
        return
    ok = compare(results, load_budgets())
    if ok:
        shutil.rmtree(out)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
