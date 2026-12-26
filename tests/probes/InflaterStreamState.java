import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/// What InflaterInputStream's constructor and read(byte[], int, int) do, where the earlier
/// questions leave it open.
///
/// Part 1: which exception each wrong constructor argument and each pair of them gives, and what
/// reaches the arguments.
/// Part 2: the inflater has used all its input and holds more output. Where is that known? The
/// program acts on the inflater between two reads, and the log shows whether the next read asks
/// fill() before it asks inflate().
/// Part 3: a source that fails on any read after the last one that is needed.
/// Part 4: the stream is closed, or a field replaced, in the middle of a read.
/// Part 5: what a call of inflate() that throws leaves behind for the next read.
///
/// Run: java tests/probes/InflaterStreamState.java
public class InflaterStreamState {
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
    // the same text with a preset dictionary "hello, world"
    static final byte[] DICT = hex("78bb1d540489cb00b11532904400402506bd");
    // raw: a literal and long matches
    static final byte[] MATCH = hex("4b4c1c05c40200");
    // raw: a block of the reserved type
    static final byte[] BAD = hex("07");

    /** Gives at most piece bytes a read. After the last byte it fails if strict, else ends. */
    static final class Source extends InputStream {
        final ByteArrayInputStream data;
        final int piece;
        final boolean strict;
        int closes;

        Source(byte[] bytes, int piece, boolean strict) {
            data = new ByteArrayInputStream(bytes);
            this.piece = piece;
            this.strict = strict;
        }

        @Override
        public int read() {
            LOG.append("src.read() ");
            return data.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (strict && data.available() == 0) {
                LOG.append("TOO-FAR ");
                throw new IOException("read past the last needed byte");
            }
            int n = data.read(b, off, Math.min(len, piece));
            LOG.append("src=" + n + " ");
            return n;
        }

        @Override
        public void close() {
            closes++;
        }
    }

    static class Logged extends Inflater {
        int inflates;
        int ends;

        Logged(boolean raw) {
            super(raw);
        }

        @Override
        public boolean needsInput() {
            boolean r = super.needsInput();
            LOG.append(r ? "N+ " : "N- ");
            return r;
        }

        @Override
        public void setInput(byte[] b, int off, int len) {
            LOG.append("set(" + off + "," + len + ") ");
            super.setInput(b, off, len);
        }

        @Override
        public int inflate(byte[] b, int off, int len) throws DataFormatException {
            if (++inflates > 60) {
                throw new IllegalStateException("too many inflates");
            }
            int r = super.inflate(b, off, len);
            LOG.append("inflate(" + len + ")=" + r + " ");
            return r;
        }

        @Override
        public void end() {
            ends++;
            super.end();
        }
    }

    static class Stream extends InflaterInputStream {
        Stream(InputStream in, Inflater z, int size) {
            super(in, z, size);
        }

        @Override
        protected void fill() throws IOException {
            LOG.append("FILL ");
            super.fill();
        }
    }

    interface Call {
        Object run() throws Throwable;
    }

    static void call(String name, Call c) {
        LOG.setLength(0);
        String r;
        try {
            r = String.valueOf(c.run());
        } catch (Throwable t) {
            r = t.getClass().getName() + ": " + t.getMessage();
        }
        System.out.println("  " + name + " -> " + r + "  { " + LOG + "}");
    }

    static void constructors() {
        System.out.println("== constructors");
        Source src = new Source(HELLO, 100, false);
        Logged z = new Logged(false);
        InputStream[] ins = {src, null};
        Inflater[] infs = {z, null};
        for (int size : new int[] {1, 0, -1, Integer.MIN_VALUE}) {
            for (InputStream in : ins) {
                for (Inflater inf : infs) {
                    call((in == null ? "null" : "in") + "," + (inf == null ? "null" : "inf") + "," + size,
                            () -> {
                                new InflaterInputStream(in, inf, size);
                                return "made";
                            });
                }
            }
        }
        call("null,inf,MAX", () -> new InflaterInputStream(null, z, Integer.MAX_VALUE));
        call("in,null,MAX", () -> new InflaterInputStream(src, null, Integer.MAX_VALUE));
        call("two args null,null", () -> new InflaterInputStream(null, null));
        call("two args null,inf", () -> new InflaterInputStream(null, z));
        call("two args in,null", () -> new InflaterInputStream(src, null));
        call("one arg null", () -> new InflaterInputStream(null));
        System.out.println("  ends " + z.ends + " closes " + src.closes + " left " + src.data.available()
                + " read " + z.getBytesRead());
    }

    /** A stream whose first read of 100 has filled the array, with all input used. */
    static Object[] pending() throws IOException {
        Logged z = new Logged(true);
        Stream s = new Stream(new Source(MATCH, 1, false), z, 1);
        byte[] b = new byte[100];
        s.read(b, 0, 100);
        s.read(b, 0, 100);
        s.read(b, 0, 100);
        return new Object[] {z, s};
    }

