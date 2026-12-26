#!/usr/bin/env python3
"""Measures class library coverage weighted by what popular library jars reference.

usage: demand_coverage.py [--cache DIR] [--out DIR] [--commit ID --date YYYY-MM-DD] [--note TEXT]

Fetches the jars of tests/status/demand-libraries.toml into <cache>/jars (the corpus cache:
$JCL_CORPUS_CACHE, then target/corpus-cache), checks each sha256, builds the release compiler and
our library from this tree, and compares what the jars reference with what resolves here. Jars are
read, never executed.

Writes tests/status/demand-coverage.md, sets this commit's row of demand-coverage-history.tsv and
prints the demand line for the release status page. members.tsv and the `--check` reports go to --out (default
target/demand-coverage). --note goes in the history row, to say what moved the figures other than
the library. When the compiler or library sources have uncommitted changes, the
committed files are left alone and the report goes to --out only. A checkout without .git needs
--commit and --date.
"""

import argparse
import collections
import concurrent.futures
import json
import os
import pathlib
import re
import shutil
import struct
import subprocess
import sys
import tomllib
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_fetch  # noqa: E402
import corpus_lib  # noqa: E402
import demand_history  # noqa: E402
import stdlib_api  # noqa: E402

REPO = corpus_lib.REPO
LIBRARIES = REPO / "tests" / "status" / "demand-libraries.toml"
SCOPE = REPO / "tests" / "status" / "demand-scope.toml"
MEASURED_SOURCES = ("crates", "jstdlib", "classlib", "Cargo.toml", "Cargo.lock")
JAVA_RELEASE = 25
ACC_PUBLIC, ACC_PROTECTED, ACC_STATIC, ACC_ANNOTATION = 0x1, 0x4, 0x8, 0x2000
# `super.clone()` is lowered to a runtime call; only a virtual call to it is unresolved.
LOWERED_SPECIAL = {("java/lang/Object", "clone", "()Ljava/lang/Object;")}
JDK_PREFIXES = ("java/", "javax/")
DESERIALIZE = "$deserializeLambda$"
POLYMORPHIC = "(*)"
TOP = 30
# Packages whose missing members get a ranking of their own in the report.
RANKED_PACKAGES = ("java.util.concurrent",)


# ---- class files ------------------------------------------------------------------------------

def u2(data, at):
    return struct.unpack_from(">H", data, at)[0]


def u4(data, at):
    return struct.unpack_from(">I", data, at)[0]


class ClassFile:
    def __init__(self, data):
        assert data[:4] == b"\xca\xfe\xba\xbe"
        count = u2(data, 8)
        pool = [None] * count
        at, index = 10, 1
        while index < count:
            tag = data[at]
            at += 1
            if tag == 1:
                length = u2(data, at)
                pool[index] = (tag, data[at + 2:at + 2 + length].decode("utf-8", "surrogateescape"))
                at += 2 + length
            elif tag in (7, 8, 16, 19, 20):
                pool[index] = (tag, u2(data, at))
                at += 2
            elif tag in (9, 10, 11, 12, 17, 18):
                pool[index] = (tag, u2(data, at), u2(data, at + 2))
                at += 4
            elif tag == 15:
                pool[index] = (tag, data[at], u2(data, at + 1))
                at += 3
            elif tag in (3, 4):
                pool[index] = (tag,)
                at += 4
            elif tag in (5, 6):
                pool[index] = (tag,)
                at += 8
                index += 1
            else:
                raise ValueError(f"constant tag {tag}")
            index += 1
        self.pool = pool
        self.access = u2(data, at)
        self.name = self.class_at(u2(data, at + 2))
        parent = u2(data, at + 4)
        self.superclass = self.class_at(parent) if parent else None
        at += 6
        self.interfaces = [self.class_at(u2(data, at + 2 + 2 * i)) for i in range(u2(data, at))]
        at += 2 + 2 * len(self.interfaces)
        self.fields, at = self.members(data, at)
        self.methods, at = self.members(data, at)
        attributes, _ = self.attributes(data, at)
        self.bootstraps = []
        for name, body in attributes:
            if name == "BootstrapMethods":
                pos = 2
                for _ in range(u2(body, 0)):
                    arguments = u2(body, pos + 2)
                    self.bootstraps.append([u2(body, pos + 4 + 2 * i) for i in range(arguments)])
                    pos += 4 + 2 * arguments

    def utf(self, index):
        return self.pool[index][1]

    def class_at(self, index):
        return self.utf(self.pool[index][1])

    def attributes(self, data, at):
        found = []
        count = u2(data, at)
        at += 2
        for _ in range(count):
            length = u4(data, at + 2)
            found.append((self.utf(u2(data, at)), data[at + 6:at + 6 + length]))
            at += 6 + length
        return found, at

    def members(self, data, at):
        found = []
        count = u2(data, at)
        at += 2
        for _ in range(count):
            access, name, desc = u2(data, at), self.utf(u2(data, at + 2)), self.utf(u2(data, at + 4))
            attributes, at = self.attributes(data, at + 6)
            found.append((access, name, desc, attributes))
        return found, at

    def member_ref(self, index):
        _, owner, name_and_type = self.pool[index]
        _, name, desc = self.pool[name_and_type]
        return self.class_at(owner), self.utf(name), self.utf(desc)


