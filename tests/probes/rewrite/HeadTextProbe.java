import java.util.*;
import java.util.concurrent.*;

/** toString of a concurrent linked collection when the first element's text changes it. */
public class HeadTextProbe {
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

    public static void main(String[] args) {
        for (boolean deque : new boolean[] {false, true}) {
            for (int before = 0; before < 2; before++) {
                for (String what : new String[] {"itself", "next", "itself and next", "clear", "clear and add"}) {
                    Collection<Object> c = deque ? new ConcurrentLinkedDeque<>() : new ConcurrentLinkedQueue<>();
                    Object[] a = new Object[1];
                    a[0] = actor(() -> {
                        if (what.startsWith("clear")) {
                            c.clear();
                            if (what.endsWith("add")) {
                                c.add("new");
                            }
                            return;
                        }
                        if (what.startsWith("itself")) {
                            c.remove(a[0]);
                        }
                        if (what.endsWith("next")) {
                            c.remove("next");
                        }
                    });
                    if (before == 1) {
                        c.add("first");
                    }
                    c.add(a[0]);
                    c.add("next");
                    c.add("last");
                    String text = c.toString();
                    System.out.println((deque ? "deque" : "queue") + (before == 1 ? " second" : " head") + " removes "
                            + what + ": " + text);
                }
            }
        }
    }
}
