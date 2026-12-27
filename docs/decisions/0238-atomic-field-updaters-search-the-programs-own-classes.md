# 0238: Atomic field updaters are written here, and a computed one searches the program's own classes

- Status: adopted, an exception to principle 15 as 0201 is
- Date: 2026-12-26

## Decision

`AtomicIntegerFieldUpdater`, `AtomicLongFieldUpdater` and `AtomicReferenceFieldUpdater` work for any class and field name, known at build time or not. The compiler answers `newUpdater` where it is called, with the field search, the access rules and the compare-and-set of `VarHandle` lookups.

- Decision 0201 holds for them too: a computed class that is a JDK class ends with an `Error` that names the field.
- The three classes are not imported from TeaVM.
- A method reference to `newUpdater` is a finding.

## Context

An updater names a field by a text. The program's own classes bound the search, as for `VarHandle` lookups.

TeaVM's classes rest on reflection, which this compiler does not have. Their base methods also call one another where a JVM's do not, and a program's own subclass can see that.

## Evidence

- Seven fixtures compare every check, message and operation with OpenJDK 25, across packages, on virtual and platform threads, and with each fact that the optimizer keeps about a field.
- `getAndIncrement` takes 0.44 ns and `compareAndSet` 0.66 ns, the same as through a `VarHandle` here. On the JVM they take 4.8 and 5.1 ns, for both kinds. `get` takes 0.85 ns, and 0.48 on the JVM.
- A program without updaters keeps its size, and its bytes apart from class numbers.
- A class with a constant updater adds about 7 KB to a program, one with a `VarHandle` 9 KB and one with an `AtomicInteger` 3 KB, each with three operations and measured from 100 to 400 classes. One computed lookup adds about 7 KB for each class it can find.

## What is given up

- An updater on a `volatile` field of a JDK class that no constant names.
- A private field of a JDK class gives `NoSuchFieldException`, where the JVM reports `IllegalAccessException`.
- Every class that calls `newUpdater` with a computed class gets a search of its own over all candidates. 100 such callers over 100 classes give a program of 19 MB.

## What would reopen it

- A surveyed program needs one of these.
- Parallel threads run Java. The memory order is decided in the one function that 0201 names.
