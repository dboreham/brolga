package brolga.internal;

/**
 * Punycode, the procedures of RFC 3492 section 6 with the parameters of section 5. Both take what
 * fits in one DNS label: time grows with the square of the length, and the encoder's arithmetic
 * cannot overflow for {@link #MAX_LENGTH} code points.
 */
public final class Punycode {
    /** The longest input either direction takes. */
    public static final int MAX_LENGTH = 63;

    private static final int BASE = 36;
    private static final int T_MIN = 1;
    private static final int T_MAX = 26;
    private static final int SKEW = 38;
    private static final int DAMP = 700;
    private static final int INITIAL_BIAS = 72;
    private static final int INITIAL_N = 0x80;
    private static final char DELIMITER = '-';

    private Punycode() {
    }

    /** Appends the encoding of {@code s}, at most {@link #MAX_LENGTH} code points, to {@code out}. */
    public static void encode(String s, StringBuilder out) {
        int length = s.codePointCount(0, s.length());
        assert length <= MAX_LENGTH;
        int[] input = new int[length];
        int basic = 0;
        for (int i = 0, at = 0; i < length; i++) {
            input[i] = s.codePointAt(at);
            at += Character.charCount(input[i]);
            if (input[i] < INITIAL_N) {
                out.append((char) input[i]);
                basic++;
            }
        }
        if (basic > 0) {
            out.append(DELIMITER);
        }
        int n = INITIAL_N;
        int delta = 0;
        int bias = INITIAL_BIAS;
        int handled = basic;
        while (handled < length) {
            int next = Integer.MAX_VALUE;
            for (int c : input) {
                if (c >= n && c < next) {
                    next = c;
                }
            }
            delta += (next - n) * (handled + 1);
            n = next;
            for (int c : input) {
                if (c < n) {
                    delta++;
                }
                if (c == n) {
                    int q = delta;
                    for (int k = BASE; ; k += BASE) {
                        int t = threshold(k, bias);
                        if (q < t) {
                            break;
                        }
                        out.append(digit(t + (q - t) % (BASE - t)));
                        q = (q - t) / (BASE - t);
                    }
                    out.append(digit(q));
                    bias = adapt(delta, handled + 1, handled == basic);
                    delta = 0;
                    handled++;
                }
            }
            delta++;
            n++;
        }
    }

    /**
     * The text that {@code s} from {@code start} on encodes, or null when it encodes none: a
     * character that is no digit, an early end, an overflow or a value that is no scalar value.
     * The part decoded is at most {@link #MAX_LENGTH} characters.
     */
    public static String decode(String s, int start) {
        int end = s.length();
        assert end - start <= MAX_LENGTH;
        int[] output = new int[end - start];
        int length = 0;
        int delimiter = s.lastIndexOf(DELIMITER);
        for (int i = start; i < delimiter; i++) {
            char c = s.charAt(i);
            if (c >= INITIAL_N) {
                return null;
            }
            output[length++] = c;
        }
        // A delimiter with nothing before it is not consumed, and then fails as a digit.
        int in = length > 0 ? delimiter + 1 : start;
        int n = INITIAL_N;
        int i = 0;
        int bias = INITIAL_BIAS;
        while (in < end) {
            int old = i;
            int w = 1;
            for (int k = BASE; ; k += BASE) {
                if (in == end) {
                    return null;
                }
                int digit = value(s.charAt(in++));
                if (digit < 0 || digit > (Integer.MAX_VALUE - i) / w) {
                    return null;
                }
                i += digit * w;
                int t = threshold(k, bias);
                if (digit < t) {
                    break;
                }
                if (w > Integer.MAX_VALUE / (BASE - t)) {
                    return null;
                }
                w *= BASE - t;
            }
            int points = length + 1;
            bias = adapt(i - old, points, old == 0);
            if (i / points > Character.MAX_CODE_POINT - n) {
                return null;
            }
            n += i / points;
            i %= points;
            if (n >= Character.MIN_SURROGATE && n <= Character.MAX_SURROGATE) {
                return null;
            }
            System.arraycopy(output, i, output, i + 1, length - i);
            output[i++] = n;
            length++;
        }
        StringBuilder text = new StringBuilder(length);
        for (int k = 0; k < length; k++) {
            text.appendCodePoint(output[k]);
        }
        return text.toString();
    }

    private static int threshold(int k, int bias) {
        return k <= bias ? T_MIN : k >= bias + T_MAX ? T_MAX : k - bias;
    }

    private static int adapt(int delta, int points, boolean first) {
        delta = first ? delta / DAMP : delta / 2;
        delta += delta / points;
        int k = 0;
        while (delta > (BASE - T_MIN) * T_MAX / 2) {
            delta /= BASE - T_MIN;
            k += BASE;
        }
        return k + (BASE - T_MIN + 1) * delta / (delta + SKEW);
    }

    private static char digit(int value) {
        return (char) (value < 26 ? 'a' + value : '0' + value - 26);
    }

    private static int value(char c) {
        if (c >= 'a' && c <= 'z') {
            return c - 'a';
        }
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        return c >= '0' && c <= '9' ? c - '0' + 26 : -1;
    }
}
