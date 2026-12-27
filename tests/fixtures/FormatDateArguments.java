import java.math.BigInteger;

/** What the date and time conversions of a format string say about arguments that are no date. */
public class FormatDateArguments {
    static void one(String format, Object argument) {
        try {
            System.out.println(format + " " + String.format(format, argument));
        } catch (RuntimeException e) {
            System.out.println(format + " " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        String conversions = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc";
        Object[] others = {null, "text", 1, (short) 1, 'c', true, 1.5, BigInteger.ONE,
            new int[0]};
        for (char c : conversions.toCharArray()) {
            for (Object other : others) {
                String name = other == null ? "null" : other.getClass().getSimpleName();
                System.out.print(name + " ");
                one("%t" + c, other);
                System.out.print(name + " ");
                one("%T" + c, other);
            }
            one("%-12t" + c + "|", null);
            one("%.2t" + c, null);
            one("%-t" + c, null);
            one("%#t" + c, null);
            one("%0t" + c, null);
        }
        one("%tq", null);
        one("%t", null);
        one("%t1", null);
    }
}
