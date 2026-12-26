#!/usr/bin/env python3
"""Writes THIRD-PARTY, the licences of every crate built into the compiler and the runtime, and
PROGRAM-NOTICES, the notices that go with a program the compiler builds.

usage: third_party.py --target TRIPLE --runtime LIB --out FILE [--summary FILE]
                      [--programs-out FILE [--include NAME=PATH]...]
       third_party.py selftest

Reads `cargo metadata --locked` for TRIPLE and follows normal and build dependencies of brolgac
and brolga-rt. Build dependencies are included because some of them generate code that ends up
in the compiler (cranelift-codegen-meta, cranelift-isle).

Rust's own library (core, alloc, std, the crates std depends on, and compiler_builtins with
LLVM's compiler-rt) is in the compiler and, through the runtime staticlib LIB, in every compiled
program, but cargo metadata does not list it. Its crates are read from LIB's members (`ar t`),
and their notices come from the toolchain's own record, share/doc/rust/COPYRIGHT-library.html
under `rustc --print sysroot`, or, for a crate missing there, from the whole toolchain's record,
share/doc/rust/COPYRIGHT.html. Licence texts come from share/doc/rust/licenses. The archive does
not say which version of a crate it holds, so every version a record lists is given. The
toolchain version is recorded. A missing record or licence text, or a member of LIB that is
neither one of Rust's in-tree crates nor in a record, fails the run.

Each crate's licence expression is parsed as SPDX ("/" is the old spelling of OR). Where it
offers a choice, MIT is taken, then Apache-2.0; a choice offering neither, or any licence or
exception not listed below, fails the run. The text of each licence taken, and every NOTICE
file, is copied from the crate's own source. A crate where the text cannot be found is listed
in the summary and in THIRD-PARTY, and the run still succeeds: that list is for review.

--programs-out writes the --include files, then the crates linked into programs, which are the
runtime and its normal dependencies, then Rust's library. Such a crate with no licence text of
its own fails the run, because a text borrowed from another crate names the wrong owner. So does
a copyright holder that such a crate's Rust sources name and the notices do not.

Exit status 1 on any crate that cannot be classified."""
import argparse, hashlib, html, json, os, pathlib, re, subprocess, sys, tempfile

ROOTS = ("brolgac", "brolga-rt")
LICENCES = {"MIT", "Apache-2.0", "Zlib", "Unlicense", "BSD-2-Clause", "0BSD", "CC0-1.0", "MIT-0",
            "Unicode-3.0"}
EXCEPTIONS = {"LLVM-exception"}
PREFERENCE = ("MIT", "Apache-2.0")
LICENCE_FILE = re.compile(r"^(licen[cs]e|copying|copyright|unlicense)", re.I)
NOTICE_FILE = re.compile(r"^notice", re.I)
ROOT = pathlib.Path(__file__).resolve().parent.parent
# Crates of Rust's own library tree, covered by the record's in-tree section.
RUST_IN_TREE = {"core", "alloc", "std", "panic_unwind", "panic_abort", "unwind", "std_detect",
                "rustc_std_workspace_core", "rustc_std_workspace_alloc", "rustc_std_workspace_std",
                "compiler_builtins", "proc_macro", "test", "sysroot"}
RUST_RECORD = "share/doc/rust/COPYRIGHT-library.html"
# The record for the whole toolchain. A dependency of std that is missing from RUST_RECORD
# (addr2line in 1.101.0) is taken from here.
RUST_FULL_RECORD = "share/doc/rust/COPYRIGHT.html"
RUST_LICENCES = "share/doc/rust/licenses"
SPDX_WORDS = {"OR", "AND", "WITH"}
# A copyright line of a source file, capturing the holder's name and what follows it on the line.
COPYRIGHT_LINE = re.compile(r"Copyright\s+(?:(?:\([cC]\)|©)\s+)?\d{4}(?:\s*[-,]\s*\d{4})*\s+"
                            r"(?:by\s+)?([^<,\n]+)")


class Unclassified(Exception):
    pass


def tokens(expr):
    return re.findall(r"\(|\)|[A-Za-z0-9.+\-]+", expr.replace("/", " OR "))


