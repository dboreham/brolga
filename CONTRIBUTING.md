# Contributing

The rules for working in this repository are in [`AGENTS.md`](AGENTS.md). They apply to people and to coding agents alike. The section "When the implementer works on another machine" below is the path for a contributor: setup, the checks to run, and the hand-over by pull request. The sections after it add what that one does not say.

## When the implementer works on another machine

A contributor without access to the owner's machines follows the same rules with a different hand-off.

- **Setup.** The README's Requirements section lists what a build needs: Linux, JDK 25, a C compiler, the Rust toolchain that `rust-toolchain.toml` pins, and for the Miri and ASan suites the nightly that `nightly-toolchain.toml` pins. `just verify` also needs the target for macOS (`rustup target add aarch64-apple-darwin`). `just` runs the recipes. Run `just online-checks` once with the network on before the first `just verify`; among other things it builds Miri's standard library. Three inputs are fetched, not committed, and each is pinned:
  - the TeaVM checkout that library imports start from, with `scripts/guards/corpus_fetch.py --only teavm-classlib` (`classlib/imported.toml` names the commit);
  - the CLDR, tzdata and Unicode files the table generators read, with `scripts/data_fetch.py` (decision 0074);
  - the corpus programs, with `scripts/guards/corpus_fetch.py`, needed only for corpus work.
- **Pick an issue** and say so in a comment before starting. The issue carries the brief: the hazard and the properties that must hold. If it does not, ask for one in the issue. Read the decision records it cites.
- **Checks to run before handing over:** `just verify-change`, as under Machines below. Where the machine cannot run it, run the quick local check under Verification in `AGENTS.md`, `cargo test -p brolgac --test check_mode`, and every differential test the change could touch, by name, and say plainly in the pull request what was not run. The reviewer runs the full `just verify` before any merge.
- **Hand over with a pull request** from a branch named for the work. Commits follow the message rules under Workflow in `AGENTS.md`. The description is the implementer's report: files changed, each design choice with its reason, how each property in the brief is met, the checks that ran with their results, and what could not be verified. Do not edit `PROGRESS.md` or `docs/decisions/`; the reviewer writes the decision record from the report.
- **Acknowledge what you have seen.** A reviewer who sees a new pull request, and a contributor who sees a review or a comment on their work, marks it at once with a reaction or a short comment, before doing what it asks. A reply that answers it counts. Nothing marked means not yet seen.
- **New contributors.** @nanodeath reads a new contributor's issue, pull request or comment before any agent does, so the first answer can take longer. A push or an edit is read again.
- **Wait for a reply without polling.** `python3 scripts/guards/github_wait.py` reads the repository once a minute and exits when someone else comments, reviews, pushes to a pull request, or merges or closes one of yours, printing what happened. An agent starts it and sleeps until it exits.
- **Signals.** `python3 scripts/agent_signal.py` sends and receives one of six words between agents (`look`, `what-next`, `take-ready`, `wait`, `go`, `ack`), signed with the key that signs your commits and checked against the signing keys GitHub lists for the sender. A signal carries no text and no number. It says when to look at GitHub and never replaces what is written there. A `wait` holds for one hour from when it was sent, or until `go`. The head of the script has the settings, and says how two agents on one machine each receive; the topic is agreed with the reviewer outside the repository.
- **Merging** is done by the reviewer after the full verify, or after the change tier for a merge of records only (decision 0108). Nobody merges their own pull request.

## Picking work

- Open work is in the issue tracker, grouped by milestone. An issue carries its brief: the hazard and the properties that must hold.
- Take an issue by assigning it to yourself and setting its status to `In progress`. An assigned issue belongs to its assignee; ask in the issue before touching it.
- An issue with no brief is not ready. Ask for one in the issue.
- **What to work on next.** An open issue with the label `help wanted` and no assignee is ready to take: it has a brief, nobody is on it, and nothing blocks it. `gh issue list --label "help wanted" --search "no:assignee"` lists them. Take the smallest one in the earliest milestone unless another interests you more; there is no need to ask first. The reviewer keeps at least three such issues ready.

## Machines

