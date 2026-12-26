#!/usr/bin/env python3
"""Compare brolgac builds from several source trees on the same programs, in one session.

Each tree is built in release mode into its own target folder, with its own standard library.
Every program is compiled once with javac, run once on `java` for a reference output, then
compiled by each build and run in corpus_run's locked-down container pinned to one core, as
native_image_compare does and with its locale: RUNS timed runs after WARMUP warm-ups, median wall
time, peak RSS, and stdout and written files checked against `java`. With --callgrind, each build
of each named program also runs once under callgrind in the same container, which reports total
instructions and, for each function named, its inclusive instructions and call count. With
--cache-sim, callgrind also simulates the caches and reports L1 and last-level data misses, reads
and writes apart.

Builds that name the same tree share one compiler. --brolgac-arg NAME=ARG adds ARG to build NAME's
brolgac command, so one tree can be compared under different compiler options, for example
--build slab=. --build region=. --brolgac-arg region=--collector --brolgac-arg region=mark-region.

A program for which any build's output differs from java's gets no change column and no
instruction counts, and the script exits with a failure after writing its results. LIMIT, below,
says what the check covers.

usage: compare_builds.py --out DIR --cache DIR --build NAME=TREE [--build NAME=TREE ...]
                         [--brolgac-arg NAME=ARG ...] [--only PROGRAM ...] [--runs N] [--warmup N]
                         [--callgrind PROGRAM ...] [--functions NAME ...] [--cache-sim]
       compare_builds.py selftest

DIR must not exist yet. The first build is the baseline for the change column.
Output: DIR/results.json, DIR/results.md, DIR/<program>/ (binaries, logs, callgrind output).
"""

import argparse
import ast
import collections
import contextlib
import dataclasses
import io
import json
import os
import pathlib
import re
import shutil
import statistics
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
import native_image_compare as nic  # noqa: E402

PROGRAMS = nic.PROGRAMS + [
    nic.Program("early-peak", "live set peaks early, then stays small", "tests/benchmarks/BenchEarlyPeak.java", (),
                nic.build_simple(lambda ctx: [nic.REPO / "tests" / "benchmarks" / "BenchEarlyPeak.java"],
                                 "BenchEarlyPeak")),
]
LIMIT = ("Only what a program's last timed launch printed and wrote is checked. The other launches and the "
         "callgrind run are not.")
VALGRIND_MOUNTS = ["/usr/bin/valgrind", "/usr/bin/valgrind.bin", "/usr/libexec/valgrind"]


def build_tree(name, tree, out):
    """Builds one tree's compiler and runtime and its standard library, in folders named after `name`."""
    target = out / f"target-{name}"
    env = {**os.environ, "CARGO_TARGET_DIR": str(target)}
    subprocess.run(["nice", "-n", "10", "cargo", "build", "--release", "-q", "-p", "brolgac", "-p", "brolga-rt"],
                   cwd=tree, env=env, check=True)
    release = target / "release"
    stdlib = out / f"stdlib-{name}"
    subprocess.run([str(release / "brolgac"), "--build-stdlib", str(stdlib)], check=True, capture_output=True)
    return {"brolgac": release / "brolgac", "runtime": release / "libbrolga_rt.a", "stdlib": stdlib}


def compile_program(ctx, build, built, work):
    binary = work / f"{build['name']}.bin"
    nic.measure_host(ctx.helper, [str(build["brolgac"]), *nic.brolgac_inputs(build["stdlib"], built), "-o", str(binary),
                                  "--runtime", str(build["runtime"]), *build["args"]],
                     work, f"{build['name']}-build")
    return binary


