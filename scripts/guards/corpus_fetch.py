#!/usr/bin/env python3
"""Fetch every corpus source in tests/corpus/manifest.toml at its pinned commit.

Each source becomes a sparse, shallow, detached checkout under <cache>/sources/<name>, holding only
the manifest's `fetch` patterns. Jars come from Maven Central into <cache>/jars, or from Google's
copy of it while Central refuses, and are checked against their sha256. A release jar source also
fetches its binary by sha256. Running it again verifies the existing tree and changes nothing.

usage: corpus_fetch.py [--cache DIR] [--only NAME ...] [--tier TIER] [--exclude-tier TIER]
                       [--jars-file FILE]
--jars-file names another TOML file of [[jar]] entries (tests/status/demand-libraries.toml) whose
jars are fetched into the same cache.

A source always comes with its jars. The comparison with OpenJDK needs TeaVM's, because it makes an
import again for each changed file under classlib/src/, and the import tool resolves names in them.
The cache defaults to $JCL_CORPUS_CACHE, then target/corpus-cache.
"""

import argparse
import hashlib
import pathlib
import subprocess
import sys
import time
import tomllib
import urllib.error
import urllib.request

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import corpus_lib  # noqa: E402

# The answers of a server that takes no more requests for now.
BUSY = (429, 503)


def git(repo, *args, capture=False):
    cmd = ["git", "-C", str(repo), "-c", "advice.detachedHead=false", *args]
    if capture:
        return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout.strip()
    subprocess.run(cmd, check=True)
    return None


def fetch_source(cache, source):
    repo = corpus_lib.source_dir(cache, source)
    commit = source["commit"]
    patterns = source["fetch"]

    if not repo.exists():
        repo.mkdir(parents=True)
        git(repo, "init", "-q")
        git(repo, "remote", "add", "origin", source["repository"])
    elif git(repo, "remote", "get-url", "origin", capture=True) != source["repository"]:
        raise SystemExit(f"{repo}: origin is not {source['repository']}; remove the folder and rerun")

    git(repo, "sparse-checkout", "set", "--no-cone", *patterns)

    if current_head(repo) != commit:
        print(f"{source['name']}: fetching {commit}", flush=True)
        git(repo, "fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", commit)
        git(repo, "checkout", "-q", "--detach", commit)

    head = git(repo, "rev-parse", "HEAD", capture=True)
    if head != commit:
        raise SystemExit(f"{source['name']}: HEAD is {head}, expected {commit}")
    dirty = git(repo, "status", "--porcelain", "--untracked-files=all", "--ignored", capture=True)
    if dirty:
        raise SystemExit(f"{source['name']}: checkout at {repo} has local changes:\n{dirty}")
    for licence in source["licence_files"]:
        if not (repo / licence).is_file():
            raise SystemExit(f"{source['name']}: licence file {licence} missing from the checkout")
    print(f"{source['name']}: {commit} ok", flush=True)


def current_head(repo):
    probe = subprocess.run(
        ["git", "-C", str(repo), "rev-parse", "--verify", "-q", "HEAD"],
        capture_output=True,
        text=True,
    )
    return probe.stdout.strip() if probe.returncode == 0 else None


def download(url, tries=3):
    """The bytes at `url`. A server that is busy (429 or 503) is asked up to `tries` times, after the
    time it names, or half a minute, and never after more than two minutes."""
    request = urllib.request.Request(url, headers={"User-Agent": "corpus-fetch"})
    for tries_left in reversed(range(tries)):
        try:
            with urllib.request.urlopen(request) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code not in BUSY or tries_left == 0:
                raise
            named = error.headers.get("Retry-After", "")
            wait = min(int(named), 120) if named.isdigit() else 30
            print(f"{url}: HTTP {error.code}, asking again in {wait} seconds", flush=True)
            time.sleep(wait)
    raise AssertionError("the last try returns or raises")


def download_jar(jar):
    """The bytes of `jar` from Maven Central, or from its copy when Central is busy (429 or 503).
    Central refuses GitHub's machines now and then."""
    central, copy = corpus_lib.jar_urls(jar)
    print(f"{jar['name']}: downloading {central}", flush=True)
    try:
        return download(central, tries=1)
    except urllib.error.HTTPError as error:
        if error.code not in BUSY:
            raise
        print(f"{jar['name']}: HTTP {error.code}, downloading {copy}", flush=True)
        return download(copy)


def fetch_jar(cache, jar):
    path = corpus_lib.jar_path(cache, jar)
    if path.exists():
        data = path.read_bytes()
    else:
        data = download_jar(jar)
    digest = hashlib.sha256(data).hexdigest()
    if digest != jar["sha256"]:
        raise SystemExit(f"{jar['name']}: sha256 {digest} does not match the manifest's {jar['sha256']}")
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    print(f"{jar['name']}: {jar['coordinates']} ok", flush=True)


def fetch_binary(cache, source):
    path = corpus_lib.binary_path(cache, source)
    if path.exists():
        data = path.read_bytes()
    else:
        data = download(source["binary_url"])
    digest = hashlib.sha256(data).hexdigest()
    if digest != source["binary_sha256"]:
        raise SystemExit(f"{source['name']}: binary sha256 {digest} does not match the manifest")
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    print(f"{source['name']}: release jar sha256 ok", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--cache", type=pathlib.Path, default=corpus_lib.default_cache())
    parser.add_argument("--only", nargs="+", default=[])
    parser.add_argument("--tier")
    parser.add_argument("--exclude-tier")
    parser.add_argument("--jars-file", type=pathlib.Path)
    args = parser.parse_args()

    manifest = corpus_lib.load_manifest()
    sources = corpus_lib.select_sources(manifest, args.only)
    if args.tier:
        sources = [source for source in sources if source["tier"] == args.tier]
    if args.exclude_tier:
        sources = [source for source in sources if source["tier"] != args.exclude_tier]
    cache = args.cache.resolve()
    jars = corpus_lib.jars_by_name(manifest)

    needed_jars = set()
    for source in sources:
        fetch_source(cache, source)
        if "binary_url" in source:
            fetch_binary(cache, source)
        for unit in source["unit"]:
            needed_jars.update(unit.get("jars", []))
    for name in sorted(needed_jars):
        fetch_jar(cache, jars[name])
    if args.jars_file:
        for jar in tomllib.loads(args.jars_file.read_text())["jar"]:
            fetch_jar(cache, jar)


if __name__ == "__main__":
    main()
