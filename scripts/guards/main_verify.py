#!/usr/bin/env python3
"""Runs the full verify of one commit on a build host and records the result here.

Run it where the git repository is. It exports the commit, copies it to a folder on the host,
runs verify there over ssh, and writes under --records:

  latest.md     the last run: commit, result, failed parts, and after a failure every merge
                since the last commit that passed
  history.tsv   one line per run
  <commit>/     the part logs of a run that failed

A run that could not finish is recorded as NOT RUN, so a silent night is not read as a pass. That
holds for every failure: a refused argument, an unreachable host, a lock held by another run, a
missing rsync, a verify that ends without a total line, a SIGTERM. Exits 0 only on PASS.

Every run ends. Each ssh has batch mode, a connect timeout and a keepalive, each short remote call
has a timeout, and the run itself stops at --limit seconds. A run that waits longer than
--queue-limit seconds for the host's `brolgac-lock` is stopped and recorded as NOT RUN; the wait
is read from the "has queued Ns" lines that `brolgac-lock` prints. A stopped run is killed on the
host too, so no verify starts later in a folder the next run will rewrite.

The host's shell may print text at login. Every line the script reads from the host starts with a
tag and a nonce that this run made up, so login text, or output of the verify command, cannot pose
as an answer, and a run's pid is believed only from such a line and only when it is one integer
above 1. rsync cannot ignore text, so a host that prints at login ends in NOT RUN at the copy.

A stop (the limit, the queue limit, SIGTERM, SIGHUP) waits up to a minute for the run's pid line
before it acts, so a verify that is only starting is found and ended. The copy has the same limit
as the run. The check of the folder and the copy are two steps; a second writer in the folder's
parent on the host could change what the path means in between, and the lock only keeps out other
runs of this script.

The selftest also fails when a file in the tree names one of the maintainer's machines or holds an
address from a private network. Write what the machine is instead, such as "the build host" with its
CPU model, and take example addresses from 192.0.2.0/24.

usage: main_verify.py --host DEST --dir DIR --records DIR [--ref REV] [--command CMD] [--ssh CMD]
                      [--limit SECONDS] [--queue-limit SECONDS]
       main_verify.py selftest

--host is `name` or `user@name`: letters, digits, `.` and `-` in the name, and `_` also in the
user, with neither starting with `-`.

--dir is the checkout on the host, relative to its home folder or absolute. The copy deletes
everything in it that the commit does not hold, except `target`, so it must be a folder that does
not exist yet, holds nothing but `target`, or was filled by this script on this host. It is made
of letters, digits and `/ . _ -` only, has no `..` component and does not start with `-`. The host
resolves it once to a physical absolute path, refuses `/`, its own home folder and every folder
above it, and the check, the copy and the run all use that path. The logs go to
`.main-verify-logs` inside it.

--command is the shell command run in the folder (default `just verify`); the host's lock, memory
limit and corpus cache belong there. `--out LOGS` is appended to it, so it is a single command.
--ssh is the program that reaches the host, for ssh and for rsync (default `ssh`).
"""

import argparse
import base64
import contextlib
import datetime
import hashlib
import io
import os
import pathlib
import re
import secrets
import select
import shlex
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import threading
import time

REPO = pathlib.Path(__file__).resolve().parents[2]
# A line of verify's summary.
SUMMARY_LINE = re.compile(r"^([a-z][a-z-]*)\s+(PASS\*?|FAIL|SKIP)\s+\S", re.M)
HISTORY_FIELDS = ["finished", "commit", "result", "seconds", "failed"]
# A file the copy puts in the host's folder. It holds the folder's physical path and the host's
# name, so a copy of the folder to another path or host does not say the new place is ours.
MARKER = ".main-verify"
# The folder inside the checkout that receives verify's logs.
LOGS = ".main-verify-logs"
# The only characters a folder path may have, here and after the host has resolved it.
PLAIN_PATH = re.compile(r"[A-Za-z0-9._/-]+")
# The lock file in the host's home folder, held for the check, the copy and the run.
LOCK = ".main-verify.lock"
# The exit status of the host's check when it refuses a folder, and of flock when the lock is taken.
REFUSED = 3
LOCKED = 75
# Lines the host's scripts print for this script to find. A login shell may print other text
# before and after them, so nothing else is read.
HELD = "MAIN-VERIFY-HELD"
CANON_TAG = "MAIN-VERIFY-CANON"
HOST_TAG = "MAIN-VERIFY-HOST"
PID_TAG = "MAIN-VERIFY-PID"
LOGS_BEGIN = "MAIN-VERIFY-LOGS-BEGIN"
LOGS_END = "MAIN-VERIFY-LOGS-END"
# What a --host may be: `name` or `user@name`.
HOST = re.compile(r"(?:[A-Za-z0-9_][A-Za-z0-9._-]*@)?[A-Za-z0-9][A-Za-z0-9.-]*")
# Options on every ssh, and on the ssh rsync starts: no prompts, and a connection that stops
# answering ends after about two minutes.
SSH_OPTIONS = ["-o", "BatchMode=yes", "-o", "ConnectTimeout=30", "-o", "ServerAliveInterval=30",
               "-o", "ServerAliveCountMax=4"]
# Seconds the host may take to answer the lock holder, the check and the log transfer.
LOCK_ANSWER_SECONDS = 60
CHECK_SECONDS = 120
LOGS_SECONDS = 300
# Seconds for the whole run, and for waiting in the host's queue.
PID_WAIT_SECONDS = 60
LIMIT_SECONDS = 4 * 3600
QUEUE_LIMIT_SECONDS = 2 * 3600
# The program that copies the commit.
RSYNC = "rsync"

# The nonce the selftests give a run, so a stand-in host can print lines that carry it.
TEST_NONCE = "feedfacecafe0123"
# What `brolgac-lock` prints on stderr while it waits.
QUEUED = re.compile(r"has queued (\d+)s")

# The maintainer's machine names, as SHA-256 digests so that the tree does not spell them.
MACHINE_NAMES = frozenset({
    "068be8be83f9bfafd1545d357fd3cd132f8c659effd11e635a698811b796c880",
    "b477e60b9a6b8d6b80c15ea4ee9b782db62a2a74556b31b8edc098a623fabcf5",
    "b84744db0cc7c549885ef1b13316978fb3222d7b24f8f9baaca164c0cb58a3d1",
    "bc778a5eb83c5c635f7128d19a506e7a8ef9e48665872305dc5ccc6e8d498b3b",
    "d37f48d804113b47254fe29515b2c084a7e63c3ea81b88c475ce0fe50728962a",
})
# A private project of the maintainer's and its Java package, as digests in the same way.
PROJECT_NAMES = frozenset({
    "2254a9ec1e1112b574385982ca530a8940c0ea186228e60bee927cb21f450b47",
    "e7eed4f6806cee742e0a1c1ddd3c01cc3d673a4a2e2aca3394e7116b23e9a089",
})
# Addresses that only a private network routes, from RFC 1918 and the RFC 6598 block that VPNs use.
PRIVATE_ADDRESS = re.compile(r"(?<![\d.])(?:10\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])|192\.168"
                             r"|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7]))(?:\.\d{1,3}){2}(?!\d|\.\d)")
