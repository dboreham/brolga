import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.function.IntBinaryOperator;

/**
 * The JDK's InflaterInputStream or GZIPInputStream and ours, over equal sources, driven by the
 * same calls. After every call the outcome, the protected state and the calls made on the source
 * must agree.
 */
final class StreamTwin {
    /** A source that returns what it is told to, and records the calls made on it. */
    static final class Source extends InputStream {
        private final ByteArrayInputStream data;
        private final IntBinaryOperator chunk;      // (call number, asked) -> most to return
        private final int failAt;                   // the position that throws, or -1
        private final StringBuilder log = new StringBuilder();
        private int pos;
        private int calls;
        private boolean failed;

        Source(byte[] data, IntBinaryOperator chunk, int failAt) {
            this.data = new ByteArrayInputStream(data);
            this.chunk = chunk;
            this.failAt = failAt;
        }

        private void fail() throws IOException {
            if (failAt >= 0 && pos >= failAt && !failed) {
                failed = true;
                throw new IOException("the source failed");
            }
        }

        @Override
        public int read() throws IOException {
            log.append("r;");
            fail();
            int b = data.read();
            if (b >= 0) pos++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            log.append("r(").append(off).append(',').append(len).append(");");
            fail();
            int n = data.read(b, off, Math.min(len, chunk.applyAsInt(calls++, len)));
            if (n > 0) pos += n;
            return n;
        }

        @Override
        public int available() {
            log.append("available;");
            return data.available();
        }

        @Override
        public long skip(long n) {
            log.append("skip(").append(n).append(");");
            return data.skip(n);
        }

        @Override
        public void close() throws IOException {
            log.append("close;");
        }

        String drain() {
            String s = log.toString();
            log.setLength(0);
            return s;
        }
    }

    /** The calls the two streams have in common, and their protected state. */
    interface Subject {
        InputStream stream();

        String state();

        void dictionary(byte[] dictionary);
    }

    private static String inflaterState(java.util.zip.Inflater z) {
        String s = z.getRemaining() + " " + z.needsInput() + " " + z.needsDictionary() + " " + z.finished();
        try {
            return s + " " + z.getBytesRead() + " " + z.getBytesWritten() + " " + z.getAdler();
        } catch (IllegalStateException e) {
            return s + " closed";
        }
    }

    private static String inflaterState(ours.Inflater z) {
        String s = z.getRemaining() + " " + z.needsInput() + " " + z.needsDictionary() + " " + z.finished();
        try {
            return s + " " + z.getBytesRead() + " " + z.getBytesWritten() + " " + z.getAdler();
        } catch (IllegalStateException e) {
            return s + " closed";
        }
    }

    static final class JdkInflate extends java.util.zip.InflaterInputStream implements Subject {
        JdkInflate(InputStream in, java.util.zip.Inflater inflater, int size) {
            super(in, inflater, size);
        }

        public InputStream stream() {
            return this;
        }

        public String state() {
            return "len " + len + " " + inflaterState(inf);
        }

        public void dictionary(byte[] dictionary) {
            inf.setDictionary(dictionary);
        }
    }

    static final class OursInflate extends ours.InflaterInputStream implements Subject {
        OursInflate(InputStream in, ours.Inflater inflater, int size) {
            super(in, inflater, size);
        }

        public InputStream stream() {
            return this;
        }

        public String state() {
            return "len " + len + " " + inflaterState(inf);
        }

        public void dictionary(byte[] dictionary) {
            inf.setDictionary(dictionary);
        }
    }

    static final class JdkGzip extends java.util.zip.GZIPInputStream implements Subject {
        JdkGzip(InputStream in, int size) throws IOException {
            super(in, size);
        }

        public InputStream stream() {
            return this;
        }

        public String state() {
            return "len " + len + " eos " + eos + " crc " + crc.getValue() + " " + inflaterState(inf);
        }

        public void dictionary(byte[] dictionary) {
            inf.setDictionary(dictionary);
        }
    }

    static final class OursGzip extends ours.GZIPInputStream implements Subject {
        OursGzip(InputStream in, int size) throws IOException {
            super(in, size);
        }

        public InputStream stream() {
            return this;
        }

        public String state() {
            return "len " + len + " eos " + eos + " crc " + crc.getValue() + " " + inflaterState(inf);
        }

        public void dictionary(byte[] dictionary) {
            inf.setDictionary(dictionary);
        }
    }

