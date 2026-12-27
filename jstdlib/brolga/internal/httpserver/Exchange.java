package brolga.internal.httpserver;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import brolga.internal.HeaderAccess;
import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpPrincipal;

/**
 * One request and its response. It is complete once the response is finished or given up, which
 * need not be when the handler returns: a handler may answer later from another thread.
 */
final class Exchange extends HttpExchange {
    final Connection connection;
    private final Context context;
    private final Headers requestHeaders;
    private final Headers responseHeaders = new Headers();
    private final String method;
    private final URI uri;
    private final String protocol;
    private final boolean old;
    final RequestBody body;
    private final ResponseBody response;
    private final CountDownLatch done = new CountDownLatch(1);
    private InputStream in;
    private OutputStream out;
    /** Held for everything that writes to the client, or decides what may still be written. */
    final ReentrantLock output = new ReentrantLock();
    private volatile int code = -1;
    /** Whether a status line is decided, which no code can say for itself. */
    private boolean sent;
    private HttpPrincipal principal;
    /** When the whole request has to be read, and the response finished; 0 for no set time. */
    private final long requestBy;
    volatile long responseBy;
    private enum End { COMPLETE, REFUSED, ABORTED }

    /**
     * How the exchange ends, which is decided once: whoever sets it acts on the connection, and
     * whoever comes later leaves it alone. COMPLETE lets the connection go on, REFUSED has it
     * answer the refusal, ABORTED closes it. It takes no lock, so the clock may decide too.
     */
    private final AtomicReference<End> end = new AtomicReference<>();
    /** What the server has to answer itself, because the request body is not well formed. */
    volatile Refusal refusal;
    boolean keep = true;
    volatile boolean handled;
    volatile Thread handlerThread;
    /** Stands for the task that is still to begin the handler's run; guarded by the server's lock. */
    Server.Pending waiting;
    /** What this exchange's head keeps of the shared allowance, once apart from its connection. */
    int borrowed;

    Exchange(Connection connection, Context context, HeadReader.Head head, RequestBody body,
            long requestBy) {
        this.connection = connection;
        this.context = context;
        requestHeaders = HeaderAccess.headers.fixed(head.headers);
        method = head.method;
        uri = head.uri;
        protocol = head.protocol;
        old = head.old;
        this.body = body;
        this.requestBy = requestBy;
        body.exchange = this;
        response = new ResponseBody(this, connection);
        in = body;
        out = response;
        if (body.isReceived()) {
            received();
        }
    }

    /**
     * Starts the response's time, once: when the request has been read, or when the handler
     * answers before it has read it (probe: OpenJDK times the response from the body's end).
     */
    synchronized void received() {
        long nanos = connection.server.limits.responseNanos;
        if (nanos > 0 && responseBy == 0) {
            responseBy = System.nanoTime() + nanos;
        }
    }

    /** Ends the exchange if a time the program set has passed. */
    void checkTime() {
        long now = System.nanoTime();
        if ((requestBy != 0 && !body.isReceived() && now - requestBy > 0)
                || (responseBy != 0 && now - responseBy > 0)) {
            abort();
        }
    }

    /** Answers a malformed body in the handler's place, unless its response has begun. */
    void refuse(Refusal refused) {
        output.lock();
        try {
            if (sent || !end.compareAndSet(null, End.REFUSED)) {
                return;
            }
            sent = true;
            code = refused.status;
            refusal = refused;
            body.close();
            ended();
        } finally {
            output.unlock();
        }
    }

    /** Runs the filters, the authenticator and the handler, in the order the JVM does. */
    void handle(boolean propagate) {
        handlerThread = Thread.currentThread();
        try {
            HttpHandler handler = context.getHandler();
            Authenticator authenticator = context.getAuthenticator();
            HttpHandler last = handler;
            if (authenticator != null) {
                last = exchange -> authenticate(authenticator, handler, exchange);
            }
            new Filter.Chain(new ArrayList<>(context.filters), last).doFilter(this);
        } catch (Throwable thrown) {
            abort();
            if (propagate && thrown instanceof RuntimeException unchecked) {
                throw unchecked;
            }
            if (propagate && thrown instanceof Error error) {
                throw error;
            }
        } finally {
            returned();
        }
    }

    /** Its handler has returned, or will never run. */
    void returned() {
        handled = true;
        connection.server.settle(this);
    }

    /** Wakes the connection and settles, which may run in either order with its leaving. */
    private void ended() {
        done.countDown();
        Server.pauseEnd();
        connection.server.settle(this);
    }

