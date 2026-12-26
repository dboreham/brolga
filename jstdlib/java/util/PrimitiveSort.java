package java.util;

/**
 * Ascending sorts of a range of a primitive array, for {@link Arrays}, which checks the range.
 * Equal primitives cannot be told apart, so none of these keeps their order, except as noted for
 * NaN. Nothing recurses. A failed allocation leaves the caller's array a permutation of itself:
 * whatever has written to it before one has put back every value.
 *
 * <p>Short ranges: insertion sort (Knuth, The Art of Computer Programming vol. 3, 2nd ed., section
 * 5.2.1, Algorithm S). Long {@code int} and {@code long} ranges: radix sort on bytes, least
 * significant first, each pass placed by counting (same book, section 5.2.5, and Algorithm 5.2D),
 * linear in the length. {@code float} and {@code double}: the same on integer keys (M. Herf,
 * "Radix Tricks", 2001). {@code byte}, {@code short} and {@code char}: counting the values
 * (section 5.2, distribution counting).
 *
 * <p>Long {@code int} and {@code long} ranges that are nearly in order are spared the radix sort.
 * Order in either direction is found by one reading; a range that ascends and then descends is
 * taken from both ends. Otherwise the pairs that are out of order are set aside, sorted and merged
 * back (C. R. Cook and D. J. Kim, "Best Sorting Algorithm for Nearly Sorted Lists",
 * Communications of the ACM 23(11), 1980), until there are too many of them; short {@code int}
 * ranges leave this last step out.
 */
final class PrimitiveSort {
    // The longest range that insertion sort takes.
    private static final int SHORT_INTS = 96;
    private static final int SHORT_LONGS = 128;
    private static final int SHORT_BYTES = 48;
    private static final int SHORT_CHARS = 96;
    // From this length a count for each of the 65,536 values is cheaper than a radix sort.
    private static final int COUNTED_CHARS = 65536;
    // How many values may be set aside: SLACK, or an eighth of a short range, and one more for
    // every 2^ASIDE_SHIFT read.
    private static final int SLACK = 48;
    private static final int ASIDE_SHIFT = 4;
    // The longest int range that goes to the radix sort without pairs being set aside. It is so
    // fast on a short one that a refusal cost up to 30% of its time (NearlyOrderedSortBench).
    private static final int UNSPLIT_INTS = 512;

    private PrimitiveSort() {
    }

    static void sort(int[] a, int from, int to) {
        if (to - from <= SHORT_INTS) {
            insert(a, from, to);
        } else if (!sortNearlyOrdered(a, from, to)) {
            radix(a, from, to);
        }
    }

    static void sort(long[] a, int from, int to) {
        if (to - from <= SHORT_LONGS) {
            insert(a, from, to);
        } else if (!sortNearlyOrdered(a, from, to)) {
            radix(a, from, to);
        }
    }

    // The keys order as Float.compareTo does. NaNs are set aside at the top of the key array, so
    // they end up last, in their first order and with their bits.
    static void sort(float[] a, int from, int to) {
        int length = to - from;
        int[] keys = new int[length];
        int numbers = 0;
        int nans = 0;
        for (int i = from; i < to; i++) {
            float value = a[i];
            int bits = Float.floatToRawIntBits(value);
            if (value != value) {
                keys[length - ++nans] = bits;
            } else {
                // Flips all but the sign of a negative value; applying it again undoes it.
                keys[numbers++] = bits ^ (bits >> 31 >>> 1);
            }
        }
        sort(keys, 0, numbers);
        for (int i = 0; i < numbers; i++) {
            int key = keys[i];
            a[from + i] = Float.intBitsToFloat(key ^ (key >> 31 >>> 1));
        }
        for (int i = 0; i < nans; i++) {
            a[from + numbers + i] = Float.intBitsToFloat(keys[length - 1 - i]);
        }
    }

    static void sort(double[] a, int from, int to) {
        int length = to - from;
        long[] keys = new long[length];
        int numbers = 0;
        int nans = 0;
        for (int i = from; i < to; i++) {
            double value = a[i];
            long bits = Double.doubleToRawLongBits(value);
            if (value != value) {
                keys[length - ++nans] = bits;
            } else {
                keys[numbers++] = bits ^ (bits >> 63 >>> 1);
            }
        }
        sort(keys, 0, numbers);
        for (int i = 0; i < numbers; i++) {
            long key = keys[i];
            a[from + i] = Double.longBitsToDouble(key ^ (key >> 63 >>> 1));
        }
        for (int i = 0; i < nans; i++) {
            a[from + numbers + i] = Double.longBitsToDouble(keys[length - 1 - i]);
        }
    }

