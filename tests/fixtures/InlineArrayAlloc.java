import java.util.ArrayList;
import java.util.List;

class ArrayElem {
    int id;

    ArrayElem(int id) {
        this.id = id;
    }
}

public class InlineArrayAlloc {
    static int checkConstLengths() {
        int errors = 0;

        boolean[] z0 = new boolean[0];
        boolean[] z5 = new boolean[5];
        if (z0.length != 0 || z5.length != 5) {
            errors++;
        }
        for (int i = 0; i < z5.length; i++) {
            if (z5[i]) {
                errors++;
            }
            z5[i] = (i & 1) == 1;
        }

        byte[] b0 = new byte[0];
        byte[] b9 = new byte[9];
        if (b0.length != 0 || b9.length != 9) {
            errors++;
        }
        for (int i = 0; i < b9.length; i++) {
            if (b9[i] != 0) {
                errors++;
            }
            b9[i] = (byte) (i + 1);
        }

        char[] c3 = new char[3];
        for (int i = 0; i < c3.length; i++) {
            if (c3[i] != 0) {
                errors++;
            }
            c3[i] = (char) ('A' + i);
        }

        short[] s7 = new short[7];
        for (int i = 0; i < s7.length; i++) {
            if (s7[i] != 0) {
                errors++;
            }
            s7[i] = (short) (i * 10 - 30);
        }

        int[] i0 = new int[0];
        int[] i7 = new int[7];
        int[] i300 = new int[300];
        if (i0.length != 0 || i7.length != 7 || i300.length != 300) {
            errors++;
        }
        for (int i = 0; i < i7.length; i++) {
            if (i7[i] != 0) {
                errors++;
            }
            i7[i] = i * 3 + 1;
        }
        for (int i = 0; i < i300.length; i++) {
            if (i300[i] != 0) {
                errors++;
            }
            i300[i] = i + 1000;
        }

        long[] j5 = new long[5];
        for (int i = 0; i < j5.length; i++) {
            if (j5[i] != 0L) {
                errors++;
            }
            j5[i] = 1000L + i;
        }

        float[] f5 = new float[5];
        for (int i = 0; i < f5.length; i++) {
            if (f5[i] != 0.0f) {
                errors++;
            }
            f5[i] = i * 0.5f;
        }

        double[] d3 = new double[3];
        for (int i = 0; i < d3.length; i++) {
            if (d3[i] != 0.0) {
                errors++;
            }
            d3[i] = i * 1.25;
        }

        ArrayElem[] r0 = new ArrayElem[0];
        ArrayElem[] r3 = new ArrayElem[3];
        if (r0.length != 0 || r3.length != 3) {
            errors++;
        }
        for (int i = 0; i < r3.length; i++) {
            if (r3[i] != null) {
                errors++;
            }
            r3[i] = new ArrayElem(i + 10);
        }

        if (!z5[1] || z5[2] || b9[8] != 9 || c3[2] != 'C' || s7[6] != 30
            || i7[6] != 19 || i300[299] != 1299 || j5[4] != 1004L
            || f5[4] != 2.0f || d3[2] != 2.5 || r3[2].id != 12) {
            errors++;
        }
        return errors;
    }

    static int checkByteBoundaries() {
        // Both sides of each slab boundary with the GC and array headers included.
        int[] lens = new int[] {
            0, 1, 3, 7, 8, 9, 15, 16, 17, 23, 24, 25, 31, 32, 33, 39, 40, 41, 55, 56, 57, 71, 72,
            73, 103, 104, 105, 111, 112, 113, 167, 168, 169, 231, 232, 233, 247, 248, 249, 487,
            488, 489, 495, 496, 497, 999, 1000, 1001, 2023, 2024, 2025, 4072, 4073
        };
        int errors = 0;
        for (int k = 0; k < lens.length; k++) {
            int n = lens[k];
            byte[] a = new byte[n];
            boolean[] z = new boolean[n];
            if (a.length != n || z.length != n) {
                errors++;
            }
            for (int i = 0; i < n; i++) {
                if (a[i] != 0 || z[i]) {
                    errors++;
                }
                a[i] = (byte) ((i * 7 + n) & 0x7F);
                z[i] = (i & 1) == 0;
            }
            for (int i = 0; i < n; i++) {
                if (a[i] != (byte) ((i * 7 + n) & 0x7F) || z[i] != ((i & 1) == 0)) {
                    errors++;
                }
            }
        }
        return errors;
    }

