import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * The JDK's Deflater and ours, driven by the same calls. After every call the outcome, every
 * getter, the whole output buffer and the buffers' positions must agree.
 */
@SuppressWarnings("deprecation")
final class DeflateTwin {
    interface Subject {
        void setInput(byte[] b, int off, int len);

        void setInput(ByteBuffer b);

        void setDictionary(byte[] b, int off, int len);

        void setDictionary(ByteBuffer b);

        void setLevel(int level);

        void setStrategy(int strategy);

        void finish();

        int deflate(byte[] b, int off, int len, int flush);

        int deflate(ByteBuffer b, int flush);

        Object get(int which);

        void reset();

        void end();
    }

    static final String[] GETTERS = {
        "needsInput", "finished", "getBytesRead", "getBytesWritten", "getTotalIn", "getTotalOut", "getAdler"};

    static Subject jdk(int level, boolean nowrap) {
        var z = new java.util.zip.Deflater(level, nowrap);
        return new Subject() {
            public void setInput(byte[] b, int off, int len) {
                z.setInput(b, off, len);
            }

            public void setInput(ByteBuffer b) {
                z.setInput(b);
            }

            public void setDictionary(byte[] b, int off, int len) {
                z.setDictionary(b, off, len);
            }

            public void setDictionary(ByteBuffer b) {
                z.setDictionary(b);
            }

            public void setLevel(int level) {
                z.setLevel(level);
            }

            public void setStrategy(int strategy) {
                z.setStrategy(strategy);
            }

            public void finish() {
                z.finish();
            }

            public int deflate(byte[] b, int off, int len, int flush) {
                return z.deflate(b, off, len, flush);
            }

            public int deflate(ByteBuffer b, int flush) {
                return z.deflate(b, flush);
            }

            public Object get(int which) {
                return switch (which) {
                    case 0 -> z.needsInput();
                    case 1 -> z.finished();
                    case 2 -> z.getBytesRead();
                    case 3 -> z.getBytesWritten();
                    case 4 -> z.getTotalIn();
                    case 5 -> z.getTotalOut();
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

    static Subject ours(int level, boolean nowrap) {
        var z = new ours.Deflater(level, nowrap);
        return new Subject() {
            public void setInput(byte[] b, int off, int len) {
                z.setInput(b, off, len);
            }

            public void setInput(ByteBuffer b) {
                z.setInput(b);
            }

            public void setDictionary(byte[] b, int off, int len) {
                z.setDictionary(b, off, len);
            }

            public void setDictionary(ByteBuffer b) {
                z.setDictionary(b);
            }

            public void setLevel(int level) {
                z.setLevel(level);
            }

            public void setStrategy(int strategy) {
                z.setStrategy(strategy);
            }

            public void finish() {
                z.finish();
            }

            public int deflate(byte[] b, int off, int len, int flush) {
                return z.deflate(b, off, len, flush);
            }

            public int deflate(ByteBuffer b, int flush) {
                return z.deflate(b, flush);
            }

            public Object get(int which) {
                return switch (which) {
                    case 0 -> z.needsInput();
                    case 1 -> z.finished();
                    case 2 -> z.getBytesRead();
                    case 3 -> z.getBytesWritten();
                    case 4 -> z.getTotalIn();
                    case 5 -> z.getTotalOut();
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

    /** How a buffer argument is made. Both sides get their own, with the same content. */
    enum Buffers { HEAP, SLICE, DIRECT, READ_ONLY }

    static ByteBuffer buffer(Buffers kind, byte[] data, int off, int len) {
        return switch (kind) {
            case HEAP -> ByteBuffer.wrap(data.clone(), off, len);
            case SLICE -> ByteBuffer.wrap(data.clone(), off, len).slice();
            case DIRECT -> ByteBuffer.allocateDirect(data.length).put(data).limit(off + len).position(off);
            case READ_ONLY -> ByteBuffer.wrap(data.clone(), off, len).asReadOnlyBuffer();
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
    private final String made;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private ByteBuffer inA;
    private ByteBuffer inB;
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    long calls;

    int produced;               // bytes deflate returned, or 0 if it threw
    String thrown;              // what the call threw, or null

    DeflateTwin(int level, boolean nowrap) {
        made = "new Deflater(" + level + ", " + nowrap + ")";
        a = jdk(level, nowrap);
        b = ours(level, nowrap);
        compare(made);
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
        int first = 0;
        int second = 0;
        String x = null;
        String y = null;
        try {
            first = action.run(a);
        } catch (Exception | InternalError e) {
            x = describe(e);
        }
        try {
            second = action.run(b);
        } catch (Exception | InternalError e) {
            y = describe(e);
        }
        history.add(name + " -> " + (x == null ? String.valueOf(first) : x));
        if (history.size() > Integer.getInteger("history", 60)) {
            history.removeFirst();
        }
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
        if (inA != null && inA.position() != inB.position()) {
            fail("input position after " + name + ": jdk " + inA.position() + ", ours " + inB.position());
        }
    }

    void fail(String what) {
        throw new Difference(what + "\n  " + made + ", last calls:\n    " + String.join("\n    ", history));
    }

    boolean needsInput() {
        return (boolean) a.get(0);
    }

    boolean finished() {
        return (boolean) a.get(1);
    }

    /** The bytes read so far, or zero once ended. */
    long bytesRead() {
        try {
            return (long) a.get(2);
        } catch (IllegalStateException ended) {
            return 0;
        }
    }

    void setInput(byte[] data, int off, int len) {
        inA = inB = null;
        both("setInput(" + (data == null ? "null" : data.length + "b") + ", " + off + ", " + len + ")", s -> {
            s.setInput(data, off, len);
            return 0;
        });
    }

    void setInput(Buffers kind, byte[] data, int off, int len) {
        var x = buffer(kind, data, off, len);
        var y = buffer(kind, data, off, len);
        inA = inB = null;
        both("setInput(" + kind + " " + data.length + "b, " + off + ", " + len + ")", s -> {
            s.setInput(s == a ? x : y);
            return 0;
        });
        inA = x;
        inB = y;
    }

    /** Gives each side its own buffer, which the caller may go on changing alike. */
    void setInput(ByteBuffer x, ByteBuffer y) {
        inA = inB = null;
        both("setInput(buffer " + x.position() + ".." + x.limit() + ")", s -> {
            s.setInput(s == a ? x : y);
            return 0;
        });
        inA = x;
        inB = y;
    }

    void setDictionary(byte[] data, int off, int len) {
        both("setDictionary(" + data.length + "b, " + off + ", " + len + ")", s -> {
            s.setDictionary(data, off, len);
            return 0;
        });
    }

    void setDictionary(Buffers kind, byte[] data, int off, int len) {
        var x = buffer(kind, data, off, len);
        var y = buffer(kind, data, off, len);
        both("setDictionary(" + kind + " " + data.length + "b, " + off + ", " + len + ")", s -> {
            s.setDictionary(s == a ? x : y);
            return 0;
        });
        if (x.position() != y.position()) {
            fail("dictionary position: jdk " + x.position() + ", ours " + y.position());
        }
    }

    void setLevel(int level) {
        both("setLevel(" + level + ")", s -> {
            s.setLevel(level);
            return 0;
        });
    }

    void setStrategy(int strategy) {
        both("setStrategy(" + strategy + ")", s -> {
            s.setStrategy(strategy);
            return 0;
        });
    }

    void finish() {
        both("finish()", s -> {
            s.finish();
            return 0;
        });
    }

    /** Calls deflate with a fresh buffer of {@code size} bytes and keeps what it wrote. */
    void deflate(int size, int off, int len, int flush) {
        byte[] x = new byte[size];
        byte[] y = new byte[size];
        Arrays.fill(x, (byte) 0x5a);
        Arrays.fill(y, (byte) 0x5a);
        both("deflate(" + size + "b, " + off + ", " + len + ", " + flush + ")",
                s -> s.deflate(s == a ? x : y, off, len, flush));
        if (!Arrays.equals(x, y)) {
            fail("output buffers differ at " + Arrays.mismatch(x, y));
        }
        if (thrown == null) {
            out.write(x, off, produced);
        }
    }

    void deflate(Buffers kind, int size, int off, int len, int flush) {
        byte[] fill = new byte[size];
        Arrays.fill(fill, (byte) 0x5a);
        var x = buffer(kind, fill, off, len);
        var y = buffer(kind, fill, off, len);
        int start = x.position();
        both("deflate(" + kind + " " + size + "b, " + off + ", " + len + ", " + flush + ")",
                s -> s.deflate(s == a ? x : y, flush));
        if (x.position() != y.position()) {
            fail("output position: jdk " + x.position() + ", ours " + y.position());
        }
        if (kind != Buffers.READ_ONLY) {
            var p = x.duplicate().clear();
            var q = y.duplicate().clear();
            if (!p.equals(q)) {
                fail("output buffers differ at " + p.mismatch(q));
            }
        }
        if (thrown == null) {
            byte[] written = new byte[produced];
            x.get(start, written);
            out.writeBytes(written);
        }
    }

    void reset() {
        inA = inB = null;
        both("reset", s -> {
            s.reset();
            return 0;
        });
        if (thrown == null) {
            out.reset();
        }
    }

    void end() {
        inA = inB = null;
        both("end", s -> {
            s.end();
            return 0;
        });
    }
}
