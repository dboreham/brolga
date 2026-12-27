import java.text.ListFormat;
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;

/** What the library refuses where the JVM answers. */
public class ListRefusals {
    static void show(Runnable call) {
        try {
            call.run();
            System.out.println("accepted");
        } catch (UnsupportedOperationException e) {
            System.out.println(e.getMessage());
        }
    }

    static void refused(ListFormat format, String source) {
        java.text.ParsePosition position = new java.text.ParsePosition(0);
        Object read = format.parseObject(source, position);
        try {
            format.parse(source);
            System.out.println("accepted " + read);
        } catch (java.text.ParseException e) {
            System.out.println(read + " " + position.getErrorIndex() + " " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Locale french = Locale.forLanguageTag("fr-FR");
        show(() -> ListFormat.getInstance(french, ListFormat.Type.STANDARD, ListFormat.Style.FULL));
        show(() -> new MessageFormat("{0,list}", french));
        ListFormat us = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        // No list of elements without delimiters formats as this. The JVM reads two elements; which
        // end delimiter it takes there is not known (ListParseEdges).
        refused(us, "a, , , and , and , ");
        // Two lists of elements without delimiters format as this.
        refused(ListFormat.getInstance(new String[] {"{0}aa{1}", "{0}aa{1}", "{0}aa{1}", "", ""}), "1aaa2");
        // No list of elements without delimiters formats as this, and the delimiters hold each other.
        refused(ListFormat.getInstance(new String[] {"{0}s{1}", "{0}mm{1}", "{0}m{1}", "", ""}), "1s2s3");
        for (String delimiter : new String[] {" | ", ". ", "'"}) {
            String pattern = "{0}" + delimiter + "{1}";
            ListFormat format = ListFormat.getInstance(new String[] {pattern, pattern, pattern, "", ""});
            show(() -> format.parseObject("a", new java.text.ParsePosition(0)));
        }
        System.out.println(ListFormat.getInstance(new String[] {"{0}({1}", "{0}({1}", "{0}({1}", "", ""})
                .format(List.of("a", "b")));
    }
}
