import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.function.BiFunction;

// Method references to newUpdater, one of them through a class that inherits it. The compiler answers
// newUpdater only where it is called.
public class FieldUpdaterReference {
    volatile int count;

    abstract static class Inheriting<T> extends AtomicIntegerFieldUpdater<T> {}

    public static void main(String[] args) {
        BiFunction<Class<FieldUpdaterReference>, String, AtomicIntegerFieldUpdater<FieldUpdaterReference>> make =
                AtomicIntegerFieldUpdater::newUpdater;
        inherited();
        System.out.println(make.apply(FieldUpdaterReference.class, "count").get(new FieldUpdaterReference()));
    }

    static void inherited() {
        BiFunction<Class<FieldUpdaterReference>, String, AtomicIntegerFieldUpdater<FieldUpdaterReference>> inherited =
                Inheriting::newUpdater;
        System.out.println(inherited.apply(FieldUpdaterReference.class, "count").get(new FieldUpdaterReference()));
    }
}
