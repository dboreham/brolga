import java.lang.foreign.MemorySegment;

// How many buckets of a HashMap's table this project's segment hashes reach, for addresses a
// fixed stride apart. Build it with brolgac: it is about this library's hash, and no document
// says how a JVM's spreads.
public class SegmentHashSpread {
    public static void main(String[] args) {
        int keys = 3000;
        int buckets = 4096;
        long[] bases = {0, 0x10000, 0x7f3a_0000_0000L, -(1L << 30)};
        int[] shifts = {0, 3, 4, 6, 12, 16, 20, 24, 32, 40, 48};
        for (long base : bases) {
            for (int shift : shifts) {
                boolean[] used = new boolean[buckets];
                int count = 0;
                for (long i = 0; i < keys; i++) {
                    int h = MemorySegment.ofAddress(base + (i << shift)).hashCode();
                    int at = (h ^ (h >>> 16)) & (buckets - 1);
                    if (!used[at]) {
                        used[at] = true;
                        count++;
                    }
                }
                System.out.println("base " + Long.toHexString(base) + " stride 2^" + shift + ": " + count);
            }
        }
    }
}