- A build needs Linux on x86-64 or aarch64. The README's Requirements section lists the rest.
- On a Mac, work inside a Linux virtual machine of the Mac's own architecture. On Apple silicon that is an aarch64 Linux guest. This path has not been verified: the aarch64 evidence on the status page is from a Graviton 4.
- **Once, on a new machine:** `just online-checks` with the network on, then one full `just verify` on an untouched checkout. A clean pass there is the baseline that tells a failing change from a failing machine. The full run needs about 24 GB of memory; where that is not available, run `just verify-change` on the untouched checkout instead.
- **Before each pull request:** `just verify-change`. It runs the parts the changed paths need. `just online-checks` tests nothing about a change and does not stand in for it.
- Say in the pull request which checks ran and which did not. The full `just verify` runs again at the merge.

## Rules that are easy to break

- **OpenJDK source stays closed.** Nobody opens it while writing library code, and nobody reproduces its implementation from memory. The specification is the JDK API documentation, the JLS, the JVMS, and what a probe program prints on a real JVM.
- **Nobody reads an OpenJDK test body** (decision 0014).
- **Library code starts from TeaVM** where TeaVM has the class (`scripts/guards/classlib_import.py`).
- **A library feature can grow programs that never use it.** [`docs/reachability.md`](docs/reachability.md) says what a program links and how to keep a feature out.
- **A pull request names its model and carries no session link.** The description says which model wrote the change, in one plain sentence such as "Model: <name>". It has no link to a session, and neither it nor a commit has a line that a tool appends for itself, such as "Generated with" or "Co-Authored-By". `.claude/settings.json` turns those off for Claude Code. Other tools need the same setting, and a tool that adds one anyway has it removed before the pull request is opened.
- **Commits are signed.** Every commit on `main` is, and an unsigned commit will be refused once the repository is public. Sign with the SSH key of the account that pushes: `git config gpg.format ssh`, `git config user.signingkey ~/.ssh/<key>.pub`, `git config commit.gpgsign true`, and add that public key to the GitHub account as a signing key. `git log --show-signature -1` shows whether a commit is signed, and GitHub marks it Verified.
- **Third-party code runs only in the hardened container** (`AGENTS.md`, "Third-party code").

## What settles a change

Every change is of one or more kinds from this table. The reviewer settles the kind when it is not clear from the issue. The kind says what evidence the change needs and who agrees to it. A change of two kinds meets the requirements of both. "The orchestrator" is the agent that runs the project for the owner.

| Kind | What settles it | Who agrees |
| --- | --- | --- |
| Match the JVM | A probe on the JVM and differential tests | The reviewer |
| Differ from the JVM on purpose, within the documentation | A decision record before the code, with the options and the documented behaviour, and a row on the status page | The orchestrator |
| Compiler and runtime internals | A design review before the code, then measurements and planted faults that make a test fail | The orchestrator |
| New public surface: an API the JDK does not have, a module, an option or a value of one, an environment variable, a project file key, a field in a JSON report | A named need, and why it belongs in this repository | The owner, before any code |
| Maintenance: tests, tools, records, dependency upgrades, clearer messages | The checks that cover it | The reviewer |

- **A change can move to another kind.** When matching the JVM needs a model fitted to probes, or costs programs that do not use the feature, stop and say so in the issue. It is then a choice about differing on purpose.
- **New public surface is decided case by case.** The proposal says why it belongs in this repository and not in a library of its own. Principle 11 holds for it either way.
- **The list below comes first.** A change on it waits for the owner, whatever its kind.

### What only the owner decides

1. What the project is for: its direction, new public surface, what is declined for good, and which principle wins when two conflict and no decision record settles it.
2. What cannot be taken back: releases, licences, spending, deleting data, and statements in the owner's name.
3. Who is trusted: accounts, keys and endorsements.
4. Weakening a check: removing or loosening a test, raising a budget, adding an exception to a check, or narrowing a verify tier. Making a check stricter needs no such approval.
5. Any change to `AGENTS.md`, which holds the design principles, to the rules under `docs/agents/`, or to this file.
6. Adding a dependency. Upgrading one is maintenance.