def parse(expr):
    """SPDX expression -> tree: ("or"|"and", [children]) or ("id", "Apache-2.0 WITH x")."""
    toks = tokens(expr)
    pos = 0

    def peek():
        return toks[pos] if pos < len(toks) else None

    def take():
        nonlocal pos
        if pos == len(toks):
            raise Unclassified(f"{expr!r} ends early")
        pos += 1
        return toks[pos - 1]

    def primary():
        if peek() == "(":
            take()
            node = disjunction()
            if take() != ")":
                raise Unclassified(f"unbalanced parentheses in {expr!r}")
            return node
        lid = take()
        if lid not in LICENCES:
            raise Unclassified(f"licence {lid!r} in {expr!r} is not one this script knows")
        if peek() == "WITH":
            take()
            exc = take()
            if exc not in EXCEPTIONS:
                raise Unclassified(f"exception {exc!r} in {expr!r} is not one this script knows")
            return ("id", f"{lid} WITH {exc}")
        return ("id", lid)

    def conjunction():
        nodes = [primary()]
        while peek() == "AND":
            take()
            nodes.append(primary())
        return nodes[0] if len(nodes) == 1 else ("and", nodes)

    def disjunction():
        nodes = [conjunction()]
        while peek() == "OR":
            take()
            nodes.append(conjunction())
        return nodes[0] if len(nodes) == 1 else ("or", nodes)

    node = disjunction()
    if pos != len(toks):
        raise Unclassified(f"cannot parse {expr!r}")
    return node


def choose(node, expr):
    """The licences taken: a list of ids, all of which apply."""
    kind, value = node
    if kind == "id":
        return [value]
    if kind == "and":
        return [lid for child in value for lid in choose(child, expr)]
    for wanted in PREFERENCE:
        for child in value:
            if child == ("id", wanted):
                return [wanted]
    raise Unclassified(f"{expr!r} offers neither {' nor '.join(PREFERENCE)}")


def matches(lid, name, text):
    """Whether a licence file of the crate holds the text of licence `lid`."""
    low = name.lower()
    if lid == "MIT":
        return re.search(r"(^|[-_.])mit([-_.]|$)", low) is not None or (
            "apache" not in low and "Permission is hereby granted, free of charge" in text)
    if lid.startswith("Apache-2.0"):
        ok = "apache" in low or ("Apache License" in text and "Version 2.0" in text)
        return ok and ("LLVM Exception" in text if lid.endswith("LLVM-exception") else True)
    if lid == "Zlib":
        return "provided 'as-is'" in text
    if lid == "Unicode-3.0":
        return "unicode" in low or "UNICODE LICENSE V3" in text
    raise AssertionError(f"no text rule for {lid}")


class Missing(Exception):
    pass


def archive_crates(members):
    """Crate names of a Rust staticlib's members. compiler-rt's C objects belong to
    compiler_builtins."""
    crates = set()
    for name in members:
        if name.startswith("__.SYMDEF"):
            continue
        rust = re.match(r"^([A-Za-z0-9_]+)-[0-9a-f]{16}\.", name)
        if rust:
            crates.add(rust.group(1))
        elif re.match(r"^[0-9a-f]{16}-", name):
            crates.add("compiler_builtins")
        else:
            raise Missing(f"runtime member {name!r} belongs to no crate this script recognizes")
    return crates


def text_of(fragment):
    """An HTML fragment as plain text: tags dropped, blank lines removed."""
    broken = re.sub(r"<(?:/p|/h\d|/li|/div|br|/summary|/pre)\b[^>]*>", "\n", fragment)
    plain = html.unescape(re.sub(r"<[^>]+>", "", broken))
    return "\n".join(line.rstrip() for line in plain.splitlines() if line.strip())


def read_record(page):
    """The toolchain record: (in-tree text, {crate: [(name-version, licence, [(file, text)])]})."""
    start = page.find('<h2 id="in-tree-files">')
    split = page.find('<h2 id="out-of-tree-dependencies">')
    if start < 0 or split < 0:
        raise Missing("the toolchain record has no in-tree or out-of-tree section")
    in_tree = text_of(page[start:split])
    crates = {}
    for block in page[split:].split("<h3>")[1:]:
        title = html.unescape(block[:block.index("</h3>")]).replace("\N{PACKAGE}", "").strip()
        named = re.match(r"^(.+?)-(\d+\.\d+\.\d+\S*)$", title)
        licence = re.search(r"<b>License:</b>\s*(.*?)</p>", block, re.S)
        if not named or not licence:
            raise Missing(f"cannot read the record's entry {title!r}")
        notices = [(html.unescape(f), html.unescape(t).strip("\n"))
                   for f, t in re.findall(r"<summary><code>(.*?)</code></summary>\s*<pre>(.*?)</pre>",
                                          block, re.S)]
        crates.setdefault(named.group(1).replace("-", "_"), []).append(
            (title, html.unescape(licence.group(1)).strip(), notices))
    return in_tree, crates


