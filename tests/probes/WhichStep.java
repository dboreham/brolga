import java.util.SplittableRandom;

/**
 * How split() seeds the new generator. A generator's state is its long run back through the output mixer, so two
 * neighbouring longs give the step. Compares counter and step with the mixers applied to the source's next two states.
 */
public class WhichStep {
    static final long GAMMA = 0x9e3779b97f4a7c15L;

    static long unshift(long z, int by) {
        long x = z;
        for (int i = by; i < 64; i += by) x = z ^ x >>> by;
        return x;
    }

    static long inverse(long odd) {
        long x = odd;
        for (int i = 0; i < 6; i++) x *= 2 - odd * x;
        return x;
    }

    /** The state that Mix13 turned into this long. */
    static long state(long z) {
        z = unshift(z, 31) * inverse(0x94d049bb133111ebL);
        z = unshift(z, 27) * inverse(0xbf58476d1ce4e5b9L);
        return unshift(z, 30);
    }

    static long mix(long[] m, long z) {
        z = (z ^ z >>> m[0]) * m[1];
        z = (z ^ z >>> m[2]) * m[3];
        return z ^ z >>> m[4];
    }

    static final long[] MURMUR = {33, 0xff51afd7ed558ccdL, 33, 0xc4ceb9fe1a85ec53L, 33};

    public static void main(String[] args) {
        long[][] mixers = new long[15][];
        for (int i = 0; i < 14; i++) mixers[i] = WhichMixer.MIX[i];
        mixers[14] = MURMUR;
        int[] counters = new int[15], steps = new int[15];
        int total = 0, stepsMurmur = 0, exceptions = 0, flipped = 0;
        int fewest = 64, mostException = 0, fewestPlain = 64;
        for (long seed = 0; seed < 200_000; seed++) {
            SplittableRandom child = new SplittableRandom(seed).split();
            long first = state(child.nextLong()), second = state(child.nextLong());
            long step = second - first, counter = first - step;
            long s1 = seed + GAMMA, s2 = s1 + GAMMA;
            total++;
            for (int m = 0; m < 15; m++) {
                if (counter == mix(mixers[m], s1)) counters[m]++;
                if (step == (mix(mixers[m], s2) | 1)) steps[m]++;
            }
            fewest = Math.min(fewest, Long.bitCount(step ^ step >>> 1));
            long plain = mix(MURMUR, s2) | 1;
            int changes = Long.bitCount(plain ^ plain >>> 1);
            if (step == plain) {
                fewestPlain = Math.min(fewestPlain, changes);
            } else {
                exceptions++;
                mostException = Math.max(mostException, changes);
                if (step == (plain ^ 0xaaaaaaaaaaaaaaaaL)) flipped++;
                else if (exceptions - flipped < 5) System.out.println("  other exception: " + Long.toHexString(plain) + " " + Long.toHexString(step));
            }
        }
        for (int m = 0; m < 15; m++) {
            if (counters[m] + steps[m] > 0) System.out.println((m == 14 ? "Murmur3" : "Mix" + (m + 1)) + ": counter " + counters[m] + ", step (made odd) " + steps[m] + " of " + total);
        }
        System.out.println("steps that are not Murmur3 of the second state: " + exceptions + ", of them every second bit flipped: " + flipped);
        System.out.println("bit changes between neighbours: plain steps at least " + fewestPlain + ", the exceptions' plain value at most " + mostException + ", any step at least " + fewest);
        SplittableRandom a = new SplittableRandom(5), b = new SplittableRandom(5);
        a.split(); b.nextLong(); b.nextLong();
        System.out.println("split takes two steps of its source: " + (a.nextLong() == b.nextLong()));
        // split(source) asks the source for longs. Which value becomes the step?
        int same = 0, raw = 0, mixed = 0, n = 20_000;
        for (long seed = 0; seed < n; seed++) {
            SplittableRandom self = new SplittableRandom(1), twin = new SplittableRandom(seed);
            SplittableRandom child = self.split(new SplittableRandom(seed));
            long one = twin.nextLong(), two = twin.nextLong();
            long first = state(child.nextLong()), step = state(child.nextLong()) - first;
            if (first - step == one) same++;
            if (step == (two | 1)) raw++;
            long m = mix(MURMUR, two) | 1;
            if (step == (Long.bitCount(m ^ m >>> 1) < 24 ? m ^ 0xaaaaaaaaaaaaaaaaL : m)) mixed++;
        }
        System.out.println("split(source): counter is the source's first long " + same + ", step is its second long made odd " + raw
            + ", step is Murmur3 of its second long, made odd, flipped below 24 changes " + mixed + ", of " + n);
        byte[] bytes = new byte[11];
        new SplittableRandom(3).nextBytes(bytes);
        SplittableRandom r = new SplittableRandom(3);
        System.out.println("nextBytes " + java.util.HexFormat.of().formatHex(bytes) + " longs " + Long.toHexString(r.nextLong()) + " " + Long.toHexString(r.nextLong()));
        System.out.println("nextBoolean, nextFloat, nextDouble " + new SplittableRandom(3).nextBoolean() + " " + new SplittableRandom(3).nextFloat() + " " + new SplittableRandom(3).nextDouble());
    }
}
