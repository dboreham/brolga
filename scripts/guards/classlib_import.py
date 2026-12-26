#!/usr/bin/env python3
"""Imports classes from TeaVM's class library into classlib/, renamed to their JDK names.

Commands:
  import CLASS...   rename the named JDK classes (e.g. java.lang.Byte) from the TeaVM checkout into
                    classlib/src and record them in classlib/imported.toml. A class a TeaVM
                    transformer rewrites is refused unless --accept-transformed CLASS=TRANSFORMERS
                    names it with its transformers; the record keeps them as `transformer`, and
                    such a file must be edited by hand to do the transformer's work
  check             regenerate every recorded file and confirm the tool still produces the
                    recorded bytes; list which files were edited by hand
  diff [CLASS...]   show the hand edits: the tool's output against the committed file
  lint              enforce the classlib rules without the TeaVM checkout (run by `just check`)
  mark              set each file's `edited` flag from whether it still matches the import
  derive CLASS --from SOURCE
                    record classlib/src/<CLASS>.java as split from the recorded SOURCE class: code
                    moved out of SOURCE's file, which keeps SOURCE's licence headers and a change
                    notice naming SOURCE. lint checks it as it checks an import
  record            after a deliberate change to the tool's output, rerun the tool and record the
                    new output's hashes; then run mark, and check that no `edited` flag changed
  selftest          run the renamer on the synthetic cases in scripts/guards/classlib_import/selftest

The TeaVM checkout comes from `scripts/guards/corpus_fetch.py --only teavm-classlib`, under the corpus
cache (JCL_CORPUS_CACHE, default target/corpus-cache).
"""

import argparse
import difflib
import hashlib
import pathlib
import re
import subprocess
import sys
import tempfile
import tomllib

import corpus_lib

REPO = corpus_lib.REPO
CLASSLIB = REPO / "classlib"
SRC = CLASSLIB / "src"
RECORD = CLASSLIB / "imported.toml"
JSTDLIB = REPO / "jstdlib"
TOOL_DIR = REPO / "scripts" / "guards" / "classlib_import"
RENAMER = TOOL_DIR / "ClasslibImport.java"
SELFTEST = TOOL_DIR / "selftest"
SOURCE_NAME = "teavm-classlib"
UPSTREAM_ROOT = "classlib/src/main/java/org/teavm/classlib/"
THREETEN_ROOT = "classlib/src/main/java/org/threeten/bp/"


APACHE_HEADER = re.compile(
    rb"Licensed under the Apache License, Version 2\.0"
    rb"|Licensed to the Apache Software Foundation \(ASF\)[\s\S]*Apache License, Version 2\.0")
BSD_3_CLAUSE = [
    b"Redistribution and use in source and binary forms, with or without",
    b"Redistributions of source code must retain the above copyright notice",
    b"Redistributions in binary form must reproduce the above copyright notice",
    b"Neither the name of",
    b"THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS",
]
# Wording that marks a comment as a licence header. A leading comment without it, such as an
# @author doc comment, is not a header.
LICENCE_WORDING = re.compile(rb"copyright|licen[cs]e|redistribut|warrant", re.IGNORECASE)
CHANGE_NOTICE = b"\n/*\n *  Changed by the brolgac project: "


class UnknownLicence(Exception):
    pass


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def licence_header(data):
    """The file's leading comment, which the renamer keeps as TeaVM wrote it, or None."""
    if not data.startswith(b"/*"):
        return None
    end = data.find(b"*/")
    return None if end < 0 else data[:end + 2]


def leading_comments(data):
    """Every comment before the first line of code."""
    comments, i = [], 0
    while True:
        while i < len(data) and data[i:i + 1].isspace():
            i += 1
        if data.startswith(b"/*", i):
            end = data.index(b"*/", i + 2) + 2
        elif data.startswith(b"//", i):
            end = data.find(b"\n", i)
            end = len(data) if end < 0 else end
        else:
            return comments
        comments.append(data[i:end])
        i = end


