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
 *  Changed by the brolgac project: renamed from TeaVM's TInteger to java.lang.Integer,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.ConstantDesc;
import java.lang.constant.Constable;
import java.util.Objects;

public final class Integer extends Number implements Comparable<Integer>, Constable, ConstantDesc {
    public static final int SIZE = 32;
    public static final int BYTES = SIZE / Byte.SIZE;
    public static final int MIN_VALUE = 0x80000000;
    public static final int MAX_VALUE = 0x7FFFFFFF;
    public static final Class<Integer> TYPE = int.class;
    // brolgac: entries are created on first use, so a program that never boxes small values
    // keeps no 256 boxes alive.
    private static final Integer[] CACHE = new Integer[256];

    private final int value;

    @Deprecated(since = "9", forRemoval = true)
    public Integer(int value) {
        this.value = value;
    }

    @Deprecated(since = "9", forRemoval = true)
    public Integer(String s) throws NumberFormatException {
        this(parseInt(s));
    }

    public static String toString(int i, int radix) {
        if (radix < Character.MIN_RADIX || radix > Character.MAX_RADIX || radix == 10) {
            return String.valueOf(i);
        }
        if ((radix & (radix - 1)) == 0) {
            long magnitude = i < 0 ? -(long) i : i;
            return Long.toPowerOfTwoString(magnitude, Long.shiftOf(radix), i < 0);
        }
        // Collects digits negatively, because MIN_VALUE has no positive counterpart.
        char[] buffer = new char[33];
        int pos = buffer.length;
        int rest = i < 0 ? i : -i;
        do {
            int higher = rest / radix;
            buffer[--pos] = Long.digitChar(higher * radix - rest);
            rest = higher;
        } while (rest != 0);
        if (i < 0) {
            buffer[--pos] = '-';
        }
        return new String(buffer, pos, buffer.length - pos);
    }

    public static String toUnsignedString(int i, int radix) {
        return Long.toString(toUnsignedLong(i), radix);
    }

    public static String toUnsignedString(int i) {
        return Long.toString(toUnsignedLong(i));
    }

    public static int hashCode(int value) {
        return value;
    }

    public static String toHexString(int i) {
        return Long.toUnsignedPowerOfTwoString(toUnsignedLong(i), 4);
    }

    public static String toOctalString(int i) {
        return Long.toUnsignedPowerOfTwoString(toUnsignedLong(i), 3);
    }

    public static String toBinaryString(int i) {
        return Long.toUnsignedPowerOfTwoString(toUnsignedLong(i), 1);
    }

    public static String toString(int i) {
        return String.valueOf(i);
    }

    public static int parseInt(String s, int radix) throws NumberFormatException {
        if (s == null) {
            throw new NumberFormatException("Cannot parse null string");
        }
        checkRadix(radix);
        if (radix == 10) {
            long value = shortDecimal(s, 9);
            if (value != Long.MIN_VALUE) {
                return (int) value;
            }
        }
        return parse(s, 0, s.length(), radix, false);
    }

    public static int parseInt(CharSequence s, int beginIndex, int endIndex, int radix)
            throws NumberFormatException {
        Objects.requireNonNull(s);
        Objects.checkFromToIndex(beginIndex, endIndex, s.length());
        checkRadix(radix);
        return parse(s, beginIndex, endIndex, radix, true);
    }

    public static int parseInt(String s) throws NumberFormatException {
        return parseInt(s, 10);
    }

    /**
     * The value of an optional sign and 1 to {@code maxDigits} (at most 18) ASCII digits, which no
     * long overflows. {@code Long.MIN_VALUE} for any other string, which {@code parse} then judges.
     */
    static long shortDecimal(String s, int maxDigits) {
        int length = s.length();
        if (length == 0) {
            return Long.MIN_VALUE;
        }
        char first = s.charAt(0);
        int i = first == '-' || first == '+' ? 1 : 0;
        if (i == length || length - i > maxDigits) {
            return Long.MIN_VALUE;
        }
        long value = 0;
        do {
            int digit = s.charAt(i) - '0';
            if ((digit | 9 - digit) < 0) {
                return Long.MIN_VALUE;
            }
            value = value * 10 + digit;
        } while (++i < length);
        return first == '-' ? -value : value;
    }

    static void checkRadix(int radix) {
        if (radix < Character.MIN_RADIX) {
            throw new NumberFormatException("radix " + radix + " less than Character.MIN_RADIX");
        }
        if (radix > Character.MAX_RADIX) {
            throw new NumberFormatException("radix " + radix + " greater than Character.MAX_RADIX");
        }
    }

