package java.util.regex;

/**
 * A compiled pattern: a flat instruction array that RegexMachine runs. Each instruction is an
 * opcode followed by a fixed number of operands; jump targets are indices into the array.
 */
final class RegexCode {
    // Opcodes, each listed with its operands.

    /** cp: one exact code point. */
    static final int CHAR = 0;
    /** test: one code point accepted by tests[test]. */
    static final int TEST = 1;
    /** alt: continue at the next instruction, and on failure at alt. */
    static final int SPLIT = 2;
    /** target. */
    static final int JUMP = 3;
    /** reg: remember where a group starts, in register reg. */
    static final int OPEN = 4;
    /** group reg: set the group's span from register reg to the current position. */
    static final int CLOSE = 5;
    /** count: zero a loop's iteration count. */
    static final int COUNT_INIT = 6;
    /** count min max mode exit: decide whether a loop runs its body again; the body follows. */
    static final int LOOP = 7;
    /** start: record where a loop iteration starts. */
    static final int ITER_START = 8;
    /** count start head: end of a loop body; an empty iteration leaves the loop. */
    static final int LOOP_NEXT = 9;
    /** isTest value min max mode: a repeat of one code point. */
    static final int STAR = 10;
    /** Starts an atomic group. */
    static final int ATOMIC_BEGIN = 11;
    /** Ends an atomic group: its alternatives are dropped. */
    static final int ATOMIC_END = 12;
    /**
     * negative direction minLength maxLength next: a lookaround whose body follows. Direction is
     * AHEAD, BEHIND, or BEHIND_BY_CODE_POINTS. A lookbehind's lengths are in code points: the
     * last measures both back from the position, BEHIND only the longest.
     */
    static final int LOOK = 13;
    static final int AHEAD = 0;
    static final int BEHIND = 1;
    static final int BEHIND_BY_CODE_POINTS = 2;
    /** End of a lookaround body. */
    static final int LOOK_END = 14;
    /** kind: a zero-width assertion. */
    static final int ANCHOR = 15;
    /** group ignoreCase unicodeCase. */
    static final int BACKREF = 16;
    /** The match succeeds. */
    static final int ACCEPT = 17;
    /** lower: one ASCII letter in either case, read as a BMP literal is. */
    static final int EITHER_CASE = 18;

    // Anchor kinds. UNIX and UNICODE are modifier bits.

    static final int BEGIN = 1;
    static final int BEGIN_LINE = 2;
    static final int END_LINE = 3;
    static final int END_LINE_MULTI = 4;
    static final int END = 5;
    static final int LAST_MATCH = 6;
    static final int WORD = 7;
    static final int NOT_WORD = 8;
    static final int UNIX = 0x100;
    static final int UNICODE = 0x200;

    final int[] code;
    final CodePointTest[] tests;
    /** What each of `tests` accepts, without its Narrow wrapper, so that one read costs one call. */
    final CodePointTest[] accepts;
    final int groupCount;
    final int registerCount;

    /** The code point every match starts with, or -1 when there is none. */
    final int firstChar;
    /** The fewest chars the start loop assumes a match spans; see Rx.startMinLength. */
    final int minLength;
    /** Whether the pattern starts with a bare \A, or ^ without MULTILINE, outside any group. */
    final boolean anchored;
    /** Whether the pattern's text contains surrogates, which changes how the JVM steps through text. */
    final boolean surrogates;
    /** Whether the pattern has a class the JVM matches by code point; see RegexParser.widen. */
    final boolean wideClasses;

    RegexCode(int[] code, CodePointTest[] tests, int groupCount, int registerCount, int firstChar, int minLength,
            boolean anchored, boolean surrogates, boolean wideClasses) {
        this.code = code;
        this.tests = tests;
        this.accepts = unwrapped(tests);
        this.groupCount = groupCount;
        this.registerCount = registerCount;
        this.firstChar = firstChar;
        this.minLength = minLength;
        this.anchored = anchored;
        this.surrogates = surrogates;
        this.wideClasses = wideClasses;
    }

    /** `tests` without their Narrow wrappers, or `tests` itself when none has one. */
    private static CodePointTest[] unwrapped(CodePointTest[] tests) {
        CodePointTest[] accepts = tests;
        for (int i = 0; i < tests.length; i++) {
            if (tests[i] instanceof CodePointTest.Narrow narrow) {
                if (accepts == tests) {
                    accepts = new CodePointTest[tests.length];
                    System.arraycopy(tests, 0, accepts, 0, tests.length);
                }
                accepts[i] = narrow.accepts();
            }
        }
        return accepts;
    }

    /** Line terminators outside UNIX_LINES mode. */
    static boolean isLineTerminator(int c) {
        return c == '\n' || c == '\r' || c == 0x85 || c == 0x2028 || c == 0x2029;
    }
}
