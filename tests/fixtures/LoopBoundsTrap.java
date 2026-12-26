// A loop that runs one element past its array, for a build whose tests before the loop are wrong.
public class LoopBoundsTrap {
    static void fill(long[] a, int n) {
        for (int i = 0; i < n; i++) {
            a[i] = i;
        }
    }

    public static void main(String[] args) {
        long[] a = new long[4];
        try {
            fill(a, a.length + args.length);
        } catch (ArrayIndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(a[3]);
    }
}
