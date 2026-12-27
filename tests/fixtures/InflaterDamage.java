import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.Inflater;

/**
 * Damaged data, met by each method that reads, and every method after that. Whether a stream asks
 * its source for more then depends on whether the inflater's last good call filled its array, so
 * each first method runs with counts that do and that do not, and with the damage in the same read
 * as the data or in the next.
 */
public class InflaterDamage {
    static final StringBuilder LOG = new StringBuilder();

    /** Gives one part of the data a call, then the end, and logs what it is asked. */
    static final class Parts extends InputStream {
        final byte[][] parts;
        int next;

        Parts(byte[]... parts) {
            this.parts = parts;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            LOG.append('[').append(len).append(']');
            if (next == parts.length) return -1;
            // The one-byte reads of a gzip header and trailer take a part piece by piece.
            byte[] part = parts[next];
            int n = Math.min(len, part.length);
            System.arraycopy(part, 0, b, off, n);
            if (n == part.length) {
                next++;
            } else {
                parts[next] = java.util.Arrays.copyOfRange(part, n, part.length);
            }
            return n;
        }
    }

    interface Method {
        Object call(InputStream in) throws IOException;
    }

    record Named(String name, Method method) {}

    static Named named(String name, Method method) {
        return new Named(name, method);
    }

    static String bytes(byte[] b) {
        return b.length + " bytes";
    }

    static final Named[] METHODS = {
        named("read()", in -> in.read()),
        named("read(1)", in -> in.read(new byte[1])),
        named("read(8)", in -> in.read(new byte[8])),
        named("read(10)", in -> in.read(new byte[10])),
        named("read(64)", in -> in.read(new byte[64])),
        named("read(b, 3, 4)", in -> in.read(new byte[9], 3, 4)),
        named("read(b, 0, 0)", in -> in.read(new byte[9], 0, 0)),
        named("skip 0", in -> in.skip(0)),
        named("skip 1", in -> in.skip(1)),
        named("skip 20", in -> in.skip(20)),
        named("skip 512", in -> in.skip(512)),
        named("skipNBytes 20", in -> {
            in.skipNBytes(20);
            return "done";
        }),
        named("skipNBytes 64", in -> {
            in.skipNBytes(64);
            return "done";
        }),
        named("readAllBytes", in -> bytes(in.readAllBytes())),
        named("readNBytes(0)", in -> bytes(in.readNBytes(0))),
        named("readNBytes(20)", in -> bytes(in.readNBytes(20))),
        named("readNBytes(64)", in -> bytes(in.readNBytes(64))),
        named("readNBytes(b, 0, 20)", in -> in.readNBytes(new byte[20], 0, 20)),
        named("readNBytes(b, 2, 64)", in -> in.readNBytes(new byte[70], 2, 64)),
        named("transferTo", in -> in.transferTo(OutputStream.nullOutputStream())),
        named("available", InputStream::available),
    };

    /** Makes the call until it has thrown or three calls have found nothing more. */
    static void first(Named m, InputStream in) {
        for (int calls = 0; calls < 30; calls++) {
            LOG.setLength(0);
            try {
                Object r = m.method().call(in);
                System.out.println("  " + m.name() + " -> " + r + " " + LOG);
                if (r.equals(-1) || r.equals(0) || r.equals(0L) || m.name().equals("available")) return;
            } catch (IOException e) {
                System.out.println("  " + m.name() + " -> " + e.getClass().getName() + ": " + e.getMessage() + " " + LOG);
                return;
            }
        }
    }

    static void then(InputStream in) {
        for (Named m : METHODS) {
            LOG.setLength(0);
            String r;
            try {
                r = String.valueOf(m.method().call(in));
            } catch (IOException e) {
                r = e.getClass().getName() + ": " + e.getMessage();
            }
            System.out.println("    then " + m.name() + " -> " + r + " " + LOG);
        }
    }

    static byte[] data(int n) {
        byte[] b = new byte[n];
        java.util.Arrays.fill(b, (byte) 'a');
        return b;
    }

