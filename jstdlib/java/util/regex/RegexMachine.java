package java.util.regex;

import java.util.Arrays;

/**
 * Runs RegexCode against a CharSequence. Matching is iterative: alternatives wait on an explicit
 * backtrack stack, and every register write is logged so that resuming an alternative can restore
 * the registers it saw. Only lookarounds recurse, once per nesting level in the pattern.
 */
final class RegexMachine {
    // Backtrack frame kinds; each frame stores its kind last, on top.

    /** pc pos undoMark: resume at pc. */
    private static final int RETRY = 1;
    /** next pos floor undoMark: a greedy repeat gives back one code point, never going below floor. */
    private static final int GIVE_BACK = 2;
    /** star next pos count undoMark: a lazy repeat takes one more code point. */
    private static final int TAKE_MORE = 3;
    /** undoMark: where an atomic group began. */
    private static final int FENCE = 4;

    /** The undo log and backtrack stack of a matcher that has needed neither. */
    private static final int[] NONE = new int[0];
    private static final int INITIAL_LENGTH = 16;

    RegexCode program;
    CharSequence text;
    int[] registers;
    private int[] undo = NONE;
    private int undoTop;
    private int[] stack = NONE;
    private int top;

    int regionStart;
    int regionEnd;
    boolean transparentBounds;
    boolean anchoringBounds = true;

    /** Where the previous match ended, for \G. */
    int previousEnd;
    boolean hitEnd;
    boolean requireEnd;

    /** Code points at or past this index cannot be read. */
    private int limit;
    /** The position a match must end at, or -1 for any. */
    private int requiredEnd;

    RegexMachine(RegexCode program, CharSequence text) {
        usePattern(program);
        this.text = text;
    }

    void usePattern(RegexCode program) {
        this.program = program;
        this.registers = new int[program.registerCount];
    }

    /**
     * Tries a match starting at `start`. On success the group registers hold the spans and the
     * end of the match is returned; otherwise -1.
     */
    int matchAt(int start, boolean wholeRegion) {
        Arrays.fill(registers, 0, 2 * program.groupCount + 2, -1);
        return attempt(start, wholeRegion);
    }

    /** matchAt without clearing the groups first. */
    private int attempt(int start, boolean wholeRegion) {
        limit = regionEnd;
        requiredEnd = wholeRegion ? regionEnd : -1;
        undoTop = 0;
        top = 0;
        int end = run(0, start, -1);
        if (end >= 0) {
            registers[0] = start;
            registers[1] = end;
        }
        return end;
    }

    /**
     * The first match starting at or after `from`, or -1; on success matchAt's state holds. A pattern
     * anchored at the beginning is tried at `from` only. Otherwise starts are tried while a match of
     * the pattern's minimum length still fits, and running out of starts counts as hitting the end.
     * Groups are cleared once, so captures a negative lookaround keeps carry over to later starts.
     */
    int findFrom(int from) {
        if (program.anchored) {
            return matchAt(from, false) >= 0 ? from : -1;
        }
        Arrays.fill(registers, 0, 2 * program.groupCount + 2, -1);
        int first = program.firstChar;
        int last = regionEnd - program.minLength;
        for (int start = from; start <= last; start++) {
            if (first >= 0) {
                start = skipTo(first, start);
                if (start > last) {
                    break;
                }
            }

            // A pattern with surrogates or wide classes never moves a start between the two
            // halves of a pair; a search can still begin there.
            if (start > from && (program.surrogates || program.wideClasses) && splitsPair(start)) {
                continue;
            }
            if (attempt(start, false) >= 0) {
                return start;
            }
        }
        hitEnd = true;
        return -1;
    }

    /** The next index from `start` where `cp` begins, or the region end. */
    private int skipTo(int cp, int start) {
        if (cp < Character.MIN_SUPPLEMENTARY_CODE_POINT) {
            char c = (char) cp;
            while (start < regionEnd && text.charAt(start) != c) {
                start++;
            }
            return start;
        }
        char high = Character.highSurrogate(cp);
        while (start < regionEnd && text.charAt(start) != high) {
            start++;
        }
        return start;
    }

