#!/usr/bin/env python3
"""Derives verify's UNOPT_SAMPLE and NOTRAP_SAMPLE from what each differential test compiles.

The test harness logs each compile to the file BROLGAC_TEST_STATS_LOG names: the test's name, a
hash of the program, whether the optimizer ran, and its stats. From that log:

  unopt   every test that compiles some program only with the optimizer on. Every other test
          already compiles its programs with the optimizer off, or compiles nothing.
  notrap  the 18 tests whose compiles remove the most checks that carry a trap under proof
          checks: null_checks_eliminated + bounds_checks_eliminated + store_checks_elided +
          calls_devirtualized. A release compiler trusts exactly these.

Run by hand, this runs the differential binary once and prints both lists as Python, to paste into
scripts/verify_samples.py. `scripts/guards/verify.py` derives them again from its `check` part's run, and
holds the pasted lists to looser rules than equality, so that they are pasted rarely:

  unopt   fails when a pasted test compiles nothing, or when the list lacks more than 10 tests.
          Verify names the tests it lacks, however few.
  notrap  fails when a pasted test has left the first 36 places. Near ties swap places whenever
          the library grows.

usage: build_config_sample.py
       build_config_sample.py selftest
"""

import json
import os
import pathlib
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from verify_samples import NOTRAP_SAMPLE, UNOPT_SAMPLE  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
# Passed on every cargo invocation that builds the test binaries, so they all share one build of
# the compiler library. The feature is in no default set and no release build.
TEST_FEATURES = ["--features", "brolgac/test-jit-cache"]
TRAPPED = ["null_checks_eliminated", "bounds_checks_eliminated", "store_checks_elided",
           "calls_devirtualized"]
NOTRAP_SIZE = 18
# How far a pasted notrap test may fall before verify asks for a new list.
NOTRAP_PLACES = 36
# How many tests UNOPT_SAMPLE may lack before verify asks for a new list.
UNOPT_LACKING_ALLOWED = 10


def read_log(path):
    """The compiles a log holds, by test."""
    by_test = {}
    for line in path.read_text().splitlines():
        compiled = json.loads(line)
        by_test.setdefault(compiled["test"], []).append(compiled)
    return by_test


def unopt_sample(by_test):
    def only_optimized(compiles):
        return ({c["program"] for c in compiles if c["optimizer"]}
                - {c["program"] for c in compiles if not c["optimizer"]})

    return sorted(test for test, compiles in by_test.items() if only_optimized(compiles))


def notrap_ranking(by_test):
    """Every test that removes a trapped check, the most first."""
    removed = {test: sum(c["opt_stats"][field] for c in compiles if c["optimizer"] for field in TRAPPED)
               for test, compiles in by_test.items()}
    return sorted((test for test in removed if removed[test]), key=lambda test: (-removed[test], test))


def unopt_lacking(by_test, unopt):
    """The tests `unopt_sample` names that the pasted list does not."""
    return [test for test in unopt_sample(by_test) if test not in unopt]


def lacking_line(lacking):
    line = f"UNOPT_SAMPLE lacks {len(lacking)} tests: {', '.join(lacking)}"
    if len(lacking) > UNOPT_LACKING_ALLOWED:
        line += (f"; more than {UNOPT_LACKING_ALLOWED}, so run `just build-config-sample` and paste "
                 "into scripts/verify_samples.py")
    return line


def differences(by_test, unopt, notrap):
    """Why the pasted lists fail for the compiles in `by_test`, one line each."""
    places = notrap_ranking(by_test)[:NOTRAP_PLACES]
    lines = [f"UNOPT_SAMPLE holds {test}, which compiles nothing" for test in unopt if test not in by_test]
    lacking = unopt_lacking(by_test, unopt)
    if len(lacking) > UNOPT_LACKING_ALLOWED:
        lines.append(lacking_line(lacking))
    lines += [f"NOTRAP_SAMPLE holds {test}, which is not among the first {NOTRAP_PLACES}"
              for test in notrap if test not in places]
    if len(set(unopt)) != len(unopt):
        lines.append("UNOPT_SAMPLE names a test twice")
    if len(notrap) != NOTRAP_SIZE or len(set(notrap)) != NOTRAP_SIZE:
        lines.append(f"NOTRAP_SAMPLE must name {NOTRAP_SIZE} different tests")
    return lines


