#!/usr/bin/env python3
"""Builds a release archive: brolgac-<version>-<target>.tar.gz.

usage: dist.py [--commit ID] [--out DIR] [--test-licences DIR]

The archive holds one folder, brolgac-<version>-<target>/:

  README.md                   INSTALL.md
  examples/                   the sources and scripts under examples/
  bin/brolgac                 the compiler, built with the `dist` feature
  lib/brolgac/libbrolga_rt.a  the runtime linked into every program
  lib/brolgac/stdlib/         the standard library classes
  lib/brolgac/release         the release id: <version>+<commit>
  lib/brolgac/build-jdk       the version of the javac that built the library
  share/doc/brolgac/          the project's licences, the class library's and runtime's
                              licence files, and THIRD-PARTY (scripts/third_party.py), which
                              includes Rust's library from the toolchain's own records;
                              PROGRAM-NOTICES gathers the notices every built program carries

The compiler and runtime are built in their own target folder, <target dir>/dist, with every
build path remapped (--remap-path-prefix), so neither carries a path of this machine; the build
fails if one, or any path under the home folder, remains. The remap goes through `cargo --config`, which adds to the rustflags in
.cargo/config.toml, where RUSTFLAGS would replace them. The library is built by the development
compiler's --build-stdlib with the javac on PATH, so java.version reports that JDK.

The commit is `git rev-parse HEAD`, with "-dirty" when the tree has changes. A checkout without
.git needs --commit.

The project's licence files, LICENSE-MIT and LICENSE-APACHE, come from the repository root and
the build fails without them. --test-licences DIR takes them from DIR instead, for tests only:
the archive's name then ends in -TEST.

The archive is reproducible: entries sorted, times zero, owner root, modes 0755 or 0644. On macOS
that needs the same Command Line Tools too, since the linker writes the version of their SDK into the
compiler."""
import argparse, gzip, hashlib, io, json, os, pathlib, shutil, subprocess, sys, tarfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
PROJECT_LICENCES = ("LICENSE-MIT", "LICENSE-APACHE")
# The notices every built program carries, in share/doc; `brolgac --notices` prints the file.
PROGRAM_NOTICES = "PROGRAM-NOTICES"
# What an example is made of. Anything else under examples/ was left by running one.
EXAMPLE_SUFFIXES = (".java", ".sh", ".txt")
# The oldest macOS that is supported, which the compiler's file names as every program it builds does.
# Without it rustc writes 11.0.
MACOS = "15.0"
# Licence files of code this repository carries from elsewhere: source, name in share/doc.
CARRIED_LICENCES = (
    ("classlib/LICENSE", "classlib-LICENSE"),
    ("classlib/NOTICE", "classlib-NOTICE"),
    ("crates/brolga-rt/LICENSE-FDLIBM", "runtime-LICENSE-FDLIBM"),
    ("crates/brolga-rt/LICENSE-UNICODE", "runtime-LICENSE-UNICODE"),
    ("crates/brolga-rt/LICENSE-CORE-MATH", "runtime-LICENSE-CORE-MATH"),
    ("jstdlib/NOTICE", "stdlib-NOTICE"),
    ("jstdlib/LICENSE-UNICODE", "stdlib-LICENSE-UNICODE"),
)


def fail(message):
    print(f"dist: {message}", file=sys.stderr)
    sys.exit(1)


def run(cmd, **kw):
    return subprocess.run(cmd, check=True, cwd=ROOT, **kw)


def output(cmd, **kw):
    return run(cmd, capture_output=True, text=True, **kw).stdout


def commit_id(given):
    if given:
        return given
    if not (ROOT / ".git").exists():
        fail("this checkout has no .git, so pass --commit with the commit being released")
    head = output(["git", "rev-parse", "HEAD"]).strip()
    dirty = output(["git", "status", "--porcelain"]).strip()
    return head + ("-dirty" if dirty else "")


def javac_version():
    """The version on the `javac ` line of `javac -version`, as the library build reads it."""
    text = subprocess.run(["javac", "-version"], check=True, capture_output=True, text=True).stdout
    for line in text.splitlines():
        if line.startswith("javac "):
            return line[len("javac "):].strip()
    fail(f"no version line in `javac -version` output: {text!r}")


def licence_files(test_dir):
    folder = pathlib.Path(test_dir).resolve() if test_dir else ROOT
    missing = [n for n in PROJECT_LICENCES if not (folder / n).is_file()]
    if missing:
        fail(f"{folder} has no {' or '.join(missing)}. The project's licence files and their "
             f"copyright line are the owner's to add; a release cannot be built without them")
    return [(folder / n, n) for n in PROJECT_LICENCES]


def host_paths(remaps, files):
    """Each (file, path) where a build path still appears in a built file."""
    found = []
    for f in files:
        data = f.read_bytes()
        for path in remaps:
            if path.encode() in data:
                found.append((f, path))
    return found


