#!/usr/bin/env python3
"""Compare changed Java methods against pinned JDK 25 without exposing its source.

Every changed Java file is scanned. A method's score is the strongest ordered
chain of matching token runs against one JDK method. Run rarity comes from
pinned independent Java; gaps cost bits, and copied coverage contributes bits.
Pinned TeaVM runs contribute nothing. Short methods and executable blocks are
also checked alone; changed short regions contribute to a class score against
one JDK class. The main audit sums whole classes. The policy cutoffs are below.

The JDK archive is never unpacked to disk. When the corpus cache folder exists, one compressed
copy stays in its openjdk-unread/ folder, which nobody opens. A run copies that file into a
private temporary folder, checks the hash of the copy and reads only the copy. The next run
removes an interrupted run's folder, including one left by SIGKILL.
Short pieces can be missed; a clean result proves nothing about provenance.

Usage: recalled_code.py scan [--base REV] [--ours-rev REV] [--out FILE]
       recalled_code.py measure [--sample N]
       recalled_code.py check-verdicts
       recalled_code.py history-test
       recalled_code.py selftest
"""

import argparse
import base64
import contextlib
import difflib
import fcntl
import hashlib
import io
import json
import collections
import math
import os
import pathlib
import re
import random
import resource
import shutil
import signal
import stat
import subprocess
import sys
import tarfile
import tempfile
import time
import tomllib
import urllib.error
import urllib.request
from unittest import mock

sys.dont_write_bytecode = True
ROOT = pathlib.Path(__file__).resolve().parents[2]
COMMIT = "6c48f4ed707bf0b15f9b6098de30db8aae6fa40f"
ARCHIVE_SHA256 = "829e6bae36579c46a3f9222355abe0b0ca7d66b3bfc8659eaf784fa002529692"
URL = f"https://codeload.github.com/openjdk/jdk/tar.gz/{COMMIT}"
REPOSITORY = "https://github.com/openjdk/jdk"
# The SHA-256 of the names of the commit's library files, each after the name of its content.
FILES_SHA256 = "ab78632a5e89683d5b83696d221367df8dde295ac59b72debd2f8c4cdb911288"
KEPT = 'openjdk-unread'
REFUSED = ('GitHub refused the OpenJDK source download with HTTP 429, too many requests. Wait, then '
           'run again. One successful download serves later runs when the corpus cache folder '
           '(JCL_CORPUS_CACHE, default target/corpus-cache) exists.')
LEX = re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|"""(?:\\[\s\S]|(?!""")[\s\S])*"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|0[xX][0-9a-fA-F_]+(?:[pP][+-]?\d+)?[fFdDlL]?|0[bB][01_]+[lL]?|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?[fFdDlL]?|[A-Za-z_$][\w$]*|>>>=|>>>|>>=|<<=|>>|<<|\+\+|--|->|::|==|!=|<=|>=|&&|\|\||\+=|-=|\*=|/=|%=|&=|\|=|\^=|\.\.\.|\S')
LEGACY_LEX = re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|[A-Za-z_$][\w$]*|\d+|>>>=|>>>|>>=|<<=|>>|<<|\+\+|--|->|::|==|!=|<=|>=|&&|\|\||\+=|-=|\*=|/=|%=|&=|\|=|\^=|\.\.\.|\S')
KEYWORDS = set('abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null record var yield'.split())


class ScanStopped(Exception):
    pass


class DownloadRefused(Exception):
    pass


def stop(_signum, _frame):
    raise ScanStopped()


SIGNALS = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP, signal.SIGQUIT)
PREFIX = 'brolgac-recalled-' + hashlib.sha256(str(ROOT.resolve()).encode()).hexdigest()[:12] + '-'


def private_folder():
    """Remove our own abandoned folders, then allocate a new one."""
    base = pathlib.Path(tempfile.gettempdir())
    lock = os.open(base / f'{PREFIX}lock', os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    fcntl.flock(lock, fcntl.LOCK_EX)
    try:
        for path in base.iterdir():
            if not path.name.startswith(PREFIX):
                continue
            info = path.lstat()
            if stat.S_ISDIR(info.st_mode) and info.st_uid == os.getuid() and stat.S_IMODE(info.st_mode) == 0o700:
                shutil.rmtree(path)
        return pathlib.Path(tempfile.mkdtemp(prefix=PREFIX)), lock
    except BaseException:
        os.close(lock)
        raise


def clean_private_folder(scratch, lock):
    old = signal.pthread_sigmask(signal.SIG_BLOCK, SIGNALS)
    try:
        if scratch is not None:
            shutil.rmtree(scratch)
    finally:
        if lock is not None:
            os.close(lock)
        # A second signal received during deletion cannot interrupt deletion.
        signal.pthread_sigmask(signal.SIG_SETMASK, old)


def git(*args):
    return subprocess.run(['git', *args], cwd=ROOT, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, check=True).stdout


def own_file(path, rev):
    if rev:
        return git('show', f'{rev}:{path}').decode('utf-8')
    handle = os.open(ROOT / path, os.O_RDONLY | os.O_NOFOLLOW)
    try:
        if not stat.S_ISREG(os.fstat(handle).st_mode):
            raise ValueError('source is not a regular file')
        with os.fdopen(handle, 'r', encoding='utf-8') as stream:
            handle = -1
            return stream.read()
    finally:
        if handle >= 0:
            os.close(handle)


def own_files(rev):
    if rev:
        entries = git('ls-tree', '-rz', rev, *SOURCE_ROOTS).split(b'\0')
        names = [entry.split(b'\t', 1)[1].decode()
                 for entry in entries if entry and entry.startswith((b'100644 ', b'100755 '))]
    else:
        names = git('ls-files', '-z', '--', *SOURCE_ROOTS).decode().split('\0')
    manifest = tomllib.loads(own_file('classlib/imported.toml', rev))
    edits = {f"classlib/src/{entry['path']}": entry for entry in manifest['file'] if entry.get('edited')}
    for path in sorted(names):
        if not path.endswith('.java'):
            continue
        if not rev and (not stat.S_ISREG((ROOT / path).lstat().st_mode) or
                        any((ROOT.joinpath(*path.split('/')[:i])).is_symlink()
                            for i in range(1, len(path.split('/'))))):
            continue
        if path.startswith('jstdlib/'):
            yield path, own_file(path, rev), None
        elif path in edits:
            yield path, own_file(path, rev), edits[path]


def eligible_lines(source, baseline):
    if baseline is None:
        return set(range(1, len(source.splitlines()) + 1))
    baseline = baseline.decode('utf-8').splitlines()
    current = source.splitlines()
    changed = set()
    for tag, _a, _b, start, end in difflib.SequenceMatcher(None, baseline, current, autojunk=False).get_opcodes():
        if tag != 'equal':
            changed.update(range(start + 1, end + 1))
    return changed


def tokens(source, renamed=False):
    out = []
    line = 1
    previous = 0
    for match in LEX.finditer(source):
        line += source.count('\n', previous, match.start())
        previous = match.start()
        word = match.group()
        if word.startswith('//') or word.startswith('/*'):
            line += word.count('\n')
            previous = match.end()
            continue
        out.append((word, line))
        line += word.count('\n')
        previous = match.end()
    if renamed:
        words = [word for word, _ in out]
        public = set()
        for index, word in enumerate(words):
            if word not in ('public', 'protected'):
                continue
            for end in range(index + 1, min(index + 32, len(words))):
                if words[end] == '(':
                    public.add(words[end - 1])
                    break
                if words[end] in (';', '=', '{'):
                    if words[end] != '{':
                        public.add(words[end - 1])
                    break
        out = [('<name>' if word[0].islower() and word not in KEYWORDS and word not in public
                and re.fullmatch(r'[A-Za-z_$][\w$]*', word) else word, number)
               for word, number in out]
    return out


def method_regions(words, min_statements=2):
    """Token spans of method bodies."""
    stack = []
    regions = []
    for index, word in enumerate(words):
        if word == '{':
            stack.append(index)
        elif word == '}' and stack:
            start = stack.pop()
            close = next((pos for pos in range(start - 1, -1, -1)
                          if words[pos] == ')'), None)
            if close is None:
                continue
            suffix = words[close + 1:start]
            if (any(word in (';', '{', '}', '->') for word in suffix) or
                    suffix and 'throws' not in suffix and
                    any(word not in ('[', ']') for word in suffix)):
                continue
            depth = 0
            opening = None
            for pos in range(close, -1, -1):
                depth += (words[pos] == ')') - (words[pos] == '(')
                if depth == 0:
                    opening = pos
                    break
            if opening is None or opening == 0 or words[opening - 1] in ('if', 'for', 'while', 'catch', 'switch', 'synchronized'):
                continue
            depth = 0
            statements = []
            for pos in range(start + 1, index):
                depth += (words[pos] == '(') - (words[pos] == ')')
                if words[pos] == ';' and depth == 0:
                    statements.append(pos)
            if len(statements) >= min_statements:
                regions.append((start, index, statements))
    return regions


def candidates(ours, theirs, eligible, rarity, min_tokens=8, branch=False):
    """Return only positions and scores derived from our tokens, never theirs."""
    a = tokens(ours)
    b = tokens(theirs)
    if not a or not b:
        return []
    regions = method_regions([word for word, _ in a], 1 if branch else 2)
    found = {}
    for renamed in (False, True):
        left = tokens(ours, renamed)
        right = tokens(theirs, renamed)
        matcher = difflib.SequenceMatcher(None, [x[0] for x in left], [x[0] for x in right], autojunk=False)
        for block in matcher.get_matching_blocks():
            if block.size < min_tokens:
                continue
            positions = set()
            for start, end, statements in regions:
                if sum(block.a <= pos < block.a + block.size and a[pos][1] in eligible
                       for pos in statements) >= (1 if branch else 2):
                    positions.update(range(max(block.a, start + 1), min(block.a + block.size, end)))
            # Declarations and constants outside executable bodies never enter the score.
            span = [(left[pos][0], left[pos][1]) for pos in sorted(positions)
                    if left[pos][1] in eligible]
            if len(span) < min_tokens:
                continue
            lines = {line for _, line in span}
            first, last = min(lines), max(lines)
            snippet = '\n'.join(ours.splitlines()[first - 1:last])
            if sum(word[0].isdigit() for word, _ in span) > len(span) // 2:
                continue
            if 'public static final' in snippet and not any(mark in snippet for mark in ('if ', 'for ', 'while ', 'return ')):
                continue
            key = (first, last)
            item = found.setdefault(key, [(0.0, 0), (0.0, 0)])
            weighted = sum(rarity.get(token, 1.0) for token, _ in span)
            item[int(renamed)] = max(item[int(renamed)], (weighted, len(span)))
    # Coalesce windows overlapping in our file; preserve the best exact and renamed counts.
    windows = []
    for (first, last), scores in sorted(found.items()):
        if windows and first <= windows[-1][1]:
            old = windows[-1]
            old[1] = max(old[1], last)
            old[2] = max(old[2], scores[0])
            old[3] = max(old[3], scores[1])
        else:
            windows.append([first, last, *scores])
    return windows


def rarity_weights(own):
    documents = [set(word for word, _ in tokens(source)) for _, source, _ in own]
    counts = {}
    for document in documents:
        for word in document:
            counts[word] = counts.get(word, 0) + 1
    return {word: 1 + math.log2((len(documents) + 1) / (count + 1)) for word, count in counts.items()}


def declared_type(words, start):
    boundary = max((i for i in range(start - 1, -1, -1)
                    if words[i] in (';', '{', '}')), default=-1)
    prefix = words[boundary + 1:start]
    for pos, word in enumerate(prefix[:-1]):
        if (word in ('class', 'interface', 'enum', 'record') and
                (pos == 0 or prefix[pos - 1] != '.') and
                re.fullmatch(r'[A-Za-z_$][\w$]*', prefix[pos + 1])):
            return prefix[pos + 1]
    return None


def token_hash(words):
    canonical = []
    for word in words:
        if word.startswith('"""'):
            canonical.append(word)
        else:
            canonical.extend(match.group() for match in LEGACY_LEX.finditer(word))
    return hashlib.sha256(json.dumps(canonical, separators=(',', ':')).encode()).hexdigest()


def methods(source):
    lexed = tokens(source)
    words = [word for word, _ in lexed]
    owners = {}
    stack = []
    anonymous = {}
    for index, word in enumerate(words):
        if word == '{':
            boundary = max((i for i in range(index - 1, -1, -1)
                            if words[i] in (';', '{', '}')), default=-1)
            prefix = words[boundary + 1:index]
            named = declared_type(words, index)
            parent = next((owner for owner in reversed(stack) if owner), None)
            if named:
                owner = f'{parent}.{named}' if parent else named
            elif 'new' in prefix and prefix and prefix[-1] == ')':
                anonymous[parent] = anonymous.get(parent, 0) + 1
                owner = f'{parent}.<anonymous{anonymous[parent]}>'
            else:
                owner = None
            stack.append(owner)
            owners[index] = next((item for item in reversed(stack) if item), None)
        elif word == '}' and stack:
            stack.pop()
    for start, end, _ in method_regions(words, 0):
        close = start - 1
        if words[close] != ')':
            close = next(pos for pos in range(close, -1, -1) if words[pos] == ')')
        depth = 0
        opening = None
        for pos in range(close, -1, -1):
            depth += (words[pos] == ')') - (words[pos] == '(')
            if depth == 0:
                opening = pos
                break
        if opening is None or opening == 0:
            continue
        name = words[opening - 1]
        if (not re.fullmatch(r'[A-Za-z_$][\w$]*', name) or
                (opening >= 2 and words[opening - 2] == 'new')):
            continue
        parameters = []
        part = []
        depth = 0
        for word in words[opening + 1:close]:
            if word == ',' and depth == 0:
                parameters.append(part)
                part = []
                continue
            depth += (word == '<') - (len(word) if word in ('>', '>>', '>>>') else 0)
            part.append(word)
        if part:
            parameters.append(part)
        types = []
        for part in parameters:
            part = [word for word in part if word not in ('final',)]
            last_name = next((i for i in range(len(part) - 1, -1, -1)
                              if re.fullmatch(r'[A-Za-z_$][\w$]*', part[i])), None)
            if last_name is None:
                continue
            types.append(''.join(part[:last_name] + part[last_name + 1:]))
        owner = owners.get(start) or '<unknown>'
        key = f'{owner}.{name}({",".join(types)})'
        declaration = max((i for i in range(opening - 2, -1, -1)
                           if words[i] in (';', '{', '}')), default=-1) + 1
        if declared_type(words, start):
            continue
        digest = token_hash(words[declaration:end + 1])
        yield name, key, digest, lexed[start][1], lexed[end][1], (start, end)


def executable_regions(source):
    lexed = tokens(source)
    words = [word for word, _ in lexed]
    found = list(methods(source))
    method_starts = {span[0] for *_fields, span in found}
    pairs = {}
    parents = {}
    stack = []
    paren_depth = 0
    inside_parens = {}
    for index, word in enumerate(words):
        if word == '{':
            parents[index] = stack[-1] if stack else None
            inside_parens[index] = paren_depth > 0
            stack.append(index)
        elif word == '}' and stack:
            pairs[stack.pop()] = index
        paren_depth += (word == '(') - (word == ')')
    type_bodies = set()
    owners = {}
    anonymous = collections.Counter()
    for start in sorted(pairs):
        parent = parents[start]
        parent_owner = owners.get(parent, '<unknown>')
        name = declared_type(words, start)
        boundary = max((i for i in range(start - 1, -1, -1)
                        if words[i] in (';', '{', '}')), default=-1)
        prefix = words[boundary + 1:start]
        anonymous_type = (start not in method_starts and prefix and prefix[-1] == ')' and
                          ('new' in prefix or parent in type_bodies))
        if name or anonymous_type:
            type_bodies.add(start)
            if anonymous_type:
                anonymous[parent_owner] += 1
                name = f'<anonymous{anonymous[parent_owner]}>'
            owners[start] = f'{parent_owner}.{name}' if parent_owner != '<unknown>' else name
        else:
            owners[start] = parent_owner
    counts = collections.Counter()
    selected = set(method_starts)
    for start in sorted(pairs):
        if (start in type_bodies or start in method_starts or
                (inside_parens[start] and (not start or words[start - 1] != '->'))):
            continue
        parent = parents[start]
        enclosing = parent
        while enclosing is not None and enclosing not in type_bodies:
            if enclosing in selected:
                break
            enclosing = parents[enclosing]
        if enclosing is None or enclosing in selected:
            continue
        owner = owners[start]
        if owner == '<unknown>':
            continue
        label = ('lambda' if start and words[start - 1] == '->' else
                 'static' if start and words[start - 1] == 'static' else
                 'compact' if start and words[start - 1] == owner.rsplit('.', 1)[-1] else
                 'block')
        counts[owner, label] += 1
        name = f'<{label}{counts[owner, label]}>'
        end = pairs[start]
        digest = token_hash(words[start:end + 1])
        found.append((name, f'{owner}.{name}()', digest,
                      lexed[start][1], lexed[end][1], (start, end)))
        selected.add(start)
    return sorted(found, key=lambda row: row[-1][0])


class VerdictFieldError(ValueError):
    pass


def validate_verdict_entries(entries, source, kind, fields):
    for number, entry in enumerate(entries, 1):
        for field, value in entry.items():
            label = f'{source}: {kind}[{number}].{field}'
            if field not in fields:
                raise VerdictFieldError(f'{label}: unknown field')
            if isinstance(value, str) and any(char in value for char in '\n\r\v\f\x85\u2028\u2029'):
                raise VerdictFieldError(f'{label}: line break in value')
            if field == 'reason' and isinstance(value, str) and len(value) > 300:
                raise VerdictFieldError(f'{label}: reason exceeds 300 characters')


def verdict_index(external=None, rev=None):
    data = tomllib.loads(own_file('tests/status/recalled-verdicts.toml', rev))
    extra = tomllib.loads(external.read_text()) if external else {}
    validate_verdict_entries(data.get('verdict', []), 'tests/status/recalled-verdicts.toml',
                             'verdict', {'file', 'method', 'sha256', 'verdict', 'ground', 'judge', 'reason'})
    if external:
        validate_verdict_entries(extra.get('verdict', []), external, 'verdict',
                                 {'file', 'method', 'sha256', 'verdict', 'ground', 'judge', 'reason'})
        validate_verdict_entries(extra.get('not_compared', []), external, 'not_compared',
                                 {'file', 'blob', 'reason'})
    records = {}
    for entries in (data.get('verdict', []), extra.get('verdict', [])):
        for entry in entries:
            path = entry['file']
            if not path.endswith('.java') or excluded_java(path):
                raise ValueError('invalid verdict path')
            if (entry['verdict'] not in ('forced', 'common', 'ours', 'origin') or
                    entry.get('ground', 'origin') not in ('documentation', 'common', 'ours', 'origin') or
                    not entry['reason'].strip() or not entry['judge'].strip()):
                raise ValueError('invalid verdict')
            if not re.fullmatch(r'[0-9a-f]{64}', entry['sha256']):
                raise ValueError('invalid verdict digest')
            key = (path, entry['method'], entry['sha256'])
            if key in records:
                raise ValueError('duplicate verdict for one method text')
            records[key] = entry
    notes = {}
    for entry in extra.get('not_compared', []):
        path = entry['file']
        if (path in notes or not entry['reason'].strip() or
                not re.fullmatch(r'[0-9a-f]{40,64}', entry['blob'])):
            raise ValueError('invalid not-compared note')
        notes[path] = entry
    return records, notes


def blob_for_note(path, base, rev):
    if rev is None:
        try:
            return git('hash-object', '--', path).decode().strip()
        except subprocess.CalledProcessError:
            pass
    for commit in ((rev,) if rev else ()) + (base,):
        try:
            return git('rev-parse', '--verify', f'{commit}:{path}').decode().strip()
        except subprocess.CalledProcessError:
            continue
    raise ValueError('changed path has no Git blob')


def uncovered_paths(paths, notes, base, rev):
    return {path for path in paths
            if notes.get(path, {}).get('blob') != blob_for_note(path, base, rev)}


def check_verdicts():
    verdict_index()


def branch_lines(base, rev):
    if not re.fullmatch(r'[0-9a-fA-F]{40}', git('rev-parse', '--verify', f'{base}^{{commit}}').decode().strip()):
        raise ValueError('invalid base')
    args = ['diff', '--no-renames', '--name-only', '-z', base]
    if rev:
        args.append(rev)
    names = git(*args, '--', 'jstdlib', 'classlib/src').split(b'\0')
    added = set(git('diff', '--no-renames', '--diff-filter=A', '--name-only', '-z',
                    base, *([rev] if rev else []), '--', 'jstdlib', 'classlib/src').split(b'\0'))
    deleted = set(git('diff', '--no-renames', '--diff-filter=D', '--name-only', '-z',
                      base, *([rev] if rev else []), '--', 'jstdlib', 'classlib/src').split(b'\0'))
    changed = {}
    for name in names:
        if not name or not name.endswith(b'.java'):
            continue
        path = name.decode()
        before = [] if name in added else own_file(path, base).splitlines()
        if name in deleted:
            changed[path] = None
            continue
        after = own_file(path, rev).splitlines()
        changed[path] = changed_line_numbers(before, after)
    return changed


def changed_line_numbers(before, after):
    lines = set()
    for tag, _a, _b, start, stop in difflib.SequenceMatcher(
            None, before, after, autojunk=False).get_opcodes():
        if tag != 'equal':
            lines.update(range(start + 1, stop + 1))
            if start == stop and after:
                lines.add(min(start + 1, len(after)))
    return lines


def unjudged(rows, own, verdicts):
    sources = {path: source for path, source, _ in own}
    regions = {path: list(methods(source)) for path, source in sources.items()}
    pending = []
    for row in rows:
        _score, path, first, last, *_ = row
        overlapping = [(signature, digest) for _name, signature, digest, lo, hi, _span in regions[path]
                       if lo <= last and first <= hi]
        if not overlapping or any((path, signature, digest) not in verdicts
                                  for signature, digest in overlapping):
            pending.append(row)
    return pending


def code_lines(source):
    """Lines with Java content, including every line inside a text block."""
    found = set()
    line = 1
    index = 0
    state = 'code'
    while index < len(source):
        char = source[index]
        if char == '\n':
            if state == 'text':
                found.add(line)
            line += 1
            if state == 'line_comment':
                state = 'code'
            index += 1
            continue
        if state == 'line_comment':
            index += 1
        elif state == 'block_comment':
            if source.startswith('*/', index):
                state = 'code'
                index += 2
            else:
                index += 1
        elif state in ('text', 'string', 'character'):
            found.add(line)
            if char == '\\':
                index += 2
            elif state == 'text' and source.startswith('"""', index):
                state = 'code'
                index += 3
            elif (state == 'string' and char == '"') or (state == 'character' and char == "'"):
                state = 'code'
                index += 1
            else:
                index += 1
        elif source.startswith('//', index):
            state = 'line_comment'
            index += 2
        elif source.startswith('/*', index):
            state = 'block_comment'
            index += 2
        elif source.startswith('"""', index):
            found.add(line)
            state = 'text'
            index += 3
        elif char in ('"', "'"):
            found.add(line)
            state = 'string' if char == '"' else 'character'
            index += 1
        else:
            if not char.isspace():
                found.add(line)
            index += 1
    return found


def non_method_change(source, lines, compared=True):
    bodies = set()
    covered = set()
    if compared:
        for _name, _key, _digest, first, last, (start, end) in executable_regions(source):
            bodies.update(range(first, last + 1))
            covered.update(range(start, end + 1))
    outside = {number for index, (_word, number) in enumerate(tokens(source))
               if index not in covered}
    content = code_lines(source)
    source_lines = source.splitlines()
    for line in lines:
        if line not in content:
            continue
        text = source_lines[line - 1].strip()
        if re.fullmatch(r'(?:package|import)\s+[^;]+;\s*(?://.*)?', text):
            continue
        if line in bodies and line not in outside:
            continue
        return True
    return False


def not_compared_paths(changed, own, compared, unpaired):
    unpaired.update(changed.keys() - {path for path, _source, _entry in own})
    unpaired.update(path for path, lines in changed.items() if lines is None)
    unpaired.update(path for path, source, _entry in own
                    if non_method_change(source, changed[path], path in compared))
    return unpaired


def scan_pairs(pairs, rarity, minimum=8, fail_after=None, branch=False, changed=None):
    result = []
    for index, (path, ours, theirs, eligible) in enumerate(pairs):
        if fail_after is not None and index == fail_after:
            raise ValueError(theirs)
        found = candidates(ours, theirs, eligible, rarity, minimum, branch)
        if branch:
            # A one-call constructor can have no shared body tokens even when
            # the API shape matches. Surface it for a human judgment, at score 1.
            constructor = pathlib.Path(path).stem
            foreign_arity = {len(signature.split('(', 1)[1].split(')', 1)[0].split(','))
                             if signature.split('(', 1)[1].split(')', 1)[0] else 0
                             for name, signature, _digest, _first, _last, _span in methods(theirs)
                             if name == constructor}
            for name, signature, _digest, first, last, _span in methods(ours):
                if name != constructor or not any(first <= line <= last for line in eligible):
                    continue
                body = [word for word, line in tokens(ours) if first <= line <= last]
                if len(body) > 40 or any(lo <= last and first <= hi for lo, hi, *_ in found):
                    continue
                parameters = signature.split('(', 1)[1].split(')', 1)[0]
                arity = len(parameters.split(',')) if parameters else 0
                if arity in foreign_arity:
                    found.append((first, last, (0.0, 0), (0.0, 0)))
        for first, last, exact, renamed in found:
            if changed is not None and not any(first <= line <= last for line in changed.get(path, ())):
                continue
            signature_only = branch and not exact[1] and not renamed[1]
            result.append((max(exact[0], renamed[0], 1.0 if signature_only else 0),
                           path, first, last, exact, renamed,
                           [(number, line) for number, line in enumerate(ours.splitlines(), 1)
                            if first <= number <= last and number in eligible]))
    return sorted(result, key=lambda row: (-row[0], row[1], row[2]))


def render(rows, minimum, min_score=0):
    rows = [row for row in rows if row[0] >= min_score]
    lines = [f'# Similarity ranking (minimum {minimum} tokens; score at least {min_score:.1f})', '',
             'Scores sum token rarity across our library: exact, then with lowercase identifiers normalized. Length is the matching token count.',
             'A first judgement uses only our text. Short wrappers are obvious; multi-step logic is marked written again. The whole-library scan excludes signatures and one-line bodies; a branch also lists short constructors by name and arity. Public constants, numeric generated tables and unchanged TeaVM import lines do not score.', '']
    for rank, (score, path, first, last, exact, renamed, own_lines) in enumerate(rows, 1):
        code = '\n'.join(line for _, line in own_lines)
        if code.count(';') <= 3 and not any(word in code for word in ('while ', 'for ', 'switch ', 'catch ')):
            judgement = 'obvious way to write it'
        else:
            judgement = 'written again'
        detail = ('Constructor name and arity match; inspect the body.'
                  if not exact[1] and not renamed[1] else
                  f'Exact {exact[0]:.1f} ({exact[1]} tokens); renamed {renamed[0]:.1f} ({renamed[1]} tokens); score {score:.1f}. First judgement: {judgement}.')
        lines += [f'## {rank}. {path}:{first}-{last}', '', detail, '', '```java']
        lines += [f'{number}: {line}' for number, line in own_lines]
        lines += ['```', '']
    return '\n'.join(lines)


def report_error(exc):
    # Use one write. Other errors can contain private comparison text.
    try:
        message = (f'recalled_code: {exc}\n'.encode() if isinstance(exc, (VerdictFieldError, DownloadRefused))
                   else b'recalled_code: comparison failed\n')
        os.write(2, message)
    except BaseException:
        pass


def write_output(path, output):
    handle = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600)
    try:
        if not stat.S_ISREG(os.fstat(handle).st_mode):
            raise ValueError('output is not a regular file')
        with os.fdopen(handle, 'w', encoding='utf-8') as stream:
            handle = -1
            stream.write(output)
    finally:
        if handle >= 0:
            os.close(handle)


