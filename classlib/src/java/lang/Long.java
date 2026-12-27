/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TLong to java.lang.Long,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.ConstantDesc;
import java.lang.constant.Constable;
import java.util.Objects;

public final class Long extends Number implements Comparable<Long>, Constable, ConstantDesc {
    public static final long MIN_VALUE = -0x8000000000000000L;
    public static final long MAX_VALUE = 0x7FFFFFFFFFFFFFFFL;
    public static final Class<Long> TYPE = long.class;
    public static final int SIZE = 64;
    public static final int BYTES = SIZE / Byte.SIZE;
    private static final Long[] CACHE = new Long[256];

    private final long value;

    @Deprecated(since = "9", forRemoval = true)
    public Long(long value) {
        this.value = value;
    }

    @Deprecated(since = "9", forRemoval = true)
    public Long(String value) throws NumberFormatException {
        this(parseLong(value));
    }

    // brolgac: each cached box is created on first use, so startup does not build all 256.
    public static Long valueOf(long value) {
        if (value >= -128 && value <= 127) {
            Long cached = CACHE[(int) value + 128];
            if (cached == null) {
                cached = new Long(value);
                CACHE[(int) value + 128] = cached;
            }
            return cached;
        }
        return new Long(value);
    }

    public static long parseLong(String s, int radix) throws NumberFormatException {
        if (s == null) {
            throw new NumberFormatException("Cannot parse null string");
        }
        Integer.checkRadix(radix);
        if (radix == 10) {
            long value = Integer.shortDecimal(s, 18);
            if (value != MIN_VALUE) {
                return value;
            }
        }
        return parse(s, 0, s.length(), radix, false);
    }

    public static long parseLong(CharSequence s, int beginIndex, int endIndex, int radix)
            throws NumberFormatException {
        Objects.requireNonNull(s);
        Objects.checkFromToIndex(beginIndex, endIndex, s.length());
        Integer.checkRadix(radix);
        return parse(s, beginIndex, endIndex, radix, true);
    }

    /** Parses {@code s[begin, end)}, reporting failures as {@code Integer.failure} does. */
    private static long parse(CharSequence s, int begin, int end, int radix, boolean ranged) {
        if (begin == end) {
            throw Integer.malformed("", radix);
        }
        // Probe LibraryRewrite logs one charAt for each index, so the sign's char is not read again.
        int i = begin;
        char c = Integer.charAt(s, i);
        boolean negative = c == '-';
        if (negative || c == '+') {
            if (++i == end) {
                throw Integer.failure(s, begin, end, i, radix, ranged);
            }
            c = Integer.charAt(s, i);
        }

        // The magnitude is unsigned: MIN_VALUE stands for 2^63.
        long limit = negative ? MIN_VALUE : MAX_VALUE;
        long magnitude = 0;
        while (true) {
            int digit = Character.digit(c, radix);
            // radix <= 36 < 2^6: below 2^57 the next value is under 2^63, so it is within either limit.
            // Else a product with a high half is past it; one without is compared with limit - digit.
            // The failing index is that of the first digit that passes the limit.
            if (digit < 0 || magnitude >>> 57 != 0 && (Math.unsignedMultiplyHigh(magnitude, radix) != 0
                    || compareUnsigned(magnitude * radix, limit - digit) > 0)) {
                throw Integer.failure(s, begin, end, i, radix, ranged);
            }
            magnitude = magnitude * radix + digit;
            if (++i == end) {
                return negative ? -magnitude : magnitude;
            }
            c = Integer.charAt(s, i);
        }
    }

    public static long parseLong(String s) throws NumberFormatException {
        return parseLong(s, 10);
    }

    public static long parseUnsignedLong(String s, int radix) throws NumberFormatException {
        if (s == null) {
            throw new NumberFormatException("Cannot parse null string");
        }
        Integer.checkRadix(radix);
        return parseUnsigned(s, 0, s.length(), radix, false);
    }

    public static long parseUnsignedLong(CharSequence s, int beginIndex, int endIndex, int radix)
            throws NumberFormatException {
        Objects.requireNonNull(s);
        Objects.checkFromToIndex(beginIndex, endIndex, s.length());
        Integer.checkRadix(radix);
        return parseUnsigned(s, beginIndex, endIndex, radix, true);
    }

