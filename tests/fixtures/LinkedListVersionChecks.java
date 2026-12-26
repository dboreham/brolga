import java.util.*;
import java.util.function.Consumer;

/** LinkedList's iterators fail after any change of modCount, whether it rose or fell. */
public class LinkedListVersionChecks {
    static final class Counted extends LinkedList<Integer> {
        Counted() {
            super(List.of(1, 2, 3, 4));
        }

        void shift(int by) {
            modCount += by;
        }
    }

    static void attempt(String name, Runnable body) {
        try {
            body.run();
            System.out.println(name + ": ok");
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    static void listIterator(String name, int by, Consumer<ListIterator<Integer>> op) {
        Counted list = new Counted();
        ListIterator<Integer> it = list.listIterator(2);
        it.next();
        list.shift(by);
        attempt(name + " " + by, () -> op.accept(it));
        System.out.println("  " + list);
    }

    static void descending(String name, int by, Consumer<Iterator<Integer>> op) {
        Counted list = new Counted();
        Iterator<Integer> it = list.descendingIterator();
        it.next();
        list.shift(by);
        attempt("descending " + name + " " + by, () -> op.accept(it));
        System.out.println("  " + list);
    }

    public static void main(String[] args) {
        for (int by : new int[] {-1, 1, 0}) {
            listIterator("next", by, ListIterator::next);
            listIterator("previous", by, ListIterator::previous);
            listIterator("remove", by, ListIterator::remove);
            listIterator("set", by, it -> it.set(9));
            listIterator("add", by, it -> it.add(9));
            listIterator("forEachRemaining", by, it -> it.forEachRemaining(x -> System.out.println("  " + x)));
            descending("next", by, Iterator::next);
            descending("remove", by, Iterator::remove);
        }
    }
}