def licences(data):
    """The licence of each header before the code, in order. A comment that reads like a licence
    but is not one this tool knows raises UnknownLicence."""
    found = []
    for comment in leading_comments(data):
        if APACHE_HEADER.search(comment):
            found.append("Apache-2.0")
        elif is_bsd_3_clause(comment):
            found.append("BSD-3-Clause")
        elif LICENCE_WORDING.search(comment):
            first = next((l.strip(b" /*") for l in comment.splitlines() if l.strip(b" /*")), b"")
            raise UnknownLicence(f"unknown licence header starting {first.decode(errors='replace')!r}")
    return found


def is_bsd_3_clause(comment):
    return all(clause in comment for clause in BSD_3_CLAUSE) and b"advertising materials" not in comment


def notice_text(comment):
    """A header comment's text without its comment markers, as classlib/NOTICE reproduces it."""
    lines = []
    for line in comment.decode().splitlines():
        line = line.strip()
        if line in ("/*", "*/"):
            continue
        lines.append(line[2:] if line.startswith("* ") else line.lstrip("*"))
    return "\n".join(lines).strip("\n")


def upstream_path(cls):
    """TeaVM's file for a JDK class: java.lang.Byte -> .../org/teavm/classlib/java/lang/TByte.java,
    and java.time.LocalDate -> .../org/threeten/bp/LocalDate.java."""
    pkg, _, simple = cls.rpartition(".")
    if pkg == "java.time" or pkg.startswith("java.time."):
        return THREETEN_ROOT + cls[len("java.time."):].replace(".", "/") + ".java"
    return UPSTREAM_ROOT + pkg.replace(".", "/") + "/T" + simple + ".java"


def output_path(cls):
    return cls.replace(".", "/") + ".java"


# --- Record ---

def load_record(record=RECORD):
    if not record.exists():
        return None, {}
    with open(record, "rb") as f:
        data = tomllib.load(f)
    return data["commit"], {entry["class"]: entry for entry in data.get("file", [])}


def load_derived(record=RECORD):
    """The split-out files: {class: entry}, each naming the recorded class it was split from."""
    if not record.exists():
        return {}
    with open(record, "rb") as f:
        data = tomllib.load(f)
    return {entry["class"]: entry for entry in data.get("derived", [])}


def derived_notice(source):
    return f"split from {source}"


def write_record(commit, entries, derived=None):
    derived = load_derived() if derived is None else derived
    lines = [
        "# Written by scripts/guards/classlib_import.py. `edited` is true when the committed file differs",
        "# from the tool's output. `header_sha256` is the hash of the upstream licence header, which",
        "# every file must still start with. `licences` names every licence header before the code,",
        "# in order. `scripts/guards/classlib_import.py lint` checks all three. A `derived` entry is a file",
        "# split from a recorded one: it keeps that file's headers and licences, and lint checks them.",
        "",
        f'source = "{SOURCE_NAME}"',
        f'commit = "{commit}"',
    ]
    for cls in sorted(entries):
        e = entries[cls]
        lines += [
            "",
            "[[file]]",
            f'class = "{cls}"',
            f'path = "{e["path"]}"',
            f'upstream = "{e["upstream"]}"',
            f'upstream_sha256 = "{e["upstream_sha256"]}"',
            f'import_sha256 = "{e["import_sha256"]}"',
            f'header_sha256 = "{e["header_sha256"]}"',
            "licences = [" + ", ".join(f'"{l}"' for l in e["licences"]) + "]",
            f'edited = {"true" if e["edited"] else "false"}',
        ]
        if "transformer" in e:
            lines.append(f'transformer = "{e["transformer"]}"')
    for cls in sorted(derived):
        e = derived[cls]
        lines += [
            "",
            "[[derived]]",
            f'class = "{cls}"',
            f'path = "{e["path"]}"',
            f'derived_from = "{e["derived_from"]}"',
            f'header_sha256 = "{e["header_sha256"]}"',
            "licences = [" + ", ".join(f'"{l}"' for l in e["licences"]) + "]",
        ]
    RECORD.write_text("\n".join(lines) + "\n")


# --- TeaVM checkout and renamer ---

