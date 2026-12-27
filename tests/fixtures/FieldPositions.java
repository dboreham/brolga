import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.*;
import java.util.*;

/**
 * What every format that takes a FieldPosition leaves in it: the field constants -2 to 19, each
 * Format.Field with and without a constant, an unknown field, fresh and used positions and null.
 * POSITION_STEP=n gives each call every nth position, starting one further each time.
 */
public class FieldPositions {
    static final class OwnField extends Format.Field {
        OwnField() { super("own"); }
    }

    static final int STEP = Integer.parseInt(System.getenv().getOrDefault("POSITION_STEP", "1"));
    static int calls;

    static List<FieldPosition> positions() {
        List<FieldPosition> all = new ArrayList<>();
        for (int i = -2; i <= 19; i++) all.add(new FieldPosition(i));
        Format.Field[] attributes = {
            DateFormat.Field.ERA, DateFormat.Field.YEAR, DateFormat.Field.MONTH, DateFormat.Field.HOUR_OF_DAY0,
            DateFormat.Field.HOUR_OF_DAY1, DateFormat.Field.MINUTE, DateFormat.Field.SECOND,
            DateFormat.Field.MILLISECOND, DateFormat.Field.DAY_OF_WEEK, DateFormat.Field.DAY_OF_MONTH,
            DateFormat.Field.DAY_OF_YEAR, DateFormat.Field.DAY_OF_WEEK_IN_MONTH, DateFormat.Field.WEEK_OF_YEAR,
            DateFormat.Field.WEEK_OF_MONTH, DateFormat.Field.AM_PM, DateFormat.Field.HOUR0, DateFormat.Field.HOUR1,
            DateFormat.Field.TIME_ZONE,
            NumberFormat.Field.SIGN, NumberFormat.Field.INTEGER, NumberFormat.Field.FRACTION,
            NumberFormat.Field.EXPONENT, NumberFormat.Field.EXPONENT_SIGN, NumberFormat.Field.EXPONENT_SYMBOL,
            NumberFormat.Field.DECIMAL_SEPARATOR, NumberFormat.Field.GROUPING_SEPARATOR, NumberFormat.Field.PERCENT,
            NumberFormat.Field.PERMILLE, NumberFormat.Field.CURRENCY, MessageFormat.Field.ARGUMENT, new OwnField()};
        for (Format.Field f : attributes) {
            all.add(new FieldPosition(f));
            for (int i : new int[] {0, 1, 15}) all.add(new FieldPosition(f, i));
        }
        all.add(new FieldPosition((Format.Field) null));
        all.add(new FieldPosition(null, 1));
        return all;
    }

    interface Call { Object run(StringBuffer to, FieldPosition p); }

    static void walk(String name, Call call) {
        StringBuilder out = new StringBuilder(name).append(':');
        List<FieldPosition> all = positions();
        String text = null;
        for (int used = 0; used < 2; used++) {
            out.append(used == 0 ? " fresh" : "\n  used");
            all = positions();
            for (int n = calls++ % STEP; n < all.size(); n += STEP) {
                FieldPosition p = all.get(n);
                if (used == 1) { p.setBeginIndex(90); p.setEndIndex(91); }
                StringBuffer to = new StringBuffer("> ");
                try {
                    text = call.run(to, p).toString();
                    int b = p.getBeginIndex(), e = p.getEndIndex();
                    if (b != 0 || e != 0) out.append(' ').append(n).append('=').append(b).append('-').append(e);
                } catch (RuntimeException x) {
                    out.append(' ').append(n).append('!').append(x.getClass().getSimpleName()).append('|').append(to);
                    break;
                }
            }
        }
        System.out.println(out.append("\n  text ").append(text));
        try {
            StringBuffer to = new StringBuffer("> ");
            System.out.println("  null position " + call.run(to, null));
        } catch (RuntimeException x) {
            System.out.println("  null position " + x.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.US);
        Date date = new Date(1234567890123L);
        String all = "G y Y M L w W D d F E u a H k K h m s S z Z X";
        for (String pattern : new String[] {all, "yyyy GG yyyy", "HH:mm", "'x'", "", "MMMM EEEE zzzz XXX"}) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            walk("date " + pattern, (to, p) -> f.format(date, to, p));
        }
        SimpleDateFormat s = new SimpleDateFormat("h a z", Locale.US);
        walk("date object Date", (to, p) -> s.format((Object) date, to, p));
        walk("date object Long", (to, p) -> s.format((Object) 5L, to, p));
        walk("date object bad", (to, p) -> s.format((Object) "x", to, p));
        walk("date null date", (to, p) -> s.format((Date) null, to, p));
        DateFormat instance = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.FULL, Locale.US);
        walk("date instance", (to, p) -> instance.format(date, to, p));

