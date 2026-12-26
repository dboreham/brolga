#!/usr/bin/env python3
"""Builds a release archive and checks that it works after being moved.

usage: dist_check.py [--keep DIR]

Steps, each failure printed with "FAIL" and the run exiting 1:
  1. clippy on the compiler with the `dist` feature, which no other check builds;
  2. scripts/dist.py with --commit verify and placeholder licence files, so it runs on any
     checkout; the archive is unpacked and the folder moved once more;
  3. the moved release compiler builds PROGRAMS. Each binary must be byte-identical to the one
     the development compiler (target/release/brolgac) builds with the same library and runtime,
     and must print what the JVM prints;
     the moved compiler verifies the code it generates only under --verify-codegen, which
     builds the same bytes;
  4. no path of this machine (home folder, checkout, build folder) in the release compiler or
     runtime, and no test JIT cache in the compiler;
  5. THIRD-PARTY carries the notices of Rust's own library for this toolchain and marks the
     runtime's crates, and no other crate, as in every program; PROGRAM-NOTICES holds the text of
     every licence file of linked code, lists those crates and Rust's library, and is what
     `--notices` prints; `--version` names the release and the build JDK and finds that the
     library index matches the moved compiler, and refuses an index with another compiler key;
     a program's java.version is that JDK;
  6. every example in the archive, run through its run.sh with the moved compiler on PATH,
     prints what the JVM prints for the same class files;
  7. a release file naming another release is refused, naming both;
  8. on macOS, the release compiler and a program it builds name the same oldest macOS.

Everything is written under a temporary folder, which is removed at the end; --keep DIR copies
it to DIR first."""
import argparse, json, os, pathlib, shutil, subprocess, sys, tarfile, tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
from dist import MACOS  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
# Programs the moved compiler builds: a fixed cost, and two differential fixtures that reach
# much of the library (BigDecimal and BigInteger; collections, maps and Optional).
PROGRAMS = ["tests/budget/Hello.java", "tests/fixtures/BigNumbers.java",
            "tests/fixtures/CollectionsAndOptional.java"]
COMMIT = "verify"
# The folders whose code or data is linked into a built program. Each licence file in them has
# to be in PROGRAM-NOTICES.
LINKED_FOLDERS = ("classlib", "jstdlib", "crates/brolga-rt")
# Each folder of examples/: the class path, the main class, and the runs its run.sh makes, as
# (arguments, file on standard input).
EXAMPLES = {
    "hello": ("classes", "Hello", [([], None)]),
    "inventory": ("classes", "Inventory", [([], None)]),
    "shapes": ("classes", "Shapes", [([], None)]),
    "timesheet": ("classes", "Timesheet", [([], None)]),
    "with-jar": ("classes:money.jar", "Split", [([], None)]),
    "wordcount": ("classes", "WordCount", [(["sample.txt"], None), ([], "sample.txt")]),
}
failures = []


def check(ok, what):
    print(("PASS " if ok else "FAIL ") + what, flush=True)
    if not ok:
        failures.append(what)


def run(cmd, **kw):
    return subprocess.run([str(c) for c in cmd], cwd=kw.pop("cwd", ROOT), **kw)


def oldest_macos(path):
    """The oldest macOS that an executable names in its load commands."""
    words = run(["otool", "-l", path], capture_output=True, text=True, check=True).stdout.split()
    return words[words.index("minos") + 1]


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--keep", help="copy the work folder here before removing it")
    args = ap.parse_args()

    meta = json.loads(run(["cargo", "metadata", "--format-version", "1", "--no-deps", "--locked"],
                          capture_output=True, text=True, check=True).stdout)
    target_dir = pathlib.Path(meta["target_directory"]).resolve()
    version = next(p["version"] for p in meta["packages"] if p["name"] == "brolgac")

    clippy = run(["cargo", "clippy", "-q", "-p", "brolgac", "--all-targets", "--features", "dist",
                  "--", "-D", "warnings"],
                 env={**os.environ, "BROLGAC_COMMIT": COMMIT, "CARGO_TARGET_DIR": str(target_dir / "dist")})
    check(clippy.returncode == 0, "clippy -D warnings with --features dist")

    work = pathlib.Path(tempfile.mkdtemp(prefix="dist-check-"))
    try:
        body(work, target_dir, version)
    finally:
        if args.keep:
            shutil.copytree(work, args.keep, symlinks=True)
        shutil.rmtree(work)
    print("RESULT: " + ("PASS" if not failures else f"FAIL ({len(failures)})"))
    sys.exit(1 if failures else 0)


