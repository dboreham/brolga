package relay;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serves client connections, one at a time, over an upstream connection of its own that it keeps
 * between them. A relay uses one per thread.
 */
final class Connection implements AutoCloseable {
    private static final int BODY_LIMIT = 1 << 20;
    private static final int UPSTREAM_LIMIT = 32 << 20;
    private static final int DRAIN_LIMIT = 4 << 20;

    private final Settings settings;
    private Socket upstream;
    private HttpReader replies;
    private final byte[] chunk = new byte[16384];
    /** Whether a client has asked the relay to stop. */
    private boolean quit;

    Connection(Settings settings) {
        this.settings = settings;
    }

    boolean quit() {
        return quit;
    }

    @Override
    public void close() {
        dropUpstream();
    }

    void serve(Socket client) throws IOException {
        client.setTcpNoDelay(true);
        InputStream in = client.getInputStream();
        HttpReader requests = new HttpReader(false, BODY_LIMIT);
        HttpReader.Part part = HttpReader.Part.NONE;
        long since = 0;
        while (true) {
            Message request;
            try {
                request = requests.next();
            } catch (HttpError bad) {
                refuse(client, bad.status);
                return;
            }
            if (request == null) {
                if (requests.part() != part) {
                    part = requests.part();
                    since = System.nanoTime();
                }
                int got;
                try {
                    client.setSoTimeout(switch (part) {
                        case NONE -> settings.idle();
                        case HEAD -> left(since, settings.head(), settings.idle());
                        case BODY -> left(since, settings.body(), settings.idle());
                    });
                    got = in.read(chunk);
                } catch (SocketTimeoutException silent) {
                    if (requests.started()) {
                        refuse(client, 408);
                    } else {
                        settings.log("idle");
                    }
                    return;
                } catch (SocketException left) {
                    // The answer went to a client that had left. On macOS the read after it then
                    // finds the end or a reset, whichever is there first, also on the JVM.
                    if (requests.started()) {
                        throw left;
                    }
                    return;
                }
                if (got < 0) {
                    if (requests.started()) {
                        settings.log("client left mid request");
                    }
                    return;
                }
                requests.add(chunk, 0, got);
                continue;
            }
            part = HttpReader.Part.NONE;
            Handling.Reply reply = answer(request);
            settings.log(request.first + " " + request.second + " " + reply.status());
            send(client, reply.bytes(), settings.idle());
            if (reply.close()) {
                finish(client);
                return;
            }
        }
    }

    private void refuse(Socket client, int status) throws IOException {
        settings.log("refused " + status);
        send(client, Handling.error(status, true).bytes(), settings.idle());
        finish(client);
    }

    /**
     * The read time limit for a part of a message that began at {@code since} and may take
     * {@code whole} milliseconds, with {@code each} for one read. Throws when the time is up.
     */
    private static int left(long since, int whole, int each) throws SocketTimeoutException {
        long left = whole - (System.nanoTime() - since) / 1_000_000;
        if (left <= 0) {
            throw new SocketTimeoutException();
        }
        return (int) Math.min(left, each);
    }

    /**
     * Writes, and closes a connection that has not taken it all within {@code limit} milliseconds:
     * a socket's own time limit bounds reads only. Returns only if the connection is left open.
     */
    static void send(Socket to, byte[] bytes, int limit) throws IOException {
        // Set by whichever comes first, the end of the write or of the time.
        AtomicBoolean settled = new AtomicBoolean();
        Thread watch = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(limit);
                if (settled.compareAndSet(false, true)) {
                    // Ends the write below with a SocketException.
                    to.close();
                }
            } catch (InterruptedException | IOException written) {
                // There is nothing to end.
            }
        });
        try {
            to.getOutputStream().write(bytes);
        } finally {
            watch.interrupt();
        }
        if (!settled.compareAndSet(false, true)) {
            to.close();
            throw new SocketException("the write took too long");
        }
    }

    /** Reads off what the client still sends, so that closing does not reset the answer away. */
    private void finish(Socket client) throws IOException {
        client.shutdownOutput();
        InputStream in = client.getInputStream();
        long since = System.nanoTime();
        int drained = 0;
        try {
            while (drained < DRAIN_LIMIT) {
                client.setSoTimeout(left(since, settings.drain(), 500));
                int got = in.read(chunk);
                if (got < 0) {
                    break;
                }
                drained += got;
            }
        } catch (IOException ignored) {
            // The answer is sent; how the connection ends changes nothing.
        }
    }

    private Handling.Reply answer(Message request) {
        boolean close = !request.keepAlive(request.third);
        try {
            if (request.first.equals("POST") && request.second.equals("/quit")) {
                quit = true;
                return Handling.error(200, true);
            }
            byte[] out = Handling.upstreamRequest(request);
            return Handling.reply(request, call(out, request.first.equals("GET")));
        } catch (HttpError failed) {
            return Handling.error(failed.status, close, !request.first.equals("HEAD"));
        }
    }

    /** Sends a request upstream and returns its reply. */
    private Message call(byte[] request, boolean repeatable) throws HttpError {
        while (true) {
            boolean reused = upstream != null;
            boolean heard = false;
            try {
                if (!reused) {
                    connect();
                }
                send(upstream, request, settings.waitLimit());
                InputStream in = upstream.getInputStream();
                long since = System.nanoTime();
                boolean inBody = false;
                while (true) {
                    Message reply = replies.next();
                    if (reply == null) {
                        if (!inBody && replies.part() == HttpReader.Part.BODY) {
                            inBody = true;
                            since = System.nanoTime();
                        }
                        int whole = inBody ? settings.body() : settings.waitLimit();
                        upstream.setSoTimeout(left(since, whole, settings.waitLimit()));
                        int got = in.read(chunk);
                        if (got >= 0) {
                            heard = true;
                            replies.add(chunk, 0, got);
                            continue;
                        }
                        reply = replies.end();
                        if (reply == null) {
                            break;
                        }
                        dropUpstream();
                        return reply;
                    }
                    if (!reply.keepAlive(reply.first) || replies.started()) {
                        dropUpstream();
                    }
                    return reply;
                }
            } catch (SocketTimeoutException silent) {
                dropUpstream();
                throw new HttpError(504);
            } catch (HttpError bad) {
                dropUpstream();
                throw new HttpError(502);
            } catch (IOException failed) {
                // Only the time limit on a write closes it here. Anything else is handled below,
                // as the end of the stream is.
                if (upstream != null && upstream.isClosed()) {
                    dropUpstream();
                    throw new HttpError(504);
                }
            }
            dropUpstream();
            // A connection kept from before may have been closed since: try a new one, once.
            if (!reused || heard || !repeatable) {
                throw new HttpError(502);
            }
        }
    }

    private void connect() throws IOException {
        Socket socket = new Socket();
        socket.connect(settings.upstream(), settings.waitLimit());
        socket.setTcpNoDelay(true);
        upstream = socket;
        replies = new HttpReader(true, UPSTREAM_LIMIT);
    }

    private void dropUpstream() {
        if (upstream != null) {
            try {
                upstream.close();
            } catch (IOException ignored) {
                // Nothing is left to do with it.
            }
            upstream = null;
        }
    }
}
