package java.io;

import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Formatter;
import java.util.Locale;
import java.util.Objects;

/**
 * A byte stream that prints text. Each print call encodes its text and writes the bytes with
 * {@link #write(byte[], int, int)} before it returns. With automatic flushing, that write flushes,
 * and so does any print whose text contains a newline.
 *
 * <p>Every method but {@link #charset} locks this stream for its whole output, so a line and its
 * end are one step to another thread. In print and println an object's {@code toString} runs
 * before the lock, as the JVM's lock map shows. In format it runs under it.
 */
public class PrintStream extends FilterOutputStream implements Appendable, Closeable {
    private final boolean autoFlush;
    private final Charset charset;
    private final TextEncoder text;
    private boolean failed;
    private boolean inClose;
    /** Whether {@link #close} has ended the encoder and has not yet reached the stream below. */
    private boolean encoderEnded;

    public PrintStream(OutputStream out) {
        this(out, false);
    }

    public PrintStream(OutputStream out, boolean autoFlush) {
        this(out, autoFlush, out instanceof PrintStream ps ? ps.charset() : Charset.defaultCharset());
    }

    public PrintStream(OutputStream out, boolean autoFlush, String encoding)
            throws UnsupportedEncodingException {
        // The stream is checked before the name is looked up (FlaggedFacts "null out, unknown").
        this(Objects.requireNonNull(out, "Null output stream"), autoFlush, charsetFor(encoding));
    }

