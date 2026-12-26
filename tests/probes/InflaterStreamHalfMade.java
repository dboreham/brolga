import java.io.InputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/// What of the arguments an InflaterInputStream holds when its constructor has thrown. Only a
/// finalizer can see such an object, and brolgac runs none, so this is for a JVM alone.
///
/// Run: java tests/probes/InflaterStreamHalfMade.java
public class InflaterStreamHalfMade {
    static volatile int seen;

    static final class Watched extends InflaterInputStream {
        final String name;

        Watched(String name, InputStream in, Inflater inf, int size) {
            super(in, inf, size);
            this.name = name;
        }

        @Override
        @SuppressWarnings("removal")
        protected void finalize() {
            System.out.println("size " + (buf == null ? "none" : buf.length) + ", in "
                    + (in != null) + ", inf " + (inf != null) + ", len " + len);
            seen++;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        InputStream in = InputStream.nullInputStream();
        Inflater inf = new Inflater();
        InputStream[] ins = {in, null, in, in};
        Inflater[] infs = {inf, inf, null, inf};
        int[] sizes = {0, 5, 5, -1};
        for (int i = 0; i < ins.length; i++) {
            System.out.println("case in " + (ins[i] != null) + " inf " + (infs[i] != null) + " size " + sizes[i]);
            try {
                new Watched("w", ins[i], infs[i], sizes[i]);
            } catch (RuntimeException e) {
                System.out.println(" " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            for (int turn = 0; turn < 100 && seen <= i; turn++) {
                System.gc();
                Thread.sleep(10);
            }
        }
    }
}
