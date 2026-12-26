import java.math.BigInteger;
import java.text.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Which Number classes DecimalFormat formats as the long they hold, told apart beyond 2^53. */
public class DecimalFormatLongClasses {
    static final long BIG = 9_007_199_254_740_993L;

    static class Split extends Number {
        public int intValue() {
            return 1;
        }

        public long longValue() {
            return 2;
        }

        public float floatValue() {
            return 3.5f;
        }

        public double doubleValue() {
            return 4.5;
        }
    }

    static class SubAtomicInteger extends AtomicInteger {
        public long longValue() {
            return 2;
        }

        public double doubleValue() {
            return 4.5;
        }
    }

    static class SubAtomicLong extends AtomicLong {
        public long longValue() {
            return 2;
        }

        public double doubleValue() {
            return 4.5;
        }
    }

    static class SubBigInteger extends BigInteger {
        SubBigInteger(String s) {
            super(s);
        }

        public long longValue() {
            return 2;
        }

        public double doubleValue() {
            return 4.5;
        }
    }

    static void show(String name, Object value) {
        DecimalFormat plain = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        DecimalFormat times = (DecimalFormat) plain.clone();
        times.setMultiplier(1_000_000_007);
        for (DecimalFormat f : new DecimalFormat[] {plain, times}) {
            String formatted;
            String iterated;
            try {
                formatted = f.format(value);
            } catch (RuntimeException e) {
                formatted = e.toString();
            }
            try {
                StringBuilder s = new StringBuilder();
                var it = f.formatToCharacterIterator(value);
                for (char c = it.first(); c != '\uffff'; c = it.next()) {
                    s.append(c);
                }
                iterated = s.toString();
            } catch (RuntimeException e) {
                iterated = e.toString();
            }
            System.out.println(name + " x" + f.getMultiplier() + ": format " + formatted + " | iterator " + iterated);
        }
    }

    public static void main(String[] args) {
        show("Byte", Byte.MIN_VALUE);
        show("Short", Short.MIN_VALUE);
        show("Integer", Integer.MAX_VALUE);
        show("Long", BIG);
        show("AtomicInteger", new AtomicInteger(Integer.MAX_VALUE));
        show("AtomicLong", new AtomicLong(BIG));
        LongAdder adder = new LongAdder();
        adder.add(BIG);
        show("LongAdder", adder);
        LongAccumulator max = new LongAccumulator(Math::max, 0);
        max.accumulate(BIG);
        show("LongAccumulator", max);
        DoubleAdder sum = new DoubleAdder();
        sum.add(2.5);
        show("DoubleAdder", sum);
        DoubleAccumulator most = new DoubleAccumulator(Math::max, 0);
        most.accumulate(2.5);
        show("DoubleAccumulator", most);
        show("BigInteger", BigInteger.valueOf(BIG));
        show("BigInteger min", BigInteger.valueOf(Long.MIN_VALUE));
        show("BigInteger 2^63", BigInteger.ONE.shiftLeft(63));
        show("Split", new Split());
        show("SubAtomicInteger", new SubAtomicInteger());
        show("SubAtomicLong", new SubAtomicLong());
        show("SubBigInteger", new SubBigInteger("9007199254740993"));
        show("SubBigInteger wide", new SubBigInteger("18446744073709551617"));
        show("null", null);
        show("String", "1");
    }
}
