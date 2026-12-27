#!/usr/bin/env python3
"""Generates the runtime's Unicode character tables from the Unicode Character Database.

  scripts/unicode_tables.py            write crates/brolga-rt/src/unicode_tables.rs and
                                       jstdlib/brolga/internal/{NormalizationData,IdnData}.java
  scripts/unicode_tables.py --check    confirm the committed files match what this script writes

The UCD files are read from the data cache, where scripts/data_fetch.py puts them and where their
hashes are pinned (scripts/upstream.py). No network is used.
The version is the one OpenJDK 25 implements: a probe on the real JVM finds U+1CC00 (new in
16.0) defined and no 17.0 code point defined. The UCD is under the Unicode License v3
(https://www.unicode.org/license.txt), which permits redistribution of derived data.

IdnData.java holds the tables of RFC 3454 that Nameprep (RFC 3491) reads. They are of Unicode 3.2,
whose data is in Python's `stringprep` module and `unicodedata.ucd_3_2_0`, not in the data cache.

Each code point maps to a record of the properties `java.lang.Character` reports. Records
are deduplicated and found through a two-stage index on the code point's high bits.
"""

import stringprep
import sys
import unicodedata
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import tables  # noqa: E402
import upstream  # noqa: E402

OUTPUT = tables.ROOT / "crates" / "brolga-rt" / "src" / "unicode_tables.rs"
NORMALIZATION_OUTPUT = tables.ROOT / "jstdlib" / "brolga" / "internal" / "NormalizationData.java"
IDN_OUTPUT = tables.ROOT / "jstdlib" / "brolga" / "internal" / "IdnData.java"
WHAT = ("scripts/unicode_tables.py", "Unicode tables")
INPUTS = tuple(upstream.UCD.values())
MAX_CODE_POINT = 0x10FFFF

# `Character.getType` values, from the constants in the `Character` API documentation.
CATEGORIES = {
    "Cn": 0, "Lu": 1, "Ll": 2, "Lt": 3, "Lm": 4, "Lo": 5, "Mn": 6, "Me": 7, "Mc": 8, "Nd": 9,
    "Nl": 10, "No": 11, "Zs": 12, "Zl": 13, "Zp": 14, "Cc": 15, "Cf": 16, "Co": 18, "Cs": 19,
    "Pd": 20, "Ps": 21, "Pe": 22, "Pc": 23, "Po": 24, "Sm": 25, "Sc": 26, "Sk": 27, "So": 28,
    "Pi": 29, "Pf": 30,
}

# `Character.getDirectionality` values; unassigned code points report -1 (`DIRECTIONALITY_UNDEFINED`).
BIDI = {
    "L": 0, "R": 1, "AL": 2, "EN": 3, "ES": 4, "ET": 5, "AN": 6, "CS": 7, "NSM": 8, "BN": 9,
    "B": 10, "S": 11, "WS": 12, "ON": 13, "LRE": 14, "LRO": 15, "RLE": 16, "RLO": 17, "PDF": 18,
    "LRI": 19, "RLI": 20, "FSI": 21, "PDI": 22,
}

# Record flag bits, in the order the Rust `flag` constants list them.
FLAGS = [
    "MIRRORED", "UPPERCASE", "LOWERCASE", "ALPHABETIC", "IDEOGRAPHIC", "OTHER_ID_START",
    "OTHER_ID_CONTINUE", "EMOJI", "EMOJI_PRESENTATION", "EMOJI_MODIFIER", "EMOJI_MODIFIER_BASE",
    "EMOJI_COMPONENT", "EXTENDED_PICTOGRAPHIC", "CASED", "CASE_IGNORABLE",
    "CANONICAL_DECOMPOSITION",
]
FLAG_BIT = {name: 1 << i for i, name in enumerate(FLAGS)}

# The code points that CompositionExclusions.txt lists, which canonical composition (UAX #15)
# never produces. The other excluded ones follow from UnicodeData.txt.
COMPOSITION_EXCLUSIONS = (
    "0958..095F 09DC..09DD 09DF 0A33 0A36 0A59..0A5B 0A5E 0B5C..0B5D 0F43 0F4D 0F52 0F57 0F5C "
    "0F69 0F76 0F78 0F93 0F9D 0FA2 0FA7 0FAC 0FB9 2ADC FB1D FB1F FB2A..FB36 FB38..FB3C FB3E "
    "FB40..FB41 FB43..FB44 FB46..FB4E 1D15E..1D164 1D1BB..1D1C0"
)

