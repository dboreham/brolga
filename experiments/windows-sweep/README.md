# Fixture sweep on Windows x64 with MinGW

`sweep.py` builds each top-level fixture of `tests/fixtures/` for Windows and compares its
standard output and exit status with the JVM's. It is not the differential test suite: it runs
one optimized build with no arguments or input, and the JVM it compares with is the Linux one.

## Result

2026-12-23, branch `mingw-hello`, Windows 11 build 26300 under WSL 2 interop, JDK 25.0.5,
GCC 13 and GNU ld 2.41.90 from Ubuntu 24.04's `mingw-w64`.

| Outcome | Fixtures |
| --- | --- |
| Same output and status as the JVM | 477 |
| Different | 42 |
| Left out: the Linux build does not match the JVM when run this way | 49 |

Fixtures whose names say they probe a limit of the system are not run (`PROBES_A_LIMIT`).

| Cause of a difference | Fixtures | Note |
| --- | --- | --- |
| Files and paths | 18 | The library's paths are Unix ones: `/tmp`, `/proc/self/fd`, symbolic links, POSIX attributes |
| Default time zone | about 15 | The zone is read from `/etc/localtime`, so it is GMT here |
| Default locale and codeset | about 5 | Read from `LANG`, which a Windows program does not have |
| Not yet looked at | about 4 | `Scanner` and `PrintFileConstructors` fixtures, `SystemProperties` |

No fixture crashes, and none differs in what it computes.

## Running it

`sweep.py OUT_DIR [NAME_FILTER]`, after `cargo build --release -p brolgac -p brolga-rt` and
the same for `brolga-rt` with `--target x86_64-pc-windows-gnu`.

Every run gets 256 MB of heap and four fixtures run at a time. Do not raise either without
thought: a fixture that allocates until refused otherwise takes the machine's memory three
times over, and on the Windows side it takes it from the host.
