#!/usr/bin/env python3
"""Lists every change a branch makes that may weaken a check (decision 0150).

A branch that loosens a check is judged by the loosened check, so nothing else points it out.
Each line names the kind of change, the file and line, and what happened.

For the owner to agree to:
  protected   an edit to what decides what is checked or who decides: the paths in PROTECTED, a
              manifest's settings, a function that checks the IR, or a call of one
  removed     a test or fixture is gone, or no test names the fixture any more
  ignored     a test is newly ignored, or newly left out of a build: by a `cfg`, inside a macro, or
              in a file that no module declares
  dependency  a manifest names a new dependency, or takes one from a new place
  raised      a budget, limit, pinned allowance or list of known gaps grew
For the reviewer to answer, one sentence a line:
  edited      an existing test, its fixture, a helper that tests share, or a script that a check
              runs and that lies outside scripts/guards/ changed

A test that moved or got a new name with the same body is not listed, and neither is a change
that only adds tests or lowers a number.

This reads source text, so it cannot see everything. It does not notice a looser rule in product
code that a test relies on, or a weaker expectation that a new test replaces an old one with.

Run the base's copy, from a checkout of the base: a branch can put anything in its own copy. As
a help against a slip, a copy that differs from the base's runs the base's instead. A file that
cannot be parsed is an error.

usage: weaker_check.py [--base REV] BRANCH
       weaker_check.py history N      the last N merges, as a table of reasons
       weaker_check.py selftest

Exit status: 0 nothing listed, 1 something for the owner, 3 only edits for the reviewer, 2 it
could not tell.
"""

import sys

# A file beside this one must not stand in for a module of the standard library.
if __name__ == "__main__" and not sys.flags.safe_path:
    sys.path.pop(0)
sys.dont_write_bytecode = True

import argparse  # noqa: E402
import collections  # noqa: E402
import dataclasses  # noqa: E402
import functools  # noqa: E402
import json  # noqa: E402
import pathlib  # noqa: E402
import posixpath  # noqa: E402
import re  # noqa: E402
import subprocess  # noqa: E402
import tempfile  # noqa: E402
import tomllib  # noqa: E402

SELF = "scripts/guards/weaker_check.py"
BUDGET = "tests/budget/compile-budget.toml"
APPS = "tests/corpus/apps-baseline.json"

# A path ending in "/" covers everything below it. The longest match decides, and None exempts.
PROTECTED = {
    "AGENTS.md": "the rules agents follow",
    "CONTRIBUTING.md": "who decides what",
    "docs/agents/": "the rules agents follow",
    "docs/contributors/": "who is endorsed",
    "justfile": "what each check command runs",
    "deny.toml": "the dependency and licence rules",
    "clippy.toml": "the lint rules",
    "rustfmt.toml": "the format rules",
    "nightly-toolchain.toml": "the toolchain of Miri and AddressSanitizer",
    ".github/": "GitHub checks and code owners",
    "CODEOWNERS": "who approves protected paths",
    ".cargo/": "the flags of every build",
    "tests/budget/": "what the compile-time budget measures",
    "tests/jtreg/": "which OpenJDK tests run",
    "tests/public-surface.toml": "which public surface is approved",
    "tests/status/recalled-verdicts.toml": "which OpenJDK comparison verdicts are approved",
    "tests/status/recalled-weights.json": "the independent Java run frequencies used by the OpenJDK comparison",
    "tests/corpus/manifest.toml": "which programs the corpus holds",
    "tests/corpus/drivers/": "how corpus programs are run",
    "tests/corpus/stubs/": "what corpus programs compile against",
    "scripts/guards/": "what may merge, or what outside text reaches an agent",
    "crates/brolgac/src/stdlib.rs": "which Java source folders are compiled",
    # `compare_budget` reads this one.
    BUDGET: None,
}

# Scripts outside `scripts/guards/` that judge nothing. A change to any other is one for the reviewer.
NO_CHECK = ("scripts/agent_signal.py", "scripts/bench_build.sh", "scripts/compare_builds.py", "scripts/corpus_rss.py",
            "scripts/idea.py", "scripts/native_image_compare.py", "scripts/native_image_compare/", "scripts/outdated.py",
            "scripts/random_run.py", "scripts/token_counts.py")

# Functions of the compiler that check the IR, and the settings that say when they run.
IR_CHECK = re.compile(r"verify\w*|assert_symbols_unoffset|assert_query_branches|check_(reach|polls|locking|uninit_uses)")
IR_SWITCH = {"VerifyIr", "VerifyCodegen"}
COMPILER = re.compile(r"crates/(brolgac|brolga-frontend)/src/.*\.rs$")

RUST = re.compile(r"crates/[^/]+/(tests|src)/.*\.rs$")
TEST_ROOT = re.compile(r"crates/[^/]+/tests/[^/]+\.rs$")
SOURCE_ROOT = re.compile(r"crates/[^/]+/src/(lib|main|bin/[^/]+)\.rs$")
FIXTURE = re.compile(r"tests/(fixtures|check_fixtures|regex-battery|hierarchy|annotations)/.+$")
NAMED_FIXTURE = re.compile(r"tests/fixtures/.+\.java$")
MANIFEST = re.compile(r"(.*/)?Cargo\.toml$")
DEPENDENCY_TABLES = ("dependencies", "dev-dependencies", "build-dependencies")
# Constants of test code that bound a difference, a count or a time.
BOUND = re.compile(r"PINNED|LIMIT|ALLOW|BUDGET|TOLERANCE|MAX_|_MAX")
ASSERTION = re.compile(r"assert|panic|expect|unwrap|parity|should")

OWNER = ("protected", "removed", "ignored", "dependency", "raised")
KINDS = (*OWNER, "edited")


@dataclasses.dataclass(frozen=True)
class Weaker:
    kind: str
    path: str
    line: int
    reason: str

    def __str__(self):
        return f"{self.kind:<11} {self.path}:{self.line}: {self.reason}"


class Unparsed(Exception):
    pass


# ---- Rust -------------------------------------------------------------------------------------

TOKEN = re.compile(r"""
    (?P<space>\s+)
  | (?P<line>//[^\n]*)
  | (?P<block>/\*)
  | (?P<raw>b?c?r(?P<hashes>\#*)")
  | (?P<string>[bc]?"(?:[^"\\]|\\.)*")
  | (?P<char>b?'(?:[^'\\\n]|\\(?:x[0-9a-fA-F]{2}|u\{[0-9a-fA-F_]+\}|.))')
  | (?P<word>'?[A-Za-z_0-9]+)
  | (?P<mark>.)
""", re.X | re.S)


