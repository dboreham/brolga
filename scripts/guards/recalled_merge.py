#!/usr/bin/env python3
"""Compare an immutable library branch with the trusted main scanner.

Usage: recalled_merge.py check BRANCH --base REV
       recalled_merge.py selftest
Run this from a clean main checkout on a build host with network access.
"""

import argparse
import contextlib
import io
import os
import pathlib
import re
import subprocess
import sys
import tempfile
from unittest import mock

import recalled_code

ROOT = pathlib.Path(__file__).resolve().parents[2]
VERDICTS = 'tests/status/recalled-verdicts.toml'
WEIGHTS = 'tests/status/recalled-weights.json'
SCANNER = ('scripts/guards', 'CODEOWNERS', 'crates/brolgac/src/stdlib.rs')


def git(*args, check=True):
    return subprocess.run(['git', *args], cwd=ROOT, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, check=check)


def paths(base, tip):
    return {os.fsdecode(name) for name in git('diff', '--no-renames', '--name-only',
                                             '-z', base, tip, '--').stdout.split(b'\0') if name}


def changed(base, tip, *names):
    return git('diff', '--quiet', base, tip, '--', *names, check=False).returncode != 0


def branch_owned_change(fork, main, tip, *names):
    def blob(revision, name):
        result = git('rev-parse', '--verify', f'{revision}:{name}', check=False)
        return result.stdout if result.returncode == 0 else None
    return any(blob(tip, name) not in (blob(fork, name), blob(main, name)) for name in names)


def linked_entries(revision):
    entries = set()
    for item in git('ls-tree', '-rz', revision).stdout.split(b'\0'):
        if item and item.split(b' ', 1)[0] in (b'120000', b'160000'):
            metadata, path = item.split(b'\t', 1)
            entries.add((path, metadata))
    return entries


def branch_commits(base, tip):
    return git('rev-list', '--reverse', f'{base}..{tip}').stdout.decode().splitlines()


def java_changed(base, tip):
    return any(name.endswith('.java') for name in paths(base, tip))


def check(branch, base, after_merge=False):
    if git('rev-parse', 'HEAD').stdout != git('rev-parse', 'main').stdout:
        raise ValueError('run from a main checkout')
    if git('diff', '--quiet', 'HEAD', '--', *SCANNER, VERDICTS, WEIGHTS, check=False).returncode:
        raise ValueError('main scanner or verdicts have local edits')
    tip = git('rev-parse', '--verify', f'{branch}^{{commit}}').stdout.decode().strip()
    baseline = git('rev-parse', '--verify', f'{base}^{{commit}}').stdout.decode().strip()
    fork = baseline if after_merge else git('merge-base', baseline, tip).stdout.decode().strip()
    commits = branch_commits(fork, tip)
    if after_merge:
        steps = git('rev-list', '--first-parent', f'{baseline}..{tip}').stdout.decode().splitlines()
        for step in steps:
            message = git('log', '-1', '--format=%B', step).stdout.decode()
            if re.search(r'\[(?:skip ci|ci skip|no ci|skip actions|actions skip)\]|skip-checks:\s*true',
                         message, re.I):
                print('recalled merge: first-parent step skipped CI', file=sys.stderr)
                return 1
    old_links = linked_entries(fork) | (set() if after_merge else linked_entries(baseline))
    for commit in [*commits, tip]:
        if linked_entries(commit) - old_links:
            print('recalled merge: branch introduces a link or gitlink', file=sys.stderr)
            return 1
        if branch_owned_change(fork, baseline, commit, 'crates/brolgac/src/stdlib.rs'):
            source = git('show', f'{commit}:crates/brolgac/src/stdlib.rs').stdout.decode()
            recalled_code.check_source_roots(source)
    library = java_changed(fork, tip)
    for commit in commits:
        parents = git('rev-list', '--parents', '-n', '1', commit).stdout.decode().split()
        if len(parents) > 1:
            library |= java_changed(parents[1], commit)
    scanner_changed = branch_owned_change(fork, baseline, tip, *SCANNER)
    workflow_changed = branch_owned_change(fork, baseline, tip, '.github/workflows/compare-openjdk.yml',
                               '.github/workflows/compare-openjdk-main.yml',
                               'scripts/guards/github_checks.py')
    verdicts_changed = branch_owned_change(fork, baseline, tip, VERDICTS)
    weights_changed = branch_owned_change(fork, baseline, tip, WEIGHTS)
    print(f'base={baseline} fork={fork} tip={tip} library_changed={str(library).lower()} '
          f'scanner_changed={str(scanner_changed).lower()} '
          f'workflow_changed={str(workflow_changed).lower()} '
          f'verdicts_changed={str(verdicts_changed).lower()} '
          f'weights_changed={str(weights_changed).lower()}', flush=True)
    if (verdicts_changed or weights_changed) and not after_merge:
        print('recalled merge: branch changes protected comparison data', file=sys.stderr)
        return 1
    if not library:
        return 0
    result = subprocess.run([sys.executable, str(ROOT / 'scripts/guards/recalled_code.py'),
                             'scan', '--base', fork, '--ours-rev', tip, '--history',
                             *(['--whole-class'] if after_merge else []),
                             '--main-rev', baseline], cwd=ROOT, check=False)
    return result.returncode


