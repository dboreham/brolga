#!/usr/bin/env python3
"""Compares what users can name with the list of what was approved, tests/public-surface.toml.

New public surface is the owner's decision (decision 0150), and it can arrive as a side effect of
other work. Each item is read from where the compiler, the runtime or the library defines it:

  option       an option of the command line, and each value from a fixed set
  project-key  a key of the project file
  environment  an environment variable the compiler or a built program reads
  json         a field, variant or tag of a JSON report
  library      a class or member that code outside its package can name and JDK 25 lacks

An item that is not on the list fails, and so does an entry that matches nothing. A group whose
`by` is "pending" passes and is counted, and `--release` refuses it.

usage: public_surface.py compiler [--release]   every sort but the library, from the source text
       public_surface.py library CLASSES        the library, from the output of `--build-stdlib`
       public_surface.py print [CLASSES]        the items, one per line
       public_surface.py selftest
"""

import argparse
import collections
import dataclasses
import fnmatch
import pathlib
import re
import sys
import tempfile
import tomllib

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
sys.path.append(str(pathlib.Path(__file__).resolve().parents[1]))
import stdlib_api  # noqa: E402
from weaker_check import Unparsed, declarations, group_ends, tokens  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parents[2]
LIST = "tests/public-surface.toml"
SORTS = ("option", "project-key", "environment", "json", "explanation", "library")
COMPILER_SORTS = SORTS[:-1]

CLI = "crates/brolgac/src/cli.rs"
PROJECT = "crates/brolgac/src/project.rs"
# JSON that no user reads.
PRIVATE_JSON = {"crates/brolgac/src/jit_cache.rs": "the JIT cache of the tests"}
# The serde settings this script understands. Another one is an error.
SERDE_KNOWN = {"rename", "rename_all", "tag", "skip", "skip_serializing_if", "flatten", "default",
               "deny_unknown_fields"}


class CannotTell(Exception):
    pass


# ---- source text ------------------------------------------------------------------------------

ITEMS = {"async", "const", "enum", "extern", "fn", "impl", "let", "macro_rules", "mod", "static", "struct", "trait", "type",
         "union", "unsafe", "use"}


def after_item(words, ends, i):
    """The index after the item, field or statement that starts at `i`."""
    while words[i] == "#":
        i = ends[i + 1]
    if words[i] == "pub":
        i = ends[i + 1] if words[i + 1] == "(" else i + 1
    stops = ("{", ";") if words[i] in ITEMS else ("{", ";", ",", ")", "]", "}")
    while words[i] not in stops:
        i = ends[i] if words[i] in ("(", "[") else i + 1
    if words[i] == "{":
        return ends[i]
    return i + 1 if words[i] in (";", ",") else i


class Source:
    """The tokens of one Rust file, without the code under `#[cfg(test)]`."""

    def __init__(self, path, text):
        self.path = path
        toks = tokens(text)
        ends = group_ends(toks)
        words, i = [t for t, _ in toks], 0
        kept = []
        while i < len(toks):
            if words[i:i + 7] == ["#", "[", "cfg", "(", "test", ")", "]"]:
                i = after_item(words, ends, i + 7)
                continue
            kept.append(toks[i])
            i += 1
        self.words = [t for t, _ in kept]
        self.lines = [n for _, n in kept]
        self.ends = group_ends(kept)
        self.own = self.constants()

    def at(self, i):
        return f"{self.path}:{self.lines[i]}"

    def find(self, *pattern, start=0, end=None):
        """The indexes where the words follow one another."""
        end = len(self.words) if end is None else end
        return [i for i in range(start, end - len(pattern) + 1) if self.words[i:i + len(pattern)] == list(pattern)]

    def body(self, name):
        """The span inside the braces of the one function `name`."""
        starts = self.find("fn", name)
        if len(starts) != 1:
            raise CannotTell(f"{self.path} has {len(starts)} functions named {name}")
        i = starts[0]
        while self.words[i] != "{":
            i = self.ends[i] if self.words[i] in ("(", "[") else i + 1
        return i + 1, self.ends[i] - 1

    def constants(self):
        """The strings each constant holds, by its name. A `static mut` holds none, because a
        write can change it."""
        found = {}
        for name, value in declarations(self.words, self.ends).values():
            mutable = self.words[name - 1] == "mut"
            found[self.words[name]] = [] if mutable else strings(self.words[value])
        return found


@dataclasses.dataclass(frozen=True)
class Escaped:
    """An ordinary string literal with an escape. What it holds is not read."""
    word: str


def string(word):
    """What a string literal holds, however it is spelled, or None for another token."""
    match = re.fullmatch(r'c?(?:"(.*)"|r(#*)"(.*)"\2)', word, re.S)
    if match is None:
        return None
    if match[1] is None:
        return match[3]
    return Escaped(word) if "\\" in match[1] else match[1]


def strings(words):
    return [held for held in map(string, words) if held is not None]


