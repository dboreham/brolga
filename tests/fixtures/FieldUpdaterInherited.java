import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

/** newUpdater called through a class that inherits it, or that hides it with a method of its own. */
public class FieldUpdaterInherited {
    volatile int count = 1;
    volatile long total = 2;
    volatile String text = "a";
    private volatile int hidden = 3;
    int plain;

    abstract static class Ints<T> extends AtomicIntegerFieldUpdater<T> {
        static AtomicIntegerFieldUpdater<FieldUpdaterInherited> unqualified(String name) {
            return newUpdater(FieldUpdaterInherited.class, name);
        }
    }

    abstract static class MoreInts<T> extends Ints<T> {}

    abstract static class Longs<T> extends AtomicLongFieldUpdater<T> {}

    abstract static class References<T, V> extends AtomicReferenceFieldUpdater<T, V> {}

    /** Hides the inherited method. */
    abstract static class Own<T> extends AtomicIntegerFieldUpdater<T> {
        static int calls;

        public static <U> AtomicIntegerFieldUpdater<U> newUpdater(Class<U> type, String name) {
            calls++;
            return AtomicIntegerFieldUpdater.newUpdater(type, name);
        }
    }

    abstract static class BelowOwn<T> extends Own<T> {}

    /** Has the name and the arguments, and is no updater. */
    static class Stranger {
        static String newUpdater(Class<?> type, String name) {
            return type.getSimpleName() + "." + name;
        }
    }

    interface Make {
        Object make();
    }

    static void t(String what, Make make) {
        try {
            System.out.println(what + ": " + make.make());
        } catch (RuntimeException e) {
            Throwable cause = e.getCause();
            System.out.println(what + ": " + e.getClass().getName() + (cause == null ? "" : " by " + cause.getClass().getName()));
        }
    }

    public static void main(String[] args) {
        FieldUpdaterInherited o = new FieldUpdaterInherited();
        String[] names = {"count", "hidden", "plain", "missing"};
        t("ints", () -> Ints.newUpdater(FieldUpdaterInherited.class, "count").incrementAndGet(o));
        t("two below", () -> MoreInts.newUpdater(FieldUpdaterInherited.class, "count").addAndGet(o, 10));
        t("longs", () -> Longs.newUpdater(FieldUpdaterInherited.class, "total").incrementAndGet(o));
        t("references", () -> References.newUpdater(FieldUpdaterInherited.class, String.class, "text").getAndSet(o, "b"));
        t("not volatile", () -> Ints.newUpdater(FieldUpdaterInherited.class, "plain"));
        t("wrong value class", () -> References.newUpdater(FieldUpdaterInherited.class, Object.class, "text"));
        for (String name : names) {
            t("unqualified " + name, () -> Ints.unqualified(name).decrementAndGet(o));
            t("computed " + name, () -> MoreInts.newUpdater(FieldUpdaterInherited.class, name).decrementAndGet(o));
        }
        t("own", () -> Own.newUpdater(FieldUpdaterInherited.class, "count").incrementAndGet(o));
        t("below own", () -> BelowOwn.newUpdater(FieldUpdaterInherited.class, "count").incrementAndGet(o));
        System.out.println("own calls " + Own.calls);
        t("stranger", () -> Stranger.newUpdater(FieldUpdaterInherited.class, "count"));
        System.out.println(o.count + " " + o.total + " " + o.text + " " + o.hidden + " " + o.plain);
    }
}
