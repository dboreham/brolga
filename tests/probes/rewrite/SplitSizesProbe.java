import java.util.*;
import java.util.concurrent.*;

/** The pieces a queue's spliterator splits off. */
public class SplitSizesProbe {
    static long count(Spliterator<Integer> s) {
        long[] n = new long[1];
        s.forEachRemaining(x -> n[0]++);
        return n[0];
    }

    public static void main(String[] args) {
        for (int size : new int[] {0, 1, 2, 3, 10, 1000, 100_000}) {
            for (Queue<Integer> q : List.of(new LinkedBlockingQueue<Integer>(), new LinkedBlockingDeque<Integer>(),
                    new ArrayBlockingQueue<Integer>(Math.max(size, 1)), new PriorityBlockingQueue<Integer>())) {
                for (int i = 0; i < size; i++) {
                    q.add(i);
                }
                Spliterator<Integer> rest = q.spliterator();
                StringBuilder out = new StringBuilder(q.getClass().getSimpleName() + " " + size + " before "
                        + rest.estimateSize() + ":");
                for (int i = 0; i < 5; i++) {
                    Spliterator<Integer> prefix = rest.trySplit();
                    if (prefix == null) {
                        out.append(" null");
                        break;
                    }
                    long ep = prefix.estimateSize(), er = rest.estimateSize();
                    int chars = prefix.characteristics();
                    out.append(" [est ").append(ep).append(" rest ").append(er).append(" chars ")
                            .append(Integer.toHexString(chars)).append(" has ").append(count(prefix)).append(']');
                }
                System.out.println(out);
            }
        }
    }
}
