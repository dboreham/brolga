import java.io.*;
import java.math.*;
import java.text.*;
import java.util.*;

public class DecimalFormatCalls {
    static final List<String> calls = new ArrayList<>();
    static final Set<String> asked = new TreeSet<>();
    static boolean on;

    /** A call that does something: compared in order, with what it was given. */
    static void log(String s) {
        if (on) calls.add(s);
    }

    /**
     * A question: which ones are asked is compared, not how often or in what order, which is the
     * JDK's own loop.
     */
    static void ask(String s) {
        if (on) asked.add(s);
    }

    static class Logged extends DecimalFormat {
        Logged(String p) { super(p, DecimalFormatSymbols.getInstance(Locale.US)); }
        Logged() { super(); }
        Logged(String p, int one) { super(p); }

        @Override public void applyPattern(String p) { log("applyPattern"); super.applyPattern(p); }
        @Override public void applyLocalizedPattern(String p) { log("applyLocalizedPattern"); super.applyLocalizedPattern(p); }
        @Override public String toPattern() { log("toPattern"); return super.toPattern(); }
        @Override public String toLocalizedPattern() { log("toLocalizedPattern"); return super.toLocalizedPattern(); }
        @Override public StringBuffer format(long n, StringBuffer b, FieldPosition p) {
            log("format(long " + n + ", [" + b + "], " + p.getBeginIndex() + ".." + p.getEndIndex() + ")");
            return super.format(n, b, p);
        }
        @Override public StringBuffer format(double n, StringBuffer b, FieldPosition p) {
            log("format(double " + n + ", [" + b + "], " + p.getBeginIndex() + ".." + p.getEndIndex() + ")");
            return super.format(n, b, p);
        }
        @Override public AttributedCharacterIterator formatToCharacterIterator(Object o) { log("formatToCharacterIterator"); return super.formatToCharacterIterator(o); }
        @Override public Number parse(String s, ParsePosition p) { log("parse(String, ParsePosition)"); return super.parse(s, p); }
        @Override public Number parse(String s) throws ParseException { log("parse(String)"); return super.parse(s); }
        @Override public Object parseObject(String s) throws ParseException { log("parseObject(String)"); return super.parseObject(s); }
        @Override public DecimalFormatSymbols getDecimalFormatSymbols() { ask("getDecimalFormatSymbols"); return super.getDecimalFormatSymbols(); }
        @Override public void setDecimalFormatSymbols(DecimalFormatSymbols s) { log("setDecimalFormatSymbols"); super.setDecimalFormatSymbols(s); }
        @Override public String getPositivePrefix() { ask("getPositivePrefix"); return super.getPositivePrefix(); }
        @Override public void setPositivePrefix(String s) { log("setPositivePrefix"); super.setPositivePrefix(s); }
        @Override public String getNegativePrefix() { ask("getNegativePrefix"); return super.getNegativePrefix(); }
        @Override public void setNegativePrefix(String s) { log("setNegativePrefix"); super.setNegativePrefix(s); }
        @Override public String getPositiveSuffix() { ask("getPositiveSuffix"); return super.getPositiveSuffix(); }
        @Override public void setPositiveSuffix(String s) { log("setPositiveSuffix"); super.setPositiveSuffix(s); }
        @Override public String getNegativeSuffix() { ask("getNegativeSuffix"); return super.getNegativeSuffix(); }
        @Override public void setNegativeSuffix(String s) { log("setNegativeSuffix"); super.setNegativeSuffix(s); }
        @Override public int getMultiplier() { ask("getMultiplier"); return super.getMultiplier(); }
        @Override public void setMultiplier(int v) { log("setMultiplier"); super.setMultiplier(v); }
        @Override public int getGroupingSize() { ask("getGroupingSize"); return super.getGroupingSize(); }
        @Override public void setGroupingSize(int v) { log("setGroupingSize"); super.setGroupingSize(v); }
        @Override public boolean isGroupingUsed() { ask("isGroupingUsed"); return super.isGroupingUsed(); }
        @Override public void setGroupingUsed(boolean v) { log("setGroupingUsed " + v); super.setGroupingUsed(v); }
        @Override public boolean isDecimalSeparatorAlwaysShown() { ask("isDecimalSeparatorAlwaysShown"); return super.isDecimalSeparatorAlwaysShown(); }
        @Override public void setDecimalSeparatorAlwaysShown(boolean v) { log("setDecimalSeparatorAlwaysShown"); super.setDecimalSeparatorAlwaysShown(v); }
        @Override public boolean isParseBigDecimal() { ask("isParseBigDecimal"); return super.isParseBigDecimal(); }
        @Override public void setParseBigDecimal(boolean v) { log("setParseBigDecimal"); super.setParseBigDecimal(v); }
        @Override public boolean isParseIntegerOnly() { ask("isParseIntegerOnly"); return super.isParseIntegerOnly(); }
        @Override public void setParseIntegerOnly(boolean v) { log("setParseIntegerOnly"); super.setParseIntegerOnly(v); }
        @Override public int getMaximumIntegerDigits() { ask("getMaximumIntegerDigits"); return super.getMaximumIntegerDigits(); }
        @Override public void setMaximumIntegerDigits(int v) { log("setMaximumIntegerDigits " + v); super.setMaximumIntegerDigits(v); }
        @Override public int getMinimumIntegerDigits() { ask("getMinimumIntegerDigits"); return super.getMinimumIntegerDigits(); }
        @Override public void setMinimumIntegerDigits(int v) { log("setMinimumIntegerDigits " + v); super.setMinimumIntegerDigits(v); }
        @Override public int getMaximumFractionDigits() { ask("getMaximumFractionDigits"); return super.getMaximumFractionDigits(); }
        @Override public void setMaximumFractionDigits(int v) { log("setMaximumFractionDigits " + v); super.setMaximumFractionDigits(v); }
        @Override public int getMinimumFractionDigits() { ask("getMinimumFractionDigits"); return super.getMinimumFractionDigits(); }
        @Override public void setMinimumFractionDigits(int v) { log("setMinimumFractionDigits " + v); super.setMinimumFractionDigits(v); }
        @Override public java.math.RoundingMode getRoundingMode() { ask("getRoundingMode"); return super.getRoundingMode(); }
        @Override public void setRoundingMode(java.math.RoundingMode m) { log("setRoundingMode"); super.setRoundingMode(m); }
        @Override public Currency getCurrency() { ask("getCurrency"); return super.getCurrency(); }
        @Override public void setCurrency(Currency c) { log("setCurrency"); super.setCurrency(c); }
        @Override public Object clone() { log("clone"); return super.clone(); }
        @Override public boolean equals(Object o) { ask("equals"); return super.equals(o); }
        @Override public int hashCode() { ask("hashCode"); return super.hashCode(); }
        @Override public String toString() { log("toString"); return super.toString(); }
    }