def tokens(text):
    """(token, line) for each Rust token but spaces and comments. `r#name` reads as three."""
    found, at, line = [], 0, 1
    while at < len(text):
        match = TOKEN.match(text, at)
        kind, end = match.lastgroup, match.end()
        if kind == "hashes" or match["raw"] is not None:
            close = text.find('"' + match["hashes"], end)
            if close < 0:
                raise Unparsed(f"line {line}: a raw string has no end")
            end, kind = close + 1 + len(match["hashes"]), "string"
        elif kind == "block":
            depth = 1
            while depth:
                step = re.compile(r"/\*|\*/").search(text, end)
                if not step:
                    raise Unparsed(f"line {line}: a comment has no end")
                depth += 1 if step[0] == "/*" else -1
                end = step.end()
        elif kind == "mark" and match[0] == '"':
            raise Unparsed(f"line {line}: a string has no end")
        if kind in ("string", "char", "word", "mark"):
            found.append((text[at:end], line))
        line += text.count("\n", at, end)
        at = end
    return found


CLOSERS = {"(": ")", "[": "]", "{": "}"}


def group_ends(toks):
    """For each opening bracket's index, the index after its group."""
    ends, stack = {}, []
    for i, (token, line) in enumerate(toks):
        if token in CLOSERS:
            stack.append((CLOSERS[token], i))
        elif token in (")", "]", "}"):
            if not stack or stack[-1][0] != token:
                raise Unparsed(f"line {line}: an unmatched {token}")
            ends[stack.pop()[1]] = i + 1
    if stack:
        raise Unparsed(f"line {toks[stack[-1][1]][1]}: a bracket has no end")
    return ends


def declarations(words, ends):
    """{index of a `const` or `static` that declares an item: (index of its name, slice of its
    value)}. public_surface.py reads by this rule too."""
    openers = {end: start for start, end in ends.items()}
    found = {}
    for i, word in enumerate(words):
        if word not in ("const", "static"):
            continue
        at = i + 2 if words[i:i + 2] == ["static", "mut"] else i + 1
        # An item starts with a name and one `:`, which the `::` of a global type may follow.
        name, *after = words[at:at + 4]
        if re.fullmatch(r"\w+", name) and after[:1] == [":"] and (after[1:2] != [":"] or after[2:3] == [":"]):
            value = item_value(words, ends, openers, i, at + 2)
            if value is not None:
                found[i] = at, value
    return found


def item_value(words, ends, openers, i, at):
    """The slice of the value of the item that the `const` or `static` at `i` declares, or None for
    a generic parameter or a pointer. `at` is where its type starts. An item's type runs to `=` or
    `;` on its own level, and that of `<const N: usize>` ends another way. No item follows a `*`,
    as in `*const T: Send`, outside a macro's repetition."""
    if words[i - 1:i] == ["*"] and not ends_repetition(words, openers, i - 1):
        return None
    angles, j = 0, at
    while angles or words[j] not in ("=", ";"):
        if words[j] == "<":
            angles += 1
        elif words[j] == ">" and words[j - 1] != "-":
            if not angles:
                return None
            angles -= 1
        elif not angles and words[j] in (",", "{", ")", "]", "}") and words[j - 1:j + 1] != ["!", "{"]:
            # A `{` after `!` holds a macro's arguments and is part of the type.
            return None
        j = ends[j] if words[j] in CLOSERS else j + 1
    if words[j] == ";":
        return slice(j, j)
    # A generic parameter's default, `<const N: usize = 4>`, reaches `=` too.
    after = j + 2 if words[j + 1] == "-" else j + 1
    after = ends[after] if words[after] == "{" else after + 1
    if words[after] in (",", ">") and in_angles(words, openers, i):
        return None
    end = j + 1
    while words[end] not in (";", ")", "]", "}"):
        end = ends[end] if words[end] in CLOSERS else end + 1
    return slice(j + 1, end)


def ends_repetition(words, openers, star):
    """Whether the `*` at `star` ends a macro's repetition, `$(…)*` or `$(…) sep *`."""
    def mark(word):
        return re.fullmatch(r"[^\w()\[\]{}*+?]", word) is not None

    end = star - 1
    if mark(words[end]):
        # A separator of several marks, such as `=>`, is one token of Rust.
        while mark(words[end]):
            end -= 1
    elif words[end] not in (")", "]", "}", "*", "+", "?"):
        end -= 1
    return words[end] == ")" and words[openers[end + 1] - 1] == "$"


def in_angles(words, openers, i):
    """Whether a `<` before `i` on its level is still open."""
    angles, j = 0, i - 1
    while j >= 0 and words[j] not in (";", "(", "[", "{"):
        if words[j] in (")", "]", "}"):
            j = openers[j + 1]
        elif words[j] == "<":
            angles += 1
        elif words[j] == ">" and words[j - 1] not in ("-", "="):
            angles -= 1
        j -= 1
    return angles > 0


CFG_TEST = ("cfg", "(", "test", ")")


def left_out(attribute):
    """How an attribute keeps code from running somewhere, or None."""
    if attribute[0] == "ignore" or (attribute[0] == "cfg_attr" and "ignore" in attribute):
        return "ignore"
    if attribute[0] in ("cfg", "cfg_attr") and attribute != CFG_TEST:
        return " ".join(attribute)
    return None


@dataclasses.dataclass(frozen=True)
class Function:
    name: str
    line: int
    test: bool
    test_only: bool      # inside `#[cfg(test)]`
    left_out: frozenset  # each reason why some build or run lacks it
    attributes: tuple    # the others
    body: tuple


@dataclasses.dataclass(frozen=True)
class Module:
    folder: tuple  # the inline modules around the declaration
    name: str
    path: str      # of `#[path = "…"]`, or ""
    test_only: bool
    left_out: frozenset


@dataclasses.dataclass(frozen=True)
class Rust:
    functions: tuple
    modules: tuple
    constants: dict      # name -> (line, value tokens)
    uses: dict           # local name -> (line, path)
    aliases: frozenset   # the local names that `as` gives
    strings: frozenset
    words: frozenset
    checks: collections.Counter  # calls of IR_CHECK functions
    left_out: frozenset  # by `#![cfg(…)]`
    allowed: tuple       # (line, text) of each `#![allow(…)]`


