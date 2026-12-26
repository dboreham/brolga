#!/usr/bin/env python3
"""Which parts of verify a change needs, from the paths it touches.

`RULES` is the table. A path takes the parts of the first rule that matches it, and a change takes
the union over its paths. A path no rule matches runs every part, and so does a library source
that declares a native method or that the runtime knows by name (`library_reason`).

The parts in `FOCUSED` run in full only for a change to the runtime, the collector or code
generation (`memory_causes`). Every other change runs them on the differential tests it adds, edits
or gives a fixture to (`scripts/changed_tests.py`), and GitHub runs them in full after the merge
(`.github/workflows/stress-suite.yml`).

usage: verify_tier.py paths [--base REV]    print the changed paths, to carry to a machine
                                            with no .git
       verify_tier.py selftest

The changed paths are everything that differs from `REV` (default: where HEAD left main),
committed or not, and every untracked file. A line `@ PATH FIRST-LAST ...` after them gives the
changed lines of a test module.
"""

import argparse
import pathlib
import re
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.append(str(pathlib.Path(__file__).resolve().parents[1]))
import changed_tests  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parents[2]

# Every part of verify, for a rule that cannot narrow them.
EVERYTHING = None

# The memory checkers that run a change's own differential tests when they do not run in full.
FOCUSED = ("gc-stress", "asan")

# Paths that are in no program's machine code and not in the runtime. Any other path runs the
# memory checkers in full, so a new file does until it is listed here. A change to a library source
# with a new `native` method brings its runtime half along, which is not listed. The scripts that
# choose the parts run them in full too.
CHOOSES_MEMORY_PARTS = ("scripts/guards/verify.py", "scripts/guards/verify_tier.py", "scripts/changed_tests.py")
NOT_IN_MACHINE_CODE = (
    ".claude/", ".github/", "classlib/", "docs/", "examples/", "jstdlib/", "scripts/", "tests/",
    "crates/brolga-frontend/src/", "crates/brolga-fuzz/", "crates/brolgac/tests/",
    *(f"crates/brolgac/src/{name}" for name in
      ["agents.md", "agents.rs", "bundles.rs", "check.rs", "classpath.rs", "cli.rs", "explain.rs", "main.rs",
       "output.rs", "perf.rs", "project.rs", "services.rs", "why.rs"]),
    ".gitignore", "AGENTS.md", "CODEOWNERS", "CONTRIBUTING.md", "COSTS.md", "CREDITS.md", "INSTALL.md",
    "LICENSE-APACHE", "LICENSE-MIT", "PERFORMANCE.md", "PROGRESS.md", "README.md", "SECURITY.md", "clippy.toml",
    "deny.toml", "justfile",
)

# Parts that take seconds and run for every change.
ALWAYS = ("static", "tz-tables", "week-tables", "text-tables", "unicode-tables")

# Tests of compiled Java against the JVM, in the default build and with the optimizer off. The
# `notrap` part is not among them: the default test build aborts on a wrong proof, so `notrap` can
# only fail alone through the compiler's own code, and a compiler change runs every part.
TESTS = ("build", "check", "unopt")

# A library change also moves what the corpus programs compile and print, how long a build takes
# and what the release archive holds.
LIBRARY = (*TESTS, "release", "corpus-check", "corpus-run", "compile-budget", "dist")

# Files the release archive carries.
SHIPPED = ("dist",)

# Every part that runs the corpus runner or imports its helpers.
CORPUS_TOOLS = (*TESTS, "release", "corpus-check", "corpus-run", "compile-budget", "dist")

# Records, and tools no part runs beyond those in `ALWAYS`.
NOTHING_MORE = ()

