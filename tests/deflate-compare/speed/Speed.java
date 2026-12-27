import java.util.Arrays;
import java.util.Random;
import java.util.zip.Deflater;

/**
 * Times compressing data held in memory. usage: Speed text|dense|repetitive|answer-kept|answer-new
 * LEVEL PASSES
 *
 * <p>The first three compress 10 MiB made by the generators of ../../inflate-compare/speed/Gen.java.
 * The last two compress a 2 KB web server's answer 100,000 times, with one Deflater that is reset
 * or with a new one each time. Prints the median of the last half of the passes, so that a JVM has
 * warmed up, the compressed size and a figure that depends on the output.
 */
public class Speed {
    static final int ANSWERS = 100_000;

    static byte[] data(String kind) {
        Random r = new Random(398);
        byte[] block = new byte[Gen.BLOCK];
        byte[] all = new byte[10 * Gen.BLOCK];
        for (int i = 0; i < 10; i++) {
            switch (kind) {
                case "text" -> Gen.text(r, block);
                case "dense" -> Gen.sixBit(r, block);
                default -> Gen.repetitive(r, block);
            }
            System.arraycopy(block, 0, all, i * block.length, block.length);
        }
        return all;
    }

    static byte[] answer() {
        var r = new Random(934);
        var s = new StringBuilder("{\"status\":\"ok\",\"items\":[");
        while (s.length() < 2000) {
            s.append("{\"id\":").append(r.nextInt(1_000_000)).append(",\"name\":\"")
                    .append(Gen.WORDS[r.nextInt(Gen.WORDS.length)]).append("\",\"active\":")
                    .append(r.nextBoolean()).append(",\"score\":").append(r.nextInt(100)).append("},");
        }
        return s.append("{}]}").toString().getBytes();
    }

    public static void main(String[] args) {
        String kind = args[0];
        int level = Integer.parseInt(args[1]);
        int passes = Integer.parseInt(args[2]);
        boolean answers = kind.startsWith("answer");
        boolean kept = kind.equals("answer-kept");
        byte[] input = answers ? answer() : data(kind);
        byte[] out = new byte[65536];
        long[] times = new long[passes];
        long total = 0;
        long seen = 0;
        for (int pass = 0; pass < passes; pass++) {
            long start = System.nanoTime();
            total = 0;
            seen = 0;
            Deflater one = kept ? new Deflater(level) : null;
            for (int time = answers ? ANSWERS : 1; time > 0; time--) {
                Deflater d = kept ? one : new Deflater(level);
                d.setInput(input);
                d.finish();
                while (!d.finished()) {
                    int n = d.deflate(out);
                    total += n;
                    if (n > 0) seen = 31 * seen + out[n / 2];
                }
                if (kept) d.reset();
                else d.end();
            }
            if (kept) one.end();
            times[pass] = System.nanoTime() - start;
        }
        long[] last = Arrays.copyOfRange(times, passes / 2, passes);
        Arrays.sort(last);
        System.out.println(kind + " " + level + ": " + last[last.length / 2] / 1_000_000 + " ms, " + total
                + " bytes from " + input.length + (answers ? " x " + ANSWERS : "") + ", " + seen);
    }
}
