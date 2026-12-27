package java.util.concurrent.atomic;

import java.util.function.LongUnaryOperator;
import java.util.function.LongBinaryOperator;

/**
 * Atomic access to a {@code volatile long} field, named by its class and name. Each method that
 * builds on {@code get} and {@code compareAndSet} is its own loop of them, so a subclass that
 * overrides one method changes no other, as the FieldUpdaterOperations fixture shows on a JVM.
 */
public abstract class AtomicLongFieldUpdater<T> {
    protected AtomicLongFieldUpdater() {
    }

    public static <U> AtomicLongFieldUpdater<U> newUpdater(Class<U> tclass, String fieldName) {
        // The compiler generates the updaters and calls its own method in place of this one.
        throw new UnsupportedOperationException("the compiler replaces every call of newUpdater");
    }

    public abstract boolean compareAndSet(T obj, long expect, long update);

    public abstract boolean weakCompareAndSet(T obj, long expect, long update);

    public abstract void set(T obj, long newValue);

    public abstract void lazySet(T obj, long newValue);

    public abstract long get(T obj);

    public long getAndSet(T obj, long newValue) {
        while (true) {
            long prev = get(obj);
            if (compareAndSet(obj, prev, newValue)) {
                return prev;
            }
        }
    }

    public long getAndIncrement(T obj) {
        while (true) {
            long prev = get(obj);
            long next = prev + 1L;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public long getAndDecrement(T obj) {
        while (true) {
            long prev = get(obj);
            long next = prev - 1L;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public long incrementAndGet(T obj) {
        while (true) {
            long prev = get(obj);
            long next = prev + 1L;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public long decrementAndGet(T obj) {
        while (true) {
            long prev = get(obj);
            long next = prev - 1L;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public long getAndAdd(T obj, long delta) {
        while (true) {
            long prev = get(obj);
            long next = prev + delta;
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public long addAndGet(T obj, long delta) {
        while (true) {
            long prev = get(obj);
            long next = prev + delta;
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public final long getAndUpdate(T obj, LongUnaryOperator updateFunction) {
        while (true) {
            long prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.LongUnaryOperator.applyAsLong(long)\" "
                        + "because \"updateFunction\" is null");
            }
            long next = updateFunction.applyAsLong(prev);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final long updateAndGet(T obj, LongUnaryOperator updateFunction) {
        while (true) {
            long prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.LongUnaryOperator.applyAsLong(long)\" "
                        + "because \"updateFunction\" is null");
            }
            long next = updateFunction.applyAsLong(prev);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public final long getAndAccumulate(T obj, long x, LongBinaryOperator accumulatorFunction) {
        while (true) {
            long prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.LongBinaryOperator.applyAsLong(long, long)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            long next = accumulatorFunction.applyAsLong(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final long accumulateAndGet(T obj, long x, LongBinaryOperator accumulatorFunction) {
        while (true) {
            long prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.LongBinaryOperator.applyAsLong(long, long)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            long next = accumulatorFunction.applyAsLong(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }
}
