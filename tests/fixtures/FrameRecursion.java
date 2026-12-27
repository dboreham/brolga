import java.util.HashMap;
import java.util.Map;

/**
 * Recursion that boxes a key in every frame, in the default stack. Frames that grow by much more
 * than a few such objects overflow it.
 */
public class FrameRecursion {
    static final int DEPTH = 3000;
    static final Map<Long, Integer> values = new HashMap<>();

    static long direct(int d) {
        if (d == DEPTH) {
            return 0;
        }
        long here = values.get((long) d + 1000);
        return direct(d + 1) + here;
    }

    static long ping(int d) {
        if (d == DEPTH) {
            return 0;
        }
        long here = values.get((long) d + 1000);
        return pong(d + 1) + here;
    }

    static long pong(int d) {
        if (d == DEPTH) {
            return 0;
        }
        long here = values.get((long) d + 1000);
        return ping(d + 1) + here;
    }

    interface Step {
        long go(int d);
    }

    static final Step[] steps = new Step[2];

    static final class Even implements Step {
        public long go(int d) {
            if (d == DEPTH) {
                return 0;
            }
            long here = values.get((long) d + 1000);
            return steps[(d + 1) & 1].go(d + 1) + here;
        }
    }

    static final class Odd implements Step {
        public long go(int d) {
            if (d == DEPTH) {
                return 0;
            }
            long here = values.get((long) d + 1000);
            return steps[(d + 1) & 1].go(d + 1) - here;
        }
    }

    public static void main(String[] args) {
        for (int i = 0; i < DEPTH; i++) {
            values.put((long) i + 1000, i);
        }
        System.out.println("direct " + direct(0));
        System.out.println("mutual " + ping(0));
        steps[0] = new Even();
        steps[1] = new Odd();
        System.out.println("interface " + steps[0].go(0));
    }
}
