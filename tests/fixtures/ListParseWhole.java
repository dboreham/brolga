import java.text.ListFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.List;

/**
 * Custom patterns where a shorter list writes the start of the text a longer one writes all of:
 * closing text in each pattern, alone and with others. Every list of one to five short elements is
 * formatted and read back by parse and parseObject, as it is and with text after it.
 */
public class ListParseWhole {
    static String read(ListFormat format, String text) {
        StringBuilder out = new StringBuilder("parse ");
        try {
            out.append(shown(format.parse(text)));
        } catch (java.text.ParseException e) {
            out.append("ParseException");
        }
        ParsePosition position = new ParsePosition(1);
        position.setErrorIndex(8);
        Object read = format.parseObject("@" + text, position);
        out.append(" object ").append(read == null ? "null" : shown((List<?>) read));
        return out.append(' ').append(position.getIndex()).append(' ').append(position.getErrorIndex()).toString();
    }

    static String shown(List<?> list) {
        StringBuilder out = new StringBuilder();
        for (Object element : list) {
            out.append('<').append(element).append('>');
        }
        return out.toString();
    }

    static void walk(String name, String[] patterns, String[] elements, String[] tails) {
        ListFormat format = ListFormat.getInstance(patterns);
        List<List<String>> lists = new ArrayList<>();
        lists.add(List.of());
        for (int size = 1; size <= 5; size++) {
            List<List<String>> longer = new ArrayList<>();
            for (List<String> list : lists) {
                for (String element : elements) {
                    List<String> more = new ArrayList<>(list);
                    more.add(element);
                    longer.add(more);
                }
            }
            lists = longer;
            for (List<String> list : lists) {
                String text = format.format(list);
                for (String tail : tails) {
                    System.out.println(name + " " + shown(list) + " +'" + tail + "' " + read(format, text + tail));
                }
            }
        }
    }

    public static void main(String[] args) {
        String[] elements = {"a", "b"};
        String[] tails = {"", "m", "x", "-"};
        walk("review", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}s{1}m", "{0}s{1}m{2}"}, elements, tails);
        walk("two closes", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "{0}t{1}-", ""}, elements, tails);
        walk("three closes", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}", "", "{0}p{1}q{2}-"}, elements, tails);
        walk("end closes", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}-", "{0}t{1}", "{0}p{1}q{2}"}, elements, tails);
        walk("all close", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}-", "", ""}, elements, tails);
        walk("close is a delimiter", new String[] {"{0}s{1}", "{0}m{1}", "{0}e{1}m", "{0}t{1}", "{0}p{1}q{2}"},
                elements, tails);
        walk("wrapped", new String[] {"<{0}s{1}", "{0}m{1}", "{0}e{1}>", "!{0}t{1}!", "={0}p{1}q{2}="}, elements, tails);
    }
}
