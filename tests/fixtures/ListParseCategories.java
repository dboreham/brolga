import java.text.ListFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ListFormat.parse over each way delimiters may relate and each locale's patterns: lists of one to
 * five elements, with empty elements and with delimiters inside them, by each parsing method.
 */
public class ListParseCategories {
    static String shown(Object read) {
        StringBuilder out = new StringBuilder();
        for (Object element : (List<?>) read) {
            out.append('<').append(element).append('>');
        }
        return out.toString();
    }

    static String parse(ListFormat format, String text) {
        try {
            return shown(format.parse(text));
        } catch (java.text.ParseException e) {
            return "ParseException";
        }
    }

    static String parseObject(ListFormat format, String text) {
        try {
            return shown(format.parseObject(text));
        } catch (java.text.ParseException e) {
            return "ParseException";
        }
    }

    static void show(String label, ListFormat format, String text) {
        ParsePosition position = new ParsePosition(2);
        Object read = format.parseObject("::" + text, position);
        System.out.println(label + " '" + text + "' parse " + parse(format, text) + " at "
                + (read == null ? "error " + position.getErrorIndex() : shown(read) + position.getIndex())
                + " object " + parseObject(format, text));
    }

    static List<String> items(int size) {
        List<String> items = new ArrayList<>();
        for (int i = 1; i <= size; i++) {
            items.add(String.valueOf(i));
        }
        return items;
    }

    static void walk(String label, ListFormat format, String inside) {
        for (int size = 1; size <= 5; size++) {
            show(label + " " + size, format, format.format(items(size)));
            List<String> holds = items(size);
            holds.set(size / 2, "x" + inside + "y");
            show(label + " holding " + size, format, format.format(holds));
            List<String> empty = items(size);
            empty.set(size / 2, "");
            show(label + " empty " + size, format, format.format(empty));
        }
    }

    static void custom(String label, String before, String start, String middle, String end, String after) {
        String[] patterns = {before + "{0}" + start + "{1}", "{0}" + middle + "{1}", "{0}" + end + "{1}" + after, "", ""};
        walk(label, ListFormat.getInstance(patterns), end);
    }

    public static void main(String[] args) throws Exception {
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US}) {
            for (ListFormat.Type type : ListFormat.Type.values()) {
                for (ListFormat.Style style : ListFormat.Style.values()) {
                    ListFormat format = ListFormat.getInstance(locale, type, style);
                    walk(locale + " " + type + " " + style, format, format.getPatterns()[2].contains("or") ? " or " : " ");
                }
            }
        }
        custom("distinct", "", "s", "m", "e", "");
        custom("middle holds end", "", "s", "mm", "m", "");
        custom("middle holds end after start", "", ":", "; ", " ", "");
        custom("end holds middle", "", "s", "m", "mm", "");
        custom("start holds middle", "", "mm", "m", "e", "");
        custom("middle holds start", "", "m", "mm", "e", "");
        custom("start holds end", "", "ee", "m", "e", "");
        custom("end holds start", "", "s", "m", "ss", "");
        custom("all equal", "", ",", ",", ",", "");
        custom("start is middle", "", ",", ",", ";", "");
        custom("middle is end", "", "s", "e", "e", "");
        custom("start is end", "", "s", "m", "s", "");
        custom("delimiters overlap", "", "ab", "ba", "c", "");
        custom("text before and after", "<", "s", "m", "e", ">");
        custom("text before and after, holding", "a ", ", ", ", ", " a ", " a");
        ListFormat letters = ListFormat.getInstance(new String[] {"{0}s{1}", "{0}mm{1}", "{0}m{1}", "", ""});
        for (String text : new String[] {"asbmmcmd", "1s2mm3m4", "1s2m3mm4", "1s2mmm3", "1s2mm3", "1s2m3", ""}) {
            show("text", letters, text);
        }
    }
}
