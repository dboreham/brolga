import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * {@code SecureRandom}'s values are random, so this prints what holds for any of them: lengths,
 * exceptions, names, bounds, and the calls a subclass sees.
 */
public class SecureRandoms {
    interface Action {
        Object run() throws Exception;
    }

    static void show(String label, Action action) {
        try {
            System.out.println(label + ": " + action.run());
        } catch (Exception e) {
            System.out.println(label + ": " + e.getClass().getName() + " " + e.getMessage());
        }
    }

    /** Logs the calls that reach it and still draws real bytes. */
    static class Logged extends SecureRandom {
        boolean quiet;
        int doubles;

        Logged() {
            super();
        }

        Logged(byte[] seed) {
            super(seed);
        }

        @Override
        public void setSeed(long seed) {
            System.out.println("  setSeed(long) " + seed);
            super.setSeed(seed);
        }

        @Override
        public void setSeed(byte[] seed) {
            System.out.println("  setSeed(byte[]) " + Arrays.toString(seed));
            super.setSeed(seed);
        }

        @Override
        public void nextBytes(byte[] bytes) {
            if (!quiet) {
                System.out.println("  nextBytes " + bytes.length);
            }
            super.nextBytes(bytes);
        }

        @Override
        public long nextLong() {
            System.out.println("  nextLong()");
            return super.nextLong();
        }

        @Override
        public double nextDouble() {
            doubles++;
            if (!quiet) {
                System.out.println("  nextDouble()");
            }
            return super.nextDouble();
        }
    }

    /** Gives fixed bytes, so every value made from them is the same on each side. */
    static class Fixed extends SecureRandom {
        int asked;