    private void authenticate(Authenticator authenticator, HttpHandler handler,
            HttpExchange exchange) throws IOException {
        Authenticator.Result result = authenticator.authenticate(exchange);
        if (result instanceof Authenticator.Success success) {
            principal = success.getPrincipal();
            handler.handle(exchange);
            return;
        }
        int status = result instanceof Authenticator.Retry retry ? retry.getResponseCode()
                : ((Authenticator.Failure) result).getResponseCode();
        exchange.sendResponseHeaders(status, -1);
    }

    /** Whether its end is decided. */
    boolean isOver() {
        return end.get() != null;
    }

    /** Whether it ends without the response being the handler's to finish. */
    boolean isAborted() {
        End decided = end.get();
        return decided == End.ABORTED || decided == End.REFUSED;
    }

    void completed() {
        if (!end.compareAndSet(null, End.COMPLETE)) {
            return;
        }
        body.close();
        ended();
    }

    /** Gives the exchange up and closes its connection, unless its end is decided. */
    void abort() {
        if (!end.compareAndSet(null, End.ABORTED)) {
            return;
        }
        body.close();
        connection.close();
        ended();
    }

    void await() throws InterruptedException {
        done.await();
    }

    @Override
    public Headers getRequestHeaders() {
        return requestHeaders;
    }

    @Override
    public Headers getResponseHeaders() {
        return responseHeaders;
    }

    @Override
    public URI getRequestURI() {
        return uri;
    }

    @Override
    public String getRequestMethod() {
        return method;
    }

    @Override
    public HttpContext getHttpContext() {
        return context;
    }

    @Override
    public void close() {
        body.close();
        output.lock();
        try {
            if (response.isFinished()) {
                return;
            }
            if (!sent) {
                abort();
                return;
            }
        } finally {
            output.unlock();
        }
        // Not under the lock: the program's own stream may hand the close to another thread.
        try {
            out.close();
        } catch (IOException failed) {
            abort();
        }
    }

    @Override
    public InputStream getRequestBody() {
        return in;
    }

    @Override
    public OutputStream getResponseBody() {
        return out;
    }

    @Override
    public void sendResponseHeaders(int rCode, long responseLength) throws IOException {
        output.lock();
        try {
            sendHead(rCode, responseLength);
        } finally {
            output.unlock();
        }
    }

    private void sendHead(int rCode, long responseLength) throws IOException {
        checkTime();
        if (refusal != null) {
            throw new IOException("stream is closed");
        }
        if (sent) {
            throw new IOException("headers already sent");
        }
        if (isAborted() || connection.isClosed()) {
            throw new IOException("stream is closed");
        }
        // A status line has three digits (RFC 9112, 4).
        if (rCode < 100 || rCode > 999) {
            throw new IOException("invalid response code " + rCode);
        }
        boolean interim = rCode < 200;
        if (interim && old) {
            throw new IOException("no 1xx response before HTTP/1.1");
        }
        boolean tunnel = method.equals("CONNECT") && rCode >= 200 && rCode < 300;
        Headers headers = responseHeaders;
        // Judged as it will be sent, which a fold or a control in the value changes.
        boolean closing = HeadReader.lists(sentValues(headers.get("Connection")), "close");
        List<String> asked = requestHeaders.get("Connection");
        if (old) {
            if (!closing && !HeadReader.lists(asked, "close")
                    && HeadReader.lists(asked, "keep-alive")) {
                headers.set("Connection", "keep-alive");
                headers.set("Keep-Alive", "timeout=" + connection.server.limits.idleSeconds);
            } else {
                if (!closing) {
                    headers.set("Connection", "close");
                }
                keep = false;
            }
        } else if (HeadReader.lists(asked, "close")) {
            keep = false;
        }
        // A client reads on after a 1xx, so the next response would pass for this request's.
        if (closing || interim || tunnel) {
            keep = false;
        }
        headers.set("Date", date(System.currentTimeMillis()));
        // RFC 9110, 8.6 forbids Content-Length here, and 15.3.6 content in a 205.
        boolean noLength = interim || rCode == 204 || tunnel;
        boolean reset = rCode == 205;
        boolean bodiless = noLength || reset || rCode == 304 || method.equals("HEAD");
        ResponseBody.Framing framing = ResponseBody.Framing.NONE;
        // The head states one framing, whatever the handler put there.
        headers.remove("Transfer-Encoding");
        if (noLength) {
            headers.remove("Content-Length");
        } else if (reset) {
            headers.set("Content-Length", "0");
        } else if (bodiless) {
            List<String> stated = headers.get("Content-Length");
            if (stated != null && !(stated.size() == 1 && isNumber(stated.get(0)))) {
                headers.remove("Content-Length");
            }
        } else if (responseLength > 0) {
            headers.set("Content-Length", Long.toString(responseLength));
            framing = ResponseBody.Framing.LENGTH;
        } else if (responseLength == 0) {
            headers.remove("Content-Length");
            if (old) {
                framing = ResponseBody.Framing.CLOSE;
                keep = false;
            } else {
                headers.set("Transfer-Encoding", "chunked");
                framing = ResponseBody.Framing.CHUNKS;
            }
        } else {
            headers.set("Content-Length", "0");
        }
        String text = head(rCode, headers);
        code = rCode;
        sent = true;
        received();
        try {
            connection.send(text);
            response.begin(framing, responseLength);
        } catch (IOException failed) {
            abort();
            throw failed;
        }
    }

