import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/**
 * What a {@code PrintWriter} asks of the writer it wraps and of its own overridable methods, under
 * which monitor, and what {@code checkError} says after failures and after {@code close}. Each
 * logged call ends in one letter per monitor, {@code H} held or {@code -} free: the writer the
 * {@code PrintWriter} was made over, the {@code PrintWriter} itself, and a spare object a subclass
 * may put in {@code lock}.
 */
public class PrintWriterCalls {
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

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable t) throws T {
        throw (T) t;
    }

    /** Records each call, then runs what is hooked to it and throws what it was told to. */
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
                PrintWriterCalls.<RuntimeException>sneak(t);
            }
        }

        String same(Object o) {
            return expect == null ? "" : o == expect ? " same" : " copy";
        }

        @Override public void write(int c) { on("write", "int " + c); }
        @Override public void write(char[] b) { on("write", "char[]" + same(b)); }
        @Override public void write(char[] b, int o, int l) {
            on("write", "char[]," + o + "," + l + (b == null ? " null" : same(b)));
        }
        @Override public void write(String s) { on("write", "String " + quote(s)); }
        @Override public void write(String s, int o, int l) {
            on("write", "String," + o + "," + l + " " + quote(s) + same(s));
        }
        @Override public void flush() { on("flush", ""); }
        @Override public void close() { on("close", ""); }
    }

    static String quote(String s) {
        return s == null ? "null" : '"' + s.replace("\n", "\\n") + '"';
    }

    static class Sub extends PrintWriter {
        Sub(Writer w, boolean auto) {
            super(w, auto);
        }

        Sub(OutputStream o) {
            super(o);
        }

        @Override public void write(int c) { note("this.write(int)"); super.write(c); }
        @Override public void write(char[] b, int o, int l) { note("this.write(char[],int,int)"); super.write(b, o, l); }
        @Override public void write(String s) { note("this.write(String)"); super.write(s); }
        @Override public void write(String s, int o, int l) { note("this.write(String,int,int)"); super.write(s, o, l); }
        @Override public void flush() { note("this.flush"); super.flush(); }
        @Override public void close() { note("this.close"); super.close(); }
        @Override public boolean checkError() { note("this.checkError"); return super.checkError(); }
        @Override protected void setError() { note("this.setError"); super.setError(); }
        @Override public void println() { note("this.println"); super.println(); }

        Writer outField() { return out; }
        void outField(Writer w) { out = w; }
        void lockField(Object o) { lock = o; }
        void clear() { clearError(); }
        void set() { setError(); }
    }

    /** Answers {@code checkError} with a constant. */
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
        Stream() {
            super(new ByteArrayOutputStream());
        }

        void set() { setError(); }
        @Override public boolean checkError() { note("ps.checkError"); return super.checkError(); }
        @Override public void flush() { note("ps.flush"); super.flush(); }
    }

    interface Op {
        void run(PrintWriter p) throws Exception;
    }

    static final char[] CHARS = {'a', 'b', 'c', 'd'};
    static final String TEXT = "hello";

    static final Map<String, Op> OPS = new LinkedHashMap<>();

    static {
        OPS.put("write(int)", p -> p.write(0x12345));
        OPS.put("write(char[],1,2)", p -> p.write(CHARS, 1, 2));
        OPS.put("write(String,1,3)", p -> p.write(TEXT, 1, 3));
        OPS.put("println()", p -> p.println());
        OPS.put("flush()", p -> p.flush());
        OPS.put("checkError()", p -> log.append(" =").append(p.checkError()));
        OPS.put("close()", p -> p.close());
    }

    static void show(String label) {
        System.out.println(label + ":" + log);
        log.setLength(0);
    }

    static void attempt(String label, PrintWriter p, Op op) {
        try {
            op.run(p);
        } catch (Throwable t) {
            log.append(" threw ").append(t.getClass().getSimpleName());
        }
        show(label);
    }

    static W fresh() {
        W w = new W("w");
        wrapped = w;
        return w;
    }

    static Sub sub(W w, boolean auto) {
        Sub p = new Sub(w, auto);
        printer = p;
        return p;
    }

    /** What reaches the wrapped writer and the subclass's methods. */
    static void reach() {
        for (boolean auto : new boolean[] {false, true}) {
            for (var e : OPS.entrySet()) {
                W w = fresh();
                Sub p = sub(w, auto);
                w.expect = e.getKey().startsWith("write(char") ? CHARS : TEXT;
                attempt((auto ? "auto " : "") + e.getKey(), p, e.getValue());
            }
        }
        System.setProperty("line.separator", "XX");
        attempt("after setting line.separator", sub(fresh(), false), PrintWriter::println);
    }

    static void failures() {
        String[][] cases = {
            {"write(int)", "write"}, {"write(char[],1,2)", "write"}, {"write(String,1,3)", "write"},
            {"println()", "write"}, {"println()", "flush"}, {"println()", "write,flush"}, {"flush()", "flush"},
            {"checkError()", "flush"}, {"close()", "close"},
        };
        for (String[] c : cases) {
            for (Throwable kind : new Throwable[] {new IOException(), new InterruptedIOException(),
                    new RuntimeException(), new Error()}) {
                W w = fresh();
                Sub p = sub(w, true);
                for (String m : c[1].split(",")) {
                    w.fail.put(m, kind);
                }
                attempt(c[0] + " " + c[1] + " throws " + kind.getClass().getSimpleName(), p, OPS.get(c[0]));
                System.out.println("  interrupted " + Thread.interrupted() + " closed " + (p.outField() == null)
                        + " monitors " + held());
                w.fail.clear();
                attempt("  then checkError", p, OPS.get("checkError()"));
                attempt("  then close", p, PrintWriter::close);
            }
        }
        for (String name : new String[] {"write(int)", "println()", "flush()"}) {
            W w = fresh();
            Sub p = sub(w, true);
            w.fail.put("write", new IOException());
            w.fail.put("flush", new IOException());
            Thread.currentThread().interrupt();
            attempt("already interrupted " + name, p, OPS.get(name));
            System.out.println("  interrupted " + Thread.interrupted());
        }
    }

    static void closed() {
        Map<String, Op> ops = new LinkedHashMap<>(OPS);
        ops.put("write(null char[],0,0)", p -> p.write((char[]) null, 0, 0));
        ops.put("write(null String,0,0)", p -> p.write((String) null, 0, 0));
        ops.put("write(char[],-1,9)", p -> p.write(CHARS, -1, 9));
        for (var e : ops.entrySet()) {
            W w = fresh();
            Sub p = sub(w, true);
            p.close();
            log.setLength(0);
            attempt("closed " + e.getKey(), p, e.getValue());
            System.out.println("  out " + p.outField() + " error " + p.checkError());
            log.setLength(0);
        }
        for (var e : OPS.entrySet()) {
            W w = fresh();
            Sub p = sub(w, true);
            w.hook.put("close", () -> attempt("  inside out.close()", p, e.getValue()));
            attempt("close() with " + e.getKey() + " inside", p, PrintWriter::close);
        }
    }

    /** Arguments that no check of PrintWriter's own stops. */
    static void arguments() {
        Map<String, Op> ops = new LinkedHashMap<>();
        ops.put("write(null char[],0,0)", p -> p.write((char[]) null, 0, 0));
        ops.put("write(null String,0,0)", p -> p.write((String) null, 0, 0));
        ops.put("write(char[],-1,9)", p -> p.write(CHARS, -1, 9));
        ops.put("write(String,3,9)", p -> p.write(TEXT, 3, 9));
        for (var e : ops.entrySet()) {
            Sub p = sub(fresh(), false);
            attempt("recording " + e.getKey(), p, e.getValue());
        }
        for (String name : new String[] {"write(char[],-1,9)", "write(String,3,9)"}) {
            StringWriter text = new StringWriter();
            PrintWriter p = new PrintWriter(text);
            attempt("StringWriter " + name, p, ops.get(name));
            System.out.println("  error " + p.checkError() + " got " + quote(text.toString()));
        }
    }

    static void fields() {
        for (var e : OPS.entrySet()) {
            Sub p = sub(fresh(), true);
            p.lockField(spare);
            attempt("lock replaced " + e.getKey(), p, e.getValue());
        }
        for (var e : OPS.entrySet()) {
            Sub p = sub(fresh(), true);
            p.outField(new W("other"));
            attempt("out replaced " + e.getKey(), p, e.getValue());
        }
        W w = fresh();
        Sub p = sub(w, true);
        w.hook.put("write", () -> p.outField(new W("other")));
        attempt("println() with out replaced inside write", p, PrintWriter::println);
        W second = fresh();
        Sub q = sub(second, true);
        second.hook.put("write", () -> q.lockField(spare));
        attempt("println() with lock replaced inside write", q, PrintWriter::println);
        W third = fresh();
        Sub r = sub(third, true);
        third.hook.put("write", r::close);
        attempt("println() with close() inside write", r, PrintWriter::println);
    }

    static void report(String label, PrintWriter p) {
        log.setLength(0);
        boolean answer = p.checkError();
        show(label + " " + answer);
    }

    static void chains() {
        wrapped = null;
        printer = null;
        for (boolean answer : new boolean[] {false, true}) {
            for (boolean own : new boolean[] {false, true}) {
                Sub p = new Sub(new Says(answer), false);
                if (own) {
                    p.set();
                }
                String label = "over a PrintWriter saying " + answer + ", own " + own;
                report(label, p);
                p.close();
                report(label + ", closed", p);
            }
        }
        Sub flushed = new Sub(new StringWriter(), false);
        W w = new W("w");
        flushed.outField(w);
        w.hook.put("flush", () -> flushed.outField(new Says(true)));
        report("out replaced inside the flush of checkError", flushed);

        PrintWriter inner = new PrintWriter(new StringWriter());
        inner.close();
        inner.write(1);
        report("over a failed PrintWriter", new Sub(inner, false));
        report("through a BufferedWriter", new Sub(new BufferedWriter(inner), false));
        report("through a FilterWriter", new Sub(new FilterWriter(inner) {}, false));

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
                String label = "over a PrintStream " + failed + ", own " + own;
                report(label, p);
                p.close();
                report(label + ", closed", p);
                p.clear();
                report(label + ", cleared", p);
            }
        }
        Stream s = new Stream();
        s.set();
        report("(OutputStream,boolean)", new PrintWriter(s, true));
        report("(OutputStream,boolean,Charset)", new PrintWriter(s, false, StandardCharsets.UTF_8));
        report("over an OutputStreamWriter over it", new PrintWriter(new OutputStreamWriter(s)));
        Sub p = new Sub(s);
        p.outField(new Says(false));
        report("over a PrintStream, out replaced by a PrintWriter", p);
        p.outField(new StringWriter());
        report("over a PrintStream, out replaced by a StringWriter", p);
    }

    /** Whether {@code op} waits while another thread holds the wrapped writer. */
    static void waits(String label, Op op, boolean closed) throws InterruptedException {
        StringWriter lock = new StringWriter();
        PrintWriter p = new PrintWriter(lock);
        if (closed) {
            p.close();
        }
        boolean[] done = {false};
        Thread other = Thread.ofVirtual().unstarted(() -> {
            try {
                op.run(p);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            done[0] = true;
        });
        boolean waited;
        synchronized (lock) {
            other.start();
            for (int i = 0; i < 200; i++) {
                Thread.yield();
            }
            waited = !done[0];
        }
        other.join();
        System.out.println(label + (closed ? " closed" : " open") + " waits " + waited);
    }

    /** Also records the calls that could carry an object's line. */
    static final class Lines extends Sub {
        boolean refuse;

        Lines(Writer w, boolean auto) {
            super(w, auto);
        }

        @Override public void print(String s) {
            note("this.print(String " + quote(s) + ")");
            if (refuse) {
                throw new IllegalStateException();
            }
            super.print(s);
        }

        @Override public void print(Object o) { note("this.print(Object)"); super.print(o); }
        @Override public void println(String s) { note("this.println(String)"); super.println(s); }
    }

    /** An object whose {@code toString} records itself, then runs {@code body}. */
    static Object object(Supplier<String> body) {
        return new Object() {
            @Override public String toString() {
                note("toString");
                return body.get();
            }
        };
    }

    static PrintWriter lines(W w, boolean subclass, boolean auto) {
        PrintWriter p = subclass ? new Lines(w, auto) : new PrintWriter(w, auto);
        printer = p;
        return p;
    }

    static void printlnObject() {
        Map<String, Object> objects = new LinkedHashMap<>();
        objects.put("object", object(() -> "o"));
        objects.put("null", null);
        objects.put("toString null", object(() -> null));
        objects.put("String", "s");
        objects.put("toString throws", object(() -> {
            throw new IllegalStateException();
        }));
        objects.put("toString errs", object(() -> {
            throw new AssertionError();
        }));
        for (boolean subclass : new boolean[] {false, true}) {
            for (boolean auto : new boolean[] {false, true}) {
                String kind = (subclass ? "sub " : "") + (auto ? "auto " : "") + "println(Object) ";
                for (boolean closed : new boolean[] {false, true}) {
                    for (var e : objects.entrySet()) {
                        PrintWriter p = lines(fresh(), subclass, auto);
                        if (closed) {
                            p.close();
                            log.setLength(0);
                        }
                        attempt(kind + (closed ? "closed " : "") + e.getKey(), p, q -> q.println(e.getValue()));
                        System.out.println("  monitors " + held() + " error " + p.checkError());
                        log.setLength(0);
                    }
                }
                for (IOException failure : new IOException[] {new IOException(), new InterruptedIOException()}) {
                    W w = fresh();
                    w.fail.put("write", failure);
                    PrintWriter p = lines(w, subclass, auto);
                    attempt(kind + failure.getClass().getSimpleName(), p, q -> q.println(object(() -> "o")));
                    System.out.println("  interrupted " + Thread.interrupted() + " error " + p.checkError());
                    log.setLength(0);
                }
                PrintWriter p = lines(fresh(), subclass, auto);
                attempt(kind + "toString prints", p, q -> q.println(object(() -> {
                    q.println(object(() -> "inner"));
                    return "outer";
                })));
                PrintWriter c = lines(fresh(), subclass, auto);
                attempt(kind + "toString closes", c, q -> q.println(object(() -> {
                    q.close();
                    return "late";
                })));
                System.out.println("  error " + c.checkError());
                log.setLength(0);
            }
        }
        Lines moved = (Lines) lines(fresh(), true, true);
        attempt("println(Object) with lock replaced inside toString", moved, q -> q.println(object(() -> {
            moved.lockField(spare);
            return "o";
        })));
        Lines refusing = (Lines) lines(fresh(), true, true);
        refusing.refuse = true;
        attempt("println(Object) with print(String) throwing", refusing, q -> q.println(object(() -> "o")));
        System.out.println("  monitors " + held());
    }

    /** What another thread can do while {@code println(Object)} runs. */
    static void printlnObjectThreads() throws InterruptedException {
        StringWriter text = new StringWriter();
        PrintWriter p = new PrintWriter(text);
        p.println(new Object() {
            @Override public String toString() {
                Thread other = Thread.ofVirtual().start(() -> p.println("other"));
                try {
                    other.join();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return "mine";
            }
        });
        System.out.println("printed during toString: " + quote(text.toString()));

        boolean[] ran = {false};
        Thread printing = Thread.ofVirtual().unstarted(() -> p.println(new Object() {
            @Override public String toString() {
                ran[0] = true;
                return "o";
            }
        }));
        synchronized (text) {
            printing.start();
            for (int i = 0; i < 200; i++) {
                Thread.yield();
            }
            System.out.println("toString ran while the lock was taken " + ran[0]);
        }
        printing.join();

        boolean[] entered = {false};
        Thread[] contender = {null};
        PrintWriter gap = new PrintWriter(new StringWriter()) {
            @Override public void print(String s) {
                Object monitor = lock;
                contender[0] = Thread.ofVirtual().start(() -> {
                    synchronized (monitor) {
                        entered[0] = true;
                    }
                });
                for (int i = 0; i < 200; i++) {
                    Thread.yield();
                }
                super.print(s);
            }

            @Override public void println() {
                System.out.println("another thread got the lock before the line end " + entered[0]);
                super.println();
            }
        };
        gap.println((Object) "o");
        contender[0].join();
    }

    public static void main(String[] args) throws Exception {
        reach();
        failures();
        closed();
        arguments();
        fields();
        chains();
        wrapped = null;
        printer = null;
        log.setLength(0);
        printlnObject();
        wrapped = null;
        printer = null;
        Thread all = Thread.ofVirtual().start(() -> {
            try {
                printlnObjectThreads();
                for (var e : OPS.entrySet()) {
                    log.setLength(0);
                    waits(e.getKey(), e.getValue(), false);
                    waits(e.getKey(), e.getValue(), true);
                }
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        all.join();
    }
}