def body(work, target_dir, version):
    licences = work / "licences"
    licences.mkdir()
    for name in ("LICENSE-MIT", "LICENSE-APACHE"):
        (licences / name).write_text(f"placeholder {name} for dist_check\n")
    dist = run([sys.executable, "scripts/dist.py", "--commit", COMMIT, "--out", work / "out",
                "--test-licences", licences], capture_output=True, text=True)
    sys.stdout.write(dist.stderr)
    check(dist.returncode == 0, "scripts/dist.py builds the archive")
    if dist.returncode != 0:
        return
    archive = pathlib.Path(dist.stdout.splitlines()[0])
    with tarfile.open(archive) as tar:
        tar.extractall(work / "unpacked", filter="data")
    (top,) = (work / "unpacked").iterdir()
    prefix = work / "moved" / "brolgac"
    prefix.parent.mkdir()
    top.rename(prefix)
    release = prefix / "bin" / "brolgac"
    lib = prefix / "lib" / "brolgac"
    dev = target_dir / "release" / "brolgac"
    jdk = (lib / "build-jdk").read_text().strip()

    for source in PROGRAMS:
        name = pathlib.Path(source).stem
        classes = work / "classes" / name
        run(["javac", "-proc:none", "-d", classes, ROOT / source], check=True)
        expected = run(["java", corpus_lib.NO_PERF_DATA, "-cp", classes, name], capture_output=True, check=True).stdout
        common = ["--no-project", "-cp", classes, "--main", name]
        run([dev, *common, "--stdlib", lib / "stdlib", "--runtime", lib / "libbrolga_rt.a",
             "-o", work / f"{name}-dev"], cwd=work, capture_output=True, check=True)
        built = run([release, *common, "-o", work / f"{name}-release"], cwd=work, capture_output=True, text=True)
        if built.returncode != 0:
            check(False, f"{name}: the moved release compiler builds it: {built.stderr.strip()}")
            continue
        same = (work / f"{name}-dev").read_bytes() == (work / f"{name}-release").read_bytes()
        check(same, f"{name}: byte-identical to the development compiler's binary")
        out = run([work / f"{name}-release"], capture_output=True).stdout
        check(out == expected, f"{name}: prints what the JVM prints")

    # --timings says whether the compile verified the code it generated.
    hello = ["--no-project", "-cp", work / "classes" / "Hello", "--main", "Hello", "--timings"]
    built = {}
    for flags, verifies in (((), False), (("--verify-codegen",), True)):
        binary = work / ("verified" if verifies else "unverified")
        timed = run([release, *hello, *flags, "-o", binary], cwd=work, capture_output=True, text=True)
        said = " ".join(flags) or "by default"
        line = f"generated code verified: {'yes' if verifies else 'no'}"
        check(timed.returncode == 0 and line in timed.stderr.splitlines(),
              f"the release compiler {'verifies' if verifies else 'does not verify'} generated code {said}")
        built[verifies] = binary.read_bytes() if binary.exists() else None
    check(built[False] is not None and built[False] == built[True], "--verify-codegen builds the same bytes")

    paths = {"home folder": pathlib.Path.home(), "checkout": ROOT, "build folder": target_dir}
    for label, path in paths.items():
        for f in (release, lib / "libbrolga_rt.a"):
            check(str(path).encode() not in f.read_bytes(), f"no {label} path in {f.name}")
    if sys.platform == "darwin":
        oldest = {name: oldest_macos(path) for name, path in
                  (("the release compiler", release), ("a built program", work / "Hello-release"))}
        check(set(oldest.values()) == {MACOS}, f"the oldest macOS is {MACOS}: {oldest}")
    check(b"BROLGAC_TEST_JIT_CACHE" not in release.read_bytes(), "no test JIT cache in the release compiler")
    check(b"JRT_TEST_MACOS_WAITS" not in (lib / "libbrolga_rt.a").read_bytes(),
          "the release runtime has its own system's waits, not the test build's")

    third_party = (prefix / "share" / "doc" / "brolgac" / "THIRD-PARTY").read_text()
    toolchain = run(["rustc", "-V"], capture_output=True, text=True, check=True).stdout.strip()
    check(f"Toolchain: {toolchain}\n" in third_party and "Licence texts the record names" in third_party,
          f"THIRD-PARTY carries Rust's library notices for {toolchain}")

    notices(release, prefix, third_party, toolchain)

    shown = run([release, "--version"], capture_output=True, text=True).stdout
    check(shown == f"brolgac {version}+{COMMIT}\nstandard library built with JDK {jdk}; "
                   "java.version reports it\nstandard library index matches this compiler\n",
          f"--version names the release and JDK {jdk}, and the index matches the compiler")
    # Bytes 8 to 40 of the index hold the compiler key.
    index = lib / "stdlib" / ".brolgac-index"
    original = index.read_bytes()
    index.write_bytes(original[:8] + bytes([original[8] ^ 1]) + original[9:])
    shown = run([release, "--version"], capture_output=True, text=True).stdout
    check("written by another build of brolgac" in shown,
          f"--version refuses an index with another compiler key: {shown.strip()}")
    index.write_bytes(original)
    guide = run([release, "--agents.md"], cwd=work, env={}, capture_output=True, text=True)
    at_commit = f"https://github.com/brolgac/brolga/blob/{COMMIT}/"
    links = [word for word in guide.stdout.split() if "://" in word]
    check(guide.returncode == 0 and guide.stdout.startswith(f"# brolgac {version}+{COMMIT}:")
          and links and all(link.startswith(at_commit) for link in links)
          and "development build" not in guide.stdout,
          f"--agents.md of a release links its own commit: {links}")
    probe = work / "probe"
    probe.mkdir()
    (probe / "Version.java").write_text(
        'public class Version { public static void main(String[] a) { '
        'System.out.println(System.getProperty("java.version")); } }\n')
    run(["javac", "-proc:none", "-d", probe, probe / "Version.java"], check=True)
    run([release, "--no-project", "-cp", probe, "--main", "Version", "-o", probe / "version"],
        cwd=work, capture_output=True, check=True)
    printed = run([probe / "version"], capture_output=True, text=True).stdout.strip()
    check(printed == jdk, f"a program's java.version is the build JDK ({printed})")

    examples(work, prefix)

    (lib / "release").write_text("0.0.0+other\n")
    refused = run([release, "--no-project", "-cp", work / "classes" / "Hello", "--main", "Hello",
                   "-o", work / "refused"], cwd=work, capture_output=True, text=True)
    check(refused.returncode == 1 and "release 0.0.0+other" in refused.stderr
          and f"release {version}+{COMMIT}" in refused.stderr and not (work / "refused").exists(),
          "a release file naming another release is refused, naming both")