    static int checkOtherTypeBoundaries() {
        int errors = 0;

        int[] charLens = new int[] {
            0, 1, 3, 4, 5, 7, 8, 9, 12, 13, 15, 16, 17, 20, 21, 27, 28, 29, 36, 37, 52, 53, 55, 56,
            57, 84, 85, 116, 117, 123, 124, 125, 244, 245, 247, 248, 249, 500, 501, 1011, 1012,
            1013
        };
        for (int k = 0; k < charLens.length; k++) {
            int n = charLens[k];
            char[] cs = new char[n];
            short[] ss = new short[n];
            if (cs.length != n || ss.length != n) {
                errors++;
            }
            for (int i = 0; i < n; i++) {
                if (cs[i] != 0 || ss[i] != 0) {
                    errors++;
                }
                cs[i] = (char) (i + 32);
                ss[i] = (short) (i - 100);
            }
            if (n > 0 && (cs[n - 1] != (char) (n - 1 + 32) || ss[n - 1] != (short) (n - 1 - 100))) {
                errors++;
            }
        }

        int[] intLens = new int[] {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14, 15, 18, 19, 26, 27, 28, 29, 42, 43, 58,
            59, 61, 62, 63, 122, 123, 124, 125, 250, 251, 505, 506, 507
        };
        for (int k = 0; k < intLens.length; k++) {
            int n = intLens[k];
            int[] is = new int[n];
            float[] fs = new float[n];
            if (is.length != n || fs.length != n) {
                errors++;
            }
            for (int i = 0; i < n; i++) {
                if (is[i] != 0 || fs[i] != 0.0f) {
                    errors++;
                }
                is[i] = i * 11 + n;
                fs[i] = i * 0.25f;
            }
            if (n > 0 && (is[n - 1] != (n - 1) * 11 + n || fs[n - 1] != (n - 1) * 0.25f)) {
                errors++;
            }
        }

        int[] wideLens = new int[] {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 13, 14, 15, 21, 22, 29, 30, 31, 32, 61, 62, 63, 125,
            126, 252, 253, 254
        };
        for (int k = 0; k < wideLens.length; k++) {
            int n = wideLens[k];
            long[] js = new long[n];
            double[] ds = new double[n];
            ArrayElem[] rs = new ArrayElem[n];
            if (js.length != n || ds.length != n || rs.length != n) {
                errors++;
            }
            for (int i = 0; i < n; i++) {
                if (js[i] != 0L || ds[i] != 0.0 || rs[i] != null) {
                    errors++;
                }
                js[i] = 100_000L + i;
                ds[i] = i * 0.5;
                if ((i & 7) == 0) {
                    rs[i] = new ArrayElem(i + n);
                }
            }
            if (n > 0 && (js[n - 1] != 100_000L + n - 1 || ds[n - 1] != (n - 1) * 0.5)) {
                errors++;
            }
            if (n > 0 && (rs[0] == null || rs[0].id != n)) {
                errors++;
            }
        }

        return errors;
    }

    static byte[] allocBytes(int n) {
        return new byte[n];
    }

    static int[] allocInts(int n) {
        return new int[n];
    }

    static long[] allocLongs(int n) {
        return new long[n];
    }

    static ArrayElem[] allocRefs(int n) {
        return new ArrayElem[n];
    }