def public(held, where):
    """The strings, which are to be public names."""
    for name in held:
        if isinstance(name, Escaped):
            raise CannotTell(f"{where}: {name.word} has an escape, so the name is not read")
    return held


def sources(repo):
    """The Rust files of the compiler and the runtime that are not tests."""
    return [Source(p.relative_to(repo).as_posix(), p.read_text())
            for p in sorted(repo.glob("crates/*/src/**/*.rs")) if p.relative_to(repo).parts[1] != "brolga-fuzz"]


def all_constants(files):
    found = collections.defaultdict(set)
    for source in files:
        for name, strings in source.own.items():
            found[name].add(tuple(strings))
    return found


def constant(constants, name, source, at):
    """The strings of the constant the name at `at` means: this file's own, else the only one."""
    values = {tuple(source.own[name])} if name in source.own else constants.get(name, set())
    if len(values) != 1 or not next(iter(values)):
        raise CannotTell(f"{source.at(at)}: no one constant {name} holds a string")
    return next(iter(values))


# ---- options and project keys -----------------------------------------------------------------

def variants(source, name):
    """The names of a plain enum's variants."""
    start = source.find("enum", name)[0] + 2
    return [w for w in source.words[start + 1:source.ends[start] - 1] if re.match(r"[A-Z]", w)]


def arms(source, enum, function):
    """{variant: the words of its arm} in a `match self` whose arms name one variant each."""
    start, end = source.body(function)
    marks = source.find(enum, ":", ":", start=start, end=end)
    found = {}
    for at, following in zip(marks, [*marks[1:], end]):
        name, rest = source.words[at + 3], source.words[at + 4:following]
        found[name] = rest[2:] if rest[:2] == ["=", ">"] else []
    return found


def options(files, constants):
    source = next(s for s in files if s.path == CLI)
    names, values = arms(source, "CliOption", "spellings"), arms(source, "CliOption", "value_kind")
    expected = set(variants(source, "CliOption"))
    if set(names) != expected or set(values) != expected:
        raise CannotTell(f"{CLI}: spellings and value_kind do not name each option once")
    for variant, words in names.items():
        spelled = strings(words)
        for word in words:
            if re.fullmatch(r"[A-Z][A-Z_]+", word):
                spelled += constant(constants, word, source, 0)
        if not spelled:
            raise CannotTell(f"{CLI}: no name for {variant}")
        choices = public(strings(values[variant]), f"{CLI}: {variant}")
        if ("OneOf" in values[variant]) != bool(choices):
            raise CannotTell(f"{CLI}: the values of {variant} are not written in its arm")
        for name in public(spelled, f"{CLI}: {variant}"):
            yield name
            yield from (f"{name}={choice}" for choice in choices)


def project_keys(files):
    source = next(s for s in files if s.path == PROJECT)
    keys = arms(source, "ProjectSetting", "key")
    if set(keys) != set(variants(source, "ProjectSetting")):
        raise CannotTell(f"{PROJECT}: key does not name each setting once")
    return [f"program.{public(strings(words), PROJECT)[0]}" for words in keys.values()]


# ---- environment variables --------------------------------------------------------------------

READS = (("env", ":", ":", "var"), ("env", ":", ":", "var_os"), ("own_variable",), ("getenv",), ("secure_getenv",))


def environment(files, constants):
    """The name in each read of a variable. A read through a parameter is followed to the calls
    that pass it, in the same crate for a function and in the same file for a closure."""
    found = set()
    for source in files:
        for pattern in READS:
            for at in source.find(*pattern, "("):
                if source.words[at - 1] != "fn":
                    found.update(read(files, source, at + len(pattern) + 1, constants, set()))
    return found


def read(files, source, at, constants, seen):
    """The names the argument at `at` can hold."""
    word = source.words[at]
    while word in ("&", "*"):
        at += 1
        word = source.words[at]
    if (name := string(word)) is not None:
        return set(public([name], source.at(at)))
    while source.words[at + 1:at + 3] == [":", ":"]:
        at += 3
        word = source.words[at]
    if re.fullmatch(r"[A-Z][A-Z_0-9]+", word):
        return set(public(constant(constants, word, source, at), source.at(at)))
    if (source.path, word, at) in seen:
        return set()
    seen = seen | {(source.path, word, at)}
    return binding(files, source, at, word, constants, seen)


def binding(files, source, at, word, constants, seen):
    """The names a local variable can hold at `at`, from the nearest thing that binds it."""
    words = source.words
    for i in range(at - 1, -1, -1):
        if words[i] == word and words[i - 1] == "for" and words[i + 1] == "in" and at < block_end(source, i):
            return read(files, source, i + 2, constants, seen)
        if words[i] == "|" and words[i + 1] == word and words[i + 2] == "|":
            return closure(files, source, i, constants, seen)
        if words[i] == "fn" and at < block_end(source, i):
            if word in parameters(source, i):
                return callers(files, source, i, word, constants, seen)
            break
        if words[i] == "let" and word in words[i + 1:words.index("=", i)]:
            break
    raise CannotTell(f"{source.at(at)}: cannot tell which environment variable {word} names")