    interface Action { Object run() throws Exception; }

    static void call(String name, Action a) {
        calls.clear();
        asked.clear();
        on = true;
        String result;
        try {
            Object r = a.run();
            on = false;
            result = r instanceof AttributedCharacterIterator ? "iterator" : String.valueOf(r);
        } catch (Exception e) {
            on = false;
            result = e.getClass().getName() + ": " + e.getMessage();
        }
        on = false;
        System.out.println(name + " = " + result);
        for (String c : calls) System.out.println("    " + c);
        if (!asked.isEmpty()) System.out.println("    asked " + asked);
    }

    static String at(FieldPosition p) { return p.getBeginIndex() + ".." + p.getEndIndex(); }

    static class Odd extends Number {
        public int intValue() { log("Odd.intValue"); return 1; }
        public long longValue() { log("Odd.longValue"); return 2; }
        public float floatValue() { log("Odd.floatValue"); return 3; }
        public double doubleValue() { log("Odd.doubleValue"); return 4.5; }
    }

    /** Answers its digit getters itself; only a big value asks them. */
    static class Answers extends DecimalFormat {
        String which = "";
        Answers(String p) { super(p, DecimalFormatSymbols.getInstance(Locale.US)); }
        @Override public boolean isGroupingUsed() { return !which.equals("noGroup") && super.isGroupingUsed(); }
        @Override public int getGroupingSize() { return which.equals("size") ? 2 : super.getGroupingSize(); }
        @Override public int getMaximumIntegerDigits() { return which.equals("maxInt") ? 2 : super.getMaximumIntegerDigits(); }
        @Override public int getMinimumIntegerDigits() { return which.equals("minInt") ? 9 : super.getMinimumIntegerDigits(); }
        @Override public int getMaximumFractionDigits() { return which.equals("maxFrac") ? 1 : super.getMaximumFractionDigits(); }
        @Override public java.math.RoundingMode getRoundingMode() { return which.equals("mode") ? java.math.RoundingMode.DOWN : super.getRoundingMode(); }
        @Override public boolean isParseBigDecimal() { return which.equals("bigParse") || super.isParseBigDecimal(); }
    }

