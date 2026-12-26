# 0108: A merge of records runs the change tier

- Status: adopted
- Date: 2026-12-12

## Decision

A merge runs the change tier of `just verify`, and not the full run, when every path it changes needs only the parts that run for any change: `static` and the four table checks. The table `RULES` in `scripts/guards/verify_tier.py` decides this, read from `main` and not from the branch being merged. Any other merge keeps the full run.

## Context

Every merge ran the full `just verify`, whatever it touched. On 2026-12-12 a merge of two text files (`CONTRIBUTING.md` and a settings file) waited 20 minutes for a build host and then ran every part for another 20, including the collector stress run, AddressSanitizer and Miri. Decision records, release notes and the cost log are a steady share of merges.

The full run at every merge was kept after 2026-12-10, when a records commit broke `main`. That commit ran no checks at all. The check that would have caught it, `status.py --check-evidence`, is in `static`, so the change tier runs it.

## Evidence

- The tier table sends a path it does not list to the full run, and `verify_tier.py` itself is not listed, so a branch cannot class itself as records.
- A records change took 20 s in the change tier on the reference machine on 2026-12-11, against about 1,200 s for the full run on a build host on 2026-12-12.
- Classification was checked on four sample batches: two records give the change tier; an unlisted file, the tier script, and a records file beside a library file each give the full run.

## What is given up

The comparison line between the two tiers is not printed for these merges, so a part wrongly left out of the table for a records path is not caught at the merge. The next merge that touches code runs every part on the merged tree, and that run would catch it.

## What would reopen it

A failure on `main` traced to a merge that ran only the change tier.
