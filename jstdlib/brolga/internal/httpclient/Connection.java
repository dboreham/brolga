package brolga.internal.httpclient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import brolga.internal.ReadWait;
import brolga.internal.SocksCheck;
import brolga.internal.http.ByteSource;

/**
 * One connection. It is owned by the pool or by one exchange, which alone writes to it. A virtual
 * thread of its own watches the socket while it is pooled and until the first byte of an answer,
 * and ends there; from then to {@link #release}, which starts the next, the exchange reads.
 *
 * <p>The invariant: while the connection is {@code PARKED}, a byte leaves the socket only under
 * {@code lock}, and whose it is, is decided in the same hold. So whoever holds the lock finds
 * every byte that has arrived either still in the socket or accounted for in {@code state}.
 */
final class Connection implements Runnable, ByteSource {
    /** The pool's: its thread reads, and what arrives for nobody ends the connection. */
    private static final int PARKED = 0;
    /** An answer has begun to arrive: the exchange reads. */
    private static final int ANSWERING = 1;
    /** The peer ended the stream or a read failed before an answer. */
    private static final int ENDED = 2;

    final Pool pool;
    final String key;
    final String label;
    private final Socket socket = new Channel();
    private InputStream input;
    private OutputStream output;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final byte[] buffer = new byte[16384];
    private int from;
    private int to;
    private int state = PARKED;
    /** While a rest is read away: when it has to be done, and how many bytes it may still take. */
    private long deadline;
    private long allowed = -1;
    /** Whether an exchange has it. */
    private boolean taken = true;
    /** Whether that exchange's request is going out, before which nothing can answer it. */
    private boolean asked = true;
    private boolean closed;
    private IOException failure;
    /** How long it may stay idle in its pool; its owner may set another before release. */
    int idleMillis;
    /** The selector was asked for the request, and is not asked again for its socket. */
    private static final class Channel extends Socket implements SocksCheck.Direct {}

    Connection(Pool pool, String key, String label) {
        this.pool = pool;
        this.key = key;
        this.label = label;
        idleMillis = pool.idleMillis;
    }

    /** Makes the socket, which takes a file descriptor. It can fail where no connect has been tried. */
    void create() throws IOException {
        socket.setTcpNoDelay(true);
    }

    /**
     * Connects, after {@link #create}, and starts the reading thread. {@code timeout} is in
     * milliseconds, 0 for none.
     */
    void open(InetAddress address, int port, int timeout) throws IOException {
        socket.connect(new InetSocketAddress(address, port), timeout);
        input = socket.getInputStream();
        output = socket.getOutputStream();
        Thread.ofVirtual().start(this);
    }

