public class ReserveLargeProgress {
    static byte[][] held = new byte[8192][];
    static int used;
    static long sink;

    static void deep(int depth) {
        if (depth == 0) {
            while (true) {
                held[used] = new byte[8192];
                used++;
            }
        } else {
            deep(depth - 1);
            sink += depth;
        }
    }

    public static void main(String[] args) {
        int caught = 0;
        while (caught < 64) {
            try {
                deep(1024);
            } catch (OutOfMemoryError error) {
                caught++;
            }
        }
        long sum = 0;
        for (int i = 0; i < used; i++) {
            sum += held[i].length;
        }
        held = null;
        System.gc();
        System.out.println(caught + " " + (sum != 0) + " " + sink);
    }
}
