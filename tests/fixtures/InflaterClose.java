import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * InflaterInputStream.close() when the other stream or the inflater throws, or calls back: what is
 * called, in which order, and what the stream does afterwards.
 */
public class InflaterClose {
    static final StringBuilder LOG = new StringBuilder();

    /** "hello hello hello" in the zlib and in the gzip format. */
    static final byte[] ZLIB = {
        0x78, (byte) 0x9c, (byte) 0xcb, 0x48, (byte) 0xcd, (byte) 0xc9, (byte) 0xc9, 0x57,
        (byte) 0xc8, 0x40, (byte) 0x90, 0x00, 0x3a, 0x2e, 0x06, 0x7d,
    };
    static final byte[] GZIP = {
        0x1f, (byte) 0x8b, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x03, (byte) 0xcb, 0x48, (byte) 0xcd, (byte) 0xc9, (byte) 0xc9, 0x57,
        (byte) 0xc8, 0x40, (byte) 0x90, 0x00, (byte) 0x80, (byte) 0x88, (byte) 0xf9, (byte) 0xe5,
        0x11, 0x00, 0x00, 0x00,
    };

    interface Call {
        Object run() throws Exception;
    }

    static final class Source extends InputStream {
        final ByteArrayInputStream data;
        Exception failure;
        Call during;

        Source(byte[] bytes) {
            data = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() {
            LOG.append("read ");
            return data.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            LOG.append("read ");
            return data.read(b, off, len);
        }

        @Override
        public void close() throws IOException {
            LOG.append("source.close ");
            callBack(during);
            if (failure instanceof IOException e) {
                throw e;
            }
            if (failure instanceof RuntimeException e) {
                throw e;
            }
        }
    }

    static final class Logged extends Inflater {
        boolean fails;
        Call during;

        @Override
        public void end() {
            LOG.append("end ");
            callBack(during);
            super.end();
            if (fails) {
                throw new IllegalStateException("end failed");
            }
        }
    }

    static void callBack(Call during) {
        if (during != null) {
            call("  within", during);
        }
    }

    /** A stream and what the program can reach of it. */
    interface Subject {
        InflaterInputStream stream();

        Inflater inflater();

        void inflater(Inflater other);
    }

    static final class Plain extends InflaterInputStream implements Subject {
        Plain(Source in) {
            super(in);
        }

        Plain(Source in, Inflater given) {
            super(in, given);
        }

        public InflaterInputStream stream() {
            return this;
        }

        public Inflater inflater() {
            return inf;
        }

        public void inflater(Inflater other) {
            inf = other;
        }
    }

    static final class Gzip extends GZIPInputStream implements Subject {
        Gzip(Source in) throws IOException {
            super(in);
        }

        public InflaterInputStream stream() {
            return this;
        }

        public Inflater inflater() {
            return inf;
        }

        public void inflater(Inflater other) {
            inf = other;
        }
    }

    static void call(String name, Call c) {
        String result;
        try {
            result = String.valueOf(c.run());
        } catch (Exception e) {
            result = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(name + " -> " + result + " { " + LOG + "}");
        LOG.setLength(0);
    }

    static Object close(Subject s) throws IOException {
        s.stream().close();
        return "closed";
    }

    static String state(Inflater z) {
        try {
            z.getBytesRead();
            return "open";
        } catch (RuntimeException e) {
            return "ended";
        }
    }

    static void after(Subject s) {
        call("close again", () -> close(s));
        call("available", () -> s.stream().available());
        call("skip 0", () -> s.stream().skip(0));
        call("read", () -> s.stream().read(new byte[4]));
    }

    static final String[] KINDS = {"given", "own", "gzip"};

    static Subject subject(String kind, Source in) throws IOException {
        return switch (kind) {
            case "given" -> new Plain(in, new Inflater());
            case "own" -> new Plain(in);
            default -> new Gzip(in);
        };
    }

    static Source source(String kind) {
        return new Source(kind.equals("gzip") ? GZIP : ZLIB);
    }

    public static void main(String[] args) throws IOException {
        Exception[] failures = {null, new IOException("source failed"),
            new IllegalArgumentException("source failed")};
        for (String kind : KINDS) {
            for (Exception failure : failures) {
                for (boolean stops : new boolean[] {false, true}) {
                    System.out.println("== " + kind + " " + failure + (stops ? " once" : ""));
                    Source in = source(kind);
                    Subject s = subject(kind, in);
                    Inflater made = s.inflater();
                    call("read", () -> s.stream().read(new byte[4]));
                    in.failure = failure;
                    call("close", () -> close(s));
                    System.out.println("inflater " + state(made));
                    if (stops) {
                        in.failure = null;
                    }
                    after(s);
                }
            }

            System.out.println("== " + kind + ", inflater put in that fails in end()");
            Source in = source(kind);
            Subject s = subject(kind, in);
            Inflater made = s.inflater();
            Logged z = new Logged();
            z.fails = true;
            s.inflater(z);
            call("close", () -> close(s));
            System.out.println("first " + state(made) + ", put in " + state(z));
            call("close again", () -> close(s));
            call("available", () -> s.stream().available());
            z.fails = false;
            call("close", () -> close(s));
            after(s);

            for (boolean fromEnd : new boolean[] {false, true}) {
                System.out.println("== " + kind + ", close from " + (fromEnd ? "end" : "source"));
                Source source = source(kind);
                Subject again = subject(kind, source);
                Logged put = new Logged();
                again.inflater(put);
                int[] depth = {0};
                Call nested = () -> depth[0]++ < 2 ? close(again) : "deep enough";
                if (fromEnd) {
                    put.during = nested;
                } else {
                    source.during = nested;
                }
                call("close", () -> close(again));
                after(again);
            }
        }
    }
}
