import java.util.BitSet;

/** Time of andNot, intersects and equals on sets of 100,000 bits. Each prints a checksum. */
public class FlaggedBitSetBench {
    public static void main(String[] args) {
        BitSet even = new BitSet(), odd = new BitSet();
        for (int i = 0; i < 100_000; i += 2) {
            even.set(i);
            odd.set(i + 1);
        }
        BitSet copy = (BitSet) even.clone();
        for (int round = 0; round < 5; round++) {
            long sum = 0;
            long start = System.nanoTime();
            for (int i = 0; i < 20_000; i++) {
                even.andNot(odd);
                sum += even.length();
            }
            long afterAndNot = System.nanoTime();
            for (int i = 0; i < 20_000; i++) {
                sum += even.intersects(odd) ? 1 : 0;
                odd.flip(1);
            }
            long afterIntersects = System.nanoTime();
            for (int i = 0; i < 20_000; i++) {
                sum += even.equals(copy) ? 1 : 0;
                copy.flip(99_998);
                copy.set(99_998, true);
            }
            long end = System.nanoTime();
            System.out.println("andNot " + (afterAndNot - start) / 20_000 + " ns, intersects "
                    + (afterIntersects - afterAndNot) / 20_000 + " ns, equals " + (end - afterIntersects) / 20_000
                    + " ns, sum " + sum);
        }
    }
}
