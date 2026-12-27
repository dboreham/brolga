package brolga.internal.httpserver;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One client, on a virtual thread of its own, which reads each request head, hands the exchange
 * to the server and waits for it to be complete before it reads the next one.
 */
final class Connection implements Runnable {
    final Server server;
    private final Socket socket;
    private InputStream input;
    private OutputStream output;
    InetSocketAddress remote;
    InetSocketAddress local;

    /** What has arrived and is not yet taken stands from {@code from} up to {@code to}. */
    final byte[] received = new byte[4096];
    int from;
    int to;
    private final byte[] pending = new byte[4096];
    private int waitingToSend;

    /** Bytes of the current request head, for the server's shared allowance. */
    private int held;
    private boolean gone;
    private Pace sending;

    private static final long EVICTED = Long.MIN_VALUE;

    /** When a send that is under way has taken too long, and 0 when none is. */
    private final AtomicLong sendBy = new AtomicLong();
    /** When it began to wait for a request, 0 while it has one, or EVICTED. */
    private final AtomicLong waitingSince = new AtomicLong();
    volatile Exchange exchange;
    private volatile boolean closed;
    /** Whether the server counts it as waiting for a request; guarded by the server's lock. */
    boolean counted;

    Connection(Server server, Socket socket) {
        this.server = server;
        this.socket = socket;
        waitingSince.set(System.nanoTime());
    }

    long waitingSince() {
        return waitingSince.get();
    }

    /** Closes the connection if it still waits for the request it waited for at {@code since}. */
    boolean evict(long since) {
        if (!waitingSince.compareAndSet(since, EVICTED)) {
            return false;
        }
        close();
        return true;
    }

    /** Closes the connection if a send under way is past its time, and that send then fails. */
    void expire(long now) {
        long by = sendBy.get();
        if (by != 0 && now - by > 0 && sendBy.compareAndSet(by, 0)) {
            close();
        }
    }

    @Override
    public void run() {
        try {
            input = socket.getInputStream();
            output = socket.getOutputStream();
            remote = new InetSocketAddress(socket.getInetAddress(), socket.getPort());
            local = new InetSocketAddress(socket.getLocalAddress(), socket.getLocalPort());
            if (server.limits.noDelay) {
                socket.setTcpNoDelay(true);
            }
            boolean first = true;
            while (serve(first)) {
                first = false;
            }
        } catch (IOException ignored) {
            // The client went away or was too slow: there is nobody to tell.
        } catch (InterruptedException ignored) {
            // The server is going.
        } finally {
            Exchange open = exchange;
            if (open != null) {
                open.abort();
                server.leave(this, open);
            }
            end();
            close();
            server.remove(this);
        }
    }

    /** Takes one request; false once the connection is done with. */
    private boolean serve(boolean first) throws IOException, InterruptedException {
        // Each response has its own time to leave, also one the server writes itself.
        sending = null;
        long window = server.limits.requestNanos > 0 ? server.limits.requestNanos : Limits.GRACE;
        long end = waitingSince.get() + window;
        if (from == to) {
            if (!first) {
                if (!server.mayIdle(this)) {
                    return false;
                }
                end = System.nanoTime() + server.limits.idleSeconds * 1_000_000_000L;
            }
            if (fill(end) < 0) {
                return false;
            }
        }
        if (!first) {
            end = System.nanoTime() + window;
        }
        HeadReader.Head head;
        Context context;
        try {
            head = new HeadReader(this, server.limits, end).read();
            context = server.find(head.uri.getPath());
            if (context == null) {
                throw new Refusal(404, "No context found for request");
            }
            if (context.getHandler() == null) {
                throw new Refusal(500, "No handler for context");
            }
        } catch (Refusal refused) {
            refuse(refused);
            linger(null);
            return false;
        }
        if (waitingSince.getAndSet(0) == EVICTED) {
            return false;
        }
        server.waits(this, false);
        // RFC 9110, 10.1.1: a list, which means nothing before HTTP/1.1.
        if (!head.old && HeadReader.lists(head.headers.get("Expect"), "100-continue")) {
            send("HTTP/1.1 100 Continue\r\n\r\n");
            flush();
            sending = null;
        }
        long requestBy = server.limits.requestNanos > 0 ? end : 0;
        Exchange current = new Exchange(this, context, head,
                new RequestBody(this, server.limits, head.chunked, head.length, requestBy),
                requestBy);
        if (!server.dispatch(this, current, end)) {
            return false;
        }
        current.await();
        exchange = null;
        server.leave(this, current);
        if (current.refusal != null) {
            refuse(current.refusal);
            linger(current.body);
            return false;
        }
        if (current.isAborted()) {
            return false;
        }
        if (!current.keep || !current.body.drain(server.limits.drain)) {
            linger(current.body);
            return false;
        }
        release();
        waitingSince.set(System.nanoTime());
        server.waits(this, true);
        return true;
    }