    static void checkNegativeLengths() {
        int[] badLens = new int[] { -1, -5, Integer.MIN_VALUE };
        int caught = 0;
        ArrayElem survivor = new ArrayElem(777);

        for (int i = 0; i < badLens.length; i++) {
            int n = badLens[i];
            try {
                byte[] b = allocBytes(n);
                System.out.println("unexpected-b:" + b.length);
            } catch (NegativeArraySizeException e) {
                caught++;
            }
            try {
                int[] a = allocInts(n);
                System.out.println("unexpected-i:" + a.length);
            } catch (NegativeArraySizeException e) {
                caught++;
            }
            try {
                long[] j = allocLongs(n);
                System.out.println("unexpected-j:" + j.length);
            } catch (NegativeArraySizeException e) {
                caught++;
            }
            try {
                ArrayElem[] r = allocRefs(n);
                System.out.println("unexpected-r:" + r.length);
            } catch (NegativeArraySizeException e) {
                caught++;
            }
        }
        System.out.println("negCaught=" + caught + ",survivor=" + survivor.id);
    }

    static void exerciseAllocationLoop() {
        List<Object> kept = new ArrayList<>();
        int zeroErrors = 0;
        long churnAcc = 0L;

        // 3,000 iterations * ~1.2 KB ~= 3.7 MB across all 9 element kinds (crossing the 1 MB
        // collection threshold multiple times) while verifying reused slots are completely zeroed.
        for (int i = 0; i < 3000; i++) {
            int boolLen = 19 + (i & 7);
            int byteLen = 35 + (i & 31);
            int charLen = 21 + (i & 15);
            int shortLen = 17 + (i & 7);
            int intLen = 15 + (i & 15);
            int floatLen = 13 + (i & 7);
            int refLen = 5 + (i & 7);

            boolean[] bools = new boolean[boolLen];
            byte[] bytes = new byte[byteLen];
            char[] chars = new char[charLen];
            short[] shorts = new short[shortLen];
            int[] ints = new int[intLen];
            long[] longs = new long[12];
            float[] floats = new float[floatLen];
            double[] doubles = new double[8];
            ArrayElem[] refs = new ArrayElem[refLen];

            for (int k = 0; k < boolLen; k++) {
                if (bools[k]) {
                    zeroErrors++;
                }
                bools[k] = ((i + k) & 1) == 0;
            }
            for (int k = 0; k < byteLen; k++) {
                if (bytes[k] != 0) {
                    zeroErrors++;
                }
                bytes[k] = (byte) ((i + k) & 0x7F);
            }
            for (int k = 0; k < charLen; k++) {
                if (chars[k] != 0) {
                    zeroErrors++;
                }
                chars[k] = (char) ('a' + ((i + k) & 15));
            }
            for (int k = 0; k < shortLen; k++) {
                if (shorts[k] != 0) {
                    zeroErrors++;
                }
                shorts[k] = (short) (i + k);
            }
            for (int k = 0; k < intLen; k++) {
                if (ints[k] != 0) {
                    zeroErrors++;
                }
                ints[k] = i * 17 + k;
            }
            for (int k = 0; k < longs.length; k++) {
                if (longs[k] != 0L) {
                    zeroErrors++;
                }
                longs[k] = i * 1000L + k;
            }
            for (int k = 0; k < floatLen; k++) {
                if (floats[k] != 0.0f) {
                    zeroErrors++;
                }
                floats[k] = (i & 63) + k * 0.5f;
            }
            for (int k = 0; k < doubles.length; k++) {
                if (doubles[k] != 0.0) {
                    zeroErrors++;
                }
                doubles[k] = (i & 63) + k * 0.25;
            }
            ArrayElem tag = new ArrayElem(i);
            for (int k = 0; k < refLen; k++) {
                if (refs[k] != null) {
                    zeroErrors++;
                }
                if (k == 0 || k == refLen - 1) {
                    refs[k] = tag;
                }
            }

            // Periodically allocate larger inline arrays and above-bound arrays.
            if ((i & 3) == 0) {
                byte[] bigInline = allocBytes(490);
                if (bigInline[0] != 0 || bigInline[489] != 0) {
                    zeroErrors++;
                }
                bigInline[489] = (byte) (i & 0x7F);
                churnAcc += bigInline[489];
            }
            if ((i & 7) == 0) {
                int[] aboveBound = allocInts(260);
                if (aboveBound[0] != 0 || aboveBound[259] != 0) {
                    zeroErrors++;
                }
                aboveBound[259] = i;
                churnAcc += aboveBound[259];
            }

            if ((i & 63) == 0) {
                kept.add(bools);
                kept.add(bytes);
                kept.add(chars);
                kept.add(shorts);
                kept.add(ints);
                kept.add(longs);
                kept.add(floats);
                kept.add(doubles);
                kept.add(refs);
            } else {
                churnAcc += bytes[byteLen - 1] + ints[intLen - 1] + longs[11];
            }
        }

        int mismatches = 0;
        long verifySum = 0L;
        for (int idx = 0; idx < kept.size(); idx += 9) {
            int expectedI = (idx / 9) * 64;
            boolean[] bools = (boolean[]) kept.get(idx);
            byte[] bytes = (byte[]) kept.get(idx + 1);
            char[] chars = (char[]) kept.get(idx + 2);
            short[] shorts = (short[]) kept.get(idx + 3);
            int[] ints = (int[]) kept.get(idx + 4);
            long[] longs = (long[]) kept.get(idx + 5);
            float[] floats = (float[]) kept.get(idx + 6);
            double[] doubles = (double[]) kept.get(idx + 7);
            ArrayElem[] refs = (ArrayElem[]) kept.get(idx + 8);

            if (bools.length != 19 + (expectedI & 7)
                || bytes.length != 35 + (expectedI & 31)
                || chars.length != 21 + (expectedI & 15)
                || shorts.length != 17 + (expectedI & 7)
                || ints.length != 15 + (expectedI & 15)
                || longs.length != 12
                || floats.length != 13 + (expectedI & 7)
                || doubles.length != 8
                || refs.length != 5 + (expectedI & 7)) {
                mismatches++;
            }

            for (int k = 0; k < bools.length; k++) {
                if (bools[k] != (((expectedI + k) & 1) == 0)) {
                    mismatches++;
                }
            }
            for (int k = 0; k < bytes.length; k++) {
                if (bytes[k] != (byte) ((expectedI + k) & 0x7F)) {
                    mismatches++;
                }
            }
            for (int k = 0; k < chars.length; k++) {
                if (chars[k] != (char) ('a' + ((expectedI + k) & 15))) {
                    mismatches++;
                }
            }
            for (int k = 0; k < shorts.length; k++) {
                if (shorts[k] != (short) (expectedI + k)) {
                    mismatches++;
                }
            }
            for (int k = 0; k < ints.length; k++) {
                if (ints[k] != expectedI * 17 + k) {
                    mismatches++;
                }
            }
            for (int k = 0; k < longs.length; k++) {
                if (longs[k] != expectedI * 1000L + k) {
                    mismatches++;
                }
            }
            for (int k = 0; k < floats.length; k++) {
                if (floats[k] != (expectedI & 63) + k * 0.5f) {
                    mismatches++;
                }
            }
            for (int k = 0; k < doubles.length; k++) {
                if (doubles[k] != (expectedI & 63) + k * 0.25) {
                    mismatches++;
                }
            }
            for (int k = 0; k < refs.length; k++) {
                if (k == 0 || k == refs.length - 1) {
                    if (refs[k] == null || refs[k].id != expectedI) {
                        mismatches++;
                    }
                } else if (refs[k] != null) {
                    mismatches++;
                }
            }
            verifySum += ints[ints.length - 1] + longs[11] + refs[0].id;
        }

        System.out.println(
            "loop="
                + kept.size()
                + ",zeroErrors="
                + zeroErrors
                + ",mismatches="
                + mismatches
                + ",verifySum="
                + verifySum
                + ",churnAcc="
                + churnAcc
        );
    }

    public static void main(String[] args) {
        System.out.println(
            "checks="
                + checkConstLengths()
                + ","
                + checkByteBoundaries()
                + ","
                + checkOtherTypeBoundaries()
        );
        checkNegativeLengths();
        exerciseAllocationLoop();
    }
}