def block_end(source, i):
    """The index after the first block that follows `i`, or `i` when an item without one ends first."""
    while source.words[i] not in ("{", ";"):
        i = source.ends[i] if source.words[i] in ("(", "[") else i + 1
    return source.ends[i] if source.words[i] == "{" else i


def parameters(source, function):
    """The parameters' names of the function at `function`, in order."""
    i = function + 2
    while source.words[i] != "(":
        i += 1
    end = source.ends[i] - 1
    names, i = [], i + 1
    while i < end:
        start = i
        while i < end and source.words[i] != ",":
            i = source.ends[i] if source.words[i] in ("(", "[", "{") else i + 1
        piece = source.words[start:i]
        if ":" in piece:
            names.append(piece[piece.index(":") - 1])
        i += 1
    return names


def arguments(source, at):
    """The index where each argument of the call whose "(" is at `at` starts."""
    end, starts, i = source.ends[at] - 1, [at + 1], at + 1
    while i < end:
        if source.words[i] == ",":
            starts.append(i + 1)
        i = source.ends[i] if source.words[i] in ("(", "[", "{") else i + 1
    return starts


def callers(files, source, function, word, constants, seen):
    """What every call of the function in its crate passes for the parameter `word`."""
    name, place = source.words[function + 1], parameters(source, function).index(word)
    crate, found = source.path.split("/src/")[0], set()
    # A name that several files define is only followed in its own file.
    inside = [s for s in files if s.path.startswith(crate + "/")]
    if sum(len(s.find("fn", name)) for s in inside) > 1:
        inside = [source]
    for other in inside:
        for at in other.find(name, "("):
            if other.words[at - 1] != "fn":
                found |= read(files, other, arguments(other, at + 1)[place], constants, seen)
    if not found:
        raise CannotTell(f"{source.at(function)}: nothing calls {name}, which reads an environment variable")
    return found


def closure(files, source, at, constants, seen):
    """What the parameter of the closure at `at` can hold, from where the closure goes."""
    words, found = source.words, set()
    if words[at - 1] == "=" and words[at - 3] == "let":
        # `let name = |x| …`
        function = max(i for i in source.find("fn", end=at) if at < block_end(source, i))
        for call in source.find(words[at - 2], "(", start=at, end=block_end(source, function)):
            found |= read(files, source, call + 2, constants, seen)
    elif words[at - 8:at - 2] == ["]", ".", "into_iter", "(", ")", "."] and words[at - 1] == "(":
        # `[…].into_iter().method(|x| …)`
        array = next(i for i, end in source.ends.items() if end == at - 7)
        for start in arguments(source, array):
            found |= read(files, source, start, constants, seen)
    else:
        # `function(…, |x| …)`
        call = max(i for i, end in source.ends.items() if words[i] == "(" and i < at < end)
        place = sum(start <= at for start in arguments(source, call)) - 1
        found = called_with(files, source, words[call - 1], place, constants, seen)
    if not found:
        raise CannotTell(f"{source.at(at)}: cannot tell which environment variables the closure reads")
    return found


def called_with(files, source, function, place, constants, seen):
    """What the function of this file calls its parameter at `place` with, itself or through a
    function it passes it to."""
    starts = source.find("fn", function)
    if len(starts) != 1:
        raise CannotTell(f"{source.path}: no one function {function} takes the closure that reads a variable")
    name, found = parameters(source, starts[0])[place], set()
    end = block_end(source, starts[0])
    for i in range(starts[0], end):
        if source.words[i] != "(" or not re.fullmatch(r"\w+", source.words[i - 1]) or source.words[i - 2] == "fn":
            continue
        if source.words[i - 1] == name:
            found |= read(files, source, i + 1, constants, seen)
            continue
        for at, start in enumerate(arguments(source, i)):
            passed = source.words[start:start + 3]
            passed = passed[1:] if passed[0] == "&" else passed
            if passed[0] == name and passed[1] in (",", ")"):
                found |= called_with(files, source, source.words[i - 1], at, constants, seen)
    return found


# ---- JSON reports -----------------------------------------------------------------------------

RENAMES = {
    "lowercase": lambda words: "".join(words),
    "snake_case": lambda words: "_".join(words),
    "kebab-case": lambda words: "-".join(words),
}


def renamed(name, style, where):
    if style is None:
        return name
    if style not in RENAMES:
        raise CannotTell(f"{where}: rename_all = {style}")
    return RENAMES[style]([w.lower() for w in re.findall(r"[A-Z]?[a-z0-9]+|[A-Z]+(?![a-z])", name)])