def teavm_source():
    manifest = corpus_lib.load_manifest()
    return next(s for s in manifest["source"] if s["name"] == SOURCE_NAME), manifest


def checkout(cache):
    source, manifest = teavm_source()
    root = corpus_lib.source_dir(cache, source)
    if not root.exists():
        raise SystemExit(f"no TeaVM checkout at {root}; run scripts/guards/corpus_fetch.py --only {SOURCE_NAME}")
    head = subprocess.run(["git", "-C", str(root), "rev-parse", "HEAD"],
                          capture_output=True, text=True, check=True).stdout.strip()
    if head != source["commit"]:
        raise SystemExit(f"TeaVM checkout is at {head}, the manifest pins {source['commit']}")
    dirty = subprocess.run(["git", "-C", str(root), "status", "--porcelain"],
                           capture_output=True, text=True, check=True).stdout
    if dirty:
        raise SystemExit(f"TeaVM checkout at {root} has local changes:\n{dirty}")
    unit = next(u for u in source["unit"] if u["name"] == "classlib")
    sourcepath = [root / u for u in unit["include"]] + [root / p for p in unit["sourcepath"]]
    jars_by_name = corpus_lib.jars_by_name(manifest)
    classpath = [corpus_lib.jar_path(cache, jars_by_name[name]) for name in unit["jars"]]
    for jar in classpath:
        if not jar.exists():
            raise SystemExit(f"missing {jar}; run scripts/guards/corpus_fetch.py --only {SOURCE_NAME}")
    return root, source["commit"], sourcepath, classpath


def run_renamer(root, sourcepath, classpath, files, out, transformed):
    """Runs the javac-based renamer and returns its report rows. `transformed` maps each class
    accepted despite a TeaVM transformer to the transformers it stands in for."""
    report = out / "report.tsv"
    accept = [arg for cls, names in sorted(transformed.items())
              for arg in ("--accept-transformed", f"{cls}={names}")]
    cmd = ["java", corpus_lib.NO_PERF_DATA, str(RENAMER), "--root", str(root),
           "--sourcepath", ":".join(map(str, sourcepath)),
           "--classpath", ":".join(map(str, classpath)),
           "--out", str(out / "src"), "--report", str(report), *accept, *map(str, files)]
    result = subprocess.run(cmd, capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"renamer failed:\n{result.stderr}")
    return [line.split("\t") for line in report.read_text().splitlines()]


def regenerate(cache, entries):
    """Reruns the tool on every recorded class into a temporary folder; returns {class: bytes}."""
    root, commit, sourcepath, classpath = checkout(cache)
    recorded_commit, _ = load_record()
    if recorded_commit != commit:
        raise SystemExit(f"classlib was imported at {recorded_commit}, the manifest pins {commit}")
    with tempfile.TemporaryDirectory() as tmp:
        out = pathlib.Path(tmp)
        transformed = {cls: e["transformer"] for cls, e in entries.items() if "transformer" in e}
        rows = run_renamer(root, sourcepath, classpath, [root / e["upstream"] for e in entries.values()], out,
                           transformed)
        refused = [r for r in rows if r[0] == "refused"]
        if refused:
            raise SystemExit("renamer now refuses recorded files:\n" + "\n".join("\t".join(r) for r in refused))
        result = {}
        for cls, e in entries.items():
            upstream = (root / e["upstream"]).read_bytes()
            if sha256(upstream) != e["upstream_sha256"]:
                raise SystemExit(f"{cls}: upstream file changed under the pinned commit")
            result[cls] = (out / "src" / e["path"]).read_bytes()
        return result


# --- Commands ---

