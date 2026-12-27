package java.io;

import java.nio.charset.Charset;
import java.util.Formatter;
import java.util.Locale;
import java.util.Objects;

/**
 * A writer that prints text and records I/O errors instead of throwing them. A writer over an
 * output stream buffers through a {@link BufferedWriter}; with automatic flushing, println
 * flushes, and so do printf and format.
 *
 * <p>Every method holds {@code lock}, the wrapped writer, for its whole output, so a line and its
 * end are one step to another thread. In print and println an object's {@code toString} runs
 * before the lock, as the JVM's lock map shows. In format it runs under it.
 */
public class PrintWriter extends Writer {
    protected Writer out;
    private final boolean autoFlush;
    private boolean failed;
    /** The stream a constructor was given, if it was a {@code PrintStream}. */
    private PrintStream stream;

    public PrintWriter(Writer out) {
        this(out, false);
    }

    public PrintWriter(Writer out, boolean autoFlush) {
        super(out);
        this.out = out;
        this.autoFlush = autoFlush;
    }

    public PrintWriter(OutputStream out) {
        this(out, false);
    }

    public PrintWriter(OutputStream out, boolean autoFlush) {
        this(out, autoFlush,
                out instanceof PrintStream ps ? ps.charset() : Charset.defaultCharset());
    }

    public PrintWriter(OutputStream out, boolean autoFlush, Charset charset) {
        this(buffered(out, charset), autoFlush);
        stream = out instanceof PrintStream ps ? ps : null;
    }

    public PrintWriter(String fileName) throws FileNotFoundException {
        this(openFile(fileName, Charset.defaultCharset()), false);
    }

    public PrintWriter(String fileName, String csn)
            throws FileNotFoundException, UnsupportedEncodingException {
        this(openFile(fileName, PrintStream.charsetFor(csn)), false);
    }

    public PrintWriter(String fileName, Charset charset) throws IOException {
        this(openFile(fileName, charset), false);
    }

    public PrintWriter(File file) throws FileNotFoundException {
        this(openFile(file, Charset.defaultCharset()), false);
    }

    public PrintWriter(File file, String csn)
            throws FileNotFoundException, UnsupportedEncodingException {
        this(openFile(file, PrintStream.charsetFor(csn)), false);
    }

    public PrintWriter(File file, Charset charset) throws IOException {
        this(openFile(file, charset), false);
    }

    private static Writer buffered(OutputStream stream, Charset charset) {
        return new BufferedWriter(new OutputStreamWriter(stream,
                Objects.requireNonNull(charset, "charset")));
    }

    private static Writer openFile(String name, Charset charset) throws FileNotFoundException {
        Objects.requireNonNull(charset, "charset");
        return buffered(new FileOutputStream(name), charset);
    }

    private static Writer openFile(File file, Charset charset) throws FileNotFoundException {
        Objects.requireNonNull(charset, "charset");
        return buffered(new FileOutputStream(file), charset);
    }

    /*
     * flush, close, println() and the three writes each hold lock for all they do, record an
     * IOException and do not throw it, and let anything else pass. The probe PrintWriterCallsProbe
     * shows that the JVM does not call setError() to record it. Each method takes the lock and
     * catches for itself: a helper that did both for all of them would cost a call on every write.
     */

    /** Whether {@code close} has happened, which makes this call an error. */
    private boolean useAfterClose() {
        if (out == null) {
            failed = true;
            return true;
        }
        return false;
    }

    /** PrintWriterCallsProbe: an interrupted write leaves the thread interrupted and no error. */
    private void writeFailed(IOException e) {
        if (e instanceof InterruptedIOException) {
            Thread.currentThread().interrupt();
        } else {
            failed = true;
        }
    }