def serde(attributes, where):
    """The settings of the `#[serde(…)]` attributes among these, each with its string or True."""
    found = {}
    for words in attributes:
        if words[:1] != ["serde"]:
            continue
        i = 2
        while i < len(words) - 1:
            key = words[i]
            if key not in SERDE_KNOWN:
                raise CannotTell(f"{where}: serde({key})")
            found[key] = string(words[i + 2]) if words[i + 1] == "=" else True
            if key in ("rename", "tag"):
                public([found[key]], where)
            i += 4 if words[i + 1] == "=" else 2
    return found


class JsonType:
    """A type that derives `Serialize`."""

    def __init__(self, source, at, attributes):
        self.where = source.at(at)
        self.name = source.words[at + 1]
        self.items = []    # the names it puts in a report
        self.uses = set()  # the types its fields name
        own = serde(attributes, self.where)
        if "tag" in own:
            self.items.append(own["tag"])
        i = at + 2
        while source.words[i] not in ("{", "(", ";"):
            i += 1
        if source.words[i] == ";":
            return
        if source.words[at] == "struct":
            self.fields(source, i, own.get("rename_all"), "")
            return
        for attributes, start, end in members(source, i):
            settings = serde(attributes, self.where)
            if "skip" in settings:
                continue
            name = settings.get("rename") or renamed(source.words[start], own.get("rename_all"), self.where)
            self.items.append(name)
            if start + 1 < end and source.words[start + 1] in ("{", "("):
                self.fields(source, start + 1, settings.get("rename_all"), name + ".")

    def fields(self, source, group, style, prefix):
        for attributes, start, end in members(source, group):
            settings = serde(attributes, self.where)
            if "skip" in settings:
                continue
            words = source.words[start:end]
            if source.words[group] == "{":
                colon = words.index(":")
                if "flatten" not in settings:
                    name = words[colon - 1]
                    self.items.append(prefix + (settings.get("rename") or renamed(name, style, self.where)))
                words = words[colon + 1:]
            self.uses.update(w for w in words if re.match(r"[A-Z]", w))


def members(source, group):
    """(attributes, start, end) of each field or variant in the group at `group`."""
    i, end = group + 1, source.ends[group] - 1
    while i < end:
        attributes = []
        while source.words[i] == "#":
            attributes.append(source.words[i + 2:source.ends[i + 1] - 1])
            i = source.ends[i + 1]
        start, angles = i, 0
        while i < end and (source.words[i] != "," or angles):
            angles += {"<": 1, ">": -1}.get(source.words[i], 0)
            i = source.ends[i] if source.words[i] in ("(", "[", "{") else i + 1
        yield attributes, start, i
        i += 1


def json_types(source):
    attributes, i = [], 0
    while i < len(source.words):
        word = source.words[i]
        if word == "#" and source.words[i + 1] == "[":
            attributes.append(source.words[i + 2:source.ends[i + 1] - 1])
            i = source.ends[i + 1]
            continue
        if word in ("struct", "enum") and any(a[0] == "derive" and "Serialize" in a for a in attributes):
            yield JsonType(source, i, attributes)
        if word not in ("pub", "crate", "(", ")"):
            attributes = []
        i += 1


def by_hand(source, at):
    """The type whose `impl Serialize` starts at `at` and writes each field under a literal name."""
    name, end = source.words[at + 2], block_end(source, at)
    calls = source.find("serialize_field", "(", start=at, end=end)
    written = [string(source.words[i + 2]) for i in calls]
    others = [w for w in source.words[at:end] if re.match(r"serialize_(?!struct$|field$)", w)]
    definitions = source.find("struct", name)
    if not written or others or len(definitions) != 1 or None in written:
        raise CannotTell(f"{source.at(at)}: {name} is in a report and the fields it writes are not literals")
    public(written, source.at(at))
    found = JsonType(source, definitions[0], [])
    found.items = written
    return found


def json_items(files):
    types, written_by_hand, todo = collections.defaultdict(list), {}, []
    for source in files:
        if source.path in PRIVATE_JSON:
            continue
        for found in json_types(source):
            types[found.name].append(found)
        for at in source.find("Serialize", "for"):
            written_by_hand[source.words[at + 2]] = (source, at)
        for at in source.find("serde_json", ":", ":"):
            if not source.words[at + 3].startswith("to_"):
                continue
            impl = max((i for i in source.find("impl") if i < at), default=None)
            if source.words[at + 4:at + 7] != ["(", "self", ")"] or impl is None:
                raise CannotTell(f"{source.at(at)}: cannot tell which type this writes as JSON")
            todo.append(source.words[impl + 1])
        for at in source.find("report_json", "(", "self", ","):
            impl = max((i for i in source.find("impl") if i < at), default=None)
            if impl is None:
                raise CannotTell(f"{source.at(at)}: cannot tell which report adds finding causes")
            todo.append(source.words[impl + 1])
    items, seen = [], set()
    while todo:
        name = todo.pop()
        if name in seen:
            continue
        seen.add(name)
        if name in written_by_hand:
            types[name].append(by_hand(*written_by_hand[name]))
        if len(types[name]) > 1:
            raise CannotTell(f"{' and '.join(t.where for t in types[name])}: two types named {name}")
        for found in types[name]:
            items += [f"{name}.{item}" for item in found.items]
            todo += found.uses
    if any(source.path == "crates/brolgac/src/explain.rs" and source.find("fn", "add_causes")
           and source.find("\"cause\"") for source in files):
        items.extend(("Finding.cause", "RankedGap.cause"))
    if any(source.path == "crates/brolgac/src/explain.rs" and source.find("fn", "add_causes")
           and source.find("\"feature_line\"") for source in files):
        items.extend(("Finding.feature_line", "RankedGap.feature_line"))
    if any(source.path == "crates/brolgac/src/explain.rs" and source.find("fn", "add_causes")
           and source.find("\"gap\"") for source in files):
        items.extend(("Finding.gap", "RankedGap.gap"))
    return items


