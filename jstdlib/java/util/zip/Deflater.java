package java.util.zip;

import brolga.internal.Deflate;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.util.Objects;

/**
 * Compresses data into the zlib or raw deflate format. {@link Deflate} does all the compressing and
 * counts the bytes. This class holds the caller's input and settings and reports the outcome as
 * the JDK does (probes DeflaterCalls and tests/deflate-compare).
 */
public class Deflater implements AutoCloseable {
    public static final int DEFLATED = 8;
    public static final int NO_COMPRESSION = 0;
    public static final int BEST_SPEED = 1;
    public static final int BEST_COMPRESSION = 9;
    public static final int DEFAULT_COMPRESSION = -1;
    public static final int FILTERED = 1;
    public static final int HUFFMAN_ONLY = 2;
    public static final int DEFAULT_STRATEGY = 0;
    public static final int NO_FLUSH = 0;
    public static final int SYNC_FLUSH = 2;
    public static final int FULL_FLUSH = 3;

    private static final ByteBuffer NO_INPUT = ByteBuffer.allocate(0);

    // Keeps one thread's call from running into another's. It is not the Deflater's own monitor:
    // the caller may hold that one, and other threads' calls still run (fixture DeflaterCalls).
    private final Object lock = new Object();

    private Deflate stream;                 // null once ended
    // What is left to compress, from position to limit: the caller's buffer, or its array wrapped.
    private ByteBuffer input = NO_INPUT;
    private int level;
    private int strategy = DEFAULT_STRATEGY;
    private boolean settingsChanged;        // the engine has yet to take over level and strategy
    private boolean finishing;
    private boolean streamFinished;         // a stream over this has begun its finish
    private boolean finished;

    public Deflater(int level, boolean nowrap) {
        if (!validLevel(level)) {
            throw new IllegalArgumentException();
        }
        this.level = level;
        stream = new Deflate(level, strategy, nowrap);
    }

    public Deflater(int level) {
        this(level, false);
    }

    public Deflater() {
        this(DEFAULT_COMPRESSION, false);
    }

    public void setInput(byte[] input, int off, int len) {
        ByteRange.check(input, off, len);
        synchronized (lock) {
            this.input = ByteBuffer.wrap(input, off, len);
        }
    }

    public void setInput(byte[] input) {
        setInput(input, 0, input.length);
    }

    public void setInput(ByteBuffer input) {
        Objects.requireNonNull(input);
        synchronized (lock) {
            this.input = input;
        }
    }

    public void setDictionary(byte[] dictionary, int off, int len) {
        ByteRange.check(dictionary, off, len);
        synchronized (lock) {
            give(dictionary, null, off, len);
        }
    }

    public void setDictionary(byte[] dictionary) {
        setDictionary(dictionary, 0, dictionary.length);
    }

    public void setDictionary(ByteBuffer dictionary) {
        synchronized (lock) {
            int position = dictionary.position();
            int len = dictionary.remaining();
            if (dictionary.hasArray()) {
                give(dictionary.array(), null, dictionary.arrayOffset() + position, len);
            } else {
                give(null, dictionary, position, len);
            }
            // only a dictionary that was taken is consumed
            dictionary.position(position + len);
        }
    }

    private void give(byte[] array, ByteBuffer buffer, int start, int len) {
        Deflate open = open();
        if (open.setDictionary(array, buffer, start, len) != Deflate.Z_OK) {
            throw new IllegalArgumentException();
        }
    }

    // A change of level or strategy is only noted here. The next deflate call hands it to the
    // engine, which may first have to compress what it holds with the old settings.

    public void setStrategy(int strategy) {
        if (strategy < DEFAULT_STRATEGY || strategy > HUFFMAN_ONLY) {
            throw new IllegalArgumentException();
        }
        synchronized (lock) {
            settingsChanged |= this.strategy != strategy;
            this.strategy = strategy;
        }
    }

    public void setLevel(int level) {
        if (!validLevel(level)) {
            throw new IllegalArgumentException("invalid compression level");
        }
        synchronized (lock) {
            settingsChanged |= this.level != level;
            this.level = level;
        }
    }

    private static boolean validLevel(int level) {
        return level == DEFAULT_COMPRESSION || level >= NO_COMPRESSION && level <= BEST_COMPRESSION;
    }

