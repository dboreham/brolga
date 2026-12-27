# 0245: The compressor is translated from zlib

- Status: adopted
- Date: 2026-12-27
- Issue: #934

## Decision

The engine behind `Deflater` is a translation to Java of the compressor in zlib 1.3.1 (`deflate.c`, `trees.c`; commit `51b7f2a`). The owner agreed on 2026-12-26, on the terms of decision 0172. JZlib does not come in, and the C library is not linked.

`DeflaterOutputStream`, `DeflaterInputStream`, `InflaterOutputStream` and `GZIPOutputStream` are written here. TeaVM has no `DeflaterInputStream` and no `InflaterOutputStream`, and its other two sit on its JZlib `Deflater`.

## Context

The decompressor came first (0172), and compressing was left open there because a mistake can damage what a program saves. The HTTP server and its clients need `gzip`.

| | Translate zlib | Link the C library or zlib-rs |
| --- | --- | --- |
| Same compressed bytes as the JDK | Shown by tests, where the JDK links zlib 1.3.1 | Only with the same version |
| A mistake leads to | A wrong result or an exception | Damaged memory |
| Cost | 1.4 to 2.5 times the JDK's time | An exception to the rule that the runtime links only `libc` and `libm`, and a build for each platform |

## Evidence

Measured on 2026-12-26 and 27 against OpenJDK 25.0.5.1. `tests/deflate-compare/README.md` says how to repeat it.

- **Same bytes.** Every combination of level, strategy, wrapping and dictionary over 287 inputs gives the JDK's bytes, counts, state and exceptions: 183,106 streams, each read back by both decompressors. Random call sequences add 25 million calls from one seed and 26 million from another. No difference was found.
- **Planted mistakes.** The checked-in tests catch all 58 in the engine and the stream classes, and two of the three fixtures reach 287 of their 300 blocks. Of the other 13, the third fixture reaches three, five are states that cannot happen, two write into a buffer without an array, which only the comparison on a JVM can do, and three have no test.
- **Line-by-line review.** A second model compared every function with zlib's C and found no defect. It found one gap in the tests, a copy of history that one planted mistake passed, and the tests now cover it.
- **Speed**, on an i9-13900HX: 10 MiB of text at level 6 take 933 ms against the JDK's 639, and a 2 KB answer 24.1 µs with a `Deflater` that is reset. A new `Deflater` for each answer costs about 5 µs more.
- **Size.** A program that compresses nothing keeps its size.

## What is given up

- Speed, as above. Most of what is left lies in the search for matches.
- About 270 KiB for each `Deflater` until it is ended or collected. The JDK holds the same outside its heap.
- A later fix in zlib has to be carried over by hand.
- `write` after a failed `finish` throws an `IOException` until the compressor is reset.

## Licence

zlib's licence allows a changed version that is marked as changed and keeps the notice. Each translated file carries the notice and says that it was translated to Java, and `jstdlib/NOTICE` and `CREDITS.md` name them.

## What would reopen it

- Compression that takes a large share of a real program's time. zlib-rs is then measured beside the translation.
- A stream that the JDK reads differently from what was written.
