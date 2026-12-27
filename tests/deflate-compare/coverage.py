#!/usr/bin/env python3
"""Which blocks of the compression engine and classes the checked-in fixtures reach, on the JVM.

usage: tests/deflate-compare/coverage.py WORKDIR

A copy of each source gets a probe inside every block that an if, else, loop, switch case or catch
opens. DeflaterCalls and DeflaterStreams then run against the copies. Prints the blocks that are
never reached and exits 1 if there is one.
"""

import pathlib
import re
import subprocess
import sys

REPO = pathlib.Path(__file__).resolve().parents[2]
ENGINE = ["Deflate", "DeflateTrees"]
CLASSES = ["Deflater", "DeflaterOutputStream", "GZIPOutputStream", "DeflaterInputStream", "InflaterOutputStream"]
UNCHANGED = ["Inflater", "InflaterInputStream", "GZIPInputStream", "ByteRange"]
OPENS = re.compile(r"^\s*(\}\s*)?(else\s+)?(if|for|while|do|else|try|catch|finally)\b.*\{\s*$|^\s*case .*->\s*\{\s*$")


def instrument(name: str, text: str, probes: list[str]) -> str:
    lines = text.split("\n")
    out = []
    condition = False       # inside the condition of an if or a loop that goes over several lines
    for number, line in enumerate(lines, 1):
        out.append(line)
        starts = re.match(r"^\s*(\}\s*else\s+)?(if|for|while)\b", line) and not line.rstrip().endswith(("{", ";"))
        ends = condition and line.rstrip().endswith("{")
        if ends or OPENS.match(line):
            out.append(f"brolga.internal.Cover.hit({len(probes)});")
            probes.append(f"{name}.java:{number}: {line.strip()}")
        condition = bool(starts) or (condition and not ends)
    return "\n".join(out)


def main() -> int:
    work = pathlib.Path(sys.argv[1])
    sources = work / "src"
    classes = work / "classes"
    for folder in (sources / "brolga/internal", sources / "ours", classes):
        folder.mkdir(parents=True, exist_ok=True)

    probes: list[str] = []
    files = []
    for name in ENGINE:
        out = sources / f"brolga/internal/{name}.java"
        out.write_text(instrument(name, (REPO / f"jstdlib/brolga/internal/{name}.java").read_text(), probes))
        files.append(out)
    for name in CLASSES + UNCHANGED:
        text = (REPO / f"jstdlib/java/util/zip/{name}.java").read_text()
        if name in CLASSES:
            text = instrument(name, text, probes)
        out = sources / f"ours/{name}.java"
        out.write_text(text.replace("package java.util.zip;", "package ours; import java.util.zip.*;"))
        files.append(out)
    files += [REPO / "jstdlib/brolga/internal" / f"{n}.java" for n in ("Inflate", "InflateTables", "Streams")]

    cover = sources / "brolga/internal/Cover.java"
    cover.write_text(f"""package brolga.internal;

public final class Cover {{
    private static final boolean[] HIT = new boolean[{len(probes)}];

    static {{
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {{
            for (int i = 0; i < HIT.length; i++) {{
                if (HIT[i]) System.err.println("hit " + i);
            }}
        }}));
    }}

    public static void hit(int i) {{
        HIT[i] = true;
    }}
}}
""")
    files.append(cover)

    mains = []
    for stem in ("DeflaterCalls", "DeflaterStreams"):
        text = (REPO / f"tests/fixtures/{stem}.java").read_text()
        text = re.sub(r"import java\.util\.zip\.((Deflat|Inflat|GZIP)\w+Stream|Deflater|Inflater);",
                      r"import ours.\1;", text)
        out = sources / f"{stem}.java"
        out.write_text(text)
        files.append(out)
        mains.append(stem)

    subprocess.run(["javac", "-nowarn", "-d", str(classes), *map(str, files)], check=True)
    reached: set[int] = set()
    for main_class in mains:
        run = subprocess.run(["java", "-cp", str(classes), main_class], capture_output=True, text=True,
                             check=True, timeout=300)
        hits = {int(line.split()[1]) for line in run.stderr.splitlines() if line.startswith("hit ")}
        print(f"{main_class}: {len(hits)} of {len(probes)} blocks")
        reached |= hits
    missing = [probes[i] for i in range(len(probes)) if i not in reached]
    print(f"reached {len(reached)} of {len(probes)} blocks")
    for label in missing:
        print(f"not reached: {label}")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