        @Override
        public void nextBytes(byte[] bytes) {
            asked = bytes.length;
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) (0x81 + i);
            }
        }

        int bits(int count) {
            return next(count);
        }
    }

    static void names() {
        String[] names = {"NativePRNG", "NativePRNGBlocking", "NativePRNGNonBlocking", "DRBG",
            "nativeprng", "Drbg", "nat\u0131veprng", "nat\u0130veprng", "PKCS11", "Windows-PRNG",
            " DRBG", "", "x"};
        for (String name : names) {
            show("getInstance(" + name + ")", () -> {
                SecureRandom r = SecureRandom.getInstance(name);
                return r.getAlgorithm() + " " + r;
            });
            show("getInstance(" + name + ", SUN)", () -> {
                SecureRandom r = SecureRandom.getInstance(name, "SUN");
                return r.getAlgorithm() + " " + r;
            });
        }
        String computed = String.join("", "Native", "PRNG");
        show("computed", () -> SecureRandom.getInstance(computed).getAlgorithm());
        show("computed unknown", () -> SecureRandom.getInstance(computed + "?"));
        for (String provider : new String[] {null, "", "sun", "nope", "SunRsaSign", "SunEC",
            "SunJSSE", "SunJCE", "SunJGSS", "SunSASL", "XMLDSig", "SunPCSC", "JdkLDAP", "JdkSASL",
            "SunPKCS11"}) {
            show("provider " + provider, () -> SecureRandom.getInstance("DRBG", provider));
        }
        show("null", () -> SecureRandom.getInstance(null));
        show("null, null", () -> SecureRandom.getInstance(null, (String) null));
        show("null, nope", () -> SecureRandom.getInstance(null, "nope"));
        show("strong", () -> {
            SecureRandom r = SecureRandom.getInstanceStrong();
            return r.getAlgorithm() + " " + r;
        });
        show("default", () -> {
            SecureRandom r = new SecureRandom();
            return r.getAlgorithm() + " " + r;
        });
        show("seeded", () -> new SecureRandom(new byte[0]).getAlgorithm());
        show("subclass", () -> {
            SecureRandom r = new SecureRandom() { };
            return r.getAlgorithm() + " " + r;
        });
        show("as Random", () -> {
            SecureRandom r = new SecureRandom();
            return Random.from(r) == r;
        });
        show("RandomGenerator.of", () -> {
            RandomGenerator g = RandomGenerator.of(String.join("", "Secure", "Random"));
            return (g instanceof SecureRandom) + " " + g + " " + (g != RandomGenerator.of("SecureRandom"));
        });
    }

    static boolean allZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    static void values(String name, SecureRandom r) {
        byte[] bytes = new byte[64];
        r.nextBytes(bytes);
        System.out.println(name + " filled " + !allZero(bytes));
        // No tail of a large array is left unfilled.
        byte[] large = new byte[1 << 20];
        r.nextBytes(large);
        System.out.println(name + " large tail "
                + !allZero(Arrays.copyOfRange(large, large.length - 64, large.length)));
        byte[] seed = r.generateSeed(33);
        System.out.println(name + " seed " + seed.length + " " + !allZero(seed));
        System.out.println(name + " empty " + r.generateSeed(0).length);
        r.nextBytes(new byte[0]);
        boolean bounds = true;
        Set<Long> longs = new HashSet<>();
        Set<Integer> ints = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            int a = r.nextInt(10);
            int b = r.nextInt(-5, 7);
            long c = r.nextLong(1000);
            long d = r.nextLong(-3, 4);
            double e = r.nextDouble();
            float f = r.nextFloat();
            double g = r.nextDouble(2, 3);
            bounds &= a >= 0 && a < 10 && b >= -5 && b < 7 && c >= 0 && c < 1000 && d >= -3 && d < 4
                    && e >= 0 && e < 1 && f >= 0 && f < 1 && g >= 2 && g < 3
                    && Double.isFinite(r.nextGaussian());
            r.nextBoolean();
            ints.add(r.nextInt());
            longs.add(r.nextLong());
        }
        System.out.println(name + " bounds " + bounds);
        System.out.println(name + " distinct " + (ints.size() > 1990) + " " + longs.size());
        System.out.println(name + " streams " + r.ints(5).count() + " "
                + r.ints(50, 1, 4).allMatch(v -> v >= 1 && v < 4) + " "
                + r.longs(5, 0, 9).allMatch(v -> v >= 0 && v < 9) + " "
                + (r.doubles(100).distinct().count() > 90) + " "
                + r.doubles(9, 1, 2).allMatch(v -> v >= 1 && v < 2) + " "
                + r.ints().limit(3).count());
    }

    static void errors() {
        SecureRandom r = new SecureRandom();
        show("nextBytes(null)", () -> {
            try {
                r.nextBytes(null);
                return "returned";
            } catch (NullPointerException e) {
                return "NPE";
            }
        });
        show("setSeed(null)", () -> {
            try {
                r.setSeed((byte[]) null);
                return "returned";
            } catch (NullPointerException e) {
                return "NPE";
            }
        });
        show("new SecureRandom(null)", () -> {
            try {
                return new SecureRandom(null);
            } catch (NullPointerException e) {
                return "NPE";
            }
        });
        show("generateSeed(-1)", () -> r.generateSeed(-1));
        show("getSeed(-1)", () -> SecureRandom.getSeed(-1));
        show("getSeed(6)", () -> SecureRandom.getSeed(6).length);
        show("nextInt(0)", () -> r.nextInt(0));
        show("nextInt(5, 5)", () -> r.nextInt(5, 5));
        show("nextLong(0)", () -> r.nextLong(0));
        show("ints(-1)", () -> r.ints(-1));
        show("reseed", () -> {
            r.reseed();
            return "returned";
        });
        show("reseed subclass", () -> {
            new SecureRandom() { }.reseed();
            return "returned";
        });
        for (String name : new String[] {"NativePRNG", "NativePRNGBlocking", "NativePRNGNonBlocking",
            "drbg"}) {
            show("reseed " + name, () -> {
                SecureRandom.getInstance(name).reseed();
                return "returned";
            });
        }
    }

    /** A seed adds to the randomness and never replaces it. */
    static void seeds() throws NoSuchAlgorithmException {
        byte[] seed = {1, 2, 3, 4};
        for (String name : new String[] {"NativePRNG", "NativePRNGBlocking", "NativePRNGNonBlocking",
            "DRBG"}) {
            SecureRandom first = SecureRandom.getInstance(name);
            SecureRandom second = SecureRandom.getInstance(name);
            first.setSeed(seed);
            second.setSeed(seed);
            boolean differ = first.nextLong() != second.nextLong();
            first.setSeed(5L);
            second.setSeed(5L);
            differ &= first.nextLong() != second.nextLong();
            System.out.println(name + " one seed differs " + differ);
        }
        byte[] a = new byte[24];
        byte[] b = new byte[24];
        new SecureRandom(seed).nextBytes(a);
        new SecureRandom(seed).nextBytes(b);
        System.out.println("constructor seed differs " + !Arrays.equals(a, b));
        System.out.println("seed untouched " + Arrays.toString(seed));
    }

    static void subclasses() {
        System.out.println("constructor");
        Logged r = new Logged();
        System.out.println("seeded constructor");
        new Logged(new byte[] {9});
        System.out.println("setSeed");
        r.setSeed(0L);
        r.setSeed(0x0102030405060708L);
        r.setSeed(-2L);
        System.out.println("nextInt");
        r.nextInt();
        System.out.println("nextInt(10)");
        r.nextInt(10);
        System.out.println("nextInt(3, 10)");
        r.nextInt(3, 10);
        System.out.println("nextLong");
        r.nextLong();
        System.out.println("nextLong(10)");
        r.nextLong(10);
        System.out.println("nextBoolean");
        r.nextBoolean();
        System.out.println("nextFloat");
        r.nextFloat();
        System.out.println("nextDouble");
        r.nextDouble();
        System.out.println("ints");
        r.ints(2).sum();
        System.out.println("longs");
        r.longs(1).sum();
        System.out.println("doubles");
        r.doubles(1).sum();
        System.out.println("generateSeed");
        r.generateSeed(3);
        // The polar method tries until a pair of doubles fits, so the number of calls varies. The
        // second gaussian of a pair is stored, and a new seed does not discard it.
        r.quiet = true;
        r.doubles = 0;
        double first = r.nextGaussian();
        int pair = r.doubles;
        System.out.println("nextGaussian " + (pair >= 2 && pair % 2 == 0));
        r.quiet = false;
        System.out.println("setSeed, nextGaussian");
        r.setSeed(3L);
        System.out.println("distinct " + (r.nextGaussian() != first) + " " + (r.doubles == pair));

        Fixed fixed = new Fixed();
        System.out.println("int " + fixed.nextInt() + " long " + fixed.nextLong() + " boolean "
                + fixed.nextBoolean() + " float " + fixed.nextFloat() + " double "
                + fixed.nextDouble() + " bounded " + fixed.nextInt(100) + " " + fixed.nextInt(64)
                + " " + fixed.nextLong(1L << 40));
        for (int count = -20; count <= 72; count++) {
            int bits = count;
            show("next " + bits, () -> {
                try {
                    fixed.asked = -1;
                    return Integer.toHexString(fixed.bits(bits)) + " of " + fixed.asked;
                } catch (NegativeArraySizeException e) {
                    return "NegativeArraySizeException";
                }
            });
        }
        for (int count : new int[] {Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            show("next " + count, () -> {
                try {
                    return fixed.bits(count);
                } catch (NegativeArraySizeException e) {
                    return "NegativeArraySizeException";
                }
            });
        }
    }

    /** Threads that share a generator never get one value twice. */
    static void threads() throws InterruptedException {
        SecureRandom shared = new SecureRandom();
        Set<Long> seen = new HashSet<>();
        Set<Double> gaussians = new HashSet<>();
        List<Thread> started = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Thread thread = new Thread(() -> {
                for (int n = 0; n < 500; n++) {
                    long value = shared.nextLong();
                    double gaussian = shared.nextGaussian();
                    synchronized (seen) {
                        seen.add(value);
                        gaussians.add(gaussian);
                    }
                    if (n % 7 == 0) {
                        Thread.yield();
                    }
                }
            });
            started.add(thread);
            thread.start();
        }
        for (Thread thread : started) {
            thread.join();
        }
        System.out.println("shared " + seen.size() + " " + gaussians.size());
    }

    public static void main(String[] args) throws Exception {
        names();
        values("default", new SecureRandom());
        values("drbg", SecureRandom.getInstance("DRBG"));
        errors();
        seeds();
        subclasses();
        threads();
    }
}