    public boolean needsInput() {
        synchronized (lock) {
            return !input.hasRemaining();
        }
    }

    public void finish() {
        synchronized (lock) {
            finishing = true;
        }
    }

    public boolean finished() {
        synchronized (lock) {
            return finished;
        }
    }

    public int deflate(byte[] output, int off, int len) {
        return deflate(output, off, len, NO_FLUSH);
    }

    public int deflate(byte[] output) {
        return deflate(output, 0, output.length, NO_FLUSH);
    }

    public int deflate(ByteBuffer output) {
        return deflate(output, NO_FLUSH);
    }

    public int deflate(byte[] output, int off, int len, int flush) {
        ByteRange.check(output, off, len);
        checkFlush(flush);
        synchronized (lock) {
            return run(output, null, off, len, flush);
        }
    }

    public int deflate(ByteBuffer output, int flush) {
        if (output.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        checkFlush(flush);
        synchronized (lock) {
            int position = output.position();
            int len = output.remaining();
            int written = output.hasArray()
                    ? run(output.array(), null, output.arrayOffset() + position, len, flush)
                    : run(null, output, position, len, flush);
            output.position(position + written);
            return written;
        }
    }

    private static void checkFlush(int flush) {
        if (flush != NO_FLUSH && flush != SYNC_FLUSH && flush != FULL_FLUSH) {
            throw new IllegalArgumentException();
        }
    }

    /**
     * One call of zlib: of deflateParams when the settings have changed, else of deflate. Only a
     * deflateParams that succeeds takes the change over, and one that compresses nothing more.
     */
    private int run(byte[] array, ByteBuffer buffer, int off, int len, int flush) {
        Deflate open = open();
        ByteBuffer from = input;
        if (from.hasArray()) {
            open.input = from.array();
            open.nextIn = from.arrayOffset() + from.position();
        } else {
            open.input = null;
            open.inputBuffer = from;
            open.nextIn = from.position();
        }
        open.availIn = from.remaining();
        open.output = array;
        open.outputBuffer = buffer;
        open.nextOut = off;
        open.availOut = len;

        boolean settings = settingsChanged;
        int result = settings
                ? open.params(level, strategy)
                : open.deflate(finishing ? Deflate.Z_FINISH : flush);
        int consumed = from.remaining() - open.availIn;
        int written = len - open.availOut;
        open.input = null;
        open.inputBuffer = null;
        open.output = null;
        open.outputBuffer = null;

        if (result == Deflate.Z_STREAM_ERROR) {
            throw new InternalError(open.msg);
        }
        if (settings) {
            settingsChanged = result != Deflate.Z_OK;
        } else if (result == Deflate.Z_STREAM_END) {
            finished = true;
        }
        from.position(from.position() + consumed);
        return written;
    }

    public int getAdler() {
        synchronized (lock) {
            return open().adler;
        }
    }

    public int getTotalIn() {
        return (int) getBytesRead();
    }

    public long getBytesRead() {
        synchronized (lock) {
            return open().totalIn;
        }
    }

    public int getTotalOut() {
        return (int) getBytesWritten();
    }

    public long getBytesWritten() {
        synchronized (lock) {
            return open().totalOut;
        }
    }

    public void reset() {
        synchronized (lock) {
            open().reset();
            input = NO_INPUT;
            finishing = false;
            streamFinished = false;
            finished = false;
        }
    }

    public void end() {
        synchronized (lock) {
            // a second call leaves alone what was set since the first
            if (stream != null) {
                stream = null;
                input = NO_INPUT;
            }
        }
    }

    public void close() {
        end();
    }

    /** A stream over this compressor begins to finish it. A reset undoes that. */
    void streamFinishes() {
        synchronized (lock) {
            streamFinished = true;
        }
    }

    /** Whether a stream may no longer write: it began to finish, or the last block has begun. */
    boolean closedToStreams() {
        synchronized (lock) {
            return streamFinished || stream != null && stream.pastLastBlock();
        }
    }

    /** Whether there is input that no deflate call would ever take. */
    boolean holdsDeadInput() {
        synchronized (lock) {
            return stream != null && !finished && stream.pastLastBlock() && input.hasRemaining();
        }
    }

    private Deflate open() {
        if (stream == null) {
            throw new IllegalStateException("Deflater has been closed");
        }
        return stream;
    }
}
