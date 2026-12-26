# ForeignMemory

This library has the native memory part of `java.lang.foreign` and calls to C that take and return numbers and pointers: the global, confined and shared arenas, native `MemorySegment`s with `ofAddress`, `fill`, `copy`, `mismatch` and `toArray`, value and group layouts, `SegmentAllocator`, `Linker.downcallHandle` and `SymbolLookup`. A handle is called with `invokeExact`. It lacks structs and unions passed by value, functions with a variable number of arguments, `Linker.Option`, callbacks into Java (`upcallStub`), `Arena.ofAuto`, segments over arrays or buffers, streams and `VarHandle` access. Most of the calling side is planned in #379.

For `ofAuto`, use a shared arena and close it. For a segment over an array, allocate a native one and copy to and from the array with `MemorySegment.copy`. For a struct by value or a variadic function, write a C function that takes pointers or a fixed list of arguments. Run callbacks on a JVM.
