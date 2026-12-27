package java.nio.file;

import brolga.internal.Normalization;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

final class UnixPathMatcher {
    private UnixPathMatcher() {
    }

    static PathMatcher of(String syntaxAndPattern) {
        int colon = syntaxAndPattern.indexOf(':');
        if (colon < 1) {
            throw new IllegalArgumentException();
        }
        String syntax = syntaxAndPattern.substring(0, colon);
        boolean glob = syntax.equalsIgnoreCase("glob");
        if (!glob && !syntax.equalsIgnoreCase("regex")) {
            throw new UnsupportedOperationException("Syntax '" + syntax + "' not recognized");
        }
        String body = syntaxAndPattern.substring(colon + 1);
        return glob ? composed(globRegex(body)) : matcher(Pattern.compile(body));
    }

    /** A matcher that compares the chars as they are. */
    private static PathMatcher matcher(Pattern pattern) {
        return path -> pattern.matcher(path.toString()).matches();
    }

    /**
     * A matcher for {@code glob} on macOS, where a file is found by either Unicode form of its name.
     * It compares the path in Normalization Form C with an expression in that form. So {@code ?} is
     * a letter with its accent.
     *
     * <p>In a build for Linux the compiler calls {@link #asStored} in place of this method.
     */
    private static PathMatcher composed(Regex glob) {
        Pattern pattern;
        try {
            pattern = Pattern.compile(composedText(glob));
        } catch (PatternSyntaxException e) {
            // The message is to show what the program wrote.
            Pattern.compile(glob.text.toString());
            throw e;
        }
        return path -> pattern.matcher(Normalization.nfc(path.toString())).matches();
    }

    private static PathMatcher asStored(Regex glob) {
        return matcher(Pattern.compile(glob.text.toString()));
    }

    /**
     * The regular expression of {@code glob} for a path in Form C.
     *
     * <p>A bracket expression stays as it is, and the other form of what it lists goes into a class
     * of its own beside it. So the expression only gains, or with '!' only loses, the other form of
     * a char it lists. To compose the text itself would join chars that do not belong together: a
     * range from a to e and an accent after it would become one from a to the accented e.
     */
    private static String composedText(Regex glob) {
        StringBuilder composed = new StringBuilder();
        int from = 0;
        for (Listed bracket : glob.brackets) {
            composed.append(Normalization.nfc(glob.text.substring(from, bracket.start())));
            String written = glob.text.substring(bracket.start(), bracket.end());
            String others = otherForms(bracket.list());
            if (others.isEmpty()) {
                composed.append(written);
            } else if (bracket.negated()) {
                composed.append("(?![").append(others).append("])").append(written);
            } else {
                // Atomic, because a char in both classes would be tried twice in each bracket.
                composed.append("(?>[").append(others).append("]|").append(written).append(')');
            }
            from = bracket.end();
        }
        return composed.append(Normalization.nfc(glob.text.substring(from))).toString();
    }

    /** No code point stands for more than this many, so a longer run is never one in Form C. */
    private static final int MOST_COMPOSED = 4;

    /**
     * The code points that are the Form C of another code point in {@code list}, listed alone or as
     * an end of a range, or of a letter listed with what follows it. A Form C of two code points
     * adds nothing.
     */
    private static String otherForms(String list) {
        StringBuilder others = new StringBuilder();
        int at = 0;
        while (at < list.length()) {
            int next = list.offsetByCodePoints(at, 1);
            addOtherForm(list.substring(at, next), others);
            // The end of a range is the next code point listed, but no letter for the marks after it.
            boolean range = list.startsWith("-", next) && next + 1 < list.length();
            if (range) {
                int end = list.offsetByCodePoints(next + 1, 1);
                addOtherForm(list.substring(next + 1, end), others);
                at = end;
                continue;
            }
            int end = next;
            int count = 1;
            while (count <= MOST_COMPOSED && end < list.length() && joins(list.codePointAt(end))) {
                int after = list.offsetByCodePoints(end, 1);
                if (list.startsWith("-", after) && after + 1 < list.length()) {
                    break;
                }
                end = after;
                count++;
            }
            if (count > 1 && count <= MOST_COMPOSED) {
                addOtherForm(list.substring(at, end), others);
            }
            at = next;
        }
        return others.toString();
    }

    private static void addOtherForm(String listed, StringBuilder others) {
        String composed = Normalization.nfc(listed);
        if (!composed.equals(listed) && composed.codePointCount(0, composed.length()) == 1) {
            others.append(composed);
        }
    }

    /** Whether {@code c} can compose with a letter before it: a mark, or a vowel or final jamo. */
    private static boolean joins(int c) {
        return switch (Character.getType(c)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true;
            default -> c >= 0x1161 && c <= 0x11c2;
        };
    }

    /** The regular expression of a glob, as it is written, and where its bracket expressions are. */
    private static final class Regex {
        final StringBuilder text = new StringBuilder();
        final List<Listed> brackets = new ArrayList<>();

        void append(char c) {
            text.append(c);
        }

        void append(String s) {
            text.append(s);
        }

        void append(Bracket bracket, String list) {
            int start = text.length();
            bracket.appendTo(text);
            brackets.add(new Listed(start, text.length(), list, bracket.negated()));
        }
    }

    /**
     * A bracket expression from {@code start} to {@code end} of the regular expression.
     * {@code list} is what stands between the brackets in the glob, after a '!'.
     */
    private record Listed(int start, int end, String list, boolean negated) {
    }

    /** The chars from {@code from} to {@code to}. A char listed alone is a range of one. */
    private record Range(char from, char to, boolean hyphenated) {
        static Range of(char only) {
            return new Range(only, only, false);
        }
    }

