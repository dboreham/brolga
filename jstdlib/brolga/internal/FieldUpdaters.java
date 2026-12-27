package brolga.internal;

/**
 * What the generated updaters and {@code newUpdater} methods throw, with the messages the
 * FieldUpdaterChecks and FieldUpdaterAccess fixtures print on a JVM.
 */
public final class FieldUpdaters {
    private FieldUpdaters() {
    }

    /** Checks the arguments of a {@code newUpdater} that are not constants. */
    public static void arguments(Class<?> tclass, String fieldName) {
        if (tclass == null) {
            throw new RuntimeException(new NullPointerException(
                    "Cannot invoke \"java.lang.Class.getDeclaredField(String)\" because \"tclass\" is null"));
        }
        if (fieldName == null) {
            throw new RuntimeException(new NullPointerException());
        }
    }

    public static Throwable absent(String fieldName) {
        return new RuntimeException(new NoSuchFieldException(fieldName));
    }

    public static Throwable inaccessible(String message) {
        return new RuntimeException(new IllegalAccessException(message));
    }

    /** An object that the updater of a protected field does not take from {@code caller}. */
    public static Throwable protectedReceiver(Object obj, Class<?> caller, Class<?> declarer) {
        if (obj == null) {
            return new NullPointerException("Cannot invoke \"Object.getClass()\" because \"obj\" is null");
        }
        return new RuntimeException(new IllegalAccessException("Class " + caller.getName()
                + " can not access a protected member of class " + declarer.getName() + " using an instance of "
                + obj.getClass().getName()));
    }
}