    static void sort(byte[] a, int from, int to) {
        if (to - from <= SHORT_BYTES) {
            insert(a, from, to);
            return;
        }
        int[] counts = new int[256];
        for (int i = from; i < to; i++) {
            counts[a[i] - Byte.MIN_VALUE]++;
        }
        int at = from;
        for (int i = 0; i < counts.length; i++) {
            int end = at + counts[i];
            byte value = (byte) (i + Byte.MIN_VALUE);
            while (at < end) {
                a[at++] = value;
            }
        }
    }

    static void sort(short[] a, int from, int to) {
        int length = to - from;
        if (length <= SHORT_CHARS) {
            insert(a, from, to);
        } else if (length < COUNTED_CHARS) {
            int[] wide = new int[length];
            for (int i = 0; i < length; i++) {
                wide[i] = a[from + i];
            }
            sort(wide, 0, length);
            for (int i = 0; i < length; i++) {
                a[from + i] = (short) wide[i];
            }
        } else {
            int[] counts = new int[65536];
            for (int i = from; i < to; i++) {
                counts[a[i] - Short.MIN_VALUE]++;
            }
            int at = from;
            for (int i = 0; at < to; i++) {
                int end = at + counts[i];
                short value = (short) (i + Short.MIN_VALUE);
                while (at < end) {
                    a[at++] = value;
                }
            }
        }
    }

    static void sort(char[] a, int from, int to) {
        int length = to - from;
        if (length <= SHORT_CHARS) {
            insert(a, from, to);
        } else if (length < COUNTED_CHARS) {
            int[] wide = new int[length];
            for (int i = 0; i < length; i++) {
                wide[i] = a[from + i];
            }
            sort(wide, 0, length);
            for (int i = 0; i < length; i++) {
                a[from + i] = (char) wide[i];
            }
        } else {
            int[] counts = new int[65536];
            for (int i = from; i < to; i++) {
                counts[a[i]]++;
            }
            int at = from;
            for (int i = 0; at < to; i++) {
                int end = at + counts[i];
                char value = (char) i;
                while (at < end) {
                    a[at++] = value;
                }
            }
        }
    }

    // True when the range is now in order. A range that already ascends, that never ascends, or that
    // first ascends and then never does is recognized here; any other goes to setAside, unless it
    // is short.
    private static boolean sortNearlyOrdered(int[] a, int from, int to) {
        int peak = from + 1;
        while (peak < to && a[peak - 1] <= a[peak]) {
            peak++;
        }
        if (peak == to) {
            return true;
        }
        int end = peak;
        while (end < to && a[end - 1] >= a[end]) {
            end++;
        }
        if (end < to) {
            return to - from > UNSPLIT_INTS && setAside(a, from, to);
        }
        if (a[from] == a[peak - 1]) {
            reverse(a, from, to);
        } else {
            takeFromEnds(a, from, to);
        }
        return true;
    }

    // For a range that ascends and then never does: what is left of it has its least value at one
    // of its two ends.
    private static void takeFromEnds(int[] a, int from, int to) {
        int[] copy = Arrays.copyOfRange(a, from, to);
        int low = 0;
        int high = copy.length - 1;
        for (int i = from; i < to; i++) {
            a[i] = copy[low] <= copy[high] ? copy[low++] : copy[high--];
        }
    }

    // Cook and Kim's method. The values that stay are moved together at the start of the range and
    // ascend. A value below the last of them leaves with it. So the gap between those that stay and
    // the next to be read is as long as the number set aside, and filling it from there gives the
    // range its values back.
    private static boolean setAside(int[] a, int from, int to) {
        int length = to - from;
        int slack = Math.min(length >>> 3, SLACK);
        int[] aside = new int[slack + (length >>> ASIDE_SHIFT)];
        int kept = from;
        int count = 0;
        for (int i = from; i < to; i++) {
            int value = a[i];
            if (kept == from || a[kept - 1] <= value) {
                a[kept++] = value;
            } else if (count + 2 <= slack + ((i - from) >>> ASIDE_SHIFT)) {
                aside[count++] = a[--kept];
                aside[count++] = value;
            } else {
                System.arraycopy(aside, 0, a, kept, count);
                return false;
            }
        }
        // The range holds all its values again while the sort of those set aside allocates.
        System.arraycopy(aside, 0, a, kept, count);
        if (count <= SHORT_INTS) {
            insert(a, kept, to);
        } else {
            radix(a, kept, to);
        }
        System.arraycopy(a, kept, aside, 0, count);
        // Merged from the top down, so that no value that stays is overwritten before it has moved.
        int left = kept - 1;
        int right = count - 1;
        for (int at = to - 1; right >= 0; at--) {
            a[at] = left >= from && a[left] > aside[right] ? a[left--] : aside[right--];
        }
        return true;
    }

