package java.util;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;
import java.util.stream.IntStream;

/**
 * A growable vector of bits stored in 64-bit words. {@link #size()} reports the words held, which
 * grow to the larger of twice the current count and the count a write needs. A set created with
 * an explicit size keeps its words when cloned; any other set is trimmed to the words in use.
 */
public class BitSet implements Cloneable, Serializable {
    private static final long serialVersionUID = 7997698588986878753L;

    private long[] words;

    /** The number of words up to and including the highest nonzero one. */
    private int used;

    /** Whether the constructor fixed the word count, which then survives {@link #clone()}. */
    private boolean fixedSize;

    public BitSet() {
        words = new long[1];
    }

    public BitSet(int nbits) {
        if (nbits < 0) {
            throw new NegativeArraySizeException("nbits < 0: " + nbits);
        }
        words = new long[wordCount(nbits)];
        fixedSize = true;
    }

    private BitSet(long[] words) {
        this.words = words;
        this.used = words.length;
    }

    private static int wordCount(int nbits) {
        return (int) (((long) nbits + 63) >>> 6);
    }

    private static int wordOf(int bitIndex) {
        return bitIndex >>> 6;
    }

    public static BitSet valueOf(long[] longs) {
        int n = longs.length;
        while (n > 0 && longs[n - 1] == 0) {
            n--;
        }
        return new BitSet(Arrays.copyOf(longs, n));
    }

    /** A set that keeps {@code longs} as its words, cut after the highest nonzero one. */
    private static BitSet owning(long[] longs) {
        BitSet set = new BitSet(longs);
        set.trimUsed();
        if (set.used < longs.length) {
            set.words = Arrays.copyOf(longs, set.used);
        }
        return set;
    }

    public static BitSet valueOf(LongBuffer lb) {
        // The copy is read, so that the buffer's position stays.
        long[] longs = new long[lb.remaining()];
        lb.duplicate().get(longs);
        return owning(longs);
    }

    public static BitSet valueOf(byte[] bytes) {
        return valueOf(ByteBuffer.wrap(bytes));
    }

    public static BitSet valueOf(ByteBuffer bb) {
        ByteBuffer little = bb.slice().order(ByteOrder.LITTLE_ENDIAN);
        int length = little.remaining();
        long[] longs = new long[(int) ((length + 7L) >>> 3)];
        int whole = length >>> 3;
        for (int i = 0; i < whole; i++) {
            longs[i] = little.getLong(8 * i);
        }
        for (int i = 8 * whole; i < length; i++) {
            longs[whole] |= (little.get(i) & 0xFFL) << 8 * i;
        }
        return owning(longs);
    }

    public byte[] toByteArray() {
        // With bit Integer.MAX_VALUE set, length() is negative as an int.
        byte[] bytes = new byte[(int) ((Integer.toUnsignedLong(length()) + 7) >>> 3)];
        for (int i = 0; i < bytes.length; i++) {
            // Byte i holds bits 8i to 8i + 7; a shift count is taken mod 64.
            bytes[i] = (byte) (words[i >>> 3] >>> 8 * i);
        }
        return bytes;
    }

    public long[] toLongArray() {
        return Arrays.copyOf(words, used);
    }

    private static void checkIndex(int bitIndex) {
        if (bitIndex < 0) {
            throw new IndexOutOfBoundsException("bitIndex < 0: " + bitIndex);
        }
    }

    private static void checkFromTo(int fromIndex, int toIndex) {
        // In order from a start of 0 or more, both are valid.
        if (fromIndex >= 0 && fromIndex <= toIndex) {
            return;
        }
        throw new IndexOutOfBoundsException(fromIndex < 0 ? "fromIndex < 0: " + fromIndex
                : toIndex < 0 ? "toIndex < 0: " + toIndex
                : "fromIndex: " + fromIndex + " > toIndex: " + toIndex);
    }

    /** For a search that goes down, where -1 is allowed and finds nothing. */
    private static void checkFromDown(int fromIndex) {
        if (fromIndex < -1) {
            throw new IndexOutOfBoundsException("fromIndex < -1: " + fromIndex);
        }
    }

    /** Makes room for {@code count} words and marks them in use. */
    private void use(int count) {
        if (words.length < count) {
            words = Arrays.copyOf(words, Math.max(2 * words.length, count));
            fixedSize = false;
        }
        used = Math.max(used, count);
    }

    /** Lowers {@link #used} past any zero words at the top. */
    private void trimUsed() {
        while (used > 0 && words[used - 1] == 0) {
            used--;
        }
    }

    public void flip(int bitIndex) {
        checkIndex(bitIndex);
        int w = wordOf(bitIndex);
        use(w + 1);
        words[w] ^= 1L << bitIndex;
        trimUsed();
    }

