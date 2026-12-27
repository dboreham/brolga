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
 *  Changed by the brolgac project: renamed from TeaVM's TShort to java.lang.Short,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.Constable;

public final class Short extends Number implements Comparable<Short>, Constable {
    public static final short MIN_VALUE = -32768;
    public static final short MAX_VALUE = 32767;
    public static final int SIZE = 16;
    public static final int BYTES = SIZE / Byte.SIZE;
    public static final Class<Short> TYPE = short.class;
    private static Short[] shortCache;
    private final short value;

    public Short(short value) {
        this.value = value;
    }

    public Short(String s) throws NumberFormatException {
        this(parseShort(s));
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
    public short shortValue() {
        return value;
    }

    @Override
    public byte byteValue() {
        return (byte) value;
    }

    public static Short valueOf(short i) {
        if (i >= -128 && i <= 127) {
            ensureShortCache();
            return shortCache[i + 128];
        }
        return new Short(i);
    }

    private static void ensureShortCache() {
        if (shortCache == null) {
            shortCache = new Short[256];
            for (int j = 0; j < shortCache.length; ++j) {
                shortCache[j] = new Short((short) (j - 128));
            }
        }
    }

    public static String toString(short value) {
        return String.valueOf((int) value);
    }

    @Override
    public String toString() {
        return toString(value);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Short && ((Short) other).value == value;
    }

    @Override
    public int hashCode() {
        return hashCode(value);
    }

    public static int hashCode(short value) {
        return value;
    }

    public static int compare(short a, short b) {
        return a - b;
    }

    public static int compareUnsigned(short a, short b) {
        return (a & 0xFFFF) - (b & 0xFFFF);
    }

    @Override
    public int compareTo(Short other) {
        return compare(value, other.value);
    }

    public static int toUnsignedInt(short value) {
        return value & 0xFFFF;
    }

    public static long toUnsignedLong(short value) {
        return value & 0xFFFF;
    }

    public static short parseShort(String s, int radix) throws NumberFormatException {
        int value = Integer.parseInt(s, radix);
        if (value < MIN_VALUE || value > MAX_VALUE) {
            throw new NumberFormatException("Value out of range. Value:\"" + s + "\" Radix:" + radix);
        }
        return (short) value;
    }

    public static short parseShort(String s) throws NumberFormatException {
        return parseShort(s, 10);
    }

    public static Short valueOf(String s, int radix) throws NumberFormatException {
        return valueOf(parseShort(s, radix));
    }

    public static Short valueOf(String s) throws NumberFormatException {
        return valueOf(parseShort(s));
    }

    public static Short decode(String s) throws NumberFormatException {
        int value = Integer.decode(s);
        if (value < MIN_VALUE || value > MAX_VALUE) {
            throw new NumberFormatException("Value " + value + " out of range from input " + s);
        }
        return valueOf((short) value);
    }

    public static short reverseBytes(short i) {
        return (short) ((i << 8) | ((i & 0xFF00) >> 8));
    }
}
