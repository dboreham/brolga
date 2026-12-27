// Runs with no maximum heap under an address space limit, so the system allocator refuses
// memory instead. The allocation that is refused first collects; once nothing is left, the
// errors and the implicit exceptions are still built and caught.
public class SystemMemoryLimit {
    static Object sink;
    static Object keep;
    static Object nul;
    static int zero;
    static int[] one = new int[1];
    static Object[] strings = new String[1];
    static Object incompatible = new Object();

    static class Failed {
        static int value = Integer.parseInt("not a number");
    }

    static void sink(Object o) {
        sink = o;
    }

    public static void main(String[] args) {
        // A huge allocation fails partway and leaves its rows as garbage. The next allocation
        // collects them instead of failing.
        try {
            sink = new int[100000][100000];
            System.out.println("allocated");
        } catch (OutOfMemoryError e) {
            sink = null;
            System.out.println("caught " + e.getMessage());
        }
        try {
            long[] ok = new long[1 << 16];
            System.out.println("after " + ok.length);
        } catch (OutOfMemoryError e) {
            System.out.println("after: OOM");
        }

        try {
            sink(Failed.value);
        } catch (Throwable failure) {
            // Later uses must report the failed initialization, including on a full heap.
        }

        // Memory filled with live objects of shrinking sizes, then implicit exceptions with
        // nothing left. Which error each one is differs from the JVM on a full heap; that each
        // is caught does not.
        int[] sizes = {1 << 20, 1 << 16, 1 << 12, 1 << 8, 1 << 4};
        int filled = 0;
        for (int size : sizes) {
            while (true) {
                try {
                    Object[] node = new Object[2];
                    node[0] = keep;
                    keep = node;
                    node[1] = new byte[size];
                } catch (OutOfMemoryError e) {
                    filled++;
                    break;
                }
            }
        }
        int caught = 0;
        for (int k = 0; k < 400; k++) {
            try {
                switch (k % 7) {
                    case 0 -> nul.hashCode();
                    case 1 -> sink(new int[1][zero - 1]);
                    case 2 -> sink((Integer) (Object) "s");
                    case 3 -> sink(1 / zero);
                    case 4 -> sink(one[zero + 1]);
                    case 5 -> strings[zero] = incompatible;
                    default -> sink(Failed.value);
                }
            } catch (RuntimeException | OutOfMemoryError | NoClassDefFoundError e) {
                caught++;
            }
        }
        keep = null;
        System.out.println("filled " + filled + ", caught " + caught);
    }
}