    @Override
    public void flush() {
        synchronized (lock) {
            if (useAfterClose()) {
                return;
            }
            try {
                out.flush();
            } catch (IOException e) {
                // PrintWriterCallsProbe: an InterruptedIOException too is an error here.
                failed = true;
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            // Closing again has no effect, so it is not the error that other calls record.
            if (out == null) {
                return;
            }
            try {
                out.close();
                // PrintWriterCallsProbe: a close that threw leaves the writer open.
                out = null;
            } catch (IOException e) {
                failed = true;
            }
        }
    }

    public boolean checkError() {
        if (out != null) {
            flush();
        }
        // PrintWriterErrors: a writer or print stream that can be asked answers alone, without
        // this writer's own flag, and a wrapped PrintWriter is asked before the stream.
        return out instanceof PrintWriter writer ? writer.checkError()
                : stream != null ? stream.checkError()
                : failed;
    }

    protected void setError() {
        failed = true;
    }

    protected void clearError() {
        failed = false;
    }

    @Override
    public void write(int c) {
        synchronized (lock) {
            if (useAfterClose()) {
                return;
            }
            try {
                out.write(c);
            } catch (IOException e) {
                writeFailed(e);
            }
        }
    }

    @Override
    public void write(char[] buf, int off, int len) {
        synchronized (lock) {
            if (useAfterClose()) {
                return;
            }
            try {
                out.write(buf, off, len);
            } catch (IOException e) {
                writeFailed(e);
            }
        }
    }

    @Override
    public void write(char[] buf) {
        write(buf, 0, buf.length);
    }

    @Override
    public void write(String s, int off, int len) {
        synchronized (lock) {
            if (useAfterClose()) {
                return;
            }
            try {
                out.write(s, off, len);
            } catch (IOException e) {
                writeFailed(e);
            }
        }
    }

    @Override
    public void write(String s) {
        write(s, 0, s.length());
    }

    public void print(boolean b) {
        write(String.valueOf(b));
    }

    public void print(char c) {
        write(c);
    }

    public void print(int i) {
        write(String.valueOf(i));
    }

    public void print(long l) {
        write(String.valueOf(l));
    }

    public void print(float f) {
        write(String.valueOf(f));
    }

    public void print(double d) {
        write(String.valueOf(d));
    }

    public void print(char[] s) {
        write(s);
    }

    public void print(String s) {
        write(String.valueOf(s));
    }

    public void print(Object obj) {
        write(String.valueOf(obj));
    }

    public void println() {
        // PrintWriterCallsProbe: the separator goes to out, past this.write, and the flush goes to
        // out, past this.flush. A write that failed is not flushed.
        synchronized (lock) {
            if (useAfterClose()) {
                return;
            }
            try {
                out.write(System.lineSeparator());
                if (autoFlush) {
                    out.flush();
                }
            } catch (IOException e) {
                writeFailed(e);
            }
        }
    }

    public void println(boolean x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(char x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(int x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(long x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(float x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(double x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(char[] x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(String x) {
        synchronized (lock) {
            print(x);
            println();
        }
    }

    public void println(Object x) {
        // toString runs before the lock is read and taken. Then print(String) and println() run
        // under one hold of it, on a closed writer too (probe PrintWriterPrintlnObject).
        String text = String.valueOf(x);
        synchronized (lock) {
            print(text);
            println();
        }
    }

    @Override
    public PrintWriter append(CharSequence csq) {
        write(String.valueOf(csq));
        return this;
    }

    @Override
    public PrintWriter append(CharSequence csq, int start, int end) {
        if (csq == null) {
            csq = "null";
        }
        return append(csq.subSequence(start, end));
    }

    public PrintWriter printf(String format, Object... args) {
        return format(format, args);
    }

    public PrintWriter printf(Locale l, String format, Object... args) {
        return format(l, format, args);
    }

    // format(String, ...) does not call format(Locale, ...), which a subclass may override.
    public PrintWriter format(String format, Object... args) {
        Formatter.__jrtDates();
        return __jrtFormat(format, args);
    }

    public PrintWriter format(Locale l, String format, Object... args) {
        Formatter.__jrtDates();
        return formatTo(l, format, args);
    }

    public PrintWriter __jrtPrintf(String format, Object... args) {
        return __jrtFormat(format, args);
    }

    public PrintWriter __jrtPrintf(Locale l, String format, Object... args) {
        return __jrtFormat(l, format, args);
    }

    public PrintWriter __jrtFormat(String format, Object... args) {
        return formatTo(Locale.getDefault(), format, args);
    }

    public PrintWriter __jrtFormat(Locale l, String format, Object... args) {
        return formatTo(l, format, args);
    }

    // Not named "format", so a trace has as many frames of that name as the JVM's (fixture WrittenNames).
    private PrintWriter formatTo(Locale l, String format, Object[] args) {
        synchronized (lock) {
            if (useAfterClose()) {
                return this;
            }
            new Formatter(this, l).__jrtFormat(l, format, args);
            // FormatTargets: flushes out, not this, and throws NPE if an argument closed this writer.
            if (autoFlush) {
                try {
                    out.flush();
                } catch (IOException e) {
                    writeFailed(e);
                }
            }
        }
        return this;
    }

    @Override
    public PrintWriter append(char c) {
        write(c);
        return this;
    }
}