    private int run(int pc, int pos, int endAt) {
        int[] code = program.code;
        int base = top;
        int entryMark = undoTop;
        while (true) {
            switch (code[pc]) {
                case RegexCode.CHAR: {
                    int next = readCodePoint(pos, code[pc + 1]);
                    if (next < 0) {
                        break;
                    }
                    pos = next;
                    pc += 2;
                    continue;
                }
                case RegexCode.EITHER_CASE: {
                    int next = readEitherCase(pos, code[pc + 1]);
                    if (next < 0) {
                        break;
                    }
                    pos = next;
                    pc += 2;
                    continue;
                }
                case RegexCode.TEST: {
                    int next = readTest(pos, code[pc + 1]);
                    if (next < 0) {
                        break;
                    }
                    pos = next;
                    pc += 2;
                    continue;
                }
                case RegexCode.SPLIT:
                    push(code[pc + 1], pos, undoTop, RETRY);
                    pc += 2;
                    continue;
                case RegexCode.JUMP:
                    pc = code[pc + 1];
                    continue;
                case RegexCode.OPEN:
                    set(code[pc + 1], pos);
                    pc += 2;
                    continue;
                case RegexCode.CLOSE:
                    setSpan(2 * code[pc + 1], registers[code[pc + 2]], pos);
                    pc += 3;
                    continue;
                case RegexCode.COUNT_INIT:
                    set(code[pc + 1], 0);
                    pc += 2;
                    continue;
                case RegexCode.LOOP: {
                    int count = registers[code[pc + 1]];
                    int exit = code[pc + 5];
                    if (count < code[pc + 2]) {
                        pc += 6;
                    } else if (count >= code[pc + 3]) {
                        pc = exit;
                    } else if (code[pc + 4] == Rx.GREEDY) {
                        push(exit, pos, undoTop, RETRY);
                        pc += 6;
                    } else {
                        push(pc + 6, pos, undoTop, RETRY);
                        pc = exit;
                    }
                    continue;
                }
                case RegexCode.ITER_START:
                    set(code[pc + 1], pos);
                    pc += 2;
                    continue;
                case RegexCode.LOOP_NEXT: {
                    int head = code[pc + 3];
                    if (pos == registers[code[pc + 2]]) {
                        // An empty iteration would repeat forever, so it ends the loop and keeps
                        // its captures.
                        pc = code[head + 5];
                    } else {
                        int counter = code[pc + 1];
                        set(counter, registers[counter] + 1);
                        pc = head;
                    }
                    continue;
                }
                case RegexCode.STAR: {
                    int next = star(pc, pos);
                    if (next < 0) {
                        break;
                    }
                    pos = next;
                    pc += 6;
                    continue;
                }
                case RegexCode.ATOMIC_BEGIN:
                    push(undoTop, FENCE);
                    pc += 1;
                    continue;
                case RegexCode.ATOMIC_END:
                    dropToFence();
                    pc += 1;
                    continue;
                case RegexCode.LOOK:
                    if (!look(pc, pos)) {
                        break;
                    }
                    pc = code[pc + 5];
                    continue;
                case RegexCode.LOOK_END:
                    if (endAt >= 0 && pos != endAt) {
                        break;
                    }
                    top = base;
                    return pos;
                case RegexCode.ANCHOR:
                    if (!anchor(code[pc + 1], pos)) {
                        break;
                    }
                    pc += 2;
                    continue;
                case RegexCode.BACKREF: {
                    int next = backReference(pc, pos);
                    if (next < 0) {
                        break;
                    }
                    pos = next;
                    pc += 4;
                    continue;
                }
                case RegexCode.ACCEPT:
                    if (requiredEnd >= 0 && pos != requiredEnd) {
                        break;
                    }
                    top = base;
                    return pos;
                default:
                    throw new IllegalStateException("bad regex opcode " + code[pc]);
            }

            // The current path failed: resume the newest alternative.
            resume:
            while (true) {
                if (top == base) {
                    undoTo(entryMark);
                    return -1;
                }
                int kind = stack[top - 1];
                switch (kind) {
                    case FENCE:
                        top -= 2;
                        break;
                    case RETRY:
                        undoTo(stack[top - 2]);
                        pos = stack[top - 3];
                        pc = stack[top - 4];
                        top -= 4;
                        break resume;
                    case GIVE_BACK: {
                        undoTo(stack[top - 2]);
                        int floor = stack[top - 3];
                        int at = stack[top - 4];
                        pc = stack[top - 5];
                        pos = stepBack(at, floor);
                        if (pos > floor) {
                            stack[top - 4] = pos;
                        } else {
                            top -= 5;
                        }
                        break resume;
                    }
                    case TAKE_MORE: {
                        undoTo(stack[top - 2]);
                        int count = stack[top - 3];
                        int at = stack[top - 4];
                        int next = stack[top - 5];
                        int starPc = stack[top - 6];
                        int moved = starOnce(starPc, at);
                        if (moved < 0) {
                            top -= 6;
                            break;
                        }
                        if (count + 1 < code[starPc + 4]) {
                            stack[top - 3] = count + 1;
                            stack[top - 4] = moved;
                        } else {
                            top -= 6;
                        }
                        pc = next;
                        pos = moved;
                        break resume;
                    }
                    default:
                        throw new IllegalStateException("bad backtrack frame " + kind);
                }
            }
        }
    }

