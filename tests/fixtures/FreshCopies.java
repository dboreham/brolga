import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Arrays and strings that are made and filled at once: {@code copyOf}, {@code copyOfRange},
 * {@code clone}, {@code toCharArray}, {@code repeat} and the string copies, with every way they
 * fail, and {@code System.arraycopy} of nothing, one and several elements.
 */
public class FreshCopies {
    static Object kept;

    static void attempt(String name, Supplier<Object> action) {
        try {
            Object result = action.get();
            System.out.println(name + " -> " + show(result));
        } catch (RuntimeException | OutOfMemoryError e) {
            System.out.println(name + " threw " + e.getClass().getName() + ": " + message(e));
        }
    }

    // A helpful NullPointerException names a local of the library, which differs.
    static String message(Throwable e) {
        return e instanceof NullPointerException ? "" : e.getMessage();
    }

    static String show(Object o) {
        return switch (o) {
            case null -> "null";
            case int[] a -> "int[] " + Arrays.toString(a);
            case byte[] a -> "byte[] " + Arrays.toString(a);
            case char[] a -> "char[] " + Arrays.toString(a);
            case short[] a -> "short[] " + Arrays.toString(a);
            case long[] a -> "long[] " + Arrays.toString(a);
            case float[] a -> "float[] " + Arrays.toString(a);
            case double[] a -> "double[] " + Arrays.toString(a);
            case boolean[] a -> "boolean[] " + Arrays.toString(a);
            case Object[] a -> a.getClass().getSimpleName() + " " + Arrays.toString(a);
            default -> o.toString();
        };
    }

    static void copy(String name, Object src, int from, Object dst, int to, int length) {
        attempt(name, () -> {
            System.arraycopy(src, from, dst, to, length);
            return dst;
        });
    }

