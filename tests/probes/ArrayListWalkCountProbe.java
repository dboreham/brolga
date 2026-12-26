import java.util.*;

/**
 * What ArrayList.forEach walks when a subclass changes the list and then writes the old value back
 * to the protected modCount, so that no check sees the change.
 */
public class ArrayListWalkCountProbe {
    static class Hidden extends ArrayList<String> {
        Hidden() {
            super(3);
            add("a");
            add("b");
            add("c");
        }

        void quietly(Runnable change) {
            int before = modCount;
            change.run();
            modCount = before;
        }
    }

    interface Change { void run(Hidden list); }

    static void walk(String label, Change change) {
        Hidden list = new Hidden();
        StringBuilder seen = new StringBuilder();
        try {
            list.forEach(x -> {
                seen.append(x).append(' ');
                if (x.equals("a")) {
                    list.quietly(() -> change.run(list));
                }
            });
            System.out.println(label + ": " + seen + "| " + list);
        } catch (RuntimeException e) {
            System.out.println(label + ": " + seen + "threw " + e.getClass().getSimpleName() + " | " + list);
        }
    }

    public static void main(String[] args) {
        walk("add", l -> l.add("d"));
        walk("remove last", l -> l.remove(2));
        walk("clear", l -> l.clear());
        walk("grow then set", l -> { l.ensureCapacity(100); l.set(2, "z"); });
        walk("add then set", l -> { l.add("d"); l.set(1, "y"); });
    }
}
