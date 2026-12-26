import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/**
 * Times decompressing one file held in memory. usage: Speed inflater|gzip FILE PASSES
 *
 * <p>Prints the median of the last half of the passes, so that a JVM has warmed up, and a figure
 * that depends on the last pass's output.
 */
public class Speed {
    public static void main(String[] args) throws IOException, DataFormatException {
        byte[] data;
        try (InputStream in = new FileInputStream(args[1])) {
            data = in.readAllBytes();
        }
        boolean gzip = args[0].equals("gzip");
        int passes = Integer.parseInt(args[2]);
        long[] times = new long[passes];
        byte[] out = new byte[65536];
        long total = 0;
        long seen = 0;
        for (int pass = 0; pass < passes; pass++) {
            long start = System.nanoTime();
            total = 0;
            seen = 0;
            if (gzip) {
                try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
                    for (int n; (n = in.read(out)) >= 0;) {
                        total += n;
                        seen = 31 * seen + out[n / 2];
                    }
                }
            } else {
                Inflater inflater = new Inflater();
                inflater.setInput(data);
                while (!inflater.finished()) {
                    int n = inflater.inflate(out);
                    total += n;
                    seen = 31 * seen + out[n / 2];
                }
                inflater.end();
            }
            times[pass] = System.nanoTime() - start;
        }
        long[] last = Arrays.copyOfRange(times, passes / 2, passes);
        Arrays.sort(last);
        System.out.println(last[last.length / 2] / 1_000_000 + " ms, " + total + " bytes from " + data.length + ", " + seen);
    }
}
