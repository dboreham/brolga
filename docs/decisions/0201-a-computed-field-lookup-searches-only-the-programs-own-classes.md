# 0201: A computed field lookup searches only the program's own classes

- Status: adopted, an exception to principle 15
- Date: 2026-12-23

## Decision

`MethodHandles.Lookup.findVarHandle` and `findStaticVarHandle` take a class, a name and a type that may only be known at run time.

- When the class is a JDK class that no constant names, the lookup throws an `Error` that names the field, also for a field that the library has.
- When a constant names the class, a public or protected JDK field that the library lacks is a build finding if the name and the type are constants too, and otherwise an `Error` that names it, as 0194 says for methods.
- Every access mode has the memory order of a plain access while one OS thread runs Java.
- Where a JVM's choice between two exceptions depends on what it ran before, the library always gives the same one.
- A method reference to an access mode is a finding.

## Context

Principle 15 supports a call for every argument or not at all. A lookup whose class is computed could name any field of any class.

| Answer | What it does |
| --- | --- |
| Search every class | Keeps every field of every library class in a program with one such lookup, and the analyses lose what they know about those fields |
| Throw `NoSuchFieldException` | Says that a field doesn't exist which the JDK has, and programs catch that exception and carry on |
| Throw an `Error` that names the field | Stops where the gap is, and says what it is |

The program's own classes stay in the search, because the cost is bounded by what the program declares.

A JVM's choice of exception for two bad arguments was probed. For `set` with a wrong object and a wrong value it changes even with `--enable-native-access`.

## Consequences

- `jdk_members.txt` lists fields too.
- A write through a handle is an ordinary field write in a generated function, so every analysis that reads all writes of a field sees it. `a_write_through_a_var_handle_is_a_write_to_every_analysis` fails when one of four of them doesn't.
- A field of a JDK class that is neither public nor protected gives `NoSuchFieldException`, where the JVM gives `IllegalAccessException`, as 0194 has it for methods. Such names are details of the JDK, so the library doesn't list them.
- A program that finds fields of JDK classes by computed class ends with the `Error`. Naming the class with a literal is the way around it.

## What would reopen it

- A surveyed program looks up a field of a JDK class that it doesn't name.
- Parallel threads run Java. The memory order is decided in one function, `kind` in `handles/var_handles/access.rs`.