    public static long parseUnsignedLong(String s) throws NumberFormatException {
        return parseUnsignedLong(s, 10);
    }

    /** As {@code parse}, without a minus sign and with every bit of the long for the magnitude. */
    private static long parseUnsigned(CharSequence s, int begin, int end, int radix, boolean ranged) {
        if (begin == end) {
            throw Integer.malformed("", radix);
        }
        int i = begin;
        char first = Integer.charAt(s, i);
        if (first == '-') {
            throw Integer.unsignedMinus(s);
        }
        if (first == '+' && ++i == end) {
            throw Integer.failure(s, begin, end, i, radix, ranged);
        }
        long value = 0;
        for (; i < end; ++i) {
            int digit = Character.digit(Integer.charAt(s, i), radix);
            if (digit < 0) {
                throw Integer.failure(s, begin, end, i, radix, ranged);
            }
            // Multiplies and adds in halves of 32 bits, so that what passes 64 bits stays visible.
            long low = (value & 0xFFFFFFFFL) * radix + digit;
            long high = (value >>> 32) * radix + (low >>> 32);
            if (high >>> 32 != 0) {
                throw Integer.unsignedOverflow(s, "long");
            }
            value = high << 32 | low & 0xFFFFFFFFL;
        }
        return value;
    }

    public static Long valueOf(String s, int radix) throws NumberFormatException {
        return valueOf(parseLong(s, radix));
    }

    public static Long valueOf(String s) throws NumberFormatException {
        return valueOf(parseLong(s));
    }

    public static Long decode(String nm) throws NumberFormatException {
        DecodedNumber number = DecodedNumber.of(nm);
        return valueOf(parseLong(number.digits, number.radix));
    }

    @Override
    public int intValue() {
        return (int) value;
    }

    @Override
    public long longValue() {
        return value;
    }

    @Override
    public float floatValue() {
        return value;
    }

    @Override
    public double doubleValue() {
        return value;
    }

    @Override
    public byte byteValue() {
        return (byte) value;
    }

    @Override
    public short shortValue() {
        return (short) value;
    }

    public static String toString(long i, int radix) {
        if (radix < Character.MIN_RADIX || radix > Character.MAX_RADIX || radix == 10) {
            return String.valueOf(i);
        }
        if ((radix & (radix - 1)) == 0) {
            // The magnitude of the least long reads correctly as an unsigned value.
            return toPowerOfTwoString(i < 0 ? -i : i, shiftOf(radix), i < 0);
        }
        // Collects digits negatively, because MIN_VALUE has no positive counterpart.
        char[] buffer = new char[65];
        int pos = buffer.length;
        long rest = i < 0 ? i : -i;
        do {
            long higher = rest / radix;
            buffer[--pos] = digitChar((int) (higher * radix - rest));
            rest = higher;
        } while (rest != 0);
        if (i < 0) {
            buffer[--pos] = '-';
        }
        return new String(buffer, pos, buffer.length - pos);
    }

    /** The exponent of a radix that is a power of two from 2 to 32. */
    static int shiftOf(int radix) {
        return radix == 16 ? 4 : radix == 8 ? 3 : radix == 2 ? 1 : radix == 4 ? 2 : 5;
    }

    /** The character for a digit value below 36. */
    static char digitChar(int digit) {
        return (char) (digit < 10 ? '0' + digit : 'a' - 10 + digit);
    }

    public static String toUnsignedString(long i, int radix) {
        if (i >= 0) {
            return toString(i, radix);
        }
        if (radix < Character.MIN_RADIX || radix > Character.MAX_RADIX) {
            radix = 10;
        }
        // The unsigned quotient by the radix is positive, so signed division takes the rest.
        long quotient = divideUnsigned(i, radix);
        char[] buffer = new char[64];
        int pos = buffer.length;
        buffer[--pos] = digitChar((int) (i - quotient * radix));
        do {
            long higher = quotient / radix;
            buffer[--pos] = digitChar((int) (quotient - higher * radix));
            quotient = higher;
        } while (quotient != 0);
        return new String(buffer, pos, buffer.length - pos);
    }

