import java.util.ArrayList;
import java.util.EventObject;
import java.util.List;
import java.util.StringJoiner;
import java.util.StringTokenizer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * java.util.StringTokenizer, StringJoiner and EventObject, including their null and empty edges. An
 * implicit NullPointerException prints without its message.
 */
public class TokenizerAndJoiner {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            boolean implicit = e instanceof NullPointerException && (e.getMessage() == null || e.getMessage().startsWith("Cannot "));
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    /** Records each call, and answers toString with the next of its texts, or throws when it has none. */
    static class Asked implements CharSequence {
        static final StringBuilder LOG = new StringBuilder();
        private final String name;
        private final String[] texts;
        private int next;

        Asked(String name, String... texts) {
            this.name = name;
            this.texts = texts;
        }

        @Override
        public int length() {
            LOG.append(name).append(".length ");
            return 0;
        }

        @Override
        public char charAt(int index) {
            LOG.append(name).append(".charAt ");
            return '?';
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            LOG.append(name).append(".subSequence ");
            return this;
        }

        @Override
        public String toString() {
            LOG.append(name).append(' ');
            if (texts.length == 0) {
                throw new IllegalStateException(name);
            }
            return texts[next++];
        }
    }

    static CharSequence argument(String name, char kind) {
        return switch (kind) {
            case 't' -> new Asked(name, "<" + name + ">");
            case 'x' -> new Asked(name);
            case 'n' -> new Asked(name, (String) null);
            default -> null;
        };
    }

    static void asked(String label, Step step) {
        Asked.LOG.setLength(0);
        show(label, step);
        System.out.println("  asked " + Asked.LOG);
    }

    /** Adds two elements, the second of which needs the delimiter, and shows what is left. */
    static String two(StringJoiner j) {
        String seen = j + " " + j.length() + ", " + j.add("a") + " " + j.length();
        try {
            j.add("b");
        } catch (NullPointerException e) {
            seen += ", refused";
        }
        return seen + ", " + j + " " + j.length();
    }

    /** What the constructors ask of their arguments, in which order, and which failure wins. */
    static void joinerArguments() {
        // t: a text, x: toString throws, n: toString answers null, 0: no argument.
        for (char d : "txn0".toCharArray()) {
            for (char p : "txn0".toCharArray()) {
                for (char s : "txn0".toCharArray()) {
                    asked("joiner of " + d + p + s,
                            () -> new StringJoiner(argument("d", d), argument("p", p), argument("s", s)));
                }
            }
        }
        for (char d : "txn0".toCharArray()) {
            asked("joiner of " + d, () -> two(new StringJoiner(argument("d", d))));
        }
        asked("joiner one object", () -> {
            Asked x = new Asked("x", "1", "22", "333");
            StringJoiner j = new StringJoiner(x, x, x).add("A").add("B");
            return j + " " + j.length();
        });
        asked("joiner one object, null second", () -> {
            Asked x = new Asked("x", "1", null, "333");
            return two(new StringJoiner(x, x, x));
        });
        asked("joiner null delimiter text", () -> two(new StringJoiner(argument("d", 'n'), "[", "]")));
        asked("joiner null delimiter text, empty value",
                () -> two(new StringJoiner(argument("d", 'n'), "[", "]").setEmptyValue("E")));
        asked("joiner null delimiter text, merged from", () -> {
            StringJoiner from = new StringJoiner(argument("d", 'n'), "(", ")").add("m");
            return new StringJoiner(",", "[", "]").add("a").merge(from);
        });
        asked("joiner null delimiter text, merged into", () -> {
            StringJoiner into = new StringJoiner(argument("d", 'n'), "[", "]");
            return into.merge(new StringJoiner(",").add("m").add("n"));
        });
        show("joiner builders changed later", () -> {
            StringBuilder d = new StringBuilder(",");
            StringBuilder p = new StringBuilder("[");
            StringBuilder s = new StringBuilder("]");
            StringJoiner j = new StringJoiner(d, p, s);
            d.append('!');
            p.append('!');
            s.append('!');
            return j.add("a").add("b") + " " + j.length();
        });
        show("joiner arguments changed by the delimiter", () -> {
            StringBuilder p = new StringBuilder("[");
            StringBuilder s = new StringBuilder("]");
            CharSequence d = new Asked("d", ",") {
                @Override
                public String toString() {
                    p.append('P');
                    s.append('S');
                    return ",";
                }
            };
            return new StringJoiner(d, p, s).add("a").add("b");
        });
    }

