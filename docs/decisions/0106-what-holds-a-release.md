# 0106: What holds a release

- Status: adopted
- Date: 2026-12-12

## Decision

1. **A release is held** while any open issue describes, in the code being released: a wrong answer or a crash on a program `javac` compiled, from class files compiled together; a memory-safety defect; or a security defect.
2. **Every other known defect ships only if the notes name it**, with what a user should avoid.
3. **The release base is cut after the reviews in flight have reported**, not while they run.

The owner sees the list of open defects, with a hold or ship call for each, before the tag.

**Amended 2026-12-12 (0.0.4).** "Compiled together" was added to rule 1. A defect that needs class files built against different versions of a type and that is not a memory-safety or security defect falls under rule 2: it ships named, with the advice to compile a program and its libraries against the same versions. The example is member access: a call to a method that became `private`, or a write to a field that became `final`, succeeds where the JVM throws `IllegalAccessError` (issue 113, decision 0063). The owner ruled this for 0.0.4. A memory-safety or security defect holds a release however the class files were built, and the same day showed why the line is drawn there: the interface-call half of issue 113 was first read as a clean abort and ruled shippable, then a probe written for the notes showed that with one implementer left the call ran on the wrong object (issue 240), and that held the release.

**Amended 2026-12-16 (0.0.6 only, issue 365).** The owner allowed the private 0.0.6 release to ship with issue 365 open in the `After 0.1` milestone. The exception to rule 1 covers only the following crash. A program exhausts its address space, catches `OutOfMemoryError` and keeps most of the allocated arrays. Deep recursion can then end the process with `SIGSEGV` before its shutdown hook runs. Principle 14 makes recovery after a `VirtualMachineError` best effort. Rule 1 still holds the release for every other crash, wrong answer, memory-safety defect or security defect it covers.

To use this exception, the release notes must describe when the crash skips shutdown hooks and give the tested heap cap and address-space limit. Before the tag, the release probe table must confirm both outcomes below on the final unpacked 0.0.6 archive against the published 0.0.5 archive. Keep issue 365 on the defect list shown to the owner.

**Amended 2026-12-16 (0.0.6 only, issues 98 and 135).** The owner allowed one more exception to rule 1 for the private 0.0.6 release. The conditions for issue 365 still apply. This exception covers only wrong answers caused by the following loss of locale extensions.

`Locale.forLanguageTag` drops extensions of a well-formed language tag, including Unicode extensions such as `-u-rg-gbzzzz` and other extensions such as `-a-abc`. It also drops private-use data such as `x-abc`, even when that is the whole tag. It keeps the variant encoded after `x-lvariant`. The legacy locales `ja_JP_JP` and `th_TH_TH` lack the extensions the JVM supplies for the Japanese calendar and Thai digits.

The locale behaves as if those extensions were absent. For example, `hasExtensions()` returns `false`, `stripExtensions()` returns the same object, and printing, comparing and hashing the locale ignore the extensions. An override such as `rg` has no effect on the date pattern. The exception does not cover losing a language, script, region or variant, choosing the wrong text for a script (issue 369), or any independent error in the result for the locale without extensions.

The 0.0.6 notes must name the dropped extensions and advise using an explicit region such as `en-GB` for British date patterns. The exception expires with 0.0.6. Both issues must be fixed before 0.1.

**Amended 2026-12-17 (0.0.6 only, issues 387, 390, 392 and 393).** The owner saw the list of open defects with a hold or ship call for each, ruled that every row ships as a known defect, and confirmed before the tag that this covered these four. Each is a wrong answer in library formatting or parsing that rule 1 would otherwise hold:

- issue 387: a reused `SimpleDateFormat` formats a parsed date in the parsed zone's offset, and an earlier offset can override a later zone name
- issue 390: `DecimalFormat.parse` reports a different error index when a scan fails after the sign
- issue 392: a formatter given the root locale's `DateFormatSymbols` prints English zone names where the JVM prints GMT offsets
- issue 393: a failed zone-name parse after leading blanks reports error index 0 where the JVM reports 1