def cmd_import(args):
    root, commit, sourcepath, classpath = checkout(args.cache)
    recorded_commit, entries = load_record()
    if recorded_commit not in (None, commit):
        raise SystemExit(f"classlib was imported at {recorded_commit}, the manifest pins {commit}")
    problems = []
    for cls in args.classes:
        if cls in entries:
            problems.append(f"{cls}: already imported")
        if (JSTDLIB / output_path(cls)).exists():
            problems.append(f"{cls}: jstdlib has this class, and our classes win")
        if not (root / upstream_path(cls)).exists():
            problems.append(f"{cls}: TeaVM has no {upstream_path(cls)}")
            continue
        try:
            licences((root / upstream_path(cls)).read_bytes())
        except UnknownLicence as e:
            problems.append(f"{cls}: {e}")
    if problems:
        raise SystemExit("\n".join(problems))

    with tempfile.TemporaryDirectory() as tmp:
        out = pathlib.Path(tmp)
        transformed = dict(pair.split("=", 1) for pair in args.accept_transformed)
        unknown = sorted(set(transformed) - set(args.classes))
        if unknown:
            raise SystemExit(f"--accept-transformed names classes not being imported: {', '.join(unknown)}")
        rows = run_renamer(root, sourcepath, classpath, [root / upstream_path(c) for c in args.classes], out,
                           transformed)
        refused = [r for r in rows if r[0] == "refused"]
        if refused:
            raise SystemExit("refused, nothing written:\n" + "\n".join(f"  {r[1]}: {r[2]}" for r in refused))
        for row in rows:
            if row[0] != "file":
                continue
            path, upstream, cls = row[1], row[2], row[3]
            data = (out / "src" / path).read_bytes()
            target = SRC / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            entries[cls] = {
                "path": path,
                "upstream": upstream,
                "upstream_sha256": sha256((root / upstream).read_bytes()),
                "import_sha256": sha256(data),
                "header_sha256": sha256(licence_header(data)),
                "licences": licences(data),
                "edited": False,
            }
            if cls in transformed:
                entries[cls]["transformer"] = transformed[cls]
        write_record(commit, entries)
        summarize(rows)


def summarize(rows):
    for kind, label in [("applied", "applied"), ("native", "native method"),
                        ("transformed", "accepted despite TeaVM transformer (edit by hand)"),
                        ("teavm-ref", "kept TeaVM reference (needs a hand edit)")]:
        for row in rows:
            if row[0] == kind:
                print(f"{label}: {' '.join(row[1:])}")


def cmd_check(args):
    _, entries = load_record()
    generated = regenerate(args.cache, entries)
    failures = 0
    for cls, e in sorted(entries.items()):
        tool = generated[cls]
        if sha256(tool) != e["import_sha256"]:
            print(f"MISMATCH {cls}: the tool no longer reproduces the recorded import")
            failures += 1
            continue
        if sha256(licence_header(tool)) != e["header_sha256"]:
            print(f"MISMATCH {cls}: the recorded licence header is not the upstream header")
            failures += 1
            continue
        if licences(tool) != e["licences"]:
            print(f"MISMATCH {cls}: the recorded licences {e['licences']} are not the upstream {licences(tool)}")
            failures += 1
            continue
        edited = (SRC / e["path"]).read_bytes() != tool
        print(f"{'edited' if edited else 'as imported'}\t{cls}")
    if failures:
        raise SystemExit(f"{failures} files are not reproduced")


def cmd_diff(args):
    _, entries = load_record()
    chosen = {c: entries[c] for c in (args.classes or entries)}
    generated = regenerate(args.cache, chosen)
    for cls, e in sorted(chosen.items()):
        tool = generated[cls].decode().splitlines(keepends=True)
        committed = (SRC / e["path"]).read_text().splitlines(keepends=True)
        sys.stdout.writelines(difflib.unified_diff(
            tool, committed, f"import/{e['path']}", f"classlib/src/{e['path']}"))


