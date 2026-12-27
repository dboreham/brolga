/*
 *  Copyright 2013 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TFloat to java.lang.Float,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.lang.constant.ConstantDesc;
import java.lang.constant.Constable;

public final class Float extends Number implements Comparable<Float>, Constable, ConstantDesc {
    public static final float POSITIVE_INFINITY = 1 / 0.0f;
    public static final float NEGATIVE_INFINITY = -POSITIVE_INFINITY;
    public static final float NaN = 0f / 0f;
    public static final float MAX_VALUE = 0x1.fffffeP+127f;
    public static final float MIN_VALUE = 0x0.000002P-126f;
    public static final float MIN_NORMAL = 0x1.0p-126f;
    public static final int MAX_EXPONENT = 127;
    public static final int MIN_EXPONENT = -126;
    public static final int SIZE = 32;
    public static final int BYTES = SIZE / Byte.SIZE;
    public static final Class<Float> TYPE = float.class;
    public static final int PRECISION = 24;
    private final float value;

    @Deprecated(since = "9", forRemoval = true)
    public Float(float value) {
        this.value = value;
    }

    @Deprecated(since = "9", forRemoval = true)
    public Float(double value) {
        this((float) value);
    }

    @Deprecated(since = "9", forRemoval = true)
    public Float(String value) throws NumberFormatException {
        this(parseFloat(value));
    }

    @Override
    public int intValue() {
        return (int) value;
    }

    @Override
    public long longValue() {
        return (long) value;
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

    public static Float valueOf(float d) {
        return new Float(d);
    }

    public static String toString(float d) {
        return String.valueOf(d);
    }

    @Override
    public String toString() {
        return toString(value);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof Float && equals(value, ((Float) other).value);
    }

    private static boolean equals(float a, float b) {
        return floatToIntBits(a) == floatToIntBits(b);
    }

    @Override
    public int hashCode() {
        return hashCode(value);
    }

    public static int hashCode(float f) {
        return floatToIntBits(f);
    }

    public static boolean isNaN(float v) {
        return v != v;
    }

    public static boolean isInfinite(float v) {
        return !isFinite(v) && !isNaN(v);
    }

    public static boolean isFinite(float v) {
        return Math.abs(v) <= MAX_VALUE;
    }

    public static native float parseFloat(String s) throws NumberFormatException;

    public static Float valueOf(String s) throws NumberFormatException {
        return valueOf(parseFloat(s));
    }

    public boolean isNaN() {
        return isNaN(value);
    }

    public boolean isInfinite() {
        return isInfinite(value);
    }

    public static int compare(float a, float b) {
        var diff = (a > b ? 1 : 0) - (b > a ? 1 : 0);
        return diff != 0 ? diff : (1 / a > 1 / b ? 1 : 0) - (1 / b > 1 / a ? 1 : 0)
                + (b == b ? 1 : 0) - (a == a ? 1 : 0);
    }

    @Override
    public int compareTo(Float other) {
        return compare(value, other.value);
    }

    public static native int floatToRawIntBits(float value);

    public static native int floatToIntBits(float value);

    public static native float intBitsToFloat(int bits);

    public static String toHexString(float f) {
        if (isNaN(f)) {
            return "NaN";
        } else if (isInfinite(f)) {
            return f > 0 ? "Infinity" : "-Infinity";
        }
        char[] buffer = new char[18];
        int sz = 0;
        int bits = floatToIntBits(f);
        boolean subNormal = false;
        boolean negative = (bits & (1 << 31)) != 0;
        int exp = ((bits >>> 23) & 0xFF) - 127;
        int mantissa = (bits & 0x7FFFFF) << 1;
        if (exp == -127) {
            if (mantissa == 0) {
                return negative ? "-0x0.0p0" : "0x0.0p0";
            }
            ++exp;
            subNormal = true;
        }
        for (int i = 0; i < 6; ++i) {
            int digit = mantissa & 0xF;
            if (digit > 0 || sz > 0) {
                buffer[sz++] = Character.forDigit(digit, 16);
            }
            mantissa >>>= 4;
        }
        if (sz == 0) {
            buffer[sz++] = '0';
        }
        buffer[sz++] = '.';

        buffer[sz++] = subNormal ? '0' : '1';
        buffer[sz++] = 'x';
        buffer[sz++] = '0';
        if (negative) {
            buffer[sz++] = '-';
        }
        int half = sz / 2;
        for (int i = 0; i < half; ++i) {
            char tmp = buffer[i];
            buffer[i] = buffer[sz - i - 1];
            buffer[sz - i - 1] = tmp;
        }

        buffer[sz++] = 'p';
        if (exp < 0) {
            exp = -exp;
            buffer[sz++] = '-';
        }
        int pos = 100;
        boolean first = true;
        for (int i = 0; i < 3; ++i) {
            int digit = exp / pos;
            if (digit > 0 || !first) {
                buffer[sz++] = Character.forDigit(digit, 10);
                first = false;
            }
            exp %= pos;
            pos /= 10;
        }
        if (first) {
            buffer[sz++] = '0';
        }

        return new String(buffer, 0, sz);
    }


    public static float sum(float a, float b) {
        return a + b;
    }

    public static float min(float a, float b) {
        return Math.min(a, b);
    }

    public static float max(float a, float b) {
        return Math.max(a, b);
    }

    /** Converts IEEE 754 binary16 bits to a float. A NaN keeps its sign and payload, made quiet. */
    public static float float16ToFloat(short floatBinary16) {
        int bits = floatBinary16 & 0xFFFF;
        int sign = (bits & 0x8000) << 16;
        int exponent = bits >>> 10 & 0x1F;
        int significand = bits & 0x3FF;
        if (exponent == 0x1F) {
            int payload = significand == 0 ? 0 : 0x400000 | significand << 13;
            return intBitsToFloat(sign | 0x7F800000 | payload);
        }
        if (exponent == 0) {
            float magnitude = significand * 0x1p-24f;
            return sign != 0 ? -magnitude : magnitude;
        }
        return intBitsToFloat(sign | (exponent - 15 + 127) << 23 | significand << 13);
    }

    /**
     * Rounds a float to the nearest IEEE 754 binary16 value, ties to even. A NaN keeps its sign
     * and the high bits of its payload, made quiet.
     */
    public static short floatToFloat16(float f) {
        int bits = floatToRawIntBits(f);
        int sign = bits >>> 16 & 0x8000;
        int exponent = bits >>> 23 & 0xFF;
        int fraction = bits & 0x7FFFFF;
        if (exponent == 0xFF) {
            return (short) (fraction == 0 ? sign | 0x7C00 : sign | 0x7E00 | fraction >>> 13);
        }
        if (exponent == 0) {
            // Every subnormal float lies below half the smallest binary16 subnormal.
            return (short) sign;
        }
        int unbiased = exponent - 127;
        int significand = fraction | 0x800000;
        int shift = Math.max(unbiased - 10, -24) - (unbiased - 23);
        if (shift >= 25) {
            return (short) sign;
        }
        int kept = significand >>> shift;
        int rest = significand & (1 << shift) - 1;
        int half = 1 << shift - 1;
        if (rest > half || rest == half && (kept & 1) != 0) {
            ++kept;
        }
        // A subnormal that rounds up to 0x400 reads as the smallest normal, and a normal that
        // carries out of its significand moves to the next exponent.
        int magnitude = unbiased < -14 ? kept : (unbiased + 15 << 10) + kept - 0x400;
        return (short) (sign | Math.min(magnitude, 0x7C00));
    }
}