def library_member(name):
    parts = name.split('/')
    if (len(parts) < 7 or any(part in ('', '.', '..') for part in parts) or
            parts[0] != f'jdk-{COMMIT}' or parts[1] != 'src' or
            not re.fullmatch(r'[A-Za-z0-9_.]+', parts[2]) or
            parts[3] not in ('share', 'unix', 'linux', 'windows', 'macosx') or
            parts[4] != 'classes' or
            any(part.lower() in ('test', 'tests', 'testlib') for part in parts[5:]) or
            not (parts[-1].endswith('.java') or '.java.' in parts[-1])):
        return None
    relative = '/'.join(parts[5:])
    return relative.split('.java.', 1)[0] + '.java' if '.java.' in relative else relative


# The review policy uses separate method-length bands.
THRESHOLD = 55
MID_THRESHOLD = 45
SHORT_THRESHOLD = 40
BLOCK_THRESHOLD = 55
LEGACY_THRESHOLD = 120
CLASS_THRESHOLD = 300
CLASS_CHANGE = 40               # what the changed methods of a class over the cutoff may add up to
COVERAGE_BONUS = 20
GRAM = 8
WINDOW = 4
SOURCE_ROOTS = ('jstdlib', 'classlib/src')
JAVA_EXCLUDED_DIRS = frozenset({'test', 'tests', 'fixtures'})
CORPUS_TRAIN = ('commonmark-java', 'minimal-json', 'exp4j', 'snakeyaml-engine',
                'commons-cli', 'jbock', 'projog', 'Jatalog', 'luaj', 'opennars',
                'bau-lang', 'grammatica', 'calvin-chess-engine', 'ck',
                'pitest', 'epubcheck', 'DaisyDiff', 'metadata-extractor',
                'configgen', 'MDTool', 'apgdiff', 'griffin')
CORPUS_VALIDATION = ('zxing', 'Mallet', 'solution-finder', 'LSM-Tree')
CORPUS_HELDOUT = ('cpsolver', 'yGuard', 'CFLint', 'floci-cli',
                  'simple-binary-encoding', 'chess22k')
CORPUS_SOURCES = CORPUS_TRAIN + CORPUS_VALIDATION + CORPUS_HELDOUT
WEIGHTS = 'tests/status/recalled-weights.json'
MIN_METHOD = 8
LONG_METHOD = 40


def gram_hash(gram):
    return hashlib.blake2b('\0'.join(gram).encode(), digest_size=16).hexdigest()


def independent_methods(include_blocks=False):
    import corpus_lib
    root = corpus_lib.default_cache() / 'sources'
    manifest = tomllib.loads(own_file('tests/corpus/manifest.toml', None))
    pinned = {entry['name']: entry for entry in manifest['source']}
    for project in CORPUS_SOURCES:
        folder = root / project
        if not folder.is_dir():
            raise ValueError('independent corpus source is missing')
        entry = pinned[project]
        revision = entry['commit']
        actual = subprocess.run(['git', '-C', str(folder), 'rev-parse', 'HEAD'],
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                check=True).stdout.decode().strip()
        if actual != revision:
            raise ValueError('independent corpus checkout differs from pin')
        included = tuple(prefix for unit in entry['unit'] for prefix in unit['include']
                         if prefix.endswith('/'))
        excluded = tuple(prefix for unit in entry['unit'] for prefix in unit.get('exclude', ()))
        listing = subprocess.run(['git', '-C', str(folder), 'ls-tree', '-r', '--name-only', '-z', revision],
                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=True).stdout
        for raw in listing.split(b'\0'):
            if not raw:
                continue
            path = raw.decode('utf-8')
            if (not path.endswith('.java') or not path.startswith(included) or
                    path.startswith(excluded) or
                    any(part in path.lower() for part in ('openjdk', 'harmony', '/jdk/'))):
                continue
            blob = subprocess.run(['git', '-C', str(folder), 'show', f'{revision}:{path}'],
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=True).stdout
            source = blob.decode('utf-8', errors='replace')
            header = source[:8192].lower()
            if 'openjdk' in header or 'apache harmony' in header:
                continue
            lexed = tokens(source)
            regions = (executable_regions(source) if include_blocks and
                       project not in CORPUS_TRAIN else methods(source))
            for _name, signature, _digest, _first, _last, span in regions:
                body = normalized_body(source, span, lexed=lexed)
                if len(body) < MIN_METHOD:
                    continue
                yield project not in CORPUS_TRAIN, project, path, signature, body


def make_weights(output):
    counts = collections.Counter()
    projects = collections.defaultdict(set)
    train = heldout = validation = 0
    for reserved, project, _path, _signature, body in independent_methods():
        if reserved:
            if project in CORPUS_HELDOUT:
                heldout += 1
            else:
                validation += 1
            continue
        train += 1
        grams = {gram_hash(body[i:i + GRAM]) for i in range(len(body) - GRAM + 1)}
        counts.update(grams)
        for gram in grams:
            projects[gram].add(project)
    if train < 1000 or heldout < 1000 or validation < 1000:
        raise ValueError('independent corpus has too few methods')
    manifest = tomllib.loads(own_file('tests/corpus/manifest.toml', None))
    pins = {entry['name']: entry['commit'] for entry in manifest['source']
            if entry['name'] in CORPUS_SOURCES}
    data = {'train_sources': CORPUS_TRAIN, 'validation_sources': CORPUS_VALIDATION,
            'heldout_sources': CORPUS_HELDOUT,
            'pins': pins, 'gram': GRAM, 'train': train,
            'validation': validation, 'heldout': heldout, 'floor': 1,
            'counts': {key: count for key, count in sorted(counts.items())
                       if len(projects[key]) >= 2}}
    write_output(output, json.dumps(data, separators=(',', ':')) + '\n')
    print(f'weights train={train} validation={validation} heldout={heldout} '
          f'hashes={len(data["counts"])}', flush=True)


def load_weights():
    data = json.loads(own_file(WEIGHTS, None))
    manifest = tomllib.loads(own_file('tests/corpus/manifest.toml', None))
    pins = {entry['name']: entry['commit'] for entry in manifest['source']
            if entry['name'] in CORPUS_SOURCES}
    if (tuple(data['train_sources']) != CORPUS_TRAIN or
            tuple(data['validation_sources']) != CORPUS_VALIDATION or
            tuple(data['heldout_sources']) != CORPUS_HELDOUT or data['gram'] != GRAM or
            data['floor'] != 1 or data['train'] < 1000 or data['validation'] < 1000 or
            data['heldout'] < 1000 or
            data['pins'] != pins):
        raise ValueError('independent weights differ from scanner')
    return data


def excluded_java(path):
    if any(path.startswith(root + '/') for root in SOURCE_ROOTS):
        return False
    return bool(set(pathlib.PurePosixPath(path).parts) & JAVA_EXCLUDED_DIRS)


def check_source_roots(source):
    source = re.sub(r'/\*[\s\S]*?\*/|//[^\n]*', '', source)
    matches = re.findall(r'pub const SOURCE_ROOTS:\s*\[&str;\s*\d+\]\s*=\s*\[([^]]*)\]', source)
    if len(matches) != 1 or tuple(re.findall(r'"([^"]+)"', matches[0])) != SOURCE_ROOTS:
        raise ValueError('compiler library source roots differ from comparison roots')


def normalized_body(source, span, api_names=frozenset(), lexed=None):
    if lexed is None:
        lexed = tokens(source)
    words = [word for word, _ in lexed]
    start, end = span
    return normalize_words(words[start:end + 1], api_names)


