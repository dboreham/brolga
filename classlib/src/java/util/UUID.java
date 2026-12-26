/*
 *  Copyright 2015 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TUUID to java.util.UUID,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;

/*
 * The RFC 4122 layout in two longs. fromString's rules come from JVM probes (fixture Uuids): at
 * most 36 chars, exactly four '-', each part parsed as by Long.parseLong(s, begin, end, 16) and
 * cut to its field's width. compareTo compares the halves as signed longs, as the JVM does.
 * nameUUIDFromBytes, which needs MD5, is not provided.
 */
public final class UUID implements Serializable, Comparable<UUID> {
    private final long mostSigBits;
    private final long leastSigBits;

    public UUID(long mostSigBits, long leastSigBits) {
        this.mostSigBits = mostSigBits;
        this.leastSigBits = leastSigBits;
    }

    /** A version 4 UUID from the kernel's random source. */
    public static UUID randomUUID() {
        byte[] b = new byte[16];
        randomBytes(b);
        b[6] = (byte) (b[6] & 0x0F | 0x40);
        b[8] = (byte) (b[8] & 0x3F | 0x80);
        long msb = 0;
        long lsb = 0;
        for (int i = 0; i < 8; i++) {
            msb = msb << 8 | b[i] & 0xFF;
            lsb = lsb << 8 | b[8 + i] & 0xFF;
        }
        return new UUID(msb, lsb);
    }

    private static native void randomBytes(byte[] b);

    public static UUID fromString(String name) {
        if (name.length() > 36) {
            throw new IllegalArgumentException("UUID string too large");
        }
        int hyphens = 0;
        for (int i = 0; i < name.length(); i++) {
            if (name.charAt(i) == '-') {
                hyphens++;
            }
        }
        if (hyphens != 4) {
            throw new IllegalArgumentException("Invalid UUID string: " + name);
        }
        long msb = 0;
        long lsb = 0;
        int start = 0;
        for (int field = 0; field < 5; field++) {
            int end = field < 4 ? name.indexOf('-', start) : name.length();
            int width = field == 0 ? 32 : field < 4 ? 16 : 48;
            // Each field shifts into the 128 bits from the right.
            msb = msb << width | lsb >>> 64 - width;
            lsb = lsb << width | Long.parseLong(name, start, end, 16) & -1L >>> 64 - width;
            start = end + 1;
        }
        return new UUID(msb, lsb);
    }

    public long getLeastSignificantBits() {
        return leastSigBits;
    }

    public long getMostSignificantBits() {
        return mostSigBits;
    }

    public int version() {
        return (int) (mostSigBits >>> 12) & 0xF;
    }

    /** 0 for NCS (0xx), 2 for RFC 4122 (10x), 6 for Microsoft (110), 7 reserved (111). */
    public int variant() {
        int top = (int) (leastSigBits >>> 61);
        if ((top & 4) == 0) {
            return 0;
        }
        if ((top & 2) == 0) {
            return 2;
        }
        return top;
    }

    public long timestamp() {
        requireTimeBased();
        return (mostSigBits & 0x0FFFL) << 48 | (mostSigBits >>> 16 & 0xFFFFL) << 32 | mostSigBits >>> 32;
    }

    public int clockSequence() {
        requireTimeBased();
        return (int) (leastSigBits >>> 48 & 0x3FFF);
    }

    public long node() {
        requireTimeBased();
        return leastSigBits & 0xFFFFFFFFFFFFL;
    }

    private void requireTimeBased() {
        if (version() != 1) {
            throw new UnsupportedOperationException("Not a time-based UUID");
        }
    }

    @Override
    public String toString() {
        char[] chars = new char[36];
        hex(chars, 0, mostSigBits >>> 32, 8);
        chars[8] = '-';
        hex(chars, 9, mostSigBits >>> 16, 4);
        chars[13] = '-';
        hex(chars, 14, mostSigBits, 4);
        chars[18] = '-';
        hex(chars, 19, leastSigBits >>> 48, 4);
        chars[23] = '-';
        hex(chars, 24, leastSigBits, 12);
        return new String(chars);
    }

    /** Writes the low {@code digits} hex digits of value, lowercase, at chars[at]. */
    private static void hex(char[] chars, int at, long value, int digits) {
        for (int i = digits - 1; i >= 0; i--) {
            chars[at + i] = Character.forDigit((int) (value & 0xF), 16);
            value >>>= 4;
        }
    }

    @Override
    public int hashCode() {
        long bits = mostSigBits ^ leastSigBits;
        return (int) (bits >> 32) ^ (int) bits;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof UUID other && mostSigBits == other.mostSigBits && leastSigBits == other.leastSigBits;
    }

    @Override
    public int compareTo(UUID val) {
        int c = Long.compare(mostSigBits, val.mostSigBits);
        return c != 0 ? c : Long.compare(leastSigBits, val.leastSigBits);
    }
}
