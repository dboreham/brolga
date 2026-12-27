import java.text.FieldPosition;
import java.text.ListFormat;
import java.text.ListFormat.Style;
import java.text.ListFormat.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** ListFormat's patterns by locale, formatting, pattern validation and equality. */
public class ListFormats {
    interface Call {
        Object run() throws Exception;
    }

    static void show(String label, Call call) {
        String shown;
        try {
            shown = String.valueOf(call.run());
        } catch (Exception e) {
            shown = e.getClass().getName() + ": " + e.getMessage();
        }
        StringBuilder out = new StringBuilder();
        for (char c : shown.toCharArray()) {
            out.append(c >= ' ' && c < 127 ? String.valueOf(c) : "<" + (int) c + ">");
        }
        System.out.println(label + " | " + out);
    }

    static void custom(String... patterns) {
        String label = Arrays.toString(patterns);
        show(label, () -> {
            ListFormat format = ListFormat.getInstance(patterns);
            StringBuilder out = new StringBuilder(Arrays.toString(format.getPatterns()));
            for (int size = 1; size <= 6; size++) {
                List<String> input = List.of("A", "B", "C", "D", "E", "F").subList(0, size);
                String shown;
                try {
                    shown = format.format(input);
                } catch (IllegalArgumentException e) {
                    shown = e.getMessage();
                }
                out.append(' ').append(shown);
            }
            return out;
        });
    }

    public static void main(String[] args) {
        for (String tag : new String[] {"und", "en", "en-US", "und-u-ca-gregory", "und-x-a", "und-Latn", "en-x-a",
                "en-Latn-US", "en-Cyrl-US", "en-Cyrl", "en-US-u-rg-gbzzzz"}) {
            Locale locale = Locale.forLanguageTag(tag);
            for (Type type : Type.values()) {
                for (Style style : Style.values()) {
                    ListFormat format = ListFormat.getInstance(locale, type, style);
                    show(tag + " " + type + " " + style, () -> Arrays.toString(format.getPatterns()) + " "
                            + format.format(List.of("a", "b")) + " / " + format.format(List.of("a", "b", "c", "d")));
                }
            }
        }
        ListFormat format = ListFormat.getInstance(Locale.US, Type.STANDARD, Style.FULL);
        show("toString", () -> format);
        show("root toString", () -> ListFormat.getInstance(Locale.ROOT, Type.OR, Style.FULL));
        show("default", () -> ListFormat.getInstance());
        show("locale", () -> format.getLocale());
        show("equals", () -> format.equals(ListFormat.getInstance(Locale.US, Type.STANDARD, Style.FULL)) + " "
                + format.equals(ListFormat.getInstance(Locale.ENGLISH, Type.STANDARD, Style.FULL)) + " "
                + format.equals(ListFormat.getInstance(format.getPatterns())) + " " + format.equals(null) + " "
                + (format.hashCode() == ListFormat.getInstance(Locale.US, Type.STANDARD, Style.FULL).hashCode())
                + " " + format.clone().equals(format));
        show("available", () -> Arrays.asList(ListFormat.getAvailableLocales()).contains(Locale.US));
        for (int size = 0; size <= 5; size++) {
            int count = size;
            show("size " + size, () -> format.format(List.of("a", "b", "c", "d", "e").subList(0, count)));
        }
        show("null element", () -> format.format(Arrays.asList("a", null)));
        show("null list", () -> format.format((List<String>) null));
        show("array", () -> format.format((Object) new Object[] {"a", 1000, null}));
        show("placeholders", () -> format.format(List.of("{1}", "{0}", "'")));
        show("string", () -> format.format((Object) "a"));
        show("int array", () -> format.format((Object) new int[] {1}));
        show("null object", () -> format.format((Object) null));
        show("empty object", () -> format.format((Object) List.of()));
        show("null buffer", () -> format.format(List.of("a"), null, new FieldPosition(0)));
        show("null position", () -> format.format(List.of("a", "b"), new StringBuffer("x"), null));
        show("iterator", () -> {
            var iterator = format.formatToCharacterIterator(List.of("a", "b"));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < iterator.getEndIndex(); i = iterator.getRunLimit()) {
                iterator.setIndex(i);
                out.append(iterator.getAttributes()).append(iterator.getRunLimit()).append(' ');
            }
            return out;
        });
        show("iterator of a string", () -> format.formatToCharacterIterator("s"));
        show("10000", () -> format.format(java.util.Collections.nCopies(10000, "a")).length());
        show("10001", () -> format.format(java.util.Collections.nCopies(10001, "a")).length());
        String start = "{0}-{1}";
        String middle = "{0}+{1}";
        String end = "{0}={1}";
        custom(start, middle, end, "", "");
        custom("<{0}-{1}", middle, "{0}={1}>", "[{0}&{1}]", "({0}|{1}|{2})");
        custom("{0}'{1}", middle, end, "", "");
        custom(start, middle, "{0}={1}'s", "it's {0} {1}", "'{0}' {1} {2}");
        custom("{1}{0}-{1}", middle, end, "", "");
        custom("x{1}{0}{1}", middle, end, "", "");
        custom("{0}-{1}{1}", middle, end, "", "");
        custom(start, "{0}{1}{1}", end, "", "");
        custom(start, "{0}{0}{1}", end, "", "");
        custom(start, middle, "{0}{0}{1}", "", "");
        custom(start, middle, "{0}{1}{0}", "", "");
        custom(start, middle, end, "{1}{0}{1}", "{0}{2}{1}{2}");
        custom(start, middle, "{0}}{1}", "", "");
        custom("{1}-{0}", middle, end, "", "");
        custom("{0}-{1}x", middle, end, "", "");
        custom("{0}-{1}{0}", middle, end, "", "");
        custom(start, "x{0}+{1}", end, "", "");
        custom(start, "{0}+{1}x", end, "", "");
        custom(start, middle, "x{0}={1}", "", "");
        custom(start, middle, end, "{0}", "");
        custom(start, middle, end, " {1} {0}", "");
        custom(start, middle, end, "", "{0}{1}");
        custom("", middle, end, "", "");
        custom(start, "", end, "", "");
        custom(start, middle, "", "", "");
        custom("{0}\n{1}", middle, end, "", "");
        custom(start, "{0}\u2028{1}", end, "", "");
        custom(start, middle, "{0}={1}\r", "", "");
        custom(start, middle, end, null, "");
        show("four patterns", () -> ListFormat.getInstance(new String[4]));
        show("no patterns", () -> ListFormat.getInstance((String[]) null));
        show("null locale", () -> ListFormat.getInstance(null, Type.OR, Style.FULL));
        show("null type", () -> ListFormat.getInstance(Locale.US, null, Style.FULL));
        show("null style", () -> ListFormat.getInstance(Locale.US, Type.OR, null));
        String[] given = {start, middle, end, "", ""};
        ListFormat copied = ListFormat.getInstance(given);
        given[2] = "{0}!{1}";
        copied.getPatterns()[2] = "zz";
        show("copies", () -> copied.format(List.of("a", "b")) + " " + copied.getPatterns()[2] + " "
                + copied.getLocale().equals(Locale.ROOT));
    }
}
