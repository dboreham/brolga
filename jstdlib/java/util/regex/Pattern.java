package java.util.regex;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Spliterator;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** A compiled regular expression with the syntax and semantics of the JDK's Pattern. */
public final class Pattern implements Serializable {
    private static final long serialVersionUID = 5073258162644648461L;

    public static final int UNIX_LINES = 0x01;
    public static final int CASE_INSENSITIVE = 0x02;
    public static final int COMMENTS = 0x04;
    public static final int MULTILINE = 0x08;
    public static final int LITERAL = 0x10;
    public static final int DOTALL = 0x20;
    public static final int UNICODE_CASE = 0x40;
    public static final int CANON_EQ = 0x80;
    public static final int UNICODE_CHARACTER_CLASS = 0x100;

    private static final int ALL_FLAGS = 0x1FF;

    private static final int KEPT = 64;

    /** The patterns that {@link #__jrtKept} holds, in sets of two with the newer one first. */
    private static Pattern[] kept;

    private final String pattern;
    private final int flags;
    final transient RegexCode code;
    private final transient HashMap<String, Integer> names;
    /** The names of every pattern without a named group. Nothing writes to it. */
    private static final HashMap<String, Integer> NO_NAMES = new HashMap<>();

    private Pattern(String pattern, int flags) {
        if ((flags & ~ALL_FLAGS) != 0) {
            throw new IllegalArgumentException("Unknown flag 0x" + Integer.toHexString(flags));
        }
        if ((flags & UNICODE_CHARACTER_CLASS) != 0) {
            flags |= UNICODE_CASE;
        }
        // Unknown flags are reported before a null pattern (fixture RegexFlags).
        this.pattern = Objects.requireNonNull(pattern);
        RegexParser parser = new RegexParser(pattern, flags);
        Rx tree = parser.parse();
        this.flags = parser.flags();
        HashMap<String, Integer> named = parser.names();
        this.names = named == null ? NO_NAMES : named;
        this.code = RegexCompiler.compile(tree, parser.groupCount(), parser.anchored(), parser.hasSurrogates(),
                parser.hasWideClasses());
    }

    public static Pattern compile(String regex) {
        return new Pattern(Objects.requireNonNull(regex), 0);
    }

    public static Pattern compile(String regex, int flags) {
        return new Pattern(regex, flags);
    }

    /**
     * The pattern without flags for a constant {@code regex}, for a caller that does not let it
     * escape. The same object may serve many calls. A constant is one string object, so the
     * lookup compares by identity.
     */
    public static Pattern __jrtKept(String regex) {
        // Two tasks in here at once can only compile twice or drop an entry: each returns its own
        // local, and a slot is null or a finished pattern.
        int hash = Objects.requireNonNull(regex).hashCode();
        Pattern[] table = kept;
        if (table == null) {
            // Made here and not in a class initializer, which an OutOfMemoryError would leave failed.
            kept = table = new Pattern[KEPT];
        }
        int set = (hash ^ (hash >>> 16)) & (KEPT - 2);
        Pattern newer = table[set];
        if (newer != null && newer.pattern == regex) {
            return newer;
        }
        Pattern older = table[set + 1];
        if (older != null && older.pattern == regex) {
            return older;
        }
        Pattern compiled = compile(regex);
        table[set + 1] = newer;
        table[set] = compiled;
        return compiled;
    }

    public String pattern() {
        return pattern;
    }

    @Override
    public String toString() {
        return pattern;
    }

    public Matcher matcher(CharSequence input) {
        return new Matcher(this, input);
    }

    public int flags() {
        return flags;
    }

    public Map<String, Integer> namedGroups() {
        return Collections.unmodifiableMap(names);
    }

    HashMap<String, Integer> names() {
        return names;
    }

    public static boolean matches(String regex, CharSequence input) {
        return compile(regex).matcher(input).matches();
    }

    /** {@link #matches} for a constant expression: the lifter renames such calls. */
    public static boolean __jrtMatches(String regex, CharSequence input) {
        return __jrtKept(regex).matcher(input).matches();
    }

    /** {@link #matches} for an expression that matches only {@code regex} itself. */
    public static boolean __jrtPlainMatches(String regex, CharSequence input) {
        Objects.requireNonNull(input);
        return regex.contentEquals(input);
    }

    public String[] split(CharSequence input, int limit) {
        return pieces(input, limit, false).toArray(new String[0]);
    }

    public String[] split(CharSequence input) {
        return split(input, 0);
    }

    public String[] splitWithDelimiters(CharSequence input, int limit) {
        return pieces(input, limit, true).toArray(new String[0]);
    }

    public Stream<String> splitAsStream(CharSequence input) {
        return Stream.__jrtFromIterator(() -> pieces(input, 0, false).iterator(),
                Spliterator.ORDERED | Spliterator.NONNULL);
    }

    /**
     * The text between matches, and with `delimiters` the matches themselves. A positive limit caps
     * the number of pieces; zero drops trailing empty strings. A zero-length match at the start of
     * the input does not produce an empty leading piece.
     */
    private List<String> pieces(CharSequence input, int limit, boolean delimiters) {
        Matcher matches = matcher(input);
        ArrayList<String> pieces = new ArrayList<>();
        int rest = 0;
        for (int cuts = 0; (limit <= 0 || cuts < limit - 1) && matches.find();) {
            int end = matches.end();
            if (end == 0) {
                continue;
            }
            int start = matches.start();
            pieces.add(input.subSequence(rest, start).toString());
            if (delimiters) {
                pieces.add(input.subSequence(start, end).toString());
            }
            rest = end;
            cuts++;
        }
        pieces.add(input.subSequence(rest, input.length()).toString());
        // Every cut moves rest past 0; without one the input stays whole, even when empty.
        if (limit == 0 && rest > 0) {
            int size = pieces.size();
            while (size > 0 && pieces.get(size - 1).isEmpty()) {
                pieces.remove(--size);
            }
        }
        return pieces;
    }

    public static String quote(String s) {
        // \E would end the quoted run: leave the run, match one \ and an E, and quote again.
        return "\\Q" + s.replace("\\E", "\\E\\\\E\\Q") + "\\E";
    }

    public Predicate<String> asPredicate() {
        return s -> matcher(s).find();
    }

    public Predicate<String> asMatchPredicate() {
        return s -> matcher(s).matches();
    }
}
