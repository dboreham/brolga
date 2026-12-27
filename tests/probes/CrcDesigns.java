/**
 * Candidate shapes of a table-driven CRC, each over 64 KiB many times; prints bytes per nanosecond.
 * Every shape has to give the value of the byte loop.
 */
public class CrcDesigns {
    static final int[] FLAT = flat(0x82f63b78);
    static final int[][] ROWS = rows(0x82f63b78);

    static int[] flat(int polynomial) {
        int[] t = new int[16 * 256];
        for (int n = 0; n < 256; n++) {
            int r = n;
            for (int bit = 0; bit < 8; bit++) {
                r = (r >>> 1) ^ (polynomial & -(r & 1));
            }
            t[n] = r;
        }
        for (int i = 256; i < t.length; i++) {
            int r = t[i - 256];
            t[i] = t[r & 0xff] ^ (r >>> 8);
        }
        return t;
    }

    static int[][] rows(int polynomial) {
        int[] f = flat(polynomial);
        int[][] rows = new int[8][256];
        for (int k = 0; k < 8; k++) {
            System.arraycopy(f, k * 256, rows[k], 0, 256);
        }
        return rows;
    }

    static int bytes1(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 1) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i += 1;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat4(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 4) {
            r = t[0x300 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0x200 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0x100 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[(((r >>> 24) ^ b[i + 3])) & 0xff];
            i += 4;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat8(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 8) {
            r = t[0x700 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0x600 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0x500 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0x400 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0x300 + (b[i + 4] & 0xff)]
                    ^ t[0x200 + (b[i + 5] & 0xff)]
                    ^ t[0x100 + (b[i + 6] & 0xff)]
                    ^ t[(b[i + 7]) & 0xff];
            i += 8;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat16(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 16) {
            r = t[0xf00 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0xb00 + (b[i + 4] & 0xff)]
                    ^ t[0xa00 + (b[i + 5] & 0xff)]
                    ^ t[0x900 + (b[i + 6] & 0xff)]
                    ^ t[0x800 + (b[i + 7] & 0xff)]
                    ^ t[0x700 + (b[i + 8] & 0xff)]
                    ^ t[0x600 + (b[i + 9] & 0xff)]
                    ^ t[0x500 + (b[i + 10] & 0xff)]
                    ^ t[0x400 + (b[i + 11] & 0xff)]
                    ^ t[0x300 + (b[i + 12] & 0xff)]
                    ^ t[0x200 + (b[i + 13] & 0xff)]
                    ^ t[0x100 + (b[i + 14] & 0xff)]
                    ^ t[(b[i + 15]) & 0xff];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int rows8(int[][] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        int[] t0 = t[0];
        int[] t1 = t[1];
        int[] t2 = t[2];
        int[] t3 = t[3];
        int[] t4 = t[4];
        int[] t5 = t[5];
        int[] t6 = t[6];
        int[] t7 = t[7];
        while (end - i >= 8) {
            r = t7[(r ^ b[i + 0]) & 0xff]
                    ^ t6[((r >>> 8) ^ b[i + 1]) & 0xff]
                    ^ t5[((r >>> 16) ^ b[i + 2]) & 0xff]
                    ^ t4[((r >>> 24) ^ b[i + 3]) & 0xff]
                    ^ t3[b[i + 4] & 0xff]
                    ^ t2[b[i + 5] & 0xff]
                    ^ t1[b[i + 6] & 0xff]
                    ^ t0[b[i + 7] & 0xff];
            i += 8;
        }
        while (i < end) {
            r = t0[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int word8(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 8) {
            int lo = r ^ ((b[i + 0] & 0xff) | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16 | b[i + 3] << 24);
            int hi = (b[i + 4] & 0xff) | (b[i + 5] & 0xff) << 8 | (b[i + 6] & 0xff) << 16 | b[i + 7] << 24;
            r = t[0x700 + (lo & 0xff)]
                    ^ t[0x600 + ((lo >>> 8) & 0xff)]
                    ^ t[0x500 + ((lo >>> 16) & 0xff)]
                    ^ t[0x400 + ((lo >>> 24) & 0xff)]
                    ^ t[0x300 + (hi & 0xff)]
                    ^ t[0x200 + ((hi >>> 8) & 0xff)]
                    ^ t[0x100 + ((hi >>> 16) & 0xff)]
                    ^ t[((hi >>> 24)) & 0xff];
            i += 8;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int braid4(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        if (end - i >= 32) {
            int s = 0;
            int u = 0;
            int v = 0;
            while (end - i >= 32) {
                r = t[0xf00 + ((r ^ b[i + 0]) & 0xff)] ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)] ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)] ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)];
                s = t[0xf00 + ((s ^ b[i + 4]) & 0xff)] ^ t[0xe00 + (((s >>> 8) ^ b[i + 5]) & 0xff)] ^ t[0xd00 + (((s >>> 16) ^ b[i + 6]) & 0xff)] ^ t[0xc00 + (((s >>> 24) ^ b[i + 7]) & 0xff)];
                u = t[0xf00 + ((u ^ b[i + 8]) & 0xff)] ^ t[0xe00 + (((u >>> 8) ^ b[i + 9]) & 0xff)] ^ t[0xd00 + (((u >>> 16) ^ b[i + 10]) & 0xff)] ^ t[0xc00 + (((u >>> 24) ^ b[i + 11]) & 0xff)];
                v = t[0xf00 + ((v ^ b[i + 12]) & 0xff)] ^ t[0xe00 + (((v >>> 8) ^ b[i + 13]) & 0xff)] ^ t[0xd00 + (((v >>> 16) ^ b[i + 14]) & 0xff)] ^ t[0xc00 + (((v >>> 24) ^ b[i + 15]) & 0xff)];
                i += 16;
            }
            r = t[0x300 + ((r ^ b[i + 0]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 1]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 2]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 3])) & 0xff];
            r ^= s;
            r = t[0x300 + ((r ^ b[i + 4]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 5]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 6]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 7])) & 0xff];
            r ^= u;
            r = t[0x300 + ((r ^ b[i + 8]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 9]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 10]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 11])) & 0xff];
            r ^= v;
            r = t[0x300 + ((r ^ b[i + 12]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 13]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 14]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 15])) & 0xff];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat8known(int[] t, int crc, byte[] b, int off, int len) {
        if (t.length != 16 * 256) {
            throw new AssertionError();
        }
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 8) {
            r = t[0x700 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0x600 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0x500 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0x400 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0x300 + (b[i + 4] & 0xff)]
                    ^ t[0x200 + (b[i + 5] & 0xff)]
                    ^ t[0x100 + (b[i + 6] & 0xff)]
                    ^ t[(b[i + 7]) & 0xff];
            i += 8;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat16known(int[] t, int crc, byte[] b, int off, int len) {
        if (t.length != 16 * 256) {
            throw new AssertionError();
        }
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 16) {
            r = t[0xf00 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0xb00 + (b[i + 4] & 0xff)]
                    ^ t[0xa00 + (b[i + 5] & 0xff)]
                    ^ t[0x900 + (b[i + 6] & 0xff)]
                    ^ t[0x800 + (b[i + 7] & 0xff)]
                    ^ t[0x700 + (b[i + 8] & 0xff)]
                    ^ t[0x600 + (b[i + 9] & 0xff)]
                    ^ t[0x500 + (b[i + 10] & 0xff)]
                    ^ t[0x400 + (b[i + 11] & 0xff)]
                    ^ t[0x300 + (b[i + 12] & 0xff)]
                    ^ t[0x200 + (b[i + 13] & 0xff)]
                    ^ t[0x100 + (b[i + 14] & 0xff)]
                    ^ t[(b[i + 15]) & 0xff];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int braid4known(int[] t, int crc, byte[] b, int off, int len) {
        if (t.length != 16 * 256) {
            throw new AssertionError();
        }
        int r = ~crc;
        int i = off;
        int end = off + len;
        if (end - i >= 32) {
            int s = 0;
            int u = 0;
            int v = 0;
            while (end - i >= 32) {
                r = t[0xf00 + ((r ^ b[i + 0]) & 0xff)] ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)] ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)] ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)];
                s = t[0xf00 + ((s ^ b[i + 4]) & 0xff)] ^ t[0xe00 + (((s >>> 8) ^ b[i + 5]) & 0xff)] ^ t[0xd00 + (((s >>> 16) ^ b[i + 6]) & 0xff)] ^ t[0xc00 + (((s >>> 24) ^ b[i + 7]) & 0xff)];
                u = t[0xf00 + ((u ^ b[i + 8]) & 0xff)] ^ t[0xe00 + (((u >>> 8) ^ b[i + 9]) & 0xff)] ^ t[0xd00 + (((u >>> 16) ^ b[i + 10]) & 0xff)] ^ t[0xc00 + (((u >>> 24) ^ b[i + 11]) & 0xff)];
                v = t[0xf00 + ((v ^ b[i + 12]) & 0xff)] ^ t[0xe00 + (((v >>> 8) ^ b[i + 13]) & 0xff)] ^ t[0xd00 + (((v >>> 16) ^ b[i + 14]) & 0xff)] ^ t[0xc00 + (((v >>> 24) ^ b[i + 15]) & 0xff)];
                i += 16;
            }
            r = t[0x300 + ((r ^ b[i + 0]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 1]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 2]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 3])) & 0xff];
            r ^= s;
            r = t[0x300 + ((r ^ b[i + 4]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 5]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 6]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 7])) & 0xff];
            r ^= u;
            r = t[0x300 + ((r ^ b[i + 8]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 9]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 10]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 11])) & 0xff];
            r ^= v;
            r = t[0x300 + ((r ^ b[i + 12]) & 0xff)] ^ t[0x200 + (((r >>> 8) ^ b[i + 13]) & 0xff)] ^ t[0x100 + (((r >>> 16) ^ b[i + 14]) & 0xff)] ^ t[(((r >>> 24) ^ b[i + 15])) & 0xff];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat16bound(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        int last = end - 16;
        while (i <= last) {
            r = t[0xf00 + ((r ^ b[i + 0]) & 0xff)]
                    ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0xb00 + (b[i + 4] & 0xff)]
                    ^ t[0xa00 + (b[i + 5] & 0xff)]
                    ^ t[0x900 + (b[i + 6] & 0xff)]
                    ^ t[0x800 + (b[i + 7] & 0xff)]
                    ^ t[0x700 + (b[i + 8] & 0xff)]
                    ^ t[0x600 + (b[i + 9] & 0xff)]
                    ^ t[0x500 + (b[i + 10] & 0xff)]
                    ^ t[0x400 + (b[i + 11] & 0xff)]
                    ^ t[0x300 + (b[i + 12] & 0xff)]
                    ^ t[0x200 + (b[i + 13] & 0xff)]
                    ^ t[0x100 + (b[i + 14] & 0xff)]
                    ^ t[(b[i + 15]) & 0xff];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat8down(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 8) {
            r = t[(b[i + 7]) & 0xff]
                    ^ t[0x100 + (b[i + 6] & 0xff)]
                    ^ t[0x200 + (b[i + 5] & 0xff)]
                    ^ t[0x300 + (b[i + 4] & 0xff)]
                    ^ t[0x400 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0x500 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0x600 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0x700 + ((r ^ b[i + 0]) & 0xff)];
            i += 8;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat8downknown(int[] t, int crc, byte[] b, int off, int len) {
        if (t.length != 16 * 256) {
            throw new AssertionError();
        }
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 8) {
            r = t[(b[i + 7]) & 0xff]
                    ^ t[0x100 + (b[i + 6] & 0xff)]
                    ^ t[0x200 + (b[i + 5] & 0xff)]
                    ^ t[0x300 + (b[i + 4] & 0xff)]
                    ^ t[0x400 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0x500 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0x600 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0x700 + ((r ^ b[i + 0]) & 0xff)];
            i += 8;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat16down(int[] t, int crc, byte[] b, int off, int len) {
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 16) {
            r = t[(b[i + 15]) & 0xff]
                    ^ t[0x100 + (b[i + 14] & 0xff)]
                    ^ t[0x200 + (b[i + 13] & 0xff)]
                    ^ t[0x300 + (b[i + 12] & 0xff)]
                    ^ t[0x400 + (b[i + 11] & 0xff)]
                    ^ t[0x500 + (b[i + 10] & 0xff)]
                    ^ t[0x600 + (b[i + 9] & 0xff)]
                    ^ t[0x700 + (b[i + 8] & 0xff)]
                    ^ t[0x800 + (b[i + 7] & 0xff)]
                    ^ t[0x900 + (b[i + 6] & 0xff)]
                    ^ t[0xa00 + (b[i + 5] & 0xff)]
                    ^ t[0xb00 + (b[i + 4] & 0xff)]
                    ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0xf00 + ((r ^ b[i + 0]) & 0xff)];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    static int flat16downknown(int[] t, int crc, byte[] b, int off, int len) {
        if (t.length != 16 * 256) {
            throw new AssertionError();
        }
        int r = ~crc;
        int i = off;
        int end = off + len;
        while (end - i >= 16) {
            r = t[(b[i + 15]) & 0xff]
                    ^ t[0x100 + (b[i + 14] & 0xff)]
                    ^ t[0x200 + (b[i + 13] & 0xff)]
                    ^ t[0x300 + (b[i + 12] & 0xff)]
                    ^ t[0x400 + (b[i + 11] & 0xff)]
                    ^ t[0x500 + (b[i + 10] & 0xff)]
                    ^ t[0x600 + (b[i + 9] & 0xff)]
                    ^ t[0x700 + (b[i + 8] & 0xff)]
                    ^ t[0x800 + (b[i + 7] & 0xff)]
                    ^ t[0x900 + (b[i + 6] & 0xff)]
                    ^ t[0xa00 + (b[i + 5] & 0xff)]
                    ^ t[0xb00 + (b[i + 4] & 0xff)]
                    ^ t[0xc00 + (((r >>> 24) ^ b[i + 3]) & 0xff)]
                    ^ t[0xd00 + (((r >>> 16) ^ b[i + 2]) & 0xff)]
                    ^ t[0xe00 + (((r >>> 8) ^ b[i + 1]) & 0xff)]
                    ^ t[0xf00 + ((r ^ b[i + 0]) & 0xff)];
            i += 16;
        }
        while (i < end) {
            r = t[(r ^ b[i]) & 0xff] ^ (r >>> 8);
            i++;
        }
        return ~r;
    }

    public static void main(String[] args) {
        byte[] data = new byte[65536 + 64];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 131 + (i >>> 7));
        }
        int off = 1 + args.length;
        int len = 65536 - args.length;
        int rounds = 4000;
        for (int pass = 0; pass < 3; pass++) {
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat8(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat8 " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat16(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat16 " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat8known(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat8known " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat16known(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat16known " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = braid4known(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("braid4known " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat16bound(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat16bound " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat8down(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat8down " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat16down(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat16down " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat8downknown(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat8downknown " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
            {
                int c = 0;
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) {
                    c = flat16downknown(FLAT, c, data, off, len);
                }
                long took = System.nanoTime() - start;
                System.out.println("flat16downknown " + Integer.toHexString(c) + " " + (double) len * rounds / took);
            }
        }
    }
}