def timed_runs(ctx, work, label, binary, program):
    """Runs a native binary in the container and summarizes its runs."""
    out = nic.writable_folder(work / f"{label}-run")
    cmd = [*nic.sandbox(),
           "-v", f"{out}:/out", "-v", f"{ctx.helper}:/measure:ro", "-v", f"{binary}:/program:ro",
           *nic.input_mount(ctx, program.input_kind),
           "-w", "/out", "--entrypoint", "/measure", nic.RUN_IMAGE,
           str(ctx.warmup), str(ctx.runs), "/out/stdout", "/out/runs.json", "/program", *program.args]
    with open(work / f"{label}-run.log", "w") as log:
        status = subprocess.run(cmd, stdout=log, stderr=subprocess.STDOUT).returncode
    samples = [json.loads(line) for line in (out / "runs.json").read_text().splitlines()]
    if status != 0:
        raise SystemExit(f"{label} failed, see {work / f'{label}-run.log'}")
    walls = sorted(s["wall"] * 1000 for s in samples)
    return {
        "median_ms": statistics.median(walls),
        "p25_ms": walls[len(walls) // 4],
        "p75_ms": walls[3 * len(walls) // 4],
        "peak_mb": max(s["maxrss_kb"] for s in samples) / 1024,
        "sys_ms": statistics.median(s["sys"] for s in samples) * 1000,
        **nic.output_digests(out, program.input_kind),
    }


CACHE_EVENTS = ["D1mr", "D1mw", "DLmr", "DLmw"]


def callgrind(ctx, work, label, binary, program, functions, cache_sim):
    """Runs a binary once under callgrind in the container; returns instruction counts, and data
    cache misses when `cache_sim` is set."""
    out = nic.writable_folder(work / f"{label}-cg")
    mounts = [arg for m in VALGRIND_MOUNTS for arg in ("-v", f"{m}:{m}:ro")]
    cmd = [*nic.sandbox(), "--tmpfs", "/tmp",
           "-v", f"{out}:/out", "-v", f"{binary}:/program:ro", *mounts, *nic.input_mount(ctx, program.input_kind),
           "-w", "/out", nic.RUN_IMAGE,
           "sh", "-c", f"valgrind --tool=callgrind --vgdb=no --cache-sim={'yes' if cache_sim else 'no'} "
                       "--callgrind-out-file=/out/cg.out /program \"$@\" > /dev/null && chmod 644 /out/cg.out",
           "sh", *program.args]
    subprocess.run(cmd, check=True, capture_output=True)
    profile = out / "cg.out"
    annotated = subprocess.run(["callgrind_annotate", "--show=Ir", "--inclusive=yes", "--threshold=100",
                                str(profile)], capture_output=True, text=True, check=True).stdout
    total = int(re.search(r"([\d,]+) \([^)]*\)\s+PROGRAM TOTALS", annotated)[1].replace(",", ""))
    result = {"instructions": total, "functions": {}}
    if cache_sim:
        totals = subprocess.run(["callgrind_annotate", f"--show={','.join(CACHE_EVENTS)}", "--threshold=100",
                                 str(profile)], capture_output=True, text=True, check=True).stdout
        line = re.search(r"^(.*)PROGRAM TOTALS", totals, re.M)[1]
        counts = [int(n.replace(",", "")) for n in re.findall(r"([\d,]+) \(", line)]
        assert len(counts) == len(CACHE_EVENTS), line
        result["cache"] = dict(zip(CACHE_EVENTS, counts))
    inclusive = {}
    for line in annotated.splitlines():
        # The file prefix (`???:` or `path:`) has no colon of its own, so Rust paths stay whole.
        m = re.match(r"\s*([\d,]+) \([^)]*\)\s+(?:[^\s:]+:(?!:))?(\S.*?)(?: \[.*\])?$", line)
        if m:
            inclusive.setdefault(m[2], int(m[1].replace(",", "")))
    calls = call_counts(profile.read_text(errors="replace"))
    for fn in functions:
        pattern = re.compile(rf"(^|::){re.escape(fn)}$")
        names = [n for n in inclusive if pattern.search(n)]
        if names:
            result["functions"][fn] = {"inclusive": sum(inclusive[n] for n in names),
                                       "calls": sum(calls.get(n, 0) for n in names)}
    return result


def call_counts(profile):
    """Calls received per function name, from a callgrind profile's `cfn=` and `calls=` lines."""
    names, counts, callee = {}, {}, None
    for line in profile.splitlines():
        m = re.match(r"c?fn=\((\d+)\)(?: (.*))?$", line)
        if m:
            if m[2] is not None:
                names[m[1]] = m[2]
            callee = names[m[1]] if line.startswith("cfn=") else None
            continue
        if line.startswith("calls=") and callee is not None:
            counts[callee] = counts.get(callee, 0) + int(line.split("=")[1].split()[0])
            callee = None
    return counts


def write_markdown(results, builds, path):
    base = builds[0]
    lines = ["| Program | Build | Median ms | p25–p75 | Change | Peak MB | sys ms | Matches java | Instructions "
             "| L1 read misses | L1 write misses |",
             "| --- | --- | ---: | --- | ---: | ---: | ---: | --- | ---: | ---: | ---: |"]
    for program, row in results.items():
        for name, r in row["builds"].items():
            if not row["compared"]:
                change = "not compared"
            else:
                change = "" if name == base else f"{100 * (r['median_ms'] / row['builds'][base]['median_ms'] - 1):+.1f}%"
            instructions = f"{r['callgrind']['instructions'] / 1e6:,.1f} M" if "callgrind" in r else ""
            cache = r.get("callgrind", {}).get("cache")
            misses = f"{cache['D1mr'] / 1e6:,.2f} M | {cache['D1mw'] / 1e6:,.2f} M" if cache else " | "
            lines.append(f"| {program} | {name} | {r['median_ms']:.1f} | {r['p25_ms']:.1f}–{r['p75_ms']:.1f} | "
                         f"{change} | {r['peak_mb']:.1f} | {r['sys_ms']:.1f} | {r['matches_java']} | {instructions} "
                         f"| {misses} |")
    for program, row in results.items():
        for name, r in row["builds"].items():
            for fn, f in r.get("callgrind", {}).get("functions", {}).items():
                per_call = f"{f['inclusive'] / f['calls']:.1f}" if f["calls"] else "n/a"
                lines.append(f"- {program} {name} `{fn}`: {f['inclusive'] / 1e6:,.1f} M inclusive, "
                             f"{f['calls']:,} calls, {per_call} per call")
    path.write_text("\n".join(lines) + "\n")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0], epilog=LIMIT)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--cache", type=pathlib.Path, required=True)
    parser.add_argument("--build", action="append", required=True, metavar="NAME=TREE")
    parser.add_argument("--brolgac-arg", action="append", default=[], metavar="NAME=ARG")
    parser.add_argument("--only", nargs="*", default=[p.name for p in PROGRAMS])
    parser.add_argument("--runs", type=int, default=30)
    parser.add_argument("--warmup", type=int, default=3)
    parser.add_argument("--callgrind", nargs="*", default=[])
    parser.add_argument("--functions", nargs="*", default=[])
    parser.add_argument("--cache-sim", action="store_true")
    args = parser.parse_args(argv)
    unknown = set(args.only + args.callgrind) - {p.name for p in PROGRAMS}
    if unknown:
        raise SystemExit(f"unknown programs: {sorted(unknown)}")
    out = args.out.resolve()
    out.mkdir(parents=True)
    programs = [p for p in PROGRAMS if p.name in args.only]
    ctx = nic.context(args.cache.resolve(), out, programs, args.warmup, args.runs)
    extra_args = {}
    for spec in args.brolgac_arg:
        name, _, arg = spec.partition("=")
        extra_args.setdefault(name, []).append(arg)
    names = [spec.partition("=")[0] for spec in args.build]
    if len(set(names)) != len(names) or set(extra_args) - set(names):
        raise SystemExit("build names must be distinct, and every --brolgac-arg must name a build")
    builds, trees = [], {}
    for spec in args.build:
        name, _, tree = spec.partition("=")
        tree = pathlib.Path(tree).resolve()
        if tree not in trees:
            trees[tree] = build_tree(name, tree, out)
        builds.append({"name": name, **trees[tree], "args": extra_args.get(name, [])})

    results = {}
    for program in programs:
        work = out / program.name
        work.mkdir(parents=True)
        built = program.build(work, ctx)
        reference = nic.run_in_container(ctx, built, work, "java", None, program.args, warmup=0, runs=1,
                                         input_kind=program.input_kind)
        if "failed" in reference:
            raise SystemExit(f"{program.name}: java failed: {reference['failed']}")
        row = {"java_md5": reference["stdout_md5"], "builds": {}}
        binaries = {b["name"]: compile_program(ctx, b, built, work) for b in builds}
        for b in builds:
            r = timed_runs(ctx, work, b["name"], binaries[b["name"]], program)
            r["matches_java"] = all(r[key] == reference[key] for key in ("stdout_md5", "artifacts_sha256"))
            row["builds"][b["name"]] = r
            print(f"{program.name:13} {b['name']:10} {r['median_ms']:8.1f} ms [{r['p25_ms']:.1f}-{r['p75_ms']:.1f}]"
                  f"  peak {r['peak_mb']:5.1f} MB  sys {r['sys_ms']:4.1f}  match {r['matches_java']}", flush=True)
        row["compared"] = all(r["matches_java"] for r in row["builds"].values())
        if row["compared"] and program.name in args.callgrind:
            for b in builds:
                row["builds"][b["name"]]["callgrind"] = callgrind(ctx, work, b["name"], binaries[b["name"]], program,
                                                                  args.functions, args.cache_sim)
        results[program.name] = row
    names = [b["name"] for b in builds]
    (out / "results.json").write_text(json.dumps(results, indent=1) + "\n")
    write_markdown(results, names, out / "results.md")
    print(f"wrote {out / 'results.md'}")
    differing = [name for name, row in results.items() if not row["compared"]]
    if differing:
        raise SystemExit(f"output differs from java's, so nothing is compared for: {', '.join(differing)}")


