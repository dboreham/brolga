# 0119: `MessageFormat` links date formatting only for a pattern that may need it

- Status: adopted
- Date: 2026-12-13

## Decision

`MessageFormat` supports `date` and `time` elements (issue 101). A call whose pattern is a string constant with no such element is bound at compile time to an entry that cannot reach date formatting, so the program does not link it. Any other pattern takes the full entry.

`java.util.logging.Formatter.formatMessage` always takes the date-free entry. A log message with an explicit `{n,date}` or `{n,time}` element throws `UnsupportedOperationException` with a message that says to format the date first. The status page lists it.

A plain `{0}` holding a `Date` under a locale whose date data is missing throws, as decision 0089 says for any call that needs missing locale data.

## Context

Date elements in `MessageFormat` threw before this change. Making every `MessageFormat` reach `SimpleDateFormat` would have put date formatting and its tables into each program that formats a message, and through `Formatter.formatMessage`, which runs a `MessageFormat` on a run-time string, into each program that logs.

## The options weighed

- Every pattern takes the full entry. Declined: about 2.4 MB for each program that formats a message from a pattern.
- Logging takes the full entry. Declined: 1.8 MB for each program that logs, five builds of a logging program went from 9.2 s to 16.2 s and peak memory from 200 MB to 336 MB (laptop timings), for a form of log message that is rare.
- A constant pattern is classified at compile time, and logging stays date-free. Adopted.

## Evidence

Release compilers, stripped output, one machine, from the pull request (239) and its review:

- A program with only constant date-free patterns grows by 4,096 bytes, one page. A program that uses `MessageFormat` without patterns of its own is identical to the byte.
- A program whose pattern comes from a resource bundle, a file, an argument or string building grows by 2.38 MB, whether it uses dates or not. So does a constant first stored in a local, and a constant the classifier flags without a date element, such as `{0,number,date}`.
- With logging on the date-free entry, a logging program is the size it has on `main` (2,955,552 and 2,951,456 bytes for the two measured).
- Fixtures `MessageDates`, `MessageLeaks`, `MessageDateFree`, `MessageDateArgument`, `MessageDatesMixed`, `MessageLogging` and `MessageLoggingDate`, and run probes `LoggingMessageDate` and `MessageDateLocale`.

The change is the work of an outside contributor, vedantjk, reviewed in two rounds.

## What is given up

- A log message with an explicit date or time element throws where the JVM formats it. Format the date first and pass the text.
- A program with a run-time pattern pays for date formatting it may never use.

## What would reopen it

- A program in the demand report that logs with date elements in its messages.
- A way to prove a run-time pattern date-free, such as a pattern read from a resource bundle the build can see.
