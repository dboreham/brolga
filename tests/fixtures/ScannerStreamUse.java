import java.io.Reader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Scanner;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.MatchResult;
import java.util.stream.Collectors;

/**
 * Streams over a scanner that are read in part, mixed with other calls on it. Each line names its
 * calls and shows what each one answered.
 */
public class ScannerStreamUse {
    /** Gives at most {@code size} characters to each read. */
    static final class Pieces extends Reader {
        private final String text;
        private final int size;
        private int at;

        Pieces(String text, int size) {
            this.text = text;
            this.size = size;
        }

        @Override
        public int read(char[] buffer, int offset, int length) {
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

    /** The streams a line has opened, in order. */
    static final List<Iterator<?>> open = new ArrayList<>();

    static Object call(Scanner s, String call) {
        int colon = call.indexOf(':');
        String name = colon < 0 ? call : call.substring(0, colon);
        String arg = colon < 0 ? "" : call.substring(colon + 1);
        return switch (name) {
            case "hasNext" -> s.hasNext();
            case "next" -> s.next();
            case "hasPattern" -> s.hasNext("\\w+");
            case "pattern" -> s.next("\\w+");
            case "hasLine" -> s.hasNextLine();
            case "line" -> s.nextLine();
            case "hasByte" -> s.hasNextByte();
            case "byte" -> s.nextByte();
            case "hasShort" -> s.hasNextShort();
            case "short" -> s.nextShort();
            case "hasInt" -> s.hasNextInt();
            case "int" -> s.nextInt();
            case "hasLong" -> s.hasNextLong();
            case "long" -> s.nextLong();
            case "hasBig" -> s.hasNextBigInteger();
            case "big" -> s.nextBigInteger();
            case "hasFloat" -> s.hasNextFloat();
            case "float" -> s.nextFloat();
            case "hasDouble" -> s.hasNextDouble();
            case "double" -> s.nextDouble();
            case "hasDecimal" -> s.hasNextBigDecimal();
            case "decimal" -> s.nextBigDecimal();
            case "hasBoolean" -> s.hasNextBoolean();
            case "boolean" -> s.nextBoolean();
            case "tokens" -> s.tokens().findFirst().orElse("-");
            case "allTokens" -> s.tokens().collect(Collectors.joining(",", "<", ">"));
            case "first" -> s.findAll(arg).findFirst().map(MatchResult::group).orElse("-");
            case "count" -> s.findAll(arg).count();
            case "limit" -> s.findAll(arg).limit(1).count();
            case "all" ->
                    s.findAll(arg).map(m -> m.group() + "@" + m.start()).collect(Collectors.toList());
            case "openTokens" -> open.add(s.tokens().iterator());
            case "openAll" -> open.add(s.findAll(arg).iterator());
            case "more" -> open.get(Integer.parseInt(arg)).hasNext();
            case "take" -> {
                Object element = open.get(Integer.parseInt(arg)).next();
                yield element instanceof MatchResult m ? m.group() : element;
            }
            case "delimiter" -> s.useDelimiter(arg) == s;
            case "reset" -> s.reset() == s;
            case "close" -> {
                s.close();
                yield "closed";
            }
            case "match" -> s.match().group();
            default -> throw new AssertionError(call);
        };
    }

    static String run(Scanner s, String call) {
        try {
            return shorten(String.valueOf(call(s, call)));
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String shorten(String s) {
        String t = s.replace("\n", "\\n");
        return t.length() > 30 ? t.length() + " chars" : t;
    }

    static void calls(String input, Scanner s, String calls) {
        open.clear();
        StringBuilder b = new StringBuilder(input + ":");
        for (String call : calls.split(" ")) {
            b.append(' ').append(call).append('=').append(run(s, call));
        }
        b.append(" | match=").append(run(s, "match"));
        try {
            b.append(" rest=").append(shorten(String.valueOf(s.findWithinHorizon("(?s).*", 0))));
        } catch (IllegalStateException e) {
            b.append(" closed");
        }
        System.out.println(shorten(input) + b.substring(input.length()).replace("\n", "\\n"));
    }

    /** The calls on the whole input at once, and on input that arrives in pieces. */
    static void everyWay(String input, String calls) {
        calls(input, new Scanner(input), calls);
        calls(input, new Scanner(new Pieces(input, 1)), calls);
        calls(input, new Scanner(new Pieces(input, 3)), calls);
    }

    /** One tryAdvance or more on a stream, with other calls around and inside them. */
    static void advance(String label, boolean tokens, BiConsumer<Scanner, Spliterator<Object>> body) {
        Scanner s = new Scanner("a b c d");
        @SuppressWarnings("unchecked")
        Spliterator<Object> it = (Spliterator<Object>) (Spliterator<?>)
                (tokens ? s.tokens() : s.findAll("[a-z]")).spliterator();
        String end = "returns";
        try {
            body.accept(s, it);
        } catch (RuntimeException e) {
            end = e.getClass().getSimpleName();
        }
        String left;
        try {
            left = String.valueOf(s.findWithinHorizon("(?s).*", 0));
        } catch (IllegalStateException e) {
            left = "closed";
        }
        System.out.println((tokens ? "tokens, " : "findAll, ") + label + ": " + end + " rest=" + left);
    }

    /** When a stream has begun, and when it notices another call. */
    static void beginnings() {
        Consumer<Object> nothing = element -> {};
        for (boolean tokens : new boolean[] {true, false}) {
            advance("call before the first element", tokens, (s, it) -> {
                s.next();
                it.tryAdvance(nothing);
            });
            advance("call in the action", tokens, (s, it) -> it.tryAdvance(t -> s.hasNext()));
            advance("close in the action", tokens, (s, it) -> it.tryAdvance(t -> s.close()));
            advance("call and close in the action", tokens, (s, it) -> it.tryAdvance(t -> {
                s.useRadix(16);
                s.close();
            }));
            advance("call after the last element", tokens, (s, it) -> {
                it.forEachRemaining(nothing);
                it.tryAdvance(nothing);
                s.useRadix(16);
                it.tryAdvance(nothing);
            });
            advance("null action", tokens, (s, it) -> it.tryAdvance(null));
            advance("action that throws", tokens, (s, it) -> {
                try {
                    it.tryAdvance(t -> {
                        throw new IllegalArgumentException();
                    });
                } catch (IllegalArgumentException e) {
                    it.tryAdvance(nothing);
                }
            });
        }
    }

    public static void main(String[] args) {
        beginnings();

        // A tokens() stream that takes a token drops what a hasNext kept.
        everyWay("NaN\n12", "hasDouble tokens double");
        everyWay("12 34\n56", "hasInt tokens int");
        everyWay("12 34\n56", "hasPattern tokens pattern");
        everyWay("12 34\n56", "hasLine tokens line");
        everyWay("7", "hasInt delimiter:(?s).* tokens int");
        everyWay("\n", "hasLine tokens delimiter:q line");

        // A findAll() stream keeps it, and the next call returns to the end of what was kept.
        everyWay("1e3a", "hasLine first:\\p{L}+ line");
        for (String kind : new String[] {"line", "pattern", "byte", "short", "int", "long", "big",
                "float", "double", "decimal"}) {
            String has = "has" + Character.toUpperCase(kind.charAt(0)) + kind.substring(1);
            everyWay("12 34\n56 x", has + " first:[a-z] " + kind);
            everyWay("12 34\n56 x", has + " count:\\d " + kind);
        }

        // Returning a kept number is no use of the scanner to a stream. A line or a pattern is.
        for (String kind : new String[] {"line", "pattern", "int", "big", "double", "decimal"}) {
            String has = "has" + Character.toUpperCase(kind.charAt(0)) + kind.substring(1);
            everyWay("1 2 3", has + " openAll:\\w take:0 " + kind + " more:0");
        }
        // Neither is what a findAll() stream takes.
        everyWay("a b c", "openTokens take:0 first:b take:0");
        everyWay("a b c", "openTokens take:0 count:q take:0");
        everyWay("a ", "openAll:a|\\s take:0 allTokens take:0");

        // After an empty match the position moves on, even when nothing more is found.
        everyWay("abcde", "all:(?=b)");
        everyWay("abcde", "all:^ all:.");
        everyWay("ab cd", "count:\\b next");
        everyWay("abcde", "limit:(?=b)");

        // Every findAll() stream searches for the pattern of the one that started last.
        everyWay("a1 b2 c3 d4", "openAll:\\d take:0 first:[a-z] take:0 take:0");
        everyWay("a1 b2 c3 d4", "openAll:\\d openAll:[a-z] take:1 take:0 take:1 take:0");
        everyWay("a1 b2 c3 d4", "openAll:\\d take:0 openAll:[a-z] take:0 take:0");

        // A tokens() stream is the loop of hasNext() and next().
        everyWay("ab", "delimiter:. allTokens");
        everyWay("abc", "delimiter:. allTokens");
        everyWay("x-7", "delimiter:x? allTokens");

        // A closed scanner still returns the line hasNextLine found.
        everyWay("1 2\n3", "hasLine close line line");
        for (String kind : new String[] {"byte", "short", "int", "long", "big", "float", "double",
                "decimal", "boolean", "next", "pattern", "hasNext", "hasInt", "reset"}) {
            everyWay("1 2\n3", "hasLine close " + kind + " line");
        }

        // What a stream throws after the scanner was used and closed.
        everyWay("a a a", "openTokens take:0 close more:0");
        everyWay("a a a", "openTokens take:0 hasNext close more:0");
        everyWay("a a a", "openAll:a take:0 hasNext close more:0");
        everyWay("a a a", "openTokens take:0 close hasNext more:0");
        everyWay("a a a", "openTokens take:0 close hasLine more:0");
        everyWay("a a a", "openTokens take:0 close line more:0");

        // The buffer drops what was kept when a stream reads more than it holds.
        for (int gap : new int[] {100, 3000}) {
            String filler = "a".repeat(gap) + "Z 8 9";
            for (int size : new int[] {7, 5000}) {
                calls("7 " + filler, new Scanner(new Pieces("7 " + filler, size)), "hasInt first:Z int");
                calls("7\n" + filler, new Scanner(new Pieces("7\n" + filler, size)), "hasLine first:Z line");
            }
        }
    }
}