# (path, parts). A path ending in "/" matches everything under that folder.
RULES = [
    ("jstdlib/", LIBRARY),
    ("classlib/", LIBRARY),
    ("crates/brolgac/tests/differential.rs", TESTS),
    ("crates/brolgac/tests/differential/", TESTS),
    ("crates/brolgac/tests/check_mode.rs", TESTS),
    ("crates/brolgac/tests/idea.rs", TESTS),
    ("crates/brolgac/tests/regex_battery/", TESTS),
    # The release check builds these two.
    ("tests/fixtures/BigNumbers.java", (*TESTS, *SHIPPED)),
    ("tests/fixtures/CollectionsAndOptional.java", (*TESTS, *SHIPPED)),
    ("tests/fixtures/", TESTS),
    ("tests/hierarchy/", TESTS),
    ("tests/perf/", TESTS),
    ("tests/probes/", TESTS),
    ("tests/regex-battery/", TESTS),
    ("tests/status/", TESTS),
    # The static part compares this list with the compiler, and a test compares it with the library.
    ("tests/public-surface.toml", TESTS),
    ("scripts/guards/public_surface.py", TESTS),
    ("scripts/stdlib_api.py", TESTS),
    ("tests/budget/", (*TESTS, "release", "compile-budget", *SHIPPED)),
    # The compile budget builds some of its programs from the manifest.
    ("tests/corpus/manifest.toml", ("release", "corpus-check", "corpus-run", "compile-budget")),
    ("tests/corpus/", ("release", "corpus-check", "corpus-run")),
    ("tests/benchmarks/", NOTHING_MORE),
    ("tests/jtreg/", NOTHING_MORE),
    # A release step runs these against an archive; the static part compiles them and checks the table.
    ("tests/release-probes/", NOTHING_MORE),
    # The fuzzer is a program of its own; the check part runs its tests.
    ("crates/brolga-fuzz/src/", ("build", "check")),
    # The check part derives the samples and compares them with the pasted ones.
    ("scripts/verify_samples.py", ("build", "check", "unopt", "notrap")),
    ("scripts/build_config_sample.py", ("build", "check", "unopt", "notrap")),
    ("scripts/corpus_run.py", CORPUS_TOOLS),
    ("scripts/guards/corpus_lib.py", CORPUS_TOOLS),
    ("scripts/guards/corpus_fetch.py", CORPUS_TOOLS),
    ("scripts/corpus_check.py", ("release", "corpus-check")),
    ("scripts/compile_budget.py", ("release", "compile-budget")),
    ("scripts/dist.py", SHIPPED),
    ("scripts/dist_check.py", SHIPPED),
    ("scripts/third_party.py", SHIPPED),
    # The table generators and their inputs; every change runs the table parts.
    *((f"scripts/{name}.py", NOTHING_MORE) for name in
      ["data_fetch", "ldml", "tables", "text_tables", "tz_tables", "tzdata", "unicode_tables", "upstream",
       "week_tables", "zone_names", "zone_table"]),
    *((f"scripts/{name}/", NOTHING_MORE) for name in ["data", "text_tables", "tz_tables", "week_tables"]),
    # The static part runs these.
    *((f"scripts/{name}.py", NOTHING_MORE) for name in
      ["agent_signal", "compare_builds", "demand_coverage", "demand_history", "fuzz_generators", "idea",
       "member_tests", "native_image_compare", "release_probes", "status", "target_bench", "web_page", "ziggurat_tables"]),
    *((f"scripts/guards/{name}.py", NOTHING_MORE) for name in
      ["bot_endorsement", "classlib_import", "github_checks", "github_wait", "main_verify", "outside_items",
       "recalled_code", "weaker_check"]),
    ("scripts/guards/classlib_import/", NOTHING_MORE),
    # No part runs these.
    *((f"scripts/{name}", NOTHING_MORE) for name in
      ["bench_build.sh", "corpus_rss.py",
       "jtreg_run.py", "native_image_compare/", "npe_random.py", "online_checks.py", "outdated.py",
       "random_run.py", "token_counts.py"]),
    ("deny.toml", NOTHING_MORE),
    (".gitignore", NOTHING_MORE),
    ("examples/", SHIPPED),
    ("README.md", SHIPPED),
    ("INSTALL.md", SHIPPED),
    ("LICENSE-APACHE", SHIPPED),
    ("LICENSE-MIT", SHIPPED),
    ("docs/jdk-differences.md", SHIPPED),
    ("docs/", NOTHING_MORE),
    ("AGENTS.md", NOTHING_MORE),
    ("PROGRESS.md", NOTHING_MORE),
    ("PERFORMANCE.md", NOTHING_MORE),
    ("COSTS.md", NOTHING_MORE),
    ("CONTRIBUTING.md", NOTHING_MORE),
    (".claude/settings.json", NOTHING_MORE),
]