    public static String toUnsignedString(long i) {
        return toUnsignedString(i, 10);
    }

    public static String toHexString(long i) {
        return toUnsignedPowerOfTwoString(i, 4);
    }

    public static String toOctalString(long i) {
        return toUnsignedPowerOfTwoString(i, 3);
    }

    public static String toBinaryString(long i) {
        return toUnsignedPowerOfTwoString(i, 1);
    }

    /** Formats {@code i} as unsigned in radix {@code 1 << shift}. */
    static String toUnsignedPowerOfTwoString(long i, int shift) {
        return toPowerOfTwoString(i, shift, false);
    }

    static String toPowerOfTwoString(long i, int shift, boolean negative) {
        // Counted by shifting, which costs no call and no division.
        int digits = 1;
        for (long rest = i >>> shift; rest != 0; rest >>>= shift) {
            digits++;
        }
        char[] buffer = new char[negative ? digits + 1 : digits];
        int mask = (1 << shift) - 1;
        for (int pos = buffer.length - 1; pos >= buffer.length - digits; --pos) {
            buffer[pos] = digitChar((int) i & mask);
            i >>>= shift;
        }
        if (negative) {
            buffer[0] = '-';
        }
        return new String(buffer);
    }

    public static String toString(long value) {
        return String.valueOf(value);
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }

    @Override
    public int hashCode() {
        return hashCode(value);
    }

    public static int hashCode(long value) {
        return (int) value ^ (int) (value >>> 32);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof Long && ((Long) other).value == value;
    }

    public static int compare(long x, long y) {
        return x < y ? -1 : (x == y ? 0 : 1);
    }

    @Override
    public int compareTo(Long other) {
        return compare(value, other.value);
    }

    public static Long getLong(String nm) {
        return getLong(nm, null);
    }

    public static Long getLong(String nm, long val) {
        return getLong(nm, Long.valueOf(val));
    }

    public static Long getLong(String nm, Long val) {
        // getProperty rejects a null or empty name, for which the default is documented.
        if (nm == null || nm.isEmpty()) {
            return val;
        }
        String property = System.getProperty(nm);
        if (property == null) {
            return val;
        }
        try {
            return decode(property);
        } catch (NumberFormatException e) {
            return val;
        }
    }

    public static int numberOfLeadingZeros(long i) {
        if (i == 0) {
            return SIZE;
        }
        int n = 0;
        if (i >>> 32 != 0) {
            i >>>= 32;
            n |= 32;
        }
        if (i >>> 16 != 0) {
            i >>>= 16;
            n |= 16;
        }
        if (i >>> 8 != 0) {
            i >>>= 8;
            n |= 8;
        }
        if (i >>> 4 != 0) {
            i >>>= 4;
            n |= 4;
        }
        if (i >>> 2 != 0) {
            i >>>= 2;
            n |= 2;
        }
        if (i >>> 1 != 0) {
            i >>>= 1;
            n |= 1;
        }
        return SIZE - n - 1;
    }

    public static int numberOfTrailingZeros(long i) {
        if (i == 0) {
            return SIZE;
        }
        int n = 0;
        if (i << 32 != 0) {
            i <<= 32;
            n |= 32;
        }
        if (i << 16 != 0) {
            i <<= 16;
            n |= 16;
        }
        if (i << 8 != 0) {
            i <<= 8;
            n |= 8;
        }
        if (i << 4 != 0) {
            i <<= 4;
            n |= 4;
        }
        if (i << 2 != 0) {
            i <<= 2;
            n |= 2;
        }
        if (i << 1 != 0) {
            i <<= 1;
            n |= 1;
        }
        return SIZE - n - 1;
    }

    public static long highestOneBit(long i) {
        return i & (0x8000000000000000L >>> numberOfLeadingZeros(i));
    }

    public static long lowestOneBit(long i) {
        return -i & i;
    }

