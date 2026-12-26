#!/usr/bin/env python3
"""Reports which public and protected library members have no test comparing them with the JVM.

usage: member_tests.py [--brolgac BIN] [--stdlib DIR]
                       [--jdkparity DIR] [--jdkparity-report XML ...]
                       [--jdkparity-classes DIR]
                       [--demand-cache DIR | --demand-members TSV]
                       [--apps-members TSV] [--out DIR] [--report MD] [--top N]
       member_tests.py selftest

Reuses `demand_coverage.py`'s class file reader and lineage resolution, and `changed_tests.py`'s
differential test reader. Writes the complete per-member table to `<out>/members.tsv` (default
`target/member-tests/members.tsv`) and the readable summary to `--report` (default
`tests/status/member-tests.md`).

Nothing here reads OpenJDK source or OpenJDK test bodies. OpenJDK test class files are not stored
by `jtreg_run.py` (decision 0014), so that column is omitted unless produced separately.
"""

import argparse
import collections
import concurrent.futures
import dataclasses
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import tomllib
import xml.etree.ElementTree as ET
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import changed_tests  # noqa: E402
import corpus_lib  # noqa: E402
import demand_coverage  # noqa: E402

REPO = corpus_lib.REPO
DEFAULT_JDKPARITY = REPO.parent / "jdkparity"
DEFAULT_REPORT = REPO / "tests" / "status" / "member-tests.md"
ACC_PUBLIC = demand_coverage.ACC_PUBLIC
ACC_PROTECTED = demand_coverage.ACC_PROTECTED
ACC_STATIC = demand_coverage.ACC_STATIC
ACC_BRIDGE = 0x0040
ACC_INTERFACE = 0x0200
ACC_SYNTHETIC = 0x1000
JDK_PREFIXES = demand_coverage.JDK_PREFIXES
POLYMORPHIC = demand_coverage.POLYMORPHIC
HARNESS_CLASS_PREFIXES = ("Check",)


# ---- library surface & resolution -------------------------------------------------------------

def is_surface_access(access):
    return bool(access & (ACC_PUBLIC | ACC_PROTECTED)) and not bool(access & (ACC_BRIDGE | ACC_SYNTHETIC))


class LibraryIndex:
    """Our library's public and protected JDK members, plus JVMS-style and interface resolution."""

    def __init__(self, stdlib_dir, polymorphic=None):
        self.classes = {}
        for path in sorted(pathlib.Path(stdlib_dir).rglob("*.class")):
            cls = demand_coverage.ClassFile(path.read_bytes())
            self.classes[cls.name] = cls
        self.polymorphic = polymorphic if polymorphic is not None else set()
        self.is_interface = {name for name, cls in self.classes.items() if cls.access & ACC_INTERFACE}
        self.members = {}
        self.surface = []
        self.surface_set = set()
        self.skipped_bridge_or_synthetic = 0
        self.non_public_owners = set()
        self.package_private_surface_members = 0

        for owner in sorted(self.classes):
            cls = self.classes[owner]
            table = {}
            is_jdk = owner.startswith(JDK_PREFIXES)
            is_public_owner = bool(cls.access & ACC_PUBLIC)
            for is_field, entries in ((True, cls.fields), (False, cls.methods)):
                for access, name, desc, _ in entries:
                    if is_jdk and (access & (ACC_PUBLIC | ACC_PROTECTED)):
                        if access & (ACC_BRIDGE | ACC_SYNTHETIC):
                            self.skipped_bridge_or_synthetic += 1
                    static = bool(access & ACC_STATIC)
                    key = (name, desc, is_field)
                    table[key] = (access, static)
                    if is_jdk and is_surface_access(access):
                        if not is_public_owner:
                            self.non_public_owners.add(owner)
                            self.package_private_surface_members += 1
                        norm_desc = POLYMORPHIC if (not is_field and (owner, name) in self.polymorphic) else desc
                        member = (owner, name, norm_desc, static, is_field)
                        if member not in self.surface_set:
                            self.surface_set.add(member)
                            self.surface.append(member)
            self.members[owner] = table
        self.surface.sort()
        self._lineage_cache = {}
        self._interface_impls = self._build_interface_impls()

    def lineage(self, owner):
        cached = self._lineage_cache.get(owner)
        if cached is not None:
            return cached
        chain, interfaces = [], []
        current = owner
        seen = set()
        while current is not None and current not in seen:
            seen.add(current)
            chain.append(current)
            cls = self.classes.get(current)
            if cls is None:
                break
            interfaces.extend(cls.interfaces)
            current = cls.superclass
        while interfaces:
            name = interfaces.pop(0)
            if name not in seen:
                seen.add(name)
                chain.append(name)
                if name in self.classes:
                    interfaces.extend(self.classes[name].interfaces)
        self._lineage_cache[owner] = chain
        return chain

    def _build_interface_impls(self):
        """Maps (interface, name, desc) -> sorted list of non-interface overriding surface members."""
        by_iface = collections.defaultdict(list)
        for owner in sorted(self.classes):
            if owner in self.is_interface or not owner.startswith(JDK_PREFIXES):
                continue
            super_ifaces = [c for c in self.lineage(owner) if c in self.is_interface]
            if not super_ifaces:
                continue
            for (name, desc, is_field), (access, static) in sorted(self.members[owner].items()):
                if is_field or static or name == "<init>" or not is_surface_access(access):
                    continue
                norm_desc = POLYMORPHIC if (owner, name) in self.polymorphic else desc
                member = (owner, name, norm_desc, False, False)
                if member not in self.surface_set:
                    continue
                for iface in super_ifaces:
                    by_iface[(iface, name, norm_desc)].append(member)
        return {k: sorted(set(v)) for k, v in by_iface.items()}

    def _external_ancestors(self, owner, extra_hierarchy):
        """Returns (jdk_superclasses, jdk_interfaces) reachable from a non-library class."""
        jdk_supers = []
        interfaces = []
        seen = set()
        current = owner
        while current is not None and current not in seen:
            seen.add(current)
            if current in self.classes:
                jdk_supers.append(current)
                break
            info = extra_hierarchy.get(current)
            if info is None:
                break
            sup, ifaces = info
            interfaces.extend(ifaces)
            current = sup
        jdk_ifaces = []
        seen_ifaces = set()
        while interfaces:
            name = interfaces.pop(0)
            if name in seen_ifaces:
                continue
            seen_ifaces.add(name)
            if name in self.classes:
                jdk_ifaces.append(name)
                continue
            info = extra_hierarchy.get(name)
            if info is not None:
                interfaces.extend(info[1])
        return jdk_supers, jdk_ifaces

    def _lookup_in_chain(self, chain, name, desc, static, is_field):
        for current in chain:
            info = self.members.get(current, {}).get((name, desc, is_field))
            if info is not None:
                access, member_static = info
                if not is_surface_access(access) or member_static != static:
                    return None
                norm_desc = POLYMORPHIC if (not is_field and (current, name) in self.polymorphic) else desc
                member = (current, name, norm_desc, static, is_field)
                return member if member in self.surface_set else None
            if name == "<init>":
                return None
        return None

    def resolve(self, site, extra_hierarchy=None):
        """Resolves a bytecode reference site to (direct_member | None, receiver_iface | None).

        `direct_member` is the declaring public/protected member in our library.
        `receiver_iface` is the library interface the call went through when the call is a
        non-static method call on an interface (so callers can record `via_iface` separately
        without falsely counting implementations as directly tested).
        """
        owner, name, desc, static, is_field = site
        if owner.startswith("["):
            return None, None
        extra_hierarchy = extra_hierarchy or {}

        if owner in self.classes:
            if not is_field and (owner, name) in self.polymorphic:
                member = (owner, name, POLYMORPHIC, static, False)
                return (member if member in self.surface_set else None), None
            direct = self._lookup_in_chain(self.lineage(owner), name, desc, static, is_field)
            iface = owner if (not is_field and not static and owner in self.is_interface) else None
            return direct, iface

        if owner in extra_hierarchy:
            jdk_supers, jdk_ifaces = self._external_ancestors(owner, extra_hierarchy)
            for sup in jdk_supers:
                direct = self._lookup_in_chain(self.lineage(sup), name, desc, static, is_field)
                if direct is not None:
                    return direct, None
            if name != "<init>":
                for iface in jdk_ifaces:
                    direct = self._lookup_in_chain(self.lineage(iface), name, desc, static, is_field)
                    if direct is not None:
                        recv_iface = iface if (not is_field and not static and iface in self.is_interface) else None
                        return direct, recv_iface
        return None, None

    def interface_targets(self, iface, direct_member):
        """Concrete/abstract non-interface library members that override a call through `iface`."""
        if iface is None or direct_member is None:
            return ()
        _, name, desc, static, is_field = direct_member
        if is_field or static:
            return ()
        return self._interface_impls.get((iface, name, desc), ())


