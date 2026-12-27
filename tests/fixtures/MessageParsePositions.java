import java.text.ChoiceFormat;
import java.text.FieldPosition;
import java.text.Format;
import java.text.ListFormat;
import java.text.MessageFormat;
import java.text.ParsePosition;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The index and error index that parse leaves, with an error index set before, after a success and
 * after a failure: ListFormat, MessageFormat and ChoiceFormat, and a MessageFormat whose subformat
 * moves the position or not, sets an error index or not, and returns a value or null.
 */
public class MessageParsePositions {
    static final int[] BEFORE = {-1, 0, 7, 100};

    static void show(String label, Format format, String source, int from) {
        for (int before : BEFORE) {
            ParsePosition position = new ParsePosition(from);
            position.setErrorIndex(before);
            String result;
            try {
                Object parsed = format.parseObject(source, position);
                result = parsed instanceof Object[] array ? Arrays.toString(array) : String.valueOf(parsed);
            } catch (IndexOutOfBoundsException e) {
                result = e.getClass().getSimpleName();
            }
            System.out.println(label + " '" + source + "'@" + from + " " + before + " -> " + result + " "
                    + position.getIndex() + " " + position.getErrorIndex());
        }
    }

    static Format moving(int by, int error, Object value) {
        return new Format() {
            @Override
            public StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
                return buffer;
            }

            @Override
            public Object parseObject(String text, ParsePosition position) {
                position.setIndex(position.getIndex() + by);
                if (error != -2) {
                    position.setErrorIndex(error);
                }
                return value;
            }
        };
    }

    public static void main(String[] args) {
        for (Locale locale : new Locale[] {Locale.US, Locale.ROOT}) {
            for (ListFormat.Type type : ListFormat.Type.values()) {
                for (ListFormat.Style style : ListFormat.Style.values()) {
                    ListFormat list = ListFormat.getInstance(locale, type, style);
                    String label = "list " + locale + " " + type + " " + style;
                    for (int size = 1; size <= 4; size++) {
                        String text = list.format(List.of("a", "b", "c", "d").subList(0, size));
                        show(label, list, "@" + text, 1);
                    }
                    show(label, list, "ab", 3);
                }
            }
        }
        ListFormat custom = ListFormat.getInstance(new String[] {"<{0}s{1}", "{0}m{1}", "{0}e{1}>", "", ""});
        for (String source : new String[] {"<aeb>", "<asbec>", "<asbmced>x", "a"}) {
            show("custom", custom, source, 0);
        }
        MessageFormat message = new MessageFormat("x{0,number}y", Locale.US);
        for (String source : new String[] {"x12y", "x12z", "xqy", "q", ""}) {
            show("message", message, source, 0);
        }
        show("message text", new MessageFormat("a", Locale.US), "a", 0);
        show("message empty", new MessageFormat("", Locale.US), "", 0);
        show("message list", new MessageFormat("{0,list}!", Locale.US), "a and b!", 0);
        show("message list fails", new MessageFormat("{0,list}!", Locale.US), "a and b", 0);
        show("message choice", new MessageFormat("{0,choice,0#no|1#yes}.", Locale.US), "yes.", 0);
        show("message empty choice", new MessageFormat("{0,choice,0#|1#yes}", Locale.US), "", 0);
        ChoiceFormat choice = new ChoiceFormat("0#no|1#yes");
        for (String source : new String[] {"yes", "no!", "q", ""}) {
            show("choice", choice, source, 0);
        }
        for (int by = 0; by <= 1; by++) {
            for (int error : new int[] {-2, -1, 0, 5}) {
                for (Object value : new Object[] {null, "v"}) {
                    for (String pattern : new String[] {"{0}", "a{0}", "{0}b"}) {
                        MessageFormat one = new MessageFormat(pattern, Locale.US);
                        one.setFormat(0, moving(by, error, value));
                        show("moving " + by + " " + error + " " + value + " " + pattern, one,
                                pattern.startsWith("a") ? "ab" : "xb", 0);
                    }
                }
            }
        }
    }
}