def lint_errors(classlib, jstdlib):
    """Every classlib rule the tree under `classlib` breaks, as messages."""
    src = classlib / "src"
    record = classlib / "imported.toml"
    _, entries = load_record(record)
    derived = load_derived(record)
    errors = []
    for name in ("LICENSE", "NOTICE"):
        if not (classlib / name).exists():
            errors.append(f"classlib/{name} is missing")
    on_disk = {p.relative_to(src).as_posix() for p in src.rglob("*.java")}
    notice = (classlib / "NOTICE").read_text() if (classlib / "NOTICE").exists() else ""
    bsd_headers = {}
    recorded = {e["path"] for e in entries.values()} | {e["path"] for e in derived.values()}
    errors += [f"classlib/src/{p} is not recorded in classlib/imported.toml" for p in sorted(on_disk - recorded)]
    errors += [f"classlib/src/{p} is recorded but missing" for p in sorted(recorded - on_disk)]
    for path in sorted(on_disk):
        text = (src / path).read_text()
        for comment in leading_comments(text.encode()):
            if is_bsd_3_clause(comment):
                bsd_headers.setdefault(notice_text(comment), path)
        if "org.teavm" in text:
            errors.append(f"classlib/src/{path} names an org.teavm package")
        if (jstdlib / path).exists():
            errors.append(f"{path} exists in both jstdlib and classlib")
    for text, path in sorted(bsd_headers.items(), key=lambda kv: kv[1]):
        if text not in notice:
            errors.append(f"classlib/NOTICE lacks the BSD-3-Clause notice of classlib/src/{path}, "
                          "which release archives must reproduce")

    def check_headers(e, data):
        """The header, change notice and licence checks an import and a derived file share."""
        header = licence_header(data)
        if header is None or sha256(header) != e["header_sha256"] or not APACHE_HEADER.search(header):
            return [f"classlib/src/{e['path']} does not start with its upstream Apache-2.0 header"]
        if not data[len(header):].startswith(CHANGE_NOTICE):
            return [f"classlib/src/{e['path']} lost the change notice after its licence header"]
        try:
            found = licences(data)
        except UnknownLicence as err:
            return [f"classlib/src/{e['path']}: {err}"]
        if found != e["licences"]:
            return [f"classlib/src/{e['path']} has licence headers {found}, "
                    f"classlib/imported.toml records {e['licences']}"]
        return []

    for cls, e in sorted(entries.items()):
        path = src / e["path"]
        if not path.exists():
            continue
        data = path.read_bytes()
        errors += check_headers(e, data)
        edited = sha256(data) != e["import_sha256"]
        if "transformer" in e and not edited:
            errors.append(f"{cls}: TeaVM's {e['transformer']} rewrites this class, so the import alone is "
                          "not what TeaVM runs; it must be edited to do the transformer's work")
        if edited != e["edited"]:
            errors.append(f"{cls}: edited = {str(e['edited']).lower()} in classlib/imported.toml, "
                          f"but the file {'differs from' if edited else 'matches'} the import; "
                          "run scripts/guards/classlib_import.py mark")
    for cls, e in sorted(derived.items()):
        source = entries.get(e["derived_from"])
        if source is None:
            errors.append(f"{cls}: derived from {e['derived_from']}, which classlib/imported.toml does not record")
            continue
        if e["header_sha256"] != source["header_sha256"] or e["licences"] != source["licences"]:
            errors.append(f"{cls}: its recorded header and licences are not those of {e['derived_from']}")
            continue
        path = src / e["path"]
        if not path.exists():
            continue
        data = path.read_bytes()
        found = check_headers(e, data)
        if not found:
            start = len(licence_header(data))
            change_notice = data[start:data.find(b"*/", start)]
            if derived_notice(e["derived_from"]).encode() not in change_notice:
                found = [f"classlib/src/{e['path']}: its change notice does not say "
                         f"\"{derived_notice(e['derived_from'])}\""]
        errors += found
    return errors


def cmd_lint(_args):
    errors = lint_errors(CLASSLIB, JSTDLIB)
    if errors:
        raise SystemExit("classlib lint failed:\n" + "\n".join(f"  {e}" for e in errors))
    on_disk = sum(1 for _ in SRC.rglob("*.java"))
    print(f"classlib lint: {on_disk} files clean")


def cmd_derive(args):
    commit, entries = load_record()
    derived = load_derived()
    source = entries.get(args.source)
    if source is None:
        raise SystemExit(f"{args.source} is not recorded in classlib/imported.toml")
    if args.cls in entries:
        raise SystemExit(f"{args.cls} is an import, not a split-out file")
    derived[args.cls] = {
        "path": output_path(args.cls),
        "derived_from": args.source,
        "header_sha256": source["header_sha256"],
        "licences": source["licences"],
    }
    write_record(commit, entries, derived)
    errors = [e for e in lint_errors(CLASSLIB, JSTDLIB) if args.cls in e or output_path(args.cls) in e]
    if errors:
        raise SystemExit("recorded, but lint finds:\n" + "\n".join(f"  {e}" for e in errors))
    print(f"recorded {args.cls} as split from {args.source}")


