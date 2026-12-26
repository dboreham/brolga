#!/usr/bin/env python3
"""Checks that a machine account is endorsed by the person who operates it.

An agent that acts on the repository by itself uses a machine account (CONTRIBUTING.md, "Agents
and accounts"). Its owner vouches for it with a short signed text, kept in docs/contributors/ as
<bot login>.txt and <bot login>.txt.sig:

  brolga bot endorsement v1
  bot: <bot login> <the bot account's numeric id>
  owner: <owner login> <the owner account's numeric id>
  key: <the bot's signing key, as GitHub lists it: type and base64>
  date: <YYYY-MM-DD>
  I operate the account named as bot. It acts for me on this project, I answer for what it does
  here, and what it contributes is offered under MIT OR Apache-2.0.

(The statement is one line in the file.) The signature is the owner's, over the file's bytes:

  ssh-keygen -Y sign -n brolga-bot-endorsement -f <the owner's signing key> <bot login>.txt

An endorsement holds while all of this is true: the text is exactly of this form; both logins
still belong to the accounts with the ids it names; the signature verifies against a signing key
GitHub lists for the owner today; and the key it names is one GitHub lists as a signing key for
the bot today; its date is a real date; and docs/contributors/withdrawn does not list the bot's id
with that date or a later one. Numeric ids are named because a login can be given up and
registered by someone else.

An owner withdraws an endorsement by removing their own signing key from GitHub, or with a pull
request that deletes the two files and adds a line "<bot id> <YYYY-MM-DD>" to
docs/contributors/withdrawn. The line is what makes it last: the deleted files stay in the
history, and without it anyone could put them back. A later endorsement needs a later date, and
so a new signature by the owner.

The endorsement is worth what the owner's key is worth. An owner signs it with a key that no
agent on their machines can use: one that needs a touch or a passphrase each time, not one that
sits unlocked in an ssh-agent.

  bot_endorsement.py template BOT OWNER   print the text for the owner to sign (reads GitHub)
  bot_endorsement.py check [BOT ...]      check the named endorsements, or all (reads GitHub)
  bot_endorsement.py selftest

`template` and `check` read public account data through `gh api`.
"""

import argparse
import datetime
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

NAMESPACE = "brolga-bot-endorsement"
HEADER = "brolga bot endorsement v1"
STATEMENT = ("I operate the account named as bot. It acts for me on this project, I answer for what it "
             "does here, and what it contributes is offered under MIT OR Apache-2.0.")
FOLDER = pathlib.Path(__file__).resolve().parents[2] / "docs" / "contributors"
LOGIN = r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?"
FORM = re.compile(
    rf"{re.escape(HEADER)}\n"
    rf"bot: (?P<bot>{LOGIN}) (?P<bot_id>[1-9][0-9]*)\n"
    rf"owner: (?P<owner>{LOGIN}) (?P<owner_id>[1-9][0-9]*)\n"
    r"key: (?P<key>[a-z0-9@.-]+ [A-Za-z0-9+/]+=*)\n"
    r"date: (?P<date>[0-9]{4}-[0-9]{2}-[0-9]{2})\n"
    rf"{re.escape(STATEMENT)}\n")


class Refused(Exception):
    """Why an endorsement does not hold."""


def run(args, data=None):
    return subprocess.run(args, input=data, capture_output=True)


def render(bot, bot_id, owner, owner_id, key, date):
    return f"{HEADER}\nbot: {bot} {bot_id}\nowner: {owner} {owner_id}\nkey: {key}\ndate: {date}\n{STATEMENT}\n"


def parse(text):
    """The fields of an endorsement text, which must be exactly of the form in the module comment."""
    match = FORM.fullmatch(text)
    if match is None:
        raise Refused("the text is not of the endorsement form")
    fields = match.groupdict()
    try:
        datetime.date.fromisoformat(fields["date"])
    except ValueError:
        raise Refused("the date is not a date") from None
    if fields["bot"].lower() == fields["owner"].lower() or fields["bot_id"] == fields["owner_id"]:
        raise Refused("an account cannot endorse itself")
    return fields


def signed_by(text, signature, keys):
    """Whether `signature` over `text` verifies against one of `keys` (each "type base64")."""
    with tempfile.TemporaryDirectory() as folder:
        allowed = pathlib.Path(folder) / "allowed"
        allowed.write_text("".join(f"owner {key}\n" for key in keys))
        sig = pathlib.Path(folder) / "sig"
        sig.write_bytes(signature)
        out = run(["ssh-keygen", "-Y", "verify", "-f", str(allowed), "-I", "owner", "-n", NAMESPACE, "-s", str(sig)],
                  text.encode())
    return out.returncode == 0