# Operand bytes after each opcode; switches and wide are handled in `instructions`.
OPERANDS = {}
for op in (0x10, 0x12, *range(0x15, 0x1a), *range(0x36, 0x3b), 0xa9, 0xbc):
    OPERANDS[op] = 1
for op in (0x11, 0x13, 0x14, 0x84, *range(0x99, 0xa9), *range(0xb2, 0xb9), 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7):
    OPERANDS[op] = 2
OPERANDS.update({0xc5: 3, 0xb9: 4, 0xba: 4, 0xc8: 4, 0xc9: 4})


def instructions(code):
    at = 0
    while at < len(code):
        op = code[at]
        yield op, at
        if op in (0xaa, 0xab):
            pos = at + 4 - at % 4
            if op == 0xaa:
                low, high = struct.unpack_from(">ii", code, pos + 4)
                at = pos + 12 + 4 * (high - low + 1)
            else:
                at = pos + 8 + 8 * u4(code, pos + 4)
        elif op == 0xc4:
            at += 6 if code[at + 1] == 0x84 else 4
        else:
            at += 1 + OPERANDS.get(op, 0)


FIELD_OPS = {0xb2: True, 0xb3: True, 0xb4: False, 0xb5: False}
INVOKE_OPS = {0xb6: False, 0xb7: False, 0xb8: True, 0xb9: False}
CLASS_OPS = (0xbb, 0xbd, 0xc0, 0xc1, 0xc5)
STATIC_HANDLES = {2: True, 4: True, 6: True, 1: False, 3: False, 5: False, 7: False, 8: False, 9: False}
FIELD_HANDLES = (1, 2, 3, 4)


def element_class(name):
    """The class a constant-pool class entry names, or None for a primitive array."""
    if not name.startswith("["):
        return name
    name = name.lstrip("[")
    return name[1:-1] if name.startswith("L") else None