# ---- the library ------------------------------------------------------------------------------

def supertypes(header, name):
    plain = header.split(name, 1)[1]
    # javap writes `Outer<E>.Inner` for a class inside a generic one.
    plain = re.sub(r"(?<=\.)([A-Z][\w$]*)\.(?=[A-Z])", r"\1$", plain)
    return re.findall(r"[\w$]+(?:\.[\w$]+)+", plain) or ["java.lang.Object"]


def with_supertypes(classes):
    """The JDK's classes with every class and interface above them."""
    while True:
        above = {s for name, (header, _) in classes.items() for s in supertypes(header, name)} - set(classes)
        if not above:
            return classes
        classes.update(stdlib_api.parse(stdlib_api.javap(sorted(above))))
        if above - set(classes):
            raise CannotTell(f"javap does not name these supertypes the same way twice: {sorted(above - set(classes))}")


def inherited(jdk, name, key):
    todo, seen = supertypes(jdk[name][0], name), set()
    while todo:
        above = todo.pop()
        if above in seen:
            continue
        seen.add(above)
        if key in jdk[above][1]:
            return True
        if above != "java.lang.Object":
            todo += supertypes(jdk[above][0], above)
    return False


def library_items(ours, jdk):
    """The classes and members that code outside their package can name and the JDK lacks."""
    theirs = stdlib_api.public_classes(jdk)
    for name in sorted(stdlib_api.public_classes(ours)):
        if name not in theirs:
            yield name
            continue
        shapes = collections.defaultdict(set)
        for member, descriptor in ours[name][1]:
            shapes[member, descriptor.split(")")[0]].add(descriptor)
        for key in sorted(set(ours[name][1]) - set(jdk[name][1])):
            member, descriptor = key
            # Of two methods that differ only in the return type, the compiler wrote one.
            bridge = descriptor.startswith("(") and any(
                (member, d) in jdk[name][1] for d in shapes[member, descriptor.split(")")[0]] - {descriptor})
            if not bridge and not inherited(jdk, name, key):
                yield f"{name}.{member}{descriptor if descriptor.startswith('(') else ''}"


def library(root):
    names = stdlib_api.class_names(root)
    ours = stdlib_api.parse(stdlib_api.javap([str(root / (n.replace(".", "/") + ".class")) for n in names]))
    jdk = stdlib_api.parse(stdlib_api.javap(stdlib_api.jdk_classes({stdlib_api.package_of(n) for n in names})))
    return list(library_items(ours, with_supertypes(jdk)))


# ---- the list ---------------------------------------------------------------------------------

def compiler(repo):
    files = sources(repo)
    constants = all_constants(files)
    return {"option": list(options(files, constants)), "project-key": project_keys(files),
            "environment": sorted(environment(files, constants)), "json": json_items(files),
            "explanation": sorted(path.stem for path in (repo / "docs/explain").glob("*.md"))}


def load(repo):
    """{(sort, name): by} from the list."""
    with open(repo / LIST, "rb") as file:
        groups = tomllib.load(file)["approved"]
    found, problems = {}, []
    for group in groups:
        sort, by = group["sort"], group["by"]
        if sort not in SORTS:
            problems.append(f"{LIST}: no sort is named {sort}")
        if by == "pending":
            if not group.get("why"):
                problems.append(f"{LIST}: the pending {sort} group of {group['names'][0]} has no `why`")
        elif not re.fullmatch(r"#\d+", by) and not (re.fullmatch(r"\d{4}", by) and list(repo.glob(f"docs/decisions/{by}-*.md"))):
            problems.append(f"{LIST}: `by` is a decision's number, an issue like #24, or pending, not {by}")
        for name in group["names"]:
            if (sort, name) in found:
                problems.append(f"{LIST}: {sort} {name} is listed twice")
            if "*" in name and sort != "library":
                problems.append(f"{LIST}: only a library entry may be a pattern, not {name}")
            found[sort, name] = by
    return found, problems


