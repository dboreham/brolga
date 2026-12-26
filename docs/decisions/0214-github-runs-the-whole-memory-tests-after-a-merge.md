# 0214: GitHub runs the whole memory tests after a merge

- Status: adopted
- Date: 2026-12-24

## Decision

`just verify` runs `gc-stress` and `asan` in full only for a change to the runtime, the collector or code generation, which includes the optimizer. For any other change it runs them on the differential tests that the change adds or edits.

GitHub runs both in full on `main` after each merge (`.github/workflows/stress-suite.yml`), divided over 12 machines.

- `NOT_IN_MACHINE_CODE` in `scripts/guards/verify_tier.py` lists the paths that don't need them. A path it does not list runs them in full.
- A run without changed paths, such as a release's or the nightly one, keeps both in full.
- A failure on GitHub is handled before the next release.

## Measured

On 2026-12-24:

| | Time |
| --- | --- |
| `just verify`, every part, i9-13900HX | 2,441 s |
| The same without the two parts | 1,329 s |
| Both parts on GitHub's machines | 26 min |

Of the last 38 merges that changed code, 23 would still run both parts in full.

## What is given up

A memory fault that only these two parts find, in a change to the library or the frontend, shows up about half an hour after the merge. While one run is going, GitHub keeps only the newest commit waiting, so a failure can belong to any merge since the last run.

## What would reopen it

- Such a fault reaches `main` more than once.
- GitHub's machines are no longer free for a public repository.
