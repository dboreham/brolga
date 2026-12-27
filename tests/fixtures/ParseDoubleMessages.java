import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The message for every short text that Double.parseDouble and Float.parseFloat refuse, over the
 * characters of the grammar and some outside it, and for longer texts of each kind.
 */
public class ParseDoubleMessages {
    static final String ALPHABET = ".019afdexXpPNI+- \t_\u00e9\u0660";

    static String refusal(String text, boolean wide) {
        try {
            return wide ? "ok " + Double.parseDouble(text) : "ok " + Float.parseFloat(text);
        } catch (NumberFormatException e) {
            String message = e.getMessage();
            return message.equals("For input string: \"" + text + "\"") ? "input" : message;
        }
    }

    static void walk(StringBuilder text, int left, Map<String, Integer> counts, StringBuilder marks) {
        for (boolean wide : new boolean[] {true, false}) {
            String seen = refusal(text.toString(), wide);
            counts.merge(seen.startsWith("ok ") ? "ok" : seen, 1, Integer::sum);
            marks.append(seen.startsWith("ok ") ? 'o' : seen.charAt(0));
        }
        if (left == 0) {
            return;
        }
        for (int i = 0; i < ALPHABET.length(); i++) {
            text.append(ALPHABET.charAt(i));
            walk(text, left - 1, counts, marks);
            text.setLength(text.length() - 1);
        }
    }

    public static void main(String[] args) {
        // Every text of up to three characters, and every text that goes on from each prefix.
        for (String prefix : new String[] {"", "0x", "-0X", "+", "1.", "1e", " ..", "-1.2"}) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            StringBuilder marks = new StringBuilder();
            walk(new StringBuilder(prefix), 3, counts, marks);
            System.out.println(prefix + " " + counts + " " + marks.toString().hashCode());
        }
        String[] texts = {"..", "1.2.3", "..a", "a..", "..\u00e9", "\u00e9..", ". .", "1.e.", "0x1a.b.c", "1a..",
            "0x..p1", "- ..", "--..", "NaN..", "Infinity..", "1..5e3", "  ..  ", "\u0000..", "." + "1".repeat(2000) + ".",
            "1".repeat(2000) + "..", "1".repeat(2000) + "x", "0x" + "f".repeat(100) + ".."};
        for (String text : texts) {
            System.out.println(refusal(text, true) + " / " + refusal(text, false));
        }
        for (String text : new String[] {"", "   ", "\u0000"}) {
            System.out.println(refusal(text, true));
        }
        try {
            Double.valueOf("1.2.3");
        } catch (NumberFormatException e) {
            System.out.println(e.getMessage());
        }
        try {
            System.out.println(new Float("..") + "");
        } catch (NumberFormatException e) {
            System.out.println(e.getMessage());
        }
    }
}
