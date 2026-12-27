import java.text.ParsePosition;
import java.time.format.*;
import java.time.temporal.*;
import static java.time.temporal.ChronoField.*;
import java.util.*;

/**
 * Parsing a fraction: appendFraction with each minimum width and the maximum widths next to it and
 * 9, with and without a decimal point, strict and lenient, with text before, between and after it,
 * next to numeric values and to another fraction; and the letter S in patterns under each resolver
 * style.
 */
public class FractionParsing {
    static final String[] DIGITS = {"", "1", "12", "123", "1234", "12345", "123456", "123456789", "1234567890",
        "123456789012"};

    static String unresolved(DateTimeFormatter f, String text) {
        ParsePosition p = new ParsePosition(0);
        try {
            TemporalAccessor t = f.parseUnresolved(text, p);
            if (t == null) return "!" + p.getErrorIndex();
            StringBuilder out = new StringBuilder().append(p.getIndex());
            for (ChronoField c : new ChronoField[] {YEAR, HOUR_OF_DAY, MINUTE_OF_HOUR, SECOND_OF_MINUTE, NANO_OF_SECOND}) {
                if (t.isSupported(c)) out.append(',').append(t.getLong(c));
            }
            return out.toString();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String parse(DateTimeFormatter f, String text) {
        try {
            return f.parse(text).toString().replaceAll(".*resolved to ", "");
        } catch (DateTimeParseException e) {
            return "!" + e.getErrorIndex();
        }
    }

    interface Build { void add(DateTimeFormatterBuilder b); }

    /** Parses every input with the formatter and prints one line for them all. */
    static void walk(String name, Build build, List<String> inputs) {
        // Strict parsing, the default, and lenient; a resolver style changes nothing before resolving.
        for (int lenient = 0; lenient < 2; lenient++) {
            DateTimeFormatterBuilder b = new DateTimeFormatterBuilder();
            if (lenient == 1) b.parseLenient();
            build.add(b);
            DateTimeFormatter f = b.toFormatter(Locale.ROOT);
            StringBuilder out = new StringBuilder(name).append(lenient == 1 ? " lenient" : "").append(':');
            for (String text : inputs) out.append(' ').append(text).append('=').append(unresolved(f, text));
            System.out.println(out);
        }
    }

    static List<String> around(String before, String after) {
        List<String> out = new ArrayList<>();
        for (String d : DIGITS) {
            out.add(before + d + after);
            out.add(before + "." + d + after);
        }
        out.add(before);
        out.add(before + "x");
        out.add(before + "-1" + after);
        out.add(before + "+1" + after);
        return out;
    }

    public static void main(String[] args) {
        for (int min = 0; min <= 9; min++) {
            for (int max = Math.max(1, min); max <= 9; max++) {
                if (max > min + 2 && max != 9) continue;
                for (boolean point : new boolean[] {false, true}) {
                    int lo = min, hi = max;
                    Build fraction = b -> b.appendFraction(NANO_OF_SECOND, lo, hi, point);
                    String n = min + "," + max + (point ? "." : "");
                    walk("alone " + n, fraction, around("", ""));
                    walk("x F " + n, b -> { b.appendLiteral('x'); fraction.add(b); }, around("x", ""));
                    walk("F x " + n, b -> { fraction.add(b); b.appendLiteral('x'); }, around("", "x"));
                    walk("H-F'x' " + n, b -> { b.appendValue(HOUR_OF_DAY).appendLiteral('-'); fraction.add(b);
                        b.appendLiteral('x'); }, around("3-", "x"));
                    walk("H F " + n, b -> { b.appendValue(HOUR_OF_DAY); fraction.add(b); }, around("", ""));
                    walk("H2 F " + n, b -> { b.appendValue(HOUR_OF_DAY, 2); fraction.add(b); }, around("", ""));
                    walk("Y F x " + n, b -> { b.appendValue(YEAR); fraction.add(b); b.appendLiteral('x'); },
                            around("", "x"));
                    walk("H F m2 " + n, b -> { b.appendValue(HOUR_OF_DAY); fraction.add(b);
                        b.appendValue(MINUTE_OF_HOUR, 2); }, around("", ""));
                    walk("Y m2 F s2 " + n, b -> { b.appendValue(YEAR).appendValue(MINUTE_OF_HOUR, 2); fraction.add(b);
                        b.appendValue(SECOND_OF_MINUTE, 2); }, around("", ""));
                    walk("H F m " + n, b -> { b.appendValue(HOUR_OF_DAY); fraction.add(b);
                        b.appendValue(MINUTE_OF_HOUR); }, around("", ""));
                    walk("H F s2 m " + n, b -> { b.appendValue(HOUR_OF_DAY); fraction.add(b);
                        b.appendValue(SECOND_OF_MINUTE, 2); b.appendValue(MINUTE_OF_HOUR); }, around("", ""));
                    walk("H pad F " + n, b -> { b.appendValue(HOUR_OF_DAY); b.padNext(9); fraction.add(b); },
                            around("", ""));
                    walk("H 'x' F s2 " + n, b -> { b.appendValue(HOUR_OF_DAY).appendLiteral('x'); fraction.add(b);
                        b.appendValue(SECOND_OF_MINUTE, 2); }, around("1x", ""));
                    walk("F F " + n, b -> { fraction.add(b); fraction.add(b); }, around("", ""));
                    walk("H F F " + n, b -> { b.appendValue(HOUR_OF_DAY); fraction.add(b); fraction.add(b); }, around("", ""));
                    walk("F H " + n, b -> { fraction.add(b); b.appendValue(HOUR_OF_DAY); }, around("", ""));
                    walk("F H2 " + n, b -> { fraction.add(b); b.appendValue(HOUR_OF_DAY, 2); }, around("", ""));
                    walk("opt " + n, b -> { b.appendValue(HOUR_OF_DAY, 2).optionalStart(); fraction.add(b);
                        b.optionalEnd().appendLiteral('x'); }, around("12", "x"));
                }
            }
        }
        for (int count = 1; count <= 9; count++) {
            String s = "S".repeat(count);
            for (String pattern : new String[] {s, "H-" + s + "'x'", "H" + s, "HHmmss" + s, "y" + s, "ss." + s + "X"}) {
                DateTimeFormatter f = DateTimeFormatter.ofPattern(pattern, Locale.ROOT);
                List<String> inputs = around(pattern.startsWith("H-") ? "3-" : pattern.startsWith("HH") ? "010203" : "",
                        pattern.contains("'x'") ? "x" : pattern.endsWith("X") ? "Z" : "");
                for (ResolverStyle style : ResolverStyle.values()) {
                    DateTimeFormatter g = f.withResolverStyle(style);
                    StringBuilder out = new StringBuilder(pattern).append(' ').append(style).append(':');
                    for (String text : inputs) out.append(' ').append(text).append('=').append(parse(g, text));
                    System.out.println(out);
                }
            }
        }
        for (Object field : new Object[] {SECOND_OF_MINUTE, MILLI_OF_SECOND, HOUR_OF_DAY, IsoFields.QUARTER_OF_YEAR}) {
            walk("field " + field, b -> b.appendValue(YEAR).appendFraction((TemporalField) field, 2, 2, false),
                    around("", ""));
        }
    }
}
