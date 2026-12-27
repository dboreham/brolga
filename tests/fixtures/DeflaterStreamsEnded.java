import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.zip.Deflater;
import java.util.zip.DeflaterInputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterOutputStream;
import java.util.zip.ZipException;

/**
 * What each output stream does after finish or close failed once, and what each stream does on a
 * compressor the program has driven into its last block: every call returns or throws.
 *
 * <p>Outcomes: ok, END "write beyond end of stream", GONE the compressor has been ended, SHUT
 * "Stream closed", BAD a ZipException, SINK the target's own exception, PAST "read beyond end of
 * stream".
 */
public class DeflaterStreamsEnded {
    static final byte[] TEXT = "to be or not to be, that is the question".getBytes();

    static final class Sink extends OutputStream {
        boolean failWrite;
        boolean failClose;
        boolean unchecked;
        boolean closed;

        private void fail() throws IOException {
            if (unchecked) throw new IllegalStateException("sink");
            throw new IOException("sink");
        }

        @Override
        public void write(int b) throws IOException {
            if (failWrite) fail();
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (failWrite) fail();
        }

        @Override
        public void close() throws IOException {
            closed = true;
            if (failClose) fail();
        }
    }

    interface Action {
        void run() throws Exception;
    }

    static String attempt(Action a) {
        try {
            a.run();
            return "ok";
        } catch (NullPointerException e) {
            return "NullPointerException";
        } catch (ZipException e) {
            return "BAD";
        } catch (Exception e) {
            return switch (String.valueOf(e.getMessage())) {
                case "write beyond end of stream" -> "END";
                case "Deflater has been closed", "Inflater has been closed" -> "GONE";
                case "Stream closed" -> "SHUT";
                case "sink" -> "SINK";
                case "read beyond end of stream" -> "PAST";
                default -> e.toString();
            };
        }
    }

    /** A stream under test, and whether its compressor has been ended. */
    record Subject(OutputStream stream, Action finish, Action ended) {}

    static final class Plain extends DeflaterOutputStream {
        Plain(Sink s) {
            super(s, true);
        }

        Plain(Sink s, Deflater d, int size) {
            super(s, d, size, true);
        }

        Deflater compressor() {
            return def;
        }
    }

    static final class Gzip extends GZIPOutputStream {
        Gzip(Sink s, int size) throws IOException {
            super(s, size, true);
        }

        Deflater compressor() {
            return def;
        }
    }

    static final class Inflating extends InflaterOutputStream {
        Inflating(Sink s) {
            super(s);
        }

        Inflating(Sink s, Inflater z) {
            super(s, z, 4);
        }

        Inflater decompressor() {
            return inf;
        }
    }

    static Subject make(String kind, Sink s) throws IOException {
        switch (kind) {
            case "deflater own" -> {
                var o = new Plain(s);
                return new Subject(o, o::finish, () -> o.compressor().getAdler());
            }
            case "deflater given 1", "deflater given 512" -> {
                var o = new Plain(s, new Deflater(), kind.endsWith(" 1") ? 1 : 512);
                return new Subject(o, o::finish, () -> o.compressor().getAdler());
            }
            case "gzip 1", "gzip 512" -> {
                var o = new Gzip(s, kind.endsWith(" 1") ? 1 : 512);
                return new Subject(o, o::finish, () -> o.compressor().getAdler());
            }
            case "inflater own" -> {
                var o = new Inflating(s);
                return new Subject(o, o::finish, () -> o.decompressor().getAdler());
            }
            default -> {
                var o = new Inflating(s, new Inflater());
                return new Subject(o, o::finish, () -> o.decompressor().getAdler());
            }
        }
    }