# A word, splitting camel case, and a run of words joined by hyphens.
WORD = re.compile(r"[A-Z]+(?![a-z])|[A-Z]?[a-z]+")
HYPHENATED = re.compile(r"[A-Za-z]+(?:-[A-Za-z]+)+")
# A run of words joined by dots or slashes, such as a package or a path.
DOTTED = re.compile(r"[A-Za-z]+(?:[./][A-Za-z]+)+")

# Run on the host as `bash -c CHECK bash DIR NONCE`. Prints the folder's physical path and the
# host's name, each line carrying the run's nonce. DIR is made of plain characters, but a link can lead to a folder that is not, so the
# resolved path is checked again.
CHECK = r"""
dir=$1; nonce=$2
name=$(hostname) || exit 4
case $dir in /*) path=$dir ;; *) path=$HOME/$dir ;; esac
canon=$(realpath -m -- "$path") || exit 4
home=$(realpath -- "$HOME") || exit 4
refuse() { echo "$canon $1" >&2; exit 3; }
case $canon in *[!A-Za-z0-9._/-]*) refuse "has characters other than letters, digits and / . _ -" ;; esac
[ "$canon" != / ] || refuse "is the root folder"
case "$home/" in "$canon"/*) refuse "is the login's home folder or holds it" ;; esac
if [ -e "$canon" ]; then
  [ -d "$canon" ] || refuse "is not a folder"
  marker=$canon/.main-verify
  if [ -f "$marker" ] && [ ! -L "$marker" ]; then
    [ "$(cat "$marker")" = "$(printf '%s\n%s\n' "$canon" "$name")" ] \
      || refuse "has a marker made for another folder or host"
  else
    others=$(find "$canon" -mindepth 1 -maxdepth 1 ! -name target -print -quit) || refuse "cannot be read"
    [ -z "$others" ] || refuse "holds files this script did not put there"
  fi
fi
printf 'MAIN-VERIFY-CANON %s %s\nMAIN-VERIFY-HOST %s %s\n' "$nonce" "$canon" "$nonce" "$name"
"""

# Run on the host as `setsid -w bash -c RUN bash CANON LOGS NONCE COMMAND`, so the process group is
# this shell's, and its pid is printed with the nonce for the kill that follows a stopped run. A link in the place
# of the logs folder is removed first, because verify resolves --out before it deletes it.
RUN = r"""
set -e
canon=$1; logs=$2; nonce=$3; command=$4
echo "MAIN-VERIFY-PID $nonce $$"
if [ -L "$logs" ]; then rm -- "$logs"; fi
. "$HOME/.cargo/env"
cd "$canon"
eval "$command --out $logs"
"""


def git(*args, repo=REPO):
    return subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True, check=True).stdout


def outcome(output, status):
    """(result, failed parts, total seconds or empty) from verify's output and exit status. Output
    with no total line means verify did not finish."""
    parts = dict(SUMMARY_LINE.findall(output))
    total = re.search(r"^total\s+(?:PASS|FAIL)\s+([0-9.]+)s", output, re.M)
    if not total:
        return "NOT RUN", [], ""
    failed = [name for name, result in parts.items() if result == "FAIL" and name != "total"]
    return ("PASS" if status == 0 and not failed else "FAIL"), failed, total[1]


def read_history(records):
    path = records / "history.tsv"
    if not path.exists():
        return []
    return [dict(zip(HISTORY_FIELDS, line.split("\t"))) for line in path.read_text().splitlines()[1:]]


def report(commit, subject, result, failed, seconds, last_pass, since, detail):
    """The text of latest.md."""
    lines = [f"# Full verify of main: {result}", "",
             f"- Commit: `{commit}` {subject}",
             f"- Finished: {datetime.datetime.now().astimezone():%Y-%m-%d %H:%M %Z}"]
    if seconds:
        lines.append(f"- Wall time: {seconds} s")
    if failed:
        lines.append(f"- Failed parts: {', '.join(failed)}")
    if detail:
        lines.append(f"- {detail}")
    if result != "PASS":
        if last_pass:
            lines += ["", f"## Merges since the last pass (`{last_pass}`)", "",
                      *(f"- {line}" for line in since or ["none"])]
        else:
            lines += ["", "No earlier run passed, so there is no range of merges to name."]
    return "\n".join(lines) + "\n"


def record(records, commit, result, failed, seconds, detail="", repo=REPO):
    records.mkdir(parents=True, exist_ok=True)
    history = read_history(records)
    last_pass = next((row["commit"] for row in reversed(history) if row["result"] == "PASS"), None)
    since, subject = [], "(no such commit)"
    # A --ref that names no commit still gets its row, with no range of merges.
    if subprocess.run(["git", "cat-file", "-e", f"{commit}^{{commit}}"], cwd=repo, capture_output=True).returncode == 0:
        subject = git("log", "-1", "--format=%s", commit, repo=repo).strip()
        if result != "PASS" and last_pass:
            since = git("log", "--first-parent", "--format=`%h` %s", f"{last_pass}..{commit}", repo=repo).splitlines()
    (records / "latest.md").write_text(
        report(commit, subject, result, failed, seconds, last_pass, since, detail))
    path = records / "history.tsv"
    if not path.exists():
        path.write_text("\t".join(HISTORY_FIELDS) + "\n")
    with open(path, "a") as log:
        finished = f"{datetime.datetime.now().astimezone():%Y-%m-%dT%H:%M%z}"
        log.write("\t".join([finished, commit, result, seconds, ",".join(failed)]) + "\n")


class NotRun(Exception):
    """Why verify never started or never finished."""


def require_host(host):
    """Refuses a --host that ssh could read as an option, a URL or a command."""
    if not HOST.fullmatch(host):
        raise NotRun(f"--host {host!r} is not `name` or `user@name` in plain characters")


def require_plain(folder):
    """Refuses a --dir that a shell, rsync or the host's check could read as something else."""
    if not PLAIN_PATH.fullmatch(folder):
        raise NotRun(f"--dir {folder!r} has characters other than letters, digits and / . _ -")
    if folder.startswith("-"):
        raise NotRun(f"--dir {folder!r} starts with a dash")
    parts = folder.split("/")
    if ".." in parts:
        raise NotRun(f"--dir {folder!r} has a .. component")
    if not [part for part in parts if part not in ("", ".")]:
        raise NotRun(f"--dir {folder!r} does not name a folder of its own")


