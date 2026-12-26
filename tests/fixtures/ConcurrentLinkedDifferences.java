import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Where this library's ConcurrentLinkedQueue and ConcurrentLinkedDeque differ from OpenJDK 25 on
 * purpose.
 *
 * <p>A subclass overrides every public method the class declares and counts the calls that
 * arrive while another one is running. Here no declared method calls another, so no call is
 * listed and the line counts none. OpenJDK 25 lists 16 of the 53: the queue's add (1 call), and
 * the deque's add, offer, peek, poll, isEmpty, remove(Object), push, getFirst, getLast,
 * removeFirst and removeLast (1 each) and clear, element, remove and pop (2 each). Its
 * documentation states none of them.
 *
 * <p>A spliterator's split is a strict prefix, as Spliterator documents for an ordered one: at
 * least one element stays behind, so a single remaining element is never split off. OpenJDK 25
 * prints true for the queue and false for the deque: a deque made from a collection of one
 * element hands that element to the split and keeps none.
 */
public class ConcurrentLinkedDifferences {
    static int inside;
    static int nested;

    static int steps;

    /** Counts a step of a walk, which fails once it has taken more than any here needs. */
    static void step() {
        if (++steps > 100) {
            throw new AssertionError("a walk took more than 100 steps");
        }
    }

    static void enter() {
        if (inside++ > 0) {
            nested++;
        }
    }

    static int calls;
    static int callers;

    static void count(String method, Runnable call) {
        nested = 0;
        steps = 0;
        call.run();
        calls++;
        if (nested != 0) {
            callers++;
            System.out.println(method + " called " + nested);
        }
    }

    static final class Queue extends ConcurrentLinkedQueue<Object> {
        private static final long serialVersionUID = 1;

