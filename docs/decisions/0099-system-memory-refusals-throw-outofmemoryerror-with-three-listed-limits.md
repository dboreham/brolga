# 0099: A refused system allocation throws `OutOfMemoryError`; three cases stay different from the JVM

- Status: adopted (three listed differences from the JVM); amended by 0234
- Date: 2026-12-11

## Decision

When the system allocator refuses memory, the runtime throws `OutOfMemoryError` where it used to end the process. Text operations that need no growing buffer use no Rust heap at all: number and object `toString`, `String.valueOf`, `concat`, `replace`, `new String(char[])`, stack-trace reading and frame text. Operations with a growing buffer (`StringBuilder` chains, case mapping, `intern`) throw. Three cases stay different from the JVM:

1. **Start-up.** A string literal or the `Class` table that cannot be reserved before `main` ends start-up with the JVM's "Error occurred during initialization of VM" form and exit status 1. No literal is ever null.
2. **String length.** The limit is 2,147,483,647 UTF-16 units for all text, with the JVM's `OutOfMemoryError: Overflow: String length out of range`. The JVM's limit is half that for text outside Latin-1, so a string between the two lengths is built here where the JVM throws.
3. **A class-initialization failure whose recording is itself refused.** The first use throws that `OutOfMemoryError`, the class stays erroneous (JLS 12.4.2), and later uses throw `NoClassDefFoundError` without a cause. No half-built cause is stored.

## Context

Issue 175 named the hazard: a program under memory pressure ended with a Rust abort and no Java exception, so no `catch` or `finally` ran. A second reader's review before merge (12 findings, all confirmed against the source) found a refused literal becoming a null constant that the optimizer had proven non-null, a length conversion that could panic across the C boundary, and two paths that still aborted. Those are fixed in the same change.

## Evidence

- Runtime unit tests refuse single allocations and check the result: `a_literal_the_allocator_refuses_ends_start_up`, `class_objects_are_cached_without_the_allocator`, `the_first_intern_of_a_string_is_that_string`, `array_class_names_take_no_stack_per_dimension`, 88 passing in the runtime library.
- Fixtures against OpenJDK 25 in every build mode: `SystemMemoryBuffers`, `ObjectToStringHash`, `StringInternIdentity`, `ConcatThrowingToString`. The last fails against the previous lifter, which called `toString()` while a builder was open and leaked the builder when it threw.
- The change tier ran every part and passed; the compile budget passed.
- Not measured: run time of concatenation, and binary size now that `Object.toString` calls `hashCode()` through the vtable and so keeps every `hashCode` override reachable where `Object.toString` is.

## What is given up

- The three differences above.
- Simple and canonical names of a class declared with `$` in its own name are wrong; that needs declared names from the `InnerClasses` attribute and has its own issue.
- A literal is interned at start-up, where the JVM interns it on first use, so `s.intern() == s` is false when an equal literal appears anywhere in the program.

## What would reopen it

A program that reaches the non-Latin-1 length limit, a report that a class-initialization failure under memory pressure lost a cause it needed, or a measured cost from the `hashCode` reachability.
