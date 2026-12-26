# 0142: A program class that names a class in the library's internal package is refused

- Status: adopted
- Date: 2026-12-15

## Decision

A class that is not in a library package and refers to a class in `jdk/internal/brolga/` is a `ReservedPackageReference` finding. A check, the reachable check and a build all stop at it.

The package was renamed to `brolga/internal/` by issue 495. The rule and the `TestHooks` allowance apply to that name now; the names below record the package when this decision was made.

- A reference is a `Class` constant (an array counts as its element class), a type named in a descriptor (a member reference, a `MethodType`, a declared field or method), or what a method handle or dynamic constant holds through those.
- Annotations, `Signature` attributes and debug tables are not read, because a JVM loads no class for them. A string that spells the package is not a reference.
- The finding names the class and the target. It is located at the class, like `ReservedPackage`, and reports the first reference of the first offending class.
- One class stays nameable: `jdk/internal/brolga/TestHooks`. The task fixtures name it and run on the JVM against a class of that name written for the run.
- The kind's name is provisional until the owner confirms it, as it appears in the JSON reports.

## Why

Issue 275. Principle 11 says that what builds here runs on a JVM. The package has no counterpart in the JDK, so a program compiled against a hand-written stub of one of its classes built here, called the library's natives, and could panic in the runtime, where a JVM stops with `NoClassDefFoundError`. Decision 0091 said such a reference stays a finding. Nothing checked it: the only protection was that `javac` cannot resolve the package.

The check sits in `ClassFacts::from_class_file`, the one place every class file passes on every route. It skips library classes by name, which also covers the classes the compiler generates inside the package.

## Evidence

- Seven fixtures under `tests/fixtures/findings/GlueNames/` (a call, a static call, a field, an array, a superclass, a method reference, a declared type), each compiled against a stub and given to the compiler without it. Each is refused in a check and in a build, with exit status 3 from the command line. Six stop on OpenJDK 25 with `NoClassDefFoundError`; the declared type alone runs there.
- `tests/fixtures/findings/GlueNameLookalikes.java` holds strings and descriptor text that spell the package, a lambda, and library classes that use the package inside. It gets no finding and matches OpenJDK 25 in all three modes.
- The full `just verify` passed on the branch, all 17 parts, on 2026-12-15.
- No program without such a reference changes: the check only returns an error.

## What is given up

- `TestHooks` can still be named by a program whose author writes a stub for it on purpose. Closing that needs a build feature that only test builds switch on, passed by `scripts/guards/verify.py` and the `justfile` as decision 0072 describes, for one entry.
- A reference that is only declared and never executed is refused, though a JVM would run that program. The promise of principle 11 runs one way.
- Only the first reference is reported, at the class and not at the instruction.

## What would reopen this

- A second class that tests must name: use the test-only feature then, and remove the allowance.
- A user report where the location at the class is not enough to find the reference.
