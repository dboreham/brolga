import java.io.*;

/**
 * What {@code PrintWriter.println(Object)} calls, under which monitor, and what it prints. A probe
 * for the JVM: {@code java tests/probes/PrintWriterPrintlnObject.java}.
 *
 * <p>A logged call ends in {@code H} if the thread holds the writer's {@code lock} and {@code -} if
 * not.
 */
public class PrintWriterPrintlnObject {
    static final StringBuilder log = new StringBuilder();
    static final Object spare = new Object();
    static Object monitor;

    static void note(String s) {
        log.append(' ').append(s).append('/').append(Thread.holdsLock(monitor) ? 'H' : '-');
    }

    static String quote(String s) {
        return s == null ? "null" : '"' + s.replace("\r", "\\r").replace("\n", "\\n") + '"';
    }

    static class Sink extends Writer {
        final StringBuilder text = new StringBuilder();
        Runnable onWrite = () -> {};
        IOException fail;

        @Override public void write(char[] b, int o, int l) throws IOException {
            write(new String(b, o, l));
        }
        @Override public void write(int c) throws IOException {
            write(String.valueOf((char) c));
        }
        @Override public void write(String s) throws IOException {
            note("out.write(" + quote(s) + ")");
            onWrite.run();
            if (fail != null) {
                throw fail;
            }
            text.append(s);
        }
        @Override public void write(String s, int o, int l) throws IOException {
            note("out.write(" + quote(s) + "," + o + "," + l + ")");
            onWrite.run();
            if (fail != null) {
                throw fail;
            }
            text.append(s, o, o + l);
        }
        @Override public void flush() { note("out.flush"); }
        @Override public void close() { note("out.close"); }
    }

    static class Sub extends PrintWriter {
        Sub(Writer w, boolean auto) { super(w, auto); }

        Object lockField() { return lock; }
        void lockField(Object o) { lock = o; }

        @Override public void print(String s) { note("print(String " + quote(s) + ")"); super.print(s); }
        @Override public void print(Object o) { note("print(Object)"); super.print(o); }
        @Override public void write(int c) { note("write(int)"); super.write(c); }
        @Override public void write(char[] b) { note("write(char[])"); super.write(b); }
        @Override public void write(char[] b, int o, int l) { note("write(char[],int,int)"); super.write(b, o, l); }
        @Override public void write(String s) { note("write(String " + quote(s) + ")"); super.write(s); }
        @Override public void write(String s, int o, int l) { note("write(String,int,int)"); super.write(s, o, l); }
        @Override public void println() { note("println()"); super.println(); }
        @Override public void println(String s) { note("println(String " + quote(s) + ")"); super.println(s); }
        @Override public void println(char[] s) { note("println(char[])"); super.println(s); }
        @Override public void flush() { note("flush"); super.flush(); }
        @Override public void close() { note("close"); super.close(); }
        @Override protected void setError() { note("setError"); super.setError(); }
        @Override public boolean checkError() { note("checkError"); return super.checkError(); }
    }

    static Object says(String name, String result) {
        return new Object() {
            @Override public String toString() {
                note(name + ".toString");
                return result;
            }
        };
    }

    static Object throwing(Throwable t) {
        return new Object() {
            @Override public String toString() {
                note("throwing.toString");
                if (t instanceof Error e) {
                    throw e;
                }
                throw (RuntimeException) t;
            }
        };
    }

    static PrintWriter make(Sink sink, boolean sub, boolean auto) {
        PrintWriter p = sub ? new Sub(sink, auto) : new PrintWriter(sink, auto);
        // PrintWriter(Writer) locks on the writer it was given; a Sub confirms it below.
        monitor = sink;
        return p;
    }

    static void attempt(String label, Sink sink, PrintWriter p, Object x) {
        try {
            p.println(x);
        } catch (Throwable t) {
            log.append(" threw ").append(t.getClass().getSimpleName()).append('(').append(t.getMessage()).append(')');
        }
        log.append(" | text ").append(quote(sink.text.toString()));
        log.append(" free ").append(!Thread.holdsLock(monitor));
        System.out.println(label + ":" + log);
        log.setLength(0);
        System.out.println("  error " + p.checkError());
        log.setLength(0);
        sink.text.setLength(0);
    }

    static void calls() {
        System.out.println("## calls");
        Sink first = new Sink();
        System.out.println("lock is out: " + (new Sub(first, false).lockField() == first));
        for (boolean sub : new boolean[] {false, true}) {
            for (boolean auto : new boolean[] {false, true}) {
                String kind = (sub ? "sub" : "plain") + (auto ? " auto " : " ");
                for (boolean closed : new boolean[] {false, true}) {
                    Object[][] cases = {
                        {"object", says("a", "a")},
                        {"null", null},
                        {"toString null", says("n", null)},
                        {"empty", says("e", "")},
                        {"String", "str"},
                        {"char[] as Object", "cs".toCharArray().getClass().getSimpleName()},
                        {"RuntimeException", throwing(new IllegalStateException("boom"))},
                        {"Error", throwing(new AssertionError("err"))},
                    };
                    for (Object[] c : cases) {
                        Sink sink = new Sink();
                        PrintWriter p = make(sink, sub, auto);
                        if (closed) {
                            p.close();
                            log.setLength(0);
                        }
                        attempt(kind + (closed ? "closed " : "") + c[0], sink, p, c[1]);
                    }
                }
                Sink sink = new Sink();
                sink.fail = new IOException("down");
                attempt(kind + "out fails", sink, make(sink, sub, auto), says("a", "a"));
                Sink interrupted = new Sink();
                interrupted.fail = new InterruptedIOException("iio");
                attempt(kind + "out interrupted", interrupted, make(interrupted, sub, auto), says("a", "a"));
                System.out.println("  interrupted " + Thread.interrupted());
            }
        }
    }

