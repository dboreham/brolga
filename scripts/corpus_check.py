#!/usr/bin/env python3
"""Compile every corpus unit with javac and run `brolgac --check` over the classes.

For each source unit in tests/corpus/manifest.toml this compiles Java with `javac -proc:none`, or
reads class files from a pinned release jar, and checks the classes against our stdlib. The apps
tier checks methods reachable from each main with its pinned jars; other tiers check their own
classes as a whole. It writes one JSON report per unit and a summary. No third-party code runs.

usage: corpus_check.py --out DIR [--cache DIR] [--brolgac BIN] [--only NAME ...] [--tier TIER]
                       [--exclude-tier TIER] [--whole-own] [--jobs N]

DIR must not exist yet. Two runs over the same inputs give byte-identical summaries.
Output:
  DIR/reports/<source>/<unit>.json   the `--check --format=json` report
  DIR/summary.md, DIR/summary.json   the baseline across all sources
  DIR/work/<source>/<unit>/          javac input lists, logs and class files
"""

import argparse
import concurrent.futures
import errno
import json
import os
import pathlib
import shutil
import subprocess
import sys
import zipfile
from collections import defaultdict

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402

REPO = corpus_lib.REPO
CHECK_TIMEOUT_SECONDS = 3600
TOP_GAPS_PER_SOURCE = 10
TOP_MERGED_GAPS = 40
TOP_MISSING_CLASSES = 40
COMPILER_GAP_TYPES = {
    "UnsupportedInstruction",
    "UnsupportedConstant",
    "UnsupportedBootstrap",
    "UnsupportedObjectMethodsTarget",
    "UnsupportedMethodHandleKind",
    "UnadaptableLambdaType",
    "LambdaParameterCount",
    "LambdaNonInterface",
    "LambdaImplementationMismatch",
    "UnsupportedExceptionConstructor",
    "StringConstructionThroughLocal",
    "UnstructuredLocking",
    "ObjectUsedBeforeConstructor",
    "DynamicServiceLoad",
    "ListedLoggerFinder",
    "BootstrapSiteMismatch",
    "MissingBootstrapArguments",
    "ConcatRecipeMismatch",
    "MalformedDescriptor",
}
UNRESOLVED_MEMBER_TYPES = {"UnresolvedMethod", "UnresolvedField"}


# ---------------------------------------------------------------------------------------------
# Building inputs


# ---------------------------------------------------------------------------------------------
# Running one unit


def check_unit(ctx, source, unit):
    work = ctx.out / "work" / source["name"] / unit["name"]
    try:
        return _check_unit(ctx, source, unit)
    finally:
        if source["tier"] == "apps":
            isolated = work / "jars"
            if isolated.exists():
                shutil.rmtree(isolated)


def stage_app_jars(classpath, isolated):
    isolated.mkdir()
    for path in classpath:
        target = isolated / pathlib.Path(path).name
        try:
            os.link(path, target)
        except OSError as error:
            if error.errno != errno.EXDEV:
                raise
            shutil.copyfile(path, target)
    return [str(isolated / pathlib.Path(path).name) for path in classpath]