def licence_ids(text):
    """SPDX licence and exception ids named on the `License:` lines of `text`."""
    ids = set()
    for line in re.findall(r"License:\s*(.*)", text):
        ids.update(t for t in re.findall(r"[A-Za-z0-9.+\-]+", line) if t not in SPDX_WORDS)
    return ids


def rust_library(runtime):
    """The Rust library section: toolchain, in-tree text, out-of-tree entries, licence texts."""
    rustc = lambda *a: subprocess.run(["rustc", *a], cwd=ROOT, check=True, capture_output=True,
                                      text=True).stdout.strip()
    toolchain = rustc("-V")
    sysroot = pathlib.Path(rustc("--print", "sysroot"))
    for name in (RUST_RECORD, RUST_FULL_RECORD):
        if not (sysroot / name).is_file():
            raise Missing(f"{toolchain} has no {name} in its sysroot")
    in_tree, library_crates = read_record((sysroot / RUST_RECORD).read_text())
    _, full_crates = read_record((sysroot / RUST_FULL_RECORD).read_text())
    from_full = sorted(c for c in full_crates if c not in library_crates)
    record_crates = {**{c: full_crates[c] for c in from_full}, **library_crates}
    members = subprocess.run(["ar", "t", str(runtime)], check=True, capture_output=True,
                             text=True).stdout.split()
    linked = archive_crates(members)
    unknown = sorted(c for c in linked if c not in RUST_IN_TREE and c not in record_crates
                     and c not in ("brolga_rt", "libc", "libm"))
    if unknown:
        raise Missing(f"runtime crates in neither Rust's tree nor the toolchain record: {', '.join(unknown)}")
    out_of_tree = [entry for c in sorted(linked) if c not in RUST_IN_TREE and c in record_crates
                   and c not in ("libc", "libm") for entry in record_crates[c]]
    ids = licence_ids(in_tree)
    for _, licence, notices in out_of_tree:
        if not notices:
            ids.update(licence_ids(f"License: {licence}"))
    texts = []
    for lid in sorted(ids):
        path = sysroot / RUST_LICENCES / f"{lid}.txt"
        if not path.is_file():
            raise Missing(f"{toolchain} has no {RUST_LICENCES}/{lid}.txt, which its record names")
        texts.append((f"{lid}.txt", path.read_text()))
    taken_from_full = sorted({c for c in linked if c in from_full and c not in RUST_IN_TREE
                              and c not in ("libc", "libm")})
    return {"toolchain": toolchain, "in_tree_crates": sorted(c for c in linked if c in RUST_IN_TREE),
            "from_full_record": taken_from_full,
            "in_tree": in_tree, "out_of_tree": out_of_tree, "licences": texts}


def unnamed_holders(sources, notices):
    """The copyright holders that the `sources` texts name and `notices` does not."""
    # The name ends at a sentence's period, which an initial's is not, or at "All rights".
    holders = {re.split(r"(?<=[a-z]{2})\.\s|\s+All [Rr]ights", h)[0].rstrip(" .*/")
               for text in sources for h in COPYRIGHT_LINE.findall(text)}
    return sorted(h for h in holders if h not in notices)


