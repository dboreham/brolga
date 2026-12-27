import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

// Fields that only an updater writes after their constructor or initializer. A pass that does
// not see the write would keep a field's first value, its class or that it is never null.
public class FieldUpdaterFacts {
    static class Shape {
        String name() {
            return "shape";
        }
    }

    static class Round extends Shape {
        @Override
        String name() {
            return "round";
        }
    }

    static class Box {
        volatile Object held = "first";
        volatile Shape shape = new Shape();
        volatile int count = 1;
        volatile long total = 2;
    }

    static final class Single {
        static final Single ONE = new Single();
        volatile String state = "idle";
    }

    static final AtomicReferenceFieldUpdater<Box, Object> HELD =
            AtomicReferenceFieldUpdater.newUpdater(Box.class, Object.class, "held");
    static final AtomicReferenceFieldUpdater<Box, Shape> SHAPE =
            AtomicReferenceFieldUpdater.newUpdater(Box.class, Shape.class, "shape");
    static final AtomicIntegerFieldUpdater<Box> COUNT = AtomicIntegerFieldUpdater.newUpdater(Box.class, "count");
    static final AtomicLongFieldUpdater<Box> TOTAL = AtomicLongFieldUpdater.newUpdater(Box.class, "total");

    static void touch(Box box) {
        HELD.set(box, null);
        SHAPE.compareAndSet(box, box.shape, new Round());
        COUNT.incrementAndGet(box);
        TOTAL.getAndAdd(box, 40);
    }

    static <T> void rename(Class<T> type, String field, T on) {
        AtomicReferenceFieldUpdater.newUpdater(type, String.class, field).set(on, null);
    }

    public static void main(String[] args) {
        Box box = new Box();
        String before = box.held + " " + box.shape.name() + " " + box.count + " " + box.total;
        touch(box);
        System.out.println(before + " | " + box.held + " " + box.shape.name() + " " + box.count + " " + box.total);
        System.out.println(box.held == null);
        System.out.println(Single.ONE.state);
        rename(Single.class, args.length == 0 ? "state" : args[0], Single.ONE);
        System.out.println(Single.ONE.state == null);
        try {
            System.out.println(Single.ONE.state.length());
        } catch (NullPointerException e) {
            System.out.println("null");
        }
    }
}
