import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.DigestException;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;

public class MessageDigests {
    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Throwable;
    }

    private static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xff;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0f];
        }
        return new String(out);
    }

    private static byte[] pattern(int length) {
        byte[] data = new byte[length];
        int x = 0x12345678;
        for (int i = 0; i < length; i++) {
            x = x * 1103515245 + 12345;
            data[i] = (byte) (x >>> 24);
        }
        return data;
    }

    private static void expectThrow(String label, ThrowingRunnable action) {
        try {
            action.run();
            System.out.println(label + " -> NO THROW");
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (t instanceof NullPointerException && (msg == null || msg.startsWith("Cannot "))) {
                System.out.println(label + " -> " + t.getClass().getName());
            } else {
                System.out.println(label + " -> " + t.getClass().getName() + ": " + msg);
            }
        }
    }

    private static String dynamicName(String s, int toggle) {
        return toggle == 0 ? s : s.toLowerCase();
    }

    private static void checkBoundaries(String alg, int[] lengths) throws Exception {
        MessageDigest md = MessageDigest.getInstance(alg);
        System.out.println("=== " + alg + " len=" + md.getDigestLength() + " ===");
        for (int n : lengths) {
            byte[] input = pattern(n);
            System.out.println(alg + "[" + n + "]=" + hex(md.digest(input)));
        }
        byte[] empty = md.digest();
        System.out.println(alg + "[after-reset]=" + hex(empty));

        // Split updates across different boundaries.
        byte[] sample = pattern(500);
        String whole = hex(md.digest(sample));

        for (int i = 0; i < sample.length; i++) {
            md.update(sample[i]);
        }
        System.out.println(alg + " byte-by-byte eq=" + whole.equals(hex(md.digest())));

        for (int step : new int[]{3, 7, 63, 64, 65, 127, 128, 129}) {
            for (int i = 0; i < sample.length; i += step) {
                int len = Math.min(step, sample.length - i);
                md.update(sample, i, len);
            }
            System.out.println(alg + " step-" + step + " eq=" + whole.equals(hex(md.digest())));
        }

        // ByteBuffer with arrayOffset, position, limit, and read-only view.
        byte[] padded = new byte[sample.length + 20];
        System.arraycopy(sample, 0, padded, 10, sample.length);
        ByteBuffer slice = ByteBuffer.wrap(padded, 10, sample.length).slice();
        slice.position(0).limit(173);
        md.update(slice);
        System.out.println(alg + " bb1 pos=" + slice.position());
        ByteBuffer ro = ByteBuffer.wrap(sample).asReadOnlyBuffer();
        ro.position(173);
        md.update(ro);
        System.out.println(alg + " bb2 pos=" + ro.position());
        System.out.println(alg + " bb eq=" + whole.equals(hex(md.digest())));

        // Clone mid-stream.
        md.update(sample, 0, 137);
        MessageDigest copy = (MessageDigest) md.clone();
        md.update(sample, 137, sample.length - 137);
        copy.update(sample, 137, 100);
        copy.update(sample, 237, sample.length - 237);
        String origHex = hex(md.digest());
        String copyHex = hex(copy.digest());
        System.out.println(alg + " clone eq=" + (whole.equals(origHex) && whole.equals(copyHex)));

        // Mutating original after clone does not affect clone.
        md.update(sample, 0, 50);
        MessageDigest copy2 = (MessageDigest) md.clone();
        md.update(new byte[]{1, 2, 3});
        md.reset();
        copy2.update(sample, 50, sample.length - 50);
        System.out.println(alg + " clone-reset eq=" + whole.equals(hex(copy2.digest())));

        // digest(buf, off, len).
        byte[] out = new byte[md.getDigestLength() + 6];
        md.update(sample);
        int written = md.digest(out, 3, md.getDigestLength());
        byte[] extracted = new byte[written];
        System.arraycopy(out, 3, extracted, 0, written);
        System.out.println(alg + " digest-into n=" + written + " eq=" + whole.equals(hex(extracted)));
        System.out.println(alg + " digest-into reset=" + hex(md.digest()).equals(hex(empty)));

        // Over 1 MB input.
        byte[] big = pattern(1024 * 1024 + 137);
        System.out.println(alg + "[1MB+137]=" + hex(md.digest(big)));
    }

    private static void checkLookup() throws Exception {
        System.out.println("=== Lookup ===");
        String[] names = {
            "MD5", "md5", "Md5",
            "SHA", "sha", "SHA1", "sha1", "SHA-1", "sha-1",
            "SHA224", "sha224", "SHA-224", "sha-224",
            "SHA256", "sha256", "SHA-256", "sha-256",
            "SHA384", "sha384", "SHA-384", "sha-384",
            "SHA512", "sha512", "SHA-512", "sha-512",
            "SHA512/224", "sha512/224", "SHA-512/224", "sha-512/224",
            "SHA512/256", "sha512/256", "SHA-512/256", "sha-512/256",
        };
        byte[] msg = "abc".getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            MessageDigest md = MessageDigest.getInstance(n);
            System.out.println("name=" + n + " alg=" + md.getAlgorithm() + " len=" + md.getDigestLength()
                    + " h=" + hex(md.digest(msg)));
            String dyn = dynamicName(n, i & 1);
            MessageDigest mdDyn = MessageDigest.getInstance(dyn);
            System.out.println("dyn=" + dyn + " alg=" + mdDyn.getAlgorithm()
                    + " same=" + MessageDigest.isEqual(md.digest(msg), mdDyn.digest(msg)));
        }

        MessageDigest sun = MessageDigest.getInstance("SHA-256", "SUN");
        System.out.println("SUN alg=" + sun.getAlgorithm() + " str=" + sun.toString().trim());
        expectThrow("bogus", () -> MessageDigest.getInstance("bogus"));
        expectThrow("empty", () -> MessageDigest.getInstance(""));
        expectThrow("null", () -> MessageDigest.getInstance(null));
        expectThrow("prov-null", () -> MessageDigest.getInstance("SHA-256", (String) null));
        expectThrow("prov-empty", () -> MessageDigest.getInstance("SHA-256", ""));
        expectThrow("prov-nope", () -> MessageDigest.getInstance("SHA-256", "NOPE"));
        expectThrow("prov-lower", () -> MessageDigest.getInstance("SHA-256", "sun"));
        expectThrow("sun-bogus", () -> MessageDigest.getInstance("bogus", "SUN"));
        expectThrow("sun-null-alg", () -> MessageDigest.getInstance(null, "SUN"));
        expectThrow("null-alg-empty-prov", () -> MessageDigest.getInstance(null, ""));
        expectThrow("empty-alg-empty-prov", () -> MessageDigest.getInstance("", ""));
    }

    private static void checkErrorsAndState() throws Exception {
        System.out.println("=== Errors and state ===");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        System.out.println("init: " + md.toString());
        md.update(new byte[4], 0, 0);
        System.out.println("after-0: " + md.toString());
        md.reset();
        System.out.println("after-reset: " + md.toString());
        md.update(ByteBuffer.wrap(new byte[0]));
        System.out.println("after-empty-bb: " + md.toString());
        md.digest();
        System.out.println("after-digest: " + md.toString());

        expectThrow("update-null-arr", () -> md.update((byte[]) null));
        expectThrow("update-null-off", () -> md.update(null, 0, 0));
        expectThrow("update-neg-off", () -> md.update(new byte[4], -1, 2));
        expectThrow("update-neg-len", () -> md.update(new byte[4], 0, -1));
        expectThrow("update-short", () -> md.update(new byte[4], 3, 2));
        expectThrow("update-ovf", () -> md.update(new byte[4], Integer.MAX_VALUE, 1));
        expectThrow("update-past-end", () -> md.update(new byte[4], 5, 0));
        expectThrow("update-5-neg", () -> md.update(new byte[4], 5, -1));
        md.update(new byte[4], -1, 0);
        System.out.println("after-neg-off-0: " + md.toString());
        md.reset();
        md.update(new byte[4], 4, 0);
        System.out.println("update-4-4-0 OK");
        expectThrow("update-null-bb", () -> md.update((ByteBuffer) null));

        expectThrow("digest-null-arr", () -> md.digest(null));
        expectThrow("digest-null-off", () -> md.digest(null, 0, 0));
        expectThrow("digest-neg-off", () -> md.digest(new byte[40], -1, 32));
        expectThrow("digest-neg-len", () -> md.digest(new byte[40], 0, -1));
        expectThrow("digest-small-buf", () -> md.digest(new byte[40], 10, 32));
        expectThrow("digest-ovf", () -> md.digest(new byte[40], Integer.MAX_VALUE, 32));
        expectThrow("digest-len-31", () -> md.digest(new byte[40], 0, 31));
        expectThrow("digest-past", () -> md.digest(new byte[40], 50, 0));

        // Failed digest(buf, off, len) must not reset state.
        md.reset();
        md.update((byte) 'x');
        expectThrow("short-no-reset", () -> md.digest(new byte[10], 0, 10));
        byte[] expectedX = MessageDigest.getInstance("SHA-256").digest(new byte[]{'x'});
        System.out.println("state-preserved=" + MessageDigest.isEqual(md.digest(), expectedX));

        // isEqual.
        byte[] a = {1, 2, 3, 4};
        byte[] b = {1, 2, 3, 4};
        byte[] c = {1, 2, 3, 5};
        byte[] d = {0, 2, 3, 4};
        byte[] e = {1, 2, 3};
        byte[] f = {1, 2, 3, 4, 5};
        byte[] z = {};
        System.out.println("eq null,null=" + MessageDigest.isEqual(null, null));
        System.out.println("eq null,z=" + MessageDigest.isEqual(null, z));
        System.out.println("eq z,null=" + MessageDigest.isEqual(z, null));
        System.out.println("eq z,z=" + MessageDigest.isEqual(z, z));
        System.out.println("eq z,a=" + MessageDigest.isEqual(z, a));
        System.out.println("eq a,z=" + MessageDigest.isEqual(a, z));
        System.out.println("eq a,a=" + MessageDigest.isEqual(a, a));
        System.out.println("eq a,b=" + MessageDigest.isEqual(a, b));
        System.out.println("eq a,c=" + MessageDigest.isEqual(a, c));
        System.out.println("eq a,d=" + MessageDigest.isEqual(a, d));
        System.out.println("eq a,e=" + MessageDigest.isEqual(a, e));
        System.out.println("eq a,f=" + MessageDigest.isEqual(a, f));
        // A second array that is a period of the first differs from it by its length alone.
        byte[] twice = {1, 2, 1, 2};
        System.out.println("eq twice,once=" + MessageDigest.isEqual(twice, new byte[] {1, 2}));
        System.out.println("eq once,twice=" + MessageDigest.isEqual(new byte[] {1, 2}, twice));
        System.out.println("eq zeros,z=" + MessageDigest.isEqual(new byte[3], z));
    }

    private static class CloneableCustomDigest extends MessageDigest implements Cloneable {
        private int sum;

        CloneableCustomDigest() {
            super("SUM");
        }

        @Override
        protected void engineUpdate(byte input) {
            sum += input & 0xff;
        }

        @Override
        protected void engineUpdate(byte[] input, int offset, int len) {
            for (int i = 0; i < len; i++) {
                sum += input[offset + i] & 0xff;
            }
        }

        @Override
        protected byte[] engineDigest() {
            byte[] out = {(byte) (sum >>> 24), (byte) (sum >>> 16), (byte) (sum >>> 8), (byte) sum};
            engineReset();
            return out;
        }

        @Override
        protected void engineReset() {
            sum = 0;
        }
    }

    private static void checkCustomSpiAndExceptions() throws Exception {
        System.out.println("=== Custom SPI & exceptions ===");
        MessageDigest nonCloneable = new MessageDigest("CUSTOM") {
            @Override
            protected void engineUpdate(byte input) {}
            @Override
            protected void engineUpdate(byte[] input, int offset, int len) {}
            @Override
            protected byte[] engineDigest() { return new byte[]{1, 2, 3, 4}; }
            @Override
            protected void engineReset() {}
        };
        System.out.println("nonCloneable len=" + nonCloneable.getDigestLength() + " str=" + nonCloneable.toString());
        expectThrow("nonCloneable clone", nonCloneable::clone);
        expectThrow("nonCloneable short", () -> nonCloneable.digest(new byte[4], 0, 2));
        byte[] dst = new byte[4];
        System.out.println("nonCloneable ok=" + nonCloneable.digest(dst, 0, 4) + " " + hex(dst));

        CloneableCustomDigest sum = new CloneableCustomDigest();
        System.out.println("cloneable len=" + sum.getDigestLength());
        sum.update(ByteBuffer.wrap(new byte[]{1, 2, 3, 4}));
        System.out.println("cloneable heap=" + hex(sum.digest()));
        ByteBuffer ro = ByteBuffer.wrap(new byte[]{5, 6, 7}).asReadOnlyBuffer();
        sum.update(ro);
        System.out.println("cloneable ro pos=" + ro.position() + " h=" + hex(sum.digest()));

        // All exception constructors.
        Throwable cause = new RuntimeException("root");
        System.out.println("gse0=" + new GeneralSecurityException().getMessage());
        System.out.println("gse1=" + new GeneralSecurityException("m").getMessage());
        System.out.println("gse2=" + new GeneralSecurityException("m", cause).getCause().getMessage());
        System.out.println("gse3=" + new GeneralSecurityException(cause).getCause().getMessage());
        System.out.println("nsa0=" + new NoSuchAlgorithmException().getMessage());
        System.out.println("nsa1=" + new NoSuchAlgorithmException("m").getMessage());
        System.out.println("nsa2=" + new NoSuchAlgorithmException("m", cause).getCause().getMessage());
        System.out.println("nsa3=" + new NoSuchAlgorithmException(cause).getCause().getMessage());
        System.out.println("nsp0=" + new NoSuchProviderException().getMessage());
        System.out.println("nsp1=" + new NoSuchProviderException("m").getMessage());
        System.out.println("de0=" + new DigestException().getMessage());
        System.out.println("de1=" + new DigestException("m").getMessage());
        System.out.println("de2=" + new DigestException("m", cause).getCause().getMessage());
        System.out.println("de3=" + new DigestException(cause).getCause().getMessage());
    }

    private static void checkStreams() throws Exception {
        System.out.println("=== Streams ===");
        byte[] data = pattern(300);
        MessageDigest direct = MessageDigest.getInstance("SHA-256");
        direct.update(data, 0, 100);
        direct.update(data, 150, 150);
        String expected = hex(direct.digest());

        MessageDigest inMd = MessageDigest.getInstance("SHA-256");
        DigestInputStream dis = new DigestInputStream(new ByteArrayInputStream(data), inMd);
        System.out.println("dis init=" + dis.toString());
        System.out.println("dis same=" + (dis.getMessageDigest() == inMd));
        byte[] part1 = new byte[100];
        int r1 = dis.read(part1, 0, 100);
        dis.on(false);
        byte[] skip = new byte[50];
        int r2 = dis.read(skip, 0, 50);
        dis.on(true);
        int b;
        int count = 0;
        while ((b = dis.read()) != -1) {
            count++;
        }
        System.out.println("dis r1=" + r1 + " r2=" + r2 + " rest=" + count
                + " eq=" + expected.equals(hex(inMd.digest())));

        MessageDigest outMd = MessageDigest.getInstance("SHA-256");
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        DigestOutputStream dos = new DigestOutputStream(sink, outMd);
        System.out.println("dos init=" + dos.toString());
        System.out.println("dos same=" + (dos.getMessageDigest() == outMd));
        dos.write(data, 0, 100);
        dos.on(false);
        dos.write(data, 100, 50);
        dos.on(true);
        for (int i = 150; i < data.length; i++) {
            dos.write(data[i]);
        }
        System.out.println("dos bytes=" + sink.size()
                + " eq=" + expected.equals(hex(outMd.digest())));

        // Failed write must not update digest.
        MessageDigest failMd = MessageDigest.getInstance("SHA-256");
        DigestOutputStream failOut = new DigestOutputStream(new OutputStream() {
            @Override
            public void write(int val) throws IOException {
                throw new IOException("fail");
            }
            @Override
            public void write(byte[] buf, int off, int len) throws IOException {
                throw new IOException("fail");
            }
        }, failMd);
        expectThrow("dos-fail-int", () -> failOut.write(1));
        expectThrow("dos-fail-arr", () -> failOut.write(new byte[]{1, 2}, 0, 2));
        System.out.println("dos-fail-state=" + failMd.toString());

        DigestInputStream disNull = new DigestInputStream(new ByteArrayInputStream(new byte[]{1}), null);
        expectThrow("dis-null-str", disNull::toString);
        expectThrow("dis-null-read", disNull::read);
        DigestOutputStream dosNull = new DigestOutputStream(new ByteArrayOutputStream(), null);
        expectThrow("dos-null-str", dosNull::toString);
        expectThrow("dos-null-write", () -> dosNull.write(1));
    }

    public static void main(String[] args) throws Exception {
        int[] b64 = {0, 1, 55, 56, 57, 63, 64, 65, 119, 120, 121, 127, 128, 129};
        int[] b128 = {0, 1, 111, 112, 113, 127, 128, 129, 239, 240, 241, 255, 256, 257};
        checkBoundaries("MD5", b64);
        checkBoundaries("SHA-1", b64);
        checkBoundaries("SHA-224", b64);
        checkBoundaries("SHA-256", b64);
        checkBoundaries("SHA-384", b128);
        checkBoundaries("SHA-512", b128);
        checkBoundaries("SHA-512/224", b128);
        checkBoundaries("SHA-512/256", b128);
        checkLookup();
        checkErrorsAndState();
        checkCustomSpiAndExceptions();
        checkStreams();
    }
}
