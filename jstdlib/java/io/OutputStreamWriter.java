package java.io;

import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.util.Objects;

/**
 * A writer that encodes chars into an output stream. Encoded bytes collect in a buffer and reach
 * the stream when the buffer fills, on {@link #flush}, and on {@link #close}. Writing, flushing and
 * closing lock this writer, as the JVM's lock map shows; {@code lock} is the stream.
 */
public class OutputStreamWriter extends Writer {
    private final OutputStream out;
    private final TextEncoder text;
    private boolean closed;

    public OutputStreamWriter(OutputStream out, String charsetName) throws UnsupportedEncodingException {
        this(out, PrintStream.charsetFor(charsetName));
    }

    public OutputStreamWriter(OutputStream out) {
        this(out, Charset.defaultCharset());
    }

    public OutputStreamWriter(OutputStream out, Charset cs) {
        this(out, Objects.requireNonNull(cs, "charset").newEncoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE));
    }

    public OutputStreamWriter(OutputStream out, CharsetEncoder enc) {
        super(Objects.requireNonNull(out));
        this.out = out;
        this.text = new TextEncoder(Objects.requireNonNull(enc, "charset encoder"));
    }

    /** The charset's historical name, or null once the writer is closed. */
    public String getEncoding() {
        return closed ? null : legacyName(text.charset());
    }

    static String legacyName(Charset charset) {
        return switch (charset.name()) {
            case "UTF-8" -> "UTF8";
            case "US-ASCII" -> "ASCII";
            case "ISO-8859-1" -> "ISO8859_1";
            case "ISO-8859-15" -> "ISO8859_15";
            case "UTF-16BE" -> "UnicodeBigUnmarked";
            case "UTF-16LE" -> "UnicodeLittleUnmarked";
            default -> charset.name();
        };
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream closed");
        }
    }

    @Override
    public void write(int c) throws IOException {
        write(new char[] { (char) c }, 0, 1);
    }

    @Override
    public void write(char[] cbuf, int off, int len) throws IOException {
        // The order of the checks and the exceptions are the JVM's, one way for an array and another
        // for a string (WriterRanges).
        synchronized (this) {
            ensureOpen();
            if (off < 0 || len < 0 || len > cbuf.length - off) {
                throw new IndexOutOfBoundsException();
            }
            text.encode(CharBuffer.wrap(cbuf, off, len), out);
        }
    }

    @Override
    public void write(String str, int off, int len) throws IOException {
        synchronized (this) {
            if (len < 0) {
                throw new IndexOutOfBoundsException();
            }
            if (off < 0 || len > str.length() - off) {
                throw new StringIndexOutOfBoundsException(
                        "Range [" + off + ", " + (off + len) + ") out of bounds for length " + str.length());
            }
            ensureOpen();
            text.encode(CharBuffer.wrap(str, off, off + len), out);
        }
    }

    @Override
    public Writer append(CharSequence csq) throws IOException {
        return super.append(csq);
    }

    @Override
    public Writer append(CharSequence csq, int start, int end) throws IOException {
        return super.append(csq, start, end);
    }

    @Override
    public void flush() throws IOException {
        synchronized (this) {
            ensureOpen();
            text.drain(out);
            out.flush();
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            try (out) {
                text.finish(out);
                out.flush();
            }
        }
    }
}
