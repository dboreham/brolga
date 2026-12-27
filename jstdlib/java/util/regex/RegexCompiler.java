package java.util.regex;

import java.util.Arrays;

/**
 * Turns an Rx tree into RegexCode. Registers 0 to 2 * groupCount + 1 hold the group spans; after
 * them come one start register per group, then two registers (count and iteration start) per loop.
 */
final class RegexCompiler {
    private static final CodePointTest[] NO_TESTS = new CodePointTest[0];

    private int[] code = new int[16];
    private int length;
    private CodePointTest[] tests = NO_TESTS;
    private int testCount;
    private final int groupCount;
    private int registerCount;

    private RegexCompiler(int groupCount) {
        this.groupCount = groupCount;
        this.registerCount = 3 * groupCount + 2;
    }

    static RegexCode compile(Rx rx, int groupCount, boolean anchored, boolean surrogates,
            boolean wideClasses) {
        RegexCompiler compiler = new RegexCompiler(groupCount);
        compiler.emit(rx);
        compiler.op(RegexCode.ACCEPT);
        return new RegexCode(Arrays.copyOf(compiler.code, compiler.length),
                compiler.resizedTests(compiler.testCount), groupCount, compiler.registerCount, firstChar(rx),
                Rx.startMinLength(rx), anchored, surrogates, wideClasses);
    }

    /** The code point every match of `rx` begins with, or -1. */
    private static int firstChar(Rx rx) {
        return switch (rx) {
            case Rx.Literal l -> l.cp();
            case Rx.Sequence s -> s.items().length == 0 ? -1 : firstChar(s.items()[0]);
            case Rx.Capture c -> firstChar(c.body());
            case Rx.Atomic a -> firstChar(a.body());
            case Rx.Repeat r -> r.min() > 0 ? firstChar(r.body()) : -1;
            default -> -1;
        };
    }

    private void emit(Rx rx) {
        switch (rx) {
            case Rx.Empty e -> {
            }
            case Rx.Literal l -> op(RegexCode.CHAR, l.cp());
            case Rx.One o -> {
                if (o.test() instanceof CodePointTest.Narrow narrow
                        && narrow.accepts() instanceof CodePointTest.EitherCase letter) {
                    op(RegexCode.EITHER_CASE, letter.lower());
                } else {
                    op(RegexCode.TEST, testIndex(o.test()));
                }
            }
            case Rx.Sequence s -> {
                for (Rx item : s.items()) {
                    emit(item);
                }
            }
            case Rx.Choice c -> emitChoice(c.options());
            case Rx.Capture c -> {
                int start = 2 * groupCount + 1 + c.group();
                op(RegexCode.OPEN, start);
                emit(c.body());
                op(RegexCode.CLOSE, c.group(), start);
            }
            case Rx.Repeat r -> emitRepeat(r);
            case Rx.Atomic a -> {
                op(RegexCode.ATOMIC_BEGIN);
                emit(a.body());
                op(RegexCode.ATOMIC_END);
            }
            case Rx.Look l -> {
                boolean ahead = l.direction() == RegexCode.AHEAD;
                int at = op(RegexCode.LOOK, l.negative() ? 1 : 0, l.direction(),
                        ahead ? Rx.minLength(l.body()) : Rx.minCodePoints(l.body()),
                        ahead ? Rx.maxLength(l.body()) : LookBehindLimit.maxLength(l.body()), 0);
                emit(l.body());
                op(RegexCode.LOOK_END);
                code[at + 5] = length;
            }
            case Rx.Anchor a -> op(RegexCode.ANCHOR, a.kind());
            case Rx.BackReference b -> op(RegexCode.BACKREF, b.group(), b.ignoreCase() ? 1 : 0,
                    b.unicodeCase() ? 1 : 0);
            case Rx.LineBreak b -> emitChoice(new Rx[] {
                    new Rx.Sequence(new Rx[] {new Rx.Literal('\r'), new Rx.Literal('\n')}),
                    new Rx.One(RegexProperties::isVerticalSpace)});
        }
    }

    private void emitChoice(Rx[] options) {
        int[] exits = new int[options.length - 1];
        for (int i = 0; i < options.length - 1; i++) {
            int split = op(RegexCode.SPLIT, 0);
            emit(options[i]);
            exits[i] = op(RegexCode.JUMP, 0);
            code[split + 1] = length;
        }
        emit(options[options.length - 1]);
        for (int exit : exits) {
            code[exit + 1] = length;
        }
    }

