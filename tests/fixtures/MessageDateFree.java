import java.text.ChoiceFormat;
import java.text.MessageFormat;
import java.text.ParsePosition;
import java.util.Arrays;
import java.util.Locale;

// MessageFormat with constant patterns that have no date or time element, through each entry the
// compiler sends such a pattern to: the two constructors, applyPattern and the static format.
// Words like "date" and "time" in the text, a nested choice pattern, parsing, cloning and the
// pattern written back behave as on the JVM. The test also checks that no date formatting is
// linked into this program.
public class MessageDateFree {
    public static void main(String[] args) {
        System.out.println(MessageFormat.format("{0} has {1,number} items, {2,choice,0#none|1#one|1<many}", "Ann", 1234.5, 2));
        System.out.println(MessageFormat.format("time: {0}, date: {1}, {2,number,#.#}", "noon", "today", 2.25));
        MessageFormat format = new MessageFormat("{0,choice,0#no files|1#one file|1<{0,number,integer} files} on {1}");
        System.out.println(format.format(new Object[] {3, "disk"}));
        System.out.println(format.format(new Object[] {1, "disk"}));
        MessageFormat us = new MessageFormat("{0,number,currency} and {1,number,percent} '{'quoted'}'", Locale.US);
        System.out.println(us.format(new Object[] {12.5, 0.25}));
        format.applyPattern("dated {1} timed {0}");
        System.out.println(format.format(new Object[] {"a", "b"}));
        System.out.println(Arrays.toString(format.parse("dated x timed y", new ParsePosition(0))));
        MessageFormat copy = (MessageFormat) format.clone();
        System.out.println(copy.equals(format) + " " + copy.toPattern());
        try {
            new MessageFormat("{0,datetime}");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
        // The program's own choices, in no message, bring in no newer element type.
        System.out.println(new ChoiceFormat("0#none|1#one").format(1));
    }
}
