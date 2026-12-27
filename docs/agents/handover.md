# When one agent implements and another reviews

The rules that hold for every hand-over are in [`AGENTS.md`](../../AGENTS.md), under the same heading. This page holds the rest.

- **A batch branch** carries up to three size S issues, or up to five when each only adds missing members with no design question, when the brief says so, named for them (`batch-366-453-456`). The implementer commits each issue as its own commit with that issue's subject line, and a later fix to an issue as a further commit naming the same issue; nothing is squashed. One `just verify-change` and one check of programs that do not use the change cover the whole branch. An issue that cannot be finished is left off the branch and reported, and the others go on.
- The reviewer writes every decision record. The implementer's report supplies its evidence: the numbers, how they were measured, what was given up, and what would reopen the question.
- The implementer writes a report to `reports/<branch>-report.md`: files changed, each design choice with its reason, how each requirement is met, what it could not verify.
- Reports, review feedback and raw measurement data go in `reports/`, which git ignores. Nothing that is hard to regenerate goes in `target/`: a build cleanup deletes that folder.
- The reviewer reads the whole diff, runs the full `just verify` (or the change tier under the records exception above), and sends feedback as a file. The reviewer verifies claims against the source before acting on them.
- **Library code is compared with OpenJDK's source, which nobody reads.** For a branch that changes `jstdlib/` or `classlib/src/`, the reviewer runs `scripts/guards/recalled_code.py --base main` on a build host. Each place it lists gets [a verdict](#what-a-verdict-means), and "write it again" blocks the merge. The script misses short pieces, so the reviewer also asks of each new method which document or probe settled its steps.
- A brief names the hazard and the properties that must hold. It leaves the design to the implementer. The author checks that each property can be met inside the scope the issue states. A property about what a program links or how large it is names the mechanism expected to meet it, or says that it may need a compiler change.
- The label `help wanted` on an issue with no assignee means ready for anyone to take: briefed, free and unblocked. The reviewer keeps at least three such issues, so that a contributor who finishes never has to ask what is next, and removes the label from one that becomes blocked.

## What a verdict means

A verdict says why a method that looks like one in OpenJDK may stay. The accepted ones are in [`tests/status/recalled-verdicts.toml`](../../tests/status/recalled-verdicts.toml), and each holds only for the exact text of the method that was judged.

| `verdict` | Meaning |
| --- | --- |
| `forced` | There is hardly another way to write it. The documentation spells out the steps, or a program can observe them, such as the text of a message or the order of calls. |
| `common` | An idiom that any programmer would write, such as a bounds check or a copy loop. The likeness says nothing about where it came from. |
| `ours` | It scored as similar, and its structure is our own. |
| `origin` | It comes from a source that we may use and that the file names, such as TeaVM or ThreeTen, and that source explains the likeness. |

"Write it again" is the fifth outcome. It never stands in the file: the method is thrown away, and someone who has not seen it writes a new one.

`ground` says what the verdict rests on: `documentation`, `common`, `ours` or `origin`. There is no word for behaviour that a program can observe, so an entry that rests on it leaves `ground` out and its `reason` names the probe. Older entries may leave it out for any verdict.