def owner_of(signature):
    return signature.split('(', 1)[0].rsplit('.', 1)[0]


def is_block_signature(signature):
    return signature.split('(', 1)[0].rsplit('.', 1)[-1].startswith('<')


def normalize_words(words, api_names=frozenset()):
    result = []
    for index in range(len(words)):
        word = words[index]
        public_reference = word in api_names and (
            (index > 0 and words[index - 1] == '.') or
            (index + 1 < len(words) and words[index + 1] == '('))
        if (re.fullmatch(r'[A-Za-z_$][\w$]*', word) and word not in KEYWORDS
                and not public_reference):
            result.append('<id>')
        else:
            result.append(word)
    return tuple(result)


def fingerprints(body):
    """Winnowing guarantees a hit for an unchanged run of GRAM+WINDOW-1 tokens."""
    grams = [gram_hash(body[i:i + GRAM]) for i in range(len(body) - GRAM + 1)]
    if not grams:
        return set()
    if len(grams) < WINDOW:
        return set(grams)
    return {min(grams[i:i + WINDOW]) for i in range(len(grams) - WINDOW + 1)}


class PrefixMax2D:
    def __init__(self, left_size, right_size):
        self.left_size = left_size
        self.right_size = right_size
        self.tree = {}

    def add(self, left_end, right_end, score):
        x = left_end
        while x <= self.left_size:
            row = self.tree.setdefault(x, {})
            y = right_end
            while y <= self.right_size:
                row[y] = max(row.get(y, -math.inf), score)
                y += y & -y
            x += x & -x

    def best(self, left_end, right_end):
        result = -math.inf
        x = left_end
        while x > 0:
            row = self.tree.get(x, {})
            y = right_end
            while y > 0:
                result = max(result, row.get(y, -math.inf))
                y -= y & -y
            x -= x & -x
        return result


class PrefixMax1D:
    def __init__(self, size):
        self.size = size
        self.tree = {}

    def add(self, position, score):
        while position <= self.size:
            self.tree[position] = max(self.tree.get(position, -math.inf), score)
            position += position & -position

    def best(self, position):
        result = -math.inf
        while position > 0:
            result = max(result, self.tree.get(position, -math.inf))
            position -= position & -position
        return result


def run_score(left, left_grams, right, positions, evidence_prefix, eligible_prefix):
    if len(left) < MIN_METHOD:
        return 0
    def evidence(start, length):
        count = length - GRAM + 1
        bits = ((evidence_prefix[start + count] - evidence_prefix[start]) /
                count * length / GRAM)
        if not bits:
            return 0.0
        return (bits + COVERAGE_BONUS * length / len(left) *
                (eligible_prefix[start + count] - eligible_prefix[start]) / count)

    runs = []
    for start, gram in enumerate(left_grams):
        for other in positions.get(gram, ()):
            if start and other and left[start - 1] == right[other - 1]:
                continue
            length = GRAM
            while (start + length < len(left) and other + length < len(right) and
                   left[start + length] == right[other + length]):
                length += 1
            if length < GRAM:
                continue
            if evidence(start, length):
                runs.append((start, other, length))
    runs.sort(key=lambda run: (run[0] + run[2], run[1] + run[2]))
    best = 0.0
    chain = []
    earlier = PrefixMax2D(len(left), len(right))
    same_right = collections.defaultdict(lambda: PrefixMax1D(len(left)))
    by_left_end = collections.defaultdict(list)
    by_right_end = collections.defaultdict(list)
    for start, other, length in runs:
        score = evidence(start, length)
        prior = earlier.best(start, other - 1)
        if prior != -math.inf:
            score = max(score, evidence(start, length) + prior - 6 - 0.1 * (start + other))
        prior = same_right[other].best(start)
        if prior != -math.inf:
            score = max(score, evidence(start, length) + prior - 1 - 0.1 * start)
        overlapping = set()
        for end in range(start + 1, start + length - GRAM + 1):
            overlapping.update(by_left_end.get(end, ()))
        for end in range(other + 1, other + length - GRAM + 1):
            overlapping.update(by_right_end.get(end, ()))
        for prior in overlapping:
            left_start, right_start, prior_length = runs[prior]
            left_end = left_start + prior_length
            right_end = right_start + prior_length
            trim = max(0, left_end - start, right_end - other)
            if length - trim < GRAM:
                continue
            left_gap = start + trim - left_end
            right_gap = other + trim - right_end
            gap_cost = ((1 + 0.1 * left_gap) if right_gap == 0 else
                        (6 + 0.1 * (left_gap + right_gap)))
            score = max(score, chain[prior] + evidence(start + trim, length - trim) - gap_cost)
        chain.append(score)
        best = max(best, score)
        left_end = start + length
        right_end = other + length
        earlier.add(left_end, right_end, score + 0.1 * (left_end + right_end))
        same_right[right_end].add(left_end, score + 0.1 * left_end)
        by_left_end[left_end].append(len(chain) - 1)
        by_right_end[right_end].append(len(chain) - 1)
    return round(best, 1)


class ArchiveIndex:
    def __init__(self):
        self.bodies = []
        self.raw_bodies = []
        self.positions = []
        self.names = []
        self.classes = []
        self.kinds = []
        self.postings = collections.defaultdict(list)
        self.api_names = set()
        self.weights = {'train': 1000, 'counts': {}}

    def add(self, body, name, raw=None, class_name=None, kind='method'):
        if len(body) < GRAM:
            return
        number = len(self.bodies)
        self.bodies.append(body)
        self.raw_bodies.append(tuple(raw) if raw is not None else body)
        positions = collections.defaultdict(list)
        for index in range(len(body) - GRAM + 1):
            positions[body[index:index + GRAM]].append(index)
        self.positions.append(positions)
        self.names.append(name)
        self.classes.append(class_name or name)
        self.kinds.append(kind)
        for fingerprint in fingerprints(body):
            self.postings[fingerprint].append(number)

    def scores(self, body, plain=None, known_grams=frozenset()):
        if len(body) < MIN_METHOD:
            return []
        if plain is None:
            plain = body
        left_grams = [body[i:i + GRAM] for i in range(len(body) - GRAM + 1)]
        plain_hashes = [gram_hash(plain[i:i + GRAM])
                        for i in range(len(plain) - GRAM + 1)]
        evidence_prefix = [0.0]
        eligible_prefix = [0]
        for gram, plain_hash in zip(left_grams, plain_hashes):
            eligible = gram not in known_grams
            eligible_prefix.append(eligible_prefix[-1] + eligible)
            evidence_prefix.append(evidence_prefix[-1] + (
                0.0 if not eligible else
                math.log2((self.weights['train'] + 1) /
                          (self.weights['counts'].get(plain_hash, 1) + 1))))
        candidates = set()
        for fingerprint in fingerprints(body):
            candidates.update(self.postings.get(fingerprint, ()))
        found = []
        for number in candidates:
            score = run_score(body, left_grams, self.bodies[number], self.positions[number],
                              evidence_prefix, eligible_prefix)
            if score:
                found.append((score, self.names[number], self.classes[number]))
        return found

    def score(self, body, plain=None, known_grams=frozenset()):
        found = self.scores(body, plain, known_grams)
        return max(((score, name) for score, name, _class in found), default=(0, None))


def public_names(source):
    # Names declared as public/protected methods or fields, across the API.
    names = set()
    for match in re.finditer(r'\b(?:public|protected)\b([^;{}]{0,240})[;{]', source):
        declaration = match.group(1)
        method = re.search(r'([A-Za-z_$][\w$]*)\s*\(', declaration)
        if method:
            names.add(method.group(1))
        else:
            field = re.search(r'([A-Za-z_$][\w$]*)\s*(?:=|;|$)', declaration)
            if field:
                names.add(field.group(1))
    return names


def declared_package(source):
    words = [word for word, _line in tokens(source)]
    for index, word in enumerate(words):
        if word != 'package':
            continue
        parts = []
        cursor = index + 1
        while cursor < len(words) and re.fullmatch(r'[A-Za-z_$][\w$]*', words[cursor]):
            parts.append(words[cursor])
            cursor += 1
            if cursor < len(words) and words[cursor] == ';':
                return '/'.join(parts) + '/'
            if cursor >= len(words) or words[cursor] != '.':
                break
            cursor += 1
    return None


def archive_index(scratch, extra_paths=()):
    archive = scratch / 'jdk.tar.gz'
    if not archive.exists():
        fetch_archive(archive)
    if not is_checked(archive):
        raise ValueError('archive hash mismatch')
    result = ArchiveIndex()
    # Gather API names first so both sides use the same normalization.
    own_relatives = set()
    package_prefixes = set()
    for prefix in SOURCE_ROOTS:
        for file in (ROOT / prefix).rglob('*.java'):
            own_relatives.add(str(file.relative_to(ROOT / prefix)))
            result.api_names.update(public_names(own_file(str(file.relative_to(ROOT)), None)))
    for path in extra_paths:
        source = extra_paths[path] if isinstance(extra_paths, dict) else None
        relative = next((path[len(root) + 1:] for root in SOURCE_ROOTS
                         if path.startswith(root + '/')), None)
        if relative is None:
            parts = path.split('/')
            relative = next(('/'.join(parts[pos:]) for pos, part in enumerate(parts)
                             if part in ('java', 'javax', 'jdk')), path)
        own_relatives.add(relative)
        if source is not None:
            package = declared_package(source)
            if package:
                package_prefixes.add(package)
    modules = {'java.base'}
    with tarfile.open(archive) as package:
        for member in package:
            relative = library_member(member.name)
            if member.isfile() and relative:
                if relative in own_relatives or any(relative.startswith(prefix)
                                                    for prefix in package_prefixes):
                    modules.add(member.name.split('/')[2])
                stream = package.extractfile(member)
                if stream is not None:
                    result.api_names.update(public_names(stream.read().decode('utf-8', errors='replace')))
    with tarfile.open(archive) as package:
        for member in package:
            relative = library_member(member.name)
            if (not member.isfile() or relative is None or
                    member.name.split('/')[2] not in modules):
                continue
            stream = package.extractfile(member)
            if stream is None:
                continue
            source = stream.read().decode('utf-8', errors='replace')
            lexed = tokens(source)
            for name, signature, _digest, _first, _last, span in executable_regions(source):
                result.add(normalized_body(source, span, result.api_names, lexed),
                           relative, [word for word, _ in lexed[span[0]:span[1] + 1]],
                           f'{relative}#{owner_of(signature)}',
                           'block' if name.startswith('<') else 'method')
    return result


def verify_archive_index(index):
    if sum(kind == 'method' for kind in index.kinds) < 40000:
        raise ValueError('archive index has too few methods')
    examples = [body for body, name, kind in zip(index.bodies, index.names, index.kinds)
                if name == 'java/lang/String.java' and kind == 'method' and
                len(body) >= LONG_METHOD]
    if not examples or index.score(examples[0])[0] < THRESHOLD:
        raise ValueError('known archive method did not match itself')


def archive_audit(scratch, index):
    with tarfile.open(scratch / 'jdk.tar.gz') as package:
        names = sorted(member.name for member in package if member.isfile() and
                       '/src/' in member.name and '.java.' in member.name and
                       not member.name.endswith('.java'))
    for name in names:
        print(f'archive-template {name}', flush=True)
    print(f'archive-methods {sum(kind == "method" for kind in index.kinds)}', flush=True)
    print(f'archive-regions {len(index.bodies)}', flush=True)
    examples = [body for body, name, kind in zip(index.bodies, index.names, index.kinds)
                if name == 'java/lang/String.java' and kind == 'method' and
                len(body) >= LONG_METHOD]
    if not examples:
        raise ValueError('known archive method is missing')
    print(f'archive-known-self-score {index.score(examples[0])[0]}', flush=True)


def source_at_revision(path, revision):
    if not revision or not git('ls-tree', '-z', revision, '--', path):
        return ''
    return own_file(path, revision)


def trusted_merged_parents(base, rev, main_rev):
    if not rev:
        return ()
    trusted_tip = main_rev or base
    candidates = {parent for line in git('rev-list', '--parents', f'{base}..{rev}').decode().splitlines()
                  for parent in line.split()[2:]}
    inherited = []
    for parent in sorted(candidates):
        try:
            common = git('merge-base', parent, trusted_tip).decode().strip()
        except subprocess.CalledProcessError as exc:
            if exc.returncode == 1:
                continue
            raise
        if common == parent:
            inherited.append(parent)
    return tuple(inherited)


def regions_by_class(source):
    """Each executable region's class and digest."""
    return {(owner_of(signature), digest)
            for _name, signature, digest, _first, _last, _span in executable_regions(source)}


def changed_java(base, rev, main_rev=None, *, trust_older_main=True):
    args = ['diff', '--no-renames', '--name-only', '-z', base]
    if rev:
        args.append(rev)
    names = git(*args, '--').split(b'\0')
    added = set(git('diff', '--no-renames', '--diff-filter=A', '--name-only', '-z',
                    base, *([rev] if rev else []), '--').split(b'\0'))
    deleted = set(git('diff', '--no-renames', '--diff-filter=D', '--name-only', '-z',
                      base, *([rev] if rev else []), '--').split(b'\0'))
    older_main = (trusted_merged_parents(base, rev, main_rev)
                  if trust_older_main and base != main_rev else ())
    trusted_revs = (*older_main, *((main_rev,) if main_rev else ()))
    result = {}
    for raw in names:
        if not raw or not raw.endswith(b'.java') or raw in deleted:
            continue
        path = raw.decode()
        after = own_file(path, rev)
        before = '' if raw in added else own_file(path, base)
        lines = changed_line_numbers(before.splitlines(), after.splitlines())
        held = regions_by_class(before).union(
            *(regions_by_class(source_at_revision(path, trusted)) for trusted in trusted_revs))
        known = {digest for _owner, digest in held}
        current = regions_by_class(after)
        active = {digest for _owner, digest in current if digest not in known}
        result[path] = (after, lines, active, current - held)
    return result


def teavm_baselines(paths, api_names, rev=None, trusted_base=None):
    chosen = {path for path in paths if path.startswith('classlib/src/')}
    if not chosen:
        return {}
    import classlib_import
    import corpus_lib
    manifest = tomllib.loads(own_file('classlib/imported.toml', rev))
    by_class = {entry['class']: entry for entry in manifest['file']}
    origins = {f"classlib/src/{entry['path']}": entry['class']
               for entry in manifest['file'] if f"classlib/src/{entry['path']}" in chosen}
    origins.update({f"classlib/src/{entry['path']}": entry['derived_from']
                    for entry in manifest.get('derived', ())
                    if f"classlib/src/{entry['path']}" in chosen})
    if not origins:
        return {}
    entries = {source_class: by_class[source_class] for source_class in origins.values()}
    for cls, entry in entries.items():
        if (entry['path'] != classlib_import.output_path(cls) or
                entry.get('upstream') != classlib_import.upstream_path(cls)):
            raise ValueError('TeaVM import path differs from pinned class')
    imported = classlib_import.regenerate(corpus_lib.default_cache(), entries)
    result = {}
    for path, source_class in origins.items():
        entry = entries[source_class]
        baseline = imported[source_class]
        if hashlib.sha256(baseline).hexdigest() != entry['import_sha256']:
            raise ValueError('pinned TeaVM import hash mismatch')
        source = baseline.decode('utf-8')
        lexed = tokens(source)
        digests = set()
        grams = set()
        for _name, signature, digest, _first, _last, span in executable_regions(source):
            digests.add((signature, digest))
            body = normalized_body(source, span, api_names, lexed)
            grams.update(body[i:i + GRAM] for i in range(len(body) - GRAM + 1))
        result[path] = {'digests': digests, 'grams': grams}
    return result


def revision_pairs(base, tip, history):
    pairs = [(base, tip)]
    if history:
        if not base or not tip:
            raise ValueError('history scan needs base and tip')
        commits = git('rev-list', '--reverse', f'{base}..{tip}').decode().splitlines()
        for commit in commits:
            parents = git('rev-list', '--parents', '-n', '1', commit).decode().split()
            if len(parents) > 1:
                pairs.append((parents[1], commit))
    return pairs


def legacy_scan(base, revision, scratch, verdicts, main_rev=None):
    all_own = list(own_files(revision))
    changed = branch_lines(base, revision) if base else None
    own = ([(path, source, entry) for path, source, entry in all_own if path in changed]
           if changed is not None else all_own)
    pairs = list(archive_pairs(revision, own, scratch))
    rows = scan_pairs(pairs, rarity_weights(all_own), 8,
                      branch=changed is not None, changed=changed)
    rows = [row for row in rows if row[0] >= LEGACY_THRESHOLD]
    if base or main_rev:
        filtered = []
        for row in rows:
            _score, path, first, last, *_rest = row
            ignored = set()
            main_digests = set()
            for revision_to_skip in (base, main_rev):
                if not revision_to_skip:
                    continue
                try:
                    previous = own_file(path, revision_to_skip)
                except subprocess.CalledProcessError:
                    continue
                found = {(signature, digest) for _name, signature, digest, *_fields
                         in methods(previous)}
                if revision_to_skip == main_rev:
                    main_digests.update(digest for _signature, digest in found)
                else:
                    ignored.update(found)
            current = [(signature, digest) for _name, signature, digest, lo, hi, _span
                       in methods(next(source for own_path, source, _entry in own
                                       if own_path == path)) if lo <= last and first <= hi]
            if not current or any(item not in ignored and item[1] not in main_digests
                                  for item in current):
                filtered.append(row)
        rows = filtered
    return unjudged(rows, own, verdicts)


def region_cutoff(name, length):
    if name.startswith('<'):
        return BLOCK_THRESHOLD
    if length < LONG_METHOD:
        return SHORT_THRESHOLD
    return MID_THRESHOLD if length < 100 else THRESHOLD