def context_reads():
    """The `ctx` attributes that this script reads, or that a part of native_image_compare reads which
    it reaches by name."""
    def names(node, context):
        return {n.id for n in ast.walk(node) if isinstance(n, ast.Name) and isinstance(n.ctx, context)}

    own, shared = (ast.parse(pathlib.Path(path).read_text()) for path in (__file__, nic.__file__))
    defined = collections.defaultdict(list)
    for statement in shared.body:
        is_def = isinstance(statement, (ast.FunctionDef, ast.ClassDef))
        for name in [statement.name] if is_def else names(statement, ast.expr_context):
            defined[name].append(statement)
    todo = [n.attr for n in ast.walk(own)
            if isinstance(n, ast.Attribute) and isinstance(n.value, ast.Name) and n.value.id == "nic"]
    reached, seen = [own], set()
    while todo:
        name = todo.pop()
        if name in seen:
            continue
        seen.add(name)
        for statement in defined.get(name, []):
            reached.append(statement)
            # A local name hides the module's.
            local = names(statement, ast.Store) | {n.arg for n in ast.walk(statement) if isinstance(n, ast.arg)}
            todo += names(statement, ast.Load) - local
    return {n.attr for node in reached for n in ast.walk(node)
            if isinstance(n, ast.Attribute) and isinstance(n.value, ast.Name) and n.value.id == "ctx"}


