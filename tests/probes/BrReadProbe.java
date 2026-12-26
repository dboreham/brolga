import java.io.*;
import java.util.*;

/**
 * What BufferedReader.read(char[],int,int) does with its source: each line prints the result and
 * the calls the source saw. A script of the source's answers is written as a list: a string is one
 * chunk, "" answers 0, EOF answers -1 once and BOOM throws.
 */
public class BrReadProbe {
    static final StringBuilder calls = new StringBuilder();
    static final String EOF = "<eof>";
    static final String BOOM = "<boom>";

    static class Src extends Reader {
        final ArrayDeque<String> script = new ArrayDeque<>();
        final ArrayDeque<String> ready = new ArrayDeque<>();
        Src(String... chunks) { script.addAll(Arrays.asList(chunks)); }

        @Override public int read(char[] b, int off, int len) throws IOException {
            calls.append("R(" + off + "," + len + "/" + b.length + ")");
            String c = script.poll();
            if (c == null || c == EOF) { calls.append("=-1 "); return -1; }
            if (c == BOOM) { calls.append("!! "); throw new IOException("boom read"); }
            int n = Math.min(len, c.length());
            c.getChars(0, n, b, off);
            if (n < c.length()) script.addFirst(c.substring(n));
            calls.append("=" + n + " ");
            return n;
        }

        /** Answers from the ready list, then true. */
        @Override public boolean ready() throws IOException {
            String r = ready.poll();
            if (r == BOOM) { calls.append("ready!! "); throw new IOException("boom ready"); }
            boolean yes = r == null || r.equals("y");
            calls.append(yes ? "ready " : "unready ");
            return yes;
        }

        @Override public void close() {}
    }

    interface Act { Object run() throws Exception; }

