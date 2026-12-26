import java.io.*;
import java.util.*;

/**
 * What a {@code PrintWriter} asks of the writer it wraps, of its own overridable methods and of
 * its monitors. A probe for the JVM: {@code java tests/probes/PrintWriterCallsProbe.java}.
 *
 * <p>Each logged call ends in one letter per monitor, {@code H} held or {@code -} free: the
 * writer the {@code PrintWriter} was made over, the {@code PrintWriter} itself, and a spare
 * object a subclass may put in {@code lock}.
 */
public class PrintWriterCallsProbe {
    static final StringBuilder log = new StringBuilder();
    static final Object spare = new Object();
    static Object wrapped;
    static Object printer;

    static String held() {
        return (wrapped != null && Thread.holdsLock(wrapped) ? "H" : "-")
                + (printer != null && Thread.holdsLock(printer) ? "H" : "-")
                + (Thread.holdsLock(spare) ? "H" : "-");
    }

    static void note(String s) {
        log.append(' ').append(s).append('/').append(held());
    }

    static void sneak(Throwable t) {
        PrintWriterCallsProbe.<RuntimeException>sneaky(t);
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneaky(Throwable t) throws T {
        throw (T) t;
    }

    static final class W extends Writer {
        final String name;
        final Map<String, Throwable> fail = new HashMap<>();
        final Map<String, Runnable> hook = new HashMap<>();
        Object expect;

        W(String name) {
            this.name = name;
        }

        void on(String method, String args) {
            note(name + "." + method + "(" + args + ")");
            Runnable r = hook.remove(method);
            if (r != null) {
                log.append(" {");
                r.run();
                log.append(" }");
            }
            Throwable t = fail.get(method);
            if (t != null) {
                sneak(t);
            }
        }

        String same(Object o) {
            return expect == null ? "" : o == expect ? " same" : " copy";
        }

        @Override public void write(int c) { on("write", "int " + c); }
        @Override public void write(char[] b) { on("write", "char[] " + Arrays.toString(b) + same(b)); }
        @Override public void write(char[] b, int o, int l) {
            on("write", "char[]," + o + "," + l + (b == null ? " null" : same(b)));
        }
        @Override public void write(String s) { on("write", "String " + quote(s) + same(s)); }
        @Override public void write(String s, int o, int l) { on("write", "String," + o + "," + l + " " + quote(s) + same(s)); }
        @Override public Writer append(CharSequence s) { on("append", "" + s); return this; }
        @Override public Writer append(CharSequence s, int a, int b) { on("append", s + "," + a + "," + b); return this; }
        @Override public Writer append(char c) { on("append", "char " + c); return this; }
        @Override public void flush() { on("flush", ""); }
        @Override public void close() { on("close", ""); }
    }

    static String quote(String s) {
        return s == null ? "null" : '"' + s.replace("\n", "\\n") + '"';
    }

    static class Sub extends PrintWriter {
        boolean throwingSetError;

        Sub(Writer w, boolean auto) {
            super(w, auto);
        }

        @Override public void write(int c) { note("this.write(int " + c + ")"); super.write(c); }
        @Override public void write(char[] b) { note("this.write(char[])"); super.write(b); }
        @Override public void write(char[] b, int o, int l) { note("this.write(char[]," + o + "," + l + ")"); super.write(b, o, l); }
        @Override public void write(String s) { note("this.write(String " + quote(s) + ")"); super.write(s); }
        @Override public void write(String s, int o, int l) { note("this.write(String," + o + "," + l + ")"); super.write(s, o, l); }
        @Override public void flush() { note("this.flush"); super.flush(); }
        @Override public void close() { note("this.close"); super.close(); }
        @Override public boolean checkError() {
            note("this.checkError");
            boolean r = super.checkError();
            note("this.checkError=" + r);
            return r;
        }
        @Override protected void setError() {
            note("this.setError");
            super.setError();
            if (throwingSetError) {
                throw new IllegalStateException("from setError");
            }
        }
        @Override protected void clearError() { note("this.clearError"); super.clearError(); }
        @Override public void println() { note("this.println()"); super.println(); }

        Writer outField() { return out; }
        void outField(Writer w) { out = w; }
        void lockField(Object o) { lock = o; }
        void clear() { clearError(); }
        void set() { setError(); }
    }

    interface Op {
        void run(PrintWriter p) throws Exception;
    }

    static final char[] CHARS = {'a', 'b', 'c', 'd'};
    static final String TEXT = "hello";

    static final Map<String, Op> NINE = new LinkedHashMap<>();
    static final Map<String, Op> MORE = new LinkedHashMap<>();

    static {
        NINE.put("write(int)", p -> p.write(0x12345));
        NINE.put("write(char[],1,2)", p -> p.write(CHARS, 1, 2));
        NINE.put("write(String,1,3)", p -> p.write(TEXT, 1, 3));
        NINE.put("println()", p -> p.println());
        NINE.put("flush()", p -> p.flush());
        NINE.put("checkError()", p -> log.append(" =" + p.checkError()));
        NINE.put("close()", p -> p.close());
        MORE.put("write(char[])", p -> p.write(CHARS));
        MORE.put("write(String)", p -> p.write(TEXT));
        MORE.put("write(char[],0,0)", p -> p.write(CHARS, 0, 0));
        MORE.put("write(String,0,0)", p -> p.write(TEXT, 0, 0));
        MORE.put("print(String)", p -> p.print("s"));
        MORE.put("print(char)", p -> p.print('c'));
        MORE.put("println(String)", p -> p.println("s"));
        MORE.put("println(int)", p -> p.println(5));
        MORE.put("println(char)", p -> p.println('c'));
        MORE.put("println(char[])", p -> p.println(CHARS));
        MORE.put("println(Object)", p -> p.println((Object) "o"));
        MORE.put("format", p -> p.format("x%d", 1));
        MORE.put("printf%n", p -> p.printf("x%n"));
        MORE.put("append(cs)", p -> p.append("ap"));
        MORE.put("append(cs,0,1)", p -> p.append("ap", 0, 1));
        MORE.put("append(char)", p -> p.append('z'));
    }

    static void show(String label) {
        System.out.println(label + ":" + log);
        log.setLength(0);
    }

    static void attempt(String label, PrintWriter p, Op op) {
        try {
            op.run(p);
        } catch (Throwable t) {
            log.append(" threw ").append(t.getClass().getSimpleName()).append('(').append(t.getMessage()).append(')');
        }
        show(label);
    }

    static W fresh() {
        W w = new W("w");
        wrapped = w;
        return w;
    }

    static void reach() {
        System.out.println("## reach");
        for (boolean sub : new boolean[] {false, true}) {
            for (boolean auto : new boolean[] {false, true}) {
                List<Map.Entry<String, Op>> ops = new ArrayList<>(NINE.entrySet());
                ops.addAll(MORE.entrySet());
                for (var e : ops) {
                    W w = fresh();
                    PrintWriter p = sub ? new Sub(w, auto) : new PrintWriter(w, auto);
                    printer = p;
                    w.expect = e.getKey().startsWith("write(char") ? CHARS : e.getKey().startsWith("write(String") ? TEXT : null;
                    attempt((sub ? "sub " : "") + (auto ? "auto " : "") + e.getKey(), p, e.getValue());
                }
            }
        }
    }

    static void failures() {
        System.out.println("## failures");
        Throwable[] kinds = {new IOException("io"), new InterruptedIOException("iio"), new RuntimeException("rt"), new Error("err")};
        String[][] cases = {
            {"write(int)", "write"}, {"write(char[],1,2)", "write"}, {"write(String,1,3)", "write"},
            {"println()", "write"}, {"println()", "flush"}, {"println()", "write,flush"}, {"flush()", "flush"},
            {"checkError()", "flush"}, {"close()", "close"}, {"close()", "flush"},
        };
        for (boolean auto : new boolean[] {false, true}) {
            for (String[] c : cases) {
                for (Throwable kind : kinds) {
                    for (boolean throwing : new boolean[] {false, true}) {
                        if (throwing && !(kind.getClass() == IOException.class)) {
                            continue;
                        }
                        W w = fresh();
                        Sub p = new Sub(w, auto);
                        printer = p;
                        p.throwingSetError = throwing;
                        for (String m : c[1].split(",")) {
                            w.fail.put(m, kind);
                        }
                        String label = (auto ? "auto " : "") + c[0] + " " + c[1] + " throws " + kind.getClass().getSimpleName()
                                + (throwing ? " setError throws" : "");
                        attempt(label, p, NINE.get(c[0]));
                        System.out.println("  interrupted " + Thread.interrupted() + " closed " + (p.outField() == null)
                                + " lockFree " + held());
                        w.fail.clear();
                        p.throwingSetError = false;
                        attempt("  then checkError", p, NINE.get("checkError()"));
                        attempt("  then close", p, PrintWriter::close);
                    }
                }
            }
        }
        for (Op op : new Op[] {PrintWriter::flush, p -> p.write("q"), p -> p.println()}) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            Thread.currentThread().interrupt();
            attempt("already interrupted", p, op);
            System.out.println("  interrupted " + Thread.interrupted());
            w.fail.put("write", new IOException("io"));
            w.fail.put("flush", new IOException("io"));
            Thread.currentThread().interrupt();
            attempt("already interrupted, IOException", p, op);
            System.out.println("  interrupted " + Thread.interrupted());
        }
    }