    @Override
    public void run() {
        try {
            park();
        } catch (IOException failed) {
            lock.lock();
            try {
                state = ENDED;
                failure = failed;
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            close();
        }
    }

    /** Watches until an answer begins or the connection is over. */
    private void park() throws IOException {
        while (true) {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                socket.setSoTimeout(taken ? 0 : idleMillis);
            } finally {
                lock.unlock();
            }
            boolean idle = false;
            try {
                // Takes nothing, so it needs no lock.
                ((ReadWait) input).awaitReadable();
            } catch (SocketTimeoutException expired) {
                idle = true;
            }
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                if (idle) {
                    // Claimed while the time ran out: the next wait has no limit.
                    if (taken) {
                        continue;
                    }
                    state = ENDED;
                } else if (!decide()) {
                    continue;
                }
                changed.signalAll();
            } finally {
                lock.unlock();
            }
            if (state == ENDED) {
                close();
            }
            return;
        }
    }

    /**
     * Takes what has arrived and says whose it is. False when there was nothing after all.
     */
    private boolean decide() throws IOException {
        if (!lock.isHeldByCurrentThread() || state != PARKED) {
            throw new AssertionError("bytes leave a parked connection only under its lock");
        }
        // Readiness that proves empty must not hold the lock in a read.
        socket.setSoTimeout(1);
        int count;
        try {
            count = input.read(buffer, 0, buffer.length);
        } catch (SocketTimeoutException nothing) {
            return false;
        }
        if (!taken || !asked || count < 0) {
            state = ENDED;
        } else {
            from = 0;
            to = count;
            state = ANSWERING;
        }
        return true;
    }

    /** Takes a pooled connection; false if it has ended meanwhile. */
    boolean claim() {
        lock.lock();
        try {
            if (closed || state != PARKED) {
                return false;
            }
            taken = true;
            asked = false;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Marks the request as about to go out. False, with the connection ended, if a connection from
     * the pool has had bytes or its end before that: they answer nothing (fixture
     * {@code HttpClientStray}).
     */
    boolean ask() {
        lock.lock();
        try {
            boolean early = false;
            if (!asked) {
                try {
                    // Under the lock, by the class's invariant.
                    early = input.available() > 0;
                } catch (IOException failed) {
                    early = true;
                }
            }
            if (!early && !closed && state == PARKED) {
                asked = true;
                return true;
            }
        } finally {
            lock.unlock();
        }
        close();
        return false;
    }

    /** Waits for the first bytes of an answer; false if the stream ends instead. */
    boolean awaitAnswer() throws IOException {
        return awaitAnswer(0);
    }

    /** As above, waiting at most {@code millis} for the first byte and each read after it. */
    boolean awaitAnswer(int millis) throws IOException {
        boolean interrupted = false;
        lock.lock();
        try {
            long left = millis * 1_000_000L;
            while (state == PARKED && !closed) {
                if (millis == 0) {
                    changed.awaitUninterruptibly();
                } else if (left <= 0) {
                    throw new SocketTimeoutException("Read timed out");
                } else {
                    long from = System.nanoTime();
                    try {
                        changed.awaitNanos(left);
                    } catch (InterruptedException kept) {
                        interrupted = true;
                    }
                    left -= System.nanoTime() - from;
                }
            }
            if (state == ANSWERING) {
                // The idle time limit is the pool's and not the answer's.
                socket.setSoTimeout(millis);
                return true;
            }
            if (failure != null) {
                throw failure;
            }
            return false;
        } finally {
            lock.unlock();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** The time limit of each read of an answer that has begun, in milliseconds, 0 for none. */
    void readLimit(int millis) throws IOException {
        socket.setSoTimeout(millis);
    }

    /** How many bytes of an answer that has begun can be read without waiting. */
    int available() throws IOException {
        return to - from + input.available();
    }

    /**
     * Gives the connection back, after a whole answer was read and a whole request written. Bytes
     * past the answer are never the next one's: they end the connection.
     */
    void release() {
        allowed = -1;
        boolean extra;
        try {
            extra = from < to || input.available() > 0;
        } catch (IOException failed) {
            extra = true;
        }
        Connection dropped = this;
        lock.lock();
        try {
            if (!extra && !closed) {
                from = to = 0;
                state = PARKED;
                taken = false;
                changed.signalAll();
                // Under this lock, so that its thread cannot end it before the pool has it.
                dropped = pool.put(this);
            }
        } finally {
            lock.unlock();
        }
        if (dropped != null) {
            dropped.close();
        }
        if (dropped != this) {
            Thread.ofVirtual().start(this);
        }
    }

    /**
     * Bounds all reading until {@link #release}: it has {@code millis} in total and at most
     * {@code bytes}, whatever they frame, and an {@code IOException} ends it.
     */
    void bound(int millis, long bytes) {
        deadline = System.nanoTime() + millis * 1_000_000L;
        allowed = bytes;
    }

    private boolean fill() throws IOException {
        if (allowed >= 0) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left <= 0 || allowed == 0) {
                throw new IOException("The rest of the body is too long to read away");
            }
            socket.setSoTimeout((int) left);
        }
        if (from < to) {
            return true;
        }
        int count = input.read(buffer, 0, buffer.length);
        if (count < 0) {
            return false;
        }
        from = 0;
        to = count;
        return true;
    }

    @Override
    public int read() throws IOException {
        if (!fill()) {
            return -1;
        }
        if (allowed > 0) {
            allowed--;
        }
        return buffer[from++] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (!fill()) {
            return -1;
        }
        int count = Math.min(len, to - from);
        if (allowed >= 0) {
            count = (int) Math.min(count, allowed);
            allowed -= count;
        }
        System.arraycopy(buffer, from, b, off, count);
        from += count;
        return count;
    }

    void write(byte[] b, int off, int len) throws IOException {
        output.write(b, off, len);
    }

    /** Ends every read and write that waits, from any thread. */
    void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // The connection is over either way.
        }
        pool.remove(this);
    }
}
