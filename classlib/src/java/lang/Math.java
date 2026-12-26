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
 *  Changed by the brolgac project: renamed from TeaVM's TMath to java.lang.Math,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

public final class Math extends Object {
    public static final double E = 2.71828182845904523536;
    public static final double PI = 3.14159265358979323846;
    public static final double TAU = 2 * PI;

    private Math() {
    }

    public static native double sin(double a);

    public static native double cos(double a);

    public static native double tan(double a);

    public static native double asin(double a);

    public static native double acos(double a);

    public static native double atan(double a);

    private static final double DEGREES_TO_RADIANS = PI / 180;
    private static final double RADIANS_TO_DEGREES = 180 / PI;

    public static double toRadians(double angdeg) {
        return angdeg * DEGREES_TO_RADIANS;
    }

    public static double toDegrees(double angrad) {
        return angrad * RADIANS_TO_DEGREES;
    }

    public static native double exp(double a);

    public static native double log(double a);

    public static native double log10(double a);

    public static native double sqrt(double a);

    public static native double cbrt(double a);

    public static native double IEEEremainder(double f1, double f2);

    public static native double ceil(double a);

    public static native double floor(double a);

    public static double fma(double a, double b, double c) {
        // Fast path: emulation of FMA with error-free transformations and rounding to odd, see
        // S. Boldo, G. Melquiond "Emulation of FMA and correctly rounded sums: proved algorithms using rounding
        // to odd". It's only valid when there's no overflow or underflow in intermediate results,
        // otherwise fall back to exact computation with integers. Note that range check also filters out
        // zeros, infinities and NaNs.
        double p = a * b;
        double absP = Math.abs(p);
        if (absP >= 0x1p-900 && absP < 0x1p1000 && Math.abs(c) < 0x1p1000
                && Math.abs(a) < 0x1p995 && Math.abs(b) < 0x1p995) {
            // Exact product p + pl, see Dekker's TwoProduct
            double t = 134217729.0 * a;
            double ah = t - (t - a);
            double al = a - ah;
            t = 134217729.0 * b;
            double bh = t - (t - b);
            double bl = b - bh;
            double pl = ((ah * bh - p) + ah * bl + al * bh) + al * bl;

            // Exact sum s + sl = c + p, see Knuth's TwoSum
            double s = c + p;
            double bv = s - c;
            double sl = (c - (s - bv)) + (p - bv);

            // sl + pl, rounded to odd
            double v = sl + pl;
            bv = v - sl;
            double ve = (sl - (v - bv)) + (pl - bv);
            if (ve != 0) {
                v = roundToOdd(v, ve);
            }

            double result = s + v;
            if (Math.abs(result) >= 0x1p-960) {
                return result;
            }
        }

        if (!Double.isFinite(a) || !Double.isFinite(b) || a == 0 || b == 0) {
            return a * b + c;
        }
        if (!Double.isFinite(c)) {
            return c;
        }
        return fmaSlow(a, b, c);
    }

    public static float fma(float a, float b, float c) {
        // Product of two floats is exact in double, then sum rounded to odd guarantees that
        // subsequent rounding to float gives correctly rounded result.
        double p = (double) a * b;
        double s = p + c;
        if (Double.isFinite(s)) {
            double bv = s - p;
            double e = (p - (s - bv)) + (c - bv);
            if (e != 0) {
                s = roundToOdd(s, e);
            }
        }
        return (float) s;
    }

    private static double roundToOdd(double value, double error) {
        long bits = Double.doubleToRawLongBits(value);
        if ((bits & 1) == 0) {
            bits += (error > 0) == (value > 0) ? 1 : -1;
            value = Double.longBitsToDouble(bits);
        }
        return value;
    }

