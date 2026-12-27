# 0214: GitHub runs the whole memory tests once a day

- Status: adopted
- Date: 2026-12-24
- Amended: 2026-12-26, once a day instead of after each merge

## Decision

`just verify` runs `gc-stress` and `asan` in full only for a change to the runtime, the collector or code generation, which includes the optimizer. For any other change it runs them on the differential tests that the change adds or edits.

GitHub runs both in full on `main` once a day (`.github/workflows/stress-suite.yml`), divided over 12 machines. For a release the owner starts a run by hand.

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

At first every merge started a run. On 2026-12-25 (UTC) 26 of them finished. Four later runs took 4.7 to 5.4 hours of machine time each, so that day used about 130 hours. GitHub's [terms for Actions](https://docs.github.com/en/site-policy/github-terms/github-terms-for-additional-products-and-features) allow testing a public project on its machines. They also exclude a burden "disproportionate to the benefits provided to users", and say that "excessive usage may result in the restriction of access". They give no number.

## What is given up

A memory fault that only these two parts find, in a change to the library or the frontend, shows up as much as a day after the merge. It can belong to any merge since the last run, so finding the cause takes runs of the failing test on a build host.

## What would reopen it

- Such a fault reaches `main` more than once.
- GitHub's machines are no longer free for a public repository.