def differential_binary():
    cmd = ["cargo", "test", "-q", "--workspace", *TEST_FEATURES, "--no-run", "--message-format=json"]
    out = subprocess.run(cmd, cwd=REPO, stdout=subprocess.PIPE, text=True, check=True).stdout
    for line in out.splitlines():
        msg = json.loads(line)
        if msg.get("reason") == "compiler-artifact" and msg["target"]["name"] == "differential" \
                and msg.get("executable"):
            return msg["executable"]
    raise SystemExit("no differential test binary in cargo's output")


def selftest():
    def compiled(test, program, optimizer, removed=0):
        stats = dict.fromkeys(TRAPPED, 0) | {"calls_devirtualized": removed}
        return json.dumps({"test": test, "program": program, "optimizer": optimizer, "opt_stats": stats})

    # Test n removes 100 - n checks, so it takes place n. `both` also compiles unoptimized.
    lines = [compiled(f"t{n:02}", "p", True, 100 - n) for n in range(1, 41)]
    lines += [compiled(f"t{n:02}", "p", False) for n in range(13, 41)]
    lines += [compiled("both", "q", True), compiled("both", "q", False), compiled("plain", "r", False, 500)]
    with tempfile.TemporaryDirectory() as tmp:
        log = pathlib.Path(tmp) / "compiles.jsonl"
        log.write_text("".join(f"{line}\n" for line in lines))
        by_test = read_log(log)
    optimized_only = [f"t{n:02}" for n in range(1, 13)]
    assert unopt_sample(by_test) == optimized_only, unopt_sample(by_test)
    assert notrap_ranking(by_test) == [f"t{n:02}" for n in range(1, 41)], notrap_ranking(by_test)

    notrap = [f"t{n:02}" for n in range(19, 37)]
    # Ten lacking tests pass, and so does a pasted test that also compiles unoptimized.
    for unopt in (optimized_only, optimized_only[10:], [*optimized_only, "both", "plain"]):
        assert differences(by_test, unopt, notrap) == [], differences(by_test, unopt, notrap)
    assert unopt_lacking(by_test, optimized_only[2:]) == ["t01", "t02"]
    assert lacking_line(["t01", "t02"]) == "UNOPT_SAMPLE lacks 2 tests: t01, t02"
    for wrong_unopt, wrong_notrap, word in [
        (optimized_only[11:], notrap, "lacks 11 tests"),
        ([*optimized_only, "gone"], notrap, "holds gone"),
        ([*optimized_only, "t01"], notrap, "twice"),
        (optimized_only, [*notrap[1:], "t37"], "holds t37"),
        (optimized_only, notrap[1:], "18 different"),
        (optimized_only, [*notrap[1:], notrap[-1]], "18 different"),
    ]:
        found = differences(by_test, wrong_unopt, wrong_notrap)
        assert len(found) == 1 and word in found[0], (word, found)
    print("build_config_sample selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    if sys.argv[1:]:
        raise SystemExit(__doc__)
    binary = differential_binary()
    env = {name: value for name, value in os.environ.items() if name != "BROLGAC_TEST_BUILD"}
    with tempfile.TemporaryDirectory() as tmp:
        log = pathlib.Path(tmp) / "compiles.jsonl"
        subprocess.run([binary, "-q"], cwd=REPO / "crates" / "brolgac", check=True,
                       env={**env, "BROLGAC_TEST_STATS_LOG": str(log)})
        by_test = read_log(log)
    for label, sample in (("UNOPT_SAMPLE", unopt_sample(by_test)),
                          ("NOTRAP_SAMPLE", notrap_ranking(by_test)[:NOTRAP_SIZE])):
        print(f"\n# {len(sample)} tests\n{label} = {json.dumps(sample, indent=4)}")
    print("\nAgainst the lists in scripts/verify_samples.py:")
    lines = differences(by_test, UNOPT_SAMPLE, NOTRAP_SAMPLE)
    lacking = unopt_lacking(by_test, UNOPT_SAMPLE)
    if 0 < len(lacking) <= UNOPT_LACKING_ALLOWED:
        lines.append(lacking_line(lacking))
    print("\n".join(lines) or "both hold")


if __name__ == "__main__":
    sys.exit(main())
