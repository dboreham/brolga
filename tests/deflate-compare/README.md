# Compression against the JDK

The engine in `jstdlib/brolga/internal/Deflate*.java` uses nothing a JVM lacks. These programs run it, and the `Deflater` on top of it, on a JVM beside the JDK's `java.util.zip.Deflater`. They make the same calls on both and compare bytes, counts, state and exceptions after every call. Every stream that the calls left well formed is read back by the library's `Inflater` and by the JDK's.

The stream classes are compared by `tests/fixtures/DeflaterStreams.java` alone, which compiled programs and the JVM both run.

Run these on a build host.

```
bash tests/deflate-compare/run.sh WORKDIR MODE [ARGS]
```

| Mode | What it compares |
| --- | --- |
| `matrix PART PARTS` | Every level, strategy, wrapping and dictionary choice over the inputs of `../inflate-compare/Inputs.java` and the edges of the window and the blocks, given whole, in pieces and with flushes, then `tail` and `reframe`. `matrix 0 1` is all of it |
| `tail PART PARTS` | Stored input that the output takes directly, another level and strategy applied by a call without input, then input that repeats the end of the history, at each distance near the end and near where a piece began, or that repeats what has left the window |
| `reframe` | One input buffer, refilled and given new bounds between calls without another `setInput` |
| `random MINUTES [SEED]` | Random call sequences from consecutive seeds for MINUTES minutes, some with inputs of several MB |
| `huge` | One stream of over 2 GiB, for totals past an `int`. By hand, not nightly |
| `case SEED` | One sequence again |

`DEFLATE_JAVA_OPTS` passes options to `java`. `-Dthreads=N` sets the number of threads.

## Other scripts

| Path | What it does |
| --- | --- |
| `coverage.py` | Runs the two checked-in fixtures and lists the blocks of the engine and the classes that they miss |
| `mistakes.py` | Plants one mistake at a time and checks that a checked-in test fails |
| `speed/` | Times compression of 10 MiB inputs and of a 2 KB answer many times over. Compile it with `../inflate-compare/speed/Gen.java` |
