import java.net.IDN;
import java.util.Random;

/**
 * 100,000 names from a fixed seed, or the number the argument gives, converted there and back,
 * and the results compared by a checksum for each tenth. The characters are of Unicode 3.2 in both directions of text,
 * with what Nameprep maps, composes, reorders, deletes and refuses.
 */
public class IdnRoundTrips {
    /** Cut where a character is newer than 3.2 and has a direction now (IdnDifferences). */
    private static final int[][] RANGES = {
        {'a', 'z'}, {'a', 'z'}, {'A', 'Z'}, {'0', '9'}, {'-', '.'}, {' ', '/'}, {0xa0, 0x17f}, {0x300, 0x345},
        {0x38e, 0x3a1}, {0x3a3, 0x3ce}, {0x400, 0x45f}, {0x5d0, 0x5ea}, {0x621, 0x63a}, {0x640, 0x669},
        {0x915, 0x93a}, {0x93c, 0x94d}, {0xb3e, 0xb44}, {0xb47, 0xb48}, {0x1100, 0x1159}, {0x115f, 0x11a2},
        {0x11a8, 0x11c2}, {0x1e00, 0x1e9b}, {0x1ea0, 0x1ef9}, {0x2000, 0x2064}, {0x2100, 0x2130},
        {0x3002, 0x3002}, {0x3041, 0x3096}, {0x3099, 0x30ff}, {0x4e00, 0x9fa5}, {0xac00, 0xd7a3}, {0xf900, 0xfa2d},
        {0xfb00, 0xfb06}, {0xfe00, 0xfe19}, {0xfe20, 0xfe52}, {0xfe76, 0xfefc}, {0xfeff, 0xfeff}, {0xff01, 0xff61},
        {0x1d400, 0x1d454}, {0x20000, 0x2a6d6}, {0x2f800, 0x2fa1d},
    };

    public static void main(String[] args) {
        int count = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;
        Random random = new Random(863);
        long checksum = 0;
        int converted = 0;
        int back = 0;
        for (int i = 1; i <= count; i++) {
            String name = name(random);
            int flag = random.nextInt(4);
            String ascii;
            try {
                ascii = IDN.toASCII(name, flag);
                converted++;
            } catch (IllegalArgumentException e) {
                ascii = e.getMessage();
                checksum = add(checksum, IDN.toUnicode(name, flag));
                checksum = add(checksum, ascii);
                ascii = null;
            }
            if (ascii != null) {
                String text = IDN.toUnicode(ascii, flag);
                try {
                    if (IDN.toASCII(text, flag).equalsIgnoreCase(ascii)) {
                        back++;
                    }
                } catch (IllegalArgumentException e) {
                    // A dot that Nameprep made, as of U+2024, can leave an empty label.
                    checksum = add(checksum, e.getMessage());
                }
                checksum = add(add(add(checksum, ascii), text), IDN.toUnicode(name, flag));
            }
            if (i % (count / 10) == 0) {
                System.out.println(i + " " + converted + " " + back + " " + checksum);
            }
        }
    }

    private static String name(Random random) {
        StringBuilder name = new StringBuilder();
        int labels = 1 + random.nextInt(3);
        for (int l = 0; l < labels; l++) {
            if (l > 0) {
                name.append('.');
            }
            // Mostly of one or two ranges, so that the rules for both directions can hold.
            int[] first = RANGES[random.nextInt(RANGES.length)];
            int[] second = random.nextInt(3) == 0 ? RANGES[random.nextInt(RANGES.length)] : first;
            int length = 1 + random.nextInt(random.nextInt(20) == 0 ? 70 : 10);
            for (int i = 0; i < length; i++) {
                int[] range = random.nextBoolean() ? first : second;
                name.appendCodePoint(range[0] + random.nextInt(range[1] - range[0] + 1));
            }
        }
        return name.toString();
    }

    private static long add(long checksum, String s) {
        for (int i = 0; i < s.length(); i++) {
            checksum = checksum * 31 + s.charAt(i);
        }
        return checksum * 31 + 1;
    }
}
