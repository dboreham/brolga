import java.util.Locale;

/**
 * Setting the default does not read the environment, so it works on a heap too full for the
 * read, here of a locale with a very long variant.
 */
public class LocaleSetFirstWithoutRoom {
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
        Locale.setDefault(Locale.ROOT);
        System.out.println((int) "I".toLowerCase().charAt(0));
        System.out.println(Locale.getDefault() == Locale.ROOT);
        System.out.println(Locale.getDefault(Locale.Category.FORMAT) == Locale.ROOT);
        Locale.setDefault(Locale.of("tr", "TR"));
        System.out.println((int) "I".toLowerCase().charAt(0));
        System.out.println(Locale.getDefault());
        System.out.println(HELD[0].length);
    }
}
