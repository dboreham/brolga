# 0177: Library code is compared with OpenJDK before it reaches main

- Status: adopted
- Date: 2026-12-22
- Adds to: 0002

## Decision

Every change reaches `main` through a pull request, and the pull request needs a passing comparison of its Java code with OpenJDK's source. The comparison runs the scripts and the verdicts that stand on `main`, so a branch can't change what it is judged by. The same comparison runs again over each merge.

A method or a block that reaches a cutoff fails the check. Two ways lead on: it is written again from the documentation and from probes, or a verdict for its exact text is put on `main` with the owner's approval. A judge from another company than the author proposes the verdict. An author never judges their own code.

Verdicts come in a pull request of their own. The check passes it when every commit changes the file with the verdicts alone and each entry is well formed. The owner's approval is what lets it in, because `CODEOWNERS` names the file and GitHub asks for that approval. Verdicts beside any other change fail the check, so nothing is let in by a verdict that its own branch brings. (Until 2026-12-26 every pull request with verdicts failed, and the owner had to bypass the rules to merge one.)

| Code | Cutoff |
| --- | --- |
| Method of 100 tokens or more | 55 |
| Method of 40 to 99 tokens | 45 |
| Shorter method | 40 |
| Initializer, lambda or other block | 55 |
| Sum over the short methods a change adds to one class | 300 |

The comparison of a merge also adds up all short methods of each class the merge touched, so a copy that arrives in several merges adds up. Some classes are over 300 although each of their short methods is below its own cutoff, because the documentation leaves only one way to write most of them. Such a class fails when what the merge changed took it over 300, or when the changed short methods alone reach 40 against any one class of OpenJDK. A method that moved from another class counts as changed.

The comparison reports our own paths, lines and scores. Nobody reads OpenJDK's text for it, and only one build machine keeps the archive.

## Context

0002 forbids OpenJDK's implementation in library code, whether read or recalled. Most of this project's code is written by language models, and a model can reproduce code from its training without noticing. An instruction doesn't prevent that. The owner asked for a check that does not depend on what an author was told or remembers.

The earlier comparison ran at the merge, on the word of whoever merged. It looked at long stretches of matching text, and renaming with some added statements got past it.

## Near misses (added 2026-12-24)

The cutoffs let some recognizable methods through. Three judges read 722 methods of the library that lay between 75% of their cutoff and the cutoff, and 35 of them were written again.

So before a library branch of ours goes up, the judges also read every new method of 20 tokens or more from 75% of its cutoff. This is a reading list. It stops no merge by itself, and the required check keeps its cutoffs.

## Options

| Option | Why, or why not |
| --- | --- |
| A required check with a cutoff for each length | Chosen |
| The same comparison as information only | Someone has to read it each time, and nothing happens when nobody does |
| One cutoff for all lengths | At 55, short copied methods are missed far more often |
| Instructions to authors alone | They stay, because they save work. They prove nothing |

## Evidence

The score follows runs of matching tokens after names are normalized. Each run counts by how rare it is in independent Java projects, and code that also occurs in the pinned TeaVM source counts nothing. Cutoffs were chosen on 4 projects and then measured once on 6 others that had no part in the choice.

| Code | Copies found after renaming | Copies found with a statement added after each one | Independent code that reaches the cutoff |
| --- | --- | --- | --- |
| Methods, 100 tokens or more | 100 of 100 | 100 of 100 | 1.0% |
| Methods, 40 to 99 tokens | 100 of 100 | 98 of 100 | 3.0% |
| Shorter methods | 47 of 100 | 31 of 100 | 1.7% |
| Blocks, 40 tokens or more | 100 of 100 | 97 of 100 | 10 of 59 |
| Shorter blocks | 41 of 100 | 36 of 100 | 2 of 84 |

The copies are planted: methods of OpenJDK, disguised by a program and never shown. Copies are counted on the 4 projects' measurement, independent code on the 6 others.

Two reviews by a model from another company tried to get a copy past the check. What they found is fixed, and each finding has a case in the selftest.

## What is given up

- **Time.** Honest code sometimes reaches a cutoff and then has to be judged or written again.
- **Certainty about short methods.** More than half of single short copies stay below the cutoff. Five of them in one change are likely to trip it once.
- **Small additions to a class over 300.** A merge whose changed short methods together stay below 40 against every class of OpenJDK passes this check. The nightly comparison of the whole library compares each class with its recorded sum.
- **A few places have no score of their own**, such as an initializer inside an anonymous class that is an argument in a field. The library has none today.

A low score doesn't prove where code comes from. The rules of 0002 hold for every author as before.

## What would reopen it

A copy that passed the check, or a share of honest changes stopped that is well above the measured one. Then the cutoffs are measured again, and the owner decides.
