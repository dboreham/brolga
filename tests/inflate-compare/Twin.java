import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.zip.DataFormatException;

/**
 * The JDK's Inflater and ours, driven by the same calls. After every call the outcome, every
 * getter and the whole output buffer must agree.
 */
final class Twin {
    /** The calls the two have in common. */
    interface Subject {
        void setInput(byte[] b, int off, int len);

        void setDictionary(byte[] b, int off, int len);

        int inflate(byte[] b, int off, int len) throws DataFormatException;

        Object get(int which);

        void reset();

        void end();
    }

    static final String[] GETTERS = {
        "getRemaining", "needsInput", "needsDictionary", "finished", "getBytesRead", "getBytesWritten",
        "getTotalIn", "getTotalOut", "getAdler"};

    @SuppressWarnings("deprecation")
    static Subject jdk(boolean nowrap) {
        var z = new java.util.zip.Inflater(nowrap);
        return new Subject() {
            public void setInput(byte[] b, int off, int len) {
                z.setInput(b, off, len);
            }

            public void setDictionary(byte[] b, int off, int len) {
                z.setDictionary(b, off, len);
            }

            public int inflate(byte[] b, int off, int len) throws DataFormatException {
                return z.inflate(b, off, len);
            }

            public Object get(int which) {
                return switch (which) {
                    case 0 -> z.getRemaining();
                    case 1 -> z.needsInput();
                    case 2 -> z.needsDictionary();
                    case 3 -> z.finished();
                    case 4 -> z.getBytesRead();
                    case 5 -> z.getBytesWritten();
                    case 6 -> z.getTotalIn();
                    case 7 -> z.getTotalOut();
                    default -> z.getAdler();
                };
            }

            public void reset() {
                z.reset();
            }

            public void end() {
                z.end();
            }
        };
    }

    @SuppressWarnings("deprecation")
    static Subject ours(boolean nowrap) {
        var z = new ours.Inflater(nowrap);
        return new Subject() {
            public void setInput(byte[] b, int off, int len) {
                z.setInput(b, off, len);
            }

            public void setDictionary(byte[] b, int off, int len) {
                z.setDictionary(b, off, len);
            }

            public int inflate(byte[] b, int off, int len) throws DataFormatException {
                return z.inflate(b, off, len);
            }

            public Object get(int which) {
                return switch (which) {
                    case 0 -> z.getRemaining();
                    case 1 -> z.needsInput();
                    case 2 -> z.needsDictionary();
                    case 3 -> z.finished();
                    case 4 -> z.getBytesRead();
                    case 5 -> z.getBytesWritten();
                    case 6 -> z.getTotalIn();
                    case 7 -> z.getTotalOut();
                    default -> z.getAdler();
                };
            }

            public void reset() {
                z.reset();
            }

            public void end() {
                z.end();
            }
        };
    }

    /** A difference between the two, with the calls that led to it. */
    static final class Difference extends RuntimeException {
        Difference(String message) {
            super(message);
        }
    }

    private final Subject a;
    private final Subject b;
    private final boolean nowrap;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private byte[] outA = new byte[0];
    private byte[] outB = new byte[0];
    long calls;

    // The outcome of the last call, the same for both.
    int produced;               // bytes inflate returned, or -1 if it threw
    String thrown;              // what the call threw, or null

    Twin(boolean nowrap) {
        this.nowrap = nowrap;
        a = jdk(nowrap);
        b = ours(nowrap);
        compare("new Inflater");
    }

    static String describe(Throwable t) {
        // A helpful NullPointerException message is the JVM's and names its own locals.
        return t instanceof NullPointerException
                ? t.getClass().getName()
                : t.getClass().getName() + ": " + t.getMessage();
    }

    private interface Action {
        int run(Subject s) throws Exception;
    }

    private void both(String name, Action action) {
        calls++;
        int first = -1;
        int second = -1;
        String x = null;
        String y = null;
        try {
            first = action.run(a);
        } catch (Exception e) {
            x = describe(e);
        }
        try {
            second = action.run(b);
        } catch (Exception e) {
            y = describe(e);
        }
        record(name + " -> " + (x == null ? String.valueOf(first) : x));
        if (first != second || (x == null ? y != null : !x.equals(y))) {
            fail("outcome: jdk " + (x == null ? first : x) + ", ours " + (y == null ? second : y));
        }
        produced = first;
        thrown = x;
        compare(name);
    }

    private void compare(String name) {
        for (int i = 0; i < GETTERS.length; i++) {
            Object x;
            Object y;
            try {
                x = a.get(i);
            } catch (RuntimeException e) {
                x = describe(e);
            }
            try {
                y = b.get(i);
            } catch (RuntimeException e) {
                y = describe(e);
            }
            if (!x.equals(y)) {
                fail(GETTERS[i] + " after " + name + ": jdk " + x + ", ours " + y);
            }
        }
    }

    private void record(String line) {
        history.add(line);
        if (history.size() > 40) {
            history.removeFirst();
        }
    }

    private void fail(String what) {
        throw new Difference(what + "\n  nowrap " + nowrap + ", last calls:\n    " + String.join("\n    ", history));
    }

    Object get(int which) {
        return a.get(which);
    }

    int remaining() {
        return (int) a.get(0);
    }

    boolean needsInput() {
        return (boolean) a.get(1);
    }

    boolean needsDictionary() {
        return (boolean) a.get(2);
    }

    boolean finished() {
        return (boolean) a.get(3);
    }

    void setInput(byte[] data, int off, int len) {
        both("setInput(" + (data == null ? "null" : data.length + "b") + ", " + off + ", " + len + ")", s -> {
            s.setInput(data, off, len);
            return 0;
        });
    }

    void setDictionary(byte[] data, int off, int len) {
        both("setDictionary(" + (data == null ? "null" : data.length + "b") + ", " + off + ", " + len + ")", s -> {
            s.setDictionary(data, off, len);
            return 0;
        });
    }

    /** Calls inflate with a fresh buffer of {@code size} bytes. */
    byte[] inflate(int size, int off, int len) {
        if (outA.length != size) {
            outA = new byte[size];
            outB = new byte[size];
        } else {
            Arrays.fill(outA, (byte) 0x5a);
            Arrays.fill(outB, (byte) 0x5a);
        }
        byte[] x = outA;
        byte[] y = outB;
        both("inflate(" + size + "b, " + off + ", " + len + ")", s -> s.inflate(s == a ? x : y, off, len));
        if (!Arrays.equals(x, y)) {
            fail("output buffers differ at " + Arrays.mismatch(x, y));
        }
        return x;
    }

    void inflateNull() {
        both("inflate(null)", s -> s.inflate(null, 0, 0));
    }

    void reset() {
        both("reset", s -> {
            s.reset();
            return 0;
        });
    }

    void end() {
        both("end", s -> {
            s.end();
            return 0;
        });
    }
}
