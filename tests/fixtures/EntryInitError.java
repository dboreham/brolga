// The entry class's initializer throws an `OutOfMemoryError` or `StackOverflowError` itself,
// chosen by `ENTRY_ERROR`. No limit was hit, so the error is uncaught like any other, not the
// JVM's startup diagnostic for limits too small to start.

public class EntryInitError {
    static {
        String kind = System.getenv("ENTRY_ERROR");
        System.out.println("entry " + kind);
        if ("oom".equals(kind)) {
            throw new OutOfMemoryError("entry marker");
        }
        if ("soe".equals(kind)) {
            throw new StackOverflowError("entry marker");
        }
    }

    public static void main(String[] args) {
        System.out.println("main");
    }
}

// Ends with an uncaught exception.
