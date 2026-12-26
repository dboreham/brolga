import java.math.*;
import java.util.Arrays;

/** BigDecimal and BigInteger results whose size is at the edge of a long or of a 32-bit limb. */
public class BigNumberEdges {
    public static void main(String[] args) {
        products();
        roots();
        primes();
    }

    /** Products of powers of two of both signs, around 2^63, and the methods that multiply. */
    static void products() {
        for (int i = 0; i <= 63; i++) {
            for (int j = 62 - i; j <= 65 - i; j++) {
                if (j < 0) {
                    continue;
                }
                for (int signs = 0; signs < 4; signs++) {
                    BigInteger a = BigInteger.ONE.shiftLeft(i);
                    BigInteger b = BigInteger.ONE.shiftLeft(j);
                    BigDecimal x = new BigDecimal(signs % 2 == 0 ? a.negate() : a);
                    BigDecimal y = new BigDecimal(signs < 2 ? b.negate() : b, 1);
                    BigDecimal p = x.multiply(y);
                    System.out.println(x + " * " + y + " = " + p + " " + x.multiply(y, MathContext.DECIMAL64)
                            + " " + p.remainder(y) + " " + Arrays.toString(p.divideAndRemainder(y)));
                }
            }
            BigDecimal m = BigDecimal.valueOf(Long.MIN_VALUE >> (63 - i));
            System.out.println(m.pow(2) + " " + m.pow(2, MathContext.DECIMAL128) + " " + m.pow(3));
        }
        System.out.println(new BigDecimal("-9223372036854775808").multiply(new BigDecimal("-0.1")));
        System.out.println(new BigDecimal("9223372036854775808").remainder(new BigDecimal("-92233720368547.75808")));
    }

    /** Roots next to powers of two times powers of ten, and next to squares near 2^63. */
    static void roots() {
        for (int bits = 1; bits <= 130; bits++) {
            for (int d = -1; d <= 1; d++) {
                for (int tens = 0; tens <= 24; tens += 3) {
                    BigInteger v = BigInteger.ONE.shiftLeft(bits).add(BigInteger.valueOf(d))
                            .multiply(BigInteger.TEN.pow(tens));
                    System.out.println(v + " " + v.sqrt() + " " + Arrays.toString(v.sqrtAndRemainder()));
                }
            }
        }
        for (long k = 3037000490L; k <= 3037000510L; k++) {
            BigInteger square = BigInteger.valueOf(k).pow(2);
            for (int d = -1; d <= 1; d++) {
                System.out.println(square.add(BigInteger.valueOf(d)).sqrt());
            }
        }
        System.out.println(new BigInteger("18014398509481985000000000000000000").sqrt());
        System.out.println(new BigDecimal("4503599627370497").sqrt(new MathContext(17, RoundingMode.CEILING)));
    }

    /** Prime searches that start below a power of 2^32 and end above it. */
    static void primes() {
        for (int bits = 32; bits <= 160; bits += 32) {
            BigInteger limit = BigInteger.ONE.shiftLeft(bits);
            for (int below : new int[] {200, 5, 1}) {
                System.out.println(limit.subtract(BigInteger.valueOf(below)).nextProbablePrime());
            }
        }
    }
}
