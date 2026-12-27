import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Every String member on empty strings, surrogate pairs, lone surrogates and bad indices. */
public class StringMembers {
    interface Body {
        Object run() throws Throwable;
    }

    static final String PAIR = "😀";
    static final String[] SAMPLES = {
        "", "a", "abc", "Hello, World", PAIR, "x" + PAIR + "y", "\uD800", "\uDC00", "a\uDC00\uD800b",
        "  pad\t ", " em ", "ÄÖÜß", "İıΣσς", "ǅ", "TITLE ﬁ", "line1\nline2\r\nline3\r",
    };

    public static void main(String[] args) {
        construction();
        constructionAcrossBranches(args.length);
        indexing();
        searching();
        transforming();
        comparing();
        bytesAndCharsets();
        linesAndStreams();
        joiningAndSplitting();
        valueOf();
        identity();
    }

    static String show(Object o) {
        if (!(o instanceof String s)) {
            return String.valueOf(o);
        }
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); ++i) {
            char c = s.charAt(i);
            if (c >= 0x20 && c < 0x7F) {
                out.append(c);
            } else {
                out.append("\\u").append(Integer.toHexString(c | 0x10000).substring(1));
            }
        }
        return out.append('"').toString();
    }

    static void t(String name, Body body) {
        try {
            Object result = body.run();
            if (result instanceof int[] ints) {
                result = Arrays.toString(ints);
            } else if (result instanceof byte[] bytes) {
                result = Arrays.toString(bytes);
            } else if (result instanceof char[] chars) {
                result = show(new String(chars));
            } else if (result instanceof String[] strings) {
                List<String> shown = new ArrayList<>();
                for (String string : strings) {
                    shown.add(show(string));
                }
                result = shown;
            } else {
                result = show(result);
            }
            System.out.println(name + " = " + result);
        } catch (NullPointerException e) {
            // The JVM's helpful messages name its own locals, so only the type is compared.
            System.out.println(name + " -> NullPointerException");
        } catch (Throwable e) {
            System.out.println(name + " -> " + e.getClass().getName() + ": " + show(e.getMessage()));
        }
    }

    /** Constructor arguments with branches, so the uninitialized string crosses block edges. */
    static void constructionAcrossBranches(int zero) {
        char[] hi = {'h', 'i'};
        char[] yo = {'y', 'o', '\uD800'};
        t("new(cond ? a : b)", () -> new String(zero > 0 ? hi : yo));
        t("new(a, 0, cond ? 1 : 2)", () -> new String(yo, 0, zero == 0 ? 1 : 2) + "|");
        t("nested", () -> new String(new String(zero == 0 ? yo : hi).toCharArray(), zero, zero == 0 ? 3 : 1));
        t("two in one expression", () -> new String(zero == 0 ? hi : yo) + new String(zero != 0 ? hi : yo));
        t("cond ? new : new", () -> zero == 0 ? new String(hi) : new String(yo));
        t("switch arg", () -> new String(switch (zero) {
            case 0 -> yo;
            case 1 -> hi;
            default -> new char[0];
        }));
        t("throws between new and init", () -> new String(zero == 0 ? hi : yo, 0, hi[zero + 5]));
        t("caught between new and init", () -> {
            String s;
            try {
                s = new String(zero == 0 ? hi : yo, 0, zero == 0 ? 9 : 1);
            } catch (StringIndexOutOfBoundsException e) {
                s = "caught " + e.getMessage();
            }
            return s;
        });
        t("String::new", () -> {
            java.util.function.Supplier<String> empty = String::new;
            java.util.function.Function<char[], String> fromChars = String::new;
            java.util.function.Function<StringBuilder, String> fromBuilder = String::new;
            return "[" + empty.get() + "|" + fromChars.apply(yo) + "|" + fromBuilder.apply(new StringBuilder("sb")) + "]";
        });
        t("String::new null", () -> {
            java.util.function.Function<String, String> copy = String::new;
            return copy.apply(null);
        });
        t("loop", () -> {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                out.append(new String(i % 2 == 0 ? hi : yo, 0, i < 2 ? 1 : 2)).append(',');
            }
            return out;
        });
    }

    static void construction() {
        char[] chars = {'a', 'b', '\uD83D', '\uDE00', 'c'};
        t("new()", () -> new String());
        t("new(String)", () -> new String("abc"));
        t("new(char[])", () -> new String(chars));
        t("new(char[],1,3)", () -> new String(chars, 1, 3));
        t("new(char[],-1,1)", () -> new String(chars, -1, 1));
        t("new(char[],2,4)", () -> new String(chars, 2, 4));
        t("new(char[],0,-1)", () -> new String(chars, 0, -1));
        t("new(int[])", () -> new String(new int[] {0x41, 0x1F600, 0xD800}, 0, 3));
        t("new(int[] bad)", () -> new String(new int[] {0x41, 0x110000}, 0, 2));
        t("new(int[] neg)", () -> new String(new int[] {-5}, 0, 1));
        t("new(int[] range)", () -> new String(new int[] {1}, 1, 1));
        t("new(int[] range bad)", () -> new String(new int[] {1}, 1, 2));
        t("new(StringBuilder)", () -> new String(new StringBuilder("sb")));
        t("new(StringBuffer)", () -> new String(new StringBuffer("sbuf")));
        t("new(bytes)", () -> new String(new byte[] {104, 105, (byte) 0xC3, (byte) 0xA9}));
        t("new(bytes,UTF-8 bad)", () -> new String(new byte[] {(byte) 0xED, (byte) 0xA0, 0x41, (byte) 0xF0,
            (byte) 0x9F, (byte) 0x98, (byte) 0x80, (byte) 0xC0, (byte) 0x80, (byte) 0xE2, (byte) 0x82}, StandardCharsets.UTF_8));
        t("new(bytes,off,len)", () -> new String(new byte[] {65, 66, 67}, 1, 2));
        t("new(bytes,off,len bad)", () -> new String(new byte[] {65, 66, 67}, 2, 2));
        t("new(bytes,Latin1)", () -> new String(new byte[] {(byte) 0xE9, 0x41}, StandardCharsets.ISO_8859_1));
        t("new(bytes,ASCII)", () -> new String(new byte[] {(byte) 0xE9, 0x41}, StandardCharsets.US_ASCII));
        t("new(bytes,name)", () -> new String(new byte[] {(byte) 0xE9}, "latin1"));
        t("new(bytes,bad name)", () -> new String(new byte[] {1}, "NOPE"));
        t("new(bytes,off,len,name)", () -> new String(new byte[] {65, 66, 67}, 0, 2, "UTF8"));
        t("copyValueOf", () -> String.copyValueOf(chars) + String.copyValueOf(chars, 0, 1));
        t("copyValueOf bad", () -> String.copyValueOf(chars, 4, 2));
        t("valueOf(char[],off,n)", () -> String.valueOf(chars, 3, 2));
        t("valueOf(char[] bad)", () -> String.valueOf(chars, -1, 2));
    }

    static void indexing() {
        for (String s : SAMPLES) {
            String n = show(s);
            t(n + ".length", () -> s.length() + " " + s.isEmpty() + " " + s.isBlank());
            t(n + ".charAt(0)", () -> (int) s.charAt(0));
            t(n + ".charAt(len)", () -> (int) s.charAt(s.length()));
            t(n + ".charAt(-1)", () -> (int) s.charAt(-1));
            t(n + ".codePointAt(0)", () -> s.codePointAt(0));
            t(n + ".codePointAt(len)", () -> s.codePointAt(s.length()));
            t(n + ".codePointBefore(len)", () -> s.codePointBefore(s.length()));
            t(n + ".codePointBefore(0)", () -> s.codePointBefore(0));
            t(n + ".codePointCount", () -> s.codePointCount(0, s.length()));
            t(n + ".codePointCount bad", () -> s.codePointCount(1, 0));
            t(n + ".offsetByCodePoints(0,1)", () -> s.offsetByCodePoints(0, 1));
            t(n + ".offsetByCodePoints(len,-1)", () -> s.offsetByCodePoints(s.length(), -1));
            t(n + ".substring(1)", () -> s.substring(1));
            t(n + ".substring(1,len)", () -> s.substring(1, s.length()));
            t(n + ".substring(len+1)", () -> s.substring(s.length() + 1));
            t(n + ".substring(2,1)", () -> s.substring(2, 1));
            t(n + ".subSequence(0,1)", () -> s.subSequence(0, 1));
            t(n + ".toCharArray", () -> s.toCharArray());
            t(n + ".getChars", () -> {
                char[] dst = new char[s.length() + 2];
                Arrays.fill(dst, '.');
                s.getChars(0, s.length(), dst, 1);
                return dst;
            });
            t(n + ".getChars bad dst", () -> {
                s.getChars(0, s.length(), new char[0], 0);
                return "ok";
            });
            t(n + ".getChars bad src", () -> {
                s.getChars(1, 0, new char[4], 0);
                return "ok";
            });
            t(n + ".hashCode", () -> s.hashCode());
        }
    }

    static void searching() {
        String s = "abcabc" + PAIR + "\uD800abc";
        int[] chars = {'a', 'c', 0x1F600, 0xD83D, 0xDE00, 0xD800, 'z', -1, 0x110000};
        for (int ch : chars) {
            t("indexOf(" + ch + ")", () -> s.indexOf(ch) + " " + s.indexOf(ch, 3) + " " + s.indexOf(ch, -5) + " "
                    + s.indexOf(ch, 99) + " " + s.indexOf(ch, 2, 9) + " " + s.lastIndexOf(ch) + " "
                    + s.lastIndexOf(ch, 7) + " " + s.lastIndexOf(ch, -1) + " " + s.lastIndexOf(ch, 99));
        }
        t("indexOf(ch,9,2)", () -> s.indexOf('a', 9, 2));
        t("indexOf(ch,-1,99)", () -> s.indexOf('a', -1, 99));
        String[] needles = {"", "a", "bc", "abc", PAIR, "\uDE00", "\uD800a", "zz", s};
        for (String needle : needles) {
            t("indexOf(" + show(needle) + ")", () -> s.indexOf(needle) + " " + s.indexOf(needle, 4) + " "
                    + s.indexOf(needle, -3) + " " + s.indexOf(needle, 99) + " " + s.indexOf(needle, 1, 8) + " "
                    + s.lastIndexOf(needle) + " " + s.lastIndexOf(needle, 4) + " " + s.lastIndexOf(needle, -1)
                    + " " + s.contains(needle) + " " + s.startsWith(needle) + " " + s.startsWith(needle, 3)
                    + " " + s.startsWith(needle, -1) + " " + s.endsWith(needle));
        }
        t("indexOf(str,5,2)", () -> s.indexOf("a", 5, 2));
        t("indexOf(null)", () -> s.indexOf(null));
        t("contains(null)", () -> s.contains(null));
        t("startsWith(null)", () -> s.startsWith(null));
    }

    static void transforming() {
        for (String s : SAMPLES) {
            String n = show(s);
            t(n + ".toLowerCase", () -> s.toLowerCase());
            t(n + ".toUpperCase", () -> s.toUpperCase());
            t(n + ".trim", () -> s.trim());
            t(n + ".strip", () -> s.strip() + "|" + s.stripLeading() + "|" + s.stripTrailing());
            t(n + ".concat", () -> s.concat("!") + "|" + "!".concat(s));
            t(n + ".repeat(3)", () -> s.repeat(3));
            t(n + ".replace(a,b)", () -> s.replace('a', 'b'));
            t(n + ".replace(cs)", () -> s.replace("a", "<>") + "|" + s.replace("", "-"));
            t(n + ".indent(2)", () -> s.indent(2));
            t(n + ".indent(-1)", () -> s.indent(-1));
            t(n + ".stripIndent", () -> s.stripIndent());
            t(n + ".translateEscapes", () -> s.translateEscapes());
            t(n + ".intern", () -> s.intern() == s.intern());
            t(n + ".chars", () -> Arrays.toString(s.chars().toArray()));
            t(n + ".codePoints", () -> Arrays.toString(s.codePoints().toArray()));
        }
        t("repeat(-1)", () -> "a".repeat(-1));
        // The message of this error is each runtime's own, so only the type is compared.
        t("repeat big", () -> {
            try {
                return "ab".repeat(Integer.MAX_VALUE);
            } catch (OutOfMemoryError e) {
                return "OutOfMemoryError";
            }
        });
        t("repeat empty big", () -> "".repeat(Integer.MAX_VALUE));
        t("replace null", () -> "a".replace(null, "b"));
        t("replace null 2", () -> "a".replace("a", null));
        t("concat null", () -> "a".concat(null));
        t("translateEscapes all", () -> "\\b\\t\\n\\f\\r\\s\\\"\\'\\\\\\0\\12\\377\\400\\7z\\\nx\\\r\ny".translateEscapes());
        t("translateEscapes bad", () -> "a\\qb".translateEscapes());
        t("translateEscapes trailing", () -> "a\\".translateEscapes());
        t("translateEscapes unicode", () -> "\\u0041".translateEscapes());
        t("indent mixed", () -> "a\n\n  b\r\n\tc".indent(1) + "|" + "  a\n b".indent(-5) + "|" + "".indent(3));
        t("indent MIN_VALUE", () -> "   a\n\t b\n".indent(Integer.MIN_VALUE) + "|" + "  x".indent(Integer.MIN_VALUE + 1));
        t("stripIndent mixed", () -> "   a\n  b\n    c\n  ".stripIndent() + "|" + "\ta\n b".stripIndent());
        t("transform", () -> "abc".transform(x -> x.length()));
        t("describe case", () -> "ΑΣ ΑΣΑ Σ ΑΣ. aΣ'".toLowerCase() + " " + "ŉǰﬀ".toUpperCase() + " " + "İ".toLowerCase().length());
    }

    static void comparing() {
        String[] words = {"", "a", "A", "abc", "ABC", "abd", "ab", "ß", "SS", "ǅ", "ǆ", "Ǆ", "ſ", "s", "S", "ﬀ", "ff",
            PAIR, "𐐀", "𐐨", "\uDC00", "\uD800", "ÿ", "Ÿ", "µ", "Μ", "μ", "İ", "i", "ı", "I",
            "a𐐀", "A𐐨", "aÿ", "AŸ", "aſ", "AS", "aİ", "Aß", "a\uD801b", "A\uD801B"};
        for (String a : words) {
            StringBuilder line = new StringBuilder();
            for (String b : words) {
                line.append(Integer.signum(a.compareTo(b))).append(',')
                    .append(a.compareToIgnoreCase(b)).append(',')
                    .append(a.equalsIgnoreCase(b) ? 'T' : 'f').append(' ');
            }
            System.out.println("cmp " + show(a) + ": " + line);
        }
        String s = "Hello" + PAIR + "World𐐀";
        t("regionMatches", () -> s.regionMatches(0, "hello", 0, 5) + " " + s.regionMatches(true, 0, "hello", 0, 5)
                + " " + s.regionMatches(true, 5, "x" + PAIR, 1, 2) + " " + s.regionMatches(true, 12, "𐐨", 0, 2)
                + " " + s.regionMatches(-1, "H", 0, 1) + " " + s.regionMatches(0, "H", -1, 1)
                + " " + s.regionMatches(0, "H", 0, -1) + " " + s.regionMatches(true, 0, "H", 0, 99)
                + " " + s.regionMatches(Integer.MAX_VALUE, "H", 0, 1) + " " + s.regionMatches(true, 0, "h", 0, 0));
        t("regionMatches null", () -> s.regionMatches(0, null, 0, 1));
        t("equals", () -> s.equals(s + "") + " " + s.equals(null) + " " + s.equals(new StringBuilder(s)) + " "
                + s.contentEquals(new StringBuilder(s)) + " " + s.contentEquals(new StringBuffer("x")) + " "
                + s.contentEquals((CharSequence) s));
        t("compareTo null", () -> s.compareTo(null));
        t("compareToIgnoreCase null", () -> s.compareToIgnoreCase(null));
        t("equalsIgnoreCase null", () -> s.equalsIgnoreCase(null));
        t("CASE_INSENSITIVE_ORDER", () -> {
            List<String> list = new ArrayList<>(List.of("b", "A", "c", "B", "a"));
            list.sort(String.CASE_INSENSITIVE_ORDER);
            return list;
        });
        t("CharSequence.compare", () -> CharSequence.compare("abc", new StringBuilder("abd")) + " "
                + CharSequence.compare("ab", "abc") + " " + CharSequence.compare(PAIR, "￿"));
    }

    static void bytesAndCharsets() {
        for (String s : SAMPLES) {
            String n = show(s);
            t(n + ".getBytes()", () -> s.getBytes());
            t(n + ".getBytes(UTF_8)", () -> s.getBytes(StandardCharsets.UTF_8));
            t(n + ".getBytes(ISO_8859_1)", () -> s.getBytes(StandardCharsets.ISO_8859_1));
            t(n + ".getBytes(US_ASCII)", () -> s.getBytes(StandardCharsets.US_ASCII));
            t(n + ".roundtrip", () -> new String(s.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        }
        t("getBytes(name)", () -> "é".getBytes("utf-8"));
        t("getBytes(bad name)", () -> "é".getBytes("UTF-9"));
        t("getBytes(null name)", () -> "é".getBytes((String) null));
        t("getBytes(int,int,byte[],int)", () -> {
            byte[] dst = new byte[4];
            "abcd".getBytes(1, 3, dst, 1);
            return dst;
        });
        byte[][] utf8 = {
            {(byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80}, {(byte) 0xE0, (byte) 0x80, (byte) 0xAF},
            {(byte) 0xF0, (byte) 0x9F, (byte) 0x98}, {(byte) 0xFF, 0x41}, {(byte) 0xC2}, {(byte) 0xE2, (byte) 0x28, (byte) 0xA1},
            {(byte) 0xED, (byte) 0xBF, (byte) 0xBF}, {(byte) 0xEF, (byte) 0xBF, (byte) 0xBF}, {(byte) 0xF8, (byte) 0x88, (byte) 0x80},
        };
        for (byte[] bytes : utf8) {
            t("decode " + Arrays.toString(bytes), () -> new String(bytes, StandardCharsets.UTF_8));
        }
    }

    static void linesAndStreams() {
        t("lines", () -> "a\nb\r\nc\rd\n\ne".lines().collect(Collectors.toList()));
        t("lines empty", () -> "".lines().toList().size() + " " + "\n".lines().toList().size() + " "
                + "x\n".lines().toList().size());
        t("chars count", () -> (PAIR + "a").chars().count() + " " + (PAIR + "a").codePoints().count());
    }

    static void joiningAndSplitting() {
        t("join varargs", () -> String.join("-", "a", null, "c"));
        t("join iterable", () -> String.join(", ", List.of("x", "y")));
        t("join empty", () -> String.join("-"));
        t("join null delim", () -> String.join(null, "a"));
        String[] inputs = {"a,b,,c,,", ",a", "", ",", "a", "a,,", "日,本"};
        for (String in : inputs) {
            t("split " + show(in), () -> in.split(","));
            t("split limit " + show(in), () -> in.split(",", -1));
            t("split limit2 " + show(in), () -> in.split(",", 2));
            t("split limit1 " + show(in), () -> in.split(",", 1));
            t("split limit3 " + show(in), () -> in.split(",", 3));
        }
        t("split regex", () -> "a1b22c".split("[0-9]+"));
        t("split pipe", () -> "a|b".split("\\|"));
        t("split dot", () -> "a.b".split("\\."));
        t("matches", () -> "abc".matches("a.c") + " " + "abc".matches("b"));
        t("replaceAll", () -> "a1b2".replaceAll("[0-9]", "#") + " " + "a1b2".replaceFirst("[0-9]", "#"));
    }

    static void valueOf() {
        t("valueOf", () -> String.valueOf((Object) null) + " " + String.valueOf(true) + " " + String.valueOf('c') + " "
                + String.valueOf(-5) + " " + String.valueOf(Long.MIN_VALUE) + " " + String.valueOf(1.5f) + " "
                + String.valueOf(-0.0) + " " + String.valueOf(new char[] {'x', 'y'}));
        t("valueOf(char[] null)", () -> String.valueOf((char[]) null));
    }

    static void identity() {
        String s = "same";
        t("identity", () -> (s.concat("") == s) + " " + (s.trim() == s) + " " + (s.strip() == s) + " "
                + (s.substring(0) == s) + " " + (s.repeat(1) == s) + " " + (s.replace('z', 'y') == s) + " "
                + (s.toLowerCase() == s) + " " + ("".concat(s) == s) + " " + (s.toString() == s) + " "
                + (s.intern() == "same") + " " + (new String(s) == s) + " " + (s.subSequence(0, 4) == s));
    }
}
