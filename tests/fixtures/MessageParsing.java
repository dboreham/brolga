import java.text.*;
import java.util.*;

/**
 * MessageFormat.parse where elements touch, where a text is a placeholder, with an argument named
 * twice and with each kind of subformat, over texts that do and do not fit.
 */
public class MessageParsing {
    static final String[] PATTERNS = {"{0}", "{1}", "{01}", "{+0}", "{0,}", "{0}{1}", "{0}{1}{2}", "x{0}", "{0}x",
        "{0}{1}x", "x{0}{1}", "{0}{0}", "{0}-{0}", "{0}{0}-{0}", "{0}-{1}", "{0}{1}-{2}", "{0}{1}x{2}",
        "{0}{1}{2}-", "{0}-{1}{2}", "{0}|{1}", "{0}''{1}", "{0,number}{1}", "{0}{1,number}", "{0}{1,number}-",
        "{0,choice,0#a}{1}", "{0}{1,choice,0#a}", "{0,choice,0#a|1#ab}", "{0,choice,0#|1#ab}", "{0,choice,0#|1#x}",
        "{0,choice,0#'{'0'}'}", "{1}{0}", "a{0}b{1}c", "a{0}"};
    static final String[] TEXTS = {"", "a", "ab", "abx", "abc", "{0}", "{1}", "{2}", "{01}", "{+0}", "x{0}", "{0}x",
        "{0}{1}", "{1}x", "{1}|{0}", "{00}", "{ 0 }", "{0}y", "{0}-z", "q-{0}", "a-b", "a-bc-d", "ab-c-d", "-", "5",
        "a5", "5a", "x", "ax", "abxc", "ab-c-", "a-b-", "a'b", "{0}-{1}", "a{0}b{1}c", "a{0}", "y{0}"};

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        for (String pattern : PATTERNS) {
            MessageFormat format = new MessageFormat(pattern);
            for (String text : TEXTS) {
                ParsePosition position = new ParsePosition(0);
                Object[] result = format.parse(text, position);
                StringBuilder out = new StringBuilder(pattern + " on " + text + " ->");
                if (result == null) {
                    out.append(" fail");
                } else {
                    for (Object o : result) {
                        out.append(o == null ? " null" : " '" + o + "' " + o.getClass().getSimpleName());
                    }
                }
                System.out.println(out + " " + position.getIndex() + " " + position.getErrorIndex());
            }
        }
    }
}