def scan_class_blobs(blobs):
    """Returns (Counter of raw sites, extra_hierarchy dict) for an iterable of classfile bytes."""
    sites = collections.Counter()
    hierarchy = {}
    for data in blobs:
        cls = demand_coverage.ClassFile(data)
        hierarchy[cls.name] = (cls.superclass, list(cls.interfaces))
        found, _ = demand_coverage.references(cls, include_all=True)
        sites.update(found)
    return sites, hierarchy


def resolve_sites(index, sites, hierarchy):
    """Returns (direct_counts Counter, iface_members set of overriding members)."""
    direct = collections.Counter()
    via_iface = collections.Counter()
    for site, count in sites.items():
        member, iface = index.resolve(site, hierarchy)
        if member is None:
            continue
        direct[member] += count
        for target in index.interface_targets(iface, member):
            via_iface[target] += count
    return direct, via_iface


# ---- fixture discovery & compilation ----------------------------------------------------------

def jvm_comparing_tests(repo):
    """(literals_by_test, jvm_test_set) for differential tests that invoke the JVM oracle."""
    suite = changed_tests.Suite(repo)
    seeds = set()
    for module, items in suite.modules.items():
        for item in items:
            if (("oracle" in item.words and "java" in item.words)
                    or "real_java" in item.words
                    or "java_classpath" in item.words):
                seeds.add((module, item.name))
    literals = {}
    compares = set()
    for module, test in suite.tests():
        name = changed_tests.test_name(module, test)
        reached = suite.reached(module, test)
        literals[name] = set().union(*(item.strings for _, item in reached))
        if any((m, item.name) in seeds for m, item in reached):
            compares.add(name)
    return literals, compares


def discover_fixtures(repo):
    """(included_rel_paths, excluded_reasons) for fixture .java files named by JVM-comparing tests."""
    fixtures_dir = repo / "tests" / "fixtures"
    literals, compares = jvm_comparing_tests(repo)
    included = []
    excluded = collections.Counter()
    nested_findings = 0
    for path in sorted(fixtures_dir.rglob("*.java")):
        rel = path.relative_to(fixtures_dir).as_posix()
        parts = rel.split("/")
        # `changed_tests.fixture_tests` falls back to matching "findings" for nested lowercase dirs
        # such as `findings/changed-library/java/...`, which hold changed JDK stubs.
        if parts[0] == "findings" and len(parts) > 2:
            nested_findings += 1
            continue
        tests = changed_tests.fixture_tests(rel, literals)
        jvm_tests = [t for t in tests if t in compares]
        if not tests:
            excluded["unnamed"] += 1
        elif not jvm_tests:
            excluded["no_jvm_comparison"] += 1
        else:
            included.append(rel)
    if nested_findings:
        excluded["findings_nested"] = nested_findings
    return included, dict(sorted(excluded.items()))


