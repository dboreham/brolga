import java.util.zip.CRC32;
import java.util.zip.CRC32C;
import java.util.zip.Checksum;

/** CRC32 and CRC32C over 64 KiB many times; prints bytes per nanosecond. */
public class CrcSpeed {
    static void time(String name, Checksum sum, byte[] data, int offset, int length) {
        int rounds = 8000;
        long start = System.nanoTime();
        for (int i = 0; i < rounds; i++) {
            sum.update(data, offset, length);
        }
        long took = System.nanoTime() - start;
        System.out.println(name + " " + Long.toHexString(sum.getValue()) + " " + (double) length * rounds / took);
    }

    public static void main(String[] args) {
        byte[] data = new byte[65536 + 64];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 131 + (i >>> 7));
        }
        for (int pass = 0; pass < 3; pass++) {
            time("CRC32", new CRC32(), data, 1 + args.length, 65536 - args.length);
            time("CRC32C", new CRC32C(), data, 1 + args.length, 65536 - args.length);
        }
    }
}