    static void answers() throws Exception {
        for (String which : new String[] {"noGroup", "size", "maxInt", "minInt", "maxFrac", "mode", "bigParse"}) {
            Answers a = new Answers("#,##0.###");
            a.which = which;
            System.out.println(which + " " + a.format(1234567L) + " " + a.format(-1234567.3456)
                    + " " + a.format((Object) 1234567.3456) + " " + a.format(BigInteger.TEN.pow(20))
                    + " " + a.format(new BigDecimal("-1234567.3456")) + " " + a.parse("12.5").getClass().getSimpleName());
        }
    }

    /** Logs what a constructor calls, and answers the one getter the exponent's digits come from. */
    static class Made extends DecimalFormat {
        Made(String p) { super(p, DecimalFormatSymbols.getInstance(Locale.US)); }
        @Override public void applyPattern(String p) { System.out.print(" applyPattern"); }
        @Override public void setMinimumIntegerDigits(int v) { System.out.print(" minInt " + v); super.setMinimumIntegerDigits(v); }
        @Override public void setMaximumIntegerDigits(int v) { System.out.print(" maxInt " + v); super.setMaximumIntegerDigits(v); }
        @Override public void setMinimumFractionDigits(int v) { System.out.print(" minFrac " + v); super.setMinimumFractionDigits(v); }
        @Override public void setMaximumFractionDigits(int v) { System.out.print(" maxFrac " + v); super.setMaximumFractionDigits(v); }
        @Override public int getMinimumIntegerDigits() { System.out.print(" asked->9"); return 9; }
        @Override public void setGroupingUsed(boolean v) { System.out.print(" grouping " + v); super.setGroupingUsed(v); }
        @Override public void setGroupingSize(int v) { System.out.print(" size " + v); super.setGroupingSize(v); }
        @Override public void setDecimalSeparatorAlwaysShown(boolean v) { System.out.print(" separator " + v); super.setDecimalSeparatorAlwaysShown(v); }
    }

    static void made() {
        for (String p : new String[] {"0", "#,##0.#", "0.##E0", "##0.#E0", "#E0", ".#E0", "00.0E00", "#.#E0",
                "##.#E0", "###.E0", "#.0E0", "##0E0", "#", ".", "#.", ".0", "", "0;(0)", "0%"}) {
            System.out.print("[" + p + "]");
            DecimalFormat made = new Made(p);
            System.out.println(" -> " + made.format(1234.5));
            System.out.print("  localized");
            made.applyLocalizedPattern(p);
            System.out.println();
        }
    }