NATIVE_METHOD = re.compile(r"^\s*(?:(?:public|protected|private|static|final|synchronized)\s+)*native\s", re.M)
LIBRARY_ROOTS = ("jstdlib/", "classlib/src/")
RUNTIME_SOURCES = ("crates/brolga-rt/src",)
COMPILER_SOURCES = ("crates/brolgac/src", "crates/brolga-frontend/src")


def named_in(name, folders, repo):
    """Whether Rust source under `folders` spells the class `name`, with slashes or dots."""
    spelled = re.compile("[/.]".join(map(re.escape, name.split("/"))) + r"(?![A-Za-z0-9_])")
    return any(spelled.search(source.read_text()) for folder in folders for source in (repo / folder).rglob("*.rs"))


def library_reason(path, repo):
    """Why a library source needs every part, or None. Java code cannot corrupt memory by
    itself, so the memory checkers matter where it meets Rust code: a native method, or a class
    whose layout the runtime reads. The compiler's own `brolga.internal` classes count too."""
    root = next((r for r in LIBRARY_ROOTS if path.startswith(r)), None)
    if root is None or not path.endswith(".java"):
        return None
    source = repo / path
    if not source.exists():
        return "was removed, so what it declared is unknown"
    if NATIVE_METHOD.search(source.read_text()):
        return "declares a native method"
    name = path.removeprefix(root).removesuffix(".java")
    if named_in(name, RUNTIME_SOURCES, repo):
        return "is a class the runtime knows by name"
    if name.startswith("brolga/internal/") and named_in(name, COMPILER_SOURCES, repo):
        return "is a class the compiler knows by name"
    return None


def clean_path(path):
    """Whether `path` is relative with no `.`, `..` or empty component. Git lists no other kind, so
    anything else came from a hand-written --changed file and could name one folder to match a
    narrow rule while pointing at another."""
    return bool(path) and not path.startswith("/") and all(part not in ("", ".", "..") for part in path.split("/"))


def parts_for(path, repo):
    """(parts, None), or (EVERYTHING, why) when the path needs every part."""
    if not clean_path(path):
        return EVERYTHING, "is not a plain relative path"
    why = library_reason(path, repo)
    if why:
        return EVERYTHING, why
    for pattern, parts in RULES:
        if path == pattern or (pattern.endswith("/") and path.startswith(pattern)):
            return parts, None
    return EVERYTHING, "is in no rule"


def select(paths, repo=REPO):
    """The parts a change to `paths` needs, and the lines saying why it needs every part. The
    first is None for every part. An empty change needs every part, because a wrong base looks
    the same."""
    if not paths:
        return EVERYTHING, ["no changed paths"]
    chosen = set(ALWAYS)
    causes = []
    for path in paths:
        parts, why = parts_for(path, repo)
        if parts is EVERYTHING:
            causes.append(f"{path} {why}")
        else:
            chosen.update(parts)
    return (EVERYTHING, causes) if causes else (chosen, [])


def memory_causes(paths):
    """The changed paths for which the parts in `FOCUSED` run in full."""
    return [path for path in paths if not clean_path(path) or path in CHOOSES_MEMORY_PARTS or not any(
        path == known or known.endswith("/") and path.startswith(known) for known in NOT_IN_MACHINE_CODE)]


def git(*args):
    return subprocess.run(["git", *args], cwd=REPO, capture_output=True, text=True, check=True).stdout


HUNK = re.compile(r"^@@ -\S+ \+(\d+)(?:,(\d+))? @@", re.M)