def tagged(output, tag, nonce):
    """The text after `tag NONCE ` on the one line of `output` that starts with it. The nonce is
    this run's, so text the host's login prints cannot pose as an answer."""
    head = f"{tag} {nonce} "
    found = [line[len(head):] for line in output.splitlines() if line.startswith(head)]
    if len(found) != 1:
        raise NotRun(f"the host's answer has no `{tag}` line, or has more than one; output was {output!r}")
    return found[0]


def remote_line(script, *words):
    """The command line for `bash -c SCRIPT bash WORDS`. sshd joins the words with spaces and gives
    the line to the login shell, so every word is quoted here."""
    return " ".join(["bash", "-c", *(shlex.quote(word) for word in [script, "bash", *words])])


def remote(ssh, host, script, *words, seconds, **options):
    """Runs `bash -c SCRIPT bash WORDS` on the host and waits at most `seconds` for it."""
    try:
        return subprocess.run([*ssh, host, remote_line(script, *words)], capture_output=True,
                              timeout=seconds, **options)
    except subprocess.TimeoutExpired:
        raise NotRun(f"{host} did not finish a command within {seconds} s") from None


def read_until(proc, token, seconds):
    """Reads the process's output until a line is `token`: "held", or "exited" when the output
    ends first, or "silent" when `seconds` pass with neither."""
    fd = proc.stdout.fileno()
    deadline = time.monotonic() + seconds
    seen = b""
    while True:
        left = deadline - time.monotonic()
        if left <= 0 or not select.select([fd], [], [], left)[0]:
            return "silent"
        data = os.read(fd, 4096)
        if not data:
            return "exited"
        seen += data
        if token.encode() in (line.strip() for line in seen.splitlines()):
            return "held"


def reap(proc, seconds=10):
    """Closes the process's input and waits for it, killing it when it will not end."""
    if proc.stdin and not proc.stdin.closed:
        proc.stdin.close()
    try:
        return proc.wait(timeout=seconds)
    except subprocess.TimeoutExpired:
        proc.kill()
        return proc.wait()


