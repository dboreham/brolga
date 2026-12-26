import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** addAll with the queue itself as the argument, and with null. */
public class QueueAddsItself {
    static final class Own extends AbstractQueue<Integer> {
        private final ArrayList<Integer> list = new ArrayList<>();
        public boolean offer(Integer e) { return list.add(e); }
        public Integer poll() { return list.isEmpty() ? null : list.remove(0); }
        public Integer peek() { return list.isEmpty() ? null : list.get(0); }
        public Iterator<Integer> iterator() { return list.iterator(); }
        public int size() { return list.size(); }
    }

    static void t(Queue<Integer> q, String label, Supplier<Object> action) {
        String result;
        try {
            result = "" + action.get();
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(q.getClass().getSimpleName() + " " + label + " " + result + " " + q.size());
    }

    public static void main(String[] args) {
        List<Supplier<Queue<Integer>>> queues = List.of(Own::new, PriorityQueue::new, ConcurrentLinkedQueue::new,
                ConcurrentLinkedDeque::new, LinkedBlockingQueue::new, LinkedBlockingDeque::new,
                () -> new ArrayBlockingQueue<>(10), SynchronousQueue::new);
        for (var make : queues) {
            for (boolean filled : new boolean[] {false, true}) {
                var q = make.get();
                if (filled) {
                    q.offer(1);
                }
                t(q, "self", () -> q.addAll(q));
                t(q, "null", () -> q.addAll(null));
            }
        }
    }
}