    private static double fmaSlow(double a, double b, double c) {
        long aBits = Double.doubleToRawLongBits(a);
        long bBits = Double.doubleToRawLongBits(b);
        long cBits = Double.doubleToRawLongBits(c);

        // 106-bit product of significands
        long ma = significandMagnitude(aBits);
        long mb = significandMagnitude(bBits);
        long a0 = ma & 0xFFFFFFFFL;
        long a1 = ma >>> 32;
        long b0 = mb & 0xFFFFFFFFL;
        long b1 = mb >>> 32;
        long p00 = a0 * b0;
        long mid = a0 * b1 + a1 * b0 + (p00 >>> 32);
        long hi = a1 * b1 + (mid >>> 32);
        long lo = (mid << 32) | (p00 & 0xFFFFFFFFL);

        // Normalize 128-bit numbers so that the highest bit is 125, which leaves room for carry
        int length = bitLength128(hi, lo);
        int top = significandExponent(aBits) + significandExponent(bBits) + length - 1;
        int shift = 126 - length;
        if (shift >= 64) {
            hi = lo << (shift - 64);
            lo = 0;
        } else {
            hi = (hi << shift) | (lo >>> (64 - shift));
            lo <<= shift;
        }
        boolean negative = (aBits ^ bBits) < 0;

        long mc = significandMagnitude(cBits);
        if (mc != 0) {
            int cLength = 64 - Long.numberOfLeadingZeros(mc);
            int cTop = significandExponent(cBits) + cLength - 1;
            long cHi = mc << (126 - cLength - 64);
            long cLo = 0;
            boolean cNegative = cBits < 0;

            if (cTop > top || cTop == top && Long.compareUnsigned(cHi, hi) > 0) {
                long tmp = cHi;
                cHi = hi;
                hi = tmp;
                cLo = lo;
                lo = 0;
                int tmpTop = cTop;
                cTop = top;
                top = tmpTop;
                boolean tmpNegative = cNegative;
                cNegative = negative;
                negative = tmpNegative;
            }

            // Align the smaller number, collecting shifted out bits into sticky bit
            int d = top - cTop;
            if (d > 0) {
                boolean sticky;
                if (d >= 128) {
                    sticky = true;
                    cLo = 0;
                    cHi = 0;
                } else if (d >= 64) {
                    sticky = cLo != 0 || d > 64 && (cHi << (128 - d)) != 0;
                    cLo = cHi >>> (d - 64);
                    cHi = 0;
                } else {
                    sticky = (cLo << (64 - d)) != 0;
                    cLo = (cLo >>> d) | (cHi << (64 - d));
                    cHi >>>= d;
                }
                if (sticky) {
                    cLo |= 1;
                }
            }

            if (negative == cNegative) {
                long sum = lo + cLo;
                hi += cHi + (Long.compareUnsigned(sum, lo) < 0 ? 1 : 0);
                lo = sum;
            } else {
                long diff = lo - cLo;
                hi -= cHi + (Long.compareUnsigned(lo, cLo) < 0 ? 1 : 0);
                lo = diff;
            }
        }
        if (hi == 0 && lo == 0) {
            return 0;
        }

        // Round to 53 bits or to subnormal precision
        int lowestExponent = top - 125;
        length = bitLength128(hi, lo);
        int resultExponent = Math.max(lowestExponent + length - 53, -1074);
        shift = resultExponent - lowestExponent;
        long result;
        if (shift <= 0) {
            result = lo << -shift;
        } else if (shift > length) {
            result = 0;
        } else {
            result = shiftRight128(hi, lo, shift);
            if (testBit128(hi, lo, shift - 1) && ((result & 1) != 0 || hasLowerBits128(hi, lo, shift - 1))) {
                result++;
            }
        }

        // Significand includes implicit bit, so adding it to exponent field gives proper value,
        // even if rounding caused carry to the next power of two or if result is subnormal
        long bits = result + ((long) (resultExponent + 1074) << 52);
        if (resultExponent > 971 || bits >= 0x7FF0000000000000L) {
            bits = 0x7FF0000000000000L;
        }
        if (negative) {
            bits |= 0x8000000000000000L;
        }
        return Double.longBitsToDouble(bits);
    }

    private static int bitLength128(long hi, long lo) {
        return hi != 0 ? 128 - Long.numberOfLeadingZeros(hi) : 64 - Long.numberOfLeadingZeros(lo);
    }

    private static long shiftRight128(long hi, long lo, int shift) {
        if (shift < 64) {
            return (lo >>> shift) | (hi << (64 - shift));
        } else {
            return hi >>> (shift - 64);
        }
    }

    private static boolean testBit128(long hi, long lo, int bit) {
        return bit < 64 ? ((lo >>> bit) & 1) != 0 : ((hi >>> (bit - 64)) & 1) != 0;
    }

    private static boolean hasLowerBits128(long hi, long lo, int count) {
        if (count == 0) {
            return false;
        } else if (count < 64) {
            return (lo << (64 - count)) != 0;
        } else if (count == 64) {
            return lo != 0;
        } else {
            return lo != 0 || (hi << (128 - count)) != 0;
        }
    }