def cmd_mark(_args):
    commit, entries = load_record()
    for cls, e in entries.items():
        e["edited"] = sha256((SRC / e["path"]).read_bytes()) != e["import_sha256"]
    write_record(commit, entries)
    print(f"{sum(e['edited'] for e in entries.values())} of {len(entries)} files edited by hand")


def cmd_record(args):
    commit, entries = load_record()
    generated = regenerate(args.cache, entries)
    for cls, e in entries.items():
        e["import_sha256"] = sha256(generated[cls])
        e["header_sha256"] = sha256(licence_header(generated[cls]))
        e["licences"] = licences(generated[cls])
    write_record(commit, entries)
    print(f"recorded the tool's output for {len(entries)} files")


# The selftest accepts Long despite its transformers; Integer stays refused.
SELFTEST_TRANSFORMED = {"java.lang.Long": "NumericClassTransformer, BaseClassesTransformation"}


def cmd_selftest(_args):
    cases = SELFTEST / "input"
    files = sorted((cases / "org" / "teavm").rglob("T*.java")) + sorted((cases / "org" / "threeten").rglob("*.java"))
    with tempfile.TemporaryDirectory() as tmp:
        out = pathlib.Path(tmp)
        rows = run_renamer(cases, [cases], [], files, out, SELFTEST_TRANSFORMED)
        expected_dir = SELFTEST / "expected"
        failures = []
        got_report = sorted("\t".join(r) for r in rows)
        want_report = sorted((SELFTEST / "expected-report.tsv").read_text().splitlines())
        if got_report != want_report:
            failures.append("report differs:\n" + "".join(difflib.unified_diff(
                [l + "\n" for l in want_report], [l + "\n" for l in got_report], "expected", "actual")))
        for want in sorted(expected_dir.rglob("*.java")):
            rel = want.relative_to(expected_dir)
            got = out / "src" / rel
            if not got.exists():
                failures.append(f"{rel}: not produced")
            elif got.read_text() != want.read_text():
                failures.append(f"{rel} differs:\n" + "".join(difflib.unified_diff(
                    want.read_text().splitlines(keepends=True), got.read_text().splitlines(keepends=True),
                    "expected", "actual")))
        produced = {p.relative_to(out / "src") for p in (out / "src").rglob("*.java")}
        expected = {p.relative_to(expected_dir) for p in expected_dir.rglob("*.java")}
        failures += [f"{p}: produced but not expected" for p in sorted(produced - expected)]
    got_licences = []
    for case in sorted((SELFTEST / "licences").glob("*.java")):
        try:
            result = ",".join(licences(case.read_bytes()))
        except UnknownLicence as e:
            result = f"refused: {e}"
        got_licences.append(f"{case.name}\t{result}")
    want_licences = (SELFTEST / "expected-licences.tsv").read_text().splitlines()
    if got_licences != want_licences:
        failures.append("licences differ:\n" + "".join(difflib.unified_diff(
            [l + "\n" for l in want_licences], [l + "\n" for l in got_licences], "expected", "actual")))
    got_derived = derived_lint_cases()
    want_derived = (SELFTEST / "expected-derived.tsv").read_text().splitlines()
    if got_derived != want_derived:
        failures.append("derived-file lint differs:\n" + "".join(difflib.unified_diff(
            [l + "\n" for l in want_derived], [l + "\n" for l in got_derived], "expected", "actual")))
    if failures:
        raise SystemExit("classlib import selftest failed:\n" + "\n".join(failures))
    print(f"classlib import selftest: {len(files)} renamer cases, {len(got_licences)} licence cases and "
          f"{len(got_derived)} derived-file cases pass")


