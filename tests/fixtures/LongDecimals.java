import java.math.BigDecimal;
import java.text.ChoiceFormat;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Scanner;

/**
 * Every reader of a decimal numeral, given long runs of zeros with exponents that cancel them, at
 * lengths on both sides of the parser's limits, deciding digits far behind the point, and the
 * ends of the exponent.
 */
public class LongDecimals {
    static String zeros(int n) {
        return "0".repeat(n);
    }

    static String bits(double d) {
        return Long.toHexString(Double.doubleToLongBits(d));
    }

    static String bits(float f) {
        return Integer.toHexString(Float.floatToIntBits(f));
    }

    static void parsers(String name, String text) {
        System.out.println(name + " " + bits(Double.parseDouble(text)) + " "
                + bits(Float.parseFloat(text)) + " " + bits(Double.valueOf(text)) + " "
                + bits(Float.valueOf(text)) + " " + bits(new Double(text)) + " "
                + bits(new Float(text)));
    }

    static void scanner(String name, String text) {
        Scanner d = new Scanner(text).useLocale(Locale.US);
        Scanner f = new Scanner(text).useLocale(Locale.US);
        System.out.println(name + " scanner " + d.hasNextDouble() + " " + bits(d.nextDouble())
                + " " + f.hasNextFloat() + " " + bits(f.nextFloat()));
    }

    static void formats(String name, String text) {
        DecimalFormat plain = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.US));
        Number n = plain.parse(text, new java.text.ParsePosition(0));
        Number c = new ChoiceFormat("0#a").parse("a", new java.text.ParsePosition(0));
        System.out.println(name + " format " + bits(n.doubleValue()) + " " + c);
        ChoiceFormat choice = new ChoiceFormat(text + "#x");
        System.out.println(name + " choice " + bits(choice.getLimits()[0]));
    }

    static void big(String name, String text) {
        BigDecimal b = new BigDecimal(text);
        System.out.println(name + " big " + bits(b.doubleValue()) + " " + bits(b.floatValue()));
    }

    /** Each tie between two neighbours, and a hair to either side of it, at both precisions. */
    static void ties() {
        BigDecimal two = BigDecimal.valueOf(2);
        BigDecimal hair = BigDecimal.ONE.scaleByPowerOfTen(-1300);
        double[] doubles = {1, Math.nextUp(1.0), Double.MIN_VALUE, 3 * Double.MIN_VALUE,
            Math.nextDown(Double.MIN_NORMAL), Double.MIN_NORMAL, 0x1p-1060, 0x1p60, 1e300,
            Math.nextDown(Double.MAX_VALUE), Double.MAX_VALUE, 0.1, 100};
        for (double d : doubles) {
            BigDecimal tie = new BigDecimal(d).add(new BigDecimal(Math.ulp(d)).divide(two));
            around("tie " + bits(d), tie, hair);
        }
        float[] floats = {1, Math.nextUp(1f), Float.MIN_VALUE, 3 * Float.MIN_VALUE,
            Math.nextDown(Float.MIN_NORMAL), Float.MIN_NORMAL, 0x1p-140f, 0x1p60f, 1e30f,
            Math.nextDown(Float.MAX_VALUE), Float.MAX_VALUE, 0.1f, 100};
        for (float f : floats) {
            BigDecimal tie = new BigDecimal(f).add(new BigDecimal((double) Math.ulp(f)).divide(two));
            around("float tie " + bits(f), tie, hair);
        }
        around("half of the least", new BigDecimal(Double.MIN_VALUE).divide(two), hair);
        around("half of the least float", new BigDecimal(Float.MIN_VALUE).divide(two), hair);
    }

    static void around(String name, BigDecimal tie, BigDecimal hair) {
        BigDecimal[] values = {tie.subtract(hair), tie, tie.add(hair)};
        for (BigDecimal v : values) {
            for (BigDecimal signed : new BigDecimal[] {v, v.negate()}) {
                System.out.println(name + " " + bits(signed.doubleValue()) + " "
                        + bits(signed.floatValue()) + " "
                        + bits(Double.parseDouble(signed.toString())) + " "
                        + bits(Float.parseFloat(signed.toString())));
            }
        }
    }

    public static void main(String[] args) {
        ties();
        String half = "1.00000000000000011102230246251565404236316680908203125";
        String floatHalf = "1.000000059604644775390625";
        int[] lengths = {0, 1, 17, 700, 750, 767, 768, 769, 799, 800, 801, 1100, 19999, 65535,
            65536, 70000, 655359, 655360, 700000, 2000000};
        for (int n : lengths) {
            String z = zeros(n);
            String[][] cases = {
                {"whole", "1" + z + "e-" + n},
                {"fraction", "0." + z + "1e" + (n + 1)},
                {"signed", "-25" + z + ".5e-" + n},
                {"leading", z + "3." + z + "e+0"},
                {"half", half + z},
                {"above half", half + z + "1"},
                {"float half", floatHalf + z},
                {"above float half", floatHalf + z + "1"},
                {"zero", "0." + z},
                {"zero scaled", z + "0e999999999999"},
                {"huge", "1" + z},
                {"tiny", "0." + z + "1"},
                {"suffix", " +1" + z + "e-" + n + "d "},
            };
            for (String[] c : cases) {
                parsers(n + " " + c[0], c[1]);
            }
            // The other readers build the number themselves, or match it with a pattern first.
            if (n <= 1100 || n == 70000) {
                for (String[] c : cases) {
                    if (c[0].equals("suffix") || c[0].equals("zero scaled")) {
                        continue;
                    }
                    String name = n + " " + c[0];
                    scanner(name, c[1]);
                    formats(name, c[1]);
                    if (n <= 1100) {
                        big(name, c[1]);
                    }
                }
            }
        }
        String[] exponents = {"308", "309", "-323", "-324", "-325", "38", "39", "-45", "-46", "99999",
            "100000", "100001", "-100001", "2147483647", "-2147483648", "4294967296",
            "9223372036854775807", "-9223372036854775809", "99999999999999999999999999",
            "-99999999999999999999999999", "000000000000000000000000000001"};
        for (String e : exponents) {
            parsers("one e" + e, "1e" + e);
            parsers("zero e" + e, "0e" + e);
            parsers("long one e" + e, "1." + zeros(900) + "e" + e);
            parsers("long zero e" + e, zeros(900) + "e" + e);
        }
        for (int e : new int[] {99999, 100000, 100001, 150000}) {
            parsers("cancelled up " + e, "0." + zeros(e - 1) + "1e" + e);
            parsers("cancelled down " + e, "1" + zeros(e) + "e-" + e);
        }
        for (int n : new int[] {10, 765, 766, 767, 768, 769, 2000}) {
            String z = zeros(n);
            for (String bad : new String[] {"1" + z + "e", "1" + z + "e+", "1" + z + ".1.",
                    "1" + z + "x", "1" + z + "e1.0", "." + "e" + z, "e1" + z, "." + z + "-",
                    "." + z, z + ".", "1e+" + z, "1e-" + z + "1", "- 1" + z, "-+1" + z,
                    "Infinity" + z, z + "d", z + "dd"}) {
                String result;
                try {
                    result = bits(Double.parseDouble(bad)) + " " + bits(Float.parseFloat(bad));
                } catch (NumberFormatException e) {
                    result = "NumberFormatException " + e.getMessage().length();
                }
                System.out.println("form " + n + " " + bad.length() + " " + result);
            }
        }
        parsers("hex", "0x1" + zeros(70000) + "p-280000");
        parsers("hex fraction", "0x0." + zeros(70000) + "1p280004");
    }
}