    // True when the range is now in order. A range that already ascends, that never ascends, or that
    // first ascends and then never does is recognized here; any other goes to setAside.
    private static boolean sortNearlyOrdered(long[] a, int from, int to) {
        int peak = from + 1;
        while (peak < to && a[peak - 1] <= a[peak]) {
            peak++;
        }
        if (peak == to) {
            return true;
        }
        int end = peak;
        while (end < to && a[end - 1] >= a[end]) {
            end++;
        }
        if (end < to) {
            return setAside(a, from, to);
        }
        if (a[from] == a[peak - 1]) {
            reverse(a, from, to);
        } else {
            takeFromEnds(a, from, to);
        }
        return true;
    }

    // For a range that ascends and then never does: what is left of it has its least value at one
    // of its two ends.
    private static void takeFromEnds(long[] a, int from, int to) {
        long[] copy = Arrays.copyOfRange(a, from, to);
        int low = 0;
        int high = copy.length - 1;
        for (int i = from; i < to; i++) {
            a[i] = copy[low] <= copy[high] ? copy[low++] : copy[high--];
        }
    }

    // Cook and Kim's method. The values that stay are moved together at the start of the range and
    // ascend. A value below the last of them leaves with it. So the gap between those that stay and
    // the next to be read is as long as the number set aside, and filling it from there gives the
    // range its values back.
    private static boolean setAside(long[] a, int from, int to) {
        int length = to - from;
        int slack = Math.min(length >>> 3, SLACK);
        long[] aside = new long[slack + (length >>> ASIDE_SHIFT)];
        int kept = from;
        int count = 0;
        for (int i = from; i < to; i++) {
            long value = a[i];
            if (kept == from || a[kept - 1] <= value) {
                a[kept++] = value;
            } else if (count + 2 <= slack + ((i - from) >>> ASIDE_SHIFT)) {
                aside[count++] = a[--kept];
                aside[count++] = value;
            } else {
                System.arraycopy(aside, 0, a, kept, count);
                return false;
            }
        }
        // The range holds all its values again while the sort of those set aside allocates.
        System.arraycopy(aside, 0, a, kept, count);
        if (count <= SHORT_LONGS) {
            insert(a, kept, to);
        } else {
            radix(a, kept, to);
        }
        System.arraycopy(a, kept, aside, 0, count);
        // Merged from the top down, so that no value that stays is overwritten before it has moved.
        int left = kept - 1;
        int right = count - 1;
        for (int at = to - 1; right >= 0; at--) {
            a[at] = left >= from && a[left] > aside[right] ? a[left--] : aside[right--];
        }
        return true;
    }

