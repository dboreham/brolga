# 0249: Connections to `ftp:` and `jrt:` addresses are not planned

- Status: declined
- Date: 2026-12-27
- Issue: #942

## Decision

A `URL` with the protocol `ftp`, `jrt` or `jmod` can be made, compared and taken apart as on the JVM. Opening it throws an `IOException` with the message "ftp is not supported". A program that opens such an address still builds.

A `jar:` address fails the same way, with "jar is not supported yet". It is planned and waits for zip and jar files (#398, #423).

This is an exception from design principle 15, which asks that a call is supported for every argument or not at all. The owner agreed to it, as for `https` in decision 0239.

## Context

`URL.openStream` and `openConnection` take any address, and the address is often text from a file or from a user. The compiler can't tell which protocols a program will meet. Refusing every program that opens an address would leave out those that only use `http` and `file`.

## Evidence

This rests on reasoning and not on a measurement.

- FTP is a second protocol with its own connections, logins and replies. It sends passwords as plain text.
- `jrt` and `jmod` addresses name files of an installed JDK, and a compiled program has none.

## What is given up

A program that needs one of these addresses builds and fails when it opens the first one. The status page says so.

Use a JVM for such a program. A program can also pass a `URLStreamHandler` of its own to `URL.of`, and then its `ftp` addresses open (fixture `UrlOtherProtocols`).

## What would reopen it

A program that people use and that reads `ftp:` addresses through `URL`.