Issues 390, 392 and 393 came from the release audit's update at `819fc81f` (decision 0148). The 0.0.6 notes name each one with what to avoid, and a release probe confirms each on the final archive. The exception expires with 0.0.6. Before 0.1 is tagged, each is fixed or the owner rules on it again.

Rule 1 does not yet say how it treats a library method whose result differs from the JVM's where the specification allows more than one answer. Issue 407 sorts such differences, and the reviewer proposes the rule before 0.1. Four difference-table rows marked "Our bug" in the 0.0.6 notes had no issue at the tag. They are now issues 433 to 436.

**Amended 2026-12-20 (from 0.1).** Under rule 2 a defect is named in `docs/known-issues.md`, with what a user should avoid, and the release notes link to that page under the release's tag. The notes themselves stay short enough to read: what the release is, how to try it, and the few limits most people will meet. Given up: a reader who does not follow the link does not see every defect. Rule 1 and the owner's list before the tag are unchanged.

**Amended 2026-12-25 (0.2 only, issues 540, 647, 676, 680, 788, 789, 790, 791 and 808).** The owner saw the open defects with a hold or ship call for each, and ruled that these nine ship as known issues as long as the release documents them. Each is a wrong answer that rule 1 would otherwise hold:

- issue 540: NaN and the exponent symbol of a number format are wrong for some locale tags with extensions
- issue 647: small differences in several library classes
- issue 676: `new Random().ints().count()` and the other unlimited streams of `Random` never finish counting
- issue 680: a narrow argument of a C call isn't extended to 32 bits on Linux AArch64
- issue 788: nine small library differences that the audit of 0.2 found
- issue 789: a week letter beside another number in a date pattern reads the wrong number of digits
- issue 790: the entry set of an unmodifiable map can hand out an entry that writes
- issue 791: `Stream.toArray` after a filter refuses an array of another length that the JVM accepts
- issue 808: `SimpleDateFormat.format` keeps the old indexes of a used `FieldPosition` when the text lacks its field

`docs/known-issues.md` names each with what to do instead, and the notes list all nine. The exception expires with 0.2.

**Amended again 2026-12-25 (0.2 only, issues 812, 813, 814, 816, 818, 819, 820, 824, 825, 827 and 828).** An hour of looking for unknown defects before the tag found these and eight others that were fixed first. The owner saw the list and ruled that these eleven ship on the same terms:

- issue 812: memory of dropped objects isn't reused for objects of another size
- issue 813: `%tF` with a `LocalDate` blames the argument
- issue 814: the memory limit of a container is ignored
- issue 816: `LinkedList.addAll` with the list itself throws
- issue 818: a stray class file below a class path folder stops the build
- issue 819: a class resource can be read after `close`
- issue 820: the views of a `TreeMap` are sequenced collections
- issue 824: a single week letter reads two digits, and the pattern `O:` can't read its own text
- issue 825: `OffsetDateTime.parse` throws when the zone is an offset
- issue 827: log records left in a `StreamHandler` are lost at the end of the program
- issue 828: six smaller library differences

**Issue 833 joins them, also on 2026-12-25.** The Mac suite found that a listed file name on macOS keeps an accent that is stored as a separate character, where the JVM lists the composed form. The owner ruled that it ships with 0.2 on the same terms.

**Issues 838, 839, 840 and 841 as well, on the same day:**

- issue 838: `Properties.load` reads `\b` as a backspace instead of the letter, as 0.1.0 did, and three smaller answers of `Properties` differ
- issue 839: a checked map accepts one call that OpenJDK refuses, found by one of OpenJDK's tests
- issue 840: on macOS, a failed move to a full ExFAT volume can leave a partial copy. It is no reason to hold the release if the Mac suite meets it again
- issue 841: `MessageFormat` prints the name of the styles `compact_short` and `compact_long` before the number, as 0.1.0 did

