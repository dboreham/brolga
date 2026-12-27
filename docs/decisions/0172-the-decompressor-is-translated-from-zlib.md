# 0172: The decompressor is translated from zlib

- Status: adopted; the compressor is in decision 0245; amended 2026-12-26
- Date: 2026-12-22
- Issue: #398

## Decision

The engine behind `Inflater` and the readers on top of it is a translation to Java of the decompressor in zlib 1.3.1 (`inflate.c`, `inftrees.c`; commit `51b7f2a`). It lives in `jstdlib/`. JZlib does not come in. The owner agreed on 2026-12-22, on these terms:

1. zlib's separate fast loop (`inffast.c`) is left out until a measurement asks for it.
2. The translation is compared with the JDK's decompressor on a JVM, and then the compiled program with the same class on a JVM.
3. The inputs are streams from several compressors, input and output split at every awkward point, damaged streams and long random runs. A nightly run goes on with random ones.
4. Mistakes planted in the translation make a test fail.
5. Two reviews: one against the C code, line by line, and one on hostile input alone.
6. The work stops and goes back to the owner when a difference from the JDK stays unexplained, or when it takes more than twice the JDK's time on the same files. Linking the C library is then the alternative.

Nothing merges before the owner has seen the results. Compressing is a separate decision, because a mistake there can damage what a program saves.

## Context

The library starts from TeaVM's classes (decision 0001). TeaVM's `Inflater` wraps JZlib, a Java translation of zlib 1.1.3 whose last release is from 2013.

| | Translate zlib | Link the C library | Write from RFC 1950 to 1952 |
| --- | --- | --- | --- |
| Same results as the JDK | Expected, shown by tests | Near certain | Damaged input only as far as probes reach |
| A mistake leads to | A wrong result or an exception | Damaged memory | A wrong result or an exception |
| Cost | Size M for decompression | A C build for each platform, and an exception to the rule that the runtime links only `libc` and `libm` | Size M |

## Evidence

Measured on 2026-12-21 against OpenJDK 25.0.5.1, which links zlib 1.3.1 on the machine used. No translation existed yet.

- JZlib alone, on 108,806 damaged streams: 94,299 gave the JDK's result. It accepted 8,278 that the JDK rejects, and returned wrong data for some.
- TeaVM's `Inflater` gave the JDK's result on 30,384 of them.
- zlib's error messages are the JDK's messages.

## Results

Measured on 2026-12-22 against OpenJDK 25.0.5.1. `tests/inflate-compare/README.md` says how to repeat each comparison.

- **Same results.** 126,720 valid streams, every split of 500 small ones, 100,000 crafted streams and 460,775 random call sequences gave no difference from the JDK in results, exceptions or messages. Another 5,040 streams came from zopfli, libdeflate, 7-Zip and Go.
- **Planted mistakes.** The fixtures catch all 31 in the engine and all 9 in the stream classes.
- **Line-by-line review.** A second model compared every statement with zlib's C and found no difference in what is decoded.
- **Review on hostile input.** The engine never hung, never used memory out of proportion and never returned wrong bytes. Two faults in the stream classes are fixed: a source whose `read()` returns a value outside -1 to 255 could keep `GZIPInputStream` reading for ever, and `skip` could pass more than `Integer.MAX_VALUE` bytes.
- **Speed.** Text takes 1.9 to 2.0 times the JDK's time, and repetitive data up to 12.6 times. The slowest hostile file takes 15.9 times. The time grows in step with the output. This passes the limit in term 6. The owner accepted these times on 2026-12-22, and issue #577 keeps the measurements and the two changes that would help.

Measured again on 2026-12-26, after `skip` had changed and the comparison had not been built since:

- **No difference left unexplained.** Two random runs of eight minutes made 923 million calls and found one kind of difference. After damaged data, `InflaterInputStream` and `GZIPInputStream` need not answer as the JVM does when the first failing call was a long `skip`, `readAllBytes` or `readNBytes`. Whether a later call reads the source again depends on the lengths of the arrays those methods inflate into, which no document gives. The first failure is the same, every later one is an `IOException`, and no wrong data is returned.
- **Term 3 holds from now on.** The random comparison runs every night with a new seed.

## What is given up

- A translation is ours to keep up to date. A later fix in zlib has to be carried over by hand.
- The class of a second exception after damaged data, as measured on 2026-12-26. Matching it means copying the array lengths 512 and 16384.
- A raw stream and an entry read through `ZipFile` have no check of their content, here as in the JDK. A wrong result there would reach the program unnoticed.

## What would reopen it

- One of the two conditions in term 6.
- A fault in the translation that the comparison with the JDK should have found.
- A program that depends on the class of the second exception after damaged data.