def references(cls, include_all=False):
    """(sites as a Counter of (owner, name, desc, static, is_field), referenced java types).

    With include_all=True, sites with non-java owners are kept so callers can resolve inherited
    members referenced through a subclass."""
    sites = collections.Counter()
    types = set()

    def add_type(name):
        name = element_class(name)
        if name and name.startswith(JDK_PREFIXES):
            types.add(name)

    def add_site(owner, name, desc, static, is_field):
        if include_all or owner.startswith(JDK_PREFIXES):
            sites[(owner, name, desc, static, is_field)] += 1
        if owner.startswith(JDK_PREFIXES):
            types.add(owner)

    # Every annotation interface extends Annotation, which no code asked for.
    implicit = "java/lang/annotation/Annotation" if cls.access & ACC_ANNOTATION else None
    for name in (cls.superclass, *cls.interfaces):
        if name and name != implicit:
            add_type(name)
    for _, method, _, attributes in cls.methods:
        if method == DESERIALIZE:
            continue
        for attribute, body in attributes:
            if attribute != "Code":
                continue
            length = u4(body, 4)
            code = body[8:8 + length]
            for op, at in instructions(code):
                if op in FIELD_OPS:
                    add_site(*cls.member_ref(u2(code, at + 1)), FIELD_OPS[op], True)
                elif op in INVOKE_OPS:
                    add_site(*cls.member_ref(u2(code, at + 1)), INVOKE_OPS[op], False)
                elif op in CLASS_OPS:
                    add_type(cls.class_at(u2(code, at + 1)))
                elif op in (0x12, 0x13):
                    index = code[at + 1] if op == 0x12 else u2(code, at + 1)
                    if cls.pool[index][0] == 7:
                        add_type(cls.class_at(index))
                elif op == 0xba:
                    bootstrap = cls.pool[u2(code, at + 1)][1]
                    for argument in cls.bootstraps[bootstrap]:
                        entry = cls.pool[argument]
                        if entry[0] == 15:
                            kind = entry[1]
                            add_site(*cls.member_ref(entry[2]), STATIC_HANDLES[kind], kind in FIELD_HANDLES)
                        elif entry[0] == 7:
                            add_type(cls.class_at(argument))
            handlers = 8 + length
            for i in range(u2(body, handlers)):
                catch = u2(body, handlers + 2 + 8 * i + 6)
                if catch:
                    add_type(cls.class_at(catch))
    return sites, types


def deserialization_sites(cls):
    methods = [m for m in cls.methods if m[1] == DESERIALIZE]
    total = 0
    for _, _, _, attributes in methods:
        for attribute, body in attributes:
            if attribute != "Code":
                continue
            code = body[8:8 + u4(body, 4)]
            for op, at in instructions(code):
                if op in FIELD_OPS or op in INVOKE_OPS:
                    total += cls.member_ref(u2(code, at + 1))[0].startswith("java/")
    return total


def polymorphic_methods():
    """The JDK's signature-polymorphic methods: native varargs methods of MethodHandle and VarHandle."""
    found = set()
    for owner in ("java.lang.invoke.MethodHandle", "java.lang.invoke.VarHandle"):
        for line in stdlib_api.javap([owner]).splitlines():
            if " native " in line and "java.lang.Object..." in line:
                found.add((owner.replace(".", "/"), line.split("(")[0].split()[-1]))
    assert len(found) > 20, found
    return found


def jar_classes(path):
    """The class entries a Java 25 program loads from a jar: one per name, multi-release applied."""
    chosen = {}
    with zipfile.ZipFile(path) as jar:
        for entry in jar.namelist():
            if not entry.endswith(".class") or entry.endswith(("module-info.class", "package-info.class")):
                continue
            versioned = re.match(r"META-INF/versions/(\d+)/(.*)", entry)
            version, name = (int(versioned.group(1)), versioned.group(2)) if versioned else (0, entry)
            if version <= JAVA_RELEASE and version >= chosen.get(name, (-1, ""))[0]:
                chosen[name] = (version, entry)
        return {name[:-len(".class")]: jar.read(entry) for name, (_, entry) in sorted(chosen.items())}


def scan(path):
    result, left_out = {}, 0
    for name, data in jar_classes(path).items():
        cls = ClassFile(data)
        result[name] = references(cls)
        left_out += deserialization_sites(cls)
    return result, left_out


# ---- our library ------------------------------------------------------------------------------