@contextlib.contextmanager
def host_lock(ssh, host, nonce, answer_seconds=LOCK_ANSWER_SECONDS):
    """Holds the host's lock until the block ends. The lock lives as long as an ssh session whose
    remote end waits for its input to close, so a dead laptop or a dropped connection releases it."""
    held = f"{HELD} {nonce}"
    holder = f'exec flock -n -E {LOCKED} "$HOME/{LOCK}" bash -c "echo {held}; cat > /dev/null"'
    proc = subprocess.Popen([*ssh, host, f"bash -c {shlex.quote(holder)}"],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        answer = read_until(proc, held, answer_seconds)
        if answer == "silent":
            proc.kill()
            raise NotRun(f"the lock holder on {host} gave no answer within {answer_seconds} s")
        if answer == "exited":
            status = reap(proc)
            if status == LOCKED:
                raise NotRun(f"another run holds the lock on {host}")
            raise NotRun(f"could not reach {host} or take its lock (exit status {status})")
        yield
    finally:
        reap(proc)


def check_folder(ssh, host, folder, nonce):
    """The folder's physical path and the host's name, or NotRun when the host refuses it. The path
    is checked here as well, because rsync expands wildcards in a destination it is given."""
    run = remote(ssh, host, CHECK, folder, nonce, seconds=CHECK_SECONDS, text=True)
    if run.returncode == REFUSED:
        raise NotRun(f"{run.stderr.strip()} on {host}")
    if run.returncode != 0:
        raise NotRun(f"the check on {host} failed with status {run.returncode}: {run.stderr.strip()}")
    canon = tagged(run.stdout, CANON_TAG, nonce)
    if not canon.startswith("/") or not PLAIN_PATH.fullmatch(canon):
        raise NotRun(f"{host} named the folder {canon!r}, which is not an absolute path of plain characters")
    return canon, tagged(run.stdout, HOST_TAG, nonce)


def rsync_env():
    """The environment for rsync, without the variables that change how it sends a path."""
    return {key: value for key, value in os.environ.items() if key not in ("RSYNC_OLD_ARGS", "RSYNC_PROTECT_ARGS")}


def copy_commit(repo, commit, ssh, host, canon, name, limit):
    with tempfile.TemporaryDirectory(prefix="main-verify-") as export:
        try:
            archive = subprocess.Popen(["git", "archive", commit], cwd=repo, stdout=subprocess.PIPE)
            subprocess.run(["tar", "-x", "-C", export, "-f", "-"], stdin=archive.stdout, check=True)
            if archive.wait() != 0:
                raise subprocess.CalledProcessError(archive.returncode, "git archive")
        except (subprocess.CalledProcessError, FileNotFoundError) as e:
            raise NotRun(f"could not export commit {commit}: {e}") from None
        (pathlib.Path(export) / MARKER).write_text(f"{canon}\n{name}\n")
        # Without -t, a changed file gets the time of the copy, which cargo reads as newer than
        # any build. --checksum leaves the rest alone. --secluded-args sends the path through the
        # protocol, so no remote shell reads it. --timeout ends a transfer that stops moving.
        try:
            subprocess.run([RSYNC, "-rlpz", "--checksum", "--delete", "--secluded-args", "--timeout=300",
                            "--exclude", "/target", "-e", shlex.join(ssh), f"{export}/", f"{host}:{canon}/"],
                           check=True, env=rsync_env(), capture_output=True, text=True, timeout=limit)
        except subprocess.TimeoutExpired:
            raise NotRun(f"the copy to {host} took more than {limit} s") from None
        except FileNotFoundError:
            raise NotRun(f"{RSYNC} is not installed here") from None
        except subprocess.CalledProcessError as e:
            said = " ".join(e.stderr.split())[-300:]
            raise NotRun(f"rsync to {host} failed with status {e.returncode} ({said}); a login shell that "
                         "prints text breaks its protocol") from None


def stop_remote(ssh, host, pid):
    """Ends the run's process group on the host: first a TERM, then a KILL. A pid of 1 or less would
    signal every process the login owns, so it is never sent."""
    assert pid > 1, f"a process group id above 1, not {pid}"
    script = ('kill -TERM -- "-$1" 2>/dev/null; '
              'for i in $(seq 50); do kill -0 -- "-$1" 2>/dev/null || exit 0; sleep 0.1; done; '
              'kill -KILL -- "-$1" 2>/dev/null; true')
    with contextlib.suppress(NotRun, subprocess.SubprocessError, OSError):
        remote(ssh, host, script, str(pid), seconds=60)


def run_command(ssh, host, canon, command, limit, queue_limit, nonce):
    """Runs the verify command on the host. Returns its output and exit status. Past `limit`
    seconds in all, or `queue_limit` seconds in the host's queue, the run is stopped on the host
    and NotRun is raised. Its output is copied to ours as it arrives.

    The run's pid is believed only from a line that carries `nonce`, and only when it is one
    integer above 1. Anything else ends the run as NotRun and no kill is sent."""
    line = "setsid -w " + remote_line(RUN, canon, f"{canon}/{LOGS}", nonce, command)
    proc = subprocess.Popen([*ssh, host, line], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, text=True, errors="replace")
    out, queued, pids, flaws = [], [0], [], []
    pid_head = f"{PID_TAG} {nonce} "

    def pump(stream, mirror, scan):
        for text_line in stream:
            mirror.write(text_line)
            mirror.flush()
            scan(text_line)

    def scan_out(text_line):
        out.append(text_line)
        if not text_line.startswith(pid_head):
            return
        value = text_line[len(pid_head):].strip()
        if not re.fullmatch(r"[0-9]+", value) or int(value) <= 1:
            flaws.append(f"{value!r} is not a process id above 1")
        elif pids:
            flaws.append("it printed two pid lines")
        else:
            pids.append(int(value))

    def scan_err(text_line):
        if found := QUEUED.search(text_line):
            queued[0] = int(found[1])

    threads = [threading.Thread(target=pump, args=(proc.stdout, sys.stdout, scan_out), daemon=True),
               threading.Thread(target=pump, args=(proc.stderr, sys.stderr, scan_err), daemon=True)]
    for thread in threads:
        thread.start()
    start = time.monotonic()
    try:
        while True:
            try:
                proc.wait(timeout=0.5)
                break
            except subprocess.TimeoutExpired:
                pass
            if flaws:
                raise NotRun(f"the host's pid line is not a single process id above 1 ({flaws[0]}); "
                             "no kill was sent")
            if time.monotonic() - start > limit:
                raise NotRun(f"the run on {host} passed the limit of {limit} s")
            if queued[0] > queue_limit:
                raise NotRun(f"the run waited {queued[0]} s for the lock on {host}, past the limit of {queue_limit} s")
    except BaseException:
        try:
            wait_for_pid(host, proc, pids, flaws)
        finally:
            proc.kill()
            proc.wait()
            if len(pids) == 1 and not flaws:
                stop_remote(ssh, host, pids[0])
        raise
    for thread in threads:
        thread.join(timeout=10)
    if flaws:
        raise NotRun(f"the host's pid line is not a single process id above 1 ({flaws[0]})")
    return "".join(out), proc.returncode


def wait_for_pid(host, proc, pids, flaws):
    """Before a stop is carried out, waits for the run's pid line, which is the first thing the run
    prints. Killing ssh first would leave a verify on the host that nobody can find."""
    deadline = time.monotonic() + PID_WAIT_SECONDS
    while not pids and not flaws and proc.poll() is None:
        if time.monotonic() > deadline:
            print(f"warning: no pid line from {host} within {PID_WAIT_SECONDS} s; a run may still be on the host",
                  file=sys.stderr)
            return
        time.sleep(0.1)


def run_on_host(args, commit, repo=REPO):
    """Copies the commit to the host and runs verify there. Returns its output, exit status and
    the folder's physical path."""
    require_host(args.host)
    require_plain(args.dir)
    ssh = [*shlex.split(args.ssh), *SSH_OPTIONS]
    with host_lock(ssh, args.host, args.nonce, args.lock_answer):
        canon, name = check_folder(ssh, args.host, args.dir, args.nonce)
        copy_commit(repo, commit, ssh, args.host, canon, name, args.limit)
        output, status = run_command(ssh, args.host, canon, args.command, args.limit, args.queue_limit,
                                     args.nonce)
    return output, status, canon


def fetch_logs(ssh, host, canon, into, nonce):
    """Copies the part logs a run left on the host into `into`. Returns "" or why it did not."""
    begin, end = f"{LOGS_BEGIN} {nonce}", f"{LOGS_END} {nonce}"
    script = f'echo {begin}; tar -C "$1" -cf - . | base64; echo {end}'
    try:
        run = remote(ssh, host, script, f"{canon}/{LOGS}", seconds=LOGS_SECONDS, text=True)
    except NotRun as e:
        return str(e)
    lines = run.stdout.splitlines()
    if begin not in lines or end not in lines[lines.index(begin):]:
        return "the host sent no logs"
    encoded = lines[lines.index(begin) + 1:lines.index(end, lines.index(begin))]
    try:
        data = base64.b64decode("".join(encoded), validate=True)
        subprocess.run(["tar", "-x", "-C", into, "--no-same-owner", "-f", "-"], input=data, check=True,
                       capture_output=True)
    except (ValueError, subprocess.CalledProcessError):
        return "the logs the host sent could not be unpacked"
    return ""


FAKE_SSH = """#!/bin/bash
# Stands in for ssh: drops the options and the host, joins the words as sshd does and gives them to
# a login shell in the fake home. Files in the home folder switch on what a real host does badly:
# .drop is a connection that fails, .noise is text the login shell prints, .mute makes the lock
# holder start and say nothing.
echo "${{@:1:8}}" >> {log}
while [ "$1" = -o ]; do shift 2; done
shift
export HOME={home}
cd "$HOME"
[ -f .drop ] && exit 255
[ -f .noise ] && cat .noise
case "$*" in *flock*) [ -f .mute ] && exec sleep 300 ;; esac
exec bash -c "$*"
"""

# What verify does with --out: resolves it and empties what it found.
FAKE_VERIFY = """#!/bin/bash
out=$(realpath -m "$2")
rm -rf -- "$out"
mkdir -p "$out"
echo "out=$2 resolved=$out"
echo "part.log" > "$out/part.log"
echo "total PASS 1.0s"
"""


def snapshot(root, skip=()):
    """Every path under `root` with what it holds, links not followed, except the paths in `skip`."""
    seen = {}
    for folder, names, files in os.walk(root):
        for name in names + files:
            path = pathlib.Path(folder, name)
            relative = str(path.relative_to(root))
            if relative in skip or relative == LOCK:
                continue
            mode = path.lstat().st_mode
            if stat.S_ISLNK(mode):
                seen[relative] = ("link", os.readlink(path))
            elif stat.S_ISDIR(mode):
                seen[relative] = ("folder", None)
            else:
                seen[relative] = ("file", path.read_bytes())
    return seen


def digest(name):
    return hashlib.sha256(name.encode()).hexdigest()


def words(text):
    """The lower-case words of `text`, each pair that a hyphen joins, and each run of two or more
    words that dots or slashes join, written with dots."""
    found = {word.lower() for word in WORD.findall(text)}
    for run in HYPHENATED.findall(text):
        parts = run.lower().split("-")
        found.update(f"{left}-{right}" for left, right in zip(parts, parts[1:]))
    for run in DOTTED.findall(text):
        parts = re.split(r"[./]", run.lower())
        found.update(".".join(parts[i:j]) for i in range(len(parts)) for j in range(i + 2, len(parts) + 1))
    return found


def tree_files(repo):
    """Every path under `repo` that git does not ignore. A throwaway git folder lists them, because
    the copy of the tree on a build host has no `.git`."""
    env = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}
    with tempfile.TemporaryDirectory(prefix="main-verify-tree-") as scratch:
        subprocess.run(["git", "init", "-q", scratch], env=env, check=True)
        listed = subprocess.run(["git", f"--git-dir={scratch}/.git", f"--work-tree={repo}", "ls-files", "-z",
                                 "--others", "--exclude-standard"],
                                cwd=repo, env=env, check=True, capture_output=True, text=True).stdout
    return sorted(listed.split("\0")[:-1])


