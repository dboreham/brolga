import java.nio.ByteBuffer;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.CRC32C;
import java.util.zip.Checksum;

/**
 * The values of CRC32, CRC32C and Adler32 over every length up to 300, lengths around the powers of
 * two up to 1 MiB, every offset below 16, and one call against many.
 */
public class ChecksumValues {
    static final int MAX = 1 << 20;

    static byte[] data = new byte[MAX + 64];

    static long fold(long sum, long value) {
        return sum * 1099511628211L + value;
    }

    static long one(Checksum sum, int offset, int length) {
        sum.reset();
        sum.update(data, offset, length);
        return sum.getValue();
    }

    static long inPieces(Checksum sum, int offset, int length, int step) {
        sum.reset();
        int at = offset;
        int end = offset + length;
        int piece = 0;
        while (at < end) {
            int take = Math.min(end - at, piece);
            sum.update(data, at, take);
            at += take;
            piece = (piece + step) % 41;
        }
        return sum.getValue();
    }

    static long byByte(Checksum sum, int offset, int length) {
        sum.reset();
        for (int i = 0; i < length; i++) {
            sum.update(data[offset + i]);
        }
        return sum.getValue();
    }

    /** The three kinds of update taken in turn. */
    static long mixed(Checksum sum, int offset, int length) {
        sum.reset();
        int at = offset;
        int end = offset + length;
        for (int turn = 0; at < end; turn++) {
            int take = Math.min(end - at, turn % 3 == 0 ? 1 : turn % 23 + 2);
            if (turn % 3 == 0) {
                sum.update(data[at]);
            } else if (turn % 3 == 1) {
                sum.update(data, at, take);
            } else {
                sum.update(ByteBuffer.wrap(data, at, take));
            }
            at += take;
        }
        return sum.getValue();
    }

    static void report(String name, Checksum sum) {
        System.out.println(name + " initial " + sum.getValue());
        long all = 0;
        for (int length = 0; length <= 300; length++) {
            long value = one(sum, 0, length);
            all = fold(all, value);
            if (length % 37 == 0 || length < 10) {
                System.out.println(name + " length " + length + " " + Long.toHexString(value));
            }
        }
        System.out.println(name + " lengths 0..300 " + all);
        for (int power = 9; power <= 20; power++) {
            StringBuilder line = new StringBuilder(name + " around 2^" + power + ":");
            for (int delta = -1; delta <= 1; delta++) {
                line.append(' ').append(Long.toHexString(one(sum, 3, (1 << power) + delta)));
            }
            System.out.println(line);
        }
        for (int offset = 0; offset < 16; offset++) {
            long sums = 0;
            for (int length = 0; length <= 40; length++) {
                sums = fold(sums, one(sum, offset, length));
            }
            sums = fold(sums, one(sum, offset, 4097));
            System.out.println(name + " offset " + offset + " " + sums);
        }
        for (int step = 1; step <= 7; step += 2) {
            long whole = one(sum, 5, 20011);
            System.out.println(name + " pieces by " + step + " " + (inPieces(sum, 5, 20011, step) == whole));
        }
        System.out.println(name + " byte by byte " + (byByte(sum, 7, 5000) == one(sum, 7, 5000)));
        System.out.println(name + " mixed calls " + (mixed(sum, 9, 30000) == one(sum, 9, 30000)));
        sum.reset();
        sum.update(data);
        System.out.println(name + " whole array " + Long.toHexString(sum.getValue()));
        sum.update(data, 0, 10);
        System.out.println(name + " carried on " + Long.toHexString(sum.getValue()));
        sum.reset();
        System.out.println(name + " after reset " + sum.getValue());
        sum.update(-1);
        long low = sum.getValue();
        sum.reset();
        sum.update(0x12345ff);
        System.out.println(name + " int takes the low byte " + low + " " + sum.getValue());
    }

    static void known(String name, Checksum sum) {
        byte[] bytes = new byte[32];
        sum.reset();
        sum.update("123456789".getBytes());
        System.out.println(name + " digits " + Long.toHexString(sum.getValue()));
        for (int shape = 0; shape < 4; shape++) {
            for (int i = 0; i < 32; i++) {
                bytes[i] = (byte) (shape == 0 ? 0 : shape == 1 ? 0xff : shape == 2 ? i : 31 - i);
            }
            sum.reset();
            sum.update(bytes);
            System.out.println(name + " shape " + shape + " " + Long.toHexString(sum.getValue()));
        }
    }

    /** No bytes leave the value alone, and only the low eight bits of an int count. */
    static void carried(String name, Checksum sum) {
        sum.reset();
        sum.update(data, 0, 21);
        sum.update(data, data.length, 0);
        System.out.println(name + " after nothing " + Long.toHexString(sum.getValue()));
        long all = 0;
        for (int b = -256; b < 512; b++) {
            sum.reset();
            sum.update(data, 0, 5);
            sum.update(b);
            all = fold(all, sum.getValue());
        }
        System.out.println(name + " every int " + all);
    }

    /** Runs of 0xFF make the second Adler-32 sum grow as fast as it can. */
    static void longRuns() {
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) 0xff;
        }
        Adler32 sum = new Adler32();
        int[] lengths = {255, 256, 257, 3853, 3854, 3855, 3856, 5551, 5552, 5553, 7708, 7709, 65520, 65521, 65522, MAX};
        for (int length : lengths) {
            System.out.println("Adler32 ff x" + length + " " + Long.toHexString(one(sum, 0, length)));
        }
        // Both sums start high and the next call is a long one.
        for (int head = 250; head <= 260; head++) {
            sum.reset();
            sum.update(data, 0, head);
            sum.update(data, 0, 3854 * 3);
            System.out.println("Adler32 ff after " + head + " " + Long.toHexString(sum.getValue()));
        }
        sum.reset();
        for (int i = 0; i < 200000; i++) {
            sum.update(0xff);
        }
        System.out.println("Adler32 ff one at a time " + Long.toHexString(sum.getValue()));
        System.out.println("CRC32 ff " + Long.toHexString(one(new CRC32(), 1, MAX)));
        System.out.println("CRC32C ff " + Long.toHexString(one(new CRC32C(), 1, MAX)));
    }

    public static void main(String[] args) {
        long state = 0x9e3779b97f4a7c15L;
        for (int i = 0; i < data.length; i++) {
            state ^= state << 13;
            state ^= state >>> 7;
            state ^= state << 17;
            data[i] = (byte) state;
        }
        report("CRC32", new CRC32());
        report("CRC32C", new CRC32C());
        report("Adler32", new Adler32());
        known("CRC32", new CRC32());
        known("CRC32C", new CRC32C());
        known("Adler32", new Adler32());
        carried("CRC32", new CRC32());
        carried("CRC32C", new CRC32C());
        longRuns();
    }
}
