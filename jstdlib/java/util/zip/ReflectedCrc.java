package java.util.zip;

/**
 * The CRC that CRC32 and CRC32C share.
 *
 * <p>Both are defined in RFC 1952 section 8 and RFC 3720 section 12.1: a 32-bit register that
 * starts as all ones, takes each byte from its low bit, and is complemented at the end. Bit 0 of the
 * register holds the highest power, so the polynomial is given with its bits reversed. The values
 * passed in and returned here are complemented ones, so 0 stands for no input.
 * tests/probes/CrcDefinitionProbe.java shows that the JVM gives the values of this definition taken
 * one bit at a time, which leaves one choice for the polynomial, the bit order and both ends.
 *
 * <p>Taking a byte is linear over XOR. The register after a block of bytes is therefore the XOR of
 * one table value for each byte, chosen by how many bytes follow it in the block, once the old
 * register has been XORed into the first four (the "slicing" of Kounavis and Berry, 2008).
 */
final class ReflectedCrc {
    private ReflectedCrc() {}

    // Bytes taken in one turn. Sixteen ran faster than eight or four.
    private static final int BLOCK = 16;

    /**
     * The tables for a polynomial that is given with its bits reversed. Entry {@code 256 * k + v} is
     * what the byte {@code v} leaves in a register of zero when {@code k} zero bytes follow it.
     */
    static int[] tables(int polynomial) {
        int[] tables = new int[BLOCK * 256];
        for (int value = 0; value < 256; value++) {
            int register = value;
            for (int bit = 0; bit < 8; bit++) {
                boolean out = (register & 1) != 0;
                register >>>= 1;
                if (out) {
                    register ^= polynomial;
                }
            }
            tables[value] = register;
        }
        for (int i = 256; i < tables.length; i++) {
            tables[i] = advance(tables, tables[i - 256], 0);
        }
        return tables;
    }

    static int update(int[] tables, int crc, int oneByte) {
        return ~advance(tables, ~crc, oneByte);
    }

    /** The range must lie inside the array. */
    static int update(int[] tables, int crc, byte[] bytes, int offset, int length) {
        int register = ~crc;
        int next = offset;
        int end = offset + length;
        // The masks drop the sign that a byte gets as an int.
        while (end - next >= BLOCK) {
            register = tables[0xf00 + ((register ^ bytes[next]) & 0xff)]
                    ^ tables[0xe00 + (((register >>> 8) ^ bytes[next + 1]) & 0xff)]
                    ^ tables[0xd00 + (((register >>> 16) ^ bytes[next + 2]) & 0xff)]
                    ^ tables[0xc00 + (((register >>> 24) ^ bytes[next + 3]) & 0xff)]
                    ^ tables[0xb00 + (bytes[next + 4] & 0xff)]
                    ^ tables[0xa00 + (bytes[next + 5] & 0xff)]
                    ^ tables[0x900 + (bytes[next + 6] & 0xff)]
                    ^ tables[0x800 + (bytes[next + 7] & 0xff)]
                    ^ tables[0x700 + (bytes[next + 8] & 0xff)]
                    ^ tables[0x600 + (bytes[next + 9] & 0xff)]
                    ^ tables[0x500 + (bytes[next + 10] & 0xff)]
                    ^ tables[0x400 + (bytes[next + 11] & 0xff)]
                    ^ tables[0x300 + (bytes[next + 12] & 0xff)]
                    ^ tables[0x200 + (bytes[next + 13] & 0xff)]
                    ^ tables[0x100 + (bytes[next + 14] & 0xff)]
                    ^ tables[bytes[next + 15] & 0xff];
            next += BLOCK;
        }
        while (next < end) {
            register = advance(tables, register, bytes[next]);
            next++;
        }
        return ~register;
    }

    /** The register after one more byte, of which the low eight bits count. */
    private static int advance(int[] tables, int register, int oneByte) {
        return tables[(register ^ oneByte) & 0xff] ^ (register >>> 8);
    }
}
