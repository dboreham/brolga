import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Vector;

// Arrays, Objects, System.arraycopy, Class.cast, Object.clone and Enum.getDeclaringClass.
public class UtilArraysObjects {
    enum Planet {
        MERCURY, VENUS {
            @Override
            String describe() {
                return "hot";
            }
        };

        String describe() {
            return "plain";
        }
    }

    record Item(String name, int rank) {}

    static final class Sheep implements Cloneable {
        int legs = 4;
        String name;
        int[] wool = {1, 2};

        Sheep(String name) {
            this.name = name;
        }

        @Override
        public Sheep clone() throws CloneNotSupportedException {
            return (Sheep) super.clone();
        }
    }

    static final class Rock {
        Object copy() throws CloneNotSupportedException {
            return super.clone();
        }
    }

    static void t(String label, Runnable r) {
        try {
            r.run();
            System.out.println(label + ": ok");
        } catch (NullPointerException e) {
            System.out.println(label + ": " + e.getClass().getName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e);
        }
    }

    static void copy(Object src, int sp, Object dst, int dp, int n) {
        t("arraycopy " + sp + " " + dp + " " + n, () -> System.arraycopy(src, sp, dst, dp, n));
    }

    static void arrays() {
        int[] ints = {5, -3, 9, 0, 9, 2, -8};
        int[] sorted = ints.clone();
        Arrays.sort(sorted);
        System.out.println(Arrays.toString(sorted) + " " + Arrays.binarySearch(sorted, 9) + " " + Arrays.binarySearch(sorted, 1) + " " + Arrays.binarySearch(sorted, -100));
        Arrays.sort(ints, 2, 5);
        System.out.println(Arrays.toString(ints) + " " + Arrays.hashCode(ints) + " " + Arrays.equals(ints, ints.clone()) + " " + Arrays.equals(ints, sorted));
        double[] ds = {3.5, Double.NaN, -0.0, 0.0, -1.0, Double.NEGATIVE_INFINITY, 0.0};
        Arrays.sort(ds);
        System.out.println(Arrays.toString(ds) + " " + Arrays.binarySearch(ds, 0.0) + " " + Arrays.binarySearch(ds, Double.NaN));
        float[] fs = {1f, -0f, Float.NaN, 0f, -2f};
        Arrays.sort(fs);
        System.out.println(Arrays.toString(fs) + " " + Arrays.equals(new double[] {Double.NaN}, new double[] {Double.NaN}) + " " + Arrays.equals(new double[] {0.0}, new double[] {-0.0}));
        char[] cs = {'d', 'a', 'c'};
        Arrays.sort(cs);
        long[] ls = {4L, Long.MIN_VALUE, 0L};
        Arrays.sort(ls);
        byte[] bs = {3, -1, 2};
        Arrays.sort(bs);
        short[] ss = {300, -300, 0};
        Arrays.sort(ss);
        boolean[] zs = new boolean[3];
        Arrays.fill(zs, 1, 3, true);
        System.out.println(Arrays.toString(cs) + Arrays.toString(ls) + Arrays.toString(bs) + Arrays.toString(ss) + Arrays.toString(zs) + Arrays.hashCode(zs) + " " + Arrays.hashCode(ls) + " " + Arrays.hashCode(ds) + " " + Arrays.hashCode(cs));
        Item[] items = {new Item("c", 2), new Item("a", 1), new Item("b", 2), new Item("d", 1), new Item("e", 2)};
        Arrays.sort(items, Comparator.comparingInt(Item::rank));
        System.out.println(Arrays.toString(items));
        String[] words = {"pear", "Fig", "apple", "fig"};
        Arrays.sort(words);
        System.out.println(Arrays.toString(words) + " " + Arrays.binarySearch(words, "fig") + " " + Arrays.asList(words).indexOf("pear"));
        Arrays.sort(words, 1, 3, Comparator.reverseOrder());
        System.out.println(Arrays.toString(words));
        Object[] nested = {1, new int[] {2, 3}, new String[] {"x", null}, new Object[] {new long[] {4L}}, null};
        System.out.println(Arrays.deepToString(nested) + " " + Arrays.deepHashCode(nested) + " " + Arrays.deepEquals(nested, nested.clone()) + " " + Arrays.toString((Object[]) null));
        int[] grown = Arrays.copyOf(new int[] {1, 2, 3}, 5);
        String[] shrunk = Arrays.copyOf(new String[] {"a", "b", "c"}, 2);
        Object[] widened = Arrays.copyOf(new Integer[] {7, 8}, 3, Object[].class);
        System.out.println(Arrays.toString(grown) + Arrays.toString(shrunk) + Arrays.toString(widened) + widened.getClass().getSimpleName()
            + Arrays.toString(Arrays.copyOfRange(new int[] {1, 2, 3, 4}, 1, 6)) + Arrays.toString(Arrays.copyOfRange(new String[] {"p", "q", "r"}, 2, 3)));
        Integer[] boxes = new Integer[5];
        Arrays.setAll(boxes, i -> i * i);
        Arrays.fill(boxes, 3, 5, -1);
        long[] longs = new long[4];
        Arrays.setAll(longs, i -> 1L << (i * 20));
        System.out.println(Arrays.toString(boxes) + Arrays.toString(longs) + Arrays.asList(1, 2, 3) + Arrays.stream(new String[] {"s", "t"}).toList());
        System.out.println(Arrays.mismatch(new int[] {1, 2, 3}, new int[] {1, 2, 4}) + " " + Arrays.mismatch(new int[] {1}, new int[] {1}) + " " + Arrays.equals(new int[] {1, 2, 3}, 0, 2, new int[] {1, 2}, 0, 2));
        List<Integer> view = Arrays.asList(boxes);
        view.set(0, 100);
        view.sort(null);
        view.replaceAll(x -> x + 1);
        System.out.println(Arrays.toString(boxes) + " " + view + " " + view.contains(5) + " " + view.hashCode() + " " + view.toArray().length);
    }

