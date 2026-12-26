import java.io.*;
import java.nio.charset.StandardCharsets;

public class FailedReadDecoding {
    /** Plays chunks, where a null chunk is a read that fails. */
    static final class Script extends InputStream {
        final byte[][] chunks; final boolean more; int next;
        Script(boolean more, byte[]... chunks) { this.more = more; this.chunks = chunks; }
        public int read() { throw new AssertionError(); }
        public int read(byte[] b, int off, int len) throws IOException {
            if (next == chunks.length) return -1;
            byte[] c = chunks[next++];
            if (c == null) throw new IOException("failure " + next);
            System.arraycopy(c, 0, b, off, c.length);
            return c.length;
        }
        public int available() { return more && next < chunks.length ? 1 : 0; }
    }
    static byte[] b(int... v) { byte[] r = new byte[v.length]; for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]; return r; }
    static String show(String s) {
        if (s == null) return "null";
        StringBuilder o = new StringBuilder();
        for (char c : s.toCharArray()) o.append(c >= 32 && c < 127 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        return "\"" + o + "\"";
    }
    static void chars(String name, Script s, int len) {
        InputStreamReader r = new InputStreamReader(s, StandardCharsets.UTF_8);
        StringBuilder o = new StringBuilder(name + ":");
        for (int i = 0; i < 6; i++) {
            char[] c = new char[len];
            try { int n = r.read(c); o.append(' ').append(n < 0 ? "-1" : show(new String(c, 0, n))); }
            catch (IOException e) { o.append(' ').append(e.getMessage()); }
        }
        System.out.println(o);
    }
    static void lines(String name, Script s) {
        BufferedReader r = new BufferedReader(new InputStreamReader(s, StandardCharsets.UTF_8));
        StringBuilder o = new StringBuilder(name + ":");
        for (int i = 0; i < 5; i++) {
            try { o.append(' ').append(show(r.readLine())); }
            catch (IOException e) { o.append(' ').append(e.getMessage()); }
        }
        System.out.println(o);
    }
    public static void main(String[] args) {
        for (int len : new int[] {1, 16}) {
            chars("split2 " + len, new Script(false, b('a', 0xc3), null, b(0xa9, 'z')), len);
            chars("lead only " + len, new Script(false, b(0xc3), null, null, b(0xa9)), len);
            chars("split3 " + len, new Script(false, b(0xe2), null, b(0x82), null, b(0xac)), len);
            chars("split4 " + len, new Script(false, b('a', 0xf0, 0x9f), null, b(0x98, 0x80)), len);
            chars("then end " + len, new Script(false, b('a', 0xc3), null), len);
            chars("more available " + len, new Script(true, b('a', 'b'), null, b('c')), len);
        }
        lines("line split", new Script(false, b('a', 0xc3), null, b(0xa9, '\n')));
        lines("line split lead", new Script(false, b(0xc3), null, b(0xa9, '\n')));
    }
}
