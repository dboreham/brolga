#!/usr/bin/env python3
"""Plants one mistake at a time and checks that a checked-in test fails.

usage: tests/inflate-compare/mistakes.py WORKDIR [PART PARTS]

Works in a copy of the tree under WORKDIR, with a build folder of its own. A mistake counts as
caught when the differential tests run and fail, or do not finish, and not when the build fails.
Exits 1 if any is missed.
"""

import os
import pathlib
import re
import shutil
import signal
import subprocess
import sys

REPO = pathlib.Path(__file__).resolve().parents[2]
TESTS = ["inflater_calls", "gzip_and_inflater", "crafted_deflate",
         "inflater_stream_skip", "inflater_streams_answer_after_damage"]

ENGINE = "jstdlib/brolga/internal/Inflate.java"
TABLES = "jstdlib/brolga/internal/InflateTables.java"
INFLATER = "jstdlib/java/util/zip/Inflater.java"
GZIP = "jstdlib/java/util/zip/GZIPInputStream.java"
STREAM = "jstdlib/java/util/zip/InflaterInputStream.java"

# name: (file, text, what replaces it). The text occurs exactly once in the file.
MISTAKES = {
    "tables: incomplete codes allowed": (TABLES,
        "if (left > 0 && (type == CODES || max != 1)) {", "if (left > 0 && type == CODES) {"),
    "tables: sub-table link one off": (TABLES,
        "entry(curr, root, next - start);", "entry(curr, root, next - start + 1);"),
    "tables: canonical code increment": (TABLES, "huff &= incr - 1;", "huff &= incr;"),
    "tables: longest length base": (TABLES, "227, 258, 0, 0};", "227, 257, 0, 0};"),
    "tables: furthest distance base": (TABLES, "16385, 24577, 0, 0};", "16385, 24576, 0, 0};"),
    "distance: one too far back allowed": (ENGINE,
        "if (copy > whave) {", "if (copy > whave + 1) {"),
    "distance: from the window's end": (ENGINE, "at = wsize - copy;", "at = wsize - copy - 1;"),
    "distance: extra bits": (ENGINE,
        "offset += (int) hold & ((1 << extra) - 1);", "offset += (int) hold & ((1 << extra) - 2);"),
    "window: write index after wrapping": (ENGINE, "wnext = copy;", "wnext = 0;"),
    "window: fill count": (ENGINE, "whave += dist;", "whave += dist - 1;"),
    "window: keeps the first bytes of a long write": (ENGINE,
        "System.arraycopy(from, end - wsize, window, 0, wsize);",
        "System.arraycopy(from, end - copy, window, 0, wsize);"),
    "length: extra bits": (ENGINE,
        "length += (int) hold & ((1 << extra) - 1);", "length += (int) hold & ((1 << extra) - 2);"),
    "stored: length check of one byte": (ENGINE,
        "if ((hold & 0xffff) != ((hold >>> 16) ^ 0xffff)) {",
        "if ((hold & 0xff) != ((hold >>> 16 & 0xff) ^ 0xff)) {"),
    "stored: no alignment": (ENGINE, "hold >>>= bits & 7; // go to a byte boundary", ""),
    "stored: fifteen bits of length": (ENGINE,
        "length = (int) hold & 0xffff;", "length = (int) hold & 0x7fff;"),
    "dictionary: identifier not checked": (ENGINE,
        "if ((int) id.getValue() != check) {", "if (false && (int) id.getValue() != check) {"),
    "dictionary: half loaded": (ENGINE,
        "updateWindow(dictionary, start + dictLength, dictLength);",
        "updateWindow(dictionary, start + dictLength, dictLength / 2);"),
    "header: check value": (ENGINE, "% 31 != 0) {", "% 31 > 1) {"),
    "header: window size": (ENGINE, "+ 8 > 15) {", "+ 8 > 16) {"),
    "header: symbol counts": (ENGINE,
        "if (nlen > 286 || ndist > 30) {", "if (nlen > 287 || ndist > 30) {"),
    "header: zero repeat base": (ENGINE, "(val == 18 ? 11 : 3)", "(val == 18 ? 12 : 3)"),
    "header: end of block not required": (ENGINE,
        "if (lens[256] == 0) {", "if (false && lens[256] == 0) {"),
    "trailer: data check ignored": (ENGINE,
        "if (Integer.reverseBytes((int) hold) != check) {",
        "if (false && Integer.reverseBytes((int) hold) != check) {"),
    "trailer: check value skips single bytes": (ENGINE,
        "if (wrap && out != 0) {", "if (wrap && out > 1) {"),
    "gzip trailer: CRC ignored": (GZIP,
        "if (nextInt(unused) != (int) crc.getValue()) {", "if (nextInt(unused) != (int) crc.getValue() && false) {"),
    "gzip trailer: length ignored": (GZIP,
        "if (nextInt(unused) != (int) inf.getBytesWritten()) {",
        "if (nextInt(unused) != (int) inf.getBytesWritten() && false) {"),
    "gzip header: check ignored": (GZIP,
        "if (headerShort(unused) != expected) {", "if (headerShort(unused) != expected && false) {"),
    "gzip header: extra field length of one byte": (GZIP,
        "skipHeader(unused, headerShort(unused), emptyReadEnds);",
        "skipHeader(unused, headerShort(unused) & 0xff, emptyReadEnds);"),
    "gzip header: an empty read always ends": (GZIP,
        "readHeader(unused, remaining > 0);", "readHeader(unused, true);"),
    "gzip source: any value is a byte": (GZIP,
        "if ((value & 0xff) == value) {", "if (value != -1) {"),
    "gzip header: a negative count is read on": (GZIP,
        "(read <= 0 && emptyReadEnds)", "(read == 0 && emptyReadEnds)"),
    "stream skip: no limit for one call": (STREAM,
        "long wanted = Math.min(n, Integer.MAX_VALUE);", "long wanted = n;"),
    "adapter: input count": (INFLATER,
        "bytesRead += remaining - open.availIn;", "bytesRead += remaining;"),
    "adapter: full output forgotten": (INFLATER,
        "case Inflate.Z_BUF_ERROR:\n                    outputFilled = written == len;",
        "case Inflate.Z_BUF_ERROR:\n                    outputFilled = false;"),
    "adapter: damage forgets the full output before it": (INFLATER,
        "case Inflate.Z_DATA_ERROR:\n", "case Inflate.Z_DATA_ERROR:\n                    outputFilled = false;\n"),
}


