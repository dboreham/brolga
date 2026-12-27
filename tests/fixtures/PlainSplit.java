import java.util.Arrays;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Every method that takes a regular expression, with expressions of every kind, written in the
 * call and chosen at run time. Both give one answer. Generated, one method for each expression,
 * because a parameter is not a constant.
 */
public class PlainSplit {
    static String suffix;
    static final String COMMA = ",";
    static final String DOT = "\\.";

    static String chosen(String text) {
        return text.concat(suffix);
    }

    static String text(Object value) {
        String s = value instanceof String[] a ? a.length + " " + String.join("/", a) : String.valueOf(value);
        var out = new StringBuilder("<");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('{').append((int) c).append('}');
            }
        }
        return out.append('>').toString();
    }

    static String run(Supplier<Object> step) {
        try {
            return text(step.get());
        } catch (NullPointerException e) {
            return "NullPointerException";
        } catch (RuntimeException e) {
            return e.getClass().getName() + " " + e.getMessage();
        }
    }

    static void both(String label, Supplier<Object> constant, Supplier<Object> variable) {
        String first = run(constant);
        String second = run(variable);
        System.out.println(label + " " + first + (first.equals(second) ? "" : " DIFFERS " + second));
    }

    static void split0() {
        for (String in : new String[] {"", "x", ",,,", ",x,,yz,", "xy,z", "" + (char) 0xd83d + "," + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "," + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split(","), () -> in.split(chosen(",")));
            both("split -1", () -> in.split(",", -1), () -> in.split(chosen(","), -1));
            both("delimiters -1", () -> in.splitWithDelimiters(",", -1), () -> in.splitWithDelimiters(chosen(","), -1));
            both("split 0", () -> in.split(",", 0), () -> in.split(chosen(","), 0));
            both("delimiters 0", () -> in.splitWithDelimiters(",", 0), () -> in.splitWithDelimiters(chosen(","), 0));
            both("split 1", () -> in.split(",", 1), () -> in.split(chosen(","), 1));
            both("delimiters 1", () -> in.splitWithDelimiters(",", 1), () -> in.splitWithDelimiters(chosen(","), 1));
            both("split 2", () -> in.split(",", 2), () -> in.split(chosen(","), 2));
            both("delimiters 2", () -> in.splitWithDelimiters(",", 2), () -> in.splitWithDelimiters(chosen(","), 2));
            both("matches", () -> in.matches(","), () -> in.matches(chosen(",")));
            both("Pattern.matches", () -> Pattern.matches(",", in), () -> Pattern.matches(chosen(","), in));
            both("Pattern.matches builder", () -> Pattern.matches(",", new StringBuilder(in)), () -> Pattern.matches(chosen(","), new StringBuilder(in)));
        }
    }

    static void replace0() {
        for (String in : new String[] {"", "x", ",x,,yz,"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll(",", ""), () -> in.replaceAll(chosen(","), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst(",", ""), () -> in.replaceFirst(chosen(","), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll(",", "-"), () -> in.replaceAll(chosen(","), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll(",", chosen("-")), () -> in.replaceAll(chosen(","), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst(",", "-"), () -> in.replaceFirst(chosen(","), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(",", chosen("-")), () -> in.replaceFirst(chosen(","), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll(",", "<<>>"), () -> in.replaceAll(chosen(","), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst(",", "<<>>"), () -> in.replaceFirst(chosen(","), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll(",", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen(","), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst(",", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen(","), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll(",", "$0"), () -> in.replaceAll(chosen(","), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst(",", "$0"), () -> in.replaceFirst(chosen(","), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll(",", "[$0$0]"), () -> in.replaceAll(chosen(","), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst(",", "[$0$0]"), () -> in.replaceFirst(chosen(","), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll(",", "\\\\"), () -> in.replaceAll(chosen(","), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst(",", "\\\\"), () -> in.replaceFirst(chosen(","), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll(",", "\\$1"), () -> in.replaceAll(chosen(","), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst(",", "\\$1"), () -> in.replaceFirst(chosen(","), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll(",", "$1"), () -> in.replaceAll(chosen(","), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll(",", chosen("$1")), () -> in.replaceAll(chosen(","), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst(",", "$1"), () -> in.replaceFirst(chosen(","), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(",", chosen("$1")), () -> in.replaceFirst(chosen(","), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll(",", "$"), () -> in.replaceAll(chosen(","), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst(",", "$"), () -> in.replaceFirst(chosen(","), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll(",", "\\"), () -> in.replaceAll(chosen(","), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst(",", "\\"), () -> in.replaceFirst(chosen(","), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll(",", "${x}"), () -> in.replaceAll(chosen(","), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst(",", "${x}"), () -> in.replaceFirst(chosen(","), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll(",", "$x"), () -> in.replaceAll(chosen(","), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst(",", "$x"), () -> in.replaceFirst(chosen(","), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll(",", null), () -> in.replaceAll(chosen(","), null));
            both("replaceAll chosen replacement", () -> in.replaceAll(",", null), () -> in.replaceAll(chosen(","), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst(",", null), () -> in.replaceFirst(chosen(","), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(",", null), () -> in.replaceFirst(chosen(","), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll(",", ","), () -> in.replaceAll(chosen(","), chosen(",")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst(",", ","), () -> in.replaceFirst(chosen(","), chosen(",")));
        }
    }

    static void split1() {
        for (String in : new String[] {"", "x", "   ", " x  yz ", "xy z", "" + (char) 0xd83d + " " + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + " " + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split(" "), () -> in.split(chosen(" ")));
            both("split -1", () -> in.split(" ", -1), () -> in.split(chosen(" "), -1));
            both("delimiters -1", () -> in.splitWithDelimiters(" ", -1), () -> in.splitWithDelimiters(chosen(" "), -1));
            both("split 0", () -> in.split(" ", 0), () -> in.split(chosen(" "), 0));
            both("delimiters 0", () -> in.splitWithDelimiters(" ", 0), () -> in.splitWithDelimiters(chosen(" "), 0));
            both("split 1", () -> in.split(" ", 1), () -> in.split(chosen(" "), 1));
            both("delimiters 1", () -> in.splitWithDelimiters(" ", 1), () -> in.splitWithDelimiters(chosen(" "), 1));
            both("split 2", () -> in.split(" ", 2), () -> in.split(chosen(" "), 2));
            both("delimiters 2", () -> in.splitWithDelimiters(" ", 2), () -> in.splitWithDelimiters(chosen(" "), 2));
            both("matches", () -> in.matches(" "), () -> in.matches(chosen(" ")));
            both("Pattern.matches", () -> Pattern.matches(" ", in), () -> Pattern.matches(chosen(" "), in));
            both("Pattern.matches builder", () -> Pattern.matches(" ", new StringBuilder(in)), () -> Pattern.matches(chosen(" "), new StringBuilder(in)));
        }
    }

    static void replace1() {
        for (String in : new String[] {"", "x", " x  yz "}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll(" ", ""), () -> in.replaceAll(chosen(" "), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst(" ", ""), () -> in.replaceFirst(chosen(" "), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll(" ", "-"), () -> in.replaceAll(chosen(" "), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll(" ", chosen("-")), () -> in.replaceAll(chosen(" "), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst(" ", "-"), () -> in.replaceFirst(chosen(" "), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(" ", chosen("-")), () -> in.replaceFirst(chosen(" "), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll(" ", "<<>>"), () -> in.replaceAll(chosen(" "), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst(" ", "<<>>"), () -> in.replaceFirst(chosen(" "), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll(" ", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen(" "), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst(" ", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen(" "), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll(" ", "$0"), () -> in.replaceAll(chosen(" "), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst(" ", "$0"), () -> in.replaceFirst(chosen(" "), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll(" ", "[$0$0]"), () -> in.replaceAll(chosen(" "), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst(" ", "[$0$0]"), () -> in.replaceFirst(chosen(" "), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll(" ", "\\\\"), () -> in.replaceAll(chosen(" "), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst(" ", "\\\\"), () -> in.replaceFirst(chosen(" "), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll(" ", "\\$1"), () -> in.replaceAll(chosen(" "), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst(" ", "\\$1"), () -> in.replaceFirst(chosen(" "), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll(" ", "$1"), () -> in.replaceAll(chosen(" "), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll(" ", chosen("$1")), () -> in.replaceAll(chosen(" "), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst(" ", "$1"), () -> in.replaceFirst(chosen(" "), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(" ", chosen("$1")), () -> in.replaceFirst(chosen(" "), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll(" ", "$"), () -> in.replaceAll(chosen(" "), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst(" ", "$"), () -> in.replaceFirst(chosen(" "), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll(" ", "\\"), () -> in.replaceAll(chosen(" "), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst(" ", "\\"), () -> in.replaceFirst(chosen(" "), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll(" ", "${x}"), () -> in.replaceAll(chosen(" "), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst(" ", "${x}"), () -> in.replaceFirst(chosen(" "), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll(" ", "$x"), () -> in.replaceAll(chosen(" "), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst(" ", "$x"), () -> in.replaceFirst(chosen(" "), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll(" ", null), () -> in.replaceAll(chosen(" "), null));
            both("replaceAll chosen replacement", () -> in.replaceAll(" ", null), () -> in.replaceAll(chosen(" "), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst(" ", null), () -> in.replaceFirst(chosen(" "), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(" ", null), () -> in.replaceFirst(chosen(" "), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll(" ", " "), () -> in.replaceAll(chosen(" "), chosen(" ")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst(" ", " "), () -> in.replaceFirst(chosen(" "), chosen(" ")));
        }
    }

    static void split2() {
        for (String in : new String[] {"", "x", "---", "-x--yz-", "xy-z", "" + (char) 0xd83d + "-" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "-" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("-"), () -> in.split(chosen("-")));
            both("split -1", () -> in.split("-", -1), () -> in.split(chosen("-"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("-", -1), () -> in.splitWithDelimiters(chosen("-"), -1));
            both("split 0", () -> in.split("-", 0), () -> in.split(chosen("-"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("-", 0), () -> in.splitWithDelimiters(chosen("-"), 0));
            both("split 1", () -> in.split("-", 1), () -> in.split(chosen("-"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("-", 1), () -> in.splitWithDelimiters(chosen("-"), 1));
            both("split 2", () -> in.split("-", 2), () -> in.split(chosen("-"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("-", 2), () -> in.splitWithDelimiters(chosen("-"), 2));
            both("matches", () -> in.matches("-"), () -> in.matches(chosen("-")));
            both("Pattern.matches", () -> Pattern.matches("-", in), () -> Pattern.matches(chosen("-"), in));
            both("Pattern.matches builder", () -> Pattern.matches("-", new StringBuilder(in)), () -> Pattern.matches(chosen("-"), new StringBuilder(in)));
        }
    }

    static void replace2() {
        for (String in : new String[] {"", "x", "-x--yz-"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("-", ""), () -> in.replaceAll(chosen("-"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("-", ""), () -> in.replaceFirst(chosen("-"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("-", "-"), () -> in.replaceAll(chosen("-"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("-", chosen("-")), () -> in.replaceAll(chosen("-"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("-", "-"), () -> in.replaceFirst(chosen("-"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("-", chosen("-")), () -> in.replaceFirst(chosen("-"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("-", "<<>>"), () -> in.replaceAll(chosen("-"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("-", "<<>>"), () -> in.replaceFirst(chosen("-"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("-", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("-"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("-", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("-"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("-", "$0"), () -> in.replaceAll(chosen("-"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("-", "$0"), () -> in.replaceFirst(chosen("-"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("-", "[$0$0]"), () -> in.replaceAll(chosen("-"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("-", "[$0$0]"), () -> in.replaceFirst(chosen("-"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("-", "\\\\"), () -> in.replaceAll(chosen("-"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("-", "\\\\"), () -> in.replaceFirst(chosen("-"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("-", "\\$1"), () -> in.replaceAll(chosen("-"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("-", "\\$1"), () -> in.replaceFirst(chosen("-"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("-", "$1"), () -> in.replaceAll(chosen("-"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("-", chosen("$1")), () -> in.replaceAll(chosen("-"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("-", "$1"), () -> in.replaceFirst(chosen("-"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("-", chosen("$1")), () -> in.replaceFirst(chosen("-"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("-", "$"), () -> in.replaceAll(chosen("-"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("-", "$"), () -> in.replaceFirst(chosen("-"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("-", "\\"), () -> in.replaceAll(chosen("-"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("-", "\\"), () -> in.replaceFirst(chosen("-"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("-", "${x}"), () -> in.replaceAll(chosen("-"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("-", "${x}"), () -> in.replaceFirst(chosen("-"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("-", "$x"), () -> in.replaceAll(chosen("-"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("-", "$x"), () -> in.replaceFirst(chosen("-"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("-", null), () -> in.replaceAll(chosen("-"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("-", null), () -> in.replaceAll(chosen("-"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("-", null), () -> in.replaceFirst(chosen("-"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("-", null), () -> in.replaceFirst(chosen("-"), null));
            both("replaceAll" + " " + "1", () -> in.replaceAll("-", "-"), () -> in.replaceAll(chosen("-"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("-", chosen("-")), () -> in.replaceAll(chosen("-"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("-", "-"), () -> in.replaceFirst(chosen("-"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("-", chosen("-")), () -> in.replaceFirst(chosen("-"), chosen("-")));
        }
    }

    static void split3() {
        for (String in : new String[] {"", "x", "]]]", "]x]]yz]", "xy]z", "" + (char) 0xd83d + "]" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "]" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("]"), () -> in.split(chosen("]")));
            both("split -1", () -> in.split("]", -1), () -> in.split(chosen("]"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("]", -1), () -> in.splitWithDelimiters(chosen("]"), -1));
            both("split 0", () -> in.split("]", 0), () -> in.split(chosen("]"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("]", 0), () -> in.splitWithDelimiters(chosen("]"), 0));
            both("split 1", () -> in.split("]", 1), () -> in.split(chosen("]"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("]", 1), () -> in.splitWithDelimiters(chosen("]"), 1));
            both("split 2", () -> in.split("]", 2), () -> in.split(chosen("]"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("]", 2), () -> in.splitWithDelimiters(chosen("]"), 2));
            both("matches", () -> in.matches("]"), () -> in.matches(chosen("]")));
            both("Pattern.matches", () -> Pattern.matches("]", in), () -> Pattern.matches(chosen("]"), in));
            both("Pattern.matches builder", () -> Pattern.matches("]", new StringBuilder(in)), () -> Pattern.matches(chosen("]"), new StringBuilder(in)));
        }
    }

    static void replace3() {
        for (String in : new String[] {"", "x", "]x]]yz]"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("]", ""), () -> in.replaceAll(chosen("]"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("]", ""), () -> in.replaceFirst(chosen("]"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("]", "-"), () -> in.replaceAll(chosen("]"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("]", chosen("-")), () -> in.replaceAll(chosen("]"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("]", "-"), () -> in.replaceFirst(chosen("]"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("]", chosen("-")), () -> in.replaceFirst(chosen("]"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("]", "<<>>"), () -> in.replaceAll(chosen("]"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("]", "<<>>"), () -> in.replaceFirst(chosen("]"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("]", "$0"), () -> in.replaceAll(chosen("]"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("]", "$0"), () -> in.replaceFirst(chosen("]"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("]", "[$0$0]"), () -> in.replaceAll(chosen("]"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("]", "[$0$0]"), () -> in.replaceFirst(chosen("]"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("]", "\\\\"), () -> in.replaceAll(chosen("]"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("]", "\\\\"), () -> in.replaceFirst(chosen("]"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("]", "\\$1"), () -> in.replaceAll(chosen("]"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("]", "\\$1"), () -> in.replaceFirst(chosen("]"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("]", "$1"), () -> in.replaceAll(chosen("]"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("]", chosen("$1")), () -> in.replaceAll(chosen("]"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("]", "$1"), () -> in.replaceFirst(chosen("]"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("]", chosen("$1")), () -> in.replaceFirst(chosen("]"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("]", "$"), () -> in.replaceAll(chosen("]"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("]", "$"), () -> in.replaceFirst(chosen("]"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("]", "\\"), () -> in.replaceAll(chosen("]"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("]", "\\"), () -> in.replaceFirst(chosen("]"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("]", "${x}"), () -> in.replaceAll(chosen("]"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("]", "${x}"), () -> in.replaceFirst(chosen("]"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("]", "$x"), () -> in.replaceAll(chosen("]"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("]", "$x"), () -> in.replaceFirst(chosen("]"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("]", null), () -> in.replaceAll(chosen("]"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("]", null), () -> in.replaceAll(chosen("]"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("]", null), () -> in.replaceFirst(chosen("]"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("]", null), () -> in.replaceFirst(chosen("]"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("]", "]"), () -> in.replaceAll(chosen("]"), chosen("]")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("]", "]"), () -> in.replaceFirst(chosen("]"), chosen("]")));
        }
    }

    static void split4() {
        for (String in : new String[] {"", "x", "\n\n\n", "\nx\n\nyz\n", "xy\nz", "" + (char) 0xd83d + "\n" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\n" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\n"), () -> in.split(chosen("\n")));
            both("split -1", () -> in.split("\n", -1), () -> in.split(chosen("\n"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\n", -1), () -> in.splitWithDelimiters(chosen("\n"), -1));
            both("split 0", () -> in.split("\n", 0), () -> in.split(chosen("\n"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\n", 0), () -> in.splitWithDelimiters(chosen("\n"), 0));
            both("split 1", () -> in.split("\n", 1), () -> in.split(chosen("\n"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\n", 1), () -> in.splitWithDelimiters(chosen("\n"), 1));
            both("split 2", () -> in.split("\n", 2), () -> in.split(chosen("\n"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\n", 2), () -> in.splitWithDelimiters(chosen("\n"), 2));
            both("matches", () -> in.matches("\n"), () -> in.matches(chosen("\n")));
            both("Pattern.matches", () -> Pattern.matches("\n", in), () -> Pattern.matches(chosen("\n"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\n", new StringBuilder(in)), () -> Pattern.matches(chosen("\n"), new StringBuilder(in)));
        }
    }

    static void replace4() {
        for (String in : new String[] {"", "x", "\nx\n\nyz\n"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\n", ""), () -> in.replaceAll(chosen("\n"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\n", ""), () -> in.replaceFirst(chosen("\n"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\n", "-"), () -> in.replaceAll(chosen("\n"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\n", chosen("-")), () -> in.replaceAll(chosen("\n"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\n", "-"), () -> in.replaceFirst(chosen("\n"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\n", chosen("-")), () -> in.replaceFirst(chosen("\n"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\n", "<<>>"), () -> in.replaceAll(chosen("\n"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\n", "<<>>"), () -> in.replaceFirst(chosen("\n"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\n", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\n"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\n", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\n"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\n", "$0"), () -> in.replaceAll(chosen("\n"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\n", "$0"), () -> in.replaceFirst(chosen("\n"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\n", "[$0$0]"), () -> in.replaceAll(chosen("\n"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\n", "[$0$0]"), () -> in.replaceFirst(chosen("\n"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\n", "\\\\"), () -> in.replaceAll(chosen("\n"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\n", "\\\\"), () -> in.replaceFirst(chosen("\n"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\n", "\\$1"), () -> in.replaceAll(chosen("\n"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\n", "\\$1"), () -> in.replaceFirst(chosen("\n"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\n", "$1"), () -> in.replaceAll(chosen("\n"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\n", chosen("$1")), () -> in.replaceAll(chosen("\n"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\n", "$1"), () -> in.replaceFirst(chosen("\n"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\n", chosen("$1")), () -> in.replaceFirst(chosen("\n"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\n", "$"), () -> in.replaceAll(chosen("\n"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\n", "$"), () -> in.replaceFirst(chosen("\n"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\n", "\\"), () -> in.replaceAll(chosen("\n"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\n", "\\"), () -> in.replaceFirst(chosen("\n"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\n", "${x}"), () -> in.replaceAll(chosen("\n"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\n", "${x}"), () -> in.replaceFirst(chosen("\n"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\n", "$x"), () -> in.replaceAll(chosen("\n"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\n", "$x"), () -> in.replaceFirst(chosen("\n"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\n", null), () -> in.replaceAll(chosen("\n"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\n", null), () -> in.replaceAll(chosen("\n"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\n", null), () -> in.replaceFirst(chosen("\n"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\n", null), () -> in.replaceFirst(chosen("\n"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\n", "\n"), () -> in.replaceAll(chosen("\n"), chosen("\n")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\n", "\n"), () -> in.replaceFirst(chosen("\n"), chosen("\n")));
        }
    }

    static void split5() {
        for (String in : new String[] {"", "x", "\351\351\351", "\351x\351\351yz\351", "xy\351z", "" + (char) 0xd83d + "\351" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\351" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\351"), () -> in.split(chosen("\351")));
            both("split -1", () -> in.split("\351", -1), () -> in.split(chosen("\351"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\351", -1), () -> in.splitWithDelimiters(chosen("\351"), -1));
            both("split 0", () -> in.split("\351", 0), () -> in.split(chosen("\351"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\351", 0), () -> in.splitWithDelimiters(chosen("\351"), 0));
            both("split 1", () -> in.split("\351", 1), () -> in.split(chosen("\351"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\351", 1), () -> in.splitWithDelimiters(chosen("\351"), 1));
            both("split 2", () -> in.split("\351", 2), () -> in.split(chosen("\351"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\351", 2), () -> in.splitWithDelimiters(chosen("\351"), 2));
            both("matches", () -> in.matches("\351"), () -> in.matches(chosen("\351")));
            both("Pattern.matches", () -> Pattern.matches("\351", in), () -> Pattern.matches(chosen("\351"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\351", new StringBuilder(in)), () -> Pattern.matches(chosen("\351"), new StringBuilder(in)));
        }
    }

    static void replace5() {
        for (String in : new String[] {"", "x", "\351x\351\351yz\351"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\351", ""), () -> in.replaceAll(chosen("\351"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\351", ""), () -> in.replaceFirst(chosen("\351"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\351", "-"), () -> in.replaceAll(chosen("\351"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\351", chosen("-")), () -> in.replaceAll(chosen("\351"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\351", "-"), () -> in.replaceFirst(chosen("\351"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\351", chosen("-")), () -> in.replaceFirst(chosen("\351"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\351", "<<>>"), () -> in.replaceAll(chosen("\351"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\351", "<<>>"), () -> in.replaceFirst(chosen("\351"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\351", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\351"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\351", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\351"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\351", "$0"), () -> in.replaceAll(chosen("\351"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\351", "$0"), () -> in.replaceFirst(chosen("\351"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\351", "[$0$0]"), () -> in.replaceAll(chosen("\351"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\351", "[$0$0]"), () -> in.replaceFirst(chosen("\351"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\351", "\\\\"), () -> in.replaceAll(chosen("\351"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\351", "\\\\"), () -> in.replaceFirst(chosen("\351"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\351", "\\$1"), () -> in.replaceAll(chosen("\351"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\351", "\\$1"), () -> in.replaceFirst(chosen("\351"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\351", "$1"), () -> in.replaceAll(chosen("\351"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\351", chosen("$1")), () -> in.replaceAll(chosen("\351"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\351", "$1"), () -> in.replaceFirst(chosen("\351"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\351", chosen("$1")), () -> in.replaceFirst(chosen("\351"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\351", "$"), () -> in.replaceAll(chosen("\351"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\351", "$"), () -> in.replaceFirst(chosen("\351"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\351", "\\"), () -> in.replaceAll(chosen("\351"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\351", "\\"), () -> in.replaceFirst(chosen("\351"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\351", "${x}"), () -> in.replaceAll(chosen("\351"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\351", "${x}"), () -> in.replaceFirst(chosen("\351"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\351", "$x"), () -> in.replaceAll(chosen("\351"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\351", "$x"), () -> in.replaceFirst(chosen("\351"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\351", null), () -> in.replaceAll(chosen("\351"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\351", null), () -> in.replaceAll(chosen("\351"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\351", null), () -> in.replaceFirst(chosen("\351"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\351", null), () -> in.replaceFirst(chosen("\351"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\351", "\351"), () -> in.replaceAll(chosen("\351"), chosen("\351")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\351", "\351"), () -> in.replaceFirst(chosen("\351"), chosen("\351")));
        }
    }

    static void split6() {
        for (String in : new String[] {"", "x", ": : : ", ": x: : yz: ", "x:y: z", "" + (char) 0xd83d + ": " + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ": " + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split(": "), () -> in.split(chosen(": ")));
            both("split -1", () -> in.split(": ", -1), () -> in.split(chosen(": "), -1));
            both("delimiters -1", () -> in.splitWithDelimiters(": ", -1), () -> in.splitWithDelimiters(chosen(": "), -1));
            both("split 0", () -> in.split(": ", 0), () -> in.split(chosen(": "), 0));
            both("delimiters 0", () -> in.splitWithDelimiters(": ", 0), () -> in.splitWithDelimiters(chosen(": "), 0));
            both("split 1", () -> in.split(": ", 1), () -> in.split(chosen(": "), 1));
            both("delimiters 1", () -> in.splitWithDelimiters(": ", 1), () -> in.splitWithDelimiters(chosen(": "), 1));
            both("split 2", () -> in.split(": ", 2), () -> in.split(chosen(": "), 2));
            both("delimiters 2", () -> in.splitWithDelimiters(": ", 2), () -> in.splitWithDelimiters(chosen(": "), 2));
            both("matches", () -> in.matches(": "), () -> in.matches(chosen(": ")));
            both("Pattern.matches", () -> Pattern.matches(": ", in), () -> Pattern.matches(chosen(": "), in));
            both("Pattern.matches builder", () -> Pattern.matches(": ", new StringBuilder(in)), () -> Pattern.matches(chosen(": "), new StringBuilder(in)));
        }
    }

    static void replace6() {
        for (String in : new String[] {"", "x", ": x: : yz: "}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll(": ", ""), () -> in.replaceAll(chosen(": "), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst(": ", ""), () -> in.replaceFirst(chosen(": "), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll(": ", "-"), () -> in.replaceAll(chosen(": "), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll(": ", chosen("-")), () -> in.replaceAll(chosen(": "), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst(": ", "-"), () -> in.replaceFirst(chosen(": "), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(": ", chosen("-")), () -> in.replaceFirst(chosen(": "), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll(": ", "<<>>"), () -> in.replaceAll(chosen(": "), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst(": ", "<<>>"), () -> in.replaceFirst(chosen(": "), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll(": ", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen(": "), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst(": ", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen(": "), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll(": ", "$0"), () -> in.replaceAll(chosen(": "), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst(": ", "$0"), () -> in.replaceFirst(chosen(": "), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll(": ", "[$0$0]"), () -> in.replaceAll(chosen(": "), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst(": ", "[$0$0]"), () -> in.replaceFirst(chosen(": "), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll(": ", "\\\\"), () -> in.replaceAll(chosen(": "), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst(": ", "\\\\"), () -> in.replaceFirst(chosen(": "), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll(": ", "\\$1"), () -> in.replaceAll(chosen(": "), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst(": ", "\\$1"), () -> in.replaceFirst(chosen(": "), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll(": ", "$1"), () -> in.replaceAll(chosen(": "), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll(": ", chosen("$1")), () -> in.replaceAll(chosen(": "), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst(": ", "$1"), () -> in.replaceFirst(chosen(": "), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(": ", chosen("$1")), () -> in.replaceFirst(chosen(": "), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll(": ", "$"), () -> in.replaceAll(chosen(": "), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst(": ", "$"), () -> in.replaceFirst(chosen(": "), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll(": ", "\\"), () -> in.replaceAll(chosen(": "), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst(": ", "\\"), () -> in.replaceFirst(chosen(": "), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll(": ", "${x}"), () -> in.replaceAll(chosen(": "), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst(": ", "${x}"), () -> in.replaceFirst(chosen(": "), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll(": ", "$x"), () -> in.replaceAll(chosen(": "), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst(": ", "$x"), () -> in.replaceFirst(chosen(": "), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll(": ", null), () -> in.replaceAll(chosen(": "), null));
            both("replaceAll chosen replacement", () -> in.replaceAll(": ", null), () -> in.replaceAll(chosen(": "), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst(": ", null), () -> in.replaceFirst(chosen(": "), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(": ", null), () -> in.replaceFirst(chosen(": "), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll(": ", ": "), () -> in.replaceAll(chosen(": "), chosen(": ")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst(": ", ": "), () -> in.replaceFirst(chosen(": "), chosen(": ")));
        }
    }

    static void split7() {
        for (String in : new String[] {"", "x", "aaaaaa", "aaxaaaayzaa", "xayaaz", "" + (char) 0xd83d + "aa" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "aa" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("aa"), () -> in.split(chosen("aa")));
            both("split -1", () -> in.split("aa", -1), () -> in.split(chosen("aa"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("aa", -1), () -> in.splitWithDelimiters(chosen("aa"), -1));
            both("split 0", () -> in.split("aa", 0), () -> in.split(chosen("aa"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("aa", 0), () -> in.splitWithDelimiters(chosen("aa"), 0));
            both("split 1", () -> in.split("aa", 1), () -> in.split(chosen("aa"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("aa", 1), () -> in.splitWithDelimiters(chosen("aa"), 1));
            both("split 2", () -> in.split("aa", 2), () -> in.split(chosen("aa"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("aa", 2), () -> in.splitWithDelimiters(chosen("aa"), 2));
            both("matches", () -> in.matches("aa"), () -> in.matches(chosen("aa")));
            both("Pattern.matches", () -> Pattern.matches("aa", in), () -> Pattern.matches(chosen("aa"), in));
            both("Pattern.matches builder", () -> Pattern.matches("aa", new StringBuilder(in)), () -> Pattern.matches(chosen("aa"), new StringBuilder(in)));
        }
    }

    static void replace7() {
        for (String in : new String[] {"", "x", "aaxaaaayzaa"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("aa", ""), () -> in.replaceAll(chosen("aa"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("aa", ""), () -> in.replaceFirst(chosen("aa"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("aa", "-"), () -> in.replaceAll(chosen("aa"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("aa", chosen("-")), () -> in.replaceAll(chosen("aa"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("aa", "-"), () -> in.replaceFirst(chosen("aa"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("aa", chosen("-")), () -> in.replaceFirst(chosen("aa"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("aa", "<<>>"), () -> in.replaceAll(chosen("aa"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("aa", "<<>>"), () -> in.replaceFirst(chosen("aa"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("aa", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("aa"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("aa", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("aa"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("aa", "$0"), () -> in.replaceAll(chosen("aa"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("aa", "$0"), () -> in.replaceFirst(chosen("aa"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("aa", "[$0$0]"), () -> in.replaceAll(chosen("aa"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("aa", "[$0$0]"), () -> in.replaceFirst(chosen("aa"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("aa", "\\\\"), () -> in.replaceAll(chosen("aa"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("aa", "\\\\"), () -> in.replaceFirst(chosen("aa"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("aa", "\\$1"), () -> in.replaceAll(chosen("aa"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("aa", "\\$1"), () -> in.replaceFirst(chosen("aa"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("aa", "$1"), () -> in.replaceAll(chosen("aa"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("aa", chosen("$1")), () -> in.replaceAll(chosen("aa"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("aa", "$1"), () -> in.replaceFirst(chosen("aa"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("aa", chosen("$1")), () -> in.replaceFirst(chosen("aa"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("aa", "$"), () -> in.replaceAll(chosen("aa"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("aa", "$"), () -> in.replaceFirst(chosen("aa"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("aa", "\\"), () -> in.replaceAll(chosen("aa"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("aa", "\\"), () -> in.replaceFirst(chosen("aa"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("aa", "${x}"), () -> in.replaceAll(chosen("aa"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("aa", "${x}"), () -> in.replaceFirst(chosen("aa"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("aa", "$x"), () -> in.replaceAll(chosen("aa"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("aa", "$x"), () -> in.replaceFirst(chosen("aa"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("aa", null), () -> in.replaceAll(chosen("aa"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("aa", null), () -> in.replaceAll(chosen("aa"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("aa", null), () -> in.replaceFirst(chosen("aa"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("aa", null), () -> in.replaceFirst(chosen("aa"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("aa", "aa"), () -> in.replaceAll(chosen("aa"), chosen("aa")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("aa", "aa"), () -> in.replaceFirst(chosen("aa"), chosen("aa")));
        }
    }

    static void split8() {
        for (String in : new String[] {"", "x", "->->->", "->x->->yz->", "x-y->z", "" + (char) 0xd83d + "->" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "->" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("->"), () -> in.split(chosen("->")));
            both("split -1", () -> in.split("->", -1), () -> in.split(chosen("->"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("->", -1), () -> in.splitWithDelimiters(chosen("->"), -1));
            both("split 0", () -> in.split("->", 0), () -> in.split(chosen("->"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("->", 0), () -> in.splitWithDelimiters(chosen("->"), 0));
            both("split 1", () -> in.split("->", 1), () -> in.split(chosen("->"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("->", 1), () -> in.splitWithDelimiters(chosen("->"), 1));
            both("split 2", () -> in.split("->", 2), () -> in.split(chosen("->"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("->", 2), () -> in.splitWithDelimiters(chosen("->"), 2));
            both("matches", () -> in.matches("->"), () -> in.matches(chosen("->")));
            both("Pattern.matches", () -> Pattern.matches("->", in), () -> Pattern.matches(chosen("->"), in));
            both("Pattern.matches builder", () -> Pattern.matches("->", new StringBuilder(in)), () -> Pattern.matches(chosen("->"), new StringBuilder(in)));
        }
    }

    static void replace8() {
        for (String in : new String[] {"", "x", "->x->->yz->"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("->", ""), () -> in.replaceAll(chosen("->"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("->", ""), () -> in.replaceFirst(chosen("->"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("->", "-"), () -> in.replaceAll(chosen("->"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("->", chosen("-")), () -> in.replaceAll(chosen("->"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("->", "-"), () -> in.replaceFirst(chosen("->"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("->", chosen("-")), () -> in.replaceFirst(chosen("->"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("->", "<<>>"), () -> in.replaceAll(chosen("->"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("->", "<<>>"), () -> in.replaceFirst(chosen("->"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("->", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("->"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("->", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("->"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("->", "$0"), () -> in.replaceAll(chosen("->"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("->", "$0"), () -> in.replaceFirst(chosen("->"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("->", "[$0$0]"), () -> in.replaceAll(chosen("->"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("->", "[$0$0]"), () -> in.replaceFirst(chosen("->"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("->", "\\\\"), () -> in.replaceAll(chosen("->"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("->", "\\\\"), () -> in.replaceFirst(chosen("->"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("->", "\\$1"), () -> in.replaceAll(chosen("->"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("->", "\\$1"), () -> in.replaceFirst(chosen("->"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("->", "$1"), () -> in.replaceAll(chosen("->"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("->", chosen("$1")), () -> in.replaceAll(chosen("->"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("->", "$1"), () -> in.replaceFirst(chosen("->"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("->", chosen("$1")), () -> in.replaceFirst(chosen("->"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("->", "$"), () -> in.replaceAll(chosen("->"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("->", "$"), () -> in.replaceFirst(chosen("->"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("->", "\\"), () -> in.replaceAll(chosen("->"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("->", "\\"), () -> in.replaceFirst(chosen("->"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("->", "${x}"), () -> in.replaceAll(chosen("->"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("->", "${x}"), () -> in.replaceFirst(chosen("->"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("->", "$x"), () -> in.replaceAll(chosen("->"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("->", "$x"), () -> in.replaceFirst(chosen("->"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("->", null), () -> in.replaceAll(chosen("->"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("->", null), () -> in.replaceAll(chosen("->"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("->", null), () -> in.replaceFirst(chosen("->"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("->", null), () -> in.replaceFirst(chosen("->"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("->", "->"), () -> in.replaceAll(chosen("->"), chosen("->")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("->", "->"), () -> in.replaceFirst(chosen("->"), chosen("->")));
        }
    }

    static void split9() {
        for (String in : new String[] {"", "x", "a]}a]}a]}", "a]}xa]}a]}yza]}", "xa]ya]}z", "" + (char) 0xd83d + "a]}" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a]}" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a]}"), () -> in.split(chosen("a]}")));
            both("split -1", () -> in.split("a]}", -1), () -> in.split(chosen("a]}"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a]}", -1), () -> in.splitWithDelimiters(chosen("a]}"), -1));
            both("split 0", () -> in.split("a]}", 0), () -> in.split(chosen("a]}"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a]}", 0), () -> in.splitWithDelimiters(chosen("a]}"), 0));
            both("split 1", () -> in.split("a]}", 1), () -> in.split(chosen("a]}"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a]}", 1), () -> in.splitWithDelimiters(chosen("a]}"), 1));
            both("split 2", () -> in.split("a]}", 2), () -> in.split(chosen("a]}"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a]}", 2), () -> in.splitWithDelimiters(chosen("a]}"), 2));
            both("matches", () -> in.matches("a]}"), () -> in.matches(chosen("a]}")));
            both("Pattern.matches", () -> Pattern.matches("a]}", in), () -> Pattern.matches(chosen("a]}"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a]}", new StringBuilder(in)), () -> Pattern.matches(chosen("a]}"), new StringBuilder(in)));
        }
    }

    static void replace9() {
        for (String in : new String[] {"", "x", "a]}xa]}a]}yza]}"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a]}", ""), () -> in.replaceAll(chosen("a]}"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a]}", ""), () -> in.replaceFirst(chosen("a]}"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a]}", "-"), () -> in.replaceAll(chosen("a]}"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a]}", chosen("-")), () -> in.replaceAll(chosen("a]}"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a]}", "-"), () -> in.replaceFirst(chosen("a]}"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a]}", chosen("-")), () -> in.replaceFirst(chosen("a]}"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a]}", "<<>>"), () -> in.replaceAll(chosen("a]}"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a]}", "<<>>"), () -> in.replaceFirst(chosen("a]}"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a]}", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a]}"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a]}", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a]}"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a]}", "$0"), () -> in.replaceAll(chosen("a]}"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a]}", "$0"), () -> in.replaceFirst(chosen("a]}"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a]}", "[$0$0]"), () -> in.replaceAll(chosen("a]}"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a]}", "[$0$0]"), () -> in.replaceFirst(chosen("a]}"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a]}", "\\\\"), () -> in.replaceAll(chosen("a]}"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a]}", "\\\\"), () -> in.replaceFirst(chosen("a]}"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a]}", "\\$1"), () -> in.replaceAll(chosen("a]}"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a]}", "\\$1"), () -> in.replaceFirst(chosen("a]}"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a]}", "$1"), () -> in.replaceAll(chosen("a]}"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a]}", chosen("$1")), () -> in.replaceAll(chosen("a]}"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a]}", "$1"), () -> in.replaceFirst(chosen("a]}"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a]}", chosen("$1")), () -> in.replaceFirst(chosen("a]}"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a]}", "$"), () -> in.replaceAll(chosen("a]}"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a]}", "$"), () -> in.replaceFirst(chosen("a]}"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a]}", "\\"), () -> in.replaceAll(chosen("a]}"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a]}", "\\"), () -> in.replaceFirst(chosen("a]}"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a]}", "${x}"), () -> in.replaceAll(chosen("a]}"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a]}", "${x}"), () -> in.replaceFirst(chosen("a]}"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a]}", "$x"), () -> in.replaceAll(chosen("a]}"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a]}", "$x"), () -> in.replaceFirst(chosen("a]}"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a]}", null), () -> in.replaceAll(chosen("a]}"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a]}", null), () -> in.replaceAll(chosen("a]}"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a]}", null), () -> in.replaceFirst(chosen("a]}"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a]}", null), () -> in.replaceFirst(chosen("a]}"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a]}", "a]}"), () -> in.replaceAll(chosen("a]}"), chosen("a]}")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a]}", "a]}"), () -> in.replaceFirst(chosen("a]}"), chosen("a]}")));
        }
    }

    static void split10() {
        for (String in : new String[] {"", "x", "...", ".x..yz.", "xy.z", "" + (char) 0xd83d + "." + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "." + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\."), () -> in.split(chosen("\\.")));
            both("split -1", () -> in.split("\\.", -1), () -> in.split(chosen("\\."), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\.", -1), () -> in.splitWithDelimiters(chosen("\\."), -1));
            both("split 0", () -> in.split("\\.", 0), () -> in.split(chosen("\\."), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\.", 0), () -> in.splitWithDelimiters(chosen("\\."), 0));
            both("split 1", () -> in.split("\\.", 1), () -> in.split(chosen("\\."), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\.", 1), () -> in.splitWithDelimiters(chosen("\\."), 1));
            both("split 2", () -> in.split("\\.", 2), () -> in.split(chosen("\\."), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\.", 2), () -> in.splitWithDelimiters(chosen("\\."), 2));
            both("matches", () -> in.matches("\\."), () -> in.matches(chosen("\\.")));
            both("Pattern.matches", () -> Pattern.matches("\\.", in), () -> Pattern.matches(chosen("\\."), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\.", new StringBuilder(in)), () -> Pattern.matches(chosen("\\."), new StringBuilder(in)));
        }
    }

    static void replace10() {
        for (String in : new String[] {"", "x", ".x..yz."}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\.", ""), () -> in.replaceAll(chosen("\\."), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\.", ""), () -> in.replaceFirst(chosen("\\."), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\.", "-"), () -> in.replaceAll(chosen("\\."), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\.", chosen("-")), () -> in.replaceAll(chosen("\\."), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\.", "-"), () -> in.replaceFirst(chosen("\\."), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\.", chosen("-")), () -> in.replaceFirst(chosen("\\."), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\.", "<<>>"), () -> in.replaceAll(chosen("\\."), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\.", "<<>>"), () -> in.replaceFirst(chosen("\\."), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\.", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\."), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\.", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\."), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\.", "$0"), () -> in.replaceAll(chosen("\\."), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\.", "$0"), () -> in.replaceFirst(chosen("\\."), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\.", "[$0$0]"), () -> in.replaceAll(chosen("\\."), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\.", "[$0$0]"), () -> in.replaceFirst(chosen("\\."), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\.", "\\\\"), () -> in.replaceAll(chosen("\\."), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\.", "\\\\"), () -> in.replaceFirst(chosen("\\."), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\.", "\\$1"), () -> in.replaceAll(chosen("\\."), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\.", "\\$1"), () -> in.replaceFirst(chosen("\\."), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\.", "$1"), () -> in.replaceAll(chosen("\\."), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\.", chosen("$1")), () -> in.replaceAll(chosen("\\."), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\.", "$1"), () -> in.replaceFirst(chosen("\\."), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\.", chosen("$1")), () -> in.replaceFirst(chosen("\\."), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\.", "$"), () -> in.replaceAll(chosen("\\."), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\.", "$"), () -> in.replaceFirst(chosen("\\."), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\.", "\\"), () -> in.replaceAll(chosen("\\."), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\.", "\\"), () -> in.replaceFirst(chosen("\\."), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\.", "${x}"), () -> in.replaceAll(chosen("\\."), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\.", "${x}"), () -> in.replaceFirst(chosen("\\."), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\.", "$x"), () -> in.replaceAll(chosen("\\."), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\.", "$x"), () -> in.replaceFirst(chosen("\\."), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\.", null), () -> in.replaceAll(chosen("\\."), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\.", null), () -> in.replaceAll(chosen("\\."), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\.", null), () -> in.replaceFirst(chosen("\\."), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\.", null), () -> in.replaceFirst(chosen("\\."), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\.", "\\."), () -> in.replaceAll(chosen("\\."), chosen("\\.")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\.", "\\."), () -> in.replaceFirst(chosen("\\."), chosen("\\.")));
        }
    }

    static void split11() {
        for (String in : new String[] {"", "x", "|||", "|x||yz|", "xy|z", "" + (char) 0xd83d + "|" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "|" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\|"), () -> in.split(chosen("\\|")));
            both("split -1", () -> in.split("\\|", -1), () -> in.split(chosen("\\|"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\|", -1), () -> in.splitWithDelimiters(chosen("\\|"), -1));
            both("split 0", () -> in.split("\\|", 0), () -> in.split(chosen("\\|"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\|", 0), () -> in.splitWithDelimiters(chosen("\\|"), 0));
            both("split 1", () -> in.split("\\|", 1), () -> in.split(chosen("\\|"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\|", 1), () -> in.splitWithDelimiters(chosen("\\|"), 1));
            both("split 2", () -> in.split("\\|", 2), () -> in.split(chosen("\\|"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\|", 2), () -> in.splitWithDelimiters(chosen("\\|"), 2));
            both("matches", () -> in.matches("\\|"), () -> in.matches(chosen("\\|")));
            both("Pattern.matches", () -> Pattern.matches("\\|", in), () -> Pattern.matches(chosen("\\|"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\|", new StringBuilder(in)), () -> Pattern.matches(chosen("\\|"), new StringBuilder(in)));
        }
    }

    static void replace11() {
        for (String in : new String[] {"", "x", "|x||yz|"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\|", ""), () -> in.replaceAll(chosen("\\|"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\|", ""), () -> in.replaceFirst(chosen("\\|"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\|", "-"), () -> in.replaceAll(chosen("\\|"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\|", chosen("-")), () -> in.replaceAll(chosen("\\|"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\|", "-"), () -> in.replaceFirst(chosen("\\|"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\|", chosen("-")), () -> in.replaceFirst(chosen("\\|"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\|", "<<>>"), () -> in.replaceAll(chosen("\\|"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\|", "<<>>"), () -> in.replaceFirst(chosen("\\|"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\|", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\|"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\|", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\|"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\|", "$0"), () -> in.replaceAll(chosen("\\|"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\|", "$0"), () -> in.replaceFirst(chosen("\\|"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\|", "[$0$0]"), () -> in.replaceAll(chosen("\\|"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\|", "[$0$0]"), () -> in.replaceFirst(chosen("\\|"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\|", "\\\\"), () -> in.replaceAll(chosen("\\|"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\|", "\\\\"), () -> in.replaceFirst(chosen("\\|"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\|", "\\$1"), () -> in.replaceAll(chosen("\\|"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\|", "\\$1"), () -> in.replaceFirst(chosen("\\|"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\|", "$1"), () -> in.replaceAll(chosen("\\|"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\|", chosen("$1")), () -> in.replaceAll(chosen("\\|"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\|", "$1"), () -> in.replaceFirst(chosen("\\|"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\|", chosen("$1")), () -> in.replaceFirst(chosen("\\|"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\|", "$"), () -> in.replaceAll(chosen("\\|"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\|", "$"), () -> in.replaceFirst(chosen("\\|"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\|", "\\"), () -> in.replaceAll(chosen("\\|"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\|", "\\"), () -> in.replaceFirst(chosen("\\|"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\|", "${x}"), () -> in.replaceAll(chosen("\\|"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\|", "${x}"), () -> in.replaceFirst(chosen("\\|"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\|", "$x"), () -> in.replaceAll(chosen("\\|"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\|", "$x"), () -> in.replaceFirst(chosen("\\|"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\|", null), () -> in.replaceAll(chosen("\\|"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\|", null), () -> in.replaceAll(chosen("\\|"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\|", null), () -> in.replaceFirst(chosen("\\|"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\|", null), () -> in.replaceFirst(chosen("\\|"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\|", "\\|"), () -> in.replaceAll(chosen("\\|"), chosen("\\|")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\|", "\\|"), () -> in.replaceFirst(chosen("\\|"), chosen("\\|")));
        }
    }

    static void split12() {
        for (String in : new String[] {"", "x", "\\\\\\", "\\x\\\\yz\\", "xy\\z", "" + (char) 0xd83d + "\\" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\\" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\\\"), () -> in.split(chosen("\\\\")));
            both("split -1", () -> in.split("\\\\", -1), () -> in.split(chosen("\\\\"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\\\", -1), () -> in.splitWithDelimiters(chosen("\\\\"), -1));
            both("split 0", () -> in.split("\\\\", 0), () -> in.split(chosen("\\\\"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\\\", 0), () -> in.splitWithDelimiters(chosen("\\\\"), 0));
            both("split 1", () -> in.split("\\\\", 1), () -> in.split(chosen("\\\\"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\\\", 1), () -> in.splitWithDelimiters(chosen("\\\\"), 1));
            both("split 2", () -> in.split("\\\\", 2), () -> in.split(chosen("\\\\"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\\\", 2), () -> in.splitWithDelimiters(chosen("\\\\"), 2));
            both("matches", () -> in.matches("\\\\"), () -> in.matches(chosen("\\\\")));
            both("Pattern.matches", () -> Pattern.matches("\\\\", in), () -> Pattern.matches(chosen("\\\\"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\\\", new StringBuilder(in)), () -> Pattern.matches(chosen("\\\\"), new StringBuilder(in)));
        }
    }

    static void replace12() {
        for (String in : new String[] {"", "x", "\\x\\\\yz\\"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\\\", ""), () -> in.replaceAll(chosen("\\\\"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\\\", ""), () -> in.replaceFirst(chosen("\\\\"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\\\", "-"), () -> in.replaceAll(chosen("\\\\"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\\", chosen("-")), () -> in.replaceAll(chosen("\\\\"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\\\", "-"), () -> in.replaceFirst(chosen("\\\\"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\\", chosen("-")), () -> in.replaceFirst(chosen("\\\\"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\\\", "<<>>"), () -> in.replaceAll(chosen("\\\\"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\\\", "<<>>"), () -> in.replaceFirst(chosen("\\\\"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\\\", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\\\"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\\\", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\\\"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\\\", "$0"), () -> in.replaceAll(chosen("\\\\"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\\\", "$0"), () -> in.replaceFirst(chosen("\\\\"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\\\", "[$0$0]"), () -> in.replaceAll(chosen("\\\\"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\\\", "[$0$0]"), () -> in.replaceFirst(chosen("\\\\"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\\\", "\\\\"), () -> in.replaceAll(chosen("\\\\"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\\\", "\\\\"), () -> in.replaceFirst(chosen("\\\\"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\\\", "\\$1"), () -> in.replaceAll(chosen("\\\\"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\\\", "\\$1"), () -> in.replaceFirst(chosen("\\\\"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\\\", "$1"), () -> in.replaceAll(chosen("\\\\"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\\", chosen("$1")), () -> in.replaceAll(chosen("\\\\"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\\\", "$1"), () -> in.replaceFirst(chosen("\\\\"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\\", chosen("$1")), () -> in.replaceFirst(chosen("\\\\"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\\\", "$"), () -> in.replaceAll(chosen("\\\\"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\\\", "$"), () -> in.replaceFirst(chosen("\\\\"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\\\", "\\"), () -> in.replaceAll(chosen("\\\\"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\\\", "\\"), () -> in.replaceFirst(chosen("\\\\"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\\\", "${x}"), () -> in.replaceAll(chosen("\\\\"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\\\", "${x}"), () -> in.replaceFirst(chosen("\\\\"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\\\", "$x"), () -> in.replaceAll(chosen("\\\\"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\\\", "$x"), () -> in.replaceFirst(chosen("\\\\"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\\\", null), () -> in.replaceAll(chosen("\\\\"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\\", null), () -> in.replaceAll(chosen("\\\\"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\\\", null), () -> in.replaceFirst(chosen("\\\\"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\\", null), () -> in.replaceFirst(chosen("\\\\"), null));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\\\", "\\\\"), () -> in.replaceAll(chosen("\\\\"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\\\", "\\\\"), () -> in.replaceFirst(chosen("\\\\"), chosen("\\\\")));
        }
    }

    static void split13() {
        for (String in : new String[] {"", "x", "$$$", "$x$$yz$", "xy$z", "" + (char) 0xd83d + "$" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "$" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\$"), () -> in.split(chosen("\\$")));
            both("split -1", () -> in.split("\\$", -1), () -> in.split(chosen("\\$"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\$", -1), () -> in.splitWithDelimiters(chosen("\\$"), -1));
            both("split 0", () -> in.split("\\$", 0), () -> in.split(chosen("\\$"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\$", 0), () -> in.splitWithDelimiters(chosen("\\$"), 0));
            both("split 1", () -> in.split("\\$", 1), () -> in.split(chosen("\\$"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\$", 1), () -> in.splitWithDelimiters(chosen("\\$"), 1));
            both("split 2", () -> in.split("\\$", 2), () -> in.split(chosen("\\$"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\$", 2), () -> in.splitWithDelimiters(chosen("\\$"), 2));
            both("matches", () -> in.matches("\\$"), () -> in.matches(chosen("\\$")));
            both("Pattern.matches", () -> Pattern.matches("\\$", in), () -> Pattern.matches(chosen("\\$"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\$", new StringBuilder(in)), () -> Pattern.matches(chosen("\\$"), new StringBuilder(in)));
        }
    }

    static void replace13() {
        for (String in : new String[] {"", "x", "$x$$yz$"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\$", ""), () -> in.replaceAll(chosen("\\$"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\$", ""), () -> in.replaceFirst(chosen("\\$"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\$", "-"), () -> in.replaceAll(chosen("\\$"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\$", chosen("-")), () -> in.replaceAll(chosen("\\$"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\$", "-"), () -> in.replaceFirst(chosen("\\$"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\$", chosen("-")), () -> in.replaceFirst(chosen("\\$"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\$", "<<>>"), () -> in.replaceAll(chosen("\\$"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\$", "<<>>"), () -> in.replaceFirst(chosen("\\$"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\$", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\$"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\$", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\$"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\$", "$0"), () -> in.replaceAll(chosen("\\$"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\$", "$0"), () -> in.replaceFirst(chosen("\\$"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\$", "[$0$0]"), () -> in.replaceAll(chosen("\\$"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\$", "[$0$0]"), () -> in.replaceFirst(chosen("\\$"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\$", "\\\\"), () -> in.replaceAll(chosen("\\$"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\$", "\\\\"), () -> in.replaceFirst(chosen("\\$"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\$", "\\$1"), () -> in.replaceAll(chosen("\\$"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\$", "\\$1"), () -> in.replaceFirst(chosen("\\$"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\$", "$1"), () -> in.replaceAll(chosen("\\$"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\$", chosen("$1")), () -> in.replaceAll(chosen("\\$"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\$", "$1"), () -> in.replaceFirst(chosen("\\$"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\$", chosen("$1")), () -> in.replaceFirst(chosen("\\$"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\$", "$"), () -> in.replaceAll(chosen("\\$"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\$", "$"), () -> in.replaceFirst(chosen("\\$"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\$", "\\"), () -> in.replaceAll(chosen("\\$"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\$", "\\"), () -> in.replaceFirst(chosen("\\$"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\$", "${x}"), () -> in.replaceAll(chosen("\\$"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\$", "${x}"), () -> in.replaceFirst(chosen("\\$"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\$", "$x"), () -> in.replaceAll(chosen("\\$"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\$", "$x"), () -> in.replaceFirst(chosen("\\$"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\$", null), () -> in.replaceAll(chosen("\\$"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\$", null), () -> in.replaceAll(chosen("\\$"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\$", null), () -> in.replaceFirst(chosen("\\$"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\$", null), () -> in.replaceFirst(chosen("\\$"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\$", "\\$"), () -> in.replaceAll(chosen("\\$"), chosen("\\$")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\$", "\\$"), () -> in.replaceFirst(chosen("\\$"), chosen("\\$")));
        }
    }

    static void split14() {
        for (String in : new String[] {"", "x", "a+ba+ba+b", "a+bxa+ba+byza+b", "xa+ya+bz", "" + (char) 0xd83d + "a+b" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a+b" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a\\+b"), () -> in.split(chosen("a\\+b")));
            both("split -1", () -> in.split("a\\+b", -1), () -> in.split(chosen("a\\+b"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a\\+b", -1), () -> in.splitWithDelimiters(chosen("a\\+b"), -1));
            both("split 0", () -> in.split("a\\+b", 0), () -> in.split(chosen("a\\+b"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a\\+b", 0), () -> in.splitWithDelimiters(chosen("a\\+b"), 0));
            both("split 1", () -> in.split("a\\+b", 1), () -> in.split(chosen("a\\+b"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a\\+b", 1), () -> in.splitWithDelimiters(chosen("a\\+b"), 1));
            both("split 2", () -> in.split("a\\+b", 2), () -> in.split(chosen("a\\+b"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a\\+b", 2), () -> in.splitWithDelimiters(chosen("a\\+b"), 2));
            both("matches", () -> in.matches("a\\+b"), () -> in.matches(chosen("a\\+b")));
            both("Pattern.matches", () -> Pattern.matches("a\\+b", in), () -> Pattern.matches(chosen("a\\+b"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a\\+b", new StringBuilder(in)), () -> Pattern.matches(chosen("a\\+b"), new StringBuilder(in)));
        }
    }

    static void replace14() {
        for (String in : new String[] {"", "x", "a+bxa+ba+byza+b"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a\\+b", ""), () -> in.replaceAll(chosen("a\\+b"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a\\+b", ""), () -> in.replaceFirst(chosen("a\\+b"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a\\+b", "-"), () -> in.replaceAll(chosen("a\\+b"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\+b", chosen("-")), () -> in.replaceAll(chosen("a\\+b"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a\\+b", "-"), () -> in.replaceFirst(chosen("a\\+b"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\+b", chosen("-")), () -> in.replaceFirst(chosen("a\\+b"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a\\+b", "<<>>"), () -> in.replaceAll(chosen("a\\+b"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a\\+b", "<<>>"), () -> in.replaceFirst(chosen("a\\+b"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a\\+b", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a\\+b"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a\\+b", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a\\+b"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a\\+b", "$0"), () -> in.replaceAll(chosen("a\\+b"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a\\+b", "$0"), () -> in.replaceFirst(chosen("a\\+b"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a\\+b", "[$0$0]"), () -> in.replaceAll(chosen("a\\+b"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a\\+b", "[$0$0]"), () -> in.replaceFirst(chosen("a\\+b"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a\\+b", "\\\\"), () -> in.replaceAll(chosen("a\\+b"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a\\+b", "\\\\"), () -> in.replaceFirst(chosen("a\\+b"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a\\+b", "\\$1"), () -> in.replaceAll(chosen("a\\+b"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a\\+b", "\\$1"), () -> in.replaceFirst(chosen("a\\+b"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a\\+b", "$1"), () -> in.replaceAll(chosen("a\\+b"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\+b", chosen("$1")), () -> in.replaceAll(chosen("a\\+b"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a\\+b", "$1"), () -> in.replaceFirst(chosen("a\\+b"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\+b", chosen("$1")), () -> in.replaceFirst(chosen("a\\+b"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a\\+b", "$"), () -> in.replaceAll(chosen("a\\+b"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a\\+b", "$"), () -> in.replaceFirst(chosen("a\\+b"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a\\+b", "\\"), () -> in.replaceAll(chosen("a\\+b"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a\\+b", "\\"), () -> in.replaceFirst(chosen("a\\+b"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a\\+b", "${x}"), () -> in.replaceAll(chosen("a\\+b"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a\\+b", "${x}"), () -> in.replaceFirst(chosen("a\\+b"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a\\+b", "$x"), () -> in.replaceAll(chosen("a\\+b"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a\\+b", "$x"), () -> in.replaceFirst(chosen("a\\+b"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a\\+b", null), () -> in.replaceAll(chosen("a\\+b"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\+b", null), () -> in.replaceAll(chosen("a\\+b"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a\\+b", null), () -> in.replaceFirst(chosen("a\\+b"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\+b", null), () -> in.replaceFirst(chosen("a\\+b"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a\\+b", "a\\+b"), () -> in.replaceAll(chosen("a\\+b"), chosen("a\\+b")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a\\+b", "a\\+b"), () -> in.replaceFirst(chosen("a\\+b"), chosen("a\\+b")));
        }
    }

    static void split15() {
        for (String in : new String[] {"", "x", "[][][]", "[]x[][]yz[]", "x[y[]z", "" + (char) 0xd83d + "[]" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "[]" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\[\\]"), () -> in.split(chosen("\\[\\]")));
            both("split -1", () -> in.split("\\[\\]", -1), () -> in.split(chosen("\\[\\]"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\[\\]", -1), () -> in.splitWithDelimiters(chosen("\\[\\]"), -1));
            both("split 0", () -> in.split("\\[\\]", 0), () -> in.split(chosen("\\[\\]"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\[\\]", 0), () -> in.splitWithDelimiters(chosen("\\[\\]"), 0));
            both("split 1", () -> in.split("\\[\\]", 1), () -> in.split(chosen("\\[\\]"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\[\\]", 1), () -> in.splitWithDelimiters(chosen("\\[\\]"), 1));
            both("split 2", () -> in.split("\\[\\]", 2), () -> in.split(chosen("\\[\\]"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\[\\]", 2), () -> in.splitWithDelimiters(chosen("\\[\\]"), 2));
            both("matches", () -> in.matches("\\[\\]"), () -> in.matches(chosen("\\[\\]")));
            both("Pattern.matches", () -> Pattern.matches("\\[\\]", in), () -> Pattern.matches(chosen("\\[\\]"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\[\\]", new StringBuilder(in)), () -> Pattern.matches(chosen("\\[\\]"), new StringBuilder(in)));
        }
    }

    static void replace15() {
        for (String in : new String[] {"", "x", "[]x[][]yz[]"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\[\\]", ""), () -> in.replaceAll(chosen("\\[\\]"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\[\\]", ""), () -> in.replaceFirst(chosen("\\[\\]"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\[\\]", "-"), () -> in.replaceAll(chosen("\\[\\]"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\[\\]", chosen("-")), () -> in.replaceAll(chosen("\\[\\]"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\[\\]", "-"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\[\\]", chosen("-")), () -> in.replaceFirst(chosen("\\[\\]"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\[\\]", "<<>>"), () -> in.replaceAll(chosen("\\[\\]"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\[\\]", "<<>>"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\[\\]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\[\\]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\[\\]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\[\\]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\[\\]", "$0"), () -> in.replaceAll(chosen("\\[\\]"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\[\\]", "$0"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\[\\]", "[$0$0]"), () -> in.replaceAll(chosen("\\[\\]"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\[\\]", "[$0$0]"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\[\\]", "\\\\"), () -> in.replaceAll(chosen("\\[\\]"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\[\\]", "\\\\"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\[\\]", "\\$1"), () -> in.replaceAll(chosen("\\[\\]"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\[\\]", "\\$1"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\[\\]", "$1"), () -> in.replaceAll(chosen("\\[\\]"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\[\\]", chosen("$1")), () -> in.replaceAll(chosen("\\[\\]"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\[\\]", "$1"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\[\\]", chosen("$1")), () -> in.replaceFirst(chosen("\\[\\]"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\[\\]", "$"), () -> in.replaceAll(chosen("\\[\\]"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\[\\]", "$"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\[\\]", "\\"), () -> in.replaceAll(chosen("\\[\\]"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\[\\]", "\\"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\[\\]", "${x}"), () -> in.replaceAll(chosen("\\[\\]"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\[\\]", "${x}"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\[\\]", "$x"), () -> in.replaceAll(chosen("\\[\\]"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\[\\]", "$x"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\[\\]", null), () -> in.replaceAll(chosen("\\[\\]"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\[\\]", null), () -> in.replaceAll(chosen("\\[\\]"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\[\\]", null), () -> in.replaceFirst(chosen("\\[\\]"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\[\\]", null), () -> in.replaceFirst(chosen("\\[\\]"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\[\\]", "\\[\\]"), () -> in.replaceAll(chosen("\\[\\]"), chosen("\\[\\]")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\[\\]", "\\[\\]"), () -> in.replaceFirst(chosen("\\[\\]"), chosen("\\[\\]")));
        }
    }

    static void split16() {
        for (String in : new String[] {"", "x", ".*.*.*", ".*x.*.*yz.*", "x.y.*z", "" + (char) 0xd83d + ".*" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ".*" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q.*\\E"), () -> in.split(chosen("\\Q.*\\E")));
            both("split -1", () -> in.split("\\Q.*\\E", -1), () -> in.split(chosen("\\Q.*\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q.*\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q.*\\E"), -1));
            both("split 0", () -> in.split("\\Q.*\\E", 0), () -> in.split(chosen("\\Q.*\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q.*\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q.*\\E"), 0));
            both("split 1", () -> in.split("\\Q.*\\E", 1), () -> in.split(chosen("\\Q.*\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q.*\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q.*\\E"), 1));
            both("split 2", () -> in.split("\\Q.*\\E", 2), () -> in.split(chosen("\\Q.*\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q.*\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q.*\\E"), 2));
            both("matches", () -> in.matches("\\Q.*\\E"), () -> in.matches(chosen("\\Q.*\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q.*\\E", in), () -> Pattern.matches(chosen("\\Q.*\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q.*\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q.*\\E"), new StringBuilder(in)));
        }
    }

    static void replace16() {
        for (String in : new String[] {"", "x", ".*x.*.*yz.*"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q.*\\E", ""), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q.*\\E", ""), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q.*\\E", "-"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q.*\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q.*\\E", "-"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q.*\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q.*\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q.*\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q.*\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q.*\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q.*\\E", "$0"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q.*\\E", "$0"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q.*\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q.*\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q.*\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q.*\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q.*\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q.*\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q.*\\E", "$1"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q.*\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q.*\\E", "$1"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q.*\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q.*\\E", "$"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q.*\\E", "$"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q.*\\E", "\\"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q.*\\E", "\\"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q.*\\E", "${x}"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q.*\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q.*\\E", "$x"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q.*\\E", "$x"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q.*\\E", null), () -> in.replaceAll(chosen("\\Q.*\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q.*\\E", null), () -> in.replaceAll(chosen("\\Q.*\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q.*\\E", null), () -> in.replaceFirst(chosen("\\Q.*\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q.*\\E", null), () -> in.replaceFirst(chosen("\\Q.*\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q.*\\E", "\\Q.*\\E"), () -> in.replaceAll(chosen("\\Q.*\\E"), chosen("\\Q.*\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q.*\\E", "\\Q.*\\E"), () -> in.replaceFirst(chosen("\\Q.*\\E"), chosen("\\Q.*\\E")));
        }
    }

    static void split17() {
        for (String in : new String[] {"", "x", "a|ba|ba|b", "a|bxa|ba|byza|b", "xa|ya|bz", "" + (char) 0xd83d + "a|b" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a|b" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a\\Q|\\Eb"), () -> in.split(chosen("a\\Q|\\Eb")));
            both("split -1", () -> in.split("a\\Q|\\Eb", -1), () -> in.split(chosen("a\\Q|\\Eb"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a\\Q|\\Eb", -1), () -> in.splitWithDelimiters(chosen("a\\Q|\\Eb"), -1));
            both("split 0", () -> in.split("a\\Q|\\Eb", 0), () -> in.split(chosen("a\\Q|\\Eb"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a\\Q|\\Eb", 0), () -> in.splitWithDelimiters(chosen("a\\Q|\\Eb"), 0));
            both("split 1", () -> in.split("a\\Q|\\Eb", 1), () -> in.split(chosen("a\\Q|\\Eb"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a\\Q|\\Eb", 1), () -> in.splitWithDelimiters(chosen("a\\Q|\\Eb"), 1));
            both("split 2", () -> in.split("a\\Q|\\Eb", 2), () -> in.split(chosen("a\\Q|\\Eb"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a\\Q|\\Eb", 2), () -> in.splitWithDelimiters(chosen("a\\Q|\\Eb"), 2));
            both("matches", () -> in.matches("a\\Q|\\Eb"), () -> in.matches(chosen("a\\Q|\\Eb")));
            both("Pattern.matches", () -> Pattern.matches("a\\Q|\\Eb", in), () -> Pattern.matches(chosen("a\\Q|\\Eb"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a\\Q|\\Eb", new StringBuilder(in)), () -> Pattern.matches(chosen("a\\Q|\\Eb"), new StringBuilder(in)));
        }
    }

    static void replace17() {
        for (String in : new String[] {"", "x", "a|bxa|ba|byza|b"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a\\Q|\\Eb", ""), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a\\Q|\\Eb", ""), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a\\Q|\\Eb", "-"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\Q|\\Eb", chosen("-")), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a\\Q|\\Eb", "-"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\Q|\\Eb", chosen("-")), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a\\Q|\\Eb", "<<>>"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a\\Q|\\Eb", "<<>>"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a\\Q|\\Eb", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a\\Q|\\Eb", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a\\Q|\\Eb", "$0"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a\\Q|\\Eb", "$0"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a\\Q|\\Eb", "[$0$0]"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a\\Q|\\Eb", "[$0$0]"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a\\Q|\\Eb", "\\\\"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a\\Q|\\Eb", "\\\\"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a\\Q|\\Eb", "\\$1"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a\\Q|\\Eb", "\\$1"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a\\Q|\\Eb", "$1"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\Q|\\Eb", chosen("$1")), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a\\Q|\\Eb", "$1"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\Q|\\Eb", chosen("$1")), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a\\Q|\\Eb", "$"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a\\Q|\\Eb", "$"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a\\Q|\\Eb", "\\"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a\\Q|\\Eb", "\\"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a\\Q|\\Eb", "${x}"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a\\Q|\\Eb", "${x}"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a\\Q|\\Eb", "$x"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a\\Q|\\Eb", "$x"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a\\Q|\\Eb", null), () -> in.replaceAll(chosen("a\\Q|\\Eb"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a\\Q|\\Eb", null), () -> in.replaceAll(chosen("a\\Q|\\Eb"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a\\Q|\\Eb", null), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a\\Q|\\Eb", null), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a\\Q|\\Eb", "a\\Q|\\Eb"), () -> in.replaceAll(chosen("a\\Q|\\Eb"), chosen("a\\Q|\\Eb")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a\\Q|\\Eb", "a\\Q|\\Eb"), () -> in.replaceFirst(chosen("a\\Q|\\Eb"), chosen("a\\Q|\\Eb")));
        }
    }

    static void split18() {
        for (String in : new String[] {"", "x", "\\\\\\", "\\x\\\\yz\\", "xy\\z", "" + (char) 0xd83d + "\\" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\\" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q\\\\E"), () -> in.split(chosen("\\Q\\\\E")));
            both("split -1", () -> in.split("\\Q\\\\E", -1), () -> in.split(chosen("\\Q\\\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q\\\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q\\\\E"), -1));
            both("split 0", () -> in.split("\\Q\\\\E", 0), () -> in.split(chosen("\\Q\\\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q\\\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q\\\\E"), 0));
            both("split 1", () -> in.split("\\Q\\\\E", 1), () -> in.split(chosen("\\Q\\\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q\\\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q\\\\E"), 1));
            both("split 2", () -> in.split("\\Q\\\\E", 2), () -> in.split(chosen("\\Q\\\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q\\\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q\\\\E"), 2));
            both("matches", () -> in.matches("\\Q\\\\E"), () -> in.matches(chosen("\\Q\\\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q\\\\E", in), () -> Pattern.matches(chosen("\\Q\\\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q\\\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q\\\\E"), new StringBuilder(in)));
        }
    }

    static void replace18() {
        for (String in : new String[] {"", "x", "\\x\\\\yz\\"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q\\\\E", ""), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q\\\\E", ""), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q\\\\E", "-"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q\\\\E", "-"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q\\\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q\\\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q\\\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q\\\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q\\\\E", "$0"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q\\\\E", "$0"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q\\\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q\\\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q\\\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q\\\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q\\\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q\\\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q\\\\E", "$1"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q\\\\E", "$1"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q\\\\E", "$"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q\\\\E", "$"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q\\\\E", "\\"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q\\\\E", "\\"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q\\\\E", "${x}"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q\\\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q\\\\E", "$x"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q\\\\E", "$x"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q\\\\E", null), () -> in.replaceAll(chosen("\\Q\\\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\\\E", null), () -> in.replaceAll(chosen("\\Q\\\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q\\\\E", null), () -> in.replaceFirst(chosen("\\Q\\\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\\\E", null), () -> in.replaceFirst(chosen("\\Q\\\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q\\\\E", "\\Q\\\\E"), () -> in.replaceAll(chosen("\\Q\\\\E"), chosen("\\Q\\\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q\\\\E", "\\Q\\\\E"), () -> in.replaceFirst(chosen("\\Q\\\\E"), chosen("\\Q\\\\E")));
        }
    }

    static void split19() {
        for (String in : new String[] {"", "x", "\\E\\E\\E", "\\Ex\\E\\Eyz\\E", "x\\y\\Ez", "" + (char) 0xd83d + "\\E" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\\E" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q\\E\\\\E\\Q\\E"), () -> in.split(chosen("\\Q\\E\\\\E\\Q\\E")));
            both("split -1", () -> in.split("\\Q\\E\\\\E\\Q\\E", -1), () -> in.split(chosen("\\Q\\E\\\\E\\Q\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q\\E\\\\E\\Q\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q\\E\\\\E\\Q\\E"), -1));
            both("split 0", () -> in.split("\\Q\\E\\\\E\\Q\\E", 0), () -> in.split(chosen("\\Q\\E\\\\E\\Q\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q\\E\\\\E\\Q\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q\\E\\\\E\\Q\\E"), 0));
            both("split 1", () -> in.split("\\Q\\E\\\\E\\Q\\E", 1), () -> in.split(chosen("\\Q\\E\\\\E\\Q\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q\\E\\\\E\\Q\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q\\E\\\\E\\Q\\E"), 1));
            both("split 2", () -> in.split("\\Q\\E\\\\E\\Q\\E", 2), () -> in.split(chosen("\\Q\\E\\\\E\\Q\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q\\E\\\\E\\Q\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q\\E\\\\E\\Q\\E"), 2));
            both("matches", () -> in.matches("\\Q\\E\\\\E\\Q\\E"), () -> in.matches(chosen("\\Q\\E\\\\E\\Q\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q\\E\\\\E\\Q\\E", in), () -> Pattern.matches(chosen("\\Q\\E\\\\E\\Q\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q\\E\\\\E\\Q\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q\\E\\\\E\\Q\\E"), new StringBuilder(in)));
        }
    }

    static void replace19() {
        for (String in : new String[] {"", "x", "\\Ex\\E\\Eyz\\E"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", ""), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", ""), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "-"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "-"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "$0"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "$0"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "$1"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "$1"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "$"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "$"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "\\"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "\\"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "${x}"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "$x"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "$x"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", null), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", null), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", null), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", null), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q\\E\\\\E\\Q\\E", "\\Q\\E\\\\E\\Q\\E"), () -> in.replaceAll(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\Q\\E\\\\E\\Q\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q\\E\\\\E\\Q\\E", "\\Q\\E\\\\E\\Q\\E"), () -> in.replaceFirst(chosen("\\Q\\E\\\\E\\Q\\E"), chosen("\\Q\\E\\\\E\\Q\\E")));
        }
    }

    static void split20() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + "", "xy" + (char) 0xd83d + "" + (char) 0xde00 + "z", "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), () -> in.split(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E")));
            both("split -1", () -> in.split("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", -1), () -> in.split(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), -1));
            both("split 0", () -> in.split("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 0), () -> in.split(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 0));
            both("split 1", () -> in.split("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 1), () -> in.split(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 1));
            both("split 2", () -> in.split("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 2), () -> in.split(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), 2));
            both("matches", () -> in.matches("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), () -> in.matches(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", in), () -> Pattern.matches(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), new StringBuilder(in)));
        }
    }

    static void replace20() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", ""), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", ""), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "-"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "-"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$0"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$0"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$1"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$1"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "${x}"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$x"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "$x"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", null), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", null), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", null), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", null), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E", "\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E"), chosen("\\Q" + (char) 0xd83d + "" + (char) 0xde00 + "\\E")));
        }
    }

    static void split21() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + "", "xy" + (char) 0xd83d + "" + (char) 0xde00 + "z", "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.split(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("split -1", () -> in.split("" + (char) 0xd83d + "" + (char) 0xde00 + "", -1), () -> in.split(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("" + (char) 0xd83d + "" + (char) 0xde00 + "", -1), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), -1));
            both("split 0", () -> in.split("" + (char) 0xd83d + "" + (char) 0xde00 + "", 0), () -> in.split(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("" + (char) 0xd83d + "" + (char) 0xde00 + "", 0), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 0));
            both("split 1", () -> in.split("" + (char) 0xd83d + "" + (char) 0xde00 + "", 1), () -> in.split(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("" + (char) 0xd83d + "" + (char) 0xde00 + "", 1), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 1));
            both("split 2", () -> in.split("" + (char) 0xd83d + "" + (char) 0xde00 + "", 2), () -> in.split(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("" + (char) 0xd83d + "" + (char) 0xde00 + "", 2), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), 2));
            both("matches", () -> in.matches("" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.matches(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("Pattern.matches", () -> Pattern.matches("" + (char) 0xd83d + "" + (char) 0xde00 + "", in), () -> Pattern.matches(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), in));
            both("Pattern.matches builder", () -> Pattern.matches("" + (char) 0xd83d + "" + (char) 0xde00 + "", new StringBuilder(in)), () -> Pattern.matches(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), new StringBuilder(in)));
        }
    }

    static void replace21() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "-"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("-")), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "-"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("-")), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "<<>>"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "<<>>"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$0"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$0"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\\\"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\\\"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\$1"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\$1"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$1"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$1"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "${x}"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "${x}"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$x"), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "$x"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceAll" + " " + "3", () -> in.replaceAll("" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
        }
    }

    static void split22() {
        for (String in : new String[] {"", "x", "x" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "", "x" + (char) 0xd83d + "" + (char) 0xde00 + "xx" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "yzx" + (char) 0xd83d + "" + (char) 0xde00 + "", "xxyx" + (char) 0xd83d + "" + (char) 0xde00 + "z", "" + (char) 0xd83d + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.split(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("split -1", () -> in.split("x" + (char) 0xd83d + "" + (char) 0xde00 + "", -1), () -> in.split(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("x" + (char) 0xd83d + "" + (char) 0xde00 + "", -1), () -> in.splitWithDelimiters(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), -1));
            both("split 0", () -> in.split("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 0), () -> in.split(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 0), () -> in.splitWithDelimiters(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 0));
            both("split 1", () -> in.split("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 1), () -> in.split(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 1), () -> in.splitWithDelimiters(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 1));
            both("split 2", () -> in.split("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 2), () -> in.split(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("x" + (char) 0xd83d + "" + (char) 0xde00 + "", 2), () -> in.splitWithDelimiters(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), 2));
            both("matches", () -> in.matches("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.matches(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("Pattern.matches", () -> Pattern.matches("x" + (char) 0xd83d + "" + (char) 0xde00 + "", in), () -> Pattern.matches(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), in));
            both("Pattern.matches builder", () -> Pattern.matches("x" + (char) 0xd83d + "" + (char) 0xde00 + "", new StringBuilder(in)), () -> Pattern.matches(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), new StringBuilder(in)));
        }
    }

    static void replace22() {
        for (String in : new String[] {"", "x", "x" + (char) 0xd83d + "" + (char) 0xde00 + "xx" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "yzx" + (char) 0xd83d + "" + (char) 0xde00 + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", ""), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", ""), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "-"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("-")), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "-"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("-")), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "<<>>"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "<<>>"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$0"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$0"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\\\"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\\\"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\$1"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\$1"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$1"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$1"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "\\"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "${x}"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "${x}"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$x"), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "$x"), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "x" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("x" + (char) 0xd83d + "" + (char) 0xde00 + "", "x" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + ""), chosen("x" + (char) 0xd83d + "" + (char) 0xde00 + "")));
        }
    }

    static void split23() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xd83d + "", "" + (char) 0xd83d + "x" + (char) 0xd83d + "" + (char) 0xd83d + "yz" + (char) 0xd83d + "", "xy" + (char) 0xd83d + "z", "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("" + (char) 0xd83d + ""), () -> in.split(chosen("" + (char) 0xd83d + "")));
            both("split -1", () -> in.split("" + (char) 0xd83d + "", -1), () -> in.split(chosen("" + (char) 0xd83d + ""), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("" + (char) 0xd83d + "", -1), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + ""), -1));
            both("split 0", () -> in.split("" + (char) 0xd83d + "", 0), () -> in.split(chosen("" + (char) 0xd83d + ""), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("" + (char) 0xd83d + "", 0), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + ""), 0));
            both("split 1", () -> in.split("" + (char) 0xd83d + "", 1), () -> in.split(chosen("" + (char) 0xd83d + ""), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("" + (char) 0xd83d + "", 1), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + ""), 1));
            both("split 2", () -> in.split("" + (char) 0xd83d + "", 2), () -> in.split(chosen("" + (char) 0xd83d + ""), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("" + (char) 0xd83d + "", 2), () -> in.splitWithDelimiters(chosen("" + (char) 0xd83d + ""), 2));
            both("matches", () -> in.matches("" + (char) 0xd83d + ""), () -> in.matches(chosen("" + (char) 0xd83d + "")));
            both("Pattern.matches", () -> Pattern.matches("" + (char) 0xd83d + "", in), () -> Pattern.matches(chosen("" + (char) 0xd83d + ""), in));
            both("Pattern.matches builder", () -> Pattern.matches("" + (char) 0xd83d + "", new StringBuilder(in)), () -> Pattern.matches(chosen("" + (char) 0xd83d + ""), new StringBuilder(in)));
        }
    }

    static void replace23() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "x" + (char) 0xd83d + "" + (char) 0xd83d + "yz" + (char) 0xd83d + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("" + (char) 0xd83d + "", ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("" + (char) 0xd83d + "", ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("" + (char) 0xd83d + "", "-"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "", chosen("-")), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("" + (char) 0xd83d + "", "-"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "", chosen("-")), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("" + (char) 0xd83d + "", "<<>>"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("" + (char) 0xd83d + "", "<<>>"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("" + (char) 0xd83d + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("" + (char) 0xd83d + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("" + (char) 0xd83d + "", "$0"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("" + (char) 0xd83d + "", "$0"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("" + (char) 0xd83d + "", "[$0$0]"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("" + (char) 0xd83d + "", "[$0$0]"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("" + (char) 0xd83d + "", "\\\\"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("" + (char) 0xd83d + "", "\\\\"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("" + (char) 0xd83d + "", "\\$1"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("" + (char) 0xd83d + "", "\\$1"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("" + (char) 0xd83d + "", "$1"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "", chosen("$1")), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("" + (char) 0xd83d + "", "$1"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "", chosen("$1")), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("" + (char) 0xd83d + "", "$"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("" + (char) 0xd83d + "", "$"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("" + (char) 0xd83d + "", "\\"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("" + (char) 0xd83d + "", "\\"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("" + (char) 0xd83d + "", "${x}"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("" + (char) 0xd83d + "", "${x}"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("" + (char) 0xd83d + "", "$x"), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("" + (char) 0xd83d + "", "$x"), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("" + (char) 0xd83d + "", null), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xd83d + "", null), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("" + (char) 0xd83d + "", null), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xd83d + "", null), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("" + (char) 0xd83d + "", "" + (char) 0xd83d + ""), () -> in.replaceAll(chosen("" + (char) 0xd83d + ""), chosen("" + (char) 0xd83d + "")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("" + (char) 0xd83d + "", "" + (char) 0xd83d + ""), () -> in.replaceFirst(chosen("" + (char) 0xd83d + ""), chosen("" + (char) 0xd83d + "")));
        }
    }

    static void split24() {
        for (String in : new String[] {"", "x", "" + (char) 0xde00 + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xde00 + "x" + (char) 0xde00 + "" + (char) 0xde00 + "yz" + (char) 0xde00 + "", "xy" + (char) 0xde00 + "z", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("" + (char) 0xde00 + ""), () -> in.split(chosen("" + (char) 0xde00 + "")));
            both("split -1", () -> in.split("" + (char) 0xde00 + "", -1), () -> in.split(chosen("" + (char) 0xde00 + ""), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("" + (char) 0xde00 + "", -1), () -> in.splitWithDelimiters(chosen("" + (char) 0xde00 + ""), -1));
            both("split 0", () -> in.split("" + (char) 0xde00 + "", 0), () -> in.split(chosen("" + (char) 0xde00 + ""), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("" + (char) 0xde00 + "", 0), () -> in.splitWithDelimiters(chosen("" + (char) 0xde00 + ""), 0));
            both("split 1", () -> in.split("" + (char) 0xde00 + "", 1), () -> in.split(chosen("" + (char) 0xde00 + ""), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("" + (char) 0xde00 + "", 1), () -> in.splitWithDelimiters(chosen("" + (char) 0xde00 + ""), 1));
            both("split 2", () -> in.split("" + (char) 0xde00 + "", 2), () -> in.split(chosen("" + (char) 0xde00 + ""), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("" + (char) 0xde00 + "", 2), () -> in.splitWithDelimiters(chosen("" + (char) 0xde00 + ""), 2));
            both("matches", () -> in.matches("" + (char) 0xde00 + ""), () -> in.matches(chosen("" + (char) 0xde00 + "")));
            both("Pattern.matches", () -> Pattern.matches("" + (char) 0xde00 + "", in), () -> Pattern.matches(chosen("" + (char) 0xde00 + ""), in));
            both("Pattern.matches builder", () -> Pattern.matches("" + (char) 0xde00 + "", new StringBuilder(in)), () -> Pattern.matches(chosen("" + (char) 0xde00 + ""), new StringBuilder(in)));
        }
    }

    static void replace24() {
        for (String in : new String[] {"", "x", "" + (char) 0xde00 + "x" + (char) 0xde00 + "" + (char) 0xde00 + "yz" + (char) 0xde00 + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("" + (char) 0xde00 + "", ""), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("" + (char) 0xde00 + "", ""), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("" + (char) 0xde00 + "", "-"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xde00 + "", chosen("-")), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("" + (char) 0xde00 + "", "-"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xde00 + "", chosen("-")), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("" + (char) 0xde00 + "", "<<>>"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("" + (char) 0xde00 + "", "<<>>"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("" + (char) 0xde00 + "", "$0"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("" + (char) 0xde00 + "", "$0"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("" + (char) 0xde00 + "", "[$0$0]"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("" + (char) 0xde00 + "", "\\\\"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("" + (char) 0xde00 + "", "\\\\"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("" + (char) 0xde00 + "", "\\$1"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("" + (char) 0xde00 + "", "\\$1"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("" + (char) 0xde00 + "", "$1"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("" + (char) 0xde00 + "", "$1"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xde00 + "", chosen("$1")), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("" + (char) 0xde00 + "", "$"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("" + (char) 0xde00 + "", "$"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("" + (char) 0xde00 + "", "\\"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("" + (char) 0xde00 + "", "\\"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("" + (char) 0xde00 + "", "${x}"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("" + (char) 0xde00 + "", "${x}"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("" + (char) 0xde00 + "", "$x"), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("" + (char) 0xde00 + "", "$x"), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("" + (char) 0xde00 + "", null), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("" + (char) 0xde00 + "", null), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("" + (char) 0xde00 + "", "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("" + (char) 0xde00 + ""), chosen("" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("" + (char) 0xde00 + "", "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("" + (char) 0xde00 + ""), chosen("" + (char) 0xde00 + "")));
        }
    }

    static void split25() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + "", "xy" + (char) 0xd83d + "" + (char) 0xde00 + "z", "" + (char) 0xd83d + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), () -> in.split(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E")));
            both("split -1", () -> in.split("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", -1), () -> in.split(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), -1));
            both("split 0", () -> in.split("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 0), () -> in.split(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 0));
            both("split 1", () -> in.split("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 1), () -> in.split(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 1));
            both("split 2", () -> in.split("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 2), () -> in.split(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), 2));
            both("matches", () -> in.matches("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), () -> in.matches(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", in), () -> Pattern.matches(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), new StringBuilder(in)));
        }
    }

    static void replace25() {
        for (String in : new String[] {"", "x", "" + (char) 0xd83d + "" + (char) 0xde00 + "x" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + "" + (char) 0xde00 + "yz" + (char) 0xd83d + "" + (char) 0xde00 + ""}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", ""), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", ""), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "-"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "-"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$0"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$0"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$1"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$1"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "${x}"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$x"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "$x"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", null), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", null), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", null), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", null), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), () -> in.replaceAll(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E", "\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), () -> in.replaceFirst(chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E"), chosen("\\Q" + (char) 0xd83d + "\\E\\Q" + (char) 0xde00 + "\\E")));
        }
    }

    static void split26() {
        for (String in : new String[] {"", "x", ",,,", ",x,,yz,", "xy,z", "" + (char) 0xd83d + "," + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "," + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split(""), () -> in.split(chosen("")));
            both("split -1", () -> in.split("", -1), () -> in.split(chosen(""), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("", -1), () -> in.splitWithDelimiters(chosen(""), -1));
            both("split 0", () -> in.split("", 0), () -> in.split(chosen(""), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("", 0), () -> in.splitWithDelimiters(chosen(""), 0));
            both("split 1", () -> in.split("", 1), () -> in.split(chosen(""), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("", 1), () -> in.splitWithDelimiters(chosen(""), 1));
            both("split 2", () -> in.split("", 2), () -> in.split(chosen(""), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("", 2), () -> in.splitWithDelimiters(chosen(""), 2));
            both("matches", () -> in.matches(""), () -> in.matches(chosen("")));
            both("Pattern.matches", () -> Pattern.matches("", in), () -> Pattern.matches(chosen(""), in));
            both("Pattern.matches builder", () -> Pattern.matches("", new StringBuilder(in)), () -> Pattern.matches(chosen(""), new StringBuilder(in)));
        }
    }

    static void replace26() {
        for (String in : new String[] {"", "x", ",x,,yz,"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("", ""), () -> in.replaceAll(chosen(""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("", ""), () -> in.replaceFirst(chosen(""), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("", "-"), () -> in.replaceAll(chosen(""), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("", chosen("-")), () -> in.replaceAll(chosen(""), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("", "-"), () -> in.replaceFirst(chosen(""), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("", chosen("-")), () -> in.replaceFirst(chosen(""), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("", "<<>>"), () -> in.replaceAll(chosen(""), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("", "<<>>"), () -> in.replaceFirst(chosen(""), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen(""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen(""), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("", "$0"), () -> in.replaceAll(chosen(""), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("", "$0"), () -> in.replaceFirst(chosen(""), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("", "[$0$0]"), () -> in.replaceAll(chosen(""), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("", "[$0$0]"), () -> in.replaceFirst(chosen(""), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("", "\\\\"), () -> in.replaceAll(chosen(""), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("", "\\\\"), () -> in.replaceFirst(chosen(""), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("", "\\$1"), () -> in.replaceAll(chosen(""), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("", "\\$1"), () -> in.replaceFirst(chosen(""), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("", "$1"), () -> in.replaceAll(chosen(""), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("", chosen("$1")), () -> in.replaceAll(chosen(""), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("", "$1"), () -> in.replaceFirst(chosen(""), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("", chosen("$1")), () -> in.replaceFirst(chosen(""), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("", "$"), () -> in.replaceAll(chosen(""), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("", "$"), () -> in.replaceFirst(chosen(""), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("", "\\"), () -> in.replaceAll(chosen(""), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("", "\\"), () -> in.replaceFirst(chosen(""), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("", "${x}"), () -> in.replaceAll(chosen(""), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("", "${x}"), () -> in.replaceFirst(chosen(""), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("", "$x"), () -> in.replaceAll(chosen(""), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("", "$x"), () -> in.replaceFirst(chosen(""), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("", null), () -> in.replaceAll(chosen(""), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("", null), () -> in.replaceAll(chosen(""), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("", null), () -> in.replaceFirst(chosen(""), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("", null), () -> in.replaceFirst(chosen(""), null));
            both("replaceAll" + " " + "0", () -> in.replaceAll("", ""), () -> in.replaceAll(chosen(""), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("", ""), () -> in.replaceFirst(chosen(""), chosen("")));
        }
    }

    static void split27() {
        for (String in : new String[] {"", "x", ",,,", ",x,,yz,", "xy,z", "" + (char) 0xd83d + "," + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "," + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Q\\E"), () -> in.split(chosen("\\Q\\E")));
            both("split -1", () -> in.split("\\Q\\E", -1), () -> in.split(chosen("\\Q\\E"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Q\\E", -1), () -> in.splitWithDelimiters(chosen("\\Q\\E"), -1));
            both("split 0", () -> in.split("\\Q\\E", 0), () -> in.split(chosen("\\Q\\E"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Q\\E", 0), () -> in.splitWithDelimiters(chosen("\\Q\\E"), 0));
            both("split 1", () -> in.split("\\Q\\E", 1), () -> in.split(chosen("\\Q\\E"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Q\\E", 1), () -> in.splitWithDelimiters(chosen("\\Q\\E"), 1));
            both("split 2", () -> in.split("\\Q\\E", 2), () -> in.split(chosen("\\Q\\E"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Q\\E", 2), () -> in.splitWithDelimiters(chosen("\\Q\\E"), 2));
            both("matches", () -> in.matches("\\Q\\E"), () -> in.matches(chosen("\\Q\\E")));
            both("Pattern.matches", () -> Pattern.matches("\\Q\\E", in), () -> Pattern.matches(chosen("\\Q\\E"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Q\\E", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Q\\E"), new StringBuilder(in)));
        }
    }

    static void replace27() {
        for (String in : new String[] {"", "x", ",x,,yz,"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Q\\E", ""), () -> in.replaceAll(chosen("\\Q\\E"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Q\\E", ""), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Q\\E", "-"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E", chosen("-")), () -> in.replaceAll(chosen("\\Q\\E"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Q\\E", "-"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E", chosen("-")), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Q\\E", "<<>>"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Q\\E", "<<>>"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Q\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Q\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Q\\E", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Q\\E", "$0"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Q\\E", "$0"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Q\\E", "[$0$0]"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Q\\E", "[$0$0]"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Q\\E", "\\\\"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Q\\E", "\\\\"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Q\\E", "\\$1"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Q\\E", "\\$1"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Q\\E", "$1"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E", chosen("$1")), () -> in.replaceAll(chosen("\\Q\\E"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Q\\E", "$1"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E", chosen("$1")), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Q\\E", "$"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Q\\E", "$"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Q\\E", "\\"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Q\\E", "\\"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Q\\E", "${x}"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Q\\E", "${x}"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Q\\E", "$x"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Q\\E", "$x"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Q\\E", null), () -> in.replaceAll(chosen("\\Q\\E"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Q\\E", null), () -> in.replaceAll(chosen("\\Q\\E"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Q\\E", null), () -> in.replaceFirst(chosen("\\Q\\E"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Q\\E", null), () -> in.replaceFirst(chosen("\\Q\\E"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Q\\E", "\\Q\\E"), () -> in.replaceAll(chosen("\\Q\\E"), chosen("\\Q\\E")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Q\\E", "\\Q\\E"), () -> in.replaceFirst(chosen("\\Q\\E"), chosen("\\Q\\E")));
        }
    }

    static void split28() {
        for (String in : new String[] {"", "x", "...", ".x..yz.", "xy.z", "" + (char) 0xd83d + "." + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "." + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("."), () -> in.split(chosen(".")));
            both("split -1", () -> in.split(".", -1), () -> in.split(chosen("."), -1));
            both("delimiters -1", () -> in.splitWithDelimiters(".", -1), () -> in.splitWithDelimiters(chosen("."), -1));
            both("split 0", () -> in.split(".", 0), () -> in.split(chosen("."), 0));
            both("delimiters 0", () -> in.splitWithDelimiters(".", 0), () -> in.splitWithDelimiters(chosen("."), 0));
            both("split 1", () -> in.split(".", 1), () -> in.split(chosen("."), 1));
            both("delimiters 1", () -> in.splitWithDelimiters(".", 1), () -> in.splitWithDelimiters(chosen("."), 1));
            both("split 2", () -> in.split(".", 2), () -> in.split(chosen("."), 2));
            both("delimiters 2", () -> in.splitWithDelimiters(".", 2), () -> in.splitWithDelimiters(chosen("."), 2));
            both("matches", () -> in.matches("."), () -> in.matches(chosen(".")));
            both("Pattern.matches", () -> Pattern.matches(".", in), () -> Pattern.matches(chosen("."), in));
            both("Pattern.matches builder", () -> Pattern.matches(".", new StringBuilder(in)), () -> Pattern.matches(chosen("."), new StringBuilder(in)));
        }
    }

    static void replace28() {
        for (String in : new String[] {"", "x", ".x..yz."}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll(".", ""), () -> in.replaceAll(chosen("."), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst(".", ""), () -> in.replaceFirst(chosen("."), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll(".", "-"), () -> in.replaceAll(chosen("."), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll(".", chosen("-")), () -> in.replaceAll(chosen("."), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst(".", "-"), () -> in.replaceFirst(chosen("."), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(".", chosen("-")), () -> in.replaceFirst(chosen("."), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll(".", "<<>>"), () -> in.replaceAll(chosen("."), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst(".", "<<>>"), () -> in.replaceFirst(chosen("."), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll(".", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("."), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst(".", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("."), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll(".", "$0"), () -> in.replaceAll(chosen("."), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst(".", "$0"), () -> in.replaceFirst(chosen("."), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll(".", "[$0$0]"), () -> in.replaceAll(chosen("."), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst(".", "[$0$0]"), () -> in.replaceFirst(chosen("."), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll(".", "\\\\"), () -> in.replaceAll(chosen("."), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst(".", "\\\\"), () -> in.replaceFirst(chosen("."), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll(".", "\\$1"), () -> in.replaceAll(chosen("."), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst(".", "\\$1"), () -> in.replaceFirst(chosen("."), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll(".", "$1"), () -> in.replaceAll(chosen("."), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll(".", chosen("$1")), () -> in.replaceAll(chosen("."), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst(".", "$1"), () -> in.replaceFirst(chosen("."), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(".", chosen("$1")), () -> in.replaceFirst(chosen("."), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll(".", "$"), () -> in.replaceAll(chosen("."), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst(".", "$"), () -> in.replaceFirst(chosen("."), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll(".", "\\"), () -> in.replaceAll(chosen("."), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst(".", "\\"), () -> in.replaceFirst(chosen("."), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll(".", "${x}"), () -> in.replaceAll(chosen("."), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst(".", "${x}"), () -> in.replaceFirst(chosen("."), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll(".", "$x"), () -> in.replaceAll(chosen("."), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst(".", "$x"), () -> in.replaceFirst(chosen("."), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll(".", null), () -> in.replaceAll(chosen("."), null));
            both("replaceAll chosen replacement", () -> in.replaceAll(".", null), () -> in.replaceAll(chosen("."), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst(".", null), () -> in.replaceFirst(chosen("."), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst(".", null), () -> in.replaceFirst(chosen("."), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll(".", "."), () -> in.replaceAll(chosen("."), chosen(".")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst(".", "."), () -> in.replaceFirst(chosen("."), chosen(".")));
        }
    }

    static void split29() {
        for (String in : new String[] {"", "x", "aaa", "axaayza", "xyaz", "" + (char) 0xd83d + "a" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a+"), () -> in.split(chosen("a+")));
            both("split -1", () -> in.split("a+", -1), () -> in.split(chosen("a+"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a+", -1), () -> in.splitWithDelimiters(chosen("a+"), -1));
            both("split 0", () -> in.split("a+", 0), () -> in.split(chosen("a+"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a+", 0), () -> in.splitWithDelimiters(chosen("a+"), 0));
            both("split 1", () -> in.split("a+", 1), () -> in.split(chosen("a+"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a+", 1), () -> in.splitWithDelimiters(chosen("a+"), 1));
            both("split 2", () -> in.split("a+", 2), () -> in.split(chosen("a+"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a+", 2), () -> in.splitWithDelimiters(chosen("a+"), 2));
            both("matches", () -> in.matches("a+"), () -> in.matches(chosen("a+")));
            both("Pattern.matches", () -> Pattern.matches("a+", in), () -> Pattern.matches(chosen("a+"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a+", new StringBuilder(in)), () -> Pattern.matches(chosen("a+"), new StringBuilder(in)));
        }
    }

    static void replace29() {
        for (String in : new String[] {"", "x", "axaayza"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a+", ""), () -> in.replaceAll(chosen("a+"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a+", ""), () -> in.replaceFirst(chosen("a+"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a+", "-"), () -> in.replaceAll(chosen("a+"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a+", chosen("-")), () -> in.replaceAll(chosen("a+"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a+", "-"), () -> in.replaceFirst(chosen("a+"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a+", chosen("-")), () -> in.replaceFirst(chosen("a+"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a+", "<<>>"), () -> in.replaceAll(chosen("a+"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a+", "<<>>"), () -> in.replaceFirst(chosen("a+"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a+", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a+"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a+", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a+"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a+", "$0"), () -> in.replaceAll(chosen("a+"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a+", "$0"), () -> in.replaceFirst(chosen("a+"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a+", "[$0$0]"), () -> in.replaceAll(chosen("a+"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a+", "[$0$0]"), () -> in.replaceFirst(chosen("a+"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a+", "\\\\"), () -> in.replaceAll(chosen("a+"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a+", "\\\\"), () -> in.replaceFirst(chosen("a+"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a+", "\\$1"), () -> in.replaceAll(chosen("a+"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a+", "\\$1"), () -> in.replaceFirst(chosen("a+"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a+", "$1"), () -> in.replaceAll(chosen("a+"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a+", chosen("$1")), () -> in.replaceAll(chosen("a+"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a+", "$1"), () -> in.replaceFirst(chosen("a+"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a+", chosen("$1")), () -> in.replaceFirst(chosen("a+"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a+", "$"), () -> in.replaceAll(chosen("a+"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a+", "$"), () -> in.replaceFirst(chosen("a+"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a+", "\\"), () -> in.replaceAll(chosen("a+"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a+", "\\"), () -> in.replaceFirst(chosen("a+"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a+", "${x}"), () -> in.replaceAll(chosen("a+"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a+", "${x}"), () -> in.replaceFirst(chosen("a+"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a+", "$x"), () -> in.replaceAll(chosen("a+"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a+", "$x"), () -> in.replaceFirst(chosen("a+"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a+", null), () -> in.replaceAll(chosen("a+"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a+", null), () -> in.replaceAll(chosen("a+"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a+", null), () -> in.replaceFirst(chosen("a+"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a+", null), () -> in.replaceFirst(chosen("a+"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a+", "a+"), () -> in.replaceAll(chosen("a+"), chosen("a+")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a+", "a+"), () -> in.replaceFirst(chosen("a+"), chosen("a+")));
        }
    }

    static void split30() {
        for (String in : new String[] {"", "x", "bbb", "bxbbyzb", "xybz", "" + (char) 0xd83d + "b" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "b" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a|b"), () -> in.split(chosen("a|b")));
            both("split -1", () -> in.split("a|b", -1), () -> in.split(chosen("a|b"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a|b", -1), () -> in.splitWithDelimiters(chosen("a|b"), -1));
            both("split 0", () -> in.split("a|b", 0), () -> in.split(chosen("a|b"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a|b", 0), () -> in.splitWithDelimiters(chosen("a|b"), 0));
            both("split 1", () -> in.split("a|b", 1), () -> in.split(chosen("a|b"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a|b", 1), () -> in.splitWithDelimiters(chosen("a|b"), 1));
            both("split 2", () -> in.split("a|b", 2), () -> in.split(chosen("a|b"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a|b", 2), () -> in.splitWithDelimiters(chosen("a|b"), 2));
            both("matches", () -> in.matches("a|b"), () -> in.matches(chosen("a|b")));
            both("Pattern.matches", () -> Pattern.matches("a|b", in), () -> Pattern.matches(chosen("a|b"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a|b", new StringBuilder(in)), () -> Pattern.matches(chosen("a|b"), new StringBuilder(in)));
        }
    }

    static void replace30() {
        for (String in : new String[] {"", "x", "bxbbyzb"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a|b", ""), () -> in.replaceAll(chosen("a|b"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a|b", ""), () -> in.replaceFirst(chosen("a|b"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a|b", "-"), () -> in.replaceAll(chosen("a|b"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a|b", chosen("-")), () -> in.replaceAll(chosen("a|b"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a|b", "-"), () -> in.replaceFirst(chosen("a|b"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a|b", chosen("-")), () -> in.replaceFirst(chosen("a|b"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a|b", "<<>>"), () -> in.replaceAll(chosen("a|b"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a|b", "<<>>"), () -> in.replaceFirst(chosen("a|b"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a|b", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a|b"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a|b", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a|b"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a|b", "$0"), () -> in.replaceAll(chosen("a|b"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a|b", "$0"), () -> in.replaceFirst(chosen("a|b"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a|b", "[$0$0]"), () -> in.replaceAll(chosen("a|b"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a|b", "[$0$0]"), () -> in.replaceFirst(chosen("a|b"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a|b", "\\\\"), () -> in.replaceAll(chosen("a|b"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a|b", "\\\\"), () -> in.replaceFirst(chosen("a|b"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a|b", "\\$1"), () -> in.replaceAll(chosen("a|b"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a|b", "\\$1"), () -> in.replaceFirst(chosen("a|b"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a|b", "$1"), () -> in.replaceAll(chosen("a|b"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a|b", chosen("$1")), () -> in.replaceAll(chosen("a|b"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a|b", "$1"), () -> in.replaceFirst(chosen("a|b"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a|b", chosen("$1")), () -> in.replaceFirst(chosen("a|b"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a|b", "$"), () -> in.replaceAll(chosen("a|b"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a|b", "$"), () -> in.replaceFirst(chosen("a|b"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a|b", "\\"), () -> in.replaceAll(chosen("a|b"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a|b", "\\"), () -> in.replaceFirst(chosen("a|b"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a|b", "${x}"), () -> in.replaceAll(chosen("a|b"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a|b", "${x}"), () -> in.replaceFirst(chosen("a|b"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a|b", "$x"), () -> in.replaceAll(chosen("a|b"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a|b", "$x"), () -> in.replaceFirst(chosen("a|b"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a|b", null), () -> in.replaceAll(chosen("a|b"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a|b", null), () -> in.replaceAll(chosen("a|b"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a|b", null), () -> in.replaceFirst(chosen("a|b"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a|b", null), () -> in.replaceFirst(chosen("a|b"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a|b", "a|b"), () -> in.replaceAll(chosen("a|b"), chosen("a|b")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a|b", "a|b"), () -> in.replaceFirst(chosen("a|b"), chosen("a|b")));
        }
    }

    static void split31() {
        for (String in : new String[] {"", "x", ";;;", ";x;;yz;", "xy;z", "" + (char) 0xd83d + ";" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + ";" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("[,;]"), () -> in.split(chosen("[,;]")));
            both("split -1", () -> in.split("[,;]", -1), () -> in.split(chosen("[,;]"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("[,;]", -1), () -> in.splitWithDelimiters(chosen("[,;]"), -1));
            both("split 0", () -> in.split("[,;]", 0), () -> in.split(chosen("[,;]"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("[,;]", 0), () -> in.splitWithDelimiters(chosen("[,;]"), 0));
            both("split 1", () -> in.split("[,;]", 1), () -> in.split(chosen("[,;]"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("[,;]", 1), () -> in.splitWithDelimiters(chosen("[,;]"), 1));
            both("split 2", () -> in.split("[,;]", 2), () -> in.split(chosen("[,;]"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("[,;]", 2), () -> in.splitWithDelimiters(chosen("[,;]"), 2));
            both("matches", () -> in.matches("[,;]"), () -> in.matches(chosen("[,;]")));
            both("Pattern.matches", () -> Pattern.matches("[,;]", in), () -> Pattern.matches(chosen("[,;]"), in));
            both("Pattern.matches builder", () -> Pattern.matches("[,;]", new StringBuilder(in)), () -> Pattern.matches(chosen("[,;]"), new StringBuilder(in)));
        }
    }

    static void replace31() {
        for (String in : new String[] {"", "x", ";x;;yz;"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("[,;]", ""), () -> in.replaceAll(chosen("[,;]"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("[,;]", ""), () -> in.replaceFirst(chosen("[,;]"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("[,;]", "-"), () -> in.replaceAll(chosen("[,;]"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("[,;]", chosen("-")), () -> in.replaceAll(chosen("[,;]"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("[,;]", "-"), () -> in.replaceFirst(chosen("[,;]"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("[,;]", chosen("-")), () -> in.replaceFirst(chosen("[,;]"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("[,;]", "<<>>"), () -> in.replaceAll(chosen("[,;]"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("[,;]", "<<>>"), () -> in.replaceFirst(chosen("[,;]"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("[,;]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("[,;]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("[,;]", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("[,;]"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("[,;]", "$0"), () -> in.replaceAll(chosen("[,;]"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("[,;]", "$0"), () -> in.replaceFirst(chosen("[,;]"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("[,;]", "[$0$0]"), () -> in.replaceAll(chosen("[,;]"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("[,;]", "[$0$0]"), () -> in.replaceFirst(chosen("[,;]"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("[,;]", "\\\\"), () -> in.replaceAll(chosen("[,;]"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("[,;]", "\\\\"), () -> in.replaceFirst(chosen("[,;]"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("[,;]", "\\$1"), () -> in.replaceAll(chosen("[,;]"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("[,;]", "\\$1"), () -> in.replaceFirst(chosen("[,;]"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("[,;]", "$1"), () -> in.replaceAll(chosen("[,;]"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("[,;]", chosen("$1")), () -> in.replaceAll(chosen("[,;]"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("[,;]", "$1"), () -> in.replaceFirst(chosen("[,;]"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("[,;]", chosen("$1")), () -> in.replaceFirst(chosen("[,;]"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("[,;]", "$"), () -> in.replaceAll(chosen("[,;]"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("[,;]", "$"), () -> in.replaceFirst(chosen("[,;]"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("[,;]", "\\"), () -> in.replaceAll(chosen("[,;]"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("[,;]", "\\"), () -> in.replaceFirst(chosen("[,;]"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("[,;]", "${x}"), () -> in.replaceAll(chosen("[,;]"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("[,;]", "${x}"), () -> in.replaceFirst(chosen("[,;]"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("[,;]", "$x"), () -> in.replaceAll(chosen("[,;]"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("[,;]", "$x"), () -> in.replaceFirst(chosen("[,;]"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("[,;]", null), () -> in.replaceAll(chosen("[,;]"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("[,;]", null), () -> in.replaceAll(chosen("[,;]"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("[,;]", null), () -> in.replaceFirst(chosen("[,;]"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("[,;]", null), () -> in.replaceFirst(chosen("[,;]"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("[,;]", "[,;]"), () -> in.replaceAll(chosen("[,;]"), chosen("[,;]")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("[,;]", "[,;]"), () -> in.replaceFirst(chosen("[,;]"), chosen("[,;]")));
        }
    }

    static void split32() {
        for (String in : new String[] {"", "x", "aaa", "axaayza", "xyaz", "" + (char) 0xd83d + "a" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("^a"), () -> in.split(chosen("^a")));
            both("split -1", () -> in.split("^a", -1), () -> in.split(chosen("^a"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("^a", -1), () -> in.splitWithDelimiters(chosen("^a"), -1));
            both("split 0", () -> in.split("^a", 0), () -> in.split(chosen("^a"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("^a", 0), () -> in.splitWithDelimiters(chosen("^a"), 0));
            both("split 1", () -> in.split("^a", 1), () -> in.split(chosen("^a"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("^a", 1), () -> in.splitWithDelimiters(chosen("^a"), 1));
            both("split 2", () -> in.split("^a", 2), () -> in.split(chosen("^a"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("^a", 2), () -> in.splitWithDelimiters(chosen("^a"), 2));
            both("matches", () -> in.matches("^a"), () -> in.matches(chosen("^a")));
            both("Pattern.matches", () -> Pattern.matches("^a", in), () -> Pattern.matches(chosen("^a"), in));
            both("Pattern.matches builder", () -> Pattern.matches("^a", new StringBuilder(in)), () -> Pattern.matches(chosen("^a"), new StringBuilder(in)));
        }
    }

    static void replace32() {
        for (String in : new String[] {"", "x", "axaayza"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("^a", ""), () -> in.replaceAll(chosen("^a"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("^a", ""), () -> in.replaceFirst(chosen("^a"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("^a", "-"), () -> in.replaceAll(chosen("^a"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("^a", chosen("-")), () -> in.replaceAll(chosen("^a"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("^a", "-"), () -> in.replaceFirst(chosen("^a"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("^a", chosen("-")), () -> in.replaceFirst(chosen("^a"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("^a", "<<>>"), () -> in.replaceAll(chosen("^a"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("^a", "<<>>"), () -> in.replaceFirst(chosen("^a"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("^a", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("^a"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("^a", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("^a"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("^a", "$0"), () -> in.replaceAll(chosen("^a"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("^a", "$0"), () -> in.replaceFirst(chosen("^a"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("^a", "[$0$0]"), () -> in.replaceAll(chosen("^a"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("^a", "[$0$0]"), () -> in.replaceFirst(chosen("^a"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("^a", "\\\\"), () -> in.replaceAll(chosen("^a"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("^a", "\\\\"), () -> in.replaceFirst(chosen("^a"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("^a", "\\$1"), () -> in.replaceAll(chosen("^a"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("^a", "\\$1"), () -> in.replaceFirst(chosen("^a"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("^a", "$1"), () -> in.replaceAll(chosen("^a"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("^a", chosen("$1")), () -> in.replaceAll(chosen("^a"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("^a", "$1"), () -> in.replaceFirst(chosen("^a"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("^a", chosen("$1")), () -> in.replaceFirst(chosen("^a"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("^a", "$"), () -> in.replaceAll(chosen("^a"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("^a", "$"), () -> in.replaceFirst(chosen("^a"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("^a", "\\"), () -> in.replaceAll(chosen("^a"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("^a", "\\"), () -> in.replaceFirst(chosen("^a"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("^a", "${x}"), () -> in.replaceAll(chosen("^a"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("^a", "${x}"), () -> in.replaceFirst(chosen("^a"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("^a", "$x"), () -> in.replaceAll(chosen("^a"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("^a", "$x"), () -> in.replaceFirst(chosen("^a"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("^a", null), () -> in.replaceAll(chosen("^a"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("^a", null), () -> in.replaceAll(chosen("^a"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("^a", null), () -> in.replaceFirst(chosen("^a"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("^a", null), () -> in.replaceFirst(chosen("^a"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("^a", "^a"), () -> in.replaceAll(chosen("^a"), chosen("^a")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("^a", "^a"), () -> in.replaceFirst(chosen("^a"), chosen("^a")));
        }
    }

    static void split33() {
        for (String in : new String[] {"", "x", "aaa", "axaayza", "xyaz", "" + (char) 0xd83d + "a" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a$"), () -> in.split(chosen("a$")));
            both("split -1", () -> in.split("a$", -1), () -> in.split(chosen("a$"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a$", -1), () -> in.splitWithDelimiters(chosen("a$"), -1));
            both("split 0", () -> in.split("a$", 0), () -> in.split(chosen("a$"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a$", 0), () -> in.splitWithDelimiters(chosen("a$"), 0));
            both("split 1", () -> in.split("a$", 1), () -> in.split(chosen("a$"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a$", 1), () -> in.splitWithDelimiters(chosen("a$"), 1));
            both("split 2", () -> in.split("a$", 2), () -> in.split(chosen("a$"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a$", 2), () -> in.splitWithDelimiters(chosen("a$"), 2));
            both("matches", () -> in.matches("a$"), () -> in.matches(chosen("a$")));
            both("Pattern.matches", () -> Pattern.matches("a$", in), () -> Pattern.matches(chosen("a$"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a$", new StringBuilder(in)), () -> Pattern.matches(chosen("a$"), new StringBuilder(in)));
        }
    }

    static void replace33() {
        for (String in : new String[] {"", "x", "axaayza"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a$", ""), () -> in.replaceAll(chosen("a$"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a$", ""), () -> in.replaceFirst(chosen("a$"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a$", "-"), () -> in.replaceAll(chosen("a$"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a$", chosen("-")), () -> in.replaceAll(chosen("a$"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a$", "-"), () -> in.replaceFirst(chosen("a$"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a$", chosen("-")), () -> in.replaceFirst(chosen("a$"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a$", "<<>>"), () -> in.replaceAll(chosen("a$"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a$", "<<>>"), () -> in.replaceFirst(chosen("a$"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a$", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a$"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a$", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a$"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a$", "$0"), () -> in.replaceAll(chosen("a$"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a$", "$0"), () -> in.replaceFirst(chosen("a$"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a$", "[$0$0]"), () -> in.replaceAll(chosen("a$"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a$", "[$0$0]"), () -> in.replaceFirst(chosen("a$"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a$", "\\\\"), () -> in.replaceAll(chosen("a$"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a$", "\\\\"), () -> in.replaceFirst(chosen("a$"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a$", "\\$1"), () -> in.replaceAll(chosen("a$"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a$", "\\$1"), () -> in.replaceFirst(chosen("a$"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a$", "$1"), () -> in.replaceAll(chosen("a$"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a$", chosen("$1")), () -> in.replaceAll(chosen("a$"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a$", "$1"), () -> in.replaceFirst(chosen("a$"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a$", chosen("$1")), () -> in.replaceFirst(chosen("a$"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a$", "$"), () -> in.replaceAll(chosen("a$"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a$", "$"), () -> in.replaceFirst(chosen("a$"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a$", "\\"), () -> in.replaceAll(chosen("a$"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a$", "\\"), () -> in.replaceFirst(chosen("a$"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a$", "${x}"), () -> in.replaceAll(chosen("a$"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a$", "${x}"), () -> in.replaceFirst(chosen("a$"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a$", "$x"), () -> in.replaceAll(chosen("a$"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a$", "$x"), () -> in.replaceFirst(chosen("a$"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a$", null), () -> in.replaceAll(chosen("a$"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a$", null), () -> in.replaceAll(chosen("a$"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a$", null), () -> in.replaceFirst(chosen("a$"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a$", null), () -> in.replaceFirst(chosen("a$"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a$", "a$"), () -> in.replaceAll(chosen("a$"), chosen("a$")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a$", "a$"), () -> in.replaceFirst(chosen("a$"), chosen("a$")));
        }
    }

    static void split34() {
        for (String in : new String[] {"", "x", "\011\011\011", "\011x\011\011yz\011", "xy\011z", "" + (char) 0xd83d + "\011" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\011" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\t"), () -> in.split(chosen("\\t")));
            both("split -1", () -> in.split("\\t", -1), () -> in.split(chosen("\\t"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\t", -1), () -> in.splitWithDelimiters(chosen("\\t"), -1));
            both("split 0", () -> in.split("\\t", 0), () -> in.split(chosen("\\t"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\t", 0), () -> in.splitWithDelimiters(chosen("\\t"), 0));
            both("split 1", () -> in.split("\\t", 1), () -> in.split(chosen("\\t"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\t", 1), () -> in.splitWithDelimiters(chosen("\\t"), 1));
            both("split 2", () -> in.split("\\t", 2), () -> in.split(chosen("\\t"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\t", 2), () -> in.splitWithDelimiters(chosen("\\t"), 2));
            both("matches", () -> in.matches("\\t"), () -> in.matches(chosen("\\t")));
            both("Pattern.matches", () -> Pattern.matches("\\t", in), () -> Pattern.matches(chosen("\\t"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\t", new StringBuilder(in)), () -> Pattern.matches(chosen("\\t"), new StringBuilder(in)));
        }
    }

    static void replace34() {
        for (String in : new String[] {"", "x", "\011x\011\011yz\011"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\t", ""), () -> in.replaceAll(chosen("\\t"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\t", ""), () -> in.replaceFirst(chosen("\\t"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\t", "-"), () -> in.replaceAll(chosen("\\t"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\t", chosen("-")), () -> in.replaceAll(chosen("\\t"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\t", "-"), () -> in.replaceFirst(chosen("\\t"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\t", chosen("-")), () -> in.replaceFirst(chosen("\\t"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\t", "<<>>"), () -> in.replaceAll(chosen("\\t"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\t", "<<>>"), () -> in.replaceFirst(chosen("\\t"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\t", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\t"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\t", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\t"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\t", "$0"), () -> in.replaceAll(chosen("\\t"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\t", "$0"), () -> in.replaceFirst(chosen("\\t"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\t", "[$0$0]"), () -> in.replaceAll(chosen("\\t"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\t", "[$0$0]"), () -> in.replaceFirst(chosen("\\t"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\t", "\\\\"), () -> in.replaceAll(chosen("\\t"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\t", "\\\\"), () -> in.replaceFirst(chosen("\\t"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\t", "\\$1"), () -> in.replaceAll(chosen("\\t"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\t", "\\$1"), () -> in.replaceFirst(chosen("\\t"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\t", "$1"), () -> in.replaceAll(chosen("\\t"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\t", chosen("$1")), () -> in.replaceAll(chosen("\\t"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\t", "$1"), () -> in.replaceFirst(chosen("\\t"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\t", chosen("$1")), () -> in.replaceFirst(chosen("\\t"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\t", "$"), () -> in.replaceAll(chosen("\\t"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\t", "$"), () -> in.replaceFirst(chosen("\\t"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\t", "\\"), () -> in.replaceAll(chosen("\\t"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\t", "\\"), () -> in.replaceFirst(chosen("\\t"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\t", "${x}"), () -> in.replaceAll(chosen("\\t"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\t", "${x}"), () -> in.replaceFirst(chosen("\\t"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\t", "$x"), () -> in.replaceAll(chosen("\\t"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\t", "$x"), () -> in.replaceFirst(chosen("\\t"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\t", null), () -> in.replaceAll(chosen("\\t"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\t", null), () -> in.replaceAll(chosen("\\t"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\t", null), () -> in.replaceFirst(chosen("\\t"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\t", null), () -> in.replaceFirst(chosen("\\t"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\t", "\\t"), () -> in.replaceAll(chosen("\\t"), chosen("\\t")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\t", "\\t"), () -> in.replaceFirst(chosen("\\t"), chosen("\\t")));
        }
    }

    static void split35() {
        for (String in : new String[] {"", "x", "AAA", "AxAAyzA", "xyAz", "" + (char) 0xd83d + "A" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "A" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\x41"), () -> in.split(chosen("\\x41")));
            both("split -1", () -> in.split("\\x41", -1), () -> in.split(chosen("\\x41"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\x41", -1), () -> in.splitWithDelimiters(chosen("\\x41"), -1));
            both("split 0", () -> in.split("\\x41", 0), () -> in.split(chosen("\\x41"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\x41", 0), () -> in.splitWithDelimiters(chosen("\\x41"), 0));
            both("split 1", () -> in.split("\\x41", 1), () -> in.split(chosen("\\x41"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\x41", 1), () -> in.splitWithDelimiters(chosen("\\x41"), 1));
            both("split 2", () -> in.split("\\x41", 2), () -> in.split(chosen("\\x41"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\x41", 2), () -> in.splitWithDelimiters(chosen("\\x41"), 2));
            both("matches", () -> in.matches("\\x41"), () -> in.matches(chosen("\\x41")));
            both("Pattern.matches", () -> Pattern.matches("\\x41", in), () -> Pattern.matches(chosen("\\x41"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\x41", new StringBuilder(in)), () -> Pattern.matches(chosen("\\x41"), new StringBuilder(in)));
        }
    }

    static void replace35() {
        for (String in : new String[] {"", "x", "AxAAyzA"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\x41", ""), () -> in.replaceAll(chosen("\\x41"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\x41", ""), () -> in.replaceFirst(chosen("\\x41"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\x41", "-"), () -> in.replaceAll(chosen("\\x41"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\x41", chosen("-")), () -> in.replaceAll(chosen("\\x41"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\x41", "-"), () -> in.replaceFirst(chosen("\\x41"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\x41", chosen("-")), () -> in.replaceFirst(chosen("\\x41"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\x41", "<<>>"), () -> in.replaceAll(chosen("\\x41"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\x41", "<<>>"), () -> in.replaceFirst(chosen("\\x41"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\x41", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\x41"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\x41", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\x41"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\x41", "$0"), () -> in.replaceAll(chosen("\\x41"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\x41", "$0"), () -> in.replaceFirst(chosen("\\x41"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\x41", "[$0$0]"), () -> in.replaceAll(chosen("\\x41"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\x41", "[$0$0]"), () -> in.replaceFirst(chosen("\\x41"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\x41", "\\\\"), () -> in.replaceAll(chosen("\\x41"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\x41", "\\\\"), () -> in.replaceFirst(chosen("\\x41"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\x41", "\\$1"), () -> in.replaceAll(chosen("\\x41"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\x41", "\\$1"), () -> in.replaceFirst(chosen("\\x41"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\x41", "$1"), () -> in.replaceAll(chosen("\\x41"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\x41", chosen("$1")), () -> in.replaceAll(chosen("\\x41"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\x41", "$1"), () -> in.replaceFirst(chosen("\\x41"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\x41", chosen("$1")), () -> in.replaceFirst(chosen("\\x41"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\x41", "$"), () -> in.replaceAll(chosen("\\x41"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\x41", "$"), () -> in.replaceFirst(chosen("\\x41"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\x41", "\\"), () -> in.replaceAll(chosen("\\x41"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\x41", "\\"), () -> in.replaceFirst(chosen("\\x41"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\x41", "${x}"), () -> in.replaceAll(chosen("\\x41"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\x41", "${x}"), () -> in.replaceFirst(chosen("\\x41"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\x41", "$x"), () -> in.replaceAll(chosen("\\x41"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\x41", "$x"), () -> in.replaceFirst(chosen("\\x41"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\x41", null), () -> in.replaceAll(chosen("\\x41"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\x41", null), () -> in.replaceAll(chosen("\\x41"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\x41", null), () -> in.replaceFirst(chosen("\\x41"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\x41", null), () -> in.replaceFirst(chosen("\\x41"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\x41", "\\x41"), () -> in.replaceAll(chosen("\\x41"), chosen("\\x41")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\x41", "\\x41"), () -> in.replaceFirst(chosen("\\x41"), chosen("\\x41")));
        }
    }

    static void split36() {
        for (String in : new String[] {"", "x", "aaaaaa", "aaxaaaayzaa", "xayaaz", "" + (char) 0xd83d + "aa" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "aa" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("a{2}"), () -> in.split(chosen("a{2}")));
            both("split -1", () -> in.split("a{2}", -1), () -> in.split(chosen("a{2}"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("a{2}", -1), () -> in.splitWithDelimiters(chosen("a{2}"), -1));
            both("split 0", () -> in.split("a{2}", 0), () -> in.split(chosen("a{2}"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("a{2}", 0), () -> in.splitWithDelimiters(chosen("a{2}"), 0));
            both("split 1", () -> in.split("a{2}", 1), () -> in.split(chosen("a{2}"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("a{2}", 1), () -> in.splitWithDelimiters(chosen("a{2}"), 1));
            both("split 2", () -> in.split("a{2}", 2), () -> in.split(chosen("a{2}"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("a{2}", 2), () -> in.splitWithDelimiters(chosen("a{2}"), 2));
            both("matches", () -> in.matches("a{2}"), () -> in.matches(chosen("a{2}")));
            both("Pattern.matches", () -> Pattern.matches("a{2}", in), () -> Pattern.matches(chosen("a{2}"), in));
            both("Pattern.matches builder", () -> Pattern.matches("a{2}", new StringBuilder(in)), () -> Pattern.matches(chosen("a{2}"), new StringBuilder(in)));
        }
    }

    static void replace36() {
        for (String in : new String[] {"", "x", "aaxaaaayzaa"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("a{2}", ""), () -> in.replaceAll(chosen("a{2}"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("a{2}", ""), () -> in.replaceFirst(chosen("a{2}"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("a{2}", "-"), () -> in.replaceAll(chosen("a{2}"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a{2}", chosen("-")), () -> in.replaceAll(chosen("a{2}"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("a{2}", "-"), () -> in.replaceFirst(chosen("a{2}"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a{2}", chosen("-")), () -> in.replaceFirst(chosen("a{2}"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("a{2}", "<<>>"), () -> in.replaceAll(chosen("a{2}"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("a{2}", "<<>>"), () -> in.replaceFirst(chosen("a{2}"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("a{2}", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("a{2}"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("a{2}", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("a{2}"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("a{2}", "$0"), () -> in.replaceAll(chosen("a{2}"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("a{2}", "$0"), () -> in.replaceFirst(chosen("a{2}"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("a{2}", "[$0$0]"), () -> in.replaceAll(chosen("a{2}"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("a{2}", "[$0$0]"), () -> in.replaceFirst(chosen("a{2}"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("a{2}", "\\\\"), () -> in.replaceAll(chosen("a{2}"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("a{2}", "\\\\"), () -> in.replaceFirst(chosen("a{2}"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("a{2}", "\\$1"), () -> in.replaceAll(chosen("a{2}"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("a{2}", "\\$1"), () -> in.replaceFirst(chosen("a{2}"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("a{2}", "$1"), () -> in.replaceAll(chosen("a{2}"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("a{2}", chosen("$1")), () -> in.replaceAll(chosen("a{2}"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("a{2}", "$1"), () -> in.replaceFirst(chosen("a{2}"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a{2}", chosen("$1")), () -> in.replaceFirst(chosen("a{2}"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("a{2}", "$"), () -> in.replaceAll(chosen("a{2}"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("a{2}", "$"), () -> in.replaceFirst(chosen("a{2}"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("a{2}", "\\"), () -> in.replaceAll(chosen("a{2}"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("a{2}", "\\"), () -> in.replaceFirst(chosen("a{2}"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("a{2}", "${x}"), () -> in.replaceAll(chosen("a{2}"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("a{2}", "${x}"), () -> in.replaceFirst(chosen("a{2}"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("a{2}", "$x"), () -> in.replaceAll(chosen("a{2}"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("a{2}", "$x"), () -> in.replaceFirst(chosen("a{2}"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("a{2}", null), () -> in.replaceAll(chosen("a{2}"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("a{2}", null), () -> in.replaceAll(chosen("a{2}"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("a{2}", null), () -> in.replaceFirst(chosen("a{2}"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("a{2}", null), () -> in.replaceFirst(chosen("a{2}"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("a{2}", "a{2}"), () -> in.replaceAll(chosen("a{2}"), chosen("a{2}")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("a{2}", "a{2}"), () -> in.replaceFirst(chosen("a{2}"), chosen("a{2}")));
        }
    }

    static void split37() {
        for (String in : new String[] {"", "x", "AAA", "AxAAyzA", "xyAz", "" + (char) 0xd83d + "A" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "A" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("(?i)a"), () -> in.split(chosen("(?i)a")));
            both("split -1", () -> in.split("(?i)a", -1), () -> in.split(chosen("(?i)a"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("(?i)a", -1), () -> in.splitWithDelimiters(chosen("(?i)a"), -1));
            both("split 0", () -> in.split("(?i)a", 0), () -> in.split(chosen("(?i)a"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("(?i)a", 0), () -> in.splitWithDelimiters(chosen("(?i)a"), 0));
            both("split 1", () -> in.split("(?i)a", 1), () -> in.split(chosen("(?i)a"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("(?i)a", 1), () -> in.splitWithDelimiters(chosen("(?i)a"), 1));
            both("split 2", () -> in.split("(?i)a", 2), () -> in.split(chosen("(?i)a"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("(?i)a", 2), () -> in.splitWithDelimiters(chosen("(?i)a"), 2));
            both("matches", () -> in.matches("(?i)a"), () -> in.matches(chosen("(?i)a")));
            both("Pattern.matches", () -> Pattern.matches("(?i)a", in), () -> Pattern.matches(chosen("(?i)a"), in));
            both("Pattern.matches builder", () -> Pattern.matches("(?i)a", new StringBuilder(in)), () -> Pattern.matches(chosen("(?i)a"), new StringBuilder(in)));
        }
    }

    static void replace37() {
        for (String in : new String[] {"", "x", "AxAAyzA"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("(?i)a", ""), () -> in.replaceAll(chosen("(?i)a"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("(?i)a", ""), () -> in.replaceFirst(chosen("(?i)a"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("(?i)a", "-"), () -> in.replaceAll(chosen("(?i)a"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("(?i)a", chosen("-")), () -> in.replaceAll(chosen("(?i)a"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("(?i)a", "-"), () -> in.replaceFirst(chosen("(?i)a"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("(?i)a", chosen("-")), () -> in.replaceFirst(chosen("(?i)a"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("(?i)a", "<<>>"), () -> in.replaceAll(chosen("(?i)a"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("(?i)a", "<<>>"), () -> in.replaceFirst(chosen("(?i)a"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("(?i)a", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("(?i)a"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("(?i)a", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("(?i)a"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("(?i)a", "$0"), () -> in.replaceAll(chosen("(?i)a"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("(?i)a", "$0"), () -> in.replaceFirst(chosen("(?i)a"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("(?i)a", "[$0$0]"), () -> in.replaceAll(chosen("(?i)a"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("(?i)a", "[$0$0]"), () -> in.replaceFirst(chosen("(?i)a"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("(?i)a", "\\\\"), () -> in.replaceAll(chosen("(?i)a"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("(?i)a", "\\\\"), () -> in.replaceFirst(chosen("(?i)a"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("(?i)a", "\\$1"), () -> in.replaceAll(chosen("(?i)a"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("(?i)a", "\\$1"), () -> in.replaceFirst(chosen("(?i)a"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("(?i)a", "$1"), () -> in.replaceAll(chosen("(?i)a"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("(?i)a", chosen("$1")), () -> in.replaceAll(chosen("(?i)a"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("(?i)a", "$1"), () -> in.replaceFirst(chosen("(?i)a"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("(?i)a", chosen("$1")), () -> in.replaceFirst(chosen("(?i)a"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("(?i)a", "$"), () -> in.replaceAll(chosen("(?i)a"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("(?i)a", "$"), () -> in.replaceFirst(chosen("(?i)a"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("(?i)a", "\\"), () -> in.replaceAll(chosen("(?i)a"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("(?i)a", "\\"), () -> in.replaceFirst(chosen("(?i)a"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("(?i)a", "${x}"), () -> in.replaceAll(chosen("(?i)a"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("(?i)a", "${x}"), () -> in.replaceFirst(chosen("(?i)a"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("(?i)a", "$x"), () -> in.replaceAll(chosen("(?i)a"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("(?i)a", "$x"), () -> in.replaceFirst(chosen("(?i)a"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("(?i)a", null), () -> in.replaceAll(chosen("(?i)a"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("(?i)a", null), () -> in.replaceAll(chosen("(?i)a"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("(?i)a", null), () -> in.replaceFirst(chosen("(?i)a"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("(?i)a", null), () -> in.replaceFirst(chosen("(?i)a"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("(?i)a", "(?i)a"), () -> in.replaceAll(chosen("(?i)a"), chosen("(?i)a")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("(?i)a", "(?i)a"), () -> in.replaceFirst(chosen("(?i)a"), chosen("(?i)a")));
        }
    }

    static void split38() {
        for (String in : new String[] {"", "x", "aaa", "axaayza", "xyaz", "" + (char) 0xd83d + "a" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "a" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\Qa"), () -> in.split(chosen("\\Qa")));
            both("split -1", () -> in.split("\\Qa", -1), () -> in.split(chosen("\\Qa"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\Qa", -1), () -> in.splitWithDelimiters(chosen("\\Qa"), -1));
            both("split 0", () -> in.split("\\Qa", 0), () -> in.split(chosen("\\Qa"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\Qa", 0), () -> in.splitWithDelimiters(chosen("\\Qa"), 0));
            both("split 1", () -> in.split("\\Qa", 1), () -> in.split(chosen("\\Qa"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\Qa", 1), () -> in.splitWithDelimiters(chosen("\\Qa"), 1));
            both("split 2", () -> in.split("\\Qa", 2), () -> in.split(chosen("\\Qa"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\Qa", 2), () -> in.splitWithDelimiters(chosen("\\Qa"), 2));
            both("matches", () -> in.matches("\\Qa"), () -> in.matches(chosen("\\Qa")));
            both("Pattern.matches", () -> Pattern.matches("\\Qa", in), () -> Pattern.matches(chosen("\\Qa"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\Qa", new StringBuilder(in)), () -> Pattern.matches(chosen("\\Qa"), new StringBuilder(in)));
        }
    }

    static void replace38() {
        for (String in : new String[] {"", "x", "axaayza"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\Qa", ""), () -> in.replaceAll(chosen("\\Qa"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\Qa", ""), () -> in.replaceFirst(chosen("\\Qa"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\Qa", "-"), () -> in.replaceAll(chosen("\\Qa"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Qa", chosen("-")), () -> in.replaceAll(chosen("\\Qa"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\Qa", "-"), () -> in.replaceFirst(chosen("\\Qa"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Qa", chosen("-")), () -> in.replaceFirst(chosen("\\Qa"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\Qa", "<<>>"), () -> in.replaceAll(chosen("\\Qa"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\Qa", "<<>>"), () -> in.replaceFirst(chosen("\\Qa"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\Qa", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\Qa"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\Qa", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\Qa"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\Qa", "$0"), () -> in.replaceAll(chosen("\\Qa"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\Qa", "$0"), () -> in.replaceFirst(chosen("\\Qa"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\Qa", "[$0$0]"), () -> in.replaceAll(chosen("\\Qa"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\Qa", "[$0$0]"), () -> in.replaceFirst(chosen("\\Qa"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\Qa", "\\\\"), () -> in.replaceAll(chosen("\\Qa"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\Qa", "\\\\"), () -> in.replaceFirst(chosen("\\Qa"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\Qa", "\\$1"), () -> in.replaceAll(chosen("\\Qa"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\Qa", "\\$1"), () -> in.replaceFirst(chosen("\\Qa"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\Qa", "$1"), () -> in.replaceAll(chosen("\\Qa"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Qa", chosen("$1")), () -> in.replaceAll(chosen("\\Qa"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\Qa", "$1"), () -> in.replaceFirst(chosen("\\Qa"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Qa", chosen("$1")), () -> in.replaceFirst(chosen("\\Qa"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\Qa", "$"), () -> in.replaceAll(chosen("\\Qa"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\Qa", "$"), () -> in.replaceFirst(chosen("\\Qa"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\Qa", "\\"), () -> in.replaceAll(chosen("\\Qa"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\Qa", "\\"), () -> in.replaceFirst(chosen("\\Qa"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\Qa", "${x}"), () -> in.replaceAll(chosen("\\Qa"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\Qa", "${x}"), () -> in.replaceFirst(chosen("\\Qa"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\Qa", "$x"), () -> in.replaceAll(chosen("\\Qa"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\Qa", "$x"), () -> in.replaceFirst(chosen("\\Qa"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\Qa", null), () -> in.replaceAll(chosen("\\Qa"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\Qa", null), () -> in.replaceAll(chosen("\\Qa"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\Qa", null), () -> in.replaceFirst(chosen("\\Qa"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\Qa", null), () -> in.replaceFirst(chosen("\\Qa"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\Qa", "\\Qa"), () -> in.replaceAll(chosen("\\Qa"), chosen("\\Qa")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\Qa", "\\Qa"), () -> in.replaceFirst(chosen("\\Qa"), chosen("\\Qa")));
        }
    }

    static void split39() {
        for (String in : new String[] {"", "x", "\351\351\351", "\351x\351\351yz\351", "xy\351z", "" + (char) 0xd83d + "\351" + (char) 0xde00 + "", "" + (char) 0xd83d + "" + (char) 0xde00 + "\351" + (char) 0xd83d + "" + (char) 0xde00 + "", "aaaaa" + (char) 0xd83d + "" + (char) 0xde00 + "" + (char) 0xd83d + ""}) {
            System.out.println("on " + text(in));
            both("split", () -> in.split("\\\351"), () -> in.split(chosen("\\\351")));
            both("split -1", () -> in.split("\\\351", -1), () -> in.split(chosen("\\\351"), -1));
            both("delimiters -1", () -> in.splitWithDelimiters("\\\351", -1), () -> in.splitWithDelimiters(chosen("\\\351"), -1));
            both("split 0", () -> in.split("\\\351", 0), () -> in.split(chosen("\\\351"), 0));
            both("delimiters 0", () -> in.splitWithDelimiters("\\\351", 0), () -> in.splitWithDelimiters(chosen("\\\351"), 0));
            both("split 1", () -> in.split("\\\351", 1), () -> in.split(chosen("\\\351"), 1));
            both("delimiters 1", () -> in.splitWithDelimiters("\\\351", 1), () -> in.splitWithDelimiters(chosen("\\\351"), 1));
            both("split 2", () -> in.split("\\\351", 2), () -> in.split(chosen("\\\351"), 2));
            both("delimiters 2", () -> in.splitWithDelimiters("\\\351", 2), () -> in.splitWithDelimiters(chosen("\\\351"), 2));
            both("matches", () -> in.matches("\\\351"), () -> in.matches(chosen("\\\351")));
            both("Pattern.matches", () -> Pattern.matches("\\\351", in), () -> Pattern.matches(chosen("\\\351"), in));
            both("Pattern.matches builder", () -> Pattern.matches("\\\351", new StringBuilder(in)), () -> Pattern.matches(chosen("\\\351"), new StringBuilder(in)));
        }
    }

    static void replace39() {
        for (String in : new String[] {"", "x", "\351x\351\351yz\351"}) {
            System.out.println("in " + text(in));
            both("replaceAll" + " " + "0", () -> in.replaceAll("\\\351", ""), () -> in.replaceAll(chosen("\\\351"), chosen("")));
            both("replaceFirst" + " " + "0", () -> in.replaceFirst("\\\351", ""), () -> in.replaceFirst(chosen("\\\351"), chosen("")));
            both("replaceAll" + " " + "1", () -> in.replaceAll("\\\351", "-"), () -> in.replaceAll(chosen("\\\351"), chosen("-")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\351", chosen("-")), () -> in.replaceAll(chosen("\\\351"), chosen("-")));
            both("replaceFirst" + " " + "1", () -> in.replaceFirst("\\\351", "-"), () -> in.replaceFirst(chosen("\\\351"), chosen("-")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\351", chosen("-")), () -> in.replaceFirst(chosen("\\\351"), chosen("-")));
            both("replaceAll" + " " + "2", () -> in.replaceAll("\\\351", "<<>>"), () -> in.replaceAll(chosen("\\\351"), chosen("<<>>")));
            both("replaceFirst" + " " + "2", () -> in.replaceFirst("\\\351", "<<>>"), () -> in.replaceFirst(chosen("\\\351"), chosen("<<>>")));
            both("replaceAll" + " " + "3", () -> in.replaceAll("\\\351", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceAll(chosen("\\\351"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceFirst" + " " + "3", () -> in.replaceFirst("\\\351", "" + (char) 0xd83d + "" + (char) 0xde00 + ""), () -> in.replaceFirst(chosen("\\\351"), chosen("" + (char) 0xd83d + "" + (char) 0xde00 + "")));
            both("replaceAll" + " " + "4", () -> in.replaceAll("\\\351", "$0"), () -> in.replaceAll(chosen("\\\351"), chosen("$0")));
            both("replaceFirst" + " " + "4", () -> in.replaceFirst("\\\351", "$0"), () -> in.replaceFirst(chosen("\\\351"), chosen("$0")));
            both("replaceAll" + " " + "5", () -> in.replaceAll("\\\351", "[$0$0]"), () -> in.replaceAll(chosen("\\\351"), chosen("[$0$0]")));
            both("replaceFirst" + " " + "5", () -> in.replaceFirst("\\\351", "[$0$0]"), () -> in.replaceFirst(chosen("\\\351"), chosen("[$0$0]")));
            both("replaceAll" + " " + "6", () -> in.replaceAll("\\\351", "\\\\"), () -> in.replaceAll(chosen("\\\351"), chosen("\\\\")));
            both("replaceFirst" + " " + "6", () -> in.replaceFirst("\\\351", "\\\\"), () -> in.replaceFirst(chosen("\\\351"), chosen("\\\\")));
            both("replaceAll" + " " + "7", () -> in.replaceAll("\\\351", "\\$1"), () -> in.replaceAll(chosen("\\\351"), chosen("\\$1")));
            both("replaceFirst" + " " + "7", () -> in.replaceFirst("\\\351", "\\$1"), () -> in.replaceFirst(chosen("\\\351"), chosen("\\$1")));
            both("replaceAll" + " " + "8", () -> in.replaceAll("\\\351", "$1"), () -> in.replaceAll(chosen("\\\351"), chosen("$1")));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\351", chosen("$1")), () -> in.replaceAll(chosen("\\\351"), chosen("$1")));
            both("replaceFirst" + " " + "8", () -> in.replaceFirst("\\\351", "$1"), () -> in.replaceFirst(chosen("\\\351"), chosen("$1")));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\351", chosen("$1")), () -> in.replaceFirst(chosen("\\\351"), chosen("$1")));
            both("replaceAll" + " " + "9", () -> in.replaceAll("\\\351", "$"), () -> in.replaceAll(chosen("\\\351"), chosen("$")));
            both("replaceFirst" + " " + "9", () -> in.replaceFirst("\\\351", "$"), () -> in.replaceFirst(chosen("\\\351"), chosen("$")));
            both("replaceAll" + " " + "10", () -> in.replaceAll("\\\351", "\\"), () -> in.replaceAll(chosen("\\\351"), chosen("\\")));
            both("replaceFirst" + " " + "10", () -> in.replaceFirst("\\\351", "\\"), () -> in.replaceFirst(chosen("\\\351"), chosen("\\")));
            both("replaceAll" + " " + "11", () -> in.replaceAll("\\\351", "${x}"), () -> in.replaceAll(chosen("\\\351"), chosen("${x}")));
            both("replaceFirst" + " " + "11", () -> in.replaceFirst("\\\351", "${x}"), () -> in.replaceFirst(chosen("\\\351"), chosen("${x}")));
            both("replaceAll" + " " + "12", () -> in.replaceAll("\\\351", "$x"), () -> in.replaceAll(chosen("\\\351"), chosen("$x")));
            both("replaceFirst" + " " + "12", () -> in.replaceFirst("\\\351", "$x"), () -> in.replaceFirst(chosen("\\\351"), chosen("$x")));
            both("replaceAll" + " " + "13", () -> in.replaceAll("\\\351", null), () -> in.replaceAll(chosen("\\\351"), null));
            both("replaceAll chosen replacement", () -> in.replaceAll("\\\351", null), () -> in.replaceAll(chosen("\\\351"), null));
            both("replaceFirst" + " " + "13", () -> in.replaceFirst("\\\351", null), () -> in.replaceFirst(chosen("\\\351"), null));
            both("replaceFirst chosen replacement", () -> in.replaceFirst("\\\351", null), () -> in.replaceFirst(chosen("\\\351"), null));
            both("replaceAll" + " " + "14", () -> in.replaceAll("\\\351", "\\\351"), () -> in.replaceAll(chosen("\\\351"), chosen("\\\351")));
            both("replaceFirst" + " " + "14", () -> in.replaceFirst("\\\351", "\\\351"), () -> in.replaceFirst(chosen("\\\351"), chosen("\\\351")));
        }
    }

    /** A constant may arrive through a field or a local, and a call through a reference. */
    static void routes(String in, boolean flag) {
        String local = ",";
        String either = flag ? "," : ".";
        both("field", () -> in.split(COMMA), () -> in.split(chosen(",")));
        both("escaped field", () -> in.split(DOT), () -> in.split(chosen("\\.")));
        both("local", () -> in.split(local), () -> in.split(chosen(",")));
        both("either", () -> in.split(either), () -> in.split(chosen(flag ? "," : ".")));
        BiFunction<String, String, String[]> split = String::split;
        BiFunction<String, String, Boolean> matches = String::matches;
        BiFunction<String, CharSequence, Boolean> whole = Pattern::matches;
        both("reference split", () -> split.apply(in, ","), () -> split.apply(in, chosen(",")));
        both("reference matches", () -> matches.apply(in, ","), () -> matches.apply(in, chosen(",")));
        both("reference Pattern.matches", () -> whole.apply(",", in), () -> whole.apply(chosen(","), in));
    }

    static void nulls() {
        String none = null;
        both("receiver split", () -> none.split(","), () -> none.split(chosen(",")));
        both("receiver split 2", () -> none.split(", ", 2), () -> none.split(chosen(", "), 2));
        both("receiver delimiters", () -> none.splitWithDelimiters(",", 0), () -> none.splitWithDelimiters(chosen(","), 0));
        both("receiver matches", () -> none.matches(","), () -> none.matches(chosen(",")));
        both("receiver replaceAll", () -> none.replaceAll(",", ""), () -> none.replaceAll(chosen(","), ""));
        both("receiver replaceFirst", () -> none.replaceFirst(",", ""), () -> none.replaceFirst(chosen(","), ""));
        both("argument split", () -> "a".split(null), () -> "a".split(none));
        both("argument delimiters", () -> "a".splitWithDelimiters(null, 0), () -> "a".splitWithDelimiters(none, 0));
        both("argument matches", () -> "a".matches(null), () -> "a".matches(none));
        both("argument replaceAll", () -> "a".replaceAll(null, ""), () -> "a".replaceAll(none, ""));
        both("argument replaceFirst", () -> "a".replaceFirst(null, ""), () -> "a".replaceFirst(none, ""));
        both("input", () -> Pattern.matches(",", null), () -> Pattern.matches(chosen(","), null));
        both("expression", () -> Pattern.matches(null, "a"), () -> Pattern.matches(none, "a"));
    }

    /** Where an element is the string itself, and where it is a new one. */
    static void identity(String in) {
        System.out.println(in.split(";")[0] == in);
        System.out.println(in.split("; ")[0] == in);
        System.out.println(in.split(",", 1)[0] == in);
        System.out.println(in.split(", ", 1)[0] == in);
        System.out.println(in.splitWithDelimiters("; ", 0)[0] == in);
        System.out.println(in.replaceAll(";", "x") == in);
        System.out.println(in.replaceFirst(";", "x") == in);
        System.out.println(in.replaceAll(",", ",") == in);
        System.out.println(in.replaceFirst(",", ",") == in);
    }

    public static void main(String[] args) {
        suffix = args.length == 0 ? "" : args[0];
        split0();
        replace0();
        split1();
        replace1();
        split2();
        replace2();
        split3();
        replace3();
        split4();
        replace4();
        split5();
        replace5();
        split6();
        replace6();
        split7();
        replace7();
        split8();
        replace8();
        split9();
        replace9();
        split10();
        replace10();
        split11();
        replace11();
        split12();
        replace12();
        split13();
        replace13();
        split14();
        replace14();
        split15();
        replace15();
        split16();
        replace16();
        split17();
        replace17();
        split18();
        replace18();
        split19();
        replace19();
        split20();
        replace20();
        split21();
        replace21();
        split22();
        replace22();
        split23();
        replace23();
        split24();
        replace24();
        split25();
        replace25();
        split26();
        replace26();
        split27();
        replace27();
        split28();
        replace28();
        split29();
        replace29();
        split30();
        replace30();
        split31();
        replace31();
        split32();
        replace32();
        split33();
        replace33();
        split34();
        replace34();
        split35();
        replace35();
        split36();
        replace36();
        split37();
        replace37();
        split38();
        replace38();
        split39();
        replace39();
        routes("a,b.c,", args.length == 0);
        routes(",", args.length != 0);
        nulls();
        identity(chosen("a,b"));
    }
}
