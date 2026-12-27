import java.text.ListFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ListFormat.parse of texts with a delimiter at the start, at the end, doubled and alone, for every
 * locale, type and style and for custom patterns.
 */
public class ListParseEdges {
    static String parse(ListFormat format, String text) {
        try {
            StringBuilder out = new StringBuilder();
            for (String element : format.parse(text)) {
                out.append('<').append(element).append('>');
            }
            return out.toString();
        } catch (java.text.ParseException e) {
            return "ParseException";
        }
    }

    static void show(String label, ListFormat format, String text) {
        ParsePosition position = new ParsePosition(1);
        Object read = format.parseObject(":" + text, position);
        System.out.println(label + " '" + text + "' " + parse(format, text) + " at "
                + (read == null ? "error " + position.getErrorIndex() : read + " " + position.getIndex()));
    }

    /** What stands between the two placeholders after {0}. */
    static String delimiter(String pattern) {
        int from = pattern.indexOf("{0}") + 3;
        return pattern.substring(from, pattern.indexOf("{1}", from));
    }

    private static final java.util.Map<String, String> WALKED = new java.util.HashMap<>();

    static void walk(String label, ListFormat format) {
        String[] patterns = format.getPatterns();
        String same = WALKED.putIfAbsent(String.join("|", patterns), label);
        if (same != null) {
            System.out.println(label + " has the patterns of " + same);
            return;
        }
        Set<String> delimiters = new LinkedHashSet<>();
        for (int i = 0; i < 4; i++) {
            delimiters.add(delimiter(patterns[i]));
        }
        Set<String> texts = new LinkedHashSet<>();
        List<String> items = new ArrayList<>();
        for (int size = 1; size <= 4; size++) {
            items.add("a" + size);
            String written = format.format(items);
            for (String delimiter : delimiters) {
                texts.add(delimiter);
                texts.add(delimiter + delimiter);
                texts.add(delimiter + written);
                texts.add(written + delimiter);
                texts.add(delimiter + written + delimiter);
                texts.add(written.replaceFirst(java.util.regex.Pattern.quote(delimiter), delimiter + delimiter));
            }
        }
        for (String text : texts) {
            show(label, format, text);
        }
    }

    static void custom(String label, String before, String start, String middle, String end, String after) {
        walk(label, ListFormat.getInstance(new String[] {
            before + "{0}" + start + "{1}", "{0}" + middle + "{1}", "{0}" + end + "{1}" + after, "", ""}));
    }

    public static void main(String[] args) {
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US}) {
            for (ListFormat.Type type : ListFormat.Type.values()) {
                for (ListFormat.Style style : ListFormat.Style.values()) {
                    walk(locale + " " + type + " " + style, ListFormat.getInstance(locale, type, style));
                }
            }
        }
        ListFormat us = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        for (String text : new String[] {", a", ", a, b", ", a and b", " and b", ", a, and b", ", a, b, and c",
                ", a, b, c, and d", ", , a, , and b", "a, a, and , ", "a, , and , ", "a, a, , and , ",
                "a, , , and , ", "a, b, , c, and d", "a, , , and , and , "}) {
            show("us", us, text);
        }
        custom("distinct", "", "s", "m", "e", "");
        custom("middle is end", "", "s", "e", "e", "");
        custom("start is middle", "", ",", ",", ";", "");
        custom("start is end", "", "s", "m", "s", "");
        custom("all equal", "", ",", ",", ",", "");
        custom("words", "", ": ", "; ", " & ", "");
        custom("text before and after", "<", "s", "m", "e", ">");
        ListFormat sme = ListFormat.getInstance(new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "", ""});
        for (String text : new String[] {"s", "sa", "sambmced", "sasbmcedx", "ssmea", "mmm m"}) {
            show("sme", sme, text);
        }
    }
}
