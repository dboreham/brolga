import java.util.SplittableRandom;

/**
 * Which published 64-bit mixer turns SplittableRandom's state into an int? Tries the 14 of David Stafford's
 * "Better Bit Mixing" with either half of the result, over states that step by the golden gamma.
 */
public class WhichMixer {
    static final long GAMMA = 0x9e3779b97f4a7c15L;
    static final long[][] MIX = {
        {31, 0x7fb5d329728ea185L, 27, 0x81dadef4bc2dd44dL, 33}, {33, 0x64dd81482cbd31d7L, 31, 0xe36aa5c613612997L, 31},
        {31, 0x99bcf6822b23ca35L, 30, 0x14020a57acced8b7L, 33}, {33, 0x62a9d9ed799705f5L, 28, 0xcb24d0a5c88c35b3L, 32},
        {31, 0x79c135c1674b9addL, 29, 0x54c77c86f6913e45L, 30}, {31, 0x69b0bc90bd9a8c49L, 27, 0x3d5e661a2a77868dL, 30},
        {30, 0x16a6ac37883af045L, 26, 0xcc9c31a4274686a5L, 32}, {30, 0x294aa62849912f0bL, 28, 0x0a9ba9c8a5b15117L, 31},
        {32, 0x4cd6944c5cc20b6dL, 29, 0xfc12c5b19d3259e9L, 32}, {30, 0xe4c7e495f4c683f5L, 32, 0xfda871baea35a293L, 33},
        {27, 0x97d461a8b11570d9L, 28, 0x02271eb7c6c4cd6bL, 32}, {29, 0x3cd0eb9d47532dfbL, 26, 0x63660277528772bbL, 33},
        {30, 0xbf58476d1ce4e5b9L, 27, 0x94d049bb133111ebL, 31}, {30, 0x4be98134a5976fd3L, 29, 0x3bc0993a5ad19a13L, 31}};

    static long mix(long[] m, long z) {
        z = (z ^ z >>> m[0]) * m[1];
        z = (z ^ z >>> m[2]) * m[3];
        return z ^ z >>> m[4];
    }

    public static void main(String[] args) {
        long[] seeds = {0, 1, 42, -1, Long.MIN_VALUE, 0x123456789abcdefL};
        for (int m = 0; m < MIX.length; m++) {
            int high = 0, low = 0, longs = 0, total = 0;
            for (long seed : seeds) {
                SplittableRandom ints = new SplittableRandom(seed), wide = new SplittableRandom(seed);
                long state = seed;
                for (int i = 0; i < 10_000; i++) {
                    state += GAMMA;
                    long z = mix(MIX[m], state);
                    int drawn = ints.nextInt();
                    total++;
                    if (drawn == (int) (z >>> 32)) high++;
                    if (drawn == (int) z) low++;
                    if (wide.nextLong() == z) longs++;
                }
            }
            System.out.printf("Mix%02d nextInt high half %d low half %d, nextLong %d, of %d%n", m + 1, high, low, longs, total);
        }
        // nextInt and nextLong take one step of the state each.
        SplittableRandom a = new SplittableRandom(7), b = new SplittableRandom(7);
        a.nextInt(); b.nextLong();
        System.out.println("one step each: " + (a.nextLong() == b.nextLong()));
        SplittableRandom c = new SplittableRandom(42);
        System.out.println("bounded: " + c.nextInt(1000) + " " + c.nextInt(-5, 100) + " " + c.nextInt(1 << 20) + " " + c.nextInt(Integer.MIN_VALUE, Integer.MAX_VALUE) + " " + c.nextInt((1 << 30) + 1));
        SplittableRandom d = new SplittableRandom(42), e = d.split(), f = e.split();
        System.out.println("split: " + e.nextInt() + " " + e.nextLong() + " " + f.nextInt() + " " + f.nextLong() + " " + d.nextInt() + " " + d.nextLong());
    }
}