    /** A repeat of one code point; returns the position after it or -1. */
    private int star(int pc, int pos) {
        int[] code = program.code;
        int min = code[pc + 3];
        int max = code[pc + 4];
        int mode = code[pc + 5];
        if (mode == Rx.GREEDY && max == Integer.MAX_VALUE) {
            return greedyStar(pc, pos);
        }
        int count = 0;
        if (mode == Rx.LAZY) {
            while (count < min) {
                pos = starOnce(pc, pos);
                if (pos < 0) {
                    return -1;
                }
                count++;
            }
            if (count < max) {
                push(pc, pc + 6, pos, count, undoTop, TAKE_MORE);
            }
            return pos;
        }
        int floor = min == 0 ? pos : -1;
        while (count < max) {
            int next = starOnce(pc, pos);
            if (next < 0) {
                break;
            }
            pos = next;
            count++;
            if (count == min) {
                floor = pos;
            }
        }
        if (count < min) {
            return -1;
        }
        if (mode == Rx.GREEDY && pos > floor) {
            push(pc + 6, pos, floor, undoTop, GIVE_BACK);
        }
        return pos;
    }

    /** star for an unbounded greedy repeat, which takes what it can in one loop. */
    private int greedyStar(int pc, int pos) {
        int[] code = program.code;
        int value = code[pc + 2];
        CodePointTest test = code[pc + 1] == 0 ? null : program.accepts[value];
        for (int i = code[pc + 3]; i > 0; i--) {
            pos = readWithin(pos, test, value);
            if (pos < 0) {
                return -1;
            }
        }

        // A BMP char that is no surrogate is compared here; readWithin takes the rest.
        int floor = pos;
        while (true) {
            if (pos >= limit) {
                hitEnd = true;
                break;
            }
            char c = text.charAt(pos);
            if (Character.isSurrogate(c)) {
                int next = readWithin(pos, test, value);
                if (next < 0) {
                    break;
                }
                pos = next;
            } else if (test == null ? c == value : test.test(c)) {
                pos++;
            } else {
                break;
            }
        }
        if (pos > floor) {
            push(pc + 6, pos, floor, undoTop, GIVE_BACK);
        }
        return pos;
    }

    private int starOnce(int pc, int pos) {
        int[] code = program.code;
        return code[pc + 1] == 0 ? readCodePoint(pos, code[pc + 2]) : readTest(pos, code[pc + 2]);
    }

    /**
     * One code point for an unbounded greedy repeat, which pairs surrogates only inside the limit:
     * a high surrogate just before the limit counts as one char. Reading a pair cut that way hits
     * the end, unless the test is narrow. `value` is the literal when `test` is null, else its index.
     */
    private int readWithin(int pos, CodePointTest test, int value) {
        if (pos >= limit) {
            hitEnd = true;
            return -1;
        }
        char c = text.charAt(pos);
        int cp = c;
        if (Character.isHighSurrogate(c) && pos + 1 < text.length() && Character.isLowSurrogate(text.charAt(pos + 1))) {
            if (pos + 1 < limit) {
                cp = Character.toCodePoint(c, text.charAt(pos + 1));
            } else if (test == null ? !narrowLiteral(value) : !narrowTest(value)) {
                hitEnd = true;
            }
        }
        boolean ok = test == null ? cp == value : test.test(cp);
        return ok ? pos + Character.charCount(cp) : -1;
    }

    /** Whether the JVM reads a literal by char: a BMP character that is not a surrogate. */
    private static boolean narrowLiteral(int cp) {
        return !Character.isSupplementaryCodePoint(cp) && !Character.isSurrogate((char) cp);
    }

