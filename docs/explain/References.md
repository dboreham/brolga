# References

This library has `WeakReference`, `PhantomReference`, `ReferenceQueue`, `WeakHashMap` and `Cleaner`. It does not have `SoftReference`.

| Used for | Use instead |
| --- | --- |
| a cache | a `LinkedHashMap` with a size limit in `removeEldestEntry` |
| cleanup when an object is no longer used | `java.lang.ref.Cleaner`; `AutoCloseable` and try-with-resources when your code knows when |
| data attached to an object | a field, or a `HashMap` entry that your code removes |

Only `Cleaner` acts when an object is dropped. The other replacements keep entries or clean up at times your code chooses.

```java
static void exampleReferences() throws Exception {
    LinkedHashMap<String, String> cache = new LinkedHashMap<>() {
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 1; }
    };
    cache.put("a", "1"); cache.put("b", "2"); System.out.println(cache.size());
    try (Closer c = new Closer()) { System.out.println("open"); }
    HashMap<String, String> attached = new HashMap<>();
    attached.put("key", "data"); attached.remove("key"); System.out.println(attached.size());
}
```

The `Closer` helper is in the [shared fixture](../../tests/fixtures/ExplanationReplacements.java).
