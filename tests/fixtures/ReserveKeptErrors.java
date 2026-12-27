public class ReserveKeptErrors {
    static byte[][] held = new byte[8192][];
    static OutOfMemoryError[] errors = new OutOfMemoryError[10000];
    static int used;

    static void fill() {
        while (true) {
            held[used] = new byte[8192];
            used++;
        }
    }

    public static void main(String[] args) {
        int caught = 0;
        while (caught < errors.length) {
            try {
                fill();
            } catch (OutOfMemoryError error) {
                errors[caught++] = error;
            }
        }
        int retained = 0;
        for (OutOfMemoryError error : errors) {
            if (error != null) retained++;
        }
        held = null;
        System.gc();
        System.out.println(caught + " " + retained);
    }
}