    @SuppressWarnings("unchecked")
    static void systemAndClass() {
        int[] i5 = new int[5];
        long[] l5 = new long[5];
        Object[] o5 = {"a", 1, null, "d", "e"};
        String[] s5 = new String[5];
        Integer[] n5 = new Integer[5];
        int[][] ii = new int[3][];
        copy(null, 0, i5, 0, 1);
        copy(i5, 0, null, 0, 1);
        copy("x", 0, i5, 0, 1);
        copy(i5, 0, "x", 0, 1);
        copy(i5, 0, l5, 0, 1);
        copy(o5, 0, i5, 0, 1);
        copy(i5, 0, o5, 0, 1);
        copy(i5, -1, i5, 0, 1);
        copy(i5, 0, i5, -1, 1);
        copy(i5, 0, i5, 0, -1);
        copy(i5, 3, i5, 0, 3);
        copy(i5, 0, i5, 3, 3);
        copy(o5, 3, o5, 0, 3);
        copy(new char[5], 4, new char[5], 0, 2);
        copy(new boolean[2], 0, new char[2], 0, 1);
        copy(o5, 0, s5, 0, 3);
        System.out.println(Arrays.toString(s5));
        copy(o5, 0, n5, 0, 1);
        copy(s5, 0, n5, 0, 1);
        copy(ii, 0, o5, 0, 1);
        copy(o5, 0, ii, 0, 2);
        copy(i5, 5, i5, 0, 0);
        copy(i5, 6, i5, 0, 0);
        // Type mismatch precedes the range checks, even with a zero count.
        copy(i5, -1, l5, -2, 0);
        copy(s5, 0, i5, -1, -1);
        copy(s5, -1, o5, -2, -3);
        copy(o5, 0, s5, -2, -3);
        copy(s5, Integer.MAX_VALUE, o5, 0, 2);
        copy(o5, 0, s5, Integer.MAX_VALUE, 2);
        copy(i5, 1, i5, 1, Integer.MAX_VALUE);
        copy(s5, 5, n5, 5, 0);
        String[] refs = {"x", "y", null, "z"};
        System.arraycopy(refs, 0, refs, 1, 3);
        System.out.println(Arrays.toString(refs));
        System.arraycopy(refs, 1, refs, 0, 3);
        System.out.println(Arrays.toString(refs));
        int[] x = {1, 2, 3, 4, 5};
        System.arraycopy(x, 0, x, 1, 4);
        int[] y = {1, 2, 3, 4, 5};
        System.arraycopy(y, 1, y, 0, 4);
        double[] dd = {1.5, 2.5, 3.5};
        double[] de = new double[4];
        System.arraycopy(dd, 0, de, 1, 3);
        Object[] mixed = new Object[3];
        System.arraycopy(new String[] {"m", "n"}, 0, mixed, 1, 2);
        System.out.println(Arrays.toString(x) + Arrays.toString(y) + Arrays.toString(de) + Arrays.toString(mixed));

        Class<?> numberClass = Number.class;
        Object boxed = 42;
        System.out.println(numberClass.cast(boxed) + " " + String.class.cast(null) + " " + Comparable.class.cast("s") + " " + Object[].class.cast(new String[0]).length);
        t("cast", () -> Integer.class.cast("text"));
        t("cast array", () -> String[].class.cast(new Object[0]));
        t("cast interface", () -> Runnable.class.cast(7));
        System.out.println(Integer.class.getSuperclass().getName() + " " + Object.class.getSuperclass() + " " + Runnable.class.getSuperclass() + " " + int[].class.getSuperclass().getName());
        System.out.println(Planet.VENUS.getDeclaringClass().getSimpleName() + " " + Planet.MERCURY.getDeclaringClass().getSimpleName() + " " + (Planet.VENUS.getClass() == Planet.class) + " " + Planet.VENUS.describe());
    }