class Library:
    def __init__(self, root, brolgac):
        self.brolgac = brolgac
        self.classes = {}
        for path in root.rglob("*.class"):
            cls = ClassFile(path.read_bytes())
            self.classes[cls.name] = cls
        listed = subprocess.run([brolgac, "--builtin-classes"], capture_output=True, text=True, check=True)
        self.builtins = set(listed.stdout.split()) - set(self.classes)
        self.members = {
            name: {(m, d): access for access, m, d, _ in (*cls.fields, *cls.methods)}
            for name, cls in self.classes.items()
        }
        self.answers = {}

    def has_class(self, name):
        return name in self.classes or name in self.builtins

    def lineage(self, owner):
        """The owner, its superclasses, then every superinterface, as JVMS resolution walks them."""
        chain, interfaces = [], []
        current = owner
        while current is not None:
            chain.append(current)
            cls = self.classes.get(current)
            if cls is None:
                break
            interfaces += cls.interfaces
            current = cls.superclass
        seen = set(chain)
        while interfaces:
            name = interfaces.pop(0)
            if name not in seen:
                seen.add(name)
                chain.append(name)
                if name in self.classes:
                    interfaces += self.classes[name].interfaces
        return chain

    def builtin_queries(self, member):
        owner, name, desc, static, is_field = member
        if is_field or not self.has_class(owner):
            return []
        return [(c, name, desc, static) for c in self.lineage(owner) if c in self.builtins]

    def ask_builtins(self, members):
        queries = sorted({q for m in members for q in self.builtin_queries(m)})
        dotted = [(c.replace("/", "."), n, d, s) for c, n, d, s in queries]
        self.answers = dict(zip(queries, stdlib_api.builtin_calls(self.brolgac, dotted)))

    def has_member(self, member):
        owner, name, desc, static, is_field = member
        if not self.has_class(owner):
            return False
        for current in self.lineage(owner):
            if current in self.builtins:
                if not is_field and self.answers[(current, name, desc, static)]:
                    return True
                continue
            access = self.members.get(current, {}).get((name, desc))
            if access is not None:
                return bool(access & (ACC_PUBLIC | ACC_PROTECTED)) and bool(access & ACC_STATIC) == static
            if name == "<init>":
                return False
        return False


# ---- scope ------------------------------------------------------------------------------------

# In 0.1 scope, deferred past 0.1, not planned, javax.
BUCKETS = {"release": "0.1 scope", "deferred": "deferred past 0.1", "not_planned": "not planned", "javax": "javax"}
IN_BUCKETS = {"all": tuple(BUCKETS), "planned": ("release", "deferred"), "release": ("release",)}


class Rule:
    def __init__(self, table):
        unknown = set(table) - {"bucket", "reason", "record", "modules", "packages", "classes", "members", "signatures"}
        assert not unknown and table["bucket"] in BUCKETS, f"{SCOPE.name}: bad rule {table}"
        self.bucket, self.reason, self.record = table["bucket"], table["reason"], table["record"]
        self.modules = set(table.get("modules", []))
        self.packages = [p.replace(".", "/") for p in table.get("packages", [])]
        self.classes = [c.replace(".", "/") for c in table.get("classes", [])]
        self.members = set(table.get("members", []))
        self.signatures = [f"L{p.replace('.', '/')}/" for p in table.get("signatures", [])]
        assert self.modules or self.packages or self.classes or self.members or self.signatures, \
            f"{SCOPE.name}: empty rule"
        assert not (self.signatures and (self.modules or self.packages or self.classes or self.members)), \
            f"{SCOPE.name}: a signatures rule selects by nothing else"

    def matches(self, module, owner, name, descriptor):
        if self.signatures:
            return descriptor is not None and any(p in descriptor for p in self.signatures)
        if self.members and name not in self.members:
            return False
        if not (self.modules or self.packages or self.classes):
            return True
        return (module in self.modules
                or any(owner.startswith(p + "/") for p in self.packages)
                or any(owner == c or owner.startswith(c + "$") for c in self.classes))


class Scope:
    def __init__(self):
        self.rules = [Rule(t) for t in tomllib.loads(SCOPE.read_text())["rule"]]
        self.modules = package_modules()

    def of(self, owner, name=None, descriptor=None):
        """(bucket, reason) for a type, or for a member of it."""
        module = self.modules.get(owner.rsplit("/", 1)[0])
        for rule in self.rules:
            if rule.matches(module, owner, name, descriptor):
                return rule.bucket, rule.reason
        return "release", ""


# ---- the JDK ----------------------------------------------------------------------------------

