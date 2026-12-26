import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator.SplittableGenerator;
import java.util.stream.Stream;

/**
 * Which way of splitting each form of splits() uses, what split(source) calls on its source, and whether
 * generators further down keep their own step.
 */
public class SplittableSplits {
    static final long GAMMA = 0x9e3779b97f4a7c15L;

    /** A source that names every call made on it. */
    static final class Logging implements SplittableGenerator {
        final List<String> calls = new ArrayList<>();
        long next = 100;
        public long nextLong() { calls.add("nextLong"); return next++; }
        public int nextInt() { calls.add("nextInt"); return 1; }
        public double nextDouble() { calls.add("nextDouble"); return 0.5; }
        public void nextBytes(byte[] b) { calls.add("nextBytes"); }
        public SplittableGenerator split() { calls.add("split"); return this; }
        public SplittableGenerator split(SplittableGenerator s) { calls.add("split(source)"); return this; }
        public Stream<SplittableGenerator> splits(long n) { calls.add("splits(n)"); return Stream.empty(); }
        public Stream<SplittableGenerator> splits(SplittableGenerator s) { calls.add("splits(source)"); return Stream.empty(); }
        public Stream<SplittableGenerator> splits(long n, SplittableGenerator s) { calls.add("splits(n,source)"); return Stream.empty(); }
    }

    static long[] draws(Object g) {
        SplittableGenerator s = (SplittableGenerator) g;
        return new long[] {s.nextLong(), s.nextLong()};
    }

    static void which(String label, Stream<SplittableGenerator> stream, SplittableRandom used) {
        List<SplittableGenerator> children = stream.limit(3).toList();
        SplittableRandom plain = new SplittableRandom(99), self = new SplittableRandom(99);
        boolean isPlain = true, isSelf = true;
        for (SplittableGenerator child : children) {
            long[] got = draws(child);
            isPlain &= java.util.Arrays.equals(got, draws(plain.split()));
            isSelf &= java.util.Arrays.equals(got, draws(self.split(self)));
        }
        System.out.println(label + ": split() " + isPlain + ", split(this) " + isSelf + ", receiver then at " + position(used, 99));
    }

    static int position(SplittableRandom r, long seed) {
        long next = r.nextLong();
        SplittableRandom twin = new SplittableRandom(seed);
        for (int i = 0; i < 100_000; i++) if (twin.nextLong() == next) return i;
        return -1;
    }

    public static void main(String[] args) {
        SplittableRandom r;
        r = new SplittableRandom(99); which("splits()", r.splits(), r);
        r = new SplittableRandom(99); which("splits(3)", r.splits(3), r);
        r = new SplittableRandom(99); which("rngs()", r.rngs().map(g -> (SplittableGenerator) g), r);
        r = new SplittableRandom(99); which("rngs(3)", r.rngs(3).map(g -> (SplittableGenerator) g), r);
        r = new SplittableRandom(99); which("splits(this)", r.splits(r), r);
        r = new SplittableRandom(99); which("splits(3, this)", r.splits(3, r), r);

        Logging log = new Logging();
        SplittableRandom receiver = new SplittableRandom(99);
        receiver.split(log);
        System.out.println("split(source) calls " + log.calls + ", receiver at " + position(receiver, 99));
        log = new Logging();
        receiver.splits(2, log).toList();
        System.out.println("splits(2, source) calls " + log.calls);
        log = new Logging();
        receiver.splits(log).limit(2).toList();
        System.out.println("splits(source).limit(2) calls " + log.calls);
        log = new Logging();
        receiver.splits(2, log);
        receiver.splits(log);
        System.out.println("streams not consumed call " + log.calls);

        try { new SplittableRandom(1).split(null); } catch (NullPointerException e) { System.out.println("split(null): " + e.getMessage()); }
        try { new SplittableRandom(1).splits((SplittableGenerator) null); } catch (NullPointerException e) { System.out.println("splits(null): " + e.getMessage()); }
        try { new SplittableRandom(1).splits(2, null); } catch (NullPointerException e) { System.out.println("splits(2, null): " + e.getMessage()); }
        try { new SplittableRandom(1).splits(-1, null); } catch (RuntimeException e) { System.out.println("splits(-1, null): " + e); }

        // Every generator of a tree of splits: its state and step, read back from two of its draws, must
        // predict its next ints and longs and both kinds of child.
        List<SplittableRandom> generation = new ArrayList<>();
        for (long seed = -50; seed < 50; seed++) generation.add(new SplittableRandom(seed));
        for (int level = 1; level <= 5; level++) {
            List<SplittableRandom> children = new ArrayList<>();
            int own = 0, kids = 0, sourced = 0;
            for (int i = 0; i < generation.size(); i++) {
                SplittableRandom g = generation.get(i);
                long first = WhichStep.state(g.nextLong()), second = WhichStep.state(g.nextLong());
                long step = second - first, state = second;
                boolean ok = g.nextInt() == (int) (WhichStep.mix(WhichMixer.MIX[3], state += step) >>> 32);
                ok &= g.nextLong() == WhichStep.mix(WhichMixer.MIX[12], state += step);
                if (ok) own++;
                SplittableRandom child = g.split();
                long childState = WhichStep.mix(WhichMixer.MIX[12], state += step);
                if (matches(child, childState, stepOf(state += step))) kids++;
                SplittableRandom other = new SplittableRandom(1).split(g);
                long given = WhichStep.mix(WhichMixer.MIX[12], state += step);
                long raw = WhichStep.mix(WhichMixer.MIX[12], state += step);
                if (matches(other, given, stepOf(raw))) sourced++;
                if (i % 2 == 0) { children.add(child); children.add(other); }
            }
            System.out.println("level " + level + ": own step " + own + ", split() " + kids + ", split(it) " + sourced + " of " + generation.size());
            generation = children.subList(0, 100);
        }

        // The neighbouring bits: with and without the highest bit counted against the zero above it.
        int with = 0, without = 0, total = 200_000;
        for (long seed = 0; seed < total; seed++) {
            SplittableRandom child = new SplittableRandom(seed).split();
            long first = WhichStep.state(child.nextLong()), step = WhichStep.state(child.nextLong()) - first;
            long plain = WhichStep.mix(WhichStep.MURMUR, seed + GAMMA + GAMMA) | 1;
            if (step == stepOf(seed + GAMMA + GAMMA)) with++;
            if (step == (Long.bitCount((plain ^ plain >>> 1) & Long.MAX_VALUE) < 24 ? plain ^ 0xaaaaaaaaaaaaaaaaL : plain)) without++;
        }
        System.out.println("bit changes counted over 64 places " + with + ", over 63 pairs " + without + ", of " + total);

        for (int n : new int[] {10, 100_000}) {
            int[] sequential = new SplittableRandom(5).ints(n).toArray();
            int[] parallel = new SplittableRandom(5).ints(n).parallel().toArray();
            System.out.println("processors " + Runtime.getRuntime().availableProcessors() + ": parallel ints(" + n + ") equals sequential "
                + java.util.Arrays.equals(sequential, parallel) + ", hash " + java.util.Arrays.hashCode(parallel));
        }
    }

    static long stepOf(long draw) {
        long z = WhichStep.mix(WhichStep.MURMUR, draw) | 1;
        return Long.bitCount(z ^ z >>> 1) < 24 ? z ^ 0xaaaaaaaaaaaaaaaaL : z;
    }

    static boolean matches(SplittableRandom g, long state, long step) {
        boolean ok = true;
        for (int i = 0; i < 3; i++) ok &= g.nextLong() == WhichStep.mix(WhichMixer.MIX[12], state += step);
        return ok;
    }
}
