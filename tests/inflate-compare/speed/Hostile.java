import deflate.Bits;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes hostile files that Speed reads: about 10 MB of tiny dynamic blocks that hold no data, so
 * the time goes into reading code lengths and building tables. usage: Hostile DIR
 *
 * <p>"shortest" has the shortest header a dynamic block can use here, which gives the most table
 * builds for each byte. "large" has short headers whose two codes need a second level, which
 * gives the most table entries for each byte.
 */
public class Hostile {
    static final int SIZE = 10_000_000;

    private static final int[] ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    /** A dynamic block that holds only its end. The code for the lengths has {@code lengthCode}. */
    static void block(Bits b, boolean last, int[] lengthCode, int[] literal, int[] distance) {
        b.put(last ? 1 : 0, 1).put(2, 2);
        int count = 19;
        while (lengthCode[ORDER[count - 1]] == 0) count--;
        b.put(literal.length - 257, 5).put(distance.length - 1, 5).put(count - 4, 4);
        for (int i = 0; i < count; i++) b.put(lengthCode[ORDER[i]], 3);
        int[] codes = Bits.codes(lengthCode);
        int[] all = new int[literal.length + distance.length];
        System.arraycopy(literal, 0, all, 0, literal.length);
        System.arraycopy(distance, 0, all, literal.length, distance.length);
        for (int i = 0; i < all.length;) {
            int run = 0;
            while (i + run < all.length && run < 138 && all[i + run] == 0) run++;
            if (run >= 11) {
                b.code(codes[18], lengthCode[18]).put(run - 11, 7);
                i += run;
            } else {
                b.code(codes[all[i]], lengthCode[all[i]]);
                i++;
            }
        }
        b.code(Bits.codes(literal)[256], literal[256]);
    }

    static void write(Path dir, String name, int[] lengthCode, int[] literal, int[] distance) throws IOException {
        Bits one = new Bits();
        int bits = 0;
        // Eight blocks fill a whole number of bytes, so the eight can be repeated as bytes.
        for (int i = 0; i < 8; i++) block(one, false, lengthCode, literal, distance);
        byte[] eight = one.toBytes();
        Bits end = new Bits();
        block(end, true, lengthCode, literal, distance);
        byte[] last = end.toBytes();
        int times = SIZE / eight.length;

        byte[] deflate = new byte[times * eight.length + last.length];
        for (int i = 0; i < times; i++) System.arraycopy(eight, 0, deflate, i * eight.length, eight.length);
        System.arraycopy(last, 0, deflate, times * eight.length, last.length);

        // zlib: the header, the blocks and the Adler-32 of nothing
        byte[] zlib = new byte[deflate.length + 6];
        zlib[0] = 0x78;
        zlib[1] = (byte) 0x9c;
        System.arraycopy(deflate, 0, zlib, 2, deflate.length);
        zlib[zlib.length - 1] = 1;
        Files.write(dir.resolve(name + ".zlib"), zlib);

        // gzip: the header, the blocks, and a CRC-32 and a length of zero
        byte[] gzip = new byte[deflate.length + 18];
        gzip[0] = 31;
        gzip[1] = (byte) 139;
        gzip[2] = 8;
        System.arraycopy(deflate, 0, gzip, 10, deflate.length);
        Files.write(dir.resolve(name + ".gzip"), gzip);

        System.out.println(name + ": " + (times * 8 + 1) + " blocks, " + deflate.length + " bytes of deflate");
    }

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);

        // Only the end of the block has a code, and there is no distance code.
        int[] lengthCode = new int[19];
        lengthCode[18] = 1;
        lengthCode[0] = 2;
        lengthCode[1] = 2;
        int[] literal = new int[257];
        literal[256] = 1;
        write(dir, "shortest", lengthCode, literal, new int[1]);

        // Codes of 1 to 15 bits, the longest twice: 16 symbols, which are the fewest that reach 15.
        lengthCode = new int[19];
        lengthCode[18] = 4;
        for (int i = 1; i <= 15; i++) lengthCode[i] = 4;
        literal = new int[257];
        literal[256] = 1;
        for (int i = 0; i < 15; i++) literal[241 + i] = Math.min(2 + i, 15);
        int[] distance = new int[16];
        for (int i = 0; i < 16; i++) distance[i] = Math.min(1 + i, 15);
        write(dir, "large", lengthCode, literal, distance);
    }
}