# Binary properties read from the property files, with the flag each sets.
PROPERTY_FLAGS = {
    "PropList.txt": {
        "Other_Uppercase": "UPPERCASE", "Other_Lowercase": "LOWERCASE",
        "Ideographic": "IDEOGRAPHIC", "Other_ID_Start": "OTHER_ID_START",
        "Other_ID_Continue": "OTHER_ID_CONTINUE",
    },
    "DerivedCoreProperties.txt": {
        "Alphabetic": "ALPHABETIC", "Cased": "CASED", "Case_Ignorable": "CASE_IGNORABLE",
    },
    "emoji/emoji-data.txt": {
        "Emoji": "EMOJI", "Emoji_Presentation": "EMOJI_PRESENTATION",
        "Emoji_Modifier": "EMOJI_MODIFIER", "Emoji_Modifier_Base": "EMOJI_MODIFIER_BASE",
        "Emoji_Component": "EMOJI_COMPONENT", "Extended_Pictographic": "EXTENDED_PICTOGRAPHIC",
    },
}

# Blocks whose `Character.UnicodeBlock` constant keeps an earlier Unicode name, as that class's
# API documentation lists them. The earlier name is accepted too.
BLOCK_CONSTANT_RENAMES = {
    "Greek and Coptic": "GREEK",
    "Cyrillic Supplement": "CYRILLIC_SUPPLEMENTARY",
    "Combining Diacritical Marks for Symbols": "COMBINING_MARKS_FOR_SYMBOLS",
}

NO_NUMERIC = -1
NON_INTEGER_NUMERIC = -2
I32_MAX = 2**31 - 1


def data_lines(name):
    for line in upstream.UCD[name].bytes().decode("utf-8").splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            yield [field.strip() for field in line.split(";")]


def code_range(text):
    if ".." in text:
        lo, hi = text.split("..")
        return range(int(lo, 16), int(hi, 16) + 1)
    return range(int(text, 16), int(text, 16) + 1)


def numeric_value(text):
    if not text:
        return NO_NUMERIC
    if "/" in text:
        return NON_INTEGER_NUMERIC
    value = int(text)
    return value if 0 <= value <= I32_MAX else NON_INTEGER_NUMERIC


def build_records():
    """Per code point: (category, bidi, flags, lower, upper, title, numeric)."""
    n = MAX_CODE_POINT + 1
    category = [0] * n
    bidi = [-1] * n
    flags = [0] * n
    lower = list(range(n))
    upper = list(range(n))
    title = list(range(n))
    numeric = [NO_NUMERIC] * n

    range_start = None
    for f in data_lines("UnicodeData.txt"):
        cp = int(f[0], 16)
        name = f[1]
        if name.endswith(", Last>"):
            span = range(range_start, cp + 1)
        else:
            span = range(cp, cp + 1)
            if name.endswith(", First>"):
                range_start = cp
                continue
        for c in span:
            category[c] = CATEGORIES[f[2]]
            bidi[c] = BIDI[f[4]]
            if f[9] == "Y":
                flags[c] |= FLAG_BIT["MIRRORED"]
            numeric[c] = numeric_value(f[8])
            if f[12]:
                upper[c] = int(f[12], 16)
            if f[13]:
                lower[c] = int(f[13], 16)
            title[c] = int(f[14], 16) if f[14] else upper[c]
            if f[5] and not f[5].startswith("<"):
                flags[c] |= FLAG_BIT["CANONICAL_DECOMPOSITION"]
            if f[2] == "Lu":
                flags[c] |= FLAG_BIT["UPPERCASE"]
            elif f[2] == "Ll":
                flags[c] |= FLAG_BIT["LOWERCASE"]

    for file, props in PROPERTY_FLAGS.items():
        for f in data_lines(file):
            flag = props.get(f[1])
            if flag:
                for c in code_range(f[0]):
                    flags[c] |= FLAG_BIT[flag]

    # Hangul syllables decompose by algorithm, so UnicodeData lists no decomposition for them.
    for c in range(0xAC00, 0xD7A4):
        flags[c] |= FLAG_BIT["CANONICAL_DECOMPOSITION"]

    # The Latin letters and their fullwidth forms count 10 through 35 in `getNumericValue`.
    for start in (0x41, 0x61, 0xFF21, 0xFF41):
        for i in range(26):
            numeric[start + i] = 10 + i

    return [
        (category[c], bidi[c], flags[c], lower[c] - c, upper[c] - c, title[c] - c, numeric[c])
        for c in range(n)
    ]


