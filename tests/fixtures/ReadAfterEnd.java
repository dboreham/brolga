import java.io.*;

/** What a reader gives when its stream has more after an end of input. */
public class ReadAfterEnd {
    /** Plays steps: {@code $} is an end of input, anything else is bytes, one for each char. */
    static final class Script extends InputStream {
        private final String[] steps;
        private final boolean more;
        private int next;

        Script(boolean more, String... steps) {
            this.more = more;
            this.steps = steps;
        }

        @Override
        public int read() {
            throw new AssertionError();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (next == steps.length) {
                return -1;
            }
            String step = steps[next++];
            if (step.equals("$")) {
                return -1;
            }
            for (int i = 0; i < step.length(); i++) {
                b[off + i] = (byte) step.charAt(i);
            }
            return step.length();
        }

        @Override
        public int available() {
            return more && next < steps.length ? 1 : 0;
        }
    }

    static String show(int c) {
        return c >= ' ' && c < 127 ? String.valueOf((char) c) : "<" + c + ">";
    }

    static void chars(String charset, int len, boolean more, String... steps) throws IOException {
        InputStreamReader r = new InputStreamReader(new Script(more, steps), charset);
        StringBuilder out = new StringBuilder(charset + " " + len + " " + more + ":");
        for (int i = 0; i < 7; i++) {
            char[] c = new char[len];
            int n = r.read(c);
            out.append(' ');
            if (n < 0) {
                out.append("end");
            } else {
                out.append('"');
                for (int k = 0; k < n; k++) {
                    out.append(show(c[k]));
                }
                out.append('"');
            }
            out.append(r.ready() ? "+" : "");
        }
        System.out.println(out);
    }

    public static void main(String[] args) throws IOException {
        for (int len : new int[] {1, 16}) {
            chars("UTF-8", len, false, "a", "$", "b", "$", "$", "c");
            chars("UTF-8", len, false, "a\u00c3", "$", "\u00a9b", "$");
            chars("UTF-8", len, false, "\u00c3", "$", "\u00a9", "$");
            chars("UTF-8", len, false, "$", "$", "x");
            chars("UTF-16", len, false, "\u00ff\u00fea\0", "$", "b\0");
            chars("UTF-16", len, false, "\0a", "$", "\u00ff\u00feb\0");
        }
        // With more available, one read goes on past an end of input that follows chars.
        chars("UTF-8", 16, true, "a", "$", "b", "$", "$", "c");

        BufferedReader lines = new BufferedReader(
                new InputStreamReader(new Script(false, "a\n", "$", "b", "$", "c\n")));
        for (int i = 0; i < 7; i++) {
            System.out.println(lines.readLine());
        }
    }
}
