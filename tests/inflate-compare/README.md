# Decompression against the JDK

The engine in `jstdlib/brolga/internal/Inflate*.java` uses nothing a JVM lacks. These programs run it and the classes on top of it on a JVM beside the JDK's `java.util.zip`, make the same calls on both, and compare the results after every call.

Run them on a build host.

```
bash tests/inflate-compare/run.sh WORKDIR MODE [ARGS]
```

| Mode | What it compares |
| --- | --- |
| `valid PART PARTS` | Well-formed zlib and raw streams over many inputs and settings, read whole and in pieces |
| `damaged PART PARTS` | The same streams with bytes changed, cut off or added |
| `damaged-gzip PART PARTS` | Damaged gzip streams through `GZIPInputStream` |
| `splits PART PARTS` | Every split of the input and of the output for small streams |
| `crafted SEED N` | N streams written bit by bit, from a seed |
| `members` | Gzip members one after another, and sources that fail |
| `random MINUTES [SEED]` | Random data and random call sequences for MINUTES minutes |
| `case SEED` | One case of `random` again, with its call history |
| `inputs DIR` | Writes the inputs that other compressors are given |
| `files INPUTDIR DIR...` | Streams from other compressors, against the JDK and against the inputs |

One difference is accepted. After a `skip` of more than 512 bytes meets damaged data, one
stream may read its source again where the other does not, because the JDK's `skip` inflates into
shorter arrays. `StreamTwin` says what still has to agree, and `random` counts these calls.

`INFLATE_JAVA_OPTS` passes options to `java`. `-Dthreads=N` sets the number of threads.

## Other scripts

| Path | What it does |
| --- | --- |
| `compressors/` | A container image and script that compress the inputs with zopfli, libdeflate, 7-Zip and Go |
| `coverage.py` | Runs the three checked-in fixtures and lists the states, errors and branches of the engine they miss |
| `mistakes.py` | Plants one mistake at a time and checks that a checked-in test fails |
| `speed/` | Times `Inflater` and `GZIPInputStream` on 100 MB files (`Gen`), and on 10 MB files of tiny blocks that each build their tables (`Hostile`) |