def crate_titles(text):
    """The title line of each crate entry of a notices file: the line above its licence
    expression."""
    lines = text.split("\n")
    return [lines[i - 1] for i, line in enumerate(lines) if line.startswith("Licence expression: ")]


def notices(release, prefix, third_party, toolchain):
    """What a built program's notices must hold, taken from the tree and from cargo, not from
    the script that writes them."""
    doc = prefix / "share" / "doc" / "brolgac"
    program = doc / "PROGRAM-NOTICES"
    text = program.read_text()

    # Every licence file beside code or data that is linked into a program.
    sources = [p for folder in LINKED_FOLDERS for pattern in ("LICENSE*", "NOTICE*")
               for p in sorted((ROOT / folder).rglob(pattern))]
    sources += [doc / "LICENSE-MIT", doc / "LICENSE-APACHE"]
    absent = [str(p.relative_to(ROOT if p.is_relative_to(ROOT) else prefix))
              for p in sources if p.read_text().rstrip() not in text]
    check(len(sources) > 2 and not absent,
          f"PROGRAM-NOTICES holds the text of all {len(sources)} licence files of linked code"
          f"{': missing ' + ', '.join(absent) if absent else ''}")

    host = next(l.split(": ", 1)[1] for l in
                run(["rustc", "-vV"], capture_output=True, text=True, check=True).stdout.splitlines()
                if l.startswith("host: "))
    tree = run(["cargo", "tree", "--locked", "-p", "brolga-rt", "-e", "normal", "--target", host,
                "--prefix", "none", "--format", "{p}"], capture_output=True, text=True, check=True).stdout
    linked = {f"{name} {ver.removeprefix('v')}" for name, ver, *_ in map(str.split, tree.splitlines())
              if name != "brolga-rt"}
    of_std = ", a dependency of Rust's library"
    listed = {t for t in crate_titles(text) if of_std not in t}
    check(listed == linked,
          f"PROGRAM-NOTICES lists the runtime's crates and no other: {sorted(listed)}, cargo tree "
          f"gives {sorted(linked)}")
    mark = "  (in every compiled program)"
    marked = {t.removesuffix(mark) for t in crate_titles(third_party) if t.endswith(mark) and of_std not in t}
    check(marked == linked, f"THIRD-PARTY marks the runtime's crates and no other: {sorted(marked)}")

    std = {t for t in crate_titles(text) if of_std in t}
    check(f"Toolchain: {toolchain}\n" in text and "Licence texts the record names" in text
          and std == {t.removesuffix(mark) for t in crate_titles(third_party) if of_std in t},
          f"PROGRAM-NOTICES carries Rust's library with its {len(std)} dependencies")

    printed = run([release, "--notices"], capture_output=True)
    check(printed.returncode == 0 and printed.stdout == program.read_bytes(),
          "--notices prints PROGRAM-NOTICES byte for byte")
    aside = program.with_name("aside")
    program.rename(aside)
    refused = run([release, "--notices"], capture_output=True, text=True)
    check(refused.returncode == 1 and not refused.stdout and str(program) in refused.stderr
          and "panicked" not in refused.stderr,
          f"--notices without the file fails, naming it: {refused.stderr.strip()}")
    aside.rename(program)


def examples(work, prefix):
    folder = work / "examples"
    shutil.copytree(prefix / "examples", folder)
    shipped = sorted(p.name for p in folder.iterdir())
    check(shipped == sorted(EXAMPLES), f"the archive ships the examples this check knows: {shipped}")
    env = {**os.environ, "PATH": f"{prefix / 'bin'}:{os.environ['PATH']}"}
    for name, (classpath, main, runs) in EXAMPLES.items():
        script = run([folder / name / "run.sh"], cwd=work, env=env, capture_output=True)
        if script.returncode != 0:
            check(False, f"example {name}: run.sh succeeds: {script.stderr.decode(errors='replace').strip()}")
            continue
        expected = b""
        for args, stdin in runs:
            data = (folder / name / stdin).read_bytes() if stdin else b""
            expected += run(["java", corpus_lib.NO_PERF_DATA, "-cp", classpath, main, *args],
                            cwd=folder / name, input=data, capture_output=True, check=True).stdout
        check(script.stdout == expected, f"example {name}: run.sh prints what the JVM prints")


if __name__ == "__main__":
    main()
