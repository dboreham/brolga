import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/// What InflaterInputStream.close() does when something fails or calls back, for a stream that
/// made its inflater (one argument, and GZIPInputStream) and one that was given it.
///
/// The log shows the order of src.close() and inf.end(). "made" says whether the inflater the
/// stream was built with is still open afterwards.
///
/// Run: java tests/probes/InflaterStreamClose.java
public class InflaterStreamClose {
    static final StringBuilder LOG = new StringBuilder();
    static final String[] KINDS = {"given", "own", "gzip"};

    interface Call {
        Object run() throws Throwable;
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> RuntimeException sneak(Throwable t) throws T {
        throw (T) t;
    }

    static Throwable failure(String kind, String where) {
        return switch (kind) {
            case "io" -> new IOException(where);
            case "runtime" -> new IllegalStateException(where);
            case "error" -> new AssertionError(where);
            case "throwable" -> new Throwable(where);
            default -> null;
        };
    }

    static final class Source extends InputStream {
        final ByteArrayInputStream data;
        String fail = "none";
        Call during;

        Source(byte[] bytes) {
            data = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() {
            LOG.append("src.read ");
            return data.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            LOG.append("src.read ");
            return data.read(b, off, len);
        }

        @Override
        public void close() throws IOException {
            LOG.append("src.close ");
            run(during);
            Throwable t = failure(fail, "source");
            if (t != null) {
                InflaterStreamClose.<RuntimeException>sneak(t);
            }
        }
    }

    static final class Logged extends Inflater {
        String fail = "none";
        Call during;

        Logged(boolean raw) {
            super(raw);
        }

        @Override
        public void end() {
            LOG.append("inf.end ");
            run(during);
            super.end();
            Throwable t = failure(fail, "end");
            if (t != null) {
                InflaterStreamClose.<RuntimeException>sneak(t);
            }
        }
    }

    static void run(Call during) {
        if (during != null) {
            try {
                LOG.append("[").append(during.run()).append("] ");
            } catch (Throwable t) {
                LOG.append("[").append(t.getClass().getSimpleName()).append(':')
                        .append(t.getMessage()).append("] ");
            }
        }
    }

    /** A stream of one of the three kinds, with its fields within reach. */
    static final class Subject {
        InflaterInputStream stream;
        Inflater made;
        Source source;
        java.util.function.Consumer<Inflater> setInflater;
        java.util.function.Consumer<InputStream> setSource;
    }

    static Subject subject(String kind) throws IOException {
        Subject s = new Subject();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write("hello hello".getBytes());
        }
        s.source = new Source(bytes.toByteArray());
        if (kind.equals("gzip")) {
            class Gzip extends GZIPInputStream {
                Gzip() throws IOException {
                    super(s.source);
                    s.made = inf;
                    s.setInflater = i -> inf = i;
                    s.setSource = i -> in = i;
                }
            }
            s.stream = new Gzip();
        } else if (kind.equals("own")) {
            class Own extends InflaterInputStream {
                Own() {
                    super(s.source);
                    s.made = inf;
                    s.setInflater = i -> inf = i;
                    s.setSource = i -> in = i;
                }
            }
            s.stream = new Own();
        } else {
            Inflater given = new Inflater();
            class Given extends InflaterInputStream {
                Given() {
                    super(s.source, given);
                    s.made = inf;
                    s.setInflater = i -> inf = i;
                    s.setSource = i -> in = i;
                }
            }
            s.stream = new Given();
        }
        LOG.setLength(0);
        return s;
    }

    static String state(Inflater z) {
        try {
            z.getBytesRead();
            return "open";
        } catch (Throwable t) {
            return "ended";
        }
    }

    static void call(String name, Call c) {
        LOG.setLength(0);
        String r;
        try {
            r = String.valueOf(c.run());
        } catch (Throwable t) {
            r = t.getClass().getSimpleName() + ": " + t.getMessage();
            for (Throwable x : t.getSuppressed()) {
                r += " suppressed " + x.getClass().getSimpleName() + ": " + x.getMessage();
            }
        }
        System.out.println("  " + name + " -> " + r + "  { " + LOG + "}");
    }

    static Object close(Subject s) throws IOException {
        s.stream.close();
        return "returned";
    }

    static void after(Subject s) {
        System.out.println("  made " + state(s.made));
        call("close again", () -> close(s));
        call("close a third time", () -> close(s));
        call("available", () -> s.stream.available());
        call("read", () -> s.stream.read(new byte[4]));
        call("skip 0", () -> s.stream.skip(0));
    }

    public static void main(String[] args) throws Throwable {
        for (String kind : KINDS) {
            for (String fail : new String[] {"none", "io", "runtime", "error", "throwable"}) {
                System.out.println("== " + kind + ", source " + fail);
                Subject s = subject(kind);
                s.source.fail = fail;
                call("close", () -> close(s));
                after(s);
                System.out.println("== " + kind + ", source " + fail + ", then it stops failing");
                Subject t = subject(kind);
                t.source.fail = fail;
                call("close", () -> close(t));
                t.source.fail = "none";
                after(t);
            }
            for (String end : new String[] {"none", "runtime", "error"}) {
                for (String fail : new String[] {"none", "io"}) {
                    System.out.println("== " + kind + ", own inflater put in, end " + end
                            + ", source " + fail);
                    Subject s = subject(kind);
                    Logged z = new Logged(kind.equals("gzip"));
                    z.fail = end;
                    s.setInflater.accept(z);
                    s.source.fail = fail;
                    call("close", () -> close(s));
                    System.out.println("  put in " + state(z));
                    after(s);
                }
            }
            for (String what : new String[] {"close", "available", "read"}) {
                for (boolean fromEnd : new boolean[] {false, true}) {
                    System.out.println("== " + kind + ", " + what + " from "
                            + (fromEnd ? "end" : "source.close"));
                    Subject s = subject(kind);
                    Logged z = new Logged(kind.equals("gzip"));
                    s.setInflater.accept(z);
                    int[] depth = {0};
                    Call again = () -> {
                        if (depth[0]++ > 1) {
                            return "deep";
                        }
                        return switch (what) {
                            case "close" -> close(s);
                            case "available" -> s.stream.available();
                            default -> s.stream.read(new byte[4]);
                        };
                    };
                    if (fromEnd) {
                        z.during = again;
                    } else {
                        s.source.during = again;
                    }
                    call("close", () -> close(s));
                }
            }
            System.out.println("== " + kind + ", fields changed");
            Subject a = subject(kind);
            a.setInflater.accept(null);
            call("inf null, close", () -> close(a));
            call("close again", () -> close(a));
            call("available", () -> a.stream.available());
            Subject b = subject(kind);
            b.setSource.accept(null);
            call("in null, close", () -> close(b));
            System.out.println("  made " + state(b.made));
            call("close again", () -> close(b));
            call("available", () -> b.stream.available());
            Subject c = subject(kind);
            Logged first = new Logged(false);
            Logged second = new Logged(false);
            c.setInflater.accept(first);
            c.source.during = () -> {
                c.setInflater.accept(second);
                return "swapped";
            };
            call("source.close swaps inf", () -> close(c));
            System.out.println("  first " + state(first) + " second " + state(second));
            Subject d = subject(kind);
            Logged z = new Logged(false);
            Source other = new Source(new byte[0]);
            d.setInflater.accept(z);
            z.during = () -> {
                d.setSource.accept(other);
                return "swapped in";
            };
            d.source.during = () -> "first source";
            call("end swaps in", () -> close(d));
        }
    }
}
