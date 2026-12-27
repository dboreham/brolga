#!/usr/bin/env python3
"""Runs random small class paths on `java` and `brolgac --run` and sorts the pairs.

    python3 tests/classpath-compare/compare.py --brolgac target/release/brolgac --seed 815 --minutes 10

The fixed cases run first, then random ones. Case N of a seed is the same on every run.

A finding is one of these, and its files are kept under --out:
- both run and print something else, without a warning that names each class or resource that
  differs;
- `java` fails and brolgac runs;
- brolgac panics or hangs;
- a fixed case ends another way than it says.

A `java` that runs into the time limit is counted on its own. Needs `java` and `javac` 25 and
Linux or macOS.
"""

import argparse
import collections
import concurrent.futures
import io
import os
import pathlib
import random
import re
import shlex
import shutil
import subprocess
import tempfile
import time
import zipfile

MAIN = """
public class Main {
    static String dep() {
        try { return Dep.name(); } catch (NoClassDefFoundError e) { return "-"; }
    }
    static String aux() {
        try { return Aux.name(); } catch (NoClassDefFoundError e) { return "-"; }
    }
    public static void main(String[] args) throws Exception {
        var in = Main.class.getResourceAsStream("/r.txt");
        System.out.println(dep() + " " + aux() + " " + (in == null ? "-" : new String(in.readAllBytes())));
    }
}
"""
COPIES = 6


def compile_programs(work):
    """The class files every case is made of, as name -> bytes."""
    classes = {}

    def javac(tag, name, text):
        folder = work / tag
        folder.mkdir(parents=True)
        (folder / f"{name}.java").write_text(text)
        subprocess.run(["javac", "-proc:none", "-d", folder, folder / f"{name}.java"], check=True,
                       cwd=folder)
        return (folder / f"{name}.class").read_bytes()

    for name in ("Dep", "Aux"):
        classes[name] = [
            javac(f"{name}{n}", name, f'public class {name} {{ public static String name() {{ return "{n}"; }} }}')
            for n in range(COPIES)
        ]
    (work / "stubs").mkdir()
    for name in ("Dep", "Aux"):
        (work / "stubs" / f"{name}.java").write_text(
            f'public class {name} {{ public static String name() {{ return ""; }} }}')
    (work / "stubs" / "Main.java").write_text(MAIN)
    subprocess.run(["javac", "-proc:none", "-d", "stubs", "stubs/Dep.java", "stubs/Aux.java",
                    "stubs/Main.java"], check=True, cwd=work)
    classes["Main"] = (work / "stubs" / "Main.class").read_bytes()
    # For the fixed cases: a class in a package, which a linked folder can supply.
    for text in ("first", "later"):
        classes[f"p.Q {text}"] = javac_packaged(
            work / f"q-{text}", "p/Q", f'package p; public class Q {{ public static String name() '
            f'{{ return "{text}"; }} }}')
    classes["PackageMain"] = javac_packaged(
        work / "package-main", "PackageMain",
        "public class PackageMain { public static void main(String[] args) { "
        "System.out.println(p.Q.name()); } }",
        {"p/Q": "package p; public class Q { public static String name() { return null; } }"})
    return classes


def javac_packaged(work, name, text, others=None):
    """Compiles `name` with the sources it needs and returns its class file."""
    sources = []
    for path, source in {name: text, **(others or {})}.items():
        file = work / "src" / f"{path}.java"
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(source)
        sources.append(file)
    subprocess.run(["javac", "-proc:none", "-d", work / "out", *sources], check=True, cwd=work)
    return (work / "out" / f"{name}.class").read_bytes()


