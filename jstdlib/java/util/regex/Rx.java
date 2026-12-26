package java.util.regex;

import java.util.List;

/** A parsed regular expression: the tree RegexParser builds and RegexCompiler turns into code. */
sealed interface Rx {
    int GREEDY = 0;
    int LAZY = 1;
    int POSSESSIVE = 2;

    /** Matches the empty string. */
    record Empty() implements Rx {
    }

    /** One code point from a set. */
    record One(CodePointTest test) implements Rx {
    }

    /** One exact code point. */
    record Literal(int cp) implements Rx {
    }

    record Sequence(List<Rx> items) implements Rx {
    }

    record Choice(List<Rx> options) implements Rx {
    }

    record Capture(int group, Rx body) implements Rx {
    }

    /**
     * `body` repeated min to max times. `group` says the body was written in parentheses and
     * `open` that the count had no upper bound; only the lookbehind length check reads them.
     * `capture` says the body is a capturing group itself, not one inside other parentheses.
     */
    record Repeat(Rx body, int min, int max, int mode, boolean group, boolean open, boolean capture)
            implements Rx {

        /** Whether the JVM loops over the body as a group rather than as a single item. */
        boolean loopsGroup() {
            return group && !(body instanceof Atomic || body instanceof Look) || body instanceof Capture;
        }
    }

    record Atomic(Rx body) implements Rx {
    }

    /** `direction` is RegexCode.AHEAD, BEHIND or BEHIND_BY_CODE_POINTS. */
    record Look(Rx body, int direction, boolean negative) implements Rx {
    }

    /** A zero-width test; `kind` is one of the RegexCode anchor constants. */
    record Anchor(int kind) implements Rx {
    }

    record BackReference(int group, boolean ignoreCase, boolean unicodeCase) implements Rx {
    }

    /** \R: a line break sequence, \r\n or one vertical space character. */
    record LineBreak() implements Rx {
    }

    /**
     * Whether the JVM treats every match of `rx` as the same length. A lookbehind's group loops
     * and the compiler's handling of empty group loops depend on it; \R counts as fixed.
     */
    static boolean fixedLength(Rx rx) {
        return switch (rx) {
            case Choice c -> false;
            case BackReference b -> false;
            case Repeat r -> r.min() == r.max() && fixedLength(r.body());
            case Sequence s -> allFixedLength(s.items());
            case Capture c -> fixedLength(c.body());
            case Atomic a -> fixedLength(a.body());
            case Empty e -> true;
            case One o -> true;
            case Literal l -> true;
            case Look l -> true;
            case Anchor a -> true;
            case LineBreak b -> true;
        };
    }

    /**
     * Whether `rx` makes no choices: no alternation and no repeat with a variable count, except
     * inside a lookaround. The JVM matches a repeated group like this as one unit, so captures
     * set inside an iteration stay set when the repeat later gives it back or fails.
     */
    static boolean choiceFree(Rx rx) {
        return switch (rx) {
            case Choice _ -> false;
            case Repeat r -> r.min() == r.max() && choiceFree(r.body());
            case Sequence s -> allChoiceFree(s.items());
            case Capture c -> choiceFree(c.body());
            case Atomic a -> choiceFree(a.body());
            default -> true;
        };
    }

    static boolean hasCapture(Rx rx) {
        return switch (rx) {
            case Capture c -> true;
            case Sequence s -> anyCapture(s.items());
            case Choice c -> anyCapture(c.options());
            case Repeat r -> hasCapture(r.body());
            case Atomic a -> hasCapture(a.body());
            case Look l -> hasCapture(l.body());
            default -> false;
        };
    }

    private static boolean allFixedLength(List<Rx> items) {
        for (Rx item : items) {
            if (!fixedLength(item)) {
                return false;
            }
        }
        return true;
    }

    private static boolean allChoiceFree(List<Rx> items) {
        for (Rx item : items) {
            if (!choiceFree(item)) {
                return false;
            }
        }
        return true;
    }

    private static boolean anyCapture(List<Rx> items) {
        for (Rx item : items) {
            if (hasCapture(item)) {
                return true;
            }
        }
        return false;
    }

    /** The fewest chars a match of `rx` spans. */
    static int minLength(Rx rx) {
        return fewest(rx, true);
    }

