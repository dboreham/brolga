import java.text.ListFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;

/**
 * Custom patterns with nothing between two elements, at each place a delimiter stands. Every text of
 * up to three tokens is parsed; a list that comes back is checked to format as the text.
 */
public class ListParseSeparators {
    static void walk(String name, String[] patterns, String[] tokens) {
        ListFormat format = ListFormat.getInstance(patterns);
        List<String> texts = new ArrayList<>();
        texts.add("");
        for (int length = 0, from = 0; length < 3; length++) {
            int to = texts.size();
            for (; from < to; from++) {
                for (String token : tokens) {
                    texts.add(texts.get(from) + token);
                }
            }
        }
        for (String text : texts) {
            System.out.println(name + " '" + text + "' " + read(format, text));
        }
    }

    static String read(ListFormat format, String text) {
        String shown;
        try {
            List<String> list = format.parse(text);
            shown = "<" + String.join("><", list) + ">" + (format.format(list).equals(text) ? "" : " writes another");
        } catch (java.text.ParseException e) {
            shown = "ParseException";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        ParsePosition position = new ParsePosition(0);
        Object read = format.parseObject(text, position);
        return shown + " object " + (read == null ? "null" : "list") + " " + position.getIndex() + " "
                + position.getErrorIndex();
    }

    /** A long text, so that the time of a search that grows faster than the text shows. */
    static void large(String name, String[] patterns, String text) {
        System.out.println(name + " long " + read(ListFormat.getInstance(patterns), text).length());
    }

    public static void main(String[] args) {
        String[] none = {"{0}{1}", "{0}{1}", "{0}{1}", "", ""};
        walk("all", none, new String[] {"a", "b"});
        walk("review", new String[] {"{0}s{1}", "{0}m{1}", "{0}{1}", "", ""}, new String[] {"a", "s", "m"});
        walk("start", new String[] {"{0}{1}", "{0}m{1}", "{0}e{1}", "", ""}, new String[] {"a", "m", "e"});
        walk("middle", new String[] {"{0}s{1}", "{0}{1}", "{0}e{1}", "", ""}, new String[] {"a", "s", "e"});
        walk("end", new String[] {"{0}s{1}", "{0}m{1}", "{0}{1}", "{0}t{1}", "{0}p{1}q{2}"},
                new String[] {"a", "s", "m", "t", "p"});
        walk("two", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}{1}", "{0}p{1}q{2}"},
                new String[] {"a", "s", "m", "e", "q"});
        walk("three first", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}t{1}", "{0}{1}q{2}"},
                new String[] {"a", "t", "q"});
        walk("three second", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}t{1}", "{0}p{1}{2}"},
                new String[] {"a", "t", "p"});
        walk("wrapped", new String[] {"<{0}{1}", "{0}{1}", "{0}{1}>", "!{0}{1}!", "={0}{1}{2}="},
                new String[] {"a", "<", ">", "!", "="});
        String text = "a".repeat(20_000);
        large("all", none, text);
        large("three second", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}t{1}", "{0}p{1}{2}"},
                "a" + "p" + text + "x");
        large("end", new String[] {"{0}s{1}", "{0}m{1}", "{0}{1}", "{0}t{1}", "{0}p{1}q{2}"},
                "a" + "s" + text + "m" + text);
        large("middle", new String[] {"{0}s{1}", "{0}{1}", "{0}e{1}", "", ""}, "a" + "s" + text + "e" + text);
        large("start", new String[] {"{0}{1}", "{0}m{1}", "{0}e{1}", "", ""}, text + "m" + text + "e" + "a");
    }
}
