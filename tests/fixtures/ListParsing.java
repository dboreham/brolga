import java.text.ListFormat;
import java.text.ListFormat.Style;
import java.text.ListFormat.Type;
import java.text.ParsePosition;
import java.util.List;
import java.util.Locale;

/** The readings ListFormat.parse gives for text it accepts here, one element per angle pair. */
public class ListParsing {
    static void show(ListFormat format, String source, int from) {
        ParsePosition position = new ParsePosition(from);
        String shown;
        try {
            StringBuilder out = new StringBuilder();
            for (Object element : (List<?>) format.parseObject(source, position)) {
                out.append('<').append(element).append('>');
            }
            shown = out + " " + position.getIndex() + " " + position.getErrorIndex();
        } catch (IndexOutOfBoundsException e) {
            shown = e.getClass().getSimpleName() + " " + e.getMessage();
        }
        System.out.println("'" + source + "'@" + from + " " + shown);
    }

    static void all(ListFormat format, String... sources) {
        for (String source : sources) {
            show(format, source, 0);
        }
    }

    public static void main(String[] args) throws Exception {
        all(ListFormat.getInstance(Locale.US, Type.STANDARD, Style.FULL), "", "a", "a and b", "a, b, and c",
                "a, b, c, and d", "a, b", "a, b and c", "a and b and c", "and",
                "a, b, c", "a and b, c", "a, and b and c", "a, b,, and c");
        all(ListFormat.getInstance(Locale.ROOT, Type.STANDARD, Style.FULL), "a, b", "a, b, c", "a, b, c, d, e",
                "a b", "a,b, c");
        all(ListFormat.getInstance(Locale.US, Type.UNIT, Style.NARROW), "a b", "a b c", "a b c d");
        all(ListFormat.getInstance(Locale.US, Type.OR, Style.SHORT), "a or b", "a, b, or c", "a, b, c, or d");
        ListFormat standard = ListFormat.getInstance(Locale.US, Type.STANDARD, Style.FULL);
        show(standard, "x:a, b", 2);
        show(standard, "ab", 2);
        show(standard, "ab", -1);
        show(standard, "ab", 3);
        System.out.println(standard.parse("a, b, and c"));
        System.out.println(standard.parseObject("a and b"));
        ListFormat letters = ListFormat.getInstance(
                new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}t{1}", "{0}p{1}q{2}"});
        all(letters, "a", "atbtc", "apbqc", "apbqcqd", "appqq", "asbec", "asbe", "asbmcmdef",
                "asbec_", "asbecfed", "asbsc", "asbtc", "asbpcqd", "aebsc", "atbsced", "asbtced", "asbectd",
                "apbtcqd", "atbpcqd", "apbtc", "atbqc", "asbece");
        ListFormat wrapped = ListFormat.getInstance(
                new String[] {"<{0}s{1}", "{0}m{1}", "{0}e{1}>", "!{0}t{1}!", "={0}p{1}q{2}="});
        all(wrapped, "a", "!atb!", "!atb", "atb!", "x!atb!", "!atb!x", "=apbqc=", "<asbec>", "<asbec", "asbec>",
                "<asbec>x", "<asbmcec>", "<asbec>>", "<atb>");
        ListFormat tail = ListFormat.getInstance(new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}-", "", ""});
        all(tail, "a-", "aeb-", "aeb", "aeb-x", "asbec-", "asbec", "asbec--");
    }
}