    interface Act {
        void run(Logged z) throws Exception;
    }

    static void after(String name, Object[] state, Act act) {
        Logged z = (Logged) state[0];
        Stream s = (Stream) state[1];
        System.out.println(" " + name);
        call("act", () -> {
            act.run(z);
            return "remaining " + z.getRemaining();
        });
        z.inflates = 0;
        call("read", () -> s.read(new byte[100], 0, 100));
        z.inflates = 0;
        call("read", () -> s.read(new byte[100], 0, 100));
    }

    static void direct(Inflater z, int size) throws DataFormatException {
        z.inflate(new byte[size]);
    }

    static void afterFullOutput() throws Exception {
        System.out.println("== the program acts after a read that filled the array");
        after("nothing", pending(), z -> {});
        after("reset", pending(), z -> z.reset());
        after("setInput of nothing", pending(), z -> z.setInput(new byte[0]));
        after("inflate that fills 8", pending(), z -> direct(z, 8));
        after("inflate that drains into 2000", pending(), z -> direct(z, 2000));
        after("inflate of length 0", pending(), z -> direct(z, 0));
        after("drain, then inflate of length 0", pending(), z -> {
            direct(z, 2000);
            direct(z, 0);
        });
        after("setDictionary", pending(), z -> z.setDictionary(new byte[1]));
        after("reset, damaged data", pending(), z -> {
            z.reset();
            z.setInput(BAD);
            direct(z, 8);
        });
        after("reset, damaged data, reset", pending(), z -> {
            z.reset();
            z.setInput(BAD);
            try {
                direct(z, 8);
            } catch (DataFormatException e) {
                LOG.append("DFE ");
            }
            z.reset();
        });
        after("end", pending(), z -> z.end());
        after("reset, stream end in a full array", pending(), z -> {
            z.reset();
            z.setInput(hex("cb0400"));
            direct(z, 1);
            LOG.append("finished " + z.finished() + " ");
            z.reset();
        });
        after("reset, stream end with room left", pending(), z -> {
            z.reset();
            z.setInput(hex("cb0400"));
            direct(z, 8);
            z.reset();
        });
    }

    static void withoutFullOutput() throws Exception {
        System.out.println("== the program acts on a stream that has not read");
        Act[] acts = {
            z -> {},
            z -> {
                z.setInput(MATCH, 0, 4);
                direct(z, 8);
            },
            z -> {
                z.setInput(MATCH, 0, 4);
                direct(z, 2000);
            },
            z -> direct(z, 0),
            z -> direct(z, 8),
        };
        String[] names = {"nothing", "inflate that fills 8", "inflate with room left",
            "inflate of length 0", "inflate without input"};
        for (int i = 0; i < acts.length; i++) {
            Logged z = new Logged(true);
            Stream s = new Stream(new Source(MATCH, 1, false), z, 1);
            after(names[i], new Object[] {z, s}, acts[i]);
        }
        System.out.println("== a dictionary asked for by a call of length 0 or 8");
        for (int size : new int[] {0, 8}) {
            Logged z = new Logged(false);
            Stream s = new Stream(new Source(Arrays.copyOfRange(DICT, 6, DICT.length), 100, false), z, 512);
            after("size " + size, new Object[] {z, s}, x -> {
                x.setInput(DICT, 0, 6);
                direct(x, size);
                LOG.append("dictionary " + x.needsDictionary() + " ");
                x.setDictionary("hello, world".getBytes());
            });
        }
    }

    /** An inflater whose own inflate() does not do what it was asked. */
    static void overriddenInflate() throws Exception {
        System.out.println("== overridden inflate");
        String[] names = {"asks super for 3", "answers len without super", "answers 1 whatever super did",
            "asks super for nothing"};
        for (int which = 0; which < names.length; which++) {
            int w = which;
            Logged z = new Logged(true) {
                @Override
                public int inflate(byte[] b, int off, int len) throws DataFormatException {
                    switch (w) {
                        case 0:
                            return super.inflate(b, off, Math.min(len, 3));
                        case 1:
                            LOG.append("own=" + len + " ");
                            return len;
                        case 2:
                            super.inflate(b, off, len);
                            return 1;
                        default:
                            return super.inflate(b, off, 0);
                    }
                }
            };
            Stream s = new Stream(new Source(MATCH, 1, false), z, 1);
            System.out.println(" " + names[which]);
            for (int i = 0; i < 4; i++) {
                z.inflates = 0;
                call("read", () -> s.read(new byte[100], 0, 100));
            }
        }
    }