    /** A stored block that is not the last. */
    static byte[] stored(int n) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {0, (byte) n, (byte) (n >> 8), (byte) ~n, (byte) (~n >> 8)});
        out.writeBytes(data(n));
        return out.toByteArray();
    }

    static byte[] join(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    static byte[] little(long v) {
        return new byte[] {(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    static final byte[] ZLIB = {0x78, 1};
    static final byte[] GZIP = {31, -117, 8, 0, 0, 0, 0, 0, 0, 0};
    // a last block of the reserved type
    static final byte[] BAD_BLOCK = {7};

    /** The part before the damage, and the damage. */
    record Damaged(String name, byte[] good, byte[] bad) {}

    static Damaged[] damaged(int n) {
        var adler = new Adler32();
        adler.update(data(n));
        int sum = (int) adler.getValue() + 1;
        byte[] wrongSum = {1, 0, 0, -1, -1, (byte) (sum >> 24), (byte) (sum >> 16), (byte) (sum >> 8), (byte) sum};
        var crc = new CRC32();
        crc.update(data(n));
        return new Damaged[] {
            new Damaged("zlib check", join(ZLIB, stored(n)), wrongSum),
            new Damaged("zlib block", join(ZLIB, stored(n)), BAD_BLOCK),
            new Damaged("raw", stored(n), BAD_BLOCK),
            new Damaged("gzip", join(GZIP, stored(n)), BAD_BLOCK),
            new Damaged("gzip check", join(GZIP, stored(n)),
                    join(new byte[] {1, 0, 0, -1, -1}, little(crc.getValue() + 1), little(n))),
        };
    }

    static InputStream open(Damaged d, byte[]... source) throws IOException {
        var in = new Parts(source);
        return switch (d.name()) {
            case "raw" -> new InflaterInputStream(in, new Inflater(true));
            case "gzip", "gzip check" -> new GZIPInputStream(in);
            default -> new InflaterInputStream(in);
        };
    }

    static void walk() throws IOException {
        for (Damaged d : damaged(20)) {
            for (Named m : METHODS) {
                System.out.println("== " + d.name() + ", first " + m.name());
                InputStream in = open(d, d.good().clone(), d.bad());
                first(m, in);
                then(in);
                // All in one read: a call that fills its array can leave the damage unread in the
                // inflater, and then no later call asks the source.
                System.out.println("== " + d.name() + " in one read, first " + m.name());
                in = open(d, join(d.good(), d.bad()));
                first(m, in);
                then(in);
            }
            // More input after the damage: a stream that asks for it gets it, and fails again.
            for (Named m : new Named[] {METHODS[2], METHODS[3], METHODS[9], METHODS[13]}) {
                System.out.println("== " + d.name() + " and more, first " + m.name());
                InputStream in = open(d, d.good().clone(), d.bad(), new byte[30], new byte[30]);
                first(m, in);
                then(in);
            }
        }
    }

    /**
     * A first method whose arrays differ in length from the JVM's: the later calls may throw
     * another IOException than there, as the status page says, so only that is compared.
     */
    static void longArrays() throws IOException {
        Named[] long_ = {
            named("skip 5000", in -> in.skip(5000)),
            named("skip max", in -> in.skip(Long.MAX_VALUE)),
            named("skipNBytes 5000", in -> {
                in.skipNBytes(5000);
                return "done";
            }),
            named("readAllBytes", in -> bytes(in.readAllBytes())),
            named("readNBytes(9000)", in -> bytes(in.readNBytes(9000))),
        };
        for (Damaged d : damaged(4096)) {
            for (Named m : long_) {
                InputStream in = open(d, d.good().clone(), d.bad());
                var line = new StringBuilder("== " + d.name() + " of 4096, " + m.name());
                try {
                    line.append(" | ").append(m.method().call(in));
                } catch (IOException e) {
                    line.append(" | ").append(e);
                }
                for (Named next : new Named[] {METHODS[0], METHODS[4], METHODS[9], m}) {
                    try {
                        line.append(" | ").append(next.method().call(in));
                    } catch (IOException e) {
                        line.append(" | IOException");
                    }
                }
                System.out.println(line);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        walk();
        longArrays();
    }
}