    private final Source sourceA;
    private final Source sourceB;
    private Subject a;
    private Subject b;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final String setup;
    long calls;

    /** What the last call did, the same for both. */
    long produced;
    String thrown;

    private StreamTwin(Source sourceA, Source sourceB, String setup) {
        this.sourceA = sourceA;
        this.sourceB = sourceB;
        this.setup = setup;
    }

    /** A gzip pair, or one whose constructors both threw the same. {@link #open} tells which. */
    static StreamTwin gzip(byte[] data, IntBinaryOperator chunk, int failAt, int size) {
        var t = new StreamTwin(new Source(data, chunk, failAt), new Source(data, chunk, failAt),
                "GZIPInputStream size " + size + " fail " + failAt + " data " + Inputs.hex(data));
        t.both("new", s -> {
            if (s == 0) t.a = new JdkGzip(t.sourceA, size);
            else t.b = new OursGzip(t.sourceB, size);
            return 0;
        });
        return t;
    }

    static StreamTwin inflate(byte[] data, boolean nowrap, IntBinaryOperator chunk, int failAt, int size) {
        var t = new StreamTwin(new Source(data, chunk, failAt), new Source(data, chunk, failAt),
                "InflaterInputStream nowrap " + nowrap + " size " + size + " fail " + failAt + " data " + Inputs.hex(data));
        t.a = new JdkInflate(t.sourceA, new java.util.zip.Inflater(nowrap), size);
        t.b = new OursInflate(t.sourceB, new ours.Inflater(nowrap), size);
        return t;
    }

    boolean open() {
        return a != null;
    }

    private interface Action {
        long run(int side) throws Exception;
    }

    private void both(String name, Action action) {
        calls++;
        long first = -2;
        long second = -2;
        String x = null;
        String y = null;
        try {
            first = action.run(0);
        } catch (Exception e) {
            x = Twin.describe(e);
        }
        try {
            second = action.run(1);
        } catch (Exception e) {
            y = Twin.describe(e);
        }
        String log = sourceA.drain();
        history.add(name + " -> " + (x == null ? String.valueOf(first) : x) + "  [" + log + "]");
        if (history.size() > 30) history.removeFirst();
        if (first != second || (x == null ? y != null : !x.equals(y))) {
            fail("outcome: jdk " + (x == null ? first : x) + ", ours " + (y == null ? second : y));
        }
        produced = first;
        thrown = x;
        String other = sourceB.drain();
        if (!log.equals(other)) fail("source calls: jdk " + log + ", ours " + other);
        if (a != null) {
            String p = a.state();
            String q = b.state();
            if (!p.equals(q)) fail("state: jdk " + p + ", ours " + q);
        }
    }

    private void fail(String what) {
        throw new Twin.Difference(what + "\n  " + setup + "\n    " + String.join("\n    ", history));
    }

    private Subject side(int s) {
        return s == 0 ? a : b;
    }

    void read() {
        both("read()", s -> side(s).stream().read());
    }

    /** Reads into a fresh buffer of {@code length} bytes, or none. */
    void read(int length, int off, int len) {
        byte[] x = length < 0 ? null : new byte[length];
        byte[] y = length < 0 ? null : new byte[length];
        both("read(" + length + "b, " + off + ", " + len + ")", s -> side(s).stream().read(s == 0 ? x : y, off, len));
        if (!Arrays.equals(x, y)) fail("output differs at " + Arrays.mismatch(x, y));
    }

    void skip(long n) {
        both("skip(" + n + ")", s -> side(s).stream().skip(n));
    }

    void available() {
        both("available", s -> side(s).stream().available());
    }

    void close() {
        both("close", s -> {
            side(s).stream().close();
            return 0;
        });
    }

    void dictionary(byte[] dictionary) {
        both("setDictionary", s -> {
            side(s).dictionary(dictionary);
            return 0;
        });
    }

    void marks() {
        both("markSupported", s -> side(s).stream().markSupported() ? 1 : 0);
        both("mark", s -> {
            side(s).stream().mark(10);
            return 0;
        });
        both("reset", s -> {
            side(s).stream().reset();
            return 0;
        });
    }

    /** Reads with one size until the end or an exception, then calls once more. */
    void readAll(int size) {
        if (!open()) return;
        for (int steps = 0; ; steps++) {
            read(size, 0, size);
            if (thrown != null || produced < 0) break;
            if (steps > 20_000_000) fail("no end");
        }
        read(size, 0, size);
        available();
        close();
    }
}
