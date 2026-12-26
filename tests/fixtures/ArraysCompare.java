import java.util.Arrays;
import java.util.Comparator;

public class ArraysCompare {
    static void show(String name, Runnable test) {
        try {
            test.run();
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        System.out.println(Arrays.compare(new boolean[] {false, true}, new boolean[] {false, false}));
        System.out.println(Arrays.compare(new boolean[] {true}, 0, 1, new boolean[] {false}, 0, 1));
        System.out.println(Arrays.compare(new byte[] {-1}, new byte[] {1}));
        System.out.println(Arrays.compare(new byte[] {0, -1}, 1, 2, new byte[] {0, 1}, 1, 2));
        System.out.println(Arrays.compareUnsigned(new byte[] {-1}, new byte[] {1}));
        System.out.println(Arrays.compareUnsigned(new byte[] {0, -1}, 1, 2, new byte[] {0, 1}, 1, 2));
        System.out.println(Arrays.compare(new short[] {-1}, new short[] {1}));
        System.out.println(Arrays.compare(new short[] {0, -1}, 1, 2, new short[] {0, 1}, 1, 2));
        System.out.println(Arrays.compareUnsigned(new short[] {-1}, new short[] {1}));
        System.out.println(Arrays.compareUnsigned(new short[] {0, -1}, 1, 2, new short[] {0, 1}, 1, 2));
        System.out.println(Arrays.compare(new char[] {'a'}, new char[] {'b'}));
        System.out.println(Arrays.compare(new char[] {'x', 'a'}, 1, 2, new char[] {'x', 'b'}, 1, 2));
        System.out.println(Arrays.compare(new int[] {-1}, new int[] {1}));
        System.out.println(Arrays.compare(new int[] {0, -1}, 1, 2, new int[] {0, 1}, 1, 2));
        System.out.println(Arrays.compareUnsigned(new int[] {-1}, new int[] {1}));
        System.out.println(Arrays.compareUnsigned(new int[] {0, -1}, 1, 2, new int[] {0, 1}, 1, 2));
        System.out.println(Arrays.compare(new long[] {-1}, new long[] {1}));
        System.out.println(Arrays.compare(new long[] {0, -1}, 1, 2, new long[] {0, 1}, 1, 2));
        System.out.println(Arrays.compareUnsigned(new long[] {-1}, new long[] {1}));
        System.out.println(Arrays.compareUnsigned(new long[] {0, -1}, 1, 2, new long[] {0, 1}, 1, 2));
        System.out.println(Arrays.compare(new float[] {-0.0f}, new float[] {0.0f}));
        System.out.println(Arrays.compare(new float[] {0, Float.NaN}, 1, 2, new float[] {0, Float.POSITIVE_INFINITY}, 1, 2));
        System.out.println(Arrays.compare(new double[] {-0.0}, new double[] {0.0}));
        System.out.println(Arrays.compare(new double[] {0, Double.NaN}, 1, 2, new double[] {0, Double.POSITIVE_INFINITY}, 1, 2));
        System.out.println(Arrays.compare(new String[] {null}, new String[] {"x"}));
        System.out.println(Arrays.compare(new String[] {"x", "a"}, 1, 2, new String[] {"x", "b"}, 1, 2));
        System.out.println(Arrays.compare(new String[] {"a"}, new String[] {"B"}, String.CASE_INSENSITIVE_ORDER));
        System.out.println(Arrays.compare(new String[] {"x", "a"}, 1, 2, new String[] {"x", "B"}, 1, 2, String.CASE_INSENSITIVE_ORDER));
        String shared = "same";
        System.out.println(Arrays.compare(new String[] {shared}, new String[] {shared}, (left, right) -> 3));
        System.out.println(Arrays.compare(new String[] {"x", shared}, 1, 2,
                new String[] {"y", shared}, 1, 2, (left, right) -> 3));
        System.out.println(Arrays.compare((int[]) null, new int[0]));
        System.out.println(Arrays.compare(new int[0], (int[]) null));
        System.out.println(Arrays.compare((int[]) null, (int[]) null));
        System.out.println(Arrays.compare(new int[0], new int[] {1}));
        System.out.println(Arrays.compare(new int[] {1}, 1, 1, new int[0], 0, 0));
        System.out.println(Arrays.compare(new int[] {1, 2}, 0, 2, new int[] {1}, 0, 1));
        System.out.println(Arrays.compare(new String[] {null}, new String[] {null}, Comparator.nullsLast(String::compareTo)));
        show("range reversed", () -> Arrays.compare(new int[2], 2, 1, new int[2], 0, 1));
        show("range negative", () -> Arrays.compareUnsigned(new byte[2], -1, 1, new byte[2], 0, 1));
        show("range long", () -> Arrays.compare(new String[2], 0, 3, new String[2], 0, 1));
        show("range null", () -> Arrays.compare((int[]) null, 0, 0, new int[0], 0, 0));
        show("second range null", () -> Arrays.compare(new int[0], 0, 0, (int[]) null, 0, 0));
        show("comparator null", () -> Arrays.compare(new String[0], new String[0], null));
        show("comparator range null", () -> Arrays.compare(new String[0], 0, 0, new String[0], 0, 0, null));
        show("comparator before range", () -> Arrays.compare(new String[0], 1, 0, new String[0], 0, 0, null));
        comparatorForms();
    }

    // Each line: what the comparator was asked, then the answer.
    static void comparatorForms() {
        String x = "x";
        String[] a = {x, x, "y"};
        String[] same = a.clone();
        String[] other = {x, new String("x"), "y"};
        String[] longer = {x, x, "y", "z"};
        Comparator<String> apart = (p, q) -> {
            System.out.print(p + "/" + q + " ");
            return 1;
        };
        Comparator<String> alike = (p, q) -> {
            System.out.print(p + "/" + q + " ");
            return 0;
        };
        String[] none = null;
        for (Comparator<String> c : java.util.List.of(apart, alike)) {
            show("eq", () -> System.out.println(Arrays.equals(a, same, c)));
            show("eq self", () -> System.out.println(Arrays.equals(a, a, c)));
            show("eq longer", () -> System.out.println(Arrays.equals(a, longer, c)));
            show("eq null", () -> System.out.println(Arrays.equals(a, none, c) + " " + Arrays.equals(none, none, c)));
            show("eq range", () -> System.out.println(Arrays.equals(a, 0, 3, a, 0, 3, c)));
            show("eq range lengths", () -> System.out.println(Arrays.equals(a, 0, 2, longer, 0, 3, c)));
            show("mm", () -> System.out.println(Arrays.mismatch(a, same, c)));
            show("mm other", () -> System.out.println(Arrays.mismatch(a, other, c)));
            show("mm longer", () -> System.out.println(Arrays.mismatch(a, longer, c)));
            show("mm range", () -> System.out.println(Arrays.mismatch(a, 1, 3, other, 0, 3, c)));
            show("mm range prefix", () -> System.out.println(Arrays.mismatch(a, 0, 2, longer, 0, 4, c)));
        }
        show("eq no comparator", () -> Arrays.equals(none, none, (Comparator<String>) null));
        show("mm no comparator", () -> Arrays.mismatch(a, a, (Comparator<String>) null));
        show("range no comparator", () -> Arrays.equals(a, 2, 1, a, 0, 0, null));
        show("mm range no comparator", () -> Arrays.mismatch(a, 0, 0, a, 0, 0, null));
        show("eq range null a", () -> Arrays.equals(none, 0, 0, a, 0, 0, alike));
        show("mm range null b", () -> Arrays.mismatch(a, 0, 0, none, 0, 0, alike));
        show("range reversed", () -> Arrays.mismatch(a, 2, 1, none, 0, 0, alike));
        show("range past end", () -> Arrays.equals(a, 0, 1, a, 0, 9, alike));
        show("mm null a", () -> Arrays.mismatch(none, a, alike));
        show("mm null b", () -> Arrays.mismatch(a, none, alike));
    }
}
