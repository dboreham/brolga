import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/// What InputStream.skip does where the documentation leaves it open. No part looks at the length
/// that read is given.
///
/// Part 1: a count of 0 and below.
/// Part 2: which methods a skip calls, at which offset, and what it answers for fewer bytes, 0 and
/// -1.
/// Part 3: whether reads of one skip, and of two skips, are given the same array.
/// Part 4: what a read that throws leaves behind.
/// Part 5: a stream that only has read(), whose read fails once.
///
/// Run: java tests/probes/InputStreamSkip.java
public class InputStreamSkip {
    static final StringBuilder LOG = new StringBuilder();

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
    static class Scripted extends InputStream {
        int[] script;
        int next;
        byte[] seen;

        Scripted(int... s) {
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
        public int read() {
            LOG.append("read() ");
            return -1;
        }

        @Override
        public int read(byte[] b) throws IOException {
            LOG.append("read(b) ");
            return super.read(b);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            LOG.append("read3@" + off + (seen == null ? " first" : seen == b ? " same" : " other"));
            seen = b;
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
        public int available() {
            LOG.append("available() ");
            return 0;
        }

        @Override
        public void close() {
            LOG.append("close() ");
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 1: 0 and below");
        Scripted o = new Scripted();
        call("skip 0", () -> o.skip(0));
        call("skip -1", () -> o.skip(-1));
        call("skip min", () -> o.skip(Long.MIN_VALUE));

        System.out.println("== 2: fewer, 0, end");
        for (int[] script : new int[][] {
            {1, 1, 1, 1, 1}, {4, 4, 2, 5}, {10, 5}, {3, 0, 5, 2, 5}, {0, 0, 0, 10, 5}, {3, -1, 5}, {-1, 5}
        }) {
            Scripted s = new Scripted(script);
            call("skip 10 of " + Arrays.toString(script), () -> s.skip(10) + ", " + s.left());
        }
        Scripted max = new Scripted(5, 0, -1, 5);
        call("skip max of [5, 0, -1, 5]", () -> max.skip(Long.MAX_VALUE) + ", " + max.left());

        System.out.println("== 3: arrays of two skips");
        Scripted two = new Scripted(5, 5);
        call("first", () -> two.skip(5));
        call("second", () -> two.skip(5));

        System.out.println("== 4: a read that throws");
        for (int kind : new int[] {THROW, UNCHECKED, ERROR}) {
            Scripted s = new Scripted(5, kind);
            call("skip 10", () -> s.skip(10));
            call("skip 10 again", () -> s.script(4, 4, 2).skip(10) + ", " + s.left());
        }

        System.out.println("== 5: only read()");
        for (int at : new int[] {0, 3}) {
            InputStream in = new InputStream() {
                int calls;

                @Override
                public int read() throws IOException {
                    if (calls++ == at) {
                        throw new IOException("read failed");
                    }
                    return calls > 20 ? -1 : 'x';
                }
            };
            call("fails at " + at + ", skip 10", () -> in.skip(10));
            call("then skip 100", () -> in.skip(100));
        }
    }
}