    private void emitRepeat(Rx.Repeat r) {
        Rx body = r.body();
        if (body instanceof Rx.Literal l) {
            op(RegexCode.STAR, 0, l.cp(), r.min(), r.max(), r.mode());
            return;
        }
        if (body instanceof Rx.One o) {
            op(RegexCode.STAR, 1, testIndex(o.test()), r.min(), r.max(), r.mode());
            return;
        }
        if (r.max() == 0) {
            return;
        }

        // A group of fixed length that always matches empty runs only its mandatory iterations,
        // since one repeat is as good as many. With none, a greedy loop still tries the group's
        // body, which can reach the end of the input, but does not record the group. Possessive
        // loops, loops of at most one iteration, and groups of varying length keep one empty
        // iteration as usual.
        if (r.max() > 1 && body instanceof Rx.Capture c && Rx.maxLength(c) == 0 && Rx.fixedLength(c)
                && r.mode() != Rx.POSSESSIVE) {
            if (r.min() > 0) {
                emit(body);
            } else if (r.mode() == Rx.GREEDY) {
                emitChoice(new Rx[] {c.body(), new Rx.Empty()});
            }
            return;
        }
        if (r.mode() == Rx.POSSESSIVE) {
            // A possessive repeat never backtracks into an earlier iteration, so each one is atomic,
            // and what it captured stays.
            op(RegexCode.ATOMIC_BEGIN);
            emitLoop(new Rx.Atomic(body), r.min(), r.max(), Rx.GREEDY);
            op(RegexCode.ATOMIC_END);
            return;
        }
        // By probe, a body that runs at most once gives its captures back (fixture RegexGroupSpans).
        boolean unit = r.max() > 1 && r.loopsGroup() && Rx.choiceFree(body);
        emitLoop(unit ? keepingCaptures(body, r.capture()) : body, r.min(), r.max(), r.mode());
    }

    /**
     * A choice-free group body made atomic, which changes no match but keeps the captures inside
     * it set once an iteration ends. A capturing group repeated directly is still undone.
     */
    private static Rx keepingCaptures(Rx body, boolean capture) {
        if (capture) {
            Rx.Capture c = (Rx.Capture) body;
            return Rx.hasCapture(c.body()) ? new Rx.Capture(c.group(), new Rx.Atomic(c.body())) : body;
        }
        return Rx.hasCapture(body) ? new Rx.Atomic(body) : body;
    }

    private void emitLoop(Rx body, int min, int max, int mode) {
        if (min == 1 && max == 1) {
            emit(body);
            return;
        }
        int count = registerCount++;
        int start = registerCount++;
        op(RegexCode.COUNT_INIT, count);
        int head = op(RegexCode.LOOP, count, min, max, mode, 0);
        op(RegexCode.ITER_START, start);
        emit(body);
        op(RegexCode.LOOP_NEXT, count, start, head);
        code[head + 5] = length;
    }

    private int testIndex(CodePointTest test) {
        if (testCount == tests.length) {
            tests = resizedTests(Math.max(4, 2 * testCount));
        }
        tests[testCount] = test;
        return testCount++;
    }

    /** The tests in an array of `size`, the current one when it has that size. */
    private CodePointTest[] resizedTests(int size) {
        if (size == tests.length) {
            return tests;
        }
        CodePointTest[] resized = new CodePointTest[size];
        System.arraycopy(tests, 0, resized, 0, testCount);
        return resized;
    }

    /** Appends an instruction and returns its index. The overloads add its operands. */
    private int op(int opcode) {
        if (length == code.length) {
            code = Arrays.copyOf(code, 2 * length);
        }
        code[length] = opcode;
        return length++;
    }

    private int op(int opcode, int a) {
        int at = op(opcode);
        op(a);
        return at;
    }

    private int op(int opcode, int a, int b) {
        int at = op(opcode, a);
        op(b);
        return at;
    }

    private int op(int opcode, int a, int b, int c) {
        int at = op(opcode, a, b);
        op(c);
        return at;
    }

    private int op(int opcode, int a, int b, int c, int d, int e) {
        int at = op(opcode, a, b, c);
        op(d);
        op(e);
        return at;
    }
}