def hunk_ranges(diff):
    """The changed lines of the new side of a diff with no context, as (first, last). A removal
    after line n is (n + 1, n)."""
    ranges = []
    for first, count in HUNK.findall(diff):
        first, count = int(first), int(count or 1)
        ranges.append((first, first + count - 1) if count else (first + 1, first))
    return ranges


def listing(paths, ranges):
    """The changed paths and module lines as the text `parse_changed` reads."""
    marks = (" ".join(["@", path, *(f"{a}-{b}" for a, b in lines)]) for path, lines in sorted(ranges.items()))
    return "".join(f"{line}\n" for line in [*paths, *marks])


def parse_changed(text):
    """(paths, ranges) from the lines of a `--changed` file."""
    paths, ranges = [], {}
    for line in filter(None, text.splitlines()):
        if line.startswith("@ "):
            _, path, *lines = line.split(" ")
            ranges[path] = [tuple(map(int, one.split("-"))) for one in lines]
        else:
            paths.append(line)
    return paths, ranges


def changed(base=None):
    """Every path that differs from `base`, committed or not, and every untracked one, with the
    changed lines of each tracked test module."""
    if not (REPO / ".git").exists():
        raise SystemExit("no .git here: run `python3 scripts/guards/verify_tier.py paths > FILE` where there is one, "
                         "copy the file over and pass `--changed FILE`")
    base = base or git("merge-base", "main", "HEAD").strip()
    # --no-renames lists both sides of a move.
    differs = git("diff", "--name-only", "--no-renames", "-z", base)
    untracked = git("ls-files", "--others", "--exclude-standard", "-z")
    paths = sorted(set(filter(None, (differs + untracked).split("\0"))))
    new = set(untracked.split("\0"))
    ranges = {path: hunk_ranges(git("diff", "-U0", "--no-renames", "--no-ext-diff", base, "--", path))
              for path in paths if path.startswith(changed_tests.MODULES) and path not in new}
    return paths, ranges


def selftest():
    with tempfile.TemporaryDirectory() as scratch:
        repo = pathlib.Path(scratch)
        for path, text in [
            ("jstdlib/java/util/Plain.java", "class Plain {}\n"),
            ("jstdlib/java/util/Native.java", "class Native {\n    private static native int f();\n}\n"),
            ("jstdlib/java/util/Word.java", "// a native method\nclass Word {}\n"),
            ("jstdlib/java/lang/Throwable.java", "class Throwable {}\n"),
            ("classlib/src/java/lang/Thr.java", "class Thr {}\n"),
            ("jstdlib/brolga/internal/Table.java", "class Table {}\n"),
            ("jstdlib/brolga/internal/Data.java", "class Data {}\n"),
            ("crates/brolga-rt/src/lib.rs", 'const T: &str = "java/lang/Throwable";\n'),
            ("crates/brolgac/src/lib.rs", 'const T: &str = "brolga.internal.Table"; // java/util/Plain\n'),
        ]:
            (repo / path).parent.mkdir(parents=True, exist_ok=True)
            (repo / path).write_text(text)

        def chosen(*paths):
            return select(list(paths), repo)[0]

        library = chosen("jstdlib/java/util/Plain.java", "crates/brolgac/tests/differential.rs", "docs/x.md")
        assert library == set(ALWAYS) | set(LIBRARY), library
        assert not {"gc-stress", "asan", "miri", "notrap"} & library
        assert chosen("jstdlib/java/util/Word.java") is not EVERYTHING, "a comment is not a native method"
        assert chosen("classlib/src/java/lang/Thr.java") is not EVERYTHING, "Thr is not Throwable"
        assert chosen("jstdlib/brolga/internal/Data.java") is not EVERYTHING
        assert chosen("docs/decisions/0001.md") == set(ALWAYS)
        assert chosen("docs/jdk-differences.md") == chosen("README.md")
        assert "compile-budget" in chosen("tests/corpus/manifest.toml")
        assert "compile-budget" not in chosen("tests/corpus/drivers/x/X.java")
        for path in ["crates/brolga-rt/src/gc.rs", "crates/brolgac/src/codegen.rs", "crates/brolgac/src/opt/mod.rs",
                     "crates/brolga-frontend/src/lib.rs", "crates/brolgac/tests/compile_cache/mod.rs",
                     "crates/brolga-fuzz/Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "nightly-toolchain.toml",
                     "justfile", "scripts/guards/verify.py", "scripts/guards/verify_tier.py", "scripts/nightly.py",
                     "scripts/new_tool.py", "a/new/folder", "jstdlib/java/util/Native.java",
                     "jstdlib/java/util/Removed.java", "jstdlib/java/lang/Throwable.java",
                     "jstdlib/brolga/internal/Table.java"]:
            assert chosen("docs/x.md", path) is EVERYTHING, f"{path} must run every part"
        for path in ["jstdlib/../crates/brolgac/src/codegen.rs", "tests/fixtures/../../crates/brolga-rt/src/gc.rs",
                     "./docs/x.md", "docs//x.md", "/docs/x.md", "docs/./x.md", "docs/x.md/"]:
            assert chosen("docs/x.md", path) is EVERYTHING, f"{path} must run every part"
        assert chosen() is EVERYTHING
    memory_selftest()
    focus_selftest()
    print("verify_tier selftest: ok")


