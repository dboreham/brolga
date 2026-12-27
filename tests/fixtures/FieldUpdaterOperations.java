import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import java.util.function.BiFunction;
import java.util.function.Supplier;

// Every method of the three updaters: on a field, on no object and objects of other classes,
// with values of other types, with a null function, and in a subclass that a program writes.
@SuppressWarnings({"unchecked", "rawtypes"})
public class FieldUpdaterOperations {
    static class Node {
        volatile int i;
        volatile long l;
        volatile String s;
        volatile Object o;
        volatile Runnable run;
        volatile Number[] numbers;
    }

    static class Leaf extends Node {
    }

    static final AtomicIntegerFieldUpdater<Node> I = AtomicIntegerFieldUpdater.newUpdater(Node.class, "i");
    static final AtomicLongFieldUpdater<Node> L = AtomicLongFieldUpdater.newUpdater(Node.class, "l");
    static final AtomicReferenceFieldUpdater<Node, String> S =
            AtomicReferenceFieldUpdater.newUpdater(Node.class, String.class, "s");
    static final AtomicReferenceFieldUpdater<Node, Object> O =
            AtomicReferenceFieldUpdater.newUpdater(Node.class, Object.class, "o");
    static final AtomicReferenceFieldUpdater<Node, Runnable> R =
            AtomicReferenceFieldUpdater.newUpdater(Node.class, Runnable.class, "run");
    static final AtomicReferenceFieldUpdater<Node, Number[]> N =
            AtomicReferenceFieldUpdater.newUpdater(Node.class, Number[].class, "numbers");

