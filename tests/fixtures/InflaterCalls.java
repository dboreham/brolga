import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.ZipException;

/** What each method of Inflater gives and throws, in usual and unusual orders. */
public class InflaterCalls {
    // "Hello, hello, hello, world!" in the zlib format
    static final byte[] HELLO = bytes("789cf348cdc9c9d751c840a1caf38b72521401829a094a");

    // dictionary "hello, world", data "hello hello, world", in the zlib and raw formats
    static final byte[] WORDS = "hello, world".getBytes();
    static final byte[] WITH_DICTIONARY = bytes("78bb1d540489cb00b11532904400402506bd");
    static final byte[] RAW_WITH_DICTIONARY = bytes("cb00b11532904400");

    static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static String state(Inflater z) {
        String s = "remaining " + z.getRemaining() + " needsInput " + z.needsInput() + " needsDictionary "
                + z.needsDictionary() + " finished " + z.finished();
        try {
            return s + " adler " + z.getAdler() + " in " + z.getBytesRead() + "/" + z.getTotalIn() + " out "
                    + z.getBytesWritten() + "/" + z.getTotalOut();
        } catch (IllegalStateException e) {
            return s + " (" + e.getMessage() + ")";
        }
    }

    static String sum(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b);
        return Long.toHexString(c.getValue());
    }

    interface Call {
        Object run() throws Exception;
    }

    static void call(String name, Inflater z, Call c) {
        String result;
        try {
            result = String.valueOf(c.run());
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (Exception e) {
            result = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(name + " -> " + result + " | " + state(z));
    }

    static void inflate(Inflater z, int size) {
        byte[] out = new byte[size];
        String result;
        try {
            result = String.valueOf(z.inflate(out));
        } catch (DataFormatException e) {
            result = "DataFormatException " + e.getMessage();
        } catch (RuntimeException e) {
            result = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println("inflate(" + size + ") -> " + result + " buffer " + sum(out) + " | " + state(z));
    }

    static void whole() {
        System.out.println("== whole");
        Inflater z = new Inflater();
        System.out.println(state(z));
        inflate(z, 10);
        z.setInput(HELLO);
        inflate(z, 0);
        inflate(z, 10);
        inflate(z, 100);
        inflate(z, 100);
        z.reset();
        System.out.println(state(z));
        // input a byte at a time, with room to spare in the array
        byte[] padded = new byte[HELLO.length + 4];
        System.arraycopy(HELLO, 0, padded, 2, HELLO.length);
        for (int i = 0; i < HELLO.length; i++) {
            z.setInput(padded, 2 + i, 1);
            inflate(z, 7);
            inflate(z, 7);
        }
        z.end();
        Inflater raw = new Inflater(true);
        System.out.println(state(raw));
        byte[] deflate = new byte[HELLO.length + 3];
        System.arraycopy(HELLO, 2, deflate, 0, HELLO.length - 2);
        raw.setInput(deflate);
        inflate(raw, 100);
        inflate(raw, 100);
    }

    static void inputHeldByReference() {
        System.out.println("== input held by reference");
        Inflater z = new Inflater();
        byte[] mine = HELLO.clone();
        z.setInput(mine);
        inflate(z, 3);
        for (int i = z.getTotalIn(); i < mine.length; i++) mine[i] = 0;
        inflate(z, 100);
    }

    static void dictionaries() {
        System.out.println("== dictionary");
        Inflater z = new Inflater();
        call("setDictionary before the stream asks", z, () -> { z.setDictionary(WORDS); return "ok"; });
        z.setInput(WITH_DICTIONARY, 0, 3);
        inflate(z, 100);
        z.setInput(WITH_DICTIONARY, 3, 3);
        inflate(z, 0);
        z.setInput(WITH_DICTIONARY, 6, WITH_DICTIONARY.length - 6);
        inflate(z, 100);
        call("wrong dictionary", z, () -> { z.setDictionary("nothing".getBytes()); return "ok"; });
        inflate(z, 100);
        call("dictionary inside an array", z, () -> {
            z.setDictionary(("<<" + new String(WORDS) + ">>").getBytes(), 2, WORDS.length);
            return "ok";
        });
        inflate(z, 100);

        Inflater raw = new Inflater(true);
        call("raw, before input", raw, () -> { raw.setDictionary(WORDS); return "ok"; });
        raw.setInput(RAW_WITH_DICTIONARY);
        inflate(raw, 100);
        raw.reset();
        raw.setInput(RAW_WITH_DICTIONARY);
        inflate(raw, 100);
        Inflater parts = new Inflater(true);
        parts.setDictionary(WORDS, 0, 5);
        parts.setDictionary(WORDS, 5, WORDS.length - 5);
        parts.setInput(RAW_WITH_DICTIONARY);
        inflate(parts, 100);
    }

    static void damaged() {
        System.out.println("== damaged");
        byte[] wrongCheck = HELLO.clone();
        wrongCheck[wrongCheck.length - 1]++;
        Inflater z = new Inflater();
        z.setInput(wrongCheck);
        byte[] out = new byte[100];
        call("inflate", z, () -> z.inflate(out, 5, 90));
        System.out.println(new String(out, 5, 27));
        inflate(z, 100);
        call("setDictionary after an error", z, () -> { z.setDictionary(WORDS); return "ok"; });
        z.setInput(HELLO);
        inflate(z, 100);
        z.reset();
        z.setInput(HELLO);
        inflate(z, 100);
        Inflater header = new Inflater();
        header.setInput("this is not compressed".getBytes());
        inflate(header, 100);
    }

    static void arguments() {
        System.out.println("== arguments");
        Inflater z = new Inflater();
        byte[] b = new byte[4];
        int[][] ranges = {{-1, 1}, {0, -1}, {0, 5}, {3, 2}, {5, 0}, {4, 0}, {2147483647, 1}, {1, 2147483647}};
        for (int[] r : ranges) {
            call("setInput " + r[0] + " " + r[1], z, () -> { z.setInput(b, r[0], r[1]); return "ok"; });
            call("setDictionary " + r[0] + " " + r[1], z, () -> { z.setDictionary(b, r[0], r[1]); return "ok"; });
            call("inflate " + r[0] + " " + r[1], z, () -> z.inflate(b, r[0], r[1]));
        }
        call("setInput null", z, () -> { z.setInput((byte[]) null); return "ok"; });
        call("setInput null range", z, () -> { z.setInput(null, 0, 0); return "ok"; });
        call("setDictionary null", z, () -> { z.setDictionary((byte[]) null); return "ok"; });
        call("inflate null", z, () -> z.inflate((byte[]) null));
    }

    static void ended() {
        System.out.println("== ended");
        Inflater z = new Inflater();
        z.setInput(WITH_DICTIONARY);
        inflate(z, 100);
        z.end();
        System.out.println(state(z));
        inflate(z, 10);
        call("inflate null", z, () -> z.inflate((byte[]) null));
        call("inflate bad range", z, () -> z.inflate(new byte[1], 0, 2));
        call("setInput", z, () -> { z.setInput(HELLO); return "ok"; });
        call("setDictionary", z, () -> { z.setDictionary(WORDS); return "ok"; });
        call("setDictionary null", z, () -> { z.setDictionary((byte[]) null); return "ok"; });
        call("getAdler", z, () -> z.getAdler());
        call("getTotalIn", z, () -> z.getTotalIn());
        call("getBytesWritten", z, () -> z.getBytesWritten());
        call("reset", z, () -> { z.reset(); return "ok"; });
        call("end again", z, () -> { z.end(); return "ok"; });
        call("close", z, () -> { z.close(); return "ok"; });

        try (Inflater done = new Inflater()) {
            done.setInput(HELLO);
            inflate(done, 100);
            done.close();
            System.out.println(state(done));
        }
    }

    /** The one-argument forms reach a subclass's overrides. */
    static final class Watched extends Inflater {
        @Override
        public void setInput(byte[] b, int off, int len) {
            System.out.println("  setInput " + off + " " + len);
            super.setInput(b, off, len);
        }

        @Override
        public void setDictionary(byte[] b, int off, int len) {
            System.out.println("  setDictionary " + off + " " + len);
            super.setDictionary(b, off, len);
        }

        @Override
        public int inflate(byte[] b, int off, int len) throws DataFormatException {
            System.out.println("  inflate " + off + " " + len);
            return super.inflate(b, off, len);
        }

        @Override
        public long getBytesRead() {
            return super.getBytesRead() + (1L << 32) + 1;
        }

        @Override
        public long getBytesWritten() {
            return super.getBytesWritten() - 1;
        }

        @Override
        public void end() {
            System.out.println("  end");
            super.end();
        }
    }

    static void overridden() throws DataFormatException {
        System.out.println("== overridden");
        try (Watched z = new Watched()) {
            z.setInput(WITH_DICTIONARY);
            z.inflate(new byte[40]);
            z.setDictionary(WORDS);
            z.inflate(new byte[40]);
            System.out.println(z.getTotalIn() + " " + z.getTotalOut());
        }
    }

    static void monitor() throws InterruptedException {
        System.out.println("== the caller's monitor");
        Inflater z = new Inflater();
        synchronized (z) {
            Thread other = new Thread(() -> {
                z.setInput(HELLO);
                inflate(z, 100);
            });
            other.start();
            other.join();
        }
        System.out.println("joined");
    }

    static void exceptions() {
        System.out.println("== exceptions");
        for (Throwable t : new Throwable[] {new DataFormatException(), new DataFormatException("bad"),
                new ZipException(), new ZipException("worse")}) {
            System.out.println(t + " / " + t.getMessage() + " / " + (t instanceof java.io.IOException));
        }
    }

    public static void main(String[] args) throws Exception {
        whole();
        inputHeldByReference();
        dictionaries();
        damaged();
        arguments();
        ended();
        overridden();
        monitor();
        exceptions();
    }
}
