#!/usr/bin/env python3
"""Check the GitHub trust boundaries and CODEOWNERS; no YAML package is needed."""

import hashlib
import pathlib
import re
import sys

from weaker_check import PROTECTED

ROOT = pathlib.Path(__file__).resolve().parents[2]
PIN = re.compile(r"^[a-f0-9]{40}$")
# The SHA-256 of each comparison workflow. YAML writes one thing in many ways, so the rules below
# can miss a step or a condition. A change to a workflow changes its line here too.
COMPARISON_SHA256 = "ffbdf2410c82a3568f43ea1ff503ca100beab6463d9f101f710e9a4827d42ebd"
MAIN_COMPARISON_SHA256 = "a084f0953b0011c2ce90c5eb464eb29cac918eb505fd0f4b79af614cb8dbd1dd"


def section(source, name, indent=0):
    lines = source.splitlines()
    heading = ' ' * indent + name + ':'
    starts = [i for i, line in enumerate(lines) if line == heading]
    if len(starts) != 1:
        raise ValueError(f"expected one {name} section")
    start = starts[0]
    end = next((i for i in range(start + 1, len(lines))
                if lines[i].strip() and not lines[i].lstrip().startswith('#')
                and len(lines[i]) - len(lines[i].lstrip()) <= indent), len(lines))
    return '\n'.join(lines[start + 1:end])


def check_workflow(source, kind):
    event = section(source, 'on')
    if kind == 'pull_request':
        if not re.fullmatch(r'\s*pull_request:\s*', event):
            raise ValueError('pull request event must be the only trigger')
    elif kind == 'comparison':
        if not re.fullmatch(r'\s*pull_request:\s*\n\s*branches: \[main\]\s*', event):
            raise ValueError('comparison must run on every pull request to main')
    if 'secrets.' in source or 'pull_request_target' in source or 'workflow_run' in source:
        raise ValueError('untrusted event or secret reference')
    uses = re.findall(r'^\s+-?\s*uses:\s*(\S+)', source, re.M)
    if not uses or any('@' not in action or not PIN.fullmatch(action.rsplit('@', 1)[1]) for action in uses):
        raise ValueError('every action must be pinned to a full commit')
    if 'actions/cache@' in source or 'cache:' in source:
        raise ValueError('shared caches are forbidden')
    lines = source.splitlines()
    for index, line in enumerate(lines):
        match = re.match(r'^(\s*)run:\s*(.*)$', line)
        if match is None:
            continue
        indent = len(match[1])
        if '${{' in match[2]:
            raise ValueError('expression in shell step')
        for body_line in lines[index + 1:]:
            if body_line.strip() and len(body_line) - len(body_line.lstrip()) <= indent:
                break
            if '${{' in body_line:
                raise ValueError('expression in shell step')
    jobs = section(source, 'jobs')
    job_names = re.findall(r'^  (\S+):', jobs, re.M)
    if not job_names:
        raise ValueError('no jobs')
    for name in job_names:
        job = section(jobs, name, 2)
        if re.findall(r'^    runs-on: (.+)$', job, re.M) != ['ubuntu-24.04']:
            raise ValueError(f'{name} must use the GitHub-hosted ubuntu-24.04 runner')
        if kind == 'pull_request' and not re.search(r'^    if: \$\{\{ github\.event\.repository\.private == false \}\}$', job, re.M):
            raise ValueError(f'{name} lacks private-repository guard')
        if not re.search(r'^    timeout-minutes: [1-9][0-9]*$', job, re.M):
            raise ValueError(f'{name} lacks time limit')
    top_permissions = section(source, 'permissions')
    if not re.fullmatch(r'\s*contents: read\s*', top_permissions):
        raise ValueError('workflow permissions must be read-only')
    if re.search(r'^    permissions:', jobs, re.M):
        raise ValueError('pull request job overrides permissions')
    if 'persist-credentials: false' not in source:
        raise ValueError('checkout persists credentials')
    if 'cancel-in-progress: true' not in source:
        raise ValueError('old pull request run is not cancelled')
    if len(job_names) != 1:
        raise ValueError('pull request has extra jobs')