def verify(text, signature, account_ids, signing_keys):
    """The fields of an endorsement that holds. `account_ids` maps a login to the id GitHub gives
    it today, and `signing_keys` a login to its signing keys today."""
    fields = parse(text)
    for role in ("bot", "owner"):
        login = fields[role]
        if account_ids(login) != fields[f"{role}_id"]:
            raise Refused(f"{login} is not the account with id {fields[f'{role}_id']}")
    if fields["key"] not in signing_keys(fields["bot"]):
        raise Refused(f"GitHub does not list the named key as a signing key of {fields['bot']}")
    if not signed_by(text, signature, signing_keys(fields["owner"])):
        raise Refused(f"no signing key GitHub lists for {fields['owner']} made the signature")
    return fields


def github_id(login):
    out = run(["gh", "api", f"users/{login}", "-q", ".id"])
    if out.returncode != 0:
        if b"HTTP 404" in out.stderr:
            raise Refused(f"GitHub has no account {login}")
        raise Refused(f"could not read GitHub: {out.stderr.decode(errors='replace').strip()}")
    return out.stdout.decode().strip()


def github_keys(login):
    out = run(["gh", "api", "--paginate", f"users/{login}/ssh_signing_keys", "-q", ".[].key"])
    if out.returncode != 0:
        raise Refused(f"could not read GitHub: {out.stderr.decode(errors='replace').strip()}")
    return [" ".join(line.split()[:2]) for line in out.stdout.decode().splitlines() if line.strip()]


def withdrawn(folder):
    """Each withdrawal in `folder`: a bot's numeric id and the date from which it holds."""
    listed = folder / "withdrawn"
    lines = listed.read_text(encoding="ascii").splitlines() if listed.is_file() else []
    out = []
    for line in lines:
        if not re.fullmatch(r"[1-9][0-9]* [0-9]{4}-[0-9]{2}-[0-9]{2}", line):
            sys.exit(f"bot_endorsement: {listed} has a line that is not '<bot id> <YYYY-MM-DD>'")
        out.append(tuple(line.split()))
    return out


def check_one(folder, bot, account_ids, signing_keys):
    """The fields of the endorsement of `bot` kept in `folder`, which must hold."""
    text, sig = folder / f"{bot}.txt", folder / f"{bot}.txt.sig"
    if not re.fullmatch(LOGIN, bot) or not text.is_file() or not sig.is_file():
        raise Refused("no endorsement in docs/contributors")
    try:
        # The bytes that were signed, unchanged: no newline or encoding conversion.
        signed = text.read_bytes().decode("ascii")
    except UnicodeDecodeError:
        raise Refused("the text is not of the endorsement form (it is not plain ASCII)") from None
    if "\r" in signed:
        raise Refused("the text is not of the endorsement form (its lines end in CR LF; write it with LF and sign again)")
    fields = verify(signed, sig.read_bytes(), account_ids, signing_keys)
    if fields["bot"].lower() != bot.lower():
        raise Refused(f"the file endorses {fields['bot']}")
    for bot_id, since in withdrawn(folder):
        if bot_id == fields["bot_id"] and fields["date"] <= since:
            raise Refused(f"withdrawn on {since}")
    return fields


def template(bot, owner):
    try:
        keys = github_keys(bot)
        if len(keys) != 1:
            sys.exit(f"bot_endorsement: {bot} has {len(keys)} signing keys on GitHub; it needs exactly one to name")
        today = datetime.datetime.now(datetime.timezone.utc).date().isoformat()
        sys.stdout.write(render(bot, github_id(bot), owner, github_id(owner), keys[0], today))
    except Refused as why:
        sys.exit(f"bot_endorsement: {why}")


def check(bots):
    if not bots:
        bots = sorted(path.stem for path in FOLDER.glob("*.txt"))
    failed = False
    for bot in bots:
        try:
            fields = check_one(FOLDER, bot, github_id, github_keys)
            print(f"ok {bot} (owner {fields['owner']}, {fields['date']})")
        except Refused as why:
            failed = True
            print(f"FAIL {bot}: {why}")
    return 1 if failed else 0


