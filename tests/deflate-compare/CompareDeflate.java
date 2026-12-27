import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.zip.DataFormatException;

/** Runs one of the comparisons that README.md lists. Exits 1 on any difference. */
public class CompareDeflate {
    static final int THREADS = Math.min(Integer.getInteger("threads", 8), Runtime.getRuntime().availableProcessors());

    private static final Map<String, LongAdder> COUNTS = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> FAILURES = new ConcurrentLinkedQueue<>();
    private static final AtomicLong FAILED = new AtomicLong();

    static void count(String name, long n) {
        COUNTS.computeIfAbsent(name, k -> new LongAdder()).add(n);
    }

    private static void parallel(long cases, long deadline, LongConsumer body) throws InterruptedException {
        var next = new AtomicLong();
        var threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            threads[t] = new Thread(() -> {
                for (long i; FAILED.get() < 10 && (i = next.getAndIncrement()) < cases && System.nanoTime() < deadline;) {
                    try {
                        body.accept(i);
                    } catch (Throwable e) {
                        if (FAILED.incrementAndGet() <= 10) {
                            var trace = new java.io.StringWriter();
                            if (!(e instanceof DeflateTwin.Difference)) e.printStackTrace(new java.io.PrintWriter(trace));
                            FAILURES.add("case " + i + ": " + e.getMessage() + trace);
                        }
                    }
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join();
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        long never = start + Long.MAX_VALUE / 2;
        switch (args[0]) {
            case "matrix" -> {
                int part = Integer.parseInt(args[1]);
                int parts = Integer.parseInt(args[2]);
                matrix(part, parts, never);
                tail(part, parts);
                if (part == 0) reframe();
            }
            case "tail" -> tail(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "reframe" -> reframe();
            case "random" -> random(Double.parseDouble(args[1]),
                    args.length > 2 ? Long.parseLong(args[2]) : System.nanoTime() & Long.MAX_VALUE);
            case "case" -> randomCase(Long.parseLong(args[1]));
            case "huge" -> huge();
            default -> throw new IllegalArgumentException(args[0]);
        }
        COUNTS.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> System.out.println(e.getKey() + ": " + e.getValue().sum()));
        FAILURES.forEach(f -> System.out.println("DIFFERENCE " + f));
        System.out.println("differences: " + FAILED.get() + "  seconds: " + (System.nanoTime() - start) / 1_000_000_000);
        System.exit(FAILED.get() == 0 ? 0 : 1);
    }

    private static void random(double minutes, long seed) throws InterruptedException {
        System.out.println("seed " + seed + ", " + minutes + " minutes, " + THREADS + " threads");
        long end = System.nanoTime() + (long) (minutes * 60e9);
        parallel(Long.MAX_VALUE, end, i -> randomCase(seed + i));
    }

    /**
     * One stored stream of over 2 GiB each way, past what getTotalIn and getTotalOut hold in an
     * int. Every call is compared; the output is not kept.
     */
    private static void huge() {
        var t = new DeflateTwin(0, false);
        byte[] data = Inputs.random(new Random(934), 1 << 20);
        for (int i = 0; i < 2100; i++) {
            t.setInput(data, 0, data.length);
            while (!t.needsInput()) {
                t.deflate(1 << 16, 0, 1 << 16, 0);
                t.out.reset();
            }
        }
        t.finish();
        while (!t.finished()) {
            t.deflate(1 << 16, 0, 1 << 16, 0);
            t.out.reset();
        }
        if (t.bytesRead() != 2100L << 20 || t.bytesRead() <= Integer.MAX_VALUE) t.fail("bytes read " + t.bytesRead());
        count("bytes read", t.bytesRead());
        count("calls", t.calls);
    }

    // There and back.

    private static byte[] inflate(boolean nowrap, byte[] packed, byte[] dict, boolean theirs) {
        var out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try {
            if (theirs) {
                var z = new java.util.zip.Inflater(nowrap);
                if (nowrap && dict != null) z.setDictionary(dict);
                z.setInput(packed);
                while (!z.finished()) {
                    int n = z.inflate(buf);
                    out.write(buf, 0, n);
                    if (z.needsDictionary()) z.setDictionary(dict);
                    else if (n == 0 && z.needsInput()) break;
                }
                if (!z.finished() || z.getRemaining() != 0) throw new DeflateTwin.Difference("JDK: stream not complete");
                z.end();
            } else {
                var z = new ours.Inflater(nowrap);
                if (nowrap && dict != null) z.setDictionary(dict);
                z.setInput(packed);
                while (!z.finished()) {
                    int n = z.inflate(buf);
                    out.write(buf, 0, n);
                    if (z.needsDictionary()) z.setDictionary(dict);
                    else if (n == 0 && z.needsInput()) break;
                }
                if (!z.finished() || z.getRemaining() != 0) throw new DeflateTwin.Difference("ours: stream not complete");
                z.end();
            }
        } catch (DataFormatException e) {
            throw new DeflateTwin.Difference("damaged stream: " + e.getMessage());
        }
        return out.toByteArray();
    }

    private static void back(DeflateTwin t, boolean nowrap, byte[] data, byte[] dict) {
        byte[] packed = t.out.toByteArray();
        for (boolean theirs : new boolean[] {true, false}) {
            byte[] read;
            try {
                read = inflate(nowrap, packed, dict, theirs);
            } catch (DeflateTwin.Difference e) {
                t.fail(e.getMessage() + ", " + packed.length + " bytes for " + data.length);
                return;
            }
            if (!Arrays.equals(read, data)) {
                t.fail("did not read back with the " + (theirs ? "JDK's" : "library's") + " Inflater");
            }
        }
        count("streams read back by both", 1);
    }

    // The fixed matrix.

    static List<Inputs.Input> inputs() {
        List<Inputs.Input> list = new ArrayList<>(Inputs.all());
        Random r = new Random(934);
        for (int n : new int[] {1, 2, 3, 4, 257, 258, 259, 260, 261, 262, 263}) {
            byte[] same = new byte[n];
            Arrays.fill(same, (byte) 'a');
            list.add(new Inputs.Input("edge-equal-" + n, same));
        }
        // the window, the point where it slides, a stored block's limit and a full symbol buffer
        for (int n : new int[] {16383, 16384, 32505, 32506, 32507, 32767, 32768, 32769, 65273, 65274, 65275,
                65535, 65536, 65537}) {
            list.add(new Inputs.Input("edge-random-" + n, Inputs.random(r, n)));
            list.add(new Inputs.Input("edge-text-" + n, Inputs.text(r, n)));
        }
        list.add(new Inputs.Input("edge-run", new byte[300_000]));
        list.add(new Inputs.Input("edge-long-random", Inputs.random(r, 300_000)));
        list.add(new Inputs.Input("edge-long-text", Inputs.text(r, 300_000)));
        // repeats just within and just beyond what a match can reach
        for (int distance : new int[] {32505, 32506, 32507, 32768, 32769}) {
            byte[] unit = Inputs.random(r, distance);
            byte[] data = new byte[150_000];
            for (int i = 0; i < data.length; i++) data[i] = unit[i % distance];
            list.add(new Inputs.Input("edge-repeat-" + distance, data));
        }
        return list;
    }

    record Config(int level, int strategy, boolean nowrap, boolean dict) {}

    private static void matrix(int part, int parts, long deadline) throws Exception {
        var inputs = inputs();
        var configs = new ArrayList<Config>();
        for (int level = -1; level <= 9; level++) {
            for (int strategy = 0; strategy <= 2; strategy++) {
                for (boolean nowrap : new boolean[] {false, true}) {
                    for (boolean dict : new boolean[] {false, true}) {
                        configs.add(new Config(level, strategy, nowrap, dict));
                    }
                }
            }
        }
        long total = (long) inputs.size() * configs.size();
        count("inputs", inputs.size());
        count("configurations", configs.size());
        parallel((total - part + parts - 1) / parts, deadline, k -> {
            int number = (int) (part + k * parts);
            int i = number / configs.size();
            Config c = configs.get(number % configs.size());
            byte[] data = inputs.get(i).data();
            byte[] dict = c.dict() ? Inputs.dictionary(i, data) : null;
            Random r = new Random(number);
            // whole, in pieces, and in pieces with flushes
            for (int mode = 0; mode < 3; mode++) {
                var t = new DeflateTwin(c.level(), c.nowrap());
                t.setStrategy(c.strategy());
                if (dict != null) t.setDictionary(dict, 0, dict.length);
                if (mode == 0) {
                    t.setInput(data, 0, data.length);
                    t.finish();
                    drain(t, () -> 65536);
                } else {
                    pieces(t, r, data, mode == 2);
                }
                back(t, c.nowrap(), data, dict);
                t.deflate(16, 0, 16, 0);
                t.end();
                count(mode == 0 ? "streams given whole" : mode == 1 ? "streams in pieces" : "streams with flushes", 1);
                count("calls", t.calls);
            }
        });
    }

    private static void drain(DeflateTwin t, IntSupplier size) {
        for (int steps = 0; !t.finished(); steps++) {
            int n = size.getAsInt();
            t.deflate(n, 0, n, 0);
            if (t.thrown != null || steps > 2_000_000) t.fail("no end");
        }
    }

    private static void pieces(DeflateTwin t, Random r, byte[] data, boolean flushes) {
        // small data takes the awkward sizes, large data would take for ever with them
        int in = data.length < 2000 ? 1 + r.nextInt(8) : data.length < 40_000 ? 1 + r.nextInt(3000) : 70_000;
        int out = data.length < 2000 ? 1 + r.nextInt(8) : data.length < 40_000 ? 1 + r.nextInt(2000) : 70_000;
        int fed = 0;
        while (fed < data.length) {
            int n = Math.min(r.nextInt(in + 1), data.length - fed);
            t.setInput(data, fed, n);
            fed += n;
            int flush = flushes && r.nextInt(4) == 0 ? 2 + r.nextInt(2) : 0;
            int size;
            do {
                size = r.nextInt(out + 1) + (flush != 0 ? 7 : r.nextInt(20) == 0 ? 0 : 1);
                t.deflate(size, 0, size, flush);
            } while (!t.needsInput() || flush != 0 && t.produced == size);
        }
        t.finish();
        drain(t, () -> 1 + r.nextInt(out));
    }

    // Stored input that the output takes directly, another level applied by a call without
    // input, then input that repeats the end of the history.

    /** The pieces that go in at level 0. */
    private static final int[][] COPIES = {
        {1}, {2}, {3}, {4}, {258}, {262}, {1000}, {32505}, {32506}, {32507}, {32767}, {32768}, {32769}, {65535},
        {65536}, {65537}, {100_000}, {200_000},
        {1, 1, 1}, {100, 100, 100}, {1, 32767}, {32768, 1}, {40_000, 100}, {65536, 3}, {20_000, 20_000},
        {20_000, 20_000, 30_000}, {30_000, 5000, 30_000}, {32_000, 700, 32_000, 70},
        {16_000, 16_000, 16_000, 16_000, 16_000, 16_000},
    };

    /** A prefix compressed at level 6, then the pieces at level 0, each with the given flush. */
    record History(int prefix, int[] copies, int flush) {
        int length() {
            return prefix + Arrays.stream(copies).sum();
        }

        /** The distances a match is asked for: near the end and near where a piece began. */
        List<Integer> distances() {
            var set = new java.util.TreeSet<Integer>();
            for (int d = 1; d <= 270; d++) set.add(d);
            for (int d = 32_500; d <= 32_510; d++) set.add(d);
            for (int i = copies.length - 1, back = 0; i >= 0; i--) {
                back += copies[i];
                for (int d = back - 3; d <= back + 3; d++) set.add(d);
            }
            return set.stream().filter(d -> d >= 1 && d <= Math.min(length(), 32_510)).toList();
        }
    }

    /** One stream. A distance of 0 repeats all of the history that a match can reach. */
    record Tail(History history, int level, int strategy, int distance) {}

    private static void tail(int part, int parts) throws InterruptedException {
        var cases = new ArrayList<Tail>();
        int histories = 0;
        for (int prefix : new int[] {0, 1000, 40_000, 70_000}) {
            for (int[] copies : COPIES) {
                for (int flush : new int[] {0, 2}) {
                    var h = new History(prefix, copies, flush);
                    for (int level = 0; level <= 9; level++) {
                        for (int strategy = 0; strategy <= 2; strategy++) {
                            cases.add(new Tail(h, level, strategy, 0));
                        }
                    }
                    // one distance to a stream, the levels that look for matches by turns
                    int turn = histories++;
                    for (int d : h.distances()) {
                        cases.add(new Tail(h, 1 + turn % 9, turn / 9 % 2, d));
                        turn++;
                    }
                }
            }
        }
        count("tail histories", histories);
        parallel((cases.size() - part + parts - 1) / parts, Long.MAX_VALUE, k -> {
            int number = (int) (part + k * parts);
            try {
                tailCase(cases.get(number), number);
            } catch (DeflateTwin.Difference e) {
                var c = cases.get(number);
                System.out.println("WHICH " + c.history().prefix() + " " + Arrays.toString(c.history().copies()) + " flush "
                        + c.history().flush() + " level " + c.level() + " strategy " + c.strategy() + " d " + c.distance()
                        + " number " + number);
                throw e;
            }
        });
    }

    private static void tailCase(Tail c, int number) {
        History h = c.history();
        int total = h.length();
        Random r = new Random(total * 31L + h.prefix());
        // noise forces the one match asked for; four letters give long hash chains
        byte[] data = Inputs.random(r, total);
        if (number / 2 % 2 == 0) {
            for (int i = 0; i < total; i++) data[i] = (byte) ('a' + (data[i] & 3));
        }
        byte[] probe;
        int d = c.distance();
        if (d == 0) {
            probe = Arrays.copyOfRange(data, total - Math.min(total, 32_500), total);
        } else {
            probe = new byte[40];
            for (int i = 0; i < probe.length; i++) probe[i] = data[total - d + i % d];
        }
        boolean nowrap = number % 2 == 0;
        var kind = switch (number % 5) {
            case 0 -> DeflateTwin.Buffers.DIRECT;
            case 1 -> DeflateTwin.Buffers.HEAP;
            default -> null;            // arrays
        };
        var t = new DeflateTwin(h.prefix() > 0 ? 6 : 0, nowrap);
        if (h.prefix() > 0) {
            feed(t, kind, data, 0, h.prefix(), 2);
            t.setLevel(0);
            call(t, kind, 1000, 0);
        }
        int at = h.prefix();
        for (int n : h.copies()) {
            feed(t, kind, data, at, n, h.flush());
            at += n;
        }
        t.setLevel(c.level());
        t.setStrategy(c.strategy());
        call(t, kind, 100_000, 0);
        feed(t, kind, probe, 0, probe.length, 0);
        t.finish();
        for (int steps = 0; !t.finished(); steps++) {
            call(t, kind, 100_000, 0);
            if (t.thrown != null || steps > 100) t.fail("no end");
        }
        byte[] all = Arrays.copyOf(data, total + probe.length);
        System.arraycopy(probe, 0, all, total, probe.length);
        back(t, nowrap, all, null);
        t.end();
        count("tail streams", 1);
        count("calls", t.calls);
    }

    private static void call(DeflateTwin t, DeflateTwin.Buffers kind, int size, int flush) {
        if (kind == null) {
            t.deflate(size, 0, size, flush);
        } else {
            t.deflate(kind, size, 0, size, flush);
        }
    }

    private static void feed(DeflateTwin t, DeflateTwin.Buffers kind, byte[] data, int off, int len, int flush) {
        if (kind == null) {
            t.setInput(data, off, len);
        } else {
            t.setInput(kind, data, off, len);
        }
        // room for all of it, so that a stored block goes straight from the input to the output
        int size = len + 1000;
        do {
            call(t, kind, size, flush);
        } while (!t.needsInput() || flush != 0 && t.produced == size);
    }

    // One input buffer, refilled and given new bounds between calls without another setInput.

    private static void reframe() throws InterruptedException {
        parallel(300, Long.MAX_VALUE, i -> {
            Random r = new Random(261226732 + i);
            var t = new DeflateTwin((int) (i % 10), i % 2 == 0);
            var x = i % 2 == 0 ? java.nio.ByteBuffer.allocateDirect(70_000) : java.nio.ByteBuffer.allocate(70_000);
            var y = i % 2 == 0 ? java.nio.ByteBuffer.allocateDirect(70_000) : java.nio.ByteBuffer.allocate(70_000);
            t.setInput(x, y);
            for (int step = 0; step < 120; step++) {
                int start = r.nextInt(500);
                int end = start + r.nextInt(69_000);
                x.clear();
                y.clear();
                for (int at = start; at < end; at++) {
                    byte v = (byte) r.nextInt(32);
                    x.put(at, v);
                    y.put(at, v);
                }
                x.limit(end).position(start);
                y.limit(end).position(start);
                if (step % 11 == 0) t.setLevel(step % 10);
                int n = new int[] {0, 1, 5, 6, 70_000}[step % 5];
                t.deflate(n, 0, n, 0);
            }
            t.finish();
            drain(t, () -> 70_000);
            t.end();
            count("reframed buffers", 1);
            count("calls", t.calls);
        });
    }

    // Random call sequences.

    /** Data of a random category, mostly small. */
    private static byte[] data(Random r, boolean large) {
        int n = large && r.nextBoolean() ? (1 << 20) + r.nextInt(7 << 20) : switch (r.nextInt(12)) {
            case 0 -> 0;
            case 1, 2, 3 -> r.nextInt(20);
            case 4, 5, 6, 7 -> r.nextInt(2000);
            case 8, 9 -> r.nextInt(40_000);
            default -> r.nextInt(140_000);
        };
        return switch (r.nextInt(4)) {
            case 0 -> Inputs.random(r, n);
            case 1 -> Inputs.text(r, n);
            case 2 -> n == 0 ? new byte[0] : Inputs.repetitive(r, n);
            default -> Inputs.mixed(r, n);
        };
    }

    private static int size(Random r) {
        return switch (r.nextInt(8)) {
            case 0 -> 0;
            case 1 -> 1;
            case 2 -> r.nextInt(8);
            case 3, 4 -> r.nextInt(100);
            case 5, 6 -> r.nextInt(5000);
            default -> 65536 + r.nextInt(100_000);
        };
    }

    /**
     * One Deflater under random calls. A stream is read back when the calls left it well formed:
     * the dictionary, if any, came before the first compression.
     */
    private static void randomCase(long seed) {
        Random r = new Random(seed);
        boolean nowrap = r.nextBoolean();
        var t = new DeflateTwin(r.nextInt(11) - 1, nowrap);
        // Calls at or after end() are compared too, so most cases end late or never.
        boolean wild = r.nextInt(3) == 0;       // bad arguments, dictionaries at any point, end
        boolean large = r.nextInt(200) == 0;    // inputs of several MB
        var given = new ByteArrayOutputStream();
        byte[] data = new byte[0];
        int off = 0;
        byte[] dict = null;
        boolean started = false;                // a deflate call has reached zlib
        boolean sound = true;
        var kinds = DeflateTwin.Buffers.values();
        int steps = 3 + r.nextInt(60);
        for (int step = 0; step < steps; step++) {
            long before = t.bytesRead();
            switch (r.nextInt(16)) {
                case 0, 1, 2 -> {
                    data = data(r, large);
                    off = data.length == 0 ? 0 : r.nextInt(Math.min(data.length, 100));
                    if (r.nextInt(4) == 0) {
                        t.setInput(kinds[r.nextInt(4)], data, off, data.length - off);
                    } else if (wild && r.nextInt(10) == 0) {
                        t.setInput(data, off, data.length + r.nextInt(3) - 1);
                        data = new byte[0];
                        off = 0;
                        t.setInput(data, 0, 0);
                    } else {
                        t.setInput(data, off, data.length - off);
                    }
                }
                case 3, 4, 5, 6, 7, 8 -> {
                    int n = size(r);
                    int at = r.nextInt(3) == 0 ? r.nextInt(5) : 0;
                    int flush = wild && r.nextInt(30) == 0 ? r.nextInt(8) - 1 : new int[] {0, 0, 0, 2, 3}[r.nextInt(5)];
                    if (r.nextInt(4) == 0) {
                        t.deflate(kinds[r.nextInt(wild ? 4 : 3)], n + at, at, n, flush);
                    } else {
                        t.deflate(n + at, at, n, flush);
                    }
                    if (t.thrown == null) started = true;
                }
                case 9 -> t.setLevel(wild && r.nextInt(10) == 0 ? r.nextInt(16) - 3 : r.nextInt(11) - 1);
                case 10 -> t.setStrategy(wild && r.nextInt(10) == 0 ? r.nextInt(8) - 2 : r.nextInt(3));
                case 11 -> {
                    if (r.nextInt(3) == 0) t.finish();
                }
                case 12 -> {
                    if (!started || wild) {
                        byte[] d = r.nextInt(4) == 0 ? Inputs.mixed(r, 30_000 + r.nextInt(40_000)) : data(r, false);
                        if (r.nextInt(3) == 0) {
                            t.setDictionary(kinds[r.nextInt(4)], d, 0, d.length);
                        } else {
                            t.setDictionary(d, 0, d.length);
                        }
                        if (t.thrown == null) {
                            // the reader needs a single dictionary, given before any data
                            if (started || dict != null) sound = false;
                            dict = d;
                        }
                    }
                }
                case 13 -> {
                    if (r.nextInt(4) == 0) {
                        t.reset();
                        if (t.thrown != null) break;
                        given.reset();
                        data = new byte[0];
                        off = 0;
                        dict = null;
                        started = false;
                        sound = true;
                        before = 0;
                    }
                }
                case 14 -> {
                    if (wild && r.nextInt(8) == 0) t.end();
                }
                default -> {
                    // all of the output that waits
                    for (int i = 0; i < 100; i++) {
                        t.deflate(70_000, 0, 70_000, 0);
                        if (t.thrown != null) break;
                        started = true;
                        if (t.produced == 0) break;
                    }
                }
            }
            int consumed = (int) Math.max(0, t.bytesRead() - before);
            given.write(data, off, consumed);
            off += consumed;
        }
        t.finish();
        for (int i = 0; i < 1000 && !t.finished(); i++) {
            long before = t.bytesRead();
            t.deflate(65536, 0, 65536, 0);
            int consumed = (int) Math.max(0, t.bytesRead() - before);
            given.write(data, off, consumed);
            off += consumed;
            if (t.thrown != null) break;
        }
        // Input given after the trailer was written is no part of the stream, so it is not counted.
        if (t.finished() && sound && t.thrown == null) {
            back(t, nowrap, given.toByteArray(), dict);
        } else {
            count("sequences not read back", 1);
        }
        t.end();
        t.setInput(data, 0, data.length);
        t.deflate(8, 0, 8, 0);
        count("random sequences", 1);
        count("calls", t.calls);
    }
}
