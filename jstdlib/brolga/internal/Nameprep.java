package brolga.internal;

import java.text.ParseException;

/**
 * Nameprep, the stringprep profile of RFC 3491, over the steps of RFC 3454: mapping (tables B.1
 * and B.2), Normalization Form KC of Unicode 3.2, prohibited characters (tables C) and the rules
 * for right-to-left text (section 6). The messages and offsets of its exceptions are the ones the
 * fixture {@code IdnErrors} prints on the JVM. Time is linear in the label's length.
 */
public final class Nameprep {
    private static final int[] RUNS = codePoints(IdnData.RUNS);
    private static final int[] ALTERNATE_RUNS = codePoints(IdnData.ALTERNATE_RUNS);
    private static final int[] EXPANSIONS = codePoints(IdnData.EXPANSIONS);
    /** Where each entry of {@link #EXPANSIONS} starts. */
    private static final int[] EXPANSION_STARTS = starts(EXPANSIONS);
    private static final int[] PROHIBITED = codePoints(IdnData.PROHIBITED);
    private static final int[] UNASSIGNED = codePoints(IdnData.UNASSIGNED);
    private static final int[] RIGHT_TO_LEFT = codePoints(IdnData.RIGHT_TO_LEFT);
    private static final int[] LEFT_TO_RIGHT = codePoints(IdnData.LEFT_TO_RIGHT);

    private Nameprep() {
    }

    /** {@code label} prepared; code points unassigned in Unicode 3.2 pass only when allowed. */
    public static String prepare(String label, boolean allowUnassigned) throws ParseException {
        StringBuilder out = new StringBuilder(label.length());
        // Segments of assigned characters are normalized. An unassigned one has no mapping, class 0
        // and no composition in Unicode 3.2, so it ends a segment and is kept as it is, whatever a
        // later version says of it.
        StringBuilder segment = new StringBuilder(label.length());
        boolean surrogate = false;
        int i = 0;
        while (i < label.length()) {
            int c = label.codePointAt(i);
            i += Character.charCount(c);
            if (!isSurrogate(c) && contains(UNASSIGNED, c)) {
                if (!allowUnassigned) {
                    throw new ParseException(
                            "An unassigned code point was found in the input " + label, i);
                }
                out.append(Normalization.nfc(segment.toString())).appendCodePoint(c);
                segment.setLength(0);
            } else {
                // Checked here, because deleting what is between two would join them into a pair.
                surrogate |= isSurrogate(c);
                map(c, segment);
            }
        }
        String prepared = out.append(Normalization.nfc(segment.toString())).toString();
        check(prepared, surrogate);
        return prepared;
    }

    private static void check(String s, boolean prohibited) throws ParseException {
        boolean rightToLeft = false;
        int lastLeftToRight = -1;
        int lastStrong = 0;
        boolean firstRightToLeft = false;
        boolean lastRightToLeft = false;
        int i = 0;
        while (i < s.length()) {
            int c = s.codePointAt(i);
            prohibited |= isSurrogate(c) || contains(PROHIBITED, c);
            lastRightToLeft = contains(RIGHT_TO_LEFT, c);
            if (lastRightToLeft) {
                rightToLeft = true;
                firstRightToLeft |= i == 0;
                lastStrong = i + Character.charCount(c) - 1;
            } else if (contains(LEFT_TO_RIGHT, c)) {
                lastLeftToRight = i;
                lastStrong = i + Character.charCount(c) - 1;
            }
            i += Character.charCount(c);
        }
        if (prohibited) {
            throw new ParseException("A prohibited code point was found in the input" + s, 0);
        }
        if (rightToLeft && (lastLeftToRight >= 0 || !firstRightToLeft || !lastRightToLeft)) {
            throw new ParseException(
                    "The input does not conform to the rules for BiDi code points." + s, lastStrong);
        }
    }

    private static boolean isSurrogate(int c) {
        return c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE;
    }

    private static void map(int c, StringBuilder out) {
        int run = find(RUNS, c);
        if (run >= 0) {
            out.appendCodePoint(RUNS[run + 2] + c - RUNS[run]);
            return;
        }
        run = find(ALTERNATE_RUNS, c);
        if (run >= 0 && (c - ALTERNATE_RUNS[run]) % 2 == 0) {
            out.appendCodePoint(ALTERNATE_RUNS[run + 2] + c - ALTERNATE_RUNS[run]);
            return;
        }
        int low = 0;
        int high = EXPANSION_STARTS.length - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int at = EXPANSION_STARTS[mid];
            if (EXPANSIONS[at] < c) {
                low = mid + 1;
            } else if (EXPANSIONS[at] > c) {
                high = mid - 1;
            } else {
                for (int k = 0; k < EXPANSIONS[at + 1]; k++) {
                    out.appendCodePoint(EXPANSIONS[at + 2 + k]);
                }
                return;
            }
        }
        out.appendCodePoint(c);
    }

    /** The index of the run of three that spans {@code c}, or -1. */
    private static int find(int[] runs, int c) {
        int low = 0;
        int high = runs.length / 3 - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (runs[mid * 3 + 1] < c) {
                low = mid + 1;
            } else if (runs[mid * 3] > c) {
                high = mid - 1;
            } else {
                return mid * 3;
            }
        }
        return -1;
    }

    /** Whether an odd number of the boundaries are at or below {@code c}. */
    private static boolean contains(int[] boundaries, int c) {
        int low = 0;
        int high = boundaries.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (boundaries[mid] <= c) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return (low & 1) != 0;
    }

    private static int[] starts(int[] expansions) {
        int count = 0;
        for (int at = 0; at < expansions.length; at += 2 + expansions[at + 1]) {
            count++;
        }
        int[] starts = new int[count];
        int at = 0;
        for (int i = 0; i < count; i++) {
            starts[i] = at;
            at += 2 + expansions[at + 1];
        }
        return starts;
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
