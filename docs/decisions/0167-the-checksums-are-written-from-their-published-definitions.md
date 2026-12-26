# 0167: The checksums are written from their published definitions

- Status: adopted
- Date: 2026-12-21

## Decision

`CRC32`, `Adler32` and `CRC32C` are our own Java, in `jstdlib/java/util/zip/`, written from RFC 1952, RFC 1950 and RFC 3720. `Checksum`, `CheckedInputStream` and `CheckedOutputStream` are imported from TeaVM.

## Context

The library starts from TeaVM's classes (decision 0001). TeaVM's `TCRC32` and `TAdler32` only wrap JZlib, and TeaVM has no `CRC32C`. Importing the two would bring in JZlib, a second source with a licence header that `scripts/guards/classlib_import.py` doesn't recognize. Which code does the compression is still open (issue 398).

## Evidence

- The fixtures `ChecksumValues`, `ChecksumBuffers` and `CheckedStreams` match OpenJDK 25.
- In the review, our classes and the JDK's ran side by side in one JVM. 60,000 random sequences of 20 calls each, over arrays and over heap, read-only, sliced and direct buffers, gave the same value after every call.
- A program that uses one of the three classes links 3 to 4 KB for it.
- Over 100 MB, `CRC32` takes 10.5 times as long as on the JVM (59.8 against 5.7 ms), `CRC32C` 7.5 times and `Adler32` 1.3 times (one pinned core, median of three processes).

## What is given up

- Speed on the two CRCs. The JVM's figures suggest that it uses CPU instructions for them, which was not checked.
- Direct buffers are untested in a compiled program, because `ByteBuffer.allocateDirect` doesn't exist here (decision 0153).

## What would reopen it

Faster Java checksums that come with the compression code, or compiler support for the CRC and carry-less multiply instructions, which would replace the loops.