    static CharSequence calling(Supplier<String> text) {
        return new Asked("e") {
            @Override
            public String toString() {
                return text.get();
            }
        };
    }

    /** Gives {@code j} an empty value whose toString() runs {@code asked}, then reads and merges it. */
    static void emptyValue(String label, StringJoiner j, Function<StringJoiner, String> asked) {
        show(label, () -> j.setEmptyValue(calling(() -> asked.apply(j))) == j);
        show("  then", () -> {
            String seen = "[" + j + "] " + j.length();
            StringJoiner into = new StringJoiner(",", "<", ">").merge(j);
            seen += ", into fresh " + into + " " + into.length();
            seen += ", into itself " + j.merge(j) + " " + j.length();
            return seen + ", add " + j.add("y") + " " + j.length();
        });
    }

    static StringJoiner brackets() {
        return new StringJoiner(",", "[", "]");
    }

    static void emptyValues() {
        emptyValue("empty value that adds", brackets(), j -> {
            j.add("x");
            return "";
        });
        emptyValue("empty value that adds and is long", brackets(), j -> {
            j.add("x");
            return "a long empty value";
        });
        emptyValue("empty value that adds and is null", brackets(), j -> {
            j.add("x");
            return null;
        });
        emptyValue("empty value that adds and throws", brackets(), j -> {
            j.add("x");
            throw new IllegalStateException("thrown");
        });
        emptyValue("empty value that merges", brackets(), j -> {
            j.merge(brackets().add("z"));
            return "E";
        });
        emptyValue("empty value of a null text", brackets(), j -> null);
        StringJoiner refused = brackets();
        try {
            refused.add(argument("e", 'n'));
        } catch (NullPointerException e) {
            System.out.println("add of a null text refused");
        }
        System.out.println("  then [" + refused + "] " + refused.length());
        emptyValue("null text after a value", brackets().setEmptyValue("EMPTY"), j -> null);
        emptyValue("throw after a value", brackets().setEmptyValue("EMPTY"), j -> {
            throw new IllegalStateException("thrown");
        });
        emptyValue("throw with an element", brackets().add("q"), j -> {
            throw new IllegalStateException("thrown");
        });
        emptyValue("empty value that sets another", brackets(), j -> {
            j.setEmptyValue("inner");
            return "outer";
        });
        emptyValue("empty value that reads the joiner", brackets(), j -> "seen " + j + " " + j.length());
    }

    static String tokens(StringTokenizer t) {
        List<String> out = new ArrayList<>();
        int before = t.countTokens();
        while (t.hasMoreTokens()) {
            out.add("[" + t.nextToken() + "]");
        }
        return before + " " + out + " " + t.countTokens() + " " + t.hasMoreElements();
    }

