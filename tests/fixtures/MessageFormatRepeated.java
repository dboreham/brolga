import java.text.*;
import java.util.*;
/** What parse gives an argument that has no text after it, and one that occurs again. */
public class MessageFormatRepeated {
    public static void main(String[] args) {
        String[] pats = {"{0}", "{0}{0}", "{0}{0}{0}", "{0}{1}", "{1}{1}{1}", "{1}{0}{0}", "{0}{0}x", "{0} {0} {0}", "a{0}{0}b", "{0},{1},{0}", "x", "", "{2}", "{0}{0}{1}", "{0,number}{0}", "{0}{0,number}"};
        String[] texts = {"", "a", "abc", "abcabc", "1", "12", "x", "axb", "a b c", "p,q,r", "ab"};
        for (String p : pats) for (String t : texts) {
            var pos = new ParsePosition(0);
            var f = new MessageFormat(p, Locale.ROOT);
            Object[] r = f.parse(t, pos);
            String thrown = "";
            try { f.parse(t); } catch (ParseException e) { thrown = " throws " + e.getErrorOffset(); }
            System.out.println("[" + p + "] [" + t + "] " + (r == null ? "null" : Arrays.toString(r)) + " idx=" + pos.getIndex() + " err=" + pos.getErrorIndex() + thrown);
        }
    }
}
