import java.text.*;
import java.util.Date;
import java.util.Locale;

/**
 * Subformats whose text on the JVM does not read back as the same format: a date format with an
 * empty pattern, a suffix set to text that starts with {@code E}, and an affix read from two quoted
 * specials in a row.
 */
public class MessageUnwritable {
    static void show(Format subformat, Object value) {
        MessageFormat m = new MessageFormat("<{0}>", Locale.US);
        m.setFormat(0, subformat);
        String q = m.toPattern();
        MessageFormat again = new MessageFormat(q, Locale.US);
        System.out.println(q + " | " + m.format(new Object[] {value}) + " | "
                + again.format(new Object[] {value}).equals(m.format(new Object[] {value})));
    }

    public static void main(String[] args) {
        // Left unnamed, the element reads back as a plain one, which shows a date in its own way.
        show(new SimpleDateFormat("", Locale.US), new Date(0));
        show(new SimpleDateFormat("  ", Locale.US), new Date(0));
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String suffix : new String[] {"E", "E'", "E{"}) {
            DecimalFormat positive = new DecimalFormat("0", us);
            positive.setPositiveSuffix(suffix);
            show(positive, 12);
            DecimalFormat negative = new DecimalFormat("0", us);
            negative.setNegativeSuffix(suffix);
            show(negative, -12);
        }
        show(new DecimalFormat("0'E'", us), 12);
        show(new DecimalFormat("'#''#'0", us), 12);
        show(new DecimalFormat("0'#''#'", us), -12);
        show(new DecimalFormat("0'%''-'", us), -12);
    }
}