    static void p(String label, Act a) {
        String r;
        try {
            r = "-> " + show(String.valueOf(a.run()));
        } catch (Throwable t) {
            r = "!! " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        System.out.println("  " + label + " " + r + "   [" + calls + "]");
        calls.setLength(0);
    }

    static String show(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n").replace("\0", "\\0");
    }

    static final char[] c = new char[40];

    static String rd(Reader r, int off, int len) throws IOException {
        Arrays.fill(c, '.');
        int n = r.read(c, off, len);
        return n + (n > 0 && off + n <= c.length ? " '" + new String(c, off, n) + "'" : "");
    }

    static void head(String name) {
        System.out.println("== " + name);
        calls.setLength(0);
    }

    /** A reader that has just returned a line ended by the last char of its first chunk, a '\r'. */
    static BufferedReader afterCr(Src src, int size) throws IOException {
        BufferedReader r = new BufferedReader(src, size);
        r.readLine();
        calls.setLength(0);
        return r;
    }

    public static void main(String[] args) throws Exception {
        head("order of checks");
        BufferedReader z = new BufferedReader(new Src("abc"), 4);
        p("open null", () -> z.read(null, -1, -1));
        p("open len<0", () -> rd(z, 0, -1));
        p("open off=len(array), 0", () -> rd(z, 40, 0));
        p("open off past, 0", () -> rd(z, 41, 0));
        p("open overflow", () -> rd(z, 1, Integer.MAX_VALUE));
        z.close();
        p("closed null", () -> z.read(null, 0, 0));
        p("closed bad", () -> rd(z, -1, -1));
        p("closed 0", () -> rd(z, 0, 0));

        for (int len : new int[] {3, 9}) {
            head("end after chars, len " + len);
            BufferedReader r = new BufferedReader(new Src("ab", EOF, "cd"), 4);
            p("read", () -> rd(r, 0, len));
            p("read", () -> rd(r, 0, len));
            p("read", () -> rd(r, 0, len));
        }

        head("0 first, direct");
        BufferedReader d0 = new BufferedReader(new Src("", "", "abcdefgh"), 4);
        p("read(6)", () -> rd(d0, 0, 6));
        p("read(6)", () -> rd(d0, 0, 6));
        p("read(6)", () -> rd(d0, 0, 6));
        head("0 first, buffered");
        BufferedReader b0 = new BufferedReader(new Src("", "", "abcdefgh"), 4);
        p("read(2)", () -> rd(b0, 0, 2));
        head("0 after chars, direct");
        BufferedReader d1 = new BufferedReader(new Src("ab", "", "cd"), 4);
        p("read(9)", () -> rd(d1, 0, 9));
        p("read(9)", () -> rd(d1, 0, 9));
        head("0 after chars, buffered");
        BufferedReader b1 = new BufferedReader(new Src("ab", "", "", "cd"), 4);
        p("read(3)", () -> rd(b1, 0, 3));
        p("read(3)", () -> rd(b1, 0, 3));
        head("0 after buffer chars, then len below size");
        BufferedReader b2 = new BufferedReader(new Src("abcd", "", "", "efgh"), 4);
        p("read(1)", () -> rd(b2, 0, 1));
        p("read(5)", () -> rd(b2, 0, 5));

        for (int len : new int[] {3, 9}) {
            head("source throws after chars, len " + len);
            BufferedReader r = new BufferedReader(new Src("ab", BOOM, "cd"), 4);
            p("read", () -> rd(r, 0, len));
            System.out.println("  array " + new String(c, 0, 4));
            p("read", () -> rd(r, 0, len));
            head("ready() throws after chars, len " + len);
            Src s = new Src("ab", "cd");
            s.ready.add(BOOM);
            BufferedReader q = new BufferedReader(s, 4);
            p("read", () -> rd(q, 0, len));
            System.out.println("  array " + new String(c, 0, 4));
            p("read", () -> rd(q, 0, len));
            head("source throws first, len " + len);
            BufferedReader t = new BufferedReader(new Src(BOOM, "cd"), 4);
            p("read", () -> rd(t, 0, len));
            p("read", () -> rd(t, 0, len));
        }
        head("unchecked from the source after chars");
        BufferedReader u = new BufferedReader(new Src("ab") {
            int n;
            @Override public int read(char[] b, int off, int len) throws IOException {
                if (n++ > 0) throw new IllegalStateException("unchecked");
                return super.read(b, off, len);
            }
        }, 4);
        p("read(9)", () -> rd(u, 0, 9));
        head("throw with a mark set");
        BufferedReader m = new BufferedReader(new Src("abcd", BOOM, "efgh"), 4);
        p("read", () -> m.read());
        p("mark(10)", () -> { m.mark(10); return "ok"; });
        p("read(9)", () -> rd(m, 0, 9));
        p("reset", () -> { m.reset(); return "ok"; });
        p("read(9)", () -> rd(m, 0, 9));

        for (int len : new int[] {1, 9}) {
            head("pending CR, LF alone then more, len " + len);
            BufferedReader r = afterCr(new Src("ab\r", "\n", "cdefghij"), 4);
            p("read", () -> rd(r, 0, len));
            p("read", () -> rd(r, 0, len));
            head("pending CR, LF alone then end, len " + len);
            BufferedReader q = afterCr(new Src("ab\r", "\n", EOF, "cd"), 4);
            p("read", () -> rd(q, 0, len));
            p("read", () -> rd(q, 0, len));
            head("pending CR, LF alone, source not ready, len " + len);
            Src s = new Src("ab\r", "\n", "cdefghij");
            s.ready.add("n");
            s.ready.add("n");
            BufferedReader t = afterCr(s, 4);
            p("read", () -> rd(t, 0, len));
            head("pending CR, LF with others, len " + len);
            BufferedReader v = afterCr(new Src("ab\r", "\ncd", "ef"), 4);
            p("read", () -> rd(v, 0, len));
            head("pending CR, no LF, len " + len);
            BufferedReader w = afterCr(new Src("ab\r", "cd", "ef"), 4);
            p("read", () -> rd(w, 0, len));
            head("pending CR, end first, then LF, len " + len);
            BufferedReader e = afterCr(new Src("ab\r", EOF, "\ncd"), 4);
            p("read", () -> rd(e, 0, len));
            p("read", () -> rd(e, 0, len));
            head("pending CR, source throws, then LF, len " + len);
            BufferedReader x = afterCr(new Src("ab\r", BOOM, "\ncd"), 4);
            p("read", () -> rd(x, 0, len));
            p("read", () -> rd(x, 0, len));
            head("pending CR, 0 then LF, len " + len);
            BufferedReader y = afterCr(new Src("ab\r", "", "", "\ncd"), 4);
            p("read", () -> rd(y, 0, len));
            head("pending CR, LF alone, then 0, len " + len);
            BufferedReader y2 = afterCr(new Src("ab\r", "\n", "", "cd"), 4);
            p("read", () -> rd(y2, 0, len));
            p("read", () -> rd(y2, 0, len));
            head("pending CR, LF alone, then throw, len " + len);
            BufferedReader y3 = afterCr(new Src("ab\r", "\n", BOOM, "\ncd"), 4);
            p("read", () -> rd(y3, 0, len));
            p("read", () -> rd(y3, 0, len));
        }
        for (String between : new String[] {EOF, BOOM}) {
            for (String how : new String[] {"read()", "readLine", "skip(1)", "ready"}) {
                head("pending CR, " + between + " at " + how + ", then LF");
                BufferedReader r = afterCr(new Src("ab\r", between, "\ncd"), 4);
                Act act = switch (how) {
                    case "read()" -> () -> r.read();
                    case "readLine" -> () -> r.readLine();
                    case "skip(1)" -> () -> r.skip(1);
                    default -> () -> r.ready();
                };
                p(how, act);
                p("read(9)", () -> rd(r, 0, 9));
            }
        }
        head("pending CR, len 0 first");
        BufferedReader l0 = afterCr(new Src("ab\r", "\ncd"), 4);
        p("read(0)", () -> rd(l0, 0, 0));
        p("read(9)", () -> rd(l0, 0, 9));

        for (int limit : new int[] {0, 1, 2, 3, 4, 5}) {
            for (int len : new int[] {1, 2, 9}) {
                head("pending CR, mark(" + limit + "), len " + len);
                BufferedReader r = afterCr(new Src("ab\r", "\n", "cdefghij", "klmn"), 4);
                p("mark", () -> { r.mark(limit); return "ok"; });
                p("read", () -> rd(r, 0, len));
                p("reset", () -> { r.reset(); return "ok"; });
                p("read", () -> rd(r, 0, 9));
            }
        }
        head("pending CR restored by reset, LF alone in the buffer");
        for (int len : new int[] {1, 9}) {
            BufferedReader r = afterCr(new Src("ab\r", "\n", "cdefghij"), 4);
            r.mark(1);
            r.ready();
            calls.setLength(0);
            p("reset", () -> { r.reset(); return "ok"; });
            p("read(" + len + ")", () -> rd(r, 0, len));
            p("reset", () -> { r.reset(); return "ok"; });
        }
        head("pending CR restored by reset, LF and more in the buffer");
        BufferedReader rr = afterCr(new Src("ab\r", "\ncd", "efgh"), 4);
        p("mark(9)", () -> { rr.mark(9); return "ok"; });
        p("read(1)", () -> rd(rr, 0, 1));
        p("reset", () -> { rr.reset(); return "ok"; });
        p("read(9)", () -> rd(rr, 0, 9));

        head("mark, empty buffer, len at least size");
        BufferedReader k = new BufferedReader(new Src("abcdefghij", "klmnopqrst"), 4);
        p("mark(100)", () -> { k.mark(100); return "ok"; });
        p("read(9)", () -> rd(k, 0, 9));
        p("reset", () -> { k.reset(); return "ok"; });
        p("read(20)", () -> rd(k, 0, 20));
        for (int len : new int[] {4, 5, 6}) {
            head("grown buffer, mark gone, len " + len);
            BufferedReader g = new BufferedReader(new Src("abcdefghijklmnopqrstuvwxyz"), 4);
            g.mark(6);
            p("read(6)", () -> rd(g, 0, 6));
            p("read(1)", () -> rd(g, 0, 1));
            p("read(5)", () -> rd(g, 0, 5));
            p("reset", () -> { g.reset(); return "ok"; });
            p("read(len)", () -> rd(g, 0, len));
        }
        head("mark at its limit, buffer used up, unready source");
        Src us = new Src("abcd", "efgh");
        us.ready.add("n");
        BufferedReader mu = new BufferedReader(us, 4);
        p("mark(2)", () -> { mu.mark(2); return "ok"; });
        p("read(9)", () -> rd(mu, 0, 9));
        p("reset", () -> { mu.reset(); return "ok"; });

        head("which methods of the reader itself a read calls");
        class Loud extends BufferedReader {
            Loud() { super(new Src("abcd", "efgh"), 4); }
            @Override public int read() throws IOException { calls.append("this.read() "); return super.read(); }
            @Override public boolean ready() throws IOException { calls.append("this.ready() "); return super.ready(); }
            @Override public long skip(long n) throws IOException { calls.append("this.skip "); return super.skip(n); }
            @Override public int read(char[] b) throws IOException { calls.append("this.read(c) "); return super.read(b); }
        }
        Loud loud = new Loud();
        p("read(9)", () -> rd(loud, 0, 9));

        head("locks held during the source's calls");
        Object[] br = new Object[1];
        Src ls = new Src("ab", "cd") {
            @Override public int read(char[] b, int off, int len) throws IOException {
                calls.append("lockSrc=" + Thread.holdsLock(this) + " lockBr=" + Thread.holdsLock(br[0]) + " ");
                return super.read(b, off, len);
            }
            @Override public boolean ready() throws IOException {
                calls.append("lockSrc=" + Thread.holdsLock(this) + " ");
                return super.ready();
            }
        };
        BufferedReader lr = new BufferedReader(ls, 4);
        br[0] = lr;
        p("read(9)", () -> rd(lr, 0, 9));

        head("source answers below -1 or more than asked");
        for (int answer : new int[] {-2, 100}) {
            for (int len : new int[] {2, 9}) {
                BufferedReader r = new BufferedReader(new Reader() {
                    @Override public int read(char[] b, int off, int n) { calls.append("R(" + off + "," + n + ") "); return answer; }
                    @Override public boolean ready() { calls.append("ready "); return false; }
                    @Override public void close() {}
                }, 4);
                p(answer + " read(" + len + ")", () -> rd(r, 0, len));
            }
        }

        head("source closes the reader");
        for (int len : new int[] {2, 3, 9}) {
            for (boolean inReady : new boolean[] {false, true}) {
                BufferedReader[] self = new BufferedReader[1];
                BufferedReader r = new BufferedReader(new Src("ab", "cd", "ef") {
                    @Override public int read(char[] b, int off, int n) throws IOException {
                        int got = super.read(b, off, n);
                        if (!inReady) self[0].close();
                        return got;
                    }
                    @Override public boolean ready() throws IOException {
                        if (inReady) self[0].close();
                        return super.ready();
                    }
                }, 4);
                self[0] = r;
                p("close in " + (inReady ? "ready" : "read") + " read(" + len + ")", () -> rd(r, 0, len));
            }
        }
    }
}
