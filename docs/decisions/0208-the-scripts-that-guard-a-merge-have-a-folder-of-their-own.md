# 0208: The scripts that guard a merge have a folder of their own

- Status: adopted
- Date: 2026-12-24

## Decision

A script belongs in `scripts/guards/` when a wrong edit to it could let a change merge that should not, or could let outside text reach an agent. `CODEOWNERS` names that folder, so every change in it needs the owner. The other scripts in `scripts/` no longer do.

The folder holds:

| Scripts | Job |
| --- | --- |
| `recalled_code.py`, `recalled_merge.py`, `corpus_fetch.py`, `corpus_lib.py`, `classlib_import.py` | The comparison with OpenJDK, and what it imports or runs |
| `weaker_check.py`, `verify.py`, `verify_tier.py`, `main_verify.py`, `github_checks.py`, `bot_endorsement.py` | What is checked before a merge, and who is trusted |
| `outside_items.py`, `github_wait.py` | What outside text reaches an agent |
| `public_surface.py` | Which public names the owner has agreed to |

Three rules keep the folder meaningful:

- **A GitHub workflow runs no script from outside the folder.** `github_checks.py` fails when one is named. A workflow that is only started by hand and whose token can only read is exempt, because its result decides no merge. `mac-suite.yml` is one, and it runs `scripts/dist_check.py`.
- **`CODEOWNERS` and the list in `weaker_check.py` agree.** `github_checks.py` compares them.
- **A change to a script outside the folder that a check runs is still listed** by `weaker_check.py`, for the reviewer to answer. When an agent wrote the change, a model from another company reviews it.

## Context

The owner had to approve every change to `scripts/`. Most of them were a sample list, a table generator or a release probe. A pull request then waited for a person, and a merge in the meantime dismissed the approval.

## Options

| Option | Why, or why not |
| --- | --- |
| A folder for the guards | Chosen. Its place says what a script is, and `CODEOWNERS` needs one line |
| Single files in `CODEOWNERS` | Nothing about a file says that it belongs on the list, so a new guard is easily left off |
| All of `scripts/` | Nearly every library branch waits for the owner |

A folder also closes a gap. Python looks for an import beside the running script first, so a new file in `scripts/` could have taken the place of a module that the comparison imports. Now only a file in the folder can.

## Evidence

- The self-tests of all scripts pass from their new places.
- `weaker_check.py selftest` plants a guard that moves out of the folder, a file in it that hides a module of the standard library, and a changed and a deleted script outside it.
- `github_checks.py selftest` plants workflows that run a script outside the folder, directly and by a path through it.
- It also gives the workflow that is started by hand another trigger, wider permissions and a secret. Each one ends the exemption.

## What is given up

`verify.py` imports scripts that lie outside the folder, such as the compile-time budget and the sample lists, and `status.py` checks the evidence of the status page. An edit there can weaken a check without the owner. The reviewer has to see it.

## What would reopen it

A weakened check that reached `main` through a script outside the folder. That script then moves in.
