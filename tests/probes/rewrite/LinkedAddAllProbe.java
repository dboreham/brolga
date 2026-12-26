import java.util.*;
import java.util.concurrent.*;

/** ConcurrentLinkedQueue and Deque: addAll and toString with collections and elements that act. */
public class LinkedAddAllProbe {
    static final List<String> LOG = new ArrayList<>();

    static class Source extends AbstractCollection<Object> {
        final Object[] items;
        int throwAt = -1;
        java.util.function.IntConsumer onNext = i -> { };

        Source(Object... items) {
            this.items = items;
        }

        public Iterator<Object> iterator() {
            LOG.add("iterator");
            return new Iterator<>() {
                int i;

                public boolean hasNext() {
                    LOG.add("hasNext");
                    return i < items.length;
                }

                public Object next() {
                    LOG.add("next");
                    if (i == throwAt) {
                        throw new IllegalStateException("next");
                    }
                    onNext.accept(i);
                    return items[i++];
                }
            };
        }

        public int size() {
            LOG.add("size");
            return items.length;
        }

        public boolean isEmpty() {
            LOG.add("isEmpty");
            return items.length == 0;
        }

        public Object[] toArray() {
            LOG.add("toArray");
            return items.clone();
        }
    }

    static void t(String label, java.util.function.Supplier<Object> s) {
        LOG.clear();
        String r;
        try {
            r = "" + s.get();
        } catch (Throwable x) {
            r = "threw " + x.getClass().getSimpleName();
        }
        System.out.println("  " + label + ": " + r + (LOG.isEmpty() ? "" : " " + LOG));
    }

    static Object elem(String name, Runnable action) {
        return new Object() {
            boolean done;

            public String toString() {
                if (!done) {
                    done = true;
                    action.run();
                }
                return name;
            }
        };
    }

    public static void main(String[] args) {
        for (boolean deque : new boolean[] {false, true}) {
            java.util.function.Supplier<Queue<Object>> make =
                    () -> deque ? new ConcurrentLinkedDeque<>() : new ConcurrentLinkedQueue<>();
            System.out.println(deque ? "deque" : "queue");
            Queue<Object> q = make.get();
            t("empty toString", q::toString);
            t("add nothing", () -> q.addAll(new Source()) + " " + q);
            t("add two", () -> q.addAll(new Source(1, 2)) + " " + q);
            t("null", () -> q.addAll(new Source(3, null, 4)));
            t("after null", q::toString);
            Source half = new Source(5, 6, 7);
            half.throwAt = 2;
            t("throws", () -> q.addAll(half));
            t("after throw", q::toString);
            t("this", () -> q.addAll(q));
            t("null arg", () -> q.addAll(null));
            Source busy = new Source(8, 9);
            busy.onNext = i -> q.add("during" + i + " size " + q.size());
            t("adds meanwhile", () -> q.addAll(busy) + " " + q);

            for (String what : new String[] {"removes first", "removes next", "removes itself", "clears", "adds",
                    "removes itself and next", "clears and adds"}) {
                Queue<Object> r = make.get();
                Object[] next = new Object[1];
                Object[] self = new Object[1];
                Object first = "first";
                self[0] = elem("actor", () -> {
                    switch (what) {
                        case "removes first" -> r.remove(first);
                        case "removes next" -> r.remove(next[0]);
                        case "removes itself" -> r.remove(self[0]);
                        case "clears" -> r.clear();
                        case "adds" -> r.add("added");
                        case "removes itself and next" -> {
                            r.remove(self[0]);
                            r.remove(next[0]);
                        }
                        default -> {
                            r.clear();
                            r.add("new");
                        }
                    }
                });
                next[0] = "next";
                r.add(first);
                r.add(self[0]);
                r.add(next[0]);
                r.add("last");
                t(what, () -> r.toString() + " then " + r);
            }
            Queue<Object> only = make.get();
            only.add(elem("actor", () -> only.add("added")));
            t("only element adds", only::toString);
            Queue<Object> itself = make.get();
            itself.add(1);
            itself.add(itself);
            t("contains itself", itself::toString);
        }
    }
}