def machine_mentions(repo, names):
    """`path:line` for every line of the tree that holds a private address or a word whose digest is
    in `names`. Line 0 is the path itself."""
    hashed = {}

    def mentions(text):
        for word in words(text):
            if word not in hashed:
                hashed[word] = digest(word) in names
            if hashed[word]:
                return True
        return PRIVATE_ADDRESS.search(text) is not None

    found = []
    for relative in tree_files(repo):
        path = repo / relative
        text = os.readlink(path) if path.is_symlink() else path.read_bytes().decode(errors="replace")
        if mentions(relative):
            found.append(f"{relative}:0")
        if mentions(text):
            found.extend(f"{relative}:{number}" for number, line in enumerate(text.split("\n"), 1) if mentions(line))
    return found


def tree_selftest():
    """The committed tree is clean, and the search finds what is planted in a made-up one."""
    found = machine_mentions(REPO, MACHINE_NAMES)
    found += [line for line in machine_mentions(REPO, PROJECT_NAMES) if line not in found]
    assert not found, ("these lines name one of the maintainer's machines or private projects, or a private "
                       "address; say what the machine or project is, or use an address in 192.0.2.0/24:\n"
                       + "\n".join(found))
    names = {digest("zeppelin"), digest("red-kite")}
    private = [".".join(map(str, octets)) for octets in
               [(10, 0, 0, 7), (172, 31, 4, 1), (192, 168, 1, 9), (100, 64, 0, 1)]]
    public = "192.0.2.10 8.8.8.8 172.32.0.1 100.128.0.1 25.0.5.1 4.10.1.9 zeppelins red kite"
    with tempfile.TemporaryDirectory(prefix="main-verify-test-") as scratch:
        repo = pathlib.Path(scratch)
        (repo / ".gitignore").write_text("/local.md\n")
        (repo / "local.md").write_text("zeppelin\n")
        (repo / "clean.md").write_text(public + "\n")
        (repo / "names.md").write_text("on the Zeppelin\nonZEPPELIN_host\nuser@red-Kite-U2.lan\n")
        (repo / "addresses.py").write_text("".join(f"host = '{address}'\n" for address in private))
        (repo / "zeppelin.txt").write_text("")
        (repo / "packages.md").write_text("import org.kestrel.app.Main;\nsrc/org/kestrel/app/x\norg.kestrel.apps\n")
        names.add(digest("org.kestrel.app"))
        assert machine_mentions(repo, names) == [
            "addresses.py:1", "addresses.py:2", "addresses.py:3", "addresses.py:4",
            "names.md:1", "names.md:2", "names.md:3", "packages.md:1", "packages.md:2", "zeppelin.txt:0"]


def selftest():
    passing = "build          PASS      71.1s  /x\nmiri           PASS*     31.8s  /x\ntmp  PASS  0 left in /t\ntotal          PASS     537.0s\n"
    assert outcome(passing, 0) == ("PASS", [], "537.0")
    failing = "miri           FAIL      31.8s  /x\nasan   PASS  1.0s  /x\ntotal          FAIL     600.0s\n"
    assert outcome(failing, 1) == ("FAIL", ["miri"], "600.0")
    assert outcome("build          PASS      71.1s  /x\n", 255) == ("NOT RUN", [], "")
    text = report("abc", "s", "FAIL", ["miri"], "1", "def", ["`1` Merge branch 'x' into main"], "")
    assert "Failed parts: miri" in text and "since the last pass (`def`)" in text and "Merge branch 'x'" in text
    assert "no range of merges" in report("abc", "s", "NOT RUN", [], "", None, [], "")
    assert "since the last pass" not in report("abc", "s", "PASS", [], "1", "def", [], "")
    assert not {"RSYNC_OLD_ARGS", "RSYNC_PROTECT_ARGS"} & set(rsync_env())
    tree_selftest()
    host_selftest()
    print("main_verify selftest: ok")


def host_selftest():
    """Runs the check, the copy and the run against a stand-in host: a fake ssh that gives the
    command line to a shell in a temporary home folder, as sshd does. Each hostile --dir must leave
    everything in that home folder as it was; each good one must copy the commit."""
    saved = os.environ.get("RSYNC_OLD_ARGS")
    os.environ["RSYNC_OLD_ARGS"] = "1"
    try:
        with tempfile.TemporaryDirectory(prefix="main-verify-test-") as scratch:
            host_cases(pathlib.Path(scratch).resolve())
    finally:
        if saved is None:
            del os.environ["RSYNC_OLD_ARGS"]
        else:
            os.environ["RSYNC_OLD_ARGS"] = saved


