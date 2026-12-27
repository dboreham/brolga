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
 *  Changed by the brolgac project: renamed from TeaVM's TMultiplication to java.math.Multiplication,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.math;

/**
 * Static library that provides all multiplication of {@link TBigInteger} methods.
 */
class Multiplication {

    /** Just to denote that this class can't be instantiated. */
    private Multiplication() {
    }

    /**
     * The length in {@code int} digits from which Karatsuba splits a product: timed on
     * {@code multiply} of equal lengths from 1,024 to 16,384 bits.
     */
    static final int whenUseKaratsuba = 192;

    /**
     * An array with powers of ten that fit in the type {@code int}.
     * ({@code 10^0,10^1,...,10^9})
     */
    static final int[] tenPows = {
        1, 10, 100, 1000, 10000, 100000, 1000000, 10000000, 100000000, 1000000000
    };

    /**
     * An array with powers of five that fit in the type {@code int}.
     * ({@code 5^0,5^1,...,5^13})
     */
    static final int[] fivePows = {
        1, 5, 25, 125, 625, 3125, 15625, 78125, 390625,
        1953125, 9765625, 48828125, 244140625, 1220703125
    };

    /**
     * An array with the first powers of ten in {@code BigInteger} version.
     * ({@code 10^0,10^1,...,10^31})
     */
    static final BigInteger[] bigTenPows = new BigInteger[32];

    /**
     * An array with the first powers of five in {@code BigInteger} version.
     * ({@code 5^0,5^1,...,5^31})
     */
    static final BigInteger[] bigFivePows = new BigInteger[32];

    static {
        int i;
        long fivePow = 1L;

        for (i = 0; i <= 18; i++) {
            bigFivePows[i] = BigInteger.valueOf(fivePow);
            bigTenPows[i] = BigInteger.valueOf(fivePow << i);
            fivePow *= 5;
        }
        for (; i < bigTenPows.length; i++) {
            bigFivePows[i] = bigFivePows[i - 1].multiply(bigFivePows[1]);
            bigTenPows[i] = bigTenPows[i - 1].multiply(BigInteger.TEN);
        }
    }

    /**
     * Performs a multiplication of two BigInteger and hides the algorithm used.
     * @see TBigInteger#multiply(TBigInteger)
     */
    static BigInteger multiply(BigInteger x, BigInteger y) {
        return karatsuba(x, y);
    }

    /**
     * Performs the multiplication with the Karatsuba's algorithm.
     * <b>Karatsuba's algorithm:</b>
     *<tt>
     *             u = u<sub>1</sub> * B + u<sub>0</sub><br>
     *             v = v<sub>1</sub> * B + v<sub>0</sub><br>
     *
     *
     *  u*v = (u<sub>1</sub> * v<sub>1</sub>) * B<sub>2</sub> + ((u<sub>1</sub> - u<sub>0</sub>)
     *      * (v<sub>0</sub> - v<sub>1</sub>) + u<sub>1</sub> * v<sub>1</sub> +
     *  u<sub>0</sub> * v<sub>0</sub> ) * B + u<sub>0</sub> * v<sub>0</sub><br>
     *</tt>
     * @param op1 first factor of the product
     * @param op2 second factor of the product
     * @return {@code op1 * op2}
     * @see #multiply(TBigInteger, TBigInteger)
     */
    static BigInteger karatsuba(BigInteger op1, BigInteger op2) {
        BigInteger temp;
        if (op2.numberLength > op1.numberLength) {
            temp = op1;
            op1 = op2;
            op2 = temp;
        }
        if (op2.numberLength < whenUseKaratsuba) {
            return multiplyPAP(op1, op2);
        }
        /*  Karatsuba:  u = u1*B + u0
         *              v = v1*B + v0
         *  u*v = (u1*v1)*B^2 + ((u1-u0)*(v0-v1) + u1*v1 + u0*v0)*B + u0*v0
         */
        // ndiv2 = (op1.numberLength / 2) * 32
        int ndiv2 = (op1.numberLength & 0xFFFFFFFE) << 4;
        BigInteger upperOp1 = op1.shiftRight(ndiv2);
        BigInteger upperOp2 = op2.shiftRight(ndiv2);
        BigInteger lowerOp1 = op1.subtract(upperOp1.shiftLeft(ndiv2));
        BigInteger lowerOp2 = op2.subtract(upperOp2.shiftLeft(ndiv2));

        BigInteger upper = karatsuba(upperOp1, upperOp2);
        BigInteger lower = karatsuba(lowerOp1, lowerOp2);
        BigInteger middle = karatsuba(upperOp1.subtract(lowerOp1), lowerOp2.subtract(upperOp2));
        middle = middle.add(upper).add(lower);
        middle = middle.shiftLeft(ndiv2);
        upper = upper.shiftLeft(ndiv2 << 1);

        return upper.add(middle).add(lower);
    }

