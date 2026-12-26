import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/** What InflaterInputStream.skip checks, the calls it makes, and what it answers. */
public class InflaterSkip {
    static final StringBuilder LOG = new StringBuilder();

    static byte[] hex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    // "Hello, hello, hello, world!"
    static final byte[] HELLO = hex("789cf348cdc9c9d751c840a1caf38b72521401829a094a");
    // needs the dictionary "hello, world"
    static final byte[] DICT = hex("78bb1d540489cb00b11532904400402506bd");

    interface Call {
        Object run() throws Exception;
    }

    static void call(String name, Call c) {
        LOG.setLength(0);
        String r;
        try {
            r = String.valueOf(c.run());
        } catch (Exception e) {
            r = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(name + " -> " + r + "  { " + LOG + "}");
    }

    /** Answers read(byte[], int, int) from a script, and logs every form of read. */
    static class Scripted extends InflaterInputStream {
        static final int THROW = -1000, CLOSE = -1001, UNCHECKED = -1002, ERROR = -1003;
        int[] script;
        int next;

        Scripted(int... script) {
            super(new ByteArrayInputStream(new byte[0]), new Inflater(), 16);
            this.script = script;
        }

        Scripted script(int... s) {
            script = s;
            next = 0;
            return this;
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
            LOG.append("read(b," + off + ",_)");
            if (next == script.length) throw new IllegalStateException("script ended");
            int a = script[next++];
            if (a == THROW) throw new IOException("read failed");
            if (a == UNCHECKED) throw new UnsupportedOperationException("unchecked");
            if (a == ERROR) throw new AssertionError("an error");
            if (a == CLOSE) {
                close();
                a = 1;
            }
            LOG.append("=" + a + " ");
            return a;
        }
    }

    /** Claims to have filled whatever it is asked for, and sums up what that was. */
    static class Full extends InflaterInputStream {
        long asked;

        Full() {
            super(new ByteArrayInputStream(new byte[0]));
        }

        @Override
        public int read(byte[] b, int off, int len) {
            asked += len;
            return len;
        }
    }

    static void scripted() throws IOException {
        System.out.println("== one count after another");
        for (long n : new long[] {1, 511, 512, 513, 1300}) {
            Full full = new Full();
            call("skip " + n, () -> full.skip(n) + " asked " + full.asked);
        }
        Scripted again = new Scripted(5, 5);
        call("first", () -> again.skip(5));
        call("second", () -> again.skip(5));

        System.out.println("== fewer, none, end");
        call("3 4 5 end", () -> new Scripted(3, 4, 5, -1).skip(100));
        call("3 3 3 1", () -> new Scripted(3, 3, 3, 1).skip(10));
        call("0 0 5 end", () -> new Scripted(0, 0, 5, -1).skip(10));
        call("end at once, long count", () -> new Scripted(-1).skip(Long.MAX_VALUE));

        System.out.println("== read fails");
        Scripted failing = new Scripted(5, Scripted.THROW);
        call("5 then IOException", () -> failing.skip(10));
        call("available", failing::available);
        call("skip again", () -> failing.script(2, -1).skip(10));

        System.out.println("== negative, zero, closed");
        Scripted o = new Scripted();
        call("skip -1", () -> o.skip(-1));
        call("skip -2^32", () -> o.skip(-(1L << 32)));
        call("skip min", () -> o.skip(Long.MIN_VALUE));
        call("skip 0", () -> o.skip(0));
        call("available", o::available);
        o.close();
        call("closed skip -1", () -> o.skip(-1));
        call("closed skip 0", () -> o.skip(0));
        call("closed skip 5", () -> o.script(5).skip(5));
        call("read closes the stream", () -> new Scripted(Scripted.CLOSE, 2, -1).skip(10));

        System.out.println("== available after a skip");
        Scripted e = new Scripted(-1);
        call("skip", () -> e.skip(5));
        call("available", e::available);
        call("skip again", () -> e.script(4, -1).skip(5));
        call("available", e::available);
        Scripted reached = new Scripted(5);
        call("skip, count reached", () -> reached.skip(5));
        call("available", reached::available);
        Scripted none = new Scripted(-1);
        call("skip 0", () -> none.skip(0));
        call("available", none::available);
        call("read", () -> none.read(new byte[1], 0, 1));
        call("available", none::available);
    }

    static void stops() throws IOException {
        System.out.println("== what stops a skip");
        for (int[] script : new int[][] {
            {1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 5}, {4, 4, 2, 5}, {3, 0, 5, 2, 5}, {0, 0, 0, 10, 5}, {3, -1, 5}
        }) {
            Scripted s = new Scripted(script);
            call("skip 10 of " + Arrays.toString(script), () -> s.skip(10) + " left " + (script.length - s.next));
            call("available", s::available);
        }
        Scripted met = new Scripted(-1);
        call("end", () -> met.skip(5));
        call("then a count reached", () -> met.script(4).skip(4));
        call("available", met::available);
        call("then a read of 0 first", () -> met.script(0, 3).skip(3));
        call("available", met::available);

        System.out.println("== other failures");
        for (int kind : new int[] {Scripted.UNCHECKED, Scripted.ERROR}) {
            Scripted s = new Scripted(5, kind);
            try {
                call("skip 10", () -> s.skip(10));
            } catch (AssertionError e) {
                System.out.println("skip 10 -> " + e.getMessage() + "  { " + LOG + "}");
            }
            call("available", s::available);
            call("skip again", () -> s.script(4, 4, 2).skip(10));
        }
    }

    /** Gives HELLO, and fails once, when the byte at failAt is next. */
    static class Failing extends InputStream {
        final int failAt;
        boolean failed;
        int taken;

        Failing(int failAt) {
            this.failAt = failAt;
        }

        @Override
        public int read() {
            throw new AssertionError("not used");
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (!failed && taken == failAt) {
                failed = true;
                throw new IOException("source failed");
            }
            int end = failed ? HELLO.length : failAt;
            int n = Math.min(len, end - taken);
            if (n == 0) return -1;
            System.arraycopy(HELLO, taken, b, off, n);
            taken += n;
            return n;
        }

        @Override
        public long skip(long n) {
            LOG.append("source.skip ");
            return 0;
        }

        @Override
        public int available() {
            LOG.append("source.available ");
            return 0;
        }
    }

    static void sources() {
        System.out.println("== a source that fails");
        for (int at : new int[] {4, 10, 16}) {
            InflaterInputStream in = new InflaterInputStream(new Failing(at));
            call("fails at " + at, () -> in.skip(1000));
            call("available", in::available);
            call("then skip", () -> in.skip(1000));
            call("available", in::available);
        }

        System.out.println("== methods a skip leaves alone");
        InflaterInputStream watched = new InflaterInputStream(new Failing(HELLO.length)) {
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
            public int available() throws IOException {
                LOG.append("available() ");
                return super.available();
            }
        };
        call("skip", () -> watched.skip(1000));
    }

    static void data() throws Exception {
        System.out.println("== data");
        for (long n : new long[] {0, 1, 26, 27, 28, 1000}) {
            InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(HELLO));
            call("skip " + n, () -> in.skip(n));
            call("available", in::available);
            call("read", () -> in.read());
            call("skip 100", () -> in.skip(100));
            call("available", in::available);
        }
        InflaterInputStream cut = new InflaterInputStream(new ByteArrayInputStream(Arrays.copyOf(HELLO, 8)));
        call("truncated", () -> cut.skip(1000));
        call("available", cut::available);
        InflaterInputStream bad = new InflaterInputStream(new ByteArrayInputStream("junk and more junk".getBytes()));
        call("damaged", () -> bad.skip(1000));
        Inflater z = new Inflater();
        InflaterInputStream dict = new InflaterInputStream(new ByteArrayInputStream(DICT), z);
        call("needs a dictionary", () -> dict.skip(100));
        call("available", dict::available);
        z.setDictionary("hello, world".getBytes());
        call("skip once it is set", () -> dict.skip(100));
        call("available", dict::available);
        Inflater ez = new Inflater();
        InflaterInputStream ended = new InflaterInputStream(new ByteArrayInputStream(HELLO), ez);
        ez.end();
        call("inflater ended, skip 0", () -> ended.skip(0));
        call("inflater ended, skip 1", () -> ended.skip(1));
    }