def selftest():
    real_run = subprocess.run
    with tempfile.TemporaryDirectory() as folder:
        root = pathlib.Path(folder)
        (root / 'jstdlib').mkdir()
        (root / 'tests/status').mkdir(parents=True)
        (root / 'scripts/guards').mkdir(parents=True)
        (root / 'crates/brolgac/src').mkdir(parents=True)
        (root / 'crates/brolgac/src/stdlib.rs').write_text(
            'pub const SOURCE_ROOTS: [&str; 2] = ["jstdlib", "classlib/src"];\n')
        (root / VERDICTS).write_text('')
        (root / 'scripts/guards/recalled_code.py').write_text('')
        (root / 'jstdlib/Thing.java').write_text('class Thing {}')
        def setup(*args):
            return real_run(['git', *args], cwd=root, check=True, capture_output=True).stdout.decode().strip()
        setup('init', '-q', '-b', 'main')
        setup('config', 'user.name', 'Test')
        setup('config', 'user.email', 'test@example.invalid')
        setup('add', '-A')
        setup('commit', '-qm', 'base')
        base = setup('rev-parse', 'HEAD')
        setup('checkout', '-qb', 'topic')
        (root / 'jstdlib/Café.java').write_text('class Cafe {}')
        (root / 'generated').mkdir()
        (root / 'generated/Moved.java').write_text('class Moved {}')
        setup('add', '-A')
        setup('commit', '-qm', 'library')
        tip = setup('rev-parse', 'HEAD')
        assert 'jstdlib/Café.java' in paths_for_test(root, base, tip)
        assert 'generated/Moved.java' in paths_for_test(root, base, tip)
        setup('checkout', '-q', 'main')
        seen = []
        def run(command, *args, **kwargs):
            if command[0] == sys.executable and command[1].endswith('recalled_code.py'):
                seen.append(command)
                return subprocess.CompletedProcess(command, 0)
            return real_run(command, *args, **kwargs)
        with mock.patch.dict(globals(), ROOT=root), mock.patch.object(subprocess, 'run', side_effect=run):
            with contextlib.redirect_stdout(io.StringIO()) as output:
                assert check('topic', 'main') == 0
            assert f'tip={tip}' in output.getvalue()
            assert seen[-1][3:7] == ['--base', base, '--ours-rev', tip]
            assert '--history' in seen[-1]
            assert '--min-score' not in seen[-1]
            assert '--verdicts' not in seen[-1]
        setup('checkout', '-q', 'topic')
        (root / VERDICTS).write_text('[[verdict]]\n')
        setup('add', VERDICTS)
        setup('commit', '-qm', 'self verdict')
        setup('checkout', '-q', 'main')
        with mock.patch.dict(globals(), ROOT=root):
            with contextlib.redirect_stdout(io.StringIO()):
                assert check('topic', 'main') == 1
        setup('checkout', '-qb', 'moved', base)
        setup('mv', 'jstdlib/Thing.java', 'jstdlib/Other.java')
        setup('commit', '-qm', 'move')
        moved = setup('rev-parse', 'HEAD')
        assert paths_for_test(root, base, moved) == {'jstdlib/Thing.java', 'jstdlib/Other.java'}
        setup('checkout', '-qb', 'linked', base)
        (root / 'jstdlib/linked').symlink_to('../generated')
        setup('add', '-A')
        setup('commit', '-qm', 'link')
        setup('checkout', '-q', 'main')
        with mock.patch.dict(globals(), ROOT=root):
            assert check('linked', 'main') == 1
        setup('checkout', '-qb', 'transient', base)
        (root / 'jstdlib/transient').symlink_to('../generated')
        setup('add', '-A')
        setup('commit', '-qm', 'temporary link')
        (root / 'jstdlib/transient').unlink()
        (root / 'jstdlib/Thing.java').write_text('class Thing { int changed(){ return 7; } }')
        setup('add', '-A')
        setup('commit', '-qm', 'remove link')
        setup('checkout', '-q', 'main')
        with mock.patch.dict(globals(), ROOT=root):
            assert check('transient', 'main') == 1
        setup('checkout', '-qb', 'behind', base)
        (root / 'jstdlib/Branch.java').write_text('class Branch { int changed(){ return 3; } }')
        setup('add', '-A')
        setup('commit', '-qm', 'branch Java')
        setup('checkout', '-q', 'main')
        (root / 'jstdlib/Main.java').write_text('class Main { int inherited(){ return 5; } }')
        (root / VERDICTS).write_text('[[verdict]]\n')
        setup('add', '-A')
        setup('commit', '-qm', 'main Java and verdict')
        main_tip = setup('rev-parse', 'HEAD')
        with mock.patch.dict(globals(), ROOT=root), \
                mock.patch.object(subprocess, 'run', side_effect=run):
            with contextlib.redirect_stdout(io.StringIO()):
                assert check('behind', 'main') == 0
            assert seen[-1][-2:] == ['--main-rev', main_tip]
        setup('checkout', '-q', 'behind')
        setup('merge', '-q', '--no-edit', 'main')
        merged = setup('rev-parse', 'HEAD')
        setup('checkout', '-q', 'main')
        with mock.patch.dict(recalled_code.__dict__, ROOT=root):
            inherited = recalled_code.changed_java(base, merged, main_tip)
        assert inherited['jstdlib/Main.java'][2] == set()
        assert inherited['jstdlib/Branch.java'][2]
        with mock.patch.dict(globals(), ROOT=root), \
                mock.patch.object(subprocess, 'run', side_effect=run):
            with contextlib.redirect_stdout(io.StringIO()):
                assert check('behind', base, after_merge=True) == 0
            assert '--whole-class' in seen[-1]
            assert seen[-1][-2:] == ['--main-rev', base]
        (root / 'jstdlib/Main.java').write_text('class Main { int inherited(){ return 7; } }')
        setup('add', '-A')
        setup('commit', '-qm', 'main rewrites inherited Java')
        rewritten_main = setup('rev-parse', 'HEAD')
        with mock.patch.dict(recalled_code.__dict__, ROOT=root):
            stale = recalled_code.changed_java(base, merged, rewritten_main)
        assert stale['jstdlib/Main.java'][2] == set()
        assert stale['jstdlib/Branch.java'][2]
        inner = 'class Two { static class In { %s } %s }'
        value, other = 'int value(){ return 3; }', 'int other(){ return 5; }'
        (root / 'jstdlib/Two.java').write_text(inner % (value, other))
        setup('add', '-A')
        setup('commit', '-qm', 'two classes')
        (root / 'jstdlib/Two.java').write_text(inner % ('', other + value))
        setup('commit', '-qam', 'a method moves to the outer class')
        with mock.patch.dict(recalled_code.__dict__, ROOT=root):
            _text, _lines, new_text, new_in_class = recalled_code.changed_java(
                'HEAD^', 'HEAD')['jstdlib/Two.java']
        assert new_text == set() and [owner for owner, _digest in new_in_class] == ['Two']
        setup('checkout', '-qb', 'skipped', base)
        (root / 'docs.txt').write_text('changed')
        setup('add', '-A')
        setup('commit', '-qm', '[skip ci] hidden push')
        setup('checkout', '-q', 'main')
        with mock.patch.dict(globals(), ROOT=root):
            assert check('skipped', 'main', after_merge=True) == 1
    with mock.patch.object(sys, 'argv', ['recalled_merge.py', 'check', 'selftest']), \
            mock.patch.dict(globals(), check=lambda *args: 7):
        assert main() == 7
    print('recalled merge selftest: ok')


def paths_for_test(root, base, tip):
    with mock.patch.dict(globals(), ROOT=root):
        return paths(base, tip)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    check_command = commands.add_parser('check')
    check_command.add_argument('branch')
    check_command.add_argument('--base', default='main')
    check_command.add_argument('--after-merge', action='store_true')
    commands.add_parser('selftest')
    args = parser.parse_args()
    if args.command == 'selftest':
        selftest()
        return 0
    try:
        return check(args.branch, args.base, args.after_merge)
    except (OSError, subprocess.CalledProcessError, ValueError):
        print('recalled merge: comparison failed', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