    /**
     * Multiplies two BigIntegers.
     * Implements traditional scholar algorithm described by Knuth.
     *
     * <br><tt>
     *         <table border="0">
     * <tbody>
     *
     *
     * <tr>
     * <td align="center">A=</td>
     * <td>a<sub>3</sub></td>
     * <td>a<sub>2</sub></td>
     * <td>a<sub>1</sub></td>
     * <td>a<sub>0</sub></td>
     * <td></td>
     * <td></td>
     * </tr>
     *
     *<tr>
     * <td align="center">B=</td>
     * <td></td>
     * <td>b<sub>2</sub></td>
     * <td>b<sub>1</sub></td>
     * <td>b<sub>1</sub></td>
     * <td></td>
     * <td></td>
     * </tr>
     *
     * <tr>
     * <td></td>
     * <td></td>
     * <td></td>
     * <td>b<sub>0</sub>*a<sub>3</sub></td>
     * <td>b<sub>0</sub>*a<sub>2</sub></td>
     * <td>b<sub>0</sub>*a<sub>1</sub></td>
     * <td>b<sub>0</sub>*a<sub>0</sub></td>
     * </tr>
     *
     * <tr>
     * <td></td>
     * <td></td>
     * <td>b<sub>1</sub>*a<sub>3</sub></td>
     * <td>b<sub>1</sub>*a<sub>2</sub></td>
     * <td>b<sub>1</sub>*a1</td>
     * <td>b<sub>1</sub>*a0</td>
     * </tr>
     *
     * <tr>
     * <td>+</td>
     * <td>b<sub>2</sub>*a<sub>3</sub></td>
     * <td>b<sub>2</sub>*a<sub>2</sub></td>
     * <td>b<sub>2</sub>*a<sub>1</sub></td>
     * <td>b<sub>2</sub>*a<sub>0</sub></td>
     * </tr>
     *
     *<tr>
     * <td></td>
     *<td>______</td>
     * <td>______</td>
     * <td>______</td>
     * <td>______</td>
     * <td>______</td>
     * <td>______</td>
     *</tr>
     *
     * <tr>
     *
     * <td align="center">A*B=R=</td>
     * <td align="center">r<sub>5</sub></td>
     * <td align="center">r<sub>4</sub></td>
     * <td align="center">r<sub>3</sub></td>
     * <td align="center">r<sub>2</sub></td>
     * <td align="center">r<sub>1</sub></td>
     * <td align="center">r<sub>0</sub></td>
     * <td></td>
     * </tr>
     *
     * </tbody>
     * </table>
     *
     *</tt>
     *
     * @param a first factor of the multiplication {@code  op1 >= 0}
     * @param b second factor of the multiplication {@code  op2 >= 0}
     * @return a {@code BigInteger} of value {@code  op1 * op2}
     */
    static BigInteger multiplyPAP(BigInteger a, BigInteger b) {
        // PRE: a >= b
        int aLen = a.numberLength;
        int bLen = b.numberLength;
        int resLength = aLen + bLen;
        int resSign = (a.sign != b.sign) ? -1 : 1;
        // A special case when both numbers don't exceed int
        if (resLength == 2) {
            long val = unsignedMultAddAdd(a.digits[0], b.digits[0], 0, 0);
            int valueLo = (int) val;
            int valueHi = (int) (val >>> 32);
            return valueHi == 0
                    ? new BigInteger(resSign, valueLo)
                    : new BigInteger(resSign, 2, new int[] { valueLo, valueHi });
        }
        int[] aDigits = a.digits;
        int[] bDigits = b.digits;
        int[] resDigits = new int[resLength];
        // Common case
        multArraysPAP(aDigits, aLen, bDigits, bLen, resDigits);
        BigInteger result = new BigInteger(resSign, resLength, resDigits);
        result.cutOffLeadingZeroes();
        return result;
    }

