package b;

import a.Base;
import a.Door;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import java.util.function.Supplier;

// Which fields of another package a class may have an updater for, and which objects the updater
// of a protected field takes.
@SuppressWarnings({"unchecked", "rawtypes"})
public class Main {
    static final String[] NAMES = {"open", "guarded", "wide", "held", "shared", "packaged", "packagedStatic",
        "secret", "x", "y", "no"};

    static class Sub extends Base {
        static void tries() {
            AtomicIntegerFieldUpdater<Base> guarded = AtomicIntegerFieldUpdater.newUpdater(Base.class, "guarded");
            AtomicLongFieldUpdater<Base> wide = AtomicLongFieldUpdater.newUpdater(Base.class, "wide");
            AtomicReferenceFieldUpdater<Base, Object> held =
                    AtomicReferenceFieldUpdater.newUpdater(Base.class, Object.class, "held");
            Object[] receivers = {new Sub(), new Below(), new Base(), new Beside(), null, "a string", new int[0]};
            for (Object x : receivers) {
                String on = x == null ? "null" : x.getClass().getName();
                AtomicIntegerFieldUpdater i = guarded;
                AtomicReferenceFieldUpdater r = held;
                t(on + " get", () -> i.get(x));
                t(on + " set", () -> { i.set(x, 1); return "set"; });
                t(on + " lazySet", () -> { i.lazySet(x, 1); return "set"; });
                t(on + " cas", () -> i.compareAndSet(x, 1, 2));
                t(on + " weak", () -> i.weakCompareAndSet(x, 1, 2));
                t(on + " getAndSet", () -> i.getAndSet(x, 1));
                t(on + " getAndIncrement", () -> i.getAndIncrement(x));
                t(on + " addAndGet", () -> i.addAndGet(x, 1));
                t(on + " getAndUpdate null", () -> i.getAndUpdate(x, null));
                t(on + " long", () -> ((AtomicLongFieldUpdater) wide).incrementAndGet(x));
                t(on + " ref", () -> r.getAndSet(x, "v"));
                t(on + " ref cas", () -> r.compareAndSet(x, "v", null));
            }
            for (String name : NAMES) {
                t("sub " + name, () -> own(Base.class, name));
                t("sub own " + name, () -> AtomicIntegerFieldUpdater.newUpdater(Sub.class, name));
            }
        }

        static Object own(Class<?> c, String name) {
            return AtomicIntegerFieldUpdater.newUpdater(c, name);
        }

        // An inner class of a subclass is no subclass.
        class Inner {
            void tries() {
                t("inner guarded", () -> AtomicIntegerFieldUpdater.newUpdater(Base.class, "guarded"));
                t("inner shared", () -> AtomicIntegerFieldUpdater.newUpdater(Base.class, "shared"));
            }
        }
    }

    static class Below extends Sub {
    }

    static class Beside extends Base {
    }

    static void t(String what, Supplier<Object> run) {
        try {
            Object got = run.get();
            System.out.println(what + " = " + (got instanceof AtomicIntegerFieldUpdater ? "updater" : got));
        } catch (RuntimeException e) {
            Throwable cause = e.getCause();
            System.out.println(what + " !! " + e.getClass().getName() + ": " + e.getMessage()
                    + (cause == null ? "" : " / " + cause.getClass().getName()));
        }
    }

    public static void main(String[] args) {
        Sub.tries();
        new Sub().new Inner().tries();
        for (String name : NAMES) {
            t("outside " + name, () -> AtomicIntegerFieldUpdater.newUpdater(Base.class, name));
            t("outside of unseen " + name, () -> AtomicIntegerFieldUpdater.newUpdater(Base.unseen(), name));
            t("outside of sub " + name, () -> Base.make(Sub.class, name));
            t("inside " + name, () -> Base.make(Base.class, name));
        }
        Door.open();
    }
}