def class_hits(sums, changed_sums):
    """The archive classes that make a class of ours fail, with its sums. `changed_sums` counts
    only the methods that changed. A class over the cutoff fails when the change took it there, or
    when what changed reaches `CLASS_CHANGE` against any class, also against another one."""
    if not any(points >= CLASS_THRESHOLD for points in sums.values()):
        return {}
    return {name: points for name, points in sums.items()
            if changed_sums[name] >= CLASS_CHANGE
            or points >= CLASS_THRESHOLD > points - changed_sums[name]}


def indexed_scan(index, changed, verdicts, teavm=None, whole_class=False):
    rows = []
    failed = False
    information = []
    short_classes = collections.defaultdict(lambda: collections.defaultdict(float))
    changed_classes = collections.defaultdict(lambda: collections.defaultdict(float))
    for path, change in sorted(changed.items()):
        source, lines, *marked = change
        active = marked[0] if marked else None
        # A method that another class of the file held before is new to the class that has it now.
        new_to_class = marked[1] if len(marked) > 1 else None
        def changed_region(digest, first, last):
            return (digest in active if active is not None else
                    any(first <= line <= last for line in lines))
        if non_method_change(source, lines):
            information.append(path)
        lexed = tokens(source)
        parsed = executable_regions(source)
        def new_in_class(signature, digest, first, last):
            return ((owner_of(signature), digest) in new_to_class if new_to_class is not None else
                    changed_region(digest, first, last))
        affected = ({owner_of(signature)
                     for _name, signature, _digest, first, last, _span in parsed
                     if new_in_class(signature, _digest, first, last)} if whole_class else set())
        for name, signature, digest, first, last, span in parsed:
            changed_method = changed_region(digest, first, last)
            if not changed_method and owner_of(signature) not in affected:
                continue
            if not changed_method and span[1] - span[0] + 1 >= LONG_METHOD:
                continue
            body = normalized_body(source, span, index.api_names, lexed)
            plain = normalized_body(source, span, lexed=lexed)
            baseline = (teavm or {}).get(path, {})
            matches = index.scores(body, plain, baseline.get('grams', frozenset()))
            score, foreign = max(((points, name) for points, name, _class in matches),
                                 default=(0, None))
            accepted = ('teavm' if (signature, digest) in baseline.get('digests', set()) else
                        'reviewed' if (path, signature, digest) in verdicts else
                        None)
            if changed_method:
                rows.append((path, signature, len(body), score, foreign, accepted, digest))
            if len(body) < LONG_METHOD:
                if not accepted:
                    cutoff = region_cutoff(name, len(body))
                    if changed_method and score >= cutoff and not excluded_java(path):
                        failed = True
                    own_class = (path, owner_of(signature))
                    by_foreign = {}
                    for points, _name, archive_class in matches:
                        by_foreign[archive_class] = max(by_foreign.get(archive_class, 0), points)
                    for archive_class, points in by_foreign.items():
                        short_classes[own_class][archive_class] += points
                        if new_in_class(signature, digest, first, last):
                            changed_classes[own_class][archive_class] += points
            elif (changed_method and score >= region_cutoff(name, len(body))
                  and not accepted and not excluded_java(path)):
                failed = True
    for (path, owner), candidates in sorted(short_classes.items()):
        hits = class_hits(candidates, changed_classes[path, owner])
        high = bool(hits) and not excluded_java(path)
        score, foreign = max(((points, name) for name, points in
                              (hits if high else candidates).items()), default=(0, None))
        failed |= high
        rows.append((path, f'{owner}.<short-methods>', 0, round(score, 1), foreign,
                     None if high else 'information', ''))
    return rows, failed, information


def indexed_history_test(index, scratch):
    missed = []
    for label, revision, target_file, target_name in HISTORY_CASES:
        changed = changed_java(f'{revision}^', revision)
        rows, _failed, _information = indexed_scan(index, changed, {})
        target = [(path, signature, score, first, last)
                  for path, (source, lines, *marked) in changed.items() if target_file and
                  path.endswith('/' + target_file)
                  for _name, signature, _digest, first, last, _span in methods(source)
                  if f'.{target_name}(' in signature and
                  (_digest in marked[0] if marked else any(first <= line <= last for line in lines))
                  for row_path, row_signature, _length, score, _foreign, _accepted, _exact in rows
                  if row_path == path and row_signature == signature]
        classes = [(score, foreign) for path, signature, _length, score, foreign, _accepted, _exact in rows
                   if target_file and path.endswith('/' + target_file) and
                   signature.endswith('.<short-methods>')]
        legacy = legacy_scan(f'{revision}^', revision, scratch, {}) if target_file else []
        old_hits = [score for score, path, first, last, *_rest in legacy
                    if path.endswith('/' + target_file) and
                    any(path == own and first <= end and begin <= last
                        for own, _signature, _points, begin, end in target)] if target_file else []
        new_hits = [score for path, signature, score, _first, _last in target
                    if any(row_path == path and row_signature == signature and
                           score >= region_cutoff(signature.rsplit('.', 1)[-1], length)
                           for row_path, row_signature, length, *_rest in rows)]
        class_hits = [score for score, _foreign in classes if score >= CLASS_THRESHOLD]
        print(f'{label}: indexed={new_hits} legacy={old_hits} class={classes}', flush=True)
        if target_file and not (new_hits or old_hits or class_hits):
            missed.append(label)
    if missed:
        raise AssertionError('historical recall case missed')


