#!/usr/bin/env python3
"""Which parts of the decompression engine the checked-in fixtures reach, on the JVM.

usage: tests/inflate-compare/coverage.py WORKDIR

A copy of the engine gets a probe at each mode, error message and place that leaves the decoding
loop, and at the branches of the table builder, the window and the dictionary call. The fixtures
then run against that copy. Exits 1 when a probe is never reached.
"""

import pathlib
import re
import subprocess
import sys

REPO = pathlib.Path(__file__).resolve().parents[2]
FIXTURES = REPO / "tests/fixtures"

# (file, text of a line, label): a probe goes after the line, which opens the branch.
BRANCHES = [
    ("Inflate", "if (wsize == 0) {", "window: first use"),
    ("Inflate", "if (copy >= wsize) {", "window: replaced whole"),
    ("Inflate", "if (copy != 0) {\n                System", "window: written around its end"),
    ("Inflate", "if (wnext == wsize) {", "window: write index wraps"),
    ("Inflate", "if (whave < wsize) {", "window: still filling"),
    ("Inflate", "if (wrap && mode != DICT) {", "dictionary: not wanted"),
    ("Inflate", "if ((int) id.getValue() != check) {", "dictionary: wrong one"),
    ("Inflate", "if (copy > wnext) {", "match: from the end of the window"),
    ("Inflate", "source = output;", "match: from the output"),
    ("Inflate", "source = window;", "match: from the window"),
    ("Inflate", "if (copy > left) {\n                        copy = left;", "match: cut by the output"),
    ("Inflate", "here = lentable[lencode + (parent >>> 16) + (((int) hold & mask) >>> parentBits)];",
     "codes: second level length table"),
    ("Inflate", "here = disttable[distcode + (parent >>> 16) + (((int) hold & mask) >>> parentBits)];",
     "codes: second level distance table"),
    ("InflateTables", "if (root > max) {", "tables: root above the longest code"),
    ("InflateTables", "if (max == 0) {", "tables: no symbols"),
    ("InflateTables", "if (root < min) {", "tables: root below the shortest code"),
    ("InflateTables", "if (left < 0) {", "tables: over-subscribed"),
    ("InflateTables", "if (left > 0 && (type == CODES || max != 1)) {", "tables: incomplete"),
    ("InflateTables", "if (drop == 0) {", "tables: first sub-table"),
    ("InflateTables", "if (len > root && (huff & mask) != low) {", "tables: sub-table"),
    ("InflateTables", "if (left <= 0) {", "tables: sub-table size found early"),
    ("InflateTables", "if (huff != 0) {", "tables: the entry an incomplete code leaves"),
]


def instrument(name: str, text: str, probes: list[str]) -> str:
    def probe(label: str) -> str:
        probes.append(label)
        return f'Cover.hit({len(probes) - 1});'

    for file, anchor, label in BRANCHES:
        if file == name:
            assert text.count(anchor) == 1, f"{file}: {anchor!r} occurs {text.count(anchor)} times"
            at = text.index(anchor) + anchor.index("\n") if "\n" in anchor else text.index(anchor) + len(anchor)
            text = text[:at] + " " + probe(label) + text[at:]
    if name != "Inflate":
        return text
    lines = []
    for number, line in enumerate(text.split("\n"), 1):
        mode = re.match(r"\s*case ([A-Z_]+):$", line)
        error = re.search(r'msg = "([^"]+)";', line)
        if line.strip() == "break leave;" and "Z_" not in lines[-1]:
            lines.append(probe(f"leaves the loop at Inflate.java:{number}"))
        lines.append(line)
        if mode:
            lines.append(probe(f"mode {mode.group(1)}"))
        if error:
            lines.append(probe(f"error at Inflate.java:{number}: {error.group(1)}"))
    return "\n".join(lines)


def main() -> int:
    work = pathlib.Path(sys.argv[1])
    sources = work / "src"
    classes = work / "classes"
    for folder in (sources / "brolga/internal", sources / "ours", classes):
        folder.mkdir(parents=True, exist_ok=True)

    probes: list[str] = []
    files = []
    for name in ("Inflate", "InflateTables"):
        text = (REPO / f"jstdlib/brolga/internal/{name}.java").read_text()
        out = sources / f"brolga/internal/{name}.java"
        out.write_text(instrument(name, text, probes))
        files.append(out)
    for name in ("Inflater", "InflaterInputStream", "GZIPInputStream", "ByteRange"):
        text = (REPO / f"jstdlib/java/util/zip/{name}.java").read_text()
        out = sources / f"ours/{name}.java"
        out.write_text(text.replace("package java.util.zip;", "package ours; import java.util.zip.*;"))
        files.append(out)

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

    static void hit(int i) {{
        HIT[i] = true;
    }}
}}
""")
    files.append(cover)

    mains = []
    for fixture in (FIXTURES / "InflaterCalls.java", FIXTURES / "GzipStreams.java",
                    FIXTURES / "packages/inflate/InflateStreams.java"):
        text = fixture.read_text()
        text = re.sub(r"import java\.util\.zip\.(Inflater|InflaterInputStream|GZIPInputStream);",
                      r"import ours.\1;", text)
        out = work / "src" / fixture.name
        out.write_text(text)
        files.append(out)
        mains.append(fixture.stem)
    files.append(FIXTURES / "packages/inflate/deflate/Bits.java")

    subprocess.run(["javac", "-nowarn", "-d", str(classes), *map(str, files)], check=True)
    reached: set[int] = set()
    for main_class in mains:
        run = subprocess.run(["java", "-cp", str(classes), main_class], capture_output=True, text=True,
                             check=True)
        hits = {int(line.split()[1]) for line in run.stderr.splitlines() if line.startswith("hit ")}
        print(f"{main_class}: {len(hits)} of {len(probes)} probes")
        reached |= hits
    missing = [probes[i] for i in range(len(probes)) if i not in reached]
    print(f"reached {len(reached)} of {len(probes)} probes")
    for label in missing:
        print(f"not reached: {label}")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