    static void multArraysPAP(int[] aDigits, int aLen, int[] bDigits, int bLen, int[] resDigits) {
        if (aLen == 0 || bLen == 0) {
            return;
        }

        if (aLen == 1) {
            resDigits[bLen] = multiplyByInt(resDigits, bDigits, bLen, aDigits[0]);
        } else if (bLen == 1) {
            resDigits[aLen] = multiplyByInt(resDigits, aDigits, aLen, bDigits[0]);
        } else {
            multPAP(aDigits, bDigits, resDigits, aLen, bLen);
        }
    }

    /**
     * Adds the {@code aLen + bLen} digits of the product to the zeros in {@code t}: over 64-bit limbs,
     * or digit by digit when an operand is so short that splitting into limbs costs more than it saves.
     */
    static void multPAP(int[] a, int[] b, int[] t, int aLen, int bLen) {
        if (Math.min(aLen, bLen) <= 4) {
            for (int i = 0; i < aLen; i++) {
                long carry = 0;
                for (int j = 0; j < bLen; j++) {
                    carry = unsignedMultAddAdd(a[i], b[j], t[i + j], (int) carry);
                    t[i + j] = (int) carry;
                    carry >>>= 32;
                }
                t[i + bLen] = (int) carry;
            }
            return;
        }
        if (a == b && aLen == bLen) {
            square(a, aLen, t);
            return;
        }
        columns(toLimbs(a, aLen, (aLen + 1) >> 1), toLimbs(b, bLen, (bLen + 1) >> 1), t, aLen + bLen);
    }

    /** The first {@code length} digits of a magnitude as {@code n >= (length + 1) / 2} 64-bit limbs. */
    static long[] toLimbs(int[] digits, int length, int n) {
        long[] limbs = new long[n];
        for (int i = 0; i < length; i++) {
            limbs[i >> 1] |= (digits[i] & 0xFFFFFFFFL) << (i << 5);
        }
        return limbs;
    }

    /**
     * The first {@code length} digits of {@code x * y}: the product (Handbook of Applied Cryptography,
     * algorithm 14.12, or 14.16 when {@code x == y}), summed one column at a time.
     */
    private static void columns(long[] x, long[] y, int[] t, int length) {
        // What the columns below carry into this one: c0 + c1 * 2^64.
        long c0 = 0;
        long c1 = 0;
        for (int k = 0, at = 0; at < length; k++) {
            int from = Math.max(k - y.length + 1, 0);
            // The low and high words of the column's products are summed apart: s0 and s1 wrap,
            // h0 and h1 add up the top halves of the same words, which tells how often they wrapped.
            long s0 = 0;
            long h0 = 0;
            long s1 = 0;
            long h1 = 0;
            if (x == y) {
                // x[i] * x[k-i] appears twice for i != k-i: sum one of each pair and double it.
                for (int i = from, end = (k + 1) >> 1; i < end; i++) {
                    long p = x[i];
                    long q = x[k - i];
                    long low = p * q;
                    long high = Math.unsignedMultiplyHigh(p, q);
                    s0 += low;
                    h0 += low >>> 32;
                    s1 += high;
                    h1 += high >>> 32;
                }
                s0 <<= 1;
                h0 <<= 1;
                s1 <<= 1;
                h1 <<= 1;
                if ((k & 1) == 0 && k >> 1 < x.length) {
                    long p = x[k >> 1];
                    long low = p * p;
                    long high = Math.unsignedMultiplyHigh(p, p);
                    s0 += low;
                    h0 += low >>> 32;
                    s1 += high;
                    h1 += high >>> 32;
                }
            } else {
                for (int i = from, end = Math.min(k + 1, x.length); i < end; i++) {
                    long p = x[i];
                    long q = y[k - i];
                    long low = p * q;
                    long high = Math.unsignedMultiplyHigh(p, q);
                    s0 += low;
                    h0 += low >>> 32;
                    s1 += high;
                    h1 += high >>> 32;
                }
            }
            // The column is w0 + w1 * 2^64 + w2 * 2^128, the carry from below included.
            long w0 = s0 + c0;
            long low = s1 + wraps(s0, h0);
            long middle = low + c1;
            long w1 = middle + carry(s0, c0, w0);
            c1 = wraps(s1, h1) + carry(s1, low - s1, low) + carry(low, c1, middle) + carry(middle, w1 - middle, w1);
            c0 = w1;
            t[at++] = (int) w0;
            if (at < length) {
                t[at++] = (int) (w0 >>> 32);
            }
        }
    }

