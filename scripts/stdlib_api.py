#!/usr/bin/env python3
"""Compares the public and protected surface of our standard library with JDK 25's, using javap.

usage: scripts/stdlib_api.py STDLIB_CLASSES_DIR [CLASS ...]
       scripts/stdlib_api.py STDLIB_CLASSES_DIR --coverage OUT.json --brolgac BIN

STDLIB_CLASSES_DIR is the output of `brolgac --build-stdlib`. CLASS names are like
java.lang.Byte; without any, every top-level public class in the folder is compared. For each
class it prints the members only we have (which must not exist), the members only the JDK has
(gaps), and members whose modifiers differ. Exits 1 if any class has a member the JDK lacks.

--coverage writes, per package, every public JDK class with its public and protected members and
which of them we have. The packages are the JDK packages where we have at least one public
class, plus ABSENT_PACKAGES. A class we lack counts all its members as missing. Classes the
compiler defines itself (`brolgac --builtin-classes`) have no class files; for those the
compiler says which member calls compile (`brolgac --builtin-calls`).
"""

import argparse
import json
import pathlib
import re
import subprocess
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402

# Notable packages where we have no class, counted so their absence shows.
ABSENT_PACKAGES = ["java.lang.invoke", "java.lang.reflect", "java.net", "java.nio.file",
                   "java.util.concurrent", "java.util.concurrent.atomic"]
ANONYMOUS = re.compile(r"\$\d")

MEMBER = re.compile(r"^  (?P<decl>[^=]*?)(?P<name>[\w$<>]+)(?:\(.*\))?(?: throws [\w.$, ]+)?;$")


def javap(targets):
    out = subprocess.run(["javap", corpus_lib.TOOL_NO_PERF_DATA, "-protected", "-s", *targets], capture_output=True, text=True)
    if out.returncode != 0:
        raise SystemExit(out.stderr)
    return out.stdout


def parse(text):
    """Splits javap output into {class: (header, {(name, descriptor): modifiers})}."""
    classes = {}
    current = None
    pending = None
    for line in text.splitlines():
        if line.startswith("Compiled from"):
            continue
        if not line.startswith(" ") and line.endswith("{"):
            header = line[:-1].strip()
            name = re.search(r"(?:class|interface|enum|record) ([\w.$]+)", header).group(1)
            current = {}
            classes[name] = (normalize_header(header), current)
        elif line.startswith("    descriptor: ") and pending is not None:
            decl, member = pending
            current[(member, line.split(": ", 1)[1])] = modifiers(decl)
            pending = None
        elif line.startswith("  ") and not line.startswith("    "):
            m = MEMBER.match(line)
            if m:
                pending = (m.group("decl"), m.group("name"))
    return classes


def modifiers(decl):
    words = decl.split()
    return " ".join(w for w in words if w in {"public", "protected", "static", "final", "abstract", "default"})


def normalize_header(header):
    """Drops generic arguments, which javap prints only when a Signature attribute exists."""
    while "<" in header:
        header = re.sub(r"<[^<>]*>", "", header)
    return re.sub(r"\s+", " ", header)


def superclass(header):
    m = re.search(r" extends ([\w.$]+)", header)
    return m.group(1) if m and " interface " not in f" {header}" else None


def inherited(ours, name, key):
    """Whether one of our superclasses declares this instance member."""
    parent = superclass(ours[name][0])
    while parent in ours:
        members = ours[parent][1]
        if key in members and "static" not in members[key]:
            return True
        parent = superclass(ours[parent][0])
    return False


def interfaces(header):
    m = re.search(r" implements ([\w.$, ]+)", header)
    return [i.strip() for i in m.group(1).split(",")] if m else []


def inherited_constant(ours, name, key):
    """Whether an interface our class implements declares this field, which the class then has:
    `StandardCharsets` takes its UTF-32 constants from `Utf32Charsets`."""
    return not key[1].startswith("(") and any(i in ours and key in ours[i][1] for i in interfaces(ours[name][0]))


def missing_members(ours, name, jdk_members):
    """The JDK's members of class `name` that our class neither declares nor inherits."""
    our_members = ours[name][1]
    return sorted(k for k in set(jdk_members) - set(our_members)
                  if not (inherited(ours, name, k) if "static" not in jdk_members[k]
                          else inherited_constant(ours, name, k)))


def class_names(root):
    """Every named class in a class folder, as dotted names."""
    return sorted(p.relative_to(root).with_suffix("").as_posix().replace("/", ".")
                  for p in root.rglob("*.class") if not ANONYMOUS.search(p.name))


def public_classes(classes):
    """Names of classes that code outside their package can name: public, and so is each outer class."""
    def public(name):
        if " public " not in f" {classes[name][0]} ":
            return False
        outer = name.rsplit("$", 1)[0] if "$" in name else None
        return outer is None or (outer in classes and public(outer))
    return {n for n in classes if public(n)}


def package_of(name):
    return name.rsplit(".", 1)[0]


def jdk_classes(packages):
    """The classes in these packages, from every module of the runtime image of the `java` on PATH."""
    props = subprocess.run(["java", corpus_lib.NO_PERF_DATA, "-XshowSettings:properties", "-version"], capture_output=True, text=True)
    home = re.search(r"java\.home = (.+)", props.stderr).group(1).strip()
    listing = subprocess.run([f"{home}/bin/jimage", corpus_lib.TOOL_NO_PERF_DATA, "list", f"{home}/lib/modules"], capture_output=True,
                             text=True, check=True).stdout
    names = []
    for line in listing.splitlines():
        if line.endswith(".class") and line.startswith("    "):
            name = line.strip()[:-len(".class")].replace("/", ".")
            if package_of(name) in packages and not ANONYMOUS.search(name) and "-" not in name:
                names.append(name)
    return sorted(names)


