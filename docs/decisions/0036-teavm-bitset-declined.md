# 0036: TeaVM's `BitSet` is not imported

- Status: declined
- Date: 2026-12-06

## Decision

`java.util.BitSet` stays the class in `jstdlib/`. TeaVM's `TBitSet` is not imported. This is the stated reason the "start from TeaVM" rule asks for: a measured fidelity failure.

## Evidence

- TeaVM `96bc6bd` `TBitSet`, imported by `scripts/guards/classlib_import.py` with two edits (its `stream()` moved onto our stream engine, and the JDK's messages at all 12 throw sites), on main `3dc43ab`, differential tests against OpenJDK 25.0.5.1 on the reference machine.
- The `BitSets` fixture fails in all three modes. 9 of its 32 lines differ, and all 22 differing values are `size()` results. `new BitSet(n)` for n = 0, 1, 64, 65, 200 gives 0 32 64 96 224 against the JVM's 0 64 64 128 256. Growth gives 64 160 160 160 480 1056 1056 7520 against 64 128 128 256 512 1024 1024 5056. `valueOf(long[])` gives 192 against 64. The other 23 lines match.
- Cause: TeaVM stores 32-bit words, grows to max(3n/2, 2n+1) of them, and neither `valueOf` nor `clone` trims. Matching `size()` means replacing the word array and the growth rule, which nearly every method's arithmetic reads, so little of the imported file would remain.
- A defect in TeaVM's class, reproduced in all three modes: `BitSet b = new BitSet(); b.set(63); b.previousSetBit(100)` prints 63 on the JVM and throws `ArrayIndexOutOfBoundsException: Index 2 out of bounds for length 2` there.

## Given up

- One more class maintained by this project instead of upstream.

## What would reopen it

- TeaVM moving `BitSet` to 64-bit words with JDK-compatible growth and fixing `previousSetBit`.
- A defect found in ours that TeaVM's class gets right.
