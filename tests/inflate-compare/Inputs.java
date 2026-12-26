import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Deterministic inputs, and streams compressed from them by the JDK. The first two sets are the
 * ones that the measurements for issue 398 used.
 */
final class Inputs {
    record Input(String category, byte[] data) {}

    static final String[] WORDS = ("the of and a to in is you that it he was for on are as with his they I at be this have from or "
            + "one had by word but not what all were we when your can said there use an each which she do how their if "
            + "compression window literal distance length block stream archive entry header checksum deflate inflate").split(" ");

    static byte[] random(Random r, int n) {
        byte[] b = new byte[n];
        r.nextBytes(b);
        return b;
    }

    static byte[] text(Random r, int n) {
        StringBuilder s = new StringBuilder();
        while (s.length() < n) {
            s.append(WORDS[(int) (Math.pow(r.nextDouble(), 2) * WORDS.length)]);
            s.append(r.nextInt(12) == 0 ? ".\n" : " ");
        }
        return Arrays.copyOf(s.toString().getBytes(), n);
    }

    static byte[] repetitive(Random r, int n) {
        int period = switch (r.nextInt(5)) {
            case 0 -> 1;
            case 1 -> 2 + r.nextInt(14);
            case 2 -> 100 + r.nextInt(900);
            case 3 -> 32768 - 4 + r.nextInt(9);
            default -> 40000;
        };
        byte[] unit = r.nextBoolean() ? random(r, period) : text(r, period);
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = unit[i % unit.length];
        for (int i = r.nextInt(20); i > 0 && n > 0; i--) b[r.nextInt(n)] ^= 1;
        return b;
    }

