# 0194: A computed lookup of a method the library lacks ends with an `Error`

- Status: adopted, an exception to principle 15
- Date: 2026-12-23

## Decision

Agreed with the owner on 2026-12-23. `MethodHandles.Lookup.findStatic` and `findVirtual` take a class and a name that are only known at run time. When such a lookup matches a public JDK method that our library doesn't have, the lookup throws an `Error` that names the method.

`bindTo` on a handle of a C function throws a named `Error` for any argument after the address.

## Context

Principle 15 supports a call for every argument or not at all, and the build reports what is missing. Here the build can't know what the program will ask for. Three answers were possible.

| Answer | What it does |
| --- | --- |
| Report every method the library lacks that could match | No program with a computed name builds, because some method of the type is always missing |
| Throw `NoSuchMethodException` | Says that a method doesn't exist which the JDK has, and programs catch that exception and carry on |
| Throw an `Error` that names the method | Stops where the gap is, and says what it is |

A lookup whose class and name the build does know is a build finding, as everywhere else.

## Consequences

- `jdk_members.txt` lists the public JDK methods that the library lacks and a lookup can name. A reflection probe on OpenJDK prints it, and a test fails when the list is out of date.
- A program that tries such a method and falls back when it is missing ends with the `Error` instead.
- A private JDK method gives `NoSuchMethodException`, where the JVM gives `IllegalAccessException`.

## What would reopen it

A surveyed program has to continue after a lookup of a method that the library lacks. A method that the library gains drops out by itself.
