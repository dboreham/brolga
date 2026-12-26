# 0001: The class library starts from TeaVM's

- Status: adopted
- Date: 2026-12-03

## Decision

The standard library is TeaVM's `classlib` (Apache-2.0), imported file by file into `classlib/` with each file's upstream and edit state recorded in `classlib/imported.toml`, plus sources written for this project in `jstdlib/`.

## Context

The first corpus baseline failed mostly on missing library classes. Six existing libraries were read on 2026-12-03 as fork candidates.

## Evidence

Nothing was built or run for the comparison; each repository was read.

| Candidate | Licence | Why not |
| --- | --- | --- |
| OpenJDK `java.base`, cherry-picked | GPLv2 + Classpath exception | Exact behaviour, but an import closure from `HashMap` alone reaches about 485 files, and the licence is the owner's decision (see 0002) |
| Codename One `vm/JavaAPI` | GPLv2 + Classpath exception | No regex, `BigInteger` or buffers; tied to its C runtime |
| J2CL `jre/` | Apache-2.0 | `String` is a JavaScript string; lacks `Formatter`, regex, readers, `java.time` |
| Avian, GNU Classpath, Apache Harmony | ISC, GPL + exception, Apache-2.0 | Java 6 era |
| Android libcore | Mixed | `Pattern` and `Character` call ICU natives |

TeaVM was the only permissive candidate with every item the baseline tripped on: `Formatter`, readers, `TreeMap`, streams, `BigInteger` and `BigDecimal`, buffers and Unicode tables.

## Consequences

- The fork is one-way. Upstream moves fast and its classes are renamed by TeaVM's compiler, so imports go through `scripts/guards/classlib_import.py`.
- TeaVM's fidelity gaps became our work: `HashMap` order (0005), `Formatter`, regex (0004), locale data.
- Hand edits are visible: `imported.toml` marks each edited file.

## What would reopen it

A permissively licensed library with measurably better OpenJDK fidelity, or the owner deciding to accept OpenJDK's licence for library code.
