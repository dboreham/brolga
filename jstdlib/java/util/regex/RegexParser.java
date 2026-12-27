package java.util.regex;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;

/**
 * Parses a pattern into an Rx tree. Error descriptions and indices are the JDK's, as probes on
 * the JVM report them; the index usually names the character the parser stopped at.
 */
final class RegexParser {
    private final String pattern;
    /** The next char to read. It never rests on a quotation mark; see passQuoteMarks. */
    private int pos;
    /** Whether the char at pos stands inside a quotation, between \Q and \E. */
    private boolean quoted;
    /** Whether "\\Q" occurs at all; without it nothing is ever quoted and no mark is looked for. */
    private final boolean mayQuote;
    private int flags;
    private int groupCount;
    /** The named groups, or null until there is one. */
    private HashMap<String, Integer> names;
    /** How many alternations enclose the parser's position; the whole pattern is depth 1. */
    private int depth;
    /** Whether the first item of the top-level sequence is a bare beginning-of-input anchor. */
    private boolean startsAnchored;
    /** Whether CANON_EQ was in force anywhere in the pattern. */
    private boolean canonEq;
    /** The flags given to Pattern.compile. */
    private final int initialFlags;
    /** The first unsupported construct met, reported once the whole pattern has parsed. */
    private String unsupported;
    /** Whether the last classItem joins the class's shared character set. */
    private boolean classItemIsChar;
    /**
     * A UTF-16 unit from a \\u escape that was read to see whether it completes a surrogate pair
     * and does not, or -1. It is the pattern's next character, and pos is already past it.
     */
    private int held = -1;
    /** See widen(). */
    private boolean wideClasses;
    /** How many times widen() has run, so one term can tell whether it widened. */
    private int widenings;
    /** The code point of the term just parsed when it was a literal, or -1. */
    private int literalTerm = -1;
    /** Set by group() when the group it just parsed captures; concatenation() reads and clears it. */
    private boolean capturedGroup;
    /** Whether that literal is wide when it stands alone; see widenLone. */
    private boolean literalTermWide;
    /** Stands for the unknown code point of a \N{name} escape. */
    private static final int NAMED_CHARACTER = -1;

    RegexParser(String pattern, int flags) {
        this.pattern = pattern;
        this.flags = flags;
        this.initialFlags = flags;
        this.mayQuote = pattern.indexOf("\\Q") >= 0;
        checkCanonEq();
    }

    int groupCount() {
        return groupCount;
    }

    /** The named groups, or null when there is none. */
    HashMap<String, Integer> names() {
        return names;
    }

    /** The flags in effect at the end of the pattern: the compile flags with top-level inline flags applied. */
    int flags() {
        return flags;
    }

    /** Whether the pattern is a top-level sequence starting with a bare \A, or ^ without MULTILINE. */
    boolean anchored() {
        return startsAnchored;
    }

    boolean hasSurrogates() {
        return hasSurrogates(0);
    }

