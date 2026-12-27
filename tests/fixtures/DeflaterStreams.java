import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterInputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.InflaterOutputStream;

/**
 * DeflaterOutputStream, GZIPOutputStream, DeflaterInputStream and InflaterOutputStream: what every
 * constructor and method gives and throws, which calls they make on the compressor and on the
 * stream below, and what is left after a failure.
 */
public class DeflaterStreams {
    static final StringBuilder log = new StringBuilder();
    static final byte[] TEXT = "to be or not to be, that is the question to be asked".getBytes();

    static String take() {
        String s = log.toString();
        log.setLength(0);
        return s;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        if (s.length() <= 160) return s.toString();
        CRC32 c = new CRC32();
        c.update(b);
        return b.length + " bytes, crc " + Long.toHexString(c.getValue());
    }

    static byte[] noise(int n) {
        byte[] b = new byte[n];
        int x = 7;
        for (int i = 0; i < n; i++) {
            x = x * 1103515245 + 12345;
            b[i] = (byte) (x >>> 16);
        }
        return b;
    }

    interface Call {
        Object run() throws Exception;
    }

    static void call(String name, Call c) {
        String result;
        try {
            result = String.valueOf(c.run());
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (Exception e) {
            result = e.getClass().getName() + ": " + e.getMessage();
            for (Throwable s : e.getSuppressed()) result += " suppressing " + s.getMessage();
        }
        System.out.println(name + " -> " + result + " | " + take());
    }

    static void run(String name, Action a) {
        call(name, () -> {
            a.run();
            return "ok";
        });
    }

    interface Action {
        void run() throws Exception;
    }

    /** A compressor that logs each call that reaches it. */
    static class Logged extends Deflater {
        Logged() {}

        Logged(int level, boolean nowrap) {
            super(level, nowrap);
        }

        @Override
        public void setInput(byte[] b, int off, int len) {
            log.append(" setInput(").append(off).append(',').append(len).append(')');
            super.setInput(b, off, len);
        }

        @Override
        public void setInput(ByteBuffer b) {
            log.append(" setInput(buffer)");
            super.setInput(b);
        }

        @Override
        public int deflate(byte[] b, int off, int len, int flush) {
            int n = super.deflate(b, off, len, flush);
            log.append(" deflate(").append(off).append(',').append(len).append(',').append(flush).append(")=").append(n);
            return n;
        }

        @Override
        public boolean needsInput() {
            boolean r = super.needsInput();
            log.append(r ? " needsInput" : " !needsInput");
            return r;
        }

        @Override
        public void finish() {
            log.append(" finish");
            super.finish();
        }

        @Override
        public boolean finished() {
            boolean r = super.finished();
            log.append(r ? " finished" : " !finished");
            return r;
        }

        @Override
        public long getBytesRead() {
            log.append(" getBytesRead");
            return super.getBytesRead();
        }

        @Override
        public void reset() {
            log.append(" reset");
            super.reset();
        }

        @Override
        public void end() {
            log.append(" end");
            super.end();
        }
    }

    /** A stream that logs its calls and fails when told to. */
    static final class Sink extends OutputStream {
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        int failWrites;
        boolean failFlush;
        boolean failClose;
        boolean unchecked;

        private void fail(String what) throws IOException {
            if (unchecked) throw new IllegalStateException(what);
            throw new IOException(what);
        }

        @Override
        public void write(int b) throws IOException {
            log.append(" W(int)");
            if (failWrites > 0) {
                failWrites--;
                fail("write failed");
            }
            data.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            log.append(" W(").append(off).append(',').append(len).append(')');
            if (failWrites > 0) {
                failWrites--;
                fail("write failed");
            }
            data.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            log.append(" F");
            if (failFlush) fail("flush failed");
        }

        @Override
        public void close() throws IOException {
            log.append(" C");
            if (failClose) fail("close failed");
        }

        String content() {
            return hex(data.toByteArray());
        }
    }

    /** The stream with its protected parts in reach. */
    static class Open extends DeflaterOutputStream {
        Open(OutputStream out, Deflater def, int size, boolean sync) {
            super(out, def, size, sync);
        }

        Open(OutputStream out) {
            super(out);
        }

        Open(OutputStream out, boolean sync) {
            super(out, sync);
        }

        Deflater compressor() {
            return def;
        }

        int size() {
            return buf.length;
        }

        void step() throws IOException {
            deflate();
        }
    }

    static void constructors() {
        System.out.println("== constructors");
        Sink s = new Sink();
        Deflater d = new Deflater();
        run("out null", () -> new DeflaterOutputStream(null));
        run("out null sync", () -> new DeflaterOutputStream(null, true));
        run("out null, def", () -> new DeflaterOutputStream(null, d));
        run("def null", () -> new DeflaterOutputStream(s, null, 10));
        run("size 0", () -> new DeflaterOutputStream(s, d, 0));
        run("size -1", () -> new DeflaterOutputStream(s, d, -1, true));
        run("out null size 0", () -> new DeflaterOutputStream(null, d, 0));
        run("def null size 0", () -> new DeflaterOutputStream(s, null, 0));
        run("gzip out null", () -> new GZIPOutputStream(null));
        run("gzip size 0", () -> new GZIPOutputStream(s, 0));
        run("gzip out null size 0", () -> new GZIPOutputStream(null, 0, true));
        run("din in null", () -> new DeflaterInputStream(null));
        run("din def null", () -> new DeflaterInputStream(InputStream.nullInputStream(), null));
        run("din size 0", () -> new DeflaterInputStream(InputStream.nullInputStream(), d, 0));
        run("din in null size 0", () -> new DeflaterInputStream(null, d, 0));
        run("ios out null", () -> new InflaterOutputStream(null));
        run("ios inf null", () -> new InflaterOutputStream(s, null));
        run("ios size 0", () -> new InflaterOutputStream(s, new Inflater(), 0));
        run("ios out null size 0", () -> new InflaterOutputStream(null, new Inflater(), 0));
        call("sizes", () -> new Open(s).size() + " " + new Open(s, true).size() + " "
                + new Open(s, d, 7, false).size());
    }

    static void writing(int size, boolean sync, int level, boolean nowrap) {
        System.out.println("== writing size " + size + " sync " + sync + " level " + level + " nowrap " + nowrap);
        Sink s = new Sink();
        Logged d = new Logged(level, nowrap);
        Open o = new Open(s, d, size, sync);
        run("write(int)", () -> o.write('a'));
        run("write(int) high", () -> o.write(0x1ff));
        run("write empty", () -> o.write(TEXT, 3, 0));
        run("write", () -> o.write(TEXT));
        run("write part", () -> o.write(TEXT, 5, 20));
        run("flush", o::flush);
        run("flush again", o::flush);
        run("step", o::step);
        run("write after flush", () -> o.write(TEXT));
        run("write null", () -> o.write(null, 0, 0));
        run("write off -1", () -> o.write(TEXT, -1, 1));
        run("write too long", () -> o.write(TEXT, 2, TEXT.length));
        run("finish", o::finish);
        run("finish again", o::finish);
        run("write after finish", () -> o.write(TEXT));
        run("write nothing after finish", () -> o.write(TEXT, 0, 0));
        run("write(int) after finish", () -> o.write(1));
        run("flush after finish", o::flush);
        run("close", o::close);
        System.out.println(s.content());
        run("close again", o::close);
        run("write after close", () -> o.write(TEXT));
        run("write nothing after close", () -> o.write(TEXT, 0, 0));
        run("finish after close", o::finish);
        run("flush after close", o::flush);
        run("step after close", o::step);
        call("compressor", () -> d.getBytesRead() + " " + d.getBytesWritten());
    }

    static void ownership() {
        System.out.println("== own compressor");
        Sink s = new Sink();
        Open o = new Open(s);
        run("write", () -> o.write(TEXT));
        run("finish", o::finish);
        call("after finish", () -> o.compressor().getBytesRead());
        run("close", o::close);
        call("after close", () -> o.compressor().getBytesRead());
        run("write after close", () -> o.write(TEXT));
        run("write nothing after close", () -> o.write(TEXT, 0, 0));
        run("finish after close", o::finish);
        run("flush after close", o::flush);
        run("close again", o::close);
        System.out.println(s.content());

        Sink t = new Sink();
        Open p = new Open(t, true);
        run("close unused", p::close);
        System.out.println(t.content());

        Sink u = new Sink();
        Open q = new Open(u, true);
        run("write", () -> q.write(TEXT));
        run("flush", q::flush);
        System.out.println(u.content());
        run("close", q::close);
        System.out.println(u.content());
    }

    static void givenCompressor() {
        System.out.println("== a compressor that is finished or ended");
        Sink s = new Sink();
        Logged d = new Logged();
        d.finish();
        byte[] out = new byte[100];
        d.deflate(out);
        take();
        Open o = new Open(s, d, 16, true);
        run("write", () -> o.write(TEXT));
        run("flush", o::flush);
        run("finish", o::finish);
        run("close", o::close);

        Logged e = new Logged();
        e.end();
        take();
        Open p = new Open(s, e, 16, true);
        run("write", () -> p.write(TEXT));
        run("flush", p::flush);
        run("finish", p::finish);
        run("close", p::close);
        run("close again", p::close);

        // input already waiting, and a change of settings on the way
        Logged f = new Logged();
        f.setInput(TEXT, 0, 9);
        take();
        Sink t = new Sink();
        Open q = new Open(t, f, 16, true);
        run("write over waiting input", () -> q.write(TEXT, 9, 9));
        f.setLevel(1);
        run("write after setLevel", () -> q.write(TEXT, 18, 9));
        run("write", () -> q.write(TEXT, 27, 9));
        f.setStrategy(Deflater.HUFFMAN_ONLY);
        run("flush after setStrategy", q::flush);
        f.setLevel(9);
        run("finish after setLevel", q::finish);
        System.out.println(t.content());
    }

    static void small() {
        System.out.println("== small buffers");
        for (int size : new int[] {1, 2, 5, 6, 7}) {
            Sink s = new Sink();
            Open o = new Open(s, new Deflater(), size, false);
            run("write and close " + size, () -> {
                o.write(TEXT);
                o.flush();
                o.close();
            });
            System.out.println(s.content());
        }
        // a sync flush ends when a call leaves room
        for (int size : new int[] {6, 7, 8, 11}) {
            Sink s = new Sink();
            Open o = new Open(s, new Deflater(), size, true);
            run("sync " + size, () -> {
                o.write(TEXT, 0, 10);
                take();
                o.flush();
            });
            System.out.println(s.content());
        }
    }

    static void large() {
        System.out.println("== large");
        byte[] data = noise(200_000);
        for (int size : new int[] {512, 100_000}) {
            Sink s = new Sink();
            Logged d = new Logged();
            Open o = new Open(s, d, size, false);
            run("write " + size, () -> {
                o.write(data);
                take();
                o.close();
                take();
            });
            System.out.println(s.content());
        }
    }

    static void failures(boolean unchecked) {
        System.out.println("== failures " + unchecked);
        for (boolean own : new boolean[] {true, false}) {
            Sink s = new Sink();
            s.unchecked = unchecked;
            Logged d = new Logged();
            Open o = own ? new Open(s) : new Open(s, d, 4, true);
            s.failWrites = 1;
            run("write failing " + own, () -> o.write(noise(3000)));
            run("write again", () -> o.write(TEXT));
            s.failWrites = 1;
            run("flush failing", o::flush);
            s.failFlush = true;
            run("flush, stream's flush failing", o::flush);
            s.failFlush = false;
            s.failWrites = 1;
            run("finish failing", o::finish);
            run("finish after failed finish", o::finish);
            run("close", o::close);
            System.out.println(s.content());

            Sink t = new Sink();
            t.unchecked = unchecked;
            Open p = own ? new Open(t) : new Open(t, new Logged(), 64, false);
            run("write", () -> p.write(TEXT));
            t.failWrites = 1;
            run("close, write failing", p::close);
            call("compressor", () -> p.compressor().getBytesRead());
            run("close again", p::close);
            run("close third", p::close);
            System.out.println(t.content());

            Sink u = new Sink();
            u.unchecked = unchecked;
            Open q = own ? new Open(u) : new Open(u, new Logged(), 64, false);
            run("write", () -> q.write(TEXT));
            u.failClose = true;
            run("close, close failing", q::close);
            call("compressor", () -> q.compressor().getBytesRead());
            run("write after", () -> q.write(TEXT, 0, 0));
            u.failClose = false;
            run("close again", q::close);

            Sink v = new Sink();
            v.unchecked = unchecked;
            Open r = own ? new Open(v) : new Open(v, new Logged(), 64, false);
            run("write", () -> r.write(TEXT));
            v.failWrites = 100;
            v.failClose = true;
            run("close, both failing", r::close);
            v.failWrites = 0;
            v.failClose = false;
            run("close again", r::close);
            System.out.println(v.content());
        }
    }

    static void overrides() {
        System.out.println("== overrides");
        Sink s = new Sink();
        DeflaterOutputStream o = new DeflaterOutputStream(s, new Logged(), 32, true) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                log.append(" write3(").append(off).append(',').append(len).append(')');
                super.write(b, off, len);
            }

            @Override
            protected void deflate() throws IOException {
                log.append(" step");
                super.deflate();
            }

            @Override
            public void finish() throws IOException {
                log.append(" finishing");
                super.finish();
            }

            @Override
            public void flush() throws IOException {
                log.append(" flushing");
                super.flush();
            }
        };
        run("write(int)", () -> o.write('x'));
        run("write(all)", () -> o.write(TEXT));
        run("flush", o::flush);
        run("close", o::close);
        run("close again", o::close);
    }

    /** One compressor under two streams, which each write what it gives them. */
    static void shared(int size, boolean sync) {
        System.out.println("== one compressor, two streams, size " + size + " sync " + sync);
        Deflater d = new Deflater();
        ByteArrayOutputStream first = new ByteArrayOutputStream();
        ByteArrayOutputStream second = new ByteArrayOutputStream();
        DeflaterOutputStream a = new DeflaterOutputStream(first, d, size, sync);
        DeflaterOutputStream b = new DeflaterOutputStream(second, d, size, sync);
        Action[] steps = {
            () -> a.write(TEXT, 0, 3), () -> b.write(TEXT, 3, 2), a::flush, b::flush, a::finish, () -> b.write(8),
            b::finish, d::reset, () -> b.write(9), b::finish, a::close, b::close, d::end, b::flush,
        };
        for (int i = 0; i < steps.length; i++) {
            run("step " + i, steps[i]);
            System.out.println("sinks " + hex(first.toByteArray()) + " / " + hex(second.toByteArray()));
        }
    }

    /** One compressor under a stream that writes and then a stream that reads it to its end. */
    static void sharedBothWays() {
        System.out.println("== one compressor, writing and reading");
        Deflater d = new Deflater();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        DeflaterOutputStream out = new DeflaterOutputStream(sink, d, 16);
        DeflaterInputStream in = new DeflaterInputStream(new Source(TEXT), d, 16);
        byte[] b = new byte[200];
        call("write", () -> {
            out.write(TEXT, 0, 9);
            return hex(sink.toByteArray());
        });
        call("read", () -> read(in, b, 0, 7));
        call("read the rest", () -> read(in, b, 0, 200));
        call("finish", () -> {
            out.finish();
            return hex(sink.toByteArray());
        });
        call("read after", () -> read(in, b, 0, 200));
        d.end();
    }

    /** A compressor of the program's that gives nothing the first time it is asked. */
    static void slowStart() {
        System.out.println("== nothing at first");
        class Late extends Deflater {
            int calls;

            @Override
            public int deflate(byte[] b, int off, int len, int flush) {
                return calls++ == 0 ? 0 : super.deflate(b, off, len, flush);
            }
        }
        Late d = new Late();
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        DeflaterOutputStream out = new DeflaterOutputStream(sink, d, 1);
        call("write and finish", () -> {
            out.write(TEXT, 0, 3);
            out.finish();
            return d.calls + " " + hex(sink.toByteArray());
        });
        d.end();
    }

    /** The trailer's two numbers after a gzip stream has been written in several ways. */
    static void gzip() throws IOException {
        System.out.println("== gzip");
        for (boolean sync : new boolean[] {false, true}) {
            Sink s = new Sink();
            class Gz extends GZIPOutputStream {
                Gz() throws IOException {
                    super(s, 24, sync);
                }

                String sum() {
                    return Long.toHexString(crc.getValue()) + " " + def.getBytesRead() + " " + buf.length;
                }
            }
            run("new", () -> {
                Gz g = new Gz();
                log.append(" made ").append(g.sum());
                System.out.println(s.content());
                run("write(int)", () -> g.write('q'));
                run("write", () -> g.write(TEXT));
                run("write empty", () -> g.write(TEXT, 2, 0));
                run("write null", () -> g.write(null, 0, 0));
                run("write off -1", () -> g.write(TEXT, -1, 1));
                run("write too long", () -> g.write(TEXT, 2, TEXT.length));
                call("sum", g::sum);
                run("flush", g::flush);
                run("finish", g::finish);
                run("finish again", g::finish);
                run("write after finish", () -> g.write(TEXT));
                run("write(int) after finish", () -> g.write(1));
                call("sum", g::sum);
                run("flush after finish", g::flush);
                run("close", g::close);
                run("close again", g::close);
                run("write after close", () -> g.write(TEXT));
                run("write nothing after close", () -> g.write(TEXT, 0, 0));
                run("finish after close", g::finish);
                System.out.println(s.content());
            });
        }
        call("default", () -> {
            Sink s = new Sink();
            try (GZIPOutputStream g = new GZIPOutputStream(s)) {
                g.write(TEXT);
            }
            return s.content() + " " + back(new GZIPInputStream(new ByteArrayInputStream(s.data.toByteArray())));
        });
        call("empty", () -> {
            Sink s = new Sink();
            new GZIPOutputStream(s).close();
            return s.content();
        });
        call("large", () -> {
            Sink s = new Sink();
            byte[] data = noise(100_000);
            GZIPOutputStream g = new GZIPOutputStream(s, 1);
            take();
            g.write(data);
            g.close();
            take();
            return s.content();
        });
        for (int fail = 1; fail <= 2; fail++) {
            Sink s = new Sink();
            s.failWrites = fail == 1 ? 1 : 0;
            call("header failing", () -> {
                new GZIPOutputStream(s);
                return "made";
            });
            Sink t = new Sink();
            call("made, then failing " + fail, () -> {
                GZIPOutputStream g = new GZIPOutputStream(t);
                g.write(TEXT);
                t.failWrites = 1;
                run("finish", g::finish);
                run("finish again", g::finish);
                run("write", () -> g.write(TEXT));
                run("close", g::close);
                run("close again", g::close);
                return t.content();
            });
        }
    }

    /** A decompressor that logs each call that reaches it. */
    static class LoggedInflater extends Inflater {
        @Override
        public void setInput(byte[] b, int off, int len) {
            log.append(" setInput(").append(off).append(',').append(len).append(')');
            super.setInput(b, off, len);
        }

        @Override
        public int inflate(byte[] b, int off, int len) throws DataFormatException {
            int n = super.inflate(b, off, len);
            log.append(" inflate(").append(off).append(',').append(len).append(")=").append(n);
            return n;
        }

        @Override
        public boolean finished() {
            boolean r = super.finished();
            log.append(r ? " finished" : " !finished");
            return r;
        }

        @Override
        public boolean needsInput() {
            boolean r = super.needsInput();
            log.append(r ? " needsInput" : " !needsInput");
            return r;
        }

        @Override
        public boolean needsDictionary() {
            boolean r = super.needsDictionary();
            log.append(r ? " needsDictionary" : " !needsDictionary");
            return r;
        }

        @Override
        public void end() {
            log.append(" end");
            super.end();
        }
    }

    /** A stream whose nth write, and whose close, fail as told: 1 an IOException, 2 unchecked. */
    static final class Failing extends OutputStream {
        int writeKind;
        int closeKind;
        int failingWrite = 1;
        int writes;
        Call state = () -> "";

        private static void fail(int kind, String what) throws IOException {
            if (kind == 1) throw new IOException(what);
            if (kind == 2) throw new IllegalStateException(what);
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            log.append(" W(").append(off).append(',').append(len).append(')');
            if (++writes == failingWrite) fail(writeKind, "write failed");
        }

        @Override
        public void close() throws IOException {
            try {
                log.append(' ').append(state.run());
            } catch (Exception e) {
                log.append(' ').append(e.getMessage());
            }
            log.append(" C");
            fail(closeKind, "close failed");
        }
    }

    static void gzipCalls() throws IOException {
        System.out.println("== gzip, calls on the compressor");
        for (int size : new int[] {1, 8, 9, 10, 24, 64}) {
            for (boolean sync : new boolean[] {false, true}) {
                Sink s = new Sink();
                class Gz extends GZIPOutputStream {
                    Gz() throws IOException {
                        super(s, size, sync);
                        def = new Logged(Deflater.DEFAULT_COMPRESSION, true);
                    }
                }
                Gz g = new Gz();
                take();
                run("write " + size + " " + sync, () -> g.write(TEXT));
                run("flush", g::flush);
                run("close", g::close);
                System.out.println(s.content());
            }
        }
        // which write of a finishing stream fails
        for (int write = 2; write <= 4; write++) {
            Failing s = new Failing();
            s.writeKind = 1;
            s.failingWrite = write;
            GZIPOutputStream g = new GZIPOutputStream(s, 24);
            g.write(TEXT);
            take();
            run("finish, write " + write + " fails", g::finish);
            run("finish again", g::finish);
        }
    }

    static void closing() throws IOException {
        System.out.println("== closing, what fails with what");
        for (int write = 0; write < 3; write++) {
            for (int close = 0; close < 3; close++) {
                Failing s = new Failing();
                s.writeKind = write;
                s.failingWrite = 2;
                s.closeKind = close;
                Open o = new Open(s);
                s.state = () -> {
                    o.compressor().getBytesRead();
                    return "open";
                };
                o.write(TEXT);
                take();
                run("close " + write + " " + close, o::close);
                run("close again", o::close);

                Failing t = new Failing();
                t.writeKind = write;
                t.closeKind = close;
                Out out = new Out(t);
                t.state = () -> {
                    out.decompressor().getBytesRead();
                    return "open";
                };
                t.failingWrite = 2;
                out.write(packed(TEXT, false, null), 0, 30);
                take();
                t.failingWrite = 1 + t.writes;
                run("inflating close " + write + " " + close, out::close);
                run("write after", () -> out.write(packed(TEXT, false, null), 30, 3));
                run("close again", out::close);
                run("close third", out::close);
            }
        }
        DeflaterOutputStream replaced = new DeflaterOutputStream(new ByteArrayOutputStream()) {
            {
                def = new Logged();
            }
        };
        take();
        run("close ends the compressor put there", replaced::close);

        Deflater[] made = new Deflater[1];
        DeflaterInputStream in = new DeflaterInputStream(new ByteArrayInputStream(TEXT) {
            @Override
            public void close() {
                try {
                    made[0].getBytesRead();
                    log.append(" open");
                } catch (IllegalStateException e) {
                    log.append(" ended");
                }
            }
        }) {
            {
                made[0] = def;
            }
        };
        run("input close", in::close);
    }

    static void inflatingCalls() throws IOException {
        System.out.println("== inflating, calls on the decompressor");
        byte[] z = packed(TEXT, false, null);
        byte[] long_ = java.util.Arrays.copyOf(packed(new byte[3000], false, null), 5000);
        Sink s = new Sink();
        Out o = new Out(s, new LoggedInflater(), 16);
        run("part", () -> o.write(z, 0, 30));
        run("nothing", () -> o.write(z, 0, 0));
        run("flush", o::flush);
        run("finish", o::finish);
        run("rest", () -> o.write(z, 30, z.length - 30));
        run("after the end", () -> o.write(z, 0, 3));
        run("again", () -> o.write(z, 0, 3));
        run("flush", o::flush);
        run("close", o::close);
        Sink t = new Sink();
        Out p = new Out(t, new LoggedInflater(), 4096);
        run("with more behind the end", () -> p.write(long_));
        Sink u = new Sink();
        u.failWrites = 1;
        Out q = new Out(u, new LoggedInflater(), 16);
        run("write fails", () -> q.write(z, 0, 30));
        run("next", () -> q.write(z, 30, z.length - 30));
        System.out.println(u.content());
        // a flush while the decompressor waits for its dictionary writes nothing
        byte[] words = "to be or not".getBytes();
        Out waiting = new Out(new Sink(), new LoggedInflater(), 16);
        run("needs a dictionary", () -> waiting.write(packed(TEXT, false, words), 0, 20));
        run("flush", waiting::flush);
        Out unknown = new Out(new Sink(), new Inflater() {
            @Override
            public int inflate(byte[] b, int off, int len) throws DataFormatException {
                throw new DataFormatException();
            }
        }, 8);
        run("no message", () -> unknown.write(z, 0, 5));
        run("no message, flush", unknown::flush);
        for (long n : new long[] {3, 600, 100_000}) {
            DeflaterInputStream in = new DeflaterInputStream(new ByteArrayInputStream(new byte[100_000])) {
                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int got = super.read(b, off, len);
                    log.append(" read(").append(off).append(',').append(len).append(" of ").append(b.length)
                            .append(")=").append(got);
                    return got;
                }
            };
            call("skip " + n, () -> in.skip(n));
        }
    }

    static String back(InputStream in) throws IOException {
        return hex(in.readAllBytes());
    }

    /** A source that logs its reads and can give pieces, nothing, or a failure. */
    static final class Source extends FilterInputStream {
        int piece = 1000;
        int empty;
        boolean fail;
        boolean failClose;

        Source(byte[] data) {
            super(new ByteArrayInputStream(data));
        }

        @Override
        public int read() throws IOException {
            log.append(" r");
            return super.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            log.append(" [").append(off).append(',').append(len).append(']');
            if (fail) {
                fail = false;
                throw new IOException("the source failed");
            }
            if (empty > 0) {
                empty--;
                log.append('0');
                return 0;
            }
            int n = super.read(b, off, Math.min(len, piece));
            log.append('=').append(n);
            return n;
        }

        @Override
        public int available() throws IOException {
            log.append(" A");
            return super.available();
        }

        @Override
        public void close() throws IOException {
            log.append(" C");
            if (failClose) throw new IOException("close failed");
        }
    }

    static String read(InputStream in, byte[] b, int off, int len) throws IOException {
        int n = in.read(b, off, len);
        if (n <= 0) return String.valueOf(n);
        byte[] got = new byte[n];
        System.arraycopy(b, off, got, 0, n);
        return n + " " + hex(got);
    }

    static void deflaterInput(int size, int piece, int want) {
        System.out.println("== input size " + size + " piece " + piece + " want " + want);
        Source s = new Source(TEXT);
        s.piece = piece;
        Logged d = new Logged();
        DeflaterInputStream in = new DeflaterInputStream(s, d, size);
        byte[] b = new byte[200];
        call("available", in::available);
        call("read nothing", () -> read(in, b, 0, 0));
        call("read", () -> read(in, b, 3, want));
        for (int i = 0; i < 100; i++) {
            int[] n = new int[1];
            call("read", () -> {
                n[0] = in.read(b, 0, want);
                return n[0] < 0 ? "-1" : hex(java.util.Arrays.copyOf(b, n[0]));
            });
            if (n[0] < 0) break;
        }
        call("available at end", in::available);
        call("read at end", () -> read(in, b, 0, 10));
        call("read() at end", in::read);
        call("skip at end", () -> in.skip(5));
        run("close", in::close);
        run("close again", in::close);
        call("read closed", () -> read(in, b, 0, 1));
        call("read() closed", in::read);
        call("read nothing closed", () -> read(in, b, 0, 0));
        call("read null closed", () -> in.read(null, 0, 0));
        call("read bad closed", () -> in.read(b, -1, 1));
        call("available closed", in::available);
        call("skip closed", () -> in.skip(1));
        call("skip 0 closed", () -> in.skip(0));
        call("skip -1 closed", () -> in.skip(-1));
        call("compressor", () -> d.getBytesWritten());
    }

    static void deflaterInputRest() {
        System.out.println("== input, other calls");
        byte[] b = new byte[64];
        DeflaterInputStream in = new DeflaterInputStream(new Source(TEXT));
        call("markSupported", in::markSupported);
        run("mark", () -> in.mark(10));
        run("reset", in::reset);
        call("read null", () -> in.read(null, 0, 1));
        call("read off -1", () -> in.read(b, -1, 1));
        call("read len -1", () -> in.read(b, 0, -1));
        call("read too long", () -> in.read(b, 1, 64));
        call("skip -1", () -> in.skip(-1));
        call("skip 0", () -> in.skip(0));
        call("skip 3", () -> in.skip(3));
        call("read()", in::read);
        call("read()", in::read);
        call("skip 1000", () -> in.skip(1000));
        call("skip again", () -> in.skip(Long.MAX_VALUE));
        call("available", in::available);
        run("close", in::close);

        call("long skip", () -> {
            DeflaterInputStream big = new DeflaterInputStream(new Source(noise(100_000)), new Deflater(), 4096);
            long first = big.skip(2000);
            take();
            long rest = big.skip(Long.MAX_VALUE);
            take();
            return first + " " + rest + " " + big.available();
        });
        call("all", () -> {
            byte[] all = new DeflaterInputStream(new Source(TEXT), new Deflater(9, true), 5).readAllBytes();
            take();
            return hex(all);
        });
        call("transferred back", () -> {
            DeflaterInputStream z = new DeflaterInputStream(new Source(noise(70_000)));
            byte[] out = new InflaterInputStream(z).readAllBytes();
            take();
            return hex(out);
        });

        Source s = new Source(TEXT);
        s.empty = 3;
        DeflaterInputStream e = new DeflaterInputStream(s, new Logged(), 64);
        call("source gives nothing", () -> read(e, b, 0, 64));
        Source f = new Source(TEXT);
        f.fail = true;
        DeflaterInputStream g = new DeflaterInputStream(f, new Logged(), 64);
        call("source fails", () -> read(g, b, 0, 64));
        call("available", g::available);
        call("read again", () -> read(g, b, 0, 64));
        f.failClose = true;
        run("close fails", g::close);
        call("read after", () -> read(g, b, 0, 64));
        f.failClose = false;
        run("close again", g::close);
        call("read after", () -> read(g, b, 0, 64));

        Source h = new Source(TEXT);
        DeflaterInputStream own = new DeflaterInputStream(h) {
            {
                call("own size", () -> buf.length);
            }

            @Override
            public void close() throws IOException {
                super.close();
                call("own compressor after close", () -> def.getBytesRead());
            }
        };
        h.failClose = true;
        run("close fails", own::close);
        call("read after", () -> read(own, b, 0, 64));

        Logged done = new Logged();
        done.end();
        take();
        DeflaterInputStream ended = new DeflaterInputStream(new Source(TEXT), done, 8);
        call("ended compressor", () -> read(ended, b, 0, 8));
        call("available", ended::available);
        Logged fin = new Logged();
        fin.finish();
        fin.deflate(new byte[64]);
        take();
        DeflaterInputStream finished = new DeflaterInputStream(new Source(TEXT), fin, 8);
        call("finished compressor", () -> read(finished, b, 0, 8));
        call("available", finished::available);
    }

    static byte[] packed(byte[] data, boolean nowrap, byte[] dictionary) {
        Deflater d = new Deflater(6, nowrap);
        if (dictionary != null) d.setDictionary(dictionary);
        d.setInput(data);
        d.finish();
        byte[] out = new byte[data.length + 200];
        int n = d.deflate(out);
        d.end();
        return java.util.Arrays.copyOf(out, n);
    }

    static final class Out extends InflaterOutputStream {
        Out(OutputStream out, Inflater inf, int size) {
            super(out, inf, size);
        }

        Out(OutputStream out) {
            super(out);
        }

        Inflater decompressor() {
            return inf;
        }

        int size() {
            return buf.length;
        }
    }

    static String state(Inflater z) {
        try {
            return "in " + z.getBytesRead() + " out " + z.getBytesWritten() + " left " + z.getRemaining()
                    + " dictionary " + z.needsDictionary() + " finished " + z.finished();
        } catch (IllegalStateException e) {
            return "ended";
        }
    }

    static void inflaterOutput(int size, int piece) {
        System.out.println("== inflating size " + size + " piece " + piece);
        byte[] z = packed(TEXT, false, null);
        Sink s = new Sink();
        Inflater inf = new Inflater();
        Out out = new Out(s, inf, size);
        run("write nothing", () -> out.write(z, 0, 0));
        for (int at = 0; at < z.length; at += piece) {
            int from = at;
            run("write", () -> out.write(z, from, Math.min(piece, z.length - from)));
            System.out.println(state(inf));
        }
        run("write more", () -> out.write(z, 0, 3));
        run("write(int) more", () -> out.write(1));
        run("write nothing", () -> out.write(z, 0, 0));
        System.out.println(state(inf));
        run("flush", out::flush);
        run("finish", out::finish);
        run("finish again", out::finish);
        run("write after finish", () -> out.write(z, 0, 3));
        run("flush after finish", out::flush);
        run("close", out::close);
        System.out.println(s.content());
        run("close again", out::close);
        run("write closed", () -> out.write(z, 0, 3));
        run("write nothing closed", () -> out.write(z, 0, 0));
        run("write null closed", () -> out.write(null, 0, 0));
        run("write bad closed", () -> out.write(z, -1, 1));
        run("write(int) closed", () -> out.write(1));
        run("flush closed", out::flush);
        run("finish closed", out::finish);
        System.out.println(state(inf));
    }

    static void inflaterOutputRest() throws IOException {
        System.out.println("== inflating, other calls");
        byte[] z = packed(TEXT, false, null);
        Sink s = new Sink();
        Out own = new Out(s);
        call("size", own::size);
        run("write null", () -> own.write(null, 0, 1));
        run("write off -1", () -> own.write(z, -1, 1));
        run("write len -1", () -> own.write(z, 0, -1));
        run("write too long", () -> own.write(z, 1, z.length));
        run("write(int) each", () -> {
            for (byte x : z) own.write(x);
            take();
        });
        run("close", own::close);
        System.out.println(s.content() + " " + state(own.decompressor()));

        Out damaged = new Out(new Sink(), new Inflater(), 16);
        run("damaged", () -> damaged.write(new byte[] {1, 2, 3, 4}));
        System.out.println(state(damaged.decompressor()));
        run("again", () -> damaged.write(z));
        run("flush", damaged::flush);
        run("finish", damaged::finish);
        run("close", damaged::close);

        byte[] late = z.clone();
        late[late.length - 1] ^= 1;
        Sink t = new Sink();
        Out check = new Out(t, new Inflater(), 16);
        run("bad check value", () -> check.write(late));
        System.out.println(t.content());
        run("close", check::close);

        byte[] words = "to be or not".getBytes();
        byte[] dictionary = packed(TEXT, false, words);
        Sink u = new Sink();
        Inflater inf = new Inflater();
        Out needs = new Out(u, inf, 16);
        run("needs a dictionary", () -> needs.write(dictionary));
        System.out.println(state(inf));
        run("write again", () -> needs.write(dictionary, 6, 4));
        System.out.println(state(inf));
        inf.setDictionary(words);
        run("flush", needs::flush);
        System.out.println(state(inf) + " " + u.content());
        run("write rest", () -> needs.write(dictionary, 6, dictionary.length - 6));
        run("close", needs::close);
        System.out.println(u.content());

        // short of the end: what has come out is out, and close does not complain
        Sink v = new Sink();
        Out cut = new Out(v, new Inflater(), 8);
        run("cut", () -> cut.write(z, 0, z.length - 8));
        run("flush", cut::flush);
        run("finish", cut::finish);
        run("write after", () -> cut.write(z, z.length - 8, 8));
        run("close", cut::close);
        System.out.println(v.content());

        // input that fills the buffer exactly, byte after byte of output
        byte[] zeros = packed(new byte[4096], true, null);
        for (int size : new int[] {1, 16, 4096}) {
            Sink w = new Sink();
            Out exact = new Out(w, new Inflater(true), size);
            run("zeros " + size, () -> {
                exact.write(zeros);
                take();
                exact.flush();
                take();
                exact.close();
                take();
            });
            System.out.println(w.content());
        }

        for (boolean ownIt : new boolean[] {true, false}) {
            for (boolean unchecked : new boolean[] {false, true}) {
                Sink w = new Sink();
                w.unchecked = unchecked;
                Out o = ownIt ? new Out(w) : new Out(w, new Inflater(), 16);
                w.failWrites = 1;
                run("write failing " + ownIt, () -> o.write(z));
                System.out.println(state(o.decompressor()));
                run("write on", () -> o.write(z, 0, 0));
                w.failWrites = 1;
                run("flush failing", o::flush);
                w.failFlush = true;
                run("flush, stream's flush failing", o::flush);
                w.failFlush = false;
                w.failWrites = 1;
                run("finish failing", o::finish);
                w.failWrites = 1;
                run("close failing", o::close);
                System.out.println(state(o.decompressor()));
                run("write after", () -> o.write(z, 0, 0));
                w.failClose = true;
                run("close, close failing", o::close);
                run("write after", () -> o.write(z, 0, 0));
                w.failClose = false;
                run("close", o::close);
                System.out.println(w.content());
            }
        }

        Inflater ended = new Inflater();
        ended.end();
        Out e = new Out(new Sink(), ended, 16);
        run("ended decompressor", () -> e.write(z));
        run("nothing", () -> e.write(z, 0, 0));
        run("flush", e::flush);
        run("finish", e::finish);
        run("close", e::close);
    }

    interface Step {
        void run() throws Throwable;
    }

    /** As run, also for an Error, which a failing stream below may throw. */
    static void any(String name, Step step) {
        String result = "ok";
        try {
            step.run();
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (Throwable e) {
            result = e.getClass().getName() + ": " + e.getMessage();
            for (Throwable s : e.getSuppressed()) result += " suppressing " + s.getMessage();
        }
        System.out.println(name + " -> " + result + " | " + take());
    }

    /** A target that logs which write method it gets, and fails as told: 1, 2 or 3, an Error. */
    static final class Armed extends OutputStream {
        int writeKind;
        int flushKind;
        int closeKind;

        private static void fail(int kind, String what) throws IOException {
            if (kind == 1) throw new IOException(what);
            if (kind == 2) throw new IllegalStateException(what);
            if (kind == 3) throw new AssertionError(what);
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b) throws IOException {
            log.append(" whole");
            write(b, 0, b.length);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            log.append(" W(").append(off).append(',').append(len).append(')');
            fail(writeKind, "write failed");
        }

        @Override
        public void flush() throws IOException {
            log.append(" F");
            fail(flushKind, "flush failed");
        }

        @Override
        public void close() throws IOException {
            log.append(" C");
            fail(closeKind, "close failed");
        }
    }

    static void more() throws IOException {
        System.out.println("== errors at close");
        for (int write = 0; write <= 3; write++) {
            for (int close = 0; close <= 3; close++) {
                if (write < 3 && close < 3) continue;
                Armed t = new Armed();
                Open o = new Open(t);
                o.write(TEXT);
                t.writeKind = write;
                t.closeKind = close;
                take();
                any("close " + write + " " + close, o::close);
                any("close again", o::close);
            }
        }
        IOException same = new IOException("same");
        DeflaterOutputStream twice = new DeflaterOutputStream(new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw same;
            }

            @Override
            public void close() throws IOException {
                throw same;
            }
        });
        any("one exception from both", twice::close);

        System.out.println("== a null array with a bad range");
        OutputStream[] streams = {
            new DeflaterOutputStream(new ByteArrayOutputStream()),
            new GZIPOutputStream(new ByteArrayOutputStream()),
            new InflaterOutputStream(new ByteArrayOutputStream())
        };
        DeflaterInputStream din = new DeflaterInputStream(new ByteArrayInputStream(TEXT));
        for (int round = 0; round < 2; round++) {
            for (OutputStream o : streams) {
                any("write", () -> o.write(null, -1, 1));
                o.close();
            }
            any("read", () -> din.read(null, -1, 1));
            din.close();
        }
        for (InputStream in : new InputStream[] {new DeflaterInputStream(InputStream.nullInputStream())}) {
            try {
                in.read(null, 0, 1);
            } catch (NullPointerException e) {
                System.out.println(e.getMessage());
            }
        }
        try {
            new InflaterOutputStream(new ByteArrayOutputStream()).write(null, 0, 1);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }

        System.out.println("== gzip after a failure");
        for (int kind = 1; kind <= 3; kind++) {
            Armed t = new Armed();
            class Gz extends GZIPOutputStream {
                Gz() throws IOException {
                    super(t, 1);
                }

                @Override
                protected void deflate() throws IOException {
                    log.append(" step");
                    super.deflate();
                }

                long sum() {
                    return crc.getValue();
                }
            }
            take();
            Gz g = new Gz();
            t.writeKind = kind;
            any("write failing", () -> g.write(noise(100_000)));
            System.out.println("crc " + g.sum());
            t.writeKind = 0;
            take();
            g.write('a');
            take();
            any("close", g::close);
        }
        // the header, and a trailer that does not fit behind the last bytes
        Armed t = new Armed();
        take();
        GZIPOutputStream g = new GZIPOutputStream(t, 9);
        g.write(TEXT);
        any("separate trailer", g::close);

        System.out.println("== sync flush with little room");
        for (int size = 1; size <= 8; size++) {
            Open o = new Open(new Armed(), new Deflater(), size, true);
            take();
            any("flush " + size, o::flush);
        }

        System.out.println("== inflating close, the finish failing");
        byte[] z = packed(TEXT, false, null);
        for (boolean atFlush : new boolean[] {false, true}) {
            for (int kind = 1; kind <= 3; kind++) {
                for (int close = 0; close <= 3; close++) {
                    Armed below = new Armed();
                    Inflater inf = new Inflater();
                    Out o = new Out(below, inf, 16);
                    below.writeKind = 1;
                    try {
                        o.write(z, 0, 30);
                    } catch (IOException e) {
                        take();
                    }
                    below.writeKind = atFlush ? 0 : kind;
                    below.flushKind = atFlush ? kind : 0;
                    below.closeKind = close;
                    any("close " + atFlush + " " + kind + " " + close, o::close);
                    System.out.println(state(inf));
                    below.writeKind = below.flushKind = below.closeKind = 0;
                    any("write nothing", () -> o.write(z, 0, 0));
                    any("close again", o::close);
                }
            }
        }

        System.out.println("== available");
        Deflater d = new Deflater();
        DeflaterInputStream in = new DeflaterInputStream(new ByteArrayInputStream(TEXT), d);
        byte[] b = new byte[1000];
        call("read", () -> in.read(b));
        call("available", in::available);
        call("read", () -> in.read(b));
        call("available", in::available);
        d.reset();
        call("available after reset", in::available);
        call("read after reset", () -> in.read(b));
        call("available", in::available);
    }

    public static void main(String[] args) throws IOException {
        constructors();
        writing(512, false, -1, false);
        writing(16, true, 6, false);
        writing(1024, true, 1, true);
        writing(7, false, 0, false);
        ownership();
        givenCompressor();
        small();
        large();
        failures(false);
        failures(true);
        overrides();
        for (int size : new int[] {1, 5, 6, 512}) {
            shared(size, false);
            shared(size, true);
        }
        sharedBothWays();
        slowStart();
        gzip();
        gzipCalls();
        closing();
        inflatingCalls();
        deflaterInput(512, 1000, 200);
        deflaterInput(8, 5, 1);
        deflaterInput(16, 1000, 4);
        deflaterInput(1, 1, 64);
        deflaterInputRest();
        inflaterOutput(512, 1000);
        inflaterOutput(4, 7);
        inflaterOutput(1, 1);
        inflaterOutputRest();
        more();
    }
}