def two_stage(values, shift):
    """Splits `values` into blocks of 2^shift, deduplicates them, and returns (index, blocks)."""
    size = 1 << shift
    block_ids = {}
    blocks = []
    index = []
    for start in range(0, len(values), size):
        block = tuple(values[start:start + size])
        if block not in block_ids:
            block_ids[block] = len(blocks)
            blocks.append(block)
        index.append(block_ids[block])
    return index, blocks


def build_special_casing():
    """Unconditional full mappings that differ from the simple ones, plus Final_Sigma."""
    lower, upper = [], []
    for f in data_lines("SpecialCasing.txt"):
        cp = int(f[0], 16)
        conditions = f[4] if len(f) > 4 else ""
        if conditions:
            continue
        lo = [int(x, 16) for x in f[1].split()]
        up = [int(x, 16) for x in f[3].split()]
        if lo != [cp]:
            lower.append((cp, lo))
        if up != [cp]:
            upper.append((cp, up))
    return sorted(lower), sorted(upper)


def build_scripts():
    """Script ranges as (start, script) over the whole code space, and (NAME, script) pairs.

    The scripts are the `Character.UnicodeScript` constants: every value Scripts.txt assigns,
    plus Unknown for the code points it leaves out. Each is named by its long name and its
    ISO 15924 code from PropertyValueAliases.txt, compared without case."""
    aliases = {}
    for f in data_lines("PropertyValueAliases.txt"):
        if f[0] == "sc":
            aliases[f[2]] = f[1]
    script_of = ["Unknown"] * (MAX_CODE_POINT + 1)
    for f in data_lines("Scripts.txt"):
        for c in code_range(f[0]):
            script_of[c] = f[1]
    scripts = sorted(set(script_of))
    ids = {name: i for i, name in enumerate(scripts)}
    ranges = []
    for c, name in enumerate(script_of):
        if not ranges or ranges[-1][1] != ids[name]:
            ranges.append((c, ids[name]))
    names = sorted({(n.upper(), ids[s]) for s in scripts for n in (s, aliases[s])})
    assert len({n for n, _ in names}) == len(names), "script names must be unique"
    return scripts, ranges, names


def build_blocks():
    """Block ranges as (first, last) in code point order, and (NAME, block) pairs.

    `Character.UnicodeBlock.forName` accepts, without case, the Unicode name, that name without
    spaces, and the constant's identifier. A constant that keeps an earlier name also accepts
    that name with spaces and without."""
    ranges = []
    names = set()
    for f in data_lines("Blocks.txt"):
        r = code_range(f[0])
        block = len(ranges)
        ranges.append((r.start, r.stop - 1))
        name = f[1]
        derived = name.upper().replace(" ", "_").replace("-", "_")
        constant = BLOCK_CONSTANT_RENAMES.get(name, derived)
        forms = {name, name.replace(" ", ""), constant}
        if constant != derived:
            earlier = constant.replace("_", " ")
            forms |= {earlier, earlier.replace(" ", "")}
        names |= {(form.upper(), block) for form in forms}
    names = sorted(names)
    assert len({n for n, _ in names}) == len(names), "block names must be unique"
    return ranges, names