    private static long significandMagnitude(long bits) {
        long result = bits & 0xFFFFFFFFFFFFFL;
        if ((bits & 0x7FF0000000000000L) != 0) {
            result |= 0x10000000000000L;
        }
        return result;
    }

    private static int significandExponent(long bits) {
        int biased = (int) ((bits >>> 52) & 0x7FF);
        return Math.max(biased, 1) - 1075;
    }

    public static native double pow(double x, double y);

    public static native double rint(double a);

    public static native double atan2(double y, double x);

    public static int round(float a) {
        // float to double conversion is exact, and so is the rest of computation in double
        return (int) roundToDouble(a);
    }

    public static long round(double a) {
        return (long) roundToDouble(a);
    }

    /**
     * Computes floor(a + 0.5) without intermediate rounding of a + 0.5. a - floor(a) is either exact
     * or, for a in (-0.5, 0), rounds to value that's still greater or equal than 0.5. NaN and infinities
     * are preserved, so that subsequent conversion to integer type maps them properly.
     */
    private static double roundToDouble(double a) {
        double result = floor(a);
        if (a - result >= 0.5) {
            result += 1;
        }
        return result;
    }

    public static int floorDiv(int a, int b) {
        int div = a / b;
        return (a ^ b) < 0 && div * b != a ? div - 1 : div;
    }

    public static int floorDivExact(int a, int b) {
        if (a == Integer.MIN_VALUE && b == -1) {
            throw new ArithmeticException("integer overflow");
        }
        return floorDiv(a, b);
    }

    public static long floorDiv(long a, int b) {
        return floorDiv(a, (long) b);
    }

    public static long floorDiv(long a, long b) {
        long div = a / b;
        return (a ^ b) < 0 && div * b != a ? div - 1 : div;
    }

    public static long floorDivExact(long a, long b) {
        if (a == Long.MIN_VALUE && b == -1) {
            throw new ArithmeticException("long overflow");
        }
        return floorDiv(a, b);
    }

    public static int ceilDiv(int a, int b) {
        int div = a / b;
        return (a ^ b) >= 0 && div * b != a ? div + 1 : div;
    }

    public static int ceilDivExact(int a, int b) {
        if (a == Integer.MIN_VALUE && b == -1) {
            throw new ArithmeticException("integer overflow");
        }
        return ceilDiv(a, b);
    }

    public static long ceilDiv(long a, int b) {
        return ceilDiv(a, (long) b);
    }

    public static long ceilDiv(long a, long b) {
        long div = a / b;
        return (a ^ b) >= 0 && div * b != a ? div + 1 : div;
    }

    public static long ceilDivExact(long a, long b) {
        if (a == Long.MIN_VALUE && b == -1) {
            throw new ArithmeticException("long overflow");
        }
        return ceilDiv(a, b);
    }

    public static int floorMod(int a, int b) {
        int mod = a % b;
        return (a ^ b) < 0 && mod != 0 ? mod + b : mod;
    }

    public static int floorMod(long a, int b) {
        return (int) floorMod(a, (long) b);
    }

    public static long floorMod(long a, long b) {
        long mod = a % b;
        return (a ^ b) < 0 && mod != 0 ? mod + b : mod;
    }

    public static int ceilMod(int a, int b) {
        int mod = a % b;
        return (a ^ b) >= 0 && mod != 0 ? mod - b : mod;
    }

    public static int ceilMod(long a, int b) {
        return (int) ceilMod(a, (long) b);
    }

    public static long ceilMod(long a, long b) {
        long mod = a % b;
        return (a ^ b) >= 0 && mod != 0 ? mod - b : mod;
    }

    public static int incrementExact(int a) {
        if (a == Integer.MAX_VALUE) {
            throw new ArithmeticException("integer overflow");
        }
        return a + 1;
    }

    public static long incrementExact(long a) {
        if (a == Long.MAX_VALUE) {
            throw new ArithmeticException("long overflow");
        }
        return a + 1L;
    }

    public static int decrementExact(int a) {
        if (a == Integer.MIN_VALUE) {
            throw new ArithmeticException("integer overflow");
        }
        return a - 1;
    }

    public static long decrementExact(long a) {
        if (a == Long.MIN_VALUE) {
            throw new ArithmeticException("long overflow");
        }
        return a - 1L;
    }