def _check_unit(ctx, source, unit):
    checkout = corpus_lib.source_dir(ctx.cache, source)
    work = ctx.out / "work" / source["name"] / unit["name"]
    work.mkdir(parents=True)
    scrub_paths = [(work, "<work>"), (checkout, "<checkout>"), (ctx.cache, "<cache>"), (REPO, "<repo>")]
    result = {"source": source["name"], "unit": unit["name"]}

    classpath = [str(corpus_lib.jar_path(ctx.cache, ctx.jars[name])) for name in unit.get("jars", [])]
    if source["tier"] == "apps":
        # A jar manifest can name sibling jars. Give this unit a folder containing only its pins.
        classpath = stage_app_jars(classpath, work / "jars")
    stub_folders = unit.get("stubs", [])
    if stub_folders:
        stub_classes = work / "stub-classes"
        stub_classes.mkdir()
        stub_files = sorted(f for folder in stub_folders for f in corpus_lib.java_files_under(REPO / folder))
        corpus_lib.write_argfile(work / "stub-sources.txt", stub_files)
        cmd = ["javac", *corpus_lib.JAVAC_FLAGS, "-d", str(stub_classes), f"@{work / 'stub-sources.txt'}"]
        if corpus_lib.run(cmd, work / "stub-javac.log") != 0:
            raise SystemExit(f"stubs failed to compile, see {work / 'stub-javac.log'}")
        classpath.append(str(stub_classes))

    classes = work / "classes"
    classes.mkdir()
    if unit.get("binary"):
        result["source_files"] = 0
        with zipfile.ZipFile(corpus_lib.binary_path(ctx.cache, source)) as archive:
            for entry in archive.infolist():
                entry_path = pathlib.PurePosixPath(entry.filename)
                if entry_path.suffix != ".class":
                    continue
                if entry_path.is_absolute() or ".." in entry_path.parts:
                    raise SystemExit(f"{source['name']}: unsafe class path {entry.filename}")
                destination = classes.joinpath(*entry_path.parts)
                destination.parent.mkdir(parents=True, exist_ok=True)
                destination.write_bytes(archive.read(entry))
    else:
        files = corpus_lib.unit_sources(checkout, unit, work / "staged")
        corpus_lib.write_argfile(work / "sources.txt", files)
        cmd = ["javac", *corpus_lib.JAVAC_FLAGS, "-d", str(classes)]
        cmd += unit.get("javac_args", [])
        if unit.get("sourcepath"):
            cmd += ["-sourcepath", os.pathsep.join(str(checkout / p) for p in unit["sourcepath"])]
        if classpath:
            cmd += ["-cp", os.pathsep.join(classpath)]
        cmd.append(f"@{work / 'sources.txt'}")
        result["source_files"] = len(files)
        javac_status = corpus_lib.run(cmd, work / "javac.log")
        if javac_status != 0:
            log = corpus_lib.scrub((work / "javac.log").read_text(), scrub_paths)
            result["status"] = "javac-failed"
            result["javac_errors"] = [line for line in log.splitlines() if ": error: " in line]
            return result

    report_path = ctx.out / "reports" / source["name"] / f"{unit['name']}.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    cmd = [str(ctx.brolgac), "--no-project", "--check", "--format=json", "--stdlib", str(ctx.stdlib)]
    if source["tier"] == "apps" and not ctx.whole_own:
        check_paths = [str(classes), *classpath]
        cmd += [f"--main={unit['main']}", "-cp", os.pathsep.join(check_paths)]
        result["main"] = unit["main"]
    else:
        cmd.append(str(classes))
    with open(report_path, "w") as stdout, open(work / "check.stderr", "w") as stderr:
        try:
            proc = subprocess.run(cmd, stdout=stdout, stderr=stderr, timeout=CHECK_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            result["status"] = "check-timeout"
            result["exit_code"] = None
            result["stderr"] = [f"no result after {CHECK_TIMEOUT_SECONDS} s"]
            return result
    if proc.returncode != 0 and not (source["tier"] == "apps" and not ctx.whole_own
                                     and proc.returncode == corpus_lib.EXIT_UNSUPPORTED):
        stderr_text = corpus_lib.scrub((work / "check.stderr").read_text(), scrub_paths)
        result["status"] = "check-failed"
        result["exit_code"] = proc.returncode
        result["stderr"] = corpus_lib.first_lines(stderr_text, 20)
        return result
    report = json.loads(report_path.read_text())
    if "summary" not in report:
        stderr_text = corpus_lib.scrub((work / "check.stderr").read_text(), scrub_paths)
        result["status"] = "check-failed"
        result["exit_code"] = proc.returncode
        result["stderr"] = corpus_lib.first_lines(stderr_text, 20)
        return result
    result["report"] = report
    result["would_refuse_build"] = proc.returncode == corpus_lib.EXIT_UNSUPPORTED
    result["status"] = "ok"
    return result


LEFT_OUT_KEYS = {"classes", "reason"}


def check_left_out(source):
    """Validates `left_out` entries on each unit of `source`."""
    for unit in source["unit"]:
        for entry in unit.get("left_out", []):
            if not isinstance(entry, dict) or set(entry) != LEFT_OUT_KEYS:
                raise SystemExit(f"{source['name']}/{unit['name']}: bad left_out entry {entry}")
            classes = entry["classes"]
            reason = entry["reason"]
            if (not isinstance(classes, list) or not classes
                    or not all(isinstance(c, str) and c for c in classes)):
                raise SystemExit(f"{source['name']}/{unit['name']}: left_out classes must be nonempty strings")
            if not isinstance(reason, str) or not reason.strip():
                raise SystemExit(f"{source['name']}/{unit['name']}: left_out reason must be a nonempty string")


def is_left_out(class_name, entries):
    """True when `class_name` matches a recorded left_out class or trailing-slash package prefix."""
    return any(
        class_name.startswith(pattern) if pattern.endswith("/") else class_name == pattern
        for entry in entries
        for pattern in entry["classes"]
    )


def unrecorded_missing_dependencies(source, unit, report):
    """Sorted missing non-JDK classes in `report` not covered by `unit`'s `left_out` entries."""
    entries = unit.get("left_out", [])
    return sorted(
        dep["class"]
        for dep in report["missing_dependencies"]
        if not is_left_out(dep["class"], entries)
    )


# ---------------------------------------------------------------------------------------------
# Aggregation


def gap_key(gap):
    return json.dumps({"category": gap["category"], "kind": gap["kind"]}, sort_keys=True)


def is_input_class_gap(gap):
    """A member not found on a class that is present in the input and outside the JDK."""
    kind = gap["kind"]
    return (
        kind["type"] in UNRESOLVED_MEMBER_TYPES
        and kind["missing_class"] is None
        and not kind["owner"].startswith(("java/", "javax/", "jdk/", "brolga/internal/"))
    )


def merge_gaps(gap_lists):
    """Sums ranked gaps from several reports. Each item of gap_lists is (label, ranked_gaps)."""
    merged = {}
    for label, gaps in gap_lists:
        for gap in gaps:
            entry = merged.setdefault(gap_key(gap), {
                "category": gap["category"],
                "kind": gap["kind"],
                "program_classes": 0,
                "program_methods": 0,
                "occurrences": 0,
                "sources": set(),
            })
            entry["program_classes"] += gap["program_classes"]
            entry["program_methods"] += gap["program_methods"]
            entry["occurrences"] += gap["occurrences"]
            entry["sources"].add(label)
    ranked = sorted(merged.items(), key=lambda kv: (
        -kv[1]["program_classes"],
        -len(kv[1]["sources"]),
        -kv[1]["program_methods"],
        -kv[1]["occurrences"],
        kv[0],
    ))
    out = []
    for _, entry in ranked:
        entry["sources"] = sorted(entry["sources"])
        entry["description"] = corpus_lib.describe_kind(entry["kind"])
        out.append(entry)
    return out


def merge_missing(class_lists):
    """Sums missing-class reports. Each item of class_lists is (label, missing_class_reports)."""
    merged = {}
    for label, missing in class_lists:
        for entry in missing:
            acc = merged.setdefault(entry["class"], {
                "class": entry["class"], "program_classes": 0, "program_methods": 0, "sources": set(),
            })
            acc["program_classes"] += entry["program_classes"]
            acc["program_methods"] += entry["program_methods"]
            acc["sources"].add(label)
    ranked = sorted(merged.values(), key=lambda e: (
        -e["program_classes"], -len(e["sources"]), -e["program_methods"], e["class"],
    ))
    for entry in ranked:
        entry["sources"] = sorted(entry["sources"])
    return ranked


def summarize_source(source, unit_results):
    ok = [r for r in unit_results if r["status"] == "ok"]
    totals = defaultdict(int)
    for r in ok:
        s = r["report"]["summary"]
        for key in ("program_classes_clean", "program_classes_total", "program_methods_clean",
                    "program_methods_total", "program_findings"):
            totals[key] += s[key]
    label = source["name"]
    gaps = merge_gaps([(label, r["report"]["ranked_gaps"]) for r in ok])
    missing_jdk = merge_missing([(label, r["report"]["missing_jdk_classes"]) for r in ok])
    missing_deps = merge_missing([(label, r["report"]["missing_dependencies"]) for r in ok])
    return {
        "name": source["name"],
        "tier": source["tier"],
        "kind": source["kind"],
        "commit": source["commit"],
        "units": len(unit_results),
        "units_checked": len(ok),
        **({"main_classes": [r["main"] for r in ok],
            "would_refuse_build": any(r["would_refuse_build"] for r in ok)}
           if source["tier"] == "apps" and any("main" in r for r in ok) else {}),
        "source_files": sum(r["source_files"] for r in unit_results),
        **totals,
        "missing_jdk_classes": len(missing_jdk),
        "missing_dependencies": len(missing_deps),
        "distinct_gaps": len(gaps),
        "compiler_gaps": [g for g in gaps if g["kind"]["type"] in COMPILER_GAP_TYPES],
        "input_class_gaps": [g for g in gaps if is_input_class_gap(g)],
        "top_gaps": gaps[:TOP_GAPS_PER_SOURCE],
        "failures": [failure_record(r) for r in unit_results if r["status"] != "ok"],
    }


def failure_record(r):
    record = {"unit": r["unit"], "status": r["status"]}
    if r["status"] == "javac-failed":
        record["javac_errors"] = r["javac_errors"]
    else:
        record["exit_code"] = r["exit_code"]
        record["stderr"] = r["stderr"]
    return record


def package_of(class_name, strip):
    package = class_name.rsplit("/", 1)[0] if "/" in class_name else "(default)"
    if strip and package.startswith(strip.rstrip("/")):
        package = package[len(strip):] or "(root)"
    return package.replace("/", ".")


def dependency_group(class_name):
    return ".".join(class_name.split("/")[:3])


def library_breakdown(source, unit_results):
    """Per-package counts and coupling for a library source."""
    strip = source.get("report", {}).get("strip_package_prefix", "")
    packages = {}

    def pkg(name):
        return packages.setdefault(package_of(name, strip), {
            "package": package_of(name, strip),
            "classes_clean": 0, "classes_total": 0, "methods_clean": 0, "methods_total": 0,
            "findings": 0, "compiler_findings": 0,
            "missing_jdk_refs": set(), "dependency_refs": defaultdict(set),
        })

    for r in unit_results:
        if r["status"] != "ok":
            continue
        for cls in r["report"]["program_classes"]:
            p = pkg(cls["class"])
            p["classes_total"] += 1
            p["methods_clean"] += cls["methods_clean"]
            p["methods_total"] += cls["methods_total"]
            findings = [f for m in cls["methods"] for f in m["findings"]]
            if not findings:
                p["classes_clean"] += 1
            p["findings"] += len(findings)
            p["compiler_findings"] += sum(f["kind"]["type"] in COMPILER_GAP_TYPES for f in findings)
        for missing in r["report"]["missing_jdk_classes"]:
            for loc in missing["referenced_by"]:
                pkg(loc["class"])["missing_jdk_refs"].add(missing["class"])
        for missing in r["report"]["missing_dependencies"]:
            for loc in missing["referenced_by"]:
                pkg(loc["class"])["dependency_refs"][dependency_group(missing["class"])].add(loc["class"])

    rows = []
    for name in sorted(packages):
        p = packages[name]
        rows.append({
            **{k: v for k, v in p.items() if k not in ("missing_jdk_refs", "dependency_refs")},
            "missing_jdk_classes": len(p["missing_jdk_refs"]),
            "coupled_classes": {g: len(c) for g, c in sorted(p["dependency_refs"].items())},
        })
    return rows


# ---------------------------------------------------------------------------------------------
# Output


def md_table(header, rows):
    lines = ["| " + " | ".join(header) + " |", "| " + " | ".join("---" for _ in header) + " |"]
    lines += ["| " + " | ".join(str(c).replace("|", "\\|") for c in row) + " |" for row in rows]
    return "\n".join(lines)


def ratio(clean, total):
    return f"{clean} / {total}"


def gap_rows(gaps, with_sources):
    rows = []
    for i, g in enumerate(gaps, 1):
        row = [i, f"`{g['description']}`", g["program_classes"], g["program_methods"], g["occurrences"]]
        if with_sources:
            row.insert(2, len(g["sources"]))
        rows.append(row)
    return rows


INPUT_CLASS_NOTE = ("Members called or read on a class that is in the input, outside the JDK, and "
                    "not found there, so the compiler does not resolve the member the way the "
                    "JVM does (through superclasses, superinterfaces, or `Object`).")


def render_markdown(sources, merged_gaps, merged_missing, merged_compiler, libraries,
                    app_reachable=False, excluded=(), app_whole=False):
    title = ("# Corpus Applications Reachable Check" if app_reachable else
             "# Corpus Applications Own Classes Check" if app_whole else "# Corpus Check Baseline")
    out = [title, ""]
    if app_reachable:
        out.append("`brolgac --check --main` from each pinned app entry, with its classes and pinned jars. "
                   "Class and method counts cover reachable input classes, including dependency jars.")
    elif app_whole:
        out.append("`brolgac --check` over each app's compiled classes without dependency jars. "
                   "Classes and methods count the app's own input classes.")
    else:
        out.append("`brolgac --check` over every manifest unit, against the stdlib (jstdlib and classlib). Classes and methods "
                   "count program classes only.")
    out.append("")
    out.append("## Sources")
    out.append("")
    headers = ["Source", "Tier", "Commit", "Java files", "Units checked", "Classes clean", "Methods clean", "Findings",
               "Distinct gaps", "Missing JDK classes", "Missing third-party classes"]
    if app_reachable:
        headers += ["Build refused"]
    rows = []
    for s in sources:
        row = [s["name"], s["tier"], s["commit"][:12], s["source_files"], ratio(s["units_checked"], s["units"]),
               ratio(s.get("program_classes_clean", 0), s.get("program_classes_total", 0)),
               ratio(s.get("program_methods_clean", 0), s.get("program_methods_total", 0)),
               s.get("program_findings", 0), s["distinct_gaps"], s["missing_jdk_classes"],
               s["missing_dependencies"]]
        if app_reachable:
            row += ["failed" if s["failures"] else "yes" if s["would_refuse_build"] else "no"]
        rows.append(row)
    out.append(md_table(
        headers,
        rows,
    ))
    out.append("")

    if app_reachable or app_whole:
        out += ["## Excluded candidates", ""]
        out.append(md_table(["Candidate", "Repository", "Commit", "Reason"],
                            [[s["name"], s["repository"], s["commit"][:12], s["reason"]]
                             for s in excluded]))
        out.append("")

    failures = [(s["name"], f) for s in sources for f in s["failures"]]
    out.append("## Failures")
    out.append("")
    if not failures:
        out.append("None.")
    for name, f in failures:
        out.append(f"### {name} / {f['unit']}: {f['status']}")
        out.append("")
        out.append("```")
        if f["status"] == "javac-failed":
            out.extend(f["javac_errors"])
        else:
            if f["exit_code"] is not None:
                out.append(f"exit code {f['exit_code']}")
            out.extend(f["stderr"])
        out.append("```")
        out.append("")
    out.append("")

    program_names = [s["name"] for s in sources if s["kind"] == "program"]
    out.append(f"## Merged Ranked Gaps (Corpus Programs, Top {TOP_MERGED_GAPS})")
    out.append("")
    out.append(f"Across {', '.join(program_names)}. Ranked by program classes, then sources, "
               f"methods and occurrences. {len(merged_gaps)} distinct gaps in all.")
    out.append("")
    out.append(md_table(["#", "Gap", "Sources", "Classes", "Methods", "Occurrences"],
                        gap_rows(merged_gaps[:TOP_MERGED_GAPS], True)))
    out.append("")
    out.append(f"## Merged Missing JDK Classes (Corpus Programs, Top {TOP_MISSING_CLASSES})")
    out.append("")
    out.append(f"{len(merged_missing)} classes in all.")
    out.append("")
    out.append(md_table(["#", "Class", "Sources", "Classes", "Methods"],
                        [[i, f"`{m['class']}`", len(m["sources"]), m["program_classes"], m["program_methods"]]
                         for i, m in enumerate(merged_missing[:TOP_MISSING_CLASSES], 1)]))
    out.append("")
    out.append("## Compiler Gaps (Corpus Programs)")
    out.append("")
    out.append("Instructions, bootstraps, constants and handle kinds. Every distinct one is listed.")
    out.append("")
    if merged_compiler:
        out.append(md_table(["#", "Gap", "Sources", "Classes", "Methods", "Occurrences"],
                            gap_rows(merged_compiler, True)))
    else:
        out.append("None.")
    out.append("")

    merged_input = [g for g in merged_gaps if is_input_class_gap(g)]
    out.append("## Members Not Found on Input Classes (Corpus Programs)")
    out.append("")
    out.append(INPUT_CLASS_NOTE + " Every distinct one is listed.")
    out.append("")
    if merged_input:
        out.append(md_table(["#", "Gap", "Sources", "Classes", "Methods", "Occurrences"],
                            gap_rows(merged_input, True)))
    else:
        out.append("None.")
    out.append("")

    out.append("## Per Source")
    out.append("")
    for s in sources:
        out.append(f"### {s['name']}")
        out.append("")
        if not s["top_gaps"]:
            out.append("No gaps." if s["units_checked"] else "Not checked.")
            out.append("")
            continue
        out.append(md_table(["#", "Gap", "Classes", "Methods", "Occurrences"],
                            gap_rows(s["top_gaps"], False)))
        out.append("")

    for lib in libraries:
        out.append(f"## Library: {lib['name']}")
        out.append("")
        s = lib["source"]
        out.append(f"Classes clean {ratio(s.get('program_classes_clean', 0), s.get('program_classes_total', 0))}, "
                   f"methods clean {ratio(s.get('program_methods_clean', 0), s.get('program_methods_total', 0))}, "
                   f"{s.get('program_findings', 0)} findings in {s['distinct_gaps']} distinct gaps.")
        out.append("")
        out.append("### Compiler Gaps")
        out.append("")
        if s["compiler_gaps"]:
            out.append(md_table(["#", "Gap", "Classes", "Methods", "Occurrences"],
                                gap_rows(s["compiler_gaps"], False)))
        else:
            out.append("None.")
        out.append("")
        out.append(f"### Members Not Found on Input Classes (Top {TOP_MERGED_GAPS})")
        out.append("")
        out.append(f"{INPUT_CLASS_NOTE} {len(s['input_class_gaps'])} distinct members in all.")
        out.append("")
        if s["input_class_gaps"]:
            out.append(md_table(["#", "Gap", "Classes", "Methods", "Occurrences"],
                                gap_rows(s["input_class_gaps"][:TOP_MERGED_GAPS], False)))
        else:
            out.append("None.")
        out.append("")
        groups = sorted({g for row in lib["packages"] for g in row["coupled_classes"]})
        out.append("### Per Package")
        out.append("")
        out.append("Coupling columns count the package's classes that reference each missing "
                   "third-party package.")
        out.append("")
        out.append(md_table(
            ["Package", "Classes clean", "Methods clean", "Findings", "Compiler findings",
             "Missing JDK classes", *[f"`{g}`" for g in groups]],
            [[row["package"], ratio(row["classes_clean"], row["classes_total"]),
              ratio(row["methods_clean"], row["methods_total"]), row["findings"],
              row["compiler_findings"], row["missing_jdk_classes"],
              *[row["coupled_classes"].get(g, "") for g in groups]] for row in lib["packages"]],
        ))
        out.append("")
        out.append(f"### Ranked Gaps (Top {TOP_MERGED_GAPS})")
        out.append("")
        out.append(md_table(["#", "Gap", "Classes", "Methods", "Occurrences"],
                            gap_rows(lib["gaps"][:TOP_MERGED_GAPS], False)))
        out.append("")
        out.append(f"### Missing JDK Classes (Top {TOP_MISSING_CLASSES})")
        out.append("")
        out.append(md_table(["#", "Class", "Classes", "Methods"],
                            [[i, f"`{m['class']}`", m["program_classes"], m["program_methods"]]
                             for i, m in enumerate(lib["missing_jdk"][:TOP_MISSING_CLASSES], 1)]))
        out.append("")
        out.append("### Missing Third-Party Classes by Package")
        out.append("")
        by_group = defaultdict(lambda: {"classes": 0, "referencing": 0})
        for m in lib["missing_deps"]:
            g = by_group[dependency_group(m["class"])]
            g["classes"] += 1
            g["referencing"] += m["program_classes"]
        out.append(md_table(["Package", "Missing classes", "Referencing class count (summed)"],
                            [[f"`{g}`", v["classes"], v["referencing"]] for g, v in sorted(by_group.items())]))
        out.append("")
    return "\n".join(out).rstrip() + "\n"


class Context:
    pass


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--only", nargs="+", default=[])
    parser.add_argument("--tier", help="check only sources in this corpus tier")
    parser.add_argument("--exclude-tier", help="leave out sources in this corpus tier")
    parser.add_argument("--whole-own", action="store_true",
                        help="check all compiled app classes without dependency jars")
    parser.add_argument("--jobs", type=int, default=4)
    args = parser.parse_args()

    manifest = corpus_lib.load_manifest()
    sources = corpus_lib.select_sources(manifest, args.only)
    for source in sources:
        check_left_out(source)
    if not args.tier and not args.only:
        sources = [source for source in sources if source["tier"] != "apps"]
    if args.tier:
        sources = [source for source in sources if source["tier"] == args.tier]
    if args.exclude_tier:
        sources = [source for source in sources if source["tier"] != args.exclude_tier]
    if any(source["tier"] == "apps" for source in sources) and any(
            source["tier"] != "apps" for source in sources):
        raise SystemExit("check apps separately with --tier apps")
    if args.out.exists():
        raise SystemExit(f"{args.out} exists; remove it or choose another --out")

    ctx = Context()
    ctx.out = args.out.resolve()
    ctx.cache = args.cache.resolve()
    ctx.jars = corpus_lib.jars_by_name(manifest)
    ctx.whole_own = args.whole_own
    corpus_lib.verify_inputs(ctx.cache, sources, ctx.jars)
    ctx.brolgac = args.brolgac.resolve() if args.brolgac else corpus_lib.build_release(["brolgac"]) / "brolgac"
    ctx.out.mkdir(parents=True)
    ctx.stdlib = corpus_lib.compile_stdlib(ctx.brolgac, ctx.out)

    jobs = [(source, unit) for source in sources for unit in source["unit"]]
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futures = [pool.submit(check_unit, ctx, source, unit) for source, unit in jobs]
        results = []
        for (source, unit), future in zip(jobs, futures):
            result = future.result()
            print(f"{source['name']}/{unit['name']}: {result['status']}", flush=True)
            results.append(result)

    by_source = defaultdict(list)
    for r in results:
        by_source[r["source"]].append(r)
    summaries = [summarize_source(s, by_source[s["name"]]) for s in sources]

    program_results = [r for s in sources if s["kind"] == "program"
                       for r in by_source[s["name"]] if r["status"] == "ok"]
    merged_gaps = merge_gaps([(r["source"], r["report"]["ranked_gaps"]) for r in program_results])
    merged_missing = merge_missing([(r["source"], r["report"]["missing_jdk_classes"]) for r in program_results])
    merged_compiler = [g for g in merged_gaps if g["kind"]["type"] in COMPILER_GAP_TYPES]

    libraries = []
    for s, summary in zip(sources, summaries):
        if s["kind"] != "library":
            continue
        ok = [r for r in by_source[s["name"]] if r["status"] == "ok"]
        libraries.append({
            "name": s["name"],
            "source": summary,
            "packages": library_breakdown(s, by_source[s["name"]]),
            "gaps": merge_gaps([(s["name"], r["report"]["ranked_gaps"]) for r in ok]),
            "missing_jdk": merge_missing([(s["name"], r["report"]["missing_jdk_classes"]) for r in ok]),
            "missing_deps": merge_missing([(s["name"], r["report"]["missing_dependencies"]) for r in ok]),
        })

    apps_selected = bool(sources) and all(source["tier"] == "apps" for source in sources)
    app_reachable = apps_selected and not args.whole_own
    app_whole = apps_selected and args.whole_own
    excluded = manifest["excluded"] if apps_selected else []
    summary = {
        "schema_version": 1,
        "sources": summaries,
        **({"excluded": excluded} if apps_selected else {}),
        "merged_gaps": merged_gaps,
        "merged_missing_jdk_classes": merged_missing,
        "libraries": [{k: v for k, v in lib.items() if k != "source"} for lib in libraries],
    }
    (ctx.out / "summary.json").write_text(json.dumps(summary, indent=2, sort_keys=True) + "\n")
    (ctx.out / "summary.md").write_text(
        render_markdown(summaries, merged_gaps, merged_missing, merged_compiler, libraries,
                        app_reachable, excluded, app_whole))
    print(f"wrote {ctx.out / 'summary.md'}")
    if app_reachable:
        units_by_key = {(s["name"], u["name"]): (s, u) for s in sources for u in s["unit"]}
        unrecorded = []
        for r in results:
            if r["status"] != "ok":
                continue
            source, unit = units_by_key[(r["source"], r["unit"])]
            for missing_cls in unrecorded_missing_dependencies(source, unit, r["report"]):
                unrecorded.append(f"{source['name']}/{unit['name']}: {missing_cls}")
        if unrecorded:
            raise SystemExit("unrecorded missing dependencies:\n" + "\n".join(unrecorded))


def selftest():
    good = {"name": "a", "unit": [{"name": "app", "left_out": [
        {"classes": ["org/example/Opt", "org/example/pkg/"], "reason": "optional dependency"},
    ]}]}
    check_left_out(good)
    unit = good["unit"][0]
    assert unrecorded_missing_dependencies(good, unit, {
        "missing_dependencies": [
            {"class": "org/example/Opt"},
            {"class": "org/example/pkg/Sub"},
        ]
    }) == []
    assert unrecorded_missing_dependencies(good, unit, {
        "missing_dependencies": [
            {"class": "org/example/OptSub"},
            {"class": "org/example/pkg2/Sub"},
            {"class": "org/other/Dep"},
        ]
    }) == ["org/example/OptSub", "org/example/pkg2/Sub", "org/other/Dep"]
    for bad_entry in (
        {"classes": ["a/B"]},
        {"classes": [], "reason": "x"},
        {"classes": [""], "reason": "x"},
        {"classes": ["a/B"], "reason": " "},
        {"classes": ["a/B"], "reason": "x", "extra": 1},
    ):
        try:
            check_left_out({"name": "a", "unit": [{"name": "app", "left_out": [bad_entry]}]})
        except SystemExit:
            pass
        else:
            raise AssertionError(f"bad left_out entry was accepted: {bad_entry}")
    # A kind that describe_kind has no sentence for keeps all it says.
    assert corpus_lib.describe_kind({"type": "NewKind", "owner": "a/B", "method": "m"}) == "NewKind (method m, owner a/B)"
    assert corpus_lib.describe_kind({"type": "NewKind"}) == "NewKind"
    print("corpus_check selftest passed")


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        selftest()
    else:
        main()
