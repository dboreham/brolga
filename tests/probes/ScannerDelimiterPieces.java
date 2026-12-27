import java.io.Reader;
import java.util.Scanner;
import java.util.function.Function;

/** Delimited tokens of one text given in one piece and in small pieces, call by call. */
public class ScannerDelimiterPieces {
    static final class Pieces extends Reader {
        private final String text;
        private final int size;
        private int at;
        int reads;

        Pieces(String text, int size) {
            this.text = text;
            this.size = size;
        }

        @Override
        public int read(char[] buffer, int offset, int length) {
            reads++;
            if (at >= text.length()) {
                return -1;
            }
            int n = Math.min(Math.min(size, length), text.length() - at);
            text.getChars(at, at + n, buffer, offset);
            at += n;
            return n;
        }

        @Override
        public void close() {}
    }

    static String run(Pieces source, Scanner s, Function<Scanner, Object> call) {
        String result;
        try {
            result = String.valueOf(call.apply(s)).replace("\n", "\\n");
        } catch (RuntimeException e) {
            result = "!" + e.getClass().getSimpleName().charAt(0);
        }
        return result + "@" + source.reads;
    }

    static void walk(String pattern, String text, int size, String order) {
        Pieces source = new Pieces(text, size);
        Scanner s = new Scanner(source).useDelimiter(pattern);
        StringBuilder b = new StringBuilder(" " + size + " " + order + ":");
        for (int i = 0; i < 6; i++) {
            boolean more = true;
            for (char c : order.toCharArray()) {
                switch (c) {
                    case 'h' -> {
                        String r = run(source, s, Scanner::hasNext);
                        more = !r.startsWith("false");
                        b.append(" h=").append(r);
                    }
                    case 'i' -> b.append(" i=").append(run(source, s, Scanner::hasNextInt));
                    default -> {
                        String r = run(source, s, Scanner::next);
                        more &= !r.startsWith("!");
                        b.append(" [").append(r).append(']');
                    }
                }
            }
            if (!more) {
                break;
            }
        }
        System.out.println(b);
    }

    public static void main(String[] args) {
        String[][] cases = {
            {"ab+", "abbb1abbab2ab", "a1ab", "ab"},
            {"abc", "abc1abcabc2abc", "ab1abc", "abab"},
            {"a|abc", "abc1abc", "aaa"},
            {"abc|b", "abc1abc", "abd", "ab"},
            {"b|abc", "abcabc1", "xabc"},
            {"ab|a", "ab1aba2"},
            {"\\s*,\\s*", "  ,  1 , ,  2 ,  ", ", ,x"},
            {",+", ",,,1,,,2,,,", ",,"},
            {",", ",,1,,2,,", ",", ",,"},
            {"--", "----1---2--", "-1"},
            {"(?=x)", "xx1x2x", "x", "12"},
            {"x*", "xx1xx2xx", "12", "xx"},
            {"", "12", "a"},
            {"(?<=,)", ",1,2,"},
            {"a+b", "aaab1aaa2aab", "aaaa"},
            {"ab(?!c)", "abab1abc2ab", "ab"},
            {"abcd|b", "abcd1abce"},
            {";|;;;x", ";;;x1;;;y"},
            {"(abc)?", "abc1ab"},
            {"$", "12", ""},
            {"(?m)$", "1\n2\n"},
            {"\\b", "ab 12"},
            {"^a", "aa1a"},
            {"z$|,", "z1z,z"},
        };
        for (String[] c : cases) {
            for (int t = 1; t < c.length; t++) {
                System.out.println(c[0].replace("\n", "\\n") + " <" + c[t].replace("\n", "\\n") + ">");
                for (String order : new String[] {"n", "hn", "hin", "in"}) {
                    for (int size : new int[] {1, 2, 3, 100}) {
                        walk(c[0], c[t], size, order);
                    }
                }
            }
        }
        // A delimiter longer than the scanner can have buffered at once.
        for (String pattern : new String[] {",+", ","}) {
            for (int size : new int[] {100, 5000}) {
                Pieces source = new Pieces(",".repeat(3000) + "7" + ",".repeat(3000), size);
                Scanner s = new Scanner(source).useDelimiter(pattern);
                System.out.println("long " + pattern + " " + size + " " + run(source, s, Scanner::hasNext) + " "
                        + run(source, s, x -> x.next().length()) + " " + run(source, s, Scanner::hasNext));
            }
        }
    }
}