    public void flip(int fromIndex, int toIndex) {
        checkFromTo(fromIndex, toIndex);
        if (fromIndex == toIndex) {
            return;
        }
        int last = wordOf(toIndex - 1);
        use(last + 1);
        // The first word starts at fromIndex and the later ones at their lowest bit.
        long mask = -1L << fromIndex;
        for (int w = wordOf(fromIndex); w < last; w++) {
            words[w] ^= mask;
            mask = -1L;
        }
        words[last] ^= mask & -1L >>> -toIndex;
        trimUsed();
    }

    public void set(int bitIndex) {
        checkIndex(bitIndex);
        int w = wordOf(bitIndex);
        use(w + 1);
        words[w] |= 1L << bitIndex;
    }

    public void set(int bitIndex, boolean value) {
        if (value) {
            set(bitIndex);
        } else {
            clear(bitIndex);
        }
    }

    public void set(int fromIndex, int toIndex) {
        checkFromTo(fromIndex, toIndex);
        if (fromIndex == toIndex) {
            return;
        }
        int last = wordOf(toIndex - 1);
        use(last + 1);
        long mask = -1L << fromIndex;
        for (int w = wordOf(fromIndex); w < last; w++) {
            words[w] |= mask;
            mask = -1L;
        }
        words[last] |= mask & -1L >>> -toIndex;
    }

    public void set(int fromIndex, int toIndex, boolean value) {
        if (value) {
            set(fromIndex, toIndex);
        } else {
            clear(fromIndex, toIndex);
        }
    }

    public void clear(int bitIndex) {
        checkIndex(bitIndex);
        int w = wordOf(bitIndex);
        // A word that is not in use is zero already, and only one that empties can lower the count.
        if (w < used && (words[w] &= ~(1L << bitIndex)) == 0) {
            trimUsed();
        }
    }

    public void clear(int fromIndex, int toIndex) {
        checkFromTo(fromIndex, toIndex);
        // Every bit from length() on is clear already; length() is unsigned here, as in toByteArray.
        toIndex = (int) Math.min(toIndex, Integer.toUnsignedLong(length()));
        if (fromIndex >= toIndex) {
            return;
        }
        int last = wordOf(toIndex - 1);
        long mask = -1L << fromIndex;
        for (int w = wordOf(fromIndex); w < last; w++) {
            words[w] &= ~mask;
            mask = -1L;
        }
        words[last] &= ~(mask & -1L >>> -toIndex);
        trimUsed();
    }

    public void clear() {
        while (used > 0) {
            words[--used] = 0;
        }
    }

    public boolean get(int bitIndex) {
        checkIndex(bitIndex);
        int w = wordOf(bitIndex);
        return w < used && (words[w] & (1L << bitIndex)) != 0;
    }

    public BitSet get(int fromIndex, int toIndex) {
        checkFromTo(fromIndex, toIndex);
        // length() is negative with bit Integer.MAX_VALUE set, and the JVM then finds no bits in
        // any range (BitSetRanges, "top").
        int width = Math.max(Math.min(toIndex, length()), fromIndex) - fromIndex;
        // The JVM's size() is the range cut at length(), and clone() keeps it (LibBitSetProbe).
        BitSet range = new BitSet(width);
        int count = range.words.length;
        for (int i = 0, w = wordOf(fromIndex); i < count; i++, w++) {
            long above = w + 1 < used ? words[w + 1] : 0;
            // Two shifts, so that nothing comes from above when fromIndex starts a word.
            range.words[i] = words[w] >>> fromIndex | above << 1 << ~fromIndex;
        }
        if (count > 0) {
            range.words[count - 1] &= -1L >>> -width;
            range.used = count;
            range.trimUsed();
        }
        return range;
    }

    public int nextSetBit(int fromIndex) {
        checkFromTo(fromIndex, Integer.MAX_VALUE);
        // The shift drops the bits below `low` in the first word, and none in the words above.
        for (int w = wordOf(fromIndex), low = fromIndex & 63; w < used; w++, low = 0) {
            long word = words[w] >>> low;
            if (word != 0) {
                return 64 * w + low + Long.numberOfTrailingZeros(word);
            }
        }
        return -1;
    }

    public int nextClearBit(int fromIndex) {
        checkFromTo(fromIndex, Integer.MAX_VALUE);
        // Every bit beyond the words in use is clear, so the loop ends there at the latest. With
        // all bits up to Integer.MAX_VALUE set the answer overflows, as on the JVM (LibBitSetProbe).
        for (int w = wordOf(fromIndex), low = fromIndex & 63;; w++, low = 0) {
            long word = (w < used ? ~words[w] : -1L) >>> low;
            if (word != 0) {
                return 64 * w + low + Long.numberOfTrailingZeros(word);
            }
        }
    }