    static void replacedLock() {
        System.out.println("## replaced lock");
        Sink sink = new Sink();
        Sub p = new Sub(sink, true);
        p.lockField(spare);
        monitor = spare;
        attempt("replaced before", sink, p, says("a", "a"));
        Sub q = new Sub(sink, true);
        attempt("replaced inside toString", sink, q, new Object() {
            @Override public String toString() {
                q.lockField(spare);
                return "moved";
            }
        });
    }

    static void reentry() {
        System.out.println("## reentry");
        for (boolean sub : new boolean[] {false, true}) {
            for (boolean auto : new boolean[] {false, true}) {
                String kind = (sub ? "sub" : "plain") + (auto ? " auto " : " ");
                Sink sink = new Sink();
                PrintWriter p = make(sink, sub, auto);
                attempt(kind + "toString prints", sink, p, new Object() {
                    @Override public String toString() {
                        note("outer.toString{");
                        p.println(says("inner", "in"));
                        note("}");
                        return "out";
                    }
                });
                Sink closing = new Sink();
                PrintWriter q = make(closing, sub, auto);
                attempt(kind + "toString closes", closing, q, new Object() {
                    @Override public String toString() {
                        note("closer.toString{");
                        q.close();
                        note("}");
                        return "late";
                    }
                });
            }
        }
    }

    static void otherThread() throws InterruptedException {
        System.out.println("## another thread while toString runs");
        for (boolean sub : new boolean[] {false, true}) {
            Sink sink = new Sink();
            PrintWriter p = make(sink, sub, false);
            boolean[] finished = {false};
            p.println(new Object() {
                @Override public String toString() {
                    Thread t = new Thread(() -> p.println("other"));
                    t.start();
                    try {
                        t.join(5000);
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    finished[0] = !t.isAlive();
                    return "mine";
                }
            });
            System.out.println((sub ? "sub" : "plain") + " other finished " + finished[0] + " text "
                    + quote(sink.text.toString()));
            log.setLength(0);

            // Another thread holds the lock: does toString still run?
            Sink held = new Sink();
            PrintWriter q = make(held, sub, false);
            var ran = new java.util.concurrent.CountDownLatch(1);
            Thread t = new Thread(() -> q.println(new Object() {
                @Override public String toString() {
                    ran.countDown();
                    return "x";
                }
            }));
            boolean did;
            synchronized (held) {
                t.start();
                did = ran.await(5, java.util.concurrent.TimeUnit.SECONDS);
            }
            t.join();
            System.out.println((sub ? "sub" : "plain") + " toString ran while the lock was taken " + did);
            log.setLength(0);
        }
    }

    /** A thread that asks for the monitor, started and seen to be blocked before this returns. */
    static Thread contender(Object o, boolean[] entered) {
        Thread t = new Thread(() -> {
            synchronized (o) {
                entered[0] = true;
            }
        });
        t.start();
        while (t.getState() != Thread.State.BLOCKED) {
            Thread.onSpinWait();
        }
        return t;
    }

    /**
     * Whether a thread that waits for the lock during the text gets it before the line end. The
     * control releases the lock between the two, to show that the probe can see that.
     */
    static void gap() throws InterruptedException {
        System.out.println("## gap");
        int trials = 20000;
        for (String kind : new String[] {"plain", "sub", "control"}) {
            int got = 0;
            for (int i = 0; i < trials; i++) {
                Object o = new Object();
                boolean[] entered = {false};
                boolean[] seen = {false};
                Thread[] t = {null};
                Writer w = new Writer() {
                    @Override public void write(char[] b, int off, int len) {
                        if (t[0] == null) {
                            t[0] = contender(o, entered);
                        } else {
                            seen[0] |= entered[0];
                        }
                    }
                    @Override public void flush() {}
                    @Override public void close() {}
                };
                class Own extends PrintWriter {
                    Own() {
                        super(w);
                        lock = o;
                    }
                    void apart() {
                        synchronized (lock) {
                            print("a");
                        }
                        synchronized (lock) {
                            println();
                        }
                    }
                }
                if (kind.equals("plain")) {
                    // lock is the writer given, so the contender asks for that.
                    Object[] given = {null};
                    Writer v = new Writer() {
                        @Override public void write(char[] b, int off, int len) {
                            if (t[0] == null) {
                                t[0] = contender(given[0], entered);
                            } else {
                                seen[0] |= entered[0];
                            }
                        }
                        @Override public void flush() {}
                        @Override public void close() {}
                    };
                    given[0] = v;
                    new PrintWriter(v).println((Object) "a");
                } else if (kind.equals("sub")) {
                    new Own().println((Object) "a");
                } else {
                    new Own().apart();
                }
                t[0].join();
                if (seen[0]) {
                    got++;
                }
            }
            System.out.println(kind + ": got in between " + got + " of " + trials);
        }
    }

    public static void main(String[] args) throws Exception {
        calls();
        replacedLock();
        reentry();
        otherThread();
        gap();
    }
}
