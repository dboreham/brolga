import java.util.Arrays;

/** `Arrays.fill` of every element type, at each offset within 16 and lengths on both sides of the
 * point where the library stops looping. */
public class ArraysFill {
    static final int[] LENGTHS = {0, 1, 7, 8, 31, 32, 33, 34, 63, 64, 65, 70, 300};
    static final int SIZE = 340;

    static void ranges() {
        long digest = 0;
        for (int from = 0; from < 17; from++) {
            for (int length : LENGTHS) {
                int to = from + length;
                byte[] b = new byte[SIZE];
                Arrays.fill(b, from, to, (byte) -3);
                boolean[] z = new boolean[SIZE];
                Arrays.fill(z, from, to, true);
                char[] c = new char[SIZE];
                Arrays.fill(c, from, to, '\uBEEF');
                short[] s = new short[SIZE];
                Arrays.fill(s, from, to, (short) -30000);
                int[] i = new int[SIZE];
                Arrays.fill(i, from, to, 0x89ABCDEF);
                long[] j = new long[SIZE];
                Arrays.fill(j, from, to, 0x0123456789ABCDEFL);
                float[] f = new float[SIZE];
                Arrays.fill(f, from, to, -0.0f);
                double[] d = new double[SIZE];
                Arrays.fill(d, from, to, Double.longBitsToDouble(0x7ff0000000000123L));
                String[] o = new String[SIZE];
                Arrays.fill(o, from, to, "v");
                for (int k = 0; k < SIZE; k++) {
                    digest = digest * 31 + b[k];
                    digest = digest * 31 + (z[k] ? 1 : 0);
                    digest = digest * 31 + c[k];
                    digest = digest * 31 + s[k];
                    digest = digest * 31 + i[k];
                    digest = digest * 31 + j[k];
                    digest = digest * 31 + Float.floatToRawIntBits(f[k]);
                    digest = digest * 31 + Double.doubleToRawLongBits(d[k]);
                    digest = digest * 31 + (o[k] == null ? 0 : 1);
                }
            }
            System.out.println(from + " " + digest);
        }
    }

    /** A value read before a fill is not the one read after it. */
    static void reread() {
        int[] a = new int[1000];
        long sum = 0;
        for (int round = 0; round < 5; round++) {
            sum += a[500];
            Arrays.fill(a, round + 1);
            sum = sum * 100 + a[500] + a[0] + a[999];
        }
        System.out.println(sum);
    }

    static void report(Runnable call) {
        try {
            call.run();
            System.out.println("no exception");
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getName() + ": " + (e instanceof NullPointerException ? "" : e.getMessage()));
        }
    }

    static void arguments() {
        int[] a = new int[100];
        int[] missing = null;
        report(() -> Arrays.fill(a, -1, 50, 1));
        report(() -> Arrays.fill(a, 0, 101, 1));
        report(() -> Arrays.fill(a, 60, 50, 1));
        report(() -> Arrays.fill(a, 101, 101, 1));
        report(() -> Arrays.fill(a, Integer.MIN_VALUE, Integer.MAX_VALUE, 1));
        report(() -> Arrays.fill(missing, 1));
        report(() -> Arrays.fill((double[]) null, 0, 0, 1));
        report(() -> Arrays.fill(a, 100, 100, 1));
        System.out.println(Arrays.stream(a).sum());
        Object[] strings = new String[50];
        report(() -> Arrays.fill(strings, Integer.valueOf(1)));
        report(() -> Arrays.fill(strings, 5, 5, Integer.valueOf(1)));
    }

    public static void main(String[] args) {
        ranges();
        reread();
        arguments();
    }
}
