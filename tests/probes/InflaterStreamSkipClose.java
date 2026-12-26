import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/// Whether InflaterInputStream.skip looks again for a closed stream between two reads: here the
/// first read of a skip closes the stream and the later ones do not look for that themselves.
///
/// Run: java tests/probes/InflaterStreamSkipClose.java
public class InflaterStreamSkipClose {
    static final class Closing extends InflaterInputStream {
        int reads;

        Closing() {
            super(new ByteArrayInputStream(new byte[0]), new Inflater(), 16);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            reads++;
            if (reads == 1) {
                close();
            }
            return reads < 4 ? 1 : -1;
        }
    }

    public static void main(String[] args) throws IOException {
        Closing s = new Closing();
        System.out.println("skip -> " + s.skip(10) + " after " + s.reads + " reads");
        try {
            System.out.println("again -> " + s.skip(1));
        } catch (IOException e) {
            System.out.println("again -> " + e.getMessage());
        }
    }
}
