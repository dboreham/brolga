import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** Finite-heap allocation paths, all array element kinds and the first allocation on a task. */
public class MappedHeapPaths {
    static Object retained;
    static final class Node {
        long value;
        Node next;
    }

    static void arrays(int length) {
        boolean[] z = new boolean[length];
        byte[] b = new byte[length];
        char[] c = new char[length];
        short[] s = new short[length];
        int[] i = new int[length];
        long[] j = new long[length];
        float[] f = new float[length];
        double[] d = new double[length];
        Object[] a = new Object[length];
        if (length > 0) {
            z[length - 1] = true;
            b[length - 1] = 7;
            c[length - 1] = 'x';
            s[length - 1] = 23;
            i[length - 1] = 31;
            j[length - 1] = 47;
            f[length - 1] = 3.5f;
            d[length - 1] = 7.5;
            a[length - 1] = "kept";
        }
        Object[] clones = {z.clone(), b.clone(), c.clone(), s.clone(), i.clone(),
                j.clone(), f.clone(), d.clone(), a.clone()};
        retained = clones;
        System.gc();
        System.out.println("arrays " + length + " " + clones.length + " "
                + (a.length == 0 || ((Object[]) clones[8])[length - 1] == a[length - 1]));
        if (length > 0) {
            int at = length - 1;
            System.out.println("values " + ((boolean[]) clones[0])[at] + " "
                    + ((byte[]) clones[1])[at] + " " + ((char[]) clones[2])[at] + " "
                    + ((short[]) clones[3])[at] + " " + ((int[]) clones[4])[at] + " "
                    + ((long[]) clones[5])[at] + " " + ((float[]) clones[6])[at] + " "
                    + ((double[]) clones[7])[at]);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("literal " + "mapped-heap-literal");
        for (int length : new int[] {0, 1, 511, 1024, 4097}) {
            arrays(length);
        }
        Node chain = null;
        for (int n = 0; n < 32; n++) {
            Node node = new Node();
            node.value = n;
            node.next = chain;
            chain = node;
        }
        retained = chain;
        System.gc();
        long sum = 0;
        for (Node node = chain; node != null; node = node.next) {
            sum += node.value;
        }
        System.out.println("objects " + sum);
        retained = new int[17][33];
        System.gc();
        System.out.println("multi " + ((int[][]) retained)[16].length);
        String value = new String(new char[] {'m', '\u03bb', 'p'}).intern();
        System.gc();
        System.out.println("intern " + (value == "m\u03bbp"));
        System.out.println("class " + (value.getClass() == String.class));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(ValueLayout.JAVA_LONG, 128);
            segment.set(ValueLayout.JAVA_LONG, 0, 123456789L);
            System.gc();
            System.out.println("native owner " + segment.get(ValueLayout.JAVA_LONG, 0));
        }
        Thread thread = Thread.startVirtualThread(() -> {
            byte[] first = new byte[4097];
            first[4096] = 29;
            System.gc();
            System.out.println("task first " + first[4096]);
        });
        thread.join();
        retained = null;
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        long headroom = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory();
        System.out.println("headroom " + (headroom >= 0 && headroom <= runtime.maxMemory()));
    }
}