def package_modules():
    """{package: module} over the runtime image of the `java` on PATH."""
    props = subprocess.run(["java", corpus_lib.NO_PERF_DATA, "-XshowSettings:properties", "-version"], capture_output=True, text=True,
                           check=True)
    home = re.search(r"java\.home = (.+)", props.stderr).group(1).strip()
    listing = subprocess.run([f"{home}/bin/jimage", corpus_lib.TOOL_NO_PERF_DATA, "list", f"{home}/lib/modules"], capture_output=True,
                             text=True, check=True).stdout
    modules, module = {}, None
    for line in listing.splitlines():
        if line.startswith("Module: "):
            module = line.split(": ", 1)[1]
        elif line.startswith("    ") and line.endswith(".class") and "/" in line:
            modules[line.strip().rsplit("/", 1)[0]] = module
    return modules


def polymorphic_methods():
    """The JDK's signature-polymorphic methods: native varargs methods of MethodHandle and VarHandle."""
    found = set()
    for owner in ("java.lang.invoke.MethodHandle", "java.lang.invoke.VarHandle"):
        for line in stdlib_api.javap([owner]).splitlines():
            if " native " in line and "java.lang.Object..." in line:
                found.add((owner.replace(".", "/"), line.split("(")[0].split()[-1]))
    assert len(found) > 20, found
    return found


# ---- the compiler's own answer ----------------------------------------------------------------

def check(brolgac, stdlib, jar, work, out):
    """`--check` over the same classes the scan reads, from a folder so no Main-Class narrows it."""
    folder = work / jar.stem
    for name, data in jar_classes(jar).items():
        path = folder / f"{name}.class"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    command = [str(brolgac), "--check", "--format=json", "--no-project", "--stdlib", str(stdlib), str(folder)]
    run = subprocess.run(command, capture_output=True, text=True)
    if not run.stdout.startswith("{"):
        raise SystemExit(f"{' '.join(command)}\nexit {run.returncode}\n{run.stderr}")
    out.write_text(run.stdout)
    report = json.loads(run.stdout)
    assert report["scope"]["kind"] == "whole_input", f"{jar.name}: {report['scope']}"
    return report


# ---- measurement ------------------------------------------------------------------------------

class Measurement:
    def __init__(self, jars, brolgac, out):
        """`jars` is {library name: path}."""
        stdlib = corpus_lib.compile_stdlib(brolgac, out)
        self.ours = Library(stdlib, brolgac)
        with concurrent.futures.ProcessPoolExecutor() as pool:
            scanned = dict(zip(jars, pool.map(scan, jars.values())))
        self.left_out_sites = sum(n for _, n in scanned.values())
        polymorphic = polymorphic_methods()

        self.libraries = {}
        for lib, (classes, _) in scanned.items():
            self.libraries[lib] = {}
            for cls, (found, types) in classes.items():
                merged = collections.Counter()
                for member, count in found.items():
                    owner, name, _, static, is_field = member
                    if (owner, name) in polymorphic:
                        member = (owner, name, POLYMORPHIC, static, is_field)
                    merged[member] += count
                self.libraries[lib][cls] = (merged, types)

        self.sites = collections.Counter()
        self.used_by = collections.defaultdict(set)
        types_seen = set()
        for lib, classes in self.libraries.items():
            for found, types in classes.values():
                self.sites.update(found)
                types_seen |= types
                for member in found:
                    self.used_by[member].add(lib)

        (out / "check").mkdir()
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            reports = list(pool.map(
                lambda lib: check(brolgac, stdlib, jars[lib], out / "work" / "classes", out / "check" / f"{lib}.json"),
                jars))
        for lib, report in zip(jars, reports):
            checked = {c["class"] for c in report["program_classes"]}
            assert checked == set(self.libraries[lib]), f"{lib}: --check and the scan read different classes"
        self.have = self.resolve(reports)

        scope = Scope()
        self.member_scope = {m: scope.of(m[0], m[1], m[2]) for m in self.sites}
        self.type_scope = {t: scope.of(t) for t in types_seen}
        self.rules = scope.rules

    def resolve(self, reports):
        """{member: whether it resolves here}."""
        ours = self.ours
        ours.ask_builtins(self.sites)
        have = {}
        for m in self.sites:
            if m[2] == POLYMORPHIC:
                # Any call descriptor resolves when the class has the method.
                have[m] = any(name == m[1] for name, _ in ours.members.get(m[0], {}))
            else:
                have[m] = ours.has_member(m)

        # `--check` has the last word where the compiler lowers a call itself, with no method
        # declared, and where a `super` call finds only an abstract declaration.
        findings = [f["kind"] for report in reports for c in report["program_classes"]
                    for m in c["methods"] if m["name"] != DESERIALIZE for f in m["findings"]]
        flagged = {(k["owner"], k["name"], k["descriptor"]) for k in findings if "name" in k and "owner" in k}
        flagged_super = {(k["owner"], k["name"], k["descriptor"]) for k in findings
                         if k.get("call_kind") == "special" and k["name"] != "<init>"}
        for m in self.sites:
            if not have[m] and m[2] != POLYMORPHIC and ours.has_class(m[0]) \
                    and (m[:3] not in flagged or m[:3] in LOWERED_SPECIAL):
                have[m] = True
            elif have[m] and m[:3] in flagged_super:
                have[m] = False
        return have

    def java_members(self, scope):
        buckets = IN_BUCKETS[scope]
        return [m for m in self.sites if m[0].startswith("java/") and self.member_scope[m][0] in buckets]

    def class_complete(self, found, types, scope):
        buckets = IN_BUCKETS[scope]
        return (all(self.ours.has_class(t) for t in types
                    if t.startswith("java/") and self.type_scope[t][0] in buckets)
                and all(self.have[m] for m in found
                        if m[0].startswith("java/") and self.member_scope[m][0] in buckets))

    def complete_libraries(self, scope):
        return [lib for lib, classes in self.libraries.items()
                if all(self.class_complete(f, t, scope) for f, t in classes.values())]

    def figures(self):
        figures = {}
        for scope in demand_history.SCOPES:
            members = self.java_members(scope)
            had = [m for m in members if self.have[m]]
            classes = [(f, t) for lib in self.libraries.values() for f, t in lib.values()]
            figures["sites", scope] = demand_history.Share(
                sum(self.sites[m] for m in had), sum(self.sites[m] for m in members))
            figures["classes", scope] = demand_history.Share(
                sum(self.class_complete(f, t, scope) for f, t in classes), len(classes))
            figures["members", scope] = demand_history.Share(len(had), len(members))
        return figures