def _javac_one(args):
    label, sources, out_dir, classpath, release = args
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    cmd = ["javac", *corpus_lib.JAVAC_FLAGS, "-d", str(out_dir)]
    if release is not None:
        cmd += ["--release", str(release)]
    if classpath:
        cmd += ["-cp", os.pathsep.join(str(p) for p in classpath)]
    cmd += [str(s) for s in sources]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        first = (proc.stderr.strip().splitlines() or ["javac failed"])[0]
        first = first.replace(str(REPO) + os.sep, "").replace(str(REPO), "<repo>")
        return label, False, [], first
    blobs = [p.read_bytes() for p in sorted(out_dir.rglob("*.class"))]
    return label, True, blobs, ""


def fixture_compile_units(fixtures_dir, included):
    """Groups fixtures into compilation units: (unit_name, [source_paths], [fixture_labels], release)."""
    by_rel = {rel: fixtures_dir / rel for rel in included}
    units = []
    staged = collections.defaultdict(list)
    grouped = collections.defaultdict(list)

    for rel in sorted(included):
        parts = rel.split("/")
        if len(parts) == 1 or (parts[0] in ("findings", "gaps") and len(parts) == 2):
            units.append((rel, [by_rel[rel]], [rel], None))
        elif parts[0] == "staged" and len(parts) >= 3:
            staged[parts[1]].append(rel)
        elif parts[0] == "tasks" and len(parts) == 2:
            units.append((rel, [by_rel[rel]], [rel], None))
        else:
            key = f"{parts[0]}/{parts[1]}" if len(parts) >= 3 and parts[1][:1].isupper() else parts[0]
            grouped[key].append(rel)

    for name, rels in sorted(staged.items()):
        units.append((f"staged/{name}", [by_rel[r] for r in sorted(rels)], sorted(rels), None))
    for key, rels in sorted(grouped.items()):
        units.append((key, [by_rel[r] for r in sorted(rels)], sorted(rels), None))
    return units


def compile_fixtures(repo, out_dir, jobs=None):
    """Returns (unit_results dict {fixture_name: (sites, hierarchy)}, stats dict)."""
    fixtures_dir = repo / "tests" / "fixtures"
    included, excluded = discover_fixtures(repo)
    units = fixture_compile_units(fixtures_dir, included)
    work = out_dir / "fixtures-classes"
    tasks_lib = sorted((fixtures_dir / "tasks" / "lib").rglob("*.java")) if (fixtures_dir / "tasks" / "lib").is_dir() else []
    jobs = jobs or min(os.cpu_count() or 4, 16)
    compiled = {}
    failed = []
    tasks_cp = []
    if tasks_lib:
        tasks_lib_out = work / "_tasks_lib"
        _, ok, _, err = _javac_one(("tasks/lib", tasks_lib, tasks_lib_out, [], None))
        if ok:
            tasks_cp = [tasks_lib_out]
        else:
            failed.append(("tasks/lib", err))

    def build_task(unit):
        unit_name, sources, _labels, release = unit
        slug = re.sub(r"[^A-Za-z0-9._-]", "_", unit_name)
        unit_out = work / slug
        if unit_name.startswith("tasks/") and tasks_cp:
            return unit_name, sources, unit_out, tasks_cp, release
        return unit_name, sources, unit_out, [], release

    # Compile staged units stage-by-stage so stage2 sees stage1 on classpath.
    simple_tasks = []
    staged_units = []
    for unit in units:
        if unit[0].startswith("staged/"):
            staged_units.append(unit)
        else:
            simple_tasks.append(build_task(unit))

    with concurrent.futures.ThreadPoolExecutor(jobs) as pool:
        for label, ok, blobs, err in pool.map(_javac_one, simple_tasks):
            if ok:
                compiled[label] = scan_class_blobs(blobs)
            else:
                failed.append((label, err))

    for unit_name, sources, _labels, _release in staged_units:
        slug = re.sub(r"[^A-Za-z0-9._-]", "_", unit_name)
        stage_root = work / slug
        stages = collections.defaultdict(list)
        for src in sources:
            rel = src.relative_to(fixtures_dir).as_posix()
            parts = rel.split("/")
            stages[parts[2] if len(parts) > 3 else "stage0"].append(src)
        prior_cp = []
        blobs = []
        ok_all = True
        for stage in sorted(stages):
            stage_out = stage_root / stage
            _, ok, stage_blobs, err = _javac_one((f"{unit_name}/{stage}", sorted(stages[stage]), stage_out, prior_cp, None))
            if not ok:
                failed.append((unit_name, err))
                ok_all = False
                break
            prior_cp.append(stage_out)
            blobs.extend(stage_blobs)
        if ok_all:
            compiled[unit_name] = scan_class_blobs(blobs)

    stats = {
        "included_files": len(included),
        "compile_units": len(units),
        "compiled_units": len(compiled),
        "failed_units": sorted(failed),
        "excluded": excluded,
    }
    return compiled, stats


# ---- jdkparity reports & classes --------------------------------------------------------------

@dataclasses.dataclass(frozen=True)
class ParityReportInfo:
    path: str
    commit: str
    total: int
    passed: int
    incidental_only: int
    failed: int
    compile_failed: int
    not_run: int


