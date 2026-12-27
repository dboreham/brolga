import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import java.util.function.BiFunction;
import java.util.function.Supplier;

// What each newUpdater accepts and refuses, and which check comes first: with constants, and
// with arguments that are only known at run time.
public class FieldUpdaterChecks {
    static class Plain {
        int i;
        volatile int vi;
        long l;
        volatile long vl;
        String s;
        volatile String vs;
        final int fi = 1;
        static int si;
        static volatile int svi;
        static long sl;
        static volatile long svl;
        static String ss;
        static volatile String svs;
        static volatile Object svo;
        volatile Integer boxed;
        volatile int[] ints;
        volatile Object[] objects;
        volatile byte b;
        volatile boolean z;
        volatile Runnable run;
        volatile Number number;
        private volatile int hidden;
        private transient volatile int passing;
    }

    static class Child extends Plain {
        volatile int own;
    }

    interface Face {
        int K = 1;
    }

    static final String[] NAMES = {
        "i", "vi", "l", "vl", "s", "vs", "fi", "si", "svi", "sl", "svl", "ss", "svs", "svo", "boxed", "ints",
        "objects", "b", "z", "run", "number", "hidden", "passing", "own", "nope", "K", "length", "TYPE", "", null
    };

    static void t(String what, Supplier<Object> make) {
        try {
            Object made = make.get();
            System.out.println(what + " -> " + (made == null ? "null" : "updater"));
        } catch (RuntimeException e) {
            Throwable cause = e.getCause();
            System.out.println(what + " !! " + e.getClass().getName() + ": " + e.getMessage()
                    + (cause == null ? "" : " / " + cause.getClass().getName()));
        }
    }

    // The arguments of these are not constants at the call of newUpdater.
    static Object ints(Class<?> c, String name) {
        return AtomicIntegerFieldUpdater.newUpdater(c, name);
    }

    static Object longs(Class<?> c, String name) {
        return AtomicLongFieldUpdater.newUpdater(c, name);
    }

    @SuppressWarnings("unchecked")
    static Object references(Class<?> c, Class<?> value, String name) {
        return AtomicReferenceFieldUpdater.newUpdater((Class<Object>) c, (Class<Object>) value, name);
    }

    static void computed() {
        Class<?>[] owners = {Plain.class, Child.class, Other.class, Face.class, int.class, int[].class,
            Plain[].class, null};
        Class<?>[] values = {Object.class, String.class, Integer.class, Number.class, int[].class,
            Object[].class, Runnable.class, int.class, byte.class, boolean.class, long.class, void.class, null};
        for (Class<?> owner : owners) {
            String of = owner == null ? "null" : owner.getSimpleName();
            for (String name : NAMES) {
                t("int " + of + "." + name, () -> ints(owner, name));
                t("long " + of + "." + name, () -> longs(owner, name));
                for (Class<?> value : values) {
                    t("ref " + of + "." + name + " " + (value == null ? "null" : value.getSimpleName()),
                            () -> references(owner, value, name));
                }
            }
        }
        // A constant name of a computed class, and a constant class with a computed name.
        for (Class<?> owner : owners) {
            t("named " + (owner == null ? "null" : owner.getSimpleName()),
                    () -> AtomicIntegerFieldUpdater.newUpdater(owner, "vi"));
        }
        for (String name : NAMES) {
            t("of Plain " + name, () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, name));
            t("long of Plain " + name, () -> AtomicLongFieldUpdater.newUpdater(Plain.class, name));
            t("string of Plain " + name,
                    () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, String.class, name));
        }
    }

    static void constant() {
        t("vi", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "vi"));
        t("i", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "i"));
        t("l", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "l"));
        t("fi", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "fi"));
        t("si", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "si"));
        t("svi", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "svi"));
        t("hidden", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "hidden"));
        t("nope", () -> AtomicIntegerFieldUpdater.newUpdater(Plain.class, "nope"));
        t("inherited", () -> AtomicIntegerFieldUpdater.newUpdater(Child.class, "vi"));
        t("primitive class", () -> AtomicIntegerFieldUpdater.newUpdater(int.class, "vi"));
        t("array class", () -> AtomicIntegerFieldUpdater.newUpdater(int[].class, "length"));
        t("interface", () -> AtomicIntegerFieldUpdater.newUpdater(Face.class, "K"));
        t("long vl", () -> AtomicLongFieldUpdater.newUpdater(Plain.class, "vl"));
        t("long vi", () -> AtomicLongFieldUpdater.newUpdater(Plain.class, "vi"));
        t("long l", () -> AtomicLongFieldUpdater.newUpdater(Plain.class, "l"));
        t("long svl", () -> AtomicLongFieldUpdater.newUpdater(Plain.class, "svl"));
        t("long other", () -> AtomicLongFieldUpdater.newUpdater(Other.class, "secret"));
        t("ref vs", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, String.class, "vs"));
        t("ref s", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, String.class, "s"));
        t("ref svs", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, String.class, "svs"));
        t("ref wider", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, Object.class, "vs"));
        t("ref primitive", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, int.class, "vi"));
        t("ref int field", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, Object.class, "vi"));
        t("ref run", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, Runnable.class, "run"));
        t("ref ints", () -> AtomicReferenceFieldUpdater.newUpdater(Plain.class, int[].class, "ints"));
        t("ref other", () -> AtomicReferenceFieldUpdater.newUpdater(Other.class, Object.class, "secret"));
    }

    // The protected volatile field of a class of the JDK.
    static class Filter extends java.io.FilterInputStream {
        Filter() {
            super(null);
        }

        void tries() {
            AtomicReferenceFieldUpdater<java.io.FilterInputStream, java.io.InputStream> in =
                    AtomicReferenceFieldUpdater.newUpdater(java.io.FilterInputStream.class,
                            java.io.InputStream.class, "in");
            java.io.InputStream stream = java.io.InputStream.nullInputStream();
            System.out.println("filter " + in.compareAndSet(this, null, stream) + " " + (in.get(this) == stream));
            t("filter other class", () -> in.get(new java.io.DataInputStream(null)));
        }
    }

    public static void main(String[] args) {
        new Filter().tries();
        t("filter from outside", () -> AtomicReferenceFieldUpdater.newUpdater(java.io.FilterInputStream.class,
                java.io.InputStream.class, "in"));
        constant();
        computed();
        // Private and package fields of a class outside the nest, and a class in the nest.
        for (String name : new String[] {"secret", "shared", "open", "constant", "passing", "kept"}) {
            t("outsider int " + name, () -> ints(Other.class, name));
            t("outsider long " + name, () -> longs(Other.class, name));
            t("outsider ref " + name, () -> references(Other.class, Object.class, name));
        }
        t("outsider of this", () -> Other.peek(Plain.class, "hidden"));
        t("outsider of this package", () -> Other.peek(Plain.class, "vi"));
        BiFunction<Class<?>, String, Object> passed = FieldUpdaterChecks::ints;
        t("through a helper's reference", () -> passed.apply(Plain.class, "passing"));
    }
}

class Other {
    private volatile int secret;
    volatile int shared;
    public volatile int open;
    private final int constant = 1;
    private static transient volatile int passing;
    private transient volatile Object kept;

    static Object peek(Class<?> c, String name) {
        return java.util.concurrent.atomic.AtomicIntegerFieldUpdater.newUpdater(c, name);
    }
}
