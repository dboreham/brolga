import java.util.zip.CRC32;
import java.util.zip.CRC32C;
import java.util.zip.Checksum;

/**
 * CRC32 and CRC32C against the CRC worked out one bit at a time from its definition: polynomial with
 * its bits reversed, low bit of each byte first, register all ones at the start and complemented at
 * the end.
 */
public class CrcDefinitionProbe {
    static int bitwise(int polynomial, int register, int b) {
        for (int bit = 0; bit < 8; bit++) {
            int out = (register ^ (b >>> bit)) & 1;
            register >>>= 1;
            if (out != 0) {
                register ^= polynomial;
            }
        }
        return register;
    }

    static long reference(int polynomial, byte[] data, int offset, int length) {
        int register = -1;
        for (int i = 0; i < length; i++) {
            register = bitwise(polynomial, register, data[offset + i]);
        }
        return ~register & 0xffffffffL;
    }

    static void run(String name, Checksum sum, int polynomial) {
        byte[] data = new byte[4200];
        int state = 12345;
        for (int i = 0; i < data.length; i++) {
            state = state * 1103515245 + 12345;
            data[i] = (byte) (state >>> 16);
        }
        System.out.println(name + " new " + sum.getValue());
        int wrong = 0;
        for (int offset = 0; offset <= 8; offset++) {
            for (int length = 0; length <= 40; length++) {
                sum.reset();
                sum.update(data, offset, length);
                if (sum.getValue() != reference(polynomial, data, offset, length)) wrong++;
            }
        }
        System.out.println(name + " offsets 0..8 lengths 0..40 wrong " + wrong);
        wrong = 0;
        for (int length = 41; length <= 4100; length += 13) {
            sum.reset();
            sum.update(data, 3, length);
            if (sum.getValue() != reference(polynomial, data, 3, length)) wrong++;
        }
        System.out.println(name + " long wrong " + wrong);
        wrong = 0;
        for (int cut = 0; cut <= 64; cut++) {
            sum.reset();
            sum.update(data, 0, cut);
            sum.update(data, cut, 64 - cut);
            if (sum.getValue() != reference(polynomial, data, 0, 64)) wrong++;
        }
        System.out.println(name + " split wrong " + wrong);
        wrong = 0;
        for (int b = -256; b < 512; b++) {
            sum.reset();
            sum.update(data, 0, 5);
            sum.update(b);
            byte[] six = {data[0], data[1], data[2], data[3], data[4], (byte) b};
            if (sum.getValue() != reference(polynomial, six, 0, 6)) wrong++;
        }
        System.out.println(name + " update(int) low byte wrong " + wrong);
        sum.reset();
        System.out.println(name + " reset " + sum.getValue());
        sum.update("123456789".getBytes(), 0, 9);
        long before = sum.getValue();
        sum.update(data, data.length, 0);
        System.out.println(name + " digits " + Long.toHexString(before) + " after empty " + Long.toHexString(sum.getValue()));
    }

    public static void main(String[] args) {
        run("CRC32", new CRC32(), 0xedb88320);
        run("CRC32C", new CRC32C(), 0x82f63b78);
    }
}