def build_combining_classes():
    """Runs of code points as (start, kind) over the whole code space.

    The special casing rules for Turkish, Azeri and Lithuanian look only at whether a code point
    is a starter (class 0), sits above its base (class 230), or is some other combining mark."""
    kind = [0] * (MAX_CODE_POINT + 1)
    for f in data_lines("UnicodeData.txt"):
        combining_class = int(f[3])
        if combining_class:
            kind[int(f[0], 16)] = 1 if combining_class == 230 else 2
    runs = []
    for c, k in enumerate(kind):
        if not runs or runs[-1][1] != k:
            runs.append((c, k))
    return runs


def java_string(name, code_points):
    """A `String` constant holding `code_points` in UTF-16, written with escapes only."""
    units = []
    for c in code_points:
        if c > 0xFFFF:
            units += [0xD800 + ((c - 0x10000) >> 10), 0xDC00 + ((c - 0x10000) & 0x3FF)]
        else:
            units.append(c)
    # javac reads a Unicode escape before it splits tokens, so a low value, which could be a line
    # break or a quote, is written as an octal escape instead.
    escaped = [f"\\{u:03o}" if u < 0x100 else f"\\u{u:04x}" for u in units]
    lines = ['"' + "".join(escaped[i:i + 14]) + '"' for i in range(0, len(escaped), 14)]
    return f"    static final String {name} =\n            " + "\n            + ".join(lines) + ";"


def build_normalization():
    """NormalizationData.java: the data canonical normalization needs (UAX #15)."""
    decompositions, classes = {}, {}
    for f in data_lines("UnicodeData.txt"):
        cp = int(f[0], 16)
        if int(f[3]):
            classes[cp] = int(f[3])
        if f[5] and not f[5].startswith("<"):
            decompositions[cp] = [int(x, 16) for x in f[5].split()]
    excluded = {c for part in COMPOSITION_EXCLUSIONS.split() for c in code_range(part)}
    # Singletons and decompositions that start with a non-starter are never composed either.
    compositions = sorted(
        (d[0], d[1], cp) for cp, d in decompositions.items()
        if len(d) == 2 and cp not in excluded and cp not in classes and d[0] not in classes)
    runs = []
    for cp, value in sorted(classes.items()):
        if runs and runs[-1][1] == cp - 1 and runs[-1][2] == value:
            runs[-1][1] = cp
        else:
            runs.append([cp, cp, value])
    out = [
        f"// Generated by scripts/unicode_tables.py from the Unicode Character Database {upstream.UCD_VERSION}.",
        "// Do not edit. The UCD is under the Unicode License v3: https://www.unicode.org/license.txt",
        "",
        "package brolga.internal;",
        "",
        "/** The canonical decompositions, compositions and combining classes {@link Normalization} reads. */",
        "final class NormalizationData {",
        "    private NormalizationData() {",
        "    }",
        "",
        "    /** By code point: the code point and its mapping's one or two, with 0 for no second. */",
        java_string("DECOMPOSITIONS", [x for cp, d in sorted(decompositions.items())
                                       for x in (cp, d[0], d[1] if len(d) > 1 else 0)]),
        "",
        "    /** By pair: the two code points and the primary composite they make. */",
        java_string("COMPOSITIONS", [x for row in compositions for x in row]),
        "",
        "    /** By code point: runs of one non-zero combining class, as first, last and class. */",
        java_string("COMBINING_CLASSES", [x for run in runs for x in run]),
        "}",
        "",
    ]
    return "\n".join(out).encode("utf-8")


def map_b2(char):
    """RFC 3454 table B.2: case folding that stays folded under Normalization Form KC.

    `stringprep.map_table_b2` lowercases with the running Python's Unicode version, which maps
    letters that Unicode 3.2 has no lowercase for, so only pairs that 3.2 assigns are used."""
    old = unicodedata.ucd_3_2_0

    def fold(c):
        special = stringprep.b3_exceptions.get(ord(c))
        if special is not None:
            return special
        lower = c.lower()
        return lower if all(old.category(x) != "Cn" for x in c + lower) else c

    folded = fold(char)
    first = old.normalize("NFKC", folded)
    second = old.normalize("NFKC", "".join(map(fold, first)))
    return second if first != second else folded


