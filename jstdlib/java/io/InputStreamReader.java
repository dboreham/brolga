package java.io;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.Objects;

/**
 * A reader that decodes bytes from an input stream. It reads up to 8192 bytes at a time. Once a
 * read has some chars to return, it reads more input only when the stream reports bytes available.
 * Reading and closing lock this reader, as the JVM's lock map shows; {@code lock} is the stream,
 * which {@link Reader#skip} holds.
 */
public class InputStreamReader extends Reader {
    private static final int BUFFER_SIZE = 8192;

    private final InputStream in;
    private final CharsetDecoder decoder;
    private final ByteBuffer bytes = ByteBuffer.allocate(BUFFER_SIZE).flip();
    private final CharBuffer chars = CharBuffer.allocate(BUFFER_SIZE).flip();
    private boolean endOfInput;
    private boolean closed;

    public InputStreamReader(InputStream in) {
        this(in, Charset.defaultCharset());
    }

    public InputStreamReader(InputStream in, String charsetName) throws UnsupportedEncodingException {
        this(in, PrintStream.charsetFor(charsetName));
    }

    public InputStreamReader(InputStream in, Charset cs) {
        this(in, Objects.requireNonNull(cs, "charset").newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE));
    }

    public InputStreamReader(InputStream in, CharsetDecoder dec) {
        super(Objects.requireNonNull(in));
        this.in = in;
        this.decoder = Objects.requireNonNull(dec, "charset decoder");
    }

    /** The charset's historical name, or null once the reader is closed. */
    public String getEncoding() {
        return closed ? null : OutputStreamWriter.legacyName(decoder.charset());
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream closed");
        }
    }

    @Override
    public int read() throws IOException {
        char[] one = new char[1];
        return read(one, 0, 1) < 0 ? -1 : one[0];
    }

    @Override
    public int read(CharBuffer target) throws IOException {
        return super.read(target);
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        synchronized (this) {
            Objects.checkFromIndexSize(off, len, cbuf.length);
            ensureOpen();
            if (len == 0) {
                return 0;
            }
            int n = 0;
            boolean ended = false;
            while (true) {
                if (chars.hasRemaining()) {
                    int k = Math.min(len - n, chars.remaining());
                    chars.get(cbuf, off + n, k);
                    n += k;
                    if (n == len) {
                        return n;
                    }
                }
                if (ended) {
                    return n == 0 ? -1 : n;
                }
                ended = decode();
                if (ended || chars.hasRemaining()) {
                    continue;
                }
                if (n > 0 && in.available() <= 0) {
                    return n;
                }
                bytes.compact();
                try {
                    int k = in.read(bytes.array(), bytes.position(), bytes.remaining());
                    if (k < 0) {
                        endOfInput = true;
                    } else {
                        bytes.position(bytes.position() + k);
                    }
                } finally {
                    // A failed read keeps the bytes of an unfinished char (FailedReadDecoding).
                    bytes.flip();
                }
            }
        }
    }

    /**
     * Decodes what the byte buffer holds into the empty char buffer, and returns whether that
     * finished the input. The next read then asks the stream again, with a reset decoder, as on
     * the JVM (ReadAfterEnd).
     */
    private boolean decode() throws IOException {
        chars.clear();
        CoderResult result = decoder.decode(bytes, chars, endOfInput);
        if (result.isError()) {
            chars.flip();
            result.throwException();
        }
        boolean ended = endOfInput && result.isUnderflow() && decoder.flush(chars).isUnderflow();
        if (ended) {
            decoder.reset();
            endOfInput = false;
        }
        chars.flip();
        return ended;
    }

    @Override
    public boolean ready() throws IOException {
        synchronized (this) {
            ensureOpen();
            return chars.hasRemaining() || bytes.hasRemaining() || in.available() > 0;
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            in.close();
        }
    }
}
