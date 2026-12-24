# Fixture sweep on Windows x64 with MinGW

`sweep.py` builds each top-level fixture of `tests/fixtures/` for Windows and compares its
standard output and exit status with the JVM's. It is not the differential test suite: it runs
one optimized build with no arguments or input, and the JVM it compares with is the Linux one.

## Result

2026-12-23, branch `windows-default-locale`, Windows 11 build 26300 under WSL 2 interop,
JDK 25.0.5, GCC 13 and GNU ld 2.41.90 from Ubuntu 24.04's `mingw-w64`.

| Outcome | Fixtures |
| --- | --- |
| Same output and status as the JVM | 497 |
| Different | 23 |
| Left out: the Linux build does not match the JVM when run this way | 48 |

Fixtures whose names say they probe a limit of the system are not run (`PROBES_A_LIMIT`).

| Cause of a difference | Fixtures | Note |
| --- | --- | --- |
| Symbolic links | 3 | `symlink` and `readlink` are not written |
| `/proc/self/fd` | 3 | The library finds a descriptor's path there |
| Default locale | about 8 | Windows gives `en_US` where this Linux gives `en`; the host differs, not the build. It comes from the library's fallback and not yet from the system's setting |
| Host facts | 5 | `os.name`, `user.home`, the temporary folder's name and the order of a folder's entries, which differ rightly |
| Other files, not all examined | 4 | A file store, a folder not emptied before its removal, a tree walk |

No fixture crashes, and none differs in what it computes.

## Paths

A program sees one tree, as on Linux. A drive is a folder at the root named by its letter, and a
network share lies under `/unc`: `/c/Users/me` is `C:\Users\me`, and `/unc/host/share/file` is
`\\host\share\file`. `user.dir`, `user.home`, `java.io.tmpdir` and canonical paths have that
form. The POSIX layer converts in both directions (`windows_path` and `posix_path` in
`crates/brolga-winposix/src/paths.rs`), and the Java library is unchanged.

A path in Windows's own form opens the right file, but the library's path classes take it for
a relative name, so `Path.of("C:\\x").isAbsolute()` is false and `toAbsolutePath` puts the
current folder in front of it. A program on a Windows JVM prints `C:\Users\me` where one
built here prints `/c/Users/me`.

## Running it

`sweep.py OUT_DIR [NAME_FILTER]`, after `cargo build --release -p brolgac -p brolga-rt` and
the same for `brolga-rt` with `--target x86_64-pc-windows-gnu`.

Every run gets 256 MB of heap and four fixtures run at a time. Do not raise either without
thought: a fixture that allocates until refused otherwise takes the machine's memory three
times over, and on the Windows side it takes it from the host.
