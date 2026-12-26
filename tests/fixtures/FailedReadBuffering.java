import java.io.*;

/** What a {@link BufferedReader} gives after its reader's {@code read} or {@code ready} fails. */
public class FailedReadBuffering {
    /**
     * Plays steps: {@code !} is a read or a {@code ready} that fails with an IOException,
     * {@code ^} one with a RuntimeException, {@code $} an end of input, {@code 0} a read of
     * nothing, and anything else is chars.
     */
    static final class Script extends Reader {
        private final String[] steps;
        private int next;

        Script(String... steps) {
            this.steps = steps;
        }

        @Override
        public int read(char[] b, int off, int len) throws IOException {
            if (next == steps.length) {
                return -1;
            }
            String step = steps[next++];
            switch (step) {
                case "!" -> throw new IOException("read " + next);
                case "^" -> throw new IllegalStateException("read " + next);
                case "?" -> throw new AssertionError("a failing ready() was read");
                case "$" -> {
                    return -1;
                }
                case "0" -> {
                    return 0;
                }
                default -> {
                    step.getChars(0, step.length(), b, off);
                    return step.length();
                }
            }
        }

        @Override
        public boolean ready() throws IOException {
            if (next < steps.length && steps[next].equals("?")) {
                next++;
                throw new IOException("ready " + next);
            }
            return next < steps.length;
        }

        @Override
        public void close() {}
    }

    static String show(String s) {
        return s == null ? "null" : "\"" + s.replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }

    static void run(int size, String calls, String... steps) {
        BufferedReader r = new BufferedReader(new Script(steps), size);
        StringBuilder out = new StringBuilder(size + " " + calls + " " + show(String.join(" ", steps)) + ":");
        for (String call : calls.split(" ")) {
            char[] chars = "................".toCharArray();
            out.append(' ').append(call).append('=');
            try {
                switch (call) {
                    case "chars" -> {
                        int n = r.read(chars);
                        out.append(n < 0 ? "end" : show(new String(chars, 0, n)));
                    }
                    case "line" -> out.append(show(r.readLine()));
                    case "read" -> out.append(r.read());
                    case "ready" -> out.append(r.ready());
                    case "skip" -> out.append(r.skip(10));
                    case "mark" -> {
                        r.mark(100);
                        out.append("ok");
                    }
                    case "short" -> {
                        r.mark(2);
                        out.append("ok");
                    }
                    case "reset" -> {
                        r.reset();
                        out.append("ok");
                    }
                    default -> throw new AssertionError(call);
                }
            } catch (IOException | IllegalStateException e) {
                out.append(e.getMessage()).append(' ').append(show(new String(chars)));
            }
        }
        System.out.println(out);
    }

    public static void main(String[] args) {
        for (int size : new int[] {4, 8192}) {
            run(size, "chars chars chars", "ab", "!", "cd");
            run(size, "chars chars chars", "ab", "^", "cd");
            run(size, "chars chars chars", "ab", "?", "cd");
            run(size, "chars chars chars", "a", "b", "!", "cd");
            run(size, "mark chars reset chars chars reset chars", "ab", "!", "cd");
            run(size, "mark chars reset chars chars", "ab", "?", "cd");
            run(size, "short chars reset chars", "abc", "!", "de");
            // After a line that ends with '\r'.
            run(size, "line chars chars chars", "x\r", "\nab", "!", "cd");
            run(size, "line chars chars", "x\r", "\n", "!", "cd");
            run(size, "line chars chars", "x\r", "!", "\ncd");
            run(size, "line read read read read", "x\r", "!", "!", "\ncd");
            run(size, "line read read read", "x\r", "^", "\ncd");
            run(size, "line line line line", "x\r", "!", "\ncd\n");
            run(size, "line line line line", "x\r", "$", "\nab\n");
            run(size, "line chars chars", "x\r", "$", "\nab");
            run(size, "line skip skip chars", "x\r", "!", "\ncd");
            run(size, "line skip chars", "x\r", "$", "\na");
            run(size, "line ready ready chars", "x\r", "!", "\ncd");
            run(size, "line mark read reset chars chars", "x\r", "!", "\ncd");
            run(size, "line read mark chars reset chars", "x\r", "!", "\ncd");
            run(size, "line read read", "x\r", "0", "\ncd");
        }
    }
}
