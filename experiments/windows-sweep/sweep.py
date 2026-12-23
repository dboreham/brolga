#!/usr/bin/env python3
"""Runs each top-level fixture as a Windows program and compares it with the JVM.

For every `tests/fixtures/<Name>.java` with a `main`, this compiles the class with `javac`,
runs it on the JVM, builds it with `brolgac` for Linux and for Windows, runs both, and compares
standard output and exit status. The JVM is the Linux one, so a fixture whose output depends on
the system shows as a difference here even where a Windows JVM would agree.

A fixture counts only when its Linux build matches the JVM with no arguments, input or
environment beyond a heap limit, which leaves out the ones their tests run in some other way.

Usage: sweep.py OUT_DIR [NAME_FILTER]. Needs JDK 25 and `x86_64-w64-mingw32-gcc` on PATH, the
release build of `brolgac`, both runtime archives, and a way to run a Windows program.
"""

import concurrent.futures
import json
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "tests" / "fixtures"
BROLGAC = ROOT / "target" / "release" / "brolgac"
WINDOWS_RUNTIME = ROOT / "target" / "x86_64-pc-windows-gnu" / "release" / "libbrolga_rt.a"
TARGET = "x86_64-pc-windows-gnu"
LIMIT = 60
# Every run gets this much heap. Without it a fixture that allocates until refused takes the
# machine's memory three times over: on the JVM, as a Linux program and as a Windows one.
HEAP = "256m"
WORKERS = 4
# Fixtures that probe a limit of the system, which their tests run under settings of their own.
PROBES_A_LIMIT = ("Limit", "Memory", "WithoutRoom", "Heap", "Exhaust")


def run(command, cwd, env=None, limit=LIMIT):
    # WSL hands a Windows program only the variables that `WSLENV` names.
    env = dict(env or os.environ, BROLGA_MAX_HEAP=HEAP, WSLENV="BROLGA_MAX_HEAP")
    try:
        done = subprocess.run(
            command, cwd=cwd, env=env, capture_output=True, timeout=limit, stdin=subprocess.DEVNULL
        )
        return done.returncode, done.stdout, done.stderr
    except subprocess.TimeoutExpired as late:
        return "timeout", late.stdout or b"", late.stderr or b""


def one(name, out):
    work = out / name
    classes = work / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    source = FIXTURES / f"{name}.java"
    status, _, err = run(
        ["javac", "-proc:none", "-nowarn", "-sourcepath", str(FIXTURES), "-d", str(classes), str(source)],
        work,
    )
    if status != 0:
        return {"name": name, "result": "skip", "why": "javac"}
    jvm = run(["java", f"-Xmx{HEAP}", "-cp", str(classes), name], work)
    if jvm[0] == "timeout":
        return {"name": name, "result": "skip", "why": "the JVM run timed out"}
    built = run([str(BROLGAC), "-cp", str(classes), "--main", name, "-o", str(work / "linux")], work)
    if built[0] != 0:
        return {"name": name, "result": "skip", "why": "does not build for Linux"}
    linux = run([str(work / "linux")], work)
    if linux[:2] != jvm[:2]:
        return {"name": name, "result": "skip", "why": "the Linux build differs from the JVM as run here"}
    env = dict(os.environ, BROLGAC_TARGET=TARGET)
    built = run(
        [str(BROLGAC), "-cp", str(classes), "--main", name, f"--runtime={WINDOWS_RUNTIME}",
         "-o", str(work / "windows.exe")],
        work, env,
    )
    if built[0] != 0:
        return {"name": name, "result": "build", "detail": built[2].decode(errors="replace")[-600:]}
    windows = run([str(work / "windows.exe")], work)
    if windows[:2] == jvm[:2]:
        return {"name": name, "result": "pass"}
    kind = "timeout" if windows[0] == "timeout" else "status" if windows[1] == jvm[1] else "output"
    return {
        "name": name,
        "result": kind,
        "status": [jvm[0], windows[0]],
        "stderr": windows[2].decode(errors="replace")[-600:],
        "stdout": [jvm[1].decode(errors="replace")[-300:], windows[1].decode(errors="replace")[-300:]],
    }


def main():
    out = pathlib.Path(sys.argv[1]).resolve()
    wanted = sys.argv[2] if len(sys.argv) > 2 else ""
    names = sorted(
        path.stem
        for path in FIXTURES.glob("*.java")
        if wanted in path.stem
        and not any(word in path.stem for word in PROBES_A_LIMIT)
        and "void main(" in path.read_text(errors="replace")
    )
    results = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=WORKERS) as pool:
        for result in pool.map(lambda name: one(name, out), names):
            results.append(result)
            if result["result"] not in ("pass", "skip"):
                print(f"{result['result']:8} {result['name']}", flush=True)
    counts = {}
    for result in results:
        counts[result["result"]] = counts.get(result["result"], 0) + 1
    (out / "results.json").write_text(json.dumps(results, indent=1))
    print(json.dumps(counts, sort_keys=True))


if __name__ == "__main__":
    main()