    /**
     * Which classes are formatted as the long they hold, past 2^53 where a double would round, by
     * both formatting calls (tests/probes/DecimalFormatLongClasses.java).
     */
    static void longs() {
        long big = 9_007_199_254_740_993L;
        var adder = new java.util.concurrent.atomic.LongAdder();
        adder.add(big);
        var most = new java.util.concurrent.atomic.LongAccumulator(Math::max, 0);
        most.accumulate(big);
        Object[] numbers = {Byte.MIN_VALUE, Short.MIN_VALUE, Integer.MAX_VALUE, big,
            new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE),
            new java.util.concurrent.atomic.AtomicLong(big), adder, most, BigInteger.valueOf(big),
            new java.util.concurrent.atomic.AtomicLong() {
                @Override
                public double doubleValue() {
                    return 4.5;
                }
            }};
        DecimalFormat times = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        times.setMultiplier(1_000_000_007);
        for (Object n : numbers) {
            System.out.println(times.format(n));
            try {
                var it = times.formatToCharacterIterator(n);
                StringBuilder s = new StringBuilder();
                for (char c = it.first(); c != java.text.CharacterIterator.DONE; c = it.next()) {
                    s.append(c);
                }
                System.out.println(s);
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }

    /**
     * What {@code NumberFormat.format(Object, ...)} hands to a direct subclass, and that it returns
     * what that method returns (tests/probes/rewrite/NumberFormatProbe.java).
     */
    static void handedOn() {
        NumberFormat told = new NumberFormat() {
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
        };
        Object[] values = {(byte) -1, (short) 2, 3, 4L, 'c', true, "5", null,
            new java.util.concurrent.atomic.AtomicInteger(6), new java.util.concurrent.atomic.AtomicLong(7), 1.5f,
            BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE), BigInteger.ONE.shiftLeft(63),
            BigInteger.ONE.shiftLeft(63).negate().subtract(BigInteger.ONE), new Claims(63), new Claims(64)};
        for (Object value : values) {
            String label = value == null ? "null" : value.getClass().getSimpleName();
            try {
                StringBuffer given = new StringBuffer("pre:");
                StringBuffer got = told.format(value, given, new FieldPosition(0));
                System.out.println("handed on " + label + ": " + got + " same=" + (got == given));
            } catch (IllegalArgumentException e) {
                System.out.println("handed on " + label + ": " + e.getMessage());
            }
        }
    }

    /** A {@code BigInteger} that says how long it is, and which of its values are read. */
    @SuppressWarnings("serial")
    static final class Claims extends BigInteger {
        final int length;