def check_comparison(source):
    check_workflow(source, 'comparison')
    jobs = section(source, 'jobs')
    if re.findall(r'^  (\S+):', jobs, re.M) != ['compare']:
        raise ValueError('comparison job differs')
    job = section(jobs, 'compare', 2)
    if re.findall(r'^    if:', job, re.M):
        raise ValueError('comparison has a job condition')
    if re.findall(r'^      - (.+)$', job, re.M) != ['name: ' + name for name in (
            'Check out protected base', "Use runner's Java 25", 'Fetch pinned TeaVM imports',
            'Make every TeaVM import again', 'Compare pull request data')]:
        raise ValueError('comparison has extra steps')
    if re.findall(r'^        uses: (\S+)', job, re.M) != [
            'actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1']:
        raise ValueError('comparison action differs')
    required = (
        '          ref: ${{ github.event.pull_request.base.sha }}',
        '          fetch-depth: 0',
        '          persist-credentials: false',
        '          PR_HEAD: ${{ github.event.pull_request.head.sha }}',
        '          GITHUB_TOKEN: ${{ github.token }}',
        '          PR_NUMBER: ${{ github.event.pull_request.number }}',
        '          BASE_SHA: ${{ github.event.pull_request.base.sha }}',
        '          git update-ref refs/heads/main "$BASE_SHA" >/dev/null 2>&1 || fail',
        '          git fetch --quiet --no-tags origin "refs/pull/$PR_NUMBER/head:refs/remotes/origin/checked-pr" 2>/dev/null || fail',
        '          test "$(git rev-parse refs/remotes/origin/checked-pr 2>/dev/null)" = "$PR_HEAD" || fail',
        '          python3 scripts/guards/recalled_merge.py check "$PR_HEAD" --base "$BASE_SHA"',
    )
    if any(job.count(line) != 1 for line in required):
        raise ValueError('comparison source or immutable revisions differ')
    setup = job[job.index("      - name: Use runner's Java 25"):job.index('      - name: Compare pull request data')]
    if setup.splitlines() != [
            "      - name: Use runner's Java 25",
            '        run: |',
            '          test -n "$JAVA_HOME_25_X64"',
        '          echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"',
        '      - name: Fetch pinned TeaVM imports',
        '        run: python3 scripts/guards/corpus_fetch.py --only teavm-classlib',
        '      - name: Make every TeaVM import again',
        '        run: python3 scripts/guards/classlib_import.py check']:
        raise ValueError('comparison setup differs')
    compare = job.split('        run: |\n')[-1]
    expected_run = [
        '          set -euo pipefail',
        "          fail() { echo 'recalled comparison: setup failed'; exit 1; }",
        '          [[ "$PR_NUMBER" =~ ^[0-9]+$ ]] || fail',
        '          [[ "$PR_HEAD" =~ ^[0-9a-f]{40}$ ]] || fail',
        '          [[ "$BASE_SHA" =~ ^[0-9a-f]{40}$ ]] || fail',
        '          test "$(git rev-parse HEAD 2>/dev/null)" = "$BASE_SHA" || fail',
        '          git update-ref refs/heads/main "$BASE_SHA" >/dev/null 2>&1 || fail',
        '          git fetch --quiet --no-tags origin "refs/pull/$PR_NUMBER/head:refs/remotes/origin/checked-pr" 2>/dev/null || fail',
        '          test "$(git rev-parse refs/remotes/origin/checked-pr 2>/dev/null)" = "$PR_HEAD" || fail',
        '          python3 scripts/guards/recalled_merge.py check "$PR_HEAD" --base "$BASE_SHA"',
    ]
    if compare.splitlines() != expected_run:
        raise ValueError('comparison command differs')