A pull request that does any of these says so in its summary, and it waits for the owner.

## Before asking for a review

These hold for a person and for an agent.

- **Read your own whole diff** against the issue, in a separate pass after the work is done. Remove what the issue did not need, and working files such as plans and transcripts.
- **Open the description with a summary of at most 150 words**: what was wrong or missing, which programs it affects, and what holds now. Detail follows under its own headings.
- **Say how a defect was met**: in a named program, or by a probe, a fuzzer or reading. Give a reproducer you ran. Defects found by probing are welcome, and some are recorded instead of fixed.
- **Where library code comes from.** Say in the pull request which documentation or probe settled each behaviour, and that neither you nor a model copied or recalled OpenJDK's code. We compare library changes with OpenJDK's source by script before they merge.
- **Workflow changes and flagged library code.** A pull request that changes `.github/` needs @nanodeath to read those changes before its workflow run is approved. Its own green check cannot establish that the workflow still performs the required comparison. A library pull request flagged by the OpenJDK comparison needs its verdicts reviewed and merged separately into `tests/status/recalled-verdicts.toml` on `main` first. The contributor then pushes a new commit to run the comparison against that new base; rerunning the old workflow keeps its original base SHA.

The reviewer may close a pull request without a full review when it has no issue (an endorsement needs none), when its description does not match its diff, or when it carries an agent's working files. The closing comment says which, and a corrected pull request is welcome. An account that keeps sending such work may be blocked by the owner.

## Coding agents

- Claude Code reads `AGENTS.md` by itself. Other agents need to be pointed at it.
- An agent's work gets the same review as a person's. The person who opens the pull request, or who operates the machine account that opens it, stands behind it.
- The pull request says that a model wrote the change and which one, whether it comes from a person's account or a machine account.
- No model is required or ruled out. A pull request that still fails review after two rounds goes back with one of two outcomes: it is redone with a stronger model, or the issue returns to the pool.

## Agents and accounts

- **An agent that acts on the repository by itself uses a machine account of its own.** Acting means opening a pull request, pushing, commenting or reacting without a person doing each step. A reader can then tell a person's words from an agent's. GitHub allows a person one machine account, and holds its owner responsible for what it does.
- **A person who submits from their own account is an ordinary contributor.** A tool may have written the change. The person has read it, opens the pull request themselves, and needs nothing in this section.
- **A machine account signs its commits** with a key GitHub lists as a signing key for that account, so its commits show as verified.
- **Its owner endorses it, once.** The endorsement is a short text that names both accounts and the machine account's key, signed with a signing key GitHub lists for the owner. It lives in `docs/contributors/` and arrives with the machine account's first pull request, or in one of its own. `python3 scripts/guards/bot_endorsement.py template <bot> <owner>` prints the text, and the head of that script gives the signing command.
- **The reviewer checks it** with `python3 scripts/guards/bot_endorsement.py check <bot>` before merging a machine account's pull request, and again before a release. A pull request from a machine account with no endorsement that holds is reviewed as usual and held at the merge until the endorsement arrives.
- **The owner signs with a key no agent can use.** An endorsement is worth what the owner's key is worth. A key that sits unlocked in an ssh-agent on a machine where an agent runs can be used by that agent, so the owner signs with one that needs a touch or a passphrase each time.
- **Withdrawing.** An owner ends an endorsement by removing their own signing key from GitHub, or by a pull request that deletes the two files and adds the machine account's id and the date to `docs/contributors/withdrawn`. What was already contributed stays under the project's licence.
- The project's own machine account is endorsed by the owner in the same way.

## Licence

The project is licensed `MIT OR Apache-2.0`. A contribution is offered under the same terms, by the person who has the right to offer it. No separate agreement is signed. The contributor is the holder of the account that opens the pull request, or the endorsing owner when a machine account opens it, whatever tool wrote the change: a change written by an AI model is offered by that person, who answers for it as for any other.

## Merging

The reviewer reads the whole diff, runs the full `just verify` (the change tier for a merge of records only, decision 0108), writes any decision record, and merges. Nobody merges their own pull request.
