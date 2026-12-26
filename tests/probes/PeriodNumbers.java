// The numbers of Period.parse on OpenJDK 25: their limits for every unit and both places of a
// sign, what each refusal carries, which of two faults in one text is reported, and which methods
// of the text are asked. classlib's Period.parse follows this output.
//
// Run: java tests/probes/PeriodNumbers.java
import java.time.Period;
import java.time.format.DateTimeParseException;

public class PeriodNumbers {
    static String thrown(Throwable t) {
        StringBuilder b = new StringBuilder(t.getClass().getName() + ": " + t.getMessage());
        if (t instanceof DateTimeParseException e) {
            b.append(" [index=" + e.getErrorIndex() + " parsed=" + e.getParsedString() + "]");
        }
        if (t.getCause() != null) {
            b.append(" <- " + thrown(t.getCause()));
        }
        if (t.getSuppressed().length != 0) {
            b.append(" suppressed=" + t.getSuppressed().length);
        }
        return b.toString();
    }

    static void parse(CharSequence text) {
        String result;
        try {
            result = "= " + Period.parse(text);
        } catch (Throwable t) {
            result = "! " + thrown(t);
        }
        System.out.println("[" + text + "] " + result);
    }

    /** A text whose toString and subSequence say what they are asked. */
    static final class Spy implements CharSequence {
        final String chars;
        final String shown;

        Spy(String chars, String shown) {
            this.chars = chars;
            this.shown = shown;
        }

        public int length() {
            return chars.length();
        }

        public char charAt(int i) {
            return chars.charAt(i);
        }

        public CharSequence subSequence(int from, int to) {
            System.out.println("  subSequence(" + from + ", " + to + ")");
            return "<" + chars.substring(from, to) + ">";
        }

        @Override
        public String toString() {
            System.out.println("  toString()");
            return shown;
        }
    }

    public static void main(String[] args) {
        String[] numbers = {"0", "2147483647", "2147483648", "2147483649", "306783378", "306783379",
            "99999999999999999999", "000000000000000000000007", ""};
        for (String unit : new String[] {"Y", "M", "W", "D"}) {
            for (String before : new String[] {"", "+", "-"}) {
                for (String sign : new String[] {"", "+", "-"}) {
                    for (String number : numbers) {
                        parse(before + "P" + sign + number + unit);
                    }
                }
            }
        }

        System.out.println("-- a number that does not fit, in a text that is wrong elsewhere");
        for (String s : new String[] {"P2147483648Yx", "P2147483648Y ", "P2147483648Y1Y", "P2147483648D1Y",
            "P2147483648Y1", "P2147483648YT", "xP2147483648Y", "-P-2147483648Yx", "P306783379Wx"}) {
            parse(s);
        }
        System.out.println("-- two faults");
        for (String s : new String[] {"P2147483648Y2147483649M", "P2147483648M2147483649D",
            "-P-2147483648Y2147483648M", "-P2147483648Y-2147483648M", "-P-2147483648M2147483648W",
            "-P-2147483648W2147483648D", "P306783379W2147483648D", "-P306783379W-2147483648D",
            "P2147483647W-2147483648D", "-P-2147483648D", "P1W2147483647D", "-P1W2147483647D",
            "P-1W-2147483647D", "P306783378W2D", "P306783378W1D", "-P306783378W2D", "-P306783378W3D",
            "P-306783379W", "-P306783379W", "-P-306783379W"}) {
            parse(s);
        }

        System.out.println("-- what is asked of the text");
        for (String s : new String[] {"P1Y", "P2147483648D", "-P-2147483648D", "P1Yx", "x"}) {
            System.out.println("spy " + s);
            try {
                System.out.println("  = " + Period.parse(new Spy(s, s)));
            } catch (Throwable t) {
                System.out.println("  ! " + thrown(t));
            }
        }
        System.out.println("spy whose toString differs");
        try {
            System.out.println("  = " + Period.parse(new Spy("P1Y", "other")));
        } catch (Throwable t) {
            System.out.println("  ! " + thrown(t));
        }

        System.out.println("-- the public methods on the same numbers");
        for (String n : new String[] {"2147483648", "+2147483648", "-2147483649", "99999999999999999999"}) {
            String text = "P" + n + "Y";
            try {
                Integer.parseInt(text, 1, 1 + n.length(), 10);
            } catch (NumberFormatException e) {
                System.out.println("range " + thrown(e));
            }
            try {
                Integer.parseInt(n);
            } catch (NumberFormatException e) {
                System.out.println("whole " + thrown(e));
            }
        }
        try {
            Math.negateExact(Integer.MIN_VALUE);
        } catch (ArithmeticException e) {
            System.out.println("negateExact " + thrown(e));
        }
    }
}