        @Override
        public boolean add(Object e) {
            enter();
            try {
                return super.add(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean offer(Object e) {
            enter();
            try {
                return super.offer(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Object poll() {
            enter();
            try {
                return super.poll();
            } finally {
                inside--;
            }
        }

        @Override
        public Object peek() {
            enter();
            try {
                return super.peek();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean isEmpty() {
            enter();
            try {
                return super.isEmpty();
            } finally {
                inside--;
            }
        }

        @Override
        public int size() {
            enter();
            try {
                return super.size();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean contains(Object o) {
            enter();
            try {
                return super.contains(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean remove(Object o) {
            enter();
            try {
                return super.remove(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean addAll(Collection<? extends Object> c) {
            enter();
            try {
                return super.addAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public String toString() {
            enter();
            try {
                return super.toString();
            } finally {
                inside--;
            }
        }

        @Override
        public Object[] toArray() {
            enter();
            try {
                return super.toArray();
            } finally {
                inside--;
            }
        }

        @Override
        public Iterator<Object> iterator() {
            enter();
            try {
                return super.iterator();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeIf(Predicate<? super Object> f) {
            enter();
            try {
                return super.removeIf(f);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            enter();
            try {
                return super.removeAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            enter();
            try {
                return super.retainAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public void clear() {
            enter();
            try {
                super.clear();
            } finally {
                inside--;
            }
        }

        @Override
        public void forEach(Consumer<? super Object> a) {
            enter();
            try {
                super.forEach(a);
            } finally {
                inside--;
            }
        }
    }

    static final class Deque extends ConcurrentLinkedDeque<Object> {
        private static final long serialVersionUID = 1;

        @Override
        public boolean add(Object e) {
            enter();
            try {
                return super.add(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean offer(Object e) {
            enter();
            try {
                return super.offer(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Object poll() {
            enter();
            try {
                return super.poll();
            } finally {
                inside--;
            }
        }

        @Override
        public Object peek() {
            enter();
            try {
                return super.peek();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean isEmpty() {
            enter();
            try {
                return super.isEmpty();
            } finally {
                inside--;
            }
        }

        @Override
        public int size() {
            enter();
            try {
                return super.size();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean contains(Object o) {
            enter();
            try {
                return super.contains(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean remove(Object o) {
            enter();
            try {
                return super.remove(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean addAll(Collection<? extends Object> c) {
            enter();
            try {
                return super.addAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public String toString() {
            enter();
            try {
                return super.toString();
            } finally {
                inside--;
            }
        }

        @Override
        public Object[] toArray() {
            enter();
            try {
                return super.toArray();
            } finally {
                inside--;
            }
        }

        @Override
        public Iterator<Object> iterator() {
            enter();
            try {
                return super.iterator();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeIf(Predicate<? super Object> f) {
            enter();
            try {
                return super.removeIf(f);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            enter();
            try {
                return super.removeAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            enter();
            try {
                return super.retainAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public void clear() {
            enter();
            try {
                super.clear();
            } finally {
                inside--;
            }
        }

        @Override
        public void forEach(Consumer<? super Object> a) {
            enter();
            try {
                super.forEach(a);
            } finally {
                inside--;
            }
        }

        @Override
        public void addFirst(Object e) {
            enter();
            try {
                super.addFirst(e);
            } finally {
                inside--;
            }
        }

        @Override
        public void addLast(Object e) {
            enter();
            try {
                super.addLast(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean offerFirst(Object e) {
            enter();
            try {
                return super.offerFirst(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean offerLast(Object e) {
            enter();
            try {
                return super.offerLast(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Object peekFirst() {
            enter();
            try {
                return super.peekFirst();
            } finally {
                inside--;
            }
        }

        @Override
        public Object peekLast() {
            enter();
            try {
                return super.peekLast();
            } finally {
                inside--;
            }
        }

        @Override
        public Object getFirst() {
            enter();
            try {
                return super.getFirst();
            } finally {
                inside--;
            }
        }

        @Override
        public Object getLast() {
            enter();
            try {
                return super.getLast();
            } finally {
                inside--;
            }
        }

        @Override
        public Object pollFirst() {
            enter();
            try {
                return super.pollFirst();
            } finally {
                inside--;
            }
        }

        @Override
        public Object pollLast() {
            enter();
            try {
                return super.pollLast();
            } finally {
                inside--;
            }
        }

        @Override
        public Object removeFirst() {
            enter();
            try {
                return super.removeFirst();
            } finally {
                inside--;
            }
        }

        @Override
        public Object removeLast() {
            enter();
            try {
                return super.removeLast();
            } finally {
                inside--;
            }
        }

        @Override
        public Object remove() {
            enter();
            try {
                return super.remove();
            } finally {
                inside--;
            }
        }

        @Override
        public Object pop() {
            enter();
            try {
                return super.pop();
            } finally {
                inside--;
            }
        }

        @Override
        public Object element() {
            enter();
            try {
                return super.element();
            } finally {
                inside--;
            }
        }

        @Override
        public void push(Object e) {
            enter();
            try {
                super.push(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeFirstOccurrence(Object o) {
            enter();
            try {
                return super.removeFirstOccurrence(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeLastOccurrence(Object o) {
            enter();
            try {
                return super.removeLastOccurrence(o);
            } finally {
                inside--;
            }
        }

        @Override
        public Iterator<Object> descendingIterator() {
            enter();
            try {
                return super.descendingIterator();
            } finally {
                inside--;
            }
        }
    }

    /** Whether every split of a spliterator over this many elements, after some were taken, leaves one. */
    static boolean strict(Function<List<Object>, Collection<Object>> make, int size, int taken) {
        List<Object> numbers = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            numbers.add(i);
        }
        Spliterator<Object> rest = make.apply(numbers).spliterator();
        for (int i = 0; i < taken; i++) {
            rest.tryAdvance(e -> { });
        }
        boolean strict = true;
        for (int round = 0; round <= size; round++) {
            Spliterator<Object> prefix = rest.trySplit();
            if (prefix == null) {
                return strict;
            }
            strict &= prefix.tryAdvance(e -> { }) && rest.tryAdvance(e -> { });
        }
        return false;
    }

    /** Made from a collection, and made empty and filled one element at a time. */
    static void splits(String name, Function<List<Object>, Collection<Object>> make) {
        boolean strict = true;
        for (int size : new int[] {0, 1, 2, 3, 7, 3000}) {
            for (int taken : new int[] {0, 1, size - 2, size - 1, size}) {
                if (taken >= 0 && taken <= size) {
                    strict &= strict(make, size, taken);
                    strict &= strict(numbers -> {
                        Collection<Object> filled = make.apply(List.of());
                        numbers.forEach(filled::add);
                        return filled;
                    }, size, taken);
                }
            }
        }
        System.out.println(name + " splits leave an element behind: " + strict);
    }

    static void shared(String name, java.util.Queue<Object> q) {
        count(name + " add", () -> q.add("a"));
        count(name + " offer", () -> q.offer("b"));
        count(name + " addAll", () -> q.addAll(List.of("c", "d", "e", "f")));
        count(name + " peek", q::peek);
        count(name + " poll", q::poll);
        count(name + " isEmpty", q::isEmpty);
        count(name + " size", q::size);
        count(name + " contains", () -> q.contains("c"));
        count(name + " remove(Object)", () -> q.remove("c"));
        count(name + " toString", q::toString);
        count(name + " toArray", q::toArray);
        count(name + " iterator", () -> {
            Iterator<Object> it = q.iterator();
            it.next();
            it.remove();
        });
        count(name + " removeIf", () -> q.removeIf(e -> {
            step();
            return e.equals("d");
        }));
        count(name + " removeAll", () -> q.removeAll(List.of("e")));
        count(name + " retainAll", () -> q.retainAll(List.of("f")));
        count(name + " forEach", () -> q.forEach(e -> step()));
        count(name + " clear", q::clear);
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

    /** An element's toString that removes the first element, or clears, while the walk is on it. */
    static void texts() {
        java.util.Collection<Object> queue = new ConcurrentLinkedQueue<>();
        Object[] head = new Object[1];
        head[0] = actor(() -> queue.remove(head[0]));
        queue.add(head[0]);
        queue.add("next");
        System.out.println("queue text when the first element removes itself: " + queue);
        java.util.Collection<Object> deque = new ConcurrentLinkedDeque<>();
        deque.add("first");
        deque.add(actor(deque::clear));
        deque.add("next");
        System.out.println("deque text when its second element clears it: " + deque);
    }

    public static void main(String[] args) {
        texts();
        shared("queue", new Queue());
        Deque d = new Deque();
        shared("deque", d);
        count("deque addFirst", () -> d.addFirst("a"));
        count("deque addLast", () -> d.addLast("b"));
        count("deque offerFirst", () -> d.offerFirst("c"));
        count("deque offerLast", () -> d.offerLast("d"));
        count("deque push", () -> d.push("e"));
        count("deque peekFirst", d::peekFirst);
        count("deque peekLast", d::peekLast);
        count("deque getFirst", d::getFirst);
        count("deque getLast", d::getLast);
        count("deque element", d::element);
        count("deque removeFirstOccurrence", () -> d.removeFirstOccurrence("a"));
        count("deque removeLastOccurrence", () -> d.removeLastOccurrence("b"));
        d.addAll(List.of("p", "q"));
        count("deque pollFirst", d::pollFirst);
        count("deque pollLast", d::pollLast);
        count("deque removeFirst", d::removeFirst);
        count("deque removeLast", d::removeLast);
        d.addAll(List.of("x", "y", "z"));
        count("deque remove", d::remove);
        count("deque pop", d::pop);
        count("deque descendingIterator", () -> {
            Iterator<Object> it = d.descendingIterator();
            it.next();
            it.remove();
        });
        System.out.println(callers + " of " + calls + " calls reached another method of the class");
        splits("queue", ConcurrentLinkedQueue::new);
        splits("deque", ConcurrentLinkedDeque::new);
    }
}