def run_tests(tree: pathlib.Path, env: dict) -> str | None:
    """The output of the differential tests, or None if they did not finish."""
    command = ["cargo", "test", "-q", "-p", "brolgac", "--test", "differential", "--", *TESTS]
    run = subprocess.Popen(command, cwd=tree, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           text=True, start_new_session=True)
    try:
        return run.communicate(timeout=600)[0]
    except subprocess.TimeoutExpired:
        os.killpg(run.pid, signal.SIGKILL)
        run.communicate()
        return None


def main() -> int:
    work = pathlib.Path(sys.argv[1])
    part, parts = (int(a) for a in sys.argv[2:4]) if len(sys.argv) > 2 else (0, 1)
    for name, (file, text, _) in MISTAKES.items():
        found = (REPO / file).read_text().count(text)
        assert found == 1, f"{name}: {text!r} occurs {found} times"

    tree = work / "tree"
    shutil.rmtree(tree, ignore_errors=True)
    shutil.copytree(REPO, tree, ignore=shutil.ignore_patterns("target", ".git", "reports", ".claude"))
    env = dict(os.environ, CARGO_TARGET_DIR=str(work / "target"))

    output = run_tests(tree, env)
    assert output and f"{len(TESTS)} passed; 0 failed" in output, \
        f"the tests do not pass without a mistake:\n{(output or '')[-3000:]}"

    names = list(MISTAKES)[part::parts]
    missed = 0
    for name in names:
        file, text, replacement = MISTAKES[name]
        path = tree / file
        original = path.read_text()
        path.write_text(original.replace(text, replacement))
        try:
            output = run_tests(tree, env)
        finally:
            path.write_text(original)
        if output is None:
            print(f"{name}: did not finish", flush=True)
            continue
        assert "test result: " in output, f"{name}: the tests did not run:\n{output[-3000:]}"
        failed = sorted(set(re.findall(r"^\s+io::(\w+)$", output, re.MULTILINE)))
        print(f"{name}: {', '.join(failed) if failed else 'MISSED'}", flush=True)
        missed += not failed
    print(f"{len(names) - missed} of {len(names)} mistakes caught")
    return 1 if missed else 0


if __name__ == "__main__":
    sys.exit(main())