    static byte[] mixed(Random r, int n) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (out.size() < n) {
            int len = 1 + r.nextInt(6000);
            byte[] part = switch (r.nextInt(5)) {
                case 0 -> random(r, len);
                case 1 -> text(r, len);
                case 2 -> repetitive(r, len);
                case 3 -> {
                    byte[] skew = new byte[len];
                    for (int i = 0; i < len; i++) skew[i] = (byte) (Math.pow(r.nextDouble(), 6) * 256);
                    yield skew;
                }
                default -> {
                    byte[] sofar = out.toByteArray();
                    int from = sofar.length == 0 ? 0 : r.nextInt(sofar.length);
                    yield Arrays.copyOfRange(sofar, from, Math.min(sofar.length, from + len));
                }
            };
            out.writeBytes(part);
        }
        return Arrays.copyOf(out.toByteArray(), n);
    }

    /** 240 inputs in six categories. */
    static List<Input> all() {
        Random r = new Random(398);
        List<Input> list = new ArrayList<>();
        list.add(new Input("empty", new byte[0]));
        for (int i = 0; i < 39; i++) {
            int n = 1 + r.nextInt(64);
            list.add(new Input("short", i % 2 == 0 ? random(r, n) : text(r, n)));
        }
        for (int i = 0; i < 50; i++) list.add(new Input("random", random(r, 65 + r.nextInt(i < 40 ? 8000 : 60000))));
        for (int i = 0; i < 50; i++) list.add(new Input("repetitive", repetitive(r, 100 + r.nextInt(i < 40 ? 10000 : 100000))));
        for (int i = 0; i < 60; i++) list.add(new Input("text", text(r, 100 + r.nextInt(i < 50 ? 12000 : 60000))));
        for (int i = 0; i < 40; i++) list.add(new Input("over-window", mixed(r, 33000 + r.nextInt(167000))));
        return list;
    }

    /** The preset dictionary that goes with input {@code i}. */
    static byte[] dictionary(int i, byte[] data) {
        Random r = new Random(i);
        return i % 10 == 9 ? mixed(r, 40000)
                : data.length > 100 ? Arrays.copyOfRange(data, data.length / 4, Math.min(data.length, data.length / 4 + 2000))
                : text(r, 500);
    }

    /** How the JDK's compressor is called for one stream. Mode 0 is one call, then chunks, sync and full flush. */
    record Config(int level, int strategy, boolean nowrap, boolean dict, int mode) {}

    static final int[] FLUSH = {0, Deflater.NO_FLUSH, Deflater.SYNC_FLUSH, Deflater.FULL_FLUSH};

    static List<Config> configs() {
        List<Config> list = new ArrayList<>();
        for (int level = -1; level <= 9; level++) {
            for (int strategy = 0; strategy <= 2; strategy++) {
                for (boolean nowrap : new boolean[] {false, true}) {
                    for (boolean dict : new boolean[] {false, true}) {
                        for (int mode = 0; mode < 4; mode++) list.add(new Config(level, strategy, nowrap, dict, mode));
                    }
                }
            }
        }
        return list;
    }

    static byte[] compress(byte[] in, Config c, byte[] dict) {
        var d = new Deflater(c.level, c.nowrap);
        d.setStrategy(c.strategy);
        if (dict != null) d.setDictionary(dict);
        var out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        List<byte[]> parts = c.mode == 0 ? List.of(in) : List.of(Arrays.copyOfRange(in, 0, in.length / 3),
                Arrays.copyOfRange(in, in.length / 3, 2 * in.length / 3), Arrays.copyOfRange(in, 2 * in.length / 3, in.length));
        for (int i = 0; i < parts.size() - 1; i++) {
            d.setInput(parts.get(i));
            int n;
            do {
                n = d.deflate(buf, 0, buf.length, FLUSH[c.mode]);
                out.write(buf, 0, n);
            } while (n == buf.length || !d.needsInput());
        }
        d.setInput(parts.get(parts.size() - 1));
        d.finish();
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }

    // The small streams that the damaged ones are made from.

    enum Kind { ZLIB, RAW, GZIP }

    record Stream(Kind kind, byte[] packed, byte[] dict) {}

    static byte[] body(Random r, int i) {
        int n = i % 25 == 0 ? 0 : i % 10 == 9 ? 200 + r.nextInt(200) : 1 + r.nextInt(48);
        return switch (r.nextInt(3)) {
            case 0 -> random(r, n);
            case 1 -> text(r, n);
            default -> Arrays.copyOf(repetitive(r, Math.max(n, 1)), n);
        };
    }

    static byte[] deflate(byte[] in, int level, boolean nowrap, byte[] dict) {
        var d = new Deflater(level, nowrap);
        if (dict != null) d.setDictionary(dict);
        d.setInput(in);
        d.finish();
        var out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return out.toByteArray();
    }

    /** A gzip member with the optional header fields that {@code flags} asks for. */
    static byte[] gzip(byte[] in, int flags, int level) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {31, (byte) 139, 8, (byte) flags, 0, 0, 0, 0, 0, (byte) 255});
        if ((flags & 4) != 0) out.writeBytes(new byte[] {3, 0, 'e', 'x', 't'});
        if ((flags & 8) != 0) out.writeBytes(new byte[] {'n', 'a', 'm', 'e', 0});
        if ((flags & 16) != 0) out.writeBytes(new byte[] {'h', 'i', 0});
        if ((flags & 2) != 0) {
            var c = new CRC32();
            c.update(out.toByteArray());
            out.write((int) c.getValue());
            out.write((int) (c.getValue() >> 8));
        }
        out.writeBytes(deflate(in, level, true, null));
        var c = new CRC32();
        c.update(in);
        for (int s = 0; s < 32; s += 8) out.write((int) (c.getValue() >> s));
        for (int s = 0; s < 32; s += 8) out.write(in.length >> s);
        return out.toByteArray();
    }

    /** A zip archive. It is not read here, but making it draws from {@code r} as the streams need. */
    private static void zip(Random r, int i) throws Exception {
        try (var z = new ZipOutputStream(new ByteArrayOutputStream())) {
            int entries = i % 7 == 0 ? 2 : 1;
            for (int e = 0; e < entries; e++) {
                byte[] in = body(r, i);
                var entry = new ZipEntry(e == 0 ? "a.txt" : "d/b.bin");
                z.putNextEntry(entry);
                z.write(in);
                z.closeEntry();
            }
        }
    }

    /** 250 streams each of zlib, raw and gzip. */
    static List<Stream> small() throws Exception {
        Random r = new Random(1952);
        List<Stream> list = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            byte[] dict = i % 5 == 4 ? text(r, 100 + r.nextInt(200)) : null;
            byte[] in = body(r, i);
            if (dict != null && in.length > 0) in = Arrays.copyOfRange(dict, 0, Math.min(dict.length, in.length + 20));
            list.add(new Stream(Kind.ZLIB, deflate(in, i % 10, false, dict), dict));
            list.add(new Stream(Kind.RAW, deflate(in, i % 10, true, dict), dict));
            byte[] other = body(r, i);
            list.add(new Stream(Kind.GZIP, gzip(other, new int[] {0, 0, 8, 4, 16, 2, 30}[i % 7], 1 + r.nextInt(9)), null));
            zip(r, i);
        }
        return list;
    }

    /** Case 0 is the whole stream, 1..n the truncations, the rest the single-bit changes. */
    static byte[] mutate(byte[] packed, int m) {
        if (m == 0) return packed;
        if (m <= packed.length) return Arrays.copyOf(packed, m - 1);
        int bit = m - 1 - packed.length;
        byte[] b = packed.clone();
        b[bit / 8] ^= (byte) (1 << (bit % 8));
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < b.length && i < 400; i++) s.append(String.format("%02x", b[i] & 0xff));
        return b.length > 400 ? s + "..(" + b.length + ")" : s.toString();
    }
}
