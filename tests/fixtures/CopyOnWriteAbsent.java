import java.util.AbstractCollection;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

/**
 * addAllAbsent: the calls it makes on its collection and on the elements, in order, and the list
 * after a change made while it works. Each case prints what the call returned or threw, the list
 * and the calls.
 */
public class CopyOnWriteAbsent {
    static CopyOnWriteArrayList<Object> list;
    static final StringBuilder calls = new StringBuilder();
    /** What each equals of a Key does, given its number within the case. */
    static java.util.function.IntConsumer during;
    static int asked;
    static boolean logging;

    record Key(String name, int id) {
        @Override
        public boolean equals(Object o) {
            if (logging) {
                calls.append(' ').append(name).append('=').append(o);
                if (during != null) {
                    during.accept(++asked);
                }
            }
            return o instanceof Key k && k.id == id;
        }

        @Override
        public int hashCode() {
            calls.append(" hashCode");
            return id;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Equal to whatever it is asked about, though nothing is equal to it. */
    static final class Any {
        @Override
        public boolean equals(Object o) {
            calls.append(" any=").append(o);
            return true;
        }

        @Override
        public String toString() {
            return "any";
        }
    }

    static Key key(String name, int id) {
        return new Key(name, id);
    }

    /** A collection that logs its methods, claims a size and hands out an array of its own. */
    static class Source extends AbstractCollection<Object> {
        final Object[] elements;
        final int claimed;

        Source(int claimed, Object... elements) {
            this.claimed = claimed;
            this.elements = elements;
        }

        @Override
        public Iterator<Object> iterator() {
            calls.append(" iterator");
            return Arrays.asList(elements).iterator();
        }

        @Override
        public int size() {
            calls.append(" size");
            return claimed;
        }

        @Override
        public boolean isEmpty() {
            calls.append(" isEmpty");
            return claimed == 0;
        }

        @Override
        public boolean contains(Object o) {
            calls.append(" contains");
            return false;
        }

        @Override
        public Object[] toArray() {
            calls.append(" toArray");
            return elements;
        }
    }

    static void fresh(Object... elements) {
        list = new CopyOnWriteArrayList<>(elements);
        calls.setLength(0);
        during = null;
        asked = 0;
    }

    static void abc() {
        fresh(key("a", 1), key("b", 2), key("c", 3));
    }

    static void run(String label, Supplier<Object> step) {
        logging = true;
        String outcome;
        try {
            outcome = String.valueOf(step.get());
        } catch (RuntimeException e) {
            outcome = e.getClass().getName();
        }
        logging = false;
        during = null;
        System.out.println(label + ": " + outcome + " " + list + " |" + calls);
        calls.setLength(0);
    }

    static void show(String label, Collection<?> source) {
        run(label, () -> list.addAllAbsent(source));
    }

    /** Three elements of which the second is in the list. */
    static List<Object> three() {
        return List.of(key("x", 9), key("b2", 2), key("y", 8));
    }

    public static void main(String[] args) {
        sources();
        collections();
        comparisons();
        changes();
        threads();
        earlier();
        sets();
    }

    static void sources() {
        System.out.println("== sources");
        fresh();
        show("null into an empty list", null);
        abc();
        show("nulls and repeats", Arrays.asList(null, key("x", 9), key("b2", 2), null, key("x2", 9)));
        fresh(null, key("a", 1));
        show("null in the list", Arrays.asList(key("p", 1), null, key("q", 5)));
        fresh(key("a", 1), key("a2", 1), null);
        show("itself, holding equal elements", list);
        abc();
        show("a sublist of itself", list.subList(1, 3));
        abc();
        show("itself reversed", list.reversed());
        abc();
        List<Object> stale = list.subList(1, 3);
        list.add(key("d", 4));
        show("a sublist the list has left behind", stale);
    }

    static void collections() {
        System.out.println("== collections");
        abc();
        show("its own", new Source(2, key("x", 9), key("a2", 1)));
        for (int claimed : new int[] {0, 1, 5, -1, Integer.MAX_VALUE}) {
            abc();
            show("claiming " + claimed, new Source(claimed, key("x", 9), key("y", 8)));
        }
        abc();
        Object[] kept = {key("x", 9), key("a2", 1), key("x2", 9), key("y", 8)};
        show("keeping its array", new Source(4, kept));
        System.out.println("that array: " + Arrays.toString(kept));
        fresh();
        show("an array of strings", new Source(1, (Object[]) new String[] {"s"}));
        run("then another type", () -> list.add(1));
        abc();
        show("no array", new Source(0, (Object[]) null));
    }

    static void comparisons() {
        System.out.println("== comparisons");
        abc();
        show("new and repeated", List.of(key("x", 9), key("y", 8), key("x2", 9), key("y2", 8)));
        fresh(key("a", 1), key("a2", 1));
        show("the first equal one ends a search", List.of(key("p", 1)));
        abc();
        show("the very element", List.of(list.get(0)));
        fresh();
        show("the one from the collection asks", List.of(key("u", 1), new Any()));
    }

    static void changes() {
        System.out.println("== changes");
        for (int at : new int[] {4, 8}) {
            abc();
            during = n -> {
                if (n == at) {
                    throw new IllegalStateException();
                }
            };
            show("throws at call " + at, three());
        }
        abc();
        during = n -> {
            if (n == 4) {
                list.add("mine");
                throw new IllegalStateException();
            }
        };
        show("adds, then throws", three());
        change("removes", () -> list.remove(1));
        change("sets", () -> list.set(0, "mine"));
        change("adds in front", () -> list.addFirst("mine"));
        change("adds all absent", () -> list.addAllAbsent(List.of("mine")));
    }

    /** An equals that makes one change, with something to append and with nothing. */
    static void change(String label, Runnable change) {
        for (List<Object> source : List.of(three(), List.<Object>of(key("c2", 3)))) {
            abc();
            during = n -> {
                if (n == 1) {
                    logging = false;
                    change.run();
                    logging = true;
                }
            };
            show("equals " + label + " " + source, source);
        }
    }

    static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void letRun() {
        for (int i = 0; i < 50; i++) {
            Thread.yield();
        }
    }

    static void threads() {
        System.out.println("== threads");
        other("remove", () -> list.remove(1));
        other("set", () -> list.set(0, "other"));
        other("clear", () -> list.clear());

        for (List<Object> source : List.of(List.<Object>of(), List.<Object>of(key("c2", 3)))) {
            abc();
            CountDownLatch inside = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = new Thread(() -> list.removeIf(e -> {
                inside.countDown();
                await(release);
                return false;
            }));
            holder.start();
            await(inside);
            boolean[] returned = {false};
            Thread caller = new Thread(() -> {
                list.addAllAbsent(source);
                returned[0] = true;
            });
            caller.start();
            if (source.isEmpty()) {
                join(caller);
            } else {
                letRun();
            }
            System.out.println("while another thread changes the list, " + source + " returns: " + returned[0]);
            release.countDown();
            join(holder);
            join(caller);
        }

        abc();
        show("toArray waits for another thread's add", new Source(1, key("x", 9)) {
            @Override
            public Object[] toArray() {
                Thread other = new Thread(() -> list.add("other"));
                other.start();
                join(other);
                return super.toArray();
            }
        });
    }

    /** Another thread, let go by the first equals, asks for a change. */
    static void other(String label, Runnable change) {
        for (List<Object> source : List.of(three(), List.<Object>of(key("c2", 3)))) {
            abc();
            CountDownLatch go = new CountDownLatch(1);
            CountDownLatch going = new CountDownLatch(1);
            Thread other = new Thread(() -> {
                await(go);
                going.countDown();
                change.run();
            });
            other.start();
            during = n -> {
                if (n == 1) {
                    go.countDown();
                    await(going);
                    letRun();
                }
            };
            run("another thread's " + label + " " + source, () -> {
                int added = list.addAllAbsent(source);
                join(other);
                return added;
            });
        }
    }

    static <T> T call(Supplier<T> step) {
        return step.get();
    }

    static void earlier() {
        System.out.println("== made before the call");
        for (List<Object> source : List.of(List.<Object>of(), List.<Object>of(key("c2", 3)), List.<Object>of(key("x", 9)))) {
            abc();
            Iterator<Object> iterator = list.iterator();
            List<Object> sub = list.subList(0, 2);
            List<Object> reversed = list.reversed();
            int added = list.addAllAbsent(source);
            StringBuilder seen = new StringBuilder();
            iterator.forEachRemaining(seen::append);
            String part;
            try {
                part = call(sub::toString);
            } catch (RuntimeException e) {
                part = e.getClass().getName();
            }
            System.out.println(source + ": " + added + " iterator " + seen + " sublist " + part + " reversed " + reversed);
        }
    }

    static void sets() {
        System.out.println("== set");
        var set = new CopyOnWriteArraySet<Object>(List.of(key("a", 1), key("b", 2)));
        calls.setLength(0);
        list = new CopyOnWriteArrayList<>();
        run("addAll asks only toArray", () -> set.addAll(new Source(0, key("x", 9))) + " " + set);
    }
}
