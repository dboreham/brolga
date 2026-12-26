import java.util.*;

/** Two differences the fixtures of the rewritten methods met in methods that were not rewritten. */
public class LibOldDifferencesProbe {
    public static void main(String[] args) {
        System.out.println("nextInt " + new SplittableRandom(42).nextInt() + " high half of nextLong " + (int) (new SplittableRandom(42).nextLong() >>> 32));
        BitSet s = new BitSet();
        s.set(500);
        s.set(700);
        System.out.println("size " + s.size());
        s.clone();
        System.out.println("size after clone " + s.size());
    }
}