def read_jdkparity_reports(report_paths):
    """Returns (passing_files set, report_infos list, status_by_file dict).

    A suite counts as passing only when a report records at least one `<testcase>` and every
    testcase has status `match` or `exceeds-reference`.
    """
    status_by_file = {}
    infos = []
    for path in report_paths:
        path = pathlib.Path(path)
        root = ET.parse(path).getroot()
        commit = next(
            (p.get("value", "?") for p in root.findall("./properties/property")
             if p.get("name") == "target-setting:commit"),
            "?",
        )
        passed = incidental_only = failed = compile_failed = not_run = 0
        suites = root.findall("testsuite")
        for suite in suites:
            file_rel = suite.attrib["file"]
            cases = suite.findall("testcase")
            statuses = []
            non_inc_bad = False
            all_ok = len(cases) > 0
            for case in cases:
                props = {p.get("name"): p.get("value") for p in case.findall("./properties/property")}
                st = props.get("status", "?")
                tier = props.get("tier", "?")
                statuses.append(st)
                if st not in ("match", "exceeds-reference"):
                    all_ok = False
                    if tier != "incidental":
                        non_inc_bad = True
            if statuses and set(statuses) == {"not-run"}:
                state = "not-run"
                not_run += 1
            elif statuses and set(statuses) == {"compile-failed"}:
                state = "compile-failed"
                compile_failed += 1
            elif all_ok:
                state = "pass"
                passed += 1
            elif not non_inc_bad and cases:
                state = "incidental-only"
                incidental_only += 1
            else:
                state = "fail"
                failed += 1
            status_by_file[file_rel] = state
        infos.append(ParityReportInfo(
            path=str(path),
            commit=commit,
            total=len(suites),
            passed=passed,
            incidental_only=incidental_only,
            failed=failed,
            compile_failed=compile_failed,
            not_run=not_run,
        ))
    passing = {f for f, st in status_by_file.items() if st == "pass"}
    return passing, infos, status_by_file


def scan_jdkparity(jdkparity_dir, classes_dir, report_paths):
    """Returns ({suite_rel: (sites, hierarchy)}, stats dict)."""
    passing, infos, status_by_file = read_jdkparity_reports(report_paths)
    all_tests = sorted(
        p.relative_to(jdkparity_dir).as_posix()
        for p in (jdkparity_dir / "tests").rglob("*.java")
    )
    unreported = sum(1 for t in all_tests if t not in status_by_file)
    scanned = {}
    missing_classes = []
    skipped_harness_classes = 0
    for file_rel in sorted(passing):
        if not file_rel.startswith("tests/") or not file_rel.endswith(".java"):
            continue
        suite_dir = pathlib.Path(classes_dir) / file_rel[len("tests/"):-len(".java")].replace("/", ".")
        if not suite_dir.is_dir():
            missing_classes.append(file_rel)
            continue
        blobs = []
        for cls_path in sorted(suite_dir.rglob("*.class")):
            stem = cls_path.stem.split("$", 1)[0]
            if stem in HARNESS_CLASS_PREFIXES:
                skipped_harness_classes += 1
                continue
            blobs.append(cls_path.read_bytes())
        if blobs:
            scanned[file_rel] = scan_class_blobs(blobs)
    stats = {
        "reports": infos,
        "total_java_files": len(all_tests),
        "reported_suites": len(status_by_file),
        "passing_suites": len(passing),
        "scanned_suites": len(scanned),
        "unreported_files": unreported,
        "missing_class_dirs": missing_classes,
        "skipped_harness_classes": skipped_harness_classes,
    }
    return scanned, stats


# ---- demand survey ----------------------------------------------------------------------------

def scan_demand_cache(index, cache_dir):
    """Scans the jars listed in tests/status/demand-libraries.toml using demand_coverage.scan."""
    jars_toml = tomllib.loads(demand_coverage.LIBRARIES.read_text())["jar"]
    direct_sites = collections.Counter()
    iface_sites = collections.Counter()
    direct_libs = collections.defaultdict(set)
    missing = []
    for jar in jars_toml:
        path = corpus_lib.jar_path(pathlib.Path(cache_dir), jar)
        if not path.is_file():
            missing.append(jar["name"])
            continue
        blobs = demand_coverage.jar_classes(path).values()
        sites, hierarchy = scan_class_blobs(blobs)
        d, vi = resolve_sites(index, sites, hierarchy)
        direct_sites.update(d)
        iface_sites.update(vi)
        for member in d:
            direct_libs[member].add(jar["name"])
    if missing:
        raise SystemExit(f"missing demand jar(s) in {cache_dir}: {', '.join(missing[:10])}")
    return direct_sites, {m: len(s) for m, s in direct_libs.items()}, iface_sites, len(jars_toml)


def read_members_tsv(index, path):
    """Reads a demand_coverage.py `members.tsv` and resolves each row through `index`."""
    direct_sites = collections.Counter()
    iface_sites = collections.Counter()
    direct_libs = collections.Counter()
    with open(path) as f:
        header = f.readline().strip().split("\t")
        idx = {name: i for i, name in enumerate(header)}
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 6:
                continue
            site = (
                parts[idx["owner"]],
                parts[idx["name"]],
                parts[idx["descriptor"]],
                bool(int(parts[idx["static"]])),
                bool(int(parts[idx["field"]])),
            )
            sites = int(parts[idx["sites"]])
            libs = int(parts[idx["libraries"]]) if "libraries" in idx else 0
            member, iface = index.resolve(site)
            if member is None:
                continue
            direct_sites[member] += sites
            direct_libs[member] += libs
            for target in index.interface_targets(iface, member):
                iface_sites[target] += sites
    return direct_sites, direct_libs, iface_sites


# ---- aggregation & rendering ------------------------------------------------------------------