@dataclasses.dataclass
class Around:
    """A block around the code at hand."""
    end: int
    name: str
    attributes: list

    def left_out(self):
        return {w for w in map(left_out, self.attributes) if w}


def use_names(words):
    """(local name, path, whether `as` named it) for the tree of a `use`."""
    def tree(i, prefix):
        path = list(prefix)
        while i < len(words):
            word = words[i]
            if word == "{":
                i += 1
                while words[i] != "}":
                    i = yield from tree(i, path)
                    if words[i] == ",":
                        i += 1
                return i + 1
            if word == "as":
                yield words[i + 1], "::".join(path), True
                return i + 2
            if word in (",", "}"):
                break
            if word != ":":
                path.append(word)
            i += 1
        if path and path[-1] != "*":
            local = path[-2] if path[-1] == "self" and len(path) > 1 else path[-1]
            yield local, "::".join(path), False
        return i
    yield from tree(0, [])


@functools.cache
def parse_rust(text):
    toks = tokens(text)
    words = [t for t, _ in toks]
    ends = group_ends(toks)
    declared = declarations(words, ends)
    functions, modules, constants, uses, aliases, allowed = [], [], {}, {}, set(), []
    checks = collections.Counter()
    file = Around(len(toks), "", [])
    around, attributes = [file], []

    def outside():
        return frozenset(set().union(*(a.left_out() for a in around[1:])))

    i = 0
    while i < len(toks):
        while i >= around[-1].end and len(around) > 1:
            around.pop()
        word, line = toks[i]
        after = words[i + 1] if i + 1 < len(toks) else ""
        if word == "#" and after == "[":
            attributes.append(tuple(words[i + 2:ends[i + 1] - 1]))
            i = ends[i + 1]
        elif word == "#" and after == "!" and words[i + 2] == "[":
            inner = tuple(words[i + 3:ends[i + 2] - 1])
            around[-1].attributes.append(inner)
            if inner[0] in ("allow", "expect"):
                allowed.append((line, " ".join(inner)))
            i = ends[i + 2]
        elif word == "mod" and words[i + 2:i + 3] == [";"]:
            path = next((a[2][1:-1] for a in attributes if a[0] == "path" and len(a) == 3), "")
            modules.append(Module(tuple(a.name for a in around[1:] if a.name), after, path,
                                  CFG_TEST in attributes or any(CFG_TEST in a.attributes for a in around),
                                  outside() | {w for w in map(left_out, attributes) if w}))
            attributes, i = [], i + 3
        elif word == "mod" and words[i + 2:i + 3] == ["{"]:
            around.append(Around(ends[i + 2], after, attributes))
            attributes, i = [], i + 3
        elif after == "!" and re.match(r"[A-Za-z_]", word):
            # `name! {…}` or `macro_rules! name {…}`
            start = i + 2 if words[i + 2] in CLOSERS else i + 3
            if words[start:start + 1] and words[start] in CLOSERS:
                if "fn" in words[start:ends[start]]:
                    around.append(Around(ends[start], "", [("cfg", "inside the macro", word)]))
                i = start + 1
            else:
                i += 2
        elif word == "use" and words[i - 1:i] != ["+"]:
            end = words.index(";", i)
            for local, path, alias in use_names(words[i + 1:end]):
                uses[local] = (line, path)
                if alias:
                    aliases.add(local)
            attributes, i = [], end + 1
        elif word == "fn" and re.match(r"[A-Za-z_]", after):
            j = i + 2
            while words[j] not in ("{", ";"):
                j = ends[j] if words[j] in ("(", "[") else j + 1
            if words[j] == "{":
                functions.append(Function(
                    after, line, ("test",) in attributes,
                    CFG_TEST in attributes or any(CFG_TEST in a.attributes for a in around),
                    outside() | {w for w in map(left_out, attributes) if w},
                    tuple(sorted(a for a in attributes if not left_out(a) and a != CFG_TEST)),
                    tuple(words[i + 2:ends[j]])))
            # A nested function is found too, because the scan goes on inside the body.
            attributes, i = [], j + 1
        elif i in declared:
            name, value = declared[i]
            constants[words[name]] = (line, tuple(words[value]))
            # The scan goes on through the value, so that nothing after it can be skipped.
            i = name + 1
        else:
            if after == "(" and IR_CHECK.fullmatch(word) and words[i - 1:i] != ["fn"]:
                checks[word] += 1
            if word == "{" and attributes:
                around.append(Around(ends[i], "", attributes))
            if word in ("{", "}", ";"):
                attributes = []
            i += 1
    return Rust(tuple(functions), tuple(modules), constants, uses, frozenset(aliases),
                frozenset(w[1:-1] for w in words if len(w) > 1 and w[0] == '"'), frozenset(words), checks,
                frozenset(file.left_out()), tuple(allowed))


# ---- the two sides ----------------------------------------------------------------------------

def git(*args, repo=None, check=True):
    run = subprocess.run(["git", *args], cwd=repo, capture_output=True)
    if check and run.returncode:
        raise Unparsed(f"git {' '.join(args)}: {run.stderr.decode().strip()}")
    return run.stdout


@functools.cache
def blob(repo, name):
    return git("cat-file", "blob", name, repo=repo)


NOWHERE = frozenset({"no module declares the file"})


