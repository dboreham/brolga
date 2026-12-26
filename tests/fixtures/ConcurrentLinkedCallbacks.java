import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

/**
 * ConcurrentLinkedQueue and ConcurrentLinkedDeque when the code they call changes them or
 * throws: an element's equals and toString, the functions given to removeIf and forEach, and the
 * collection given to a bulk method. Each case prints what the call returned or threw and the
 * collection afterwards, with its size, which is whole in every one.
 *
 * <p>The collections are weakly consistent, so a call may or may not see what was added behind
 * it while it ran. No case here depends on that: what a callback adds is either never equal to
 * what is looked for, or lies where the call has already been.
 */
public class ConcurrentLinkedCallbacks {
    static Collection<Object> now;
    /** What the next callback does, once. */
    static Runnable during;
    /** What every callback does, each time it is called. */
    static Runnable always;
    static int calls;
    static final int LIMIT = 100;

    /** Counts a step of a walk, which fails once it has taken more than any case here needs. */
    static void count() {
        if (++calls > LIMIT) {
            throw new AssertionError("a callback was called more than " + LIMIT + " times");
        }
    }

    static void callback() {
        count();
        Runnable once = during;
        during = null;
        if (once != null) {
            once.run();
        }
        if (always != null) {
            always.run();
        }
    }

    static final class Key {
        final int id;

        Key(int id) {
            this.id = id;
        }

        @Override
        public boolean equals(Object o) {
            callback();
            return o instanceof Key k && k.id == id;
        }

        @Override
        public int hashCode() {
            return id;
        }

        @Override
        public String toString() {
            return "K" + id;
        }
    }

    /** An element whose toString runs the callback. */
    static final class Loud {
        final int id;

        Loud(int id) {
            this.id = id;
        }

        @Override
        public String toString() {
            callback();
            return "L" + id;
        }
    }

