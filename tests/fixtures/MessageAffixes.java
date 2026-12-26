import java.text.*;
import java.util.Locale;

/**
 * Apostrophes and special characters in the prefixes and suffixes of a {@code DecimalFormat}, set
 * by the setters and read from a pattern, alone and as the subformat of a {@code MessageFormat}.
 * Two quoted specials in a row are in {@code MessageUnwritable}: the JVM writes them otherwise.
 */
public class MessageAffixes {
    static final DecimalFormatSymbols US = DecimalFormatSymbols.getInstance(Locale.US);

    static String both(Format f) {
        return f.format(new Object[] {12}) + " " + f.format(new Object[] {-12});
    }

    static void show(DecimalFormat d) {
        String p = d.toPattern();
        DecimalFormat again = new DecimalFormat(p, US);
        boolean same = again.format(12).equals(d.format(12)) && again.format(-12).equals(d.format(-12));
        MessageFormat m = new MessageFormat("{0}", Locale.US);
        m.setFormat(0, d);
        String q = m.toPattern();
        // The JVM writes "#0;-#0" for some formats that amount to "0", and "#0" is written here.
        boolean plain = d.getPositivePrefix().isEmpty() && d.getPositiveSuffix().isEmpty()
                && d.getNegativePrefix().equals("-") && d.getNegativeSuffix().isEmpty();
        System.out.println((plain ? "" : p + " " + q + " ") + same + " | "
                + both(new MessageFormat(q, Locale.US)).equals(both(m)) + " | " + both(m));
    }

    static boolean quotedSpecial(String piece) {
        return piece.length() == 3 && piece.charAt(0) == '\'' && "#0%;\u00a4-".indexOf(piece.charAt(1)) >= 0;
    }

    public static void main(String[] args) {
        String[] chars = {"", "'", "#", "0", "%", ";", "\u00a4", "{", "}", " ", "a", "-", ".", ",", "\u2030"};
        for (int side = 0; side < 4; side++) {
            for (String a : chars) {
                for (String b : chars) {
                    DecimalFormat d = new DecimalFormat("0", US);
                    switch (side) {
                        case 0 -> d.setPositivePrefix(a + b);
                        case 1 -> d.setPositiveSuffix(a + b);
                        case 2 -> d.setNegativePrefix(a + b);
                        default -> d.setNegativeSuffix(a + b);
                    }
                    show(d);
                }
            }
        }
        String[] pieces = {"", "''", "'#'", "'0'", "%", "'%'", "';'", "\u00a4", "'\u00a4'", "'{'", "'}'",
            " ", "a", "-", "'-'", "'a'''"};
        for (String a : pieces) {
            for (String b : pieces) {
                if ((a + b).indexOf('%') != (a + b).lastIndexOf('%') && !(a + b).contains("'%'")) {
                    continue;
                }
                if (quotedSpecial(a) && quotedSpecial(b)) {
                    continue;
                }
                show(new DecimalFormat(a + b + "0", US));
                show(new DecimalFormat("0" + a + b, US));
                show(new DecimalFormat("0;" + a + "0" + b, US));
            }
        }
    }
}