def selftest():
    with tempfile.TemporaryDirectory() as folder:
        folder = pathlib.Path(folder)

        def keypair(name):
            path = folder / name
            made = run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "", "-f", str(path)])
            assert made.returncode == 0, made.stderr
            return path, " ".join(path.with_suffix(".pub").read_text().split()[:2])

        def sign_bytes(key, data, namespace=NAMESPACE):
            out = run(["ssh-keygen", "-q", "-Y", "sign", "-n", namespace, "-f", str(key)], data)
            assert out.returncode == 0, out.stderr
            return out.stdout

        def sign(key, text, namespace=NAMESPACE):
            return sign_bytes(key, text.encode(), namespace)

        owner_key, owner_pub = keypair("owner")
        bot_key, bot_pub = keypair("bot")
        other_key, other_pub = keypair("other")
        ids = {"ann": "7", "ann-bot": "8"}
        keys = {"ann": [other_pub, owner_pub], "ann-bot": [bot_pub]}
        text = render("ann-bot", "8", "ann", "7", bot_pub, "2026-01-02")
        good = sign(owner_key, text)

        def refused(text, signature, ids=ids, keys=keys):
            try:
                verify(text, signature, lambda login: ids.get(login), lambda login: keys.get(login, []))
            except Refused as why:
                return str(why)
            return None

        assert refused(text, good) is None
        assert parse(text)["owner"] == "ann" and parse(text)["key"] == bot_pub

        # The signature must be the owner's, over these bytes, for this purpose.
        assert "made the signature" in refused(text, sign(bot_key, text))
        assert "made the signature" in refused(text, sign(owner_key, text, "git"))
        assert "made the signature" in refused(text, b"not a signature")
        later = render("ann-bot", "8", "ann", "7", bot_pub, "2026-01-03")
        assert "made the signature" in refused(later, good)

        # A key either account no longer lists ends the endorsement.
        assert "made the signature" in refused(text, good, keys={"ann": [other_pub], "ann-bot": [bot_pub]})
        assert "does not list" in refused(text, good, keys={"ann": [owner_pub], "ann-bot": [other_pub]})

        # A login that now belongs to another account is not the account that was endorsed.
        assert "not the account" in refused(text, good, ids={"ann": "7", "ann-bot": "9"})
        assert "not the account" in refused(text, good, ids={"ann": "70", "ann-bot": "8"})
        assert "not the account" in refused(text, good, ids={"ann": "7"})

        # Only the exact form counts.
        for wrong in (text + "\n", text.replace(STATEMENT, STATEMENT + " Mostly."), text.replace(" v1", " v2"),
                      text.replace("bot: ann-bot 8", "bot: ann-bot 08"), text.replace("\n", "\r\n"),
                      text.replace("owner: ann 7\n", ""), "", text.replace("bot: ann-bot", "bot: ann/../x")):
            assert refused(wrong, sign(owner_key, wrong)) == "the text is not of the endorsement form", wrong
        own = render("ann", "7", "ann", "7", owner_pub, "2026-01-02")
        assert refused(own, sign(owner_key, own)) == "an account cannot endorse itself"
        cased = render("Ann", "8", "ann", "7", owner_pub, "2026-01-02")
        assert refused(cased, sign(owner_key, cased)) == "an account cannot endorse itself"
        undated = render("ann-bot", "8", "ann", "7", bot_pub, "2026-13-45")
        assert refused(undated, sign(owner_key, undated)) == "the date is not a date"

        # An owner with no signing key has signed nothing.
        assert "made the signature" in refused(text, good, keys={"ann": [], "ann-bot": [bot_pub]})

        # The files as `check` reads them.
        kept = folder / "kept"
        kept.mkdir()

        def kept_refused(name="ann-bot", data=text.encode(), signature=good):
            (kept / "ann-bot.txt").write_bytes(data)
            (kept / "ann-bot.txt.sig").write_bytes(signature)
            try:
                check_one(kept, name, lambda login: ids.get(login), lambda login: keys.get(login, []))
            except Refused as why:
                return str(why)
            return None

        assert kept_refused() is None
        assert kept_refused(name="ann") == "no endorsement in docs/contributors"
        assert kept_refused(name="../ann-bot") == "no endorsement in docs/contributors"
        crlf = text.replace("\n", "\r\n").encode()
        assert "CR LF" in kept_refused(data=crlf, signature=sign_bytes(owner_key, crlf))
        marked = b"\xef\xbb\xbf" + text.encode()
        assert "plain ASCII" in kept_refused(data=marked, signature=sign_bytes(owner_key, marked))
        wide = text.encode("utf-16")
        assert "plain ASCII" in kept_refused(data=wide, signature=sign_bytes(owner_key, wide))
        (kept / "ann-bot.txt").write_bytes(text.encode())
        (kept / "ann-bot.txt.sig").write_bytes(good)
        (kept / "other-bot.txt").write_bytes(text.encode())
        (kept / "other-bot.txt.sig").write_bytes(good)
        try:
            check_one(kept, "other-bot", lambda login: ids.get(login), lambda login: keys.get(login, []))
            raise AssertionError("a file may not endorse another bot")
        except Refused as why:
            assert str(why) == "the file endorses ann-bot"

        # A withdrawal outlasts the files being put back, and a later endorsement replaces it.
        (kept / "withdrawn").write_text("8 2026-01-02\n9 2026-01-01\n")
        assert kept_refused() == "withdrawn on 2026-01-02"
        assert kept_refused(data=later.encode(), signature=sign(owner_key, later)) is None
        (kept / "withdrawn").write_text("8 2026-01-01\n")
        assert kept_refused() is None
    print("bot_endorsement selftest: ok")


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    make = commands.add_parser("template")
    make.add_argument("bot")
    make.add_argument("owner")
    commands.add_parser("check").add_argument("bots", nargs="*")
    commands.add_parser("selftest")
    args = parser.parse_args()
    for tool in ("ssh-keygen",) + (() if args.command == "selftest" else ("gh",)):
        if shutil.which(tool) is None:
            sys.exit(f"bot_endorsement: {tool} is not installed")
    if args.command == "template":
        template(args.bot, args.owner)
    elif args.command == "check":
        return check(args.bots)
    else:
        selftest()
    return 0


if __name__ == "__main__":
    sys.exit(main())
