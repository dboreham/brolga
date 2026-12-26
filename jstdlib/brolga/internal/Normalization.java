package brolga.internal;

/**
 * Unicode Normalization Forms D and C, as Unicode Standard Annex #15 defines them: full canonical
 * decomposition, the canonical ordering of combining marks and, for form C, canonical composition.
 * Hangul syllables decompose and compose by the arithmetic of section 3.12 of the Unicode
 * Standard. A lone surrogate is kept as it is.
 */
public final class Normalization {
    private static final int SYLLABLE_BASE = 0xAC00;
    private static final int LEADING_BASE = 0x1100;
    private static final int VOWEL_BASE = 0x1161;
    /** One before the first trailing consonant, so that offset 0 means none. */
    private static final int TRAILING_BASE = 0x11A7;
    private static final int LEADING_COUNT = 19;
    private static final int VOWEL_COUNT = 21;
    private static final int TRAILING_COUNT = 28;
    private static final int SYLLABLE_COUNT = LEADING_COUNT * VOWEL_COUNT * TRAILING_COUNT;

    /** Below this every text is in form C already. */
    private static final char FIRST_COMBINING_MARK = 0x300;

    private static final int[] DECOMPOSITIONS = codePoints(NormalizationData.DECOMPOSITIONS);
    private static final int[] COMPOSITIONS = codePoints(NormalizationData.COMPOSITIONS);
    private static final int[] COMBINING_CLASSES = codePoints(NormalizationData.COMBINING_CLASSES);

    private int[] text;
    private int length;

    private Normalization(int capacity) {
        text = new int[capacity];
    }

    /** {@code s} in Normalization Form D. */
    public static String nfd(String s) {
        Normalization result = decompose(s);
        return result.toText();
    }

    /** {@code s} in Normalization Form C; {@code s} itself when it cannot differ. */
    public static String nfc(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) < FIRST_COMBINING_MARK) {
            i++;
        }
        if (i == s.length()) {
            return s;
        }
        Normalization result = decompose(s);
        result.compose();
        return result.toText();
    }

    private static Normalization decompose(String s) {
        Normalization result = new Normalization(s.length() + 4);
        int i = 0;
        while (i < s.length()) {
            int c = s.codePointAt(i);
            result.addDecomposed(c);
            i += Character.charCount(c);
        }
        result.order();
        return result;
    }

    private void add(int c) {
        if (length == text.length) {
            int[] wider = new int[length * 2];
            System.arraycopy(text, 0, wider, 0, length);
            text = wider;
        }
        text[length++] = c;
    }

    private void addDecomposed(int c) {
        int syllable = c - SYLLABLE_BASE;
        if (syllable >= 0 && syllable < SYLLABLE_COUNT) {
            add(LEADING_BASE + syllable / (VOWEL_COUNT * TRAILING_COUNT));
            add(VOWEL_BASE + syllable % (VOWEL_COUNT * TRAILING_COUNT) / TRAILING_COUNT);
            if (syllable % TRAILING_COUNT != 0) {
                add(TRAILING_BASE + syllable % TRAILING_COUNT);
            }
            return;
        }
        int low = 0;
        int high = DECOMPOSITIONS.length / 3 - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int found = DECOMPOSITIONS[mid * 3];
            if (found < c) {
                low = mid + 1;
            } else if (found > c) {
                high = mid - 1;
            } else {
                // A mapping's characters may decompose further.
                addDecomposed(DECOMPOSITIONS[mid * 3 + 1]);
                if (DECOMPOSITIONS[mid * 3 + 2] != 0) {
                    addDecomposed(DECOMPOSITIONS[mid * 3 + 2]);
                }
                return;
            }
        }
        add(c);
    }

    private static int combiningClass(int c) {
        int low = 0;
        int high = COMBINING_CLASSES.length / 3 - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (COMBINING_CLASSES[mid * 3 + 1] < c) {
                low = mid + 1;
            } else if (COMBINING_CLASSES[mid * 3] > c) {
                high = mid - 1;
            } else {
                return COMBINING_CLASSES[mid * 3 + 2];
            }
        }
        return 0;
    }

    /**
     * The Canonical Ordering Algorithm: each run of non-starters sorted by combining class,
     * keeping the order of equal classes.
     */
    private void order() {
        int start = 0;
        while (start < length) {
            int end = start;
            while (end < length && combiningClass(text[end]) != 0) {
                end++;
            }
            if (end - start > 1) {
                sortByClass(start, end);
            }
            start = end + 1;
        }
    }

    /** A counting sort, so that a long run of marks takes time linear in its length. */
    private void sortByClass(int start, int end) {
        int[] next = new int[256];
        for (int i = start; i < end; i++) {
            next[combiningClass(text[i])]++;
        }
        int position = 0;
        for (int value = 0; value < next.length; value++) {
            int count = next[value];
            next[value] = position;
            position += count;
        }
        int[] sorted = new int[end - start];
        for (int i = start; i < end; i++) {
            sorted[next[combiningClass(text[i])]++] = text[i];
        }
        System.arraycopy(sorted, 0, text, start, sorted.length);
    }

    /** The Canonical Composition Algorithm, over the decomposed and ordered text. */
    private void compose() {
        int starter = -1;
        int lastClass = 0;
        int kept = 0;
        for (int i = 0; i < length; i++) {
            int c = text[i];
            int combining = combiningClass(c);
            // A character is blocked from the starter when one kept between them is a starter
            // or has a class at least as high; the classes there only rise.
            if (starter >= 0 && (kept == starter + 1 || lastClass < combining)) {
                int composite = composite(text[starter], c);
                if (composite >= 0) {
                    text[starter] = composite;
                    continue;
                }
            }
            if (combining == 0) {
                starter = kept;
            }
            lastClass = combining;
            text[kept++] = c;
        }
        length = kept;
    }

    /** The primary composite of the pair, or -1. */
    private static int composite(int first, int second) {
        if (first >= LEADING_BASE && first < LEADING_BASE + LEADING_COUNT
                && second >= VOWEL_BASE && second < VOWEL_BASE + VOWEL_COUNT) {
            return SYLLABLE_BASE + ((first - LEADING_BASE) * VOWEL_COUNT + second - VOWEL_BASE)
                    * TRAILING_COUNT;
        }
        int syllable = first - SYLLABLE_BASE;
        if (syllable >= 0 && syllable < SYLLABLE_COUNT && syllable % TRAILING_COUNT == 0
                && second > TRAILING_BASE && second < TRAILING_BASE + TRAILING_COUNT) {
            return first + second - TRAILING_BASE;
        }
        int low = 0;
        int high = COMPOSITIONS.length / 3 - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int difference = COMPOSITIONS[mid * 3] - first;
            if (difference == 0) {
                difference = COMPOSITIONS[mid * 3 + 1] - second;
            }
            if (difference < 0) {
                low = mid + 1;
            } else if (difference > 0) {
                high = mid - 1;
            } else {
                return COMPOSITIONS[mid * 3 + 2];
            }
        }
        return -1;
    }

    private String toText() {
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.appendCodePoint(text[i]);
        }
        return out.toString();
    }

    private static int[] codePoints(String s) {
        int[] result = new int[s.codePointCount(0, s.length())];
        int at = 0;
        for (int i = 0; i < result.length; i++) {
            result[i] = s.codePointAt(at);
            at += Character.charCount(result[i]);
        }
        return result;
    }
}
