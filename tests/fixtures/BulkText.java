import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Comparing, encoding and decoding at each length to 70, with a difference at each position. */
public class BulkText {
    static long digest;
    static int calls;

    static void see(int value) {
        digest = digest * 31 + value;
        calls++;
    }

    static void see(byte[] bytes) {
        see(bytes.length);
        for (byte b : bytes) {
            see(b);
        }
    }

    static void see(String text) {
        see(text.length());
        for (int i = 0; i < text.length(); i++) {
            see(text.charAt(i));
        }
    }

    static void report(String label) {
        System.out.println(label + " " + calls + " " + digest);
        digest = 0;
        calls = 0;
    }

    static final Charset[] CHARSETS = {
        StandardCharsets.UTF_8, StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1
    };

    static char[] text(int length) {
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = (char) ('!' + i % 90);
        }
        return chars;
    }

    static void encoding() {
        char[][] odd = {
            {'\u007f'}, {'\u0080'}, {'ÿ'}, {'Ā'}, {'\u0800'}, {'￿'}, {'\uD800'}, {'\uDBFF'},
            {'\uDC00'}, {'\uDFFF'}, {'\uD83D', '\uDE00'}, {'\uDE00', '\uD83D'}
        };
        for (int length = 0; length <= 70; length++) {
            for (Charset charset : CHARSETS) {
                see(new String(text(length)).getBytes(charset));
            }
            for (char[] insert : odd) {
                for (int at = 0; at + insert.length <= length; at++) {
                    char[] chars = text(length);
                    System.arraycopy(insert, 0, chars, at, insert.length);
                    String s = new String(chars);
                    for (Charset charset : CHARSETS) {
                        see(s.getBytes(charset));
                    }
                }
            }
        }
        report("encode");
    }

    static void decoding() {
        int[][] odd = {
            {0x7F}, {0x80}, {0xBF}, {0xC0}, {0xC2}, {0xC2, 0xA9}, {0xE0, 0x80}, {0xE2, 0x82},
            {0xE2, 0x82, 0xAC}, {0xED, 0xA0, 0x80}, {0xF0, 0x9F, 0x98}, {0xF0, 0x9F, 0x98, 0x80},
            {0xF4, 0x90}, {0xF5}, {0xFF}
        };
        for (int length = 0; length <= 70; length++) {
            byte[] plain = new byte[length + 20];
            for (int i = 0; i < plain.length; i++) {
                plain[i] = (byte) ('!' + i % 90);
            }
            for (Charset charset : CHARSETS) {
                see(new String(Arrays.copyOf(plain, length), charset));
                for (int offset = 0; offset < 16; offset++) {
                    see(new String(plain, offset, length, charset));
                }
            }
            for (int[] insert : odd) {
                // The sequence may also be cut off by the end of the input.
                for (int at = 0; at < length; at++) {
                    int offset = at % 16;
                    byte[] bytes = plain.clone();
                    for (int k = 0; k < insert.length; k++) {
                        bytes[offset + at + k] = (byte) insert[k];
                    }
                    for (Charset charset : CHARSETS) {
                        see(new String(bytes, offset, length, charset));
                    }
                }
            }
        }
        report("decode");
    }

    static void comparing() {
        for (int length = 0; length <= 70; length++) {
            char[] a = text(length);
            String s = new String(a);
            see(s.compareTo(new String(a)));
            see(s.compareTo(new String(text(length + 1))));
            see(new String(text(length + 9)).compareTo(s));
            for (int at = 0; at < length; at++) {
                for (char other : new char[] {0, 'Ā', '￿', (char) (a[at] + 1)}) {
                    char[] b = a.clone();
                    b[at] = other;
                    b[length - 1] ^= 1;
                    see(s.compareTo(new String(b)));
                    see(new String(b).compareTo(s));
                    see(s.equals(new String(b)) ? 1 : 0);
                    see(Arrays.mismatch(a, b));
                    see(Arrays.equals(a, b) ? 1 : 0);
                }
            }
        }
        report("chars");
    }

    static void arrays() {
        for (int length = 0; length <= 70; length++) {
            byte[] b = new byte[length];
            short[] s = new short[length];
            int[] i = new int[length];
            long[] l = new long[length];
            boolean[] z = new boolean[length];
            see(Arrays.mismatch(b, b.clone()));
            see(Arrays.mismatch(b, new byte[length + 1]));
            see(Arrays.mismatch(new long[length + 3], l));
            for (int at = 0; at < length; at++) {
                byte[] b2 = b.clone();
                b2[at] = -1;
                short[] s2 = s.clone();
                s2[at] = 0x100;
                int[] i2 = i.clone();
                i2[at] = 0x01000000;
                long[] l2 = l.clone();
                l2[at] = Long.MIN_VALUE;
                boolean[] z2 = z.clone();
                z2[at] = true;
                see(Arrays.mismatch(b, b2));
                see(Arrays.mismatch(s, s2));
                see(Arrays.mismatch(i, i2));
                see(Arrays.mismatch(l, l2));
                see(Arrays.mismatch(z, z2));
                see(Arrays.equals(i, i2) ? 1 : 0);
                see(Arrays.compare(l, l2));
                // Ranges that start at different offsets.
                int from = at % 9;
                see(Arrays.mismatch(b2, from, length, b, at % 5, length));
                see(Arrays.mismatch(i2, from, length, i, 0, length - from));
                see(Arrays.equals(l2, from, length, l, from, length) ? 1 : 0);
                see(Arrays.mismatch(s2, from, length, s2, from, length));
                see(Arrays.mismatch(z2, from, length, z, at % 3, length));
            }
        }
        report("arrays");
    }

    public static void main(String[] args) {
        encoding();
        decoding();
        comparing();
        arrays();
    }
}
