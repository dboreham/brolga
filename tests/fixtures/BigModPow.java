import java.math.BigInteger;
import java.util.Random;

/**
 * {@code BigInteger.modPow} on lengths around limb boundaries, with moduli and operands of every kind,
 * and products built to carry where random operands almost never do.
 */
public class BigModPow {
    static final Random random = new Random(674);
    static final BigInteger ONE = BigInteger.ONE;

    static int length(int limit) {
        if (random.nextInt(4) == 0) {
            return 1 + random.nextInt(limit);
        }
        // Around a 32-bit or 64-bit limb boundary.
        int boundary = 32 * random.nextInt(limit / 32 + 1);
        return Math.max(1, boundary + random.nextInt(5) - 2);
    }

    static BigInteger magnitude(int bits) {
        switch (random.nextInt(6)) {
            case 0:
                // All ones.
                return BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE);
            case 1:
                // A power of two plus a little.
                return BigInteger.ONE.shiftLeft(bits - 1).add(BigInteger.valueOf(random.nextInt(5)));
            case 2: {
                // Long runs of ones and zeros.
                BigInteger x = BigInteger.ZERO;
                for (int at = 0; at < bits;) {
                    int run = 1 + random.nextInt(80);
                    if (random.nextBoolean()) {
                        x = x.or(BigInteger.ONE.shiftLeft(run).subtract(BigInteger.ONE).shiftLeft(at));
                    }
                    at += run;
                }
                return x.and(BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)).setBit(bits - 1);
            }
            default:
                return new BigInteger(bits, random);
        }
    }

    static BigInteger modulus(int limit) {
        BigInteger m;
        do {
            m = magnitude(length(limit));
        } while (m.signum() == 0);
        int kind = random.nextInt(10);
        if (kind < 8) {
            return m.setBit(0);
        }
        return kind == 8 ? m : m.shiftLeft(1 + random.nextInt(70));
    }

    static BigInteger base(BigInteger m) {
        BigInteger b;
        switch (random.nextInt(8)) {
            case 0:
                b = BigInteger.ZERO;
                break;
            case 1:
                b = BigInteger.ONE;
                break;
            case 2:
                b = m.subtract(BigInteger.ONE);
                break;
            case 3:
                b = m.add(BigInteger.valueOf(random.nextInt(3)));
                break;
            case 4:
                b = magnitude(m.bitLength() + 1 + random.nextInt(200));
                break;
            default:
                b = magnitude(length(Math.max(32, m.bitLength())));
        }
        return random.nextInt(4) == 0 ? b.negate() : b;
    }

    static BigInteger exponent(int limit) {
        BigInteger e;
        switch (random.nextInt(8)) {
            case 0:
                return BigInteger.ZERO;
            case 1:
                return BigInteger.ONE;
            case 2:
                e = BigInteger.ONE.shiftLeft(random.nextInt(limit));
                break;
            case 3:
                // The lengths at which the window grows.
                int[] edges = {6, 24, 80, 240, 672, 1792};
                e = magnitude(edges[random.nextInt(limit > 1800 ? 6 : 4)] + random.nextInt(3) - 1);
                break;
            default:
                e = magnitude(length(limit));
        }
        return random.nextInt(8) == 0 ? e.negate() : e;
    }

    static String modPow(BigInteger b, BigInteger e, BigInteger m) {
        try {
            return b.modPow(e, m).toString(16);
        } catch (ArithmeticException x) {
            return x.getClass().getSimpleName();
        }
    }

    static BigInteger allOnes(int bits) {
        return ONE.shiftLeft(bits).subtract(ONE);
    }

    static BigInteger limbs(long... high) {
        BigInteger x = BigInteger.ZERO;
        for (long limb : high) {
            x = x.shiftLeft(64).add(new BigInteger(Long.toUnsignedString(limb)));
        }
        return x;
    }

    public static void main(String[] args) {
        // Column 1 is the sum of two low words whose top halves add up to 2^32 - 1 and whose low halves
        // carry: the one case where the count of wraps needs its own carry.
        BigInteger a = limbs(1, 0x8000000000000001L, 0x7fffffffffffffffL);
        System.out.println(a.multiply(limbs(1, 1, 1)).toString(16));
        // The same in column 2 of a square, 2 * x0 * x2 + x1 * x1.
        BigInteger c = limbs(0x7fffffffffffffffL, 0x10000L, 1);
        System.out.println(c.multiply(c).toString(16));
        for (int bits : new int[] {127, 128, 129, 2048, 4097, 6143, 6145, 20000}) {
            BigInteger x = allOnes(bits);
            BigInteger y = new BigInteger(bits, random);
            System.out.println(x.multiply(x).mod(allOnes(521)).toString(16));
            System.out.println(x.multiply(y).mod(allOnes(521)).toString(16));
            System.out.println(y.multiply(y).mod(allOnes(521)).toString(16));
        }
        // Operands of all ones carry through every limb, and leave equal limbs in the last subtraction.
        int[] lengths = {31, 32, 33, 63, 64, 65, 127, 128, 129, 191, 192, 193, 255, 256, 257, 382, 384, 512};
        BigInteger digest = BigInteger.ZERO;
        for (int m : lengths) {
            for (int b : lengths) {
                for (int e = 1; e <= 9; e++) {
                    BigInteger result = allOnes(b).modPow(ONE.shiftLeft(e), allOnes(m));
                    digest = digest.shiftLeft(1).xor(result).mod(allOnes(521));
                }
            }
            System.out.println(m + " " + digest.toString(16));
        }
        // Exponents on both sides of each window length.
        BigInteger modulus = allOnes(521);
        for (int bits : new int[] {1, 2, 5, 6, 7, 23, 24, 25, 79, 80, 81, 239, 240, 241, 671, 672, 673, 1791, 1792, 1793,
                4607, 4608, 4609}) {
            BigInteger base = new BigInteger(500, random);
            System.out.println(bits + " " + modPow(base, allOnes(bits), modulus));
            System.out.println(bits + " " + modPow(base, new BigInteger(bits, random).setBit(bits - 1), modulus));
        }
        for (int n = 0; n < 400; n++) {
            int limit = n % 40 == 0 ? 2100 : n % 4 == 0 ? 520 : 160;
            BigInteger m = modulus(limit);
            BigInteger b = base(m);
            BigInteger e = exponent(Math.min(limit, 300));
            System.out.println(n + " " + modPow(b, e, m));
        }
        System.out.println(modPow(BigInteger.TEN, ONE, ONE));
        System.out.println(modPow(BigInteger.ZERO, BigInteger.ZERO, BigInteger.TEN));
        System.out.println(modPow(BigInteger.ZERO, ONE.negate(), ONE));
        System.out.println(modPow(BigInteger.TEN, ONE, BigInteger.ZERO));
        System.out.println(modPow(BigInteger.TEN, ONE, ONE.negate()));
        System.out.println(modPow(BigInteger.TWO, ONE.negate(), BigInteger.TEN));
    }
}
