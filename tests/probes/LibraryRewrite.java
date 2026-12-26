import java.nio.*;
import java.util.*;

/** What the JVM does for the library methods behind fixture LibraryRewrite. */
public class LibraryRewrite {
    static StringBuilder log = new StringBuilder();

    static final class Seq implements CharSequence {
        final String s;
        int failAt = -1;
        Seq(String s) { this.s = s; }
        public int length() { log.append("len "); return s.length(); }
        public char charAt(int i) {
            log.append("at").append(i).append(' ');
            if (i == failAt) throw new IllegalStateException("charAt " + i);
            return s.charAt(i);
        }
        public CharSequence subSequence(int a, int b) { log.append("sub").append(a).append(',').append(b).append(' '); return s.substring(a, b); }
        public String toString() { log.append("str "); return s; }
    }

    interface Body { Object run() throws Throwable; }

    static void t(String n, Body b) {
        String r;
        try { r = "= " + b.run(); } catch (Throwable e) { r = "-> " + e.getClass().getName() + ": " + e.getMessage(); }
        System.out.println(n + " " + r + (log.length() == 0 ? "" : "   [" + log.toString().trim() + "]"));
        log.setLength(0);
    }

    static void chars(String n, Seq s, int b, int e, int dstLength, int at) {
        char[] dst = dstLength < 0 ? null : new char[dstLength];
        if (dst != null) Arrays.fill(dst, '.');
        t("getChars " + n + " (" + b + "," + e + "," + dstLength + "," + at + ")", () -> { s.getChars(b, e, dst, at); return "ok"; });
        if (dst != null) System.out.println("    dst " + new String(dst));
    }

    public static void main(String[] args) {
        t("getProperty null", () -> System.getProperty(null));
        t("getProperty empty", () -> System.getProperty(""));
        System.getProperties().setProperty("", "true");
        t("getBoolean empty though set", () -> Boolean.getBoolean(""));
        t("getBoolean null", () -> Boolean.getBoolean(null));
        t("getBoolean unset", () -> Boolean.getBoolean("p.unset"));
        for (String v : new String[] {"true", "TrUe", "TRUE", "true ", "yes", "1", ""}) {
            System.setProperty("p", v);
            t("getBoolean '" + v + "'", () -> Boolean.getBoolean("p"));
        }

        Seq s = new Seq("abcde");
        chars("good", s, 1, 4, 6, 2);
        chars("src begin<0", s, -1, 2, 6, 0);
        chars("src end>len", s, 2, 6, 6, 0);
        chars("src begin>end", s, 3, 2, 6, 0);
        chars("src all bad", s, -1, 9, 6, 0);
        chars("dst at<0", s, 0, 2, 6, -1);
        chars("dst too far", s, 0, 3, 6, 4);
        chars("dst huge", s, 0, 3, 6, Integer.MAX_VALUE);
        chars("both bad", s, -1, 2, 6, -1);
        chars("both bad 2", s, 3, 2, 6, 9);
        chars("null good", s, 0, 2, -1, 0);
        chars("null empty", s, 2, 2, -1, 0);
        chars("null bad src", s, -1, 2, -1, 0);
        chars("null bad dst", s, 0, 2, -1, -1);
        chars("empty at end", s, 2, 2, 3, 3);
        chars("empty past end", s, 2, 2, 3, 4);
        chars("empty at<0", s, 2, 2, 3, -1);
        chars("empty src at end", s, 5, 5, 0, 0);
        Seq f = new Seq("abcde");
        f.failAt = 3;
        chars("charAt throws", f, 1, 5, 6, 0);
        chars("charAt not reached, dst short", f, 1, 5, 3, 0);

        for (int[] p : new int[][] {{0xD800, 0xDC00}, {0xD83D, 0xDE00}, {0xDBFF, 0xDFFF}, {0, 0}, {'a', 'b'}, {0xFFFF, 0xFFFF}, {0, 0xFFFF}, {0xFFFF, 0}, {0xDC00, 0xD800}}) {
            t("toCodePoint " + Integer.toHexString(p[0]) + " " + Integer.toHexString(p[1]), () -> Character.toCodePoint((char) p[0], (char) p[1]));
        }

        String[] longs = {"", "-", "+", "0", "-0", "+7", "--1", "+-1", "1-", " 1", "a", "12a4", "9223372036854775807", "9223372036854775808",
            "-9223372036854775808", "-9223372036854775809", "92233720368547758070", "-92233720368547758080", "99999999999999999999999",
            "18446744073709551616", "18446744073709551617", "922337203685477580x", "9223372036854775808x", "92233720368547758x",
            "00000000000000000000000000009223372036854775807", "\u0663\u0664", "\uff11\uff12", "-\uff21"};
        for (String v : longs) longCase(v, 10);
        for (int radix : new int[] {2, 3, 7, 8, 16, 31, 32, 36}) {
            for (long edge : new long[] {Long.MAX_VALUE, Long.MIN_VALUE}) {
                String x = Long.toString(edge, radix);
                String past = java.math.BigInteger.valueOf(edge).add(java.math.BigInteger.valueOf(Long.signum(edge))).toString(radix);
                String times = x + "0";
                String big = x.charAt(0) == '-' ? "-" + "z".repeat(3) : "";
                longCase(x, radix);
                longCase(past, radix);
                longCase(times, radix);
                longCase(times + "!", radix);
                longCase(past + "!", radix);
            }
        }
        longCase("g", 16);
        longCase("", 16);
        longCase("-", 16);

        hashes();
        repeatArithmetic();
    }

