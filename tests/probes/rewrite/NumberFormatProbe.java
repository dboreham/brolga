import java.math.BigInteger;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/** What {@code NumberFormat.format(Object, ...)} hands to which method of a subclass. */
public class NumberFormatProbe {
    static final class Told extends NumberFormat {
        @Override
        public StringBuffer format(double n, StringBuffer b, FieldPosition p) {
            return new StringBuffer(b).append("double " + n);
        }

        @Override
        public StringBuffer format(long n, StringBuffer b, FieldPosition p) {
            return new StringBuffer(b).append("long " + n);
        }

        @Override
        public Number parse(String s, ParsePosition p) {
            return null;
        }
    }

    @SuppressWarnings("serial")
    static final class Said extends Number {
        @Override
        public int intValue() {
            System.out.print("[intValue]");
            return 1;
        }

        @Override
        public long longValue() {
            System.out.print("[longValue]");
            return 2;
        }

        @Override
        public float floatValue() {
            System.out.print("[floatValue]");
            return 3;
        }

        @Override
        public double doubleValue() {
            System.out.print("[doubleValue]");
            return 4;
        }
    }

    @SuppressWarnings("serial")
    static final class Claims extends BigInteger {
        final int length;

        Claims(String value, int length) {
            super(value);
            this.length = length;
        }

        @Override
        public int bitLength() {
            System.out.print("[bitLength]");
            return length;
        }

        @Override
        public long longValue() {
            System.out.print("[longValue]");
            return 7;
        }

        @Override
        public double doubleValue() {
            System.out.print("[doubleValue]");
            return 8;
        }
    }

    public static void main(String[] args) {
        Object[] values = {(byte) -1, (short) 2, 3, 4L, 'c', true, "5", null, new Object(),
            new AtomicInteger(6), new AtomicLong(7), new LongAdder(), new DoubleAdder(), 1.5f, 2.5,
            new java.math.BigDecimal("3"), BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE),
            BigInteger.ONE.shiftLeft(63), BigInteger.ONE.shiftLeft(63).negate().subtract(BigInteger.ONE),
            new Said(), new Claims("99999999999999999999", 63), new Claims("5", 64)};
        for (Object value : values) {
            String label = value == null ? "null" : value.getClass().getSimpleName();
            try {
                StringBuffer given = new StringBuffer("pre:");
                StringBuffer got = new Told().format(value, given, new FieldPosition(0));
                System.out.println(label + ": " + got + " same=" + (got == given));
            } catch (RuntimeException e) {
                System.out.println(label + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
            }
        }
    }
}