def build_nameprep_mapping():
    """By code point, what Nameprep's mapping and Form KC make of it (table B.1, table B.2 and
    NFKC of Unicode 3.2), where that is not canonically equivalent to the code point. Form C of a
    later version, which the program applies to the result, does the rest: it gives the same for
    every string of characters that 3.2 assigns (Unicode Normalization Stability Policy)."""
    old = unicodedata.ucd_3_2_0
    mapping = {}
    for c in range(MAX_CODE_POINT + 1):
        char = chr(c)
        if stringprep.in_table_b1(char):
            mapping[c] = []
        elif not 0xD800 <= c < 0xE000 and old.category(char) != "Cn":
            mapped = old.normalize("NFKC", map_b2(char))
            if unicodedata.normalize("NFC", mapped) != unicodedata.normalize("NFC", char):
                mapping[c] = [ord(x) for x in mapped]
    return mapping


def mapping_runs(mapping):
    """Splits `mapping` into runs of code points `step` apart that all move by one distance, as
    [first, last, target of first] for steps 1 and 2, and the entries that are not one for one."""
    runs = {1: [], 2: []}
    others = []
    run = None  # [first, last, target, step]
    for c, to in sorted(mapping.items()):
        if len(to) != 1:
            others.append((c, to))
        elif (run and to[0] - c == run[2] - run[0] and c - run[1] in (1, 2)
              and run[3] in (None, c - run[1])):
            run[3] = c - run[1]
            run[1] = c
        else:
            if run:
                runs[run[3] or 1].append(run[:3])
            run = [c, c, to[0], None]
    runs[run[3] or 1].append(run[:3])
    return sorted(runs[1]), sorted(runs[2]), others


def boundaries(predicates):
    """The code points where membership in any of the tables changes, starting outside.

    Surrogates are never looked up (they are rejected first), so each takes the membership of the
    code point before it, which keeps a surrogate value out of the string that holds the list."""
    result = []
    inside = False
    for c in range(MAX_CODE_POINT + 1):
        if 0xD800 <= c < 0xE000:
            continue
        now = any(p(chr(c)) for p in predicates)
        if now != inside:
            result.append(c)
            inside = now
    return result


def build_idn():
    """IdnData.java: the tables of RFC 3454 as Nameprep (RFC 3491) uses them."""
    runs, pairs, others = mapping_runs(build_nameprep_mapping())
    prohibited = [getattr(stringprep, f"in_table_{t}")
                  for t in ("c12", "c22", "c3", "c4", "c6", "c7", "c8", "c9")]
    out = [
        "// Generated by scripts/unicode_tables.py from the Unicode 3.2 data of Python's `stringprep`",
        "// and `unicodedata` modules. Do not edit. The Unicode License v3 covers the data:",
        "// https://www.unicode.org/license.txt",
        "",
        "package brolga.internal;",
        "",
        "/** The tables of RFC 3454 that {@link Nameprep} reads. */",
        "final class IdnData {",
        "    private IdnData() {",
        "    }",
        "",
        "    /** Mapping and Form KC, as runs of first, last and what the first becomes. */",
        java_string("RUNS", [x for run in runs for x in run]),
        "",
        "    /** The same for runs of every other code point. */",
        java_string("ALTERNATE_RUNS", [x for run in pairs for x in run]),
        "",
        "    /** The mappings to none or to several: the code point, their number and them. */",
        java_string("EXPANSIONS", [x for c, to in others for x in (c, len(to), *to)]),
        "",
        "    /** Where each set starts and stops, in turn. Prohibited: tables C.1.2 to C.9 but C.5. */",
        java_string("PROHIBITED", boundaries(prohibited)),
        "",
        "    /** Table A.1. */",
        java_string("UNASSIGNED", boundaries([stringprep.in_table_a1])),
        "",
        "    /** Table D.1. */",
        java_string("RIGHT_TO_LEFT", boundaries([stringprep.in_table_d1])),
        "",
        "    /** Table D.2. */",
        java_string("LEFT_TO_RIGHT", boundaries([stringprep.in_table_d2])),
        "}",
        "",
    ]
    return "\n".join(out).encode("utf-8")


def rust_names(name, pairs):
    lines = [f"pub static {name}: [(&str, u16); {len(pairs)}] = ["]
    lines += [f'    ("{n}", {i}),' for n, i in pairs]
    lines.append("];")
    return "\n".join(lines)


