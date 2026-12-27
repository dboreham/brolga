package java.io;

import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Objects;
import brolga.internal.NativeFiles;

/**
 * The terminal the program runs on. {@link System#console} returns it only when standard input
 * and output are both terminals, as the JVM does.
 *
 * <p>A read holds the writer's lock and then the reader's until its line ends, so another
 * thread's prompt, output or read waits for it, as on the JVM. {@link #reader} alone holds only
 * its own lock.
 */
public final class Console implements Flushable {
    private static Console instance;

    private final Charset charset;
    private final PrintWriter writer;
    private final BufferedReader reader;

    private Console() {
        charset = NativeFiles.pathCharset();
        writer = new PrintWriter(new OutputStreamWriter(new Output(), charset)) {
            /** As the console's docs say, this leaves the output open. It does not flush. */
            @Override
            public void close() {}
        };
        reader = new LineKeeper(new InputStreamReader(new Input(), charset));
    }

    /** What {@code System.console()} returns. */
    public static Console __jrtSystemConsole() {
        if (instance == null && isTerminal0() != 0) {
            instance = new Console();
        }
        return instance;
    }

    private static native int isTerminal0();

    private static native int echoOff();

    private static native void echoRestore();

    public PrintWriter writer() {
        return writer;
    }

    public Reader reader() {
        return reader;
    }

    public Console format(String format, Object... args) {
        synchronized (writer.lock) {
            writer.format(format, args);
            writer.flush();
        }
        return this;
    }

    public Console format(Locale locale, String format, Object... args) {
        synchronized (writer.lock) {
            writer.format(locale, format, args);
            writer.flush();
        }
        return this;
    }

    public Console printf(String format, Object... args) {
        return format(format, args);
    }

    public Console printf(Locale locale, String format, Object... args) {
        return format(locale, format, args);
    }

    public Console __jrtFormat(String format, Object... args) {
        synchronized (writer.lock) {
            writer.__jrtFormat(format, args);
            writer.flush();
        }
        return this;
    }

    public Console __jrtFormat(Locale locale, String format, Object... args) {
        synchronized (writer.lock) {
            writer.__jrtFormat(locale, format, args);
            writer.flush();
        }
        return this;
    }

    public Console __jrtPrintf(String format, Object... args) {
        return __jrtFormat(format, args);
    }

    public Console __jrtPrintf(Locale locale, String format, Object... args) {
        return __jrtFormat(locale, format, args);
    }

    public String __jrtReadLine(String format, Object... args) {
        synchronized (writer.lock) {
            __jrtFormat(format, args);
            return readLine();
        }
    }

    public String __jrtReadLine(Locale locale, String format, Object... args) {
        synchronized (writer.lock) {
            __jrtFormat(locale, format, args);
            return readLine();
        }
    }

    public char[] __jrtReadPassword(String format, Object... args) {
        return readHidden(String.__jrtFormat(format, args));
    }

    public char[] __jrtReadPassword(Locale locale, String format, Object... args) {
        return readHidden(String.__jrtFormat(locale, format, args));
    }

    /** The next line without its terminator, or null at the end of input. */
    public String readLine() {
        synchronized (writer.lock) {
            writer.flush();
            try {
                return reader.readLine();
            } catch (IOException e) {
                throw new IOError(e);
            }
        }
    }

    public String readLine(String format, Object... args) {
        synchronized (writer.lock) {
            format(format, args);
            return readLine();
        }
    }

    public String readLine(Locale locale, String format, Object... args) {
        synchronized (writer.lock) {
            format(locale, format, args);
            return readLine();
        }
    }

    /** As {@link #readLine()}, with what is typed not shown. */
    public char[] readPassword() {
        return readHidden("");
    }

    public char[] readPassword(String format, Object... args) {
        return readHidden(String.format(format, args));
    }

    public char[] readPassword(Locale locale, String format, Object... args) {
        return readHidden(String.format(locale, format, args));
    }

    /** Turns echo off before the prompt appears, so that nothing typed in answer to it shows. */
    private char[] readHidden(String prompt) {
        String line;
        synchronized (writer.lock) {
            // A read through reader() ends first, so that what it waits for is still shown.
            synchronized (reader.lock) {
                int rc = echoOff();
                if (rc < 0) {
                    throw new IOError(new IOException(NativeFiles.message(-rc)));
                }
                try {
                    writer.print(prompt);
                    line = readLine();
                } finally {
                    echoRestore();
                }
            }
            // The newline typed to end the password was not shown either.
            writer.println();
            writer.flush();
        }
        return line == null ? null : line.toCharArray();
    }

    @Override
    public void flush() {
        writer.flush();
    }

    public Charset charset() {
        return charset;
    }

    public boolean isTerminal() {
        return true;
    }

    /**
     * The console's reader. A read stops at a line end, and takes a '\n' after '\r' only if it has
     * arrived with it. Closing does nothing and there is no mark, as on the JVM.
     *
     * <p>A failed read loses no chars. {@link #readLine} returns what it has of the line if that
     * call brought a new char, and otherwise throws and keeps those chars. A bulk read returns the
     * chars it has. The JVM drops them in some of these cases (ConsoleFailedReads).
     */
    private static final class LineKeeper extends BufferedReader {
        LineKeeper(Reader in) {
            super(in);
        }

        /** Takes what is buffered up to a line end, and reads the input at most once. */
        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            synchronized (lock) {
                Objects.checkFromIndexSize(off, len, cbuf.length);
                int n = 0;
                boolean readInput = false;
                while (n < len) {
                    if (buffered() == 0) {
                        if (readInput) {
                            break;
                        }
                        readInput = true;
                    }
                    int c;
                    try {
                        c = read();
                    } catch (IOException e) {
                        if (n > 0) {
                            break;
                        }
                        throw e;
                    }
                    if (c < 0) {
                        break;
                    }
                    cbuf[off + n++] = (char) c;
                    if (c == '\r' && n < len && takeBuffered('\n')) {
                        cbuf[off + n++] = '\n';
                    }
                    if (c == '\r' || c == '\n') {
                        break;
                    }
                }
                return n == 0 && len > 0 ? -1 : n;
            }
        }

        /** The console's docs say that closing its reader leaves the input open. */
        @Override
        public void close() {}

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public void mark(int readAheadLimit) throws IOException {
            throw new IOException("mark() not supported");
        }

        @Override
        public void reset() throws IOException {
            throw new IOException("reset() not supported");
        }

        @Override
        public String readLine() throws IOException {
            synchronized (lock) {
                int held = buffered();
                StringBuilder line = new StringBuilder();
                while (true) {
                    int c;
                    try {
                        c = read();
                    } catch (IOException e) {
                        if (line.length() > held) {
                            return line.toString();
                        }
                        putBack(line);
                        throw e;
                    }
                    if (c < 0) {
                        return line.isEmpty() ? null : line.toString();
                    }
                    if (c == '\n' || c == '\r') {
                        if (c == '\r') {
                            takeBuffered('\n');
                        }
                        return line.toString();
                    }
                    line.append((char) c);
                }
            }
        }
    }

    private static final class Input extends InputStream {
        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            int n = NativeFiles.read(0, b, off, len);
            if (n < 0) {
                throw new IOException(NativeFiles.message(-n));
            }
            return n == 0 ? -1 : n;
        }
    }

    private static final class Output extends OutputStream {
        @Override
        public void write(int b) throws IOException {
            write(new byte[] { (byte) b }, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int rc = NativeFiles.write(1, b, off, len);
            if (rc < 0) {
                throw new IOException(NativeFiles.message(-rc));
            }
        }
    }
}