    /** The fewest code points a match of `rx` spans, the unit a lookbehind's lengths are in. */
    static int minCodePoints(Rx rx) {
        return fewest(rx, false);
    }

    private static int fewest(Rx rx, boolean chars) {
        return switch (rx) {
            case Empty e -> 0;
            case One o -> 1;
            case Literal l -> chars ? Character.charCount(l.cp()) : 1;
            case Sequence s -> {
                int total = 0;
                for (Rx item : s.items()) {
                    total = saturatingAdd(total, fewest(item, chars));
                }
                yield total;
            }
            case Choice c -> {
                int least = Integer.MAX_VALUE;
                for (Rx option : c.options()) {
                    least = Math.min(least, fewest(option, chars));
                }
                yield least;
            }
            case Capture c -> fewest(c.body(), chars);
            case Repeat r -> saturatingMultiply(fewest(r.body(), chars), r.min());
            case Atomic a -> fewest(a.body(), chars);
            case Look l -> 0;
            case Anchor a -> 0;
            case BackReference b -> 0;
            case LineBreak b -> 1;
        };
    }

    /** The most chars a match of `rx` spans, or Integer.MAX_VALUE when it has no bound. */
    static int maxLength(Rx rx) {
        return switch (rx) {
            case Empty e -> 0;
            case One o -> 2;
            case Literal l -> Character.charCount(l.cp());
            case Sequence s -> {
                int total = 0;
                for (Rx item : s.items()) {
                    total = saturatingAdd(total, maxLength(item));
                }
                yield total;
            }
            case Choice c -> {
                int most = 0;
                for (Rx option : c.options()) {
                    most = Math.max(most, maxLength(option));
                }
                yield most;
            }
            case Capture c -> maxLength(c.body());
            case Repeat r -> r.max() == 0 ? 0 : saturatingMultiply(maxLength(r.body()), r.max());
            case Atomic a -> maxLength(a.body());
            case Look l -> 0;
            case Anchor a -> 0;
            case BackReference b -> Integer.MAX_VALUE;
            case LineBreak b -> 2;
        };
    }

    /**
     * The minimum length the JVM's start loop assumes, which can be less than the true minimum.
     * Counting stops at a greedy or lazy repeat of a group whose length varies, and the rest of
     * the pattern is dropped. A stop stays inside an alternation branch, an atomic group or a
     * repeat body, which then contributes what it counted before the stop. A literal outside a
     * run of literals counts as one char, even a supplementary one.
     */
    static int startMinLength(Rx rx) {
        return countMin(rx).length();
    }

    record MinCount(int length, boolean stopped) {
    }

    private static MinCount countMin(Rx rx) {
        return switch (rx) {
            case Sequence s -> {
                int length = 0;
                List<Rx> items = s.items();
                for (int i = 0; i < items.size(); i++) {
                    Rx item = items.get(i);
                    boolean inRun = item instanceof Literal
                            && (i > 0 && items.get(i - 1) instanceof Literal
                                    || i + 1 < items.size() && items.get(i + 1) instanceof Literal);
                    MinCount count = inRun ? new MinCount(minLength(item), false) : countMin(item);
                    length = saturatingAdd(length, count.length());
                    if (count.stopped()) {
                        yield new MinCount(length, true);
                    }
                }
                yield new MinCount(length, false);
            }
            case Capture c -> countMin(c.body());
            case Choice c -> {
                int least = Integer.MAX_VALUE;
                for (Rx option : c.options()) {
                    least = Math.min(least, countMin(option).length());
                }
                yield new MinCount(least, false);
            }
            case Atomic a -> new MinCount(countMin(a.body()).length(), false);
            case Literal l -> new MinCount(1, false);
            case Repeat r -> {
                boolean optional = r.min() == 0 && r.max() == 1;
                if (r.loopsGroup() && !optional && r.mode() != POSSESSIVE && !fixedLength(r.body())) {
                    yield new MinCount(0, true);
                }
                yield new MinCount(saturatingMultiply(countMin(r.body()).length(), r.min()), false);
            }
            default -> new MinCount(minLength(rx), false);
        };
    }

    private static int saturatingAdd(int a, int b) {
        long sum = (long) a + b;
        return sum >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    private static int saturatingMultiply(int a, int b) {
        long product = (long) a * b;
        return product >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) product;
    }
}