def aggregate(index, fixtures, parity, demand_sites, demand_libs, iface_demand_sites, apps_sites=None):
    """Returns sorted list of row dicts for every member in `index.surface`."""
    fixture_direct = collections.defaultdict(set)
    fixture_iface = collections.defaultdict(set)
    for name, (sites, hierarchy) in sorted(fixtures.items()):
        d, vi = resolve_sites(index, sites, hierarchy)
        for m in d:
            fixture_direct[m].add(name)
        for m in vi:
            fixture_iface[m].add(name)

    parity_direct = collections.defaultdict(set)
    parity_iface = collections.defaultdict(set)
    for name, (sites, hierarchy) in sorted(parity.items()):
        d, vi = resolve_sites(index, sites, hierarchy)
        for m in d:
            parity_direct[m].add(name)
        for m in vi:
            parity_iface[m].add(name)

    rows = []
    for m in index.surface:
        fd = fixture_direct[m]
        pd = parity_direct[m]
        fi = fixture_iface[m] - fd
        pi = parity_iface[m] - pd
        row = {
            "member": m,
            "owner": m[0],
            "name": m[1],
            "descriptor": m[2],
            "static": m[3],
            "field": m[4],
            "is_interface": m[0] in index.is_interface,
            "fixtures": len(fd),
            "jdkparity": len(pd),
            "iface_fixtures": len(fi),
            "iface_jdkparity": len(pi),
            "demand_sites": demand_sites.get(m, 0),
            "demand_libs": demand_libs.get(m, 0),
            "iface_demand_sites": iface_demand_sites.get(m, 0),
        }
        if apps_sites is not None:
            row["apps_sites"] = apps_sites.get(m, 0)
        rows.append(row)
    return rows


def package_of(owner):
    return owner.rsplit("/", 1)[0].replace("/", ".") if "/" in owner else "(default)"


def render_tsv(rows, has_apps):
    header = ["owner", "name", "descriptor", "static", "field", "is_interface",
              "fixtures", "jdkparity", "iface_fixtures", "iface_jdkparity",
              "demand_sites", "demand_libs", "iface_demand_sites"]
    if has_apps:
        header.append("apps_sites")
    lines = ["\t".join(header)]
    for r in rows:
        vals = [r["owner"], r["name"], r["descriptor"], int(r["static"]), int(r["field"]),
                int(r["is_interface"]), r["fixtures"], r["jdkparity"],
                r["iface_fixtures"], r["iface_jdkparity"],
                r["demand_sites"], r["demand_libs"], r["iface_demand_sites"]]
        if has_apps:
            vals.append(r["apps_sites"])
        lines.append("\t".join(map(str, vals)))
    return "\n".join(lines) + "\n"


