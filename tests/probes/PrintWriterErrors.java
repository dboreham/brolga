import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Where {@code PrintWriter.checkError} gets its answer, what counts as an error after
 * {@code close}, and how far the lock of {@code println()} reaches. A probe for the JVM, after
 * {@code PrintWriterCallsProbe}: {@code java tests/probes/PrintWriterErrors.java}.
 */
public class PrintWriterErrors {
    static final StringBuilder log = new StringBuilder();
    static final Object spare = new Object();
    static Object first;

    static void note(String s) {
        log.append(' ').append(s).append('/')
                .append(first != null && Thread.holdsLock(first) ? 'H' : '-')
                .append(Thread.holdsLock(spare) ? 'H' : '-');
    }

    static void show(String label) {
        System.out.println(label + ":" + log);
        log.setLength(0);
    }

    static class Sub extends PrintWriter {
        Sub(Writer w) { super(w); }
        Sub(Writer w, boolean auto) { super(w, auto); }
        Sub(OutputStream o) { super(o); }
        void set() { setError(); }
        void clear() { clearError(); }
        Writer outField() { return out; }
        void outField(Writer w) { out = w; }
        void lockField(Object o) { lock = o; }
        @Override public boolean checkError() {
            note("pw.checkError");
            return super.checkError();
        }
    }

    static final class Says extends PrintWriter {
        final boolean answer;
        Says(boolean answer) {
            super(new StringWriter());
            this.answer = answer;
        }
        @Override public boolean checkError() {
            note("says " + answer);
            return answer;
        }
    }

    static final class Stream extends PrintStream {
        Stream() { super(new ByteArrayOutputStream()); }
        void set() { setError(); }
        @Override public boolean checkError() {
            note("ps.checkError");
            return super.checkError();
        }
        @Override public void flush() {
            note("ps.flush");
            super.flush();
        }
        @Override public void close() {
            note("ps.close");
            super.close();
        }
    }

    static final class W extends Writer {
        Runnable onWrite;
        Runnable onFlush;
        @Override public void write(char[] b, int o, int l) { note("w.write"); }
        @Override public void write(String s) {
            note("w.write");
            if (onWrite != null) {
                onWrite.run();
            }
        }
        @Override public void flush() {
            note("w.flush");
            if (onFlush != null) {
                Runnable r = onFlush;
                onFlush = null;
                r.run();
            }
        }
        @Override public void close() { note("w.close"); }
    }

    interface Op {
        void run(PrintWriter p) throws Exception;
    }

    static void closedFlag() {
        System.out.println("## the flag after close");
        String[] names = {"write(int)", "write(char[])", "write(String)", "println()", "flush()", "close()",
                "write(null char[],0,0)", "write(null String,0,0)", "write(char[],-1,9)", "println(int)", "format",
                "append(cs)", "nothing"};
        Op[] ops = {p -> p.write(1), p -> p.write(new char[1], 0, 1), p -> p.write("a", 0, 1), p -> p.println(),
                p -> p.flush(), p -> p.close(), p -> p.write((char[]) null, 0, 0), p -> p.write((String) null, 0, 0),
                p -> p.write(new char[1], -1, 9), p -> p.println(1), p -> p.format("x"), p -> p.append("x"), p -> {}};
        for (boolean auto : new boolean[] {false, true}) {
            for (int i = 0; i < ops.length; i++) {
                PrintWriter p = new PrintWriter(new StringWriter(), auto);
                p.close();
                String result = "";
                try {
                    ops[i].run(p);
                } catch (Exception e) {
                    result = " threw " + e.getClass().getSimpleName();
                }
                System.out.println((auto ? "auto " : "") + "closed " + names[i] + result + " error " + p.checkError()
                        + " interrupted " + Thread.currentThread().isInterrupted());
            }
        }
    }

    static void overPrintWriter() {
        System.out.println("## over a PrintWriter");
        for (boolean answer : new boolean[] {false, true}) {
            for (boolean own : new boolean[] {false, true}) {
                Says in = new Says(answer);
                Sub p = new Sub(in);
                first = in;
                if (own) {
                    p.set();
                }
                log.setLength(0);
                boolean open = p.checkError();
                show("inner " + answer + ", own " + own + " open " + open);
                p.close();
                log.setLength(0);
                boolean closed = p.checkError();
                show("  closed " + closed);
            }
        }
        Sub p = new Sub(new StringWriter());
        p.outField(new Says(true));
        System.out.println("out replaced by one that says true " + p.checkError());
        W w = new W();
        Sub q = new Sub(w);
        w.onFlush = () -> q.outField(new Says(true));
        System.out.println("out replaced inside flush " + q.checkError());
        log.setLength(0);
    }

    static void report(String label, Sub p) {
        first = p.outField() == null ? null : p.outField();
        log.setLength(0);
        boolean r = p.checkError();
        show(label + " " + r);
    }

    static void overPrintStream() throws Exception {
        System.out.println("## over a PrintStream");
        for (boolean failed : new boolean[] {false, true}) {
            for (boolean own : new boolean[] {false, true}) {
                Stream s = new Stream();
                Sub p = new Sub(s);
                if (failed) {
                    s.set();
                }
                if (own) {
                    p.set();
                }
                String label = "stream " + failed + ", own " + own;
                report(label + " open", p);
                p.close();
                report(label + " closed", p);
                p.clear();
                report(label + " closed, cleared", p);
            }
        }
        Stream s = new Stream();
        s.set();
        System.out.println("(OutputStream) " + new PrintWriter(s).checkError());
        System.out.println("(OutputStream,boolean) " + new PrintWriter(s, true).checkError());
        System.out.println("(OutputStream,boolean,Charset) " + new PrintWriter(s, false, StandardCharsets.UTF_8).checkError());
        System.out.println("(Writer over OutputStreamWriter) " + new PrintWriter(new OutputStreamWriter(s)).checkError());
        log.setLength(0);
        PrintStream plain = new PrintStream(new ByteArrayOutputStream()) {
            {
                setError();
            }
        };
        System.out.println("anonymous " + new PrintWriter(plain).checkError());
        Sub p = new Sub(s);
        p.outField(new StringWriter());
        report("out replaced by a StringWriter", p);
        p.outField(new Says(false));
        report("out replaced by one that says false", p);
        p.outField(null);
        report("out null", p);
        Stream clean = new Stream();
        p = new Sub(clean);
        p.outField(new Says(true));
        report("clean stream, out says true", p);
    }

    static void lineAndFlush() {
        System.out.println("## println() and its flush");
        for (boolean inFlush : new boolean[] {false, true}) {
            W w = new W();
            Sub p = new Sub(w, true);
            first = w;
            w.onWrite = () -> p.lockField(spare);
            log.setLength(0);
            p.println();
            show("lock replaced inside write");
            p.println();
            show("  next println");
        }
    }

    public static void main(String[] args) throws Exception {
        closedFlag();
        overPrintWriter();
        overPrintStream();
        lineAndFlush();
    }
}
