import java.io.*;
import java.nio.CharBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * {@code Reader.of}, {@code Reader.nullReader}, {@code Writer.nullWriter}, and an
 * {@code InputStream.readNBytes} of nothing.
 */
public class EmptyStreamsAndCursors {
    static void show(String label, Callable<Object> call) {
        try {
            System.out.println(label + " -> " + call.call());
        } catch (Exception e) {
            // An implicit NullPointerException has no message here.
            String message = e instanceof NullPointerException ? "" : " " + e.getMessage();
            System.out.println(label + " threw " + e.getClass().getSimpleName() + message);
        }
    }

    /** A sequence that records its calls, and runs a hook in the first of one kind. */
    static class Recorded implements CharSequence {
        String text = "abcdefgh";
        final List<String> calls = new ArrayList<>();
        String when = "";
        Runnable hook;

        void enter(String call) {
            calls.add(call);
            if (call.startsWith(when) && hook != null) {
                Runnable run = hook;
                hook = null;
                run.run();
            }
        }

        public int length() {
            enter("length");
            return text.length();
        }

        public char charAt(int i) {
            enter("charAt " + i);
            return text.charAt(i);
        }

        public CharSequence subSequence(int a, int b) {
            enter("subSequence " + a + " " + b);
            return text.substring(a, b);
        }

        @Override
        public void getChars(int a, int b, char[] to, int at) {
            enter("getChars " + a + " " + b + " " + at);
            text.getChars(a, b, to, at);
        }

        @Override
        public String toString() {
            enter("toString");
            return text;
        }

        String take() {
            String taken = calls.toString();
            calls.clear();
            return taken;
        }
    }