    static void closed() {
        System.out.println("## closed");
        Map<String, Op> ops = new LinkedHashMap<>(NINE);
        ops.putAll(MORE);
        ops.put("write(null char[],0,0)", p -> p.write((char[]) null, 0, 0));
        ops.put("write(null String,0,0)", p -> p.write((String) null, 0, 0));
        ops.put("write(char[],-1,9)", p -> p.write(CHARS, -1, 9));
        ops.put("write(String,-1,9)", p -> p.write(TEXT, -1, 9));
        for (boolean auto : new boolean[] {false, true}) {
            for (var e : ops.entrySet()) {
                W w = fresh();
                Sub p = new Sub(w, auto);
                printer = p;
                p.close();
                log.setLength(0);
                attempt((auto ? "auto " : "") + "closed " + e.getKey(), p, e.getValue());
                System.out.println("  out " + p.outField());
            }
        }
    }

    static void arguments() throws InterruptedException {
        System.out.println("## arguments");
        Map<String, Op> ops = new LinkedHashMap<>();
        ops.put("write(null char[],0,0)", p -> p.write((char[]) null, 0, 0));
        ops.put("write(null String,0,0)", p -> p.write((String) null, 0, 0));
        ops.put("write(null char[])", p -> p.write((char[]) null));
        ops.put("write(null String)", p -> p.write((String) null));
        ops.put("write(char[],-1,9)", p -> p.write(CHARS, -1, 9));
        ops.put("write(char[],3,9)", p -> p.write(CHARS, 3, 9));
        ops.put("write(String,-1,9)", p -> p.write(TEXT, -1, 9));
        ops.put("write(String,3,9)", p -> p.write(TEXT, 3, 9));
        ops.put("write(String,0,-1)", p -> p.write(TEXT, 0, -1));
        ops.put("print(null char[])", p -> p.print((char[]) null));
        ops.put("println(null char[])", p -> p.println((char[]) null));
        ops.put("append(cs,-1,0)", p -> p.append("ab", -1, 0));
        for (var e : ops.entrySet()) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            attempt("recording " + e.getKey(), p, e.getValue());
            System.out.println("  error " + p.checkError());
            log.setLength(0);
            StringWriter sw = new StringWriter();
            PrintWriter q = new PrintWriter(sw, true);
            attempt("StringWriter " + e.getKey(), q, e.getValue());
            System.out.println("  error " + q.checkError() + " got " + quote(sw.toString()));
            waits("  " + e.getKey(), e.getValue(), false);
            waits("  " + e.getKey(), e.getValue(), true);
        }
        for (var e : NINE.entrySet()) {
            waits(e.getKey(), e.getValue(), false);
            waits(e.getKey(), e.getValue(), true);
        }
        log.setLength(0);
    }

    static void waits(String label, Op op, boolean closed) throws InterruptedException {
        StringWriter lock = new StringWriter();
        PrintWriter r = new PrintWriter(lock);
        if (closed) {
            r.close();
        }
        Thread t = new Thread(() -> {
            try {
                op.run(r);
            } catch (Throwable x) {
                // Only whether it waits matters.
            }
        });
        boolean waits;
        synchronized (lock) {
            t.start();
            t.join(300);
            waits = t.isAlive();
        }
        t.join();
        System.out.println(label + (closed ? " closed " : " open ") + (waits ? "waits for the lock" : "does not wait"));
    }

    static void fields() {
        System.out.println("## fields");
        List<Map.Entry<String, Op>> ops = new ArrayList<>(NINE.entrySet());
        ops.add(Map.entry("println(int)", MORE.get("println(int)")));
        ops.add(Map.entry("format", MORE.get("format")));
        for (var e : ops) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            p.lockField(spare);
            attempt("lock replaced " + e.getKey(), p, e.getValue());
        }
        for (var e : ops) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            W other = new W("other");
            p.outField(other);
            attempt("out replaced " + e.getKey(), p, e.getValue());
        }
        for (var e : ops) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            p.outField(null);
            attempt("out null " + e.getKey(), p, e.getValue());
        }
        for (String inside : new String[] {"write", "flush"}) {
            W w = fresh();
            Sub p = new Sub(w, true);
            printer = p;
            W other = new W("other");
            w.hook.put(inside, () -> p.outField(other));
            attempt("println, out replaced inside " + inside, p, x -> x.println());
        }
    }

    static void reentry() {
        System.out.println("## reentry");
        Map<String, Op> inner = new LinkedHashMap<>(NINE);
        for (String[] outer : new String[][] {
                {"close()", "close"}, {"close()", "flush"}, {"println()", "write"}, {"println()", "flush"},
                {"flush()", "flush"}, {"write(int)", "write"}, {"checkError()", "flush"}}) {
            for (var e : inner.entrySet()) {
                W w = fresh();
                Sub p = new Sub(w, true);
                printer = p;
                w.hook.put(outer[1], () -> {
                    try {
                        e.getValue().run(p);
                    } catch (Throwable t) {
                        log.append(" threw ").append(t.getClass().getSimpleName());
                    }
                });
                attempt(e.getKey() + " inside " + outer[1] + " of " + outer[0], p, NINE.get(outer[0]));
                System.out.println("  closed " + (p.outField() == null));
            }
        }
    }

    static final class FailingOut extends OutputStream {
        boolean failing = true;
        @Override public void write(int b) throws IOException {
            if (failing) {
                throw new IOException("down");
            }
        }
    }

    static final class LoggedStream extends PrintStream {
        LoggedStream() {
            super(new FailingOut());
        }
        @Override public boolean checkError() {
            note("ps.checkError");
            return super.checkError();
        }
        @Override public void flush() {
            note("ps.flush");
            super.flush();
        }
        @Override protected void setError() {
            note("ps.setError");
            super.setError();
        }
        void set() {
            setError();
        }
    }

    static void chains() {
        System.out.println("## chains");
        W w = fresh();
        Sub in = new Sub(w, false);
        Sub p = new Sub(in, false);
        wrapped = in;
        printer = p;
        attempt("over PrintWriter, clean", p, NINE.get("checkError()"));
        w.fail.put("write", new IOException("io"));
        attempt("inner write fails", p, x -> x.write("a"));
        attempt("then outer checkError", p, NINE.get("checkError()"));
        in.clear();
        log.setLength(0);
        attempt("inner cleared, outer checkError", p, NINE.get("checkError()"));
        p.set();
        log.setLength(0);
        attempt("outer set, inner clean", p, NINE.get("checkError()"));
        in.set();
        log.setLength(0);
        attempt("both set", p, NINE.get("checkError()"));
        p.close();
        log.setLength(0);
        in.set();
        p.clear();
        log.setLength(0);
        attempt("outer closed, inner set", p, NINE.get("checkError()"));

        in = new Sub(fresh(), false);
        p = new Sub(in, false);
        wrapped = in;
        printer = p;
        in.close();
        log.setLength(0);
        attempt("inner closed, outer write", p, x -> x.write("a"));
        attempt("then outer checkError", p, NINE.get("checkError()"));

        in = new Sub(fresh(), false);
        p = new Sub(new BufferedWriter(in), false);
        printer = p;
        in.set();
        log.setLength(0);
        attempt("PrintWriter, BufferedWriter, failed PrintWriter", p, NINE.get("checkError()"));
        p = new Sub(new FilterWriter(in) {}, false);
        printer = p;
        attempt("PrintWriter, FilterWriter, failed PrintWriter", p, NINE.get("checkError()"));
        Sub middle = new Sub(in, false);
        p = new Sub(middle, false);
        printer = p;
        attempt("PrintWriter, PrintWriter, failed PrintWriter", p, NINE.get("checkError()"));

        LoggedStream ps = new LoggedStream();
        p = new Sub(new OutputStreamWriter(ps), false);
        printer = p;
        wrapped = null;
        ps.set();
        log.setLength(0);
        attempt("over OutputStreamWriter over failed PrintStream", p, NINE.get("checkError()"));
        ps = new LoggedStream();
        Sub q = new Sub(new OutputStreamWriter(ps), false);
        printer = q;
        q.write("a");
        log.setLength(0);
        attempt("same, fails at flush", q, NINE.get("checkError()"));
        for (boolean before : new boolean[] {true, false}) {
            LoggedStream s = new LoggedStream();
            if (before) {
                s.set();
            }
            PrintWriter d = new PrintWriter(s);
            if (!before) {
                s.set();
            }
            printer = d;
            log.setLength(0);
            attempt("PrintWriter(PrintStream) failed " + (before ? "before" : "after"), d, NINE.get("checkError()"));
            d.close();
            log.setLength(0);
            attempt("  closed", d, NINE.get("checkError()"));
        }
        LoggedStream s = new LoggedStream();
        PrintWriter d = new PrintWriter(s, true);
        printer = d;
        attempt("PrintWriter(PrintStream) println", d, x -> x.println("a"));
        attempt("  checkError", d, NINE.get("checkError()"));
        FailingOut down = new FailingOut();
        d = new PrintWriter(down);
        printer = d;
        d.print("a");
        attempt("PrintWriter(failing OutputStream)", d, NINE.get("checkError()"));
        down.failing = false;
        attempt("  stream mended", d, NINE.get("checkError()"));
    }

    static void separator() {
        System.out.println("## separator");
        System.setProperty("line.separator", "XX");
        W w = fresh();
        PrintWriter p = new PrintWriter(w);
        printer = p;
        attempt("after setProperty, new writer println()", p, x -> x.println());
        System.out.println("  System.lineSeparator " + quote(System.lineSeparator()));
    }

    public static void main(String[] args) throws Exception {
        reach();
        failures();
        closed();
        arguments();
        fields();
        reentry();
        chains();
        separator();
    }
}