# ---- the report -------------------------------------------------------------------------------

def table(header, rows):
    lines = ["| " + " | ".join(header) + " |", "|" + " --- |" * len(header)]
    lines += ["| " + " | ".join(str(c) for c in row) + " |" for row in rows]
    return "\n".join(lines) + "\n"


def spell(member):
    owner, name, desc = member[:3]
    parameters = desc.split(")")[0] + ")" if desc.startswith("(") else ""
    return f"`{owner.replace('/', '.')}.{name}{parameters}`".replace("Ljava/lang/", "L").replace("Ljava/util/", "L")


def top_missing(measured, buckets, package=None):
    """The most-referenced missing members of the buckets, in `package` and its subpackages when given."""
    prefix = package.replace(".", "/") + "/" if package else ""
    chosen = sorted((m for m in measured.sites if not measured.have[m] and measured.member_scope[m][0] in buckets
                     and m[0].startswith(prefix)),
                    key=lambda m: (-measured.sites[m], -len(measured.used_by[m]), m))[:TOP]
    rows = []
    for m in chosen:
        bucket, reason = measured.member_scope[m]
        rows.append((spell(m), f"{measured.sites[m]:,}", len(measured.used_by[m]),
                     "have" if measured.ours.has_class(m[0]) else "missing",
                     reason if bucket != "release" else BUCKETS[bucket]))
    return table(("Member", "Sites", "Libraries", "Owner class", "Counted as"), rows)


def scope_table(rules):
    def selects(rule):
        owners = [f"`{n}`" for n in sorted(rule.modules)]
        owners += [f"`{n.replace('/', '.')}`" for n in (*rule.packages, *rule.classes)]
        if rule.signatures:
            return ["any member whose signature names a type in "
                    + ", ".join(f"`{p[1:-1].replace('/', '.')}`" for p in rule.signatures)]
        if not rule.members:
            return owners
        names = (", ".join(f"`{m}`" for m in sorted(rule.members)) if len(rule.members) <= 5
                 else f"{len(rule.members)} named members")
        return [f"{names} of {', '.join(owners) or 'any class'}"]

    grouped = collections.defaultdict(list)
    for rule in rules:
        grouped[BUCKETS[rule.bucket], rule.reason, rule.record] += selects(rule)
    return table(("Counted as", "What", "Selects", "Recorded in"),
                 [(bucket, reason, "; ".join(selected), record)
                  for (bucket, reason, record), selected in grouped.items()])


