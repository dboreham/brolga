# Observable

This library does not have `java.util.Observable` or `Observer`. Both were deprecated in Java 9.

```java
interface ChangeListener { void changed(String value); }
static void exampleObservable() throws Exception {
    ChangeListener listener = value -> System.out.println(value);
    listener.changed("ready");
}
```

https://github.com/brolgac/brolga/blob/main/docs/decisions/0166-rmi-and-observable-are-not-planned.md