def memory_selftest():
    for path in ["crates/brolga-rt/src/gc.rs", "crates/brolga-rt/Cargo.toml", "crates/brolgac/src/codegen/emit.rs",
                 "crates/brolgac/src/lowering.rs", "crates/brolgac/src/opt/inline.rs", "crates/brolgac/src/new.rs",
                 "crates/brolgac/build.rs", "Cargo.lock", "Cargo.toml", ".cargo/config.toml",
                 "rust-toolchain.toml", "nightly-toolchain.toml", "crates/brolgac/src/cli.rs.new",
                 *CHOOSES_MEMORY_PARTS]:
        assert memory_causes(["docs/a.md", path]) == [path], f"{path} must run the memory checkers"
    assert memory_causes(["jstdlib/java/util/Date.java", "tests/fixtures/A.java", "crates/brolga-frontend/src/lifter.rs",
                          "crates/brolgac/tests/differential.rs", "crates/brolgac/src/cli.rs", "README.md"]) == []
    for path, _ in RULES:
        inside = f"{path}a" if path.endswith("/") else path
        assert memory_causes([inside]) == [], f"{path} leaves out parts and needs the memory checkers"
    for known in NOT_IN_MACHINE_CODE:
        assert (REPO / known).exists() and (REPO / known).is_dir() == known.endswith("/"), known