    public static int bitCount(long i) {
        i = ((i & 0xAAAAAAAAAAAAAAAAL) >>> 1)  + (i & 0x5555555555555555L);
        i = ((i & 0xCCCCCCCCCCCCCCCCL) >>> 2)  + (i & 0x3333333333333333L);
        i = ((i & 0x7070707070707070L) >>> 4)  + (i & 0x0707070707070707L);
        i = ((i & 0x0F000F000F000F00L) >>> 8)  + (i & 0x000F000F000F000FL);
        i = ((i & 0x001F0000001F0000L) >>> 16) + (i & 0x0000001F0000001FL);
        i = ((i & 0x0000003F00000000L) >>> 32) + (i & 0x000000000000003FL);
        return (int) i;
    }

    public static long rotateLeft(long i, int distance) {
        distance &= 0x3F;
        return (i << distance) | (i >>> (64 - distance));
    }

    public static long rotateRight(long i, int distance) {
        distance &= 0x3F;
        return (i >>> distance) | (i << (64 - distance));
    }

    public static long reverse(long i) {
        i = ((i & 0xAAAAAAAAAAAAAAAAL) >>> 1)  | ((i & 0x5555555555555555L) << 1);
        i = ((i & 0xCCCCCCCCCCCCCCCCL) >>> 2)  | ((i & 0x3333333333333333L) << 2);
        i = ((i & 0xF0F0F0F0F0F0F0F0L) >>> 4)  | ((i & 0x0F0F0F0F0F0F0F0FL) << 4);
        i = ((i & 0xFF00FF00FF00FF00L) >>> 8)  | ((i & 0x00FF00FF00FF00FFL) << 8);
        i = ((i & 0xFFFF0000FFFF0000L) >>> 16) | ((i & 0x0000FFFF0000FFFFL) << 16);
        i = ((i & 0xFFFFFFFF00000000L) >>> 32) | ((i & 0x00000000FFFFFFFFL) << 32);
        return i;
    }

    public static long reverseBytes(long i) {
        i = ((i & 0xFF00FF00FF00FF00L) >>> 8)  | ((i & 0x00FF00FF00FF00FFL) << 8);
        i = ((i & 0xFFFF0000FFFF0000L) >>> 16) | ((i & 0x0000FFFF0000FFFFL) << 16);
        i = (i >>> 32) | (i << 32);
        return i;
    }

    public static int signum(long i) {
        return (int) ((i >> 63) | (-i >>> 63));
    }

    public static long divideUnsigned(long dividend, long divisor) {
        if (divisor < 0) {
            return compareUnsigned(dividend, divisor) < 0 ? 0 : 1;
        }
        if (dividend >= 0) {
            return dividend / divisor;
        }
        // Halving the dividend makes it non-negative; the doubled quotient is then at most one
        // short of the true one.
        long quotient = ((dividend >>> 1) / divisor) << 1;
        long remainder = dividend - quotient * divisor;
        return quotient + (compareUnsigned(remainder, divisor) >= 0 ? 1 : 0);
    }

    public static long remainderUnsigned(long dividend, long divisor) {
        return dividend - divideUnsigned(dividend, divisor) * divisor;
    }

    public static int compareUnsigned(long x, long y) {
        // A set top bit makes a value the larger one unsigned and the smaller one signed.
        if ((x < 0) != (y < 0)) {
            return x < 0 ? 1 : -1;
        }
        return compare(x, y);
    }
    
    public static long min(long a, long b) {
        return Math.min(a, b);
    }

    public static long max(long a, long b) {
        return Math.max(a, b);
    }
    
    public static long sum(long a, long b) {
        return a + b;
    }

    public static long compress(long i, long mask) {
        long result = 0;
        int position = 0;
        for (long rest = mask; rest != 0; rest &= rest - 1) {
            if ((i & lowestOneBit(rest)) != 0) {
                result |= 1L << position;
            }
            ++position;
        }
        return result;
    }

    public static long expand(long i, long mask) {
        long result = 0;
        int position = 0;
        for (long rest = mask; rest != 0; rest &= rest - 1) {
            if ((i >>> position & 1) != 0) {
                result |= lowestOneBit(rest);
            }
            ++position;
        }
        return result;
    }

    @Override
    public java.util.Calendar __jrtCalendar() {
        return java.util.Calendar.__jrtOfMillis(value);
    }
}
