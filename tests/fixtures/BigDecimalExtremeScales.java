import java.math.*;

/** BigDecimal at scales near the ends of int's range, where results must overflow or underflow with ArithmeticException. */
public class BigDecimalExtremeScales {
    static void run(String label, java.util.function.Supplier<Object> s) {
        String out;
        try {
            out = String.valueOf(s.get());
        } catch (Throwable e) {
            out = e.getClass().getSimpleName() + " " + e.getMessage();
        }
        System.out.println(label + ": " + (out.length() > 120 ? out.substring(0, 120) + "..." : out));
    }

    static String large(BigInteger v) {
        return v.signum() + " " + v.bitLength() + " " + v.getLowestSetBit() + " " + v.mod(BigInteger.valueOf(1_000_000_007))
                + " " + v.mod(BigInteger.valueOf(998_244_353));
    }

    public static void main(String[] args) {
        int[] scales = {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1000, -1, 0, 1, 1000, Integer.MAX_VALUE - 1, Integer.MAX_VALUE};
        String[] unscaled = {"0", "1", "-1", "7", "123456789", "9223372036854775807", "-9223372036854775808", "12345678901234567890123"};
        for (String u : unscaled) {
            for (int sc : scales) {
                BigDecimal a = new BigDecimal(new BigInteger(u), sc);
                String p = u + "@" + sc;
                run(p + " scale", () -> a.scale() + " " + a.precision() + " " + a.signum());
                run(p + " intValueExact", a::intValueExact);
                run(p + " longValueExact", a::longValueExact);
                run(p + " intValue", () -> a.intValue() + " " + a.longValue());
                run(p + " stripTrailingZeros", () -> a.stripTrailingZeros().scale());
                run(p + " movePointLeft 1", () -> a.movePointLeft(1).scale());
                run(p + " movePointRight 1", () -> a.movePointRight(1).scale());
                run(p + " scaleByPowerOfTen -1", () -> a.scaleByPowerOfTen(-1).scale());
                run(p + " setScale 0", () -> a.setScale(0, RoundingMode.DOWN));
                run(p + " add one scale", () -> a.add(BigDecimal.ONE).scale());
                run(p + " multiply", () -> a.multiply(a).scale());
                run(p + " unscaledValue", () -> a.unscaledValue().getClass().getName());
                if (Math.abs((long) sc) < 2000) {
                    run(p + " toString", a::toString);
                    run(p + " toPlainString", () -> a.toPlainString().length());
                }
                run(p + " round", () -> a.round(new MathContext(2)).scale());
                run(p + " subtract", () -> a.subtract(BigDecimal.TEN).scale());
                run(p + " multiply mc", () -> a.multiply(new BigDecimal("1.5"), new MathContext(2)).scale());
                run(p + " multiply ten", () -> a.multiply(new BigDecimal("1E+1")).scale());
                run(p + " setScale max", () -> a.setScale(Integer.MAX_VALUE, RoundingMode.DOWN).scale());
                run(p + " setScale min", () -> a.setScale(Integer.MIN_VALUE, RoundingMode.DOWN).scale());
                run(p + " movePointLeft -1", () -> a.movePointLeft(-1).scale());
                run(p + " movePointLeft max", () -> a.movePointLeft(Integer.MAX_VALUE).scale());
                run(p + " movePointRight min", () -> a.movePointRight(Integer.MIN_VALUE).scale());
                run(p + " mc constructor", () -> new BigDecimal(a.unscaledValue(), a.scale(), new MathContext(2)).scale());
                run(p + " compareTo one", () -> a.compareTo(BigDecimal.ONE));
            }
        }
        // Scales an int cannot hold the distance between, or only just: add and subtract still answer
        // when the operand with the smaller scale is zero.
        int[] apart = {Integer.MIN_VALUE, -10, 0, 10, Integer.MAX_VALUE};
        for (String u : new String[] {"0", "1"}) {
            for (String v : new String[] {"0", "2"}) {
                for (int s : apart) {
                    for (int t : apart) {
                        long distance = (long) s - t;
                        if (distance > Integer.MIN_VALUE && distance <= Integer.MAX_VALUE) {
                            continue;
                        }
                        BigDecimal a = new BigDecimal(new BigInteger(u), s);
                        BigDecimal b = new BigDecimal(new BigInteger(v), t);
                        run(u + "@" + s + " add " + v + "@" + t, () -> a.add(b).scale() + " " + a.add(b).unscaledValue());
                        run(u + "@" + s + " minus " + v + "@" + t,
                                () -> a.subtract(b).scale() + " " + a.subtract(b).unscaledValue());
                    }
                }
            }
        }
        for (String u : unscaled) {
            run(u + "@MAX divide", () -> new BigDecimal(new BigInteger(u), Integer.MAX_VALUE).divide(BigDecimal.TEN).scale());
        }
        run("valueOf(long, int) zero", () -> BigDecimal.valueOf(0, Integer.MIN_VALUE).scale());
        run("valueOf double", () -> BigDecimal.valueOf(1e-300) + " " + BigDecimal.valueOf(-0.0));
        run("new BigDecimal(char[])", () -> new BigDecimal("1e2147483647".toCharArray()).scale());
        run("new BigDecimal huge exp", () -> new BigDecimal("1e-2147483648").scale());
        run("new BigDecimal overflow exp", () -> new BigDecimal("1e2147483648"));
        run("BigDecimal(long)", () -> new BigDecimal(Long.MIN_VALUE).unscaledValue().getClass().getName());
        // Powers of ten of millions of digits. A power-of-two exponent keeps the run to squarings.
        run("toBigInteger -4194304", () -> large(new BigDecimal(BigInteger.ONE, -(1 << 22)).toBigInteger()));
        // Squares large enough to split, from odd and negative bases.
        for (String base : new String[] {"123456789012345678901234567890123456789", "-98765432109876543210987654321"}) {
            run("large square " + base, () -> large(new BigInteger(base).pow(1200)) + " " + large(new BigInteger(base).pow(1025)));
        }
        run("ONE.unscaledValue", () -> BigDecimal.ONE.unscaledValue().getClass().getName() + " " + BigDecimal.valueOf(5).unscaledValue().getClass().getName());
    }
}
