# 0231: No security property is preset

- Status: adopted
- Date: 2026-12-25
- Issue: #803

## Decision

`Security.getProperty` returns what the program stored with `setProperty`, and otherwise null. The library carries no names or values from the JDK's `java.security` file.

A property that the documentation of a class here describes, and that the class reads, has its documented effect once the program sets it.

## Context

A JVM reads its first values from a file of its installation. A built program has no installation to read. The documentation calls the place of the file implementation-specific, and allows null for a name without a value.

## Evidence

The documentation of `java.security.Security`. How many libraries depend on a preset value was not counted.

## What is given up

- Code that reads a preset name gets null where a JVM gives a value. It needs a default of its own or a call of `setProperty`.
- **Some preset values are limits.** On a JVM `jdk.tls.disabledAlgorithms`, `jdk.certpath.disabledAlgorithms` and `jdk.jar.disabledAlgorithms` name algorithms to refuse. A library that reads them itself and takes null for "nothing is refused" accepts here what it refuses on a JVM. The status page says so.

## What would reopen it

A surveyed library that needs a preset value, or one that reads a limit and has no safe default for null.