def selftest():
    lines = ["// Copyright (C) 1993 by Sun Microsystems, Inc.", " * Copyright 2004 Sun Microsystems, Inc.",
             "// Copyright (c) 2005 David Schultz <d@x>", " * Copyright (c) 2021-2022 A. N. Other",
             "// must retain the above copyright notice",
             "// Copyright 2018 The Rust Project Developers. See the COPYRIGHT"]
    assert unnamed_holders(lines, "") == ["A. N. Other", "David Schultz", "Sun Microsystems",
                                          "The Rust Project Developers"]
    assert unnamed_holders(["/* Copyright © 2021 Ann Other. All rights reserved. */"], "A") == ["Ann Other"]
    assert unnamed_holders(lines[:3], "Sun Microsystems, David Schultz") == []
    cases = {
        "MIT OR Apache-2.0": ["MIT"],
        "Apache-2.0 / MIT": ["MIT"],
        "MIT/Apache-2.0": ["MIT"],
        "Apache-2.0 WITH LLVM-exception": ["Apache-2.0 WITH LLVM-exception"],
        "Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT": ["MIT"],
        "CC0-1.0 OR MIT-0 OR Apache-2.0": ["Apache-2.0"],
        "(MIT OR Apache-2.0) AND Unicode-3.0": ["MIT", "Unicode-3.0"],
        "Zlib": ["Zlib"],
    }
    for expr, chosen in cases.items():
        got = choose(parse(expr), expr)
        assert got == chosen, (expr, got)
    for bad in ["GPL-2.0", "MIT OR GPL-3.0", "Apache-2.0 WITH Classpath-exception-2.0",
                "Zlib OR BSD-2-Clause", "(MIT OR Apache-2.0", "MIT Apache-2.0", ""]:
        try:
            choose(parse(bad), bad)
        except Unclassified:
            continue
        raise AssertionError(f"{bad!r} was classified")
    assert matches("MIT", "LICENSE-MIT", "")
    assert not matches("MIT", "LICENSE-APACHE", "Permission is hereby granted, free of charge")
    assert matches("Apache-2.0 WITH LLVM-exception", "LICENSE", "Apache License\nVersion 2.0\nLLVM Exceptions")
    assert not matches("Apache-2.0 WITH LLVM-exception", "LICENSE-APACHE", "Apache License Version 2.0")
    assert archive_crates(["std-0123456789abcdef.std.a1-cgu.0.rcgu.o", "0123456789abcdef-udivti3.o",
                           "__.SYMDEF SORTED", "gimli-0123456789abcdef.gimli.b2-cgu.0.rcgu.o"]) \
        == {"std", "compiler_builtins", "gimli"}
    try:
        archive_crates(["stray.o"])
        raise AssertionError("an unrecognized member was accepted")
    except Missing:
        pass
    page = ('<h2 id="in-tree-files">In-tree files</h2><p>License: Apache-2.0 OR MIT</p>'
            '<p>License: Apache-2.0 WITH LLVM-exception AND (Apache-2.0 OR MIT)</p>'
            '<h2 id="out-of-tree-dependencies">Out</h2>'
            '<h3>\N{PACKAGE} rustc-demangle-0.1.27</h3><p><b>License:</b> MIT/Apache-2.0</p>'
            '<details><summary><code>LICENSE-MIT</code></summary><pre>\nCopyright &#34;x&#34;\n</pre></details>')
    in_tree, crates = read_record(page)
    assert licence_ids(in_tree) == {"Apache-2.0", "MIT", "LLVM-exception"}, licence_ids(in_tree)
    assert crates == {"rustc_demangle": [("rustc-demangle-0.1.27", "MIT/Apache-2.0",
                                          [("LICENSE-MIT", 'Copyright "x"')])]}, crates
    selftest_toolchain(page)
    selftest_deny()
    print("third_party selftest: ok")


def selftest_deny():
    """deny.toml's licence allow list is LICENCES plus each exception on Apache-2.0."""
    import tomllib
    allowed = set(tomllib.loads((ROOT / "deny.toml").read_text())["licenses"]["allow"])
    expected = LICENCES | {f"Apache-2.0 WITH {e}" for e in EXCEPTIONS}
    assert allowed == expected, (f"deny.toml allows {sorted(allowed - expected)} beyond this script and "
                                 f"lacks {sorted(expected - allowed)}")


