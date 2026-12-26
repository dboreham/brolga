import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/// What InflaterInputStream.skip does where the documentation leaves it open. No part looks at
/// the array or the length that read is given.
///
/// Part 1: a negative count, a closed stream, both, and a count of 0.
/// Part 2: what a read that gives fewer bytes, 0 or -1 means for the skip.
/// Part 3: which methods of a subclass and of the source a skip calls.
/// Part 4: available() after the end was met, and after later reads that gave bytes.
/// Part 5: what a read that throws leaves behind.
///
/// Run: java tests/probes/InflaterStreamSkip.java
public class InflaterStreamSkip {
    static final StringBuilder LOG = new StringBuilder();

    static byte[] hex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    // "Hello, hello, hello, world!", zlib
    static final byte[] HELLO = hex("789cf348cdc9c9d751c840a1caf38b72521401829a094a");

    interface Call {
        Object run() throws Exception;
    }

    static void call(String name, Call c) {
        LOG.setLength(0);
        String r;
        try {
            r = String.valueOf(c.run());
        } catch (Throwable e) {
            r = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(name + " -> " + r + "  { " + LOG + "}");
    }

    static final int THROW = -1000, UNCHECKED = -1001, ERROR = -1002;

    /** Answers read(byte[], int, int) from a script, and logs every method a skip might call. */
    static class Scripted extends InflaterInputStream {
        int[] script = {};
        int next;

        Scripted(int... s) {
            super(new Source(new byte[0], 1), new Inflater(), 16);
            script = s;
        }

        Scripted script(int... s) {
            script = s;
            next = 0;
            return this;
        }

        String left() {
            return "left " + (script.length - next);
        }

        @Override
        public int read() throws IOException {
            LOG.append("read() ");
            return super.read();
        }

        @Override
        public int read(byte[] b) throws IOException {
            LOG.append("read(b) ");
            return super.read(b);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            LOG.append("read3@" + off);
            if (next == script.length) {
                throw new IllegalStateException("script ended");
            }
            int a = script[next++];
            if (a == THROW) {
                throw new IOException("read failed");
            }
            if (a == UNCHECKED) {
                throw new UnsupportedOperationException("unchecked");
            }
            if (a == ERROR) {
                throw new AssertionError("an error");
            }
            LOG.append("=" + a + " ");
            return a;
        }

        @Override
        public int available() throws IOException {
            LOG.append("available() ");
            return super.available();
        }

        @Override
        protected void fill() throws IOException {
            LOG.append("fill() ");
            super.fill();
        }

        @Override
        public void close() throws IOException {
            LOG.append("close() ");
            super.close();
        }
    }

    /** Gives at most piece bytes a read, fails once at a chosen position, and logs its calls. */
    static final class Source extends InputStream {
        final ByteArrayInputStream data;
        final int piece;
        int failAt = -1;
        int taken;

        Source(byte[] bytes, int piece) {
            data = new ByteArrayInputStream(bytes);
            this.piece = piece;
        }

        @Override
        public int read() {
            LOG.append("src.read() ");
            return data.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (taken == failAt) {
                failAt = -1;
                throw new IOException("source failed");
            }
            if (failAt > taken) {
                len = Math.min(len, failAt - taken);
            }
            int n = data.read(b, off, Math.min(len, piece));
            taken += Math.max(n, 0);
            return n;
        }

        @Override
        public long skip(long n) {
            LOG.append("src.skip() ");
            return data.skip(n);
        }

        @Override
        public int available() {
            LOG.append("src.available() ");
            return data.available();
        }
    }

    static void arguments() throws Exception {
        System.out.println("== 1: arguments and closed");
        Scripted s = new Scripted();
        call("open -1", () -> s.skip(-1));
        call("open min", () -> s.skip(Long.MIN_VALUE));
        call("open 0", () -> s.skip(0));
        s.close();
        call("closed -1", () -> s.skip(-1));
        call("closed min", () -> s.skip(Long.MIN_VALUE));
        call("closed 0", () -> s.skip(0));
        call("closed 1", () -> s.script(1).skip(1));
        call("closed max", () -> s.script(-1).skip(Long.MAX_VALUE));
        GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(
                hex("1f8b08000000000000000300000000000000000000")));
        g.close();
        call("closed gzip -1", () -> g.skip(-1));
        call("closed gzip 0", () -> g.skip(0));
        call("closed gzip 1", () -> g.skip(1));
    }

    static void ends() {
        System.out.println("== 2: fewer, 0, end");
        for (int[] script : new int[][] {
            {1, 1, 1, 1, 1}, {4, 4, 2}, {3, 0, 5, 2}, {0, 5, 5}, {0, 0, 0, 10}, {3, -1, 5}, {10, 5}
        }) {
            Scripted s = new Scripted(script);
            call("skip 10 of " + java.util.Arrays.toString(script), () -> s.skip(10) + ", " + s.left());
            call("available", s::available);
        }
    }

    static void calls() {
        System.out.println("== 3: calls");
        call("plain stream", () -> {
            Source src = new Source(HELLO, 100);
            InflaterInputStream in = new InflaterInputStream(src) {
                @Override
                public int read() throws IOException {
                    LOG.append("read() ");
                    return super.read();
                }

                @Override
                public int available() throws IOException {
                    LOG.append("available() ");
                    return super.available();
                }
            };
            return in.skip(1000);
        });
        call("source one byte a read", () -> new InflaterInputStream(new Source(HELLO, 1)).skip(1000));
    }

    static void available() {
        System.out.println("== 4: available after the end");
        Scripted s = new Scripted(-1);
        call("skip 5 of end", () -> s.skip(5));
        call("skip 4 of 4", () -> s.script(4).skip(4));
        call("available", s::available);
        call("skip 0", () -> s.skip(0));
        call("available", s::available);
        call("skip 3 of 0", () -> s.script(0, 3).skip(3) + ", " + s.left());
        call("available", s::available);
    }

    static void failures() {
        System.out.println("== 5: a read that throws");
        for (int kind : new int[] {THROW, UNCHECKED, ERROR}) {
            Scripted s = new Scripted(5, kind);
            call("skip 10", () -> s.skip(10));
            call("available", s::available);
            call("skip 10 again", () -> s.script(4, 4, 2).skip(10) + ", " + s.left());
        }
        for (int at : new int[] {4, 10, 16}) {
            Source src = new Source(HELLO, 100);
            src.failAt = at;
            InflaterInputStream in = new InflaterInputStream(src);
            call("source fails at " + at + ", skip", () -> in.skip(1000));
            call("available", in::available);
            call("then skip", () -> in.skip(1000));
            call("available", in::available);
        }
    }

    public static void main(String[] args) throws Exception {
        arguments();
        ends();
        calls();
        available();
        failures();
    }
}