    public int previousSetBit(int fromIndex) {
        checkFromDown(fromIndex);
        // Nothing is set from length() on.
        int from = Math.min(fromIndex, length() - 1);
        // The shift drops the bits above `from` in its own word, and none in the words below.
        for (int w = from >> 6, top = from & 63; w >= 0; w--, top = 63) {
            long word = words[w] << 63 - top;
            if (word != 0) {
                return 64 * w + top - Long.numberOfLeadingZeros(word);
            }
        }
        return -1;
    }

    public int previousClearBit(int fromIndex) {
        checkFromDown(fromIndex);
        // A -1 gives word -1, so the loop does not run.
        for (int w = fromIndex >> 6, top = fromIndex & 63; w >= 0; w--, top = 63) {
            long word = (w < used ? ~words[w] : -1L) << 63 - top;
            if (word != 0) {
                return 64 * w + top - Long.numberOfLeadingZeros(word);
            }
        }
        return -1;
    }

    public int length() {
        if (used == 0) {
            return 0;
        }
        // With bit Integer.MAX_VALUE set the sum overflows, as on the JVM (FlaggedRewrite
        // "length at the top").
        return 64 * used - Long.numberOfLeadingZeros(words[used - 1]);
    }

    public boolean isEmpty() {
        return used == 0;
    }

    public boolean intersects(BitSet set) {
        // Only the words that both sets use can share a bit.
        int shared = Math.min(set.used, used);
        for (int i = 0; i < shared; i++) {
            if ((words[i] & set.words[i]) != 0) {
                return true;
            }
        }
        return false;
    }

    public int cardinality() {
        int count = 0;
        for (int i = 0; i < used; i++) {
            count += Long.bitCount(words[i]);
        }
        return count;
    }

    public void and(BitSet set) {
        // An empty receiver reads nothing of the argument below.
        Objects.requireNonNull(set);
        // A word the argument does not use is zero there, so it is zero in the result.
        for (int i = 0; i < used; i++) {
            words[i] &= i < set.used ? set.words[i] : 0;
        }
        trimUsed();
    }

    public void or(BitSet set) {
        int count = set.used;
        use(count);
        // The top word of the result is nonzero in one of the two sets, so none needs trimming.
        for (int i = 0; i < count; i++) {
            words[i] |= set.words[i];
        }
    }

    public void xor(BitSet set) {
        // Read once: with this set as the argument, the words turn to zero and stay counted.
        int count = set.used;
        use(count);
        for (int i = 0; i < count; i++) {
            words[i] ^= set.words[i];
        }
        trimUsed();
    }

    public void andNot(BitSet set) {
        // Only the words that both sets use can change.
        int shared = Math.min(set.used, used);
        for (int i = 0; i < shared; i++) {
            words[i] &= ~set.words[i];
        }
        trimUsed();
    }

    /** The algorithm the specification of {@code BitSet.hashCode} gives. */
    @Override
    public int hashCode() {
        long h = 1234;
        for (int i = used; --i >= 0;) {
            h ^= words[i] * (i + 1);
        }
        return (int) ((h >> 32) ^ h);
    }

    public int size() {
        return words.length * 64;
    }

    @Override
    public boolean equals(Object obj) {
        // The highest used word is never zero, so the same bits mean the same used words.
        return obj instanceof BitSet other && Arrays.equals(words, 0, used, other.words, 0, other.used);
    }

    @Override
    public Object clone() {
        BitSet copy = new BitSet(fixedSize ? words.clone() : Arrays.copyOf(words, used));
        copy.used = used;
        copy.fixedSize = fixedSize;
        return copy;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        for (int i = nextSetBit(0); i >= 0; i = i == Integer.MAX_VALUE ? -1 : nextSetBit(i + 1)) {
            if (b.length() > 1) {
                b.append(", ");
            }
            b.append(i);
        }
        return b.append('}').toString();
    }

    /** The set bits in ascending order, read when the terminal operation starts. */
    public IntStream stream() {
        return IntStream.__jrtFromIterator(() -> new PrimitiveIterator.OfInt() {
            private int next = nextSetBit(0);

            @Override
            public boolean hasNext() {
                return next >= 0;
            }

            @Override
            public int nextInt() {
                if (next < 0) {
                    throw new NoSuchElementException();
                }
                int bit = next;
                next = bit == Integer.MAX_VALUE ? -1 : nextSetBit(bit + 1);
                return bit;
            }
        }, Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SORTED);
    }
}