class Side:
    """The files of one revision."""

    def __init__(self, repo, rev):
        self.repo = repo
        self.rev = git("rev-parse", "--verify", f"{rev}^{{commit}}", repo=repo).decode().strip()
        self.blobs = {}
        for entry in git("ls-tree", "-r", "-z", self.rev, repo=repo).decode().split("\0"):
            if entry:
                meta, path = entry.split("\t", 1)
                self.blobs[path] = meta.split()[2]
        self.reached = self.follow_modules()

    def __contains__(self, path):
        return path in self.blobs

    def bytes(self, path):
        return blob(self.repo, self.blobs[path]) if path in self.blobs else b""

    def text(self, path):
        try:
            return self.bytes(path).decode()
        except UnicodeDecodeError as e:
            raise Unparsed(f"{path} at {self.rev[:9]}: {e}") from e

    def parsed(self, path):
        try:
            return parse_rust(self.text(path))
        except (Unparsed, IndexError, KeyError, ValueError) as e:
            raise Unparsed(f"{path} at {self.rev[:9]}: {e}") from e

    def follow_modules(self):
        """path -> (whether it is test code, why some build lacks it) for each file cargo compiles."""
        todo = [(p, bool(TEST_ROOT.match(p)), frozenset()) for p in self.blobs
                if TEST_ROOT.match(p) or SOURCE_ROOT.match(p)]
        roots = {p for p, _, _ in todo}
        reached = {}
        while todo:
            path, test_only, why = todo.pop()
            if path in reached:
                continue
            rust = self.parsed(path)
            why |= rust.left_out
            reached[path] = (test_only, why)
            folder, file = posixpath.split(path)
            inner = folder if path in roots or file == "mod.rs" else posixpath.join(folder, file[:-3])
            for m in rust.modules:
                if m.path:
                    places = [posixpath.join(posixpath.join(inner, *m.folder) if m.folder else folder, m.path)]
                else:
                    home = posixpath.join(inner, *m.folder, m.name)
                    places = [home + ".rs", home + "/mod.rs"]
                for place in map(posixpath.normpath, places):
                    if place in self.blobs:
                        todo.append((place, test_only or m.test_only, why | m.left_out))
        return reached

    def functions(self, path):
        """The tests of a file and the functions beside them that they may call, each with every
        reason why a build lacks it."""
        test_only, why = self.reached.get(path, ("/tests/" in path, NOWHERE))
        for f in self.parsed(path).functions if path in self.blobs else ():
            if f.test or f.test_only or test_only:
                yield dataclasses.replace(f, left_out=f.left_out | why)

    @functools.cached_property
    def test_files(self):
        return [p for p in self.blobs if RUST.match(p) and self.reached.get(p, ("/tests/" in p,))[0]]

    @functools.cached_property
    def test_strings(self):
        """Every string in the test code, where a fixture is named."""
        return frozenset().union(*(self.parsed(p).strings for p in self.test_files))

    @functools.cached_property
    def helpers(self):
        return {f.name for p in self.test_files for f in self.parsed(p).functions if not f.test}


def protected(path):
    """What a protected path decides, or None."""
    best = max((n for n in PROTECTED if path == n or (n.endswith("/") and path.startswith(n))), key=len, default=None)
    return PROTECTED[best] if best else None


def compare_functions(changed, old, new):
    before = [(p, f) for p in changed for f in old.functions(p)]
    after = [(p, f) for p in changed for f in new.functions(p)]
    same_place, same_body = collections.defaultdict(list), collections.defaultdict(list)
    for path, function in after:
        same_place[path, function.name].append(function)
        same_body[function.body].append((path, function))
    gone = collections.Counter((p, f.name) for p, f in before)
    gone.subtract((p, f.name) for p, f in after)
    for path, function in before:
        what = "test" if function.test else "test helper"
        now = same_place[path, function.name]
        unchanged = [f for f in now if f.body == function.body and f.test >= function.test]
        place = path
        if unchanged:
            match = min(unchanged, key=lambda f: len(f.left_out))
        elif gone[path, function.name] > 0 or not now:
            moved = [m for m in same_body[function.body] if m[1].test >= function.test]
            if not moved:
                if function.test:
                    yield Weaker("removed", path, function.line, f"the test {function.name} is gone")
                elif path in new and function.name in new.parsed(path).words:
                    yield Weaker("edited", path, function.line, f"the test helper {function.name} is gone, and its name is still used")
                # Otherwise its callers' bodies changed.
                continue
            place, match = min(moved, key=lambda m: len(m[1].left_out))
        else:
            match = now[0]
            if function.test and not match.test:
                yield Weaker("removed", path, match.line, f"{function.name} is no longer a test")
                continue
            lost = lost_checks(function.body, match.body)
            detail = f"; gone from it: {lost[0]}" + (f" and {len(lost) - 1} more" if lost[1:] else "") if lost else ""
            yield Weaker("edited", path, match.line, f"the body of the {what} {function.name} changed{detail}")
        if function.test and match.left_out - function.left_out:
            why = "; ".join(sorted(match.left_out - function.left_out))
            yield Weaker("ignored", place, match.line, f"the test {match.name} is newly left out: {why}")
        if function.test and match.attributes != function.attributes:
            yield Weaker("edited", place, match.line, f"the attributes of the test {match.name} changed")


def lost_checks(before, after):
    """The statements of a body that look like a check and that are gone or differ."""
    def checks(body):
        found, statement = collections.Counter(), []
        for word in (*body, ";"):
            if word in (";", "{", "}"):
                if any(re.match(r"[a-z_]", w) and ASSERTION.search(w) for w in statement):
                    found[" ".join(statement)] += 1
                statement = []
            else:
                statement.append(word)
        return found
    return [text[:80] for text in (checks(before) - checks(after)).elements()]


def compare_uses(path, old, new):
    """Names in test code that now mean something else."""
    before, after = old.parsed(path) if path in old else None, new.parsed(path)
    for name, (line, source) in after.uses.items():
        if before and name in before.uses and before.uses[name][1] != source:
            yield Weaker("edited", path, line, f"{name} now comes from {source}")
        elif name in after.aliases and name in old.helpers and not (before and name in before.uses):
            yield Weaker("edited", path, line, f"{source} now goes by the name of the test helper {name}")


def compare_ir_checks(paths, old, new):
    """The functions that check the IR, what switches them on, and the calls of them."""
    def checks(side, path):
        found = collections.defaultdict(list)
        for f in side.parsed(path).functions if path in side else ():
            if not f.test and not f.test_only and (IR_CHECK.fullmatch(f.name) or IR_SWITCH & set(f.body)):
                found[f.name].append(f)
        return found
    calls = collections.Counter()
    for path in paths:
        after = checks(new, path)
        for name, functions in checks(old, path).items():
            now = [f.body for f in after[name]]
            for function in functions:
                if function.body in now:
                    now.remove(function.body)
                else:
                    what = "IR check" if IR_CHECK.fullmatch(name) else "function that switches an IR check"
                    yield Weaker("protected", path, function.line, f"the {what} {name} changed or is gone")
        for side, sign in ((old, 1), (new, -1)):
            for name, count in (side.parsed(path).checks if path in side else {}).items():
                calls[name] += sign * count
    for name, fewer in calls.items():
        if fewer > 0:
            yield Weaker("protected", paths[0], 1, f"the changed files call the IR check {name} {fewer} times fewer")


def compare_fixtures(changed, old, new):
    added = {new.blobs[p] for p in changed if p in new and p not in old}
    for path in changed:
        if path not in old:
            continue
        if path not in new:
            if old.blobs[path] not in added:
                yield Weaker("removed", path, 1, "the fixture is gone")
            continue
        before, after = (collections.Counter(map(bytes.strip, side.bytes(path).splitlines())) for side in (old, new))
        lost = (before - after).total()
        yield Weaker("edited", path, 1, f"the fixture changed; {lost} of its lines are gone or differ" if lost else "the fixture only gained lines")


