# 0080: A class file that contradicts the class path throws as the JVM does where that is proven, and is a finding otherwise

- Status: adopted
- Date: 2026-12-10

## Decision

Class files compiled at different times can disagree: a class became an interface, a member changed between static and instance. Three rules cover it (issue 108).

- **A member instruction that contradicts the class it names throws `IncompatibleClassChangeError` when it executes**, with the JVM's message, after its operands are evaluated: `invokevirtual` of an interface's method, `invokeinterface` of a class's method, `invokestatic` with the wrong constant kind, and a method or field whose staticness changed (JVMS 5.4.3.3, 5.4.3.4, 6.5). A program that never reaches the instruction builds and runs.
- **Access (JVMS 5.4.4) is checked for every use in a reachable user method, before any member-kind mismatch.** Nests and the `protected` rules are followed. A use that fails is an `UnprovenAccess` finding. Where the caller has access, a mismatch throws. Two orders apply, as in the JVM: a constant of the wrong kind fails before the method is looked up, so only the class's access is checked there, while a member that resolves but changed between static and instance has its access checked first. The check refuses three uses that the JVM would run: a cast or `instanceof` of `null`, a `catch` when nothing is thrown, and a `protected` member on an object that only the verifier knows to be of the right class.
- **A class with a supertype of the wrong kind, and every subtype of it, is refused wherever reachable code names it** (`WrongSupertype`): `new`, casts, type tests, member owners, array elements, class constants, catch types, pattern-switch labels, lambda and method-reference types, and its own methods. An unused stale class does not block a build. Lowering panics if such a class still reaches an allocation, cast or type test.

## Evidence

- Before: the compiler panicked at `lowering/calls.rs:214` on the first shape and in `reach.rs:426` on inherited ones; four shapes ran code where the JVM throws.
- Two-version probes on OpenJDK 25.0.5.1 settled each case, including operand order, a null receiver, access precedence (eight shapes throw `IllegalAccessError`) and the stale-supertype shapes. Fixtures: `tests/fixtures/staged/ChangedMembers`, `tests/fixtures/findings/ChangedSupertypes`, `ChangedLibraryMembers`, and `check_mode` rows.
- Cost: the hello world binary is byte-identical; compiler instructions moved by 0.05% or less on the four budget programs, with no re-record. The stale-class scan runs only when the program has such a class.
- Two first-pass reviews found the access precedence error, a primitive array (`[I`) mistaken for a stale class named `I`, and a pattern-switch label that could match; each is fixed and pinned.

## What is given up

- **The JVM refuses a stale class at load time with the same error; here it is a build finding**, so a program that would catch that error at run time does not build.
- **A stale class named only in a method descriptor is not refused.** The JVM's difference there comes from bytecode verification of assignability, which this compiler does not do.
- A stale interface with no methods and no users is not listed by the whole-input check.
- A library class whose kind differs from the JDK's is reported as an unresolved member, since the fault is the library's.

## What would reopen it

A real program needs to catch a linkage error from a stale supertype at run time, or runs one of the three uses that the access check refuses and the JVM allows.

## Later changes

- 2026-12-10 (issue 114): a class with a missing supertype is treated the same way. A reachable use is a `MissingSupertype` finding that names the missing class (`UnloadableSuperclass` for a hand-made class file with no usable superclass), and an unused one still builds. A finding was chosen over a thrown `NoClassDefFoundError` because JVM probes show no single instruction reproduces it: `instanceof` and `checkcast` of null succeed, and a catch type fails the whole class at verification. A missing interface in a Java SE package (`java/`, `javax/`, `jdk/`, `org/ietf/jgss`, `org/w3c/dom`, `org/xml/sax`) is allowed, because the class is laid out correctly without it; a missing JDK superclass is refused. The subtype interval is optional in the layout, and lowering panics on reading one that does not exist. Given up: 7 methods of the TeaVM library survey that extend a JDK class the library lacks are findings where the JVM would load them. Type tests against a type the program does not contain are issues 115 and 110.
- 2026-12-10 (issue 115): a cast, `instanceof`, catch type or pattern label that names a type the program does not contain is an `UnresolvedClass` finding, for a JDK type and a third-party one. Before, `instanceof` answered `false`, which is wrong for a JDK interface the library lacks and the object's class implements (the JVM answers `true`). The finding is raised when the method is lifted, because the optimizer folds type tests before lowering. Declined: answering from the class's declared interface list, which cannot see what the absent type itself extends. Given up: a reachable, never-true test of an optional absent type no longer builds; issue 110 (compile to a throw) would reopen that. The seven corpus programs and the library are unchanged; the TeaVM survey unit gains 4 findings and no newly flagged method.