    /** The carry out of the unsigned 64-bit addition {@code a + b = sum}. */
    static long carry(long a, long b, long sum) {
        return ((a & b) | ((a | b) & ~sum)) >>> 63;
    }

    /**
     * For fewer than 2^32 words with wrapping sum {@code sum} and sum of top halves {@code tops}:
     * how often the sum wrapped. The words add up to {@code tops * 2^32} plus their low halves.
     */
    static long wraps(long sum, long tops) {
        long shifted = tops << 32;
        return (tops >>> 32) + carry(shifted, sum - shifted, sum);
    }

    /**
     * Multiplies an array of integers by an integer value
     * and saves the result in {@code res}.
     * @param a the array of integers
     * @param aSize the number of elements of intArray to be multiplied
     * @param factor the multiplier
     * @return the top digit of production
     */
    private static int multiplyByInt(int[] res, int[] a, final int aSize, final int factor) {
        long carry = 0;
        for (int i = 0; i < aSize; i++) {
            carry = unsignedMultAddAdd(a[i], factor, (int) carry, 0);
            res[i] = (int) carry;
            carry >>>= 32;
        }
        return (int) carry;
    }


    /**
     * Multiplies an array of integers by an integer value.
     * @param a the array of integers
     * @param aSize the number of elements of intArray to be multiplied
     * @param factor the multiplier
     * @return the top digit of production
     */
    static int multiplyByInt(int[] a, final int aSize, final int factor) {
        return multiplyByInt(a, a, aSize, factor);
    }

    private static final int KARATSUBA_SQUARE_LIMBS = 512;

    /** The square of {@code a}, split by Karatsuba's identity until the schoolbook square is quicker. */
    private static BigInteger squareMagnitude(BigInteger a) {
        if (a.numberLength < KARATSUBA_SQUARE_LIMBS) {
            return new BigInteger(1, square(a.digits, a.numberLength, new int[a.numberLength << 1]));
        }
        int half = (a.numberLength & 0xFFFFFFFE) << 4;
        BigInteger magnitude = a.abs();
        BigInteger upper = magnitude.shiftRight(half);
        BigInteger lower = magnitude.subtract(upper.shiftLeft(half));
        BigInteger upperSquare = squareMagnitude(upper);
        BigInteger lowerSquare = squareMagnitude(lower);
        // 2 * upper * lower = upper^2 + lower^2 - (upper - lower)^2
        BigInteger middle = upperSquare.add(lowerSquare).subtract(squareMagnitude(upper.subtract(lower).abs()));
        return upperSquare.shiftLeft(half << 1).add(middle.shiftLeft(half)).add(lowerSquare);
    }

    /**
     * Multiplies a number by a positive integer.
     * @param val an arbitrary {@code BigInteger}
     * @param factor a positive {@code int} number
     * @return {@code val * factor}
     */
    static BigInteger multiplyByPositiveInt(BigInteger val, int factor) {
        int resSign = val.sign;
        if (resSign == 0) {
            return BigInteger.ZERO;
        }
        int aNumberLength = val.numberLength;
        int[] aDigits = val.digits;

        if (aNumberLength == 1) {
            long res = unsignedMultAddAdd(aDigits[0], factor, 0, 0);
            int resLo = (int) res;
            int resHi = (int) (res >>> 32);
            return resHi == 0
                    ? new BigInteger(resSign, resLo)
                    : new BigInteger(resSign, 2, new int[] { resLo, resHi });
        }
        // Common case
        int resLength = aNumberLength + 1;
        int[] resDigits = new int[resLength];

        resDigits[aNumberLength] = multiplyByInt(resDigits, aDigits, aNumberLength, factor);
        BigInteger result = new BigInteger(resSign, resLength, resDigits);
        result.cutOffLeadingZeroes();
        return result;
    }