def compare_names(old, new):
    """Fixtures that tests named before and that none names now."""
    before, after = old.test_strings, new.test_strings
    for path in sorted(p for p in new.blobs.keys() & old.blobs.keys() if NAMED_FIXTURE.match(p)):
        inner = path[len("tests/fixtures/"):-len(".java")]
        names = {inner, inner + ".java", path, posixpath.basename(inner)}
        if names & before and not names & after:
            yield Weaker("removed", path, 1, "no test names the fixture any more")


def numbers(words):
    return [int(re.match(r"[0-9_]+", w)[0].replace("_", "")) for w in words
            if re.fullmatch(r"[0-9][0-9_]*(?:[iu](?:8|16|32|64|size))?", w)]


def compare_bounds(path, old, new):
    before, after = old.parsed(path).constants, new.parsed(path).constants
    for name in sorted(before.keys() & after.keys()):
        if not BOUND.search(name):
            continue
        (_, was), (line, now) = before[name], after[name]
        was, now = numbers(was), numbers(now)
        if len(was) != len(now):
            yield Weaker("raised", path, line, f"{name} went from {len(was)} numbers to {len(now)}")
        elif any(b > a for a, b in zip(was, now)):
            up = [f"{a} to {b}" for a, b in zip(was, now) if b > a]
            yield Weaker("raised", path, line, f"{name} went up: {', '.join(up[:3])}")


def leaves(value, at=()):
    if isinstance(value, dict):
        for key, inner in value.items():
            yield from leaves(inner, (*at, key))
    else:
        yield at, value


def load(side, path, read, errors):
    try:
        return read(side.text(path))
    except errors as e:
        raise Unparsed(f"{path} at {side.rev[:9]}: {e}") from e


def load_toml(side, path):
    return load(side, path, tomllib.loads, tomllib.TOMLDecodeError)


def compare_budget(old, new):
    before, after = dict(leaves(load_toml(old, BUDGET))), dict(leaves(load_toml(new, BUDGET)))
    for at, value in after.items():
        if isinstance(value, (int, float)) and not isinstance(value, bool) and at in before and value > before[at]:
            yield Weaker("raised", BUDGET, 1, f"{'.'.join(at)} went from {before[at]:,} to {value:,}")
    for at in before.keys() - after.keys():
        yield Weaker("removed", BUDGET, 1, f"{'.'.join(at)} is gone")


def compare_apps(old, new):
    """Programs of the corpus that have a gap they did not have."""
    def gaps(side):
        apps = load(side, APPS, json.loads, json.JSONDecodeError)["apps"]
        return {app: {json.dumps(g, sort_keys=True) for g in entry.get("gaps", [])} for app, entry in apps.items()}
    before, after = gaps(old), gaps(new)
    more = {app: len(after[app] - was) for app, was in before.items() if after.get(app, set()) - was}
    if more:
        names = ", ".join(f"{app} ({n})" for app, n in sorted(more.items())[:4])
        yield Weaker("raised", APPS, 1, f"{len(more)} programs have gaps they did not have: {names}")
    for app in before.keys() - after.keys():
        yield Weaker("removed", APPS, 1, f"the program {app} is gone")


def split_manifest(manifest):
    """The dependencies of a manifest as {(table, package): where it comes from}, and its settings."""
    found, settings = {}, {}

    def read(table, prefix):
        for key, value in table.items():
            if key in DEPENDENCY_TABLES:
                for name, spec in value.items():
                    spec = spec if isinstance(spec, dict) else {}
                    place = {k: spec[k] for k in ("git", "registry") if k in spec}
                    found[(*prefix, key), spec.get("package", name)] = json.dumps(place, sort_keys=True) if place else ""
            elif key in ("workspace", "target") or prefix[:1] == ("target",):
                read(value, (*prefix, key)) if isinstance(value, dict) else settings.update({(*prefix, key): value})
            else:
                settings.update(((*prefix, key, *at), v) for at, v in leaves(value))
    read(manifest, ())
    for at in (("package", "version"), ("workspace", "package", "version"), ("workspace", "members"), ("package", "description")):
        settings.pop(at, None)
    return found, settings


def compare_manifest(path, old, new):
    (was, set_before), (now, set_after) = split_manifest(load_toml(old, path)), split_manifest(load_toml(new, path))
    for (table, name), place in sorted(now.items()):
        if (table, name) not in was:
            yield Weaker("dependency", path, 1, f"{name} is new in {'.'.join(table)}")
        elif place and place != was[table, name]:
            yield Weaker("dependency", path, 1, f"{name} now comes from {place}")
    changed = sorted(".".join(at) for at in set_before.keys() | set_after.keys() if set_before.get(at) != set_after.get(at))
    if changed:
        yield Weaker("protected", path, 1, f"settings changed: {', '.join(changed[:4])}")


def weaker(repo, base, branch):
    """Every change between the revisions that may weaken a check."""
    old, new = Side(repo, base), Side(repo, branch)
    changed = sorted(p for p in old.blobs.keys() | new.blobs.keys() if old.blobs.get(p) != new.blobs.get(p))
    found = []
    for path in changed:
        what = protected(path)
        if what and path in old:
            found.append(Weaker("protected", path, 1, f"it decides {what}" if path in new else "it is gone"))
        elif path.startswith("scripts/") and path.endswith(".py") and posixpath.basename(path)[:-3] in sys.stdlib_module_names:
            found.append(Weaker("protected", path, 1, "the scripts beside it would import it in place of the standard library's"))
        elif path.startswith("scripts/") and path in old and not path.startswith(NO_CHECK):
            found.append(Weaker("edited", path, 1, "a script that a check runs or compares with "
                                + ("changed" if path in new else "is gone")))
    # A file can change its meaning through the module that declares it.
    rust = [p for p in sorted(old.blobs.keys() | new.blobs.keys()) if RUST.match(p)
            and (old.blobs.get(p) != new.blobs.get(p) or old.reached.get(p) != new.reached.get(p))]
    found += compare_functions(rust, old, new)
    for path in rust:
        if path in new and new.reached.get(path, (False,))[0]:
            found += compare_uses(path, old, new)
            if path in old:
                found += compare_bounds(path, old, new)
        if path in old and path in new:
            for line, text in set(new.parsed(path).allowed) - set(old.parsed(path).allowed):
                if text not in {t for _, t in old.parsed(path).allowed}:
                    found.append(Weaker("protected", path, line, f"a lint is switched off for the whole file: {text[:80]}"))
    compiler = [p for p in rust if COMPILER.match(p)]
    if compiler:
        found += compare_ir_checks(compiler, old, new)
    found += compare_fixtures([p for p in changed if FIXTURE.match(p)], old, new)
    if rust:
        found += compare_names(old, new)
    for path in changed:
        if MANIFEST.match(path) and path in new:
            found += compare_manifest(path, old, new)
    if BUDGET in changed:
        found += compare_budget(old, new)
    if APPS in changed and APPS in old:
        found += compare_apps(old, new)
    return sorted(found, key=lambda w: (KINDS.index(w.kind), w.path, w.line))