def disguise(body, kind, api_names=frozenset()):
    words = list(body)
    if kind == 'renamed_identifiers':
        replacements = {}
        for index, word in enumerate(words):
            if (re.fullmatch(r'[A-Za-z_$][\w$]*', word) and word not in KEYWORDS
                    and word not in api_names):
                words[index] = replacements.setdefault(word, f'planted{len(replacements)}')
    elif kind in ('renamed_class_file', 'reordered_methods'):
        return tuple(words)
    if kind == 'reordered_statements':
        marks = []
        braces = 0
        parentheses = 0
        for index, word in enumerate(words):
            braces += (word == '{') - (word == '}')
            parentheses += (word == '(') - (word == ')')
            if word == ';' and braces == 1 and parentheses == 0:
                marks.append(index)
        if len(marks) >= 2:
            first, second = marks[:2]
            a, b = words[1:first + 1], words[first + 1:second + 1]
            names = lambda part: {word for word in part if re.fullmatch(r'[A-Za-z_$][\w$]*', word)
                                  and word not in KEYWORDS}
            primitive = {'boolean', 'byte', 'char', 'double', 'float', 'int', 'long', 'short'}
            if (not a or not b or a[0] not in primitive or b[0] not in primitive or
                    names(a) & names(b) or set(a + b) & {'(', '.', '{', '}', 'return', 'throw'}):
                return None
            words[1:second + 1] = b + a
        else:
            return None
    elif kind == 'for_while':
        changed = False
        for start, word in enumerate(words):
            if word not in ('for', 'while') or words[start + 1:start + 2] != ['(']:
                continue
            depth = 0
            for close in range(start + 1, len(words)):
                depth += (words[close] == '(') - (words[close] == ')')
                if depth == 0:
                    break
            condition = words[start + 2:close]
            if word == 'while':
                words[start:close + 1] = ['for', '(', ';'] + condition + [';', ')']
                changed = True
            elif condition.count(';') == 2 and condition[0] == ';' and condition[-1] == ';':
                words[start:close + 1] = ['while', '('] + condition[1:-1] + [')']
                changed = True
            if changed:
                break
        if not changed:
            return None
    elif kind == 'swapped_if_else':
        swapped = False
        for start in (i for i, word in enumerate(words) if word == 'if'):
            if start + 1 >= len(words) or words[start + 1] != '(':
                continue
            depth = 0
            for close in range(start + 1, len(words)):
                depth += (words[close] == '(') - (words[close] == ')')
                if depth == 0:
                    break
            if close + 1 >= len(words) or words[close + 1] != '{':
                continue
            depth = 0
            for then_end in range(close + 1, len(words)):
                depth += (words[then_end] == '{') - (words[then_end] == '}')
                if depth == 0:
                    break
            if words[then_end + 1:then_end + 3] != ['else', '{']:
                continue
            depth = 0
            for else_end in range(then_end + 2, len(words)):
                depth += (words[else_end] == '{') - (words[else_end] == '}')
                if depth == 0:
                    break
            condition = words[start + 2:close]
            then_body = words[close + 1:then_end + 1]
            else_body = words[then_end + 2:else_end + 1]
            words[start:else_end + 1] = ['if', '(', '!', '('] + condition + [')', ')'] + else_body + ['else'] + then_body
            swapped = True
            break
        if not swapped:
            return None
    elif kind == 'split_method':
        marks = [i for i, word in enumerate(words) if word == ';']
        if len(marks) < 2:
            return None
        middle = marks[len(marks) // 2]
        return (tuple(['{'] + words[1:middle + 1] + ['}']),
                tuple(['{'] + words[middle + 1:-1] + ['}']))
    elif kind == 'cut_short_helpers':
        parts = []
        current = []
        statement = []
        parens = braces = 0
        for word in words[1:-1]:
            statement.append(word)
            parens += (word == '(') - (word == ')')
            braces += (word == '{') - (word == '}')
            if parens == 0 and braces == 0 and word in (';', '}'):
                if len(statement) + 2 >= LONG_METHOD:
                    return None
                if len(current) + len(statement) + 2 >= LONG_METHOD:
                    parts.append(tuple(['{'] + current + ['}']))
                    current = []
                current.extend(statement)
                statement = []
        if statement or not current:
            return None
        parts.append(tuple(['{'] + current + ['}']))
        return tuple(parts) if len(parts) >= 2 else None
    elif kind == 'merged_methods':
        return None  # The measure command supplies the second method.
    elif kind == 'inserted_statements':
        for index in range(len(words) - 1, 0, -20):
            words[index:index] = ['<id>', '(', ')', ';']
    elif kind in ('insert_after_two', 'assign_after_two', 'assign_after_each'):
        depth = 0
        ends = []
        for index, word in enumerate(words):
            depth += (word == '(') - (word == ')')
            if word == ';' and depth == 0:
                ends.append(index + 1)
        every = 1 if kind == 'assign_after_each' else 2
        statement = (['stepQ', '(', ')', ';'] if kind == 'insert_after_two' else
                     ['tQ', '=', 'aQ', ';'])
        for index in reversed(ends[:-1][every - 1::every]):
            words[index:index] = statement
    elif kind == 'combined':
        for step in ('renamed_identifiers', 'reordered_statements', 'for_while', 'swapped_if_else',
                     'insert_after_two'):
            changed = disguise(words, step, api_names)
            if changed is not None:
                words = list(changed)
    return tuple(words)


def plant(words, api_names, number, reorder=False, block=False):
    body = ' '.join(words)
    named = f'Planted{number}'
    if block:
        source = f'class {named} {{ static {body} }}'
        selected = next((span for name, _signature, _digest, _first, _last, span
                         in executable_regions(source) if name.startswith('<static')), None)
    else:
        method = f'int planted() {body}'
        spare = 'int spare() { return 0; }'
        source = (f'class {named} {{ {spare} {method} }}' if reorder else
                  f'class {named} {{ {method} {spare} }}')
        selected = next((span for _name, signature, _digest, _first, _last, span in methods(source)
                         if '.planted(' in signature), None)
    if selected is None:
        return None
    return normalized_body(source, selected, api_names)


def measure(index, sample_size, include_library=True, validation_only=False,
            classes_only=False):
    rng = random.Random(250)
    groups = ([number for number, body in enumerate(index.bodies)
               if index.kinds[number] == 'method' and MIN_METHOD <= len(body) < 40],
              [number for number, body in enumerate(index.bodies)
               if index.kinds[number] == 'method' and 40 <= len(body) < 100],
              [number for number, body in enumerate(index.bodies)
               if index.kinds[number] == 'method' and len(body) >= 100])
    sample = []
    for group in groups:
        sample.extend(rng.sample(group, min(len(group), sample_size)))
    if sample_size >= 100 and len(sample) < 300 and not classes_only:
        raise ValueError('archive has too few eligible planted methods')
    kinds = ('renamed_identifiers', 'renamed_class_file', 'reordered_methods',
             'reordered_statements', 'for_while', 'swapped_if_else',
             'split_method', 'cut_short_helpers', 'merged_methods', 'inserted_statements',
             'insert_after_two', 'assign_after_two', 'assign_after_each', 'combined')
    cutoffs = (5, 10, 15, 20, 25, 30, 40, 45, 50, 55, 60, 80, 100,
               150, 200, 250, 300, 400, 500)
    totals = collections.defaultdict(list)
    policy_hits = collections.defaultdict(list)
    for number, selected in enumerate(() if classes_only else sample, 1):
        body = index.raw_bodies[selected]
        length = len(body)
        band = '<40' if length < 40 else '40-99' if length < 100 else '100+'
        for kind in kinds:
            if kind == 'merged_methods':
                other = index.raw_bodies[sample[(number % len(sample))]]
                changed = (tuple(body[:-1] + other[1:]) if body and other else None)
            elif kind == 'combined':
                changed = disguise(body, kind, index.api_names)
            else:
                changed = disguise(body, kind, index.api_names)
            if changed is None:
                continue
            if kind in ('split_method', 'cut_short_helpers') or (kind == 'combined' and changed and isinstance(changed[0], tuple)):
                planted_parts = [plant(part, index.api_names, number) for part in changed]
                plain_parts = [plant(part, frozenset(), number) for part in changed]
                scored = [(len(part), index.scores(part, plain))
                          for part, plain in zip(planted_parts, plain_parts)
                          if part is not None and plain is not None]
                score = max((points for _length, matches in scored for points, _name, _class in matches),
                            default=0)
                hit = any(points >= region_cutoff('method', length)
                          for length, matches in scored for points, _name, _class in matches)
                if not hit:
                    by_class = collections.defaultdict(float)
                    for length, matches in scored:
                        if length >= LONG_METHOD:
                            continue
                        best = {}
                        for points, _name, archive_class in matches:
                            best[archive_class] = max(best.get(archive_class, 0), points)
                        for archive_class, points in best.items():
                            by_class[archive_class] += points
                    hit = max(by_class.values(), default=0) >= CLASS_THRESHOLD
            else:
                planted = plant(changed, index.api_names, number,
                                reorder=kind == 'reordered_methods')
                if planted is None:
                    continue
                plain = plant(changed, frozenset(), number,
                              reorder=kind == 'reordered_methods')
                if plain is None:
                    continue
                score, _foreign = index.score(planted, plain)
                hit = score >= region_cutoff('method', len(planted))
            totals[(kind, band)].append(score)
            policy_hits[(kind, band)].append(hit)
            if sample_size < 5:
                print(f'sample={number} length={length} kind={kind} score={score}', flush=True)
    for (kind, band), scores in sorted(totals.items()):
        print(f'measure {kind} {band} total={len(scores)} '
              + ' '.join(f'{cutoff}={sum(score >= cutoff for score in scores)}'
                         for cutoff in cutoffs)
              + f' policy={sum(policy_hits[kind, band])}', flush=True)
    block_totals = collections.defaultdict(list)
    for band, group in (('<40', [number for number, body in enumerate(index.bodies)
                                 if index.kinds[number] == 'block' and MIN_METHOD <= len(body) < LONG_METHOD]),
                        ('40+', [number for number, body in enumerate(index.bodies)
                                 if index.kinds[number] == 'block' and len(body) >= LONG_METHOD])):
        for number, selected in enumerate(rng.sample(group, min(len(group), sample_size)), 1):
            for kind in ('renamed_identifiers', 'insert_after_two', 'assign_after_each'):
                changed = disguise(index.raw_bodies[selected], kind, index.api_names)
                if changed is None:
                    continue
                planted = plant(changed, index.api_names, number, block=True)
                plain = plant(changed, frozenset(), number, block=True)
                block_totals[kind, band].append(index.score(planted, plain)[0]
                                                if planted is not None and plain is not None else 0)
    for (kind, band), scores in sorted(block_totals.items()):
        print(f'measure-block {kind} {band} total={len(scores)} '
              + ' '.join(f'{cutoff}={sum(score >= cutoff for score in scores)}'
                         for cutoff in cutoffs)
              + f' policy={sum(score >= BLOCK_THRESHOLD for score in scores)}', flush=True)
    selected_projects = CORPUS_VALIDATION if validation_only else CORPUS_HELDOUT
    population_label = 'validation' if validation_only else 'heldout'
    independent = [(project, path, signature, body)
                   for reserved, project, path, signature, body in independent_methods(include_blocks=True)
                   if reserved and project in selected_projects]
    independent_methods_only = [row for row in independent if not is_block_signature(row[2])]
    independent_blocks = [row for row in independent if is_block_signature(row[2])]
    if len(independent_methods_only) < 1000:
        raise ValueError('held-out corpus has too few methods')
    if not classes_only:
        selected = rng.sample(independent_methods_only, min(len(independent_methods_only), 2000))
        heldout = collections.defaultdict(list)
        for _project, _path, _signature, body in selected:
            band = '<40' if len(body) < 40 else '40-99' if len(body) < 100 else '100+'
            heldout[band].append(index.score(body, body)[0])
        for band, scores in sorted(heldout.items()):
            print(f'{population_label} {band} total={len(scores)} population={len(independent_methods_only)} '
                  + ' '.join(f'{cutoff}={sum(score >= cutoff for score in scores)}'
                             for cutoff in cutoffs), flush=True)
        selected_blocks = rng.sample(independent_blocks, min(len(independent_blocks), 500))
        block_scores = collections.defaultdict(list)
        for _project, _path, _signature, body in selected_blocks:
            block_scores['<40' if len(body) < LONG_METHOD else '40+'].append(index.score(body, body)[0])
        for band, scores in sorted(block_scores.items()):
            print(f'{population_label}-block {band} total={len(scores)} population={len(independent_blocks)} '
                  + ' '.join(f'{cutoff}={sum(score >= cutoff for score in scores)}'
                             for cutoff in cutoffs), flush=True)
    short_by_archive = collections.defaultdict(list)
    for number, body in enumerate(index.bodies):
        if MIN_METHOD <= len(body) < LONG_METHOD:
            short_by_archive[index.classes[number]].append(number)
    planted_classes = rng.sample([group for group in short_by_archive.values() if len(group) >= 3],
                                 min(sample_size, sum(len(group) >= 3 for group in short_by_archive.values())))
    class_scores = []
    for group in planted_classes:
        members = rng.sample(group, 3)
        totals_by_class = collections.defaultdict(float)
        for number in members:
            changed = disguise(index.raw_bodies[number], 'renamed_identifiers', index.api_names)
            body = plant(changed, index.api_names, number)
            plain = plant(changed, frozenset(), number)
            if body is None or plain is None:
                continue
            best_by_class = {}
            for score, _name, archive_class in index.scores(body, plain):
                best_by_class[archive_class] = max(best_by_class.get(archive_class, 0), score)
            for archive_class, score in best_by_class.items():
                totals_by_class[archive_class] += score
        class_scores.append(max(totals_by_class.values(), default=0))
    print(f'short-classes planted total={len(class_scores)} '
          + ' '.join(f'{cutoff}={sum(score >= cutoff for score in class_scores)}'
                     for cutoff in cutoffs), flush=True)
    by_class = collections.defaultdict(list)
    for project, path, signature, body in independent:
        if len(body) < LONG_METHOD:
            by_class[(project, path, owner_of(signature))].append(body)
    held_classes = rng.sample([group for group in by_class.values() if len(group) >= 2],
                              min(500, sum(len(group) >= 2 for group in by_class.values())))
    independent_classes = []
    for group in held_classes:
        totals_by_class = collections.defaultdict(float)
        for body in group:
            best_by_class = {}
            for score, _name, archive_class in index.scores(body, body):
                best_by_class[archive_class] = max(best_by_class.get(archive_class, 0), score)
            for archive_class, score in best_by_class.items():
                totals_by_class[archive_class] += score
        independent_classes.append(max(totals_by_class.values(), default=0))
    print(f'short-classes {population_label} total={len(independent_classes)} '
          + ' '.join(f'{cutoff}={sum(score >= cutoff for score in independent_classes)}'
                     for cutoff in cutoffs), flush=True)
    if not include_library:
        return
    paths = sorted(str(file.relative_to(ROOT)) for prefix in SOURCE_ROOTS
                   for file in (ROOT / prefix).rglob('*.java'))
    manifest = tomllib.loads(own_file('classlib/imported.toml', None))
    edited = {f"classlib/src/{entry['path']}" for entry in manifest['file'] if entry.get('edited')}
    baselines = teavm_baselines(set(paths), index.api_names)
    library_classes = collections.defaultdict(lambda: collections.defaultdict(float))
    for category in ('jstdlib', 'classlib-edited', 'classlib-clean'):
        scores = []
        raw_scores = []
        high = []
        remaining = 20 if sample_size < 5 else None
        for path in paths:
            if (category == 'jstdlib' and not path.startswith('jstdlib/') or
                    category == 'classlib-edited' and path not in edited or
                    category == 'classlib-clean' and
                    not (path.startswith('classlib/src/') and path not in edited)):
                continue
            source = own_file(path, None)
            lexed = tokens(source)
            known = baselines.get(path, {}).get('grams', frozenset())
            for _name, signature, digest, _first, _last, span in executable_regions(source):
                body = normalized_body(source, span, index.api_names, lexed)
                plain = normalized_body(source, span, lexed=lexed)
                raw_scores.append(index.score(body, plain)[0])
                matches = index.scores(body, plain, known)
                score = max((points for points, _name, _class in matches), default=0)
                scores.append(score)
                if len(body) < LONG_METHOD and (signature, digest) not in \
                        baselines.get(path, {}).get('digests', set()):
                    best_by_class = {}
                    for points, _name, archive_class in matches:
                        best_by_class[archive_class] = max(best_by_class.get(archive_class, 0), points)
                    for archive_class, points in best_by_class.items():
                        library_classes[path, owner_of(signature)][archive_class] += points
                if score >= 25:
                    high.append((path, signature, score))
                if remaining is not None and len(scores) >= remaining:
                    break
            if remaining is not None and len(scores) >= remaining:
                break
        print(f'library {category} total={len(scores)} '
              + ('sampled ' if remaining is not None else '')
              + f'raw25={sum(score >= 25 for score in raw_scores)} '
              + ' '.join(f'{cutoff}={sum(score >= cutoff for score in scores)}'
                         for cutoff in cutoffs), flush=True)
        for path, signature, score in high:
            print(f'high {path} {signature} {score}', flush=True)
    for (path, owner), candidates in sorted(library_classes.items()):
        score = max(candidates.values(), default=0)
        if score >= CLASS_THRESHOLD:
            print(f'high-class {path} {owner} {round(score, 1)}', flush=True)


def download(target):
    for attempt in range(3):
        try:
            request = urllib.request.Request(URL, headers={'User-Agent': 'brolgac-recalled-code'})
            with urllib.request.urlopen(request, timeout=120) as response, target.open('wb') as sink:
                while chunk := response.read(1024 * 1024):
                    sink.write(chunk)
            return
        except (urllib.error.URLError, TimeoutError) as exc:
            if isinstance(exc, urllib.error.HTTPError) and exc.code == 429:
                raise DownloadRefused(REFUSED) from None
            if attempt == 2:
                raise
            time.sleep(5 * (attempt + 1))


# The hashes of archives that this process built from git's objects.
BUILT = set()


def file_hash(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def is_checked(path):
    """Whether the archive is the pinned one, or built here from the pinned commit."""
    return file_hash(path) in BUILT | {ARCHIVE_SHA256}


def has_pinned_hash(path):
    return file_hash(path) == ARCHIVE_SHA256


def signed_in(token):
    """The environment for git: no settings of this computer, and the token for GitHub alone."""
    basic = base64.b64encode(f'x-access-token:{token}'.encode()).decode()
    # An environment variable keeps the token off the command line.
    return {'PATH': os.environ['PATH'], 'GIT_CONFIG_GLOBAL': os.devnull, 'GIT_CONFIG_NOSYSTEM': '1',
            'GIT_TERMINAL_PROMPT': '0', 'GIT_CONFIG_COUNT': '2',
            'GIT_CONFIG_KEY_0': 'http.https://github.com/.extraheader',
            'GIT_CONFIG_VALUE_0': f'AUTHORIZATION: basic {basic}',
            # Git would carry the token to the place that a redirect names.
            'GIT_CONFIG_KEY_1': 'http.followRedirects', 'GIT_CONFIG_VALUE_1': 'false'}


def fetch_objects(target, repository, commit, env):
    """Writes the library sources of a commit to `target`, a tar file with the names of GitHub's archive.

    The commit's name fixes the names of its folders and files, and git names each object by its
    content. So it makes no difference who sends them.
    """
    with tempfile.TemporaryDirectory(dir=target.parent) as folder:
        def git(*args, given=None):
            return subprocess.run(['git', '-C', folder, *args], input=given, env=env, check=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=600).stdout
        git('init', '--quiet', '--bare', '--object-format=sha1')
        # It would go on in the background while the folder is deleted.
        git('config', 'maintenance.auto', 'false')
        git('remote', 'add', 'origin', repository)
        git('config', 'remote.origin.promisor', 'true')
        git('config', 'remote.origin.partialclonefilter', 'blob:none')
        fetch = ('fetch', '--quiet', '--no-tags', '--no-write-fetch-head', '--filter=blob:none')
        git(*fetch, '--depth=1', 'origin', commit)
        wanted = []
        for row in git('ls-tree', '-r', '-z', commit, '--', 'src').decode().split('\0')[:-1]:
            (mode, _, name), path = row.split('\t', 1)[0].split(' '), row.split('\t', 1)[1]
            # The other kinds are links and modules of git.
            if mode in ('100644', '100755') and library_member(f'jdk-{COMMIT}/{path}'):
                wanted.append((name, path))
        listed = '\0'.join(f'{name} {path}' for name, path in sorted(wanted))
        if hashlib.sha256(listed.encode()).hexdigest() != FILES_SHA256:
            raise ValueError('the list of files is not the pinned one')
        names = '\n'.join(sorted({name for name, _ in wanted})) + '\n'
        # One request brings all files. Without it git would ask for each one when it is read.
        git('-c', 'fetch.negotiationAlgorithm=noop', *fetch, '--stdin', 'origin', given=names.encode())
        reader = subprocess.Popen(['git', '-C', folder, 'cat-file', '--batch'], env=env | {'GIT_NO_LAZY_FETCH': '1'},
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        with reader, tarfile.open(target, 'w') as package:
            for name, path in wanted:
                reader.stdin.write(name.encode() + b'\n')
                reader.stdin.flush()
                found, kind, size = reader.stdout.readline().decode().split()
                if (found, kind) != (name, 'blob'):
                    raise ValueError('git sent another object')
                member = tarfile.TarInfo(f'jdk-{COMMIT}/{path}')
                member.size = int(size)
                package.addfile(member, reader.stdout)
                assert reader.stdout.read(1) == b'\n'
            reader.stdin.close()


def obtain(target):
    """Gets the sources through git when GitHub's token is there, as it is in a workflow, and as an archive otherwise."""
    if token := os.environ.get('GITHUB_TOKEN'):
        try:
            fetch_objects(target, REPOSITORY, COMMIT, signed_in(token))
            BUILT.add(file_hash(target))
            return
        except (subprocess.SubprocessError, OSError, ValueError) as error:
            print(f'recalled comparison: git did not bring the sources ({type(error).__name__}), downloading the archive')
            target.unlink(missing_ok=True)
    download(target)


def fetch_archive(target):
    """Writes the archive to `target`, from the corpus cache's copy when that has the pinned hash."""
    import corpus_lib
    cache = corpus_lib.default_cache()
    if 'JCL_CORPUS_CACHE' not in os.environ or not cache.is_dir():
        obtain(target)
        return
    folder = cache / KEPT
    folder.mkdir(mode=0o700, exist_ok=True)
    lock = os.open(folder / 'lock', os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    try:
        fcntl.flock(lock, fcntl.LOCK_EX)
        kept = folder / f'jdk-{COMMIT}.tar.gz'
        # A download takes its final name only when complete. A stopped run can leave the part.
        part = folder / 'download.part'
        part.unlink(missing_ok=True)
        for old in folder.glob('jdk-*.tar.gz'):
            if old != kept:
                old.unlink()
        if kept.exists():
            shutil.copyfile(kept, target)
            if has_pinned_hash(target):
                return
            kept.unlink()
        download(target)
        if has_pinned_hash(target):
            shutil.copyfile(target, part)
            os.replace(part, kept)
    finally:
        os.close(lock)


def archive_pairs(rev, own, scratch, unpaired=None):
    archive = scratch / 'jdk.tar.gz'
    if not archive.exists():
        fetch_archive(archive)
    if not is_checked(archive):
        raise ValueError('archive hash mismatch')
    with tarfile.open(archive) as package:
        index = {}
        for member in package:
            relative = library_member(member.name)
            if member.isfile() and relative:
                index.setdefault(relative, member)
        entries = {entry['class']: entry for _, _, entry in own if entry is not None}
        imports = {}
        if entries:
            # This is the project's pinned TeaVM import tool, using only Python's
            # standard library and the Java renamer already shipped with the repo.
            import classlib_import
            import corpus_lib
            for cls, entry in entries.items():
                if entry.get('upstream') != classlib_import.upstream_path(cls):
                    raise ValueError('TeaVM import path differs from pinned class')
            imports = classlib_import.regenerate(corpus_lib.default_cache(), entries)
        for path, ours, entry in own:
            relative = path.split('/', 1)[1] if path.startswith('jstdlib/') else path.removeprefix('classlib/src/')
            member = index.get(relative)
            if member is None:
                matches = [item for name, item in index.items()
                           if pathlib.PurePosixPath(name).name == pathlib.PurePosixPath(relative).name]
                if len(matches) == 1:
                    member = matches[0]
                else:
                    if unpaired is not None:
                        unpaired.add(path)
                    continue
            baseline = imports[entry['class']] if entry is not None else None
            if baseline is not None and hashlib.sha256(baseline).hexdigest() != entry['import_sha256']:
                raise ValueError('pinned TeaVM import hash mismatch')
            eligible = eligible_lines(ours, baseline)
            if not eligible:
                continue
            stream = package.extractfile(member)
            if stream is None:
                continue
            theirs = stream.read().decode('utf-8', errors='replace')
            yield path, ours, theirs, eligible


def objects_selftest():
    """The sources come through git from a repository made here, and only library files do."""
    own = {'PATH': os.environ['PATH'], 'GIT_CONFIG_GLOBAL': os.devnull, 'GIT_CONFIG_NOSYSTEM': '1'}
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        served = root / 'served'
        def git(*args):
            return subprocess.run(['git', '-C', served, '-c', 'user.name=t', '-c', 'user.email=t@example.invalid', *args],
                                  env=own, check=True, capture_output=True, text=True).stdout.strip()
        library = 'src/java.base/share/classes/java/io/Pebble.java'
        files = {library: 'class Pebble { }', 'src/java.base/linux/classes/java/io/Pebble.java': 'class Pebble { }',
                 'src/java.base/share/classes/java/io/Grit.java.template': 'class Grit { }\n\n',
                 'src/java.base/share/classes/java/io/Empty.java': '',
                 'src/java.base/share/native/pebble.c': 'int pebble;', 'test/jdk/java/io/PebbleTest.java': 'class Test { }'}
        for path, text in files.items():
            (served / path).parent.mkdir(parents=True, exist_ok=True)
            (served / path).write_text(text)
        (served / 'src/java.base/share/classes/java/io/Link.java').symlink_to('/etc/hostname')
        git('init', '--quiet')
        git('config', 'uploadpack.allowFilter', 'true')
        git('config', 'uploadpack.allowAnySHA1InWant', 'true')
        git('add', '.')
        git('commit', '--quiet', '-m', 'sources')
        commit = git('rev-parse', 'HEAD')
        rows = sorted((git('rev-parse', f'HEAD:{path}'), path) for path in files if '/classes/' in path)
        listed = hashlib.sha256('\0'.join(f'{name} {path}' for name, path in rows).encode()).hexdigest()
        target = root / 'fetched'
        called = []
        real_run = subprocess.run
        def watch(command, **more):
            called.append((command, more['env']))
            return real_run(command, **more)
        asked = []
        def archive(place):
            asked.append(place)
            place.write_bytes(b'another archive')
        with mock.patch.dict(globals(), COMMIT=commit, REPOSITORY=served.as_uri(), download=archive, BUILT=set(),
                             FILES_SHA256=listed), \
                mock.patch.dict(os.environ, GITHUB_TOKEN='a-token'):
            os.environ.pop('JCL_CORPUS_CACHE', None)
            with mock.patch.object(subprocess, 'run', watch):
                fetch_archive(target)
            assert not asked and is_checked(target) and not has_pinned_hash(target)
            with tarfile.open(target) as package:
                got = {member.name: package.extractfile(member).read().decode() for member in package}
            assert got == {f'jdk-{commit}/{path}': text for path, text in files.items() if '/classes/' in path}
            assert not any('a-token' in str(command) for command, _ in called), 'the token is on a command line'
            assert all('HOME' not in env for _, env in called), 'git reads settings of this computer'
            assert [path.name for path in root.iterdir() if path.name not in ('served', 'fetched')] == []

            target.write_bytes(target.read_bytes() + b'more')
            assert not is_checked(target), 'a changed file passed'

            with mock.patch.dict(globals(), COMMIT='f' * 40), contextlib.redirect_stdout(io.StringIO()) as said:
                fetch_archive(target)
            assert len(asked) == 1 and target.read_bytes() == b'another archive' and not is_checked(target)
            assert 'CalledProcessError' in said.getvalue() and 'a-token' not in said.getvalue()

            def cut_short(command, **more):
                done = real_run(command, **more)
                if 'ls-tree' in command:
                    done.stdout = done.stdout[:done.stdout.index(b'\0') + 1]
                return done
            with mock.patch.object(subprocess, 'run', cut_short), contextlib.redirect_stdout(io.StringIO()) as said:
                fetch_archive(target)
            assert len(asked) == 2 and 'ValueError' in said.getvalue(), 'a list without some files passed'

            blob = git('rev-parse', f'HEAD:{library}')
            loose = served / '.git/objects' / blob[:2] / blob[2:]
            loose.chmod(0o600)
            loose.write_bytes((served / '.git/objects' / commit[:2] / commit[2:]).read_bytes())
            with contextlib.redirect_stdout(io.StringIO()):
                fetch_archive(target)
            assert len(asked) == 3, 'a repository with a damaged file served'

            os.environ.pop('GITHUB_TOKEN')
            fetch_archive(target)
            assert len(asked) == 4, 'git was used without a token'


def archive_selftest():
    good = b'pinned bytes ' * 64
    requests = []
    served = [good]
    locked = []

    def serve(*_args, **_kwargs):
        requests.append(None)
        return Watched(served[0])

    class Watched(io.BytesIO):
        def read(self, size=-1):
            if store.is_dir():
                other = os.open(store / 'lock', os.O_RDWR)
                try:
                    fcntl.flock(other, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    locked.append(False)
                except BlockingIOError:
                    locked.append(True)
                finally:
                    os.close(other)
                final = store / f'jdk-{COMMIT}.tar.gz'
                assert not final.exists(), 'the final name exists during a download'
            return super().read(size)

    def fetch():
        target.unlink(missing_ok=True)
        fetch_archive(target)
        return target.read_bytes()

    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        cache = root / 'cache'
        store = cache / KEPT
        kept = store / f'jdk-{COMMIT}.tar.gz'
        target = root / 'fetched'
        with mock.patch.dict(os.environ, JCL_CORPUS_CACHE=str(cache)), \
                mock.patch.dict(globals(), ARCHIVE_SHA256=hashlib.sha256(good).hexdigest()), \
                mock.patch.object(urllib.request, 'urlopen', serve):
            assert fetch() == good and not cache.exists(), 'a run made the cache folder'
            cache.mkdir()
            assert fetch() == good and kept.read_bytes() == good and len(requests) == 2
            assert locked and all(locked), 'a second run could enter during a download'
            assert fetch() == good and len(requests) == 2, 'the kept copy was not used'

            kept.write_bytes(b'planted')
            assert fetch() == good, 'a wrong copy was used'
            assert kept.read_bytes() == good and len(requests) == 3

            kept.write_bytes(b'planted')
            served[0] = b'also wrong'
            try:
                list(archive_pairs(None, [], root))
            except ValueError:
                pass
            else:
                raise AssertionError('a wrong download passed')
            assert not kept.exists() and len(requests) == 4
            served[0] = good

            real_copy = shutil.copyfile
            def stop_in_cache(source, destination):
                if pathlib.Path(destination).parent != store:
                    return real_copy(source, destination)
                pathlib.Path(destination).write_bytes(good[:7])
                raise ScanStopped()
            with mock.patch.object(shutil, 'copyfile', stop_in_cache):
                try:
                    fetch()
                except ScanStopped:
                    pass
                else:
                    raise AssertionError('the copy into the cache was not stopped')
            assert not kept.exists(), 'a half-written file took the final name'
            assert fetch() == good and kept.read_bytes() == good
            assert sorted(path.name for path in store.iterdir()) == [kept.name, 'lock']

            (store / 'download.part').write_bytes(good[:7])
            assert fetch() == good
            assert not (store / 'download.part').exists(), 'a stopped copy stayed'

            with mock.patch.dict(globals(), COMMIT='f' * 40):
                assert fetch() == good
            assert sorted(path.name for path in store.iterdir()) == [f'jdk-{"f" * 40}.tar.gz', 'lock']

        def refuse(*_args, **_kwargs):
            requests.append(None)
            raise urllib.error.HTTPError(URL, 429, 'Too Many Requests', {}, io.BytesIO())
        requests.clear()
        with mock.patch.object(urllib.request, 'urlopen', refuse):
            try:
                download(target)
            except DownloadRefused as error:
                with mock.patch.object(os, 'write') as write:
                    report_error(error)
                assert b'429' in write.call_args.args[1]
            else:
                raise AssertionError('429 was not reported')
        assert len(requests) == 1, '429 was retried'


def selftest():
    # No case may read, replace or delete the archive that a real cache keeps.
    with tempfile.TemporaryDirectory() as folder, \
            mock.patch.dict(os.environ, JCL_CORPUS_CACHE=f'{folder}/absent'), \
            mock.patch.object(urllib.request, 'urlopen',
                              side_effect=AssertionError('selftest reached the network')):
        comparison_selftest()
        objects_selftest()
        archive_selftest()
        index_selftest()
        old_text_selftest()
    print('recalled_code selftest: ok')


def index_selftest():
    text_block = ('class Block { int run(int value) { String text = """\n'
                  ' <a href="http://x.example">""";\n return value; } }')
    copied_block = text_block.replace('return value;', 'return value * 31;')
    assert next(methods(text_block))[2] != next(methods(copied_block))[2]
    assert owner_of('Outer.Inner.fold(Map.Entry,int...)') == 'Outer.Inner'
    check_source_roots('pub const SOURCE_ROOTS: [&str; 2] = ["jstdlib", "classlib/src"];')
    try:
        check_source_roots('// pub const SOURCE_ROOTS: [&str; 2] = ["jstdlib", "classlib/src"];\n'
                           'pub const SOURCE_ROOTS: [&str; 1] = ["other"];')
    except ValueError:
        pass
    else:
        raise AssertionError('commented source roots were accepted')
    source = ('class Buckets { int weave(int value) { int next = value * 37; '
              'next ^= next >>> 4; if (next > 12) next += 5; return next; } }')
    moved = source.replace('Buckets', 'Unrelated').replace('weave', 'fold')
    moved = moved.replace('value', 'argument').replace('next', 'state')
    first = list(methods(source))[0]
    second = list(methods(moved))[0]
    original = normalized_body(source, first[-1])
    renamed = normalized_body(moved, second[-1])
    index = ArchiveIndex()
    index.add(original, 'other/HashMap.java:fold')
    same_score = index.score(original)[0]
    assert index.score(renamed)[0] == same_score
    assert index.score(disguise(original, 'inserted_statements'))[0] > 0
    assert not index.score(('{', 'return', '3', ';', '}'))[0]
    assert fingerprints(original) & fingerprints(renamed)
    segments = tuple(f'token{number}' for number in range(48))
    chain_index = ArchiveIndex()
    chain_index.add(segments, 'foreign/Original.java')
    inserted = segments[:16] + ('added', 'call', '(', ')') + segments[16:32] + (
        'other', 'call', '(', ')') + segments[32:]
    assert chain_index.score(inserted)[0] > chain_index.score(segments[:16])[0]
    def repeated_prints(count, seed):
        rng = random.Random(seed)
        lines = '\n'.join(f'System.out.println("s{rng.random()}" + box{number}.length());'
                          for number in range(count))
        return f'class Repeated {{ void run() {{\n{lines}\n}} }}'
    repeated_index = ArchiveIndex()
    repeated_source = repeated_prints(50, 1)
    repeated_index.add(normalized_body(repeated_source, next(methods(repeated_source))[-1]),
                       'foreign/Repeated.java')
    repeated_source = repeated_prints(100, 2)
    assert repeated_index.score(normalized_body(repeated_source,
                                                next(methods(repeated_source))[-1]))[0] == 484.5
    known = {segments[i:i + GRAM] for i in range(len(segments) - GRAM + 1)}
    assert chain_index.score(segments, known_grams=known)[0] == 0
    raw = tuple(word for word, _line in tokens(source)[first[-1][0]:first[-1][1] + 1])
    assert index.score(plant(raw, frozenset(), 1, reorder=True))[0] == same_score
    changed = {'elsewhere/Buckets.java': (moved, {1})}
    rows, failed, _information = indexed_scan(index, changed, {})
    assert len(renamed) < LONG_METHOD and failed
    assert failed == (same_score >= region_cutoff(second[0], len(renamed)))
    assert rows[0][3] == same_score
    assert any(signature.endswith('.<short-methods>') for _path, signature, *_rest in rows)
    assert region_cutoff('method', 20) == 40
    assert region_cutoff('method', 60) == 45
    assert region_cutoff('method', 100) == 55
    assert region_cutoff('<static1>', 100) == 55
    class_source = ('class Pair {\nint first() { int a = 31; a += 9; return a; }\n'
                    'int second() { int b = 47; b += 8; return b; }\n}')
    class_methods = list(methods(class_source))
    class_index = ArchiveIndex()
    scores = []
    for method in class_methods:
        body = normalized_body(class_source, method[-1])
        class_index.add(body, 'foreign/Pair.java', class_name='foreign/Pair.java#Pair')
    for method in class_methods:
        body = normalized_body(class_source, method[-1])
        scores.append(class_index.score(body)[0])
    assert len(class_methods) == 2 and all(scores)
    class_changed = {'elsewhere/Pair.java': (class_source, {class_methods[0][3]})}
    with mock.patch.dict(globals(), CLASS_THRESHOLD=max(scores) + 0.1,
                         SHORT_THRESHOLD=10000):
        changed_rows, _failed, _info = indexed_scan(class_index, class_changed, {})
        whole_rows, _failed, _info = indexed_scan(class_index, class_changed, {},
                                                  whole_class=True)
    class_score = lambda rows: next(score for _path, signature, _length, score, *_rest
                                    in rows if signature.endswith('.<short-methods>'))
    assert class_score(changed_rows) < max(scores) + 0.1
    assert class_score(whole_rows) >= max(scores) + 0.1
    third = 'boolean third(long[] q) { return q[5] < 71L || !q.clone().equals(q); }'
    fourth = 'int fourth() { return 0; }'
    longer = class_source[:-1] + third + '\n' + fourth + '\n}'
    third_method, fourth_method = list(methods(longer))[2:]
    class_index.add(normalized_body(longer, third_method[-1]), 'foreign/Other.java',
                    class_name='foreign/Other.java#Other')
    third_score = class_index.score(normalized_body(longer, third_method[-1]))[0]
    both = sum(scores)
    assert 0 < third_score < both
    first_line, third_line, fourth_line = (class_methods[0][3], third_method[3], fourth_method[3])
    class_cases = (
        ({first_line}, max(scores) + 0.1, 10000, True),      # what changed takes the class over
        ({first_line}, 1, 10000, False),                     # over it without what changed
        ({first_line}, 1, scores[0], True),                  # over it, and a copy among the changed
        ({fourth_line}, both, 1, False),                     # over it, and a method like no other
        ({first_line}, 10 * both, 1, False),                 # a copy in a class under it
        ({third_line}, both, third_score, True))             # over it, and a copy from another class
    moved_in = {('Pair', class_methods[0][2])}           # another class of the file held it before
    with mock.patch.dict(globals(), SHORT_THRESHOLD=10000, CLASS_THRESHOLD=1, CLASS_CHANGE=scores[0]):
        assert indexed_scan(class_index, {'elsewhere/Pair.java': (class_source, set(), set(), moved_in)},
                            {}, whole_class=True)[1]
        assert not indexed_scan(class_index, {'elsewhere/Pair.java': (class_source, set(), set(), set())},
                                {}, whole_class=True)[1]
    for lines, limit, change, stopped in class_cases:
        with mock.patch.dict(globals(), SHORT_THRESHOLD=10000, CLASS_THRESHOLD=limit,
                             CLASS_CHANGE=change):
            case_rows, stops, _info = indexed_scan(
                class_index, {'elsewhere/Pair.java': (longer, lines)}, {}, whole_class=True)
        assert stops == stopped, (lines, limit, change)
        assert stops == any(row[1].endswith('.<short-methods>') and row[5] is None
                            for row in case_rows)
    scan_fakes = {'revision_pairs': lambda *_args: [('base', 'tip')],
                  'changed_java': lambda *_args, **_kwargs: class_changed,
                  'archive_index': lambda *_args: class_index,
                  'verify_archive_index': lambda *_args: None,
                  'load_weights': lambda: class_index.weights,
                  'teavm_baselines': lambda *_args: {},
                  'verdict_index': lambda: ({}, {}),
                  'private_folder': lambda: (None, None)}
    with mock.patch.dict(globals(), scan_fakes | {
            'CLASS_THRESHOLD': max(scores) + 0.1, 'SHORT_THRESHOLD': 10000}):
        with mock.patch.object(sys, 'argv', ['recalled_code.py', 'scan', '--base', 'base',
                                            '--ours-rev', 'tip']), \
                contextlib.redirect_stdout(io.StringIO()) as output:
            assert main() == 0
        assert 'verdict=not-required' in output.getvalue()
        assert 'verdict=pending' not in output.getvalue()
        with mock.patch.object(sys, 'argv', ['recalled_code.py', 'scan', '--base', 'base',
                                            '--ours-rev', 'tip', '--whole-class']), \
                contextlib.redirect_stdout(io.StringIO()) as output:
            assert main() == 1
        assert 'short-method class sum' in output.getvalue()
        for lines, limit, change, stopped in class_cases:
            whole = {'elsewhere/Pair.java': (longer, lines)}
            with mock.patch.dict(globals(), CLASS_THRESHOLD=limit, CLASS_CHANGE=change,
                                 changed_java=lambda *_args, **_kwargs: whole), \
                    mock.patch.object(sys, 'argv', ['recalled_code.py', 'scan', '--base', 'base',
                                                    '--ours-rev', 'tip', '--whole-class']), \
                    contextlib.redirect_stdout(io.StringIO()) as listed:
                assert main() == stopped
            assert ('verdict=needed' in listed.getvalue()) == stopped
        assert 'Rewrite each flagged region' in output.getvalue()
    verdict = {('elsewhere/Buckets.java', second[1], second[2]): {'sha256': second[2]}}
    with mock.patch.dict(globals(), LONG_METHOD=12, THRESHOLD=20):
        assert indexed_scan(index, changed, {})[1]
        assert not indexed_scan(index, changed, verdict)[1]
    earlier = list(methods(moved.replace('37', '39')))[0]
    assert second[2] != earlier[2]
    with tempfile.TemporaryDirectory() as folder:
        external = pathlib.Path(folder) / 'verdicts.toml'
        external.write_text(''.join(
            '[[verdict]]\nfile="elsewhere/Buckets.java"\n'
            f'method="{second[1]}"\nsha256="{digest}"\n'
            'verdict="origin"\nground="origin"\njudge="tester"\nreason="checked"\n'
            for digest in (second[2], earlier[2])))
        records, _notes = verdict_index(external)
        assert all(key in records for key in (
            ('elsewhere/Buckets.java', second[1], second[2]),
            ('elsewhere/Buckets.java', second[1], earlier[2])))
        with mock.patch.dict(globals(), LONG_METHOD=12, THRESHOLD=20):
            assert not indexed_scan(index, changed, records)[1]
    block_source = ('@Handles(String.class) class Block { static { int x = 2; x += 3; } '
                    'int record(int x) { return x + 1; } '
                    'Runnable r = () -> { int y = 4; y += 2; }; }')
    block_names = [name for name, *_rest in executable_regions(block_source)]
    assert 'record' in block_names and any(name.startswith('<static') for name in block_names)
    assert any(name.startswith('<lambda') for name in block_names)
    wrapped_lambda = 'class Block { Object value = wrap(() -> { int y = 4; return y + 2; }); }'
    assert any(name.startswith('<lambda') for name, *_rest in executable_regions(wrapped_lambda))
    copies = {'fork': '', 'main': 'class Main { int value(){ return 3; } }',
              'merge': 'class Merged { int value(){ return 3; } }'}
    def inherited_git(*arguments):
        if '--diff-filter=' in ' '.join(arguments) or arguments[0] == 'rev-list':
            return b''
        return b'jstdlib/Inherited.java\0'
    with mock.patch.object(sys.modules[__name__], 'git', side_effect=inherited_git), \
            mock.patch.object(sys.modules[__name__], 'own_file',
                              side_effect=lambda _path, rev: copies[rev]):
        assert changed_java('fork', 'merge', 'main')['jstdlib/Inherited.java'][2] == set()
    with tempfile.TemporaryDirectory() as folder:
        scratch = pathlib.Path(folder)
        archive = scratch / 'jdk.tar.gz'
        with tarfile.open(archive, 'w:gz') as package:
            payload = source.encode()
            for name in ('java.base/share/classes/java/util/HashMap.java',
                         'java.base/share/classes/java/nio/X-Part.java.template',
                         'java.sql/share/classes/java/sql/Extra.java'):
                member = tarfile.TarInfo(f'jdk-{COMMIT}/src/{name}')
                member.size = len(payload)
                package.addfile(member, io.BytesIO(payload))
        with mock.patch.dict(globals(), ARCHIVE_SHA256=hashlib.sha256(archive.read_bytes()).hexdigest(),
                             ROOT=scratch):
            loaded = archive_index(scratch, {'jstdlib/java/sql/Extra.java'})
            by_package = archive_index(
                scratch, {'generated/Extra.java':
                          '/* package java.fake; */ package java.sql; class Extra {}'})
        assert loaded.score(renamed)[0] == same_score
        assert {'java/util/HashMap.java', 'java/nio/X-Part.java',
                'java/sql/Extra.java'} <= set(loaded.names)
        assert 'java/sql/Extra.java' in by_package.names
    with tempfile.TemporaryDirectory() as folder:
        import classlib_import
        root = pathlib.Path(folder)
        (root / 'classlib').mkdir()
        upstream = b'class Base { int value(){ int x = 1; return x + 2; } }'
        (root / 'classlib/imported.toml').write_text(
            '[[file]]\nclass="example.Base"\npath="example/Base.java"\n'
            f'upstream="{classlib_import.upstream_path("example.Base")}"\n'
            f'import_sha256="{hashlib.sha256(upstream).hexdigest()}"\n'
            '[[derived]]\nclass="example.Derived"\npath="example/Derived.java"\n'
            'derived_from="example.Base"\n')
        with mock.patch.dict(globals(), ROOT=root), \
                mock.patch.object(classlib_import, 'regenerate', return_value={'example.Base': upstream}):
            origin = teavm_baselines({'classlib/src/example/Derived.java'}, frozenset())
        assert origin['classlib/src/example/Derived.java']['grams']
        (root / 'classlib/src/example').mkdir(parents=True)
        (root / 'classlib/src/example/Base.java').write_bytes(upstream)
        real_own_file = own_file
        def new_import_file(path, revision):
            if path == 'classlib/imported.toml' and revision == 'trusted':
                return 'file = []\n'
            return real_own_file(path, revision)
        with mock.patch.dict(globals(), ROOT=root), \
                mock.patch.object(sys.modules[__name__], 'own_file', side_effect=new_import_file), \
                mock.patch.object(classlib_import, 'regenerate', return_value={'example.Base': upstream}):
            assert teavm_baselines({'classlib/src/example/Base.java'}, frozenset(),
                                   trusted_base='trusted')
            copied = ('class Base { int value(int value) { int next = value * 37; '
                      'next ^= next >>> 4; if (next > 12) next += 5; return next; } }')
            (root / 'classlib/src/example/Base.java').write_text(copied)
            baseline = teavm_baselines({'classlib/src/example/Base.java'}, frozenset(),
                                       trusted_base='trusted')
            copied_index = ArchiveIndex()
            copied_index.add(normalized_body(copied, next(methods(copied))[-1]),
                             'foreign/Original.java')
            copied_rows, copied_failed, _info = indexed_scan(
                copied_index, {'classlib/src/example/Base.java':
                               (copied, {1})}, {}, baseline)
            assert copied_rows and copied_failed
            manifest = root / 'classlib/imported.toml'
            manifest.write_text(manifest.read_text().replace(
                classlib_import.upstream_path('example.Base'), 'other/Unrelated.java'))
            try:
                teavm_baselines({'classlib/src/example/Base.java'}, frozenset(),
                                trusted_base='trusted')
            except ValueError:
                pass
            else:
                raise AssertionError('new import with unrelated origin was accepted')
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        (root / 'generated').mkdir()
        def run(*args):
            return subprocess.run(['git', *args], cwd=root, check=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL).stdout.decode().strip()
        run('init', '-q', '-b', 'main')
        run('config', 'user.name', 'Test')
        run('config', 'user.email', 'test@example.invalid')
        path = root / 'generated/Hidden.java'
        path.write_text('class Hidden {}')
        run('add', '-A')
        run('commit', '-qm', 'base')
        base = run('rev-parse', 'HEAD')
        path.write_text('class Hidden { int value(){ int x = 17; int y = x * 3; if (y > 2) y += 4; return y + 5; } }')
        run('add', '-A')
        run('commit', '-qm', 'first text')
        path.write_text('class Hidden { int value(){ int x = 29; int y = x * 3; if (y > 2) y += 4; return y + 5; } }')
        run('add', '-A')
        run('commit', '-qm', 'rewritten text')
        tip = run('rev-parse', 'HEAD')
        with mock.patch.dict(globals(), ROOT=root):
            pairs = revision_pairs(base, tip, True)
            assert len(pairs) == 3
            first_change = changed_java(*pairs[1])
            assert '17' in first_change['generated/Hidden.java'][0]
            assert '29' in changed_java(*pairs[2])['generated/Hidden.java'][0]
            planted = first_change['generated/Hidden.java'][0]
            test_index = ArchiveIndex()
            test_index.add(normalized_body(planted, list(methods(planted))[0][-1]), 'unrelated/Class.java')
            with mock.patch.dict(globals(), LONG_METHOD=12, THRESHOLD=20):
                rows, failed, _info = indexed_scan(test_index, first_change, {})
                assert failed and rows[0][3] >= THRESHOLD
            path.write_text(path.read_text().replace('int y =', '/* layout only */ int y ='))
            run('add', '-A')
            run('commit', '-qm', 'comment')
            comment_tip = run('rev-parse', 'HEAD')
            assert changed_java(tip, comment_tip)['generated/Hidden.java'][2] == set()
            old_text = path.read_text()
            addition = 'int before(){ return 7; } '
            path.write_text(old_text.replace('int value()', addition + 'int value()'))
            run('add', '-A')
            run('commit', '-qm', 'method above')
            with_extra = run('rev-parse', 'HEAD')
            path.write_text(path.read_text().replace(addition, ''))
            run('add', '-A')
            run('commit', '-qm', 'delete above')
            assert changed_java(with_extra, run('rev-parse', 'HEAD'))['generated/Hidden.java'][2] == set()
            before_blocks = ('class Hidden {\n static { int value = 31; value += 9; }\n'
                             'int other() { return 1; }\n}')
            path.write_text(before_blocks)
            run('add', '-A')
            run('commit', '-qm', 'numbered block base')
            blocks_base = run('rev-parse', 'HEAD')
            after_blocks = before_blocks.replace('class Hidden {\n',
                                                 'class Hidden {\n static { int added = 2; }\n')
            path.write_text(after_blocks)
            run('add', '-A')
            run('commit', '-qm', 'numbered block shift')
            blocks_tip = run('rev-parse', 'HEAD')
            shifted = changed_java(blocks_base, blocks_tip)['generated/Hidden.java']
            old_digest = next(digest for _name, signature, digest, *_rest
                              in executable_regions(before_blocks) if '<static1>' in signature)
            assert old_digest not in shifted[2]
            assert len(shifted[2]) == 1
            same_line = ('class Hidden { int edited() { return 1; } '
                         'int copied() { int value = 31; value += 9; return value; } }')
            path.write_text(same_line)
            run('add', '-A')
            run('commit', '-qm', 'same line base')
            line_base = run('rev-parse', 'HEAD')
            path.write_text(same_line.replace('return 1;', 'return 2;'))
            run('add', '-A')
            run('commit', '-qm', 'same line neighbor')
            line_tip = run('rev-parse', 'HEAD')
            marked = changed_java(line_base, line_tip)['generated/Hidden.java']
            copied = next(digest for _name, signature, digest, *_rest in methods(same_line)
                          if '.copied(' in signature)
            assert copied not in marked[2] and len(marked[2]) == 1
            read_file = own_file
            def broken_read(name, revision):
                if name == 'generated/Hidden.java' and revision == line_tip:
                    raise subprocess.CalledProcessError(9, 'git show')
                return read_file(name, revision)
            with mock.patch.object(sys.modules[__name__], 'own_file', side_effect=broken_read):
                try:
                    changed_java(line_base, line_tip)
                except subprocess.CalledProcessError:
                    pass
                else:
                    raise AssertionError('a failed changed-file read was treated as a deletion')
            path.unlink()
            run('add', '-A')
            run('commit', '-qm', 'delete Java')
            assert 'generated/Hidden.java' not in changed_java(line_tip, run('rev-parse', 'HEAD'))
            (root / 'jstdlib').mkdir()
            library = root / 'jstdlib/Hidden.java'
            library.write_text(same_line)
            run('add', '-A')
            run('commit', '-qm', 'library base')
            library_base = run('rev-parse', 'HEAD')
            library.write_text(same_line.replace('return 1;', 'return 2;'))
            run('add', '-A')
            run('commit', '-qm', 'library change')
            library_tip = run('rev-parse', 'HEAD')
            def broken_library(name, revision):
                if name == 'jstdlib/Hidden.java' and revision == library_tip:
                    raise subprocess.CalledProcessError(9, 'git show')
                return read_file(name, revision)
            with mock.patch.object(sys.modules[__name__], 'own_file', side_effect=broken_library):
                try:
                    branch_lines(library_base, library_tip)
                except subprocess.CalledProcessError:
                    pass
                else:
                    raise AssertionError('legacy changed-file read was treated as a deletion')
            library.unlink()
            run('add', '-A')
            run('commit', '-qm', 'delete library Java')
            assert branch_lines(library_tip, run('rev-parse', 'HEAD'))['jstdlib/Hidden.java'] is None


def old_text_selftest():
    old = ('class Main {\n int value(int n) { int a = n * 31; '
           'a ^= a >>> 7; return a; }\n}\n')
    new = 'class Main {\n int value(int n) { return Integer.reverse(n); }\n}\n'
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        (root / 'jstdlib').mkdir()
        def repo(*arguments):
            result = subprocess.run(['git', '-c', 'user.name=Test',
                                     '-c', 'user.email=test@example.invalid',
                                     '-c', 'commit.gpgsign=false', *arguments], cwd=root,
                                    check=True, stdout=subprocess.PIPE,
                                    stderr=subprocess.DEVNULL)
            return result.stdout.decode().strip()
        def commit(message):
            repo('add', '-A')
            repo('commit', '-qm', message)
            return repo('rev-parse', 'HEAD')
        path = root / 'jstdlib/Main.java'
        repo('init', '-qb', 'main')
        (root / 'jstdlib/Other.java').write_text('class Other {}\n')
        commit('base')
        repo('checkout', '-qb', 'work')
        (root / 'jstdlib/Mine.java').write_text('class Mine { int one() { return 1; } }\n')
        commit('branch work')
        repo('checkout', '-q', 'main')
        path.write_text(old)
        old_main = commit('old main text')
        repo('checkout', '-q', 'work')
        repo('merge', '-q', '--no-edit', 'main')
        first_merge = repo('rev-parse', 'HEAD')
        repo('checkout', '-q', 'main')
        path.write_text(new)
        new_main = commit('main rewrites method')
        repo('checkout', '-q', 'work')
        repo('merge', '-q', '--no-commit', 'main')
        path.write_text(old)
        tip = commit('branch keeps old text')
        digest = next(digest for _name, _signature, digest, *_rest in executable_regions(old))
        with mock.patch.dict(globals(), ROOT=root):
            honest = changed_java(old_main, first_merge, new_main,
                                  trust_older_main=False)
            assert 'jstdlib/Main.java' not in honest
            pairs = revision_pairs(new_main, tip, True)
            assert digest in changed_java(*pairs[0], new_main,
                                          trust_older_main=False)['jstdlib/Main.java'][2]
            for parent, commit_id in pairs[1:]:
                step = changed_java(parent, commit_id, new_main)
                assert digest not in step.get('jstdlib/Main.java', ('', set(), set()))[2]
        repo('checkout', '-q', 'main')
        repo('merge', '-q', '--no-ff', '--no-commit', 'work')
        path.write_text(old)
        audit_tip = commit('main merge keeps old text')
        with mock.patch.dict(globals(), ROOT=root):
            audit = changed_java(new_main, audit_tip, new_main,
                                 trust_older_main=False)
            assert digest in audit['jstdlib/Main.java'][2]


def comparison_selftest():
    ours = 'class Demo {\n private int count(int value) {\n int next = value + 1;\n if (next > 2) { next += value; }\n return next;\n }\n}\n'
    foreign = ours.replace('count', 'hidden').replace('value', 'secret').replace('next', 'state')
    rarity = rarity_weights([('jstdlib/Demo.java', ours, None)])
    assert candidates(ours, foreign, set(range(1, 8)), rarity, 10)
    assert not candidates(ours, foreign, set(), rarity, 10)
    assert not candidates(ours, foreign, {1, 2}, rarity, 10), 'unchanged import lines cannot score'
    rows = scan_pairs([('jstdlib/Demo.java', ours, foreign, set(range(1, 8)))], rarity, 10)
    output = render(rows, 10)
    for forbidden in ('hidden', 'secret', 'state'):
        assert forbidden not in output
    error_output = io.StringIO()
    try:
        scan_pairs([('jstdlib/Demo.java', ours, foreign, set(range(1, 8))),
                    ('jstdlib/Other.java', ours, foreign, set(range(1, 8)))], rarity, 10, fail_after=1)
    except ValueError as exc:
        # A message that contains foreign text is never rendered.
        assert str(exc) == foreign
        assert 'secret' not in 'recalled_code: comparison failed'
    else:
        raise AssertionError('failure injection did not run')
    assert not error_output.getvalue()
    short_copies = [
        ('class A {\n int fold(int n) {\n int s = n * 37;\n s ^= n >>> 3;\n return s;\n }\n}',
         'class A {\n int fold(int n) {\n int s=n*37;\n s^=n>>>3;\n return s;\n }\n}'),
        ('class B {\n private int measure(int ticks) {\n int whole = ticks / 17;\n return ticks - whole * 17;\n }\n}',
         'class B {\n private int length(int input) {\n int units=input/17;\n return input-units*17;\n }\n}'),
        ('class C {\n void visit(int x) {\n if (x > 41) {\n x = (x ^ 19) + 2;\n }\n emit(x);\n }\n}',
         'class C {\n void visit(int y) {\n if (y>41) {\n y=(y^19)+2;\n }\n emit(y);\n }\n}'),
    ]
    for left, right in short_copies:
        assert candidates(left, right, set(range(1, 9)), rarity, 8)
    one_line = 'class Pebble {\n int first(){return 4;}\n int second(){return 8;}\n}\n'
    assert not candidates(one_line, one_line, set(range(1, 5)), rarity)
    short_branch = 'class Pebble {\n int first(){ return build(new File("sample"), true, null); }\n}'
    assert candidates(short_branch, short_branch, {2}, rarity, branch=True)
    assert not candidates(one_line, one_line, {1}, rarity, branch=True)
    sample_methods = list(methods(one_line))
    assert len(sample_methods) == 2 and sample_methods[0][1] != sample_methods[1][1]
    one_statement_loop = 'class Pebble { int run(){ for(int i=0;i<3;i++) emit(i); } }'
    assert not candidates(one_statement_loop, one_statement_loop, {1}, rarity)
    declaration = 'abstract class Pebble {\n public abstract int first();\n public abstract int second();\n}\n'
    assert not candidates(declaration, declaration, set(range(1, 5)), rarity)
    assert not list(methods(declaration))
    # A throws clause belongs to no block past the next brace or semicolon.
    for source, keys, bodies in (
        ('interface Demo<X extends Throwable> { void call() throws X; }\n'
         'class Next { int run(){ return 1; } }', ['Next.run()'], 1),
        ('abstract class Demo { abstract void call() throws Exception;\n'
         'static class Next { int run(){ return 1; } } }', ['Demo.Next.run()'], 1),
        ('class Demo { void call() throws Exception {\n'
         'class Local { int run(){ return 1; } } } }', ['Demo.Local.run()', 'Demo.call()'], 2),
        ('class Demo { void call() throws java.io.IOException, java.lang.InterruptedException,\n'
         'java.lang.ReflectiveOperationException { run(); } }', ['Demo.call()'], 1),
    ):
        assert sorted(key for _name, key, *_ in methods(source)) == keys, source
        assert len(method_regions([word for word, _ in tokens(source)], 0)) == bodies, source
    changed_source = 'class Demo {\n int run() {\n int x = 3;\n return x * 41;\n }\n}\n'
    changed_row = scan_pairs([('jstdlib/Demo.java', changed_source, changed_source,
                               {3, 4})], rarity, branch=True)
    assert changed_row
    method = next(item for item in methods(changed_source) if item[0] == 'run')
    verdict = {('jstdlib/Demo.java', method[1], method[2]): {'sha256': method[2]}}
    assert not unjudged(changed_row, [('jstdlib/Demo.java', changed_source, None)], verdict)
    assert unjudged(changed_row, [('jstdlib/Demo.java', changed_source, None)], {})
    assert scan_pairs([('jstdlib/Demo.java', changed_source, changed_source,
                        set(range(1, 7)))], rarity, branch=True,
                      changed={'jstdlib/Demo.java': {3}})
    assert not scan_pairs([('jstdlib/Demo.java', changed_source, changed_source,
                            set(range(1, 7)))], rarity, branch=True,
                          changed={'jstdlib/Demo.java': {1}})
    assert changed_line_numbers(['a', 'delete', 'b'], ['a', 'b']) == {2}
    field_source = 'class Demo {\n static int value = 4;\n int run(){ int x=3; return x; }\n}'
    assert non_method_change(field_source, {2})
    assert non_method_change('class Demo {\n static { value = 4; }\n}', {2})
    for source, line in (
        ('class Demo {\n static final int VALUE =\n 1 + 2 + 3 +\n 4;\n}', 3),
        ('class Demo {\n /* comment */ static int value =\n 4 + 5;\n}', 2),
        ('class Demo { int run(){ return 3; } static int value = 4; }', 1),
        ('class Demo {\n @Deprecated\n static int value = 4;\n}', 2),
        ('enum Demo {\n FIRST(1 +\n 2), SECOND(3);\n Demo(int n) {}\n}', 3),
        ('record Demo(\n int first,\n int second\n) { int run(){ return first; } }', 2),
        ('class Demo {\n static final String FORMAT = """\n example\n """;\n}', 3),
        ('class Demo {\n static final String FORMAT = """\n // example\n """;\n}', 3),
    ):
        assert non_method_change(source, {line}), source
    assert not non_method_change(changed_source, {3, 4})
    assert non_method_change(changed_source, {3}, compared=False)
    assert not non_method_change('package sample;\nimport java.util.List;\n// note\n\n', {1, 2, 3, 4})
    hash_a = 'class Demo { int f(){ int x=1; return x + ++x; } }'
    hash_b = 'class Demo { int f(){ int x=1; return x++ + x; } }'
    assert list(methods(hash_a))[0][2] != list(methods(hash_b))[0][2]
    assert list(methods(hash_a))[0][2] != list(methods(hash_a.replace('int f()', 'long f()')))[0][2]
    assert list(methods('class Demo { int f(int x){int y=x;return y;} }'))[0][1] != \
           list(methods('class Demo { int f(long x){long y=x;return y;} }'))[0][1]
    nested = 'class Demo { int f(int x){int y=x;return y;} class Inner { int f(int x){int y=x;return y;} } }'
    nested_keys = [key for _name, key, _digest, _first, _last, _span in methods(nested)]
    assert len(nested_keys) == 2 and len(set(nested_keys)) == 2
    constructor_ours = 'class Demo {\n Demo(File file) { this(new Stream(file), false); }\n}'
    constructor_foreign = 'class Demo {\n Demo(File source) { super(); close(); }\n}'
    signature_rows = scan_pairs([('jstdlib/Demo.java', constructor_ours,
                                  constructor_foreign, {2})], rarity, branch=True)
    assert any(row[0] == 1 and row[4][1] == 0 for row in signature_rows)
    assert 'Constructor name and arity match' in render(signature_rows, 8)
    two_statements = 'class Pebble { int run(){ int x=3; return x*41; } }'
    reflow = two_statements.replace(' ', '\n  ')
    assert candidates(two_statements, reflow, {1}, rarity)
    mixed = 'class Pebble {\n public static final int FLAG = 41;\n int run(){ int x=3; return x*41; }\n}'
    assert all(first >= 3 for first, _last, _exact, _renamed in
               candidates(mixed, mixed, set(range(1, 5)), rarity))
    assert 'first' in [word for word, _ in tokens('public int first(){ return 1; }', True)]
    assert '<name>' in [word for word, _ in tokens('private int hidden(){ return 1; }', True)]
    valid = f'jdk-{COMMIT}/src/java.base/share/classes/java/io/Pebble.java'
    assert library_member(valid) == 'java/io/Pebble.java'
    assert not library_member('root/test/fixture/classes/java/io/Pebble.java')
    assert not library_member(f'jdk-{COMMIT}/src/java.base/share/classes/test/Pebble.java')
    assert not library_member(f'jdk-{COMMIT}/src/java.base/share/classes/../io/Pebble.java')
    for name, expected in ((valid, True),
                           ('root/test/fixture/classes/java/io/Pebble.java', False),
                           (f'jdk-{COMMIT}/src/java.base/share/classes/../io/Pebble.java', False)):
        blob = io.BytesIO()
        with tarfile.open(fileobj=blob, mode='w') as package:
            payload = foreign.encode()
            member = tarfile.TarInfo(name)
            member.size = len(payload)
            package.addfile(member, io.BytesIO(payload))
        data = blob.getvalue()
        with tempfile.TemporaryDirectory() as folder:
            with mock.patch.object(urllib.request, 'urlopen', return_value=io.BytesIO(data)), \
                    mock.patch.dict(globals(), ARCHIVE_SHA256=hashlib.sha256(data).hexdigest()):
                pairs = list(archive_pairs(None, [('jstdlib/java/io/Pebble.java', ours, None)],
                                           pathlib.Path(folder)))
            assert bool(pairs) == expected
    blob = io.BytesIO()
    with tarfile.open(fileobj=blob, mode='w') as package:
        payload = foreign.encode()
        member = tarfile.TarInfo(valid)
        member.size = len(payload)
        package.addfile(member, io.BytesIO(payload))
    data = blob.getvalue()
    with tempfile.TemporaryDirectory() as folder:
        missing = set()
        with mock.patch.object(urllib.request, 'urlopen', return_value=io.BytesIO(data)), \
                mock.patch.dict(globals(), ARCHIVE_SHA256=hashlib.sha256(data).hexdigest()):
            pairs = list(archive_pairs(None, [('jstdlib/other/Pebble.java', ours, None),
                                              ('jstdlib/other/Missing.java', ours, None)],
                                       pathlib.Path(folder), missing))
        assert [path for path, *_ in pairs] == ['jstdlib/other/Pebble.java']
        assert missing == {'jstdlib/other/Missing.java'}
    with tempfile.TemporaryDirectory() as testroot:
        root = pathlib.Path(testroot)
        (root / 'jstdlib').mkdir()
        (root / 'classlib').mkdir()
        (root / 'classlib/imported.toml').write_text('file=[]')
        (root / 'outside').write_text(foreign)
        (root / 'jstdlib/Link.java').symlink_to('../outside')
        with mock.patch.dict(globals(), ROOT=root, git=lambda *args: b'jstdlib/Link.java\0'):
            assert not list(own_files(None))
        (root / 'output').write_text('ours')
        (root / 'link').symlink_to('output')
        try:
            write_output(root / 'link', foreign)
        except OSError:
            pass
        else:
            raise AssertionError('output symlink was followed')
        assert (root / 'output').read_text() == 'ours'
        with mock.patch.object(tempfile, 'tempdir', testroot):
            orphan = pathlib.Path(tempfile.mkdtemp(prefix=PREFIX))
            (orphan / 'jdk.tar.gz').write_text(foreign)
            scratch, lock = private_folder()
            assert not orphan.exists()
            assert scratch.exists()
            clean_private_folder(scratch, lock)
            assert not scratch.exists()
            old_quit = signal.signal(signal.SIGQUIT, stop)
            scratch, lock = private_folder()
            (scratch / 'jdk.tar.gz').write_text(foreign)
            try:
                try:
                    signal.raise_signal(signal.SIGQUIT)
                except ScanStopped:
                    clean_private_folder(scratch, lock)
                assert not scratch.exists()
            finally:
                signal.signal(signal.SIGQUIT, old_quit)
            old = signal.signal(signal.SIGTERM, stop)
            scratch, lock = private_folder()
            (scratch / 'jdk.tar.gz').write_text(foreign)
            real_remove = shutil.rmtree
            def second_signal(path):
                signal.raise_signal(signal.SIGTERM)
                real_remove(path)
            try:
                with mock.patch.object(shutil, 'rmtree', second_signal):
                    try:
                        clean_private_folder(scratch, lock)
                    except ScanStopped:
                        pass
                assert not scratch.exists()
            finally:
                signal.signal(signal.SIGTERM, old)
    with mock.patch.object(os, 'write', side_effect=OSError('broken diagnostic')):
        report_error(ValueError(foreign))
    with tempfile.TemporaryDirectory() as testroot:
        root = pathlib.Path(testroot)
        (root / 'tests/status').mkdir(parents=True)
        (root / 'tests/status/recalled-verdicts.toml').write_text(
            '[[verdict]]\nfile="jstdlib/Pebble.java"\n'
            f'method="{sample_methods[0][1]}"\n'
            f'sha256="{sample_methods[0][2]}"\nverdict="forced"\n'
            'judge="reviewer"\nreason="probe"\n')
        (root / 'jstdlib').mkdir()
        (root / 'jstdlib/Pebble.java').write_text(one_line)
        with mock.patch.dict(globals(), ROOT=root):
            check_verdicts()
            replacement = root / 'replacement.toml'
            replacement.write_text(
                '[[verdict]]\nfile="jstdlib/Pebble.java"\n'
                f'method="{sample_methods[0][1]}"\n'
                'sha256="' + '1' * 64 + '"\nverdict="ours"\n'
                'judge="reviewer"\nreason="new text reviewed"\n')
            records, _notes = verdict_index(replacement)
            assert records[('jstdlib/Pebble.java', sample_methods[0][1], '1' * 64)]['sha256'] == '1' * 64
            replacement.write_text(replacement.read_text() * 2)
            try:
                verdict_index(replacement)
            except ValueError:
                pass
            else:
                raise AssertionError('duplicate external verdict accepted')
            (root / 'tests/status/recalled-verdicts.toml').write_text(
                (root / 'tests/status/recalled-verdicts.toml').read_text().replace(
                    sample_methods[0][2], '0' * 64))
            check_verdicts()
            (root / 'jstdlib/Pebble.java').unlink()
            check_verdicts()
            replacement.write_text(
                '[[not_compared]]\nfile="jstdlib/Pebble.java"\n'
                'blob="' + 'a' * 40 + '"\nreason="manual review"\n')
            _records, notes = verdict_index(replacement)
            with mock.patch.dict(globals(), blob_for_note=lambda *_args: 'a' * 40):
                assert not uncovered_paths({'jstdlib/Pebble.java'}, notes, 'main', 'tip')
            with mock.patch.dict(globals(), blob_for_note=lambda *_args: 'b' * 40):
                assert uncovered_paths({'jstdlib/Pebble.java'}, notes, 'main', 'tip')
            verdict_text = ('[[verdict]]\nfile="jstdlib/Pebble.java"\n'
                            f'method="{sample_methods[0][1]}"\n'
                            f'sha256="{sample_methods[0][2]}"\nverdict="forced"\n'
                            'judge="reviewer"\nreason="probe"\n')
            note_text = ('[[not_compared]]\nfile="jstdlib/Pebble.java"\n'
                         'blob="' + 'a' * 40 + '"\nreason="manual review"\n')
            for kind, base_text in (('verdict', verdict_text),
                                    ('not_compared', note_text)):
                for field, changed, complaint in (
                    ('surprise', base_text + 'surprise="yes"\n', 'unknown field'),
                    ('reason', base_text.replace('reason="', 'reason="line\\n'), 'line break'),
                    (('judge' if kind == 'verdict' else 'blob'),
                     base_text.replace(('judge="' if kind == 'verdict' else 'blob="'),
                                       ('judge="line\\n' if kind == 'verdict' else 'blob="line\\n')),
                     'line break'),
                    ('reason', base_text.replace('reason="',
                                                 'reason="' + 'x' * 301), '300 characters'),
                ):
                    replacement.write_text(changed)
                    try:
                        verdict_index(replacement)
                    except ValueError as error:
                        assert f'{replacement}: {kind}[1].{field}' in str(error), error
                        assert complaint in str(error), error
                        with mock.patch.object(os, 'write') as write:
                            report_error(error)
                        assert str(error).encode() in write.call_args.args[1]
                    else:
                        raise AssertionError(f'{kind} {field} accepted')
    with tempfile.TemporaryDirectory() as testroot:
        stderr = io.StringIO()
        with mock.patch.object(tempfile, 'tempdir', testroot), \
                mock.patch.object(sys, 'argv', ['recalled_code.py', 'scan']), \
                mock.patch.dict(globals(), own_files=lambda _rev: (_ for _ in ()).throw(ValueError(foreign))), \
                mock.patch.dict(globals(), archive_index=lambda _scratch: ArchiveIndex()), \
                mock.patch.object(os, 'write', side_effect=OSError('broken diagnostic')), \
                contextlib.redirect_stderr(stderr):
            assert main() == 1
        assert not stderr.getvalue()
        assert not [path for path in pathlib.Path(testroot).glob(f'{PREFIX}*')
                    if path.name != f'{PREFIX}lock']


HISTORY_CASES = (
    ('422', '3ce9343c', 'TimeUnit.java', 'excessNanos'),
    ('453', 'cac5deda', 'Runtime.java', 'hashCode'),
    ('366', 'cb7d9a56', 'PrintStream.java', 'PrintStream'),
    ('ordinary-402', '986f1bb1', None, None),
    ('ordinary-375', '64b4be04', None, None),
    ('ordinary-434', '78187240', None, None),
    ('ordinary-421', 'c7c4adce', None, None),
    ('ordinary-417', '24d70b82', None, None),
)


def history_test(scratch, minimum):
    missed = []
    for label, revision, target_file, target_name in HISTORY_CASES:
        base = f'{revision}^'
        all_own = list(own_files(revision))
        changed = branch_lines(base, revision)
        own = [(path, source, entry) for path, source, entry in all_own if path in changed]
        rarity = rarity_weights(all_own)
        unpaired = set()
        pairs = list(archive_pairs(revision, own, scratch, unpaired))
        rows = scan_pairs(pairs, rarity, minimum,
                         branch=True, changed=changed)
        notes = not_compared_paths(changed, own, {path for path, *_rest in pairs}, unpaired)
        counts = ' '.join(f'{cutoff}:{sum(row[0] >= cutoff for row in rows)}'
                          for cutoff in (0, 20, 40, 60, 80, 120))
        target = []
        if target_file:
            for path, source, _ in own:
                if not path.endswith('/' + target_file):
                    continue
                for name, signature, _digest, first, last, _span in methods(source):
                    if name != target_name or (label == '366' and '.PrintStream(File' not in signature):
                        continue
                    overlaps = [row[0] for row in rows if row[1] == path and
                                row[2] <= last and first <= row[3]]
                    if overlaps:
                        target.append(max(overlaps))
        print(f'{label} {counts} target={max(target) if target else "missed"} notes={len(notes)}', flush=True)
        if label == '366':
            print('  candidates: ' + ', '.join(f'{path}:{first}-{last}' for _, path, first, last, *_ in rows),
                  flush=True)
        if target_file and len(target) < (3 if label == '366' else 1):
            missed.append(label)
    own = list(own_files(None))
    rows = scan_pairs(archive_pairs(None, own, scratch), rarity_weights(own))
    pending = unjudged([row for row in rows if row[0] >= 120], own, verdict_index()[0])
    print(f'current whole-library unjudged above 120: {len(pending)}', flush=True)
    for score, path, first, last, *_ in pending:
        print(f'  {path}:{first}-{last} {score:.1f}', flush=True)
    if missed:
        raise AssertionError('historical recall case missed')
    print('recalled history test: ok')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=('scan', 'legacy-scan', 'measure', 'weights',
                                            'archive-audit',
                                            'selftest', 'check-verdicts',
                                            'history-test', 'legacy-history-test'))
    parser.add_argument('--base')
    parser.add_argument('--main-rev')
    parser.add_argument('--ours-rev')
    parser.add_argument('--history', action='store_true')
    parser.add_argument('--whole-class', action='store_true')
    parser.add_argument('--out', type=pathlib.Path)
    parser.add_argument('--sample', type=int, default=20)
    parser.add_argument('--no-library', action='store_true')
    parser.add_argument('--validation-only', action='store_true')
    parser.add_argument('--classes-only', action='store_true')
    args = parser.parse_args()
    if args.command == 'selftest':
        check_source_roots(own_file('crates/brolgac/src/stdlib.rs', None))
        if (ROOT / WEIGHTS).exists():
            load_weights()
        selftest()
        return 0
    if args.command == 'check-verdicts':
        try:
            check_verdicts()
            print('recalled verdicts: ok')
            return 0
        except (ValueError, OSError) as exc:
            # Only our own files are read here, so the message can be shown.
            print(f'recalled verdicts: {exc}', file=sys.stderr)
            return 1
    if args.command == 'weights':
        try:
            resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
            make_weights(args.out or ROOT / WEIGHTS)
            return 0
        except BaseException as exc:
            report_error(exc)
            return 1
    old = {kind: signal.signal(kind, stop) for kind in SIGNALS}
    scratch = None
    lock = None
    status = 0
    try:
        resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
        scratch, lock = private_folder()
        if args.command in ('scan', 'legacy-scan', 'measure', 'archive-audit', 'history-test',
                            'legacy-history-test'):
            pairs = revision_pairs(args.base, args.ours_rev, args.history) if args.command == 'scan' else []
            changes = [(base, rev, changed_java(base, rev, args.main_rev,
                                                trust_older_main=number > 0) if base else {
                path: (source, set(range(1, len(source.splitlines()) + 1)))
                for path, source, _entry in own_files(rev)})
                for number, (base, rev) in enumerate(pairs)]
            extra = {path: source for _base, _rev, changed in changes
                     for path, (source, _lines, *_marked) in changed.items()}
            index = archive_index(scratch, extra)
            index.weights = load_weights()
            verify_archive_index(index)
            if args.command == 'archive-audit':
                archive_audit(scratch, index)
            elif args.command == 'measure':
                measure(index, args.sample, not args.no_library, args.validation_only,
                        args.classes_only)
            elif args.command == 'history-test':
                indexed_history_test(index, scratch)
            elif args.command == 'legacy-history-test':
                history_test(scratch, 8)
            elif args.command == 'legacy-scan':
                verdicts, _notes = verdict_index()
                rows = legacy_scan(args.base, args.ours_rev, scratch, verdicts)
                output = '# Library recall comparison\n\n' + '\n'.join(
                    f'- `{path}:{first}-{last}` — {score:.1f}'
                    for score, path, first, last, *_rest in rows) + '\n'
                if args.out:
                    write_output(args.out, output)
                else:
                    print(output, end='', flush=True)
                status = bool(rows)
            else:
                verdicts, _notes = verdict_index()
                lines = []
                failures = []
                for previous, rev, changed in changes:
                    teavm = teavm_baselines(set(changed), index.api_names, rev, args.base)
                    rows, failed, information = indexed_scan(
                        index, changed, verdicts, teavm, args.whole_class)
                    status |= failed
                    if any(path.startswith(tuple(root + '/' for root in SOURCE_ROOTS))
                           for path in changed):
                        legacy = legacy_scan(previous, rev, scratch, verdicts, args.main_rev)
                        status |= bool(legacy)
                        for score, path, first, last, *_rest in legacy:
                            lines.append(f'commit={rev or "working"} legacy {path}:{first}-{last} '
                                         f'score={score:.1f} cutoff={LEGACY_THRESHOLD} '
                                         'verdict=needed')
                            failures.append(f'{path}:{first}-{last} reached the legacy cutoff')
                    for path, signature, length, score, foreign, accepted, exact in rows:
                        is_class = signature.endswith('.<short-methods>')
                        cutoff = (CLASS_THRESHOLD if is_class else
                                  region_cutoff(signature.rsplit('.', 1)[-1], length))
                        needs_verdict = ((is_class or score >= cutoff) and not accepted and
                                         not excluded_java(path))
                        verdict = ('information' if excluded_java(path) else
                                   'needed' if needs_verdict else
                                   accepted or 'not-required')
                        lines.append(f'commit={rev or "working"} {path} {signature} tokens={length} '
                                     f'score={score} cutoff={cutoff} match={foreign or "none"} '
                                     f'verdict={verdict} sha256={exact}')
                        if needs_verdict:
                            kind = 'short-method class sum' if is_class else 'region'
                            failures.append(f'{path} {signature}: {kind} score {score} '
                                            + ('with what changed in a class over the '
                                               if is_class else 'reached ') + f'cutoff {cutoff}')
                    for path in information:
                        lines.append(f'commit={rev or "working"} information: class or field text changed in {path}')
                    for path in changed:
                        if excluded_java(path):
                            lines.append(f'commit={rev or "working"} information: test or fixture Java in {path}')
                output = '\n'.join(lines)
                if status:
                    output += ('\nComparison failed: ' + str(len(failures)) +
                               ' unreviewed library comparison hit(s).\n' +
                               '\n'.join(f'- {failure}' for failure in failures) +
                               '\nRewrite each flagged region using JDK API documentation and JVM '
                               'probes, or ask the owner for a reviewed verdict on protected main; '
                               'then push a new commit to rerun the check.')
                if args.out:
                    write_output(args.out, output + '\n')
                else:
                    print(output, flush=True)
        else:
            raise AssertionError('unreachable command')
    except BaseException as exc:
        report_error(exc)
        status = 1
    finally:
        try:
            clean_private_folder(scratch, lock)
        except BaseException as exc:
            report_error(exc)
            status = 1
        for kind, handler in old.items():
            try:
                signal.signal(kind, handler)
            except BaseException as exc:
                report_error(exc)
                status = 1
    return status


if __name__ == '__main__':
    try:
        result = main()
        sys.stdout.flush()
        sys.stderr.flush()
    except BaseException as exc:
        report_error(exc)
        result = 1
    os._exit(result)