    private boolean hasSurrogates(int from) {
        for (int i = from; i < pattern.length(); i++) {
            if (Character.isSurrogate(pattern.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    Rx parse() {
        if ((flags & Pattern.LITERAL) != 0) {
            Rx[] items = new Rx[pattern.codePointCount(0, pattern.length())];
            int count = 0;
            for (int i = 0; i < pattern.length(); ) {
                int cp = pattern.codePointAt(i);
                items[count++] = literal(cp);
                i += Character.charCount(cp);
            }
            if (canonEq) {
                throw new UnsupportedOperationException("Pattern.CANON_EQ is not supported");
            }
            return new Rx.Sequence(items);
        }
        passQuoteMarks();
        Rx rx = alternation();
        if (pos < pattern.length()) {
            throw syntaxErrorBefore("Unmatched closing ')'", pos);
        }
        if (rx instanceof Rx.Choice) {
            startsAnchored = false;
        }
        if (unsupported == null && canonEq) {
            unsupported = "Pattern.CANON_EQ is not supported";
        }
        if (unsupported != null) {
            throw new UnsupportedOperationException(unsupported);
        }
        return rx;
    }

    /** Notes CANON_EQ in force; it is reported once the whole pattern has parsed. */
    private void checkCanonEq() {
        canonEq |= (flags & Pattern.CANON_EQ) != 0;
    }

    /** Notes a construct this library does not implement; the first is reported after parsing. */
    private void unsupported(String message) {
        if (unsupported == null) {
            unsupported = message;
        }
    }

    /**
     * \N{name}, with pos at the N. The name table is not carried, so any name parses and is
     * reported as unsupported. Returns NAMED_CHARACTER in place of the code point.
     */
    private int characterName() {
        advance(1);
        skipFiller();
        if (syntax() != '{') {
            throw syntaxError("Illegal character name escape sequence", pos);
        }
        advance(1);
        int close = pattern.indexOf('}', pos);
        if (close < 0) {
            int last = Math.max(pattern.codePointCount(0, pos), pattern.codePointCount(0, pattern.length()) - 1);
            throw new PatternSyntaxException("Unclosed character name escape sequence", pattern, last);
        }
        advance(close + 1 - pos);
        unsupported("\\N{...}: Unicode character names are not supported");
        return NAMED_CHARACTER;
    }

    // --- Structure ---

    private Rx alternation() {
        depth++;
        Rx result = concatenation();
        // The array exists only once a '|' is seen.
        Rx[] options = null;
        int count = 1;
        while (true) {
            skipFiller();
            if (syntax() != '|') {
                break;
            }
            advance(1);
            if (options == null) {
                options = new Rx[] {result, null};
            } else if (count == options.length) {
                options = Arrays.copyOf(options, 2 * count);
            }
            options[count++] = concatenation();
        }
        depth--;
        return options == null ? result : new Rx.Choice(trimmed(options, count));
    }

    private Rx concatenation() {
        // A single item stands for itself; the array exists from the second one on.
        Rx only = null;
        Rx[] items = null;
        int count = 0;
        // The current run of unquantified literals, and whether its first one is wide alone.
        int run = 0;
        boolean runWide = false;
        while (true) {
            skipFiller();
            if (atEnd()) {
                break;
            }
            char c = syntax();
            if (c == '|' || c == ')') {
                break;
            }
            if (c == '*' || c == '+' || c == '?') {
                advance(1);
                skipFiller();
                throw syntaxErrorBefore("Dangling meta character '" + c + "'", pos);
            }
            // A counted repeat with no term before it repeats the empty string, as on the JVM.
            literalTerm = -1;
            Rx unit = c == '{' ? new Rx.Empty() : term();
            boolean literal = c != '(' && literalTerm >= 0;
            boolean wide = literalTermWide;
            if (unit == null || !literal) {
                widenLone(run, runWide);
                run = 0;
            }
            if (unit != null) {
                boolean capture = c == '(' && capturedGroup;
                capturedGroup = false;
                Rx item = quantified(unit, c == '(', capture);
                if (literal && item == unit) {
                    runWide = run == 0 ? wide : runWide;
                    run++;
                } else if (literal) {
                    widenLone(run, runWide);
                    widenLone(1, wide);
                    run = 0;
                }
                if (depth == 1 && only == null && c != '(' && item instanceof Rx.Anchor a
                        && a.kind() == RegexCode.BEGIN) {
                    startsAnchored = true;
                }
                if (only == null) {
                    only = item;
                } else {
                    if (items == null) {
                        items = new Rx[] {only, null, null, null};
                        count = 1;
                    } else if (count == items.length) {
                        items = Arrays.copyOf(items, 2 * count);
                    }
                    items[count++] = item;
                }
            }
        }
        widenLone(run, runWide);
        if (items != null) {
            return new Rx.Sequence(trimmed(items, count));
        }
        return only != null ? only : new Rx.Sequence(new Rx[0]);
    }

    /** The first `count` of `items`, in the same array when that is all of it. */
    private static Rx[] trimmed(Rx[] items, int count) {
        return count == items.length ? items : Arrays.copyOf(items, count);
    }

    /**
     * Notes that the pattern has a wide class: one the JVM matches by code point rather than by
     * char. Such a pattern never starts a match between the halves of a surrogate pair. Wide are
     * negations, Unicode properties and scripts, Unicode-case comparisons, and anything that
     * reaches surrogates or supplementary code points. ASCII and POSIX classes, '.', and plain
     * BMP characters and ranges are not.
     */
    private void widen() {
        wideClasses = true;
        widenings++;
    }

    /** One code point from `test`, narrow when building it widened nothing since `before`. */
    private Rx one(CodePointTest test, int before) {
        return new Rx.One(widenings == before ? new CodePointTest.Narrow(test) : test);
    }

    /** Under CANON_EQ the JVM measures a bracketed class or a \\p property as having no length. */
    private Rx classOrProperty(CodePointTest test, int before) {
        return (flags & Pattern.CANON_EQ) != 0 ? new Rx.One(LookBehindLimit.UNMEASURED) : one(test, before);
    }

    /**
     * A literal standing alone, outside a run of two or more, is wide when it is supplementary,
     * a surrogate, or compared with Unicode case folding and cased.
     */
    private void widenLone(int run, boolean wide) {
        if (run == 1 && wide) {
            widen();
        }
    }

    boolean hasWideClasses() {
        return wideClasses;
    }

    /** Whether Unicode case folding applies to `cp` and changes it. */
    private boolean unicodeCased(int cp) {
        return flagSet(Pattern.CASE_INSENSITIVE) && flagSet(Pattern.UNICODE_CASE)
                && (Character.toUpperCase(cp) != cp || Character.toLowerCase(cp) != cp);
    }

    private static boolean outsideBmpChars(int low, int high) {
        return high >= Character.MIN_SUPPLEMENTARY_CODE_POINT
                || low <= Character.MAX_SURROGATE && high >= Character.MIN_SURROGATE;
    }

    private Rx quantified(Rx unit, boolean group, boolean capture) {
        skipFiller();
        int min;
        int max;
        boolean open = false;
        switch (syntax()) {
            case '*' -> {
                advance(1);
                min = 0;
                max = Integer.MAX_VALUE;
                open = true;
            }
            case '+' -> {
                advance(1);
                min = 1;
                max = Integer.MAX_VALUE;
                open = true;
            }
            case '?' -> {
                advance(1);
                min = 0;
                max = 1;
            }
            case '{' -> {
                int brace = pos;
                advance(1);
                if (!isDigit(syntax())) {
                    throw syntaxError("Illegal repetition", brace + 1);
                }
                min = number();
                skipFiller();
                if (syntax() == ',') {
                    advance(1);
                    skipFiller();
                    open = !isDigit(syntax());
                    max = open ? Integer.MAX_VALUE : number();
                } else {
                    max = min;
                }
                skipFiller();
                if (syntax() != '}') {
                    throw syntaxError("Unclosed counted closure", pos);
                }
                if (max < min) {
                    throw syntaxError("Illegal repetition range", pos);
                }
                advance(1);
            }
            default -> {
                return unit;
            }
        }
        int mode = Rx.GREEDY;
        skipFiller();
        if (syntax() == '?') {
            advance(1);
            mode = Rx.LAZY;
        } else if (syntax() == '+') {
            advance(1);
            mode = Rx.POSSESSIVE;
        }
        // A repeated \R takes \r\n whole, as on the JVM.
        Rx body = unit instanceof Rx.LineBreak ? new Rx.Atomic(unit) : unit;
        return new Rx.Repeat(body, min, max, mode, group, open, capture);
    }

    /** A repetition count; filler between its digits is skipped. */
    private int number() {
        int value = 0;
        while (isDigit(syntax())) {
            int digit = current() - '0';
            if (value > (Integer.MAX_VALUE - digit) / 10) {
                throw syntaxError("Illegal repetition range", pos);
            }
            value = value * 10 + digit;
            advance(1);
            skipFiller();
        }
        return value;
    }

    private Rx term() {
        switch (syntax()) {
            case '(':
                return group();
            case '[': {
                advance(1);
                int before = widenings;
                return classOrProperty(charClass(), before);
            }
            case '.':
                advance(1);
                return new Rx.One(dot());
            case '^':
                advance(1);
                return new Rx.Anchor(flagSet(Pattern.MULTILINE) ? lineKind(RegexCode.BEGIN_LINE) : RegexCode.BEGIN);
            case '$':
                advance(1);
                return new Rx.Anchor(lineKind(flagSet(Pattern.MULTILINE) ? RegexCode.END_LINE_MULTI : RegexCode.END_LINE));
            case '\\':
                return backslash();
            default:
                return literal(nextCodePoint());
        }
    }

    private int lineKind(int kind) {
        return flagSet(Pattern.UNIX_LINES) ? kind | RegexCode.UNIX : kind;
    }

    private CodePointTest dot() {
        if (flagSet(Pattern.DOTALL)) {
            return CodePointTest.any();
        }
        if (flagSet(Pattern.UNIX_LINES)) {
            return cp -> cp != '\n';
        }
        return cp -> !RegexCode.isLineTerminator(cp);
    }

    private Rx literal(int cp) {
        literalTerm = cp;
        literalTermWide = unicodeCased(cp) || outsideBmpChars(cp, cp);
        if (flagSet(Pattern.CASE_INSENSITIVE)) {
            CodePointTest test = CodePointTest.literal(cp, true, flagSet(Pattern.UNICODE_CASE));
            return new Rx.One(literalTermWide ? test : new CodePointTest.Narrow(test));
        }
        return new Rx.Literal(cp);
    }

    private Rx group() {
        advance(1);
        int outerFlags = flags;
        skipFiller();
        if (syntax() != '?') {
            int index = ++groupCount;
            Rx body = alternation();
            close(outerFlags);
            capturedGroup = true;
            return new Rx.Capture(index, body);
        }
        advance(1);
        skipFiller();
        if (atEnd()) {
            throw syntaxError("Unknown inline modifier", pos);
        }
        char kind = syntax();
        switch (kind) {
            case ':': {
                advance(1);
                Rx body = alternation();
                close(outerFlags);
                return body;
            }
            case '=':
            case '!': {
                advance(1);
                Rx body = alternation();
                close(outerFlags);
                return new Rx.Look(body, RegexCode.AHEAD, kind == '!');
            }
            case '>': {
                advance(1);
                Rx body = alternation();
                close(outerFlags);
                return new Rx.Atomic(body);
            }
            case '<': {
                advance(1);
                skipFiller();
                if (syntax() == '=' || syntax() == '!') {
                    // The JVM counts lengths in code points for a lookbehind with surrogates at or after it.
                    int direction = hasSurrogates(pos) ? RegexCode.BEHIND_BY_CODE_POINTS : RegexCode.BEHIND;
                    boolean negative = syntax() == '!';
                    advance(1);
                    Rx body = alternation();
                    skipFiller();
                    // The body is judged before the closing ')' is looked for.
                    if (judgesLookBehind() && !LookBehindLimit.bounded(body)) {
                        throw syntaxErrorBefore("Look-behind group does not have an obvious maximum length", pos);
                    }
                    close(outerFlags);
                    return new Rx.Look(body, direction, negative);
                }
                String name = groupName();
                if (names == null) {
                    names = new HashMap<>();
                } else if (names.containsKey(name)) {
                    throw syntaxError("Named capturing group <" + name + "> is already defined", pos);
                }
                advance(1);
                int index = ++groupCount;
                names.put(name, index);
                Rx body = alternation();
                close(outerFlags);
                capturedGroup = true;
                return new Rx.Capture(index, body);
            }
            case '$':
            case '@':
                throw syntaxError("Unknown group type", pos);
            default:
                return inlineFlags(outerFlags);
        }
    }

    /**
     * Compiled with CANON_EQ, the JVM judges a lookbehind in its rewritten pattern. The rewrite
     * turns each character with a canonical decomposition, and each nonspacing mark that follows
     * a plain character, into an alternation of its equivalents. A pattern without either is
     * judged as written; the rest are left to the CANON_EQ report after parsing. An inline (?c)
     * rewrites nothing.
     */
    private boolean judgesLookBehind() {
        if ((initialFlags & Pattern.CANON_EQ) == 0) {
            return true;
        }
        int previous = -1;
        for (int i = 0; i < pattern.length(); ) {
            int cp = pattern.codePointAt(i);
            if (decomposes(cp) || Character.getType(cp) == Character.NON_SPACING_MARK && rewritesAfter(previous)) {
                return false;
            }
            previous = cp;
            i += Character.charCount(cp);
        }
        return true;
    }

    /** Whether the CANON_EQ rewrite joins a nonspacing mark to the character `cp` before it. */
    private static boolean rewritesAfter(int cp) {
        if (cp < 0 || "$()*+.?[\\]^{|}".indexOf(cp) >= 0) {
            return false;
        }
        int type = Character.getType(cp);
        return type != Character.UNASSIGNED && type != Character.CONTROL && type != Character.LINE_SEPARATOR
                && type != Character.PARAGRAPH_SEPARATOR;
    }

    /** Whether `cp` has a canonical decomposition. */
    private static native boolean decomposes(int cp);

    private void close(int outerFlags) {
        skipFiller();
        if (syntax() != ')') {
            throw syntaxError("Unclosed group", pattern.length());
        }
        advance(1);
        flags = outerFlags;
    }

    /** (?flags) changes the flags for the rest of the enclosing group; (?flags:X) only inside X. */
    private Rx inlineFlags(int outerFlags) {
        boolean on = true;
        while (true) {
            // A flag group can turn on COMMENTS, after which filler is skipped within it.
            skipFiller();
            if (atEnd()) {
                throw syntaxError("Unknown inline modifier", pos);
            }
            char c = current();
            if (quoted && !CodePointTest.isAsciiLetter(c)) {
                throw syntaxError("Unknown inline modifier", pos);
            }
            int bit;
            switch (c) {
                case 'i' -> bit = Pattern.CASE_INSENSITIVE;
                case 'd' -> bit = Pattern.UNIX_LINES;
                case 'm' -> bit = Pattern.MULTILINE;
                case 's' -> bit = Pattern.DOTALL;
                case 'u' -> bit = Pattern.UNICODE_CASE;
                case 'x' -> bit = Pattern.COMMENTS;
                case 'c' -> bit = Pattern.CANON_EQ;
                case 'U' -> bit = on ? Pattern.UNICODE_CHARACTER_CLASS | Pattern.UNICODE_CASE
                        : Pattern.UNICODE_CHARACTER_CLASS;
                case '-' -> {
                    if (!on) {
                        throw syntaxError("Unknown inline modifier", pos);
                    }
                    on = false;
                    advance(1);
                    continue;
                }
                case ')' -> {
                    advance(1);
                    checkCanonEq();
                    return null;
                }
                case ':' -> {
                    advance(1);
                    checkCanonEq();
                    Rx body = alternation();
                    close(outerFlags);
                    return body;
                }
                default -> throw syntaxError("Unknown inline modifier", pos);
            }
            flags = on ? flags | bit : flags & ~bit;
            advance(1);
        }
    }

    /** A group name up to its closing '>', which is left for the caller. Under COMMENTS, filler may come before any of its chars. */
    private String groupName() {
        skipFiller();
        if (atEnd() || !CodePointTest.isAsciiLetter(current())) {
            throw syntaxError("capturing group name does not start with a Latin letter", pos);
        }
        StringBuilder name = new StringBuilder();
        // A quoted digit stands for itself and does not continue a name, as on the JVM.
        while (!atEnd() && (CodePointTest.isAsciiLetter(current()) || isDigit(syntax()))) {
            name.append(current());
            advance(1);
            skipFiller();
        }
        if (syntax() != '>') {
            throw syntaxError("named capturing group is missing trailing '>'", pos);
        }
        return name.toString();
    }

    // --- Escapes ---

    /*
     * Under COMMENTS, filler may come before each char an escape reads after its letter: digits,
     * names, and the brace that opens \x{...}, \p{...}, \N{...} or \b{g}. An error then points
     * past the filler.
     */

    private Rx backslash() {
        pos++;
        if (atEnd()) {
            // Inside a group the JVM reads past the end before it notices the group is open.
            if (depth > 1) {
                throw new PatternSyntaxException("Unclosed group", pattern, pattern.codePointCount(0, pos) + 1);
            }
            throw syntaxError("Unescaped trailing backslash", pos);
        }
        // Not advance: it would take the second backslash of "\\Q" and the Q for a mark.
        char c = current();
        switch (c) {
            case '1', '2', '3', '4', '5', '6', '7', '8', '9':
                return backReference();
            case 'k': {
                advance(1);
                skipFiller();
                if (syntax() != '<') {
                    throw syntaxError("\\k is not followed by '<' for named capturing group", pos);
                }
                advance(1);
                String name = groupName();
                Integer index = names == null ? null : names.get(name);
                if (index == null) {
                    throw syntaxError("named capturing group <" + name + "> does not exist", pos);
                }
                advance(1);
                return new Rx.BackReference(index, flagSet(Pattern.CASE_INSENSITIVE), flagSet(Pattern.UNICODE_CASE));
            }
            case 'b': {
                advance(1);
                int afterB = pos;
                boolean quotedAfterB = quoted;
                skipFiller();
                if (syntax() == '{') {
                    advance(1);
                    if (syntax() == 'g') {
                        advance(1);
                        skipFiller();
                        if (syntax() != '}') {
                            throw syntaxError("Illegal/unsupported escape sequence", pos);
                        }
                        advance(1);
                        unsupported("\\b{g}: grapheme cluster boundaries are not supported");
                        return new Rx.Empty();
                    }
                }
                pos = afterB;
                quoted = quotedAfterB;
                return new Rx.Anchor(wordKind(RegexCode.WORD));
            }
            case 'B':
                advance(1);
                return new Rx.Anchor(wordKind(RegexCode.NOT_WORD));
            case 'A':
                advance(1);
                return new Rx.Anchor(RegexCode.BEGIN);
            case 'G':
                advance(1);
                return new Rx.Anchor(RegexCode.LAST_MATCH);
            case 'Z':
                advance(1);
                return new Rx.Anchor(lineKind(RegexCode.END_LINE));
            case 'z':
                advance(1);
                return new Rx.Anchor(RegexCode.END);
            case 'R':
                advance(1);
                return new Rx.LineBreak();
            case 'X':
                advance(1);
                unsupported("\\X: grapheme clusters are not supported");
                return new Rx.One(LookBehindLimit.UNMEASURED);
            case 'N':
                characterName();
                return new Rx.One(CodePointTest.any());
            case 'd', 'D', 's', 'S', 'w', 'W', 'h', 'H', 'v', 'V': {
                advance(1);
                int before = widenings;
                return one(predefined(c), before);
            }
            case 'p', 'P': {
                int before = widenings;
                return classOrProperty(property(), before);
            }
            default:
                return literal(escapedCodePoint());
        }
    }

    private int wordKind(int kind) {
        return flagSet(Pattern.UNICODE_CHARACTER_CLASS) ? kind | RegexCode.UNICODE : kind;
    }

    /** \n: the first digit always counts; later digits join while the number names an existing group. */
    private Rx backReference() {
        int group = current() - '0';
        advance(1);
        while (isDigit(syntax())) {
            int longer = group * 10 + (current() - '0');
            if (longer > groupCount) {
                break;
            }
            group = longer;
            advance(1);
        }
        return new Rx.BackReference(group, flagSet(Pattern.CASE_INSENSITIVE), flagSet(Pattern.UNICODE_CASE));
    }

    private CodePointTest predefined(char letter) {
        CodePointTest test = RegexProperties.predefined(Character.toLowerCase(letter),
                flagSet(Pattern.UNICODE_CHARACTER_CLASS));
        boolean unicodeOnly = letter == 'd' || letter == 's' || letter == 'w';
        if (Character.isUpperCase(letter) || unicodeOnly && flagSet(Pattern.UNICODE_CHARACTER_CLASS)) {
            widen();
        }
        return Character.isUpperCase(letter) ? CodePointTest.not(test) : test;
    }

    /** \p{name}, \pX and their \P negations; pos is at the p. */
    private CodePointTest property() {
        boolean negate = current() == 'P';
        advance(1);
        skipFiller();
        String name;
        int nameEnd;
        if (syntax() == '{') {
            advance(1);
            // Filler before the name is skipped; after that, filler stays in the name, and a
            // '}' inside a comment does not close it.
            skipFiller();
            int start = pos;
            boolean quotedAtStart = quoted;
            while (true) {
                skipFiller();
                if (atEnd()) {
                    throw syntaxError("Unclosed character family", pos);
                }
                if (syntax() == '}') {
                    break;
                }
                advance(1);
            }
            name = withoutMarks(start, pos, quotedAtStart);
            nameEnd = pos;
            advance(1);
            if (name.isEmpty()) {
                throw syntaxError("Empty character family", nameEnd);
            }
        } else if (atEnd()) {
            name = "\0";
            nameEnd = pos;
        } else {
            nameEnd = pos;
            name = new String(Character.toChars(nextCodePoint()));
        }
        CodePointTest test = RegexProperties.named(name, flagSet(Pattern.UNICODE_CHARACTER_CLASS));
        if (test == null) {
            int eq = name.indexOf('=');
            if (eq >= 0) {
                throw syntaxError("Unknown Unicode property {name=<" + name.substring(0, eq).toLowerCase(Locale.ROOT) + ">, value=<"
                        + name.substring(eq + 1) + ">}", nameEnd);
            }
            throw syntaxError("Unknown character property name {" + name + "}", nameEnd);
        }
        if (negate || !RegexProperties.isAsciiClass(name, flagSet(Pattern.UNICODE_CHARACTER_CLASS))) {
            widen();
        }
        // Case-insensitive matching widens only the case properties; the JVM leaves the rest as is.
        if (flagSet(Pattern.CASE_INSENSITIVE)) {
            CodePointTest cased = RegexProperties.withoutCase(name, flagSet(Pattern.UNICODE_CHARACTER_CLASS));
            if (cased != null) {
                test = cased;
            }
        }
        return negate ? CodePointTest.not(test) : test;
    }

    /** A character escape such as \t, \x41, A, \0101 or \cA; pos is at the char after the backslash. */
    private int escapedCodePoint() {
        char c = current();
        switch (c) {
            case 't':
                advance(1);
                return '\t';
            case 'n':
                advance(1);
                return '\n';
            case 'r':
                advance(1);
                return '\r';
            case 'f':
                advance(1);
                return '\f';
            case 'a':
                advance(1);
                return 0x07;
            case 'e':
                advance(1);
                return 0x1B;
            case '0':
                return octal();
            case 'x':
                return hex();
            case 'u':
                return unicodeEscape();
            case 'c': {
                advance(1);
                // The control letter can follow filler; filler that runs to the end is an error
                // the JVM reports as internal.
                int afterC = pos;
                skipFiller();
                if (atEnd()) {
                    throw pos > afterC ? syntaxError("Unexpected internal error", pattern.length())
                            : syntaxError("Illegal control escape sequence", pos - 1);
                }
                return nextCodePoint() ^ 64;
            }
            default:
                if (CodePointTest.isAsciiLetter(c)) {
                    throw syntaxError("Illegal/unsupported escape sequence", pos);
                }
                return nextCodePoint();
        }
    }

    private int octal() {
        advance(1);
        skipFiller();
        if (!isOctal(syntax())) {
            throw syntaxError("Illegal octal escape sequence", pos);
        }
        int value = current() - '0';
        advance(1);
        skipFiller();
        if (isOctal(syntax())) {
            value = value * 8 + (current() - '0');
            advance(1);
            skipFiller();
            if (value < 040 && isOctal(syntax())) {
                value = value * 8 + (current() - '0');
                advance(1);
            }
        }
        return value;
    }

    private int hex() {
        advance(1);
        skipFiller();
        if (syntax() == '{') {
            advance(1);
            skipFiller();
            if (hexValue(syntax()) < 0) {
                throw syntaxErrorBefore("Illegal hexadecimal escape sequence", pos);
            }
            int value = 0;
            while (hexValue(syntax()) >= 0) {
                value = value * 16 + hexValue(current());
                if (value > Character.MAX_CODE_POINT) {
                    throw syntaxError("Hexadecimal codepoint is too big", pos);
                }
                advance(1);
                skipFiller();
            }
            if (syntax() != '}') {
                throw syntaxError("Unclosed hexadecimal escape sequence", pos);
            }
            advance(1);
            return value;
        }
        return hexDigits(2, "Illegal hexadecimal escape sequence");
    }

    /** \\uhhhh, with pos at the u. */
    private int unicodeEscape() {
        advance(1);
        return withLowSurrogate(unicodeDigits());
    }

    private int unicodeDigits() {
        return hexDigits(4, "Illegal Unicode escape sequence");
    }

    /**
     * The character that begins with `unit`, the value of a \\u escape. Pattern's documentation
     * calls two such escapes "of the surrogate pair" one supplementary character, so a high
     * surrogate takes the low one of a \\u escape that directly follows. Filler and empty
     * quotations do not part them, and the JVM reports a fault in the second escape before any
     * about the first (probe tests/probes/RegexEscapePairProbe).
     */
    private int withLowSurrogate(int unit) {
        if (!Character.isHighSurrogate((char) unit)) {
            return unit;
        }
        skipFiller();
        if (syntax() == '\\' && pattern.startsWith("u", pos + 1)) {
            advance(2);
            int next = unicodeDigits();
            if (Character.isLowSurrogate((char) next)) {
                return Character.toCodePoint((char) unit, (char) next);
            }
            held = next;
        }
        return unit;
    }

    private int hexDigits(int count, String description) {
        int value = 0;
        for (int i = 0; i < count; i++) {
            skipFiller();
            int digit = hexValue(syntax());
            if (digit < 0) {
                throw syntaxError(description, pos);
            }
            value = value * 16 + digit;
            advance(1);
        }
        return value;
    }

    // --- Character classes ---

    /** A class after its '[': an optional ^, then members up to the closing ']', which it consumes. */
    private CodePointTest charClass() {
        // Only a '^' right after the '[' negates, even under COMMENTS.
        boolean negate = false;
        if (syntax() == '^') {
            negate = true;
            widen();
            advance(1);
        }
        skipFiller();
        CodePointTest members = classMembers(true);
        advance(1);
        return negate ? CodePointTest.not(members) : members;
    }

    /**
     * Members up to the class's closing ']', which is left unread. Right after the '[' a ']' is
     * a member. Members unite; && intersects what came before with what follows.
     *
     * The JVM's handling of && is reproduced exactly, quirks included. Single characters below
     * U+0100 gather into one set per class that rejoins the result after every such character,
     * even after an intersection. A && with nothing after it, before ']' or another &, intersects the result
     * with the last member alone, which leaves just that member.
     */
    private CodePointTest classMembers(boolean atOpen) {
        // The result is base, united with chars when withChars is set.
        CodePointTest base = null;
        CodePointTest chars = null;
        boolean withChars = false;
        // Whether a union has formed since the start or the last &&.
        boolean united = false;
        CodePointTest last = null;
        boolean lastIsChars = false;
        boolean first = atOpen;
        while (true) {
            skipFiller();
            if (atEnd()) {
                throw syntaxErrorBefore("Unclosed character class", pattern.length());
            }
            char c = syntax();
            if (c == ']' && !first) {
                CodePointTest result = classResult(base, chars, withChars);
                return result == null ? cp -> false : result;
            }
            first = false;
            boolean dropped = false;
            boolean intersect = false;
            if (c == '&') {
                // Filler after a single & joins it to a following &. Otherwise the & is dropped,
                // and the member after the filler is read with [ and ] as plain characters.
                int ampersand = pos;
                advance(1);
                int afterAmpersand = pos;
                skipFiller();
                if (atEnd()) {
                    throw syntaxErrorBefore("Unclosed character class", pattern.length());
                }
                intersect = syntax() == '&';
                dropped = !intersect && pos > afterAmpersand;
                if (!intersect && !dropped) {
                    pos = ampersand;
                    quoted = false;
                }
            }
            if (intersect) {
                advance(1);
                int after = pos;
                CodePointTest result = classResult(base, chars, withChars);
                CodePointTest right = intersectionOperand();
                if (right == null) {
                    if (result == null) {
                        throw syntaxErrorBefore("Bad class syntax", after);
                    }
                    if (lastIsChars && united) {
                        throw syntaxErrorBefore("Bad intersection syntax", after);
                    }
                    base = CodePointTest.both(result, lastIsChars ? chars : last);
                } else {
                    base = result == null ? right : CodePointTest.both(result, right);
                    last = right;
                    lastIsChars = false;
                }
                withChars = false;
                united = false;
                continue;
            }
            boolean empty = base == null && !withChars;
            if (c == '[' && !dropped) {
                advance(1);
                last = charClass();
                lastIsChars = false;
            } else {
                last = classItem();
                lastIsChars = classItemIsChar;
            }
            if (lastIsChars) {
                chars = chars == null ? last : CodePointTest.either(chars, last);
                united |= base != null;
                withChars = true;
            } else {
                base = base == null ? last : CodePointTest.either(base, last);
                united |= !empty;
            }
        }
    }

    private static CodePointTest classResult(CodePointTest base, CodePointTest chars, boolean withChars) {
        if (!withChars) {
            return base;
        }
        return base == null ? chars : CodePointTest.either(base, chars);
    }

    /**
     * The right side of &&, or null when it is empty: nested classes up to the first other
     * member, which takes the rest of the class with it.
     */
    private CodePointTest intersectionOperand() {
        CodePointTest right = null;
        while (true) {
            skipFiller();
            if (atEnd()) {
                throw syntaxErrorBefore("Unclosed character class", pattern.length());
            }
            char c = syntax();
            if (c == ']' || c == '&') {
                return right;
            }
            CodePointTest part;
            if (c == '[') {
                advance(1);
                part = charClass();
            } else {
                part = classMembers(false);
            }
            right = right == null ? part : CodePointTest.either(right, part);
        }
    }

    /**
     * One member of a class: an escape that stands for a set, one character, or a range between
     * two characters. Only a character can start a range, so after a set a '-' is the next member
     * ([\d--z] holds the range from '-' to 'z'). Sets classItemIsChar to whether the member joins
     * the shared character set. The probe for all of this is tests/probes/RegexClassItemProbe.
     */
    private CodePointTest classItem() {
        classItemIsChar = false;
        char letter = escapeLetter();
        int low;
        if (letter == 'v') {
            pos++;
            advance(1);
            // The vertical-tab rule: \v is the one character U+000B when a '-' follows with no
            // filler between, even a '-' that then stands for itself. Probe: [\v-] holds U+000B
            // and '-', while (?x)[\v -z] holds vertical whitespace, '-' and 'z'.
            if (syntax() != '-') {
                return predefined(letter);
            }
            low = 0x0B;
        } else if (isSetEscape(letter)) {
            pos++;
            return classSetEscape(letter);
        } else {
            low = classCharacter(0);
        }
        skipFiller();
        if (syntax() == '-') {
            int dash = pos;
            advance(1);
            // The adjacent-bracket rule: only a '[' or ']' right after the '-' leaves it to be the
            // next member. Probe: (?x)[a -] holds 'a' and '-', while (?x)[a - ]] is a reversed
            // range.
            if (syntax() != '[' && syntax() != ']') {
                return classRange(low);
            }
            pos = dash;
            quoted = false;
        }
        classItemIsChar = sharesCharSet(low);
        return classSingle(low);
    }

    /** The rest of a range that starts at `low`, with pos just past its '-'. */
    private CodePointTest classRange(int low) {
        skipFiller();
        boolean escaped = syntax() == '\\';
        int high;
        // The index a reversed range is reported from.
        int end;
        if (escapeLetter() == 'u') {
            pos++;
            advance(1);
            int unit = unicodeDigits();
            int afterUnit = pos;
            high = withLowSurrogate(unit);
            // The lone-half rule: a high surrogate that no low one joins is reported at its own
            // escape, whatever was read ahead. Probe: the index for [\\ue000-\\ud800\\u0041].
            end = high == unit ? afterUnit : pos;
        } else {
            high = classCharacter(low);
            // The trailing-filler rule: the report follows the filler after an end written as
            // itself, but not after an escape. Probe: (?x)[z - a ] reports the last blank and
            // (?x)[z - \x41 ] the '1'.
            if (!escaped) {
                skipFiller();
            }
            end = pos;
        }
        if (high < low && high != NAMED_CHARACTER) {
            // The trailing-mark rule: quotation marks after the range do not move the index.
            // Probe: [z-a\Q\E] reports the 'a'.
            while (pattern.startsWith("\\E", end - 2) || pattern.startsWith("\\Q", end - 2)) {
                end -= 2;
            }
            throw syntaxErrorBefore("Illegal character range", end);
        }
        boolean ignoreCase = flagSet(Pattern.CASE_INSENSITIVE);
        // The caseless-range rule: without case every range is wide, even [0-1]. Probe: (?i).
        if (ignoreCase || outsideBmpChars(low, high)) {
            widen();
        }
        CodePointTest range = CodePointTest.between(low, high);
        return ignoreCase ? CodePointTest.caseless(range, flagSet(Pattern.UNICODE_CASE)) : range;
    }

    /**
     * One character of a class, written as itself or as an escape. `low` is the start of the range
     * this character ends, or 0. The missing-end rule: a pattern that stops here reads as U+0000,
     * so [a- is a reversed range and [\00- is an unclosed class, both reported at the very end.
     */
    private int classCharacter(int low) {
        char letter = escapeLetter();
        if (letter == 'v') {
            // As the end of a range \v is always U+000B: [\00-\v] stops there.
            pos++;
            advance(1);
            return 0x0B;
        }
        // Reached only for a range's end; the JVM names these sets a bad range, but not \p.
        if (isSetEscape(letter) && letter != 'p' && letter != 'P') {
            throw syntaxError("Illegal character range", pos + 1);
        }
        boolean escape = syntax() == '\\';
        if (escape) {
            pos++;
        }
        if (atEnd()) {
            throw syntaxError(low > 0 ? "Illegal character range" : "Unclosed character class", pos);
        }
        return escape ? classCodePointEscape() : nextCodePoint();
    }

    /** The char after a backslash that starts an escape at pos, or 0 when none does. */
    private char escapeLetter() {
        return syntax() == '\\' && pos + 1 < pattern.length() ? pattern.charAt(pos + 1) : 0;
    }

    /**
     * Whether a single class character joins the class's shared character set: those below
     * U+0100, except ones with a case partner above U+00FF when Unicode case folding applies.
     */
    private boolean sharesCharSet(int cp) {
        if (cp >= 0x100) {
            return false;
        }
        return !(flagSet(Pattern.CASE_INSENSITIVE) && flagSet(Pattern.UNICODE_CASE) && "IKSiks\u00b5\u00c5\u00e5\u00ff".indexOf(cp) >= 0);
    }

    private CodePointTest classSingle(int cp) {
        if (outsideBmpChars(cp, cp) || !sharesCharSet(cp) && unicodeCased(cp)) {
            widen();
        }
        return CodePointTest.literal(cp, flagSet(Pattern.CASE_INSENSITIVE), flagSet(Pattern.UNICODE_CASE));
    }

    private static boolean isSetEscape(char c) {
        return switch (c) {
            case 'd', 'D', 's', 'S', 'w', 'W', 'h', 'H', 'v', 'V', 'p', 'P' -> true;
            default -> false;
        };
    }

    private CodePointTest classSetEscape(char c) {
        if (c == 'p' || c == 'P') {
            return property();
        }
        advance(1);
        return predefined(c);
    }

    /** A character escape inside a class, where anchors, back references and \R are errors. */
    private int classCodePointEscape() {
        char c = current();
        if (c == 'N') {
            return characterName();
        }
        if (c >= '1' && c <= '9') {
            throw syntaxError("Illegal/unsupported escape sequence", pos);
        }
        return escapedCodePoint();
    }

    // --- Low level ---

    private boolean flagSet(int flag) {
        return (flags & flag) != 0;
    }

    private boolean atEnd() {
        return held < 0 && pos >= pattern.length();
    }

    private char current() {
        assert held < 0 : "a held unit comes before the char at pos";
        return pattern.charAt(pos);
    }

    /**
     * The next char where it can mean more than itself: 0, which means nothing anywhere, at the
     * end, inside a quotation, and while a unit is held, which is only ever a character.
     */
    private char syntax() {
        return held >= 0 || quoted || pos >= pattern.length() ? 0 : pattern.charAt(pos);
    }

    /** Moves past `chars` chars that have been read, and past any quotation marks after them. */
    private void advance(int chars) {
        pos += chars;
        if (mayQuote) {
            passQuoteMarks();
        }
    }

    /** The text from `from` to `to` without its quotation marks; `inQuote` is the state at `from`. */
    private String withoutMarks(int from, int to, boolean inQuote) {
        StringBuilder text = new StringBuilder();
        boolean inside = inQuote;
        for (int i = from; i < to; i++) {
            if (pattern.startsWith(inside ? "\\E" : "\\Q", i)) {
                inside = !inside;
                i++;
            } else {
                text.append(pattern.charAt(i));
            }
        }
        return text.toString();
    }

    private int nextCodePoint() {
        if (held >= 0) {
            int unit = held;
            held = -1;
            return withLowSurrogate(unit);
        }
        int cp = pattern.codePointAt(pos);
        advance(Character.charCount(cp));
        return cp;
    }

    /**
     * Pattern's documentation: \Q quotes all characters until \E. So \Q is a mark outside a
     * quotation and only \E is one inside; a \E outside is left to be refused as an escape. A
     * mark is no part of what is read around it: on the JVM a quantifier, a '^' or a range's
     * '-' reaches across an empty quotation (probe tests/probes/RegexQuoteProbe).
     */
    private void passQuoteMarks() {
        while (pos + 1 < pattern.length() && pattern.charAt(pos) == '\\'
                && pattern.charAt(pos + 1) == (quoted ? 'E' : 'Q')) {
            quoted = !quoted;
            pos += 2;
        }
    }

    /** The value of an ASCII hex digit, or -1; the JVM accepts no other digits in escapes. */
    private static int hexValue(char c) {
        return c < 0x80 ? Character.digit(c, 16) : -1;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isOctal(char c) {
        return c >= '0' && c <= '7';
    }

    private static boolean isFillerSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

    /** In COMMENTS mode, skips whitespace and #-comments up to the end of the line. */
    private void skipFiller() {
        if (flagSet(Pattern.COMMENTS)) {
            skipComments();
        }
    }

    private void skipComments() {
        // Whitespace and '#' in a quotation stand for themselves. A held unit comes before
        // whatever is at pos.
        while (held < 0 && !atEnd() && !quoted) {
            char c = current();
            if (isFillerSpace(c)) {
                advance(1);
            } else if (c == '#') {
                // A comment is ignored to its end, quotation marks included.
                while (!atEnd() && !isCommentEnd(current())) {
                    pos++;
                }
            } else {
                return;
            }
        }
    }

    private boolean isCommentEnd(char c) {
        return flagSet(Pattern.UNIX_LINES) ? c == '\n' : RegexCode.isLineTerminator(c);
    }

    /** A syntax error reported one code point before a char index into the pattern. */
    private PatternSyntaxException syntaxErrorBefore(String description, int index) {
        return new PatternSyntaxException(description, pattern, pattern.codePointCount(0, index) - 1);
    }

    /** A syntax error at a char index into the pattern, reported as a code point index. */
    private PatternSyntaxException syntaxError(String description, int index) {
        return new PatternSyntaxException(description, pattern, pattern.codePointCount(0, index));
    }
}