        String[] patterns = {"#,##0.###", "0.000E00", "-#%", "\u00a4#,##0.00;(\u00a4#)", "0\u2030", "'a'#'b'", "#.", "0.#", ".##"};
        Object[] numbers = {0L, -1234567L, 1234.5, -0.0, 0.5, 1e-7, Double.NaN, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, new BigDecimal("-12345.678"), new BigInteger("123456789012345678901234567890"),
            BigInteger.TEN, 7, "x", null};
        for (String pattern : patterns) {
            DecimalFormat f = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
            for (Object n : numbers) {
                walk("decimal " + pattern + " object " + n, (to, p) -> f.format(n, to, p));
                if (n instanceof Long l) walk("decimal " + pattern + " long " + l, (to, p) -> f.format(l.longValue(), to, p));
                if (n instanceof Double d) walk("decimal " + pattern + " double " + d, (to, p) -> f.format(d.doubleValue(), to, p));
            }
        }
        NumberFormat[] made = {NumberFormat.getInstance(Locale.US), NumberFormat.getIntegerInstance(Locale.US),
            NumberFormat.getPercentInstance(Locale.US), NumberFormat.getCurrencyInstance(Locale.US)};
        for (NumberFormat f : made) {
            walk("instance long", (to, p) -> f.format(-1234L, to, p));
            walk("instance double", (to, p) -> f.format(1234.25, to, p));
        }

        ChoiceFormat c = new ChoiceFormat("0#none|1#one|2#many");
        walk("choice double", (to, p) -> c.format(1.0, to, p));
        walk("choice long", (to, p) -> c.format(2L, to, p));
        walk("choice object", (to, p) -> c.format((Object) 5, to, p));
        walk("choice object bad", (to, p) -> c.format((Object) "x", to, p));

        String[] messages = {"a {0} b {1}", "{1,number} {0}", "{0}{0}", "none", "", "{2} {0}", "{0,date} {0,number}",
            "{0,choice,0#no|1#{0,number}}", "{3} then {0}", "{1} then {0}"};
        Object[][] arguments = {{3, "s"}, {null, ""}, {"", "t"}, {}, null};
        for (String m : messages) {
            MessageFormat f = new MessageFormat(m, Locale.US);
            for (Object[] a : arguments) {
                walk("message " + m + " " + Arrays.toString(a), (to, p) -> f.format(a, to, p));
                walk("message object " + m + " " + Arrays.toString(a), (to, p) -> f.format((Object) a, to, p));
            }
        }
        walk("message object bad", (to, p) -> new MessageFormat("{0}").format((Object) "x", to, p));

        NumberFormat own = new NumberFormat() {
            public StringBuffer format(double v, StringBuffer to, FieldPosition p) { return to.append('d'); }
            public StringBuffer format(long v, StringBuffer to, FieldPosition p) { return to.append('l'); }
            public Number parse(String s, ParsePosition p) { return null; }
        };
        walk("own number format", (to, p) -> own.format((Object) 1, to, p));
        DecimalFormat plain = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.US));
        for (Object n : new Object[] {Double.NaN, Float.NaN, 1.5}) {
            AttributedCharacterIterator it = plain.formatToCharacterIterator(n);
            StringBuilder out = new StringBuilder("iterator ").append(n).append(':');
            for (char ch = it.first(); ch != CharacterIterator.DONE; ch = it.next()) {
                out.append(' ').append(ch).append(it.getAttributes().keySet());
            }
            System.out.println(out);
        }
        plain.setRoundingMode(java.math.RoundingMode.UNNECESSARY);
        walk("unnecessary double", (to, p) -> plain.format(1.25, to, p));
        walk("unnecessary big", (to, p) -> plain.format(new BigDecimal("1.25"), to, p));
        walk("decimal null buffer", (to, p) -> plain.format(1L, (StringBuffer) null, p));
        walk("date null buffer", (to, p) -> s.format(date, (StringBuffer) null, p));

        Format time = java.time.format.DateTimeFormatter.ofPattern("y-MM HH").toFormat();
        walk("toFormat", (to, p) -> time.format(java.time.LocalDateTime.of(2020, 1, 2, 3, 4), to, p));
    }
}