    static byte[] packed(byte[] data) {
        var d = new Deflater();
        d.setInput(data);
        d.finish();
        var out = new ByteArrayOutputStream();
        var buf = new byte[512];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        return out.toByteArray();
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

    static final String[] AFTER = {"write", "write(int)", "write nothing", "finish", "flush", "close"};

    static void after(Subject t, String what, byte[] next) {
        var o = t.stream();
        String result = attempt(switch (what) {
            case "write" -> () -> o.write(next);
            case "write(int)" -> () -> o.write('x');
            case "write nothing" -> () -> o.write(TEXT, 0, 0);
            case "finish" -> t.finish();
            case "flush" -> o::flush;
            default -> o::close;
        });
        System.out.print(result);
    }

    /**
     * One failure, then one call, then close. The failure is in finish or close, at the write to
     * the target or at its close; "busy" leaves input behind with a failed write first.
     */
    static void failed(String kind, boolean unchecked, String how, boolean busy) throws IOException {
        System.out.print(kind + (unchecked ? " unchecked " : " checked ") + how + (busy ? " busy" : "")
                + ":");
        boolean inflating = kind.startsWith("inflater");
        byte[] data = busy ? noise(100_000) : TEXT;
        byte[] input = inflating ? packed(data) : data;
        for (String what : AFTER) {
            var s = new Sink();
            s.unchecked = unchecked;
            var t = make(kind, s);
            var o = t.stream();
            if (busy) {
                s.failWrite = true;
                attempt(() -> o.write(input));
                s.failWrite = false;
            } else {
                // a decompressor writes at once, so half the data is left for later
                attempt(() -> o.write(input, 0, inflating ? input.length / 2 : input.length));
            }
            String first;
            if (how.equals("target close")) {
                s.failClose = true;
                first = attempt(o::close);
                s.failClose = false;
            } else {
                s.failWrite = true;
                first = attempt(how.equals("finish") ? t.finish() : o::close);
                s.failWrite = false;
            }
            System.out.print(" [" + what + "] " + first + " ");
            after(t, what, inflating ? Arrays.copyOfRange(input, input.length / 2, input.length) : TEXT);
            String close = attempt(o::close);
            System.out.print(" " + close + (s.closed ? " closed " : " open ")
                    + (attempt(t.ended()).equals("ok") ? "live" : "ended"));
        }
        System.out.println();
    }

    /** A given compressor whose last block the program has begun, then the stream's calls. */
    static void drivenByProgram() throws IOException {
        System.out.println("== driven by the program");
        for (String what : new String[] {"write", "write(int)", "finish", "flush", "close"}) {
            for (boolean fed : new boolean[] {false, true}) {
                var s = new Sink();
                var d = new Deflater();
                var t = new Plain(s, d, 4);
                d.setInput(TEXT);
                d.finish();
                d.deflate(new byte[3]);        // the header, and one byte of the last block
                if (fed) d.setInput(TEXT);
                System.out.print(what + (fed ? " fed: " : ": "));
                after(new Subject(t, t::finish, () -> d.getAdler()), what, TEXT);
                System.out.println(s.closed ? " closed" : " open");
            }
        }
    }

    static void reset() throws IOException {
        System.out.println("== writable again after a reset");
        for (boolean fails : new boolean[] {false, true}) {
            var s = new Sink();
            var d = new Deflater();
            var o = new Plain(s, d, 1);
            o.write(TEXT);
            s.failWrite = fails;
            System.out.print(attempt(o::finish) + ", " + attempt(() -> o.write(TEXT)));
            s.failWrite = false;
            d.reset();
            System.out.println(", " + attempt(() -> o.write(TEXT)) + ", " + attempt(o::finish));
        }
    }

    /** Gives its data, then its end once, then what was held back. */
    static final class Source extends InputStream {
        private final byte[] data;
        private final byte[] later;
        private int at;
        private boolean ended;

        Source(byte[] data, byte[] later) {
            this.data = data;
            this.later = later;
        }

        @Override
        public int read() {
            throw new AssertionError("the streams read in pieces");
        }

        @Override
        public int read(byte[] b, int off, int len) {
            byte[] from = ended ? later : data;
            if (at == from.length) {
                if (ended) return -1;
                ended = true;
                at = 0;
                return -1;
            }
            int n = Math.min(len, from.length - at);
            System.arraycopy(from, at, b, off, n);
            at += n;
            return n;
        }
    }

    static final class Reading extends DeflaterInputStream {
        Reading(InputStream in) {
            super(in);
        }

        Reading(InputStream in, Deflater d) {
            super(in, d, 16);
        }

        Deflater compressor() {
            return def;
        }
    }

    static final String[] READS = {
        "read()", "read(b)", "read(b,off,len)", "skip", "available", "transferTo", "readAllBytes"};

    static String read(DeflaterInputStream in, String how) {
        var result = new Object[1];
        String outcome = attempt(() -> result[0] = switch (how) {
            case "read()" -> in.read() < 0 ? "-1" : "byte";
            case "read(b)" -> in.read(new byte[4000]);
            case "read(b,off,len)" -> in.read(new byte[50], 3, 40);
            case "skip" -> in.skip(100_000);
            case "available" -> in.available();
            case "transferTo" -> in.transferTo(new ByteArrayOutputStream());
            default -> in.readAllBytes().length;
        });
        return outcome.equals("ok") ? String.valueOf(result[0]) : outcome;
    }

    /** The program writes the stream's header and begins its last block. */
    static void drive(Deflater d) {
        d.finish();
        d.deflate(new byte[3]);
    }

    /**
     * One way of reading, twice, then reads to the end. {@code left} says whether the source
     * still has data when the program has driven the compressor.
     */
    static void driven(boolean own, boolean between, boolean left, String how) throws IOException {
        // "no data left" between reads: the first read takes all of it, also in pieces of 16
        byte[] data = between ? (left ? noise(5000) : "to be".getBytes()) : (left ? TEXT : new byte[0]);
        var source = new Source(data, new byte[0]);
        var given = new Deflater();
        var in = own ? new Reading(source) : new Reading(source, given);
        var d = in.compressor();
        System.out.print((own ? "own " : "given ") + (between ? "between reads " : "before reading ")
                + (left ? "data left, " : "no data left, ") + how + ":");
        if (between) System.out.print(" first " + read(in, "read()"));
        drive(d);
        System.out.print(" [" + d.finished() + "] " + read(in, how) + " " + read(in, how) + ", to the end");
        end(in);
    }

    static void end(DeflaterInputStream in) {
        int made = 0;
        String last = "";
        while (last.isEmpty()) {
            var got = new int[1];
            String outcome = attempt(() -> got[0] = in.read(new byte[7], 0, 7));
            if (!outcome.equals("ok")) last = outcome;
            else if (got[0] < 0) last = "-1";
            else made += got[0];
        }
        System.out.println(" " + made + " then " + last + ", again " + read(in, "read(b)") + ", close "
                + attempt(in::close));
    }

    static void reading() throws IOException {
        System.out.println("== reading from a driven compressor");
        for (boolean own : new boolean[] {true, false}) {
            for (boolean between : new boolean[] {false, true}) {
                for (boolean left : new boolean[] {false, true}) {
                    for (String how : READS) driven(own, between, left, how);
                }
            }
        }
        // input the program gives itself once the last block has begun is never taken
        for (String how : READS) {
            var given = new Deflater();
            var in = new Reading(new Source(new byte[0], new byte[0]), given);
            drive(given);
            given.setInput(TEXT);
            System.out.print("fed by the program, " + how + ": " + read(in, how) + ", to the end");
            end(in);
        }
        // a source with more after its end, read while the last block is on its way out
        for (String how : READS) {
            var in = new Reading(new Source(noise(100), TEXT), new Deflater());
            System.out.print("more after the end, " + how + ": " + read(in, how) + ", to the end");
            end(in);
        }
    }

    public static void main(String[] args) throws IOException {
        for (String kind : new String[] {"deflater own", "deflater given 1", "deflater given 512", "gzip 1",
                "gzip 512", "inflater own", "inflater given"}) {
            for (boolean unchecked : new boolean[] {false, true}) {
                for (String how : new String[] {"finish", "close", "target close"}) {
                    failed(kind, unchecked, how, false);
                    failed(kind, unchecked, how, true);
                }
            }
        }
        drivenByProgram();
        reset();
        reading();
        sharedWithReader();
    }

    /** One compressor under two streams: the reading one finishes it, and the other writes on. */
    static void sharedWithReader() throws IOException {
        var d = new Deflater();
        var out = new DeflaterOutputStream(new Sink(), d, 16);
        var in = new DeflaterInputStream(new ByteArrayInputStream(TEXT), d, 16);
        System.out.println("shared: write " + attempt(() -> out.write(TEXT, 0, 9))
                + ", read " + attempt(() -> in.read(new byte[7]))
                + ", write " + attempt(() -> out.write(TEXT, 9, 9))
                + ", write(int) " + attempt(() -> out.write(9))
                + ", finish " + attempt(out::finish)
                + ", close " + attempt(out::close));
        d.end();
    }
}
