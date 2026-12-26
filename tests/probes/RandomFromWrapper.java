import java.security.SecureRandom;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/** What Random.from's result does with setSeed, and what making it asks of the generator. */
public class RandomFromWrapper {
    static final class Logging implements RandomGenerator {
        long n;
        public long nextLong() { System.out.println("  generator.nextLong"); return ++n; }
        public int nextInt() { System.out.println("  generator.nextInt"); return (int) ++n; }
        public boolean isDeprecated() { System.out.println("  generator.isDeprecated"); return false; }
    }

    static void seed(Random r, long s) {
        try {
            r.setSeed(s);
            System.out.println("setSeed " + s + " returned");
        } catch (RuntimeException e) {
            System.out.println("setSeed " + s + ": " + e.getClass().getName() + " message=" + e.getMessage()
                    + " cause=" + e.getCause());
        }
    }

    public static void main(String[] args) {
        System.out.println("from");
        Random w = Random.from(new Logging());
        System.out.println("made");
        for (long s : new long[] {0, 1, -1, 42, Long.MIN_VALUE, Long.MAX_VALUE}) {
            seed(w, s);
        }
        seed(w, 7);
        System.out.println(w.nextInt() + " " + w.nextLong());

        Random plain = new Random(1);
        Random sub = new Random(1) {};
        Random secure = new SecureRandom();
        Random local = ThreadLocalRandom.current();
        System.out.println("same " + (Random.from(plain) == plain) + " " + (Random.from(sub) == sub) + " "
                + (Random.from(secure) == secure) + " " + (Random.from(local) == local) + " "
                + (Random.from(w) == w));
        System.out.println("new each time " + (Random.from(RandomGenerator.of("L64X128MixRandom"))
                != Random.from(RandomGenerator.of("L64X128MixRandom"))));
        try {
            Random.from(null);
        } catch (NullPointerException e) {
            System.out.println("from null: NullPointerException");
        }
    }
}
