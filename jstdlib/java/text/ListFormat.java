package java.text;

import brolga.internal.LocaleSupport;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Lists in the root locale, English and US English. The patterns are those the JVM gives for them
 * (fixture ListFormats), and another locale is refused.
 *
 * <p>Formatting substitutes the elements by {@code MessageFormat}'s rules, as probed. Parsing answers
 * with the one list whose elements hold no delimiter that formats as all the text
 * (fixtures ListParseCategories and ListParseWhole). Other text is read as fixtures ListParsing and ListParseEdges show,
 * where the delimiters allow that; else it is a {@code ParseException}.
 */
@SuppressWarnings("serial") // not serializable here, like the other formats
public final class ListFormat extends Format {
    public enum Type {
        STANDARD, OR, UNIT
    }

    public enum Style {
        FULL, SHORT, NARROW
    }

    private static final String COMMA = "{0}, {1}";

    /** Characters a delimiter may not have where parsing is supported. */
    private static final String SPECIAL = "\\^$.|?*+()[]{}'";

    private final Locale locale;
    /** Start, middle, end, two and three, with the empty ones filled in. */
    private final String[] patterns;

    private ListFormat(Locale locale, String[] patterns) {
        this.locale = locale;
        this.patterns = patterns;
    }

    public static ListFormat getInstance() {
        return getInstance(Locale.getDefault(Locale.Category.FORMAT), Type.STANDARD, Style.FULL);
    }

    public static ListFormat getInstance(Locale locale, Type type, Style style) {
        Objects.requireNonNull(locale);
        Objects.requireNonNull(type);
        Objects.requireNonNull(style);
        if (!LocaleSupport.hasFormattingData(locale)) {
            throw LocaleSupport.missing("list formatting data for locale " + locale, locale);
        }
        // A script English is not written in selects the root data.
        boolean english = locale.getLanguage().equals("en") && !LocaleSupport.hasUnmatchedDateScript(locale);
        String start = COMMA;
        String end = COMMA;
        String two = COMMA;
        if (type == Type.OR) {
            end = "{0}, or {1}";
            two = "{0} or {1}";
        } else if (english && type == Type.STANDARD && style != Style.NARROW) {
            end = style == Style.FULL ? "{0}, and {1}" : "{0}, & {1}";
            two = style == Style.FULL ? "{0} and {1}" : "{0} & {1}";
        } else if (english && type == Type.UNIT && style == Style.NARROW) {
            start = "{0} {1}";
            end = start;
            two = start;
        }
        return new ListFormat(locale, filled(new String[] {start, start, end, two, ""}));
    }

    public static ListFormat getInstance(String[] patterns) {
        Objects.requireNonNull(patterns);
        if (patterns.length != 5) {
            throw new IllegalArgumentException("Pattern array length should be 5");
        }
        String[] copy = patterns.clone();
        for (String pattern : copy) {
            if (pattern == null) {
                throw new IllegalArgumentException("patterns array contains one or more null elements");
            }
        }
        check(copy[0].endsWith("{1}") && after(copy[0], "{0}", "{1}"), "start pattern is incorrect: ", copy[0]);
        check(copy[1].startsWith("{0}") && copy[1].endsWith("{1}"), "middle pattern is incorrect: ", copy[1]);
        check(copy[2].startsWith("{0}") && after(copy[2], "{0}", "{1}"), "end pattern is incorrect: ", copy[2]);
        check(copy[3].isEmpty() || after(copy[3], "{0}", "{1}"), "pattern for two is incorrect: ", copy[3]);
        int one = copy[4].isEmpty() ? 0 : copy[4].indexOf("{0}");
        check(copy[4].isEmpty() || one >= 0 && after(copy[4].substring(one + 3), "{1}", "{2}"),
                "pattern for three is incorrect: ", copy[4]);
        // The documentation's grammar has {0}, {1} and {2} as the only placeholders (fixtures
        // ListElements and ListGrammar).
        String[] names = {"start pattern", "middle pattern", "end pattern", "pattern for two", "pattern for three"};
        for (int i = 0; i < 5; i++) {
            check(bare(copy[i], i == 4 ? 3 : 2) && (i != 0 && i != 2 || counted(copy[i])),
                    names[i] + " is incorrect: ", copy[i]);
        }
        // A quote in one pattern can unquote text of the next, once they are joined (ListGrammar). The
        // lists of four and five elements show both ways the middle pattern's quotes can fall.
        String[] all = filled(copy.clone());
        unhidden(copy, names);
        for (String joined : new String[] {all[3], all[4], joined(all, 4), joined(all, 5)}) {
            check(bare(joined, Integer.MAX_VALUE / 10), "list patterns are incorrect together: ", joined);
        }
        return new ListFormat(Locale.ROOT, all);
    }

