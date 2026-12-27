# 0242: Date conversions in format strings are linked by what a program can format

- Status: adopted
- Date: 2026-12-26

## Decision

`%t` and `%T` work in every method that takes a format string, with every suffix and every kind of argument that the documentation of `Formatter` names.

What a program links for them depends on three facts:

- **A constant format without a date conversion** goes to a variant that knows no dates. The variants follow the model of decision 0119. A class that overrides a method on the way keeps its call.
- **A `TemporalAccessor`** is read only in a program that has a class of that kind.
- **The default time zone** is needed for a `long` and for a `Date` or `Calendar`. It is linked only in a program that makes a `Long` or a `Date`. `java.time` itself can box a `long`.

## Evidence

A plain implementation made every program that formats 3.57 MB large and cost it 14.8 G instructions to build. With these rules a constant format without `%t` keeps its file size, and its build instructions stay within 0.1%.

| Program | File size | Build instructions |
| --- | ---: | ---: |
| `%tF` of a `LocalDateTime`, constant | 1.86 MB | 5.8 G |
| `%tz %tZ` of an `OffsetDateTime`, constant | 3.17 MB | 12.1 G |
| A format chosen at run time, with `LocalDate.now()` | 3.16 MB | 12.1 G |

The fixtures `FormatDates`, `FormatDateRoutes` and `FormatDateConsole` compare every suffix, argument and method with the JVM. `FormatDateFree`, `FormatDateRuntimeNumbers` and `FormatDateLocalDate` hold what is linked.

## What is given up

- A format chosen at run time costs 1.77 MB more in a program that boxes a `long` or makes a `Date`. A constant `%t` can cost about the same when the program's use of `java.time` boxes a `long`.
- Names of months and days exist for the root and English locales only. Other locales throw the exception for missing locale data.

Two cheaper ways were declined. Reading a `long` in the C library's zone would be wrong after `TimeZone.setDefault` and with `user.timezone`. Throwing for a `long` when the format isn't constant would break design principle 15.

## What would reopen it

Small programs that choose a format at run time and print a `long`. Then the size of the default zone is the place to look (issue 907).
