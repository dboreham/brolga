package brolga.internal;

import java.security.DigestException;
import java.security.MessageDigest;
import java.util.Objects;

/**
 * Built-in message digest implementations derived from RFC 1321 (MD5) and FIPS 180-4 (SHA-1, SHA-2).
 */
public final class MessageDigests {
    private MessageDigests() {
    }

    public static MessageDigest create(String algorithm) {
        if (asciiEqualsIgnoreCase(algorithm, "SHA-256")
                || asciiEqualsIgnoreCase(algorithm, "SHA256")) {
            return new Sha256Digest(algorithm, "SHA-256", Sha256Digest.IV_256, 32);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-1")
                || asciiEqualsIgnoreCase(algorithm, "SHA")
                || asciiEqualsIgnoreCase(algorithm, "SHA1")) {
            return new Sha1Digest(algorithm);
        }
        if (asciiEqualsIgnoreCase(algorithm, "MD5")) {
            return new Md5Digest(algorithm);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-384")
                || asciiEqualsIgnoreCase(algorithm, "SHA384")) {
            return new Sha512Digest(algorithm, "SHA-384", Sha512Digest.IV_384, 48);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-512")
                || asciiEqualsIgnoreCase(algorithm, "SHA512")) {
            return new Sha512Digest(algorithm, "SHA-512", Sha512Digest.IV_512, 64);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-224")
                || asciiEqualsIgnoreCase(algorithm, "SHA224")) {
            return new Sha256Digest(algorithm, "SHA-224", Sha256Digest.IV_224, 28);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-512/224")
                || asciiEqualsIgnoreCase(algorithm, "SHA512/224")) {
            return new Sha512Digest(algorithm, "SHA-512/224", Sha512Digest.IV_512_224, 28);
        }
        if (asciiEqualsIgnoreCase(algorithm, "SHA-512/256")
                || asciiEqualsIgnoreCase(algorithm, "SHA512/256")) {
            return new Sha512Digest(algorithm, "SHA-512/256", Sha512Digest.IV_512_256, 32);
        }
        return null;
    }

    private static boolean asciiEqualsIgnoreCase(String a, String upper) {
        int len = upper.length();
        if (a.length() != len) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char ca = a.charAt(i);
            if (ca >= 'a' && ca <= 'z') {
                ca = (char) (ca - ('a' - 'A'));
            }
            if (ca != upper.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int readIntLE(byte[] b, int off) {
        return (b[off] & 0xff)
                | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16)
                | ((b[off + 3] & 0xff) << 24);
    }

    private static void writeIntLE(int v, byte[] b, int off) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }

    private static void writeLongLE(long v, byte[] b, int off) {
        writeIntLE((int) v, b, off);
        writeIntLE((int) (v >>> 32), b, off + 4);
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xff) << 24)
                | ((b[off + 1] & 0xff) << 16)
                | ((b[off + 2] & 0xff) << 8)
                | (b[off + 3] & 0xff);
    }

    private static void writeIntBE(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }

    private static long readLongBE(byte[] b, int off) {
        return ((long) (b[off] & 0xff) << 56)
                | ((long) (b[off + 1] & 0xff) << 48)
                | ((long) (b[off + 2] & 0xff) << 40)
                | ((long) (b[off + 3] & 0xff) << 32)
                | ((long) (b[off + 4] & 0xff) << 24)
                | ((long) (b[off + 5] & 0xff) << 16)
                | ((long) (b[off + 6] & 0xff) << 8)
                | ((long) (b[off + 7] & 0xff));
    }

    private static void writeLongBE(long v, byte[] b, int off) {
        writeIntBE((int) (v >>> 32), b, off);
        writeIntBE((int) v, b, off + 4);
    }

    private abstract static class BlockDigest extends MessageDigest implements Cloneable {
        final String canonicalName;
        final int blockSize;
        final int digestLength;
        byte[] buffer;
        int pending;
        long messageLength;

        BlockDigest(String algorithm, String canonicalName, int blockSize, int digestLength) {
            super(algorithm);
            this.canonicalName = canonicalName;
            this.blockSize = blockSize;
            this.digestLength = digestLength;
            this.buffer = new byte[blockSize];
        }

        abstract void compress(byte[] input, int offset);

        abstract void finish(byte[] out, int offset);

        abstract void resetState();

        @Override
        protected int engineGetDigestLength() {
            return digestLength;
        }

        @Override
        protected void engineUpdate(byte input) {
            buffer[pending++] = input;
            messageLength++;
            if (pending == blockSize) {
                compress(buffer, 0);
                pending = 0;
            }
        }

        @Override
        protected void engineUpdate(byte[] input, int offset, int len) {
            // An empty update passes even with an offset outside the array, as on the JVM.
            if (len != 0) {
                try {
                    Objects.checkFromIndexSize(offset, len, input.length);
                } catch (IndexOutOfBoundsException e) {
                    throw new ArrayIndexOutOfBoundsException(e.getMessage());
                }
            }
            messageLength += len;
            int end = offset + len;
            while (offset < end) {
                if (pending == 0 && end - offset >= blockSize) {
                    // A whole block is compressed where it lies.
                    compress(input, offset);
                    offset += blockSize;
                } else {
                    int take = Math.min(blockSize - pending, end - offset);
                    System.arraycopy(input, offset, buffer, pending, take);
                    pending += take;
                    offset += take;
                    if (pending == blockSize) {
                        compress(buffer, 0);
                        pending = 0;
                    }
                }
            }
        }

        @Override
        protected byte[] engineDigest() {
            byte[] out = new byte[digestLength];
            finish(out, 0);
            engineReset();
            return out;
        }

        @Override
        protected int engineDigest(byte[] buf, int offset, int len) throws DigestException {
            if (len < digestLength) {
                // The missing space is the JVM's.
                throw new DigestException("Length must be at least " + digestLength + " for "
                        + canonicalName + "digests");
            }
            if (offset < 0 || offset > buf.length - digestLength) {
                throw new DigestException("Buffer too short to store digest");
            }
            finish(buf, offset);
            engineReset();
            return digestLength;
        }

        @Override
        protected void engineReset() {
            pending = 0;
            messageLength = 0;
            resetState();
        }

        void pad64(boolean bigEndian) {
            long bitLength = messageLength << 3;
            buffer[pending++] = (byte) 0x80;
            if (pending > 56) {
                for (int i = pending; i < 64; i++) {
                    buffer[i] = 0;
                }
                compress(buffer, 0);
                pending = 0;
            }
            for (int i = pending; i < 56; i++) {
                buffer[i] = 0;
            }
            if (bigEndian) {
                writeLongBE(bitLength, buffer, 56);
            } else {
                writeLongLE(bitLength, buffer, 56);
            }
            compress(buffer, 0);
        }

        @Override
        public Object clone() throws CloneNotSupportedException {
            BlockDigest copy = (BlockDigest) super.clone();
            copy.buffer = buffer.clone();
            return copy;
        }
    }

    /** MD5 per RFC 1321. */
    private static final class Md5Digest extends BlockDigest {
        // RFC 1321 Section 3.4: T[i] = floor(2^32 * abs(sin(i + 1))).
        private static final int[] T = {
            0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee,
            0xf57c0faf, 0x4787c62a, 0xa8304613, 0xfd469501,
            0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be,
            0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821,
            0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa,
            0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
            0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed,
            0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a,
            0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c,
            0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70,
            0x289b7ec6, 0xeaa127fa, 0xd4ef3085, 0x04881d05,
            0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
            0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039,
            0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
            0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1,
            0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391,
        };

        // RFC 1321 Section 3.4: per-round left rotation counts.
        private static final int[] SHIFTS = {
            7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
            5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
            4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
            6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
        };

        private int a;
        private int b;
        private int c;
        private int d;
        private int[] x = new int[16];

        Md5Digest(String algorithm) {
            super(algorithm, "MD5", 64, 16);
            resetState();
        }

        @Override
        void resetState() {
            // RFC 1321 Section 3.3: initial MD buffer values (low-order byte first).
            a = 0x67452301;
            b = 0xefcdab89;
            c = 0x98badcfe;
            d = 0x10325476;
        }

        @Override
        void compress(byte[] input, int offset) {
            int[] w = x;
            for (int i = 0; i < 16; i++) {
                w[i] = readIntLE(input, offset + (i << 2));
            }
            int aa = a;
            int bb = b;
            int cc = c;
            int dd = d;
            // RFC 1321 Section 3.4: rounds 1..4 using F, G, H, I.
            for (int i = 0; i < 64; i++) {
                int f;
                int g;
                if (i < 16) {
                    f = (bb & cc) | (~bb & dd);
                    g = i;
                } else if (i < 32) {
                    f = (dd & bb) | (~dd & cc);
                    g = (5 * i + 1) & 15;
                } else if (i < 48) {
                    f = bb ^ cc ^ dd;
                    g = (3 * i + 5) & 15;
                } else {
                    f = cc ^ (bb | ~dd);
                    g = (7 * i) & 15;
                }
                int temp = dd;
                dd = cc;
                cc = bb;
                bb = bb + Integer.rotateLeft(aa + f + T[i] + w[g], SHIFTS[i]);
                aa = temp;
            }
            a += aa;
            b += bb;
            c += cc;
            d += dd;
        }

        @Override
        void finish(byte[] out, int offset) {
            // RFC 1321 Section 3.2 and 3.5: little-endian 64-bit bit length and output.
            pad64(false);
            writeIntLE(a, out, offset);
            writeIntLE(b, out, offset + 4);
            writeIntLE(c, out, offset + 8);
            writeIntLE(d, out, offset + 12);
        }

        @Override
        public Object clone() throws CloneNotSupportedException {
            Md5Digest copy = (Md5Digest) super.clone();
            copy.x = new int[16];
            return copy;
        }
    }

    /** SHA-1 per FIPS 180-4 Sections 4.1.1, 4.2.1, 5.1.1, 5.3.1, and 6.1.2. */
    private static final class Sha1Digest extends BlockDigest {
        // FIPS 180-4 Section 4.2.1: floor(2^30 * sqrt(2, 3, 5, 10)).
        private static final int K0 = 0x5a827999;
        private static final int K1 = 0x6ed9eba1;
        private static final int K2 = 0x8f1bbcdc;
        private static final int K3 = 0xca62c1d6;

        private int h0;
        private int h1;
        private int h2;
        private int h3;
        private int h4;
        private int[] w = new int[80];

        Sha1Digest(String algorithm) {
            super(algorithm, "SHA-1", 64, 20);
            resetState();
        }

        @Override
        void resetState() {
            // FIPS 180-4 Section 5.3.1.
            h0 = 0x67452301;
            h1 = 0xefcdab89;
            h2 = 0x98badcfe;
            h3 = 0x10325476;
            h4 = 0xc3d2e1f0;
        }

        @Override
        void compress(byte[] input, int offset) {
            int[] ws = w;
            for (int t = 0; t < 16; t++) {
                ws[t] = readIntBE(input, offset + (t << 2));
            }
            for (int t = 16; t < 80; t++) {
                ws[t] = Integer.rotateLeft(ws[t - 3] ^ ws[t - 8] ^ ws[t - 14] ^ ws[t - 16], 1);
            }
            int a = h0;
            int b = h1;
            int c = h2;
            int d = h3;
            int e = h4;
            for (int t = 0; t < 80; t++) {
                int f;
                int k;
                if (t < 20) {
                    f = (b & c) | (~b & d);
                    k = K0;
                } else if (t < 40) {
                    f = b ^ c ^ d;
                    k = K1;
                } else if (t < 60) {
                    f = (b & c) | (b & d) | (c & d);
                    k = K2;
                } else {
                    f = b ^ c ^ d;
                    k = K3;
                }
                int temp = Integer.rotateLeft(a, 5) + f + e + k + ws[t];
                e = d;
                d = c;
                c = Integer.rotateLeft(b, 30);
                b = a;
                a = temp;
            }
            h0 += a;
            h1 += b;
            h2 += c;
            h3 += d;
            h4 += e;
        }

        @Override
        void finish(byte[] out, int offset) {
            pad64(true);
            writeIntBE(h0, out, offset);
            writeIntBE(h1, out, offset + 4);
            writeIntBE(h2, out, offset + 8);
            writeIntBE(h3, out, offset + 12);
            writeIntBE(h4, out, offset + 16);
        }

        @Override
        public Object clone() throws CloneNotSupportedException {
            Sha1Digest copy = (Sha1Digest) super.clone();
            copy.w = new int[80];
            return copy;
        }
    }

    /** SHA-224 and SHA-256 per FIPS 180-4 Sections 4.1.2, 4.2.2, 5.1.1, 5.3.2, 5.3.3, and 6.2.2. */
    private static final class Sha256Digest extends BlockDigest {
        // FIPS 180-4 Section 5.3.2: second 32 bits of fractional parts of sqrt of primes 23..53.
        static final int[] IV_224 = {
            0xc1059ed8, 0x367cd507, 0x3070dd17, 0xf70e5939,
            0xffc00b31, 0x68581511, 0x64f98fa7, 0xbefa4fa4,
        };

        // FIPS 180-4 Section 5.3.3: first 32 bits of fractional parts of sqrt of primes 2..19.
        static final int[] IV_256 = {
            0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
            0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
        };

        // FIPS 180-4 Section 4.2.2: first 32 bits of fractional parts of cube roots of first 64 primes.
        private static final int[] K = {
            0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5,
            0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
            0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
            0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
            0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc,
            0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
            0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
            0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
            0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3,
            0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
            0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
            0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
        };

        private final int[] iv;
        private int[] state = new int[8];
        private int[] w = new int[64];

        Sha256Digest(String algorithm, String canonicalName, int[] iv, int digestLength) {
            super(algorithm, canonicalName, 64, digestLength);
            this.iv = iv;
            resetState();
        }

        @Override
        void resetState() {
            System.arraycopy(iv, 0, state, 0, 8);
        }

        @Override
        void compress(byte[] input, int offset) {
            int[] ws = w;
            for (int t = 0; t < 16; t++) {
                ws[t] = readIntBE(input, offset + (t << 2));
            }
            for (int t = 16; t < 64; t++) {
                int w15 = ws[t - 15];
                int s0 = Integer.rotateRight(w15, 7) ^ Integer.rotateRight(w15, 18) ^ (w15 >>> 3);
                int w2 = ws[t - 2];
                int s1 = Integer.rotateRight(w2, 17) ^ Integer.rotateRight(w2, 19) ^ (w2 >>> 10);
                ws[t] = ws[t - 16] + s0 + ws[t - 7] + s1;
            }
            int[] h = state;
            int a = h[0];
            int b = h[1];
            int c = h[2];
            int d = h[3];
            int e = h[4];
            int f = h[5];
            int g = h[6];
            int hh = h[7];
            for (int t = 0; t < 64; t++) {
                int bigS1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25);
                int ch = (e & f) ^ (~e & g);
                int t1 = hh + bigS1 + ch + K[t] + ws[t];
                int bigS0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22);
                int maj = (a & b) ^ (a & c) ^ (b & c);
                int t2 = bigS0 + maj;
                hh = g;
                g = f;
                f = e;
                e = d + t1;
                d = c;
                c = b;
                b = a;
                a = t1 + t2;
            }
            h[0] += a;
            h[1] += b;
            h[2] += c;
            h[3] += d;
            h[4] += e;
            h[5] += f;
            h[6] += g;
            h[7] += hh;
        }

        @Override
        void finish(byte[] out, int offset) {
            pad64(true);
            int words = digestLength >>> 2;
            for (int i = 0; i < words; i++) {
                writeIntBE(state[i], out, offset + (i << 2));
            }
        }

        @Override
        public Object clone() throws CloneNotSupportedException {
            Sha256Digest copy = (Sha256Digest) super.clone();
            copy.state = state.clone();
            copy.w = new int[64];
            return copy;
        }
    }

    /**
     * SHA-384, SHA-512, SHA-512/224, and SHA-512/256 per FIPS 180-4
     * Sections 4.1.3, 4.2.3, 5.1.2, 5.3.4, 5.3.5, 5.3.6, and 6.4.2.
     */
    private static final class Sha512Digest extends BlockDigest {
        // FIPS 180-4 Section 5.3.4: first 64 bits of fractional parts of sqrt of primes 23..53.
        static final long[] IV_384 = {
            0xcbbb9d5dc1059ed8L, 0x629a292a367cd507L, 0x9159015a3070dd17L, 0x152fecd8f70e5939L,
            0x67332667ffc00b31L, 0x8eb44a8768581511L, 0xdb0c2e0d64f98fa7L, 0x47b5481dbefa4fa4L,
        };

        // FIPS 180-4 Section 5.3.5: first 64 bits of fractional parts of sqrt of primes 2..19.
        static final long[] IV_512 = {
            0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
            0x510e527fade682d1L, 0x9b05688c2b3e6c1fL, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L,
        };

        // FIPS 180-4 Section 5.3.6.1: SHA-512/224 initial values.
        static final long[] IV_512_224 = {
            0x8c3d37c819544da2L, 0x73e1996689dcd4d6L, 0x1dfab7ae32ff9c82L, 0x679dd514582f9fcfL,
            0x0f6d2b697bd44da8L, 0x77e36f7304c48942L, 0x3f9d85a86a1d36c8L, 0x1112e6ad91d692a1L,
        };

        // FIPS 180-4 Section 5.3.6.2: SHA-512/256 initial values.
        static final long[] IV_512_256 = {
            0x22312194fc2bf72cL, 0x9f555fa3c84c64c2L, 0x2393b86b6f53b151L, 0x963877195940eabdL,
            0x96283ee2a88effe3L, 0xbe5e1e2553863992L, 0x2b0199fc2c85b8aaL, 0x0eb72ddc81c52ca2L,
        };

        // FIPS 180-4 Section 4.2.3: first 64 bits of fractional parts of cube roots of first 80 primes.
        private static final long[] K = {
            0x428a2f98d728ae22L, 0x7137449123ef65cdL,
            0xb5c0fbcfec4d3b2fL, 0xe9b5dba58189dbbcL,
            0x3956c25bf348b538L, 0x59f111f1b605d019L,
            0x923f82a4af194f9bL, 0xab1c5ed5da6d8118L,
            0xd807aa98a3030242L, 0x12835b0145706fbeL,
            0x243185be4ee4b28cL, 0x550c7dc3d5ffb4e2L,
            0x72be5d74f27b896fL, 0x80deb1fe3b1696b1L,
            0x9bdc06a725c71235L, 0xc19bf174cf692694L,
            0xe49b69c19ef14ad2L, 0xefbe4786384f25e3L,
            0x0fc19dc68b8cd5b5L, 0x240ca1cc77ac9c65L,
            0x2de92c6f592b0275L, 0x4a7484aa6ea6e483L,
            0x5cb0a9dcbd41fbd4L, 0x76f988da831153b5L,
            0x983e5152ee66dfabL, 0xa831c66d2db43210L,
            0xb00327c898fb213fL, 0xbf597fc7beef0ee4L,
            0xc6e00bf33da88fc2L, 0xd5a79147930aa725L,
            0x06ca6351e003826fL, 0x142929670a0e6e70L,
            0x27b70a8546d22ffcL, 0x2e1b21385c26c926L,
            0x4d2c6dfc5ac42aedL, 0x53380d139d95b3dfL,
            0x650a73548baf63deL, 0x766a0abb3c77b2a8L,
            0x81c2c92e47edaee6L, 0x92722c851482353bL,
            0xa2bfe8a14cf10364L, 0xa81a664bbc423001L,
            0xc24b8b70d0f89791L, 0xc76c51a30654be30L,
            0xd192e819d6ef5218L, 0xd69906245565a910L,
            0xf40e35855771202aL, 0x106aa07032bbd1b8L,
            0x19a4c116b8d2d0c8L, 0x1e376c085141ab53L,
            0x2748774cdf8eeb99L, 0x34b0bcb5e19b48a8L,
            0x391c0cb3c5c95a63L, 0x4ed8aa4ae3418acbL,
            0x5b9cca4f7763e373L, 0x682e6ff3d6b2b8a3L,
            0x748f82ee5defb2fcL, 0x78a5636f43172f60L,
            0x84c87814a1f0ab72L, 0x8cc702081a6439ecL,
            0x90befffa23631e28L, 0xa4506cebde82bde9L,
            0xbef9a3f7b2c67915L, 0xc67178f2e372532bL,
            0xca273eceea26619cL, 0xd186b8c721c0c207L,
            0xeada7dd6cde0eb1eL, 0xf57d4f7fee6ed178L,
            0x06f067aa72176fbaL, 0x0a637dc5a2c898a6L,
            0x113f9804bef90daeL, 0x1b710b35131c471bL,
            0x28db77f523047d84L, 0x32caab7b40c72493L,
            0x3c9ebe0a15c9bebcL, 0x431d67c49c100d4cL,
            0x4cc5d4becb3e42b6L, 0x597f299cfc657e2aL,
            0x5fcb6fab3ad6faecL, 0x6c44198c4a475817L,
        };

        private final long[] iv;
        private long[] state = new long[8];
        private long[] w = new long[80];

        Sha512Digest(String algorithm, String canonicalName, long[] iv, int digestLength) {
            super(algorithm, canonicalName, 128, digestLength);
            this.iv = iv;
            resetState();
        }

        @Override
        void resetState() {
            System.arraycopy(iv, 0, state, 0, 8);
        }

        @Override
        void compress(byte[] input, int offset) {
            long[] ws = w;
            for (int t = 0; t < 16; t++) {
                ws[t] = readLongBE(input, offset + (t << 3));
            }
            for (int t = 16; t < 80; t++) {
                long w15 = ws[t - 15];
                long s0 = Long.rotateRight(w15, 1) ^ Long.rotateRight(w15, 8) ^ (w15 >>> 7);
                long w2 = ws[t - 2];
                long s1 = Long.rotateRight(w2, 19) ^ Long.rotateRight(w2, 61) ^ (w2 >>> 6);
                ws[t] = ws[t - 16] + s0 + ws[t - 7] + s1;
            }
            long[] h = state;
            long a = h[0];
            long b = h[1];
            long c = h[2];
            long d = h[3];
            long e = h[4];
            long f = h[5];
            long g = h[6];
            long hh = h[7];
            for (int t = 0; t < 80; t++) {
                long bigS1 = Long.rotateRight(e, 14) ^ Long.rotateRight(e, 18) ^ Long.rotateRight(e, 41);
                long ch = (e & f) ^ (~e & g);
                long t1 = hh + bigS1 + ch + K[t] + ws[t];
                long bigS0 = Long.rotateRight(a, 28) ^ Long.rotateRight(a, 34) ^ Long.rotateRight(a, 39);
                long maj = (a & b) ^ (a & c) ^ (b & c);
                long t2 = bigS0 + maj;
                hh = g;
                g = f;
                f = e;
                e = d + t1;
                d = c;
                c = b;
                b = a;
                a = t1 + t2;
            }
            h[0] += a;
            h[1] += b;
            h[2] += c;
            h[3] += d;
            h[4] += e;
            h[5] += f;
            h[6] += g;
            h[7] += hh;
        }

        @Override
        void finish(byte[] out, int offset) {
            // FIPS 180-4 Section 5.1.2: 128-bit big-endian bit length.
            long bitsLo = messageLength << 3;
            long bitsHi = messageLength >>> 61;
            buffer[pending++] = (byte) 0x80;
            if (pending > 112) {
                for (int i = pending; i < 128; i++) {
                    buffer[i] = 0;
                }
                compress(buffer, 0);
                pending = 0;
            }
            for (int i = pending; i < 112; i++) {
                buffer[i] = 0;
            }
            writeLongBE(bitsHi, buffer, 112);
            writeLongBE(bitsLo, buffer, 120);
            compress(buffer, 0);

            int fullWords = digestLength >>> 3;
            for (int i = 0; i < fullWords; i++) {
                writeLongBE(state[i], out, offset + (i << 3));
            }
            if ((digestLength & 7) != 0) {
                // SHA-512/224 emits 28 bytes (3 full 64-bit words plus the upper 32 bits of word 3).
                writeIntBE((int) (state[fullWords] >>> 32), out, offset + (fullWords << 3));
            }
        }

        @Override
        public Object clone() throws CloneNotSupportedException {
            Sha512Digest copy = (Sha512Digest) super.clone();
            copy.state = state.clone();
            copy.w = new long[80];
            return copy;
        }
    }
}
