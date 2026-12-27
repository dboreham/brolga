# 0180: Calls to C are expanded where they stand, and C gets a megabyte of stack

- Status: adopted
- Date: 2026-12-23
- Issues: #605, #379, #437

## Decision

A program calls C through the JDK's foreign function API: `Linker`, `SymbolLookup`, `FunctionDescriptor` and `MethodHandle.invokeExact`.

- **Each `invokeExact` is expanded at its place.** The class file fixes the type of each call, so a call becomes a type check, the checks of its segments and one `java.c_call`. No method is generated for it.
- **The only method handles are those of the linker.** Their type is one interned descriptor, so one comparison of references finds a handle of another type.
- **C has 1 MiB of stack below every Java frame,** in programs that can reach a call to C. Stacks of tasks also get a guard of 64 KiB. Other programs keep their limits.
- **Between a segment's check and the call no Java code runs.** So nothing can close its arena there.
- **C gets no address in the heap.** A collection happens during a call only when C calls back into Java (decision 0202).
- **A struct or union by value is refused** when the handle is made, with a message that names #379.

## Context

Games and most native libraries need calls to C. JNI is not planned (decision 0092), and the foreign function API is its replacement.

## Evidence

- **Behaviour:** seven tests compare results, exceptions, messages and their order with OpenJDK 25, unoptimized, optimized and as a JIT run. One of them runs 110 signatures with up to 240 parameters. They also pass with a collection at every allocation and under AddressSanitizer.
- **Stack:** a C function that touches 1 MiB returns from the deepest Java frame on the main thread, on other threads, on a thread of 64 KiB and on a virtual thread.
- **Speed:** nanoseconds a call, one core of an i9-13900HX, 100 million calls a round (2 million for the slowest row), the last of six rounds. Native Image is GraalVM's community build 25.6.5.1 with `-march=native`.

| | Empty function | One pointer, confined arena | One pointer, shared arena |
| --- | --- | --- | --- |
| brolgac | 3.6 | 4.8 | 4.4 |
| OpenJDK 25 | 7.4 | 8.7 | 22.4 |
| OpenJDK 25 with `Linker.Option.critical` | 2.4 to 2.9 | 2.9 | 17.8 |
| Native Image, handles made during the build | 11.6 to 11.9 | 13.5 | 26.7 |
| Native Image, handles made at run time | 2,240 | 3,520 | 3,520 |

- **Where the time goes.** `critical` leaves out the change of the thread's state around the call, which one OS thread never needs. With it OpenJDK is faster than brolgac, whose loop repeats the comparisons of the handle and the arena at every call. Decision 0218 has it load their values once. A shared arena costs nothing more here, because no other thread can close it during the call.

- **Programs without calls to C** (`HelloWorld`, `StackTraces`, `ScopedValueThreads`, `ScopedValueSignal`): the same instructions, symbols and file size. `.rodata` holds 208 more bytes, unused constants of the runtime that the linker keeps.

## What is given up

- `MethodHandle.invoke`, `asType` and the other ways to combine handles, and handles for Java methods (#437).
- The main thread of a program that calls C has 1 MiB less for Java.
- A C frame larger than 64 KiB, built without stack probing, can pass the guard of a task once C has used its 1 MiB.
- A variadic C function described without `Linker.Option.firstVariadicArg` can read wrong floating-point values. The JDK's documentation asks for the option, which doesn't exist here yet (#379).

## What would reopen it

- Java code on several OS threads. A call then needs a way for a collection to go on while C runs, and a shared arena needs protection from another thread's `close`.
- Calls from C into Java. The call then needs a stack map, and its entries in the lists of operations that can't throw or switch threads have to go.
- Heap segments as arguments.
- Another kind of method handle, or a real library that needs more stack.