    static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1;
    }

    static void fail() {
        throw new Refusal();
    }

    /** The elements, read with no callback. */
    static String content() {
        StringBuilder sb = new StringBuilder("[");
        for (Object e : now.toArray()) {
            sb.append(sb.length() > 1 ? ", " : "").append(e instanceof Loud l ? "L" + l.id : e);
        }
        return sb.append("] ").append(now.size()).toString();
    }

    static void show(String label, Supplier<Object> step) {
        calls = 0;
        String outcome;
        try {
            outcome = String.valueOf(step.get());
        } catch (RuntimeException e) {
            outcome = e.getClass().getName();
        }
        during = null;
        always = null;
        System.out.println("  " + label + ": " + outcome + " " + content());
    }

    /** Runs the step for its effect on the collection; what it returns is not printed. */
    static void act(String label, Runnable step) {
        show(label, () -> {
            step.run();
            return "done";
        });
    }

    static Key key(int id) {
        return new Key(id);
    }

    static void fill(int count) {
        now.clear();
        for (int i = 0; i < count; i++) {
            now.add(new Key(i));
        }
    }

    static boolean drop(int id) {
        Runnable keptOnce = during;
        Runnable keptAlways = always;
        during = null;
        always = null;
        int before = calls;
        calls = 0;
        boolean removed = now.removeIf(e -> {
            count();
            return e instanceof Key k && k.id == id;
        });
        calls = before;
        during = keptOnce;
        always = keptAlways;
        return removed;
    }

    /** Removes the first element, if there is one, comparing nothing. */
    static void dropFirst() {
        Iterator<Object> it = now.iterator();
        if (it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** A collection that runs the callback when it is asked whether it holds an element. */
    static Collection<Object> asking(int... ids) {
        List<Integer> held = new ArrayList<>();
        for (int id : ids) {
            held.add(id);
        }
        return new AbstractCollection<Object>() {
            @Override
            public Iterator<Object> iterator() {
                throw new AssertionError("only contains is asked");
            }

            @Override
            public int size() {
                return held.size();
            }

            @Override
            public boolean contains(Object o) {
                callback();
                return o instanceof Key k && held.contains(k.id);
            }
        };
    }

    /** A collection whose iterator runs the callback before it gives each element. */
    static Collection<Object> giving(int... ids) {
        return new AbstractCollection<Object>() {
            @Override
            public Iterator<Object> iterator() {
                return new Iterator<Object>() {
                    int i;

                    @Override
                    public boolean hasNext() {
                        return i < ids.length;
                    }

                    @Override
                    public Object next() {
                        callback();
                        return new Key(ids[i++]);
                    }
                };
            }

            @Override
            public int size() {
                return ids.length;
            }
        };
    }

    static void cases(String name, Collection<Object> c) {
        System.out.println(name);
        now = c;

        fill(4);
        during = () -> drop(0);
        show("contains while equals removes the element compared", () -> c.contains(key(3)));
        fill(4);
        during = () -> drop(1);
        show("contains while equals removes the next element", () -> c.contains(key(3)));
        fill(4);
        during = () -> {
            drop(0);
            drop(1);
            drop(2);
        };
        show("contains while equals removes all before the one sought", () -> c.contains(key(3)));
        fill(4);
        during = c::clear;
        show("contains while equals clears", () -> c.contains(key(9)));
        fill(4);
        during = () -> c.add(key(7));
        show("contains while equals adds another", () -> c.contains(key(9)));
        fill(4);
        during = ConcurrentLinkedCallbacks::fail;
        show("contains while equals throws", () -> c.contains(key(3)));
        fill(6);
        always = ConcurrentLinkedCallbacks::dropFirst;
        show("contains while every equals removes the first element", () -> c.contains(key(9)));

        fill(4);
        during = () -> drop(0);
        show("remove while equals removes the element compared", () -> c.remove(key(3)));
        fill(4);
        during = () -> drop(1);
        show("remove while equals removes the next element", () -> c.remove(key(3)));
        fill(4);
        during = () -> drop(0);
        show("remove while equals removes the element that matches", () -> c.remove(key(0)));
        fill(2);
        c.add(key(0));
        during = ConcurrentLinkedCallbacks::dropFirst;
        show("remove while equals removes the first of two that match", () -> c.remove(key(0)));
        fill(4);
        during = c::clear;
        show("remove while equals clears", () -> c.remove(key(3)));
        fill(4);
        during = () -> c.add(key(7));
        show("remove while equals adds another", () -> c.remove(key(2)));
        fill(4);
        during = ConcurrentLinkedCallbacks::fail;
        show("remove while equals throws", () -> c.remove(key(3)));
        fill(2);
        c.add(key(0));
        during = () -> drop(1);
        act("remove while equals removes another, with two equal elements", () -> c.remove(key(0)));
        fill(4);
        during = () -> {
            c.clear();
            c.add(key(8));
        };
        show("remove while equals replaces everything", () -> c.remove(key(3)));

        fill(5);
        during = () -> drop(0);
        act("removeIf while the predicate removes the element tested", () -> c.removeIf(e -> {
            callback();
            return ((Key) e).id == 0 || ((Key) e).id == 3;
        }));
        fill(5);
        during = () -> drop(1);
        show("removeIf while the predicate removes the next element", () -> c.removeIf(e -> {
            callback();
            return ((Key) e).id == 0 || ((Key) e).id == 3;
        }));
        fill(5);
        during = () -> drop(0);
        show("removeIf while the predicate removes the element tested, and keeps", () -> c.removeIf(e -> {
            callback();
            return false;
        }));
        fill(5);
        during = () -> c.add(key(50));
        show("removeIf while the predicate adds another", () -> c.removeIf(e -> {
            callback();
            return ((Key) e).id < 3;
        }));
        fill(5);
        during = c::clear;
        act("removeIf while the predicate clears", () -> c.removeIf(e -> {
            callback();
            return true;
        }));
        fill(5);
        show("removeIf while the predicate throws at the third", () -> c.removeIf(e -> {
            count();
            if (((Key) e).id == 2) {
                fail();
            }
            return true;
        }));
        fill(6);
        always = ConcurrentLinkedCallbacks::dropFirst;
        show("removeIf while every test removes the first element", () -> c.removeIf(e -> {
            callback();
            return false;
        }));

        fill(5);
        during = () -> drop(2);
        show("removeAll while contains removes another", () -> c.removeAll(asking(0, 2, 4)));
        fill(5);
        during = c::clear;
        act("removeAll while contains clears", () -> c.removeAll(asking(0, 2, 4)));
        fill(5);
        during = ConcurrentLinkedCallbacks::fail;
        show("removeAll while contains throws", () -> c.removeAll(asking(0, 2, 4)));
        fill(5);
        during = () -> drop(1);
        show("retainAll while contains removes another", () -> c.retainAll(asking(0, 2, 4)));
        fill(5);
        during = () -> c.add(key(4));
        show("retainAll while contains adds one to keep", () -> c.retainAll(asking(0, 2, 4)));
        fill(5);
        during = ConcurrentLinkedCallbacks::fail;
        show("retainAll while contains throws", () -> c.retainAll(asking(0, 2, 4)));

        List<Object> seen = new ArrayList<>();
        fill(5);
        during = () -> drop(0);
        act("forEach while the action removes the element given", () -> c.forEach(e -> {
            callback();
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();
        fill(5);
        during = () -> {
            drop(1);
            drop(2);
        };
        act("forEach while the action removes the next two", () -> c.forEach(e -> {
            callback();
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();
        fill(5);
        during = () -> {
            drop(0);
            drop(1);
            drop(4);
        };
        act("forEach while the action removes around the element given", () -> c.forEach(e -> {
            callback();
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();
        fill(5);
        during = c::clear;
        act("forEach while the action clears", () -> c.forEach(e -> {
            callback();
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();
        fill(5);
        act("forEach while the action throws at the third", () -> c.forEach(e -> {
            count();
            if (((Key) e).id == 2) {
                fail();
            }
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();
        fill(5);
        act("forEach while each action removes the element given", () -> c.forEach(e -> {
            callback();
            c.remove(e);
            seen.add(e);
        }));
        System.out.println("  saw " + seen);
        seen.clear();

        fill(2);
        during = () -> c.add(key(7));
        show("addAll while the collection adds", () -> c.addAll(giving(4, 5)));
        fill(2);
        during = c::clear;
        show("addAll while the collection clears", () -> c.addAll(giving(4, 5)));
        fill(2);
        always = () -> {
            if (calls == 2) {
                fail();
            }
        };
        show("addAll while the collection throws at its second", () -> c.addAll(giving(4, 5, 6)));
        fill(2);
        during = () -> c.addAll(giving(8, 9));
        show("addAll while the collection adds a collection", () -> c.addAll(giving(4, 5)));

        c.clear();
        for (int i = 0; i < 4; i++) {
            c.add(new Loud(i));
        }
        during = () -> c.removeIf(e -> ((Loud) e).id == 0);
        act("toString while an element removes itself", c::toString);
        during = ConcurrentLinkedCallbacks::fail;
        show("toString while an element throws", c::toString);
        during = c::clear;
        act("toString while an element clears", c::toString);

        fill(5);
        show("an iterator while its loop removes what it gives", () -> {
            List<Object> given = new ArrayList<>();
            for (Object e : c) {
                count();
                c.remove(e);
                given.add(e);
            }
            calls = 0;
            return given;
        });
        fill(5);
        show("an iterator's remove after the loop removed the element", () -> {
            Iterator<Object> it = c.iterator();
            Object first = it.next();
            drop(0);
            it.remove();
            return first + " " + it.next();
        });
        fill(5);
        show("an iterator when the element it stands on and the rest go", () -> {
            Iterator<Object> it = c.iterator();
            it.next();
            drop(1);
            drop(2);
            drop(3);
            List<Object> rest = new ArrayList<>();
            it.forEachRemaining(e -> {
                count();
                rest.add(e);
            });
            return rest.contains(c.toArray()[1]);
        });
    }

    /** What only a deque has: searches from the end, and elements added in front. */
    static void ends(Deque<Object> d) {
        System.out.println("ConcurrentLinkedDeque from both ends");
        now = d;

        fill(5);
        during = () -> drop(4);
        show("removeLastOccurrence while equals removes the element compared",
                () -> d.removeLastOccurrence(key(1)));
        fill(5);
        during = () -> drop(3);
        show("removeLastOccurrence while equals removes the one before",
                () -> d.removeLastOccurrence(key(1)));
        fill(5);
        during = () -> {
            drop(4);
            drop(3);
            drop(0);
        };
        show("removeLastOccurrence while equals removes on both sides",
                () -> d.removeLastOccurrence(key(1)));
        fill(5);
        during = d::clear;
        show("removeLastOccurrence while equals clears", () -> d.removeLastOccurrence(key(1)));
        fill(5);
        always = () -> {
            if (calls == 4) {
                drop(1);
            }
        };
        show("removeLastOccurrence while equals removes the element that matches",
                () -> d.removeLastOccurrence(key(1)));
        fill(3);
        d.addFirst(key(2));
        always = () -> {
            if (calls == 1) {
                d.pollLast();
            }
        };
        show("removeLastOccurrence while equals removes the last of two that match",
                () -> d.removeLastOccurrence(key(2)));
        fill(5);
        during = ConcurrentLinkedCallbacks::fail;
        show("removeLastOccurrence while equals throws", () -> d.removeLastOccurrence(key(1)));
        fill(5);
        during = () -> drop(0);
        show("removeFirstOccurrence while equals removes the element compared",
                () -> d.removeFirstOccurrence(key(3)));

        fill(5);
        always = () -> d.addFirst(key(40 + calls));
        show("removeFirstOccurrence while every equals adds in front", () -> d.removeFirstOccurrence(key(4)));
        fill(5);
        always = () -> d.addLast(key(40 + calls));
        show("removeLastOccurrence while every equals adds at the end", () -> d.removeLastOccurrence(key(0)));
        fill(5);
        always = () -> d.addFirst(key(40 + calls));
        show("contains while every equals adds in front", () -> d.contains(key(9)));
        fill(5);
        always = () -> d.addFirst(key(40 + calls));
        show("removeIf while every test adds in front", () -> d.removeIf(e -> {
            callback();
            return ((Key) e).id % 2 == 1;
        }));
        fill(5);
        always = d::pollLast;
        show("removeIf while every test removes the last element", () -> d.removeIf(e -> {
            callback();
            return false;
        }));
        fill(5);
        List<Object> seen = new ArrayList<>();
        always = () -> d.addFirst(key(40 + calls));
        act("forEach while every action adds in front", () -> d.forEach(e -> {
            callback();
            seen.add(e);
        }));
        System.out.println("  saw " + seen);

        fill(5);
        show("a descending iterator while its loop removes what it gives", () -> {
            List<Object> given = new ArrayList<>();
            for (Iterator<Object> it = d.descendingIterator(); it.hasNext();) {
                Object e = it.next();
                count();
                d.removeLastOccurrence(e);
                given.add(e);
            }
            calls = 0;
            return given;
        });
        fill(5);
        show("a descending iterator while elements are added at the end", () -> {
            List<Object> given = new ArrayList<>();
            for (Iterator<Object> it = d.descendingIterator(); it.hasNext();) {
                count();
                given.add(it.next());
                d.addLast(key(40 + given.size()));
            }
            return given;
        });
        fill(5);
        during = () -> drop(3);
        show("a reversed view's remove while equals removes the next element",
                () -> d.reversed().remove(key(1)));
        fill(5);
        during = d::clear;
        show("a reversed view's contains while equals clears", () -> d.reversed().contains(key(1)));
    }

    /** Runs its action the first time its text is asked for. */
    static Object actor(Runnable action) {
        return new Object() {
            boolean done;

            @Override
            public String toString() {
                if (!done) {
                    done = true;
                    action.run();
                }
                return "actor";
            }
        };
    }

    /**
     * The walk of toString goes on from where it stands, not from what it saw ahead. The element
     * that acts is never the first one, where OpenJDK differs.
     */
    static void textsOfAChangingCollection(String name, java.util.Collection<Object> c) {
        Object[] actor = new Object[1];
        actor[0] = actor(() -> c.remove("next"));
        c.add("first");
        c.add(actor[0]);
        c.add("next");
        c.add("last");
        System.out.println(name + " toString while the next element is removed: " + c);
        c.clear();
        actor[0] = actor(() -> {
            c.remove(actor[0]);
            c.remove("next");
        });
        c.add("first");
        c.add(actor[0]);
        c.add("next");
        c.add("last");
        System.out.println(name + " toString while it and the next are removed: " + c);
    }

    public static void main(String[] args) {
        textsOfAChangingCollection("queue", new ConcurrentLinkedQueue<>());
        textsOfAChangingCollection("deque", new ConcurrentLinkedDeque<>());
        cases("ConcurrentLinkedQueue", new ConcurrentLinkedQueue<>());
        cases("ConcurrentLinkedDeque", new ConcurrentLinkedDeque<>());
        ends(new ConcurrentLinkedDeque<>());
    }
}
