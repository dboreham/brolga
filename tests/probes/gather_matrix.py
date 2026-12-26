"""Compares GatherMatrix on the JVM and compiled, and counts the lines that differ by cause.

usage: gather_matrix.py BROLGAC WORKDIR

A line is terminal.stage.stage.stage.stage.stage result |trace. Stage numbers are the cases of
GatherMatrix.stage, so 8 is mapMulti and 6 is sorted.
"""
import collections, pathlib, subprocess, sys

brolgac, work = sys.argv[1], pathlib.Path(sys.argv[2])
classes = work / "classes"
source = pathlib.Path(__file__).with_name("GatherMatrix.java")
subprocess.run(["javac", "-proc:none", "-d", classes, source], check=True)
jvm = subprocess.run(["java", "-cp", classes, "GatherMatrix"], capture_output=True, text=True, check=True).stdout
subprocess.run([brolgac, "--no-project", "-cp", classes, "--main", "GatherMatrix", "-o", work / "matrix"], check=True)
native = subprocess.run([work / "matrix"], capture_output=True, text=True, check=True).stdout
(work / "matrix.jvm").write_text(jvm)
(work / "matrix.native").write_text(native)


def stages(line):
    return [int(n) for n in line.split(" ", 1)[0].split(".")[1:]]


def cause(line, results_differ):
    s = stages(line)
    if 8 in s:
        return "mapMulti"
    if 6 in s:
        return "sorted"
    if 5 in s:
        return "flatMap"
    return "OTHER"


pairs = list(zip(jvm.splitlines(), native.splitlines(), strict=True))
differing = [(n, a, b) for n, (a, b) in enumerate(pairs, 1) if a != b]
results = sum(a.split("|")[0] != b.split("|")[0] for _, a, b in differing)
print(f"{len(pairs)} lines, {len(differing)} differ, {results} in the result")
counts = collections.Counter((cause(a, False), a.split("|")[0] != b.split("|")[0]) for _, a, b in differing)
for (name, in_result), n in sorted(counts.items()):
    print(f"  {name}{', result' if in_result else ', trace only'}: {n}")
shown = collections.Counter()
for n, a, b in sorted(differing, key=lambda d: len(d[1]) + len(d[2])):
    name = cause(a, False)
    if shown[name] < 3:
        shown[name] += 1
        print(f"line {n} ({name})\n  jvm    {a}\n  native {b}")