def host_cases(scratch):
    home = scratch / "home"
    repo = scratch / "repo"
    (repo / "scripts").mkdir(parents=True)
    (repo / "scripts" / "tool.py").write_text("print('hi')\n")
    (repo / "README.md").write_text("readme\n")
    for command in (["init", "-q", "-b", "main"], ["add", "."],
                    ["-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", "commit", "-q", "-m", "c"]):
        git(*command, repo=repo)
    commit = git("rev-parse", "--short=12", "HEAD", repo=repo).strip()
    ssh = scratch / "ssh"
    ssh_log = scratch / "ssh.log"
    ssh.write_text(FAKE_SSH.format(home=home, log=ssh_log))
    ssh.chmod(0o755)
    verify = scratch / "verify.sh"
    verify.write_text(FAKE_VERIFY)
    verify.chmod(0o755)

    def plant(relative, text="planted\n"):
        path = home / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def link(relative, target):
        (home / relative).parent.mkdir(parents=True, exist_ok=True)
        (home / relative).symlink_to(target)

    plant(".cargo/env", "")
    for relative in ["precious.txt", ".ssh/authorized_keys", "aaa/keep", "bbb/keep", "staaar/keep", "work/mine/result",
                     "shared/streamA/results", "elsewhere/precious", "copied/foreign", "otherhost/foreign"]:
        plant(relative)
    (home / "emptydir").mkdir()
    (home / "stale").mkdir()
    hostname = subprocess.check_output(["hostname"], text=True)
    plant("copied/.main-verify", f"{home}/somewhere-else\n{hostname}")
    # Markers that are right for the home folder and the folder above it, which must still be refused.
    plant(".main-verify", f"{home}\n{hostname}")
    (scratch / MARKER).write_text(f"{scratch}\n{hostname}")
    plant("otherhost/.main-verify", f"{home}/otherhost\nsome-other-host\n")
    link("link", "work/mine")
    link("homelink", ".")
    link("emptylink", "emptydir")
    link("star", "staaar")
    (home / "st*r").mkdir()
    link("starlink", "st*r")
    link("fresh-logs", "shared")
    plain = snapshot(home)

    def attempt(folder, command=f"{verify}"):
        args = namespace(folder, command)
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return run_on_host(args, commit, repo)

    def namespace(folder, command, host="host", **limits):
        return argparse.Namespace(host=host, dir=folder, ssh=str(ssh), command=command, ref="main",
                                  limit=limits.get("limit", 60), queue_limit=limits.get("queue_limit", 60),
                                  lock_answer=limits.get("lock_answer", 5), nonce=TEST_NONCE)

    refused = ["~", "~/x", "*", "a/..", "../x", "-x", ".", "", "/", "x y", "$HOME", "a;b", "a\nb",
               str(home), str(scratch), "/tmp", "homelink", "link", "work/mine", str(home / "work/mine"),
               "star", "starlink", "copied", "otherhost", "aaa", "elsewhere"]
    for folder in refused:
        try:
            attempt(folder)
        except NotRun:
            pass
        else:
            raise AssertionError(f"--dir {folder!r} must be refused")
        assert snapshot(home) == plain, f"--dir {folder!r} changed the home folder"

    # Another run holds the host's lock.
    holder = subprocess.Popen(["flock", str(home / LOCK), "sleep", "30"], start_new_session=True)
    try:
        for _ in range(100):
            if subprocess.run(["flock", "-n", "-E", str(LOCKED), str(home / LOCK), "true"]).returncode == LOCKED:
                break
            subprocess.run(["sleep", "0.05"])
        try:
            attempt("fresh")
        except NotRun as e:
            assert "lock" in str(e), e
        else:
            raise AssertionError("a held lock must stop the run")
    finally:
        os.killpg(holder.pid, signal.SIGKILL)
        holder.wait()
    assert snapshot(home) == plain

    # Folders the script may overwrite: absent, empty, behind a link, and its own earlier copy.
    expected_marker = f"{home}/fresh\n{hostname}"
    for folder, place in [("fresh", "fresh"), ("emptylink", "emptydir"), ("fresh", "fresh")]:
        if folder == "fresh" and (home / "fresh").exists():
            plant("fresh/stale.txt")
            (home / "fresh" / "target").mkdir(exist_ok=True)
            plant("fresh/target/kept")
        output, status, canon = attempt(folder)
        assert status == 0 and "total PASS" in output, output
        assert canon == str(home / place), canon
        assert (home / place / "scripts" / "tool.py").read_text() == "print('hi')\n"
        assert (home / place / MARKER).read_text().startswith(f"{canon}\n")
        assert not (home / place / "stale.txt").exists()
        assert f"out={canon}/{LOGS} resolved={canon}/{LOGS}" in output, output
    assert (home / "fresh" / MARKER).read_text() == expected_marker
    assert (home / "fresh" / "target" / "kept").exists(), "target must survive the copy"
    assert (home / "emptylink").is_symlink()

    def outside(held):
        return {path: kept for path, kept in held.items()
                if path not in ("fresh", "emptydir") and not path.startswith(("fresh/", "emptydir/"))}

    assert outside(snapshot(home)) == outside(plain), "a good run changed another folder"

    # The logs folder is a link when the run starts: the link goes, what it led to stays.
    shared = snapshot(home / "shared")
    shutil.rmtree(home / "fresh" / LOGS)
    link("fresh/" + LOGS, "../shared")
    ssh_command = [*shlex.split(str(ssh)), *SSH_OPTIONS]
    canon = str(home / "fresh")
    run = remote(ssh_command, "host", RUN, canon, f"{canon}/{LOGS}", TEST_NONCE, str(verify), seconds=60, text=True)
    assert run.returncode == 0 and f"resolved={canon}/{LOGS}" in run.stdout, run
    assert snapshot(home / "shared") == shared, "verify emptied the folder a logs link led to"
    assert not (home / "fresh" / LOGS).is_symlink()

    # The logs folder beside the checkout, as the first version of this script made it, is not touched.
    attempt("fresh")
    assert snapshot(home / "shared") == shared
    assert (home / "fresh-logs").is_symlink()

    for line in ssh_log.read_text().splitlines():
        for option in ["BatchMode=yes", "ConnectTimeout=30", "ServerAliveInterval=30"]:
            assert f"-o {option}" in line, f"ssh ran without {option}: {line!r}"
    host_options(home, scratch, repo, ssh, verify, namespace, plain)
    failure_cases(home, scratch, repo, ssh, verify, namespace)


SAVED_CHECK = CHECK