def render_markdown(rows, index, fixture_stats, parity_stats, demand_label, apps_label, top=None):
    has_apps = apps_label is not None
    total = len(rows)
    tested_direct = [r for r in rows if r["fixtures"] > 0 or r["jdkparity"] > 0]
    iface_only = [r for r in rows if r["fixtures"] == 0 and r["jdkparity"] == 0
                  and (r["iface_fixtures"] > 0 or r["iface_jdkparity"] > 0)]
    untouched = [r for r in rows if r["fixtures"] == 0 and r["jdkparity"] == 0
                 and r["iface_fixtures"] == 0 and r["iface_jdkparity"] == 0]

    with_demand = [r for r in rows if r["demand_sites"] > 0]
    untested_with_demand = [r for r in with_demand if r["fixtures"] == 0 and r["jdkparity"] == 0]
    untested_with_demand_iface_only = [r for r in untested_with_demand
                                       if r["iface_fixtures"] > 0 or r["iface_jdkparity"] > 0]
    untested_with_demand_untouched = [r for r in untested_with_demand
                                      if r["iface_fixtures"] == 0 and r["iface_jdkparity"] == 0]

    md = [
        "# Library members without JVM-compared tests\n",
        "<!-- Generated by `just member-tests`. Do not edit. -->\n",
        "Generated by `just member-tests` (`scripts/member_tests.py`); do not edit.\n",
        "## Limits\n",
        "- **A call reached is not a behaviour checked.** A test whose bytecode references a method "
        "may never execute that branch or observe its return value, side effects or exception.\n"
        "- **Static bytecode only.** Reflection, `ServiceLoader`, dynamic method handles and class "
        "names in strings are invisible.\n"
        "- **Interface dispatch is not attributed directly to implementations.** A call through an "
        "interface counts directly only for the interface member it resolves to (for example "
        "`List.add`). Non-interface classes implementing that interface that override the member "
        "receive a separate `via_iface` count, which does **not** mark them directly tested because "
        "static bytecode cannot prove which implementation received the call.\n"
        "- **Inherited and subclass calls resolve to the declaring member.** Calls on a library "
        "subclass or a user subclass walk up the superclass chain and then superinterfaces to find "
        "the declaring public or protected member in our library.\n"
        "- **Not counted.** Calls on arrays (such as `int[].clone()`), `ACC_BRIDGE` and "
        f"`ACC_SYNTHETIC` members ({index.skipped_bridge_or_synthetic:,} skipped in our library), "
        "and built-in compiler classes with no class file (such as `Object`, `Class`, `Throwable` "
        "and standard exceptions).\n"
        "- **Non-public declaring classes.** "
        f"{index.package_private_surface_members:,} public/protected members sit on "
        f"{len(index.non_public_owners):,} non-public `java.*`/`javax.*` classes (such as "
        "package-private superclasses inherited by public classes).\n"
        "- **OpenJDK tests omitted.** No compiled OpenJDK test class files exist on the build hosts "
        "(decision 0014 retains outcomes and paths only, never sources or class files)."
        + ("" if has_apps else "\n- **App corpus omitted.** No precompiled app-corpus class files "
           "or `members.tsv` were supplied.")
        + "\n",
    ]

    md.append("## Sources\n")
    source_rows = [
        ("Differential fixtures",
         f"{fixture_stats['compiled_units']:,} of {fixture_stats['compile_units']:,} compile units "
         f"({fixture_stats['included_files']:,} files) named by a test reaching `oracle::java`, "
         "`real_java` or `java_classpath`. Excluded: "
         + (", ".join(f"{k}={v}" for k, v in fixture_stats["excluded"].items()) or "none")),
    ]
    for info in parity_stats["reports"]:
        source_rows.append((
            f"jdkparity report (`{info.commit}`)",
            f"`{pathlib.Path(info.path).name}`: {info.passed:,} passing (every testcase `match` or "
            f"`exceeds-reference`) of {info.total:,} suites; "
            f"{info.incidental_only:,} incidental-only, {info.failed:,} failed, "
            f"{info.compile_failed:,} compile-failed, {info.not_run:,} not-run",
        ))
    source_rows.append((
        "jdkparity classes",
        f"{parity_stats['scanned_suites']:,} passing suites scanned "
        f"({parity_stats['skipped_harness_classes']:,} harness `Check*.class` skipped; "
        f"{parity_stats['unreported_files']:,} `.java` files have no report entry)",
    ))
    source_rows.append(("Demand survey", demand_label))
    if has_apps:
        source_rows.append(("App corpus", apps_label))
    md.append(demand_coverage.table(("Source", "What was read"), source_rows))

    md.append("## Headline\n")
    md.append(demand_coverage.table(
        ("Measure", "Members", "Share"),
        [
            ("Public and protected library members", f"{total:,}", "100.0%"),
            ("With a direct JVM-compared test", f"{len(tested_direct):,}", pct(len(tested_direct), total)),
            ("No direct test, called via interface only", f"{len(iface_only):,}", pct(len(iface_only), total)),
            ("No direct test and no interface call", f"{len(untouched):,}", pct(len(untouched), total)),
            ("With any demand (direct sites > 0)", f"{len(with_demand):,}", pct(len(with_demand), total)),
            ("Untested with any demand (direct = 0, sites > 0)", f"{len(untested_with_demand):,}",
             pct(len(untested_with_demand), len(with_demand))),
            ("  of which called via interface only", f"{len(untested_with_demand_iface_only):,}",
             pct(len(untested_with_demand_iface_only), len(untested_with_demand))),
            ("  of which untouched (no direct or interface call)", f"{len(untested_with_demand_untouched):,}",
             pct(len(untested_with_demand_untouched), len(untested_with_demand))),
        ],
    ))

    # Totals per package.
    by_pkg = collections.defaultdict(lambda: [0, 0, 0, 0, 0])
    for r in rows:
        pkg = package_of(r["owner"])
        slot = by_pkg[pkg]
        slot[0] += 1
        if r["fixtures"] > 0 or r["jdkparity"] > 0:
            slot[1] += 1
        elif r["iface_fixtures"] > 0 or r["iface_jdkparity"] > 0:
            slot[2] += 1
        else:
            slot[3] += 1
        if r["demand_sites"] > 0 and r["fixtures"] == 0 and r["jdkparity"] == 0:
            slot[4] += 1
    pkg_rows = [
        (f"`{pkg}`", f"{s[0]:,}", f"{s[1]:,}", f"{s[2]:,}", f"{s[3]:,}", f"{s[4]:,}")
        for pkg, s in sorted(by_pkg.items())
    ]
    md.append("## Totals per package\n")
    md.append(demand_coverage.table(
        ("Package", "Members", "Direct test", "Via interface only", "Untouched", "Untested w/ demand"),
        pkg_rows,
    ))

    # Ranked list of untested members with any demand.
    ranked = sorted(
        untested_with_demand,
        key=lambda r: (-r["demand_sites"], -r["demand_libs"], -r["iface_demand_sites"], r["member"]),
    )
    shown = ranked if top is None else ranked[:top]
    heading = (f"## Untested members with demand ({len(shown):,} of {len(ranked):,})\n"
               if top is not None and len(ranked) > top
               else f"## Untested members with demand ({len(ranked):,})\n")
    md.append(heading)
    md.append("No direct fixture or passing jdkparity test resolves to these members. "
              "`Via iface` counts additional tests calling an interface member that this member "
              "overrides; those do not mark the implementation directly tested. "
              "The complete table of every member is in `target/member-tests/members.tsv`.\n")
    headers = ["Member", "Demand sites", "Libs", "Iface demand", "Via iface (fix/par)"]
    if has_apps:
        headers.append("Apps sites")
    table_rows = []
    for r in shown:
        cells = [
            demand_coverage.spell(r["member"]),
            f"{r['demand_sites']:,}",
            str(r["demand_libs"]),
            f"{r['iface_demand_sites']:,}",
            f"{r['iface_fixtures']}/{r['iface_jdkparity']}",
        ]
        if has_apps:
            cells.append(f"{r['apps_sites']:,}")
        table_rows.append(cells)
    md.append(demand_coverage.table(headers, table_rows))

    if fixture_stats["failed_units"]:
        md.append("## Fixture units that failed javac\n")
        md.append(demand_coverage.table(
            ("Unit", "First error"),
            [(f"`{u}`", err.replace("|", "\\|")) for u, err in fixture_stats["failed_units"]],
        ))
    return "\n".join(md)


def pct(part, whole):
    if whole == 0:
        return "0.0%"
    tenths = (part * 1000) // whole
    return f"{tenths // 10}.{tenths % 10}%"


# ---- selftest ---------------------------------------------------------------------------------