def selftest():
    global build_tree
    reads, fields = context_reads(), {f.name for f in dataclasses.fields(nic.Context)}
    assert {"annotations", "cache", "helper", "inputs", "jars", "jdk", "site_programs"} <= reads, \
        f"the walk through native_image_compare reaches too little: {sorted(reads)}"
    assert reads <= fields, f"read from the context and not a field of nic.Context: {sorted(reads - fields)}"

    # Whole comparisons in which every program that would be started is faked.
    sample = json.dumps({"wall": 1, "user": 1, "sys": 0, "maxrss_kb": 1024, "status": 0}) + "\n"
    containers, fault = [], None

    def fake_run(cmd, **_):
        cmd = [str(word) for word in cmd]
        status = 0
        if cmd[0] == "docker":
            containers.append(cmd)
            folder = pathlib.Path(next(w for w in cmd if w.endswith(":/out")).removesuffix(":/out"))
            binary = next((w for w in cmd if w.endswith(":/program:ro")), None)
            side = pathlib.Path(binary.removesuffix(":/program:ro")).stem if binary else "java"
            (folder / "stdout").write_text("out\n")
            (folder / "runs.json").write_text(sample)
            (folder / "cg.out").write_text("")
            if any(w.endswith(":/input:ro") for w in cmd):
                (folder / nic.REQUIRED_OUTPUTS["kanzi"][0]).write_text("packed")
            match fault:
                case (bad, "stdout") if bad == side:
                    (folder / "stdout").write_text("other\n")
                case (bad, "file") if bad == side:
                    (folder / "data").mkdir()
                    (folder / "data" / "stdout").write_text("extra")
                case (bad, "exit") if bad == side:
                    status = 1
        elif cmd[0].endswith("/measure"):
            pathlib.Path(cmd[4]).write_text(sample)
        totals = "1,000 (100.0%)  PROGRAM TOTALS\n" if cmd[0] == "callgrind_annotate" else ""
        return subprocess.CompletedProcess(cmd, status, stdout=totals, stderr="")

    hello = next(p for p in PROGRAMS if p.name == "hello")
    # A name with a folder in it, and an input to mount.
    with_input = dataclasses.replace(hello, name="selftest/input", input_kind="kanzi")

    def compare(root, planted):
        """One comparison of builds `a` and `b` with `planted` wrong: how it ended, and what it wrote."""
        nonlocal fault
        fault = planted
        containers.clear()
        out = pathlib.Path(tempfile.mkdtemp(dir=root)) / "out"
        try:
            with contextlib.redirect_stdout(io.StringIO()):
                main(["--out", str(out), "--cache", str(root / "cache"), "--build", f"a={root}", "--build", f"b={root}",
                      "--only", hello.name, with_input.name, "--callgrind", with_input.name])
            ended = None
        except SystemExit as e:
            ended = str(e)
        if not (out / "results.json").exists():
            return ended, None, None
        return ended, json.loads((out / "results.json").read_text()), (out / "results.md").read_text()

    saved = subprocess.run, shutil.which, build_tree
    with tempfile.TemporaryDirectory() as tmp:
        root = pathlib.Path(tmp).resolve()
        PROGRAMS.append(with_input)
        subprocess.run = fake_run
        shutil.which = lambda _: str(root / "jdk" / "bin" / "java")
        build_tree = lambda name, tree, out: {"brolgac": root / "brolgac", "runtime": root / "rt.a",
                                              "stdlib": root / "stdlib"}
        try:
            ended, results, markdown = compare(root, None)
            assert ended is None, ended
            assert [b["matches_java"] for row in results.values() for b in row["builds"].values()] == [True] * 4, results
            assert "+0.0%" in markdown and "callgrind" in results[with_input.name]["builds"]["b"], markdown
            # java and two builds of each program, and callgrind for both builds of one.
            assert len(containers) == 8, containers
            for cmd in containers:
                assert [cmd[i + 1] for i, word in enumerate(cmd) if word == "-e"] == [f"LC_ALL={nic.RUN_LOCALE}"], cmd
                reads_input = any(with_input.name in word for word in cmd)
                assert any(word.endswith(":/input:ro") for word in cmd) == reads_input, cmd

            # Either build, the baseline `a` among them, prints or writes something else.
            for planted in (("b", "stdout"), ("b", "file"), ("a", "stdout"), ("a", "file")):
                ended, results, markdown = compare(root, planted)
                assert ended and hello.name in ended and with_input.name in ended, (planted, ended)
                for row in results.values():
                    assert not row["compared"], (planted, row)
                    assert {n: b["matches_java"] for n, b in row["builds"].items()} == {
                        "a": planted[0] != "a", "b": planted[0] != "b"}, (planted, row)
                    assert not any("callgrind" in b for b in row["builds"].values()), (planted, row)
                assert "%" not in markdown and markdown.count("not compared") == 4, (planted, markdown)
                assert not any("valgrind" in word for cmd in containers for word in cmd), planted

            for side in ("java", "a", "b"):
                ended, results, _ = compare(root, (side, "exit"))
                assert ended and "failed" in ended and results is None, (side, ended)
        finally:
            subprocess.run, shutil.which, build_tree = saved
            PROGRAMS.remove(with_input)
    print("compare_builds selftest: ok")


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        selftest()
    else:
        main()