def builtin_calls(brolgac, queries):
    """Asks the compiler which member calls on its built-in classes compile."""
    lines = "".join(f"{owner.replace('.', '/')} {name} {desc} {'static' if static else 'instance'}\n"
                    for owner, name, desc, static in queries)
    out = subprocess.run([brolgac, "--builtin-calls"], input=lines, capture_output=True, text=True, check=True)
    answers = out.stdout.split()
    assert len(answers) == len(queries), out.stderr
    return [a == "true" for a in answers]


def member_record(key, modifiers):
    name, descriptor = key
    return {"name": name, "descriptor": descriptor, "modifiers": modifiers}


def coverage(root, brolgac, out_path):
    names = class_names(root)
    ours = parse(javap([str(root / (n.replace(".", "/") + ".class")) for n in names]))
    ours_public = public_classes(ours)
    listed = subprocess.run([brolgac, "--builtin-classes"], capture_output=True, text=True, check=True)
    builtins = {line.replace("/", ".") for line in listed.stdout.split()} - set(ours)
    packages = {package_of(n) for n in ours_public | builtins} | set(ABSENT_PACKAGES)
    jdk = parse(javap(jdk_classes(packages)))
    jdk_public = sorted(public_classes(jdk))

    queries = []
    for name in jdk_public:
        if name in builtins:
            simple = name.rsplit(".", 1)[1]
            for (member, desc), mods in jdk[name][1].items():
                if desc.startswith("("):
                    queries.append((name, "<init>" if member == simple else member, desc, "static" in mods))
    answers = dict(zip(queries, builtin_calls(brolgac, queries))) if queries else {}

    by_package = {p: [] for p in sorted(packages)}
    for name in jdk_public:
        members = jdk[name][1]
        if name in ours:
            status = "present"
            missing = missing_members(ours, name, members)
        elif name in builtins:
            status = "builtin"
            simple = name.rsplit(".", 1)[1]
            missing = sorted(k for k, mods in members.items()
                             if not k[1].startswith("(")
                             or not answers[(name, "<init>" if k[0] == simple else k[0], k[1], "static" in mods)])
        else:
            status = "missing"
            missing = sorted(members)
        by_package[package_of(name)].append({
            "name": name,
            "status": status,
            "members": len(members),
            "present": len(members) - len(missing),
            "missing": [member_record(k, members[k]) for k in missing],
        })
    version = subprocess.run(["java", corpus_lib.NO_PERF_DATA, "-version"], capture_output=True, text=True).stderr.splitlines()[0]
    report = {
        "jdk": version,
        "absent_packages": ABSENT_PACKAGES,
        # A package of our own, with no public JDK class, is no part of the comparison.
        "packages": [{"name": p, "classes": classes} for p, classes in by_package.items() if classes],
    }
    pathlib.Path(out_path).write_text(json.dumps(report, indent=1, sort_keys=True) + "\n")


def main():
    parser = argparse.ArgumentParser(usage=__doc__)
    parser.add_argument("root", type=pathlib.Path)
    parser.add_argument("classes", nargs="*")
    parser.add_argument("--coverage", type=pathlib.Path)
    parser.add_argument("--brolgac")
    args = parser.parse_args()
    root = args.root
    if args.coverage:
        if not args.brolgac:
            parser.error("--coverage needs --brolgac")
        coverage(root, args.brolgac, args.coverage)
        return
    names = args.classes
    if not names:
        names = sorted(p.relative_to(root).with_suffix("").as_posix().replace("/", ".")
                       for p in root.rglob("*.class") if "$" not in p.name)
    ours = parse(javap([str(root / (n.replace(".", "/") + ".class")) for n in names]))
    # The interfaces of ours that the named classes implement, for the constants they inherit.
    implemented = [root / (i.replace(".", "/") + ".class")
                   for i in sorted({i for header, _ in ours.values() for i in interfaces(header)} - set(ours))]
    implemented = [str(p) for p in implemented if p.exists()]
    if implemented:
        ours.update(parse(javap(implemented)))
    jdk_names = [n for n in names if subprocess.run(
        ["javap", corpus_lib.TOOL_NO_PERF_DATA, "-protected", n], capture_output=True).returncode == 0]
    jdk = parse(javap(jdk_names)) if jdk_names else {}

    extra_total = 0
    for name in names:
        if name not in ours:
            continue
        our_header, our_members = ours[name]
        if name not in jdk:
            if "public" in our_header:
                print(f"## {name}\n\nnot a public JDK class, but public here\n")
                extra_total += 1
            continue
        jdk_header, jdk_members = jdk[name]
        extra = sorted(set(our_members) - set(jdk_members))
        missing = missing_members(ours, name, jdk_members)
        differ = sorted(k for k in set(our_members) & set(jdk_members) if our_members[k] != jdk_members[k])
        if not (extra or missing or differ or our_header != jdk_header):
            continue
        print(f"## {name}\n")
        if our_header != jdk_header:
            print(f"- header: ours `{our_header}`, JDK `{jdk_header}`")
        for m, d in extra:
            print(f"- extra: `{m}{d}`")
        for m, d in missing:
            print(f"- missing: `{m}{d}`")
        for k in differ:
            print(f"- modifiers of `{k[0]}{k[1]}`: ours `{our_members[k]}`, JDK `{jdk_members[k]}`")
        print()
        extra_total += len(extra)
    sys.exit(1 if extra_total else 0)


if __name__ == "__main__":
    main()