def check_main_comparison(source):
    event = section(source, 'on')
    if event.splitlines() != [
            '  push:', '    branches: [main]', '  schedule:',
            "    - cron: '17 3 * * *'", '  workflow_dispatch:']:
        raise ValueError('main audit triggers differ')
    if 'secrets.' in source or 'pull_request_target' in source or re.search(r'^    if:', source, re.M):
        raise ValueError('main audit can be skipped or use secrets')
    if section(source, 'permissions').strip() != 'contents: read':
        raise ValueError('main audit permissions differ')
    jobs = section(source, 'jobs')
    if re.findall(r'^  (\S+):', jobs, re.M) != ['audit']:
        raise ValueError('main audit job differs')
    job = section(jobs, 'audit', 2)
    if re.findall(r'^      - name: (.+)$', job, re.M) != [
            'Check out merged main', "Use runner's Java 25", 'Fetch pinned TeaVM imports',
            'Make every TeaVM import again', 'Compare first-parent steps']:
        raise ValueError('main audit steps differ')
    if re.findall(r'^        uses: (\S+)', job, re.M) != [
            'actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1']:
        raise ValueError('main audit action differs')
    required = (
        '    runs-on: ubuntu-24.04', '    timeout-minutes: 30',
        '          ref: ${{ github.sha }}', '          fetch-depth: 0',
        '          persist-credentials: false',
        '          test -n "$JAVA_HOME_25_X64"',
        '          echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"',
        '        run: python3 scripts/guards/corpus_fetch.py --only teavm-classlib',
        '          GITHUB_TOKEN: ${{ github.token }}',
        '          EVENT_NAME: ${{ github.event_name }}',
        '          BEFORE_SHA: ${{ github.event.before }}',
        '          AFTER_SHA: ${{ github.sha }}',
        '          git merge-base --is-ancestor "$BEFORE_SHA" "$AFTER_SHA"',
        '          BASE="$(git rev-list --first-parent --max-count=51 HEAD | tail -1)"',
        '          python3 scripts/guards/recalled_merge.py check "$AFTER_SHA" --base "$BASE" --after-merge',
    )
    if any(job.count(line) != 1 for line in required):
        raise ValueError('main audit source or revisions differ')
    if '  cancel-in-progress: false' not in source:
        raise ValueError('main audit cancellation differs')
    setup = job[job.index("      - name: Use runner's Java 25"):job.index('      - name: Compare first-parent steps')]
    if setup.splitlines() != [
            "      - name: Use runner's Java 25",
            '        run: |',
            '          test -n "$JAVA_HOME_25_X64"',
            '          echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"',
            '      - name: Fetch pinned TeaVM imports',
            '        run: python3 scripts/guards/corpus_fetch.py --only teavm-classlib',
            '      - name: Make every TeaVM import again',
            '        run: python3 scripts/guards/classlib_import.py check']:
        raise ValueError('main audit setup differs')
    compare = job.split('        run: |\n')[-1]
    expected_run = [
        '          set -euo pipefail',
        '          [[ "$AFTER_SHA" =~ ^[0-9a-f]{40}$ ]]',
        '          test "$(git rev-parse HEAD)" = "$AFTER_SHA"',
        '          git update-ref refs/heads/main "$AFTER_SHA"',
        '          if [ "$EVENT_NAME" = push ]; then',
        '            [[ "$BEFORE_SHA" =~ ^[0-9a-f]{40}$ ]]',
        '            test "$BEFORE_SHA" != 0000000000000000000000000000000000000000',
        '            git merge-base --is-ancestor "$BEFORE_SHA" "$AFTER_SHA"',
        '            BASE="$BEFORE_SHA"',
        '          else',
        '            BASE="$(git rev-list --first-parent --max-count=51 HEAD | tail -1)"',
        '          fi',
        '          python3 scripts/guards/recalled_merge.py check "$AFTER_SHA" --base "$BASE" --after-merge',
    ]
    if compare.splitlines() != expected_run:
        raise ValueError('main audit command differs')


def check_text(source, expected):
    if hashlib.sha256(source.encode()).hexdigest() != expected:
        raise ValueError('workflow text differs from its hash in github_checks.py')


def only_started_by_hand(source):
    """Whether a workflow can decide nothing about a merge: someone with write access has to start
    it, and its token can only read."""
    return (section(source, 'on').strip() == 'workflow_dispatch:'
            and section(source, 'permissions').strip() == 'contents: read'
            and len(re.findall(r'\bpermissions\b', source)) == 1
            and 'secrets' not in source)


def check_scripts(source):
    """A workflow runs no script that can change without the owner, unless it is only started by hand."""
    if only_started_by_hand(source):
        return
    named = {path for path in re.findall(r'\bscripts/[\w./-]*', source) if not re.fullmatch(r'scripts/guards/\w+\.py', path)}
    if named:
        raise ValueError(f'a workflow names {", ".join(sorted(named))}, which is outside scripts/guards/')