def focus_selftest():
    """Checks which tests a change to test modules and fixtures selects, and that the reader finds
    every test of this checkout."""
    root = changed_tests.ROOT
    modules = changed_tests.MODULES
    a = modules + "a.rs"
    sources = {
        root: '#[path = "differential/a.rs"]\nmod a;\n#[path = "differential/common.rs"]\nmod common;\n'
              '#[path = "differential/r.rs"]\nmod r;\nmod trees;\n',
        modules + "common.rs": 'pub fn parity(name: &str) {\n    run(name);\n}\n',
        a: '''use super::common::parity;

const LIST: [&str; 2] = ["InList", "Other"];

/// A doc comment with an unmatched { brace.
#[test]
fn direct() {
    parity("Direct");
}

fn helper(open: char) {
    let c = r#"
}
"#;
    parity("ByHelper");
}

#[test]
fn through_helper() {
    helper('{');
}

#[test]
fn through_list() {
    for name in LIST {
        parity(name);
    }
}

#[test]
fn staged() {
    staged_program("Skew");
}

#[test]
fn support() {
    parity(&format!("tasks/{}.java", "Order"));
    tasks("tasks", "lib/Tasks.java");
}

fn staged_program(name: &str) {
    parity(fixtures().join("staged").join(name));
}
''',
        modules + "r.rs": '#[path = "r/t.rs"]\nmod t;\n',
        modules + "r/t.rs": '#[test]\nfn nested() {\n    parity("Nested.java");\n}\n',
        "crates/brolgac/tests/trees/mod.rs": '#[test]\nfn walk() {\n    parity("Walk");\n}\n',
    }
    fixtures = ["Direct.java", "ByHelper.java", "InList.java", "Nested.java", "Walk.java", "Unnamed.java",
                "staged/Skew/stage1/Main.java", "staged/NoTest/stage1/Main.java", "tasks/Order.java",
                "tasks/Unnamed.java", "tasks/lib/Tasks.java", "tasks/gen/order.py"]
    with tempfile.TemporaryDirectory() as scratch:
        repo = pathlib.Path(scratch)
        for path, text in [*sources.items(), *((changed_tests.FIXTURES + f, "") for f in fixtures)]:
            (repo / path).parent.mkdir(parents=True, exist_ok=True)
            (repo / path).write_text(text)

        def fixture(rel):
            return changed_tests.select([changed_tests.FIXTURES + rel], {}, repo)

        for rel, tests in [("Direct.java", ["a::direct"]), ("ByHelper.java", ["a::through_helper"]),
                           ("InList.java", ["a::through_list"]), ("Nested.java", ["r::t::nested"]),
                           ("Walk.java", ["trees::walk"]), ("staged/Skew/stage1/Main.java", ["a::staged"]),
                           ("tasks/Order.java", ["a::support"]), ("tasks/lib/Tasks.java", ["a::support"])]:
            assert fixture(rel) == (tests, []), (rel, fixture(rel))
        for rel in ["Unnamed.java", "staged/NoTest/stage1/Main.java", "tasks/Unnamed.java"]:
            assert fixture(rel) == ([], [f"no differential test names tests/fixtures/{rel}"]), (rel, fixture(rel))
        assert fixture("tasks/gen/order.py") == ([], [])
        assert fixture("Removed.java") == ([], [])

        lines = sources[a].split("\n")

        def edit(text, first=0, last=0):
            """The selection for lines `text + first` to `text + last` of the module."""
            at = lines.index(text) + 1
            return changed_tests.select([a], {a: [(at + first, at + last)]}, repo)[0]

        assert edit('    parity("Direct");') == ["a::direct"]
        assert edit("/// A doc comment with an unmatched { brace.") == ["a::direct"]
        assert edit('    parity("ByHelper");') == ["a::through_helper"], "a helper's users"
        assert edit('const LIST: [&str; 2] = ["InList", "Other"];') == ["a::through_list"]
        assert edit("use super::common::parity;") == []
        assert edit('    parity("Direct");', 1, 0) == ["a::direct"], "a removal inside a test"
        assert edit('    parity("Direct");', 2, 1) == [], "a removal between two items"
        assert len(changed_tests.select([a], {}, repo)[0]) == 5, "a module with no lines is new throughout"
        assert changed_tests.select([a], {a: []}, repo) == ([], [])
        shared = modules + "common.rs"
        assert changed_tests.select([shared], {}, repo) == (
            [], [f"no test selected for the change to `parity` in {shared}"])

    assert hunk_ranges("@@ -1 +1 @@\n@@ -4,2 +3,0 @@ fn x\n@@ -9,0 +8,3 @@\n") == [(1, 1), (4, 3), (8, 10)]
    paths, ranges = [a, "docs/x.md"], {a: [(1, 2), (4, 3)], modules + "b.rs": []}
    assert parse_changed(listing(paths, ranges)) == (paths, ranges)

    suite = changed_tests.Suite(REPO)
    written = sum(len(re.findall(r"^\s*#\[test\]", (REPO / path).read_text(), re.M)) for path in suite.files)
    assert len(suite.tests()) == written, f"read {len(suite.tests())} of {written} differential tests"


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=["paths"])
    parser.add_argument("--base", help="compare with this revision instead of where HEAD left main")
    args = parser.parse_args()
    print(listing(*changed(args.base)), end="")


if __name__ == "__main__":
    main()