def fixed_cases(classes):
    """Cases that walk layouts which random ones seldom or never make. Each gives its files, its
    links, its class path, how it has to end, and the warning that excuses its difference."""
    main = {"main/PackageMain.class": classes["PackageMain"]}
    both = {"first/p/Q.class": classes["p.Q first"], "later/p/Q.class": classes["p.Q later"]}
    dep = {"main/Main.class": classes["Main"], "last/Dep.class": classes["Dep"][1],
           "last/Aux.class": classes["Aux"][0]}
    section = "Name: z\r\nX: 1\r\n\r\n"
    jar = io.BytesIO()
    with zipfile.ZipFile(jar, "w") as archive:
        archive.writestr("META-INF/MANIFEST.MF",
                         f"Manifest-Version: 1.0\r\nClass-Path: none\r\n\r\n{section}{section}")
        archive.writestr("p/Q.class", classes["p.Q first"])
    return {
        "a class folder in a wildcard": (
            {**dep, "lib/x.jar/Dep.class": classes["Dep"][0]}, {},
            ("main:lib/*:last", "Main"), "same output", None),
        "a link inside a class folder": (
            {**main, "cp/real/Q.class": classes["p.Q first"], "later/p/Q.class": classes["p.Q later"]},
            {"cp/p": "real"}, ("main:cp:later", "PackageMain"), "same output", None),
        "a link to a parent": (
            {**main, "cp/Q.class": classes["p.Q first"], "later/p/Q.class": classes["p.Q later"]},
            {"cp/p": "."}, ("main:cp:later", "PackageMain"), "different, with a warning",
            "cp!p: warning: symbolic link to"),
        "a folder that cannot be listed": (
            {**main, **both}, {}, ("main:first:later", "PackageMain"), "refused by us", None),
        "two sections with one name": (
            {**main, **both, "two.jar": jar.getvalue()}, {},
            ("main:two.jar:later", "PackageMain"), "refused by us", None),
    }


def excused(java_out, our_out, warnings):
    """Whether warnings name every class and resource whose output differs."""
    theirs, ours = java_out.split(), our_out.split()
    if len(theirs) != 3 or len(ours) != 3:
        return False
    classes = [line for line in warnings if re.search(r"warning: (Dep|Aux)\b.* differs? in ", line)]
    for name, a, b in zip(("Dep", "Aux", "r.txt"), theirs, ours):
        if a == b:
            continue
        if name == "r.txt":
            named = any("warning: r.txt differs in " in line or 'resource "r.txt"' in line
                        for line in warnings)
        else:
            # One line stands for a pair of jars: the first class by name and a count.
            named = any(f"warning: {name} " in line or " other class" in line for line in classes)
        if not named:
            return False
    return True