    /** Whether `pos` lies between the two halves of a surrogate pair. */
    private boolean splitsPair(int pos) {
        return pos > 0 && pos < text.length() && Character.isLowSurrogate(text.charAt(pos))
                && Character.isHighSurrogate(text.charAt(pos - 1));
    }

    /**
     * How many chars `count` code points span back from `pos`, counted as the JVM counts them. A
     * negative count, once negated, counts forward instead, to the end of the text at most.
     * Integer.MIN_VALUE stays negative when negated and counts nothing.
     */
    private int charsSpanned(int pos, int count) {
        if (count >= 0 || count == Integer.MIN_VALUE) {
            return pos - codePointsBack(pos, count);
        }
        int end = pos;
        for (int i = 0; i < -count && end < text.length(); i++) {
            end += Character.isHighSurrogate(text.charAt(end)) && end + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(end + 1)) ? 2 : 1;
        }
        return end - pos;
    }

    /** The index `count` code points back from `pos`, or 0 if the text starts sooner. */
    private int codePointsBack(int pos, int count) {
        for (int i = 0; i < count && pos > 0; i++) {
            pos = stepBack(pos, 0);
        }
        return pos;
    }

    /** One code point back from `pos`, keeping a surrogate pair whole when it lies above `floor`. */
    private int stepBack(int pos, int floor) {
        if (pos - 2 >= floor && Character.isLowSurrogate(text.charAt(pos - 1))
                && Character.isHighSurrogate(text.charAt(pos - 2))) {
            return pos - 2;
        }
        return pos - 1;
    }

    /**
     * The code point at `pos`, read against the whole text: a surrogate pair that straddles the
     * limit is one code point, which then does not fit.
     */
    private int codePointAt(int pos) {
        char c = text.charAt(pos);
        if (Character.isHighSurrogate(c) && pos + 1 < text.length()) {
            char low = text.charAt(pos + 1);
            if (Character.isLowSurrogate(low)) {
                return Character.toCodePoint(c, low);
            }
        }
        return c;
    }

    private int readCodePoint(int pos, int expected) {
        if (pos >= limit) {
            hitEnd = true;
            return -1;
        }
        int cp = codePointAt(pos);
        int next = pos + Character.charCount(cp);
        if (next > limit) {
            // A BMP literal reads one char, so a pair cut by the limit is just a mismatch.
            if (!narrowLiteral(expected)) {
                hitEnd = true;
            }
            return -1;
        }
        return cp == expected ? next : -1;
    }

    /** A surrogate is no letter, so a pair cut by the limit is just a mismatch. */
    private int readEitherCase(int pos, int lower) {
        if (pos >= limit) {
            hitEnd = true;
            return -1;
        }
        return (text.charAt(pos) | 0x20) == lower ? pos + 1 : -1;
    }

    private boolean narrowTest(int index) {
        return program.tests[index] instanceof CodePointTest.Narrow;
    }

    private int readTest(int pos, int index) {
        if (pos >= limit) {
            hitEnd = true;
            return -1;
        }
        int cp = codePointAt(pos);
        int next = pos + Character.charCount(cp);
        if (next > limit) {
            if (!narrowTest(index)) {
                hitEnd = true;
            }
            return -1;
        }
        return program.accepts[index].test(cp) ? next : -1;
    }

    private boolean look(int pc, int pos) {
        int[] code = program.code;
        boolean negative = code[pc + 1] != 0;
        int mark = undoTop;
        int savedLimit = limit;
        int savedStart = regionStart;
        int savedEnd = regionEnd;
        boolean found = false;
        if (transparentBounds) {
            // Transparent bounds widen the region for everything inside the lookaround.
            if (code[pc + 2] == RegexCode.AHEAD) {
                regionEnd = text.length();
            } else {
                regionStart = 0;
            }
        }
        if (code[pc + 2] == RegexCode.AHEAD) {
            limit = transparentBounds ? text.length() : regionEnd;
            if (negative && pos >= limit) {
                requireEnd = true;
            }
            found = run(pc + 6, pos, -1) >= 0;
        } else {
            int low = transparentBounds ? 0 : regionStart;
            int minLength = code[pc + 3];
            int maxLength = code[pc + 4];
            boolean byCodePoints = code[pc + 2] == RegexCode.BEHIND_BY_CODE_POINTS;
            if (byCodePoints) {
                // Counting stops at the start of the text, so near it a start can come too late
                // for the body to fit; trying it can still read to the end of the input.
                minLength = charsSpanned(pos, minLength);
                maxLength = charsSpanned(pos, maxLength);
            }

            // Wrapping arithmetic, as on the JVM: a huge or negative maximum reaches back to `low`.
            int stop = pos - maxLength;
            // Stepping by chars, a surrogate pair is one code point of the longest length.
            boolean stretch = !byCodePoints && maxLength >= 0;
            for (int start = pos; start >= low && start >= stop; start--) {
                // No body starts inside a pair, as none does in a forward match; the JVM's
                // lookbehind can (fixture RegexLookbehindDocumented).
                if (start > low && start < pos && Character.isLowSurrogate(text.charAt(start))
                        && Character.isHighSurrogate(text.charAt(start - 1))) {
                    if (stretch) {
                        stop--;
                    }
                } else if (start <= pos - minLength && run(pc + 6, start, pos) >= 0) {
                    found = true;
                    break;
                }
            }
        }
        limit = savedLimit;
        regionStart = savedStart;
        regionEnd = savedEnd;

        // A body that matched keeps its captures, even when matching later backtracks past the
        // lookaround. That holds for a negative lookaround too, which then fails.
        if (found) {
            undoTop = mark;
        }
        return found != negative;
    }

    private boolean anchor(int kind, int pos) {
        boolean unix = (kind & RegexCode.UNIX) != 0;
        int lowBound = anchoringBounds ? regionStart : 0;
        int highBound = anchoringBounds ? regionEnd : text.length();
        switch (kind & 0xFF) {
            case RegexCode.BEGIN:
                return pos == lowBound;
            case RegexCode.BEGIN_LINE: {
                if (pos >= highBound) {
                    hitEnd = true;
                    return false;
                }
                if (pos == lowBound) {
                    return true;
                }
                char before = text.charAt(pos - 1);
                if (unix) {
                    return before == '\n';
                }
                return RegexCode.isLineTerminator(before) && !(before == '\r' && text.charAt(pos) == '\n');
            }
            case RegexCode.END_LINE: {
                if (pos >= highBound) {
                    hitEnd = true;
                    requireEnd = true;
                    return true;
                }
                // Before a final line terminator, which counts as reaching the end.
                int left = highBound - pos;
                if (left > (unix ? 1 : 2)) {
                    return false;
                }
                char c = text.charAt(pos);
                boolean matched;
                if (unix) {
                    matched = c == '\n';
                } else if (left == 2) {
                    matched = c == '\r' && text.charAt(pos + 1) == '\n';
                } else {
                    matched = RegexCode.isLineTerminator(c) && !(c == '\n' && pos > 0 && text.charAt(pos - 1) == '\r');
                }
                if (matched) {
                    hitEnd = true;
                    requireEnd = true;
                }
                return matched;
            }
            case RegexCode.END_LINE_MULTI: {
                if (pos >= highBound) {
                    hitEnd = true;
                    requireEnd = true;
                    return true;
                }
                char c = text.charAt(pos);
                if (unix) {
                    return c == '\n';
                }
                if (!RegexCode.isLineTerminator(c)) {
                    return false;
                }
                return !(c == '\n' && pos > 0 && text.charAt(pos - 1) == '\r');
            }
            case RegexCode.END:
                if (pos >= highBound) {
                    hitEnd = true;
                    return true;
                }
                return false;
            case RegexCode.LAST_MATCH:
                return pos == previousEnd;
            case RegexCode.WORD:
                return wordBoundary(pos, (kind & RegexCode.UNICODE) != 0);
            case RegexCode.NOT_WORD:
                return !wordBoundary(pos, (kind & RegexCode.UNICODE) != 0);
            default:
                throw new IllegalStateException("bad anchor " + kind);
        }
    }

    private boolean wordBoundary(int pos, boolean unicode) {
        int low = transparentBounds ? 0 : regionStart;
        int high = transparentBounds ? text.length() : regionEnd;
        if (pos >= high) {
            hitEnd = true;
            requireEnd = true;
        }
        boolean before = pos > low && wordCharBefore(pos, low, unicode);
        boolean after = pos < high && wordCharAt(pos, low, unicode);
        return before != after;
    }

    /** A non-spacing mark belongs to the word of the character it follows. */
    private boolean wordCharAt(int pos, int low, boolean unicode) {
        int cp = Character.codePointAt(text, pos);
        if (Character.getType(cp) == Character.NON_SPACING_MARK) {
            return pos > low && wordCharBefore(pos, low, unicode);
        }
        return wordChar(cp, unicode);
    }

    private boolean wordCharBefore(int pos, int low, boolean unicode) {
        int at = pos - Character.charCount(Character.codePointBefore(text, pos));
        return at >= low && wordCharAt(at, low, unicode);
    }

    private static boolean wordChar(int cp, boolean unicode) {
        return unicode ? RegexProperties.isUnicodeWord(cp) : RegexProperties.isAsciiWord(cp);
    }

    private int backReference(int pc, int pos) {
        int[] code = program.code;
        int group = code[pc + 1];
        if (group > program.groupCount) {
            return -1;
        }
        int start = registers[2 * group];
        int end = registers[2 * group + 1];
        if (start < 0) {
            return -1;
        }

        // A reference longer than the rest of the input reaches the end before comparing.
        if (pos + (end - start) > limit) {
            hitEnd = true;
            return -1;
        }
        if (code[pc + 2] == 0) {
            for (int i = start; i < end; i++) {
                if (text.charAt(i) != text.charAt(pos)) {
                    return -1;
                }
                pos++;
            }
            return pos;
        }
        boolean unicodeCase = code[pc + 3] != 0;
        int i = start;
        while (i < end) {
            if (pos >= limit) {
                hitEnd = true;
                return -1;
            }
            int expected = Character.codePointAt(text, i);
            int actual = codePointAt(pos);
            if (!CodePointTest.sameIgnoringCase(expected, actual, unicodeCase)) {
                return -1;
            }
            i += Character.charCount(expected);
            pos += Character.charCount(actual);
        }
        return pos;
    }

    // --- Registers and the undo log ---

    private void set(int register, int value) {
        if (undoTop + 2 > undo.length) {
            growUndo();
        }
        undo[undoTop++] = register;
        undo[undoTop++] = registers[register];
        registers[register] = value;
    }

    /** Sets a group's two registers, as two calls of set would. */
    private void setSpan(int register, int start, int end) {
        set(register, start);
        set(register + 1, end);
    }

    private void growUndo() {
        undo = Arrays.copyOf(undo, Math.max(INITIAL_LENGTH, undo.length * 2));
    }

    private void undoTo(int mark) {
        while (undoTop > mark) {
            int old = undo[--undoTop];
            registers[undo[--undoTop]] = old;
        }
    }

    // --- The backtrack stack ---

    private void ensureStack(int n) {
        if (top + n > stack.length) {
            stack = Arrays.copyOf(stack, Math.max(INITIAL_LENGTH, stack.length * 2));
        }
    }

    private void push(int a, int kind) {
        ensureStack(2);
        stack[top++] = a;
        stack[top++] = kind;
    }

    private void push(int a, int b, int c, int kind) {
        ensureStack(4);
        stack[top++] = a;
        stack[top++] = b;
        stack[top++] = c;
        stack[top++] = kind;
    }

    private void push(int a, int b, int c, int d, int kind) {
        ensureStack(5);
        stack[top++] = a;
        stack[top++] = b;
        stack[top++] = c;
        stack[top++] = d;
        stack[top++] = kind;
    }

    private void push(int a, int b, int c, int d, int e, int kind) {
        ensureStack(6);
        stack[top++] = a;
        stack[top++] = b;
        stack[top++] = c;
        stack[top++] = d;
        stack[top++] = e;
        stack[top++] = kind;
    }

    /**
     * Ends an atomic group: drops every alternative pushed since its fence, and the fence. What the
     * group captured stays, even when matching later backtracks past the group.
     */
    private void dropToFence() {
        while (true) {
            int kind = stack[--top];
            switch (kind) {
                case FENCE:
                    undoTop = stack[--top];
                    return;
                case RETRY:
                    top -= 3;
                    break;
                case GIVE_BACK:
                    top -= 4;
                    break;
                case TAKE_MORE:
                    top -= 5;
                    break;
                default:
                    throw new IllegalStateException("bad backtrack frame " + kind);
            }
        }
    }
}
