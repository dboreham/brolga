import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.GZIPInputStream;

/**
 * GZIPInputStream and InflaterInputStream: headers, trailers, members, errors, the other methods,
 * which calls they make on the stream below, and sources that break its contract.
 */
public class GzipStreams {
    /** Hands out at most {@code piece} bytes a call, can fail at a position, and logs its calls. */
    static final class Source extends InputStream {
        final ByteArrayInputStream data;
        final int piece;
        int failAt = -1;
        int emptyAt = -1;
        int position;
        StringBuilder log = new StringBuilder();

        Source(byte[] data, int piece) {
            this.data = new ByteArrayInputStream(data);
            this.piece = piece;
        }

        private void fail() throws IOException {
            if (failAt >= 0 && position >= failAt) {
                failAt = -1;
                throw new IOException("the source failed");
            }
        }

        @Override
        public int read() throws IOException {
            log.append('r');
            fail();
            int b = data.read();
            if (b >= 0) position++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            log.append('[').append(off).append(',').append(len).append(']');
            fail();
            if (emptyAt >= 0 && position >= emptyAt) {
                emptyAt = -1;
                log.append('0');
                return 0;
            }
            int n = data.read(b, off, Math.min(len, piece));
            if (n > 0) position += n;
            return n;
        }

        @Override
        public int available() {
            log.append('?');
            return data.available();
        }

        @Override
        public void close() {
            log.append('c');
        }

        String drain() {
            String s = log.toString();
            log.setLength(0);
            return s;
        }
    }

    static final class Gzip extends GZIPInputStream {
        Gzip(InputStream in, int size) throws IOException {
            super(in, size);
        }

        String state() {
            String s = "len " + len + " eos " + eos + " crc " + crc.getValue() + " buf " + buf.length + " remaining "
                    + inf.getRemaining() + " finished " + inf.finished();
            try {
                return s + " in " + inf.getBytesRead() + " out " + inf.getBytesWritten();
            } catch (IllegalStateException e) {
                return s + " ended";
            }
        }
    }