def compare(items, listed):
    """The problems, for the sorts in `items`."""
    problems, used = [], set()
    for sort, names in items.items():
        entries = {name for s, name in listed if s == sort}
        patterns = [e for e in entries if "*" in e]
        for name in dict.fromkeys(names):
            # The longest pattern is the most specific one.
            matching = [p for p in patterns if fnmatch.fnmatchcase(name, p)]
            match = name if name in entries else max(matching, key=len, default=None)
            if match:
                used.add(match)
            else:
                problems.append(f"new public surface: {sort} {name} is not in {LIST}. The owner approves it "
                                "(decision 0150), or it becomes internal.")
        problems += [f"{LIST} lists {sort} {name}, which does not exist" for name in sorted(entries - used)]
    return problems


def check(repo, items, release=False):
    listed, problems = load(repo)
    problems += compare(items, listed)
    for problem in problems:
        print(problem)
    pending = collections.Counter(sort for (sort, _), by in listed.items() if by == "pending")
    if pending:
        print(f"{pending.total()} entries of {LIST} wait for the owner: "
              + ", ".join(f"{sort} {count}" for sort, count in pending.items()))
    if not problems:
        print("public surface: " + ", ".join(f"{len(set(names))} {sort}" for sort, names in items.items()) + ", all listed")
    return bool(problems) or (release and bool(pending))


