package a;

import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

/** A class of the field's package, which takes any object of the class. */
public class Door {
    public static void open() {
        AtomicIntegerFieldUpdater<Base> guarded = AtomicIntegerFieldUpdater.newUpdater(Base.class, "guarded");
        AtomicIntegerFieldUpdater<Base> packaged = AtomicIntegerFieldUpdater.newUpdater(Base.class, "packaged");
        System.out.println(guarded.incrementAndGet(new Base()) + " " + packaged.addAndGet(new Base(), 2));
    }
}