    static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** The data in one stored block. */
    static byte[] stored(byte[] data) {
        byte[] b = new byte[data.length + 5];
        b[0] = 1;
        b[1] = (byte) data.length;
        b[2] = (byte) (data.length >> 8);
        b[3] = (byte) ~b[1];
        b[4] = (byte) ~b[2];
        System.arraycopy(data, 0, b, 5, data.length);
        return b;
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    static byte[] le(long value, int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (value >>> 8 * i);
        return b;
    }

    static byte[] header(int flags, int extra) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {31, -117, 8, (byte) flags, 1, 2, 3, 4, 0, 3});
        if ((flags & 4) != 0) {
            out.writeBytes(le(extra, 2));
            out.writeBytes(new byte[extra]);
        }
        if ((flags & 8) != 0) out.writeBytes("name\0".getBytes());
        if ((flags & 16) != 0) out.writeBytes("a comment\0".getBytes());
        if ((flags & 2) != 0) {
            CRC32 c = new CRC32();
            c.update(out.toByteArray());
            out.writeBytes(le(c.getValue(), 2));
        }
        return out.toByteArray();
    }

    static byte[] member(int flags, int extra, byte[] data, byte[] deflate) {
        CRC32 c = new CRC32();
        c.update(data);
        return join(header(flags, extra), deflate, le(c.getValue(), 4), le(data.length, 4));
    }

    static byte[] member(String text) {
        return member(0, 0, text.getBytes(), stored(text.getBytes()));
    }

    static String describe(Throwable t) {
        return t.getClass().getName() + ": " + t.getMessage();
    }

    /** Reads to the end with one size and prints what every call did. */
    static void read(String name, byte[] file, int buffer, int piece, int size) {
        System.out.println("== " + name + " (buffer " + buffer + ", piece " + piece + ", read " + size + ")");
        Source source = new Source(file, piece);
        Gzip in;
        try {
            in = new Gzip(source, buffer);
        } catch (IOException | RuntimeException e) {
            System.out.println("new -> " + describe(e) + " " + source.drain());
            return;
        }
        System.out.println("new " + source.drain() + " | " + in.state());
        drain(in, source, size);
    }

    static void drain(Gzip in, Source source, int size) {
        CRC32 sum = new CRC32();
        byte[] b = new byte[size];
        int total = 0;
        for (int calls = 1; calls < 2000; calls++) {
            try {
                int n = in.read(b, 0, size);
                if (n < 0) {
                    System.out.println("end after " + calls + " calls, " + total + " bytes " + sum.getValue() + " "
                            + source.drain() + " | " + in.state());
                    System.out.println("again " + in.read() + " " + in.available() + " " + source.drain());
                    return;
                }
                sum.update(b, 0, n);
                total += n;
                if (calls <= 6 || source.log.length() > 0 && calls <= 40) {
                    System.out.println("read " + n + " " + source.drain() + " | " + in.state());
                }
            } catch (IOException e) {
                System.out.println(describe(e) + " after " + total + " bytes " + source.drain() + " | " + in.state());
                try {
                    System.out.println("then " + in.read(b, 0, size) + " " + source.drain() + " | " + in.state());
                } catch (IOException again) {
                    System.out.println("then " + describe(again) + " " + source.drain() + " | " + in.state());
                }
                return;
            }
        }
        System.out.println("no end");
    }

    static void headers() {
        byte[] data = "header fields".getBytes();
        for (int flags : new int[] {0, 1, 2, 4, 8, 16, 30, 0xe0, 0xff}) {
            read("flags " + flags, member(flags, 3, data, stored(data)), 512, 1000, 100);
            read("flags " + flags + " in small pieces", member(flags, 300, data, stored(data)), 7, 1, 100);
        }
        read("empty extra field", member(4, 0, data, stored(data)), 512, 1000, 100);
        byte[] m = member(30, 200, data, stored(data));
        for (int cut = 0; cut < m.length; cut += cut < 24 || cut > m.length - 30 ? 1 : 17) {
            read("cut at " + cut, Arrays.copyOf(m, cut), 512, 1000, 100);
        }
        byte[] bad = m.clone();
        bad[1] = 0;
        read("magic", bad, 512, 1000, 100);
        bad = m.clone();
        bad[2] = 7;
        read("method", bad, 512, 1000, 100);
        bad = m.clone();
        bad[12]++;
        read("header check", bad, 512, 1000, 100);
    }

    static void trailers() {
        byte[] m = member("trailer");
        for (int i = 1; i <= 8; i++) {
            byte[] bad = m.clone();
            bad[bad.length - i] ^= 4;
            read("trailer byte " + i + " from the end", bad, 512, 1000, 100);
            read("trailer cut by " + i, Arrays.copyOf(m, m.length - i), 512, 1000, 100);
        }
        byte[] damaged = m.clone();
        damaged[10] = 7;
        read("damaged data", damaged, 512, 1000, 100);
    }

    /** Reads to the end of a source that gives no bytes once, when it has given emptyAt of them. */
    static void emptyRead(String name, byte[] file, int piece, int emptyAt) {
        System.out.println("== " + name);
        Source source = new Source(file, piece);
        source.emptyAt = emptyAt;
        try {
            drain(new Gzip(source, 512), source, 100);
        } catch (IOException e) {
            System.out.println(describe(e) + " " + source.drain());
        }
    }

    static void members() {
        byte[] a = member("first, ");
        byte[] b = member(30, 40, "second".getBytes(), stored("second".getBytes()));
        byte[] empty = member("");
        byte[] file = join(a, b, empty, a);
        for (int buffer : new int[] {1, 2, 8, 9, 10, 18, 26, 27, 28, 512}) {
            read("four members", file, buffer, 1000, 100);
        }
        for (int piece : new int[] {1, 3, 9, 10, 11}) {
            read("four members", file, 512, piece, 4);
        }
        read("then zeros", join(a, new byte[20]), 512, 1000, 100);
        read("then one byte", join(a, new byte[] {31}), 512, 1000, 100);
        read("then a header's start", join(a, new byte[] {31, -117, 8, 0}), 512, 1000, 100);
        read("then an unknown method", join(a, new byte[] {31, -117, 9, 0, 0, 0, 0, 0, 0, 0}), 512, 1000, 100);
        read("then a header and no data", join(a, header(0, 0)), 512, 1000, 100);
        read("then a header and no data, small buffer", join(a, header(0, 0)), 4, 1000, 100);
        read("then a header and damage", join(a, header(0, 0), new byte[] {7}), 512, 1000, 100);
        ByteArrayOutputStream many = new ByteArrayOutputStream();
        for (int i = 0; i < 900; i++) many.writeBytes(empty);
        many.writeBytes(a);
        read("900 empty members", many.toByteArray(), 512, 1000, 100);
        // two members of 30 bytes, read so that the second header starts after and inside the buffer
        emptyRead("no bytes in the first header", join(a, a), 1000, 4);
        emptyRead("no bytes in a header read from the stream", join(a, a), 12, 34);
        emptyRead("no bytes in a header that starts in the buffer", join(a, a), 24, 34);

        for (int failAt = 0; failAt <= file.length; failAt += 3) {
            System.out.println("== source fails at " + failAt);
            Source source = new Source(file, 13);
            source.failAt = failAt;
            try {
                Gzip in = new Gzip(source, 16);
                drain(in, source, 20);
            } catch (IOException e) {
                System.out.println(describe(e) + " " + source.drain());
            }
        }
    }

    static void call(String name, Source source, Call c) {
        String result;
        try {
            result = String.valueOf(c.run());
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (Exception e) {
            result = describe(e);
        }
        System.out.println(name + " -> " + result + " " + (source == null ? "" : source.drain()));
    }

    interface Call {
        Object run() throws Exception;
    }

    static void constructors() {
        System.out.println("== constructors");
        call("gzip null", null, () -> new GZIPInputStream(null));
        call("gzip null size 0", null, () -> new GZIPInputStream(null, 0));
        Source source = new Source(member("x"), 100);
        call("gzip size 0", source, () -> new GZIPInputStream(source, 0));
        call("gzip size -1", source, () -> new GZIPInputStream(source, -1));
        call("inflate null stream", source, () -> new InflaterInputStream(null));
        call("inflate null inflater", source, () -> new InflaterInputStream(source, null));
        call("inflate null inflater, size 0", source, () -> new InflaterInputStream(source, null, 0));
        call("inflate size 0", source, () -> new InflaterInputStream(source, new Inflater(), 0));
        System.out.println(GZIPInputStream.GZIP_MAGIC);
    }

    static void otherMethods() throws IOException {
        System.out.println("== other methods");
        byte[] text = "abcdefghij".repeat(200).getBytes();
        byte[] file = member(0, 0, text, stored(text));
        Source source = new Source(file, 100);
        GZIPInputStream in = new GZIPInputStream(source);
        source.drain();
        call("available", source, () -> in.available());
        call("read()", source, () -> in.read());
        call("skip -1", source, () -> in.skip(-1));
        call("skip 0", source, () -> in.skip(0));
        call("skip 700", source, () -> in.skip(700));
        call("read null", source, () -> in.read(null, 0, 1));
        call("read bad range", source, () -> in.read(new byte[4], 3, 2));
        call("read nothing", source, () -> in.read(new byte[4], 4, 0));
        call("read(byte[])", source, () -> in.read(new byte[9]));
        call("readNBytes", source, () -> new String(in.readNBytes(13)));
        call("markSupported", source, () -> in.markSupported());
        call("mark", source, () -> { in.mark(5); return "ok"; });
        call("reset", source, () -> { in.reset(); return "ok"; });
        call("skip far", source, () -> in.skip(Long.MAX_VALUE));
        call("available", source, () -> in.available());
        call("skip at end", source, () -> in.skip(5));
        call("read null at end", source, () -> in.read(null, 0, 1));
        call("read bad range at end", source, () -> in.read(new byte[4], 3, 2));
        call("close", source, () -> { in.close(); return "ok"; });
        call("close again", source, () -> { in.close(); return "ok"; });
        call("read", source, () -> in.read());
        call("read bad range", source, () -> in.read(new byte[4], 3, 2));
        call("available", source, () -> in.available());
        call("skip", source, () -> in.skip(1));
        call("skip -1", source, () -> in.skip(-1));

        Source again = new Source(file, 100);
        GZIPInputStream whole = new GZIPInputStream(again);
        call("readAllBytes", again, () -> whole.readAllBytes().length);
        Source third = new Source(file, 100);
        ByteArrayOutputStream copy = new ByteArrayOutputStream();
        GZIPInputStream transfer = new GZIPInputStream(third);
        call("transferTo", third, () -> transfer.transferTo(copy));
    }

    /** An InflaterInputStream over a zlib stream, with an inflater of the caller's or its own. */
    static void inflaterStreams() throws IOException {
        System.out.println("== InflaterInputStream");
        // "Hello, hello, hello, world!" in the zlib format
        byte[] hello = bytes("789cf348cdc9c9d751c840a1caf38b72521401829a094a");
        for (int buffer : new int[] {1, 5, 512}) {
            Source source = new Source(hello, 1000);
            Inflater inflater = new Inflater();
            InflaterInputStream in = new InflaterInputStream(source, inflater, buffer);
            for (int i = 0; i < 12; i++) {
                call("read 6", source, () -> in.read(new byte[6]));
            }
            call("close", source, () -> { in.close(); return "ok"; });
            // the caller's inflater is still open
            call("inflater", source, () -> inflater.getBytesWritten());
        }
        Source source = new Source(hello, 1000);
        InflaterInputStream own = new InflaterInputStream(source);
        call("read", source, () -> own.read());
        call("close", source, () -> { own.close(); return "ok"; });

        // cut short at each place
        for (int cut = 0; cut < hello.length; cut++) {
            Source shortened = new Source(Arrays.copyOf(hello, cut), 4);
            InflaterInputStream in = new InflaterInputStream(shortened);
            call("cut " + cut, shortened, () -> new String(in.readAllBytes()));
        }
        Source junk = new Source("junk and more junk".getBytes(), 100);
        InflaterInputStream bad = new InflaterInputStream(junk);
        call("damaged", junk, () -> bad.read());
        call("damaged again", junk, () -> bad.read());
        call("available", junk, () -> bad.available());

        // a stream that wants a dictionary ends there, until the inflater is given it
        byte[] withDictionary = bytes("78bb1d540489cb00b11532904400402506bd");
        Source wants = new Source(withDictionary, 100);
        Inflater inflater = new Inflater();
        InflaterInputStream in = new InflaterInputStream(wants, inflater);
        call("read", wants, () -> in.read(new byte[50]));
        call("available", wants, () -> in.available());
        inflater.setDictionary("hello, world".getBytes());
        call("read", wants, () -> in.read(new byte[50]));
        call("available", wants, () -> in.available());
    }

    /** The order of inflate calls and source reads once the caller's array has been filled. */
    static void fullOutput() throws IOException {
        System.out.println("== after a full output");
        // a fixed block with one literal and a long match, so that output waits with no input left
        byte[] match = bytes("4b4c1c05c40200");
        for (int size : new int[] {1, 7, 100}) {
            Source source = new Source(match, 1);
            Inflater inflater = new Inflater(true);
            InflaterInputStream in = new InflaterInputStream(source, inflater, 1);
            for (int i = 0; i < 8; i++) {
                call("read " + size, source, () -> in.read(new byte[size]));
            }
        }
        // a stored block of 40 bytes of which the source gives 8, then the rest
        byte[] start = bytes("002800d7ff7878787878787878");
        for (int which = 0; which < 6; which++) {
            Source source = new Source(join(start, "y".repeat(32).getBytes()), 13);
            Inflater inflater = new Inflater(true);
            InflaterInputStream in = new InflaterInputStream(source, inflater);
            call("read 8", source, () -> in.read(new byte[8]));
            switch (which) {
                case 0 -> {}
                case 1 -> inflater.reset();
                case 2 -> inflater.setInput(new byte[0]);
                case 3 -> call("direct inflate", source, () -> describeInflate(inflater, 8));
                case 4 -> call("direct inflate of nothing", source, () -> describeInflate(inflater, 0));
                default -> inflater.setDictionary(new byte[1]);
            }
            call("read 8", source, () -> in.read(new byte[8]));
            call("read 20", source, () -> in.read(new byte[20]));
            call("read 8", source, () -> in.read(new byte[8]));
        }
    }

    static String describeInflate(Inflater inflater, int size) throws Exception {
        return inflater.inflate(new byte[size]) + " remaining " + inflater.getRemaining();
    }

    /** Gives the bytes of {@code head}, then one value for good, and fails after 1,000 calls. */
    static class Stuck extends InputStream {
        final byte[] head;
        final int then;
        boolean signed; // read() gives a byte with its sign
        int position;
        int calls;

        Stuck(byte[] head, int then) {
            this.head = head;
            this.then = then;
        }

        private void count() {
            if (++calls > 1000) throw new AssertionError("no end");
        }

        @Override
        public int read() {
            count();
            if (position == head.length) return then;
            byte b = head[position++];
            return signed ? b : b & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            count();
            if (position == head.length) return then;
            int n = Math.min(len, head.length - position);
            System.arraycopy(head, position, b, off, n);
            position += n;
            return n;
        }
    }

    static void stuck(String name, InputStream source) {
        String result;
        try {
            result = "read " + new String(new GZIPInputStream(source).readAllBytes());
        } catch (IOException | RuntimeException | AssertionError e) {
            result = describe(e);
        }
        int calls = source instanceof Stuck s ? s.calls : ((NoByte) source).calls;
        System.out.println(name + " -> " + result + " in " + calls + " calls");
    }

    /** The ten bytes that every header starts with. */
    static byte[] fixed(int flags) {
        return new byte[] {31, -117, 8, (byte) flags, 0, 0, 0, 0, 0, 0};
    }

    static void valuesThatAreNoBytes() {
        System.out.println("== values that are no bytes");
        Stuck signed = new Stuck(member("signed"), -2);
        signed.signed = true;
        stuck("signed bytes", signed);
        byte[] first = member("first");
        byte[] name = join(fixed(8), "na".getBytes());
        byte[] comment = join(fixed(16), "a ".getBytes());
        for (int value : new int[] {-2, 256}) {
            stuck(value + " in the name", new Stuck(name, value));
            stuck(value + " in the comment", new Stuck(comment, value));
            stuck(value + " in a later member's name", new Stuck(join(first, name), value));
            stuck(value + " in a later member's comment", new Stuck(join(first, comment), value));
            stuck(value + " in a trailer", new Stuck(Arrays.copyOf(first, first.length - 8), value));
        }
        // a negative count while an extra field of five bytes is skipped
        byte[] extra = join(fixed(4), le(5, 2));
        stuck("-2 bytes of an extra field", new Stuck(extra, -2));
        stuck("-2 bytes of a later member's extra field", new Stuck(join(first, extra), -2));
    }

    /** A nested class of a source that answers a later read with another stream in place. */
    static final class Replaced extends GZIPInputStream {
        Replaced(InputStream source) throws IOException {
            super(source);
        }

        void replace() {
            in = new ByteArrayInputStream(new byte[0]);
        }
    }

    /** The values that are no bytes, the ones far from a byte too, and the class the report names. */
    static void reportsOfNoByte() {
        System.out.println("== reports of values that are no bytes");
        byte[] first = member("first");
        byte[] name = join(fixed(8), "na".getBytes());
        byte[] cut = Arrays.copyOf(first, first.length - 8);
        // enough of a second header for it to start in the buffer and go on in the stream
        byte[] longName = join(fixed(8), "a name of more than thirty bytes".getBytes());
        for (int value : new int[] {-1, -2, -256, 256, 1000, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            stuck(value + " at the start", new Stuck(new byte[0], value));
            stuck(value + " in an extra field's length", new Stuck(fixed(4), value));
            stuck(value + " in a first header", new Stuck(name, value));
            stuck(value + " in a later header", new Stuck(join(first, name), value));
            stuck(value + " in a long later header", new Stuck(join(first, longName), value));
            stuck(value + " in a trailer", new Stuck(cut, value));
            stuck(value + " from an anonymous class", new Stuck(name, value) {});
            class Local extends Stuck {
                Local() {
                    super(name, value);
                }
            }
            stuck(value + " from a local class", new Local());
            stuck(value + " from a top-level class", new NoByte(value));
        }

        // the report names what in holds once the read has returned
        Replaced[] stream = new Replaced[1];
        Stuck replacing = new Stuck(cut, 256) {
            @Override
            public int read() {
                if (position == head.length) stream[0].replace();
                return super.read();
            }
        };
        try {
            stream[0] = new Replaced(replacing);
            stream[0].readAllBytes();
        } catch (IOException e) {
            System.out.println("replaced -> " + describe(e));
        }
    }

    /** Reads the stream that is reading it, to the end, in the call with the number {@code at}. */
    static final class Reenters extends InputStream {
        final ByteArrayInputStream data;
        final int piece;
        final int at;
        int calls;
        GZIPInputStream stream;
        String inner = "";

        Reenters(byte[] data, int piece, int at) {
            this.data = new ByteArrayInputStream(data);
            this.piece = piece;
            this.at = at;
        }

        private void reenter() {
            if (calls++ != at || stream == null) return;
            byte[] b = new byte[9];
            for (int i = 0, ends = 0; i < 20 && ends < 3; i++) {
                try {
                    int n = stream.read(b, 0, b.length);
                    if (n < 0) {
                        inner += "[end]";
                        ends++;
                    } else {
                        inner += new String(b, 0, n) + "|";
                    }
                } catch (IOException e) {
                    inner += "{" + e.getMessage() + "}";
                    ends++;
                }
            }
        }

        @Override
        public int read() {
            reenter();
            return data.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            reenter();
            return data.read(b, off, Math.min(len, piece));
        }
    }

    static void reentrant() {
        System.out.println("== a source that reads the stream during a later header");
        byte[] named = "second".getBytes();
        byte[] file = join(member("first"), member(8, 0, named, stored(named)), member("third"));
        for (int piece : new int[] {24, 30}) {
            for (int at = 5; at <= 20; at++) {
                Reenters source = new Reenters(file, piece, at);
                String result;
                try {
                    source.stream = new GZIPInputStream(source, 40);
                    result = new String(source.stream.readAllBytes());
                } catch (IOException e) {
                    result = describe(e);
                }
                System.out.println("piece " + piece + " call " + at + " -> " + result + ", inner " + source.inner);
            }
        }
    }

    /** Claims every byte asked for, without any data, for more calls than 2 GB take. */
    static final class Claims extends InflaterInputStream {
        int calls;

        Claims() {
            super(new ByteArrayInputStream(new byte[0]));
        }

        @Override
        public int read(byte[] b, int off, int len) {
            return ++calls > 5_000_000 ? -1 : len;
        }
    }

    static void longSkip() throws IOException {
        System.out.println("== skip past 2 GB");
        Claims claims = new Claims();
        System.out.println("skipped " + claims.skip(Long.MAX_VALUE));
    }

    /** An inflater that says which calls reach it. */
    static class Told extends Inflater {
        final Source log;

        Told(Source log) {
            this.log = log;
        }

        Told(Source log, boolean nowrap) {
            super(nowrap);
            this.log = log;
        }

        @Override
        public boolean finished() {
            log.log.append('F');
            return super.finished();
        }

        @Override
        public boolean needsDictionary() {
            log.log.append('D');
            return super.needsDictionary();
        }

        @Override
        public boolean needsInput() {
            log.log.append('N');
            return super.needsInput();
        }

        @Override
        public void setInput(byte[] b, int off, int len) {
            log.log.append("set(").append(off).append(',').append(len).append(')');
            super.setInput(b, off, len);
        }

        @Override
        public int inflate(byte[] b, int off, int len) throws DataFormatException {
            log.log.append("inflate(").append(off).append(',').append(len).append(')');
            return super.inflate(b, off, len);
        }
    }

    /** Shows its calls of fill() and lets them be made by hand. */
    static class Filling extends InflaterInputStream {
        final Source source;

        Filling(Source source, Inflater inflater, int size) {
            super(source, inflater, size);
            this.source = source;
        }

        @Override
        protected void fill() throws IOException {
            source.log.append("fill ");
            super.fill();
        }

        Object byHand() throws IOException {
            super.fill();
            return state();
        }

        String state() {
            return "len " + len + " remaining " + inf.getRemaining();
        }

        void use(Inflater inflater) {
            inf = inflater;
        }
    }

    /** An inflater that only answers with the numbers it is given. */
    static Inflater answering(int... answers) {
        return new Inflater() {
            int next;

            @Override
            public boolean needsInput() {
                return false;
            }

            @Override
            public int inflate(byte[] b, int off, int len) {
                System.out.println("  inflate " + off + " " + len);
                return answers[next++];
            }
        };
    }

    static Inflater damaged(DataFormatException e) {
        return new Inflater() {
            @Override
            public int inflate(byte[] b, int off, int len) throws DataFormatException {
                throw e;
            }
        };
    }

    static void calls() throws IOException {
        System.out.println("== calls");
        byte[] hello = bytes("789cf348cdc9c9d751c840a1caf38b72521401829a094a");
        Source source = new Source(hello, 10);
        Filling in = new Filling(source, new Told(source), 8);
        for (int i = 0; i < 9; i++) {
            call("read 5", source, () -> in.read(new byte[9], 2, 5));
        }
        call("read nothing", source, () -> in.read(new byte[9], 9, 0));
        // a full output leaves some waiting, which is taken before any more input
        Source held = new Source(bytes("4b4c1c05c40200"), 1);
        Filling full = new Filling(held, new Inflater(true), 1);
        for (int i = 0; i < 5; i++) {
            call("read 100", held, () -> full.read(new byte[100]));
        }

        Source hand = new Source(hello, 10);
        Filling by = new Filling(hand, new Told(hand), 16);
        call("fill", hand, () -> by.byHand());
        hand.emptyAt = 0;
        call("fill with no bytes", hand, () -> by.byHand());
        hand.failAt = 0;
        call("fill fails", hand, () -> by.byHand());
        call("state", null, () -> by.state());
        for (int i = 0; i < 3; i++) {
            call("fill", hand, () -> by.byHand());
        }
        call("state", null, () -> by.state());
        call("available", null, () -> by.available());
        by.close();
        call("fill when closed", hand, () -> by.byHand());

        // fill() does not use the one-array read of a source
        InputStream whole = new ByteArrayInputStream(hello) {
            @Override
            public int read(byte[] b) throws IOException {
                throw new IOException("read(byte[])");
            }
        };
        call("source's read(byte[])", null, () -> new InflaterInputStream(whole).read(new byte[50]));

        for (DataFormatException e : new DataFormatException[] {new DataFormatException(),
                new DataFormatException(""), new DataFormatException("odd")}) {
            InflaterInputStream bad = new InflaterInputStream(new ByteArrayInputStream(hello), damaged(e));
            call("damaged", null, () -> bad.read(new byte[4]));
            call("available", null, () -> bad.available());
        }

        InputStream none = InputStream.nullInputStream();
        call("zeros, then 2", null, () -> new InflaterInputStream(none, answering(0, 0, 2)).read(new byte[7], 1, 4));
        InflaterInputStream negative = new InflaterInputStream(none, answering(-1, -5));
        call("-1", null, () -> negative.read(new byte[4]));
        call("available", null, () -> negative.available());
        call("-5", null, () -> negative.read(new byte[4]));

        // fill() that gives no input is called again, whatever len says
        for (int set : new int[] {-1, 0, 5}) {
            InflaterInputStream hollow = new InflaterInputStream(none) {
                int turns;

                @Override
                protected void fill() {
                    if (++turns > 3) throw new IllegalStateException("turn " + turns);
                    len = set;
                }
            };
            call("fill that sets len " + set, null, () -> hollow.read(new byte[4]));
        }
        InflaterInputStream swapping = new InflaterInputStream(none) {
            @Override
            protected void fill() {
                inf = answering(3);
            }
        };
        call("fill that changes inf", null, () -> swapping.read(new byte[4]));

        try {
            new InflaterInputStream(none).read(null, 0, 1);
        } catch (NullPointerException e) {
            System.out.println("read null: " + e.getMessage());
        }
    }

    static void argumentPairs() {
        System.out.println("== pairs of wrong arguments");
        Source source = new Source(member("x"), 100);
        Inflater inflater = new Told(source);
        for (int size : new int[] {1, 0, -1, Integer.MIN_VALUE}) {
            for (InputStream in : new InputStream[] {source, null}) {
                for (Inflater inf : new Inflater[] {inflater, null}) {
                    String name = (in == null ? "null" : "in") + "," + (inf == null ? "null" : "inf") + "," + size;
                    call(name, source, () -> {
                        new InflaterInputStream(in, inf, size);
                        return "made";
                    });
                }
            }
        }
        call("null stream, the largest size", source,
                () -> new InflaterInputStream(null, inflater, Integer.MAX_VALUE));
    }

    /** Acts on an inflater between two reads of a stream. */
    interface Act {
        void run(Inflater inflater) throws Exception;
    }

    // raw: a literal and long matches, so that output waits when all input is used
    static final String MATCH = "4b4c1c05c40200";

    /** Acts, then reads twice. */
    static void actThenRead(String name, Filling in, Inflater inflater, Act act) {
        call(name, in.source, () -> {
            act.run(inflater);
            return "ok";
        });
        for (int i = 0; i < 2; i++) {
            call("  read 100", in.source, () -> in.read(new byte[100]));
        }
    }

    /**
     * Whether the next read asks fill() before inflate(), after what the program did to the
     * inflater: on a stream that has just filled its array and used all input, and on a new one.
     */
    static void betweenReads() throws IOException {
        System.out.println("== between two reads");
        Act[] acts = {
            inflater -> {},
            inflater -> inflater.reset(),
            inflater -> inflater.setInput(new byte[0]),
            inflater -> inflater.setDictionary(new byte[1]),
            inflater -> inflater.inflate(new byte[8]),
            inflater -> inflater.inflate(new byte[2000]),
            inflater -> inflater.inflate(new byte[0]),
            inflater -> {
                inflater.inflate(new byte[2000]);
                inflater.inflate(new byte[0]);
            },
            inflater -> inflater.end(),
            // a call that throws, once with a reserved block type and once after one byte of output
            inflater -> thrown(inflater, "07", 8),
            inflater -> thrown(inflater, "000100feff4107", 1),
            inflater -> {
                inflater.reset();
                try {
                    inflater.inflate(new byte[4], 3, 2);
                } catch (ArrayIndexOutOfBoundsException e) {
                    System.out.println("  bad range");
                }
            },
            // the stream ends in a call that fills its array
            inflater -> {
                inflater.reset();
                inflater.setInput(bytes("cb0400"));
                inflater.inflate(new byte[1]);
                System.out.println("  finished " + inflater.finished());
                inflater.reset();
            },
            inflater -> {
                inflater.setInput(bytes(MATCH), 0, 4);
                inflater.inflate(new byte[8]);
            },
            // a call with no room on an inflater that has already finished
            inflater -> {
                inflater.reset();
                inflater.setInput(bytes("cb0400"));
                inflater.inflate(new byte[8]);
                inflater.inflate(new byte[0]);
                inflater.reset();
            },
        };
        for (int i = 0; i < acts.length; i++) {
            Source source = new Source(bytes(MATCH), 1);
            Inflater inflater = new Told(source, true);
            Filling in = new Filling(source, inflater, 1);
            for (int reads = 0; reads < 3; reads++) {
                in.read(new byte[100]);
            }
            source.drain();
            actThenRead("after a full array, act " + i, in, inflater, acts[i]);

            Source unread = new Source(bytes(MATCH), 1);
            Inflater other = new Told(unread, true);
            actThenRead("new stream, act " + i, new Filling(unread, other, 1), other, acts[i]);
        }

        // the knowledge goes with the inflater, not with the stream
        Source source = new Source(bytes(MATCH), 1);
        Inflater first = new Told(source, true);
        Filling in = new Filling(source, first, 1);
        for (int reads = 0; reads < 3; reads++) {
            in.read(new byte[100]);
        }
        source.drain();
        in.use(new Told(source, true));
        call("another inflater", source, () -> in.read(new byte[100]));
        in.use(first);
        call("the first again", source, () -> in.read(new byte[100]));

        // a dictionary asked for by a call with no room, and by one with room
        byte[] wanted = bytes("78bb1d540489cb00b11532904400402506bd");
        for (int size : new int[] {0, 8}) {
            Source rest = new Source(Arrays.copyOfRange(wanted, 6, wanted.length), 100);
            Inflater inflater = new Told(rest);
            inflater.setInput(wanted, 0, 6);
            actThenRead("dictionary, room for " + size, new Filling(rest, inflater, 512), inflater, x -> {
                x.inflate(new byte[size]);
                x.setDictionary("hello, world".getBytes());
            });
        }
    }

    static void thrown(Inflater inflater, String data, int size) {
        inflater.reset();
        inflater.setInput(bytes(data));
        try {
            inflater.inflate(new byte[size]);
        } catch (DataFormatException e) {
            System.out.println("  " + e.getMessage());
        }
        inflater.reset();
    }

    /** An inflater that asks its superclass for less than it was asked. */
    static Inflater askingAtMost(Source log, int most) {
        return new Told(log, true) {
            int turns;

            @Override
            public int inflate(byte[] b, int off, int len) throws DataFormatException {
                if (++turns > 6) throw new IllegalStateException("turn " + turns);
                return super.inflate(b, off, Math.min(len, most));
            }
        };
    }

    static void shortInflateAndClosingFill() throws IOException {
        System.out.println("== less asked for than given, and a fill() that closes");
        // room for none is filled by nothing, so no more input is asked for
        for (int most : new int[] {3, 0}) {
            Source source = new Source(bytes(MATCH), 1);
            Filling in = new Filling(source, askingAtMost(source, most), 1);
            for (int i = 0; i < 4; i++) {
                call("read at most " + most, source, () -> in.read(new byte[100]));
            }
        }
        // the caller's inflater stays open, so only a second check of the stream could end this
        InflaterInputStream closing = new InflaterInputStream(InputStream.nullInputStream(), new Inflater()) {
            int turns;

            @Override
            protected void fill() throws IOException {
                if (++turns > 3) throw new IllegalStateException("turn " + turns);
                close();
            }
        };
        call("fill closes", null, () -> closing.read(new byte[4]));
        call("then", null, () -> closing.read(new byte[4]));
    }

    /** A source that fails on any read after its last byte: no read may ask for more than it needs. */
    static void noReadTooFar() throws IOException {
        System.out.println("== no read past the last needed byte");
        byte[][] inputs = {bytes(MATCH), bytes("789cf348cdc9c9d751c840a1caf38b72521401829a094a")};
        for (byte[] input : inputs) {
            for (int size : new int[] {1, 9, 27, 100}) {
                for (int piece : new int[] {1, 100}) {
                    Source source = new Source(input, piece);
                    source.failAt = input.length;
                    InflaterInputStream in =
                            new InflaterInputStream(source, new Inflater(input.length == 7));
                    byte[] b = new byte[size];
                    int total = 0;
                    for (int n; (n = in.read(b)) != -1;) {
                        total += n;
                    }
                    System.out.println(input.length + " bytes, read " + size + ", piece " + piece + " -> " + total);
                }
            }
        }
    }

    public static void main(String[] args) throws IOException {
        headers();
        trailers();
        members();
        constructors();
        otherMethods();
        inflaterStreams();
        fullOutput();
        valuesThatAreNoBytes();
        reportsOfNoByte();
        reentrant();
        longSkip();
        calls();
        argumentPairs();
        betweenReads();
        shortInflateAndClosingFill();
        noReadTooFar();
    }
}

/** A top-level class of a source that answers every read with one value. */
class NoByte extends InputStream {
    final int value;
    int calls;

    NoByte(int value) {
        this.value = value;
    }

    @Override
    public int read() {
        calls++;
        return value;
    }
}