def host_options(home, scratch, repo, ssh, verify, namespace, plain):
    """--host values, and a login shell that prints text."""
    for host in ["ssh://evil/x", "-oProxyCommand=x", "a b", "user@", "@host", "host:22", "x;y", "", "a@b@c",
                 "$HOME", "host\n", "-x@host", "user@-host", "u/v@host", "[::1]"]:
        try:
            require_host(host)
        except NotRun:
            pass
        else:
            raise AssertionError(f"--host {host!r} must be refused")
    for host in ["host", "user@192.0.2.10", "build_user@host-1.example.org"]:
        require_host(host)

    # Text before the lock holder's and the check's own lines does not confuse either, even when
    # it looks like one of ours: without this run's nonce it is not an answer.
    (home / ".noise").write_text("Last login: yesterday\nWelcome to the host\nMAIN-VERIFY-HELDX\n"
                                 f"MAIN-VERIFY-HELD\nMAIN-VERIFY-HELD wrong-nonce\n"
                                 "MAIN-VERIFY-CANON /etc\nMAIN-VERIFY-CANON wrong-nonce /etc\n"
                                 "MAIN-VERIFY-HOST wrong-nonce other\n")
    options = [*shlex.split(str(ssh)), *SSH_OPTIONS]
    with host_lock(options, "host", TEST_NONCE, 5):
        canon, name = check_folder(options, "host", "fresh", TEST_NONCE)
    assert canon == str(home / "fresh") and name, (canon, name)
    # A holder that says nothing is not believed on the strength of login text that says HELD.
    (home / ".noise").write_text("MAIN-VERIFY-HELD\nMAIN-VERIFY-HELD wrong-nonce\n")
    (home / ".mute").write_text("")
    try:
        with host_lock(options, "host", TEST_NONCE, 0.5):
            raise AssertionError("login text must not stand in for the holder's answer")
    except NotRun as e:
        assert "no answer" in str(e), e
    (home / ".mute").unlink()
    # Two answers that carry the nonce are ambiguous, so the check refuses them.
    two = 'printf "MAIN-VERIFY-CANON $2 /tmp/a\\nMAIN-VERIFY-CANON $2 /tmp/b\\nMAIN-VERIFY-HOST $2 h\\n"'
    # An answer that rsync or the shell could read as more than a path is refused here too.
    for answer in ["/tmp/a*b", "/tmp/a b", "relative/path", "", "/tmp/a?", "/tmp/[a]", "/tmp/$HOME", "~/x"]:
        globals()["CHECK"] = f'printf "MAIN-VERIFY-CANON $2 %s\\nMAIN-VERIFY-HOST $2 h\\n" {shlex.quote(answer)}'
        try:
            check_folder(options, "host", "fresh", TEST_NONCE)
        except NotRun:
            pass
        else:
            raise AssertionError(f"the host's folder {answer!r} must be refused")
    globals()["CHECK"] = two
    try:
        check_folder(options, "host", "fresh", TEST_NONCE)
    except NotRun:
        pass
    else:
        raise AssertionError("two answers for the folder must be refused")
    globals()["CHECK"] = SAVED_CHECK
    (home / ".noise").unlink()


def failure_cases(home, scratch, repo, ssh, verify, namespace):
    """Every way a run can fail or hang ends, and writes a NOT RUN row. The home folder keeps only
    what the good runs put there."""
    records = scratch / "records"
    out = io.StringIO()

    def run(folder="fresh", command=str(verify), expect="NOT RUN", reason=None, host="host", **limits):
        args = namespace(folder, command, host=host, **limits)
        before = len(read_history(records))
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            status = execute(args, records, repo)
        rows = read_history(records)
        assert len(rows) == before + 1, f"{expect} needs one new history row"
        assert rows[-1]["result"] == expect, rows[-1]
        assert (status == 0) == (expect == "PASS")
        if reason:
            assert reason in (records / "latest.md").read_text(), (reason, (records / "latest.md").read_text())

    def script(name, body):
        path = scratch / name
        path.write_text("#!/bin/bash\n" + body)
        path.chmod(0o755)
        return str(path)

    run(expect="PASS")
    # Login text on stdout: the lock and the check read their own lines, and rsync, which cannot, fails.
    (home / ".noise").write_text("Welcome to the host\n")
    run(reason="rsync")
    (home / ".noise").unlink()
    # The lock holder starts and says nothing.
    (home / ".mute").write_text("")
    run(reason="gave no answer", lock_answer=0.5)
    (home / ".mute").unlink()
    # The connection fails.
    (home / ".drop").write_text("")
    run(reason="could not reach")
    (home / ".drop").unlink()
    # No rsync.
    globals()["RSYNC"] = "no-such-rsync-program"
    try:
        run(reason="not installed")
    finally:
        globals()["RSYNC"] = "rsync"
    run(host="ssh://evil/x", reason="plain characters")
    run(folder="a/..", reason="..")
    # Verify ends with no total line, and when it fails its logs come back.
    run(command=script("silent.sh", "echo started\nexit 3\n"), reason="no total line")
    failing = script("failing.sh", 'echo "miri           FAIL      1.0s  /x"\necho "total          FAIL      2.0s"\n'
                     'mkdir -p "$2"; echo log > "$2/miri.log"\nexit 1\n')
    run(command=failing, expect="FAIL")
    kept = next(path for path in records.iterdir() if path.is_dir())
    assert (kept / "miri.log").read_text() == "log\n"
    # Waiting in the host's queue past the limit, and running past the limit, stop the run on the host.
    queue = script("queue.sh", 'echo $$ > "$HOME/queue.pid"\n'
                   'echo "brolgac-lock: x (time) has queued 5000s, waiting for the lock:" >&2\nexec sleep 300\n')
    run(command=queue, reason="waited 5000 s for the lock", queue_limit=100)
    assert_gone(home / "queue.pid")
    slow = script("slow.sh", 'echo $$ > "$HOME/slow.pid"\nexec sleep 300\n')
    run(command=slow, reason="passed the limit", limit=1)
    assert_gone(home / "slow.pid")
    # A SIGTERM, as systemd sends at its timeout.
    previous = signal.signal(signal.SIGTERM, stopped_by_signal)
    timer = threading.Timer(1, os.kill, [os.getpid(), signal.SIGTERM])
    timer.start()
    try:
        run(command=slow, reason="stopped by SIGTERM")
    finally:
        timer.cancel()
        signal.signal(signal.SIGTERM, previous)
    assert_gone(home / "slow.pid")
    # Lines that look like the run's pid but do not carry its nonce are not believed. Here the
    # command prints them, which reaches the same stream as login text. The stop reaches the run's
    # own process group, never pid 1, 0, a negative number or a made-up one.
    stops = []
    real_stop = stop_remote

    def recording_stop(ssh_command, host, pid):
        # Only the process group of a script this test started is ever signalled, so a regression
        # that picks the wrong pid cannot reach the machine the test runs on.
        stops.append(pid)
        for name in ("forged.pid", "late.pid"):
            try:
                started = int((home / name).read_text())
                if pid == os.getpgid(started):
                    real_stop(ssh_command, host, pid)
            except (FileNotFoundError, ValueError, ProcessLookupError):
                pass

    # The stop is refused before anything is sent. `remote` is replaced by a recorder, so even a
    # missing check could not signal a process here.
    sent = []
    real_remote = remote
    globals()["remote"] = lambda *words, **options: sent.append(words)
    try:
        for unsafe in (1, 0, -1):
            try:
                real_stop([], "host", unsafe)
            except AssertionError:
                pass
            else:
                raise AssertionError(f"a stop of process group {unsafe} must never be sent")
        assert sent == [], sent
    finally:
        globals()["remote"] = real_remote

    globals()["stop_remote"] = recording_stop
    try:
        forged = script("forged.sh", 'echo $$ > "$HOME/forged.pid"\n'
                        'for v in 1 0 -1 abc "99999999 1" "feedface 1"; do echo "MAIN-VERIFY-PID $v"; done\n'
                        'echo "MAIN-VERIFY-PID other-nonce 1"\nexec sleep 300\n')
        run(command=forged, reason="passed the limit", limit=1)
        assert len(stops) == 1 and stops[0] > 1, stops
        assert_gone(home / "forged.pid")

        # A pid line that does carry the nonce but is not one integer above 1 ends the run and
        # sends no kill. `sleep 5` ends by itself, because nothing stops it.
        saved_run = RUN
        try:
            for lines in (["0"], ["1"], ["-1"], ["abc"], ["12 34"], [""], ["4242", "4343"], ["4242", "4242"]):
                stops.clear()
                echoes = "".join(f'echo "MAIN-VERIFY-PID $3 {value}"\n' for value in lines)
                globals()["RUN"] = echoes + "exec sleep 5\n"
                run(reason="single process id above 1", limit=30)
                assert stops == [], (lines, stops)
            # The first thing a run prints is its pid. A stop that comes before that line has been
            # read waits for it, so the verify that is starting is found and ended.
            stops.clear()
            globals()["RUN"] = 'sleep 1.5\necho "MAIN-VERIFY-PID $3 $$"\necho $$ > "$HOME/late.pid"\nexec sleep 300\n'
            run(reason="passed the limit", limit=0.2)
            assert len(stops) == 1 and stops[0] == int((home / "late.pid").read_text()), stops
            assert_gone(home / "late.pid")
        finally:
            globals()["RUN"] = saved_run
    finally:
        globals()["stop_remote"] = real_stop

    # No pid line from the host: the copy has ended, so nothing was started to find.
    # The copy has a limit of its own.
    globals()["RSYNC"] = script("slowsync.sh", "exec sleep 30\n")
    try:
        run(reason="the copy to host took more than 1 s", limit=1)
    finally:
        globals()["RSYNC"] = "rsync"

    # A signal while the commit is resolved, or while the row is written, still leaves one row.
    real_git = git
    real_report = report

    def stopped_git(*words, **options):
        if words[:1] == ("rev-parse",):
            raise NotRun("stopped by SIGTERM")
        return real_git(*words, **options)

    def signalling_report(*words):
        os.kill(os.getpid(), signal.SIGTERM)
        return real_report(*words)

    previous = signal.signal(signal.SIGTERM, stopped_by_signal)
    try:
        globals()["git"] = stopped_git
        try:
            run(reason="stopped by SIGTERM")
        finally:
            globals()["git"] = real_git
        globals()["report"] = signalling_report
        try:
            run(expect="PASS")
            (home / ".drop").write_text("")
            run(reason="could not reach")
            (home / ".drop").unlink()
        finally:
            globals()["report"] = real_report
    finally:
        signal.signal(signal.SIGTERM, previous)

    # A reference that names no commit.
    args = namespace("fresh", str(verify))
    args.ref = "no-such-ref"
    with contextlib.redirect_stderr(out):
        assert execute(args, records, repo) == 1
    assert read_history(records)[-1]["result"] == "NOT RUN"