    /**
     * Parses {@code s[begin, end)}. A failure in a whole string reports the string; a failure in
     * a range ({@code ranged}) reports the offending index within it.
     */
    private static int parse(CharSequence s, int begin, int end, int radix, boolean ranged) {
        if (begin == end) {
            throw malformed("", radix);
        }
        int i = begin;
        char first = charAt(s, i);
        if (first == '-' || first == '+') {
            i++;
        }

        // Exact in a long: magnitude <= 2^31 and radix <= 36, so the next value is below 2^37.
        // Every accepted step ends at or under the limit, so this holds again at the next one.
        long limit = first == '-' ? -(long) MIN_VALUE : MAX_VALUE;
        long magnitude = 0;
        do {
            int digit;
            long next;
            // One throw for a lone sign, a bad digit and overflow keeps one copy of the failure here.
            if (i == end || (digit = Character.digit(charAt(s, i), radix)) < 0
                    || (next = magnitude * radix + digit) > limit) {
                throw failure(s, begin, end, i, radix, ranged);
            }
            magnitude = next;
        } while (++i < end);
        return (int) (first == '-' ? -magnitude : magnitude);
    }

    /** {@code s.charAt(index)}, which for a {@code String} is an inline load and not a call. */
    static char charAt(CharSequence s, int index) {
        return s instanceof String string ? string.charAt(index) : s.charAt(index);
    }

    static NumberFormatException failure(CharSequence s, int begin, int end, int index, int radix,
            boolean ranged) {
        if (!ranged) {
            return malformed(s.toString(), radix);
        }
        return new NumberFormatException(
                "Error at index " + (index - begin) + " in: \"" + s.subSequence(begin, end) + "\"");
    }

    static NumberFormatException malformed(String s, int radix) {
        String suffix = radix == 10 ? "" : " under radix " + radix;
        return new NumberFormatException("For input string: \"" + s + "\"" + suffix);
    }

    public static int parseUnsignedInt(String s, int radix) throws NumberFormatException {
        if (s == null) {
            throw new NumberFormatException("Cannot parse null string");
        }
        checkRadix(radix);
        return parseUnsigned(s, 0, s.length(), radix, false);
    }

    public static int parseUnsignedInt(CharSequence s, int beginIndex, int endIndex, int radix)
            throws NumberFormatException {
        Objects.requireNonNull(s);
        Objects.checkFromToIndex(beginIndex, endIndex, s.length());
        checkRadix(radix);
        return parseUnsigned(s, beginIndex, endIndex, radix, true);
    }

    public static int parseUnsignedInt(String s) throws NumberFormatException {
        return parseUnsignedInt(s, 10);
    }

    /** As {@code parse}, without a minus sign and with every bit of the int for the magnitude. */
    private static int parseUnsigned(CharSequence s, int begin, int end, int radix, boolean ranged) {
        if (begin == end) {
            throw malformed("", radix);
        }
        int i = begin;
        char first = charAt(s, i);
        if (first == '-') {
            throw unsignedMinus(s);
        }
        if (first == '+' && ++i == end) {
            throw failure(s, begin, end, i, radix, ranged);
        }
        long value = 0;
        for (; i < end; ++i) {
            int digit = Character.digit(charAt(s, i), radix);
            if (digit < 0) {
                throw failure(s, begin, end, i, radix, ranged);
            }
            value = value * radix + digit;
            if (value >>> SIZE != 0) {
                throw unsignedOverflow(s, "int");
            }
        }
        return (int) value;
    }

    // The two messages below quote the whole sequence, also when only a range of it was parsed.
    static NumberFormatException unsignedMinus(CharSequence s) {
        return new NumberFormatException("Illegal leading minus sign on unsigned string " + s + ".");
    }

    static NumberFormatException unsignedOverflow(CharSequence s, String type) {
        return new NumberFormatException("String value " + s + " exceeds range of unsigned " + type + ".");
    }

    public static Integer valueOf(String s, int radix) throws NumberFormatException {
        return valueOf(parseInt(s, radix));
    }

    public static Integer valueOf(String s) throws NumberFormatException {
        return valueOf(parseInt(s, 10));
    }

    public static Integer valueOf(int i) {
        if (i >= -128 && i <= 127) {
            Integer cached = CACHE[i + 128];
            if (cached == null) {
                cached = new Integer(i);
                CACHE[i + 128] = cached;
            }
            return cached;
        }
        return new Integer(i);
    }