    /**
     * Refuses a placeholder that its own pattern hides in quotes and the joined pattern shows, if the
     * pattern may not hold it (ListGrammar). Walks the pieces each list is joined from, in order.
     */
    private static void unhidden(String[] given, String[] names) {
        String end = given[2];
        int last = end.indexOf("{1}", 3);
        String between = given[1].substring(3, given[1].length() - 3);
        String inside = end.substring(3, last);
        String tail = end.substring(last + 3);
        // Four and five elements have the middle pattern's text once and twice, so its quotes fall
        // both ways (fixture ListGrammar).
        pieces(given, names, new int[] {0, 1, 2, 2}, given[0], between, inside, tail);
        pieces(given, names, new int[] {0, 1, 1, 2, 2}, given[0], between, between, inside, tail);
        if (given[3].isEmpty()) {
            pieces(given, names, new int[] {0, 2}, given[0].substring(0, given[0].indexOf("{0}")), end);
        }
        if (given[4].isEmpty()) {
            pieces(given, names, new int[] {0, 2, 2}, given[0], inside, tail);
        }
    }

    private static void pieces(String[] given, String[] names, int[] from, String... pieces) {
        boolean quoted = false;
        for (int i = 0; i < pieces.length; i++) {
            if (quoted) {
                check(bare("'" + pieces[i], 2), names[from[i]] + " is incorrect: ", given[from[i]]);
            }
            for (int c = 0; c < pieces[i].length(); c++) {
                quoted ^= pieces[i].charAt(c) == '\'';
            }
        }
    }

    /** A line terminator in any pattern is refused too, by probe (fixture ListFormats). */
    private static void check(boolean holds, String message, String pattern) {
        if (!holds || pattern.indexOf('\n') >= 0 || pattern.indexOf('\r') >= 0 || pattern.indexOf('\u0085') >= 0
                || pattern.indexOf('\u2028') >= 0 || pattern.indexOf('\u2029') >= 0) {
            throw new IllegalArgumentException(message + pattern);
        }
    }

