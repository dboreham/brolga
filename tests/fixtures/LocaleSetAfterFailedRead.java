import java.util.Locale;

/**
 * Once reading the default has failed, the plain setter throws, and the case mappings keep the
 * language they had.
 */
public class LocaleSetAfterFailedRead {
    static final byte[][] HELD = new byte[128][];

    /** Leaves less than 64 KB for one more array under a small maximum. The JVM has room for all. */
    static void fillTheHeap() {
        try {
            for (int i = 0; i < HELD.length; i++) {
                HELD[i] = new byte[64 << 10];
            }
        } catch (OutOfMemoryError e) {
            // The heap is full.
        }
    }

    public static void main(String[] args) {
        fillTheHeap();
        System.out.println((int) "I".toLowerCase().charAt(0));
        try {
            Locale.getDefault();
            System.out.println("read");
        } catch (OutOfMemoryError e) {
            System.out.println("out of memory");
        }
        try {
            Locale.setDefault(Locale.of("tr", "TR"));
            System.out.println("set");
        } catch (NoClassDefFoundError e) {
            System.out.println("not set");
        }
        System.out.println((int) "I".toLowerCase().charAt(0));
        System.out.println(HELD[0].length);
    }
}
