# 0220: An array class can be made while a program runs

- Status: adopted
- Date: 2026-12-24
- Issue: 448

## Decision

`java.lang.reflect.Array` reads and writes in Java, with `instanceof` and typed accesses, so every step of the optimizer sees them. `newInstance` of a reference type returns the program's own record of that array class. Where the program has none, the runtime builds the record once, with an id of 2^31 or more. Ids stop below the runtime's sentinels, after which `newInstance` throws `OutOfMemoryError`. A built record has its `Class` object from the start and is freed when the runtime is reset. No step may conclude anything from the set of array classes that the program's own code creates.

`Class.getInterfaces` and the nesting questions read data that the compiler writes only for a program that asks. `getSimpleName` and `getCanonicalName` also read it, and only for a class whose enclosing class can't be loaded, which throws as on a JVM.

`Array` and `ClassValue` are written here and not imported from TeaVM.

## Evidence

- `newInstance` takes any `Class` (decision 0156), so the array class can be unknown when a program is built. What the compiler has to keep is bounded by the classes the program can name.
- TeaVM's `Array` calls its own runtime, which doesn't exist here. TeaVM's `ClassValue` doesn't follow the documentation where `computeValue` or `remove` is called while a value is being computed. The fixtures `ReflectArrayClasses` and `ClassValues` hold both.

## What is given up

- An array class can exist that no array creation in the program names, so the optimizer can't count the array classes.

## What would reopen it

- An optimization that needs the set of array classes to be complete and gains more than `newInstance` is worth.