def derived_lint_cases():
    """Runs lint on small classlib trees: an imported p.Source and p.Split split from it, each case
    changing one thing. Returns one line per case: its name and lint's messages."""
    case_file = (SELFTEST / "licences" / "ApacheBsd.java").read_bytes()
    apache = licence_header(case_file)
    bsd = leading_comments(case_file)[1]

    def java(notice, body, licence=bsd):
        return apache + CHANGE_NOTICE + notice + b"\n */\n" + licence + b"\npackage p;\n\n" + body + b"\n"

    source = java(b"renamed from TeaVM's TSource.", b"class Source {}")
    split = java(b"split from p.Source, whose code it holds.", b"class Split {}")
    other_bsd = bsd.replace(b"Selftest Authors", b"Other Authors")
    entry = {"path": "p/Source.java", "upstream": "Source.java", "upstream_sha256": "0" * 64,
             "import_sha256": sha256(source), "header_sha256": sha256(apache),
             "licences": ["Apache-2.0", "BSD-3-Clause"], "edited": False}
    derived = {"path": "p/Split.java", "derived_from": "p.Source", "header_sha256": sha256(apache),
               "licences": ["Apache-2.0", "BSD-3-Clause"]}
    cases = [
        ("clean", {}, None, None),
        ("unrecorded", {}, None, "drop the record"),
        ("unknown source", {"derived_from": "p.Missing"}, None, None),
        ("other licences", {"licences": ["Apache-2.0"]}, None, None),
        ("other header", {}, split.replace(b"Copyright 2026 Selftest.", b"Copyright 2026 Someone."), None),
        ("no split notice", {}, split.replace(b"split from p.Source", b"moved out of p.Source"), None),
        ("BSD notice missing", {}, java(b"split from p.Source.", b"class Split {}", other_bsd), None),
        ("file missing", {}, b"", None),
    ]
    lines = []
    with tempfile.TemporaryDirectory() as tmp:
        for i, (name, change, split_bytes, drop) in enumerate(cases):
            classlib = pathlib.Path(tmp) / str(i) / "classlib"
            (classlib / "src" / "p").mkdir(parents=True)
            (classlib / "LICENSE").write_text("licence\n")
            (classlib / "NOTICE").write_text(notice_text(bsd) + "\n")
            (classlib / "src" / "p" / "Source.java").write_bytes(source)
            data = split if split_bytes is None else split_bytes
            if data:
                (classlib / "src" / "p" / "Split.java").write_bytes(data)
            record = ['commit = "selftest"', "", "[[file]]", 'class = "p.Source"']
            record += [f"{k} = {toml_value(v)}" for k, v in entry.items()]
            if drop is None:
                record += ["", "[[derived]]", 'class = "p.Split"']
                record += [f"{k} = {toml_value(v)}" for k, v in {**derived, **change}.items()]
            (classlib / "imported.toml").write_text("\n".join(record) + "\n")
            errors = lint_errors(classlib, pathlib.Path(tmp) / "no-jstdlib")
            lines.append(f"{name}\t" + (" | ".join(errors) if errors else "clean"))
    return lines


def toml_value(v):
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, list):
        return "[" + ", ".join(f'"{x}"' for x in v) + "]"
    return f'"{v}"'


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("import")
    p.add_argument("classes", nargs="+")
    p.add_argument("--accept-transformed", action="append", default=[], metavar="CLASS=TRANSFORMERS")
    p.set_defaults(func=cmd_import)
    sub.add_parser("check").set_defaults(func=cmd_check)
    sub.add_parser("record").set_defaults(func=cmd_record)
    p = sub.add_parser("diff")
    p.add_argument("classes", nargs="*")
    p.set_defaults(func=cmd_diff)
    sub.add_parser("lint").set_defaults(func=cmd_lint)
    sub.add_parser("mark").set_defaults(func=cmd_mark)
    p = sub.add_parser("derive")
    p.add_argument("cls", metavar="CLASS")
    p.add_argument("--from", dest="source", required=True, metavar="SOURCE")
    p.set_defaults(func=cmd_derive)
    sub.add_parser("selftest").set_defaults(func=cmd_selftest)
    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
