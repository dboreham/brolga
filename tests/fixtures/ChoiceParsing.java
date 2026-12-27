import java.text.*;
import java.util.*;

/**
 * ChoiceFormat.parse: choices that start one another, repeat or have no characters, null choices,
 * start positions inside and outside the text, and a ParsePosition whose methods are overridden.
 */
public class ChoiceParsing {
    static final class Position extends ParsePosition {
        String calls = "";
        Position(int i) { super(i); }
        public int getIndex() { calls += "g"; return 1; }
        public void setIndex(int i) { calls += "s"; super.setIndex(i); }
        public void setErrorIndex(int i) { calls += "e"; super.setErrorIndex(i); }
    }

    static void parse(ChoiceFormat format, String text, int start) {
        ParsePosition position = new ParsePosition(start);
        position.setErrorIndex(5);
        String result;
        try {
            result = String.valueOf(format.parse(text, position));
        } catch (NullPointerException e) {
            result = "NullPointerException";
        }
        System.out.println(Arrays.toString(format.getFormats()) + " '" + text + "' " + start + " -> " + result + " "
                + position.getIndex() + " " + position.getErrorIndex());
    }

    public static void main(String[] args) throws ParseException {
        for (String pattern : new String[] {"0#a|1#ab", "0#ab|1#a", "0#|1#ab", "0#|1#x", "0#x|1#", "0#|1#",
                "0#ab|1#ab", "1#a|2#a|3#b", "-1#a|0#aa|5#aaa", ""}) {
            for (String text : new String[] {"", "a", "ab", "aaaa", "x", "zab"}) {
                for (int start = 0; start < 2; start++) {
                    parse(new ChoiceFormat(pattern), text, start);
                }
            }
        }
        for (int start : new int[] {-1, 1, 2, 9}) {
            parse(new ChoiceFormat("0#a"), "a", start);
        }
        for (String[] choices : new String[][] {{"q", null}, {null, "q"}, {"q", null, "qq"}, {"a", null},
                {"ab", null}, {"a", "ab", null}, {"", null}, {null}}) {
            double[] limits = new double[choices.length];
            for (int i = 0; i < limits.length; i++) limits[i] = i;
            for (String text : new String[] {"", "q", "ab", "qq"}) {
                parse(new ChoiceFormat(limits, choices), text, 0);
            }
        }
        parse(new ChoiceFormat(new double[] {Double.NaN}, new String[] {"n"}), "n", 0);
        ChoiceFormat format = new ChoiceFormat("0#a");
        for (String text : new String[] {"a", "z"}) {
            Position position = new Position(0);
            System.out.println(format.parse(text, position) + " [" + position.calls + "]");
        }
        parse(new ChoiceFormat(""), "a", 0);
        System.out.println(new ChoiceFormat("").parse(null, new ParsePosition(0)));
        try {
            format.parse(null, new ParsePosition(0));
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
        try {
            format.parse("a", null);
        } catch (NullPointerException e) {
            System.out.println("NullPointerException");
        }
        try {
            format.parseObject("b");
        } catch (ParseException e) {
            System.out.println(e.getMessage() + " " + e.getErrorOffset());
        }
    }
}
