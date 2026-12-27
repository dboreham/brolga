import java.net.IDN;

/**
 * Where {@code IDN} differs from OpenJDK 25 on purpose. RFC 3454 judges direction by its tables D.1
 * and D.2, which are of Unicode 3.2 and hold no later character; OpenJDK 25 goes by a later
 * Unicode. The documentation allows no exception but IllegalArgumentException; OpenJDK 25's
 * toASCII throws a RuntimeException for a label of more than 1000 units that needs encoding, and
 * past 256 code points gives a message of its own. RFC 3454 table C.5 prohibits a surrogate on its
 * own; OpenJDK 25 joins two that stand around a deleted character.
 */
public class IdnDifferences {
    public static void main(String[] args) {
        // U+2800 had neither direction in 3.2.
        show("braille between Hebrew", "\u05d0\u2800\u05d0", 0);
        // U+17B4 was left-to-right in 3.2.
        show("Khmer vowel between Hebrew", "\u05d0\u17b4\u05d0", 0);
        // Unassigned in 3.2, so of neither direction: U+0590, U+08A0 and U+0DE6.
        show("unassigned after Latin", "a\u0590", IDN.ALLOW_UNASSIGNED);
        show("later Arabic after Latin", "a\u08a0", IDN.ALLOW_UNASSIGNED);
        show("later digit between Hebrew", "\u05d0\u0de6\u05d0", IDN.ALLOW_UNASSIGNED);
        show("later Arabic last", "\u05d0\u08a0", IDN.ALLOW_UNASSIGNED);
        show("surrogates around a soft hyphen", "\ud800\u00ad\udc00", 0);
        for (int length : new int[] {257, 1001, 100_000}) {
            show(length + " units", "\u00fc".repeat(length), 0);
        }
    }

    private static void show(String what, String label, int flag) {
        try {
            System.out.println(what + ": " + IDN.toASCII(label, flag));
        } catch (RuntimeException e) {
            String message = e.getMessage();
            // Without the label, which the message of a ParseException ends with.
            int end = message.length();
            if (e.getCause() != null) {
                int rules = message.indexOf("code points.");
                end = rules >= 0 ? rules + 12 : message.indexOf(" in the input") + 13;
            }
            System.out.println(what + ": " + e.getClass().getSimpleName() + ": " + message.substring(0, end));
        }
    }
}