def check_owners(source):
    actual = set()
    for line in source.splitlines():
        if not line or line.startswith('#'):
            continue
        fields = line.split()
        if len(fields) != 2 or fields[1] != '@nanodeath' or not fields[0].startswith('/'):
            raise ValueError('invalid CODEOWNERS entry')
        actual.add(fields[0][1:])
    expected = {'.github/', 'CODEOWNERS'} | {path for path, reason in PROTECTED.items()
                                                 if reason is not None and isinstance(path, str)}
    if actual != expected:
        raise ValueError(f'CODEOWNERS differs from weaker_check: missing={expected - actual}, extra={actual - expected}')


def check(pr, owners):
    check_workflow(pr, 'pull_request')
    check_owners(owners)


def selftest(pr, owners, comparison, main_comparison, by_hand):
    check(pr, owners)
    check_comparison(comparison)
    check_main_comparison(main_comparison)
    check_text(comparison, COMPARISON_SHA256)
    check_text(main_comparison, MAIN_COMPARISON_SHA256)
    cases = [
        (pr.replace('pull_request:', 'pull_request_target:', 1), owners),
        (pr.replace('contents: read', 'contents: write', 1), owners),
        (pr.replace('github.event.repository.private == false', 'true', 1), owners),
        (pr.replace('3d3c42e5aac5ba805825da76410c181273ba90b1', 'v4', 1), owners),
        (pr.replace('persist-credentials: false', 'persist-credentials: true', 1), owners),
        (pr.replace('      - name: Format', '      - name: Format\n        cache: poisoned', 1), owners),
        (pr.replace('cancel-in-progress: true', 'cancel-in-progress: false', 1), owners),
        (pr.replace('runs-on: ubuntu-24.04', 'runs-on: self-hosted', 1), owners),
        (pr.replace('run: cargo fmt --all -- --check',
                    'run: echo "${{ github.event.pull_request.title }}"', 1), owners),
        (pr, owners.replace('/AGENTS.md @nanodeath\n', '')),
        (pr, owners.replace('/tests/status/recalled-verdicts.toml @nanodeath\n', '')),
    ]
    for n, case in enumerate(cases, 1):
        try:
            check(*case)
        except ValueError:
            continue
        raise AssertionError(f'planted violation {n} passed')
    comparison_cases = [
        comparison.replace('pull_request:', 'pull_request_target:', 1),
        comparison.replace('branches: [main]', 'branches: [develop]', 1),
        comparison.replace('contents: read', 'contents: write', 1),
        comparison.replace('    runs-on: ubuntu-24.04', '    if: false\n    runs-on: ubuntu-24.04', 1),
        comparison.replace('3d3c42e5aac5ba805825da76410c181273ba90b1', 'v4', 1),
        comparison.replace('persist-credentials: false', 'persist-credentials: true', 1),
        comparison.replace('runs-on: ubuntu-24.04', 'runs-on: self-hosted', 1),
        comparison.replace('          set -euo pipefail',
                           '          echo "${{ github.event.pull_request.title }}"\n          set -euo pipefail', 1),
        comparison.replace('          ref: ${{ github.event.pull_request.base.sha }}',
                           '          ref: ${{ github.event.pull_request.head.sha }}', 1),
        comparison.replace('scripts/guards/recalled_merge.py', 'scripts/from-pull-request.py', 1),
        comparison.replace('--base "$BASE_SHA"', '--base "$PR_HEAD"', 1),
        comparison.replace('          git fetch --quiet', '          git checkout "$PR_HEAD"\n          git fetch --quiet', 1),
        comparison.replace('          git fetch --quiet', '          git fetch --quiet\n          echo --min-score 999', 1),
        comparison.replace('          git fetch --quiet', '          cache: untrusted\n          git fetch --quiet', 1),
        comparison.replace('          test -n "$JAVA_HOME_25_X64"', '          test -n "$JAVA_HOME_25_X64"\n          true', 1),
        comparison.replace('      - name: Compare pull request data', '      - name: Another step\n        run: true\n      - name: Compare pull request data', 1),
        comparison.replace('      - name: Make every TeaVM import again\n        run: python3 scripts/guards/classlib_import.py check\n', '', 1),
        comparison.replace('      - name: Compare pull request data', '      - run: true\n      - name: Compare pull request data', 1),
    ]
    for n, case in enumerate(comparison_cases, 1):
        try:
            check_comparison(case)
        except ValueError:
            continue
        raise AssertionError(f'comparison violation {n} passed')
    main_cases = [
        main_comparison.replace('branches: [main]', 'branches: [develop]', 1),
        main_comparison.replace('workflow_dispatch:', 'pull_request_target:', 1),
        main_comparison.replace('cancel-in-progress: false', 'cancel-in-progress: true', 1),
        main_comparison.replace('--after-merge', '', 1),
        main_comparison.replace('      - name: Make every TeaVM import again\n        run: python3 scripts/guards/classlib_import.py check\n', '', 1),
        main_comparison.replace('    runs-on: ubuntu-24.04', '    if: false\n    runs-on: ubuntu-24.04', 1),
    ]
    for n, case in enumerate(main_cases, 1):
        try:
            check_main_comparison(case)
        except ValueError:
            continue
        raise AssertionError(f'main comparison violation {n} passed')
    compare_step = '      - name: Compare pull request data\n'
    text_cases = [
        comparison.replace(compare_step, '      -\n        run: true\n' + compare_step, 1),
        comparison.replace(compare_step, compare_step + '        if: false\n', 1),
        comparison.replace(compare_step, compare_step + '        continue-on-error: true\n', 1),
        comparison.replace(compare_step, compare_step + '        shell: bash -c true {0}\n', 1),
        comparison.replace('    runs-on: ubuntu-24.04', '    container: other\n    runs-on: ubuntu-24.04', 1),
    ]
    for n, case in enumerate(text_cases, 1):
        assert case != comparison
        try:
            check_text(case, COMPARISON_SHA256)
        except ValueError:
            continue
        raise AssertionError(f'text violation {n} passed')
    for case in ('python3 scripts/status.py', 'python3 scripts/guards/../status.py', 'cd scripts/ && python3 status.py'):
        try:
            check_scripts(comparison + case)
        except ValueError:
            continue
        raise AssertionError(f'a workflow may run {case}')
    check_scripts(by_hand)
    hand_cases = [
        by_hand.replace('  workflow_dispatch:\n', '  workflow_dispatch:\n  pull_request:\n', 1),
        by_hand.replace('  workflow_dispatch:\n', '  push:\n', 1),
        by_hand.replace('contents: read', 'contents: write', 1),
        by_hand.replace('  contents: read\n', '  contents: read\n  checks: write\n', 1),
        by_hand.replace('    runs-on:', '    permissions: write-all\n    runs-on:', 1),
        by_hand.replace('    runs-on:', '    env:\n      KEY: ${{ secrets.KEY }}\n    runs-on:', 1),
    ]
    for n, case in enumerate(hand_cases, 1):
        assert case != by_hand
        try:
            check_scripts(case)
        except ValueError:
            continue
        raise AssertionError(f'violation {n} in a workflow started by hand passed')
    caught = 3 + len(hand_cases) + len(cases) + len(comparison_cases) + len(main_cases) + len(text_cases)
    print(f'github_checks selftest: {caught} violations caught')


def main():
    for workflow in sorted((ROOT / '.github/workflows').iterdir()):
        check_scripts(workflow.read_text())
    pr = (ROOT / '.github/workflows/pull-request.yml').read_text()
    owners = (ROOT / 'CODEOWNERS').read_text()
    comparison = (ROOT / '.github/workflows/compare-openjdk.yml').read_text()
    main_comparison = (ROOT / '.github/workflows/compare-openjdk-main.yml').read_text()
    if sys.argv[1:] == ['selftest']:
        by_hand = (ROOT / '.github/workflows/mac-suite.yml').read_text()
        selftest(pr, owners, comparison, main_comparison, by_hand)
    elif not sys.argv[1:]:
        check(pr, owners)
        check_comparison(comparison)
        check_main_comparison(main_comparison)
        check_text(comparison, COMPARISON_SHA256)
        check_text(main_comparison, MAIN_COMPARISON_SHA256)
        print('github_checks: ok')
    else:
        raise SystemExit('usage: github_checks.py [selftest]')


if __name__ == '__main__':
    main()