def selftest():
    with tempfile.TemporaryDirectory() as scratch:
        root = pathlib.Path(scratch)
        lib_src = root / "lib_src"
        lib_cls = root / "lib_cls"
        for rel, body in {
            "java/util/MyIface.java": """
                package java.util;
                public interface MyIface {
                    int ping();
                    default int def() { return 7; }
                }
            """,
            "java/util/MyBase.java": """
                package java.util;
                public class MyBase {
                    public int field;
                    public int baseMethod() { return 1; }
                    protected int protMethod() { return 2; }
                    public static int statMethod() { return 3; }
                    public int onlyHarness() { return 9; }
                    public int untouched() { return 4; }
                }
            """,
            "java/util/MyImpl.java": """
                package java.util;
                public class MyImpl extends MyBase implements MyIface {
                    @Override public int ping() { return 10; }
                    public int onlyImpl() { return 11; }
                }
            """,
            "java/util/OtherImpl.java": """
                package java.util;
                public class OtherImpl implements MyIface {
                    @Override public int ping() { return 20; }
                }
            """,
        }.items():
            p = lib_src / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body)
        subprocess.run(
            ["javac", *corpus_lib.JAVAC_FLAGS, "--patch-module", f"java.base={lib_src}",
             "-d", str(lib_cls), *(str(p) for p in sorted(lib_src.rglob("*.java")))],
            check=True,
        )
        index = LibraryIndex(lib_cls)

        # Build a small demand jar calling inherited, subclass, interface, default, and field members.
        jar_src = root / "jar_src"
        jar_cls = root / "jar_cls"
        for rel, body in {
            "app/UserSub.java": """
                package app;
                import java.util.MyBase;
                public class UserSub extends MyBase {
                    public int callProt() { return this.protMethod(); }
                }
            """,
            "app/Caller.java": """
                package app;
                import java.util.*;
                public class Caller {
                    public int run(MyIface iface, MyImpl impl) {
                        int a = impl.baseMethod();
                        int b = impl.def();
                        int c = iface.ping();
                        int d = impl.field;
                        int e = MyImpl.statMethod();
                        return a + b + c + d + e + new UserSub().callProt();
                    }
                }
            """,
        }.items():
            p = jar_src / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body)
        subprocess.run(
            ["javac", *corpus_lib.JAVAC_FLAGS, "--patch-module", f"java.base={lib_src}",
             "-d", str(jar_cls), *(str(p) for p in sorted(jar_src.rglob("*.java")))],
            check=True,
        )
        jar_path = root / "sample.jar"
        with zipfile.ZipFile(jar_path, "w") as zf:
            for p in sorted(jar_cls.rglob("*.class")):
                zf.write(p, p.relative_to(jar_cls).as_posix())

        jar_sites, jar_hier = scan_class_blobs(demand_coverage.jar_classes(jar_path).values())
        d_sites, d_via = resolve_sites(index, jar_sites, jar_hier)

        m_base = ("java/util/MyBase", "baseMethod", "()I", False, False)
        m_prot = ("java/util/MyBase", "protMethod", "()I", False, False)
        m_stat = ("java/util/MyBase", "statMethod", "()I", True, False)
        m_field = ("java/util/MyBase", "field", "I", False, True)
        m_iface_ping = ("java/util/MyIface", "ping", "()I", False, False)
        m_iface_def = ("java/util/MyIface", "def", "()I", False, False)
        m_impl_ping = ("java/util/MyImpl", "ping", "()I", False, False)
        m_other_ping = ("java/util/OtherImpl", "ping", "()I", False, False)
        m_harness = ("java/util/MyBase", "onlyHarness", "()I", False, False)
        m_untouched = ("java/util/MyBase", "untouched", "()I", False, False)

        # Property 2 assertions: inherited, subclass, static, field, default, interface.
        assert d_sites[m_base] == 1, d_sites
        assert d_sites[m_prot] == 1, d_sites
        assert d_sites[m_stat] == 1, d_sites
        assert d_sites[m_field] == 1, d_sites
        assert d_sites[m_iface_def] == 1, d_sites
        assert d_sites[m_iface_ping] == 1, d_sites
        assert d_sites[m_impl_ping] == 0, "interface call must not count directly for MyImpl"
        assert d_sites[m_other_ping] == 0, "interface call must not count directly for OtherImpl"
        assert d_via[m_impl_ping] == 1, d_via
        assert d_via[m_other_ping] == 1, d_via

        # Property 3 assertions: fixtures (JVM-comparing only; no false findings match).
        fake_repo = root / "repo"
        (fake_repo / "crates/brolgac/tests/differential").mkdir(parents=True)
        (fake_repo / "crates/brolgac/tests/differential.rs").write_text(
            '#[path = "differential/common.rs"]\nmod common;\n#[path = "differential/t.rs"]\nmod t;\n'
        )
        (fake_repo / "crates/brolgac/tests/differential/common.rs").write_text(
            'pub fn parity(n: &str) { let _ = oracle::java(); }\n'
            'pub fn native_only(n: &str) {}\n'
        )
        (fake_repo / "crates/brolgac/tests/differential/t.rs").write_text(
            '#[test]\nfn yes() { parity("JvmFix"); }\n'
            '#[test]\nfn no() { native_only("NoJvmFix"); }\n'
            '#[test]\nfn f() { parity("findings"); }\n'
        )
        for rel in ("JvmFix.java", "NoJvmFix.java", "Unnamed.java", "findings/sub/java/util/Fake.java"):
            p = fake_repo / "tests/fixtures" / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text("public class X {}\n")
        included, excluded = discover_fixtures(fake_repo)
        assert included == ["JvmFix.java"], (included, excluded)
        assert excluded["no_jvm_comparison"] == 1, excluded
        assert excluded["unnamed"] == 1, excluded
        assert excluded["findings_nested"] == 1, excluded

        # Property 3 assertions: jdkparity (passing only, Check.class excluded).
        jp = root / "jp"
        jp_tests = jp / "tests/java/util/MyBase"
        jp_tests.mkdir(parents=True)
        for name in ("pass", "fail", "cfail", "missing", "empty"):
            (jp_tests / f"{name}.java").write_text("class X {}\n")
            d = jp / "build/classes" / f"java.util.MyBase.{name}"
            d.mkdir(parents=True)
            src = root / f"jp_src_{name}"
            src.mkdir()
            (src / "Test.java").write_text(
                "public class Test { public static int go() { return new java.util.MyBase().baseMethod(); } }\n"
            )
            (src / "Check.java").write_text(
                "public class Check { public static int h() { return new java.util.MyBase().onlyHarness(); } }\n"
            )
            subprocess.run(
                ["javac", *corpus_lib.JAVAC_FLAGS, "--patch-module", f"java.base={lib_src}",
                 "-d", str(d), str(src / "Test.java"), str(src / "Check.java")],
                check=True,
            )
        xml_path = jp / "brolgac.xml"
        xml_path.write_text(
            '<testsuites><properties><property name="target-setting:commit" value="abc123"/></properties>'
            '<testsuite file="tests/java/util/MyBase/pass.java">'
            '<testcase name="a"><properties><property name="status" value="match"/><property name="tier" value="specified"/></properties></testcase>'
            '</testsuite>'
            '<testsuite file="tests/java/util/MyBase/fail.java">'
            '<testcase name="a"><properties><property name="status" value="differs"/><property name="tier" value="specified"/></properties></testcase>'
            '</testsuite>'
            '<testsuite file="tests/java/util/MyBase/cfail.java">'
            '<testcase name="a"><properties><property name="status" value="compile-failed"/><property name="tier" value="specified"/></properties></testcase>'
            '</testsuite>'
            '<testsuite file="tests/java/util/MyBase/empty.java"/>'
            '</testsuites>\n'
        )
        jp_scanned, jp_stats = scan_jdkparity(jp, jp / "build/classes", [xml_path])
        assert sorted(jp_scanned) == ["tests/java/util/MyBase/pass.java"], jp_scanned
        assert jp_stats["skipped_harness_classes"] == 1, jp_stats

        # Aggregate + check determinism.
        fixtures_map = {"JvmFix.java": (jar_sites, jar_hier)}
        demand_libs = {m: 1 for m in d_sites}
        rows = aggregate(index, fixtures_map, jp_scanned, d_sites, demand_libs, d_via)
        by_m = {r["member"]: r for r in rows}
        assert by_m[m_base]["fixtures"] == 1 and by_m[m_base]["jdkparity"] == 1
        assert by_m[m_harness]["jdkparity"] == 0, "Check.class must not count as a test"
        assert by_m[m_impl_ping]["fixtures"] == 0 and by_m[m_impl_ping]["iface_fixtures"] == 1
        assert by_m[m_untouched]["demand_sites"] == 0 and by_m[m_untouched]["fixtures"] == 0

        fstats = {"included_files": 1, "compile_units": 1, "compiled_units": 1, "failed_units": [], "excluded": excluded}
        md1 = render_markdown(rows, index, fstats, jp_stats, "1 sample jar", None)
        md2 = render_markdown(rows, index, fstats, jp_stats, "1 sample jar", None)
        tsv1 = render_tsv(rows, False)
        tsv2 = render_tsv(rows, False)
        assert md1 == md2 and tsv1 == tsv2, "output must be byte-identical"
    print("member_tests selftest: ok")