    static void clones() {
        try {
            Sheep dolly = new Sheep("dolly");
            Sheep copy = dolly.clone();
            copy.name = "polly";
            copy.wool[0] = 9;
            System.out.println(dolly.name + " " + copy.name + " " + copy.legs + " " + (dolly.wool == copy.wool) + " " + dolly.wool[0] + " " + (copy.getClass() == Sheep.class));
        } catch (CloneNotSupportedException e) {
            System.out.println("unexpected " + e);
        }
        try {
            new Rock().copy();
            System.out.println("rock cloned");
        } catch (CloneNotSupportedException e) {
            System.out.println(e);
        }
        ArrayList<int[]> list = new ArrayList<>(List.of(new int[] {1}));
        @SuppressWarnings("unchecked")
        ArrayList<int[]> listCopy = (ArrayList<int[]>) list.clone();
        listCopy.add(new int[] {2});
        System.out.println(list.size() + " " + listCopy.size() + " " + (list.get(0) == listCopy.get(0)));
    }

    static void objectsAndIterators() {
        System.out.println(Objects.equals("a", "a") + " " + Objects.equals(null, "a") + " " + Objects.hash(1, "a", null) + " " + Objects.hash() + " " + Objects.hashCode(null)
            + " " + Objects.toString(null) + " " + Objects.toString(null, "dflt") + " " + Objects.isNull(null) + " " + Objects.nonNull(1)
            + " " + Objects.compare("a", "b", Comparator.naturalOrder()) + " " + Objects.compare(null, null, Comparator.<String>naturalOrder())
            + " " + Objects.deepEquals(new int[][] {{1}}, new int[][] {{1}}) + " " + Objects.requireNonNullElse(null, "else") + " " + Objects.requireNonNullElseGet(null, () -> "got"));
        t("requireNonNull", () -> Objects.requireNonNull(null));
        t("requireNonNull msg", () -> Objects.requireNonNull(null, "msg"));
        t("requireNonNull supplier", () -> Objects.requireNonNull(null, () -> "sup"));
        t("requireNonNullElse", () -> Objects.requireNonNullElse(null, null));
        t("requireNonNullElseGet", () -> Objects.requireNonNullElseGet(null, () -> null));
        t("checkIndex", () -> Objects.checkIndex(5, 3));
        t("checkFromToIndex", () -> Objects.checkFromToIndex(2, 1, 3));
        t("checkFromIndexSize", () -> Objects.checkFromIndexSize(2, 5, 3));
        t("sort range", () -> Arrays.sort(new int[3], 2, 1));
        t("sort reversed negative", () -> Arrays.sort(new int[3], -1, -2));
        t("sort from", () -> Arrays.sort(new int[3], -1, 2));
        t("fill to", () -> Arrays.fill(new Object[3], 0, 4, "x"));
        t("copyOfRange", () -> Arrays.copyOfRange(new int[3], 2, 1));
        t("copyOfRange from", () -> Arrays.copyOfRange(new int[3], 4, 5));
        t("copyOf negative", () -> Arrays.copyOf(new int[3], -1));
        t("asList add", () -> Arrays.asList(1).add(2));
        t("stream range", () -> Arrays.stream(new String[2], 1, 3));

        Iterator<String> plain = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public String next() {
                return "";
            }
        };
        t("default remove", plain::remove);
        Vector<String> vector = new Vector<>(List.of("e1", "e2"));
        Enumeration<String> en = vector.elements();
        Iterator<String> asIt = en.asIterator();
        StringBuilder sb = new StringBuilder();
        asIt.forEachRemaining(sb::append);
        System.out.println(sb);
        t("enumeration end", () -> vector.elements().asIterator().forEachRemaining(s -> { }));
        t("enumeration past end", () -> {
            Enumeration<String> e = new Vector<String>().elements();
            e.nextElement();
        });