    static void arraycopies() {
        int[] ints = {1, 2, 3};
        long[] longs = {4, 5};
        Object[] objects = {"a", 7};
        String[] strings = {"s", "t"};
        Object text = "not an array";
        // Every length that skips or takes the call, against every way it can fail.
        for (int length : new int[] {0, 1, -1}) {
            copy("null src " + length, null, 0, ints, 0, length);
            copy("null dst " + length, ints, 0, null, 0, length);
            copy("both null " + length, null, 0, null, 0, length);
            copy("src not array " + length, text, 0, ints, 0, length);
            copy("dst not array " + length, ints, 0, text, 0, length);
            copy("neither array " + length, text, 0, text, 0, length);
            copy("primitive kinds " + length, ints, 0, longs, 0, length);
            copy("primitive to object " + length, ints, 0, objects, 0, length);
            copy("object to primitive " + length, objects, 0, ints, 0, length);
            copy("objects to strings " + length, objects, 0, strings.clone(), 0, length);
            copy("strings to objects " + length, strings, 0, objects.clone(), 0, length);
        }
        for (int from : new int[] {-1, 0, 2, 3, 4, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            for (int length : new int[] {0, 1}) {
                copy("src " + from + " length " + length, ints, from, new int[3], 0, length);
                copy("dst " + from + " length " + length, ints, 0, new int[3], from, length);
                copy("strings " + from + " length " + length, strings, from, new String[2], 0, length);
            }
        }
        copy("empty arrays", new int[0], 0, new int[0], 0, 0);
        copy("overlap", new int[] {1, 2, 3, 4}, 0, ints, 0, 3);
        int[] same = {1, 2, 3, 4};
        copy("same array", same, 0, same, 1, 3);
    }

    static void copies() {
        for (int n : new int[] {-1, 0, 2, 3, 5}) {
            attempt("copyOf int " + n, () -> Arrays.copyOf(new int[] {1, 2, 3}, n));
            attempt("copyOf byte " + n, () -> Arrays.copyOf(new byte[] {1, 2, 3}, n));
            attempt("copyOf char " + n, () -> Arrays.copyOf(new char[] {'a', 'b', 'c'}, n));
            attempt("copyOf short " + n, () -> Arrays.copyOf(new short[] {1, 2, 3}, n));
            attempt("copyOf long " + n, () -> Arrays.copyOf(new long[] {1, 2, 3}, n));
            attempt("copyOf float " + n, () -> Arrays.copyOf(new float[] {1, 2, 3}, n));
            attempt("copyOf double " + n, () -> Arrays.copyOf(new double[] {1, 2, 3}, n));
            attempt("copyOf boolean " + n, () -> Arrays.copyOf(new boolean[] {true, true, true}, n));
            attempt("copyOf String " + n, () -> Arrays.copyOf(new String[] {"a", "b", "c"}, n));
            attempt("copyOf to Object " + n,
                    () -> Arrays.copyOf(new String[] {"a", "b", "c"}, n, Object[].class));
            attempt("copyOf to Integer " + n,
                    () -> Arrays.copyOf(new Object[] {1, 2, "c"}, n, Integer[].class));
        }
        attempt("copyOf null int", () -> Arrays.copyOf((int[]) null, 1));
        attempt("copyOf null int negative", () -> Arrays.copyOf((int[]) null, -1));
        attempt("copyOf null object", () -> Arrays.copyOf((Object[]) null, 1));
        attempt("copyOf null object negative", () -> Arrays.copyOf((Object[]) null, -1));
        int[][] ranges = {
            {0, 0}, {0, 3}, {1, 2}, {1, 6}, {3, 3}, {3, 5}, {4, 4}, {4, 6}, {-1, 2}, {-1, -1},
            {2, 1}, {Integer.MIN_VALUE, Integer.MAX_VALUE}, {-2, Integer.MAX_VALUE}
        };
        for (int[] range : ranges) {
            int from = range[0];
            int to = range[1];
            String name = " " + from + ".." + to;
            attempt("range int" + name, () -> Arrays.copyOfRange(new int[] {1, 2, 3}, from, to));
            attempt("range byte" + name, () -> Arrays.copyOfRange(new byte[] {1, 2, 3}, from, to));
            attempt("range char" + name,
                    () -> Arrays.copyOfRange(new char[] {'a', 'b', 'c'}, from, to));
            attempt("range String" + name,
                    () -> Arrays.copyOfRange(new String[] {"a", "b", "c"}, from, to));
        }
        attempt("range null", () -> Arrays.copyOfRange((long[]) null, 0, 1));
        attempt("range null reversed", () -> Arrays.copyOfRange((long[]) null, 1, 0));
        attempt("range null object", () -> Arrays.copyOfRange((Object[]) null, 0, 1));
        attempt("clone", () -> new String[] {"x", null}.clone());
        attempt("clone empty", () -> new short[0].clone());
        attempt("clone null", () -> ((int[]) kept).clone());
    }

    static void strings() {
        String[] texts = {"", "a", "ab", "abcde", "héllo\uD83D\uDE00"};
        for (String text : texts) {
            attempt("toCharArray", () -> text.toCharArray());
            for (int count : new int[] {-1, 0, 1, 2, 3, 7}) {
                attempt("repeat " + text + " " + count, () -> text.repeat(count));
            }
        }
        attempt("toCharArray null", () -> ((String) kept).toCharArray());
        for (int length : new int[] {1, 2, 3, 5, 100, 2047, 2048, 2049}) {
            String unit = "abcdefghij".repeat(300).substring(0, length);
            for (int count : new int[] {2, 3, 5, 1000, 4097}) {
                String long1 = unit.repeat(count);
                StringBuilder expected = new StringBuilder();
                for (int i = 0; i < count && expected.length() < 100_000; i++) {
                    expected.append(unit);
                }
                if (long1.length() != length * count
                        || !long1.startsWith(expected.toString())
                        || !long1.endsWith(unit)) {
                    System.out.println("wrong repeat " + length + " " + count);
                }
            }
            System.out.println("repeat " + length + " " + unit.repeat(9).hashCode());
        }
    }

    // Lengths around those where compiled code hands a primitive copy to the runtime: 64 bytes of
    // elements, and 48 units for toCharArray.
    static void limits() {
        int[] lengths = {0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 47, 48, 49, 63, 64, 65};
        for (int n : lengths) {
            for (int source : new int[] {5, 70}) {
                byte[] bytes = new byte[source];
                char[] chars = new char[source];
                short[] shorts = new short[source];
                int[] ints = new int[source];
                long[] longs = new long[source];
                float[] floats = new float[source];
                double[] doubles = new double[source];
                boolean[] booleans = new boolean[source];
                for (int i = 0; i < source; i++) {
                    bytes[i] = (byte) (i + 1);
                    chars[i] = (char) ('A' + i);
                    shorts[i] = (short) (i + 1);
                    ints[i] = i + 1;
                    longs[i] = i + 1;
                    floats[i] = i + 1;
                    doubles[i] = i + 1;
                    booleans[i] = true;
                }
                int from = 3;
                System.out.println(n + " of " + source + ": "
                        + Arrays.hashCode(Arrays.copyOf(bytes, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(chars, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(shorts, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(ints, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(longs, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(floats, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(doubles, n)) + " "
                        + Arrays.hashCode(Arrays.copyOf(booleans, n)));
                System.out.println("range " + n + ": "
                        + Arrays.hashCode(Arrays.copyOfRange(bytes, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(chars, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(shorts, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(ints, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(longs, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(floats, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(doubles, from, from + n)) + " "
                        + Arrays.hashCode(Arrays.copyOfRange(booleans, from, from + n)));
            }
            String text = "abcdefghij".repeat(7).substring(0, n);
            System.out.println("chars " + n + ": " + new String(text.toCharArray()));
            // Long and short copies that fail: from outside the array, and no array.
            attempt("range from past " + n, () -> Arrays.copyOfRange(new long[2], 3, 3 + n));
            attempt("range from negative " + n, () -> Arrays.copyOfRange(new long[2], -1, n));
            attempt("range null " + n, () -> Arrays.copyOfRange((long[]) null, -1, n));
            attempt("copy null " + n, () -> Arrays.copyOf((byte[]) null, n));
        }
        attempt("copy null huge", () -> Arrays.copyOf((int[]) null, Integer.MAX_VALUE));
        attempt("range null huge negative",
                () -> Arrays.copyOfRange((int[]) null, -1, Integer.MAX_VALUE - 1));
    }

    static void lists() {
        ArrayList<String> list = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            list.add("e" + i);
            if (i % 17 == 0) {
                System.out.println(list.toArray().length + " " + list.clone().hashCode());
            }
        }
        list.addAll(1, List.of("x", "y", "z"));
        list.removeLast();
        System.out.println(Arrays.toString(list.toArray()));
    }

    // Copies of every size class and past them, made while earlier ones die, so that each one
    // lands on memory that held something else.
    static void churn() {
        long check = 0;
        Object[] live = new Object[16];
        for (int round = 0; round < 120; round++) {
            int length = (round * 37) % 700;
            if (round % 29 == 0) {
                length = 5000;
            }
            byte[] bytes = new byte[length];
            Arrays.fill(bytes, (byte) round);
            byte[] longer = Arrays.copyOf(bytes, length + 13);
            char[] chars = new char[length];
            Arrays.fill(chars, 'k');
            String string = new String(chars);
            char[] back = string.toCharArray();
            Object[] refs = new Object[length % 50];
            Arrays.fill(refs, string);
            Object[] more = Arrays.copyOf(refs, refs.length + 9);
            for (int i = 0; i < longer.length; i++) {
                check = check * 31 + longer[i];
            }
            for (int i = refs.length; i < more.length; i++) {
                if (more[i] != null) {
                    check = -1;
                }
            }
            check = check * 31 + Arrays.hashCode(back) + Arrays.hashCode(more);
            check = check * 31 + string.substring(length / 3).concat("tail").hashCode();
            check = check * 31 + "ab".repeat(length % 90).hashCode();
            live[round % live.length] = new Object[] {longer, back, more.clone(), bytes.clone()};
        }
        System.out.println(check + " " + live.length);
    }

    public static void main(String[] args) {
        arraycopies();
        copies();
        strings();
        limits();
        lists();
        churn();
    }
}
