import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Comparisons and encodings around 128, 256 and 1,024 units, from every start, one digest per length. */
public class BulkTextEdges {
    static final Charset[] CHARSETS = {
        StandardCharsets.UTF_8, StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1
    };

    static long digest;

    static void see(int value) {
        digest = digest * 31 + value;
    }

    static void differences(int length, int start) {
        int end = start + length;
        char[] a = new char[end];
        Arrays.fill(a, 'a');
        long[] x = new long[end];
        for (int at = start; at < end; at++) {
            char[] b = a.clone();
            b[at] = (char) (at % 2 == 0 ? 0xffff : 0x100);
            String s = new String(a, start, length);
            String t = new String(b, start, length);
            see(s.compareTo(t));
            see(t.compareTo(s));
            see(Arrays.mismatch(a, start, end, b, start, end));
            see(Arrays.compare(a, start, end, b, start, end));
            long[] y = x.clone();
            y[at] = Long.MIN_VALUE;
            see(Arrays.mismatch(x, start, end, y, start, end));
            see(Arrays.compareUnsigned(x, start, end, y, start, end));
        }
    }

    static void surrogates(int length) {
        for (int at : new int[] {15, 16, 17, 31, 32, length - 2, length - 1}) {
            char[] c = new char[length];
            Arrays.fill(c, 'a');
            c[at] = '\ud83d';
            if (at + 1 < length) {
                c[at + 1] = '\ude00';
            }
            String s = new String(c);
            for (Charset charset : CHARSETS) {
                byte[] encoded = s.getBytes(charset);
                see(Arrays.hashCode(encoded));
                see(new String(encoded, charset).hashCode());
            }
        }
    }

    public static void main(String[] args) {
        for (int length : new int[] {127, 128, 129, 255, 256, 257, 1023, 1024, 1025}) {
            digest = 0;
            for (int start = 0; start < 16; start++) {
                differences(length, start);
            }
            surrogates(length);
            System.out.println(length + " " + digest);
        }
    }
}