    static byte[] gzip(String text) {
        byte[] data = text.getBytes();
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {31, -117, 8, 0, 0, 0, 0, 0, 0, 0, 1, (byte) data.length, 0, (byte) ~data.length, -1});
        out.writeBytes(data);
        var crc = new CRC32();
        crc.update(data);
        for (long v : new long[] {crc.getValue(), data.length})
            for (int i = 0; i < 4; i++) out.write((int) (v >>> 8 * i));
        return out.toByteArray();
    }

    static void members() throws IOException {
        System.out.println("== gzip members");
        var two = new ByteArrayOutputStream();
        two.writeBytes(gzip("abcdefgh"));
        two.writeBytes(gzip("ijklm"));
        for (long n : new long[] {3, 8, 10, 13, 14}) {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(two.toByteArray()));
            call("skip " + n, () -> g.skip(n));
            call("available", g::available);
            call("read", () -> g.read());
            call("skip 100", () -> g.skip(100));
            g.close();
            call("closed skip 0", () -> g.skip(0));
            call("closed skip 1", () -> g.skip(1));
            call("closed skip -1", () -> g.skip(-1));
        }
        byte[] wrong = gzip("abcdefgh");
        wrong[wrong.length - 8]++;
        GZIPInputStream bad = new GZIPInputStream(new ByteArrayInputStream(wrong));
        call("wrong check", () -> bad.skip(100));
    }

    /** A skip that reads in a helper still shows as the caller of the read. */
    static void callers() {
        System.out.println("== callers of a read");
        InputStream plain = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        };
        for (InputStream in : new InputStream[] {new Scripted(Scripted.THROW), plain}) {
            try {
                in.skip(3);
            } catch (IOException e) {
                for (StackTraceElement frame : e.getStackTrace()) {
                    System.out.println(frame.getClassName() + "." + frame.getMethodName());
                }
            }
        }
    }

    static void largeCounts() {
        System.out.println("== large counts");
        for (long n : new long[] {Integer.MAX_VALUE - 1L, (1L << 32) + 5, Long.MAX_VALUE}) {
            Full full = new Full();
            call("skip " + n, () -> full.skip(n) + " asked " + full.asked);
        }
    }

    public static void main(String[] args) throws Exception {
        scripted();
        stops();
        sources();
        data();
        members();
        largeCounts();
        callers();
    }
}
