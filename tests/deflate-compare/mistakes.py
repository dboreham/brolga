#!/usr/bin/env python3
"""Plants one mistake at a time and checks that a checked-in test fails.

usage: tests/deflate-compare/mistakes.py WORKDIR [PART PARTS]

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
TESTS = ["deflater_calls", "deflater_streams"]

ENGINE = "jstdlib/brolga/internal/Deflate.java"
TREES = "jstdlib/brolga/internal/DeflateTrees.java"
DEFLATER = "jstdlib/java/util/zip/Deflater.java"
GZIP = "jstdlib/java/util/zip/GZIPOutputStream.java"
STREAM = "jstdlib/java/util/zip/DeflaterOutputStream.java"
INPUT = "jstdlib/java/util/zip/DeflaterInputStream.java"
INFLATING = "jstdlib/java/util/zip/InflaterOutputStream.java"

# name: (file, text, what replaces it). The text occurs exactly once in the file.
MISTAKES = {
    "matching: a longer match is not taken": (ENGINE, "if (len > best_len) {", "if (len > best_len + 1) {"),
    "matching: chain cut short": (ENGINE, "> limit && --chain_length != 0);", "> limit && --chain_length > 1);"),
    "matching: maximum distance one more": (ENGINE,
        "int limit = strstart > MAX_DIST ? strstart - MAX_DIST : 0;",
        "int limit = strstart > MAX_DIST + 1 ? strstart - MAX_DIST - 1 : 0;"),
    "lazy: an equal match displaces the previous one": (ENGINE,
        "match_length <= prev_length) {", "match_length < prev_length) {"),
    "lazy: distant short matches kept": (ENGINE, "TOO_FAR = 4096;", "TOO_FAR = 8192;"),
    "lazy: filtered strategy ignored": (ENGINE, "(strategy == Z_FILTERED\n", "(strategy == -7\n"),
    "fast: long matches inserted": (ENGINE,
        "if (match_length <= max_lazy_match && lookahead", "if (match_length <= 258 && lookahead"),
    "window: match start not moved": (ENGINE, "match_start -= w_size;\n", "\n"),
    "window: hash heads not moved": (ENGINE,
        "head[n] = (char) (m >= w_size ? m - w_size : 0);", "head[n] = (char) (m >= w_size ? m - w_size : m);"),
    "hash: shift": (ENGINE, "return (h << hash_shift ^", "return (h << (hash_shift + 1) ^"),
    "hash: chain not linked": (ENGINE,
        "int match_head = prev[str & w_mask] = head[ins_h];", "int match_head = head[ins_h];"),
    "stored: block limit": (ENGINE, "MAX_STORED = 65535;", "MAX_STORED = 65534;"),
    "stored: owed slide forgotten": (ENGINE, "if (matches == 1) {\n                    slide_hash();",
        "if (matches == 1) {\n                    CLEAR_HASH();"),
    "after a direct copy: history from one byte later, long": (ENGINE,
        "fromInput(nextIn - w_size, window, 0, w_size);", "fromInput(nextIn - w_size + 1, window, 0, w_size - 1);"),
    "after a direct copy: history from one byte later, short": (ENGINE,
        "fromInput(nextIn - used, window, strstart, used);",
        "fromInput(nextIn - used + 1, window, strstart, used - 1);"),
    "after a direct copy: last byte left out": (ENGINE,
        "fromInput(nextIn - used, window, strstart, used);", "fromInput(nextIn - used, window, strstart, used - 1);"),
    "after a direct copy: one string not indexed": (ENGINE,
        "insert += Math.min(used, w_size - insert);", "insert += Math.min(used - 1, w_size - insert);"),
    "after a direct copy: slide not counted": (ENGINE, "matches++;      // a pending slide_hash", ""),
    "after a direct copy: window not moved": (ENGINE,
        "System.arraycopy(window, w_size, window, 0, strstart);\n                    if (matches < 2) {\n"
        "                        matches++;      //",
        "if (matches < 2) {\n                        matches++;      //"),
    "after a direct copy: oldest part of a long history kept": (ENGINE,
        "fromInput(nextIn - w_size, window, 0, w_size);", "fromInput(nextIn - used, window, 0, w_size);"),
    "block type: stored one byte later": (TREES, "stored_len + 4 <= opt_lenb", "stored_len + 5 <= opt_lenb"),
    "block type: static never written": (TREES, "(static_lenb == opt_lenb) {", "(static_lenb == -1) {"),
    "block size: one symbol more": (TREES, "(LIT_BUFSIZE - 1) * 3;", "LIT_BUFSIZE * 3 - 3 - 3;"),
    "trees: tie broken the other way": (TREES,
        "(depth[n] & 0xff) <= (depth[m] & 0xff)", "(depth[n] & 0xff) < (depth[m] & 0xff)"),
    "trees: length limit not repaired": (TREES, "overflow -= 2;", "overflow -= 4;"),
    "trees: run of equal lengths": (TREES,
        "send_bits(count - 3, 2);", "send_bits(count - 2, 2);"),
    "trees: distance code table": (TREES, "dist_code[256 + (dist >>> 7)]", "dist_code[256 + (dist >>> 8)]"),
    "bit order: codes not reversed": (TREES,
        "code[n] = (char) bi_reverse(next_code[length]++, length);", "code[n] = (char) next_code[length]++;"),
    "bit order: bytes of a short": (TREES,
        "put_byte(w);\n        put_byte(w >>> 8);", "put_byte(w >>> 8);\n        put_byte(w);"),
    "flush: full keeps the history": (ENGINE, "CLEAR_HASH();       // forget history", ""),
    "flush: sync writes no marker": (ENGINE,
        "_tr_stored_block(null, 0, 0, 0);\n                    if", "\n                    if"),
    "flush: repeated flush writes again": (ENGINE, "RANK(flush) <= RANK(old_flush)", "RANK(flush) < RANK(old_flush)"),
    "dictionary: head of a long one kept": (ENGINE, "start += dictLength - w_size;", ""),
    "dictionary: no preset flag": (ENGINE, "header |= PRESET_DICT;", ""),
    "checksum: dictionary's left out": (ENGINE, "checksum(pending_buf, pending, len);", ""),
    "header: level flags": (ENGINE, "} else if (level == 6) {", "} else if (level == 7) {"),
    "trailer: halves swapped": (ENGINE,
        "putShortMSB(adler >>> 16);\n        putShortMSB(adler & 0xffff);\n        flush_pending();",
        "putShortMSB(adler & 0xffff);\n        putShortMSB(adler >>> 16);\n        flush_pending();"),
    "params: applied without flushing": (ENGINE,
        "&& last_flush != -2) {", "&& last_flush == -7) {"),
    "adapter: a refused change is dropped": (DEFLATER, "settingsChanged = result != Deflate.Z_OK;", "settingsChanged = false;"),
    "adapter: finish forgotten after reset": (DEFLATER, "finishing = false;\n", "\n"),
    "adapter: buffer input not advanced": (DEFLATER, "from.position(from.position() + consumed);", ""),
    "gzip: length of the input": (GZIP, ".putInt((int) def.getBytesRead());", ".putInt((int) def.getBytesWritten());"),
    "gzip: trailer past the buffer": (GZIP, "count <= buf.length - TRAILER", "count < buf.length - TRAILER"),
    "stream: sync flush in a small buffer": (STREAM, "buf.length > 6 ? buf", "buf.length > 5 ? buf"),
    "stream: write goes on after a failed finish": (STREAM, "def.finished() || def.closedToStreams()", "def.finished()"),
    "stream: finish spins on input it cannot use": (STREAM, "if (def.holdsDeadInput()) {", "if (def.finished()) {"),
    "stream: own compressor left open": (STREAM, "finally {\n                endOwnDeflater();", "finally {"),
    "input stream: spins on input it cannot use": (INPUT, "made == 0 && def.holdsDeadInput()", "made < 0"),
    "input stream: output made is lost with the refusal": (INPUT, "if (count == 0) {\n                    throw", "if (count >= 0) {\n                    throw"),
    "input stream: end of source ignored": (INPUT, "if (count < 0) {", "if (count < -1) {"),
    "input stream: available after the end": (INPUT, "return sawEnd ? 0 : 1;", "return def.finished() ? 0 : 1;"),
    "input stream: skip stops early": (INPUT, "skipped += count;", "skipped += count;\n            break;"),
    "stream: input left by a failed write is replaced": (STREAM, "if (len == 0 || def.finished()) {", "if (def.finished()) {"),
    "inflating: dictionary not reported": (INFLATING, "if (inf.needsDictionary()) {", "if (inf.needsDictionary() && given) {"),
    "inflating: input left by a failed write is dropped": (INFLATING, "if (inf.needsInput()) {", "if (!given) {"),
    "inflating: new bytes are dropped after what was left": (INFLATING, "!inf.finished() && !given", "false"),
    "inflating: bytes past the end are given again": (INFLATING, "!inf.finished() && !given", "!given"),
    "inflating: one piece of output for each write": (INFLATING, "for (var count = inflate(); count > 0; count = inflate()) {", "for (var count = inflate(); count > 0; count = 0) {"),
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
    assert output and "test result: ok." in output, \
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