# ---- main -------------------------------------------------------------------------------------

def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--brolgac", type=pathlib.Path)
    parser.add_argument("--stdlib", type=pathlib.Path)
    parser.add_argument("--jdkparity", type=pathlib.Path, default=DEFAULT_JDKPARITY)
    parser.add_argument("--jdkparity-report", type=pathlib.Path, action="append")
    parser.add_argument("--jdkparity-classes", type=pathlib.Path)
    parser.add_argument("--demand-cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--demand-members", type=pathlib.Path)
    parser.add_argument("--apps-members", type=pathlib.Path)
    parser.add_argument("--out", type=pathlib.Path,
                        default=pathlib.Path(os.environ.get("CARGO_TARGET_DIR", REPO / "target")) / "member-tests")
    parser.add_argument("--report", type=pathlib.Path, default=DEFAULT_REPORT)
    parser.add_argument("--top", type=int)
    args = parser.parse_args()

    out = args.out.resolve()
    corpus_lib.replace_out(out)

    stdlib = args.stdlib
    if stdlib is None:
        brolgac = args.brolgac or (corpus_lib.build_release(["brolgac"]) / "brolgac")
        stdlib = corpus_lib.compile_stdlib(brolgac, out)
    polymorphic = demand_coverage.polymorphic_methods()
    index = LibraryIndex(stdlib, polymorphic)

    fixtures, fixture_stats = compile_fixtures(REPO, out / "work")

    report_paths = args.jdkparity_report
    if not report_paths:
        default_xml = args.jdkparity / "target" / "report" / "brolgac.xml"
        if not default_xml.is_file():
            raise SystemExit(f"missing jdkparity report {default_xml}; pass --jdkparity-report")
        report_paths = [default_xml]
    classes_dir = args.jdkparity_classes or (args.jdkparity / "build" / "classes")
    if not classes_dir.is_dir():
        raise SystemExit(f"missing jdkparity classes {classes_dir}; pass --jdkparity-classes")
    parity, parity_stats = scan_jdkparity(args.jdkparity, classes_dir, report_paths)

    if args.demand_members:
        demand_sites, demand_libs, iface_demand_sites = read_members_tsv(index, args.demand_members)
        demand_label = f"`{args.demand_members.name}` resolved against our library"
    else:
        demand_sites, demand_libs, iface_demand_sites, jar_count = scan_demand_cache(index, args.demand_cache)
        demand_label = f"{jar_count} library jars from `tests/status/demand-libraries.toml`"

    apps_sites = None
    apps_label = None
    if args.apps_members:
        apps_sites, _, _ = read_members_tsv(index, args.apps_members)
        apps_label = f"`{args.apps_members.name}` resolved against our library"

    rows = aggregate(index, fixtures, parity, demand_sites, demand_libs, iface_demand_sites, apps_sites)
    has_apps = apps_sites is not None
    (out / "members.tsv").write_text(render_tsv(rows, has_apps))
    md = render_markdown(rows, index, fixture_stats, parity_stats, demand_label, apps_label, top=args.top)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(md)

    untested_demand = sum(1 for r in rows if r["demand_sites"] > 0 and r["fixtures"] == 0 and r["jdkparity"] == 0)
    print(f"wrote {args.report} and {out / 'members.tsv'}")
    print(f"members: {len(rows)}, untested with demand: {untested_demand}, "
          f"fixtures compiled: {fixture_stats['compiled_units']}/{fixture_stats['compile_units']}, "
          f"jdkparity passing scanned: {parity_stats['scanned_suites']}")


if __name__ == "__main__":
    main()