def selftest_toolchain(page):
    """rust_library against a fake toolchain: a `rustc` on PATH naming a temporary sysroot."""
    with tempfile.TemporaryDirectory() as tmp:
        tmp = pathlib.Path(tmp)
        (tmp / "bin").mkdir()
        rustc = tmp / "bin" / "rustc"
        rustc.write_text(f'#!/bin/sh\nif [ "$1" = -V ]; then echo "rustc 0.0.0 (fake)"; '
                         f'else echo "{tmp / "sysroot"}"; fi\n')
        rustc.chmod(0o755)
        docs = tmp / "sysroot" / RUST_RECORD
        docs.parent.mkdir(parents=True)

        def archive(*members):
            for m in members:
                (tmp / m).write_text("")
            lib = tmp / "lib.a"
            lib.unlink(missing_ok=True)
            subprocess.run(["ar", "rc", str(lib), *members], cwd=tmp, check=True)
            return lib

        def fails(lib, wanted):
            try:
                rust_library(lib)
            except Missing as e:
                assert wanted in str(e), (wanted, str(e))
                return
            raise AssertionError(f"no failure naming {wanted!r}")

        old = os.environ["PATH"]
        os.environ["PATH"] = f"{tmp / 'bin'}{os.pathsep}{old}"
        try:
            lib = archive("std-0123456789abcdef.std.a-cgu.0.rcgu.o",
                          "rustc_demangle-0123456789abcdef.rustc_demangle.b-cgu.0.rcgu.o")
            fails(lib, RUST_RECORD)
            docs.write_text(page)
            fails(lib, RUST_FULL_RECORD)
            (tmp / "sysroot" / RUST_FULL_RECORD).write_text(page)
            fails(lib, f"{RUST_LICENCES}/Apache-2.0.txt")
            (docs.parent / "licenses").mkdir()
            for lid in ("Apache-2.0", "MIT", "LLVM-exception"):
                (docs.parent / "licenses" / f"{lid}.txt").write_text(f"{lid} text\n")
            rust = rust_library(lib)
            assert rust["toolchain"] == "rustc 0.0.0 (fake)" and rust["in_tree_crates"] == ["std"]
            assert [t for t, _, _ in rust["out_of_tree"]] == ["rustc-demangle-0.1.27"]
            fails(archive("stranger-0123456789abcdef.stranger.c-cgu.0.rcgu.o"), "stranger")
        finally:
            os.environ["PATH"] = old


def render(entries, rust, source_of, marker, head, included=()):
    """The lines of a notices file: `head`, then `included` (name, text) pairs, the crate
    `entries`, and Rust's library. A text that appears twice is printed once and referred to.
    `marker` follows the title of each entry linked into programs."""
    out, printed = list(head), {}

    def text_block(label, name, text):
        digest = hashlib.sha256(text.encode()).hexdigest()
        if digest in printed:
            out.append(f"\n--- {name}: the same text as {printed[digest]} above ---")
        else:
            printed[digest] = f"{label} {name}"
            out.append(f"\n--- {name} ---\n{text.rstrip()}")

    for name, text in included:
        out.append("=" * 78)
        out.append(name)
        text_block("the file", name, text)
        out.append("")
    for e in entries:
        out.append("=" * 78)
        out.append(e["label"] + (marker if e["runtime"] else ""))
        out.append(f"Licence expression: {e['expr']}")
        out.append(f"Used under: {' AND '.join(e['chosen'])}")
        if e["repository"]:
            out.append(f"Source: {e['repository']}")
        for lid in e["absent"]:
            out.append(f"The crate's source holds no {lid} text; the text is given under "
                       f"{source_of[lid]}.")
        for name, text in e["files"]:
            text_block(e["label"], name, text)
        out.append("")

    out.append("=" * 78)
    out.append("Rust's library: core, alloc, std and their dependencies" + marker)
    out.append(f"Toolchain: {rust['toolchain']}")
    out.append("These notices are the toolchain's own record,\n"
               f"{RUST_RECORD} in its sysroot, for the crates linked into the runtime.\n"
               f"Rust's in-tree crates linked: {', '.join(rust['in_tree_crates'])}.")
    if rust["from_full_record"]:
        out.append(f"{', '.join(rust['from_full_record'])} are missing from that record and are\n"
                   f"taken from the whole toolchain's record, {RUST_FULL_RECORD}.")
    out.append("The runtime library does not record which version of a crate it holds, so every\n"
               "version the record lists is given.")
    out.append(f"\n--- In-tree files ---\n{rust['in_tree']}")
    for title, licence, notices in rust["out_of_tree"]:
        out.append(f"\n{'-' * 78}\n{title}, a dependency of Rust's library{marker}")
        out.append(f"Licence expression: {licence}")
        if not notices:
            out.append(f"The record holds no notice files for it; its licence texts are under {RUST_LICENCES} below.")
        for name, text in notices:
            text_block(title, name, text)
    out.append(f"\n{'-' * 78}\nLicence texts the record names, from {RUST_LICENCES} of the toolchain")
    for name, text in rust["licences"]:
        text_block("the toolchain's licences", name, text)
    out.append("")
    return out