    private void refuse(Refusal refused) throws IOException {
        sending = null;
        String title = refused.status + " " + Status.reason(refused.status);
        String page = "<h1>" + title + "</h1>" + refused.getMessage();
        send("HTTP/1.1 " + title + "\r\nContent-Length: " + page.length()
                + "\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n" + page);
        flush();
    }

    /**
     * Ends the sending side and reads on for a moment, because closing with bytes unread resets the
     * connection, and the client may then lose the response (RFC 9112, 9.6). A thread of the
     * handler's that still reads the request's {@code body} is waited for first.
     */
    private void linger(RequestBody body) throws IOException {
        socket.shutdownOutput();
        if (body != null) {
            body.retire();
        }
        long end = System.nanoTime() + 1_000_000_000L;
        for (int i = 0; i < 64; i++) {
            from = to = 0;
            if (fill(end) < 0) {
                return;
            }
        }
    }

    /** Waits for more bytes until {@code end}, and gives -1 at the end of the stream. */
    private int fill(long end) throws IOException {
        long left = end - System.nanoTime();
        if (left <= 0) {
            throw new SocketTimeoutException("Read timed out");
        }
        socket.setSoTimeout((int) Math.min(left / 1_000_000 + 1, Integer.MAX_VALUE));
        int count = input.read(received, 0, received.length);
        from = 0;
        to = Math.max(count, 0);
        return count;
    }

    /** Waits for bytes of a head until {@code end}; false at the end of the stream. */
    boolean await(long end) throws IOException {
        return from < to || fill(end) >= 0;
    }

    /** Waits for bytes of a body at its {@code pace}; false at the end of the stream. */
    boolean await(Pace pace) throws IOException {
        if (from < to) {
            return true;
        }
        long start = System.nanoTime();
        int count = fill(start + pace.left());
        pace.count(System.nanoTime() - start, Math.max(count, 0));
        return count >= 0;
    }

    /** A byte of a head, or -1. */
    int readByte(long end) throws IOException {
        return await(end) ? received[from++] & 0xff : -1;
    }

    /** A byte of a body's framing, or -1. */
    int readByte(Pace pace) throws IOException {
        return await(pace) ? received[from++] & 0xff : -1;
    }

    int read(byte[] into, int off, int len, Pace pace) throws IOException {
        if (!await(pace)) {
            return -1;
        }
        int count = Math.min(len, to - from);
        System.arraycopy(received, from, into, off, count);
        from += count;
        return count;
    }

    int available() throws IOException {
        return to - from + input.available();
    }

    void send(String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
        send(bytes, 0, bytes.length);
    }

    /** Buffers small writes, so that a head and a short body leave together. */
    void send(byte[] bytes, int off, int len) throws IOException {
        if (len > pending.length - waitingToSend) {
            flush();
            while (len >= pending.length) {
                int count = Math.min(len, 8192);
                write(bytes, off, count);
                off += count;
                len -= count;
            }
        }
        System.arraycopy(bytes, off, pending, waitingToSend, len);
        waitingToSend += len;
    }

    void flush() throws IOException {
        if (waitingToSend > 0) {
            int count = waitingToSend;
            waitingToSend = 0;
            write(pending, 0, count);
        }
    }

    /** A client that does not take its response is closed by the server's watch. */
    private void write(byte[] bytes, int off, int len) throws IOException {
        if (sending == null) {
            Exchange open = exchange;
            long by = open == null ? 0 : open.responseBy;
            if (by == 0 && server.limits.responseNanos > 0) {
                by = System.nanoTime() + server.limits.responseNanos;
            }
            sending = new Pace(by, Pace.responseCap);
        }
        long start = System.nanoTime();
        long left = sending.left();
        if (left <= 0) {
            close();
            throw new SocketTimeoutException("Write timed out");
        }
        long by = start + left;
        sendBy.set(by);
        boolean inTime;
        try {
            output.write(bytes, off, len);
        } finally {
            inTime = sendBy.compareAndSet(by, 0);
            sending.count(System.nanoTime() - start, len);
        }
        if (!inTime) {
            throw new SocketTimeoutException("Write timed out");
        }
    }

    /** Counts bytes of a head, and fails when all connections together hold too much. */
    synchronized void hold(int bytes) throws IOException {
        if (gone) {
            throw new IOException("connection closed");
        }
        int before = Math.max(held - Limits.OWN_HEAD, 0);
        held += bytes;
        int more = Math.max(held - Limits.OWN_HEAD, 0) - before;
        if (more > 0 && !server.borrow(more)) {
            held -= bytes;
            throw new IOException("too many large request heads at once");
        }
    }

    /** Takes what the head has drawn from the shared allowance off this connection's count. */
    synchronized int unborrow() {
        int drawn = Math.max(held - Limits.OWN_HEAD, 0);
        held -= drawn;
        return drawn;
    }

    synchronized void reborrow(int drawn) {
        held += drawn;
    }

    private synchronized void end() {
        gone = true;
        release();
    }

    private synchronized void release() {
        server.giveBack(Math.max(held - Limits.OWN_HEAD, 0));
        held = 0;
    }

    boolean isClosed() {
        return closed;
    }

    void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            // Nothing is left to do with it.
        }
    }
}