    static void t(String what, Supplier<Object> run) {
        try {
            System.out.println(what + " = " + run.get());
        } catch (RuntimeException e) {
            System.out.println(what + " !! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void ints(String on, AtomicIntegerFieldUpdater u, Object x) {
        t(on + " get", () -> u.get(x));
        t(on + " set", () -> { u.set(x, 5); return u.get(x); });
        t(on + " lazySet", () -> { u.lazySet(x, 6); return u.get(x); });
        t(on + " cas", () -> u.compareAndSet(x, 6, 7) + " " + u.compareAndSet(x, 6, 8) + " " + u.get(x));
        t(on + " weak", () -> u.weakCompareAndSet(x, 7, 8) + " " + u.weakCompareAndSet(x, 7, 9) + " " + u.get(x));
        t(on + " getAndSet", () -> u.getAndSet(x, Integer.MAX_VALUE) + " " + u.get(x));
        t(on + " getAndIncrement", () -> u.getAndIncrement(x) + " " + u.get(x));
        t(on + " getAndDecrement", () -> u.getAndDecrement(x) + " " + u.get(x));
        t(on + " getAndAdd", () -> u.getAndAdd(x, 3) + " " + u.get(x));
        t(on + " incrementAndGet", () -> u.incrementAndGet(x) + " " + u.get(x));
        t(on + " decrementAndGet", () -> u.decrementAndGet(x) + " " + u.get(x));
        t(on + " addAndGet", () -> u.addAndGet(x, -9) + " " + u.get(x));
        t(on + " getAndUpdate", () -> u.getAndUpdate(x, v -> v * 3) + " " + u.get(x));
        t(on + " updateAndGet", () -> u.updateAndGet(x, v -> v - 1) + " " + u.get(x));
        t(on + " getAndAccumulate", () -> u.getAndAccumulate(x, 4, (a, b) -> a * 10 + b) + " " + u.get(x));
        t(on + " accumulateAndGet", () -> u.accumulateAndGet(x, 4, (a, b) -> a - b) + " " + u.get(x));
        t(on + " getAndUpdate null", () -> u.getAndUpdate(x, null));
        t(on + " updateAndGet null", () -> u.updateAndGet(x, null));
        t(on + " getAndAccumulate null", () -> u.getAndAccumulate(x, 1, null));
        t(on + " accumulateAndGet null", () -> u.accumulateAndGet(x, 1, null));
    }

    static void longs(String on, AtomicLongFieldUpdater u, Object x) {
        t(on + " get", () -> u.get(x));
        t(on + " set", () -> { u.set(x, 5L); return u.get(x); });
        t(on + " lazySet", () -> { u.lazySet(x, 6L); return u.get(x); });
        t(on + " cas", () -> u.compareAndSet(x, 6, 7) + " " + u.compareAndSet(x, 6, 8) + " " + u.get(x));
        t(on + " weak", () -> u.weakCompareAndSet(x, 7, 8) + " " + u.weakCompareAndSet(x, 7, 9) + " " + u.get(x));
        t(on + " getAndSet", () -> u.getAndSet(x, Long.MAX_VALUE) + " " + u.get(x));
        t(on + " getAndIncrement", () -> u.getAndIncrement(x) + " " + u.get(x));
        t(on + " getAndDecrement", () -> u.getAndDecrement(x) + " " + u.get(x));
        t(on + " getAndAdd", () -> u.getAndAdd(x, 1L << 40) + " " + u.get(x));
        t(on + " incrementAndGet", () -> u.incrementAndGet(x) + " " + u.get(x));
        t(on + " decrementAndGet", () -> u.decrementAndGet(x) + " " + u.get(x));
        t(on + " addAndGet", () -> u.addAndGet(x, -9) + " " + u.get(x));
        t(on + " getAndUpdate", () -> u.getAndUpdate(x, v -> v * 3) + " " + u.get(x));
        t(on + " updateAndGet", () -> u.updateAndGet(x, v -> v - 1) + " " + u.get(x));
        t(on + " getAndAccumulate", () -> u.getAndAccumulate(x, 4, (a, b) -> a * 10 + b) + " " + u.get(x));
        t(on + " accumulateAndGet", () -> u.accumulateAndGet(x, 4, (a, b) -> a - b) + " " + u.get(x));
        t(on + " getAndUpdate null", () -> u.getAndUpdate(x, null));
        t(on + " updateAndGet null", () -> u.updateAndGet(x, null));
        t(on + " getAndAccumulate null", () -> u.getAndAccumulate(x, 1, null));
        t(on + " accumulateAndGet null", () -> u.accumulateAndGet(x, 1, null));
    }

    // `good` and `other` are values the field takes, and `bad` one it does not.
    static void refs(String on, AtomicReferenceFieldUpdater u, Object x, Object good, Object other, Object bad) {
        t(on + " get", () -> u.get(x) == null);
        t(on + " set", () -> { u.set(x, good); return u.get(x) == good; });
        t(on + " set null", () -> { u.set(x, null); return u.get(x) == null; });
        t(on + " lazySet", () -> { u.lazySet(x, good); return u.get(x) == good; });
        t(on + " cas", () -> u.compareAndSet(x, good, other) + " " + u.compareAndSet(x, good, null));
        t(on + " cas to null", () -> u.compareAndSet(x, other, null) + " " + (u.get(x) == null));
        t(on + " weak", () -> u.weakCompareAndSet(x, null, good) + " " + u.weakCompareAndSet(x, null, other));
        t(on + " getAndSet", () -> (u.getAndSet(x, other) == good) + " " + (u.get(x) == other));
        t(on + " getAndUpdate", () -> (u.getAndUpdate(x, v -> good) == other) + " " + (u.get(x) == good));
        t(on + " updateAndGet", () -> u.updateAndGet(x, v -> null) == null);
        t(on + " getAndAccumulate", () -> u.getAndAccumulate(x, good, (a, b) -> b) == null);
        t(on + " accumulateAndGet", () -> u.accumulateAndGet(x, other, (a, b) -> b) == other);
        t(on + " getAndUpdate null", () -> u.getAndUpdate(x, null));
        t(on + " updateAndGet null", () -> u.updateAndGet(x, null));
        t(on + " getAndAccumulate null", () -> u.getAndAccumulate(x, good, null));
        t(on + " accumulateAndGet null", () -> u.accumulateAndGet(x, good, null));
        t(on + " set bad", () -> { u.set(x, bad); return "set"; });
        t(on + " lazySet bad", () -> { u.lazySet(x, bad); return "set"; });
        t(on + " getAndSet bad", () -> u.getAndSet(x, bad) == null);
        t(on + " cas bad expect", () -> u.compareAndSet(x, bad, good));
        t(on + " weak bad expect", () -> u.weakCompareAndSet(x, bad, good));
        t(on + " cas bad update", () -> u.compareAndSet(x, good, bad));
        t(on + " cas bad both", () -> u.compareAndSet(x, bad, bad));
        t(on + " weak bad update", () -> u.weakCompareAndSet(x, other, bad));
        t(on + " getAndUpdate bad", () -> u.getAndUpdate(x, v -> bad) == null);
        t(on + " updateAndGet bad", () -> u.updateAndGet(x, v -> bad) == null);
        t(on + " getAndAccumulate bad", () -> u.getAndAccumulate(x, good, (a, b) -> bad) == null);
        t(on + " accumulateAndGet bad", () -> u.accumulateAndGet(x, good, (a, b) -> bad) == null);
        t(on + " accumulateAndGet bad unused", () -> u.accumulateAndGet(x, bad, (a, b) -> a) != bad);
    }

    static class Ints extends AtomicIntegerFieldUpdater<Object> {
        int value;
        boolean fail = true;

        public boolean compareAndSet(Object o, int expect, int update) {
            System.out.println("  cas " + expect + " " + update);
            if (fail) {
                fail = false;
                value += 100;
                return false;
            }
            fail = true;
            value = update;
            return true;
        }

        public boolean weakCompareAndSet(Object o, int expect, int update) {
            System.out.println("  weak");
            return false;
        }

        public void set(Object o, int update) {
            System.out.println("  set");
        }

        public void lazySet(Object o, int update) {
            System.out.println("  lazySet");
        }

        public int get(Object o) {
            System.out.println("  get " + o);
            return value;
        }
    }

    static class Longs extends AtomicLongFieldUpdater<Object> {
        long value;
        boolean fail = true;

        public boolean compareAndSet(Object o, long expect, long update) {
            System.out.println("  cas " + expect + " " + update);
            if (fail) {
                fail = false;
                value += 100;
                return false;
            }
            fail = true;
            value = update;
            return true;
        }

        public boolean weakCompareAndSet(Object o, long expect, long update) {
            System.out.println("  weak");
            return false;
        }

        public void set(Object o, long update) {
            System.out.println("  set");
        }

        public void lazySet(Object o, long update) {
            System.out.println("  lazySet");
        }

        public long get(Object o) {
            System.out.println("  get " + o);
            return value;
        }
    }

    static class Strings extends AtomicReferenceFieldUpdater<Object, String> {
        String value = "v";
        boolean fail = true;

        public boolean compareAndSet(Object o, String expect, String update) {
            System.out.println("  cas " + expect + " " + update);
            if (fail) {
                fail = false;
                value += "!";
                return false;
            }
            fail = true;
            value = update;
            return true;
        }

        public boolean weakCompareAndSet(Object o, String expect, String update) {
            System.out.println("  weak");
            return false;
        }

        public void set(Object o, String update) {
            System.out.println("  set");
        }

        public void lazySet(Object o, String update) {
            System.out.println("  lazySet");
        }

        public String get(Object o) {
            System.out.println("  get " + o);
            return value;
        }
    }

    // A subclass that overrides one method changes no other.
    static class Counting extends Ints {
        @Override
        public int getAndAdd(Object o, int delta) {
            System.out.println("  own getAndAdd");
            return 1;
        }

        @Override
        public int addAndGet(Object o, int delta) {
            System.out.println("  own addAndGet");
            return 2;
        }

        @Override
        public int getAndSet(Object o, int update) {
            System.out.println("  own getAndSet");
            return 3;
        }
    }

    static void own() {
        for (AtomicIntegerFieldUpdater<Object> u : new AtomicIntegerFieldUpdater[] {new Ints(), new Counting()}) {
            t("getAndSet", () -> u.getAndSet("o", 5));
            t("getAndIncrement", () -> u.getAndIncrement("o"));
            t("getAndDecrement", () -> u.getAndDecrement("o"));
            t("getAndAdd", () -> u.getAndAdd("o", 5));
            t("incrementAndGet", () -> u.incrementAndGet("o"));
            t("decrementAndGet", () -> u.decrementAndGet("o"));
            t("addAndGet", () -> u.addAndGet("o", 5));
            t("getAndUpdate", () -> u.getAndUpdate("o", v -> v + 1));
            t("updateAndGet", () -> u.updateAndGet("o", v -> v + 1));
            t("getAndAccumulate", () -> u.getAndAccumulate("o", 7, Integer::sum));
            t("accumulateAndGet", () -> u.accumulateAndGet("o", 7, Integer::sum));
        }
        Longs l = new Longs();
        t("getAndSet", () -> l.getAndSet("o", 5));
        t("getAndIncrement", () -> l.getAndIncrement("o"));
        t("getAndDecrement", () -> l.getAndDecrement("o"));
        t("getAndAdd", () -> l.getAndAdd("o", 5));
        t("incrementAndGet", () -> l.incrementAndGet("o"));
        t("decrementAndGet", () -> l.decrementAndGet("o"));
        t("addAndGet", () -> l.addAndGet("o", 5));
        t("getAndUpdate", () -> l.getAndUpdate("o", v -> v + 1));
        t("updateAndGet", () -> l.updateAndGet("o", v -> v + 1));
        t("getAndAccumulate", () -> l.getAndAccumulate("o", 7, Long::sum));
        t("accumulateAndGet", () -> l.accumulateAndGet("o", 7, Long::sum));
        Strings s = new Strings();
        t("getAndSet", () -> s.getAndSet("o", "n"));
        t("getAndUpdate", () -> s.getAndUpdate("o", v -> v + "u"));
        t("updateAndGet", () -> s.updateAndGet("o", v -> v + "u"));
        t("getAndAccumulate", () -> s.getAndAccumulate("o", "a", String::concat));
        t("accumulateAndGet", () -> s.accumulateAndGet("o", "a", String::concat));
    }

    public static void main(String[] args) {
        Object[] receivers = {new Node(), new Leaf(), null, "a string", new int[0]};
        for (Object x : receivers) {
            String on = x == null ? "null" : x.getClass().getSimpleName();
            ints("int " + on, I, x);
            longs("long " + on, L, x);
            refs("String " + on, S, x, "a", "b", 1);
            refs("Object " + on, O, x, "a", 2, 3);
            refs("Runnable " + on, R, x, (Runnable) () -> { }, (Runnable) () -> { }, "no");
            refs("Number[] " + on, N, x, new Integer[0], new Number[0], new int[0]);
        }
        // The method references of an updater are ordinary calls.
        Node node = new Node();
        BiFunction<Node, Integer, Integer> add = I::getAndAdd;
        System.out.println(add.apply(node, 4) + " " + add.apply(node, 4) + " " + node.i);
        own();
    }
}