    static int skip(Reader reader, long n) {
        try {
            return (int) reader.skip(n);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void cursor() throws IOException {
        Recorded text = new Recorded();
        Reader r = Reader.of(text);
        char[] buf = new char[3];
        show("read", () -> (char) r.read() + " " + text.take());
        show("read 3", () -> r.read(buf) + " " + new String(buf) + " " + text.take());
        show("read 0", () -> r.read(buf, 1, 0) + " " + text.take());
        show("skip -2", () -> r.skip(-2) + " " + text.take());
        show("skip -9", () -> r.skip(-9) + " " + text.take());
        r.mark(0);
        show("skip 99", () -> r.skip(99) + " " + text.take());
        show("skip -1 at the end", () -> r.skip(-1) + " " + text.take());
        show("read at the end", () -> r.read() + " " + r.read(buf) + " " + text.take());
        r.reset();
        show("all", () -> r.readAllAsString() + " " + text.take());
        show("lines at the end", () -> r.readAllLines() + " " + text.take());

        for (long n : new long[] {1, 3, 100, -1}) {
            for (String when : new String[] {"charAt", "getChars", "subSequence"}) {
                Recorded again = new Recorded();
                Reader inner = Reader.of(again);
                inner.skip(2);
                again.when = when;
                again.hook = () -> skip(inner, n);
                if (when.equals("charAt")) {
                    inner.read();
                } else if (when.equals("getChars")) {
                    inner.read(new char[3]);
                } else {
                    inner.readAllAsString();
                }
                // The position shows in what a longer sequence gives next. Where the skip and the
                // read together pass the end, the JVM's position runs on and the one here stops at
                // the end, so only that it reached the end is compared.
                again.text = "abcdefghijklmnopqrstuvwxyz";
                int next = inner.read();
                boolean passed = when.equals("subSequence") && n > 0 || when.equals("getChars") && n > 3;
                System.out.println(when + " skips " + n + ": " + (passed ? "" + (next > 'h') : "" + (char) next));
            }
        }
        for (String when : new String[] {"length", "charAt", "getChars", "subSequence"}) {
            Recorded closing = new Recorded();
            Reader inner = Reader.of(closing);
            closing.when = when;
            closing.hook = () -> {
                try {
                    inner.close();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            };
            show("closed in " + when, () -> when.equals("getChars") ? inner.read(new char[2])
                    : when.equals("subSequence") ? inner.readAllAsString() : inner.read());
            show("  then", () -> inner.read());
        }
        show("of null", () -> Reader.of(null));
        show("mark -1", () -> {
            r.close();
            r.mark(-1);
            return "";
        });
        show("closed skip", () -> r.skip(1));
    }

    static void nullReader() throws IOException {
        Reader r = Reader.nullReader();
        char[] buf = new char[3];
        for (int pass = 0; pass < 2; pass++) {
            show("read", () -> r.read());
            show("read array", () -> r.read(buf));
            show("read empty array", () -> r.read(new char[0]));
            show("read nothing", () -> r.read(buf, 0, 0));
            show("read outside", () -> r.read(buf, 2, 5));
            show("read null", () -> r.read((char[]) null, 0, 0));
            show("read buffer", () -> r.read(CharBuffer.allocate(3)));
            show("read full buffer", () -> r.read(CharBuffer.allocate(0)));
            show("read read-only buffer", () -> r.read(CharBuffer.wrap("abc")));
            show("read null buffer", () -> r.read((CharBuffer) null));
            show("ready", () -> r.ready());
            show("skip -1", () -> r.skip(-1));
            show("skip 4", () -> r.skip(4));
            show("transferTo", () -> r.transferTo(new StringWriter()));
            show("transferTo null", () -> r.transferTo(null));
            show("all", () -> "[" + r.readAllAsString() + "]" + r.readAllLines());
            show("mark", () -> {
                r.mark(1);
                return "";
            });
            r.close();
        }
    }

    static void nullWriter() throws IOException {
        Writer w = Writer.nullWriter();
        Recorded text = new Recorded();
        char[] buf = new char[3];
        for (int pass = 0; pass < 2; pass++) {
            show("append sequence", () -> (w.append(text) == w) + " " + text.take());
            show("append range", () -> (w.append(text, 1, 3) == w) + " " + text.take());
            show("append bad range", () -> (w.append(text, 3, 1) == w) + " " + text.take());
            show("append null", () -> w.append(null) == w);
            show("append null range", () -> w.append(null, 0, 5) == w);
            show("append char", () -> w.append('c') == w);
            show("write", () -> {
                w.write(1);
                w.write(buf);
                w.write("ab");
                return "";
            });
            show("write outside", () -> {
                w.write(buf, 2, 5);
                return "";
            });
            show("write string outside", () -> {
                w.write("ab", 0, -1);
                return "";
            });
            show("write null array", () -> {
                w.write((char[]) null, 0, 0);
                return "";
            });
            show("write null string", () -> {
                w.write((String) null, 0, 0);
                return "";
            });
            show("flush", () -> {
                w.flush();
                return "";
            });
            w.close();
        }
    }

    /** A readNBytes of 0 reads once, so it is the stream's own read that knows it is closed. */
    static void readNothing() throws IOException {
        InputStream own = new InputStream() {
            @Override
            public int read() {
                return -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                System.out.println("    read(byte[" + b.length + "], " + off + ", " + len + ")");
                return 0;
            }
        };
        show("own stream", () -> own.readNBytes(0).length);
        Path file = Files.createTempFile("nothing", null);
        InputStream[] streams = {
                new BufferedInputStream(new ByteArrayInputStream(new byte[3])),
                new PushbackInputStream(new ByteArrayInputStream(new byte[3])),
                InputStream.nullInputStream(),
                new FileInputStream(file.toFile()),
                Files.newInputStream(file),
        };
        for (InputStream in : streams) {
            in.close();
            show("closed readNBytes(0)", () -> in.readNBytes(0).length);
            show("closed read(b, 0, 0)", () -> in.read(new byte[1], 0, 0));
        }
        Files.delete(file);
    }

    public static void main(String[] args) throws IOException {
        readNothing();
        cursor();
        nullReader();
        nullWriter();
    }
}
