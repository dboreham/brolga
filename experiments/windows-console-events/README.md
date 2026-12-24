# Console events and waits on Windows

Windows has no signals. A program learns of Ctrl+C, Ctrl+Break, a closed console window, a
logoff and a shutdown through a console control handler, which Windows calls on a thread it
starts for the purpose. `brolga-winposix` maps them to the signals the runtime already handles
(`SIGINT`, `SIGHUP`, `SIGTERM`). The runtime's handlers only store to atomics or end the
process, and say that they run on any thread, so nothing there needed to change.

## What was checked

2026-12-23, Windows 11 build 26300. `ctl.c` starts a program in a hidden console of its own,
sends it an event after a second and reports how it ended. `Sig.java` registers a shutdown hook
and then waits in one of five ways.

| Wait | Ctrl+C | Console closed | No event |
| --- | --- | --- | --- |
| `Thread.sleep` | hook ran, status 130 | hook ran, status 129 | ended normally |
| `System.in.read` on a pipe | hook ran, 130 | hook ran, 129 | waits, as it should |
| A loop that never waits | hook ran, 130 | hook ran, 129 | ended normally |
| `Object.wait` | hook ran, 130 | hook ran, 129 | ended normally |
| `Thread.join` | hook ran, 130 | hook ran, 129 | ended normally |

Each ended within 16 ms of the event. Ctrl+Break also ran the hook; a JVM prints a thread dump
for it instead. Logoff and shutdown were not tried. Nothing runs on `TerminateProcess`
(`taskkill /F`), as nothing does on `SIGKILL`.

## Waits

A wait is one system wait on the signal event, on a timer and on each console among its
sources. A pipe has no wait for its data on Windows, so a wait with a pipe among its sources
ends after at most 16 ms to look at it again.

The limit of a wait is a high-resolution timer. With the limit given to the wait itself, which
counts in clock interrupts, 200 calls of `Thread.sleep(1)` took 3.1 s; with the timer they take
0.31 s (`Idle.java`; the JVM on Linux here takes 0.21 s). A program asleep for three seconds used
no measurable processor time.

## Running it

    x86_64-w64-mingw32-gcc -O1 -o ctl.exe ctl.c
    ctl.exe c|break|close|none DELAY_MS OUTFILE nul|pipe PROGRAM ARGUMENT
