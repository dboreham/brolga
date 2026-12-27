import java.nio.*;
import java.util.*;

/** Cases that probe LibraryRewrite found for library methods written from their documentation. */
public class DocumentedMethods {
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
        try { r = "= " + b.run(); }
        catch (NullPointerException e) { r = "-> NullPointerException"; }
        catch (Throwable e) { r = "-> " + e.getClass().getName() + ": " + e.getMessage(); }
        System.out.println(n + " " + r + " [" + log + "]");
        log.setLength(0);
    }

    static void chars(Seq s, int b, int e, int dstLength, int at) {
        char[] dst = dstLength < 0 ? null : new char[dstLength];
        if (dst != null) Arrays.fill(dst, '.');
        t("getChars " + b + " " + e + " " + dstLength + " " + at, () -> { s.getChars(b, e, dst, at); return "ok"; });
        if (dst != null) System.out.println("  dst " + new String(dst));
    }

    public static void main(String[] args) {
        System.getProperties().setProperty("", "true");
        t("getBoolean empty", () -> Boolean.getBoolean(""));
        t("getBoolean null", () -> Boolean.getBoolean(null));
        t("getBoolean unset", () -> Boolean.getBoolean("p.unset"));
        for (String v : new String[] {"true", "TrUe", "true ", "yes", ""}) {
            System.setProperty("p", v);
            t("getBoolean '" + v + "'", () -> Boolean.getBoolean("p"));
        }

        Seq s = new Seq("abcde");
        int[][] ranges = {{1, 4, 6, 2}, {-1, 2, 6, 0}, {2, 6, 6, 0}, {3, 2, 6, 0}, {0, 2, 6, -1}, {0, 3, 6, 4},
            {0, 3, 6, Integer.MAX_VALUE}, {-1, 2, 6, -1}, {3, 2, 6, 9}, {0, 2, -1, 0}, {2, 2, -1, 0}, {-1, 2, -1, 0},
            {0, 2, -1, -1}, {2, 2, 3, 3}, {2, 2, 3, 4}, {2, 2, 3, -1}, {5, 5, 0, 0}, {1, 5, 3, 0}, {1, 5, 2, 0},
            {0, 5, 0, -1}};
        for (int[] r : ranges) chars(s, r[0], r[1], r[2], r[3]);
        Seq f = new Seq("abcde");
        f.failAt = 3;
        chars(f, 1, 5, 6, 0);

        for (int[] p : new int[][] {{0xD800, 0xDC00}, {0xD83D, 0xDE00}, {0xDBFF, 0xDFFF}, {0, 0}, {'a', 'b'},
                {0xFFFF, 0xFFFF}, {0, 0xFFFF}, {0xFFFF, 0}, {0xDC00, 0xD800}}) {
            System.out.println("toCodePoint " + Character.toCodePoint((char) p[0], (char) p[1]));
        }

        for (String v : new String[] {"", "-", "+", "0", "-0", "+7", "--1", "1-", "a", "12a4", "92233720368547758070",
                "-92233720368547758080", "99999999999999999999999", "18446744073709551617", "9223372036854775808x",
                "92233720368547758x", "000000000000000000000000000009223372036854775807"}) {
            longCase(v, 10);
        }
        for (int radix = 2; radix <= 36; radix++) {
            for (long edge : new long[] {Long.MAX_VALUE, Long.MIN_VALUE}) {
                String x = Long.toString(edge, radix);
                String past = java.math.BigInteger.valueOf(edge).add(java.math.BigInteger.valueOf(Long.signum(edge))).toString(radix);
                longCase(x, radix);
                longCase(past, radix);
                longCase(x + "0", radix);
                longCase(past + "!", radix);
            }
        }

        hashes();

        for (int count : new int[] {0, 1, 2, 3, 7, 8, 9, 100}) {
            String r = "abc".repeat(count);
            System.out.println("repeat " + count + " " + r.length() + " " + r.hashCode());
        }
        String fresh = new String("");
        for (String in : new String[] {"", fresh, "abc", new String("a"), "\u20ac\u20ac"}) {
            for (int count : new int[] {Integer.MIN_VALUE, -1, 0, 1, 2, Integer.MAX_VALUE}) {
                // A long result of a text that is not empty needs gigabytes, or fails for its length.
                if (count == Integer.MAX_VALUE && !in.isEmpty()) continue;
                t("repeat '" + in + "' " + count, () -> {
                    String r = in.repeat(count);
                    return r.length() + " " + (r == "") + " " + (r == in);
                });
            }
        }
        // Results past the longest array, by one and past an int; only the error's type is compared.
        String[] longTexts = {"a", "ab", "ab", "abc", "abcd"};
        int[] longCounts = {Integer.MAX_VALUE, Integer.MAX_VALUE / 2 + 1, Integer.MAX_VALUE, 1431655766, 1 << 30};
        for (int i = 0; i < longTexts.length; i++) {
            try {
                System.out.println("repeat long " + longTexts[i].repeat(longCounts[i]).length());
            } catch (OutOfMemoryError e) {
                System.out.println("repeat long " + i + " OutOfMemoryError");
            }
        }
        // Lengths and counts on both sides of where String.repeat changes how it fills.
        String letters = "a\u00e9\u20ac\ud83d\ude00bcdefghij".repeat(20);
        for (int length : new int[] {1, 2, 3, 4, 5, 8, 127, 128, 129, 255, 256, 257}) {
            String piece = letters.substring(1, 1 + length);
            for (int count : new int[] {2, 3, 63, 64, 65, 85, 86, 127, 128, 129, 1000}) {
                String r = piece.repeat(count);
                int wrong = r.length() == length * count ? 0 : 1;
                for (int i = 0; wrong == 0 && i < r.length(); i++) {
                    wrong = r.charAt(i) == piece.charAt(i % length) ? 0 : 1;
                }
                System.out.println("repeat " + length + " by " + count + " wrong " + wrong + " " + r.hashCode());
            }
        }

        for (String in : new String[] {"QQ==", "QUI=", "QQ=", "=", "QQ==x", "QU=J", "QU!J", "QU J", "QUJD=",}) {
            t("basic " + in, () -> Arrays.toString(Base64.getDecoder().decode(in)));
            t("url " + in, () -> Arrays.toString(Base64.getUrlDecoder().decode(in)));
            t("mime " + in, () -> Arrays.toString(Base64.getMimeDecoder().decode(in)));
        }
        for (String sep : new String[] {"=", "A", "+", "-", " ", "\r\n"}) {
            t("separator " + (int) sep.charAt(0), () -> Base64.getMimeEncoder(4, sep.getBytes()).encodeToString(new byte[] {1, 2, 3, 4}).length());
        }
    }

    static void longCase(String v, int radix) {
        t("parseLong " + v + " r" + radix, () -> Long.parseLong(v, radix));
        Seq s = new Seq("<<" + v + ">>");
        t("  ranged", () -> Long.parseLong(s, 2, 2 + v.length(), radix));
    }

    static void hashes() {
        ByteBuffer bytes = ByteBuffer.wrap(new byte[] {-1, 2, -128, 127, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17});
        bytes.position(1);
        System.out.println("hash " + bytes.hashCode() + " " + bytes.asReadOnlyBuffer().hashCode() + " " + bytes.slice().hashCode()
                + " " + ByteBuffer.allocate(0).hashCode());
        for (ByteOrder o : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            ByteBuffer v = bytes.duplicate().order(o);
            System.out.println("views " + v.asCharBuffer().hashCode() + " " + v.asShortBuffer().hashCode() + " " + v.asIntBuffer().hashCode()
                    + " " + v.asLongBuffer().hashCode() + " " + v.asFloatBuffer().hashCode() + " " + v.asDoubleBuffer().hashCode()
                    + " " + v.asLongBuffer().asReadOnlyBuffer().hashCode());
        }
        CharBuffer cs = CharBuffer.wrap(new Seq("hello\uffff"));
        cs.position(1);
        System.out.println("chars " + cs.hashCode() + " " + CharBuffer.wrap("hello", 1, 3).hashCode() + " "
                + CharBuffer.wrap(new char[] {'x', 'y'}).asReadOnlyBuffer().hashCode());
        log.setLength(0);
        System.out.println("casts " + FloatBuffer.wrap(new float[] {Float.NaN, -0.0f, -1.5f, 1e30f, -1e30f, Float.POSITIVE_INFINITY}).hashCode()
                + " " + DoubleBuffer.wrap(new double[] {Double.NaN, -0.0, -1.5, 1e300, -1e300, Double.NEGATIVE_INFINITY}).hashCode()
                + " " + LongBuffer.wrap(new long[] {Long.MIN_VALUE, -1, 1L << 32, 0x1234567890L}).hashCode());
    }
}