class Case:
    def __init__(self, rng, root, classes):
        self.rng = rng
        self.root = root
        self.classes = classes
        # Most cases stay near what tools write, so that a fair share of them runs.
        self.odd = rng.choice([0.0, 0.02, 0.08, 0.25])

    def chance(self, p):
        return self.rng.random() < p

    def unusual(self, weight=1.0):
        return self.chance(self.odd * weight)

    def copy(self, name):
        return self.rng.choice(self.classes[name])

    def path_tokens(self):
        plain = ["l0.jar", "l1.jar", "sub/l2.jar", "d0/", "l3.zip"]
        odd = ["d0", "./l0.jar", "l0.jar/", "d0/.", "d0//", "sp%20ace.jar", "l%30.jar", "l0.jar#f",
               "l0.jar?q", "absent.jar", ".", "./", "sub/../l1.jar", "../l0.jar", "linked.jar",
               "ln/l1.jar", "dangling.jar", "%zz", "file:l0.jar", "l0.jar\x01", "d0\x0b",
               "linkdir/", "w/x.jar", "w/x.jar/", "w.jar", "/l0.jar"]
        tokens = [self.rng.choice(odd) if self.unusual(1.5) else self.rng.choice(plain)
                  for _ in range(self.rng.randint(1, 3))]
        sep = self.rng.choice([" "] * 8 + ["  ", "\t", "\x0c"])
        return sep.join(tokens)

    def header(self, name, value):
        if self.unusual(0.5):
            name = self.rng.choice([name.upper(), name.lower()])
        colon = self.rng.choice([":", " : ", ":  ", ": \t"]) if self.unusual(0.4) else ": "
        if self.unusual(0.4):
            value += self.rng.choice([" ", "\t", "\x01", "\xe9", " x"])
        line = name + colon + value
        end = self.rng.choice(["\n", "\r"]) if self.chance(0.15) else "\r\n"
        at_least = len(name) + 2
        if len(line) > max(12, at_least + 1) and (self.chance(0.15) or len(line) > 70):
            at = self.rng.randrange(1 if self.unusual() else at_least, len(line))
            line = line[:at] + end + " " + line[at:]
        return line + end

    def manifest(self, main):
        lines = [self.header("Manifest-Version", "1.0")]
        if main:
            lines.append(self.header("Main-Class", "Main"))
        if self.chance(0.35):
            lines.append(self.header("Multi-Release", "true" if not self.unusual() else "false"))
        # A launch jar usually names, last, a folder with every class, so that a case mostly
        # turns on which copy wins and not on whether there is one.
        last = main and self.chance(0.85)
        if last or self.chance(0.6 if main else 0.3):
            tokens = self.path_tokens() if self.chance(0.7) else ""
            lines.append(self.header("Class-Path", f"{tokens} zz/".strip() if last else tokens))
        if self.unusual(0.4):
            lines.append(self.header(self.rng.choice(["Class-Path", "Multi-Release", "Main-Class"]),
                                     self.rng.choice(["l1.jar", "true", "false", "Main", ""])))
        if self.unusual(0.6):
            junk = self.rng.choice(["junk\r\n", "\r\n", " \r\n", " x\r\n", "X: " + "y" * 520 + "\r\n",
                                    "X: " + "y" * 508 + "\r\n", "\r\nName: z\r\n", "\r\nX: y\r\n",
                                    "X.y: z\r\n"])
            lines.insert(self.rng.randint(0, len(lines)), junk)
        text = "".join(lines)
        if self.unusual(0.6):
            text = text.rstrip("\r\n")
        elif self.unusual(0.4):
            text += self.rng.choice([" x", "junk", "X: y", "\x1a"])
        return text.encode("utf-8")

    def jar(self, path, main=False):
        rng = self.rng
        entries = []
        if main or self.chance(0.2):
            entries.append(("Main.class", self.classes["Main"]))
        for name in ("Dep", "Aux"):
            if self.chance(0.5):
                entries.append((f"{name}.class", self.copy(name)))
            if self.chance(0.12):
                versions = ["9", "17", "25"]
                if self.unusual(2):
                    versions = ["0", "7", "8", "26", "08", "+9", " 9", "x"]
                entries.append((f"META-INF/versions/{rng.choice(versions)}/{name}.class", self.copy(name)))
        if self.chance(0.3):
            entries.append(("r.txt", f"r{rng.randrange(9)}".encode()))
        if self.unusual(0.3):
            entries.append((rng.choice(["META-INF/versions/9", "META-INF/", "d/", "Dep.class/"]), b""))
        if main or self.chance(0.6):
            name = "META-INF/MANIFEST.MF"
            if self.unusual(0.3):
                name = rng.choice(["meta-inf/manifest.mf", "META-INF/Manifest.mf"])
            entries.append((name, self.manifest(main)))
            if self.unusual(0.3):
                other = rng.choice(["meta-inf/manifest.mf", "Meta-Inf/MANIFEST.MF"])
                if other != name:
                    entries.append((other, self.manifest(main)))
        rng.shuffle(entries)
        data = io.BytesIO()
        method = rng.choice([zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED])
        with zipfile.ZipFile(data, "w", method) as archive:
            seen = set()
            for name, content in entries:
                if name not in seen:
                    seen.add(name)
                    archive.writestr(name, content)
            if self.unusual(0.2):
                archive.comment = b"made at random"
        data = data.getvalue()
        if self.unusual(0.15):
            data = b"#!/bin/sh\nexit 1\n" + data
        if self.unusual(0.1):
            kind = rng.randrange(3)
            at = rng.randrange(len(data))
            if kind == 0:
                data = data[:at]
            elif kind == 1:
                data = data[:at] + bytes([data[at] ^ 0x40]) + data[at + 1:]
            else:
                data = b""
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def folder(self, path):
        folder = self.root / path
        folder.mkdir(parents=True, exist_ok=True)
        for name in ("Dep", "Aux"):
            if self.chance(0.5):
                (folder / f"{name}.class").write_bytes(self.copy(name))
        if self.chance(0.3):
            (folder / "r.txt").write_text(f"r{self.rng.randrange(9)}")

    def link(self, target, path):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        if not os.path.lexists(path):
            path.symlink_to(target)

    def make(self):
        """Writes the files and returns (java arguments, brolgac arguments)."""
        rng = self.rng
        for folder in ("app/zz", "real/zz", "linked/zz"):
            (self.root / folder).mkdir(parents=True)
            for name in ("Dep", "Aux"):
                (self.root / folder / f"{name}.class").write_bytes(self.copy(name))
        self.jar("app/start.jar", main=True)
        for name in ("app/l0.jar", "app/l1.jar", "app/sub/l2.jar", "app/l3.zip"):
            if self.chance(0.8):
                self.jar(name)
        if self.chance(0.6):
            self.folder("app/d0")
        if self.chance(0.3):
            self.jar("app/sp ace.jar")
        # Links, each beside neighbours of its own.
        self.jar("real/r.jar", main=True)
        for name in ("real/l0.jar", "far/l1.jar", "linked/l0.jar"):
            if self.chance(0.6):
                self.jar(name)
        self.link("../real/r.jar", "app/linked.jar")
        self.link("../linked/start.jar", "app/dangling.jar")
        self.link("../far", "app/ln")
        self.link("linked.jar", "app/chain.jar")
        self.link("d0", "app/linkdir")
        self.link("../app/start.jar", "linked/start-link.jar")
        # Wildcard folder.
        for name in ("app/w/a.jar", "app/w/b.jar", "app/w/c.JAR"):
            if self.chance(0.45):
                self.jar(name)
        if self.chance(0.15):
            self.folder("app/w/x.jar")
        if self.chance(0.1):
            self.jar(rng.choice(["app/w/.h.jar", "app/w/m.Jar", "app/w/in/n.jar"]))
        if self.chance(0.15):
            self.link("../../real/r.jar", "app/w/z.jar")

        if self.chance(0.45):
            jar = "app/start.jar"
            if self.chance(0.2):
                jar = rng.choice(["app/linked.jar", "app/chain.jar", "linked/start-link.jar",
                                  "app/dangling.jar", "real/r.jar"])
            return ["-jar", jar], ["-jar", jar]
        pool = ["app/start.jar", "app/l0.jar", "app/l1.jar", "app/d0", "app/w/*", "app/linked.jar",
                "linked/start-link.jar", "app/l3.zip", "app/absent.jar", "app/chain.jar", "app/w"]
        entries = rng.sample(pool, rng.randint(1, 4))
        if not any(entry.endswith(("start.jar", "linked.jar", "start-link.jar", "chain.jar"))
                   for entry in entries):
            entries.insert(rng.randint(0, len(entries)), "app/start.jar")
        if self.chance(0.85):
            entries.append("app/zz")
        class_path = ":".join(entries)
        java = ["-cp", class_path, "Main"]
        # The same entries named without an option.
        if self.chance(0.15) and all("*" not in e and (self.root / e).exists() for e in entries):
            return java, [*entries, "--main=Main"]
        return java, ["-cp", class_path, "--main=Main"]


