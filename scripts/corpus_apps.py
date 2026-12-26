#!/usr/bin/env python3
"""Run the opt-in corpus apps check and compare each result with its committed baseline."""

import argparse
import copy
import errno
import hashlib
import json
import pathlib
import subprocess
import sys
import tempfile
import uuid
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
import corpus_check  # noqa: E402

BASELINE = corpus_lib.REPO / "tests" / "corpus" / "apps-baseline.json"


def results(summary):
    gaps = {source["name"]: [] for source in summary["sources"]}
    for gap in summary["merged_gaps"]:
        item = {"category": gap["category"], "kind": gap["kind"]}
        for name in gap["sources"]:
            gaps[name].append(item)
    return {source["name"]: {
        "would_refuse_build": source["would_refuse_build"],
        "gaps": sorted(gaps[source["name"]], key=lambda g: json.dumps(g, sort_keys=True)),
    } for source in summary["sources"] if not source["failures"] and source["units_checked"] == source["units"]}


def compare(actual, expected):
    differences = []
    for name in sorted(actual.keys() | expected.keys()):
        if name not in actual or name not in expected:
            differences.append(f"{name}: {'missing result' if name not in actual else 'not in baseline'}")
            continue
        a, e = actual[name], expected[name]
        if a["would_refuse_build"] != e["would_refuse_build"]:
            differences.append(f"{name}: build refused {e['would_refuse_build']} -> {a['would_refuse_build']}")
        a_gaps = {json.dumps(g, sort_keys=True) for g in a["gaps"]}
        e_gaps = {json.dumps(g, sort_keys=True) for g in e["gaps"]}
        for gap in sorted(a_gaps - e_gaps):
            differences.append(f"{name}: added gap {gap}")
        for gap in sorted(e_gaps - a_gaps):
            differences.append(f"{name}: removed gap {gap}")
    return differences


def validate_complete(manifest, summary, expected):
    apps = [source for source in manifest["source"] if source["tier"] == "apps"]
    names = [source["name"] for source in apps]
    reported = [source["name"] for source in summary["sources"]]
    if not names or len(names) != len(set(names)) or len(reported) != len(set(reported)):
        raise SystemExit("apps check needs nonempty, unique manifest and summary app names")
    if set(names) != set(reported) or set(names) != set(expected):
        raise SystemExit("apps in manifest, summary and baseline differ")
    by_name = {source["name"]: source for source in apps}
    for row in summary["sources"]:
        source = by_name[row["name"]]
        count = len(source["unit"])
        mains = [unit["main"] for unit in source["unit"]]
        if (row["tier"] != "apps" or count <= 0 or row["units"] != count
                or row["units_checked"] != count or row.get("main_classes") != mains
                or row["failures"]):
            raise SystemExit(f"{row['name']}: incomplete apps check")


def unique_object(pairs):
    value = {}
    for key, item in pairs:
        if key in value:
            raise ValueError(f"duplicate JSON key: {key}")
        value[key] = item
    return value


