"""Compares StreamOrderMatrix on the JVM and compiled, and counts the lines that differ by cause.

usage: stream_order_matrix.py JVM_OUTPUT NATIVE_OUTPUT [NATIVE_OUTPUT...]

A line is terminal.source.stage.stage.stage.stage result |log. The numbers are the cases of
StreamOrderMatrix.end, source and stage. A line can have more than one cause in it, so the causes
are tried in the order below and each line counts once.
"""
import collections, pathlib, re, sys

PULLS = {5, 6, 7, 9, 10}  # terminals that read through iterator() or spliterator()


def cause(desc, jvm, native):
    terminal, source, *stages = desc.split(".")
    terminal, source = int(terminal), int(source)
    codes = [[int(n) for n in stage.split("-")] for stage in stages]
    top = [c[0] for c in codes]
    # ints and longs case 8 are concat, as top cases 19 and 20 are
    if {19, 20} & set(top) or any(c[0] in (16, 17) and 8 in c[1:] for c in codes):
        return "concat"
    rejecting = r"(F\d+)(true|false)"
    if jvm != native and re.sub(rejecting, r"\1", jvm) == re.sub(rejecting, r"\1", native):
        return "isRejecting"
    sorts = sum(c[0] in (8, 9, 10, 21) for c in codes) + sum(0 in c[1:] for c in codes if c[0] in (16, 17, 18))
    sorts += source == 3
    inits = r"I\d+ "
    if sorts and re.sub(inits, "", jvm) == re.sub(inits, "", native):
        return "gatherer made later below sorted"
    if {14, 15} & set(top) and re.sub(r" [+-] ", " ", jvm) == re.sub(r" [+-] ", " ", native):
        return "what push returns"
    if (sorts or source in (1, 2, 3)) and sorted(jvm.split()) == sorted(native.split()):
        return "same events in another order, sorted input"
    if terminal in (6, 8):
        return "forEachRemaining"
    if {14, 15} & set(top) and terminal in PULLS:
        return "finisher timing"
    return "OTHER"


jvm = pathlib.Path(sys.argv[1]).read_text().splitlines()
for name in sys.argv[2:]:
    native = pathlib.Path(name).read_text().splitlines()
    pairs = list(zip(jvm, native, strict=True))
    differing = [(a, b) for a, b in pairs if a != b]
    results = sum(a.split("|")[0] != b.split("|")[0] for a, b in differing)
    print(f"{name}: {len(pairs)} lines, {len(differing)} differ, {results} in the result")
    counts, shown = collections.Counter(), collections.defaultdict(list)
    for a, b in differing:
        desc = a.split(" ", 1)[0]
        kind = cause(desc, a.partition("|")[2], b.partition("|")[2])
        counts[kind] += 1
        shown[kind].append((a, b))
    for kind, n in counts.most_common():
        print(f"  {kind}: {n}")
        for a, b in sorted(shown[kind], key=lambda p: len(p[0]) + len(p[1]))[:3]:
            print(f"    jvm    {a}\n    native {b}")