def run(command, cwd, timeout):
    try:
        done = subprocess.run(command, cwd=cwd, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, "", "timed out"
    return done.returncode, done.stdout.decode(errors="replace"), done.stderr.decode(errors="replace")


def reason(stderr):
    """The first line that says why, with names and numbers taken out, to group by."""
    lines = [line for line in stderr.splitlines()
             if line and not re.search(r"warning|followed manifest|built the standard", line)]
    line = lines[0] if lines else "(nothing printed)"
    line = re.sub(r"(brolgac: )?\S*(\.jar|\.zip|\.JAR)(!\S+)?", "X", line)
    return re.sub(r"\d+", "N", line)[:150]


def compare(options, root, java_args, our_args, excuse):
    """Runs one case both ways. `excuse` replaces the rule for a warning that names what differs."""
    java_status, java_out, _ = run(["java", *java_args], root, 60)
    ours = [options.brolgac, "--no-project", "--run", *our_args]
    status, our_out, errors = run(ours, root, 120)
    warnings = [line for line in errors.splitlines() if "warning:" in line]
    if status is None or "panicked at" in errors:
        kind = "finding: panic or hang"
    elif java_status is None:
        kind = "java ran into the time limit"
    elif java_status == 0 and status == 0:
        if java_out == our_out:
            kind = "same output"
        elif (any(excuse in line for line in warnings) if excuse
              else excused(java_out, our_out, warnings)):
            kind = "different, with a warning"
        else:
            kind = "finding: different, without a warning that names it"
    elif java_status != 0 and status != 0:
        kind = "refused by both"
    elif status != 0:
        kind = "refused by us"
    else:
        kind = "finding: java fails and we run"
    return kind, java_out, ours, our_out, errors


def fixed(name, case, options, out):
    files, links, (class_path, main_class), expected, excuse = case
    root = pathlib.Path(tempfile.mkdtemp(prefix="fixed-", dir=out))
    for path, data in files.items():
        (root / path).parent.mkdir(parents=True, exist_ok=True)
        (root / path).write_bytes(data)
    for path, target in links.items():
        (root / path).symlink_to(target)
    closed = root / "first/p" if name == "a folder that cannot be listed" else None
    if closed:
        # Its files can still be opened by name, as `java` opens them.
        closed.chmod(0o111)
    try:
        if closed and os.access(closed, os.R_OK):
            return "fixed case skipped: permissions do not apply to this user", None
        kind, java_out, ours, our_out, errors = compare(
            options, root, ["-cp", class_path, main_class],
            ["-cp", class_path, f"--main={main_class}"], excuse)
    finally:
        if closed:
            closed.chmod(0o755)
    if kind == expected:
        shutil.rmtree(root)
        return kind, None
    return "finding: fixed case", (
        f"fixed case, {name}: {kind}, expected {expected}\n  cd {root}\n  java prints "
        f"{java_out.strip()!r}\n  {shlex.join(ours)}   -> {our_out.strip()!r}\n"
        + "".join(f"  | {line}\n" for line in errors.splitlines()[:8]))


def one(number, options, classes, out):
    root = pathlib.Path(tempfile.mkdtemp(prefix=f"case{number}-", dir=out))
    case = Case(random.Random(f"{options.seed}:{number}"), root, classes)
    java_args, our_args = case.make()
    kind, java_out, ours, our_out, errors = compare(options, root, java_args, our_args, None)
    finding = None
    if kind.startswith("finding"):
        finding = (f"case {number}: {kind}\n  cd {root}\n  java {shlex.join(java_args)}   -> "
                   f"{java_out.strip()!r}\n  {shlex.join(ours)}   -> {our_out.strip()!r}\n"
                   + "".join(f"  | {line}\n" for line in errors.splitlines()[:8]))
    why = reason(errors) if kind == "refused by us" else None
    keep = finding or kind == options.keep
    if not keep:
        shutil.rmtree(root)
    return kind, why, finding, str(root) if keep else None


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--brolgac", required=True, help="the compiler to compare")
    parser.add_argument("--seed", type=int, default=815)
    parser.add_argument("--minutes", type=float, default=10)
    parser.add_argument("--cases", type=int, help="stop after this many cases")
    parser.add_argument("--first", type=int, default=0, help="the first case number")
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--keep", help="also keep the files of cases of this kind")
    parser.add_argument("--out", default=None, help="folder for kept cases")
    options = parser.parse_args()
    options.brolgac = str(pathlib.Path(options.brolgac).resolve())
    out = pathlib.Path(options.out or tempfile.mkdtemp(prefix="classpath-compare-")).resolve()
    out.mkdir(parents=True, exist_ok=True)
    classes = compile_programs(pathlib.Path(tempfile.mkdtemp(dir=out)))

    kinds, reasons, findings = collections.Counter(), collections.Counter(), []
    end = time.monotonic() + options.minutes * 60
    for name, case in fixed_cases(classes).items():
        kind, finding = fixed(name, case, options, out)
        kinds[kind] += 1
        if finding:
            findings.append(finding)
            print(finding, flush=True)
    number = options.first
    last = None if options.cases is None else options.first + options.cases
    with concurrent.futures.ThreadPoolExecutor(options.jobs) as pool:
        running = set()
        while True:
            while (len(running) < options.jobs and time.monotonic() < end
                   and (last is None or number < last)):
                running.add(pool.submit(one, number, options, classes, out))
                number += 1
            if not running:
                break
            done, running = concurrent.futures.wait(running, return_when="FIRST_COMPLETED")
            for result in done:
                kind, why, finding, root = result.result()
                kinds[kind] += 1
                if why:
                    reasons[(kind, why)] += 1
                if finding:
                    findings.append(finding)
                    print(finding, flush=True)
                elif root:
                    print(f"kept: {root}")

    print(f"seed {options.seed}, cases {options.first}..{number - 1}, kept under {out}")
    for kind, count in sorted(kinds.items()):
        print(f"{count:6}  {kind}")
    for (kind, why), count in reasons.most_common(40):
        print(f"{count:6}  [{kind}] {why}")
    return 1 if findings else 0


if __name__ == "__main__":
    raise SystemExit(main())