    static void longCase(String v, int radix) {
        t("parseLong '" + v + "' r" + radix, () -> Long.parseLong(v, radix));
        Seq s = new Seq("<<" + v + ">>");
        t("  ranged", () -> Long.parseLong(s, 2, 2 + v.length(), radix));
    }

    static int formula(int[] e) {
        int power = 1, sum = 0;
        for (int x : e) { sum += power * x; power *= 31; }
        return sum + power;
    }

    static void check(String n, Buffer b, int[] e) {
        System.out.println("hash " + n + " " + b.hashCode() + " formula " + formula(e) + (b.hashCode() == formula(e) ? "" : " DIFFERS"));
    }

    static void hashes() {
        ByteBuffer bytes = ByteBuffer.wrap(new byte[] {-1, 2, -128, 127, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17});
        bytes.position(1).limit(17);
        int[] e = new int[16];
        for (int i = 0; i < 16; i++) e[i] = bytes.get(i + 1);
        check("byte", bytes, e);
        check("byte read-only", bytes.asReadOnlyBuffer(), e);
        check("byte slice", bytes.slice(), e);
        check("byte empty", ByteBuffer.allocate(0), new int[0]);
        check("direct", ByteBuffer.allocateDirect(3), new int[3]);
        for (ByteOrder o : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            ByteBuffer v = bytes.duplicate().order(o);
            var c = v.asCharBuffer();
            var sh = v.asShortBuffer();
            var in = v.asIntBuffer();
            var lo = v.asLongBuffer();
            var fl = v.asFloatBuffer();
            var du = v.asDoubleBuffer();
            check("char view " + o, c, ints(c.limit(), i -> (int) c.get(i)));
            check("short view " + o, sh, ints(sh.limit(), i -> (int) sh.get(i)));
            check("int view " + o, in, ints(in.limit(), i -> in.get(i)));
            check("long view " + o, lo, ints(lo.limit(), i -> (int) lo.get(i)));
            check("float view " + o, fl, ints(fl.limit(), i -> (int) fl.get(i)));
            check("double view " + o, du, ints(du.limit(), i -> (int) du.get(i)));
            check("read-only long view " + o, lo.asReadOnlyBuffer(), ints(lo.limit(), i -> (int) lo.get(i)));
        }
        CharBuffer cs = CharBuffer.wrap(new Seq("hello\uffff"));
        log.setLength(0);
        cs.position(1);
        check("char sequence", cs, new int[] {'e', 'l', 'l', 'o', 0xffff});
        log.setLength(0);
        check("char sequence sub", CharBuffer.wrap("hello", 1, 3), new int[] {'e', 'l'});
        check("char read-only", CharBuffer.wrap(new char[] {'x', 'y'}).asReadOnlyBuffer(), new int[] {'x', 'y'});
        float[] f = {Float.NaN, -0.0f, -1.5f, 1e30f, -1e30f, Float.POSITIVE_INFINITY};
        check("float odd", FloatBuffer.wrap(f), ints(f.length, i -> (int) f[i]));
        double[] d = {Double.NaN, -0.0, -1.5, 1e300, -1e300, Double.NEGATIVE_INFINITY};
        check("double odd", DoubleBuffer.wrap(d), ints(d.length, i -> (int) d[i]));
        long[] l = {Long.MIN_VALUE, -1, 1L << 32, 0x1234567890L};
        check("long odd", LongBuffer.wrap(l), ints(l.length, i -> (int) l[i]));
    }

    static int[] ints(int n, java.util.function.IntUnaryOperator at) {
        int[] r = new int[n];
        for (int i = 0; i < n; i++) r[i] = at.applyAsInt(i);
        return r;
    }

    /**
     * The index steps of String.repeat without its arrays: every range stays inside, and it ends
     * full. A length of 1 is left to Arrays.fill and has no steps.
     */
    static void repeatArithmetic() {
        int max = Integer.MAX_VALUE;
        int bad = 0;
        for (int near : new int[] {4, 6, 256, 1000, (1 << 30) - 1, 1 << 30, (1 << 30) + 2, max - 1, max}) {
            for (int length : new int[] {2, 3, 4, 5, 7, 255, 256, 257, near / 3, near / 2}) {
                if (length < 2 || near / length < 2) continue;
                int count = near / length;
                int total = length * count;
                int block = length * Math.min(count, Math.max(1, 256 / length));
                if (block < length || block > total || block % length != 0) bad++;
                if (length <= 4) {
                    for (int i = 0; i < length; i++) {
                        long last = i;
                        for (int at = i; at < block; at += length) last = at;
                        if (last != block - length + i) bad++;
                    }
                } else {
                    long done = 0;
                    for (int at = 0; at < block; at += length) {
                        if (at != done || (long) at + length > block) { bad++; break; }
                        done += length;
                    }
                    if (done != block) bad++;
                }
                long done = block;
                for (int at = block; at < total;) {
                    int n = Math.min(block, total - at);
                    if (at != done || n <= 0 || n > at || (long) at + n > total) { bad++; break; }
                    done += n;
                    at += n;
                }
                if (done != total) bad++;
            }
        }
        System.out.println("repeat loop failures " + bad);
    }
}
