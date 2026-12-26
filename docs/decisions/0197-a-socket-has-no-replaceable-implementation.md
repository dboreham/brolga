# 0197: A socket has no replaceable implementation

- Status: declined, use this instead: a subclass of `Socket` or `ServerSocket`
- Date: 2026-12-23

## Decision

`SocketImpl`, `SocketImplFactory`, `Socket.setSocketImplFactory`, `ServerSocket.setSocketFactory` and the constructors that take a `SocketImpl` are not provided. A program that uses one gets a build finding.

A program that wants its own kind of socket extends `Socket` or `ServerSocket` and overrides the methods it changes.

## Evidence

- The API lets a program replace the implementation behind every socket of the process, at run time. Every call on a socket would then have to go through a method that the program may have replaced, also in programs that replace nothing.
- `Socket` and `ServerSocket` are not final, and their methods can be overridden.
- The report of what the corpus programs miss (`tests/corpus/baseline.md`) names none of these.

## Consequences

A library that installs a socket factory for the whole process does not build.

## What would reopen it

A corpus program, or a program someone reports, that needs a factory and can't extend `Socket`.
