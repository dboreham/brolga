package java.util.zip;

import brolga.internal.Inflate;

/**
 * Decompresses data in the zlib or raw deflate format. {@link Inflate} does all the decoding. This
 * class holds the caller's input, counts bytes and reports the outcome as the JDK does.
 */
public class Inflater implements AutoCloseable {
    private static final byte[] NO_INPUT = new byte[0];

    // Calls exclude each other without holding the Inflater's own monitor, which is the caller's.
    private final Object lock = new Object();

    private Inflate stream;                 // null once ended
    private byte[] input = NO_INPUT;        // the caller's array, read in place
    private int inputStart;
    private int remaining;
    private boolean finished;
    private boolean needDictionary;
    private boolean outputFilled;           // the last call used all the room it was given
    private long bytesRead;
    private long bytesWritten;

    public Inflater(boolean nowrap) {
        stream = new Inflate(nowrap);
    }

    public Inflater() {
        this(false);
    }

    public void setInput(byte[] input, int off, int len) {
        ByteRange.check(input, off, len);
        synchronized (lock) {
            this.input = input;
            inputStart = off;
            remaining = len;
        }
    }

    public void setInput(byte[] input) {
        setInput(input, 0, input.length);
    }

    public void setDictionary(byte[] dictionary, int off, int len) {
        ByteRange.check(dictionary, off, len);
        synchronized (lock) {
            Inflate open = open();
            int result = open.setDictionary(dictionary, off, len);
            if (result != Inflate.Z_OK) {
                throw new IllegalArgumentException(open.msg);
            }
            needDictionary = false;
        }
    }

    public void setDictionary(byte[] dictionary) {
        setDictionary(dictionary, 0, dictionary.length);
    }

    public int getRemaining() {
        synchronized (lock) {
            return remaining;
        }
    }

    public boolean needsInput() {
        synchronized (lock) {
            return remaining <= 0;
        }
    }

    public boolean needsDictionary() {
        synchronized (lock) {
            return needDictionary;
        }
    }

    public boolean finished() {
        synchronized (lock) {
            return finished;
        }
    }

    public int inflate(byte[] output, int off, int len) throws DataFormatException {
        ByteRange.check(output, off, len);
        synchronized (lock) {
            Inflate open = open();
            open.input = input;
            open.nextIn = inputStart;
            open.availIn = remaining;
            open.output = output;
            open.nextOut = off;
            open.availOut = len;
            int result = open.inflate();
            open.input = null;
            open.output = null;

            // Bytes are counted, and output is in place, even when the data then proves damaged.
            int written = len - open.availOut;
            bytesRead += remaining - open.availIn;
            bytesWritten += written;
            inputStart = open.nextIn;
            remaining = open.availIn;

            switch (result) {
                case Inflate.Z_STREAM_END:
                    finished = true;
                    outputFilled = false;
                    return written;
                case Inflate.Z_NEED_DICT:
                    needDictionary = true;
                    outputFilled = written == len;
                    return written;
                case Inflate.Z_OK:
                case Inflate.Z_BUF_ERROR:
                    outputFilled = written == len;
                    return written;
                case Inflate.Z_DATA_ERROR:
                    throw new DataFormatException(open.msg);
                default:
                    throw new IllegalStateException("inflate returned " + result);
            }
        }
    }

    /**
     * Whether more output may be waiting that needs no further input: zlib.h asks for another call
     * after one that left no room. A call that reaches the end of the stream clears this. A call
     * that throws leaves it, and so does {@link #reset} (probe InflaterStreamState).
     */
    boolean mayHaveOutput() {
        synchronized (lock) {
            return outputFilled;
        }
    }

    public int inflate(byte[] output) throws DataFormatException {
        return inflate(output, 0, output.length);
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
            open();
            return bytesRead;
        }
    }

    public int getTotalOut() {
        return (int) getBytesWritten();
    }

    public long getBytesWritten() {
        synchronized (lock) {
            open();
            return bytesWritten;
        }
    }

    public void reset() {
        synchronized (lock) {
            open().reset();
            input = NO_INPUT;
            inputStart = 0;
            remaining = 0;
            finished = false;
            needDictionary = false;
            bytesRead = 0;
            bytesWritten = 0;
        }
    }

    public void end() {
        synchronized (lock) {
            // a second call leaves alone what was set since the first
            if (stream != null) {
                stream = null;
                input = NO_INPUT;
                remaining = 0;
            }
        }
    }

    public void close() {
        end();
    }

    private Inflate open() {
        if (stream == null) {
            throw new IllegalStateException("Inflater has been closed");
        }
        return stream;
    }
}