    // The sign bit is flipped so that the bytes order as unsigned digits. A pass whose byte is the
    // same in every element is skipped.
    private static void radix(int[] a, int from, int to) {
        int length = to - from;
        int[] spare = new int[length];
        int[] counts = new int[4 * 256];
        for (int i = from; i < to; i++) {
            int key = a[i] ^ Integer.MIN_VALUE;
            counts[key & 255]++;
            counts[256 + (key >>> 8 & 255)]++;
            counts[512 + (key >>> 16 & 255)]++;
            counts[768 + (key >>> 24)]++;
        }
        int[] source = a;
        int[] target = spare;
        int sourceStart = from;
        int targetStart = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int base = shift / 8 * 256;
            int digit = (source[sourceStart] ^ Integer.MIN_VALUE) >>> shift & 255;
            if (counts[base + digit] == length) {
                continue;
            }
            int next = targetStart;
            for (int i = base; i < base + 256; i++) {
                int count = counts[i];
                counts[i] = next;
                next += count;
            }
            for (int i = sourceStart; i < sourceStart + length; i++) {
                int value = source[i];
                target[counts[base + ((value ^ Integer.MIN_VALUE) >>> shift & 255)]++] = value;
            }
            int[] array = source;
            source = target;
            target = array;
            int start = sourceStart;
            sourceStart = targetStart;
            targetStart = start;
        }
        if (source != a) {
            System.arraycopy(source, 0, a, from, length);
        }
    }

    // One table, counted again for each byte: with eight tables made up front, a short range with few
    // values was slower than a merge sort in a process that had sorted much before (#691).
    private static void radix(long[] a, int from, int to) {
        int length = to - from;
        long[] spare = new long[length];
        int[] counts = new int[256];
        // The bits in which some element differs from the first.
        long varying = 0;
        for (int i = from; i < to; i++) {
            varying |= a[i] ^ a[from];
        }
        long[] source = a;
        long[] target = spare;
        int sourceStart = from;
        int targetStart = 0;
        for (int shift = 0; shift < 64; shift += 8) {
            if ((varying >>> shift & 255) == 0) {
                continue;
            }
            Arrays.fill(counts, 0);
            for (int i = sourceStart; i < sourceStart + length; i++) {
                counts[(int) ((source[i] ^ Long.MIN_VALUE) >>> shift) & 255]++;
            }
            int next = targetStart;
            for (int i = 0; i < 256; i++) {
                int count = counts[i];
                counts[i] = next;
                next += count;
            }
            for (int i = sourceStart; i < sourceStart + length; i++) {
                long value = source[i];
                target[counts[(int) ((value ^ Long.MIN_VALUE) >>> shift) & 255]++] = value;
            }
            long[] array = source;
            source = target;
            target = array;
            int start = sourceStart;
            sourceStart = targetStart;
            targetStart = start;
        }
        if (source != a) {
            System.arraycopy(source, 0, a, from, length);
        }
    }

    private static void insert(int[] a, int from, int to) {
        if (to - from > 1 && a[from] > a[to - 1]) {
            reverse(a, from, to);
        }
        for (int i = from + 1; i < to; i++) {
            int value = a[i];
            int j = i;
            while (j > from && a[j - 1] > value) {
                a[j] = a[j - 1];
                j--;
            }
            a[j] = value;
        }
    }

    private static void insert(long[] a, int from, int to) {
        if (to - from > 1 && a[from] > a[to - 1]) {
            reverse(a, from, to);
        }
        for (int i = from + 1; i < to; i++) {
            long value = a[i];
            int j = i;
            while (j > from && a[j - 1] > value) {
                a[j] = a[j - 1];
                j--;
            }
            a[j] = value;
        }
    }

    private static void insert(short[] a, int from, int to) {
        if (to - from > 1 && a[from] > a[to - 1]) {
            reverse(a, from, to);
        }
        for (int i = from + 1; i < to; i++) {
            short value = a[i];
            int j = i;
            while (j > from && a[j - 1] > value) {
                a[j] = a[j - 1];
                j--;
            }
            a[j] = value;
        }
    }

    private static void insert(char[] a, int from, int to) {
        if (to - from > 1 && a[from] > a[to - 1]) {
            reverse(a, from, to);
        }
        for (int i = from + 1; i < to; i++) {
            char value = a[i];
            int j = i;
            while (j > from && a[j - 1] > value) {
                a[j] = a[j - 1];
                j--;
            }
            a[j] = value;
        }
    }

    private static void insert(byte[] a, int from, int to) {
        if (to - from > 1 && a[from] > a[to - 1]) {
            reverse(a, from, to);
        }
        for (int i = from + 1; i < to; i++) {
            byte value = a[i];
            int j = i;
            while (j > from && a[j - 1] > value) {
                a[j] = a[j - 1];
                j--;
            }
            a[j] = value;
        }
    }

    private static void reverse(int[] a, int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            int value = a[low];
            a[low] = a[high];
            a[high] = value;
        }
    }

    private static void reverse(long[] a, int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            long value = a[low];
            a[low] = a[high];
            a[high] = value;
        }
    }

    private static void reverse(short[] a, int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            short value = a[low];
            a[low] = a[high];
            a[high] = value;
        }
    }

    private static void reverse(char[] a, int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            char value = a[low];
            a[low] = a[high];
            a[high] = value;
        }
    }

    private static void reverse(byte[] a, int from, int to) {
        for (int low = from, high = to - 1; low < high; low++, high--) {
            byte value = a[low];
            a[low] = a[high];
            a[high] = value;
        }
    }
}
