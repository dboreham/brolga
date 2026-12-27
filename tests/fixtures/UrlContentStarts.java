import java.io.*;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

public class UrlContentStarts {
    /** Every signature, one byte a pair of hex digits. */
    static final String[] SIGNATURES = {
        "cafebabe", "aced", "2e736e64", "646e732e", "52494646", "47494638",
        "ffd8ffe0", "ffd8ffee", "ffd8ffe100104578696600", "89504e470d0a1a0a",
        "49492a00", "4d4d002a", "23646566", "212058504d32", "3c21",
        "3c68746d6c", "3c68656164", "3c626f6479", "3c48544d4c", "3c48454144", "3c424f4459",
        "3c3f786d6c20", "efbbbf3c3f78", "feff003c003f0078", "fffe3c003f007800",
        "0000feff0000003c0000003f00000078", "fffe00003c0000003f00000078000000",
    };

    /** Starts that are close to a signature, and a compound file's. */
    static final String[] OTHERS = {
        "", "00", "ff", "ffd8ff", "ffd8ffdb", "ffd8ffe1", "ffd8ffe1ffff4578696600",
        "ffd8ffe100104578696601", "ffd8ffe000104578696600", "3c48746d6c", "3c48656164",
        "3c426f6479", "3c3f786d6c09", "3c3f786d6c0a", "3c3f786d6c3e", "3c3f584d4c20",
        "203c68746d6c", "003c003f0078006d", "3c003f0078006d00", "0000003c0000003f",
        "feff003c0021", "efbbbf3c21", "d0cf11e0a1b11ae1",
    };

    static final class Traced extends InputStream {
        final int[] values;
        final String fails;
        final StringBuilder calls = new StringBuilder();
        int at, marked, reads;

        Traced(String fails, int... values) {
            this.fails = fails;
            this.values = values;
        }

        @Override
        public int read() throws IOException {
            calls.append('r');
            reads++;
            if (fails.equals("read") || fails.equals("fifth read") && reads == 5) {
                throw new IOException("read");
            }
            return at < values.length ? values[at++] : -1;
        }

        @Override
        public int read(byte[] to, int from, int length) throws IOException {
            calls.append(" read-array");
            return super.read(to, from, length);
        }

        @Override
        public long skip(long n) throws IOException {
            calls.append(" skip");
            return super.skip(n);
        }

        @Override
        public int available() {
            calls.append(" available");
            return values.length - at;
        }

        @Override
        public boolean markSupported() {
            calls.append(" markSupported");
            if (fails.equals("markSupported")) {
                throw new IllegalStateException("markSupported");
            }
            return !fails.equals("no marks");
        }

        @Override
        public void mark(int limit) {
            calls.append(" mark ").append(limit).append(' ');
            if (fails.equals("mark")) {
                throw new UncheckedIOException(new IOException("mark"));
            }
            marked = at;
        }

        @Override
        public void reset() throws IOException {
            calls.append(" reset");
            if (fails.equals("reset")) {
                throw new IOException("reset");
            }
            at = marked;
        }

        @Override
        public void close() {
            calls.append(" close");
        }
    }

    static String type(InputStream in) {
        try {
            return URLConnection.guessContentTypeFromStream(in);
        } catch (IOException | RuntimeException e) {
            return e.getClass().getName() + " " + e.getMessage();
        }
    }

    static void show(String what, byte[] content) throws IOException {
        var in = new ByteArrayInputStream(content);
        var type = type(in);
        System.out.println(what + " " + HexFormat.of().formatHex(content) + " " + type
                + " left " + in.available());
    }

    static void stream(String what, String fails, int... values) {
        var in = new Traced(fails, values);
        var type = type(in);
        System.out.println(what + ": " + type + " at " + in.at + " after" + in.calls);
    }

    public static void main(String[] args) throws IOException {
        var hex = HexFormat.of();
        for (var signature : SIGNATURES) {
            var exact = hex.parseHex(signature);
            show("exact", exact);
            for (int i = 0; i < exact.length; i++) {
                for (int change : new int[] {0x01, 0x20, 0x80}) {
                    var changed = exact.clone();
                    changed[i] ^= (byte) change;
                    show("changed " + i, changed);
                }
            }
            var short1 = new byte[exact.length - 1];
            System.arraycopy(exact, 0, short1, 0, short1.length);
            show("short", short1);
            for (var behind : new String[] {"00", "ff", "203e", "3c21646f63747970652068746d6c3e202020"}) {
                show("behind", hex.parseHex(signature + behind));
            }
            show("after a byte", hex.parseHex("00" + signature));
        }
        for (var other : OTHERS) {
            show("other", hex.parseHex(other));
            show("other with zeros", hex.parseHex(other + "00".repeat(20)));
        }

        stream("empty", "");
        stream("unknown", "", 1, 2, 3);
        stream("short match", "", '<', '!');
        stream("long content", "", "GIF89a, and then more than sixteen".chars().toArray());
        stream("end in the middle", "", '<', -1, '!');
        stream("end first", "", -1, '<', '!');
        stream("not a byte", "", '<' + 256, '!');
        stream("negative byte", "", -84, -19);
        stream("no marks", "no marks", '<', '!');
        stream("markSupported fails", "markSupported", '<', '!');
        stream("mark fails", "mark", '<', '!');
        stream("read fails", "read", '<', '!');
        stream("fifth read fails", "fifth read", '<', '!');
        stream("reset fails on a match", "reset", '<', '!');
        stream("reset fails on no match", "reset", 1);
        System.out.println("null: " + type(null).split(" ")[0]);

        var text = new ByteArrayInputStream("skip<html>".getBytes(StandardCharsets.US_ASCII));
        text.skip(4);
        System.out.println("from the middle " + type(text) + " then " + (char) text.read());
        var buffered = new BufferedInputStream(new ByteArrayInputStream(hex.parseHex("cafebabe0001")), 1);
        System.out.println("buffered " + type(buffered) + " then " + buffered.readAllBytes().length);
        System.out.println("without marks " + type(InputStream.nullInputStream()));
    }
}