    private static boolean isNumber(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < '0' || text.charAt(i) > '9') {
                return false;
            }
        }
        return !text.isEmpty();
    }

    /**
     * The status line and the header lines. Nothing a handler put into the headers can end a line:
     * a name must be a token, and any other line break or control in a value becomes a space.
     */
    private static String head(int status, Headers headers) throws IOException {
        StringBuilder text = new StringBuilder();
        text.append("HTTP/1.1 ").append(status).append(' ').append(Status.reason(status))
                .append("\r\n");
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String name = entry.getKey();
            if (!HeadReader.isToken(name)) {
                throw new IOException("invalid response header name");
            }
            for (String value : entry.getValue()) {
                text.append(name).append(": ");
                text.append(sent(value));
                text.append("\r\n");
            }
        }
        return text.append("\r\n").toString();
    }

    private static List<String> sentValues(List<String> values) {
        if (values == null) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (String value : values) {
            cleaned.add(sent(value));
        }
        return cleaned;
    }

    /** A header value as it goes out. */
    private static String sent(String value) {
        StringBuilder text = new StringBuilder();
        int length = value.length();
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (c == '\r' && i + 2 < length && value.charAt(i + 1) == '\n'
                    && (value.charAt(i + 2) == ' ' || value.charAt(i + 2) == '\t')) {
                // A folded line is sent as one (RFC 9112, 5.2).
                text.append(' ');
                i += 2;
            } else if (c > 0xff) {
                text.append('?');
            } else if ((c < ' ' && c != '\t') || c == 0x7f) {
                text.append(' ');
            } else {
                text.append(c);
            }
        }
        return text.toString();
    }

    /** The preferred date format of RFC 9110, 5.6.7. */
    private static String date(long millis) {
        LocalDateTime t = LocalDateTime.ofEpochSecond(millis / 1000, 0, ZoneOffset.UTC);
        StringBuilder text = new StringBuilder(29);
        int day = t.getDayOfWeek().ordinal() * 3;
        int month = t.getMonthValue() * 3 - 3;
        text.append("MonTueWedThuFriSatSun", day, day + 3).append(", ");
        two(text, t.getDayOfMonth()).append(' ');
        text.append("JanFebMarAprMayJunJulAugSepOctNovDec", month, month + 3).append(' ');
        text.append(t.getYear()).append(' ');
        two(text, t.getHour()).append(':');
        two(text, t.getMinute()).append(':');
        return two(text, t.getSecond()).append(" GMT").toString();
    }

    private static StringBuilder two(StringBuilder text, int number) {
        return text.append((char) ('0' + number / 10)).append((char) ('0' + number % 10));
    }

    @Override
    public InetSocketAddress getRemoteAddress() {
        return connection.remote;
    }

    @Override
    public int getResponseCode() {
        return code;
    }

    @Override
    public InetSocketAddress getLocalAddress() {
        return connection.local;
    }

    @Override
    public String getProtocol() {
        return protocol;
    }

    /** The JVM keeps these in the context's attributes (fixture HttpServerApi). */
    @Override
    public Object getAttribute(String name) {
        return context.getAttributes().get(Objects.requireNonNull(name));
    }

    @Override
    public void setAttribute(String name, Object value) {
        Objects.requireNonNull(name);
        if (value == null) {
            context.getAttributes().remove(name);
        } else {
            context.getAttributes().put(name, value);
        }
    }

    @Override
    public void setStreams(InputStream i, OutputStream o) {
        if (i != null) {
            in = i;
        }
        if (o != null) {
            out = o;
        }
    }

    @Override
    public HttpPrincipal getPrincipal() {
        return principal;
    }
}
