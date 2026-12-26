# 0178: On macOS a helper thread ends the calls a stop signal has to end

- Status: adopted
- Date: 2026-12-22
- Issue: #525

## Decision

macOS has no timer that signals one thread, and no `ppoll`. The runtime does this instead:

- **Waits** use `pselect` (`pselect$DARWIN_EXTSN`, which takes descriptors past 1023) with the caller's signal mask. A descriptor that is closed when the wait begins counts as ready. A limit is cut to one day, and the caller waits again. When the system is short of memory, the wait reports an interruption after 1 ms.
- **One helper thread** exists in a program that can register a shutdown hook or a file to delete on exit, and in `brolgac --run` once such a program starts. It is made before `main`, with every signal blocked. It reads a pipe, sleeps 20 ms and sends `SIGURG` to the thread that runs Java. It never runs Java code, touches the heap or runs a handler.
- **A call that can wait for good**, an open or a write, is marked while it is in the system. From a stop signal on, each tick ends the call with `EINTR` or a short count. No tick arrives after the call is left.
- **Writes** in such a program:

| Target | No signal pending, no shutdown | Otherwise |
| --- | --- | --- |
| Regular file, block device | a plain write | a plain write |
| Blocking pipe, FIFO, stream socket, terminal | one plain write of everything | wait for room, which lets other tasks run, then at most 512 bytes in a ticked write |
| The same, not blocking | one plain write of everything | the rest in one ticked write |
| Message socket or unknown | one plain write of everything | the whole message in one ticked write |

  A round that is cut short begins the shutdown of a pending signal. Once the shutdown has begun, it also gives the ready tasks a turn.
- **A refused thread or pipe ends the program at start-up** with a message and status 1. A program that went on could ignore a stop signal.
- **A finite `RLIMIT_AS`** makes the runtime map the hooks' stacks when they are registered, as on Linux (decision 0162) and as far as the system grants them. The rest is asked for again when the shutdown starts. `main`'s stack isn't mapped ahead.

The owner agreed to the helper thread on 2026-12-21.

## Evidence

- The alarm's own methods run on three fake actors in every order of their steps: 4,093 states with the handler on the Java thread, and 7,329 with another thread. No wake is lost and no tick is late.
- Probes on a Mac (M5 Ultra, macOS 27.2, #535): a signal just before `pselect` ends the wait, also beside a helper thread. A write of 512 bytes goes through once `pselect` reports room. A repeated tick ends a write to a full pipe, socket, terminal and FIFO, and an open of a FIFO, within 22 to 24 ms. A write of 1 MiB to an empty pipe returns the 65,536 bytes it moved.
- On the same Mac the system enforces `RLIMIT_AS` and reports infinity when nothing is set. A new process already has about 466 GiB mapped.
- On the same Mac, `main` at `5692b52` passes the signal, hook, terminal and pipe tests against the JVM there, apart from 57 that are marked as needing Linux. In four of the shutdown cases the JVM never ends, because a hook's `close` waits for the blocked read or write of `main`. A compiled program ends there and prints what the JVM prints on Linux.
- On the same Mac, a program with three hooks ran under a limit of 4 MiB to 8 GiB above the smallest one that macOS accepts. From 16 MiB on every hook runs. At 4 and 8 MiB the program says that the hooks cannot run. At 2 MiB or less it does not start at all: the system refuses the limit or fails in its own start-up, before the runtime can say anything.
- The build `test-macos-waits` runs the macOS path on Linux. `runtime/macos_waits.rs` compares it with the JVM under a library that raises signals at chosen instructions. Of 17 faults planted in the waits, each is caught in every build that its test covers.

## What is given up

A program with a hook has one thread on Linux and two on macOS. Compared with Linux:

- During a shutdown a write can hold the other threads until the next tick, 20 ms, when another process takes the room between the look and the write. A full datagram socket can do so once for each try. On macOS a write to a full datagram socket was also seen to fail with `ENOBUFS` instead of waiting (#636), so the two tests that need it to wait run on Linux only.
- During a shutdown a line of more than 512 bytes, written to a pipe that another process writes to as well, can have that process's bytes inside it.
- During a shutdown each 512 bytes cost about four system calls more than a plain write. The time wasn't measured.
- `SIGURG` belongs to the runtime. Native code that a program calls must not take it.
- Java on another thread than `main` can miss a signal that every thread blocks, because macOS gives it to `main`. Only unit tests and JIT tests run Java there.

Under a finite `RLIMIT_AS` on a Mac, no case is known in which mapping the hooks' stacks ahead is what lets them run: `malloc` ends the process first. Signals at chosen instructions are tested on Linux only. Nothing was run on macOS 15 or an M1.

## What would reopen it

- A signal test on a Mac that contradicts one of the facts above, or macOS 15 answering otherwise.
- The poller of #163, which gives writes another way to wait.
- A measured cost of the ticked writes that matters.