        Claims(int length) {
            super("99999999999999999999");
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

    public static void main(String[] args) throws Exception {
        handedOn();
        call("new(pattern, symbols)", () -> { new Logged("#,##0.0%"); return ""; });
        call("new(pattern, symbols) empty", () -> { new Logged(""); return ""; });
        call("new()", () -> { new Logged(); return ""; });
        call("new(pattern)", () -> { new Logged("0.##E0", 1); return ""; });
        Logged f = new Logged("#,##0.###");
        Object[] numbers = {1, -2L, (short) 3, (byte) 4, 5.5, 6.5f, new BigDecimal("7.25"), BigInteger.valueOf(8),
            BigInteger.TEN.pow(30), new java.util.concurrent.atomic.AtomicInteger(9),
            new java.util.concurrent.atomic.AtomicLong(10), new java.util.concurrent.atomic.LongAdder(),
            new java.util.concurrent.atomic.DoubleAdder(), new Odd(), "text", null};
        for (Object n : numbers) {
            String label = n == null ? "null" : n instanceof Odd ? "Odd" : n.getClass().getSimpleName() + " " + n;
            call("format(Object) " + label, () -> f.format(n));
            call("format(Object, buffer, position) " + label, () -> {
                FieldPosition p = new FieldPosition(NumberFormat.INTEGER_FIELD);
                StringBuffer b = f.format(n, new StringBuffer("pre:"), p);
                return b + " " + at(p);
            });
            call("MessageFormat " + label, () -> {
                MessageFormat m = new MessageFormat("v={0}", Locale.US);
                m.setFormat(0, f);
                return m.format(new Object[] {n});
            });
            call("MessageFormat number element " + label, () -> {
                MessageFormat m = new MessageFormat("v={0,number,0.00}", Locale.US);
                m.setFormat(0, f);
                return m.format(new Object[] {n}, new StringBuffer(), new FieldPosition(MessageFormat.Field.ARGUMENT)).toString();
            });
            call("iterator " + label, () -> f.formatToCharacterIterator(n));
            call("MessageFormat iterator " + label, () -> {
                MessageFormat m = new MessageFormat("v={0}", Locale.US);
                m.setFormat(0, f);
                return m.formatToCharacterIterator(new Object[] {n});
            });
        }
        call("format(long)", () -> f.format(12L));
        call("format(int)", () -> f.format(12));
        call("format(double)", () -> new Logged("0.000").format(1.5));
        call("parse(String)", () -> f.parse("1,234.5"));
        call("parse(String) bad", () -> f.parse("x"));
        call("parse(String, position)", () -> f.parse("12", new ParsePosition(0)));
        call("parseObject(String)", () -> f.parseObject("12"));
        call("parseObject(String, position)", () -> f.parseObject("12", new ParsePosition(0)));
        call("toPattern", () -> f.toPattern());
        call("toLocalizedPattern", () -> f.toLocalizedPattern());
        call("applyPattern", () -> { f.applyPattern("#,##0.00"); return ""; });
        call("applyPattern empty", () -> { new Logged("0").applyPattern(""); return ""; });
        call("applyLocalizedPattern", () -> { f.applyLocalizedPattern("#,##0.00"); return ""; });
        call("getDecimalFormatSymbols", () -> f.getDecimalFormatSymbols().getDigit());
        call("setDecimalFormatSymbols", () -> { f.setDecimalFormatSymbols(DecimalFormatSymbols.getInstance(Locale.US)); return ""; });
        call("getPositivePrefix", () -> f.getPositivePrefix());
        call("setPositivePrefix", () -> { f.setPositivePrefix("+"); return ""; });
        call("getNegativePrefix", () -> f.getNegativePrefix());
        call("setNegativePrefix", () -> { f.setNegativePrefix("-"); return ""; });
        call("getPositiveSuffix", () -> f.getPositiveSuffix());
        call("setPositiveSuffix", () -> { f.setPositiveSuffix(""); return ""; });
        call("getNegativeSuffix", () -> f.getNegativeSuffix());
        call("setNegativeSuffix", () -> { f.setNegativeSuffix(""); return ""; });
        call("getMultiplier", () -> f.getMultiplier());
        call("setMultiplier", () -> { f.setMultiplier(1); return ""; });
        call("getGroupingSize", () -> f.getGroupingSize());
        call("setGroupingSize", () -> { f.setGroupingSize(3); return ""; });
        call("isGroupingUsed", () -> f.isGroupingUsed());
        call("setGroupingUsed", () -> { f.setGroupingUsed(true); return ""; });
        call("isDecimalSeparatorAlwaysShown", () -> f.isDecimalSeparatorAlwaysShown());
        call("setDecimalSeparatorAlwaysShown", () -> { f.setDecimalSeparatorAlwaysShown(false); return ""; });
        call("isParseBigDecimal", () -> f.isParseBigDecimal());
        call("setParseBigDecimal", () -> { f.setParseBigDecimal(false); return ""; });
        call("isParseIntegerOnly", () -> f.isParseIntegerOnly());
        call("setParseIntegerOnly", () -> { f.setParseIntegerOnly(false); return ""; });
        call("getMaximumIntegerDigits", () -> f.getMaximumIntegerDigits());
        call("setMaximumIntegerDigits", () -> { f.setMaximumIntegerDigits(30); return ""; });
        call("getMinimumIntegerDigits", () -> f.getMinimumIntegerDigits());
        call("setMinimumIntegerDigits", () -> { f.setMinimumIntegerDigits(1); return ""; });
        call("getMaximumFractionDigits", () -> f.getMaximumFractionDigits());
        call("setMaximumFractionDigits", () -> { f.setMaximumFractionDigits(2); return ""; });
        call("getMinimumFractionDigits", () -> f.getMinimumFractionDigits());
        call("setMinimumFractionDigits", () -> { f.setMinimumFractionDigits(1); return ""; });
        call("getRoundingMode", () -> f.getRoundingMode());
        call("setRoundingMode", () -> { f.setRoundingMode(java.math.RoundingMode.HALF_UP); return ""; });
        call("getCurrency", () -> f.getCurrency());
        call("setCurrency", () -> { f.setCurrency(Currency.getInstance("USD")); return ""; });
        call("clone", () -> { f.clone(); return ""; });
        Logged g = new Logged("#,##0.###");
        call("equals", () -> f.equals(g));
        call("equals self", () -> f.equals(f));
        call("equals plain", () -> new DecimalFormat("0").equals(f));
        call("hashCode", () -> { f.hashCode(); return ""; });
        call("toString", () -> f.toString());
        answers();
        made();
        longs();
    }
}
