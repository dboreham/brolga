package java.util.stream;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.TemplateCollections;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/** The gatherers the JDK provides. */
public final class Gatherers {
    private Gatherers() {
    }

    public static <TR> Gatherer<TR, ?, List<TR>> windowFixed(int windowSize) {
        requireWindowSize(windowSize);
        return Gatherer.ofSequential(
                () -> new Window<TR>(windowSize),
                Gatherer.Integrator.<Window<TR>, TR, List<TR>>ofGreedy((window, element, downstream) -> {
                    if (!window.add(element)) {
                        return true;
                    }
                    return downstream.push(window.takeAll());
                }),
                (window, downstream) -> {
                    if (window.count > 0) {
                        downstream.push(window.takeAll());
                    }
                });
    }

    public static <TR> Gatherer<TR, ?, List<TR>> windowSliding(int windowSize) {
        requireWindowSize(windowSize);
        return Gatherer.ofSequential(
                () -> new Window<TR>(windowSize),
                Gatherer.Integrator.<Window<TR>, TR, List<TR>>ofGreedy((window, element, downstream) -> {
                    if (!window.add(element)) {
                        return true;
                    }
                    return downstream.push(window.slide());
                }),
                (window, downstream) -> {
                    // A stream shorter than the window gives one window of all its elements.
                    if (!window.slid && window.count > 0) {
                        downstream.push(window.takeAll());
                    }
                });
    }

    public static <T, R> Gatherer<T, ?, R> fold(Supplier<R> initial, BiFunction<? super R, ? super T, ? extends R> folder) {
        Objects.requireNonNull(initial, "'initial' must not be null");
        Objects.requireNonNull(folder, "'folder' must not be null");
        return Gatherer.ofSequential(
                () -> new Accumulator<T, R>(initial.get(), folder),
                Gatherer.Integrator.<Accumulator<T, R>, T, R>ofGreedy((accumulator, element, downstream) -> {
                    accumulator.update(element);
                    return true;
                }),
                Accumulator::emit);
    }

    public static <T, R> Gatherer<T, ?, R> scan(Supplier<R> initial, BiFunction<? super R, ? super T, ? extends R> scanner) {
        Objects.requireNonNull(initial, "'initial' must not be null");
        Objects.requireNonNull(scanner, "'scanner' must not be null");
        return Gatherer.ofSequential(
                () -> new Accumulator<T, R>(initial.get(), scanner),
                Gatherer.Integrator.<Accumulator<T, R>, T, R>ofGreedy((accumulator, element, downstream) -> {
                    accumulator.update(element);
                    return accumulator.emit(downstream);
                }));
    }

    /**
     * Runs {@code mapper} on a virtual thread per element and pushes the results in the order of
     * the elements, holding at most {@code maxConcurrency} of them.
     */
    public static <T, R> Gatherer<T, ?, R> mapConcurrent(int maxConcurrency, Function<? super T, ? extends R> mapper) {
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("'maxConcurrency' must be greater than 0");
        }
        Objects.requireNonNull(mapper, "'mapper' must not be null");
        return Gatherer.ofSequential(
                () -> new ConcurrentCalls<R>(),
                Gatherer.Integrator.<ConcurrentCalls<R>, T, R>ofGreedy((calls, element, downstream) -> {
                    if (downstream.isRejecting()) {
                        return false;
                    }
                    calls.start(() -> mapper.apply(element));
                    return calls.push(maxConcurrency - 1, downstream);
                }),
                (calls, downstream) -> {
                    if (downstream.isRejecting()) {
                        calls.cancel();
                    } else {
                        calls.push(0, downstream);
                    }
                });
    }

    private static void requireWindowSize(int windowSize) {
        if (windowSize < 1) {
            throw new IllegalArgumentException("'windowSize' must be greater than zero");
        }
    }

    /** A value that fold and scan replace with what their function makes of it and an element. */
    private static final class Accumulator<T, R> {
        private final BiFunction<? super R, ? super T, ? extends R> function;
        private R value;

        Accumulator(R start, BiFunction<? super R, ? super T, ? extends R> function) {
            this.value = start;
            this.function = function;
        }

        /** The value stays as it is if the function throws. */
        void update(T element) {
            value = function.apply(value, element);
        }

        /** Returns what the downstream answers. */
        boolean emit(Gatherer.Downstream<? super R> downstream) {
            return downstream.push(value);
        }
    }

    /** The elements of the window being filled. The array grows as they come. */
    private static final class Window<E> {
        private final int size;
        private Object[] items;
        int count;
        boolean slid;

        Window(int size) {
            this.size = size;
            this.items = new Object[Math.min(size, 16)];
        }

        /** Whether this element filled the window. */
        boolean add(E element) {
            if (count == items.length) {
                items = Arrays.copyOf(items, (int) Math.min(2L * count, size));
            }
            items[count++] = element;
            return count == size;
        }

        /** The window as an unmodifiable list, leaving this one empty. */
        List<E> takeAll() {
            Object[] out = count == items.length ? items : Arrays.copyOf(items, count);
            items = new Object[items.length];
            count = 0;
            return new TemplateCollections.ListAllowingNulls<>(out);
        }

        /** The window as an unmodifiable list, then drops the oldest element. */
        List<E> slide() {
            Object[] out = Arrays.copyOf(items, count);
            System.arraycopy(items, 1, items, 0, count - 1);
            items[--count] = null;
            slid = true;
            return new TemplateCollections.ListAllowingNulls<>(out);
        }
    }
}