def report(measured, rows, jdk):
    row = rows[-1]
    md = ["# Library coverage by demand\n",
          "<!-- Generated by `just demand-coverage`. Do not edit. -->\n",
          "Generated by `just demand-coverage` (`scripts/demand_coverage.py`); do not edit.\n",
          f"What {row.libraries} popular open-source libraries reference in the JDK, and how much of it "
          f"resolves here. Measured at commit `{row.commit}` ({row.date}) against {jdk}.\n"]

    headline = []
    for measure, title in (("sites", "Reference sites that resolve"),
                           ("classes", "Classes missing nothing"),
                           ("members", "Distinct members we have")):
        shares = [row.figures[measure, s] for s in demand_history.SCOPES]
        headline.append((title, *(f"{x.percent()} ({x.have:,} / {x.total:,})" for x in shares)))
    scope_titles = [demand_history.SCOPE_TITLES[s] for s in demand_history.SCOPES]
    md.append("## Headline\n\n" + table(("Figure", *scope_titles), headline))

    complete = []
    for scope in demand_history.SCOPES:
        names = measured.complete_libraries(scope)
        complete.append((demand_history.SCOPE_TITLES[scope], f"{len(names)} of {row.libraries}",
                         ", ".join(names) or "none"))
    md.append("## Complete libraries\n\nA library is complete when none of its classes is missing anything.\n\n"
              + table(("Scope", "Libraries", "Which"), complete))

    md.append(demand_history.history_section(rows))
    md.append(f"## Top {TOP} missing members, 0.1 scope\n\n" + top_missing(measured, ("release",)))
    md.append(f"## Top {TOP} missing members, outside 0.1 scope\n\n"
              + top_missing(measured, ("deferred", "not_planned", "javax")))
    for package in RANKED_PACKAGES:
        md.append(f"## Top {TOP} missing members of `{package}`\n\nIts subpackages included.\n\n"
                  + top_missing(measured, tuple(BUCKETS), package))

    misses = collections.defaultdict(list)
    for m in measured.sites:
        if not measured.have[m]:
            misses[measured.member_scope[m][0]].append(m)
    md.append("## Misses by bucket\n\n" + table(
        ("Bucket", "Distinct members", "Sites"),
        [(title, f"{len(misses[b]):,}", f"{sum(measured.sites[m] for m in misses[b]):,}")
         for b, title in BUCKETS.items()]))

    md.append("## Definitions\n\n" + table(("Term", "Meaning"), [
        ("Reference site", "One field access or `invoke*` instruction whose owner is `java.*`, plus each `java.*` "
         "method handle an `invokedynamic` passes to its bootstrap"),
        ("Distinct member", "(owner as the bytecode names it, name, descriptor) with at least one site. The "
         "signature-polymorphic methods of `MethodHandle` and `VarHandle` count once per name"),
        ("We have it", "Our class files or the compiler's built-ins resolve it as public or protected with the same "
         "static-ness; `brolgac --check` overrides this where the compiler lowers a call itself or a `super` call "
         "finds only an abstract method"),
        ("Class missing nothing", "Its `java.*` superclass and interfaces, the types it creates, casts to, tests, "
         "loads or catches, and every one of its sites exist"),
        ("Without Not Planned", "Leaves out references the table below counts as not planned"),
        ("0.1 scope", "Also leaves out references counted as deferred past 0.1"),
        ("Percent", "Rounded down to a tenth"),
    ]))
    md.append("Rules are tried in order, from `tests/status/demand-scope.toml`. A reference none selects is in "
              "0.1 scope. A package includes its subpackages and a class its nested classes.\n\n"
              + scope_table(measured.rules))
    md.append("## Limits\n\n"
              f"- **A sample.** The libraries of `tests/status/demand-libraries.toml` were picked by hand to cover "
              "common kinds of dependency. They are not a popularity ranking and hold no applications, so they "
              "under-count what application code leans on, such as `Collectors`.\n"
              "- **Static references only.** Reflection, service loading and class names in strings are invisible, "
              "and so is how often a site runs or whether any program reaches it.\n"
              "- **Present is not correct.** A member that exists may behave differently from the JVM or throw "
              "`UnsupportedOperationException`. The status page records those limits.\n"
              "- **Not counted.** Types that appear only in descriptors, calls on arrays, calls whose owner is a "
              "library class that inherits a `java.*` member, and javac's `$deserializeLambda$` methods "
              f"({measured.left_out_sites:,} sites here), which only deserialization calls.\n"
              "- **Sites flatter.** A few very common members, such as `StringBuilder.append`, make up a large "
              "share of all sites. The class and member figures are the harder ones.\n"
              "- **Moves without library work.** Changing the library list or the scope rules moves every figure.\n")
    return "\n".join(md)