    public static int negateExact(int a) {
        if (a == Integer.MIN_VALUE) {
            throw new ArithmeticException("integer overflow");
        }
        return -a;
    }

    public static long negateExact(long a) {
        if (a == Long.MIN_VALUE) {
            throw new ArithmeticException("long overflow");
        }
        return -a;
    }

    public static int toIntExact(long value) {
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            throw new ArithmeticException("integer overflow");
        }
        return (int) value;
    }

    public static int addExact(int a, int b) {
        int sum = a + b;
        if ((a ^ sum) < 0 && (a ^ b) >= 0) { // a and b samesigned, but sum is not
            throw new ArithmeticException("integer overflow");
        }
        return sum;
    }

    public static long addExact(long a, long b) {
        long sum = a + b;
        if ((a ^ sum) < 0 && (a ^ b) >= 0) {
            throw new ArithmeticException("long overflow");
        }
        return sum;
    }

    public static int subtractExact(int a, int b) {
        int result = a - b;
        if ((a ^ result) < 0 && (a ^ b) < 0) {
            throw new ArithmeticException("integer overflow");
        }
        return result;
    }

    public static long subtractExact(long a, long b) {
        long result = a - b;
        if ((a ^ result) < 0 && (a ^ b) < 0) {
            throw new ArithmeticException("long overflow");
        }
        return result;
    }

    public static int multiplyExact(int a, int b) {
        if (b == 1) {
            return a;
        } else if (a == 1) {
            return b;
        } else if (a == 0 || b == 0) {
            return 0;
        }
        int total = a * b;
        if ((a == Integer.MIN_VALUE && b == -1) || (b == Integer.MIN_VALUE && a == -1) || total / b != a) {
            throw new ArithmeticException("integer overflow");
        }
        return total;
    }

    public static long multiplyExact(long a, int b) {
        return multiplyExact(a, (long) b);
    }

    public static long multiplyExact(long a, long b) {
        if (b == 1) {
            return a;
        } else if (a == 1) {
            return b;
        } else if (a == 0 || b == 0) {
            return 0;
        }
        long total = a * b;
        if ((a == Long.MIN_VALUE && b == -1) || (b == Long.MIN_VALUE && a == -1) || total / b != a) {
            throw new ArithmeticException("long overflow");
        }
        return total;
    }

    public static long multiplyFull(int x, int y) {
        return (long) x * (long) y;
    }

    /** The high 64 bits of the signed 128-bit product, from 32-bit partial products. */
    public static long multiplyHigh(long x, long y) {
        long xLow = x & 0xFFFFFFFFL;
        long xHigh = x >> 32;
        long yLow = y & 0xFFFFFFFFL;
        long yHigh = y >> 32;
        long left = xHigh * yLow;
        long right = xLow * yHigh;
        long carry = (xLow * yLow >>> 32) + (left & 0xFFFFFFFFL) + (right & 0xFFFFFFFFL);
        return xHigh * yHigh + (left >> 32) + (right >> 32) + (carry >>> 32);
    }

    /** The high 64 bits of the unsigned 128-bit product, from 32-bit partial products. */
    public static long unsignedMultiplyHigh(long x, long y) {
        long xLow = x & 0xFFFFFFFFL;
        long xHigh = x >>> 32;
        long yLow = y & 0xFFFFFFFFL;
        long yHigh = y >>> 32;
        long left = xHigh * yLow;
        long right = xLow * yHigh;
        long carry = (xLow * yLow >>> 32) + (left & 0xFFFFFFFFL) + (right & 0xFFFFFFFFL);
        return xHigh * yHigh + (left >>> 32) + (right >>> 32) + (carry >>> 32);
    }

    public static int unsignedMultiplyExact(int x, int y) {
        long product = Integer.toUnsignedLong(x) * Integer.toUnsignedLong(y);
        if (product >>> 32 != 0) {
            throw new ArithmeticException("unsigned integer overflow");
        }
        return (int) product;
    }

    public static long unsignedMultiplyExact(long x, int y) {
        return unsignedMultiplyExact(x, y & 0xFFFFFFFFL);
    }

    public static long unsignedMultiplyExact(long x, long y) {
        // Two factors below 2^32 cannot overflow, which spares them the division.
        if ((x | y) >>> 32 != 0 && y != 0 && Long.compareUnsigned(x, Long.divideUnsigned(-1L, y)) > 0) {
            throw new ArithmeticException("unsigned long overflow");
        }
        return x * y;
    }

    /** Reads n from its highest bit down, so that every value on the way is a lower power of x. */
    public static int powExact(int x, int n) {
        if (n < 0) {
            throw new ArithmeticException("negative exponent");
        }
        if (n == 0) {
            return 1;
        }
        int power = x;
        for (int bit = 30 - Integer.numberOfLeadingZeros(n); bit >= 0; bit--) {
            power = multiplyExact(power, power);
            if ((n >>> bit & 1) != 0) {
                power = multiplyExact(power, x);
            }
        }
        return power;
    }

    public static long powExact(long x, int n) {
        if (n < 0) {
            throw new ArithmeticException("negative exponent");
        }
        if (n == 0) {
            return 1;
        }
        long power = x;
        for (int bit = 30 - Integer.numberOfLeadingZeros(n); bit >= 0; bit--) {
            power = multiplyExact(power, power);
            if ((n >>> bit & 1) != 0) {
                power = multiplyExact(power, x);
            }
        }
        return power;
    }

    public static int unsignedPowExact(int x, int n) {
        if (n < 0) {
            throw new ArithmeticException("negative exponent");
        }
        if (n == 0) {
            return 1;
        }
        int power = x;
        for (int bit = 30 - Integer.numberOfLeadingZeros(n); bit >= 0; bit--) {
            power = unsignedMultiplyExact(power, power);
            if ((n >>> bit & 1) != 0) {
                power = unsignedMultiplyExact(power, x);
            }
        }
        return power;
    }

    public static long unsignedPowExact(long x, int n) {
        if (n < 0) {
            throw new ArithmeticException("negative exponent");
        }
        if (n == 0) {
            return 1;
        }
        long power = x;
        for (int bit = 30 - Integer.numberOfLeadingZeros(n); bit >= 0; bit--) {
            power = unsignedMultiplyExact(power, power);
            if ((n >>> bit & 1) != 0) {
                power = unsignedMultiplyExact(power, x);
            }
        }
        return power;
    }

    public static int divideExact(int a, int b) {
        if (a == Integer.MIN_VALUE && b == -1) {
            throw new ArithmeticException("integer overflow");
        }
        return a / b;
    }

    public static long divideExact(long a, long b) {
        if (a == Long.MIN_VALUE && b == -1) {
            throw new ArithmeticException("long overflow");
        }
        return a / b;
    }

    /**
     * Holds the generator state, so that {@code Math} itself has no initializer and its other
     * methods need no class initialization check. The state is seeded at the first {@link #random()}
     * from the kernel's random source. Every unseeded {@code Random} derives from it, so it must not
     * depend on anything a caller can know, such as the clock or an identity hash.
     */
    private static final class RandomState {
        static long state = seed();

        private static long seed() {
            byte[] bytes = new byte[Long.BYTES];
            randomBytes(bytes);
            long seed = 0;
            for (byte b : bytes) {
                seed = seed << 8 | b & 0xff;
            }
            return seed;
        }

        private static native void randomBytes(byte[] bytes);
    }

    /** Vigna's splitmix64; the JDK documents a {@code java.util.Random}. */
    public static double random() {
        long z = RandomState.state += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * 0x1.0p-53;
    }

    public static int min(int a, int b) {
        return a < b ? a : b;
    }

    public static int max(int a, int b) {
        return a > b ? a : b;
    }

    public static long min(long a, long b) {
        return a < b ? a : b;
    }

    public static long max(long a, long b) {
        return a > b ? a : b;
    }

    public static double min(double a, double b) {
        if (a != a) {
            return a;
        }
        if (a == 0.0 && b == 0.0 && 1 / b == Double.NEGATIVE_INFINITY) {
            return b;
        }
        return a <= b ? a : b;
    }

    public static double max(double a, double b) {
        if (a != a) {
            return a;
        }
        if (a == 0.0 && b == 0.0 && 1 / a == Double.NEGATIVE_INFINITY) {
            return b;
        }
        return a >= b ? a : b;
    }

    public static float min(float a, float b) {
        if (a != a) {
            return a;
        }
        if (a == 0 && b == 0 && 1 / b == Float.NEGATIVE_INFINITY) {
            return b;
        }
        return a <= b ? a : b;
    }

    public static float max(float a, float b) {
        if (a != a) {
            return a;
        }
        if (a == 0 && b == 0 && 1 / a == Float.NEGATIVE_INFINITY) {
            return b;
        }
        return a >= b ? a : b;
    }

    public static int abs(int n) {
        return n >= 0 ? n : -n;
    }

    public static int absExact(int n) {
        if (n == Integer.MIN_VALUE) {
            throw new ArithmeticException("Overflow to represent absolute value of Integer.MIN_VALUE");
        }
        return abs(n);
    }

    public static long abs(long n) {
        return n >= 0 ? n : -n;
    }

    public static long absExact(long n) {
        if (n == Long.MIN_VALUE) {
            throw new ArithmeticException("Overflow to represent absolute value of Long.MIN_VALUE");
        }
        return abs(n);
    }

    public static float abs(float n) {
        return Float.intBitsToFloat(Float.floatToRawIntBits(n) & 0x7fffffff);
    }

    public static double abs(double n) {
        return Double.longBitsToDouble(Double.doubleToRawLongBits(n) & Long.MAX_VALUE);
    }

    public static double ulp(double d) {
        if (Double.isNaN(d)) {
            return d;
        } else if (Double.isInfinite(d)) {
            return Double.POSITIVE_INFINITY;
        }

        long bits = Double.doubleToLongBits(d);
        bits &= 0x7FF0000000000000L;
        if (bits >= 53L << 52L) {
            bits -= 52L << 52L;
        } else {
            int exponent = (int) (bits >> 52);
            bits = 1L << Math.max(0, exponent - 1);
        }
        return Double.longBitsToDouble(bits);
    }

    public static float ulp(float d) {
        if (Float.isNaN(d)) {
            return d;
        } else if (Float.isInfinite(d)) {
            return Float.POSITIVE_INFINITY;
        }

        int bits = Float.floatToIntBits(d);
        bits &= 0x7F800000;
        if (bits >= 24 << 23) {
            bits -= 23 << 23;
        } else {
            int exponent = bits >> 23;
            bits = 1 << Math.max(0, exponent - 1);
        }
        return Float.intBitsToFloat(bits);
    }

    public static double signum(double d) {
        if (Double.isNaN(d)) {
            return d;
        }
        return d < 0 ? -1 : d > 0 ? 1 : d;
    }

    public static float signum(float d) {
        if (Double.isNaN(d)) {
            return d;
        }
        return d < 0 ? -1 : d > 0 ? 1 : d;
    }

    public static native double sinh(double x);

    public static native double cosh(double x);

    public static native double tanh(double x);

    public static native double hypot(double x, double y);

    public static native double expm1(double x);

    public static native double log1p(double x);

    public static float copySign(float magnitude, float sign) {
        return Float.intBitsToFloat((Float.floatToRawIntBits(sign) & Integer.MIN_VALUE)
                | (Float.floatToRawIntBits(magnitude) & Integer.MAX_VALUE));
    }

    public static double copySign(double magnitude, double sign) {
        return Double.longBitsToDouble((Double.doubleToRawLongBits(sign) & Long.MIN_VALUE)
                | (Double.doubleToRawLongBits(magnitude) & Long.MAX_VALUE));
    }

    public static int getExponent(double d) {
        long bits = Double.doubleToRawLongBits(d);
        int exponent = (int) ((bits >> 52) & 0x7FF);
        return exponent - 1023;
    }

    public static int getExponent(float f) {
        int bits = Float.floatToRawIntBits(f);
        int exponent = (bits >> 23) & 0xFF;
        return exponent - 127;
    }

    public static double nextAfter(double start, double direction) {
        if (start == direction || Double.isNaN(direction)) {
            return direction;
        }
        return direction > start ? nextUp(start) : nextDown(start);
    }

    public static float nextAfter(float start, double direction) {
        if (start == direction || Double.isNaN(direction)) {
            return (float) direction;
        }
        return direction > start ? nextUp(start) : nextDown(start);
    }

    public static double nextUp(double d) {
        if (Double.isNaN(d) || d == Double.POSITIVE_INFINITY) {
            return d;
        }
        if (d == 0.0d) {
            return Double.MIN_VALUE;
        }
        long bits = Double.doubleToLongBits(d);
        if (d < 0) {
            bits--;
        } else {
            bits++;
        }
        return Double.longBitsToDouble(bits);
    }

    public static float nextUp(float d) {
        if (Float.isNaN(d) || d == Float.POSITIVE_INFINITY) {
            return d;
        }
        if (d == 0) {
            return Float.MIN_VALUE;
        }
        int bits = Float.floatToIntBits(d);
        if (d < 0) {
            bits--;
        } else {
            bits++;
        }
        return Float.intBitsToFloat(bits);
    }

    public static double nextDown(double d) {
        if (Double.isNaN(d) || d == Double.NEGATIVE_INFINITY) {
            return d;
        }
        if (d == 0.0d) {
            return -Double.MIN_VALUE;
        }
        long bits = Double.doubleToLongBits(d);
        if (d < 0) {
            bits++;
        } else {
            bits--;
        }
        return Double.longBitsToDouble(bits);
    }

    public static float nextDown(float d) {
        if (Float.isNaN(d) || d == Float.NEGATIVE_INFINITY) {
            return d;
        }
        if (d == 0) {
            return -Float.MIN_VALUE;
        }
        int bits = Float.floatToIntBits(d);
        if (d < 0) {
            bits++;
        } else {
            bits--;
        }
        return Float.intBitsToFloat(bits);
    }

    public static int clamp(long value, int min, int max) {
        if (min > max) {
            throw new IllegalArgumentException(min + " > " + max);
        }
        return (int) Math.min(max, Math.max(value, min));
    }

    public static long clamp(long value, long min, long max) {
        if (min > max) {
            throw new IllegalArgumentException(min + " > " + max);
        }
        return Math.min(max, Math.max(value, min));
    }

    public static double clamp(double value, double min, double max) {
        if (min < max) {
            return Math.min(max, Math.max(value, min));
        }
        checkClampBounds(min, max);
        return Math.min(max, Math.max(value, min));
    }

    public static float clamp(float value, float min, float max) {
        if (min < max) {
            return Math.min(max, Math.max(value, min));
        }
        checkClampBounds(min, max);
        return Math.min(max, Math.max(value, min));
    }

    private static void checkClampBounds(double min, double max) {
        int error = clampBoundsError(min, max);
        if (error != 0) {
            throw new IllegalArgumentException(clampBoundsMessage(error, min + " > " + max));
        }
    }

    private static void checkClampBounds(float min, float max) {
        int error = clampBoundsError(min, max);
        if (error != 0) {
            throw new IllegalArgumentException(clampBoundsMessage(error, min + " > " + max));
        }
    }

    private static String clampBoundsMessage(int error, String reversed) {
        return error == 1 ? "min is NaN" : error == 2 ? "max is NaN" : reversed;
    }

    private static int clampBoundsError(double min, double max) {
        if (Double.isNaN(min)) {
            return 1;
        }
        if (Double.isNaN(max)) {
            return 2;
        }
        // compare puts -0.0 below 0.0, as clamp does.
        return Double.compare(min, max) > 0 ? 3 : 0;
    }

    /**
     * Rounds once, as the API requires: a normal result is exact and gets its exponent set
     * directly, and a subnormal or zero result comes from a single multiplication.
     */
    public static double scalb(double d, int scaleFactor) {
        if (d == 0 || !Double.isFinite(d)) {
            return d;
        }
        int scale = Math.max(Math.min(scaleFactor, 2200), -2200);
        if (Math.getExponent(d) < Double.MIN_EXPONENT) {
            d *= 0x1p54;
            scale -= 54;
        }
        int exp = Math.getExponent(d) + scale;
        long bits = Double.doubleToRawLongBits(d);
        if (exp > Double.MAX_EXPONENT) {
            return Math.copySign(Double.POSITIVE_INFINITY, d);
        }
        if (exp >= Double.MIN_EXPONENT) {
            return Double.longBitsToDouble((bits & ~(0x7FFL << 52)) | ((long) (exp + 1023) << 52));
        }
        if (exp < Double.MIN_EXPONENT - 54) {
            return Math.copySign(0.0, d);
        }
        double atMinExponent = Double.longBitsToDouble((bits & ~(0x7FFL << 52)) | (1L << 52));
        return atMinExponent * Double.longBitsToDouble((long) (exp - Double.MIN_EXPONENT + 1023) << 52);
    }

    /** Exact in double for every float and every scale in range, then rounded once to float. */
    public static float scalb(float f, int scaleFactor) {
        return (float) scalb((double) f, scaleFactor);
    }
}