    /** Whether each braced element outside quotes is a number below {@code places} and nothing else. */
    private static boolean bare(String pattern, int places) {
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == '{' && !quoted) {
                int depth = 0;
                int close = i;
                while (close < pattern.length()) {
                    char at = pattern.charAt(close);
                    if (at == '{') {
                        depth++;
                    } else if (at == '}' && --depth == 0) {
                        break;
                    }
                    close++;
                }
                // A brace that nothing closes is left to formatting, as the JVM leaves it (ListGrammar).
                if (close < pattern.length()) {
                    int number = 0;
                    int end = i + 1;
                    while (end < close && pattern.charAt(end) >= '0' && pattern.charAt(end) <= '9' && number < places) {
                        number = number * 10 + pattern.charAt(end++) - '0';
                    }
                    if (end != close || end == i + 1 || number >= places || pattern.charAt(i + 1) == '0' && end > i + 2) {
                        return false;
                    }
                    i = close;
                }
            }
        }
        return true;
    }

    /**
     * Whether every brace that opens, quoted or not, begins a count such as {@code {1}} or {@code {1,2}}:
     * the JVM's getInstance takes no other in the start and end patterns (fixture ListGrammar).
     */
    private static boolean counted(String pattern) {
        for (int i = pattern.indexOf('{'); i >= 0; i = pattern.indexOf('{', i + 1)) {
            int at = digits(pattern, i + 1);
            if (at == i + 1) {
                return false;
            }
            if (pattern.startsWith(",", at)) {
                at = digits(pattern, at + 1);
            }
            if (!pattern.startsWith("}", at)) {
                return false;
            }
        }
        return true;
    }

    private static int digits(String text, int at) {
        while (at < text.length() && text.charAt(at) >= '0' && text.charAt(at) <= '9') {
            at++;
        }
        return at;
    }

    /** Whether {@code second} appears somewhere after the first {@code first}. */
    private static boolean after(String pattern, String first, String second) {
        int at = pattern.indexOf(first);
        return at >= 0 && pattern.indexOf(second, at + first.length()) >= 0;
    }

    private static String[] filled(String[] patterns) {
        String end = patterns[2];
        if (patterns[3].isEmpty()) {
            patterns[3] = patterns[0].substring(0, patterns[0].indexOf("{0}")) + end;
        }
        if (patterns[4].isEmpty()) {
            int one = end.indexOf("{1}", 3);
            patterns[4] = patterns[0] + end.substring(3, one) + "{2}" + end.substring(one + 3);
        }
        return patterns;
    }

    public static Locale[] getAvailableLocales() {
        return Locale.getAvailableLocales();
    }

    public Locale getLocale() {
        return locale;
    }

    public String[] getPatterns() {
        return patterns.clone();
    }

    public String format(List<String> input) {
        Objects.requireNonNull(input);
        // One copy: a list may change between two calls (ListChanging).
        Object[] elements = input.toArray();
        return message(elements).format(elements, new StringBuffer(), new FieldPosition(0)).toString();
    }

    @Override
    public StringBuffer format(Object object, StringBuffer toAppendTo, FieldPosition position) {
        Objects.requireNonNull(object);
        Objects.requireNonNull(toAppendTo);
        Object[] input = elements(object, "The object to format should be a List<Object> or an Object[]");
        return toAppendTo.append(message(input).format(input, new StringBuffer(), new FieldPosition(0)));
    }

    @Override
    public AttributedCharacterIterator formatToCharacterIterator(Object object) {
        Objects.requireNonNull(object);
        Object[] input = elements(object, "The arguments should be a List<Object> or an Object[]");
        return message(input).formatToCharacterIterator(input);
    }

    private static Object[] elements(Object object, String message) {
        if (object instanceof List<?> list) {
            return list.toArray();
        }
        if (object instanceof Object[] array) {
            return array;
        }
        throw new IllegalArgumentException(message);
    }

    /** The start, middle and end patterns as one, for four elements or more. */
    private static String joined(String[] patterns, int size) {
        String middle = patterns[1];
        String between = middle.substring(3, middle.length() - 3);
        String end = patterns[2];
        int last = end.indexOf("{1}", 3);
        StringBuilder all = new StringBuilder(patterns[0]);
        for (int i = 2; i < size - 1; i++) {
            all.append(between).append('{').append(i).append('}');
        }
        all.append(end, 3, last).append('{').append(size - 1).append('}').append(end.substring(last + 3));
        return all.toString();
    }

    /** The message pattern that shows this many elements. */
    private MessageFormat message(Object[] input) {
        int size = input.length;
        String pattern;
        if (size == 0) {
            throw new IllegalArgumentException("There should at least be one input string");
        } else if (size == 1) {
            pattern = "{0}";
        } else if (size == 2) {
            pattern = patterns[3];
        } else if (size == 3) {
            pattern = patterns[4];
        } else {
            pattern = joined(patterns, size);
        }
        return new MessageFormat(pattern, locale, (Void) null);
    }

    public List<String> parse(String source) throws ParseException {
        Objects.requireNonNull(source);
        try {
            return read(source, new ParsePosition(0));
        } catch (Unclear e) {
            throw new ParseException(e.getMessage(), 0);
        }
    }

    @Override
    public Object parseObject(String source, ParsePosition position) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(position);
        try {
            List<String> read = read(source, position);
            position.setErrorIndex(-1);
            return read;
        } catch (Unclear e) {
            position.setErrorIndex(position.getIndex());
            return null;
        }
    }

    /** A text with no reading that is safe to give. */
    @SuppressWarnings("serial")
    private static final class Unclear extends RuntimeException {
        Unclear(String what) {
            super("ListFormat cannot tell how to read " + what);
        }
    }

    /** A pattern's literal text: what precedes it, each delimiter, and what follows. */
    private static String[] literals(String pattern, int places) {
        String[] parts = new String[places + 1];
        int from = 0;
        for (int i = 0; i < places; i++) {
            int at = pattern.indexOf("{" + i + "}", from);
            parts[i] = pattern.substring(from, at);
            from = at + 3;
        }
        parts[places] = pattern.substring(from);
        return parts;
    }

    /**
     * Reads at the position: the one list {@link Elements} finds, which writes all the rest of the
     * text, or else the start-to-end form, then two, then three, then the rest as one element. These
     * may leave text after a closing text unread, as the JVM does (ListParsing).
     */
    private List<String> read(String source, ParsePosition position) {
        int from = position.getIndex();
        if (from < 0 || from > source.length()) {
            throw new IndexOutOfBoundsException("Illegal start index");
        }
        String[][] parts = new String[5][];
        for (int i = 0; i < 5; i++) {
            parts[i] = literals(patterns[i], i == 4 ? 3 : 2);
            for (int k = 0; k < parts[i].length; k++) {
                String literal = parts[i][k];
                for (int c = 0; c < literal.length(); c++) {
                    if (SPECIAL.indexOf(literal.charAt(c)) >= 0) {
                        throw unsupported("patterns with '" + literal.charAt(c) + "'");
                    }
                }
            }
        }
        Elements elements = new Elements(source, from, parts);
        if (elements.count > 1) {
            throw new Unclear("text that two lists format as");
        }
        // format writes no list of more than 10,000 elements, so such a list is not one it wrote.
        if (elements.count == 1 && elements.found.size() <= 10_000) {
            position.setIndex(source.length());
            return elements.found;
        }
        // Grids of texts compared with the JVM agree with the order below for these patterns only.
        boolean library = library();
        if (!library && !separate(parts)) {
            if (elements.count == 1) {
                limited(elements.found);
            }
            throw new Unclear("text with a delimiter inside an element, for these patterns");
        }
        List<String> read = library ? readLocale(source, from, parts, position) : readMany(source, from, parts, position);
        if (read == null) {
            read = readFixed(source, from, parts[3], position);
        }
        if (read == null) {
            read = readFixed(source, from, parts[4], position);
        }
        if (read == null) {
            read = new ArrayList<>();
            read.add(source.substring(from));
            position.setIndex(source.length());
        }
        if (!library && readsOn(source, position.getIndex(), parts)) {
            position.setIndex(from);
            throw new Unclear("text that goes on with delimiters after the text that ends a list");
        }
        return read;
    }

    /** Whether the JVM may read past {@code stop}: the end pattern's text comes again, with a delimiter. */
    private static boolean readsOn(String source, int stop, String[][] parts) {
        String closing = parts[2][2];
        if (closing.isEmpty() || source.indexOf(closing, stop) < 0) {
            return false;
        }
        int past = stop - closing.length();
        return source.indexOf(parts[0][1], past) >= 0 || source.indexOf(parts[1][1], past) >= 0
                || source.indexOf(parts[2][1], past) >= 0;
    }

    /** Whether these are the patterns of a locale's list. */
    private boolean library() {
        for (Type type : Type.values()) {
            for (Style style : Style.values()) {
                if (Arrays.equals(patterns, getInstance(Locale.US, type, style).patterns)
                        || Arrays.equals(patterns, getInstance(Locale.ROOT, type, style).patterns)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether no delimiter is empty, holds another, or ends as another begins; no text before or after a
     * list is a delimiter; and with text after one, the end delimiter is neither the start nor the middle one.
     */
    private static boolean separate(String[][] parts) {
        List<String> all = new ArrayList<>();
        List<String> after = new ArrayList<>();
        for (String[] pattern : parts) {
            for (int k = 0; k < pattern.length; k++) {
                if (pattern[k].isEmpty() && k > 0 && k < pattern.length - 1) {
                    return false;
                }
                if (!pattern[k].isEmpty()) {
                    all.add(pattern[k]);
                    if (k == pattern.length - 1) {
                        after.add(pattern[k]);
                    }
                }
            }
        }
        if (!after.isEmpty() && (parts[0][1].equals(parts[2][1]) || parts[1][1].equals(parts[2][1]))) {
            return false;
        }
        for (String[] pattern : parts) {
            for (int k = 1; k < pattern.length - 1; k++) {
                if (after.contains(pattern[k]) || pattern[k].equals(parts[0][0]) || pattern[k].equals(parts[3][0])
                        || pattern[k].equals(parts[4][0])) {
                    return false;
                }
            }
        }
        for (String one : all) {
            for (String other : all) {
                if (!one.equals(other) && one.contains(other)) {
                    return false;
                }
                for (int i = 1; i < one.length(); i++) {
                    if (other.startsWith(one.substring(i))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static UnsupportedOperationException unsupported(String what) {
        return new UnsupportedOperationException("ListFormat cannot parse " + what
                + " in this build, because the reading the JDK takes is not known");
    }

    /**
     * The lists that write all the text: elements, empty ones included, that hold no literal of any
     * pattern. They are counted from sums taken from the right, so the time grows with the text's
     * length, also where a delimiter is empty (ListParseSeparators).
     */
    private static final class Elements {
        private final String source;
        private final String[][] parts;
        /** At each index, the end of the first literal to finish from there on: an element stops short. */
        private final int[] limit;

        /** 0, 1, or 2 for more than one. */
        int count;
        List<String> found;

        Elements(String source, int from, String[][] parts) {
            this.source = source;
            this.parts = parts;
            int length = source.length();
            limit = new int[length + 1];
            limit[length] = length + 1;
            for (int i = length - 1; i >= from; i--) {
                limit[i] = limit[i + 1];
                for (String[] pattern : parts) {
                    for (String literal : pattern) {
                        if (!literal.isEmpty() && source.startsWith(literal, i)) {
                            limit[i] = Math.min(limit[i], i + literal.length());
                        }
                    }
                }
            }
            if (limit[from] > length) {
                add(source.substring(from));
            }
            two(from, parts[3]);
            three(from, parts[4]);
            many(from);
        }

        private void add(String... elements) {
            if (++count == 1) {
                found = new ArrayList<>(Arrays.asList(elements));
            }
        }

        /** Whether a last element can start at {@code at} and end where the closing text does. */
        private boolean closes(int at, String after) {
            int end = source.length() - after.length();
            return at <= end && end < limit[at] && source.endsWith(after);
        }

        private String last(int at, String after) {
            return source.substring(at, source.length() - after.length());
        }

        private void two(int from, String[] pattern) {
            if (!source.startsWith(pattern[0], from)) {
                return;
            }
            int at = from + pattern[0].length();
            String between = pattern[1];
            for (int k = at; k < limit[at] && count < 2; k++) {
                if (source.startsWith(between, k) && closes(k + between.length(), pattern[2])) {
                    add(source.substring(at, k), last(k + between.length(), pattern[2]));
                }
            }
        }

        private void three(int from, String[] pattern) {
            if (!source.startsWith(pattern[0], from)) {
                return;
            }
            int at = from + pattern[0].length();
            String second = pattern[2];
            // ends[i] counts the places from i on where the second delimiter leaves a last element.
            int[] ends = new int[source.length() + 2];
            for (int k = source.length(); k >= at; k--) {
                boolean here = source.startsWith(second, k) && closes(k + second.length(), pattern[3]);
                ends[k] = ends[k + 1] + (here ? 1 : 0);
            }
            for (int k = at; k < limit[at] && count < 2; k++) {
                if (!source.startsWith(pattern[1], k)) {
                    continue;
                }
                int middle = k + pattern[1].length();
                int ways = ends[middle] - ends[limit[middle]];
                if (ways == 1) {
                    int m = first(ends, middle);
                    add(source.substring(at, k), source.substring(middle, m), last(m + second.length(), pattern[3]));
                } else if (ways > 1) {
                    count = 2;
                }
            }
        }

        /** The first index from {@code at} on that {@code sums} counts. */
        private static int first(int[] sums, int at) {
            while (sums[at] == sums[at + 1]) {
                at++;
            }
            return at;
        }

        /** Whether the end delimiter is at {@code at} and leaves a last element. */
        private boolean ending(int at) {
            String end = parts[2][1];
            return source.startsWith(end, at) && closes(at + end.length(), parts[2][2]);
        }

        /** Counts the lists written with the start, middle and end patterns. */
        private void many(int from) {
            if (!source.startsWith(parts[0][0], from)) {
                return;
            }
            String start = parts[0][1];
            String middle = parts[1][1];
            int at = from + parts[0][0].length();
            int length = source.length();
            // rest[i]: the ways, up to 2, to go on with an element that starts at i after a middle
            // delimiter. An empty middle delimiter gives no way or endlessly many.
            int[] rest = new int[length + 1];
            int[] sums = new int[length + 2];
            for (int i = length; i >= at; i--) {
                int ends = ending(i) ? 1 : 0;
                if (middle.isEmpty()) {
                    rest[i] = ends + sums[i + 1] - sums[limit[i]] > 0 ? 2 : 0;
                    sums[i] = sums[i + 1] + ends + rest[i];
                } else {
                    int on = source.startsWith(middle, i) ? rest[i + middle.length()] : 0;
                    sums[i] = sums[i + 1] + ends + on;
                    rest[i] = Math.min(2, sums[i] - sums[limit[i]]);
                }
            }
            // thirds[i] adds up the ways that open with a middle delimiter at i or later.
            int[] thirds = new int[length + 2];
            for (int i = length; i >= at; i--) {
                thirds[i] = thirds[i + 1] + (source.startsWith(middle, i) ? rest[i + middle.length()] : 0);
            }
            for (int k = at; k < limit[at] && count < 2; k++) {
                if (!source.startsWith(start, k)) {
                    continue;
                }
                int second = k + start.length();
                // Four or more, as format writes them: a middle delimiter follows the second element.
                int ways = thirds[second] - thirds[limit[second]];
                if (ways == 1) {
                    int m = first(thirds, second);
                    List<String> items = new ArrayList<>();
                    items.add(source.substring(at, k));
                    items.add(source.substring(second, m));
                    follow(items, m + middle.length(), rest);
                } else if (ways > 1) {
                    count = 2;
                }
            }
        }

        /** Adds the only way to go on from {@code at}, where {@code rest} is 1. */
        private void follow(List<String> items, int at, int[] rest) {
            String middle = parts[1][1];
            String end = parts[2][1];
            while (true) {
                int m = at;
                while (!(ending(m) || source.startsWith(middle, m) && rest[m + middle.length()] > 0)) {
                    m++;
                }
                items.add(source.substring(at, m));
                if (ending(m)) {
                    items.add(last(m + end.length(), parts[2][2]));
                    add(items.toArray(new String[0]));
                    return;
                }
                at = m + middle.length();
            }
        }
    }

    /** The JVM gives no list of more than 10,000 elements (ListParseLimit). */
    private static void limited(List<String> read) {
        if (read.size() > 10_000) {
            throw new IllegalArgumentException("10000 exceeds the ArgumentIndex implementation limit");
        }
    }

    /**
     * Four or more elements by a locale's patterns, which have no text around a list. Each step is
     * what the JVM's readings in ListParseEdges show.
     */
    private static List<String> readLocale(String source, int from, String[][] parts, ParsePosition position) {
        String start = parts[0][1];
        String middle = parts[1][1];
        String end = parts[2][1];
        // The last end delimiter that leaves a last element.
        int close = source.lastIndexOf(end, source.length() - end.length() - 1);
        int first = source.indexOf(start, from);
        if (first == from) {
            // The first element is empty only where a middle delimiter comes before the end one.
            int at = source.indexOf(middle, from + start.length());
            if (at < 0 || at + middle.length() > close || source.startsWith(end, at)) {
                first = source.indexOf(start, from + 1);
            }
        }
        if (first < 0 || close < first + start.length()) {
            return null;
        }
        int next = first + start.length();
        List<String> read = new ArrayList<>();
        read.add(source.substring(from, first));
        // Middle delimiters just before the end one split nothing off.
        int text = close;
        while (text - middle.length() >= next && source.startsWith(middle, text - middle.length())) {
            text -= middle.length();
        }
        boolean nothing = text == next && close > next;
        for (int i = source.indexOf(middle, next); i >= 0 && i + middle.length() <= text;
                i = source.indexOf(middle, next)) {
            read.add(source.substring(next, i));
            next = i + middle.length();
        }
        if (!nothing) {
            read.add(source.substring(next, close));
        }
        read.add(source.substring(close + end.length()));
        return taken(read, source.length(), position);
    }

    /** A reading with an empty element is refused. */
    private static List<String> taken(List<String> read, int stop, ParsePosition position) {
        limited(read);
        if (read.contains("")) {
            throw new Unclear("text with an empty element");
        }
        position.setIndex(stop);
        return read;
    }

    private static List<String> readMany(String source, int from, String[][] parts, ParsePosition position) {
        String before = parts[0][0];
        String start = parts[0][1];
        String middle = parts[1][1];
        String end = parts[2][1];
        String after = parts[2][2];
        if (!source.startsWith(before, from)) {
            return null;
        }
        int at = from + before.length();
        if (source.startsWith(start, at)) {
            // With a middle and then an end delimiter after it, this form can match with an empty first
            // element; otherwise it cannot, and the delimiter may be the element's own (ListParseEdges).
            int m = source.indexOf(middle, at + start.length());
            if (m >= 0 && source.indexOf(end, m + middle.length()) >= 0) {
                throw new Unclear("text with an empty element");
            }
            return null;
        }
        int first = source.indexOf(start, at + 1);
        int last = first < 0 ? -1 : source.indexOf(end, first + start.length());
        if (last < 0) {
            return null;
        }
        int stop;
        if (after.isEmpty()) {
            stop = last + end.length() < source.length() ? source.length() : -1;
        } else {
            stop = source.indexOf(after, last + end.length());
        }
        if (stop < 0) {
            return null;
        }
        int next = first + start.length();
        boolean oneDelimiter = middle.equals(end);
        List<String> read = new ArrayList<>();
        read.add(source.substring(at, first));
        int close = oneDelimiter ? stop : source.indexOf(end, next);
        for (int i = source.indexOf(middle, next); i >= 0 && i + middle.length() <= close;
                i = source.indexOf(middle, next)) {
            read.add(source.substring(next, i));
            next = i + middle.length();
        }
        read.add(source.substring(next, close));
        if (!oneDelimiter) {
            String tail = source.substring(close + end.length(), stop);
            if (tail.contains(middle)) {
                throw new Unclear("text with a middle delimiter after the end delimiter");
            }
            read.add(tail);
        }
        return taken(read, stop + after.length(), position);
    }

    private static List<String> readFixed(String source, int from, String[] parts, ParsePosition position) {
        if (!source.startsWith(parts[0], from)) {
            return null;
        }
        int at = from + parts[0].length();
        List<String> read = new ArrayList<>();
        for (int i = 1; i < parts.length - 1; i++) {
            int found = source.indexOf(parts[i], at);
            if (found < 0) {
                return null;
            }
            read.add(source.substring(at, found));
            at = found + parts[i].length();
        }
        String after = parts[parts.length - 1];
        int stop = after.isEmpty() ? source.length() : source.indexOf(after, at);
        if (stop < 0) {
            return null;
        }
        read.add(source.substring(at, stop));
        return taken(read, stop + after.length(), position);
    }

    /** The type and style {@code MessageFormat.toPattern} writes for a full list of the locale. */
    @Override
    String messageElement(StringBuffer buffer, Locale locale) {
        if (LocaleSupport.hasFormattingData(locale)) {
            String[] written = {",list", ",list,or", ",list,unit"};
            for (Type type : Type.values()) {
                if (equals(getInstance(locale, type, Style.FULL))) {
                    buffer.append(written[type.ordinal()]);
                    break;
                }
            }
        }
        return null;
    }

    @Override
    public boolean equals(Object object) {
        return this == object || object instanceof ListFormat other && locale.equals(other.locale)
                && Arrays.equals(patterns, other.patterns);
    }

    @Override
    public int hashCode() {
        return 31 * locale.hashCode() + Arrays.hashCode(patterns);
    }

    @Override
    public String toString() {
        String name;
        try {
            name = locale.getDisplayName();
        } catch (UnsupportedOperationException e) {
            name = locale.toString();
        }
        return "ListFormat [locale: \"" + name + "\", start: \"" + patterns[0] + "\", middle: \"" + patterns[1]
                + "\", end: \"" + patterns[2] + "\", two: \"" + patterns[3] + "\", three: \"" + patterns[4] + "\"]\n";
    }
}