def assert_gone(pid_file):
    """The process whose pid the host's command wrote is no longer running. A killed process
    that nobody has reaped yet is a zombie, and counts as gone."""
    pid = int(pid_file.read_text())
    for _ in range(80):
        try:
            state = pathlib.Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()[0]
        except FileNotFoundError:
            return
        if state == "Z":
            return
        time.sleep(0.25)
    raise AssertionError(f"process {pid} from {pid_file} still runs after its run was stopped")


def stopped_by_signal(number, frame):
    raise NotRun(f"stopped by {signal.Signals(number).name}")


@contextlib.contextmanager
def signals_ignored():
    """Drops SIGTERM and SIGHUP while the history row is written, so a signal cannot leave the
    row half written or missing. The run is ending anyway."""
    saved = {number: signal.signal(number, signal.SIG_IGN) for number in (signal.SIGTERM, signal.SIGHUP)}
    try:
        yield
    finally:
        for number, handler in saved.items():
            signal.signal(number, handler)


def not_run(records, commit, error, repo):
    """Writes the NOT RUN row for a run that ended without a result, and says why."""
    reason = str(error) if isinstance(error, NotRun) else f"{type(error).__name__}: {error}"
    with signals_ignored():
        record(records, commit, "NOT RUN", [], "", f"Reason: {reason}", repo)
    print(f"NOT RUN: {reason}", file=sys.stderr)
    return 1


def execute(args, records, repo=REPO):
    """Runs verify on the host and records the outcome. Every way to end writes a history row, and
    the result is the exit status: 0 only for PASS."""
    commit = args.ref
    try:
        try:
            commit = git("rev-parse", "--short=12", f"{args.ref}^{{commit}}", repo=repo).strip()
        except subprocess.CalledProcessError:
            raise NotRun(f"--ref {args.ref!r} names no commit") from None
        output, status, canon = run_on_host(args, commit, repo)
        result, failed, seconds = outcome(output, status)
        detail = ""
        if result != "PASS":
            kept = records / commit
            kept.mkdir(parents=True, exist_ok=True)
            (kept / "output.txt").write_text(output)
            problem = fetch_logs([*shlex.split(args.ssh), *SSH_OPTIONS], args.host, canon, kept, args.nonce)
            detail = f"Logs: {kept}" + (f" (part logs missing: {problem})" if problem else "")
            if result == "NOT RUN":
                detail = f"Reason: verify ended with status {status} and no total line. {detail}"
    except (Exception, KeyboardInterrupt) as e:
        return not_run(records, commit, e, repo)
    with signals_ignored():
        record(records, commit, result, failed, seconds, detail, repo)
    print(f"{result}: {records / 'latest.md'}")
    return 0 if result == "PASS" else 1


def main():
    if sys.argv[1:] == ["selftest"]:
        selftest()
        return
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--host", required=True, help="ssh destination of the build host: name or user@name")
    parser.add_argument("--dir", required=True, help="the checkout folder on the host")
    parser.add_argument("--records", required=True, type=pathlib.Path, help="folder here for the results")
    parser.add_argument("--ref", default="main", help="the commit to verify")
    parser.add_argument("--command", default="just verify", help="the verify command, run in --dir")
    parser.add_argument("--ssh", default="ssh", help="the program that reaches the host")
    parser.add_argument("--limit", type=int, default=LIMIT_SECONDS, help="seconds the run may take in all")
    parser.add_argument("--queue-limit", type=int, default=QUEUE_LIMIT_SECONDS,
                        help="seconds the run may wait for the host's brolgac-lock")
    args = parser.parse_args()
    args.lock_answer = LOCK_ANSWER_SECONDS
    args.nonce = secrets.token_hex(16)
    signal.signal(signal.SIGTERM, stopped_by_signal)
    signal.signal(signal.SIGHUP, stopped_by_signal)
    sys.exit(execute(args, args.records.resolve()))


if __name__ == "__main__":
    main()