# ---- the run ----------------------------------------------------------------------------------

def measured_commit(commit, date):
    """(commit, its date, whether the measured sources differ from it)."""
    if commit or date:
        if not (commit and date):
            raise SystemExit("--commit and --date go together")
        return commit[:12], date, False
    if not (REPO / ".git").exists():
        raise SystemExit("this checkout has no .git, so pass --commit and --date of the commit measured")

    def git(*args):
        return subprocess.run(["git", *args], cwd=REPO, capture_output=True, text=True, check=True).stdout.strip()

    dirty = bool(git("status", "--porcelain", "--", *MEASURED_SOURCES))
    return git("rev-parse", "HEAD")[:12], git("log", "-1", "--format=%cs"), dirty


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--out", type=pathlib.Path,
                        default=pathlib.Path(os.environ.get("CARGO_TARGET_DIR", REPO / "target")) / "demand-coverage")
    parser.add_argument("--commit", help="the commit being measured, for a checkout without .git")
    parser.add_argument("--date", help="that commit's date")
    parser.add_argument("--note", type=demand_history.note, default="", help="the history row's note")
    args = parser.parse_args()
    commit, date, dirty = measured_commit(args.commit, args.date)

    cache = args.cache.resolve()
    jars = {}
    for jar in tomllib.loads(LIBRARIES.read_text())["jar"]:
        corpus_fetch.fetch_jar(cache, jar)
        jars[jar["name"]] = corpus_lib.jar_path(cache, jar)

    brolgac = corpus_lib.build_release(["brolgac"]) / "brolgac"
    out = args.out.resolve()
    corpus_lib.replace_out(out)
    measured = Measurement(jars, brolgac, out)
    shutil.rmtree(out / "work")

    row = demand_history.Row(date, commit, len(jars), len(measured.complete_libraries("release")),
                             measured.figures(), args.note)
    rows = demand_history.with_row(demand_history.read(), row)
    jdk = subprocess.run(["java", corpus_lib.NO_PERF_DATA, "-version"], capture_output=True, text=True, check=True).stderr.splitlines()[0]
    text = report(measured, rows, jdk)

    with open(out / "members.tsv", "w") as tsv:
        tsv.write("owner\tname\tdescriptor\tstatic\tfield\tsites\tlibraries\thave\tbucket\n")
        for m in sorted(measured.sites):
            cells = (*m[:3], int(m[3]), int(m[4]), measured.sites[m], len(measured.used_by[m]),
                     int(measured.have[m]), measured.member_scope[m][0])
            tsv.write("\t".join(map(str, cells)) + "\n")

    if dirty:
        (out / demand_history.REPORT.name).write_text(text)
        print(f"{', '.join(MEASURED_SOURCES)} have uncommitted changes, so the committed files are unchanged; "
              f"the report is {out / demand_history.REPORT.name}")
    else:
        demand_history.HISTORY.write_text(demand_history.render(rows))
        demand_history.REPORT.write_text(text)
        print(f"wrote {demand_history.REPORT.relative_to(REPO)}")
    print(demand_history.summary_line(rows))


if __name__ == "__main__":
    main()