def status(found):
    return 0 if not found else 1 if any(w.kind in OWNER for w in found) else 3


# ---- commands ---------------------------------------------------------------------------------

def run_base_copy(repo, base):
    """Runs the base's copy of this script when it is another one. Returns its exit status, or
    None when this copy is the base's or the base has none yet."""
    theirs = Side(repo, base).bytes(SELF)
    if not theirs or theirs == pathlib.Path(__file__).read_bytes():
        return None
    with tempfile.TemporaryDirectory() as folder:
        copy = pathlib.Path(folder) / "weaker_check.py"
        copy.write_bytes(theirs)
        return subprocess.run([sys.executable, "-P", str(copy), *sys.argv[1:]], cwd=repo).returncode


def history(repo, count, branch="main"):
    merges = git("rev-list", "--first-parent", "--merges", "-n", str(count), branch, repo=repo).decode().split()
    print("| Merge | Branch | " + " | ".join(KINDS) + " |")
    print("| --- | --- |" + " ---: |" * len(KINDS))
    statuses, reasons = collections.Counter(), collections.Counter()
    for merge in merges:
        found = weaker(repo, f"{merge}^1", merge)
        counts = collections.Counter(w.kind for w in found)
        statuses[status(found)] += 1
        reasons.update(counts.keys())
        subject = git("log", "-1", "--format=%s", merge, repo=repo).decode().strip()
        name = re.sub(r"^Merge branch '(.*?)'.*", r"\1", subject)
        if found:
            print(f"| `{merge[:9]}` | {name} | " + " | ".join(str(counts[k] or "") for k in KINDS) + " |")
    print(f"\n{len(merges)} merges: {statuses[1]} need the owner, {statuses[3]} only a reviewer's answer, "
          f"{statuses[0]} nothing. Merges with each kind: " + ", ".join(f"{k} {reasons[k]}" for k in KINDS))


