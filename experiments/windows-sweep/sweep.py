#!/usr/bin/env python3
"""Runs each top-level fixture as a Windows program and compares it with the JVM.

For every `tests/fixtures/<Name>.java` with a `main`, this compiles the class with `javac`,
runs it on the JVM, builds it with `brolgac` for Linux and for Windows, runs both, and compares
standard output and exit status. The JVM is the Linux one, so a fixture whose output depends on
the system shows as a difference here even where a Windows JVM would agree.

A fixture counts only when its Linux build matches the JVM with no arguments, input or
environment beyond a heap limit, which leaves out the ones their tests run in some other way.

Usage:
  sweep.py OUT_DIR [NAME_FILTER]    build and run, on Linux with a way to run a Windows program
  sweep.py build PACK [NAME_FILTER] build only, on Linux: PACK gets one program a fixture and
                                    `expected.json`, what the JVM printed
  sweep.py run PACK [KNOWN]         run a pack on Windows; fails when the fixtures that differ
                                    are not exactly the ones the file KNOWN lists; a name
                                    it marks with `?` may differ or not; what each fixture
                                    that differs printed goes to PACK/differences
  sweep.py layout PACK fixed|random fails unless every program of PACK loads at one address
                                    (`fixed`), or at an address Windows picks for each run
                                    (`random`)

Building needs JDK 25 and `x86_64-w64-mingw32-gcc` on PATH, the release build of `brolgac` and
both runtime archives.
"""

import base64
import concurrent.futures
import json
import os
import pathlib
import shutil
import struct
import subprocess
import sys
import tempfile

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


def one(name, out, out_pack=None):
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
        detail = built[2].decode(errors="replace")
        if "error[SocketsUnsupported]" in detail:
            return {"name": name, "result": "skip", "why": "uses sockets, which a build for Windows refuses"}
        return {"name": name, "result": "build", "detail": detail[-600:]}
    if out_pack is not None:
        shutil.move(work / "windows.exe", out_pack / f"{name}.exe")
        return {"name": name, "result": "built", "jvm": [jvm[0], base64.b64encode(jvm[1]).decode()]}
    return compare(name, jvm, run([str(work / "windows.exe")], work))


def compare(name, jvm, windows):
    """The result of a Windows run against the JVM's status and standard output."""
    if windows[:2] == tuple(jvm[:2]):
        return {"name": name, "result": "pass"}
    kind = "timeout" if windows[0] == "timeout" else "status" if windows[1] == jvm[1] else "output"
    return {
        "name": name,
        "result": kind,
        "status": [jvm[0], windows[0]],
        "stderr": windows[2].decode(errors="replace")[-600:],
        "stdout": [jvm[1].decode(errors="replace")[-300:], windows[1].decode(errors="replace")[-300:]],
    }


def fixture_names(wanted):
    return sorted(
        path.stem
        for path in FIXTURES.glob("*.java")
        if wanted in path.stem
        and not any(word in path.stem for word in PROBES_A_LIMIT)
        and "void main(" in path.read_text(errors="replace")
    )


def each(names, work):
    """Runs `work` on every name, a few at a time, printing the ones that neither pass nor skip."""
    results = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=WORKERS) as pool:
        for result in pool.map(work, names):
            results.append(result)
            if result["result"] not in ("pass", "skip", "built"):
                print(f"{result['result']:8} {result['name']}", flush=True)
    counts = {}
    for result in results:
        counts[result["result"]] = counts.get(result["result"], 0) + 1
    print(json.dumps(counts, sort_keys=True), flush=True)
    return results


def build_pack(pack, wanted):
    pack.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as scratch:
        results = each(fixture_names(wanted), lambda name: one(name, pathlib.Path(scratch), pack))
    expected = {r["name"]: r["jvm"] for r in results if r["result"] == "built"}
    (pack / "expected.json").write_text(json.dumps(expected, indent=1))
    # A fixture that builds for Linux and not for Windows is a failure, not a difference.
    return 1 if any(r["result"] == "build" for r in results) else 0


def run_pack(pack, known_file):
    expected = json.loads((pack / "expected.json").read_text())

    differences = pack / "differences"
    shutil.rmtree(differences, ignore_errors=True)
    differences.mkdir()

    def one_run(name):
        status, stdout = expected[name]
        jvm = base64.b64decode(stdout)
        with tempfile.TemporaryDirectory() as work:
            windows = run([str(pack / f"{name}.exe")], work)
        result = compare(name, (status, jvm), windows)
        if result["result"] != "pass":
            (differences / f"{name}.jvm.txt").write_bytes(jvm)
            (differences / f"{name}.windows.txt").write_bytes(windows[1])
            (differences / f"{name}.windows.err.txt").write_bytes(windows[2])
        return result

    results = each(sorted(expected), one_run)
    (pack / "results.json").write_text(json.dumps(results, indent=1))
    differ = {r["name"] for r in results if r["result"] != "pass"}
    for result in results:
        if result["result"] != "pass":
            # In ASCII, since a Windows console's encoding lacks some of what fixtures print.
            print(f"--- {result['name']}: status {result['status']}")
            print(f"jvm:     {result['stdout'][0]!a}")
            print(f"windows: {result['stdout'][1]!a}")
            print(f"stderr:  {result['stderr']!a}")
    if known_file is None:
        return 0
    known, varies = set(), set()
    for line in pathlib.Path(known_file).read_text().splitlines():
        if line.strip() and not line.startswith("#"):
            name = line.split()[0]
            (varies if name.startswith("?") else known).add(name.lstrip("?"))
    for name in sorted(differ - known - varies):
        print(f"DIFFERS and is not listed: {name}")
    for name in sorted(known & set(expected) - differ):
        print(f"listed and now the same: {name}")
    return 1 if differ - known - varies or known & set(expected) - differ else 0


def loads_anywhere(program):
    """Whether Windows may load `program` at an address of its choosing, from the image's header."""
    image = program.read_bytes()
    optional = struct.unpack_from("<I", image, 0x3C)[0] + 24
    characteristics = struct.unpack_from("<H", image, optional + 70)[0]
    relocations = struct.unpack_from("<I", image, optional + 112 + 5 * 8 + 4)[0]
    return bool(characteristics & 0x40) and relocations > 0


def check_layout(pack, layout):
    programs = sorted(pack.glob("*.exe"))
    wrong = [p.name for p in programs if loads_anywhere(p) != (layout == "random")]
    for name in wrong:
        print(f"not {layout}: {name}")
    print(f"{len(programs) - len(wrong)} of {len(programs)} programs are {layout}")
    return 1 if wrong or not programs else 0


def main():
    if sys.argv[1] == "build":
        sys.exit(build_pack(pathlib.Path(sys.argv[2]).resolve(), sys.argv[3] if len(sys.argv) > 3 else ""))
    if sys.argv[1] == "run":
        sys.exit(run_pack(pathlib.Path(sys.argv[2]).resolve(), sys.argv[3] if len(sys.argv) > 3 else None))
    if sys.argv[1] == "layout":
        assert sys.argv[3] in ("fixed", "random"), sys.argv[3]
        sys.exit(check_layout(pathlib.Path(sys.argv[2]).resolve(), sys.argv[3]))
    out = pathlib.Path(sys.argv[1]).resolve()
    wanted = sys.argv[2] if len(sys.argv) > 2 else ""
    results = each(fixture_names(wanted), lambda name: one(name, out))
    (out / "results.json").write_text(json.dumps(results, indent=1))


if __name__ == "__main__":
    main()