        IdentityHashMap<Item, Integer> ids = new IdentityHashMap<>();
        Item k1 = new Item("key", 0);
        Item k2 = new Item("key", 0);
        ids.put(k1, 1);
        ids.put(k2, 2);
        ids.put(k1, 3);
        System.out.println(ids.size() + " " + ids.get(k1) + " " + ids.get(k2) + " " + ids.get(new Item("key", 0)) + " " + ids.containsKey(k2) + " " + ids.equals(Map.of()));
        Integer big = 1000;
        Integer otherBig = Integer.valueOf(big.intValue() + 1) - 1;
        ids.put(k1, big);
        ids.put(k2, big);
        System.out.println(big.equals(otherBig) + " " + ids.remove(k1, otherBig) + " " + ids.replace(k2, otherBig, 5) + " " + ids.remove(k1, big) + " " + ids.replace(k2, big, 6) + " " + ids.get(k2) + " " + ids.size());
        IdentityHashMap<Item, Integer> same = new IdentityHashMap<>(ids);
        IdentityHashMap<Item, Integer> holdsBig = new IdentityHashMap<>();
        holdsBig.put(k1, big);
        IdentityHashMap<Item, Integer> lookalike = new IdentityHashMap<>();
        lookalike.put(k1, otherBig);
        System.out.println(ids.equals(same) + " " + (ids.hashCode() == same.hashCode()) + " " + lookalike.get(k1).equals(holdsBig.get(k1)) + " " + holdsBig.equals(lookalike)
            + " " + holdsBig.equals(new java.util.HashMap<>(lookalike)) + " " + lookalike.entrySet().equals(holdsBig.entrySet())
            + " " + ids.equals(Map.of(k2, 6)) + " " + same.equals(new java.util.HashMap<>(ids)));
    }

    // Which refusal wins for a range, and copyOfRange where to - from does not fit an int.
    static void ranges() {
        int min = Integer.MIN_VALUE;
        int max = Integer.MAX_VALUE;
        int[][] checked = {{0, 3}, {3, 3}, {2, 1}, {-1, 2}, {-1, -2}, {-2, -1}, {0, 4}, {-1, 4}, {4, 4}, {5, 4},
            {min, 0}, {0, min}, {min, max}, {max, min}, {max, max}};
        for (int[] range : checked) {
            int from = range[0];
            int to = range[1];
            t("fill " + from + " " + to, () -> Arrays.fill(new int[3], from, to, 1));
            t("equals " + from + " " + to, () -> Arrays.equals(new int[3], from, to, new int[3], 0, 0));
            t("stream " + from + " " + to, () -> Arrays.stream(new int[3], from, to));
        }
        int[][] copied = {{2, 1}, {min, 0}, {min, 1}, {-1, max}, {-2, max}, {-max, 2}, {min, min}, {-1, 0}, {-1, -1},
            {max, max}, {max, min}};
        for (int[] range : copied) {
            int from = range[0];
            int to = range[1];
            String at = " copyOfRange " + from + " " + to;
            for (int length : new int[] {0, 1}) {
                t(length + " String" + at, () -> Arrays.copyOfRange(new String[length], from, to));
                t(length + " typed" + at, () -> Arrays.copyOfRange(new String[length], from, to, Object[].class));
                t(length + " boolean" + at, () -> Arrays.copyOfRange(new boolean[length], from, to));
                t(length + " byte" + at, () -> Arrays.copyOfRange(new byte[length], from, to));
                t(length + " char" + at, () -> Arrays.copyOfRange(new char[length], from, to));
                t(length + " short" + at, () -> Arrays.copyOfRange(new short[length], from, to));
                t(length + " int" + at, () -> Arrays.copyOfRange(new int[length], from, to));
                t(length + " long" + at, () -> Arrays.copyOfRange(new long[length], from, to));
                t(length + " float" + at, () -> Arrays.copyOfRange(new float[length], from, to));
                t(length + " double" + at, () -> Arrays.copyOfRange(new double[length], from, to));
            }
        }
    }

    public static void main(String[] args) {
        arrays();
        ranges();
        systemAndClass();
        clones();
        objectsAndIterators();
    }
}