    /** Calls that throw, on an inflater whose last call left room and on one that filled its array. */
    static void failedCalls() throws Exception {
        System.out.println("== a call that throws");
        // raw: a stored block of one byte, then a block of the reserved type
        byte[] oneThenBad = hex("000100feff4107");
        Act[] acts = {
            z -> {
                z.setInput(BAD);
                direct(z, 8);
            },
            z -> {
                z.setInput(oneThenBad);
                direct(z, 1);
            },
            z -> {
                z.setInput(oneThenBad);
                direct(z, 8);
            },
            z -> z.inflate(new byte[4], 3, 2),
            z -> z.inflate((byte[]) null, 0, 0),
        };
        String[] names = {"damaged data", "one byte into one, then damage", "one byte into eight, then damage",
            "bad range", "null array"};
        for (int i = 0; i < acts.length; i++) {
            Logged z = new Logged(true);
            Stream s = new Stream(new Source(MATCH, 1, false), z, 1);
            Act act = acts[i];
            after(names[i] + ", no call before", new Object[] {z, s}, x -> {
                try {
                    act.run(x);
                    LOG.append("returned ");
                } catch (Exception e) {
                    LOG.append(e.getClass().getSimpleName() + " written " + x.getBytesWritten() + " ");
                }
                x.reset();
            });
            after(names[i] + ", after a full array", pending(), x -> {
                x.reset();
                try {
                    act.run(x);
                    LOG.append("returned ");
                } catch (Exception e) {
                    LOG.append(e.getClass().getSimpleName() + " written " + x.getBytesWritten() + " ");
                }
                x.reset();
            });
        }
    }

    static void strictSources() throws Exception {
        System.out.println("== a source that fails past the last needed byte");
        byte[][] inputs = {MATCH, HELLO, DICT};
        String[] names = {"MATCH", "HELLO", "DICT"};
        for (int k = 0; k < inputs.length; k++) {
            for (int size : new int[] {1, 9, 27, 100}) {
                for (int piece : new int[] {1, 100}) {
                    Logged z = new Logged(k == 0);
                    Stream s = new Stream(new Source(inputs[k], piece, true), z, 512);
                    int total = 0;
                    int calls = 0;
                    String end;
                    LOG.setLength(0);
                    try {
                        byte[] b = new byte[size];
                        int n;
                        while ((n = s.read(b, 0, size)) != -1) {
                            total += n;
                            calls++;
                            z.inflates = 0;
                        }
                        end = "-1";
                    } catch (Exception e) {
                        end = e.getClass().getSimpleName() + ": " + e.getMessage();
                    }
                    System.out.println("  " + names[k] + " size " + size + " piece " + piece + " -> " + total
                            + " bytes in " + calls + " reads, then " + end);
                }
            }
        }
        System.out.println(" input ends with the array full, the trailer comes later");
        for (int cut : new int[] {4, 5, 6}) {
            Logged z = new Logged(false);
            Stream s = new Stream(new Source(HELLO, HELLO.length - cut, false), z, 512);
            System.out.println(" cut " + cut);
            call("read 27", () -> s.read(new byte[27], 0, 27));
            call("read 27", () -> s.read(new byte[27], 0, 27));
            call("available", s::available);
        }
    }

    static void midRead() throws Exception {
        System.out.println("== closed or changed in the middle of a read");
        Logged z = new Logged(false);
        InflaterInputStream closing = new InflaterInputStream(new Source(HELLO, 100, false), z) {
            @Override
            protected void fill() throws IOException {
                LOG.append("FILL ");
                close();
            }
        };
        z.inflates = 55;
        call("fill closes", () -> closing.read(new byte[9], 0, 9));
        call("then", () -> closing.read(new byte[9], 0, 9));

        Logged first = new Logged(false);
        Inflater second = new Logged(true);
        Stream swapped = new Stream(new Source(HELLO, 100, false), first, 512) {
            @Override
            protected void fill() throws IOException {
                super.fill();
                inf = second;
                second.setInput(MATCH);
            }
        };
        call("fill swaps the inflater", () -> swapped.read(new byte[9], 0, 9));
        call("then", () -> swapped.read(new byte[9], 0, 9));

        // a full array from one inflater, then another one in the field
        Object[] state = pending();
        Logged fresh = new Logged(true);
        Stream s = (Stream) state[1];
        InflaterSwap.swap(s, fresh);
    }

    /** Only a subclass may set inf, so the swap after a full array has its own class. */
    static final class InflaterSwap extends Stream {
        InflaterSwap(Inflater z) {
            super(new Source(MATCH, 1, false), z, 1);
        }

        static void swap(Stream unused, Logged fresh) throws IOException {
            Logged z = new Logged(true);
            InflaterSwap s = new InflaterSwap(z);
            byte[] b = new byte[100];
            s.read(b, 0, 100);
            s.read(b, 0, 100);
            s.read(b, 0, 100);
            s.inf = fresh;
            call("read with a fresh inflater after a full array", () -> s.read(b, 0, 100));
            s.inf = z;
            call("read with the first one again", () -> s.read(b, 0, 100));
        }
    }

    public static void main(String[] args) throws Exception {
        constructors();
        afterFullOutput();
        withoutFullOutput();
        overriddenInflate();
        strictSources();
        midRead();
        failedCalls();
    }
}
