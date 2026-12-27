package java.util.concurrent.atomic;

import java.util.function.BinaryOperator;
import java.util.function.UnaryOperator;

/**
 * Atomic access to a {@code volatile} reference field, named by its class, type and name. Each
 * method that builds on {@code get} and {@code compareAndSet} is its own loop of them, so a
 * subclass that overrides one method changes no other, as the FieldUpdaterOperations fixture shows.
 */
public abstract class AtomicReferenceFieldUpdater<T, V> {
    protected AtomicReferenceFieldUpdater() {
    }

    public static <U, W> AtomicReferenceFieldUpdater<U, W> newUpdater(Class<U> tclass, Class<W> vclass,
            String fieldName) {
        // The compiler generates the updaters and calls its own method in place of this one.
        throw new UnsupportedOperationException("the compiler replaces every call of newUpdater");
    }

    public abstract boolean compareAndSet(T obj, V expect, V update);

    public abstract boolean weakCompareAndSet(T obj, V expect, V update);

    public abstract void set(T obj, V newValue);

    public abstract void lazySet(T obj, V newValue);

    public abstract V get(T obj);

    public V getAndSet(T obj, V newValue) {
        while (true) {
            V prev = get(obj);
            if (compareAndSet(obj, prev, newValue)) {
                return prev;
            }
        }
    }

    public final V getAndUpdate(T obj, UnaryOperator<V> updateFunction) {
        while (true) {
            V prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.UnaryOperator.apply(Object)\" "
                        + "because \"updateFunction\" is null");
            }
            V next = updateFunction.apply(prev);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final V updateAndGet(T obj, UnaryOperator<V> updateFunction) {
        while (true) {
            V prev = get(obj);
            if (updateFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.UnaryOperator.apply(Object)\" "
                        + "because \"updateFunction\" is null");
            }
            V next = updateFunction.apply(prev);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }

    public final V getAndAccumulate(T obj, V x, BinaryOperator<V> accumulatorFunction) {
        while (true) {
            V prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.BinaryOperator.apply(Object, Object)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            V next = accumulatorFunction.apply(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return prev;
            }
        }
    }

    public final V accumulateAndGet(T obj, V x, BinaryOperator<V> accumulatorFunction) {
        while (true) {
            V prev = get(obj);
            if (accumulatorFunction == null) {
                throw new NullPointerException("Cannot invoke \"java.util.function.BinaryOperator.apply(Object, Object)\" "
                        + "because \"accumulatorFunction\" is null");
            }
            V next = accumulatorFunction.apply(prev, x);
            if (compareAndSet(obj, prev, next)) {
                return next;
            }
        }
    }
}