    static BigInteger pow(BigInteger base, int exponent) {
        // PRE: exp > 0
        BigInteger res = BigInteger.ONE;
        BigInteger acc = base;

        for (; exponent > 1; exponent >>= 1) {
            if ((exponent & 1) != 0) {
                // if odd, multiply one more time by acc
                res = res.multiply(acc);
            }
            // acc = base^(2^i)
            //a limit where karatsuba performs a faster square than the square algorithm
            if (acc.numberLength == 1) {
                acc = acc.multiply(acc); // square
            } else {
                acc = squareMagnitude(acc);
            }
        }
        // exponent == 1, multiply one more time
        res = res.multiply(acc);
        return res;
    }

    /** Writes the {@code 2 * aLen} digits of the square of {@code a} to {@code res} and returns it. */
    static int[] square(int[] a, int aLen, int[] res) {
        long[] x = toLimbs(a, aLen, (aLen + 1) >> 1);
        columns(x, x, res, aLen << 1);
        return res;
    }

    /**
     * Multiplies a number by a power of ten.
     * This method is used in {@code BigDecimal} class.
     * @param val the number to be multiplied
     * @param exp a positive {@code long} exponent
     * @return {@code val * 10<sup>exp</sup>}
     */
    static BigInteger multiplyByTenPow(BigInteger val, long exp) {
        // PRE: exp >= 0
        return exp < tenPows.length
                ? multiplyByPositiveInt(val, tenPows[(int) exp])
                : val.multiply(powerOf10(exp));
    }

    /**
     * It calculates a power of ten, which exponent could be out of 32-bit range.
     * Note that internally this method will be used in the worst case with
     * an exponent equals to: {@code Integer.MAX_VALUE - Integer.MIN_VALUE}.
     * @param exp the exponent of power of ten, it must be positive.
     * @return a {@code BigInteger} with value {@code 10<sup>exp</sup>}.
     */
    static BigInteger powerOf10(long exp) {
        // PRE: exp >= 0
        int intExp = (int) exp;
        // "SMALL POWERS"
        if (exp < bigTenPows.length) {
            // The largest power that fit in 'long' type
            return bigTenPows[intExp];
        } else if (exp <= 50) {
            // To calculate:    10^exp
            return BigInteger.TEN.pow(intExp);
        } else if (exp <= 1000) {
            // To calculate:    5^exp * 2^exp
            return bigFivePows[1].pow(intExp).shiftLeft(intExp);
        }
        // "LARGE POWERS"
        // 10^exp has more than exp * log2(10) bits, which must fit the supported range.
        if (exp * 3.321928094887362 >= Integer.MAX_VALUE) {
            throw new ArithmeticException("BigInteger would overflow supported range");
        }
        // To calculate:    5^exp * 2^exp
        return bigFivePows[1].pow(intExp).shiftLeft(intExp);
    }

    /**
     * Multiplies a number by a power of five.
     * This method is used in {@code BigDecimal} class.
     * @param val the number to be multiplied
     * @param exp a positive {@code int} exponent
     * @return {@code val * 5<sup>exp</sup>}
     */
    static BigInteger multiplyByFivePow(BigInteger val, int exp) {
        // PRE: exp >= 0
        if (exp < fivePows.length) {
            return multiplyByPositiveInt(val, fivePows[exp]);
        } else if (exp < bigFivePows.length) {
            return val.multiply(bigFivePows[exp]);
        } else {
            // Large powers of five
            return val.multiply(bigFivePows[1].pow(exp));
        }
    }

    /**
     * Computes the value unsigned ((uint)a*(uint)b + (uint)c + (uint)d). This
     * method could improve the readability and performance of the code.
     *
     * @param a
     *            parameter 1
     * @param b
     *            parameter 2
     * @param c
     *            parameter 3
     * @param d
     *            parameter 4
     * @return value of expression
     */
    static long unsignedMultAddAdd(int a, int b, int c, int d) {
        return (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL) + (c & 0xFFFFFFFFL) + (d & 0xFFFFFFFFL);
    }

}