def main():
    if sys.argv[1:] == ["selftest"]:
        return selftest()
    ap = argparse.ArgumentParser()
    ap.add_argument("--target", required=True)
    ap.add_argument("--runtime", required=True, help="the runtime staticlib, libbrolga_rt.a")
    ap.add_argument("--out", required=True)
    ap.add_argument("--summary")
    ap.add_argument("--programs-out", help="also write the notices a built program carries")
    ap.add_argument("--include", action="append", default=[], metavar="NAME=PATH",
                    help="a file to copy into --programs-out ahead of the crates, in order")
    args = ap.parse_args()

    meta = json.loads(subprocess.run(
        ["cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform", args.target],
        check=True, capture_output=True, text=True, cwd=ROOT).stdout)
    packages = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    workspace = set(meta["workspace_members"])

    def reach(roots, kinds=(None, "build")):
        seen, stack = set(), list(roots)
        while stack:
            pid = stack.pop()
            if pid in seen:
                continue
            seen.add(pid)
            for dep in nodes[pid]["deps"]:
                if any(k["kind"] in kinds for k in dep["dep_kinds"]):
                    stack.append(dep["pkg"])
        return seen

    root_ids = {name: next(p["id"] for p in packages.values() if p["name"] == name and p["id"] in workspace)
                for name in ROOTS}
    # A program links the runtime and its normal dependencies. The runtime's build
    # dependencies run only in its build script, so they are in the compiler's build alone.
    in_programs = reach([root_ids["brolga-rt"]], kinds=(None,))
    crates = sorted((packages[pid] for pid in reach(root_ids.values()) if pid not in workspace),
                    key=lambda p: (p["name"], p["version"]))

    failures, missing, expressions, entries = [], [], {}, []
    for p in crates:
        label = f"{p['name']} {p['version']}"
        expr = p["license"]
        if not expr:
            failures.append(f"{label}: no licence expression (license-file: {p['license_file']})")
            continue
        try:
            chosen = choose(parse(expr), expr)
        except Unclassified as e:
            failures.append(f"{label}: {e}")
            continue
        expressions.setdefault(expr, {"chosen": chosen, "crates": []})["crates"].append(label)
        src = pathlib.Path(p["manifest_path"]).parent
        files = sorted(f for f in src.iterdir() if f.is_file()
                       and (LICENCE_FILE.match(f.name) or NOTICE_FILE.match(f.name)))
        texts = {f.name: f.read_text(errors="replace") for f in files}
        used, absent = [], []
        for lid in chosen:
            found = [n for n, t in texts.items() if LICENCE_FILE.match(n) and matches(lid, n, t)]
            if found:
                used += [n for n in found if n not in used]
            else:
                absent.append(lid)
                missing.append({"crate": label, "licence": lid, "files": sorted(texts)})
        used += [n for n in texts if NOTICE_FILE.match(n) and n not in used]
        entries.append({"label": label, "expr": expr, "chosen": chosen, "absent": absent,
                        "runtime": p["id"] in in_programs, "repository": p.get("repository"),
                        "files": [(n, texts[n]) for n in used], "source": src})

    if failures:
        print("cannot classify:", *failures, sep="\n  ", file=sys.stderr)
        sys.exit(1)
    try:
        rust = rust_library(args.runtime)
    except Missing as e:
        print(f"third_party: {e}", file=sys.stderr)
        sys.exit(1)

    # Where each licence's text first appears, for the crates whose source has none.
    source_of = {}
    for e in entries:
        for name, text in e["files"]:
            for lid in e["chosen"]:
                if lid not in source_of and LICENCE_FILE.match(name) and matches(lid, name, text):
                    source_of[lid] = f"{e['label']} {name}"

    in_programs_marker = "  (in every compiled program)"
    out = render(entries, rust, source_of, in_programs_marker, [
        "Third-party software in brolgac\n\n"
        "The compiler is built from the Rust crates below and from Rust's own library, which\n"
        "comes last. Every program brolgac builds links the runtime, so it contains code from\n"
        f"the entries marked \"{in_programs_marker.strip()}\": the runtime's crates and Rust's\n"
        "library. The linker keeps only the code a program uses. A program also contains the\n"
        "standard library classes it uses, under classlib-LICENSE and classlib-NOTICE for\n"
        "those from TeaVM (classlib-NOTICE also carries the BSD-3-Clause notice of\n"
        "ThreeTen-Backport, which TeaVM's java.time classes come from), and parts of the\n"
        "runtime under runtime-LICENSE-FDLIBM, runtime-LICENSE-UNICODE and\n"
        "runtime-LICENSE-CORE-MATH, all beside this file. Its locale and time zone data come\n"
        "from Unicode CLDR, under\n"
        "stdlib-LICENSE-UNICODE, and from the IANA time zone database, which is in the\n"
        "public domain; stdlib-NOTICE says which parts. The other entries are in the\n"
        "compiler only. PROGRAM-NOTICES, beside this file, gathers the notices a program\n"
        "carries into one text, which `brolgac --notices` prints.\n\n"
        "Each crate entry names the crate's licence expression, the licence it is used\n"
        "under, and the licence and notice files from the crate's own source.\n"])
    pathlib.Path(args.out).write_text("\n".join(out) + "\n")

    if args.programs_out:
        linked = [e for e in entries if e["runtime"]]
        bare = [f"{e['label']}: no {lid} text in its source" for e in linked for lid in e["absent"]]
        if bare:
            print("third_party: crates in every program:", *bare, sep="\n  ", file=sys.stderr)
            sys.exit(1)
        included = []
        for item in args.include:
            name, sep, path = item.partition("=")
            if not sep or not name or not path:
                print(f"third_party: --include takes NAME=PATH, not {item!r}", file=sys.stderr)
                sys.exit(1)
            included.append((name, pathlib.Path(path).read_text()))
        out = render(linked, rust, source_of, "", [
            "Notices for programs built by brolgac\n\n"
            "brolgac links code from the projects below into the programs it builds, and their\n"
            "licences ask that these notices go with that code. Whoever distributes a built\n"
            "program, as a binary or inside anything else, passes this text on with it: as a\n"
            "file beside the binary, in its documentation, or wherever its own licences are\n"
            "shown. `brolgac --notices` prints this text. The linker keeps only the code a\n"
            "program uses, so one program may hold only part of what is listed here.\n\n"
            "This text covers what brolgac adds to a program. It does not cover the program's\n"
            "own code, or the libraries and resources it is built from, which keep their own\n"
            "licences.\n\n"
            "In order: LICENSE-MIT and LICENSE-APACHE, for brolgac's own runtime and standard\n"
            "library, offered under either; classlib-LICENSE and classlib-NOTICE, for the\n"
            "standard library classes from TeaVM and ThreeTen-Backport; runtime-LICENSE-FDLIBM,\n"
            "runtime-LICENSE-UNICODE and runtime-LICENSE-CORE-MATH, for the runtime's fdlibm\n"
            "port, its Unicode tables and its cube root; stdlib-NOTICE and\n"
            "stdlib-LICENSE-UNICODE, for the locale data from Unicode CLDR;\n"
            "then the runtime's Rust crates and Rust's own library. The release archive also\n"
            "carries each of those files beside this one. The time zone rules come from the IANA\n"
            "time zone database, which is in the public domain and asks for no notice.\n"], included)
        notices = "\n".join(out) + "\n"
        unnamed = [f"{e['label']}: {holder}" for e in linked for holder in unnamed_holders(
            (f.read_text(errors="replace") for f in sorted(e["source"].rglob("*.rs"))), notices)]
        if unnamed:
            print("third_party: copyright holders in linked code that the notices do not name:",
                  *unnamed, sep="\n  ", file=sys.stderr)
            sys.exit(1)
        pathlib.Path(args.programs_out).write_text(notices)

    if args.summary:
        pathlib.Path(args.summary).write_text(json.dumps(
            {"crates": len(entries), "in_programs": sum(e["runtime"] for e in entries),
             "expressions": expressions, "missing": missing,
             "rust": {"toolchain": rust["toolchain"], "in_tree_crates": rust["in_tree_crates"],
                      "from_full_record": rust["from_full_record"],
                      "out_of_tree": [{"crate": t, "licence": l, "notices": [n for n, _ in ns]}
                                      for t, l, ns in rust["out_of_tree"]],
                      "licence_texts": [n for n, _ in rust["licences"]]}}, indent=1) + "\n")
    print(f"{len(entries)} crates, {len(expressions)} expressions, {len(missing)} licence texts not found; "
          f"{rust['toolchain']}: {len(rust['in_tree_crates'])} in-tree and {len(rust['out_of_tree'])} "
          f"record entries of Rust's library")


if __name__ == "__main__":
    main()