    public PrintStream(OutputStream out, boolean autoFlush, Charset charset) {
        super(Objects.requireNonNull(out, "Null output stream"));
        this.autoFlush = autoFlush;
        this.charset = Objects.requireNonNull(charset, "charset");
        this.text = new TextEncoder(charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE));
    }

    public PrintStream(String fileName) throws FileNotFoundException {
        this(new FileOutputStream(fileName), false);
    }

    public PrintStream(String fileName, String csn)
            throws FileNotFoundException, UnsupportedEncodingException {
        Charset charset = charsetFor(csn);
        this(new FileOutputStream(fileName), false, charset);
    }

    public PrintStream(String fileName, Charset charset) throws IOException {
        Objects.requireNonNull(charset, "charset");
        this(new FileOutputStream(fileName), false, charset);
    }

    public PrintStream(File file) throws FileNotFoundException {
        this(new FileOutputStream(file), false);
    }

    public PrintStream(File file, String csn)
            throws FileNotFoundException, UnsupportedEncodingException {
        Charset charset = charsetFor(csn);
        this(new FileOutputStream(file), false, charset);
    }

    public PrintStream(File file, Charset charset) throws IOException {
        Objects.requireNonNull(charset, "charset");
        this(new FileOutputStream(file), false, charset);
    }

    static Charset charsetFor(String name) throws UnsupportedEncodingException {
        Objects.requireNonNull(name, "charsetName");
        try {
            return Charset.forName(name);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new UnsupportedEncodingException(name);
        }
    }

    /** Whether there is still a stream to use. Asking when there is none is an error of this stream. */
    private boolean writable() {
        if (out == null) {
            failed = true;
            return false;
        }
        return true;
    }

    @Override
    public void flush() {
        synchronized (this) {
            if (writable()) {
                try {
                    out.flush();
                } catch (IOException e) {
                    failed = true;
                }
            }
        }
    }

    /**
     * Writes what the encoder still holds, calls {@link #flush} and closes the stream below. A
     * call during this one, or after one that threw, does nothing. As on the JVM, printing any
     * text before the stream below is asked to close throws {@code IllegalStateException}.
     */
    @Override
    public void close() {
        synchronized (this) {
            if (inClose) {
                return;
            }
            inClose = true;
            encoderEnded = true;
            try {
                try {
                    text.finish(this);
                } catch (IOException e) {
                    failed = true;
                }
                flush();
                // As on the JVM, an override of close is called again before the target closes.
                close();
            } finally {
                encoderEnded = false;
            }
            try {
                out.close();
            } catch (IOException e) {
                failed = true;
            }
            out = null;
        }
    }

    public boolean checkError() {
        if (out != null) {
            flush();
        }
        return failed;
    }

    protected void setError() {
        failed = true;
    }

    protected void clearError() {
        failed = false;
    }

    @Override
    public void write(int b) {
        synchronized (this) {
            if (!writable()) {
                return;
            }
            try {
                out.write(b);
                if (b == '\n' && autoFlush) {
                    out.flush();
                }
            } catch (IOException e) {
                failed = true;
            }
        }
    }

    @Override
    public void write(byte[] buf, int off, int len) {
        synchronized (this) {
            if (!writable()) {
                return;
            }
            try {
                out.write(buf, off, len);
                if (autoFlush) {
                    out.flush();
                }
            } catch (IOException e) {
                failed = true;
            }
        }
    }

    @Override
    public void write(byte[] buf) throws IOException {
        write(buf, 0, buf.length);
    }

    public void writeBytes(byte[] buf) {
        write(buf, 0, buf.length);
    }

    private void writeText(CharBuffer chars, boolean endLine) {
        synchronized (this) {
            // Once close has begun the encoder takes no more text, even if close threw.
            if (inClose) {
                if (!encoderEnded) {
                    failed = true;
                } else if (endLine || chars.hasRemaining()) {
                    throw new IllegalStateException("Current state = FLUSHED, new state = CODING");
                }
                return;
            }
            try {
                boolean flush = autoFlush && (endLine || indexOfNewLine(chars));
                text.encode(chars, this);
                if (endLine) {
                    text.encode(CharBuffer.wrap("\n"), this);
                }
                text.drain(this);
                if (flush) {
                    out.flush();
                }
            } catch (IOException e) {
                failed = true;
            }
        }
    }

    private static boolean indexOfNewLine(CharBuffer chars) {
        for (int i = chars.position(); i < chars.limit(); ++i) {
            if (chars.get(i) == '\n') {
                return true;
            }
        }
        return false;
    }

    private void writeText(String s) {
        writeText(CharBuffer.wrap(s), false);
    }

    private void endLine() {
        writeText(CharBuffer.wrap("\n"), false);
    }

    /** Whether println may print its value and the newline in one write, as no subclass can tell. */
    private boolean exact() {
        return getClass() == PrintStream.class;
    }

    public void print(boolean b) {
        writeText(String.valueOf(b));
    }

    public void print(char c) {
        writeText(String.valueOf(c));
    }

    public void print(int i) {
        writeText(String.valueOf(i));
    }

    public void print(long l) {
        writeText(String.valueOf(l));
    }

    public void print(float f) {
        writeText(String.valueOf(f));
    }

    public void print(double d) {
        writeText(String.valueOf(d));
    }

    public void print(char[] s) {
        writeText(CharBuffer.wrap(s), false);
    }

    public void print(String s) {
        writeText(String.valueOf(s));
    }

    public void print(Object obj) {
        writeText(String.valueOf(obj));
    }

    public void println() {
        endLine();
    }

    public void println(boolean x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(char x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(int x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(long x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(float x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(double x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(char[] x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(x), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(String x) {
        synchronized (this) {
            if (exact()) {
                writeText(CharBuffer.wrap(String.valueOf(x)), true);
            } else {
                print(x);
                endLine();
            }
        }
    }

    public void println(Object x) {
        String s = String.valueOf(x);
        synchronized (this) {
            if (exact()) {
                // A toString() that returns null prints as "null", as print(String) does.
                writeText(CharBuffer.wrap(String.valueOf(s)), true);
            } else {
                print(s);
                endLine();
            }
        }
    }

    @Override
    public PrintStream append(CharSequence csq) {
        print(String.valueOf(csq));
        return this;
    }

    @Override
    public PrintStream append(CharSequence csq, int start, int end) {
        if (csq == null) {
            csq = "null";
        }
        return append(csq.subSequence(start, end));
    }

    @Override
    public PrintStream append(char c) {
        print(c);
        return this;
    }

    public PrintStream printf(String format, Object... args) {
        return format(format, args);
    }

    public PrintStream printf(Locale l, String format, Object... args) {
        return format(l, format, args);
    }

    // format(String, ...) does not call format(Locale, ...), which a subclass may override.
    public PrintStream format(String format, Object... args) {
        Formatter.__jrtDates();
        return __jrtFormat(format, args);
    }

    public PrintStream format(Locale l, String format, Object... args) {
        Formatter.__jrtDates();
        return formatTo(l, format, args);
    }

    public PrintStream __jrtPrintf(String format, Object... args) {
        return __jrtFormat(format, args);
    }

    public PrintStream __jrtPrintf(Locale l, String format, Object... args) {
        return __jrtFormat(l, format, args);
    }

    public PrintStream __jrtFormat(String format, Object... args) {
        return formatTo(Locale.getDefault(Locale.Category.FORMAT), format, args);
    }

    public PrintStream __jrtFormat(Locale l, String format, Object... args) {
        return formatTo(l, format, args);
    }

    // Not named "format", so a trace has as many frames of that name as the JVM's (fixture WrittenNames).
    private PrintStream formatTo(Locale l, String format, Object[] args) {
        synchronized (this) {
            // FormatTargets: a closed stream only notes the error. Each write does the flushing.
            if (writable()) {
                new Formatter(this, l).__jrtFormat(l, format, args);
            }
        }
        return this;
    }

    public Charset charset() {
        return charset;
    }
}