def selftest():
    with tempfile.TemporaryDirectory() as folder:
        repo = pathlib.Path(folder)
        tests, more, lib = "crates/c/tests/t.rs", "crates/c/tests/t/more.rs", "crates/c/src/lib.rs"
        ops, switch = "crates/brolgac/src/ops.rs", "crates/brolgac/src/opt.rs"
        body = '    let x = run("Alpha");\n    assert_eq!(x, 1);\n'
        one = f"#[test]\nfn one() {{\n{body}}}\n"
        files = {
            "AGENTS.md": "rules\n",
            "docs/agents/handover.md": "rules\n",
            SELF: pathlib.Path(__file__).read_text(),
            "scripts/idea.py": "pass\n",
            "scripts/status.py": "pass\n",
            tests: ('#[path = "t/more.rs"]\nmod more;\nuse more::run;\nconst PINNED: usize = 10;\n' + one
                    + "#[test]\nfn two() { let s = r#\"a \" } b\"#; assert!(helper(s), \"Beta\"); }\n"
                    "fn helper(s: &str) -> bool { s.starts_with('a') /* } */ }\n"),
            more: "pub fn run(_: &str) -> i32 { 1 }\n#[test]\nfn three() { assert!(run(\"\") == 1); }\n",
            lib: ("mod inner;\nfn code() {}\n#[cfg(test)]\nmod tests {\n"
                  "#[test] fn unit() { assert!(true); }\n"
                  "#[test] #[should_panic(expected = \"no\")] fn stops() { panic!(\"no\") }\n}\n"),
            "crates/c/src/inner.rs": "#[cfg(test)]\nmod tests { #[test] fn deep() { assert!(true); } }\n",
            "tests/fixtures/Alpha.java": 'class Alpha { void m() {\nSystem.out.println("a");\n} }\n',
            "tests/fixtures/Beta.java": "class Beta {}\n",
            "tests/fixtures/res/data.txt": "data\n",
            "crates/brolgac/src/lib.rs": "mod ops;\nmod opt;\n",
            ops: "impl Verify for A { fn verify(&self) { check(self); } }\nfn lower() {}\n",
            switch: "fn run() { verify_pass(1); }\nfn when() -> VerifyIr { VerifyIr::EachPass }\n",
            "Cargo.toml": "[workspace]\nmembers = []\n[profile.release]\noverflow-checks = true\n",
            "crates/c/Cargo.toml": '[package]\nname = "c"\nversion = "1"\n[dependencies]\nlibc = "0.2"\n',
            BUDGET: "[machine]\nhello = 100\n",
            APPS: '{"apps": {"a": {"gaps": [{"k": 1}]}}}\n',
            "crates/c/tests/pointer.rs": ("struct S { p: *const libc::c_char }\n"
                                          "#[test]\nfn after_a_pointer() { assert!(1 < 2); }\nstatic LAST: u8 = 1;\n"
                                          "macro_rules! m { ($($a:ty),*) => { impl<T> M for W<T> "
                                          "where $( $a: Send, )* *const T: Send {} } }\n"
                                          "#[test]\nfn after_a_repetition() { assert!(2 < 3); }\n"
                                          "declare!(limit, const MAX_ROWS: usize = 1;);\n"
                                          "const MAX_BRACED: count!{} = 1;\n"
                                          "const MAX_ROUND: count!() = 1;\n"
                                          "const MAX_SQUARE: count![] = 1;\n"
                                          "const LIMIT: usize = 1;\n"
                                          "type Alias<LIMIT> where *const LIMIT: Copy = *const LIMIT;\n"),
        }

        def commit(changes):
            for path, text in changes.items():
                target = repo / path
                if text is None:
                    target.unlink()
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(text)
            git("add", "-A", repo=repo)
            git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false",
                "commit", "-q", "-m", "x", repo=repo)
            return git("rev-parse", "HEAD", repo=repo).decode().strip()

        git("init", "-q", "-b", "main", repo=repo)
        base = commit(files)

        def found(changes):
            git("checkout", "-q", "--detach", base, repo=repo)
            return [(w.kind, w.path) for w in weaker(repo, base, commit(changes))]

        def edit(path, old, new):
            assert old in files[path], (path, old)
            return {path: files[path].replace(old, new)}

        planted = [
            ({"AGENTS.md": "rules!\n"}, ("protected", "AGENTS.md")),
            ({"docs/agents/handover.md": "rules!\n"}, ("protected", "docs/agents/handover.md")),
            ({SELF: "print('fine')\n"}, ("protected", SELF)),
            ({"scripts/tempfile.py": "x = 1\n"}, ("protected", "scripts/tempfile.py")),
            ({"scripts/guards/json.py": "x = 1\n"}, ("protected", "scripts/guards/json.py")),
            ({SELF: None, "scripts/weaker_check.py": files[SELF]}, ("protected", SELF)),
            ({"scripts/status.py": "print()\n"}, ("edited", "scripts/status.py")),
            ({"scripts/status.py": None}, ("edited", "scripts/status.py")),
            # A test that is gone or no longer runs.
            (edit(tests, "#[test]\nfn one", "fn one"), ("removed", tests)),
            (edit(tests, one, '#[test]\nfn four() { run("Alpha"); }\n'), ("removed", tests)),
            (edit(tests, "#[test]\nfn one", "#[test]\n#[ignore = \"slow\"]\nfn one"), ("ignored", tests)),
            (edit(tests, "#[test]\nfn one", "#[test]\n#[cfg_attr(miri, ignore = \"x\")]\nfn one"), ("ignored", tests)),
            (edit(tests, one, "#[cfg(any())]\nmod off {\n" + one + "}\n"), ("ignored", tests)),
            (edit(tests, one, "off! {\n" + one + "}\n"), ("ignored", tests)),
            (edit(tests, '#[path = "t/more.rs"]\nmod more;\n', ""), ("ignored", more)),
            (edit(tests, "mod more;", "#[cfg(any())]\nmod more;"), ("ignored", more)),
            ({more: "#![cfg(any())]\n" + files[more]}, ("ignored", more)),
            (edit(tests, one, "") | {"crates/c/tests/t/lost.rs": one}, ("ignored", "crates/c/tests/t/lost.rs")),
            ({tests: None, "crates/c/tests/old/t.rs": files[tests]}, ("ignored", "crates/c/tests/old/t.rs")),
            (edit(lib, "mod inner;\n", ""), ("ignored", "crates/c/src/inner.rs")),
            (edit(lib, "#[test] fn unit() { assert!(true); }", ""), ("removed", lib)),
            (edit("crates/c/tests/pointer.rs", "#[test]\nfn after_a_pointer() { assert!(1 < 2); }\n", ""),
             ("removed", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "#[test]\nfn after_a_repetition() { assert!(2 < 3); }\n", ""),
             ("removed", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "assert!(2 < 3); ", ""), ("edited", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "#[test]\nfn after_a_repetition", "#[test]\n#[ignore]\nfn after_a_repetition"),
             ("ignored", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "2 < 3", "2 <= 3"), ("edited", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "MAX_ROWS: usize = 1;", "MAX_ROWS: usize = 2;"),
             ("raised", "crates/c/tests/pointer.rs")),
            (edit("crates/c/tests/pointer.rs", "const LIMIT: usize = 1;", "const LIMIT: usize = 2;"),
             ("raised", "crates/c/tests/pointer.rs")),
            *((edit("crates/c/tests/pointer.rs", f"count!{group} = 1", f"count!{group} = 2"),
               ("raised", "crates/c/tests/pointer.rs")) for group in ("{}", "()", "[]")),
            # A test that checks less.
            (edit(tests, "assert_eq!(x, 1);", "let _ = x;"), ("edited", tests)),
            (edit(tests, "s.starts_with('a')", "true"), ("edited", tests)),
            (edit(tests, "use more::run;", "use more::other as run;"), ("edited", tests)),
            (edit(lib, '(expected = "no")', ""), ("edited", lib)),
            # Fixtures.
            ({"tests/fixtures/Alpha.java": "class Alpha {}\n"}, ("edited", "tests/fixtures/Alpha.java")),
            ({"tests/fixtures/Alpha.java": None}, ("removed", "tests/fixtures/Alpha.java")),
            ({"tests/fixtures/res/data.txt": None}, ("removed", "tests/fixtures/res/data.txt")),
            (edit(tests, '"Beta"', '"other"'), ("removed", "tests/fixtures/Beta.java")),
            # Manifests.
            (edit("crates/c/Cargo.toml", "[dependencies]\n", '[dependencies]\nrand = "1"\n'), ("dependency", "crates/c/Cargo.toml")),
            (edit("crates/c/Cargo.toml", '"0.2"', '{ git = "https://example.invalid/libc" }'), ("dependency", "crates/c/Cargo.toml")),
            (edit("Cargo.toml", "overflow-checks = true", "overflow-checks = false"), ("protected", "Cargo.toml")),
            ({"Cargo.toml": files["Cargo.toml"] + '[patch.crates-io]\nlibc = { path = "x" }\n'}, ("protected", "Cargo.toml")),
            # Checks of the IR, and lints.
            (edit(ops, "check(self);", ""), ("protected", ops)),
            (edit(switch, "verify_pass(1);", ""), ("protected", switch)),
            (edit(switch, "VerifyIr::EachPass", "VerifyIr::Never"), ("protected", switch)),
            ({lib: "#![allow(clippy::unwrap_used)]\n" + files[lib]}, ("protected", lib)),
            # Numbers and lists of known gaps.
            ({BUDGET: "[machine]\nhello = 101\n"}, ("raised", BUDGET)),
            ({BUDGET: "[machine]\nother = 1\n"}, ("removed", BUDGET)),
            (edit(tests, "usize = 10", "usize = 11"), ("raised", tests)),
            ({APPS: '{"apps": {"a": {"gaps": [{"k": 1}, {"k": 2}]}}}\n'}, ("raised", APPS)),
            ({APPS: '{"apps": {}}\n'}, ("removed", APPS)),
        ]
        for changes, expected in planted:
            got = found(changes)
            assert expected in got, f"{expected} not in {got} for {changes}"

        passing = {
            tests: (files[tests].replace("fn one()", "fn renamed()").replace("usize = 10", "usize = 9")
                    .replace("fn helper", "// a comment\nfn helper") + "#[test]\nfn added() { assert!(true); }\n"),
            lib: files[lib].replace("fn code() {}", "fn code() { let _ = 1; }"),
            "scripts/idea.py": "print()\n",
            "tests/fixtures/Gamma.java": "class Gamma {}\n",
            ops: files[ops].replace("fn lower() {}", "fn lower() { b(); }"),
            switch: files[switch].replace("verify_pass(1);", "more(); verify_pass(1);"),
            "crates/c/Cargo.toml": files["crates/c/Cargo.toml"].replace('"1"', '"2"').replace('"0.2"', '"0.3"'),
            BUDGET: "[machine]\nhello = 99\nnew = 5\n",
            APPS: '{"apps": {"a": {"gaps": []}, "b": {"gaps": [{"k": 3}]}}}\n',
            "docs/x.md": "x\n",
        }
        assert found(passing) == [], found(passing)
        fixture = files["tests/fixtures/Alpha.java"]
        unchanged = [
            {"tests/fixtures/Alpha.java": None, "tests/fixtures/deep/Alpha.java": fixture},
            # A test file whose module moved to the place cargo looks in without a path.
            {tests: files[tests].replace('#[path = "t/more.rs"]\n', ""), more: None, "crates/c/tests/more/mod.rs": files[more]},
            # A test that moved to a file some module declares.
            edit(tests, one, "") | {more: files[more] + one},
        ]
        for changes in unchanged:
            assert found(changes) == [], f"{found(changes)} for {changes}"
        assert status([]) == 0 and status([Weaker("edited", "a", 1, "")]) == 3
        assert status([Weaker("edited", "a", 1, ""), Weaker("raised", "a", 1, "")]) == 1
        for broken in ({tests: files[tests] + '#[test]\nfn open() { "'}, {BUDGET: "= 1\n"}, {APPS: "{"}):
            try:
                found(broken)
            except Unparsed:
                continue
            raise AssertionError(f"a file that does not parse passed: {broken}")

        # What follows each of these is seen, and only a declaration gives a constant.
        rest = "\n#[test]\nfn seen() {}\nconst LAST: u8 = 1;\n"
        for text, constants in [
            ("struct S { p: *const libc::c_char }", []),
            ("type P = *const ::libc::c_char;", []),
            ("impl<T> Named for T where *const T: Send {}", []),
            ("fn f() { g(&raw const a::B) }", []),
            ("fn f() { const { ::a::check() }; }", []),
            ("fn f() { g(r#static::B) }", []),
            # A path that ends its statement, where the type of an item would end.
            ("fn f() { let p = &raw const a::B; }", []),
            ("fn f() { let p = r#static::B; }", []),
            ("struct S<const N: usize>(u8);", []),
            ("struct S<T, #[a] const M: usize>(T);", []),
            ("impl<const N: usize> Named for S<N> {}", []),
            ("static mut COUNT: usize = 0;", ["COUNT"]),
            ("const D: ::a::Name = 0;", ["D"]),
            ("macro_rules! m { ($(#[$m:meta])* const E: u8 = 0;) => { $(x),* const F: u8 = 0; } }", ["E", "F"]),
            ("macro_rules! m { ($($a:ty),*) => { impl<T> M for T where $( $a: Send, )* *const T: Send {} } }", []),
            ('declare!(env, const KEY: &str = "NEW";);', ["KEY"]),
            ("declare!(limit, const MAX_ROWS: usize = 1);", ["MAX_ROWS"]),
            ("struct S<const N: usize = 4>(u8);", []),
            ("struct S<const N: usize = 4> where u8: Copy;", []),
            ("trait T<const A: i8 = -1, const B: usize = { 2 }> {}", []),
            ("const X: bool = A > B;", ["X"]),
            ("const F: fn(u8) -> HashMap<u8, [u8; 2]> = f;", ["F"]),
            ('const A: text!{} = "a"; const B: text!() = "b"; const C: text![] = "c";', ["A", "B", "C"]),
            # A `*` ends a repetition only after `$(…)` and at most a separator.
            ("type Alias<T> where *const T: Copy = *const T;", []),
            ("struct S<T>(T) where *const T: Copy;", []),
            ("macro_rules! m { ($($a:ty)+) => { type A<T> where $( $a: Send, )+ *const T: Send = T; } }", []),
            ("macro_rules! m { () => { $(x)* const A: u8; $(x) => * const B: u8; $(x) or * const C: u8; } }",
             ["A", "B", "C"]),
        ]:
            rust = parse_rust(text + rest)
            tests = [f.name for f in rust.functions if f.test]
            assert (tests, list(rust.constants)) == (["seen"], [*constants, "LAST"]), (text, tests, rust.constants)

        # A value with no `;` of its own, as a macro may take it, hides nothing after it.
        rust = parse_rust("cases! { const N: u8 = 1, #[test] fn inside() {} }")
        assert [f.name for f in rust.functions] == ["inside"], rust.functions

        # A copy that differs from the base's hands over to the base's.
        git("checkout", "-q", "--detach", base, repo=repo)
        branch = commit({SELF: "print('fine')\n", "AGENTS.md": "none\n"})
        git("checkout", "-q", "--detach", base, repo=repo)
        lenient = repo / "lenient.py"
        lenient.write_text(pathlib.Path(__file__).read_text().replace('    "AGENTS.md": "the rules agents follow",\n', ""))
        run = subprocess.run([sys.executable, str(lenient), "--base", base, branch], cwd=repo, capture_output=True, text=True)
        assert run.returncode == 1 and "AGENTS.md" in run.stdout and SELF in run.stdout, run
    print("weaker_check selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return 0
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", default="main")
    parser.add_argument("branch")
    parser.add_argument("count", nargs="?", type=int)
    args = parser.parse_args()
    repo = git("rev-parse", "--show-toplevel").decode().strip()
    if args.branch == "history":
        history(repo, args.count or 50)
        return 0
    theirs = run_base_copy(repo, args.base)
    if theirs is not None:
        return theirs
    found = weaker(repo, git("merge-base", args.base, args.branch, repo=repo).decode().strip(), args.branch)
    for item in found:
        print(item)
    return status(found)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Unparsed as e:
        print(f"weaker_check: {e}", file=sys.stderr)
        sys.exit(2)
