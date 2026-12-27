# Finalization

Finalizers never run in a compiled program here.

Use `AutoCloseable` with try-with-resources for a resource whose lifetime your code controls. This closes at scope exit, not when the collector finds an object unreachable. For cleanup after an object is dropped, `java.lang.ref.Cleaner` runs an action on its own daemon thread. A collection happens only when the program allocates or asks for one, so an action can run late.

```java
static void exampleFinalization() throws Exception {
    try (Closer c = new Closer()) { System.out.println("used"); }
}
```

The `Closer` helper is in the [shared fixture](../../tests/fixtures/ExplanationReplacements.java).

https://github.com/brolgac/brolga/blob/main/docs/decisions/0003-closed-world-declines.md