## Context

0.0.3 was cut on 2026-12-12 while the review queue was still running. Seven defects in its code were known before the release commit, five of them before its base was fixed. There was no stated bar, so the reviewer held the release for one (a compiler panic on a `javac` program, issue 208) and shipped the rest without naming them in the notes. The owner's verdict: "if we didn't know 0.0.3 was safe to release, we should have held it", and 0.0.4 then looks like a release that only fixes 0.0.3.

## Evidence

- Under rule 1, two of the seven would have held 0.0.3: a privileged program took its limits from the caller's environment (issue 209, shown on a real set-user-ID binary by the owner's probe), and `String.intern()` on computed strings never freed them (issue 193).
- The other five fall under rule 2: wrong code only for class files `javac` does not write (issues 205 and 211), and three differences from the JVM (issues 194, 202 and 207).
- The notes were corrected after the release, on the release page and on `main`.

For issue 365, `DeepWhenFull` registered a shutdown hook and allocated successively smaller arrays until each size failed. Under `ulimit -v 307200` (300 MiB), the published 0.0.5 archive and main at `97c9703` gave the same results on Linux x86-64.

- With no heap cap, each printed only `full true` and died with `SIGSEGV` (shell status 139) in three of three runs. The hook did not run.
- With `BROLGA_MAX_HEAP=100m` under the same limit, both builds caught `StackOverflowError`, printed `kept true`, ran the hook and exited 0 (one run per build).

OpenJDK 25 could not start under that 300 MiB limit. With `ulimit -v 4000000` and `-Xmx100m`, it matched the bounded native output and exited 0 in three of three runs. The comparison therefore uses different address-space limits.

For issues 98 and 135, the table compares one run on OpenJDK 25 with one on the published 0.0.5 archive for Linux x86-64. For the language tags shown, the probe printed `toLanguageTag()` and formatted 11 March 2024 with `DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale)`. For the two constructors it printed only `toLanguageTag()`.

`jstdlib/java/util/Locale.java` has not changed since 0.0.5. It stores only the language, script, country and variant. The parser skips other extension keys just as it skips `u`, then looks for a variant within private use.

| Input | OpenJDK 25 | 0.0.5 |
| --- | --- | --- |
| `en-US-u-rg-gbzzzz` | keeps the tag, `11/03/2024` | `en-US`, `3/11/24` |
| `en-US-u-nu-thai`, `en-US-u-ca-buddhist`, `en-US-x-abc` | keeps the tag, `3/11/24` | `en-US`, `3/11/24` |
| `x-abc` | keeps the tag, `2024-03-11` | `und`, `2024-03-11` |
| `new Locale("ja", "JP", "JP")` | `ja-JP-u-ca-japanese-x-lvariant-JP` | `ja-JP-x-lvariant-JP` |
| `new Locale("th", "TH", "TH")` | `th-TH-u-nu-thai-x-lvariant-TH` | `th-TH-x-lvariant-TH` |

## What is given up

A release waits for the review queue of the code it contains, so a release date moves when a review finds something late.

In issue 365, a program that catches `OutOfMemoryError` can still lose the work it left to its shutdown hook. The workaround was tested with a 100 MiB heap cap under a 300 MiB address-space limit. These runs establish no safe heap cap for other programs or limits.

In issues 98 and 135, a 0.0.6 program can treat two tags that differ only in their extensions as the same locale or print a date in the wrong regional order with no error.

## What would reopen it

A release cadence where waiting for reviews stalls releases for more than a few days, or a class of defect these three rules sort wrongly.

A changed result for issue 365 needs review before the tag. A worse failure, a crash before the program catches `OutOfMemoryError` or a failed workaround holds the release. If the defect is fixed, update the probe and remove the obsolete limit from the notes. The exception expires with 0.0.6. Rule 1 applies again to issue 365 in later releases.

A program that needs a locale extension before 0.1 brings the fix for issues 98 and 135 forward.