def selftest():
    manifest = corpus_lib.load_manifest()
    for changed in ("overlap", "missing"):
        bad = copy.deepcopy(manifest)
        if changed == "overlap":
            bad["excluded"][0]["name"] = next(s["name"] for s in bad["source"] if s["tier"] == "apps")
        else:
            bad["excluded"].pop()
        try:
            corpus_lib.check_candidates(bad)
        except SystemExit:
            pass
        else:
            raise AssertionError(f"{changed} was accepted")
    a = {"app": {"would_refuse_build": True, "gaps": [{"kind": "a"}]}}
    assert not compare(a, a)
    assert "build refused" in compare(a, {"app": {"would_refuse_build": False,
                                                 "gaps": [{"kind": "a"}]}})[0]
    assert "added gap" in compare(a, {"app": {"would_refuse_build": True, "gaps": []}})[0]
    app = next(s for s in manifest["source"] if s["name"] == "MDTool")
    empty_report = {"sources": [{"name": "MDTool", "tier": "apps", "units": 0,
                                 "units_checked": 0, "main_classes": [], "failures": [],
                                 "would_refuse_build": False}], "merged_gaps": []}
    bad = copy.deepcopy(manifest)
    next(s for s in bad["source"] if s["name"] == "MDTool")["unit"] = []
    assert not compare(results(empty_report), {"MDTool": {"would_refuse_build": False, "gaps": []}})
    for candidate, report, expected in (
            (bad, empty_report, {"MDTool": {"would_refuse_build": False, "gaps": []}}),
            ({"source": []}, {"sources": [], "merged_gaps": []}, {})):
        try:
            validate_complete(candidate, report, expected)
        except SystemExit:
            pass
        else:
            raise AssertionError("incomplete apps run was accepted")
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        cache = [root / "cache.jar", root / "sibling.jar"]
        for path in cache:
            path.write_bytes(b"pinned jar")
        cache_state = lambda: [(hashlib.sha256(path.read_bytes()).hexdigest(), path.stat().st_nlink)
                               for path in cache]
        original = cache_state()
        ctx = type("Context", (), {"out": root})()
        source = {"name": app["name"], "tier": "apps"}
        unit = {"name": "unit"}
        for copy_path in (False, True):
            for failure in (False, True, "partial"):
                def staged(*_args):
                    (root / "work" / "MDTool" / "unit").mkdir(parents=True, exist_ok=True)
                    original_link = corpus_check.os.link
                    calls = 0
                    def link(src, dst):
                        nonlocal calls
                        calls += 1
                        if failure == "partial" and calls == 2:
                            raise OSError(errno.EACCES, "staging failed")
                        if copy_path:
                            raise OSError(errno.EXDEV, "cross-device")
                        return original_link(src, dst)
                    with mock.patch.object(corpus_check.os, "link", side_effect=link):
                        corpus_check.stage_app_jars([str(path) for path in cache],
                                                    root / "work" / "MDTool" / "unit" / "jars")
                    if failure:
                        raise RuntimeError("unit failed")
                    return {"status": "ok"}
                with mock.patch.object(corpus_check, "_check_unit", side_effect=staged):
                    try:
                        corpus_check.check_unit(ctx, source, unit)
                    except (RuntimeError, OSError):
                        assert failure
                assert not (root / "work" / "MDTool" / "unit" / "jars").exists()
                assert cache_state() == original
    print("corpus apps selftest passed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--out", type=pathlib.Path,
                        default=corpus_lib.REPO / "target" / f"corpus-apps-{uuid.uuid4().hex}")
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--jobs", type=int, default=4)
    args = parser.parse_args()
    manifest = corpus_lib.load_manifest()
    apps = [source for source in manifest["source"] if source["tier"] == "apps"]
    if not args.cache.is_dir():
        raise SystemExit(f"apps cache missing at {args.cache}; run scripts/guards/corpus_fetch.py --tier apps --cache {args.cache}")
    corpus_lib.verify_inputs(args.cache, apps, corpus_lib.jars_by_name(manifest))
    cmd = [sys.executable, str(corpus_lib.REPO / "scripts" / "corpus_check.py"),
           "--cache", str(args.cache), "--out", str(args.out), "--tier", "apps",
           "--jobs", str(args.jobs)]
    if args.brolgac:
        cmd.extend(["--brolgac", str(args.brolgac)])
    subprocess.run(cmd, check=True)
    summary = json.loads((args.out / "summary.json").read_text())
    expected = json.loads(BASELINE.read_text(), object_pairs_hook=unique_object)["apps"]
    validate_complete(manifest, summary, expected)
    differences = compare(results(summary), expected)
    if differences:
        raise SystemExit("apps baseline changed:\n" + "\n".join(differences))
    print(f"apps baseline matches: {len(expected)} apps")


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        selftest()
    else:
        main()
