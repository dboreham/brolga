package brolga.internal.httpserver;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/** The body of one response. It takes bytes once the head is sent, framed as the head says. */
final class ResponseBody extends OutputStream {
    enum Framing { UNSENT, NONE, LENGTH, CHUNKS, CLOSE }

    /** The largest chunk. A client sees the sizes, so they are the JVM's (`HttpServerWire`, `/big`). */
    private static final int CHUNK = 4096;

    private final Exchange exchange;
    private final Connection connection;
    private Framing framing = Framing.UNSENT;
    private long left;
    private byte[] chunk;
    private int held;
    private volatile boolean finished;

    ResponseBody(Exchange exchange, Connection connection) {
        this.exchange = exchange;
        this.connection = connection;
    }

    void begin(Framing framing, long length) throws IOException {
        this.framing = framing;
        left = length;
        if (framing == Framing.CHUNKS) {
            chunk = new byte[CHUNK];
        }
        if (framing == Framing.NONE) {
            finish();
        }
    }

    boolean isFinished() {
        return finished;
    }

    @Override
    public void write(int b) throws IOException {
        // Without a message, as on the JVM (fixture HttpServerTooMany).
        put(new byte[] {(byte) b}, 0, 1, null);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        if (len != 0) {
            put(b, off, len, "too many bytes to write to stream");
        }
    }

    private void put(byte[] b, int off, int len, String tooMany) throws IOException {
        exchange.output.lock();
        try {
            if (framing == Framing.UNSENT) {
                throw new IOException("response headers not sent yet");
            }
            if (finished) {
                throw new IOException("stream closed");
            }
            ensureOpen();
            // A write past the stated length is refused and changes nothing.
            if (framing == Framing.LENGTH && len > left) {
                throw new IOException(tooMany);
            }
            send(b, off, len);
        } finally {
            exchange.output.unlock();
        }
    }

    private void send(byte[] b, int off, int len) throws IOException {
        try {
            if (framing == Framing.LENGTH) {
                left -= len;
                connection.send(b, off, len);
            } else if (framing == Framing.CHUNKS) {
                while (len > 0) {
                    int count = Math.min(len, CHUNK - held);
                    System.arraycopy(b, off, chunk, held, count);
                    held += count;
                    off += count;
                    len -= count;
                    if (held == CHUNK) {
                        sendChunk();
                    }
                }
            } else {
                connection.send(b, off, len);
            }
        } catch (IOException failed) {
            giveUp();
            throw failed;
        }
    }

    /** After a failure part of the response may be lost, so nothing may follow it. */
    private void giveUp() {
        if (framing != Framing.UNSENT && !finished) {
            exchange.abort();
        }
    }

    /** Fails once the exchange is given up, also where the bytes would only be buffered. */
    private void ensureOpen() throws IOException {
        exchange.checkTime();
        if (exchange.isAborted()) {
            throw new IOException("stream is closed");
        }
    }

    private void sendChunk() throws IOException {
        if (held == 0) {
            return;
        }
        connection.send(Integer.toHexString(held) + "\r\n");
        connection.send(chunk, 0, held);
        connection.send("\r\n");
        held = 0;
    }

    @Override
    public void flush() throws IOException {
        exchange.output.lock();
        try {
            if (!finished && framing != Framing.UNSENT) {
                ensureOpen();
                if (framing == Framing.CHUNKS) {
                    sendChunk();
                }
                connection.flush();
            }
        } catch (IOException failed) {
            giveUp();
            throw failed;
        } finally {
            exchange.output.unlock();
        }
    }

    @Override
    public void close() throws IOException {
        exchange.output.lock();
        try {
            if (finished) {
                return;
            }
            if (framing == Framing.UNSENT) {
                throw new IOException("response headers not sent yet");
            }
            ensureOpen();
            if (framing == Framing.LENGTH && left > 0) {
                exchange.abort();
                throw new IOException("insufficient bytes written to stream");
            }
            finish();
        } finally {
            exchange.output.unlock();
        }
    }

    private void finish() throws IOException {
        finished = true;
        try {
            if (framing == Framing.CHUNKS) {
                sendChunk();
                connection.send("0\r\n\r\n");
            }
            connection.flush();
        } catch (IOException failed) {
            exchange.abort();
            throw failed;
        }
        exchange.completed();
    }
}
