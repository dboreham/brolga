#!/usr/bin/env python3
"""The light checks that need the network (`just online-checks`).

Each step has its own pass or fail; the run fails when any step fails. Nothing here builds the
compiler, and no step needs credentials. Steps, in order:

  cargo-deny    cargo deny check: RustSec advisories, licences, bans, sources
  cargo-fetch   cargo fetch --locked: every locked crate is on crates.io and in the local registry
  miri          cargo miri setup on the pinned nightly: builds the standard library Miri
                interprets and fetches the crates that needs
  data          scripts/data_fetch.py: the tz database and CLDR archives and the Unicode
                Character Database files against their sha256
  corpus        scripts/guards/corpus_fetch.py: verification corpus sources and jars at their pins
                against its sha256, and the jars of tests/status/demand-libraries.toml
  image         the container image the corpus runner pins, pulled when it is not present
  quotes        the documentation sentences that the status page's allowed differences quote
  outdated      scripts/outdated.py: the report of direct dependencies behind their latest release
                (a report only; it fails when crates.io cannot be reached)

The steps fill the caches `just verify` reads, so a run on a new machine is also its setup. With
--fresh, the data and corpus caches are new temporary folders, so every pin is downloaded again
and checked against its upstream; the folders are removed at the end.

usage: online_checks.py [--fresh] [--only STEP ...] [--corpus-cache DIR] [--out DIR]
       online_checks.py selftest
The corpus cache defaults to $JCL_CORPUS_CACHE, then target/corpus-cache. Each step's output is
DIR/<step>.log (default: a temporary folder, shown only for a failing step).
"""

import argparse
import io
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import time
import unittest.mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "guards"))
import corpus_lib  # noqa: E402
import corpus_run  # noqa: E402
import nightly  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
SCRIPTS = REPO / "scripts"
DEMAND_LIBRARIES = REPO / "tests" / "status" / "demand-libraries.toml"
PYTHON = sys.executable


def steps(corpus_cache):
    """Step name -> argv, or a function of (env, log) that returns an exit code or None to skip."""
    return {
        "cargo-deny": ["cargo", "deny", "check", "--hide-inclusion-graph"],
        "cargo-fetch": ["cargo", "fetch", "--locked"],
        "miri": run_miri_setup,
        "data": [PYTHON, str(SCRIPTS / "data_fetch.py")],
        "corpus": [PYTHON, str(SCRIPTS / "guards" / "corpus_fetch.py"), "--cache", str(corpus_cache),
                   "--exclude-tier", "apps",
                   "--jars-file", str(DEMAND_LIBRARIES)],
        "image": run_image,
        "quotes": [PYTHON, str(SCRIPTS / "status.py"), "--check-quotes"],
        "outdated": [PYTHON, str(SCRIPTS / "outdated.py")],
    }


def run_miri_setup(env, log):
    """Fails, with the rustup command, when the pinned nightly is not installed."""
    pinned = nightly.pin()
    missing = pinned.missing(nightly.host_triple())
    if missing:
        log.write(f"{missing} is not installed; run `{pinned.install_command()}`\n".encode())
        return 1
    return subprocess.run(pinned.miri_setup_command(), cwd=REPO, env=env, stdout=log, stderr=log).returncode


def run_image(env, log):
    """Present, or pulled by digest. SKIP without a docker client."""
    if shutil.which("docker") is None:
        return None
    image = corpus_run.IMAGE
    if subprocess.run(["docker", "image", "inspect", image], env=env, stdout=log, stderr=log).returncode == 0:
        log.write(b"present\n")
        return 0
    return subprocess.run(["docker", "pull", image], env=env, stdout=log, stderr=log).returncode


def run_step(name, argv, env, out):
    """(status, seconds): PASS, FAIL or SKIP."""
    started = time.monotonic()
    with open(out / f"{name}.log", "wb") as log:
        if callable(argv):
            code = argv(env, log)
        elif shutil.which(argv[0]) is None:
            log.write(f"{argv[0]} is not installed\n".encode())
            code = 127
        else:
            code = subprocess.run(argv, cwd=REPO, env=env, stdout=log, stderr=subprocess.STDOUT).returncode
    status = "SKIP" if code is None else "PASS" if code == 0 else "FAIL"
    return status, time.monotonic() - started


def selftest():
    """Every script that a step runs exists. The Miri step asks for the pinned nightly of the
    machine it runs on; a fake rustc and rustup stand in for an aarch64 machine that has it."""
    for name, argv in steps(pathlib.Path("cache")).items():
        if not callable(argv) and argv[0] == PYTHON:
            assert pathlib.Path(argv[1]).is_file(), f"{name}: no {argv[1]}"
    pinned = nightly.pin()
    host = "aarch64-unknown-linux-gnu"
    answers = {
        ("rustc", "-vV"): f"rustc 1.0.0\nhost: {host}\n",
        ("rustup", "toolchain", "list"): f"{pinned.channel}-{host}\n",
        ("rustup", "component", "list"): "".join(f"{c}-{host}\n" for c in pinned.components),
    }
    ran = []

    def fake_run(argv, **_kwargs):
        ran.append(argv)
        out = next((text for head, text in answers.items() if tuple(argv[:len(head)]) == head), "")
        return subprocess.CompletedProcess(argv, 0, stdout=out)

    log = io.BytesIO()
    with unittest.mock.patch("subprocess.run", fake_run):
        code = run_miri_setup({}, log)
    assert code == 0, log.getvalue()
    assert ran[-1] == pinned.miri_setup_command(), ran
    print("online_checks selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return 0
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--fresh", action="store_true")
    parser.add_argument("--only", nargs="+", default=[])
    parser.add_argument("--corpus-cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--out", type=pathlib.Path)
    args = parser.parse_args()

    temporary = []
    env = dict(os.environ, CARGO_NET_OFFLINE="false")
    corpus_cache = args.corpus_cache.resolve()
    if args.fresh:
        fresh = pathlib.Path(tempfile.mkdtemp(prefix="brolgac-online-"))
        temporary.append(fresh)
        env["BROLGAC_DATA_CACHE"] = str(fresh / "data")
        corpus_cache = fresh / "corpus"
    if args.out:
        out = args.out
        out.mkdir(parents=True, exist_ok=True)
    else:
        out = pathlib.Path(tempfile.mkdtemp(prefix="brolgac-online-logs-"))
        temporary.append(out)

    plan = steps(corpus_cache)
    unknown = set(args.only) - set(plan)
    if unknown:
        raise SystemExit(f"unknown step {sorted(unknown)}; the steps are {', '.join(plan)}")
    results = []
    try:
        for name, argv in plan.items():
            if args.only and name not in args.only:
                continue
            status, seconds = run_step(name, argv, env, out)
            results.append((name, status, seconds))
            print(f"{status:<5}{name:<13}{seconds:6.1f} s", flush=True)
            if status == "FAIL":
                log = (out / f"{name}.log").read_text(errors="replace").splitlines()
                print("\n".join(f"      {line}" for line in log[-40:]), flush=True)
        total = sum(seconds for _, _, seconds in results)
        failed = [name for name, status, _ in results if status == "FAIL"]
        print(f"{len(results)} steps, {total:.1f} s, " + (f"failed: {', '.join(failed)}" if failed else "all passed"))
        return 1 if failed else 0
    finally:
        for folder in temporary:
            shutil.rmtree(folder)


if __name__ == "__main__":
    sys.exit(main())
