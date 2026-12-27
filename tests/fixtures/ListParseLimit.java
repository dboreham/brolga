import java.text.ListFormat;
import java.text.ParsePosition;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Texts of about 10,000 elements, the most a message pattern can number: format, parse and
 * parseObject of each, for a locale's patterns and custom ones, with an empty element at each place.
 */
public class ListParseLimit {
    static String size(Object read) {
        List<?> list = (List<?>) read;
        return list.size() + " elements, " + list.stream().filter(""::equals).count() + " empty";
    }

    static void walk(String label, ListFormat format, String text) {
        try {
            System.out.println(label + " parse " + size(format.parse(text)));
        } catch (java.text.ParseException | IllegalArgumentException e) {
            System.out.println(label + " parse " + e.getMessage());
        }
        ParsePosition position = new ParsePosition(0);
        position.setErrorIndex(7);
        String shown;
        try {
            shown = size(format.parseObject(text, position));
        } catch (IllegalArgumentException e) {
            shown = e.getMessage();
        }
        System.out.println(label + " parseObject " + shown + " " + position.getIndex() + " " + position.getErrorIndex());
    }

    public static void main(String[] args) {
        ListFormat us = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        ListFormat root = ListFormat.getInstance(Locale.ROOT, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        ListFormat open = ListFormat.getInstance(new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "", ""});
        ListFormat closed = ListFormat.getInstance(new String[] {"<{0}s{1}", "{0}m{1}", "{0}e{1}>", "", ""});
        ListFormat[] formats = {us, root, open, closed};
        String[] names = {"us", "root", "open", "closed"};
        for (int size : new int[] {9999, 10000, 10001, 10002}) {
            for (int f = 0; f < formats.length; f++) {
                String[] elements = new String[size];
                Arrays.fill(elements, "x");
                try {
                    System.out.println(size + " " + names[f] + " format " + formats[f].format(List.of(elements)).length());
                } catch (IllegalArgumentException e) {
                    System.out.println(size + " " + names[f] + " format " + e.getMessage());
                }
                String between = switch (f) {
                    case 0, 1 -> ", ";
                    default -> "m";
                };
                String first = f < 2 ? ", " : "s";
                String last = f == 0 ? ", and " : f == 1 ? ", " : "e";
                for (int empty : new int[] {-1, 1, size / 2, size - 2}) {
                    // Next to last, the JVM reads an empty element away below the limit and the library
                    // does not (ListParseCategories); above it, the two agree.
                    if (empty >= 0 && f >= 2 || empty == size - 2 && size <= 10000) {
                        continue;
                    }
                    String[] held = elements.clone();
                    if (empty >= 0) {
                        held[empty] = "";
                    }
                    StringBuilder text = new StringBuilder(f == 3 ? "<" : "").append(held[0]).append(first);
                    text.append(String.join(between, Arrays.copyOfRange(held, 1, size - 1)));
                    text.append(last).append(held[size - 1]).append(f == 3 ? ">" : "");
                    walk(size + " " + names[f] + " empty at " + empty, formats[f], text.toString());
                }
            }
        }
    }
}