    @Override
    public byte byteValue() {
        return (byte) value;
    }

    @Override
    public short shortValue() {
        return (short) value;
    }

    @Override
    public int intValue() {
        return value;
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
    public String toString() {
        return toString(value);
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(value);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof Integer && ((Integer) other).value == value;
    }

    public static Integer getInteger(String nm) {
        return getInteger(nm, null);
    }

    public static Integer getInteger(String nm, int val) {
        return getInteger(nm, Integer.valueOf(val));
    }

    public static Integer getInteger(String nm, Integer val) {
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

    public static Integer decode(String nm) throws NumberFormatException {
        DecodedNumber number = DecodedNumber.of(nm);
        return valueOf(parseInt(number.digits, number.radix));
    }

    @Override
    public int compareTo(Integer other) {
        return compare(value, other.value);
    }

    public static int compare(int x, int y) {
        return x < y ? -1 : (x == y ? 0 : 1);
    }

    public static int numberOfLeadingZeros(int i) {
        if (i == 0) {
            return SIZE;
        }
        int n = 0;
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

    public static int numberOfTrailingZeros(int i) {
        if (i == 0) {
            return SIZE;
        }
        int n = 0;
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

    public static int highestOneBit(int i) {
        return i & (0x80000000 >>> numberOfLeadingZeros(i));
    }

    public static int lowestOneBit(int i) {
        return -i & i;
    }

    public static int bitCount(int i) {
        i = ((i & 0xAAAAAAAA) >>> 1)  + (i & 0x55555555);
        i = ((i & 0xCCCCCCCC) >>> 2)  + (i & 0x33333333);
        i = ((i & 0x70707070) >>> 4)  + (i & 0x07070707);
        i = ((i & 0x0F000F00) >>> 8)  + (i & 0x000F000F);
        i = ((i & 0x001F0000) >>> 16) + (i & 0x0000001F);
        return i;
    }

    public static int rotateLeft(int i, int distance) {
        distance &= 0x1F;
        return (i << distance) | (i >>> (32 - distance));
    }

    public static int rotateRight(int i, int distance) {
        distance &= 0x1F;
        return (i >>> distance) | (i << (32 - distance));
    }

    public static int reverse(int i) {
        i = ((i & 0xAAAAAAAA) >>> 1)  | ((i & 0x55555555) << 1);
        i = ((i & 0xCCCCCCCC) >>> 2)  | ((i & 0x33333333) << 2);
        i = ((i & 0xF0F0F0F0) >>> 4)  | ((i & 0x0F0F0F0F) << 4);
        i = ((i & 0xFF00FF00) >>> 8)  | ((i & 0x00FF00FF) << 8);
        i = ((i & 0xFFFF0000) >>> 16) | ((i & 0x0000FFFF) << 16);
        return i;
    }

    public static int reverseBytes(int i) {
        i = ((i & 0xFF00FF00) >>> 8) | ((i & 0x00FF00FF) << 8);
        i = (i >>> 16) | (i << 16);
        return i;
    }

    public static int signum(int i) {
        return (i >> 31) | (-i >>> 31);
    }

    public static int divideUnsigned(int dividend, int divisor) {
        return (int) (toUnsignedLong(dividend) / toUnsignedLong(divisor));
    }

    public static int remainderUnsigned(int dividend, int divisor) {
        return (int) (toUnsignedLong(dividend) % toUnsignedLong(divisor));
    }

    public static int compareUnsigned(int x, int y) {
        return compare(x + MIN_VALUE, y + MIN_VALUE);
    }

    public static int min(int a, int b) {
        return Math.min(a, b);
    }

    public static int max(int a, int b) {
        return Math.max(a, b);
    }

    public static long toUnsignedLong(int n) {
        return (long) n & 0xFFFFFFFFL;
    }

    public static int sum(int a, int b) {
        return a + b;
    }

    public static int compress(int i, int mask) {
        int result = 0;
        int position = 0;
        for (int rest = mask; rest != 0; rest &= rest - 1) {
            if ((i & lowestOneBit(rest)) != 0) {
                result |= 1 << position;
            }
            ++position;
        }
        return result;
    }

    public static int expand(int i, int mask) {
        int result = 0;
        int position = 0;
        for (int rest = mask; rest != 0; rest &= rest - 1) {
            if ((i >>> position & 1) != 0) {
                result |= lowestOneBit(rest);
            }
            ++position;
        }
        return result;
    }
}
