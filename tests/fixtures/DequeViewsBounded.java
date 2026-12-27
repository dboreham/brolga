import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * The additions of a deque's view to itself for which the JVM never ends. Here the source is read
 * once, so each ends with every element added once. {@code BulkSelf} has the other pairs.
 */
public class DequeViewsBounded {
    static void check(String name, Supplier<Deque<Integer>> make) {
        List<Function<Deque<Integer>, Collection<Integer>>> atHead = List.of(
                d -> d.reversed(),
                d -> Collections.asLifoQueue(d));
        List<Function<Deque<Integer>, Collection<Integer>>> towardsHead = List.of(
                d -> d.reversed(),
                d -> Collections.asLifoQueue(d.reversed()));
        List<Function<Deque<Integer>, Collection<Integer>>> towardsTail = List.of(
                d -> d,
                d -> Collections.unmodifiableCollection(d),
                d -> Collections.synchronizedCollection(d),
                d -> Collections.checkedCollection(d, Integer.class),
                d -> Collections.checkedQueue(d, Integer.class),
                d -> Collections.asLifoQueue(d));
        int ran = 0;
        int ended = 0;
        for (int pair = 0; pair < atHead.size() * towardsHead.size() + towardsTail.size(); pair++) {
            Deque<Integer> deque = make.get();
            deque.addAll(List.of(1, 2, 3));
            boolean head = pair < atHead.size() * towardsHead.size();
            Collection<Integer> to = head
                    ? atHead.get(pair / towardsHead.size()).apply(deque)
                    : Collections.asLifoQueue(deque.reversed());
            Collection<Integer> from = head
                    ? towardsHead.get(pair % towardsHead.size()).apply(deque)
                    : towardsTail.get(pair - atHead.size() * towardsHead.size()).apply(deque);
            to.addAll(from);
            ran++;
            if (deque.size() == 6) {
                ended++;
            }
        }
        System.out.println(name + " " + ended + " of " + ran);
    }

    public static void main(String[] args) {
        check("ConcurrentLinkedDeque", ConcurrentLinkedDeque::new);
        check("LinkedBlockingDeque", LinkedBlockingDeque::new);
    }
}
