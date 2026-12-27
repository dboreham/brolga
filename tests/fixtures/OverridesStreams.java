import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Which overridable methods the input and output streams, readers and writers, with their Filter, Buffered and Print forms
 * call. A subclass logs every method that changes something, one line for each operation: the calls,
 * the result and what is left. The calls the documentation requires are asked on their own at the
 * end. Reading calls are not logged.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class OverridesStreams {
    // A log, and a fresh object for each operation.
    static class H {
        static final StringBuilder log = new StringBuilder();
        static boolean on;
        static void c(String s) { if (on) log.append(' ').append(s.replace(" ", "")); }

        interface Body<T> { Object run(T t) throws Exception; }
        record Op<T>(String name, Body<? super T> body) {}

        static <T> void run(String prefix, List<Op<T>> ops, Supplier<? extends T> make, Function<T, String> state) {
            for (var op : ops) {
                on = false;
                var line = prefix + " " + op.name() + ":";
                var t = make.get();
                log.setLength(0);
                Object r;
                try {
                    on = true;
                    r = op.body().run(t);
                    on = false;
                    r = String.valueOf(r);
                } catch (Exception e) {
                    on = false;
                    r = e.getClass().getSimpleName();
                }
                String after;
                try { after = state.apply(t); } catch (RuntimeException e) { after = e.getClass().getSimpleName(); }
                System.out.println((line + log + " | " + r + " | " + after).replace("\n", "\\n").replace("\r", "\\r"));
            }
        }
    }

    static class Ops {
        static class Ops_<T> extends ArrayList<H.Op<T>> {
            void op(String n, H.Body<? super T> b) { add(new H.Op<T>(n, b)); }
            void act(String n, ActBody<? super T> b) { op(n, t -> { b.run(t); return ""; }); }
        }
        interface ActBody<T> { void run(T t) throws Exception; }
    }

    static class P_InputStream {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class InputStreamS extends java.io.InputStream {
            final ByteArrayInputStream d = new ByteArrayInputStream("hello\nworld\nabc".getBytes());
            InputStreamS() {}
            @Override public int read() throws IOException { H.c("read()"); return d.read(); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void mark(int p0) { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read(byte[] p0) throws java.io.IOException { H.c("read(byte[])"); return super.read(p0); }
            @Override public int read(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("read(byte[],int,int)"); return super.read(p0, p1, p2); }
            @Override public byte[] readAllBytes() throws java.io.IOException { H.c("readAllBytes()"); return super.readAllBytes(); }
            @Override public int readNBytes(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("readNBytes(byte[],int,int)"); return super.readNBytes(p0, p1, p2); }
            @Override public byte[] readNBytes(int p0) throws java.io.IOException { H.c("readNBytes(int)"); return super.readNBytes(p0); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public void skipNBytes(long p0) throws java.io.IOException { H.c("skipNBytes(long)"); super.skipNBytes(p0); }
            @Override public long transferTo(java.io.OutputStream p0) throws java.io.IOException { H.c("transferTo(OutputStream)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<InputStreamS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new byte[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new byte[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new byte[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new ByteArrayOutputStream()));
            ops.op("available", s -> s.available()); ops.op("readAllBytes", s -> new String(s.readAllBytes())); ops.op("readNBytes(n)", s -> new String(s.readNBytes(7))); ops.op("readNBytes(b)", s -> { var b = new byte[8]; return s.readNBytes(b, 1, 6) + new String(b); }); ops.act("skipNBytes", s -> s.skipNBytes(3)); ops.act("skipNBytes far", s -> s.skipNBytes(100));
            H.run("InputStreamS", ops, () -> new InputStreamS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_FilterInputStream {
        static class Src extends ByteArrayInputStream {
            Src() { super("hello\nworld\nabc".getBytes()); }
            @Override public synchronized int read() { H.c("src.read()"); return super.read(); }
            @Override public synchronized int read(byte[] b, int o, int l) { H.c("src.read(b,o,l)"); return super.read(b, o, l); }
            @Override public int read(byte[] b) throws IOException { H.c("src.read(b)"); return super.read(b); }
            @Override public synchronized long skip(long n) { H.c("src.skip"); return super.skip(n); }
            @Override public synchronized int available() { H.c("src.available"); return super.available(); }
            @Override public synchronized void reset() { H.c("src.reset"); super.reset(); }
            @Override public void mark(int n) { H.c("src.mark"); super.mark(n); }
            @Override public void close() throws IOException { H.c("src.close"); super.close(); }
            @Override public synchronized byte[] readAllBytes() { H.c("src.readAllBytes"); return super.readAllBytes(); }
            @Override public synchronized long transferTo(OutputStream o) throws IOException { H.c("src.transferTo"); return super.transferTo(o); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class FilterInputStreamS extends java.io.FilterInputStream {
            FilterInputStreamS() { super(new Src()); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void mark(int p0) { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read() throws java.io.IOException { H.c("read()"); return super.read(); }
            @Override public int read(byte[] p0) throws java.io.IOException { H.c("read(byte[])"); return super.read(p0); }
            @Override public int read(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("read(byte[],int,int)"); return super.read(p0, p1, p2); }
            @Override public byte[] readAllBytes() throws java.io.IOException { H.c("readAllBytes()"); return super.readAllBytes(); }
            @Override public int readNBytes(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("readNBytes(byte[],int,int)"); return super.readNBytes(p0, p1, p2); }
            @Override public byte[] readNBytes(int p0) throws java.io.IOException { H.c("readNBytes(int)"); return super.readNBytes(p0); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public void skipNBytes(long p0) throws java.io.IOException { H.c("skipNBytes(long)"); super.skipNBytes(p0); }
            @Override public long transferTo(java.io.OutputStream p0) throws java.io.IOException { H.c("transferTo(OutputStream)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<FilterInputStreamS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new byte[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new byte[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new byte[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new ByteArrayOutputStream()));
            ops.op("available", s -> s.available()); ops.op("readAllBytes", s -> new String(s.readAllBytes())); ops.op("readNBytes(n)", s -> new String(s.readNBytes(7))); ops.op("readNBytes(b)", s -> { var b = new byte[8]; return s.readNBytes(b, 1, 6) + new String(b); }); ops.act("skipNBytes", s -> s.skipNBytes(3)); ops.act("skipNBytes far", s -> s.skipNBytes(100));
            H.run("FilterInputStreamS", ops, () -> new FilterInputStreamS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_BufferedInputStream {
        static class Src extends ByteArrayInputStream {
            Src() { super("hello\nworld\nabc".getBytes()); }
            @Override public synchronized int read() { H.c("src.read()"); return super.read(); }
            @Override public synchronized int read(byte[] b, int o, int l) { H.c("src.read(b,o,l)"); return super.read(b, o, l); }
            @Override public int read(byte[] b) throws IOException { H.c("src.read(b)"); return super.read(b); }
            @Override public synchronized long skip(long n) { H.c("src.skip"); return super.skip(n); }
            @Override public synchronized int available() { H.c("src.available"); return super.available(); }
            @Override public synchronized void reset() { H.c("src.reset"); super.reset(); }
            @Override public void mark(int n) { H.c("src.mark"); super.mark(n); }
            @Override public void close() throws IOException { H.c("src.close"); super.close(); }
            @Override public synchronized byte[] readAllBytes() { H.c("src.readAllBytes"); return super.readAllBytes(); }
            @Override public synchronized long transferTo(OutputStream o) throws IOException { H.c("src.transferTo"); return super.transferTo(o); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class BufferedInputStreamS extends java.io.BufferedInputStream {
            BufferedInputStreamS() { super(new Src(), 4); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void mark(int p0) { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read() throws java.io.IOException { H.c("read()"); return super.read(); }
            @Override public int read(byte[] p0) throws java.io.IOException { H.c("read(byte[])"); return super.read(p0); }
            @Override public int read(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("read(byte[],int,int)"); return super.read(p0, p1, p2); }
            @Override public byte[] readAllBytes() throws java.io.IOException { H.c("readAllBytes()"); return super.readAllBytes(); }
            @Override public int readNBytes(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("readNBytes(byte[],int,int)"); return super.readNBytes(p0, p1, p2); }
            @Override public byte[] readNBytes(int p0) throws java.io.IOException { H.c("readNBytes(int)"); return super.readNBytes(p0); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public void skipNBytes(long p0) throws java.io.IOException { H.c("skipNBytes(long)"); super.skipNBytes(p0); }
            @Override public long transferTo(java.io.OutputStream p0) throws java.io.IOException { H.c("transferTo(OutputStream)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<BufferedInputStreamS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new byte[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new byte[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new byte[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new ByteArrayOutputStream()));
            ops.op("available", s -> s.available()); ops.op("readAllBytes", s -> new String(s.readAllBytes())); ops.op("readNBytes(n)", s -> new String(s.readNBytes(7))); ops.op("readNBytes(b)", s -> { var b = new byte[8]; return s.readNBytes(b, 1, 6) + new String(b); }); ops.act("skipNBytes", s -> s.skipNBytes(3)); ops.act("skipNBytes far", s -> s.skipNBytes(100));
            H.run("BufferedInputStreamS", ops, () -> new BufferedInputStreamS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_Reader {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class ReaderS extends java.io.Reader {
            final StringReader d = new StringReader("hello\nworld\nabc");
            ReaderS() {}
            @Override public int read(char[] b, int o, int l) throws IOException { H.c("read(char[],int,int)"); return d.read(b, o, l); }
            @Override public void close() { H.c("close()"); d.close(); }
            @Override public void mark(int p0) throws java.io.IOException { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read() throws java.io.IOException { H.c("read()"); return super.read(); }
            @Override public int read(java.nio.CharBuffer p0) throws java.io.IOException { H.c("read(CharBuffer)"); return super.read(p0); }
            @Override public int read(char[] p0) throws java.io.IOException { H.c("read(char[])"); return super.read(p0); }
            @Override public java.lang.String readAllAsString() throws java.io.IOException { H.c("readAllAsString()"); return super.readAllAsString(); }
            @Override public java.util.List<java.lang.String> readAllLines() throws java.io.IOException { H.c("readAllLines()"); return super.readAllLines(); }
            @Override public boolean ready() throws java.io.IOException { H.c("ready()"); return super.ready(); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public long transferTo(java.io.Writer p0) throws java.io.IOException { H.c("transferTo(Writer)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<ReaderS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new char[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new char[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new char[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new StringWriter()));
            ops.op("ready", s -> s.ready()); ops.op("read(CharBuffer)", s -> { var b = java.nio.CharBuffer.allocate(5); return s.read(b) + b.flip().toString(); }); ops.op("readAllAsString", s -> s.readAllAsString()); ops.op("readAllLines", s -> s.readAllLines());
            H.run("ReaderS", ops, () -> new ReaderS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_FilterReader {
        static class Src extends StringReader {
            Src() { super("hello\nworld\nabc"); }
            @Override public int read() throws IOException { H.c("src.read()"); return super.read(); }
            @Override public int read(char[] b, int o, int l) throws IOException { H.c("src.read(b,o,l)"); return super.read(b, o, l); }
            @Override public int read(char[] b) throws IOException { H.c("src.read(b)"); return super.read(b); }
            @Override public long skip(long n) throws IOException { H.c("src.skip"); return super.skip(n); }
            @Override public boolean ready() throws IOException { H.c("src.ready"); return super.ready(); }
            @Override public void reset() throws IOException { H.c("src.reset"); super.reset(); }
            @Override public void mark(int n) throws IOException { H.c("src.mark"); super.mark(n); }
            @Override public void close() { H.c("src.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class FilterReaderS extends java.io.FilterReader {
            FilterReaderS() { super(new Src()); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void mark(int p0) throws java.io.IOException { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read() throws java.io.IOException { H.c("read()"); return super.read(); }
            @Override public int read(java.nio.CharBuffer p0) throws java.io.IOException { H.c("read(CharBuffer)"); return super.read(p0); }
            @Override public int read(char[] p0) throws java.io.IOException { H.c("read(char[])"); return super.read(p0); }
            @Override public int read(char[] p0, int p1, int p2) throws java.io.IOException { H.c("read(char[],int,int)"); return super.read(p0, p1, p2); }
            @Override public java.lang.String readAllAsString() throws java.io.IOException { H.c("readAllAsString()"); return super.readAllAsString(); }
            @Override public java.util.List<java.lang.String> readAllLines() throws java.io.IOException { H.c("readAllLines()"); return super.readAllLines(); }
            @Override public boolean ready() throws java.io.IOException { H.c("ready()"); return super.ready(); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public long transferTo(java.io.Writer p0) throws java.io.IOException { H.c("transferTo(Writer)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<FilterReaderS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new char[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new char[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new char[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new StringWriter()));
            ops.op("ready", s -> s.ready()); ops.op("read(CharBuffer)", s -> { var b = java.nio.CharBuffer.allocate(5); return s.read(b) + b.flip().toString(); }); ops.op("readAllAsString", s -> s.readAllAsString()); ops.op("readAllLines", s -> s.readAllLines());
            H.run("FilterReaderS", ops, () -> new FilterReaderS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_BufferedReader {
        static class Src extends StringReader {
            Src() { super("hello\nworld\nabc"); }
            @Override public int read() throws IOException { H.c("src.read()"); return super.read(); }
            @Override public int read(char[] b, int o, int l) throws IOException { H.c("src.read(b,o,l)"); return super.read(b, o, l); }
            @Override public int read(char[] b) throws IOException { H.c("src.read(b)"); return super.read(b); }
            @Override public long skip(long n) throws IOException { H.c("src.skip"); return super.skip(n); }
            @Override public boolean ready() throws IOException { H.c("src.ready"); return super.ready(); }
            @Override public void reset() throws IOException { H.c("src.reset"); super.reset(); }
            @Override public void mark(int n) throws IOException { H.c("src.mark"); super.mark(n); }
            @Override public void close() { H.c("src.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class BufferedReaderS extends java.io.BufferedReader {
            BufferedReaderS() { super(new Src(), 4); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void mark(int p0) throws java.io.IOException { H.c("mark(int)"); super.mark(p0); }
            @Override public boolean markSupported() { H.c("markSupported()"); return super.markSupported(); }
            @Override public int read() throws java.io.IOException { H.c("read()"); return super.read(); }
            @Override public int read(java.nio.CharBuffer p0) throws java.io.IOException { H.c("read(CharBuffer)"); return super.read(p0); }
            @Override public int read(char[] p0) throws java.io.IOException { H.c("read(char[])"); return super.read(p0); }
            @Override public int read(char[] p0, int p1, int p2) throws java.io.IOException { H.c("read(char[],int,int)"); return super.read(p0, p1, p2); }
            @Override public java.lang.String readAllAsString() throws java.io.IOException { H.c("readAllAsString()"); return super.readAllAsString(); }
            @Override public java.util.List<java.lang.String> readAllLines() throws java.io.IOException { H.c("readAllLines()"); return super.readAllLines(); }
            @Override public java.lang.String readLine() throws java.io.IOException { H.c("readLine()"); return super.readLine(); }
            @Override public boolean ready() throws java.io.IOException { H.c("ready()"); return super.ready(); }
            @Override public void reset() throws java.io.IOException { H.c("reset()"); super.reset(); }
            @Override public long skip(long p0) throws java.io.IOException { H.c("skip(long)"); return super.skip(p0); }
            @Override public long transferTo(java.io.Writer p0) throws java.io.IOException { H.c("transferTo(Writer)"); return super.transferTo(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<BufferedReaderS>();
            ops.op("read", s -> s.read()); ops.op("read(b)", s -> { var b = new char[5]; return s.read(b) + Arrays.toString(b); }); ops.op("read(b,off,len)", s -> { var b = new char[8]; return s.read(b, 1, 6) + Arrays.toString(b); }); ops.op("read(b,0,0)", s -> s.read(new char[4], 0, 0));
            ops.op("skip", s -> s.skip(3)); ops.op("skip far", s -> s.skip(100)); ops.op("skip 0", s -> s.skip(0));
            ops.act("mark/reset", s -> { s.mark(20); s.read(); s.reset(); }); ops.op("markSupported", s -> s.markSupported()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            ops.op("transferTo", s -> s.transferTo(new StringWriter()));
            ops.op("ready", s -> s.ready()); ops.op("read(CharBuffer)", s -> { var b = java.nio.CharBuffer.allocate(5); return s.read(b) + b.flip().toString(); }); ops.op("readAllAsString", s -> s.readAllAsString()); ops.op("readAllLines", s -> s.readAllLines());
            ops.op("readLine", s -> s.readLine()); ops.op("lines", s -> s.lines().toList());
            H.run("BufferedReaderS", ops, () -> new BufferedReaderS(), s -> { try { var b = new StringBuilder(); for (int i = 0; i < 30; i++) { int c = s.read(); if (c < 0) break; b.append((char) c); } return b.toString(); } catch (IOException e) { return "closed"; } });
        }
    }

    static class P_OutputStream {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class OutputStreamS extends java.io.OutputStream {
            String sink() { return d.toString(); }
            final ByteArrayOutputStream d = new ByteArrayOutputStream();
            OutputStreamS() {}
            @Override public void write(int b) { H.c("write(int)"); d.write(b); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void flush() throws java.io.IOException { H.c("flush()"); super.flush(); }
            @Override public void write(byte[] p0) throws java.io.IOException { H.c("write(byte[])"); super.write(p0); }
            @Override public void write(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("write(byte[],int,int)"); super.write(p0, p1, p2); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<OutputStreamS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(b)", s -> s.write("hello".getBytes())); ops.act("write(b,o,l)", s -> s.write("hello".getBytes(), 1, 3)); ops.act("write long", s -> s.write("0123456789012".getBytes())); ops.act("write small twice", s -> { s.write("ab".getBytes()); s.write("cde".getBytes()); }); ops.act("write empty", s -> s.write(new byte[0]));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("OutputStreamS", ops, () -> new OutputStreamS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_FilterOutputStream {
        static class Sink extends ByteArrayOutputStream {
            @Override public synchronized void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public synchronized void write(byte[] b, int o, int l) { H.c("sink.write(b,o,l)" + l); super.write(b, o, l); }
            @Override public void write(byte[] b) throws IOException { H.c("sink.write(b)" + b.length); super.write(b); }
            @Override public void flush() throws IOException { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class FilterOutputStreamS extends java.io.FilterOutputStream {
            String sink() { return out.toString(); }
            FilterOutputStreamS() { super(new Sink()); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void flush() throws java.io.IOException { H.c("flush()"); super.flush(); }
            @Override public void write(byte[] p0) throws java.io.IOException { H.c("write(byte[])"); super.write(p0); }
            @Override public void write(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("write(byte[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) throws java.io.IOException { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<FilterOutputStreamS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(b)", s -> s.write("hello".getBytes())); ops.act("write(b,o,l)", s -> s.write("hello".getBytes(), 1, 3)); ops.act("write long", s -> s.write("0123456789012".getBytes())); ops.act("write small twice", s -> { s.write("ab".getBytes()); s.write("cde".getBytes()); }); ops.act("write empty", s -> s.write(new byte[0]));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("FilterOutputStreamS", ops, () -> new FilterOutputStreamS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_BufferedOutputStream {
        static class Sink extends ByteArrayOutputStream {
            @Override public synchronized void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public synchronized void write(byte[] b, int o, int l) { H.c("sink.write(b,o,l)" + l); super.write(b, o, l); }
            @Override public void write(byte[] b) throws IOException { H.c("sink.write(b)" + b.length); super.write(b); }
            @Override public void flush() throws IOException { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class BufferedOutputStreamS extends java.io.BufferedOutputStream {
            String sink() { return out.toString(); }
            BufferedOutputStreamS() { super(new Sink(), 4); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void flush() throws java.io.IOException { H.c("flush()"); super.flush(); }
            @Override public void write(byte[] p0) throws java.io.IOException { H.c("write(byte[])"); super.write(p0); }
            @Override public void write(byte[] p0, int p1, int p2) throws java.io.IOException { H.c("write(byte[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) throws java.io.IOException { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<BufferedOutputStreamS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(b)", s -> s.write("hello".getBytes())); ops.act("write(b,o,l)", s -> s.write("hello".getBytes(), 1, 3)); ops.act("write long", s -> s.write("0123456789012".getBytes())); ops.act("write small twice", s -> { s.write("ab".getBytes()); s.write("cde".getBytes()); }); ops.act("write empty", s -> s.write(new byte[0]));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("BufferedOutputStreamS", ops, () -> new BufferedOutputStreamS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_PrintStream {
        static class Sink extends ByteArrayOutputStream {
            @Override public synchronized void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public synchronized void write(byte[] b, int o, int l) { H.c("sink.write(b,o,l)" + l); super.write(b, o, l); }
            @Override public void write(byte[] b) throws IOException { H.c("sink.write(b)" + b.length); super.write(b); }
            @Override public void flush() throws IOException { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class PrintStreamS extends java.io.PrintStream {
            String sink() { return out.toString(); }
            PrintStreamS() { super(new Sink()); }
            @Override public java.io.PrintStream append(java.lang.CharSequence p0) { H.c("append(CharSequence)"); return super.append(p0); }
            @Override public java.io.PrintStream append(java.lang.CharSequence p0, int p1, int p2) { H.c("append(CharSequence,int,int)"); return super.append(p0, p1, p2); }
            @Override public java.io.PrintStream append(char p0) { H.c("append(char)"); return super.append(p0); }
            @Override protected void clearError() { H.c("clearError()"); super.clearError(); }
            @Override public void close() { H.c("close()"); super.close(); }
            @Override public void flush() { H.c("flush()"); super.flush(); }
            @Override public java.io.PrintStream format(java.util.Locale p0, java.lang.String p1, java.lang.Object... p2) { H.c("format(Locale,String,Object[])"); return super.format(p0, p1, p2); }
            @Override public java.io.PrintStream format(java.lang.String p0, java.lang.Object... p1) { H.c("format(String,Object[])"); return super.format(p0, p1); }
            @Override public void print(java.lang.Object p0) { H.c("print(Object)"); super.print(p0); }
            @Override public void print(java.lang.String p0) { H.c("print(String)"); super.print(p0); }
            @Override public void print(boolean p0) { H.c("print(boolean)"); super.print(p0); }
            @Override public void print(char p0) { H.c("print(char)"); super.print(p0); }
            @Override public void print(char[] p0) { H.c("print(char[])"); super.print(p0); }
            @Override public void print(double p0) { H.c("print(double)"); super.print(p0); }
            @Override public void print(float p0) { H.c("print(float)"); super.print(p0); }
            @Override public void print(int p0) { H.c("print(int)"); super.print(p0); }
            @Override public void print(long p0) { H.c("print(long)"); super.print(p0); }
            @Override public java.io.PrintStream printf(java.util.Locale p0, java.lang.String p1, java.lang.Object... p2) { H.c("printf(Locale,String,Object[])"); return super.printf(p0, p1, p2); }
            @Override public java.io.PrintStream printf(java.lang.String p0, java.lang.Object... p1) { H.c("printf(String,Object[])"); return super.printf(p0, p1); }
            @Override public void println() { H.c("println()"); super.println(); }
            @Override public void println(java.lang.Object p0) { H.c("println(Object)"); super.println(p0); }
            @Override public void println(java.lang.String p0) { H.c("println(String)"); super.println(p0); }
            @Override public void println(boolean p0) { H.c("println(boolean)"); super.println(p0); }
            @Override public void println(char p0) { H.c("println(char)"); super.println(p0); }
            @Override public void println(char[] p0) { H.c("println(char[])"); super.println(p0); }
            @Override public void println(double p0) { H.c("println(double)"); super.println(p0); }
            @Override public void println(float p0) { H.c("println(float)"); super.println(p0); }
            @Override public void println(int p0) { H.c("println(int)"); super.println(p0); }
            @Override public void println(long p0) { H.c("println(long)"); super.println(p0); }
            @Override protected void setError() { H.c("setError()"); super.setError(); }
            @Override public void write(byte[] p0) throws java.io.IOException { H.c("write(byte[])"); super.write(p0); }
            @Override public void write(byte[] p0, int p1, int p2) { H.c("write(byte[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) { H.c("write(int)"); super.write(p0); }
            @Override public void writeBytes(byte[] p0) { H.c("writeBytes(byte[])"); super.writeBytes(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<PrintStreamS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(b)", s -> s.write("hello".getBytes())); ops.act("write(b,o,l)", s -> s.write("hello".getBytes(), 1, 3)); ops.act("write long", s -> s.write("0123456789012".getBytes())); ops.act("write small twice", s -> { s.write("ab".getBytes()); s.write("cde".getBytes()); }); ops.act("write empty", s -> s.write(new byte[0]));
            ops.act("print(boolean)", s -> s.print(true)); ops.act("print(char)", s -> s.print('x')); ops.act("print(int)", s -> s.print(1)); ops.act("print(long)", s -> s.print(2L)); ops.act("print(float)", s -> s.print(1.5f)); ops.act("print(double)", s -> s.print(2.5)); ops.act("print(chars)", s -> s.print("hi".toCharArray())); ops.act("print(String)", s -> s.print("hi\nho")); ops.act("print(Object)", s -> s.print((Object) "o"));
            ops.act("println()", s -> s.println()); ops.act("println(boolean)", s -> s.println(true)); ops.act("println(char)", s -> s.println('x')); ops.act("println(int)", s -> s.println(1)); ops.act("println(long)", s -> s.println(2L)); ops.act("println(float)", s -> s.println(1.5f)); ops.act("println(double)", s -> s.println(2.5)); ops.act("println(chars)", s -> s.println("hi".toCharArray())); ops.act("println(String)", s -> s.println("hi")); ops.act("println(Object)", s -> s.println((Object) "o"));
            ops.act("printf", s -> s.printf("%d-%s%n", 1, "a")); ops.act("printf locale", s -> s.printf(Locale.ROOT, "%d", 1)); ops.act("format", s -> s.format("a%sb", 1)); ops.op("checkError", s -> s.checkError()); ops.op("checkError closed", s -> { s.close(); s.print("x"); return s.checkError(); });
            ops.act("writeBytes", s -> s.writeBytes("hello".getBytes())); ops.act("append(c)", s -> s.append('x')); ops.act("append(cs)", s -> s.append("xy")); ops.act("append(cs,a,b)", s -> s.append("hello", 1, 3));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("PrintStreamS", ops, () -> new PrintStreamS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_Writer {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class WriterS extends java.io.Writer {
            String sink() { return d.toString(); }
            final StringWriter d = new StringWriter();
            WriterS() {}
            @Override public void write(char[] b, int o, int l) { H.c("write(char[],int,int)"); d.write(b, o, l); }
            @Override public void flush() { H.c("flush()"); }
            @Override public void close() { H.c("close()"); }
            @Override public java.io.Writer append(java.lang.CharSequence p0) throws java.io.IOException { H.c("append(CharSequence)"); return super.append(p0); }
            @Override public java.io.Writer append(java.lang.CharSequence p0, int p1, int p2) throws java.io.IOException { H.c("append(CharSequence,int,int)"); return super.append(p0, p1, p2); }
            @Override public java.io.Writer append(char p0) throws java.io.IOException { H.c("append(char)"); return super.append(p0); }
            @Override public void write(java.lang.String p0) throws java.io.IOException { H.c("write(String)"); super.write(p0); }
            @Override public void write(java.lang.String p0, int p1, int p2) throws java.io.IOException { H.c("write(String,int,int)"); super.write(p0, p1, p2); }
            @Override public void write(char[] p0) throws java.io.IOException { H.c("write(char[])"); super.write(p0); }
            @Override public void write(int p0) throws java.io.IOException { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<WriterS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(c)", s -> s.write("hello".toCharArray())); ops.act("write(c,o,l)", s -> s.write("hello".toCharArray(), 1, 3)); ops.act("write(str)", s -> s.write("hello")); ops.act("write(str,o,l)", s -> s.write("hello", 1, 3)); ops.act("write long", s -> s.write("0123456789012")); ops.act("write empty", s -> s.write(""));
            ops.act("append(c)", s -> s.append('x')); ops.act("append(cs)", s -> s.append("xy")); ops.act("append(cs,a,b)", s -> s.append("hello", 1, 3)); ops.act("append(null)", s -> s.append(null));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("WriterS", ops, () -> new WriterS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_FilterWriter {
        static class Sink extends StringWriter {
            @Override public void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public void write(char[] b, int o, int l) { H.c("sink.write(c,o,l)" + l); super.write(b, o, l); }
            @Override public void write(char[] b) throws IOException { H.c("sink.write(c)" + b.length); super.write(b); }
            @Override public void write(String s) { H.c("sink.write(str)" + s.length()); super.write(s); }
            @Override public void write(String s, int o, int l) { H.c("sink.write(str,o,l)" + l); super.write(s, o, l); }
            @Override public StringWriter append(CharSequence s) { H.c("sink.append(cs)"); return super.append(s); }
            @Override public StringWriter append(char s) { H.c("sink.append(c)"); return super.append(s); }
            @Override public void flush() { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class FilterWriterS extends java.io.FilterWriter {
            String sink() { return out.toString(); }
            FilterWriterS() { super(new Sink()); }
            @Override public java.io.Writer append(java.lang.CharSequence p0) throws java.io.IOException { H.c("append(CharSequence)"); return super.append(p0); }
            @Override public java.io.Writer append(java.lang.CharSequence p0, int p1, int p2) throws java.io.IOException { H.c("append(CharSequence,int,int)"); return super.append(p0, p1, p2); }
            @Override public java.io.Writer append(char p0) throws java.io.IOException { H.c("append(char)"); return super.append(p0); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void flush() throws java.io.IOException { H.c("flush()"); super.flush(); }
            @Override public void write(java.lang.String p0) throws java.io.IOException { H.c("write(String)"); super.write(p0); }
            @Override public void write(java.lang.String p0, int p1, int p2) throws java.io.IOException { H.c("write(String,int,int)"); super.write(p0, p1, p2); }
            @Override public void write(char[] p0) throws java.io.IOException { H.c("write(char[])"); super.write(p0); }
            @Override public void write(char[] p0, int p1, int p2) throws java.io.IOException { H.c("write(char[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) throws java.io.IOException { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<FilterWriterS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(c)", s -> s.write("hello".toCharArray())); ops.act("write(c,o,l)", s -> s.write("hello".toCharArray(), 1, 3)); ops.act("write(str)", s -> s.write("hello")); ops.act("write(str,o,l)", s -> s.write("hello", 1, 3)); ops.act("write long", s -> s.write("0123456789012")); ops.act("write empty", s -> s.write(""));
            ops.act("append(c)", s -> s.append('x')); ops.act("append(cs)", s -> s.append("xy")); ops.act("append(cs,a,b)", s -> s.append("hello", 1, 3)); ops.act("append(null)", s -> s.append(null));
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("FilterWriterS", ops, () -> new FilterWriterS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_BufferedWriter {
        static class Sink extends StringWriter {
            @Override public void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public void write(char[] b, int o, int l) { H.c("sink.write(c,o,l)" + l); super.write(b, o, l); }
            @Override public void write(char[] b) throws IOException { H.c("sink.write(c)" + b.length); super.write(b); }
            @Override public void write(String s) { H.c("sink.write(str)" + s.length()); super.write(s); }
            @Override public void write(String s, int o, int l) { H.c("sink.write(str,o,l)" + l); super.write(s, o, l); }
            @Override public StringWriter append(CharSequence s) { H.c("sink.append(cs)"); return super.append(s); }
            @Override public StringWriter append(char s) { H.c("sink.append(c)"); return super.append(s); }
            @Override public void flush() { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class BufferedWriterS extends java.io.BufferedWriter {
            String sink() { return d.toString(); }
            final Sink d;
            BufferedWriterS() { this(new Sink()); }
            BufferedWriterS(Sink s) { super(s, 4); d = s; }
            @Override public java.io.Writer append(java.lang.CharSequence p0) throws java.io.IOException { H.c("append(CharSequence)"); return super.append(p0); }
            @Override public java.io.Writer append(java.lang.CharSequence p0, int p1, int p2) throws java.io.IOException { H.c("append(CharSequence,int,int)"); return super.append(p0, p1, p2); }
            @Override public java.io.Writer append(char p0) throws java.io.IOException { H.c("append(char)"); return super.append(p0); }
            @Override public void close() throws java.io.IOException { H.c("close()"); super.close(); }
            @Override public void flush() throws java.io.IOException { H.c("flush()"); super.flush(); }
            @Override public void newLine() throws java.io.IOException { H.c("newLine()"); super.newLine(); }
            @Override public void write(java.lang.String p0) throws java.io.IOException { H.c("write(String)"); super.write(p0); }
            @Override public void write(java.lang.String p0, int p1, int p2) throws java.io.IOException { H.c("write(String,int,int)"); super.write(p0, p1, p2); }
            @Override public void write(char[] p0) throws java.io.IOException { H.c("write(char[])"); super.write(p0); }
            @Override public void write(char[] p0, int p1, int p2) throws java.io.IOException { H.c("write(char[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) throws java.io.IOException { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<BufferedWriterS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(c)", s -> s.write("hello".toCharArray())); ops.act("write(c,o,l)", s -> s.write("hello".toCharArray(), 1, 3)); ops.act("write(str)", s -> s.write("hello")); ops.act("write(str,o,l)", s -> s.write("hello", 1, 3)); ops.act("write long", s -> s.write("0123456789012")); ops.act("write empty", s -> s.write(""));
            ops.act("append(c)", s -> s.append('x')); ops.act("append(cs)", s -> s.append("xy")); ops.act("append(cs,a,b)", s -> s.append("hello", 1, 3)); ops.act("append(null)", s -> s.append(null));
            ops.act("newLine", s -> s.newLine());
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("BufferedWriterS", ops, () -> new BufferedWriterS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    static class P_PrintWriter {
        static class Sink extends StringWriter {
            @Override public void write(int b) { H.c("sink.write(int)"); super.write(b); }
            @Override public void write(char[] b, int o, int l) { H.c("sink.write(c,o,l)" + l); super.write(b, o, l); }
            @Override public void write(char[] b) throws IOException { H.c("sink.write(c)" + b.length); super.write(b); }
            @Override public void write(String s) { H.c("sink.write(str)" + s.length()); super.write(s); }
            @Override public void write(String s, int o, int l) { H.c("sink.write(str,o,l)" + l); super.write(s, o, l); }
            @Override public StringWriter append(CharSequence s) { H.c("sink.append(cs)"); return super.append(s); }
            @Override public StringWriter append(char s) { H.c("sink.append(c)"); return super.append(s); }
            @Override public void flush() { H.c("sink.flush"); super.flush(); }
            @Override public void close() throws IOException { H.c("sink.close"); super.close(); }
        }
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class PrintWriterS extends java.io.PrintWriter {
            String sink() { return out.toString(); }
            PrintWriterS() { super(new Sink()); }
            @Override public java.io.PrintWriter append(java.lang.CharSequence p0) { H.c("append(CharSequence)"); return super.append(p0); }
            @Override public java.io.PrintWriter append(java.lang.CharSequence p0, int p1, int p2) { H.c("append(CharSequence,int,int)"); return super.append(p0, p1, p2); }
            @Override public java.io.PrintWriter append(char p0) { H.c("append(char)"); return super.append(p0); }
            @Override protected void clearError() { H.c("clearError()"); super.clearError(); }
            @Override public void close() { H.c("close()"); super.close(); }
            @Override public void flush() { H.c("flush()"); super.flush(); }
            @Override public java.io.PrintWriter format(java.util.Locale p0, java.lang.String p1, java.lang.Object... p2) { H.c("format(Locale,String,Object[])"); return super.format(p0, p1, p2); }
            @Override public java.io.PrintWriter format(java.lang.String p0, java.lang.Object... p1) { H.c("format(String,Object[])"); return super.format(p0, p1); }
            @Override public void print(java.lang.Object p0) { H.c("print(Object)"); super.print(p0); }
            @Override public void print(java.lang.String p0) { H.c("print(String)"); super.print(p0); }
            @Override public void print(boolean p0) { H.c("print(boolean)"); super.print(p0); }
            @Override public void print(char p0) { H.c("print(char)"); super.print(p0); }
            @Override public void print(char[] p0) { H.c("print(char[])"); super.print(p0); }
            @Override public void print(double p0) { H.c("print(double)"); super.print(p0); }
            @Override public void print(float p0) { H.c("print(float)"); super.print(p0); }
            @Override public void print(int p0) { H.c("print(int)"); super.print(p0); }
            @Override public void print(long p0) { H.c("print(long)"); super.print(p0); }
            @Override public java.io.PrintWriter printf(java.util.Locale p0, java.lang.String p1, java.lang.Object... p2) { H.c("printf(Locale,String,Object[])"); return super.printf(p0, p1, p2); }
            @Override public java.io.PrintWriter printf(java.lang.String p0, java.lang.Object... p1) { H.c("printf(String,Object[])"); return super.printf(p0, p1); }
            @Override public void println() { H.c("println()"); super.println(); }
            @Override public void println(java.lang.Object p0) { H.c("println(Object)"); super.println(p0); }
            @Override public void println(java.lang.String p0) { H.c("println(String)"); super.println(p0); }
            @Override public void println(boolean p0) { H.c("println(boolean)"); super.println(p0); }
            @Override public void println(char p0) { H.c("println(char)"); super.println(p0); }
            @Override public void println(char[] p0) { H.c("println(char[])"); super.println(p0); }
            @Override public void println(double p0) { H.c("println(double)"); super.println(p0); }
            @Override public void println(float p0) { H.c("println(float)"); super.println(p0); }
            @Override public void println(int p0) { H.c("println(int)"); super.println(p0); }
            @Override public void println(long p0) { H.c("println(long)"); super.println(p0); }
            @Override protected void setError() { H.c("setError()"); super.setError(); }
            @Override public void write(java.lang.String p0) { H.c("write(String)"); super.write(p0); }
            @Override public void write(java.lang.String p0, int p1, int p2) { H.c("write(String,int,int)"); super.write(p0, p1, p2); }
            @Override public void write(char[] p0) { H.c("write(char[])"); super.write(p0); }
            @Override public void write(char[] p0, int p1, int p2) { H.c("write(char[],int,int)"); super.write(p0, p1, p2); }
            @Override public void write(int p0) { H.c("write(int)"); super.write(p0); }
        }
        static void run() throws Exception {
            var ops = new Ops.Ops_<PrintWriterS>();
            ops.act("write(int)", s -> s.write(65)); ops.act("write(c)", s -> s.write("hello".toCharArray())); ops.act("write(c,o,l)", s -> s.write("hello".toCharArray(), 1, 3)); ops.act("write(str)", s -> s.write("hello")); ops.act("write(str,o,l)", s -> s.write("hello", 1, 3)); ops.act("write long", s -> s.write("0123456789012")); ops.act("write empty", s -> s.write(""));
            ops.act("append(c)", s -> s.append('x')); ops.act("append(cs)", s -> s.append("xy")); ops.act("append(cs,a,b)", s -> s.append("hello", 1, 3)); ops.act("append(null)", s -> s.append(null));
            ops.act("print(boolean)", s -> s.print(true)); ops.act("print(char)", s -> s.print('x')); ops.act("print(int)", s -> s.print(1)); ops.act("print(long)", s -> s.print(2L)); ops.act("print(float)", s -> s.print(1.5f)); ops.act("print(double)", s -> s.print(2.5)); ops.act("print(chars)", s -> s.print("hi".toCharArray())); ops.act("print(String)", s -> s.print("hi\nho")); ops.act("print(Object)", s -> s.print((Object) "o"));
            ops.act("println()", s -> s.println()); ops.act("println(boolean)", s -> s.println(true)); ops.act("println(char)", s -> s.println('x')); ops.act("println(int)", s -> s.println(1)); ops.act("println(long)", s -> s.println(2L)); ops.act("println(float)", s -> s.println(1.5f)); ops.act("println(double)", s -> s.println(2.5)); ops.act("println(chars)", s -> s.println("hi".toCharArray())); ops.act("println(String)", s -> s.println("hi")); ops.act("println(Object)", s -> s.println((Object) "o"));
            ops.act("printf", s -> s.printf("%d-%s%n", 1, "a")); ops.act("printf locale", s -> s.printf(Locale.ROOT, "%d", 1)); ops.act("format", s -> s.format("a%sb", 1)); ops.op("checkError", s -> s.checkError()); ops.op("checkError closed", s -> { s.close(); s.print("x"); return s.checkError(); });
            ops.act("flush", s -> s.flush()); ops.act("close", s -> s.close()); ops.act("close twice", s -> { s.close(); s.close(); });
            H.run("PrintWriterS", ops, () -> new PrintWriterS(), s -> { try { s.flush(); } catch (Exception e) {} return s.sink(); });
        }
    }

    // Implementation requirements of InputStream, FilterInputStream, OutputStream, FilterOutputStream and Writer.
    static void documented() throws IOException {
        var calls = new StringBuilder();
        var bare = new InputStream() {
            int left = 3;
            @Override public int read() { calls.append(" read()"); return left-- > 0 ? 'a' : -1; }
        };
        bare.read(new byte[5]);
        System.out.println("InputStream read(b):" + calls);
        for (int n : new int[] {0, 3, 9, 20000, 40000}) {
            calls.setLength(0);
            var sized = new InputStream() {
                int left = n == 9 ? 5 : 30000;
                @Override public int read() { return -1; }
                @Override public int read(byte[] b, int off, int len) {
                    int got = len == 0 ? 0 : left == 0 ? -1 : Math.min(len, left);
                    left -= Math.max(got, 0);
                    calls.append(" (" + b.length + "," + off + "," + len + ")" + got);
                    return got;
                }
            };
            System.out.println("readNBytes(" + n + ") " + sized.readNBytes(n).length + ":" + calls);
        }
        // Bytes that differ from one array to the next, compared as a whole, and short reads.
        for (int most : new int[] {713, 5000, 16384, 40000}) {
            var counted = new InputStream() {
                int at;
                @Override public int read() { return -1; }
                @Override public int read(byte[] b, int off, int len) {
                    if (at == 50000) return -1;
                    int got = Math.min(Math.min(len, most), 50000 - at);
                    for (int i = 0; i < got; i++, at++) b[off + i] = (byte) (at % 251);
                    return got;
                }
            };
            var head = counted.readNBytes(33000);
            var rest = counted.readAllBytes();
            System.out.println("readNBytes by " + most + ": " + head.length + " " + Arrays.hashCode(head) + " "
                    + rest.length + " " + Arrays.hashCode(rest));
        }
        calls.setLength(0);
        var filtered = new FilterInputStream(new ByteArrayInputStream(new byte[3])) {
            @Override public int read(byte[] b, int off, int len) throws IOException { calls.append(" read(b," + off + "," + len + ")"); return super.read(b, off, len); }
        };
        filtered.read(new byte[5]);
        System.out.println("FilterInputStream read(b):" + calls);
        calls.setLength(0);
        var plain = new OutputStream() {
            @Override public void write(int b) { calls.append(" write(" + b + ")"); }
        };
        plain.write(new byte[] {1, 2, 3});
        System.out.println("OutputStream write(b):" + calls);
        calls.setLength(0);
        var out = new FilterOutputStream(new ByteArrayOutputStream()) {
            @Override public void write(int b) throws IOException { calls.append(" write(" + b + ")"); super.write(b); }
            @Override public void write(byte[] b, int off, int len) throws IOException { calls.append(" write(b," + off + "," + len + ")"); super.write(b, off, len); }
        };
        out.write(new byte[] {1, 2, 3});
        System.out.println("FilterOutputStream write(b):" + calls);
        calls.setLength(0);
        var writer = new Writer() {
            @Override public void write(char[] c, int off, int len) { calls.append(" write(c," + off + "," + len + ")"); }
            @Override public void write(String s, int off, int len) throws IOException { calls.append(" write(s," + off + "," + len + ")"); super.write(s, off, len); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        writer.write("abc");
        writer.write('d');
        System.out.println("Writer write(str):" + calls);
    }

    public static void main(String[] args) throws Exception {
        P_InputStream.run();
        P_FilterInputStream.run();
        P_BufferedInputStream.run();
        P_Reader.run();
        P_FilterReader.run();
        P_BufferedReader.run();
        P_OutputStream.run();
        P_FilterOutputStream.run();
        P_BufferedOutputStream.run();
        P_PrintStream.run();
        P_Writer.run();
        P_FilterWriter.run();
        P_BufferedWriter.run();
        P_PrintWriter.run();
        documented();
    }
}
