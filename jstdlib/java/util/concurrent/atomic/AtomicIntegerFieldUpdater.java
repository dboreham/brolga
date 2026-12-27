package java.util.concurrent.atomic;

import java.util.function.IntUnaryOperator;
import java.util.function.IntBinaryOperator;

/**
 * Atomic access to a {@code volatile int} field, named by its class and name. Each method that
 * builds on {@code get} and {@code compareAndSet} is its own loop of them, so a subclass that
 * overrides one method changes no other, as the FieldUpdaterOperations fixture shows on a JVM.
 */
public abstract class AtomicIntegerFieldUpdater<T> {
    protected AtomicIntegerFieldUpdater() {
    }

    public static <U> AtomicIntegerFieldUpdater<U> newUpdater(Class<U> tclass, String fieldName) {
        // The compiler generates the updaters and calls its own method in place of this one.
        throw new UnsupportedOperationException("the compiler replaces every call of newUpdater");
    }

    public abstract boolean compareAndSet(T obj, int expect, int update);

    public abstract boolean weakCompareAndSet(T obj, int expect, int update);

    public abstract void set(T obj, int newValue);

    public abstract void lazySet(T obj, int newValue);

    public abstract int get(T obj);

    public int getAndSet(T obj, int newValue) {
        while (true) {
            int prev = get(obj);
            if (compareAndSet(obj, prev, newValue)) {
                return prev;
            }
        }
    }

    public int getAndIncrement(T obj) {
        while (true) {
            int prev = get(obj);
            int next = prev + 1;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public int getAndDecrement(T obj) {
        while (true) {
            int prev = get(obj);
            int next = prev - 1;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public int incrementAndGet(T obj) {
        while (true) {
            int prev = get(obj);
            int next = prev + 1;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public int decrementAndGet(T obj) {
        while (true) {
            int prev = get(obj);
            int next = prev - 1;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public int getAndAdd(T obj, int delta) {
        while (true) {
            int prev = get(obj);
            int next = prev + delta;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public int addAndGet(T obj, int delta) {
        while (true) {
            int prev = get(obj);
            int next = prev + delta;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public final int getAndUpdate(T obj, IntUnaryOperator updateFunction) {
        while (true) {
            int prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.IntUnaryOperator.applyAsInt(int)\" "
                        + "because \"updateFunction\" is null");
            }
            int next = updateFunction.applyAsInt(prev);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final int updateAndGet(T obj, IntUnaryOperator updateFunction) {
        while (true) {
            int prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.IntUnaryOperator.applyAsInt(int)\" "
                        + "because \"updateFunction\" is null");
            }
            int next = updateFunction.applyAsInt(prev);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public final int getAndAccumulate(T obj, int x, IntBinaryOperator accumulatorFunction) {
        while (true) {
            int prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.IntBinaryOperator.applyAsInt(int, int)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            int next = accumulatorFunction.applyAsInt(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final int accumulateAndGet(T obj, int x, IntBinaryOperator accumulatorFunction) {
        while (true) {
            int prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.IntBinaryOperator.applyAsInt(int, int)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            int next = accumulatorFunction.applyAsInt(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }
}
