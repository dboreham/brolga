import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The hash of a string from every source, computed by {@code hashCode()} twice and by hand, before
 * and after collections.
 */
public class StringStoredHash {
    static final String CONSTANT = "a constant field";
    static String mutable = "a string field";

    enum Color { CRIMSON, TEAL }

    record Pair(String left, int right) {
    }

    static final List<String> names = new ArrayList<>();
    static final List<String> kept = new ArrayList<>();
    static final List<Integer> hashes = new ArrayList<>();

    static int byHand(String s) {
        int h = 0;
        for (int i = 0; i < s.length(); i++) {
            h = 31 * h + s.charAt(i);
        }
        return h;
    }

    static void check(String name, String s) {
        int first = s.hashCode();
        int again = s.hashCode();
        Object object = s;
        if (first != byHand(s) || again != first || object.hashCode() != first
                || Objects.hashCode(s) != first) {
            System.out.println("WRONG " + name + " " + first + " " + again + " " + byHand(s));
        }
        names.add(name);
        kept.add(s);
        hashes.add(first);
    }

    static String text(int length, int salt) {
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = (char) (' ' + (i * 31 + salt * 7) % 700);
        }
        return new String(chars);
    }

    static void sources(String[] args) throws IOException {
        check("literal", "a literal");
        check("empty", "");
        check("hash zero", "f5a5a608");
        check("hash zero made", new String("f5a5a608".toCharArray()));
        check("constant", CONSTANT);
        check("field", mutable);
        check("folded", "fol" + "ded");
        for (int length = 0; length <= 40; length++) {
            check("length " + length, text(length, length));
        }
        check("long", text(5000, 3));
        String base = text(20, 1);
        check("concat indy", base + 1 + 'c' + 2L + 1.5f + 2.5 + true + null + base);
        check("concat", base.concat(base));
        check("concat empty", base.concat(""));
        check("substring", base.substring(3));
        check("substring range", base.substring(3, 11));
        check("whole substring", base.substring(0));
        check("subSequence", base.subSequence(2, 9).toString());
        StringBuilder builder = new StringBuilder("builder ");
        builder.append(7).append(base);
        check("builder", builder.toString());
        check("builder substring", builder.substring(2, 9));
        builder.setCharAt(0, 'B');
        check("builder changed", builder.toString());
        check("buffer", new StringBuffer(base).reverse().toString());
        check("of int", String.valueOf(-42));
        check("of long", String.valueOf(1234567890123L));
        check("of float", String.valueOf(0.1f));
        check("of double", String.valueOf(1e300));
        check("of boolean", String.valueOf(false));
        check("of char", String.valueOf('q'));
        check("of object", String.valueOf(new Pair("x", 1)));
        check("of chars", String.valueOf(base.toCharArray(), 2, 5));
        check("copy of chars", String.copyValueOf(base.toCharArray()));
        check("new empty", new String());
        check("new copy", new String(base));
        check("new builder", new String(builder));
        check("new code points", new String(new int[] {65, 0x1F600, 66}, 0, 3));
        check("new bytes", new String("caf\u00e9".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        check("new latin", new String(new byte[] {65, -23}, StandardCharsets.ISO_8859_1));
        check("integer", Integer.toString(987654));
        check("hex", Integer.toHexString(-1));
        check("big", java.math.BigInteger.valueOf(Long.MAX_VALUE).multiply(java.math.BigInteger.TEN).toString());
        check("format", String.format(Locale.ROOT, "%5d|%-4s|%.3f", 42, "ab", 2.0 / 3));
        check("join", String.join(",", "a", "b", base));
        check("repeat", "ab".repeat(30));
        check("replace char", base.replace(base.charAt(0), '!'));
        check("replace", "one two two".replace("two", "three"));
        check("trim", "  trimmed  ".trim());
        check("strip", "\u2003stripped\u2003".strip());
        check("upper", "Stra\u00dfe abc".toUpperCase(Locale.ROOT));
        check("lower", "ABC \u0130".toLowerCase(Locale.ROOT));
        check("lower turkish", "TITLE".toLowerCase(Locale.of("tr")));
        check("split", "p,q,r".split(",")[1]);
        check("regex", "a1b22".replaceAll("[0-9]+", "#"));
        check("stream", "stream".chars().mapToObj(c -> String.valueOf((char) c))
                .collect(Collectors.joining("-")));
        check("class name", StringStoredHash.class.getName());
        check("class simple name", Pair.class.getSimpleName());
        check("array class name", String[][].class.getName());
        check("class to string", Color.class.toString());
        check("primitive name", int.class.getName());
        check("enum name", Color.TEAL.name());
        check("enum value of", Color.valueOf("CRIMSON").toString());
        check("record", new Pair(base, 2).toString());
        Throwable thrown = new IllegalStateException("thrown " + args.length);
        check("message", thrown.getMessage());
        check("throwable", thrown.toString());
        StackTraceElement frame = thrown.getStackTrace()[0];
        check("frame class", frame.getClassName());
        check("frame method", frame.getMethodName());
        check("frame file", frame.getFileName());
        check("frame", frame.toString());
        try {
            Object number = "x";
            check("unreached", ((Integer) number).toString());
        } catch (ClassCastException e) {
            check("caught class", e.getClass().getName());
        }
        try {
            int[] one = new int[1];
            check("unreached", "x" + one[args.length + 2]);
        } catch (ArrayIndexOutOfBoundsException e) {
            check("index message", e.getMessage());
        }
        check("property", System.getProperty("line.separator"));
        check("environment", System.getenv("STORED_HASH"));
        for (String arg : args) {
            check("argument", arg);
        }
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            check("line", line);
        }
        String made = new String("a literal".toCharArray());
        check("intern of a literal", made.intern());
        String fresh = text(30, 99);
        fresh.hashCode();
        check("intern of a new string", fresh.intern());
    }

    static int switched(String s) {
        switch (s) {
            case "alpha":
                return 1;
            case "beta":
                return 2;
            case "":
                return 3;
            case "f5a5a608":
                return 4;
            default:
                return 0;
        }
    }

    static int nullHash(String s) {
        try {
            return s.hashCode();
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
            return -1;
        }
    }

    public static void main(String[] args) throws IOException {
        sources(args);
        System.gc();
        for (int i = 0; i < kept.size(); i++) {
            String s = kept.get(i);
            if (s.hashCode() != hashes.get(i) || byHand(s) != hashes.get(i)) {
                System.out.println("WRONG after a collection " + names.get(i));
            }
            System.out.println(names.get(i) + " " + s.hashCode());
        }

        // A freed string's memory holds later strings, which must not take its hash.
        for (int round = 0; round < 20; round++) {
            for (int i = 0; i < 50; i++) {
                String dropped = text(1 + i % 24, round * 100 + i);
                if (dropped.hashCode() != byHand(dropped)) {
                    System.out.println("WRONG reused " + round + " " + i);
                }
            }
            System.gc();
        }

        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < 200; i++) {
            map.put("key" + i, i);
        }
        int sum = 0;
        for (int i = 0; i < 200; i++) {
            sum += map.get("key" + i);
        }
        System.out.println("sum " + sum);
        for (String s : new String[] {"alpha", "beta", "", "f5a5a608", "gamma"}) {
            System.out.println(switched(s) + " " + switched(new String(s.toCharArray())));
        }
        System.out.println(nullHash(null) + " " + nullHash("n"));
    }
}
