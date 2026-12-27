import java.io.*;
import java.net.URLConnection;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

/**
 * Asks for the content type of every four first bytes, with zeros behind them: the complete list of the types that
 * `guessContentTypeFromStream` knows by up to four bytes. About ten seconds on twelve threads. Usage: java
 * EveryContentStart.java THREADS
 */
public class EveryContentStart {
    static final class Source extends InputStream {
        final byte[] b = new byte[24];
        int at;
        public int read() { return at < b.length ? b[at++] & 255 : -1; }
        public int read(byte[] to, int off, int len) { int n = Math.min(len, b.length - at); System.arraycopy(b, at, to, off, n); at += n; return n == 0 ? -1 : n; }
        public boolean markSupported() { return true; }
        public void mark(int limit) { }
        public void reset() { at = 0; }
    }
    public static void main(String[] args) throws Exception {
        var found = new ConcurrentHashMap<String, List<Integer>>();
        long t = System.nanoTime();
        try (var pool = new ForkJoinPool(Integer.parseInt(args[0]))) {
            pool.submit(() -> IntStream.range(0, 65536).parallel().forEach(high -> {
                var s = new Source();
                s.b[0] = (byte) (high >> 8); s.b[1] = (byte) high;
                for (int low = 0; low < 65536; low++) {
                    s.b[2] = (byte) (low >> 8); s.b[3] = (byte) low; s.at = 0;
                    try {
                        String type = URLConnection.guessContentTypeFromStream(s);
                        if (type != null) found.computeIfAbsent(type, k -> Collections.synchronizedList(new ArrayList<>())).add(high << 16 | low);
                    } catch (IOException e) { throw new UncheckedIOException(e); }
                }
            })).get();
        }
        for (var e : new TreeMap<>(found).entrySet()) {
            var l = e.getValue();
            Integer[] all = l.toArray(Integer[]::new);
            Arrays.sort(all, Integer::compareUnsigned);
            var groups = new TreeMap<String, Integer>();
            for (int v : all) groups.merge(String.format("%04x", v >>> 16), 1, Integer::sum);
            System.out.println(e.getKey() + " " + all.length + (all.length <= 8 ? " " + Arrays.stream(all).map(v -> String.format("%08x", v)).toList() : " by first two bytes " + groups));
        }
        System.err.println((System.nanoTime() - t) / 1_000_000_000 + " s");
    }
}
