package java.nio.file;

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
        Pattern pattern = Pattern.compile(glob ? globRegex(body) : body);
        return path -> pattern.matcher(path.toString()).matches();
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

    private static void appendLiteral(char c, StringBuilder regex) {
        if ("$()*+.?[\\]^{|".indexOf(c) >= 0) {
            regex.append('\\');
        }
        regex.append(c);
    }

    private static String globRegex(String glob) {
        StringBuilder regex = new StringBuilder("^");
        appendSequence(glob, 0, false, regex);
        return regex.append('$').toString();
    }

    /**
     * Appends what stands from {@code from} on, and returns where it stopped: at the end of the
     * glob, or, for an alternative of a group, at the ',' or '}' that ends it.
     */
    private static int appendSequence(String glob, int from, boolean alternative, StringBuilder regex) {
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
                    bracket.appendTo(regex);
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
    private static int appendGroup(String glob, int open, StringBuilder regex) {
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
