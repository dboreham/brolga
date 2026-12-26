import deflate.Bits;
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
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** Runs one of the comparisons that README.md lists. Exits 1 on any difference. */
public class Compare {
    static final int THREADS = Math.min(Integer.getInteger("threads", 8), Runtime.getRuntime().availableProcessors());

    private static final Map<String, LongAdder> COUNTS = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> FAILURES = new ConcurrentLinkedQueue<>();
    private static final AtomicLong FAILED = new AtomicLong();

    static void count(String name, long n) {
        COUNTS.computeIfAbsent(name, k -> new LongAdder()).add(n);
    }

    private static void failed(String where, Throwable e) {
        if (FAILED.incrementAndGet() <= 10) {
            var trace = new java.io.StringWriter();
            if (!(e instanceof Twin.Difference)) e.printStackTrace(new java.io.PrintWriter(trace));
            FAILURES.add(where + ": " + e.getMessage() + trace);
        }
    }

    private static void parallel(int cases, IntConsumer body) throws InterruptedException {
        var next = new AtomicLong();
        var threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            threads[t] = new Thread(() -> {
                for (long i; (i = next.getAndIncrement()) < cases;) {
                    try {
                        body.accept((int) i);
                    } catch (Throwable e) {
                        failed("case " + i, e);
                    }
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join();
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        switch (args[0]) {
            case "valid" -> valid(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "damaged" -> damaged(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "damaged-gzip" -> damagedGzip(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "splits" -> splits(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "crafted" -> crafted(Long.parseLong(args[1]), Integer.parseInt(args[2]));
            case "members" -> members();
            case "random" -> random(Double.parseDouble(args[1]),
                    args.length > 2 ? Long.parseLong(args[2]) : System.nanoTime() & Long.MAX_VALUE);
            case "case" -> randomCase(Long.parseLong(args[1]));
            case "files" -> files(args);
            case "inputs" -> writeInputs(java.nio.file.Path.of(args[1]));
            default -> throw new IllegalArgumentException(args[0]);
        }
        COUNTS.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> System.out.println(e.getKey() + ": " + e.getValue().sum()));
        FAILURES.forEach(f -> System.out.println("DIFFERENCE " + f));
        System.out.println("differences: " + FAILED.get() + "  seconds: " + (System.nanoTime() - start) / 1_000_000_000);
        System.exit(FAILED.get() == 0 ? 0 : 1);
    }

    /**
     * Feeds {@code data} in pieces and takes the output in pieces until nothing more can happen.
     * A length of zero is a legal piece, so the two sizes must not be zero for ever.
     */
    static byte[] drive(Twin t, byte[] data, byte[] dict, boolean nowrap, IntSupplier inSize, IntSupplier outSize) {
        var out = new ByteArrayOutputStream();
        if (nowrap && dict != null) t.setDictionary(dict, 0, dict.length);
        int fed = 0;
        for (long steps = 0; ; steps++) {
            if (t.needsInput() && fed < data.length) {
                int n = Math.min(inSize.getAsInt(), data.length - fed);
                t.setInput(data, fed, n);
                fed += n;
            }
            int size = outSize.getAsInt();
            byte[] buf = t.inflate(size, 0, size);
            if (t.thrown != null) break;
            out.write(buf, 0, t.produced);
            if (t.needsDictionary()) {
                if (dict == null) break;
                t.setDictionary(dict, 0, dict.length);
                if (t.thrown != null) break;
                continue;
            }
            if (t.finished()) break;
            if (t.produced == 0 && size > 0 && t.needsInput() && fed == data.length) break;
            if (steps > 3_000_000) throw new Twin.Difference("no end");
        }
        return out.toByteArray();
    }

    /** The compressor's streams, each read whole and then in random pieces. */
    private static void valid(int part, int parts) throws Exception {
        List<Inputs.Input> inputs = Inputs.all();
        List<Inputs.Config> configs = Inputs.configs();
        int total = inputs.size() * configs.size();
        parallel((total - part + parts - 1) / parts, k -> {
            int number = part + k * parts;
            int i = number / configs.size();
            Inputs.Config c = configs.get(number % configs.size());
            byte[] data = inputs.get(i).data();
            byte[] dict = c.dict() ? Inputs.dictionary(i, data) : null;
            byte[] packed = Inputs.compress(data, c, dict);
            Random r = new Random(number);
            for (boolean pieces : new boolean[] {false, true}) {
                var t = new Twin(c.nowrap());
                byte[] out = pieces
                        ? drive(t, packed, dict, c.nowrap(), () -> 1 + r.nextInt(4096), () -> 1 + r.nextInt(8192))
                        : drive(t, packed, dict, c.nowrap(), () -> packed.length, () -> 65536);
                if (!t.finished() || t.remaining() != 0 || !Arrays.equals(out, data)) {
                    throw new Twin.Difference("did not read back, input " + i + " " + c);
                }
                t.inflate(10, 0, 10);
                count(pieces ? "valid streams read in pieces" : "valid streams read whole", 1);
                count("calls", t.calls);
            }
        });
    }

    /** Every truncation and single-bit change of the small zlib and raw streams. */
    private static void damaged(int part, int parts) throws Exception {
        var streams = Inputs.small().stream().filter(s -> s.kind() != Inputs.Kind.GZIP).toList();
        var cases = new ArrayList<int[]>();
        for (int s = 0; s < streams.size(); s++) {
            for (int m = 0; m <= 9 * streams.get(s).packed().length; m++) cases.add(new int[] {s, m});
        }
        parallel((cases.size() - part + parts - 1) / parts, k -> {
            int[] c = cases.get(part + k * parts);
            var s = streams.get(c[0]);
            byte[] data = Inputs.mutate(s.packed(), c[1]);
            boolean nowrap = s.kind() == Inputs.Kind.RAW;

            var whole = new Twin(nowrap);
            drive(whole, data, s.dict(), nowrap, () -> data.length, () -> 4096);
            after(whole, data);

            var one = new Twin(nowrap);
            drive(one, data, s.dict(), nowrap, () -> 1, () -> 1);
            after(one, data);

            var stream = StreamTwin.inflate(data, nowrap, (n, len) -> len, -1, 512);
            stream.readAll(4096);
            var small = StreamTwin.inflate(data, nowrap, (n, len) -> 1, -1, 1);
            small.readAll(1);

            count("damaged zlib and raw cases", 1);
            count("calls", whole.calls + one.calls + stream.calls + small.calls);
        });
    }

    /** What a program may do next, whether the stream ended, failed or stopped short. */
    private static void after(Twin t, byte[] data) {
        t.inflate(8, 0, 8);
        t.setInput(data, 0, data.length);
        t.inflate(8, 0, 8);
        t.setDictionary(data, 0, data.length);
        t.reset();
        t.setInput(data, 0, data.length);
        t.inflate(4096, 0, 4096);
        t.end();
        t.inflate(8, 0, 8);
    }

    /** Every truncation and single-bit change of the small gzip members. */
    private static void damagedGzip(int part, int parts) throws Exception {
        var streams = Inputs.small().stream().filter(s -> s.kind() == Inputs.Kind.GZIP).toList();
        var cases = new ArrayList<int[]>();
        for (int s = 0; s < streams.size(); s++) {
            for (int m = 0; m <= 9 * streams.get(s).packed().length; m++) cases.add(new int[] {s, m});
        }
        parallel((cases.size() - part + parts - 1) / parts, k -> {
            int[] c = cases.get(part + k * parts);
            byte[] data = Inputs.mutate(streams.get(c[0]).packed(), c[1]);
            var whole = StreamTwin.gzip(data, (n, len) -> len, -1, 512);
            whole.readAll(4096);
            var one = StreamTwin.gzip(data, (n, len) -> 1, -1, 1);
            one.readAll(1);
            count("damaged gzip cases", 1);
            count("calls", whole.calls + one.calls);
        });
    }

    /**
     * Small streams under every split: input in two pieces at each place, output in two pieces at
     * each place, and every pair of fixed piece sizes, one byte at a time included.
     */
    private static void splits(int part, int parts) throws Exception {
        var all = Inputs.small();
        parallel((all.size() - part + parts - 1) / parts, k -> {
            var s = all.get(part + k * parts);
            byte[] data = s.packed();
            int n = data.length;
            if (s.kind() == Inputs.Kind.GZIP) {
                int m = gzipLength(data);
                for (int c = 1; c <= n; c++) {
                    int chunk = c;
                    for (int d = 1; d <= m + 1; d++) {
                        var t = StreamTwin.gzip(data, (i, len) -> chunk, -1, 512);
                        t.readAll(d);
                        count("gzip splits: source piece size x read size", 1);
                        count("calls", t.calls);
                    }
                    var t = StreamTwin.gzip(data, (i, len) -> i == 0 ? chunk : len, -1, chunk);
                    t.readAll(4096);
                    count("gzip splits: stream buffer size", 1);
                    count("calls", t.calls);
                }
                return;
            }
            boolean nowrap = s.kind() == Inputs.Kind.RAW;
            var probe = new Twin(nowrap);
            int m = drive(probe, data, s.dict(), nowrap, () -> n, () -> 4096).length;
            for (int in = 0; in <= n; in++) {
                for (int out = 0; out <= m; out++) {
                    int[] step = {0, 0};
                    int inSplit = in;
                    int outSplit = out;
                    var t = new Twin(nowrap);
                    drive(t, data, s.dict(), nowrap, () -> step[0]++ == 0 ? inSplit : n, () -> step[1]++ == 0 ? outSplit : 4096);
                    count("splits: input at one place x output at one place", 1);
                    count("calls", t.calls);
                }
            }
            for (int c = 1; c <= n; c++) {
                for (int d = 1; d <= m + 1; d++) {
                    int in = c;
                    int out = d;
                    var t = new Twin(nowrap);
                    drive(t, data, s.dict(), nowrap, () -> in, () -> out);
                    count("splits: input piece size x output piece size", 1);
                    count("calls", t.calls);
                }
            }
            count("small streams split", 1);
        });
    }

    private static int gzipLength(byte[] data) {
        try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return in.readAllBytes().length;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Streams written bit by bit, valid and not, read whole, a byte at a time and in pieces. */
    private static void crafted(long seed, int cases) throws Exception {
        parallel(cases, i -> {
            var s = new Bits.Stream(new Random(seed + i));
            byte[] data = s.build();
            Random r = s.r;
            var whole = new Twin(s.nowrap);
            drive(whole, data, s.dict, s.nowrap, () -> data.length, () -> 1 << 17);
            if (whole.finished()) count("crafted streams that decode to the end", 1);
            else if (whole.thrown != null) count("crafted " + whole.thrown, 1);
            else count("crafted streams that stop short", 1);
            after(whole, data);
            var one = new Twin(s.nowrap);
            drive(one, data, s.dict, s.nowrap, () -> 1, () -> data.length > 4000 ? 300 : 1);
            var pieces = new Twin(s.nowrap);
            drive(pieces, data, s.dict, s.nowrap, () -> 1 + r.nextInt(1 + r.nextInt(600)), () -> r.nextInt(1 + r.nextInt(700)));
            count("crafted streams", 1);
            count("calls", whole.calls + one.calls + pieces.calls);
        });
    }

    /** Several gzip members and what may follow them, over many buffer and source piece sizes. */
    private static void members() throws Exception {
        byte[][] members = {
            Inputs.gzip(new byte[0], 0, 6),
            Inputs.gzip("a".getBytes(), 0, 6),
            Inputs.gzip("hello, hello, hello".getBytes(), 30, 9),
            Inputs.gzip(Inputs.text(new Random(3), 700), 8, 1),
        };
        byte[][] tails = {
            {}, {0}, {31}, {31, -117}, {31, -117, 8}, {31, -117, 7, 0}, {31, -117, 8, 0, 0, 0, 0, 0, 0, -1},
            {31, -117, 8, 0, 0, 0, 0, 0, 0, -1, 3}, {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12},
            {31, -117, 8, 2, 0, 0, 0, 0, 0, -1, 0, 0, 3, 0}, new byte[600],
        };
        var files = new ArrayList<byte[]>();
        for (byte[] x : members) {
            for (byte[] tail : tails) files.add(join(x, tail));
            for (byte[] y : members) {
                files.add(join(x, y));
                files.add(join(x, y, x));
                files.add(join(x, y, tails[5]));
            }
        }
        // every truncation of a few files of several members
        for (byte[] file : List.of(join(members[1], members[2], members[1]), join(members[0], members[0]),
                join(members[3], members[2]))) {
            for (int cut = 0; cut < file.length; cut++) files.add(Arrays.copyOf(file, cut));
        }
        int[] sizes = {1, 2, 3, 7, 8, 9, 10, 11, 17, 18, 19, 25, 26, 27, 28, 29, 64, 129, 512, 4096};
        int[] chunks = {1, 2, 3, 5, 7, 8, 9, 10, 11, 100_000};
        parallel(files.size(), f -> {
            byte[] file = files.get(f);
            for (int size : sizes) {
                for (int chunk : chunks) {
                    var t = StreamTwin.gzip(file, (i, len) -> chunk, -1, size);
                    t.readAll(f % 3 == 0 ? 1 : f % 3 == 1 ? 50 : 4096);
                    count("gzip files of members x buffer size x source piece size", 1);
                    count("calls", t.calls);
                }
            }
            for (int failAt = 0; failAt <= file.length && file.length < 200; failAt++) {
                var t = StreamTwin.gzip(file, (i, len) -> 13, failAt, 16);
                t.readAll(20);
                count("gzip files with a source that fails at each position", 1);
                count("calls", t.calls);
            }
        });
        // a long run of empty members, which a JDK survives at this length
        var many = new ByteArrayOutputStream();
        for (int i = 0; i < 1000; i++) many.writeBytes(members[0]);
        many.writeBytes(members[1]);
        var t = StreamTwin.gzip(many.toByteArray(), (i, len) -> len, -1, 512);
        t.readAll(10);
    }

    private static byte[] join(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    /** Random cases for {@code minutes}. A failing one is repeated with {@code case SEED}. */
    private static void random(double minutes, long seed) throws Exception {
        System.out.println("seed " + seed + ", " + minutes + " minutes, " + THREADS + " threads");
        long end = System.nanoTime() + (long) (minutes * 60e9);
        var next = new AtomicLong(seed);
        var threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            threads[t] = new Thread(() -> {
                while (System.nanoTime() < end && FAILED.get() < 10) {
                    long s = next.getAndIncrement();
                    try {
                        randomCase(s);
                    } catch (Throwable e) {
                        failed("case " + s, e);
                    }
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join();
    }

    private static void randomCase(long seed) {
        Random r = new Random(seed);
        switch (r.nextInt(5)) {
            case 0, 1, 2 -> randomCalls(r);
            case 3 -> randomStream(r, false);
            default -> randomStream(r, true);
        }
    }

    private record Packed(byte[] data, boolean nowrap, byte[] dict) {}

    /** A zlib or raw stream from one of the two writers, damaged one time in three. */
    private static Packed randomPacked(Random r) {
        if (r.nextBoolean()) {
            var s = new Bits.Stream(r);
            byte[] data = s.build();
            return new Packed(data, s.nowrap, s.dict);
        }
        byte[] in = Inputs.mixed(r, r.nextInt(10) == 0 ? 40000 + r.nextInt(100000) : r.nextInt(1 + r.nextInt(3000)));
        var c = new Inputs.Config(r.nextInt(11) - 1, r.nextInt(3), r.nextBoolean(), r.nextInt(4) == 0, r.nextInt(4));
        byte[] dict = c.dict() ? Inputs.mixed(r, 1 + r.nextInt(r.nextInt(8) == 0 ? 40000 : 600)) : null;
        byte[] data = Inputs.compress(in, c, dict);
        return new Packed(damage(r, data), c.nowrap(), dict);
    }

    private static byte[] damage(Random r, byte[] data) {
        if (r.nextInt(3) != 0 || data.length == 0) return data;
        byte[] d = data.clone();
        switch (r.nextInt(4)) {
            case 0 -> d = Arrays.copyOf(d, r.nextInt(d.length));
            case 1 -> d[r.nextInt(d.length)] ^= (byte) (1 << r.nextInt(8));
            case 2 -> d[r.nextInt(d.length)] = (byte) r.nextInt(256);
            default -> {
                int at = r.nextInt(d.length);
                int n = Math.min(d.length - at, 1 + r.nextInt(40));
                System.arraycopy(Inputs.random(r, n), 0, d, at, n);
            }
        }
        return d;
    }

    /** Calls in any order, with good arguments and bad. */
    private static void randomCalls(Random r) {
        Packed p = randomPacked(r);
        var t = new Twin(p.nowrap);
        byte[] data = p.data;
        byte[] dict = p.dict != null ? p.dict : Inputs.text(r, 1 + r.nextInt(100));
        int fed = 0;
        byte[] held = null;
        int steps = 20 + r.nextInt(400);
        if (p.nowrap && p.dict != null && r.nextInt(8) != 0) t.setDictionary(p.dict, 0, p.dict.length);
        for (int i = 0; i < steps; i++) {
            int what = r.nextInt(1000);
            if (what < 250 && (t.needsInput() || r.nextInt(20) == 0)) {
                int n = Math.min(data.length - fed, r.nextInt(1 + r.nextInt(2000)));
                int before = r.nextInt(3) == 0 ? r.nextInt(9) : 0;
                held = new byte[before + n + r.nextInt(3)];
                System.arraycopy(data, fed, held, before, n);
                t.setInput(held, before, n);
                fed += n;
            } else if (what < 800) {
                if (t.needsDictionary() && r.nextInt(3) != 0) {
                    t.setDictionary(dict, 0, dict.length);
                } else {
                    int size = r.nextInt(4) == 0 ? r.nextInt(5) : r.nextInt(1 + r.nextInt(5000));
                    if (r.nextInt(40) == 0) size = 40000 + r.nextInt(40000);
                    int off = r.nextInt(4) == 0 ? r.nextInt(size + 1) : 0;
                    t.inflate(size, off, r.nextInt(4) == 0 ? r.nextInt(size - off + 1) : size - off);
                }
            } else if (what < 830) {
                byte[] d = r.nextInt(3) == 0 ? Inputs.mixed(r, r.nextInt(40000)) : dict;
                int off = r.nextInt(5) == 0 ? r.nextInt(d.length + 1) : 0;
                t.setDictionary(d, off, d.length - off);
            } else if (what < 850) {
                badCall(r, t);
            } else if (what < 865) {
                if (held != null && held.length > 0) held[r.nextInt(held.length)] ^= (byte) r.nextInt(256);
            } else if (what < 873) {
                t.reset();
                fed = r.nextBoolean() ? 0 : fed;
                if (p.nowrap && p.dict != null && r.nextBoolean()) t.setDictionary(p.dict, 0, p.dict.length);
            } else if (what < 875) {
                t.end();
                ended(r, t, data);
                break;
            }
        }
        count("random call sequences", 1);
        count("calls", t.calls);
    }

    /** What still works, and what throws, once ended. */
    private static void ended(Random r, Twin t, byte[] data) {
        for (int i = r.nextInt(12); i > 0; i--) {
            switch (r.nextInt(5)) {
                case 0 -> t.setInput(data, 0, r.nextInt(data.length + 1));
                case 1 -> t.end();
                case 2 -> t.inflate(8, 0, 8);
                case 3 -> t.reset();
                default -> badCall(r, t);
            }
        }
    }

    private static void badCall(Random r, Twin t) {
        byte[] b = r.nextInt(5) == 0 ? null : new byte[r.nextInt(8)];
        int length = b == null ? 0 : b.length;
        int[] values = {Integer.MIN_VALUE, -1, 0, 1, length - 1, length, length + 1, Integer.MAX_VALUE};
        int off = values[r.nextInt(values.length)];
        int len = values[r.nextInt(values.length)];
        boolean good = b != null && off >= 0 && len >= 0 && len <= b.length - off;
        switch (r.nextInt(3)) {
            case 0 -> t.setInput(b, off, len);
            case 1 -> t.setDictionary(b, off, len);
            default -> {
                if (b == null) t.inflateNull();
                else if (!good) t.inflate(length, off, len);
            }
        }
    }

    private static void randomStream(Random r, boolean gzip) {
        byte[] data;
        boolean nowrap = false;
        byte[] dict = null;
        if (gzip) {
            var out = new ByteArrayOutputStream();
            for (int i = 1 + r.nextInt(r.nextInt(8) == 0 ? 20 : 3); i > 0; i--) {
                byte[] in = Inputs.mixed(r, r.nextInt(30) == 0 ? 70000 : r.nextInt(1 + r.nextInt(1500)));
                int flags = r.nextInt(3) == 0 ? r.nextInt(256) : 0;
                byte[] member = member(r, in, flags);
                out.writeBytes(member);
            }
            if (r.nextInt(3) == 0) out.writeBytes(Inputs.random(r, r.nextInt(50)));
            data = r.nextBoolean() ? damage(r, out.toByteArray()) : out.toByteArray();
        } else {
            Packed p = randomPacked(r);
            data = p.data;
            nowrap = p.nowrap;
            dict = p.dict;
        }
        int most = r.nextInt(3) == 0 ? 1 + r.nextInt(5) : 1 + r.nextInt(2000);
        long chunkSeed = r.nextLong();
        int zeroEvery = r.nextInt(20) == 0 ? 2 + r.nextInt(5) : 0;
        java.util.function.IntBinaryOperator chunk = (i, len) ->
                zeroEvery != 0 && i % zeroEvery == 0 ? 0 : 1 + (int) Math.floorMod(chunkSeed * (i + 1) >>> 17, (long) most);
        int failAt = r.nextInt(8) == 0 ? r.nextInt(data.length + 1) : -1;
        int size = r.nextInt(3) == 0 ? 1 + r.nextInt(30) : 1 + r.nextInt(2000);
        var t = gzip ? StreamTwin.gzip(data, chunk, failAt, size) : StreamTwin.inflate(data, nowrap, chunk, failAt, size);
        if (t.open()) {
            int steps = 5 + r.nextInt(300);
            int typical = 1 + r.nextInt(r.nextBoolean() ? 20 : 3000);
            for (int i = 0; i < steps; i++) {
                int what = r.nextInt(1000);
                if (what < 700) {
                    int length = r.nextInt(typical + 1);
                    int off = r.nextInt(6) == 0 ? r.nextInt(length + 1) : 0;
                    t.read(length, off, length - off);
                } else if (what < 800) {
                    t.read();
                } else if (what < 850 && dict != null && r.nextBoolean()) {
                    t.dictionary(dict);
                } else if (what < 850) {
                    t.skip(r.nextInt(20) == 0 ? Long.MAX_VALUE : r.nextInt(3000) - 2);
                } else if (what < 920) {
                    t.available();
                } else if (what < 940) {
                    int[] values = {-1, 0, 1, 7, 8, 9, Integer.MAX_VALUE};
                    t.read(r.nextInt(5) == 0 ? -1 : 8, values[r.nextInt(values.length)], values[r.nextInt(values.length)]);
                } else if (what < 945) {
                    t.marks();
                } else if (what < 950) {
                    t.close();
                }
            }
            t.readAll(1 + r.nextInt(5000));
        }
        count(gzip ? "random gzip stream sequences" : "random inflater stream sequences", 1);
        count("calls", t.calls);
    }

    private static byte[] member(Random r, byte[] in, int flags) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {31, (byte) 139, 8, (byte) flags, 1, 2, 3, 4, 0, 3});
        if ((flags & 4) != 0) {
            int n = r.nextInt(r.nextInt(10) == 0 ? 2000 : 30);
            out.write(n);
            out.write(n >> 8);
            out.writeBytes(Inputs.random(r, n));
        }
        for (int bit : new int[] {8, 16}) {
            if ((flags & bit) != 0) {
                out.writeBytes(Inputs.text(r, r.nextInt(40)));
                out.write(0);
            }
        }
        if ((flags & 2) != 0) {
            var c = new java.util.zip.CRC32();
            c.update(out.toByteArray());
            out.write((int) c.getValue() ^ (r.nextInt(20) == 0 ? 1 : 0));
            out.write((int) (c.getValue() >> 8));
        }
        out.writeBytes(Inputs.deflate(in, r.nextInt(10), true, null));
        var c = new java.util.zip.CRC32();
        c.update(in);
        for (int s = 0; s < 32; s += 8) out.write((int) (c.getValue() >> s));
        for (int s = 0; s < 32; s += 8) out.write(in.length >> s);
        return out.toByteArray();
    }

    /** The inputs as files, for other compressors to read. */
    private static void writeInputs(java.nio.file.Path dir) throws java.io.IOException {
        java.nio.file.Files.createDirectories(dir);
        List<Inputs.Input> inputs = Inputs.all();
        for (int i = 0; i < inputs.size(); i++) {
            java.nio.file.Files.write(dir.resolve(String.format("%03d", i)), inputs.get(i).data());
        }
    }

    /**
     * Files from other compressors: {@code files INPUTS DIR...}, where each DIR is named
     * {@code compressor.nowrap|zlib|gzip} and holds one compressed file for each file of INPUTS.
     */
    private static void files(String[] args) throws Exception {
        var inputs = java.nio.file.Path.of(args[1]);
        for (int d = 2; d < args.length; d++) {
            var dir = java.nio.file.Path.of(args[d]);
            String kind = dir.toString().substring(dir.toString().lastIndexOf('.') + 1);
            List<java.nio.file.Path> files;
            try (var list = java.nio.file.Files.list(dir)) {
                files = list.sorted().toList();
            }
            parallel(files.size(), i -> {
                try {
                    byte[] data = java.nio.file.Files.readAllBytes(files.get(i));
                    // 7-Zip adds .gz to the name
                    String name = files.get(i).getFileName().toString().replace(".gz", "");
                    byte[] want = java.nio.file.Files.readAllBytes(inputs.resolve(name));
                    file(kind, i, data, want);
                    count(dir.getFileName() + " files", 1);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
    }

    private static void file(String kind, int i, byte[] data, byte[] want) throws java.io.IOException {
        byte[] out;
        if (kind.equals("gzip")) {
            for (int size : new int[] {512, 1 + i % 29, 65536}) {
                var t = StreamTwin.gzip(data, (n, len) -> len, -1, size);
                t.readAll(1000 + i % 4000);
                count("calls", t.calls);
            }
            try (var in = new ours.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
                out = in.readAllBytes();
            }
        } else {
            boolean nowrap = kind.equals("nowrap");
            Random r = new Random(i);
            out = null;
            for (boolean pieces : new boolean[] {false, true}) {
                var t = new Twin(nowrap);
                out = drive(t, data, null, nowrap, pieces ? () -> 1 + r.nextInt(3000) : () -> data.length,
                        pieces ? () -> 1 + r.nextInt(9000) : () -> 1 << 18);
                if (!t.finished()) throw new Twin.Difference("neither finished file " + i);
                count("calls", t.calls);
            }
        }
        if (!Arrays.equals(out, want)) throw new Twin.Difference("not the input, file " + i + " " + kind);
    }
}