    public static void main(String[] args) {
        show("default delimiters", () -> tokens(new StringTokenizer(" a\tbb\n\nccc\r\fd  ")));
        show("given delimiters", () -> tokens(new StringTokenizer("a,b;;c,", ",;")));
        show("return delimiters", () -> tokens(new StringTokenizer("a,b;;c,", ",;", true)));
        show("only delimiters", () -> tokens(new StringTokenizer(",,,", ",")));
        show("only delimiters returned", () -> tokens(new StringTokenizer(",,", ",", true)));
        show("empty string", () -> tokens(new StringTokenizer("")));
        show("empty delimiters", () -> tokens(new StringTokenizer("a b", "")));
        show("supplementary delimiter", () -> tokens(new StringTokenizer("a😀b😀c", "😀")));
        show("supplementary returned", () -> tokens(new StringTokenizer("a😀b", "😀", true)));
        show("lone surrogate delimiter", () -> tokens(new StringTokenizer("a😀b\uD83Dc", "\uD83D")));
        show("supplementary token", () -> tokens(new StringTokenizer("x 😀 y")));
        show("delimiter change", () -> {
            StringTokenizer t = new StringTokenizer("a,b c,d e");
            return t.nextToken() + "|" + t.nextToken(",") + "|" + t.nextToken(" ") + "|" + t.countTokens() + "|" + t.nextToken() + "|" + t.hasMoreTokens();
        });
        show("delimiter change returned", () -> {
            StringTokenizer t = new StringTokenizer("a,b c", " ", true);
            return t.nextToken(",") + "|" + t.nextToken() + "|" + t.nextToken(" ") + "|" + t.nextToken();
        });
        show("next past end", () -> {
            StringTokenizer t = new StringTokenizer("a");
            t.nextToken();
            return t.nextToken();
        });
        show("next element past end", () -> new StringTokenizer("  ").nextElement());
        show("enumeration", () -> {
            StringTokenizer t = new StringTokenizer("x y");
            Object first = t.nextElement();
            return first.getClass().getName() + " " + first + " " + t.nextElement();
        });
        show("null string", () -> new StringTokenizer(null));
        show("null delimiters construct", () -> new StringTokenizer("a b", null) != null);
        show("null delimiters next", () -> new StringTokenizer("a b", null).nextToken());
        show("null delimiters has", () -> new StringTokenizer("a b", null).hasMoreTokens());
        show("null delimiters count", () -> new StringTokenizer("a b", null).countTokens());
        show("null delimiters on change", () -> new StringTokenizer("a b").nextToken(null));

        show("joiner", () -> new StringJoiner(", ").add("a").add("b").add("c"));
        show("joiner affixes", () -> new StringJoiner("-", "<", ">").add("x").add("").add("y"));
        show("joiner empty", () -> {
            StringJoiner j = new StringJoiner(",", "[", "]");
            return j + " " + j.length();
        });
        show("joiner empty value", () -> {
            StringJoiner j = new StringJoiner(",", "[", "]").setEmptyValue("EMPTY");
            String before = j + " " + j.length();
            j.add("q");
            return before + " / " + j + " " + j.length();
        });
        show("joiner empty value after add", () -> {
            StringJoiner j = new StringJoiner(",").add("a").setEmptyValue("E");
            return j + " " + j.length();
        });
        show("joiner empty string element", () -> {
            StringJoiner j = new StringJoiner(",").setEmptyValue("E").add("");
            return "[" + j + "] " + j.length();
        });
        show("joiner add null", () -> new StringJoiner("/").add(null).add("b"));
        show("joiner add builder", () -> {
            StringBuilder sb = new StringBuilder("one");
            StringJoiner j = new StringJoiner(" ").add(sb);
            sb.append("-changed");
            return j.add(sb);
        });
        show("joiner length", () -> new StringJoiner("::", "{", "}").add("ab").add("c").length());
        show("joiner merge", () -> {
            StringJoiner a = new StringJoiner(", ", "[", "]").add("a").add("b");
            StringJoiner b = new StringJoiner("-", "(", ")").add("x").add("y");
            return a.merge(b) + " " + a.length() + " " + b;
        });
        show("joiner merge empty", () -> {
            StringJoiner a = new StringJoiner(",").setEmptyValue("none");
            return a.merge(new StringJoiner("-").setEmptyValue("other")) + " " + a.length();
        });
        show("joiner merge into empty", () -> new StringJoiner(",", "<", ">").merge(new StringJoiner("-").add("p").add("q")));
        show("joiner merge self", () -> {
            StringJoiner a = new StringJoiner(",").add("a").add("b");
            return a.merge(a);
        });
        show("joiner toString twice", () -> {
            StringJoiner j = new StringJoiner(",").add("a");
            String first = j.toString();
            j.add("b");
            return first + " " + j;
        });
        show("joiner null delimiter", () -> new StringJoiner(null));
        show("joiner null prefix", () -> new StringJoiner(",", null, "]"));
        show("joiner null suffix", () -> new StringJoiner(",", "[", null));
        show("joiner all null", () -> new StringJoiner(null, null, null));
        show("joiner null delimiter and suffix", () -> new StringJoiner(null, "", null));
        show("joiner null empty value", () -> new StringJoiner(",").setEmptyValue(null));
        show("joiner merge null", () -> new StringJoiner(",").merge(null));
        show("joiner many", () -> {
            StringJoiner j = new StringJoiner("");
            for (int i = 0; i < 300; i++) {
                j.add(Integer.toString(i % 10));
            }
            return j.length() + " " + j.toString().substring(0, 25) + " " + j.toString().hashCode();
        });
        joinerArguments();
        emptyValues();
        show("String.join", () -> String.join("|", List.of("a", "b")) + " " + String.join("|", "x"));

        show("event object", () -> {
            EventObject e = new EventObject("source-1");
            String s = e.toString();
            return e.getSource() + " " + s.substring(0, s.indexOf('[')) + " " + s.substring(s.indexOf('['));
        });
        show("event object null source", () -> new EventObject(null));
        show("event object subclass", () -> {
            class Ping extends EventObject {
                Ping(Object source) {
                    super(source);
                }
            }
            String s = new Ping(42).toString();
            return s.substring(s.indexOf('['));
        });
    }
}
