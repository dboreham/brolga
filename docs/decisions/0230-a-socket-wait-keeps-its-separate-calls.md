# 0230: A socket wait keeps its separate system calls

- Status: dropped after measurement
- Date: 2026-12-25
- Issue: #784

## Decision

A thread that waits for a socket goes on making four system calls. The runtime blocks the stop signals, calls `ppoll`, restores the mask, and calls `epoll_wait`. The version with one `epoll_pwait2` was built, measured and dropped.

## Context

The relay of #107 waits for its socket many times on one connection. One call can replace the four when the program has no shutdown hook and no file to delete at exit. With a hook the best is three, because the signals must be blocked before the runtime tests whether one has arrived (principle 14).

## Evidence

x86-64 Linux, `RelayThreads`. System calls were counted with `strace -f -c`, one run each.

| 1,000 requests for each connection | Before | After |
| --- | ---: | ---: |
| System calls, 1 connection | 10,186 | 5,599 |
| System calls, 64 connections | 277,252 | 269,163 |

Requests per second, means of three alternating runs:

| | Before | After | Change |
| --- | ---: | ---: | ---: |
| Not pinned, 1 connection | 22,451 | 22,751 | +1.3% |
| Not pinned, 64 connections | 30,518 | 30,057 | -1.5% |
| Relay on its own core, 1 | 22,855 | 23,296 | +1.9% |
| Relay on its own core, 64 | 29,703 | 29,903 | +0.7% |
| All on one core, 1 | 24,146 | 23,818 | -1.4% |
| All on one core, 64 | 23,445 | 23,123 | -1.4% |

- The changes go both ways and stay within 2%, so there is no measurable gain (principle 5).
- The other end ran on the JVM and may set much of the rate.
- CPU time for each request was not measured.

## What is given up

- Up to three system calls for each wait.

## What would reopen it

- A measured gain in CPU time, or a program that spends a larger part of its time in waits.
- Real threads, which change how the poller waits.

A new attempt needs the four calls as a fallback, because `epoll_pwait2` came with Linux 5.11.
