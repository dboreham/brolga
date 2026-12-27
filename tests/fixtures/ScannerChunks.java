import java.io.Reader;
import java.util.Scanner;
import java.util.function.Function;

/**
 * Input that arrives in pieces. Each line shows what a call answered and how many pieces had been
 * read by then.
 */
public class ScannerChunks {
    /** Gives one piece to each read. */
    static final class Pieces extends Reader {
        private final String[] pieces;
        int reads;

        Pieces(String[] pieces) {
            this.pieces = pieces;
        }

        @Override
        public int read(char[] buffer, int offset, int length) {
            if (reads >= pieces.length) {
                reads = pieces.length + 1;
                return -1;
            }
            String piece = pieces[reads++];
            piece.getChars(0, piece.length(), buffer, offset);
            return piece.length();
        }

        @Override
        public void close() {}
    }

    static final Function<Scanner, Object> HAS_NEXT = Scanner::hasNext;
    static final Function<Scanner, Object> NEXT = Scanner::next;
    static final Function<Scanner, Object> NEXT_LINE = Scanner::nextLine;

    static String visible(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c < ' ' || c > '~') {
                b.append('<').append(Integer.toHexString(c)).append('>');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    @SafeVarargs
    static void run(String delimiter, String input, Function<Scanner, Object>... calls) {
        Pieces source = new Pieces(input.split("\\|", -1));
        Scanner s = new Scanner(source);
        if (delimiter != null) {
            s.useDelimiter(delimiter);
        }
        StringBuilder b = new StringBuilder(delimiter + " " + visible(input) + ":");
        for (Function<Scanner, Object> call : calls) {
            String result;
            try {
                result = "[" + visible(String.valueOf(call.apply(s))) + "]";
            } catch (RuntimeException e) {
                result = e.getClass().getSimpleName();
            }
            b.append(' ').append(result).append('@').append(source.reads);
        }
        System.out.println(b);
    }

    public static void main(String[] args) {
        // hasNext answers once a token has begun.
        for (String delimiter : new String[] {null, " ", " +", ",", ",+", "\\s*,\\s*", "--", "x*", "a(?=b)", ";|abcd"}) {
            String separator = delimiter == null || delimiter.startsWith(" ") ? " " : delimiter.equals("--") ? "-|-" : ",";
            run(delimiter, "h|e|l|l|o|" + separator + "|y|o", HAS_NEXT, NEXT, HAS_NEXT, NEXT, HAS_NEXT);
            run(delimiter, separator + "|" + separator + "|h|i", HAS_NEXT, NEXT, NEXT);
        }
        // A delimiter that a search has passed is not matched again, and hasNext passes one more
        // with each read.
        for (String delimiter : new String[] {",", ".", "..", "(?m)^.", "(?s).{3}"}) {
            run(delimiter, ",|,|abc", NEXT, NEXT, NEXT);
            run(delimiter, "a|b|c", HAS_NEXT, NEXT, NEXT);
            run(delimiter, "a|b|c", NEXT, NEXT, NEXT);
            run(delimiter, ",|,", HAS_NEXT, NEXT);
            run(delimiter, "ab|cd", HAS_NEXT, NEXT, HAS_NEXT);
        }
        // Where no delimiter matches yet, the text belongs to a token, though one could still
        // form there. A match that more input could change is waited for. So some of these give
        // other tokens than the same text in one piece does.
        for (String delimiter : new String[] {"abc|b", "b|abc", "ab+", "ab|a", "a+b"}) {
            run(delimiter, "a|b|c|1|a|b|c", NEXT, NEXT, NEXT, NEXT);
            run(delimiter, "abc1abc", NEXT, NEXT, NEXT);
            run(delimiter, "a|b|c|1|a|b|c", HAS_NEXT, NEXT, HAS_NEXT, NEXT, HAS_NEXT, NEXT);
            run(delimiter, "a|b|b|b|1|a|b", HAS_NEXT, NEXT, HAS_NEXT, NEXT);
            run(delimiter, "a|b", HAS_NEXT, NEXT);
        }
        for (String delimiter : new String[] {"\\s*,\\s*", "(?=x)", "x*", "z$|,", "(?m)$", "ab(?!c)"}) {
            run(delimiter, " | |,| |x|1|z| |,|x|\n|a|b|c|a|b", NEXT, NEXT, NEXT, NEXT, NEXT);
            run(delimiter, " | |,| |x|1|z| |,|x|\n|a|b|c|a|b", HAS_NEXT, NEXT, HAS_NEXT, NEXT, HAS_NEXT);
        }

        // A surrogate pair split between two reads.
        for (String delimiter : new String[] {null, ".", "(?m)^.", "(?s).{3}", ","}) {
            run(delimiter, "\ud83d|\ude00ab", NEXT, NEXT, NEXT);
            run(delimiter, "\ud83d|\ude00ab", HAS_NEXT, NEXT_LINE);
            run(delimiter, "a,\ud83d|\ude00", NEXT, NEXT, NEXT);
        }
        // A carriage return and line feed split between two reads.
        for (String delimiter : new String[] {null, "\\R", "\r\n"}) {
            run(delimiter, "a\r|\nb", NEXT_LINE, NEXT_LINE, NEXT_LINE);
            run(delimiter, "a\r|\nb", NEXT, NEXT, NEXT);
        }
        // A match result still reads the same after the buffer has moved on.
        Scanner s = new Scanner("first " + "x".repeat(3000) + " last");
        s.next();
        var match = s.match();
        s.next();
        System.out.println(match.group() + " " + s.next());
    }
}