    /**
     * A bracket expression: whether '!' negates it, what it lists in the order written, and the
     * index of its ']'.
     */
    private record Bracket(boolean negated, List<Range> ranges, int end) {
        /**
         * Reads the expression that opens at {@code open}, and throws for the first thing wrong
         * in it.
         *
         * <p>After the '[' and a '!', it lists chars and ranges such as {@code a-z} up to the
         * first ']'. A hyphen in the first place stands for itself and starts no range, and so
         * does a '^' right after the '['. Any other hyphen has to follow a char that is not yet
         * part of a range. Before the ']' it stands for itself, and elsewhere the char after it
         * ends the range.
         */
        static Bracket read(String glob, int open) {
            boolean negated = glob.startsWith("!", open + 1);
            int at = open + (negated ? 2 : 1);
            List<Range> ranges = new ArrayList<>();
            if (glob.startsWith("-", at) || !negated && glob.startsWith("^", at)) {
                ranges.add(Range.of(glob.charAt(at++)));
            }
            while (at < glob.length()) {
                char from = glob.charAt(at);
                switch (from) {
                    case ']' -> {
                        return new Bracket(negated, ranges, at);
                    }
                    case '/' -> throw new PatternSyntaxException("Explicit 'name separator' in class", glob, at);
                    case '-' -> throw new PatternSyntaxException("Invalid range", glob, at);
                    default -> {
                    }
                }
                if (!glob.startsWith("-", at + 1)) {
                    ranges.add(Range.of(from));
                    at++;
                    continue;
                }
                int after = at + 2;
                // As on the JVM, the char 0 after the hyphen counts as the end of the glob.
                char to = after < glob.length() ? glob.charAt(after) : 0;
                if (to == 0) {
                    throw new PatternSyntaxException("Missing ']", glob, after);
                }
                if (to == ']') {
                    ranges.add(Range.of(from));
                    ranges.add(Range.of('-'));
                    at = after;
                } else if (to < from) {
                    throw new PatternSyntaxException("Invalid range", glob, at);
                } else {
                    ranges.add(new Range(from, to, true));
                    at = after + 1;
                }
            }
            throw new PatternSyntaxException("Missing ']", glob, at - 1);
        }

        /**
         * Appends the class of the regular expression: what the expression lists, or with '!'
         * what it does not list, and never the name separator.
         *
         * <p>The pattern of the exception shows this text when the regular expression does not
         * compile, so it is spelled as the JVM spells it. A backslash goes before a backslash,
         * before '[', before a lone '&' that another '&' follows, and before a '^' that would
         * negate. The end of a range takes none, so the regular expression reads it together
         * with what follows, and may refuse it or give it another meaning.
         */
        void appendTo(StringBuilder regex) {
            regex.append(negated ? "[[^/]&&[^" : "[[^/]&&[");
            for (int i = 0; i < ranges.size(); i++) {
                Range range = ranges.get(i);
                boolean escaped = switch (range.from()) {
                    case '\\', '[' -> true;
                    case '^' -> i == 0 && !negated;
                    case '&' -> !range.hyphenated() && i + 1 < ranges.size() && ranges.get(i + 1).from() == '&';
                    default -> false;
                };
                if (escaped) {
                    regex.append('\\');
                }
                regex.append(range.from());
                if (range.hyphenated()) {
                    regex.append('-').append(range.to());
                }
            }
            regex.append("]]");
        }
    }

    private static void appendLiteral(char c, Regex regex) {
        if ("$()*+.?[\\]^{|".indexOf(c) >= 0) {
            regex.append('\\');
        }
        regex.append(c);
    }

    private static Regex globRegex(String glob) {
        Regex regex = new Regex();
        regex.append('^');
        appendSequence(glob, 0, false, regex);
        regex.append('$');
        return regex;
    }

    /**
     * Appends what stands from {@code from} on, and returns where it stopped: at the end of the
     * glob, or, for an alternative of a group, at the ',' or '}' that ends it.
     */
    private static int appendSequence(String glob, int from, boolean alternative, Regex regex) {
        int at = from;
        for (; at < glob.length(); at++) {
            char c = glob.charAt(at);
            switch (c) {
                case ',', '}' -> {
                    if (alternative) {
                        return at;
                    }
                    regex.append(c);
                }
                case '*' -> {
                    if (glob.startsWith("*", at + 1)) {
                        regex.append(".*");
                        at++;
                    } else {
                        regex.append("[^/]*");
                    }
                }
                case '?' -> regex.append("[^/]");
                case '[' -> {
                    Bracket bracket = Bracket.read(glob, at);
                    regex.append(bracket, glob.substring(at + (bracket.negated() ? 2 : 1), bracket.end()));
                    at = bracket.end();
                }
                case '{' -> {
                    if (alternative) {
                        throw new PatternSyntaxException("Cannot nest groups", glob, at);
                    }
                    at = appendGroup(glob, at, regex);
                }
                case '\\' -> {
                    if (at + 1 == glob.length()) {
                        throw new PatternSyntaxException("No character to escape", glob, at);
                    }
                    appendLiteral(glob.charAt(++at), regex);
                }
                default -> appendLiteral(c, regex);
            }
        }
        return at;
    }

    /** Appends the group that opens at {@code open}, and returns the index of the brace that closes it. */
    private static int appendGroup(String glob, int open, Regex regex) {
        regex.append("(?:(?:");
        int end = appendSequence(glob, open + 1, true, regex);
        while (end < glob.length() && glob.charAt(end) == ',') {
            regex.append(")|(?:");
            end = appendSequence(glob, end + 1, true, regex);
        }
        if (end == glob.length()) {
            throw new PatternSyntaxException("Missing '}", glob, end - 1);
        }
        regex.append("))");
        return end;
    }
}
