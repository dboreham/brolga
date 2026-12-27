# Unsafe

This compiler does not provide `sun.misc.Unsafe` or other JDK internals.

Use ordinary fields, arrays and supported atomics such as `AtomicInteger` for their documented operations. For native memory, `java.lang.foreign` has global, confined and shared arenas and native `MemorySegment`s. `Arena.ofAuto` and segments over arrays and buffers are not supported. Its access and lifetime rules differ from those of `Unsafe`.

```java
static void exampleUnsafe() throws Exception {
    AtomicInteger count = new AtomicInteger(); System.out.println(count.incrementAndGet());
}
```

https://github.com/brolgac/brolga/blob/main/docs/decisions/0003-closed-world-declines.md
