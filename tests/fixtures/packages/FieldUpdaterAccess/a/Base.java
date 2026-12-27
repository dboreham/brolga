package a;

import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.function.BiFunction;

public class Base {
    public volatile int open;
    protected volatile int guarded;
    protected volatile long wide;
    protected volatile Object held;
    protected static volatile int shared;
    volatile int packaged;
    static volatile int packagedStatic;
    private volatile int secret;

    public static Class<?> unseen() {
        return Unseen.class;
    }

    public static Object make(Class<?> c, String name) {
        return AtomicIntegerFieldUpdater.newUpdater(c, name);
    }
}