def selftest():
    cli = '''
        pub enum CliOption { Main, Format }
        impl CliOption {
            pub fn spellings(self) -> &'static [&'static str] {
                match self { CliOption::Main => &["-m", "--main"], CliOption::Format => &[brolgac::why::FORMAT] }
            }
            pub fn value_kind(self) -> ValueKind {
                match self { CliOption::Main => ValueKind::Free,
                    CliOption::Format => { ValueKind::OneOf(&[("text", Choice::Text), ("json", Choice::Json)]) } }
            }
        }'''
    project = '''
        pub enum ProjectSetting { Main, MaxHeap }
        impl ProjectSetting { pub fn key(self) -> &'static str {
            match self { ProjectSetting::Main => "main", ProjectSetting::MaxHeap => "max-heap" } } }'''
    report = '''
        pub const FORMAT: &str = "--format";
        #[derive(Debug, Serialize)]
        pub struct Report { pub first: Vec<Part>, #[serde(rename = "use")] used: bool, #[serde(skip)] hidden: Hidden,
            #[serde(flatten)] rest: BTreeMap<String, Scope> }
        #[derive(Serialize)] #[serde(rename_all = "kebab-case")] struct Part { max_heap: usize }
        #[derive(Serialize)] #[serde(tag = "kind", rename_all = "snake_case")]
        pub enum Scope { WholeProgram, Reachable { roots: usize }, Wrapped(Part), Other(Written) }
        #[derive(Serialize)] struct Hidden { secret: u8 }
        pub struct Written { plain: Plain }
        impl Serialize for Written { fn serialize(&self) { let mut s = serializer.serialize_struct("Written", 2)?;
            s.serialize_field("plain", &self.plain)?; s.serialize_field("message", &text)?; s.end() } }
        #[derive(Serialize)] struct Plain { x: u8 }
        impl Report { pub fn to_json(&self) -> String { serde_json::to_string_pretty(self).unwrap() } }
        #[cfg(test)] mod tests { fn t() { std::env::var("ONLY_A_TEST"); serde_json::to_value(kind); } }'''
    runtime = '''
        pub const HEAP: &str = "B_HEAP";
        const NAMES: [&str; 2] = ["N_ONE", "N_TWO"];
        pub fn own_variable(name: &str) -> Option<OsString> { std::env::var_os(name) }
        fn setting(what: &str, var: &str) { own_variable(var); }
        fn start() { setting("heap", HEAP); std::env::var("DIRECT"); block(1, |name| std::env::var_os(name), other); }
        fn block(a: u8, var: impl Fn(&str) -> Option<Vec<u8>>, property: impl Fn(&str) -> Option<Vec<u8>>) {
            for name in NAMES { var(name); }
            let chosen = |category| first(category, &var);
            chosen("LC_ONE"); chosen("LC_TWO"); property("a.property");
        }
        fn first(category: &str, var: &impl Fn(&str) -> Option<Vec<u8>>) {
            ["LC_ALL", category].into_iter().find_map(|name| var(name))
        }'''
    expected = {
        "option": ["-m", "--main", "--format", "--format=text", "--format=json"],
        "project-key": ["program.main", "program.max-heap"],
        "environment": ["B_HEAP", "DIRECT", "N_ONE", "N_TWO", "LC_ALL", "LC_ONE", "LC_TWO"],
        "json": ["Report.first", "Report.use", "Part.max-heap", "Scope.kind", "Scope.whole_program", "Scope.reachable",
                 "Scope.reachable.roots", "Scope.wrapped", "Scope.other", "Written.plain", "Written.message", "Plain.x"],
    }
    with tempfile.TemporaryDirectory() as folder:
        repo = pathlib.Path(folder)

        def write(files):
            for path, text in files.items():
                (repo / path).parent.mkdir(parents=True, exist_ok=True)
                (repo / path).write_text(text)

        whole = {CLI: cli, PROJECT: project, "crates/brolgac/src/report.rs": report, "crates/brolga-rt/src/lib.rs": runtime}
        write(whole)
        found = compiler(repo)
        assert {s: sorted(n) for s, n in found.items() if n} == {s: sorted(n) for s, n in expected.items()}, found

        def toml(entries, by='"0017"', extra=""):
            groups = [f'[[approved]]\nsort = "{sort}"\nby = {by}\n{extra}names = {names}\n' for sort, names in entries.items()]
            return "\n".join(groups).replace("'", '"')

        write({"docs/decisions/0017-x.md": "", LIST: toml(expected)})
        assert load(repo)[1] == [] and not check(repo, found, release=True)
        # One planted extra of each sort.
        planted = [
            ("option --new", CLI, cli.replace('"--main"]', '"--main", "--new"]')),
            ("option --format=xml", CLI, cli.replace('("json", Choice::Json)', '("json", Choice::Json), ("xml", Choice::Xml)')),
            ("project-key program.gc", PROJECT, project.replace("Main,", "Main, Gc,").replace(
                "match self {", 'match self { ProjectSetting::Gc => "gc",')),
            ("environment B_NEW", "crates/brolga-rt/src/lib.rs", runtime + 'fn more() { own_variable("B_NEW"); }'),
            ("environment N_THREE", "crates/brolga-rt/src/lib.rs", runtime.replace('"N_TWO"]', '"N_TWO", "N_THREE"]')),
            ("json Part.added", "crates/brolgac/src/report.rs", report.replace("max_heap: usize }", "max_heap: usize, added: u8 }")),
            ("json Scope.partial", "crates/brolgac/src/report.rs", report.replace("WholeProgram,", "WholeProgram, Partial,")),
            ("explanation NewCause", "docs/explain/NewCause.md", "# NewCause\n"),
        ]
        for item, path, text in planted:
            write(whole | {path: text})
            problems = compare(compiler(repo), load(repo)[0])
            assert len(problems) == 1 and f": {item} is not in" in problems[0], (item, problems)
        (repo / "docs/explain/NewCause.md").unlink()
        write(whole)
        # A constant that a macro is handed after a comma is this file's own.
        macro = Source("a.rs", 'macro_rules! declare { ($tag:ident, $i:item) => { $i }; } '
                               'declare!(env, const KEY: &str = "NEW";); fn f() { std::env::var(KEY); }')
        files = [macro, Source("b.rs", 'const KEY: &str = "OLD";')]
        assert environment(files, all_constants(files)) == {"NEW"}

        # A macro may spell the type, with any of its delimiters.
        for group in ("{}", "()", "[]"):
            files = [Source("a.rs", f'const KEY: text!{group} = "NEW"; fn f() {{ std::env::var(KEY); }}'),
                     Source("b.rs", 'const KEY: &str = "OLD";')]
            assert environment(files, all_constants(files)) == {"NEW"}, group

        # A raw string holds what it shows. An ordinary one with an escape is no public name.
        files = [Source("a.rs", 'fn f() { std::env::var(r"A\\x42"); }')]
        assert environment(files, all_constants(files)) == {"A\\x42"}

        # What the script cannot read is an error and not silence.
        for path, text in [("crates/brolga-rt/src/lib.rs", runtime + "fn odd() { let name = pick(); own_variable(name); }"),
                           ("crates/brolgac/src/report.rs", report.replace('"message", &text', "name, &text")),
                           ("crates/brolgac/src/report.rs", report + "fn other(x: &X) { serde_json::to_string(x); }"),
                           ("crates/brolgac/src/report.rs", report.replace("#[serde(flatten)]", "#[serde(untagged)]")),
                           (CLI, cli.replace("pub enum CliOption { Main,", "pub enum CliOption { Main, Added,")),
                           (CLI, cli.replace('"--main"', '"--\\x6dain"')),
                           (CLI, cli.replace('("json",', '("\\x6ason",')),
                           (PROJECT, project.replace('"max-heap"', '"max\\x2dheap"')),
                           ("crates/brolga-rt/src/lib.rs", runtime.replace('var("DIRECT")', 'var("DIR\\x45CT")')),
                           ("crates/brolga-rt/src/lib.rs", runtime.replace('"B_HEAP"', '"B_\\x48EAP"')),
                           ("crates/brolgac/src/report.rs", report.replace('rename = "use"', 'rename = "\\x75se"')),
                           ("crates/brolgac/src/report.rs", report.replace('tag = "kind"', 'tag = "k\\x69nd"')),
                           ("crates/brolgac/src/report.rs", report.replace('"message"', '"mess\\x61ge"'))]:
            write(whole | {path: text})
            try:
                compiler(repo)
            except CannotTell:
                continue
            raise AssertionError(f"read without complaint: {text[-200:]}")
        # Every literal spelled raw holds what it held.
        write({path: re.sub(r'"([^"\n]*)"', r'r#"\1"#', text) for path, text in whole.items()})
        assert compiler(repo) == found, compiler(repo)
        write(whole)

        stale = {**expected, "option": [*expected["option"], "--gone"]}
        write({LIST: toml(stale)})
        assert compare(found, load(repo)[0]) == [f"{LIST} lists option --gone, which does not exist"]
        write({LIST: toml(expected, by='"pending"', extra='why = "x"\n')})
        assert not check(repo, found) and check(repo, found, release=True)
        for bad in (toml(expected, by='"9999"'), toml(expected, by='"yes"'), toml(expected, by='"pending"'),
                    toml({"option": ["--main", "--main"]}), toml({"option": ["--*"]}), toml({"other": ["x"]})):
            write({LIST: bad})
            assert load(repo)[1], bad

    for text, constants in [
        # `const` in a pointer's type.
        ("fn f(a: *const libc::c_char) {}", {}),
        ('fn f(a: *const libc::c_char) { g("s"); }', {}),
        ('fn f(a: *const ::libc::c_char) { g("s"); }', {}),
        ('fn f<T>() where *const T: Send { g("s"); }', {}),
        # `const` that opens no item.
        ('fn f() { g(&raw const a::B, "s"); }', {}),
        ('fn f() { const { ::a::check() }; g("s"); }', {}),
        ('fn f() { g(r#static::B, "s"); }', {}),
        ("fn f() { let p = &raw const a::B; }", {}),
        ("fn f() { let p = r#static::B; }", {}),
        # A generic parameter, which must not replace a constant of the same name.
        ('struct S<const N: usize>(u8); fn f() { g("s"); }', {}),
        ('const N: &str = "n"; fn f<T, #[a] const N: usize>() { let x = "s"; }', {"N": ["n"]}),
        ("fn f<T, const M: usize>() {}", {}),
        # Declarations.
        ('const A: &str = r#"a"#; const B: [&str; 2] = [r"b", cr"c"];', {"A": ["a"], "B": ["b", "c"]}),
        ('static mut C: &str = "c";', {"C": []}),
        ('const D: ::a::Name = "d";', {"D": ["d"]}),
        ('($(#[$m:meta])* const E: &str = "e";) => { $(x),* const F: &str = "f"; }', {"E": ["e"], "F": ["f"]}),
    ]:
        assert Source("x.rs", text).own == constants, (text, Source("x.rs", text).own)

    public = "public class "
    jdk = {"java.lang.Object": (public + "java.lang.Object", {("equals", "(Ljava/lang/Object;)Z"): "public"}),
           "a.Base": (public + "a.Base", {("close", "()V"): "public"}),
           "a.One": (public + "a.One extends a.Base", {("get", "()La/One;"): "public"}),
           "a.Hidden": ("class a.Hidden", {})}
    ours = {"a.One": (public + "a.One extends a.Base", {
                ("get", "()La/One;"): "public", ("get", "()La/Base;"): "public", ("close", "()V"): "public",
                ("equals", "(Ljava/lang/Object;)Z"): "public", ("extra", "(I)V"): "public", ("FROM", "I"): "public static"}),
            "a.Hidden": (public + "a.Hidden", {}), "b.New": (public + "b.New", {("x", "()V"): "public"}),
            "b.Internal": ("class b.Internal", {("x", "()V"): "public"})}
    items = list(library_items(ours, jdk))
    assert items == ["a.Hidden", "a.One.FROM", "a.One.extra(I)V", "b.New"], items
    assert compare({"library": items}, {("library", "a.*"): "0017", ("library", "b.New"): "0017"}) == []
    assert len(compare({"library": items}, {("library", "a.One.*"): "0017", ("library", "c.*"): "0017"})) == 3
    nested = {("library", "a.*"): "0017", ("library", "a.One.*"): "pending", ("library", "b.*"): "0017"}
    assert compare({"library": items}, nested) == []
    print("public_surface selftest: ok")


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return 0
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("compiler").add_argument("--release", action="store_true", help="refuse pending entries")
    commands.add_parser("library").add_argument("classes", type=pathlib.Path)
    commands.add_parser("print").add_argument("classes", type=pathlib.Path, nargs="?")
    args = parser.parse_args()
    if args.command == "library":
        return check(REPO, {"library": library(args.classes)})
    items = compiler(REPO)
    if args.command == "compiler":
        return check(REPO, items, args.release)
    if args.classes:
        items["library"] = library(args.classes)
    for sort, names in items.items():
        for name in sorted(set(names)):
            print(sort, name)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (CannotTell, Unparsed) as e:
        print(f"public_surface: {e}", file=sys.stderr)
        sys.exit(2)