def add_tree(tar, folder, arcroot):
    entries = sorted(folder.rglob("*"))
    for path in [folder] + entries:
        rel = path.relative_to(folder)
        info = tarfile.TarInfo(str(pathlib.PurePosixPath(arcroot) / rel) if rel.parts else arcroot)
        info.mtime = 0
        info.uid = info.gid = 0
        info.uname = info.gname = "root"
        if path.is_dir():
            info.type = tarfile.DIRTYPE
            info.mode = 0o755
            tar.addfile(info)
        else:
            info.size = path.stat().st_size
            info.mode = 0o755 if os.access(path, os.X_OK) else 0o644
            with path.open("rb") as f:
                tar.addfile(info, f)


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--commit", help="the commit being released, for a checkout without .git")
    ap.add_argument("--out", help="folder for the archive (default <target dir>/dist)")
    ap.add_argument("--test-licences", metavar="DIR",
                    help="tests only: take LICENSE-MIT and LICENSE-APACHE from DIR; the archive is named -TEST")
    args = ap.parse_args()

    licences = licence_files(args.test_licences)
    commit = commit_id(args.commit)
    rustc = dict(l.split(": ", 1) for l in output(["rustc", "-vV"]).splitlines() if ": " in l)
    host = rustc["host"]
    meta = json.loads(output(["cargo", "metadata", "--format-version", "1", "--no-deps", "--locked"]))
    version = next(p["version"] for p in meta["packages"] if p["name"] == "brolgac")
    target_dir = pathlib.Path(meta["target_directory"]).resolve()
    dist_target = target_dir / "dist"
    out = pathlib.Path(args.out).resolve() if args.out else dist_target
    cargo_home = pathlib.Path(os.environ.get("CARGO_HOME", pathlib.Path.home() / ".cargo")).resolve()

    # With the rust-src component installed, rustc names the standard library's files by their place
    # on this machine. The name it gets here is the one rustc uses without the component.
    std = pathlib.Path(output(["rustc", "--print", "sysroot"]).strip()) / "lib/rustlib/src/rust"

    # Longer prefixes last: when several match, rustc applies the last.
    remaps = sorted({str(ROOT): "/brolgac", str(cargo_home): "/cargo", str(dist_target): "/build",
                     str(std): f"/rustc/{rustc['commit-hash']}"}.items(), key=lambda kv: len(kv[0]))
    flags = [f"--remap-path-prefix={path}={to}" for path, to in remaps]
    config = f"target.{host}.rustflags={json.dumps(flags)}"

    print(f"dist: brolgac {version}+{commit} for {host}", file=sys.stderr)
    run(["cargo", "build", "--release", "--locked", "-q", "-p", "brolgac", "-p", "brolga-rt",
         "--features", "brolgac/dist", "--config", config],
        env={**os.environ, "BROLGAC_COMMIT": commit, "CARGO_TARGET_DIR": str(dist_target),
             **({"MACOSX_DEPLOYMENT_TARGET": MACOS} if host.endswith("-apple-darwin") else {})})
    # The development compiler builds the library. Built second and with the same packages as
    # `just verify`'s release part, so beside that part it waits for cargo's lock and then has
    # nothing left to do.
    run(["cargo", "build", "--release", "--locked", "-q", "-p", "brolgac", "-p", "brolga-rt"])
    compiler = dist_target / "release" / "brolgac"
    runtime = dist_target / "release" / "libbrolga_rt.a"
    # The home folder catches what the remaps do not cover, such as a rustup toolchain.
    leaks = host_paths([p for p, _ in remaps] + [str(pathlib.Path.home())], [compiler, runtime])
    if leaks:
        fail("build paths left in the release: " + ", ".join(f"{p} in {f.name}" for f, p in leaks))

    name = f"brolgac-{version}-{host}"
    stage = dist_target / "stage"
    if stage.exists():
        shutil.rmtree(stage)
    top = stage / name
    lib = top / "lib" / "brolgac"
    doc = top / "share" / "doc" / "brolgac"
    for d in (top / "bin", lib, doc):
        d.mkdir(parents=True)
    shutil.copy(compiler, top / "bin" / "brolgac")
    shutil.copy(runtime, lib / "libbrolga_rt.a")
    run([str(target_dir / "release" / "brolgac"), "--build-stdlib", str(lib / "stdlib")],
        stdout=subprocess.DEVNULL)
    (lib / "release").write_text(f"{version}+{commit}\n")
    (lib / "build-jdk").write_text(javac_version() + "\n")
    for src, dst in licences + [(ROOT / s, d) for s, d in CARRIED_LICENCES]:
        shutil.copy(src, doc / dst)
    shutil.copy(ROOT / "INSTALL.md", top / "README.md")
    for src in sorted((ROOT / "examples").rglob("*")):
        if src.is_file() and src.suffix in EXAMPLE_SUFFIXES:
            dst = top / src.relative_to(ROOT)
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(src, dst)
    included = [f"{d}={doc / d}" for d in PROJECT_LICENCES + tuple(d for _, d in CARRIED_LICENCES)]
    run([sys.executable, str(ROOT / "scripts" / "third_party.py"), "--target", host,
         "--runtime", str(runtime), "--out", str(doc / "THIRD-PARTY"),
         "--programs-out", str(doc / PROGRAM_NOTICES)]
        + [arg for item in included for arg in ("--include", item)], stdout=subprocess.DEVNULL)

    out.mkdir(parents=True, exist_ok=True)
    archive = out / f"{name}{'-TEST' if args.test_licences else ''}.tar.gz"
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w", format=tarfile.PAX_FORMAT) as tar:
        add_tree(tar, top, name)
    with open(archive, "wb") as f, gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=0) as gz:
        gz.write(buf.getvalue())
    shutil.rmtree(stage)
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    print(f"{archive}\nsha256 {digest}")


if __name__ == "__main__":
    main()