def rust_array(name, ty, items, per_line=16):
    lines = [f"pub static {name}: [{ty}; {len(items)}] = ["]
    for i in range(0, len(items), per_line):
        lines.append("    " + " ".join(f"{x}," for x in items[i:i + per_line]))
    lines.append("];")
    return "\n".join(lines)


def generate():
    per_cp = build_records()
    record_ids = {}
    records = []
    ids = []
    for rec in per_cp:
        if rec not in record_ids:
            record_ids[rec] = len(records)
            records.append(rec)
        ids.append(record_ids[rec])
    assert len(records) < 1 << 16, "record ids must fit in u16"

    best = None
    for shift in range(4, 10):
        index, blocks = two_stage(ids, shift)
        cost = len(index) * 2 + len(blocks) * (1 << shift) * 2
        if best is None or cost < best[0]:
            best = (cost, shift, index, blocks)
    _, shift, index, blocks = best
    assert len(blocks) < 1 << 16, "block ids must fit in u16"
    flat = [x for block in blocks for x in block]
    special_lower, special_upper = build_special_casing()
    scripts, script_ranges, script_names = build_scripts()
    block_ranges, block_names = build_blocks()
    combining = build_combining_classes()

    out = [
        f"// Generated by scripts/unicode_tables.py from the Unicode Character Database {upstream.UCD_VERSION}.",
        "// Do not edit. The UCD is under the Unicode License v3: https://www.unicode.org/license.txt",
        "",
        "use super::unicode::{CharRecord, SpecialCasing};",
        "",
        f"pub const SHIFT: u32 = {shift};",
        "",
        rust_array("STAGE1", "u16", index),
        "",
        rust_array("STAGE2", "u16", flat),
        "",
        f"pub static RECORDS: [CharRecord; {len(records)}] = [",
    ]
    for cat, bidi, flags, lo, up, ti, num in records:
        out.append(
            f"    CharRecord {{ category: {cat}, bidi: {bidi}, flags: {flags:#06x}, "
            f"lower: {lo}, upper: {up}, title: {ti}, numeric: {num} }},"
        )
    out.append("];")
    for name, table in (("SPECIAL_LOWER", special_lower), ("SPECIAL_UPPER", special_upper)):
        out.append("")
        out.append(f"pub static {name}: [SpecialCasing; {len(table)}] = [")
        for cp, mapping in table:
            padded = mapping + [0] * (3 - len(mapping))
            out.append(
                f"    SpecialCasing {{ code_point: {cp:#x}, len: {len(mapping)}, "
                f"mapping: [{', '.join(f'{m:#x}' for m in padded)}] }},"
            )
        out.append("];")
    out += [
        "",
        f"/// Where each run of one script starts; scripts are numbered in this order: {', '.join(scripts)}.",
        rust_array("SCRIPT_STARTS", "u32", [hex(c) for c, _ in script_ranges]),
        "",
        rust_array("SCRIPT_OF_RUN", "u8", [s for _, s in script_ranges], per_line=32),
        "",
        rust_names("SCRIPT_NAMES", script_names),
        "",
        "/// Where each run of one combining class kind starts: 0 for a starter, 1 for class 230, 2 for any other class.",
        rust_array("COMBINING_STARTS", "u32", [hex(c) for c, _ in combining]),
        "",
        rust_array("COMBINING_KIND", "u8", [k for _, k in combining], per_line=32),
        "",
        "/// The first and last code point of each block, in code point order.",
        rust_array("BLOCK_RANGES", "(u32, u32)", [f"({a:#x}, {b:#x})" for a, b in block_ranges], per_line=6),
        "",
        rust_names("BLOCK_NAMES", block_names),
        "",
    ]
    return {OUTPUT: "\n".join(out).encode("utf-8"), NORMALIZATION_OUTPUT: build_normalization(),
            IDN_OUTPUT: build_idn()}


def check():
    return tables.check(generate, WHAT, INPUTS)


if __name__ == "__main__":
    sys.exit(tables.main(__doc__, generate, WHAT, INPUTS))
