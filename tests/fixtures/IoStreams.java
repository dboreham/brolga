import java.io.*;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Vector;

/** The java.io byte and char streams: results, end of input, marks, and exceptions. */
public class IoStreams {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            Object result = step.run();
            if (result instanceof byte[] bytes) {
                result = Arrays.toString(bytes);
            } else if (result instanceof char[] chars) {
                result = esc(new String(chars));
            } else if (result instanceof String s) {
                result = esc(s);
            }
            System.out.println(label + ": " + result);
        } catch (Exception e) {
            System.out.println(label + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c < 0x20 || c >= 0x7f) {
                b.append("\\u").append(Integer.toHexString(c));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            b[i] = (byte) values[i];
        }
        return b;
    }

    static String readAll(Reader r) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int c = r.read(); c >= 0; c = r.read()) {
            s.append((char) c);
        }
        return s.toString();
    }

    /** Closing an encoding writer closes its stream once, whatever fails on the way. */
    static void writerCloseFailures() {
        for (String failing : new String[] {"none", "write", "flush", "close", "write close", "flush close"}) {
            int[] closes = {0};
            OutputStream target = new OutputStream() {
                public void write(int b) throws IOException {
                    if (failing.contains("write")) {
                        throw new IOException("no write");
                    }
                }

                public void flush() throws IOException {
                    if (failing.contains("flush")) {
                        throw new IOException("no flush");
                    }
                }

                public void close() throws IOException {
                    closes[0]++;
                    if (failing.contains("close")) {
                        throw new IOException("no close");
                    }
                }
            };
            OutputStreamWriter writer = new OutputStreamWriter(target, StandardCharsets.UTF_8);
            show("writer " + failing + " write", () -> {
                writer.write("text");
                return "ok";
            });
            for (int time = 0; time < 2; time++) {
                show("writer " + failing + " close " + time, () -> {
                    try {
                        writer.close();
                    } catch (IOException e) {
                        return e.getMessage() + " " + Arrays.toString(e.getSuppressed()) + " " + closes[0];
                    }
                    return "ok " + closes[0];
                });
            }
        }
    }

    static void skipAtEnd() {
        for (String text : new String[] {"", "ab"}) {
            StringReader reader = new StringReader(text);
            show("skip all '" + text + "'", () -> reader.skip(10));
            for (long n : new long[] {1, 0, -1, -10}) {
                show("skip at end '" + text + "' " + n, () -> reader.skip(n));
            }
            show("after skip '" + text + "'", () -> reader.read());
        }
    }

    /** Which ranges a buffered stream refuses itself, and which it leaves to the stream below. */
    static void bufferedRanges() {
        StringBuilder seen = new StringBuilder();
        OutputStream sink = new OutputStream() {
            @Override
            public void write(int b) {
                seen.append(" int");
            }

            @Override
            public void write(byte[] b, int off, int len) {
                seen.append(" " + (b == null ? "null" : b.length) + ":" + off + ":" + len);
            }
        };
        int[] values = {Integer.MIN_VALUE, -1, 0, 1, 3, 4, 5, 9, Integer.MAX_VALUE};
        for (int pending : new int[] {0, 3}) {
            for (byte[] data : new byte[][] {new byte[6], new byte[0], null}) {
                for (int off : values) {
                    for (int len : values) {
                        seen.setLength(0);
                        BufferedOutputStream out = new BufferedOutputStream(sink, 4);
                        String result = "ok";
                        try {
                            for (int i = 0; i < pending; i++) {
                                out.write('p');
                            }
                            out.write(data, off, len);
                        } catch (NullPointerException e) {
                            result = "NullPointerException";
                        } catch (IOException | RuntimeException e) {
                            result = e.getClass().getName() + ": " + e.getMessage();
                        }
                        seen.append(" then");
                        try {
                            out.flush();
                        } catch (IOException e) {
                            seen.append(e);
                        }
                        System.out.println(pending + " " + (data == null ? "null" : data.length) + " " + off + " "
                                + len + " " + result + seen);
                    }
                }
            }
        }
        for (int[] range : new int[][] {{0, 10}, {0, 100_000}, {-1, 9000}}) {
            try {
                System.out.write(new byte[2], range[0], range[1]);
                System.out.println("written");
            } catch (IndexOutOfBoundsException e) {
                System.out.println("standard " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
    }

    /** What the string writers ask of the stream below, and what they have counted when it fails. */
    static void stringWrites() {
        for (int limit : new int[] {100, 2, 1}) {
            StringBuilder seen = new StringBuilder();
            DataOutputStream out = new DataOutputStream(new OutputStream() {
                int left = limit;

                @Override
                public void write(int b) throws IOException {
                    if (left-- == 0) {
                        throw new IOException("full");
                    }
                    seen.append(" int " + b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    if (left-- == 0) {
                        throw new IOException("full");
                    }
                    seen.append(" array " + b[off] + "," + b[off + 1] + " " + off + " " + len);
                }
            });
            for (String text : new String[] {"", "\u00e9\u01ff\u0001"}) {
                try {
                    out.writeBytes(text);
                } catch (IOException e) {
                    seen.append(" " + e.getMessage());
                }
                seen.append(" size " + out.size());
                try {
                    out.writeChars(text);
                } catch (IOException e) {
                    seen.append(" " + e.getMessage());
                }
                seen.append(" size " + out.size());
            }
            System.out.println(seen);
        }
    }

    public static void main(String[] args) throws Exception {
        byteArrays();
        charArrays();
        buffered();
        lines();
        pushback();
        sequence();
        data();
        defaults();
        filters();
        nullTargets();
        readOnlyTargets();
        writerCloseFailures();
        skipAtEnd();
        skipByReading();
        transferCalls();
        bufferedRanges();
        stringWrites();
    }

    /** What InputStream.skip does with each answer of a read. No line prints a length asked. */
    static void skipByReading() throws Exception {
        StringBuilder log = new StringBuilder();
        for (int[] script : new int[][] {
            {4, 4, 2, 5}, {10, 5}, {3, 0, 5, 2, 5}, {0, 0, 0, 10, 5}, {3, -1, 5}, {-1, 5}, {5, -2}
        }) {
            // -2 here stands for a read that throws.
            InputStream in = scripted(log, script);
            for (long n : new long[] {-1, 0, 10}) {
                log.setLength(0);
                show("skip " + n + " of " + Arrays.toString(script), () -> in.skip(n));
                System.out.println("  " + log);
            }
        }
        InputStream long1 = scripted(log, 5, 0, -1, 5);
        log.setLength(0);
        show("skip max", () -> long1.skip(Long.MAX_VALUE));
        System.out.println("  " + log);
        InputStream twice = scripted(log, 5, 5);
        log.setLength(0);
        show("skip 5 twice", () -> twice.skip(5) + " " + twice.skip(5));
        System.out.println("  " + log);
    }

    static InputStream scripted(StringBuilder log, int... script) {
        return new InputStream() {
            int next;
            byte[] seen;

            @Override
            public int read() {
                log.append("read() ");
                return -1;
            }

            @Override
            public int read(byte[] b) {
                log.append("read(b) ");
                return -1;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                log.append("read@" + off + (b == seen ? " same" : " new"));
                seen = b;
                int answer = script[next++];
                if (answer == -2) {
                    throw new IOException("read failed");
                }
                log.append("=" + answer + " ");
                return answer;
            }

            @Override
            public int available() {
                log.append("available() ");
                return 0;
            }
        };
    }

    static final StringBuilder CALLS = new StringBuilder();

    /** Overrides read() alone. */
    static class ReadsOne extends InputStream {
        int left = 3;

        @Override
        public int read() {
            CALLS.append("read() ");
            return left-- > 0 ? 'x' : -1;
        }
    }

    /** Overrides read(byte[]) too, which the inherited transferTo leaves alone. */
    static class ReadsArray extends ReadsOne {
        @Override
        public int read(byte[] b) throws IOException {
            CALLS.append("read(b) ");
            return super.read(b);
        }
    }

    static final class ReadsAll extends ReadsArray {
        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            CALLS.append("read(b,off,len) ");
            return super.read(b, off, len);
        }
    }

    /** Answers the range read with each count in turn, then -1. */
    static final class ReadsRanges extends InputStream {
        private final int[] counts;
        private int next;

        ReadsRanges(int... counts) {
            this.counts = counts;
        }

        @Override
        public int read() {
            CALLS.append("read() ");
            return -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            CALLS.append("read(").append(b.length).append(',').append(off).append(',').append(len).append(") ");
            return next == counts.length ? -1 : counts[next++];
        }
    }

    /** Which of a subclass's reads transferTo asks, with what, and what it writes. */
    static void transferCalls() {
        List<java.util.function.Supplier<InputStream>> streams = List.of(
                ReadsOne::new, ReadsArray::new, ReadsAll::new,
                () -> new ReadsRanges(3, 2), () -> new ReadsRanges(0, 3, 0, 0, 2, 0), () -> new ReadsRanges(),
                () -> new ReadsRanges(2, -5, 3),
                () -> new FilterInputStream(new ReadsRanges(3)) {
                    @Override
                    public int read(byte[] b) throws IOException {
                        CALLS.append("filter read(b) ");
                        return super.read(b);
                    }
                },
                () -> new BufferedInputStream(new ReadsRanges(3)) {
                    @Override
                    public int read(byte[] b) throws IOException {
                        CALLS.append("buffered read(b) ");
                        return super.read(b);
                    }
                });
        for (var stream : streams) {
            CALLS.setLength(0);
            show("transferTo calls", () -> stream.get().transferTo(new OutputStream() {
                @Override
                public void write(int b) {
                    CALLS.append("write(int) ");
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    CALLS.append("write(").append(off).append(',').append(len).append(") ");
                }
            }) + " " + CALLS);
        }
    }

    static void byteArrays() throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream(bytes(1, 2, 3, 4, 5, 6, 200), 1, 5);
        show("bais read", () -> in.read() + " " + in.available());
        byte[] buf = new byte[3];
        show("bais read(buf)", () -> in.read(buf) + " " + Arrays.toString(buf));
        show("bais mark", () -> {
            in.mark(0);
            return in.skip(1) + " " + in.read() + " " + in.skip(10) + " " + in.read();
        });
        show("bais reset", () -> {
            in.reset();
            return in.read() + " " + in.markSupported();
        });
        show("bais read(buf,0,0) at end", () -> {
            in.skip(10);
            return in.read(buf, 0, 0) + " " + in.read(buf, 0, 1) + " " + in.skip(-5);
        });
        show("bais bounds", () -> in.read(buf, 2, 2));
        show("bais readAllBytes", () -> {
            ByteArrayInputStream all = new ByteArrayInputStream(bytes(9, 8, 7));
            all.read();
            return Arrays.toString(all.readAllBytes()) + " " + all.read() + " " + all.available();
        });
        show("bais readNBytes", () -> {
            ByteArrayInputStream all = new ByteArrayInputStream(bytes(9, 8, 7, 6));
            return Arrays.toString(all.readNBytes(2)) + Arrays.toString(all.readNBytes(5)) + all.readNBytes(new byte[4], 0, 4);
        });
        // A stream with bytes left after the request is filled.
        InputStream plain = new InputStream() {
            private int next;

            @Override
            public int read() {
                return next < 9 ? next++ : -1;
            }
        };
        for (InputStream source : new InputStream[] {
                new ByteArrayInputStream(new byte[9]),
                new BufferedInputStream(new ByteArrayInputStream(new byte[9])),
                new PushbackInputStream(new ByteArrayInputStream(new byte[9])),
                new SequenceInputStream(new ByteArrayInputStream(new byte[2]), new ByteArrayInputStream(new byte[7])),
                new DataInputStream(new ByteArrayInputStream(new byte[9])),
                plain}) {
            show("readNBytes filled", () -> source.readNBytes(new byte[8], 1, 4) + " "
                    + source.readNBytes(new byte[8], 8, 0) + " " + source.readNBytes(new byte[8], 0, 8) + " "
                    + source.readNBytes(new byte[8], 0, 8));
        }
        show("bais transferTo", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            return new ByteArrayInputStream(bytes(5, 6, 7)).transferTo(out) + " " + out.size();
        });
        show("bais high byte", () -> new ByteArrayInputStream(bytes(255, 128)).read());
        InputStream closedNull = InputStream.nullInputStream();
        closedNull.close();
        show("closed null read(b,0,0)", () -> closedNull.read(new byte[1], 0, 0));
        show("closed null read(b,0,1)", () -> closedNull.read(new byte[1], 0, 1));
        show("closed null read()", () -> closedNull.read());
        // The end is the smaller of offset + length and the array length, whatever the offset is.
        int[][] spans = {{0, 3}, {1, 5}, {2, 9}, {0, 0}, {3, 0}, {3, 4}, {5, 3}, {9, 1}, {1, 1}};
        for (int[] span : spans) {
            show("bais span " + span[0] + "+" + span[1], () -> {
                ByteArrayInputStream s = new ByteArrayInputStream(bytes(10, 20, 30), span[0], span[1]);
                String out = s.available() + " " + s.markSupported();
                out += " r=" + s.read() + " a=" + s.available();
                out += " n=" + s.read(new byte[2], 0, 2) + " k=" + s.skip(2) + " a=" + s.available() + " r=" + s.read();
                s.reset();
                return out + " reset a=" + s.available();
            });
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(0);
        show("baos write", () -> {
            out.write(65);
            out.write(bytes(66, 67, 68), 1, 2);
            out.writeBytes(bytes(69));
            out.write(bytes(70));
            return out.size() + " " + out + " " + Arrays.toString(out.toByteArray());
        });
        show("baos charset", () -> {
            ByteArrayOutputStream utf = new ByteArrayOutputStream();
            utf.write("hé€".getBytes(StandardCharsets.UTF_8));
            return esc(utf.toString(StandardCharsets.UTF_8)) + " " + esc(utf.toString("ISO-8859-1")) + " " + esc(utf.toString(1));
        });
        show("baos bounds", () -> {
            out.write(bytes(1, 2), 1, 2);
            return null;
        });
        show("baos negative", () -> new ByteArrayOutputStream(-1));
        show("baos writeTo reset", () -> {
            ByteArrayOutputStream copy = new ByteArrayOutputStream();
            out.writeTo(copy);
            out.reset();
            out.close();
            out.write(90);
            return copy + " " + out;
        });
        show("baos bad charset", () -> out.toString("nope"));
    }

    static void charArrays() throws Exception {
        CharArrayReader r = new CharArrayReader("hello world".toCharArray(), 2, 6);
        show("car read", () -> (char) r.read() + " " + r.ready() + " " + r.skip(2));
        char[] buf = new char[4];
        show("car read(buf)", () -> r.read(buf) + " " + new String(buf));
        show("car end", () -> r.read() + " " + r.read(buf) + " " + r.read(buf, 0, 0) + " " + r.ready());
        show("car mark", () -> {
            CharArrayReader m = new CharArrayReader("abcdef".toCharArray());
            m.read();
            m.mark(1);
            m.read();
            m.read();
            m.reset();
            return (char) m.read() + " " + m.markSupported() + " " + m.skip(-3) + " " + (char) m.read();
        });
        show("car closed", () -> {
            CharArrayReader c = new CharArrayReader(new char[2]);
            c.close();
            return c.read();
        });
        show("car closed ready", () -> {
            CharArrayReader c = new CharArrayReader(new char[2]);
            c.close();
            return c.ready();
        });
        show("car bad offset", () -> new CharArrayReader(new char[2], 3, 1));
        show("car bounds", () -> new CharArrayReader(new char[2]).read(new char[2], 1, 2));

        CharArrayWriter w = new CharArrayWriter();
        show("caw", () -> {
            w.write('a');
            w.write("bcdef", 1, 2);
            w.write("xyz".toCharArray(), 1, 1);
            w.append("123").append('4').append(null).append("5678", 1, 3).append(null, 1, 2);
            return w.size() + " " + w + " " + new String(w.toCharArray());
        });
        show("caw writeTo", () -> {
            StringWriter sw = new StringWriter();
            w.writeTo(sw);
            w.reset();
            w.write("z");
            w.flush();
            w.close();
            return sw + " " + w;
        });
        show("caw negative", () -> new CharArrayWriter(-1));
        show("caw bounds", () -> {
            w.write(new char[3], 2, 2);
            return null;
        });

        StringReader s = new StringReader("string reader");
        show("sr read", () -> (char) s.read() + " " + s.skip(6) + " " + (char) s.read() + " " + s.ready() + " " + s.markSupported());
        show("sr mark", () -> {
            s.mark(0);
            s.read(buf);
            s.reset();
            return s.read(buf) + new String(buf) + " " + s.skip(-2) + " " + s.skip(100) + " " + s.read() + " " + s.skip(5);
        });
        show("sr negative mark", () -> {
            s.mark(-1);
            return null;
        });
        show("sr closed", () -> {
            s.close();
            return s.read();
        });
        show("sr skip at start", () -> new StringReader("abc").skip(-1));
        show("sr bounds", () -> new StringReader("abc").read(new char[2], 1, 2));

        StringWriter sw = new StringWriter(4);
        show("sw", () -> {
            sw.write(65);
            sw.write("hello", 1, 2);
            sw.write("xy".toCharArray(), 0, 2);
            sw.append(null).append("abc", 1, 2).append(null, 0, 1).append('!');
            sw.flush();
            sw.close();
            sw.write("after close");
            return sw + " " + sw.getBuffer().length();
        });
        show("sw bounds", () -> {
            sw.write("hello", 3, 5);
            return null;
        });
        show("sw char bounds", () -> {
            sw.write(new char[3], 2, 2);
            return null;
        });
        show("sw negative", () -> new StringWriter(-1));
    }

    static void buffered() throws Exception {
        BufferedInputStream in = new BufferedInputStream(new ByteArrayInputStream(bytes(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)), 4);
        show("bis read", () -> in.read() + " " + in.available() + " " + in.markSupported());
        show("bis mark", () -> {
            in.mark(3);
            byte[] b = new byte[2];
            in.read(b);
            in.reset();
            return in.read() + " " + in.skip(3) + " " + in.read();
        });
        show("bis mark expired", () -> {
            in.mark(1);
            in.read(new byte[6]);
            in.reset();
            return in.read();
        });
        show("bis end", () -> {
            byte[] b = new byte[20];
            return in.read(b) + " " + in.read(b) + " " + in.read() + " " + in.available() + " " + in.read(b, 0, 0);
        });
        show("bis closed", () -> {
            in.close();
            in.close();
            return in.read();
        });
        show("bis zero size", () -> new BufferedInputStream(new ByteArrayInputStream(new byte[0]), 0));
        show("bis not marked", () -> {
            BufferedInputStream b = new BufferedInputStream(new ByteArrayInputStream(new byte[2]));
            b.reset();
            return null;
        });
        show("bis readAllBytes", () -> Arrays.toString(new BufferedInputStream(new ByteArrayInputStream(bytes(4, 5, 6)), 2).readAllBytes()));

        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        BufferedOutputStream out = new BufferedOutputStream(sink, 4);
        show("bos", () -> {
            out.write(1);
            out.write(bytes(2, 3));
            int before = sink.size();
            out.write(4);
            out.write(5);
            int afterFill = sink.size();
            out.write(bytes(6, 7, 8, 9, 10));
            int afterLarge = sink.size();
            out.flush();
            return before + " " + afterFill + " " + afterLarge + " " + sink.size();
        });
        show("bos exact fill", () -> {
            ByteArrayOutputStream exact = new ByteArrayOutputStream();
            BufferedOutputStream b = new BufferedOutputStream(exact, 4);
            b.write(bytes(1, 2, 3));
            b.write(bytes(4));
            int full = exact.size();
            b.write(5);
            int afterByte = exact.size();
            b.write(bytes(6, 7, 8));
            return full + " " + afterByte + " " + exact.size();
        });
        show("bos close", () -> {
            out.write(11);
            out.close();
            out.close();
            return sink.size();
        });
        show("bos negative", () -> new BufferedOutputStream(sink, -1));

        StringWriter target = new StringWriter();
        BufferedWriter w = new BufferedWriter(target, 4);
        show("bw", () -> {
            w.write("ab");
            int before = target.getBuffer().length();
            w.write("cdef");
            int after = target.getBuffer().length();
            w.newLine();
            w.write('x');
            w.write("hello world".toCharArray(), 6, 5);
            w.append("!").append(null, 0, 2);
            w.flush();
            return before + " " + after + " " + target;
        });
        show("bw close", () -> {
            w.write("tail");
            w.close();
            w.close();
            return target;
        });
        show("bw closed write", () -> {
            w.write("x");
            return null;
        });
        show("bw closed flush", () -> {
            w.flush();
            return null;
        });
        show("bw zero", () -> new BufferedWriter(target, 0));
    }

    static void lines() throws Exception {
        String text = "first\nsecond\r\nthird\rfourth\n\nlast";
        show("readLine", () -> {
            BufferedReader r = new BufferedReader(new StringReader(text));
            StringBuilder s = new StringBuilder();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                s.append('[').append(line).append(']');
            }
            return s + " " + r.readLine();
        });
        show("readLine small buffer", () -> {
            BufferedReader r = new BufferedReader(new StringReader("ab\r\ncd\r\n\r\nef\r"), 3);
            StringBuilder s = new StringBuilder();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                s.append('[').append(line).append(']');
            }
            return s;
        });
        show("readLine then read", () -> {
            BufferedReader r = new BufferedReader(new StringReader("ab\r\ncd"), 3);
            return r.readLine() + " " + (char) r.read() + " " + r.ready();
        });
        show("readLine then read(buf)", () -> {
            BufferedReader r = new BufferedReader(new StringReader("ab\r\ncd"), 3);
            char[] b = new char[4];
            String first = r.readLine();
            int n = r.read(b);
            return first + " " + n + " " + esc(new String(b, 0, n));
        });
        show("readLine then skip", () -> {
            BufferedReader r = new BufferedReader(new StringReader("ab\r\ncdef"), 3);
            r.readLine();
            return r.skip(2) + " " + (char) r.read();
        });
        show("br read raw", () -> readAll(new BufferedReader(new StringReader("a\r\nb"))));
        show("br read(buf)", () -> {
            BufferedReader r = new BufferedReader(new StringReader("0123456789"), 4);
            char[] b = new char[7];
            int n = r.read(b, 0, 7);
            return n + " " + new String(b, 0, n) + " " + r.read(b, 0, 7) + " " + r.read(b, 0, 7);
        });
        show("br mark", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abcdefgh"), 4);
            r.read();
            r.mark(6);
            char[] b = new char[5];
            r.read(b);
            r.reset();
            return (char) r.read() + " " + r.markSupported();
        });
        show("br mark invalid", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abcdef"), 2);
            r.mark(1);
            r.read();
            r.read();
            r.read();
            r.reset();
            return null;
        });
        show("br not marked", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abc"));
            r.reset();
            return null;
        });
        show("br negative mark", () -> {
            new BufferedReader(new StringReader("abc")).mark(-1);
            return null;
        });
        show("br skip", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abcdefghij"), 3);
            return r.skip(5) + " " + (char) r.read() + " " + r.skip(100) + " " + r.read() + " " + r.skip(1);
        });
        show("br skip negative", () -> new BufferedReader(new StringReader("abc")).skip(-1));
        show("br closed", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abc"));
            r.close();
            r.close();
            return r.read();
        });
        show("br closed readLine", () -> {
            BufferedReader r = new BufferedReader(new StringReader("abc"));
            r.close();
            return r.readLine();
        });
        show("br zero size", () -> new BufferedReader(new StringReader(""), 0));
        show("br lines", () -> new BufferedReader(new StringReader("x\ny\r\nz")).lines().toList());
        show("br ready", () -> {
            BufferedReader r = new BufferedReader(new StringReader("ab"));
            boolean first = r.ready();
            r.read();
            r.read();
            return first + " " + r.ready();
        });

        for (String sample : new String[] { "a\nb\r\nc\rd", "a\n", "", "x", "\r\n", "\r\r\n\n", "ab\r" }) {
            show("lnr read " + esc(sample), () -> {
                LineNumberReader r = new LineNumberReader(new StringReader(sample));
                StringBuilder s = new StringBuilder();
                for (int c = r.read(); c >= 0; c = r.read()) {
                    s.append(esc(String.valueOf((char) c))).append(r.getLineNumber());
                }
                s.append(" eof=").append(r.getLineNumber());
                r.read();
                return s + " again=" + r.getLineNumber();
            });
            show("lnr readLine " + esc(sample), () -> {
                LineNumberReader r = new LineNumberReader(new StringReader(sample));
                StringBuilder s = new StringBuilder();
                for (String line = r.readLine(); line != null; line = r.readLine()) {
                    s.append('[').append(line).append(']').append(r.getLineNumber());
                }
                return s + " eof=" + r.getLineNumber();
            });
            show("lnr read(buf) " + esc(sample), () -> {
                LineNumberReader r = new LineNumberReader(new StringReader(sample), 2);
                char[] b = new char[2];
                StringBuilder s = new StringBuilder();
                for (int n = r.read(b, 0, 2); n >= 0; n = r.read(b, 0, 2)) {
                    s.append(esc(new String(b, 0, n))).append(r.getLineNumber()).append(' ');
                }
                return s + "eof=" + r.getLineNumber();
            });
            show("lnr skip " + esc(sample), () -> {
                LineNumberReader r = new LineNumberReader(new StringReader(sample));
                return r.skip(100) + " " + r.getLineNumber();
            });
        }
        show("lnr mark", () -> {
            LineNumberReader r = new LineNumberReader(new StringReader("a\nb\nc\n"));
            r.setLineNumber(10);
            r.readLine();
            r.mark(10);
            r.readLine();
            int before = r.getLineNumber();
            r.reset();
            return before + " " + r.getLineNumber() + " " + r.readLine();
        });
        show("lnr skip negative", () -> new LineNumberReader(new StringReader("a")).skip(-1));
        show("lnr cr lf split", () -> {
            LineNumberReader r = new LineNumberReader(new StringReader("a\r\nb"));
            char[] one = new char[1];
            r.read();
            r.read(one, 0, 1);
            int next = r.read();
            return (int) one[0] + " " + next + " " + r.getLineNumber();
        });
        show("lnr read cr then readLine", () -> {
            LineNumberReader r = new LineNumberReader(new StringReader("a\r\nb\nc"));
            r.read();
            r.read();
            return r.readLine() + " " + r.getLineNumber();
        });
        show("readAllLines", () -> {
            List<String> l = new StringReader("a\nb\r\nc\rd\n").readAllLines();
            String mutable;
            try {
                l.add("x");
                mutable = "mutable";
            } catch (UnsupportedOperationException e) {
                mutable = "immutable";
            }
            return l + " " + mutable + " " + new StringReader("").readAllLines() + new StringReader("\n").readAllLines()
                    + new StringReader("x\n\n").readAllLines() + new StringReader("\r\n\r").readAllLines();
        });
        show("readAllAsString", () -> new StringReader("abc\ndef").readAllAsString());
    }

    static void pushback() throws Exception {
        PushbackInputStream in = new PushbackInputStream(new ByteArrayInputStream(bytes(1, 2, 3, 4)), 3);
        show("pbis", () -> {
            int a = in.read();
            in.unread(a);
            in.unread(bytes(7, 8));
            byte[] b = new byte[5];
            int n = in.read(b);
            return n + " " + Arrays.toString(b) + " " + in.available() + " " + in.markSupported();
        });
        show("pbis skip", () -> {
            in.unread(9);
            return in.skip(2) + " " + in.read() + " " + in.read();
        });
        show("pbis overflow", () -> {
            in.unread(bytes(1, 2, 3, 4));
            return null;
        });
        show("pbis mark", () -> {
            in.mark(1);
            return in.markSupported();
        });
        show("pbis reset", () -> {
            in.reset();
            return null;
        });
        show("pbis closed", () -> {
            in.close();
            return in.read();
        });
        show("pbis zero", () -> new PushbackInputStream(new ByteArrayInputStream(new byte[0]), 0));

        PushbackReader r = new PushbackReader(new StringReader("hello"), 2);
        show("pbr", () -> {
            int c = r.read();
            r.unread(c);
            r.unread('x');
            char[] b = new char[4];
            int n = r.read(b);
            return n + " " + new String(b, 0, n) + " " + r.ready() + " " + r.markSupported();
        });
        show("pbr unread array", () -> {
            r.unread("ab".toCharArray());
            return readAll(r);
        });
        show("pbr overflow", () -> {
            r.unread("abc".toCharArray());
            return null;
        });
        show("pbr skip", () -> {
            r.unread('q');
            return r.skip(5);
        });
        show("pbr mark", () -> {
            r.mark(1);
            return null;
        });
        show("pbr closed", () -> {
            r.close();
            return r.read();
        });
        show("pbr zero", () -> new PushbackReader(new StringReader(""), 0));
    }

    static void sequence() throws Exception {
        show("seq", () -> {
            SequenceInputStream s = new SequenceInputStream(new ByteArrayInputStream(bytes(1, 2)), new ByteArrayInputStream(bytes(3)));
            byte[] b = new byte[10];
            return s.available() + " " + s.read(b) + " " + s.available() + " " + s.read(b) + " " + s.read(b) + " " + s.read() + " " + s.available()
                    + " " + s.read(b, 0, 0);
        });
        show("seq enumeration", () -> {
            Vector<InputStream> v = new Vector<>();
            v.add(new ByteArrayInputStream(bytes(7)));
            v.add(new ByteArrayInputStream(new byte[0]));
            v.add(new ByteArrayInputStream(bytes(8, 9)));
            return Arrays.toString(new SequenceInputStream(v.elements()).readAllBytes());
        });
        show("seq closes", () -> {
            StringBuilder log = new StringBuilder();
            InputStream a = new ByteArrayInputStream(bytes(1)) {
                @Override
                public void close() {
                    log.append("a");
                }
            };
            InputStream b = new ByteArrayInputStream(bytes(2)) {
                @Override
                public void close() {
                    log.append("b");
                }
            };
            SequenceInputStream s = new SequenceInputStream(a, b);
            s.read();
            s.read();
            String mid = log.toString();
            s.close();
            return mid + " " + log;
        });
        show("seq transferTo", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            long n = new SequenceInputStream(new ByteArrayInputStream(bytes(1, 2)), new ByteArrayInputStream(bytes(3))).transferTo(out);
            return n + " " + Arrays.toString(out.toByteArray());
        });
        show("seq null first", () -> new SequenceInputStream(null, new ByteArrayInputStream(new byte[0])));
        show("seq null second", () -> new SequenceInputStream(new ByteArrayInputStream(new byte[0]), null).read());
    }

    static void data() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeBoolean(true);
        out.writeBoolean(false);
        out.writeByte(-1);
        out.writeByte(300);
        out.writeShort(-2);
        out.writeShort(70000);
        out.writeChar('€');
        out.writeInt(0x12345678);
        out.writeLong(-0x123456789abcdefL);
        out.writeFloat(1.5f);
        out.writeFloat(Float.NaN);
        out.writeDouble(-2.25);
        out.writeDouble(Double.NEGATIVE_INFINITY);
        out.writeUTF("plain");
        out.writeUTF("nul\u0000 é € 😀 \ud800");
        out.writeUTF("");
        out.writeBytes("bŁ");
        out.writeChars("cŁ");
        out.write(bytes(1, 2, 3), 1, 2);
        out.write(9);
        show("dos size", () -> out.size() + " " + bytes.size());
        show("dos bytes", () -> Arrays.toString(Arrays.copyOfRange(bytes.toByteArray(), 0, 40)));
        show("dos utf bytes", () -> Arrays.toString(Arrays.copyOfRange(bytes.toByteArray(), 40, bytes.size())));
        show("dos utf too long", () -> {
            new DataOutputStream(new ByteArrayOutputStream()).writeUTF("x".repeat(70000));
            return null;
        });
        show("dos utf limit", () -> {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            new DataOutputStream(b).writeUTF("ࠀ".repeat(21845));
            return b.size();
        });

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        show("dis primitives", () -> in.readBoolean() + " " + in.readBoolean() + " " + in.readByte() + " " + in.readUnsignedByte() + " " + in.readShort() + " "
                + in.readUnsignedShort() + " " + esc(String.valueOf(in.readChar())) + " " + Integer.toHexString(in.readInt()) + " " + in.readLong() + " "
                + in.readFloat() + " " + in.readFloat() + " " + in.readDouble() + " " + in.readDouble());
        show("dis utf", () -> in.readUTF() + " | " + esc(in.readUTF()) + " | [" + in.readUTF() + "]");
        show("dis rest", () -> {
            byte[] b = new byte[2];
            in.readFully(b);
            String first = Arrays.toString(b);
            byte[] c = new byte[4];
            in.readFully(c, 0, 4);
            return first + Arrays.toString(c) + " " + in.skipBytes(1) + " " + in.read() + " " + in.read() + " " + in.skipBytes(5);
        });
        show("dis eof int", () -> new DataInputStream(new ByteArrayInputStream(bytes(1))).readInt());
        show("dis eof boolean", () -> new DataInputStream(new ByteArrayInputStream(new byte[0])).readBoolean());
        show("dis eof readFully", () -> {
            new DataInputStream(new ByteArrayInputStream(bytes(1, 2))).readFully(new byte[3]);
            return null;
        });
        show("dis readLine", () -> {
            @SuppressWarnings("deprecation")
            DataInputStream d = new DataInputStream(new ByteArrayInputStream("one\r\ntwo\rthree\nfour".getBytes(StandardCharsets.ISO_8859_1)));
            return d.readLine() + "," + d.readLine() + "," + d.readLine() + "," + d.readLine() + "," + d.readLine();
        });
        int[][] malformed = { { 0, 2, 0xc0, 0x41 }, { 0, 2, 0x80, 0x41 }, { 0, 3, 0xe0, 0x80 }, { 0, 2, 0xe0, 0x80 }, { 0, 1, 0xf0 }, { 0, 5, 0x41 },
            { 0, 3, 0xe0, 0x41, 0x80 } };
        for (int[] m : malformed) {
            show("dis utf malformed " + Arrays.toString(m), () -> new DataInputStream(new ByteArrayInputStream(bytes(m))).readUTF());
        }
        show("dis static readUTF", () -> DataInputStream.readUTF(new DataInputStream(new ByteArrayInputStream(bytes(0, 1, 0x7a)))));
    }

    /** A stream that gives some bytes and then fails at every read. */
    static InputStream failing(int good, Exception failure) {
        return new InputStream() {
            int next;

            @Override
            public int read() throws IOException {
                if (next < good) {
                    return ++next;
                }
                if (failure instanceof IOException e) {
                    throw e;
                }
                throw (RuntimeException) failure;
            }
        };
    }

    static void defaults() throws Exception {
        InputStream plain = new InputStream() {
            int left = 5;

            @Override
            public int read() {
                return left-- > 0 ? 'a' + left : -1;
            }
        };
        show("is read(buf)", () -> {
            byte[] b = new byte[3];
            return plain.read(b, 1, 2) + " " + Arrays.toString(b) + " " + plain.available() + " " + plain.markSupported() + " " + plain.skip(1) + " " + plain.read();
        });
        show("is end", () -> plain.read(new byte[2]) + " " + plain.read(new byte[2], 0, 0) + " " + plain.skip(3));
        show("is bounds", () -> plain.read(new byte[2], 1, 2));
        // A failure after the first byte ends a read of an array, and the next call meets it again.
        for (int good : new int[] {0, 1, 2, 5}) {
            for (Exception failure : new Exception[] {
                    new IOException("broken"), new EOFException("cut"), new IllegalStateException("bug")}) {
                String name = "is failing after " + good + " " + failure.getMessage();
                show(name + " read", () -> {
                    InputStream s = failing(good, failure);
                    byte[] b = new byte[4];
                    return s.read(b) + Arrays.toString(b);
                });
                show(name + " read again", () -> {
                    InputStream s = failing(good, failure);
                    s.read(new byte[4]);
                    return s.read(new byte[4], 1, 3);
                });
                show(name + " readAllBytes", () -> failing(good, failure).readAllBytes().length);
                show(name + " readNBytes", () -> failing(good, failure).readNBytes(new byte[4], 0, 4));
                show(name + " skip", () -> failing(good, failure).skip(4));
                show(name + " transferTo", () -> failing(good, failure).transferTo(new ByteArrayOutputStream()));
                show(name + " buffered", () -> {
                    InputStream s = new BufferedInputStream(failing(good, failure));
                    return s.read() + " " + s.read(new byte[4]);
                });
            }
        }
        show("is reset", () -> {
            plain.mark(1);
            plain.reset();
            return null;
        });
        show("is skipNBytes", () -> {
            InputStream s = new ByteArrayInputStream(bytes(1, 2, 3));
            s.skipNBytes(2);
            return s.read();
        });
        show("is skipNBytes eof", () -> {
            new ByteArrayInputStream(bytes(1)).skipNBytes(3);
            return null;
        });
        show("is readNBytes negative", () -> new ByteArrayInputStream(new byte[3]).readNBytes(-1));
        show("null input", () -> {
            InputStream n = InputStream.nullInputStream();
            String s = n.read() + " " + n.read(new byte[2]) + " " + n.available() + " " + n.skip(4) + " " + n.readAllBytes().length + " " + n.transferTo(new ByteArrayOutputStream());
            n.close();
            return s;
        });
        show("null input closed", () -> {
            InputStream n = InputStream.nullInputStream();
            n.close();
            return n.read();
        });
        show("null output", () -> {
            OutputStream n = OutputStream.nullOutputStream();
            n.write(1);
            n.write(new byte[3], 1, 2);
            n.close();
            n.write(2);
            return null;
        });
        show("os default write", () -> {
            StringBuilder log = new StringBuilder();
            OutputStream o = new OutputStream() {
                @Override
                public void write(int b) {
                    log.append(b).append(' ');
                }
            };
            o.write(bytes(1, 2, 3), 1, 2);
            o.write(bytes(4));
            o.flush();
            o.close();
            return log;
        });
        show("os bounds", () -> {
            OutputStream.nullOutputStream().write(new byte[2], 1, 2);
            return null;
        });

        Reader plainReader = new Reader() {
            int left = 10;

            @Override
            public int read(char[] b, int off, int len) {
                if (left == 0) {
                    return -1;
                }
                int k = Math.min(len, left);
                for (int i = 0; i < k; i++) {
                    b[off + i] = (char) ('a' + --left);
                }
                return k;
            }

            @Override
            public void close() {
            }
        };
        show("reader read", () -> (char) plainReader.read() + " " + plainReader.ready() + " " + plainReader.markSupported() + " " + plainReader.skip(3));
        show("reader read(CharBuffer)", () -> {
            CharBuffer cb = CharBuffer.allocate(3);
            int n = plainReader.read(cb);
            cb.flip();
            return n + " " + cb;
        });
        show("reader transferTo", () -> {
            StringWriter sw = new StringWriter();
            return plainReader.transferTo(sw) + " " + sw;
        });
        show("reader skip negative", () -> plainReader.skip(-1));
        show("reader mark", () -> {
            plainReader.mark(1);
            return null;
        });
        show("reader reset", () -> {
            plainReader.reset();
            return null;
        });
        show("null reader", () -> {
            Reader n = Reader.nullReader();
            return n.read() + " " + n.read(new char[2], 0, 0) + " " + n.read(new char[2]) + " " + n.ready() + " " + n.skip(5) + " " + n.transferTo(new StringWriter())
                    + " " + n.read(CharBuffer.allocate(0)) + " " + n.read(CharBuffer.allocate(1));
        });
        show("null reader bounds", () -> Reader.nullReader().read(new char[2], 1, 2));
        show("null reader closed", () -> {
            Reader n = Reader.nullReader();
            n.close();
            return n.read();
        });
        show("null reader closed null", () -> {
            Reader n = Reader.nullReader();
            n.close();
            try {
                n.read((char[]) null, 0, 1);
                return "no exception";
            } catch (NullPointerException e) {
                return e.getClass().getName();
            }
        });
        show("reader of", () -> {
            Reader r = Reader.of("hello world");
            String s = r.markSupported() + " " + r.ready() + " " + (char) r.read() + " " + r.skip(3) + " " + (char) r.read() + " " + r.skip(-2) + " " + (char) r.read();
            r.mark(0);
            r.read();
            r.reset();
            return s + " " + (char) r.read() + " " + r.skip(100) + " " + r.read() + " " + r.ready() + " " + r.skip(3) + " " + r.skip(-1);
        });
        show("reader of closed", () -> {
            Reader r = Reader.of("x");
            r.close();
            r.close();
            return r.read();
        });
        show("reader of closed negative mark", () -> {
            Reader r = Reader.of("x");
            r.close();
            r.mark(-1);
            return null;
        });
        show("reader of closed mark", () -> {
            Reader r = Reader.of("x");
            r.close();
            r.mark(1);
            return null;
        });
        show("null writer", () -> {
            Writer n = Writer.nullWriter();
            n.write("abc");
            n.append(null, 1, 3);
            n.flush();
            n.close();
            n.write(1);
            return null;
        });
        show("null writer bounds", () -> {
            Writer.nullWriter().write("abc", 2, 3);
            return null;
        });
        show("null writer null slice", () -> {
            Writer.nullWriter().append(null, 0, 6);
            return null;
        });
        show("null writer closed null", () -> {
            Writer n = Writer.nullWriter();
            n.close();
            n.write((String) null);
            return null;
        });
        show("writer defaults", () -> {
            StringBuilder log = new StringBuilder();
            Writer w = new Writer() {
                @Override
                public void write(char[] b, int off, int len) {
                    log.append('[').append(b, off, len).append(']');
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };
            w.write('a');
            w.write("bcd");
            w.write("efgh", 1, 2);
            w.write("ij".toCharArray());
            w.append("k").append('l').append(null).append("mnop", 1, 3).append(null, 1, 3);
            return log;
        });
    }

    static void filters() throws Exception {
        show("filter input", () -> {
            FilterInputStream f = new FilterInputStream(new ByteArrayInputStream(bytes(1, 2, 3, 4))) {
            };
            byte[] b = new byte[2];
            return f.read() + " " + f.read(b) + " " + Arrays.toString(b) + " " + f.skip(1) + " " + f.available() + " " + f.markSupported() + " " + f.read();
        });
        show("filter output", () -> {
            StringBuilder log = new StringBuilder();
            OutputStream inner = new OutputStream() {
                @Override
                public void write(int b) {
                    log.append(" w").append(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    log.append(" wa").append(len);
                }

                @Override
                public void flush() {
                    log.append(" F");
                }

                @Override
                public void close() {
                    log.append(" C");
                }
            };
            FilterOutputStream f = new FilterOutputStream(inner);
            f.write(1);
            f.write(bytes(2, 3));
            f.write(bytes(4, 5, 6), 1, 2);
            f.flush();
            f.close();
            f.close();
            return log;
        });
        show("filter output flush fails", () -> {
            StringBuilder log = new StringBuilder();
            FilterOutputStream f = new FilterOutputStream(new OutputStream() {
                @Override
                public void write(int b) {
                }

                @Override
                public void flush() throws IOException {
                    throw new IOException("flush failed");
                }

                @Override
                public void close() {
                    log.append("closed");
                }
            });
            try {
                f.close();
            } catch (IOException e) {
                log.append(" ").append(e.getMessage());
            }
            return log;
        });
        show("filter reader", () -> {
            FilterReader f = new FilterReader(new StringReader("abcdef")) {
            };
            char[] b = new char[2];
            return (char) f.read() + " " + f.read(b, 0, 2) + new String(b) + " " + f.skip(1) + " " + f.ready() + " " + f.markSupported() + " " + (char) f.read();
        });
        show("filter writer", () -> {
            StringWriter sw = new StringWriter();
            FilterWriter f = new FilterWriter(sw) {
            };
            f.write('a');
            f.write("bcd", 1, 2);
            f.write("ef".toCharArray(), 0, 2);
            f.write("gh");
            f.append("i");
            f.flush();
            f.close();
            return sw;
        });
        show("unchecked io", () -> {
            UncheckedIOException u = new UncheckedIOException(new EOFException("eof"));
            UncheckedIOException v = new UncheckedIOException("msg", new IOException("io"));
            return u.getMessage() + " | " + u.getCause() + " | " + v.getMessage() + " | " + v.getCause().getMessage() + " | " + new InterruptedIOException("x").bytesTransferred
                    + " | " + new UTFDataFormatException("bad") + " | " + new UnsupportedEncodingException("enc").getMessage() + " | " + new IOException("a", new EOFException()).getCause();
        });
        show("unchecked null cause", () -> new UncheckedIOException(null));
        for (long inner : new long[] {Integer.MAX_VALUE, 1L << 40, 0}) {
            show("pushback skip past int " + inner, () -> {
                PushbackInputStream in = new PushbackInputStream(new InputStream() {
                    public int read() {
                        return -1;
                    }

                    public long skip(long n) {
                        return Math.min(n, inner);
                    }
                }, 2);
                in.unread(1);
                return in.skip(1L << 41);
            });
        }
    }

    /** transferTo(null) throws even with nothing to move, except from a ByteArrayInputStream. */
    static void nullTargets() throws Exception {
        List<java.util.function.Function<byte[], InputStream>> streams = List.of(
                b -> new ByteArrayInputStream(b),
                b -> new BufferedInputStream(new ByteArrayInputStream(b)),
                b -> new PushbackInputStream(new ByteArrayInputStream(b)),
                b -> new DataInputStream(new ByteArrayInputStream(b)),
                b -> new SequenceInputStream(new ByteArrayInputStream(b), new ByteArrayInputStream(new byte[0])),
                b -> InputStream.nullInputStream(),
                b -> new InputStream() {
                    int i;

                    public int read() {
                        return i < b.length ? b[i++] : -1;
                    }
                });
        for (int i = 0; i < streams.size(); i++) {
            for (byte[] data : new byte[][] {{}, {1, 2}}) {
                InputStream in = streams.get(i).apply(data);
                String label = "transferTo(null) " + i + " of " + data.length;
                try {
                    System.out.println(label + ": " + in.transferTo(null));
                } catch (NullPointerException e) {
                    System.out.println(label + ": NullPointerException");
                }
                System.out.println(label + " then reads " + in.read());
            }
        }
        byte[] data = {1, 2, 3, 4, 5};
        ByteArrayInputStream in = new ByteArrayInputStream(data, 1, 3);
        OutputStream refusing = new OutputStream() {
            public void write(int b) throws IOException {
                throw new IOException("no");
            }
        };
        show("bais transferTo that throws", () -> in.transferTo(refusing));
        show("bais left", () -> in.available());
        show("bais transferTo writes once, a copy", () -> in.transferTo(new OutputStream() {
            public void write(int b) {
                System.out.println("single byte");
            }

            public void write(byte[] b, int off, int len) {
                System.out.println("write " + (b == data) + " " + off + " " + len + " " + in.available());
            }
        }));
        show("bais drained", () -> in.available() + " " + in.transferTo(refusing));
    }

    /** read(CharBuffer) refuses a read-only buffer, even one with no room. */
    static void readOnlyTargets() {
        List<java.util.function.Function<String, Reader>> readers = List.of(
                s -> new StringReader(s),
                s -> new CharArrayReader(s.toCharArray()),
                s -> new BufferedReader(new StringReader(s)),
                s -> new LineNumberReader(new StringReader(s)),
                s -> new InputStreamReader(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8))),
                s -> new PushbackReader(new StringReader(s)),
                s -> Reader.of(s),
                s -> Reader.nullReader(),
                s -> new Reader() {
                    public int read(char[] c, int off, int len) {
                        System.out.println("asked for " + len);
                        return -1;
                    }

                    public void close() {
                    }
                });
        for (int i = 0; i < readers.size(); i++) {
            for (String text : new String[] {"", "abc"}) {
                CharBuffer[] targets = {
                    CharBuffer.wrap("xyz"), CharBuffer.wrap("xyz", 1, 1), CharBuffer.allocate(4).asReadOnlyBuffer().limit(0),
                    CharBuffer.allocate(0), ByteBuffer.allocate(0).asCharBuffer(),
                };
                for (int t = 0; t < targets.length; t++) {
                    Reader reader = readers.get(i).apply(text);
                    CharBuffer target = targets[t];
                    show("read buffer " + i + " '" + text + "' " + t, () -> reader.read(target));
                    Reader closed = readers.get(i).apply(text);
                    show("closed read buffer " + i + " '" + text + "' " + t, () -> {
                        closed.close();
                        return closed.read(target.duplicate());
                    });
                }
            }
        }
    }
}
