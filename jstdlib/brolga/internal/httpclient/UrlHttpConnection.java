package brolga.internal.httpclient;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.CookieHandler;
import java.net.HttpRetryException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.ProtocolException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.locks.ReentrantLock;

import brolga.internal.http.Grammar;
import brolga.internal.http.Malformed;

/**
 * The connection of an {@code http} URL: a request, those that redirects and authentication add,
 * and the answer, on the caller's thread, over the client's connections and reader.
 * {@link #disconnect} may come from any thread.
 */
public final class UrlHttpConnection extends HttpURLConnection {
    /** The seconds an idle connection is kept, as {@code HttpClient} keeps one. */
    private static final int IDLE = 30;
    // Networking properties: the seconds where the server or proxy states none.
    private static final long SERVER_IDLE = Settings.number("http.keepAlive.time.server", IDLE);
    private static final long PROXY_IDLE = Settings.number("http.keepAlive.time.proxy", IDLE);
    private static final Pool POOL = new Pool(IDLE * 1000, Settings.limit("http.maxConnections", 5));
    /**
     * The most that is read of a body's rest, framing included, to keep its connection: what
     * {@code HttpClient} reads of a body that nobody wants.
     */
    private static final long MOST_DRAINED = 1024;
    // Milliseconds for that whole rest; chosen: ample for 1 KiB, and a stalled server soon goes.
    private static final int DRAIN_LIMIT = 5000;
    /**
     * The longest a streamed body waits for {@code 100 Continue} before it goes anyway (probe
     * `UcHttp`). A shorter read timeout ends the wait sooner (fixture {@code UrlHttpContinue}).
     */
    private static final int CONTINUE_AFTER = 5000;
    // Read once, as these properties are not for a running program to change.
    private static final long MOST_REQUESTS = Settings.number("http.maxRedirects", 20);
    private static final boolean KEEP_ALIVE =
            !"false".equalsIgnoreCase(System.getProperty("http.keepAlive"));
    private static final String AGENT = agent();

    private static String agent() {
        String java = "Java/" + System.getProperty("java.version");
        String program = System.getProperty("http.agent");
        return program == null ? java : program + " " + java;
    }

    /** Set by the program without effect, as on the JVM (probe {@code UcRestricted}). */
    private static final Set<String> DROPPED = Set.of("access-control-request-headers",
            "access-control-request-method", "content-length", "content-transfer-encoding",
            "host", "keep-alive", "origin", "trailer", "transfer-encoding", "upgrade", "via",
            "proxy-authorization");

    /** Held while the request goes out and its answer is awaited. */
    private final ReentrantLock exchange = new ReentrantLock();
    /** Guards the connection and who has it. */
    private final ReentrantLock link = new ReentrantLock();
    private Connection connection;
    /** The proxy that {@link #connection} goes to, or null. */
    private InetSocketAddress via;
    private Authenticator own;
    /** What was accepted with {@link #own}, or with the default authenticator while it is null. */
    private UrlCredentials known = UrlCredentials.DEFAULT;
    /** Whether a redirect was followed, after which credentials wait for a challenge. */
    private boolean redirected;
    private final UrlCredentials.Party server = new UrlCredentials.Party(false);
    private final UrlCredentials.Party proxied = new UrlCredentials.Party(true);
    /** The program's fields that a redirect left out, by lower-case name; all of them if null. */
    private Set<String> left = new HashSet<>();
    /** The proxy given to {@code openConnection}, or null for the default selector's. */
    private final Proxy given;
    /** Whether {@link #connection} is this object's, and not given back to the pool. */
    private boolean busy;
    private volatile int disconnects;
    /**
     * Whether a connect, the output or the answer was asked for, after which the request's
     * fields and authenticator stay as they are, also if that failed.
     */
    private boolean tried;

    /** The body that is kept until the answer is asked for. */
    private ByteArrayOutputStream kept;
    /** The body that goes out as it is written. */
    private Upload upload;
    private AnswerReader.Head head;
    private Reply reply;
    private boolean hasBody;
    private IOException failure;
    /** The refusal of a streamed body that was to wait for {@code 100 Continue}. */
    private ProtocolException rejected;
    /** Whether a body of a set length was ended short of it. */
    private boolean incomplete;
    /** Whether the answer did not begin with a status line. */
    private boolean unreadable;
    /** Why an answer that asked for another request got none, for the body's getter. */
    private IOException unfollowed;
    /** Whether an error status was thrown. */
    private boolean refused;
    private Map<String, List<String>> responseHeaders;

    public UrlHttpConnection(URL url, Proxy proxy) {
        super(url);
        given = proxy;
    }

    @Override
    public void setAuthenticator(Authenticator authenticator) {
        if (connected || tried) {
            throw new IllegalStateException("Authenticator must be set before connecting");
        }
        Objects.requireNonNull(authenticator);
        known = UrlCredentials.of(authenticator);
        own = authenticator;
    }

    /** The program's fields as the next request has them, each name before its value. */
    private List<String> programs() {
        List<String> all = __jrtRequestFields();
        if (left == null) {
            return List.of();
        }
        if (left.isEmpty()) {
            return all;
        }
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < all.size(); i += 2) {
            if (!left.contains(all.get(i).toLowerCase(Locale.ROOT))) {
                kept.add(all.get(i));
                kept.add(all.get(i + 1));
            }
        }
        return kept;
    }

    /** The latest value of the program's field of this name, or null. */
    private String programs(String name) {
        List<String> fields = programs();
        for (int i = fields.size() - 2; i >= 0; i -= 2) {
            if (fields.get(i).equalsIgnoreCase(name)) {
                return fields.get(i + 1);
            }
        }
        return null;
    }

    // The request's fields.

    private boolean accepts(String key, String value) {
        if (connected || tried) {
            throw new IllegalStateException("Already connected");
        }
        Objects.requireNonNull(key, "key is null");
        if (!Grammar.isToken(key)) {
            throw new IllegalArgumentException(
                    "Illegal character(s) in message header field: " + key);
        }
        if (value != null) {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c < ' ' && c != '\t' || c == 0x7f) {
                    throw new IllegalArgumentException(
                            "Illegal character(s) in message header value: " + value);
                }
            }
        }
        String name = key.toLowerCase(Locale.ROOT);
        if (name.equals("connection")) {
            return value != null && value.equalsIgnoreCase("close");
        }
        // The Sec- names are the browser's own (Fetch, forbidden request-headers).
        return !DROPPED.contains(name) && !name.startsWith("sec-");
    }

    @Override
    public void setRequestProperty(String key, String value) {
        if (accepts(key, value)) {
            super.setRequestProperty(key, value);
        }
    }

    @Override
    public void addRequestProperty(String key, String value) {
        if (accepts(key, value)) {
            super.addRequestProperty(key, value);
        }
    }

    /** Credentials are sent and not read back. */
    private static boolean isSecret(String key) {
        return key != null && (key.equalsIgnoreCase("authorization")
                || key.equalsIgnoreCase("proxy-authorization"));
    }

    /** The latest value of this name, also once connected (probe {@code UcProp}). */
    @Override
    public String getRequestProperty(String key) {
        return key == null || isSecret(key) ? null : programs(key);
    }

    @Override
    public Map<String, List<String>> getRequestProperties() {
        Map<String, List<String>> all = new HashMap<>(super.getRequestProperties());
        all.keySet().removeIf(UrlHttpConnection::isSecret);
        return Collections.unmodifiableMap(all);
    }

    @Override
    public void setRequestMethod(String method) throws ProtocolException {
        if (connected) {
            throw new IllegalStateException("Already connected");
        }
        super.setRequestMethod(method);
    }

    // The connection.

    @Override
    public void connect() throws IOException {
        exchange.lock();
        try {
            if (!connected) {
                tried = true;
                open(false);
                connected = true;
            }
        } finally {
            exchange.unlock();
        }
    }

    private int port() {
        int port = url.getPort() < 0 ? 80 : url.getPort();
        if (port > 65535) {
            throw new IllegalArgumentException("port out of range:" + port);
        }
        return port;
    }

    /** The URL for the proxy selector and the cookie handler. */
    private URI uri() throws IOException {
        try {
            return url.toURI();
        } catch (URISyntaxException odd) {
            // What a URI cannot write still has a destination.
            try {
                return new URI(url.getProtocol(), url.getAuthority(), "/", null, null);
            } catch (URISyntaxException unwritable) {
                throw new IOException(unwritable.getMessage(), unwritable);
            }
        }
    }

    /**
     * Takes an idle connection, unless a new one is asked for, or makes one. The default
     * selector's proxies are tried in turn.
     */
    private Connection open(boolean fresh) throws IOException {
        if (!url.getProtocol().equals("http")) {
            // The one place that knows there is no TLS. Nothing is refused at build time.
            throw new IOException("https is not supported yet");
        }
        String host = url.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("Failed to select a proxy");
        }
        int port = port();
        ProxySelector selector = given == null ? ProxySelector.getDefault() : null;
        URI uri = selector == null ? null : uri();
        List<Proxy> proxies = selector == null
                ? List.of(given == null ? Proxy.NO_PROXY : given) : selector.select(uri);
        if (proxies.isEmpty()) {
            proxies = List.of(Proxy.NO_PROXY);
        }
        IOException unreached = null;
        for (Proxy proxy : proxies) {
            if (proxy.type() == Proxy.Type.SOCKS) {
                throw new SocketException("SOCKS proxies are not supported yet");
            }
            InetSocketAddress through = proxy.type() == Proxy.Type.HTTP
                    ? (InetSocketAddress) proxy.address() : null;
            try {
                return open(fresh, host, port, through);
            } catch (IOException failed) {
                if (selector != null && through != null) {
                    selector.connectFailed(uri, through, failed);
                }
                unreached = failed;
            }
        }
        throw unreached;
    }

    private Connection open(boolean fresh, String host, int port, InetSocketAddress through)
            throws IOException {
        String key = through != null ? "proxy " + through : host + ":" + port;
        if (own != null) {
            // Only connections with the same authenticator may share one.
            key += " authenticator " + known.number;
        }
        Connection next = fresh ? null : POOL.take(key);
        boolean connecting = next == null;
        if (connecting) {
            next = new Connection(POOL, key, "url");
        }
        link.lock();
        try {
            connection = next;
            via = through;
            busy = true;
        } finally {
            link.unlock();
        }
        if (connecting) {
            String name = through != null ? through.getHostString() : host;
            if (name.startsWith("[")) {
                name = name.substring(1, name.length() - 1);
            }
            try {
                InetAddress address = through != null && !through.isUnresolved()
                        ? through.getAddress() : InetAddress.getByName(name);
                next.create();
                next.open(address, through != null ? through.getPort() : port,
                        getConnectTimeout());
            } catch (IOException failed) {
                drop(next);
                throw failed;
            }
        }
        return next;
    }

    /** Closes {@code used} if it is still this object's. */
    private void drop(Connection used) {
        link.lock();
        try {
            if (connection != used || !busy) {
                return;
            }
            connection = null;
            busy = false;
        } finally {
            link.unlock();
        }
        used.close();
    }

    /** Closes {@code used}, also if it has been given back and is still idle. */
    private void close(Connection used) {
        drop(used);
        if (POOL.reclaim(used)) {
            used.close();
        }
    }

    /** Gives {@code used} back, its answer read to the end. */
    private void giveBack(Connection used, boolean keep) {
        if (!keep) {
            drop(used);
            return;
        }
        link.lock();
        try {
            if (connection == used && busy) {
                busy = false;
                used.release();
            }
        } finally {
            link.unlock();
        }
    }

    private Connection held() {
        link.lock();
        try {
            return busy ? connection : null;
        } finally {
            link.unlock();
        }
    }

    /**
     * Ends what is under way, or closes the idle connection that was used. A read that waits ends
     * with an {@code IOException}.
     */
    @Override
    public void disconnect() {
        Connection dropped = null;
        link.lock();
        try {
            disconnects++;
            if (connection != null && (busy || POOL.reclaim(connection))) {
                dropped = connection;
            }
            connection = null;
            busy = false;
        } finally {
            link.unlock();
        }
        if (dropped != null) {
            dropped.close();
        }
    }

    @Override
    public boolean usingProxy() {
        return via != null || given != null && given.type() == Proxy.Type.HTTP;
    }

    // The exchange.

    /**
     * The head, with the framing of a body of {@code length} bytes, or -1 for chunks. The cookie
     * handler is asked here.
     */
    private byte[] requestHead(boolean body, long length) throws IOException {
        String file = url.getFile();
        String target = file.isEmpty() || file.charAt(0) == '?' ? "/" + file : file;
        String host = url.getHost();
        for (String part : new String[] {target, host}) {
            for (int i = 0; i < part.length(); i++) {
                if (part.charAt(i) <= ' ' || part.charAt(i) == 0x7f) {
                    throw new IOException("Illegal character in URL");
                }
            }
        }
        if (url.getPort() >= 0 && url.getPort() != 80) {
            host = host + ":" + url.getPort();
        }
        if (via != null) {
            // The URL's user information is not for a proxy (RFC 9110, 4.2.4).
            target = "http://" + host + file;
        }
        List<String> fields = new ArrayList<>(programs());
        Set<String> named = new HashSet<>();
        for (int i = 0; i < fields.size(); i += 2) {
            named.add(fields.get(i).toLowerCase(Locale.ROOT));
        }
        if (!getUseCaches()) {
            unless(fields, named, "Cache-Control", "no-cache");
            unless(fields, named, "Pragma", "no-cache");
        }
        unless(fields, named, "User-Agent", AGENT);
        add(fields, "Host", host);
        unless(fields, named, "Accept", "*/*");
        if (via != null) {
            unless(fields, named, "Proxy-Connection", "keep-alive");
        } else {
            unless(fields, named, "Connection", KEEP_ALIVE ? "keep-alive" : "close");
        }
        if (getIfModifiedSince() != 0) {
            unless(fields, named, "If-Modified-Since", httpDate(getIfModifiedSince()));
        }
        String request = method + " " + target + " HTTP/1.1";
        CookieHandler cookies = CookieHandler.getDefault();
        List<String> added = cookies == null ? null : cookies(cookies, request, fields);
        authenticate(fields);
        if (added != null) {
            fields.addAll(added);
        }
        if (body) {
            if (!method.equals("PUT")) {
                unless(fields, named, "Content-type", "application/x-www-form-urlencoded");
            }
            if (length < 0) {
                add(fields, "Transfer-Encoding", "chunked");
            } else {
                add(fields, "Content-Length", Long.toString(length));
            }
        }
        StringBuilder text = new StringBuilder(request).append("\r\n");
        for (int i = 0; i < fields.size(); i += 2) {
            text.append(fields.get(i)).append(": ");
            if (fields.get(i + 1) != null) {
                text.append(fields.get(i + 1));
            }
            text.append("\r\n");
        }
        return text.append("\r\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void add(List<String> fields, String name, String value) {
        fields.add(name);
        fields.add(value);
    }

    private static void unless(List<String> fields, Set<String> named, String name, String value) {
        if (!named.contains(name.toLowerCase(Locale.ROOT))) {
            add(fields, name, value);
        }
    }

    /** Sets the field's value where it stands, or adds it. */
    private static void replace(List<String> fields, String name, String value) {
        for (int i = 0; i < fields.size(); i += 2) {
            if (fields.get(i).equalsIgnoreCase(name)) {
                fields.set(i + 1, value);
                return;
            }
        }
        add(fields, name, value);
    }

    private static void remove(List<String> fields, String name) {
        for (int i = fields.size() - 2; i >= 0; i -= 2) {
            if (fields.get(i).equalsIgnoreCase(name)) {
                fields.remove(i + 1);
                fields.remove(i);
            }
        }
    }

    /**
     * The {@code Cookie} and {@code Cookie2} fields the handler's answer makes, in its order. The
     * program's own move out of {@code fields} and behind the handler's.
     */
    private List<String> cookies(CookieHandler cookies, String request, List<String> fields)
            throws IOException {
        Map<String, List<String>> shown = new HashMap<>();
        shown.put(request, Collections.singletonList(null));
        for (int i = 0; i < fields.size(); i += 2) {
            if (!isCookie(fields.get(i)) && !isSecret(fields.get(i))) {
                List<String> values = shown.get(fields.get(i));
                if (values == null) {
                    values = new ArrayList<>();
                    shown.put(fields.get(i), values);
                }
                values.add(fields.get(i + 1));
            }
        }
        Map<String, List<String>> answer =
                cookies.get(uri(), Collections.unmodifiableMap(shown));
        List<String> added = new ArrayList<>();
        for (Map.Entry<String, List<String>> field : answer.entrySet()) {
            if (!isCookie(field.getKey())) {
                continue;
            }
            StringJoiner joined = new StringJoiner("; ");
            joined.setEmptyValue("");
            boolean any = false;
            for (String value : field.getValue()) {
                // What could end a line is left out.
                if (Grammar.isFieldValue(value)) {
                    joined.add(value);
                    any = true;
                }
            }
            if (any) {
                add(added, field.getKey(), joined.toString());
            }
        }
        moveBehind(added, fields, "Cookie");
        moveBehind(added, fields, "Cookie2");
        return added;
    }

    /** Appends the program's own value to the last field of this name, or makes one. */
    private void moveBehind(List<String> added, List<String> fields, String name) {
        String own = programs(name);
        if (own == null) {
            return;
        }
        remove(fields, name);
        for (int i = added.size() - 2; i >= 0; i -= 2) {
            if (added.get(i).equalsIgnoreCase(name)) {
                added.set(i + 1, added.get(i + 1) + ";" + own);
                return;
            }
        }
        add(added, name, own);
    }

    private static boolean isCookie(String name) {
        return name != null
                && (name.equalsIgnoreCase("Cookie") || name.equalsIgnoreCase("Cookie2"));
    }

    private void authenticate(List<String> fields) {
        // The program's own field goes as it is until it is refused.
        // After a redirect nothing goes ahead of a challenge (fixture UrlRequestFields).
        if (!redirected && programs("authorization") == null || server.fresh != null) {
            known.sendAhead(server, UrlCredentials.server(url));
            if (server.field != null) {
                replace(fields, "Authorization", server.field);
            }
        }
        if (via != null) {
            known.sendAhead(proxied, UrlCredentials.proxy(via.toString()));
            if (proxied.field != null) {
                add(fields, "Proxy-authorization", proxied.field);
            }
        }
    }

    /** Whether this answer is to be the connection's last. */
    private boolean asksToClose() {
        return !KEEP_ALIVE || programs("connection") != null;
    }

    /** {@code millis} as an HTTP date (RFC 9110, 5.6.7). */
    private static String httpDate(long millis) {
        var date = java.time.Instant.ofEpochMilli(millis).atOffset(java.time.ZoneOffset.UTC);
        String day = date.getDayOfWeek().name();
        String month = date.getMonth().name();
        return day.charAt(0) + day.substring(1, 3).toLowerCase(Locale.ROOT) + ", "
                + two(date.getDayOfMonth()) + " " + month.charAt(0)
                + month.substring(1, 3).toLowerCase(Locale.ROOT) + " " + date.getYear() + " "
                + two(date.getHour()) + ":" + two(date.getMinute()) + ":" + two(date.getSecond())
                + " GMT";
    }

    private static String two(int number) {
        return number < 10 ? "0" + number : Integer.toString(number);
    }

    private boolean streaming() {
        return chunkLength != -1 || fixedContentLength != -1 || fixedContentLengthLong != -1;
    }

    private boolean expectsContinue() {
        return "100-continue".equalsIgnoreCase(programs("expect"));
    }

    /**
     * A {@code GET} becomes a {@code POST}. In a streaming mode the head goes out now; else the
     * body is kept, and what is written after the request has gone is not sent.
     */
    @Override
    public OutputStream getOutputStream() throws IOException {
        exchange.lock();
        try {
            tried = true;
            checkOutput();
            if (method.equals("TRACE")) {
                throw new ProtocolException("HTTP method TRACE doesn't support output");
            }
            if (failure != null) {
                throw again(failure);
            }
            if (head != null) {
                throw new ProtocolException("Cannot write output after reading input.");
            }
            if (method.equals("GET")) {
                method = "POST";
            }
            connect();
            if (!streaming()) {
                if (kept == null) {
                    kept = new Kept();
                }
                return kept;
            }
            if (upload == null) {
                startUpload();
            }
            return upload;
        } finally {
            exchange.unlock();
        }
    }

    private void checkOutput() throws ProtocolException {
        if (!getDoOutput()) {
            throw new ProtocolException(
                    "cannot write to a URLConnection if doOutput=false - call setDoOutput(true)");
        }
    }

    private void startUpload() throws IOException {
        long length = chunkLength != -1 ? -1
                : fixedContentLengthLong != -1 ? fixedContentLengthLong : fixedContentLength;
        int seen = disconnects;
        Connection used = held();
        if (used == null) {
            used = open(false);
        }
        try {
            byte[] request = requestHead(true, length);
            // A connection that ended while it waited has had nothing of this request.
            if (!used.ask()) {
                drop(used);
                used = open(true);
                used.ask();
            }
            used.write(request, 0, request.length);
        } catch (IOException | RuntimeException failed) {
            drop(used);
            throw failed;
        }
        upload = new Upload(used, length, chunkLength, seen);
        if (expectsContinue()) {
            awaitContinue(upload);
        }
    }

    /**
     * Holds the body of a streamed request back until the server asks for it or the wait is over.
     * A final answer refuses the body, and ends the connection, as does every failure.
     */
    private void awaitContinue(Upload waiting) throws IOException {
        Connection used = waiting.used;
        AnswerReader reader = new AnswerReader(used);
        try {
            AnswerReader.Head early = early(waiting, reader);
            if (early == null || early.status < 200) {
                return;
            }
            accept(used, reader, early, false, waiting.seen);
        } catch (IOException failed) {
            drop(used);
            if (disconnects != waiting.seen) {
                failure = new SocketException("Socket closed");
                throw failure;
            }
            // What does not begin with a status line refuses the body too, and has no code.
            unreadable = failed instanceof Malformed && !reader.statusRead();
            failure = unreadable ? new ProtocolException("Server rejected operation") : failed;
            throw failure;
        }
        drop(used);
        hasBody = false;
        waiting.closed = true;
        rejected = new ProtocolException("Server rejected operation");
        throw rejected;
    }

    /**
     * The first head other than a further interim one, or null if the body is to go without one:
     * when the time is up, or the stream ends inside the first head. What was read of a head by
     * then is lost, and its connection is not kept.
     */
    private AnswerReader.Head early(Upload waiting, AnswerReader reader) throws IOException {
        Connection used = waiting.used;
        int limit = getReadTimeout();
        AnswerReader.Head early = null;
        try {
            if (!used.awaitAnswer(limit > 0 ? Math.min(limit, CONTINUE_AFTER) : CONTINUE_AFTER)) {
                throw endOfFile();
            }
            waiting.cut = true;
            do {
                early = reader.readHead();
            } while (early.status < 200 && early.status != 100 && early.status != 101);
            waiting.cut = false;
            return early;
        } catch (SocketTimeoutException silent) {
            return null;
        } catch (EOFException ended) {
            if (early != null) {
                throw endOfFile();
            }
            return null;
        }
    }

    private static SocketException endOfFile() {
        return new SocketException("Unexpected end of file from server");
    }

    /** The answer's head, the request being sent first if it was not. */
    private AnswerReader.Head answer() throws IOException {
        exchange.lock();
        try {
            tried = true;
            if (head != null) {
                return head;
            }
            if (incomplete) {
                throw new IOException("Incomplete output stream");
            }
            if (failure != null) {
                throw again(failure);
            }
            if (!getDoInput()) {
                throw new ProtocolException(
                        "Cannot read from URLConnection if doInput=false (call setDoInput(true))");
            }
            // A streaming mode asks for output, which is refused before anything connects.
            if (streaming() && !getDoOutput()) {
                checkOutput();
            }
            int seen = disconnects;
            try {
                connect();
                exchange(seen);
            } catch (IOException failed) {
                Connection used = held();
                if (used != null) {
                    drop(used);
                }
                if (disconnects != seen) {
                    failed = new SocketException("Socket closed");
                }
                // An unfinished body has said what later callers hear.
                if (failure == null) {
                    failure = failed;
                }
                throw failed;
            }
            return head;
        } finally {
            exchange.unlock();
        }
    }

    /** Sends the request, and again as long as the answer asks for it and it can be sent. */
    private void exchange(int seen) throws IOException {
        for (long sent = 1;; sent++) {
            send(seen);
            CookieHandler cookies = CookieHandler.getDefault();
            if (cookies != null) {
                cookies.put(uri(), headerFields(head));
            }
            if (responseCode != HTTP_PROXY_AUTH) {
                known.accepted(proxied);
                if (responseCode != HTTP_UNAUTHORIZED) {
                    known.accepted(server);
                }
            }
            // A streamed body cannot be sent again.
            if (upload != null) {
                return;
            }
            boolean challenged = authenticates();
            URL next = null;
            if (!challenged) {
                try {
                    next = redirection();
                } catch (MalformedURLException bad) {
                    // The redirect's own answer stands, and its body's getter says why.
                    unfollowed = bad;
                    return;
                }
            }
            if (!challenged && next == null) {
                return;
            }
            if (sent >= MOST_REQUESTS) {
                if (responseCode == HTTP_PROXY_AUTH) {
                    return;
                }
                ProtocolException over = new ProtocolException(
                        "Server redirected too many times (" + MOST_REQUESTS + ")");
                if (challenged) {
                    unfollowed = over;
                    return;
                }
                head = null;
                throw over;
            }
            close(reply.used);
            if (next != null) {
                follow(next);
            }
            head = null;
            reply = null;
            responseHeaders = null;
            responseCode = -1;
            responseMessage = null;
            if (disconnects != seen) {
                throw new SocketException("Socket closed");
            }
        }
    }

    /** Whether there are credentials for a Basic challenge of this answer. */
    private boolean authenticates() {
        boolean proxy = responseCode == HTTP_PROXY_AUTH && via != null;
        if (!proxy && responseCode != HTTP_UNAUTHORIZED) {
            return false;
        }
        String name = proxy ? "Proxy-Authenticate" : "WWW-Authenticate";
        for (int i = 0; i < head.names.size(); i++) {
            String challenge = head.values.get(i);
            if (head.names.get(i).equalsIgnoreCase(name) && Authentication.isBasic(challenge)) {
                return proxy
                        ? known.answer(own, proxied, UrlCredentials.proxy(via.toString()),
                                challenge, via.getHostString(), via.getPort(), url)
                        : known.answer(own, server, UrlCredentials.server(url), challenge,
                                url.getHost(), port(), url);
            }
        }
        return false;
    }

    /**
     * Where this answer redirects to and is followed: {@code 300} to {@code 303} and {@code 307}
     * within the same protocol. {@code 305} would let a server name the proxy.
     */
    private URL redirection() throws IOException {
        boolean redirects = responseCode >= HTTP_MULT_CHOICE && responseCode <= HTTP_SEE_OTHER
                || responseCode == 307;
        if (!redirects || !getInstanceFollowRedirects()) {
            return null;
        }
        String location = field(head, "Location");
        if (location == null) {
            return null;
        }
        // One with a scheme stands alone, and else it is read against this URL.
        URL next;
        try {
            next = new URL(location);
        } catch (MalformedURLException relative) {
            next = new URL(url, location);
        }
        return next.getProtocol().equals(url.getProtocol()) ? next : null;
    }

    /**
     * A {@code POST} becomes a {@code GET} without the program's fields, except after a
     * {@code 307}. Another host or port gets no credentials and no cookies of the program's.
     */
    private void follow(URL next) {
        if (method.equals("POST") && responseCode != 307) {
            method = "GET";
            kept = null;
            left = null;
        } else if (left != null && (!next.getHost().equalsIgnoreCase(url.getHost())
                || effectivePort(next) != effectivePort(url))) {
            left.add("authorization");
            left.add("cookie");
            left.add("cookie2");
            left.add("proxy-authorization");
        }
        url = next;
        redirected = true;
        server.field = null;
        server.fresh = null;
    }

    private static int effectivePort(URL url) {
        return url.getPort() < 0 ? 80 : url.getPort();
    }

    private void send(int seen) throws IOException {
        if (upload == null && streaming()) {
            getOutputStream();
        }
        if (upload != null) {
            Connection used = upload.used;
            upload.finish();
            if (!used.awaitAnswer(getReadTimeout())) {
                throw endOfFile();
            }
            AnswerReader reader = new AnswerReader(used);
            try {
                receive(used, reader, !asksToClose() && !upload.cut, upload.seen);
            } catch (EOFException ended) {
                // As a stream that ended before its first byte.
                if (reader.statusRead()) {
                    throw ended;
                }
                throw endOfFile();
            }
            return;
        }
        byte[] body = kept == null ? null : kept.toByteArray();
        byte[] request = null;
        int limit = getReadTimeout();
        Connection used;
        AnswerReader reader;
        boolean keep = !asksToClose();
        // A GET or HEAD that gets no byte of an answer is sent once more.
        for (boolean again = false;;) {
            used = held();
            if (used == null) {
                used = open(again);
            }
            // Once, so that the cookie handler is asked once.
            if (request == null) {
                request = requestHead(body != null, body == null ? 0 : body.length);
            }
            reader = new AnswerReader(used);
            boolean begun = false;
            // False when bytes or the end came before anything was asked.
            if (used.ask()) {
                try {
                    used.write(request, 0, request.length);
                    // A kept body does not wait for 100 Continue (fixture UrlHttpContinue).
                    if (body != null) {
                        used.write(body, 0, body.length);
                    }
                    begun = used.awaitAnswer(limit);
                    if (begun) {
                        used.readLimit(limit);
                    }
                } catch (SocketTimeoutException late) {
                    throw late;
                } catch (IOException ignored) {
                    // As an answer that never began.
                }
            }
            if (begun) {
                break;
            }
            drop(used);
            if (disconnects != seen || again
                    || !method.equals("GET") && !method.equals("HEAD")) {
                throw endOfFile();
            }
            again = true;
        }
        receive(used, reader, keep, seen);
    }

    /** Reads up to the final head. */
    private void receive(Connection used, AnswerReader reader, boolean keep, int seen)
            throws IOException {
        try {
            AnswerReader.Head answer = reader.readHead();
            while (answer.status < 200) {
                if (answer.status == 101) {
                    throw new ProtocolException("Unexpected 101 response from server");
                }
                answer = reader.readHead();
            }
            accept(used, reader, answer, keep, seen);
        } catch (Malformed refused) {
            unreadable = !reader.statusRead();
            throw new IOException(unreadable ? "Invalid Http response" : refused.getMessage());
        }
    }

    private void accept(Connection used, AnswerReader reader, AnswerReader.Head answer,
            boolean keep, int seen) throws IOException {
        AnswerReader.Body body = reader.body(answer, method);
        head = answer;
        used.idleMillis = idleMillis(answer);
        responseCode = answer.status;
        responseMessage = message(answer.line);
        reply = new Reply(used, body, keep && used.idleMillis > 0 && mayKeep(answer), seen);
        // A streamed body cannot be sent again, so such an answer is given up.
        boolean retry = upload != null && retryReason() != null;
        hasBody = !body.isEnded() && !retry;
        if (retry) {
            drop(used);
        } else if (!hasBody) {
            giveBack(used, reply.keep);
        }
    }

    /**
     * How long the connection of this answer may stay idle: the {@code timeout} of its
     * {@code Keep-Alive} field, which counts when {@code Connection} names it, or else the
     * property's time. 0 means that it is not kept.
     */
    private int idleMillis(AnswerReader.Head answer) {
        long seconds = via != null ? PROXY_IDLE : SERVER_IDLE;
        String field = saysKeepAlive(answer) ? field(answer, "Keep-Alive") : null;
        if (field != null) {
            for (String part : Grammar.split(field, ',')) {
                String element = part.strip();
                if (element.regionMatches(true, 0, "timeout=", 0, 8)) {
                    try {
                        long stated = Long.parseLong(element.substring(8));
                        seconds = stated < 0 ? seconds : stated;
                    } catch (NumberFormatException ignored) {
                        // As if the server had stated none.
                    }
                }
            }
        }
        return (int) (Math.max(Math.min(seconds, Integer.MAX_VALUE / 1000), 0) * 1000);
    }

    /** Why a streamed request would have to be sent again, or null. */
    private String retryReason() {
        String what = switch (responseCode) {
            case HTTP_UNAUTHORIZED -> "server authentication";
            case HTTP_PROXY_AUTH -> "proxy authentication";
            case HTTP_MULT_CHOICE, HTTP_MOVED_PERM, HTTP_MOVED_TEMP, HTTP_SEE_OTHER,
                    HTTP_USE_PROXY, 307 -> getInstanceFollowRedirects() ? "redirection" : null;
            default -> null;
        };
        return what == null ? null : "cannot retry due to " + what + ", in streaming mode";
    }

    /** An HTTP/1.0 connection is kept only when the server says so. */
    private static boolean mayKeep(AnswerReader.Head answer) {
        return answer.keep && (!answer.old || saysKeepAlive(answer));
    }

    private static boolean saysKeepAlive(AnswerReader.Head answer) {
        for (int i = 0; i < answer.names.size(); i++) {
            if (answer.names.get(i).equalsIgnoreCase("connection")
                    && Grammar.hasElement(answer.values.get(i), "keep-alive")) {
                return true;
            }
        }
        return false;
    }

    /** The reason of a status line, or null. */
    private static String message(String line) {
        int to = line.length();
        while (to > 0 && Grammar.isBlank(line.charAt(to - 1))) {
            to--;
        }
        return to > 13 ? line.substring(13, to) : null;
    }

    /** A kept failure as each later caller gets it. */
    private static IOException again(IOException first) {
        String text = first.getMessage();
        IOException copy = switch (first) {
            case SocketTimeoutException late -> new SocketTimeoutException(text);
            case ConnectException unreached -> new ConnectException(text);
            case SocketException socket -> new SocketException(text);
            case ProtocolException protocol -> new ProtocolException(text);
            case UnknownHostException unknown -> new UnknownHostException(text);
            default -> new IOException(text);
        };
        copy.initCause(first);
        return copy;
    }

    /** An error status is refused here, with its first refusal as the cause of later ones. */
    @Override
    public InputStream getInputStream() throws IOException {
        boolean before = head != null;
        answer();
        if (unfollowed != null) {
            throw unfollowed;
        }
        if (rejected != null) {
            ProtocolException again = new ProtocolException(rejected.getMessage());
            again.initCause(rejected);
            throw again;
        }
        String reason = upload == null ? null : retryReason();
        if (reason != null) {
            String location = responseCode >= 400 ? null : getHeaderField("Location");
            throw new HttpRetryException(reason, responseCode, location);
        }
        if (responseCode >= 400) {
            IOException thrown = refusal(responseCode);
            if (before || refused) {
                thrown.initCause(refusal(responseCode));
            }
            refused = true;
            throw thrown;
        }
        return reply;
    }

    private IOException refusal(int status) {
        return status == 404 || status == 410
                ? new FileNotFoundException(url.toString())
                : new IOException("Server returned HTTP response code: " + status + " for URL: "
                        + url);
    }

    @Override
    public String getResponseMessage() throws IOException {
        getResponseCode();
        return responseMessage;
    }

    @Override
    public InputStream getErrorStream() {
        return head != null && responseCode >= 400 && hasBody ? reply : null;
    }

    @Override
    public int getResponseCode() throws IOException {
        try {
            answer();
        } catch (IOException failed) {
            // No code can be discerned from an answer without a status line.
            if (!unreadable) {
                throw failed;
            }
        }
        return responseCode;
    }

    // The answer's fields, which the getters of URLConnection read.

    private AnswerReader.Head answerOrNull() {
        try {
            return answer();
        } catch (IOException failed) {
            return null;
        }
    }

    @Override
    public String getHeaderField(String name) {
        AnswerReader.Head answer = answerOrNull();
        if (answer == null) {
            return null;
        }
        return name == null ? statusLine(answer) : field(answer, name);
    }

    /** The last value of the field of this name, or null. */
    private static String field(AnswerReader.Head answer, String name) {
        for (int i = answer.names.size() - 1; i >= 0; i--) {
            if (answer.names.get(i).equalsIgnoreCase(name)) {
                return answer.values.get(i);
            }
        }
        return null;
    }

    private static String statusLine(AnswerReader.Head answer) {
        String line = answer.line;
        int to = line.length();
        while (to > 0 && Grammar.isBlank(line.charAt(to - 1))) {
            to--;
        }
        return line.substring(0, to);
    }

    @Override
    public String getHeaderField(int n) {
        AnswerReader.Head answer = answerOrNull();
        if (answer == null || n < 0 || n > answer.values.size()) {
            return null;
        }
        return n == 0 ? statusLine(answer) : answer.values.get(n - 1);
    }

    @Override
    public String getHeaderFieldKey(int n) {
        AnswerReader.Head answer = answerOrNull();
        return answer == null || n < 1 || n > answer.names.size() ? null : answer.names.get(n - 1);
    }

    /** The status line under {@code null}, and each spelling of a name under its own key. */
    @Override
    public Map<String, List<String>> getHeaderFields() {
        AnswerReader.Head answer = answerOrNull();
        if (answer == null) {
            return Collections.emptyMap();
        }
        return headerFields(answer);
    }

    private Map<String, List<String>> headerFields(AnswerReader.Head answer) {
        if (responseHeaders == null) {
            Map<String, List<String>> all = new HashMap<>();
            all.put(null, new ArrayList<>(List.of(statusLine(answer))));
            for (int i = 0; i < answer.names.size(); i++) {
                String name = answer.names.get(i);
                List<String> values = all.get(name);
                if (values == null) {
                    values = new ArrayList<>();
                    all.put(name, values);
                }
                values.add(answer.values.get(i));
            }
            Map<String, List<String>> fixed = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> entry : all.entrySet()) {
                fixed.put(entry.getKey(), Collections.unmodifiableList(entry.getValue()));
            }
            responseHeaders = Collections.unmodifiableMap(fixed);
        }
        return responseHeaders;
    }

    /** A body that is sent with the request; what is written once it is closed is dropped. */
    private static final class Kept extends ByteArrayOutputStream {
        private boolean closed;

        @Override
        public synchronized void write(int b) {
            if (!closed) {
                super.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            if (!closed) {
                super.write(b, off, len);
            }
        }

        @Override
        public synchronized void close() {
            closed = true;
        }
    }

    /** A body that goes out as it is written, in chunks or of the length that was set. */
    private final class Upload extends OutputStream {
        private final Connection used;
        private final int seen;
        /** The bytes still to be written of a set length, or -1 for chunks. */
        private long left;
        private final byte[] chunk;
        private int filled;
        private boolean closed;
        private String error;
        /** Whether a head was read in part while the body waited. */
        private boolean cut;

        Upload(Connection used, long length, int chunkSize, int seen) {
            this.used = used;
            this.seen = seen;
            left = length;
            chunk = length < 0 ? new byte[payload(chunkSize)] : null;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            if (error != null) {
                throw new IOException(error);
            }
            if (closed) {
                throw new IOException("Stream is closed");
            }
            if (chunk == null) {
                if (len > left) {
                    error = "too many bytes written";
                    throw new IOException(error);
                }
                used.write(b, off, len);
                left -= len;
                return;
            }
            while (len > 0) {
                int count = Math.min(len, chunk.length - filled);
                System.arraycopy(b, off, chunk, filled, count);
                filled += count;
                off += count;
                len -= count;
                if (filled == chunk.length) {
                    send();
                }
            }
        }

        /** Sends what has been gathered as one chunk. */
        private void send() throws IOException {
            if (filled == 0) {
                return;
            }
            byte[] size = (Integer.toHexString(filled) + "\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] piece = new byte[size.length + filled + 2];
            System.arraycopy(size, 0, piece, 0, size.length);
            System.arraycopy(chunk, 0, piece, size.length, filled);
            piece[piece.length - 2] = '\r';
            piece[piece.length - 1] = '\n';
            filled = 0;
            used.write(piece, 0, piece.length);
        }

        @Override
        public void flush() throws IOException {
            if (chunk != null && !closed) {
                send();
            }
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            if (chunk != null) {
                send();
                byte[] last = "0\r\n\r\n".getBytes(StandardCharsets.UTF_8);
                used.write(last, 0, last.length);
            } else if (left > 0) {
                incomplete = true;
                drop(used);
                throw new IOException("insufficient data written");
            }
        }

        /** Ends the body before the answer is read. */
        void finish() throws IOException {
            close();
            if (chunk == null && left > 0) {
                throw new IOException("Incomplete output stream");
            }
        }
    }

    /**
     * The bytes of one chunk of {@code size} with its frame; a size too small for any takes the
     * ordinary one (probe `UcPost`).
     */
    private static int payload(int size) {
        int most = size - 5;
        while (most > 0 && most + Integer.toHexString(most).length() + 4 > size) {
            most--;
        }
        return most > 0 ? Math.min(most, 1 << 20) : 4089;
    }

    /** The body of the answer. */
    private final class Reply extends InputStream {
        private final Connection used;
        private final AnswerReader.Body body;
        private final boolean keep;
        /** The count of disconnects when the request went out. */
        private final int seen;
        private final ReentrantLock reading = new ReentrantLock();
        private boolean closed;
        private boolean ended;
        private IOException broken;

        Reply(Connection used, AnswerReader.Body body, boolean keep, int seen) {
            this.used = used;
            this.body = body;
            this.keep = keep;
            this.seen = seen;
            ended = body.isEnded();
        }

        /** Whether a disconnect took the connection with a part of the body still to come. */
        private boolean cut() {
            return disconnects != seen;
        }

        private static IOException streamClosed() {
            return new IOException("stream is closed");
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            while (count == 0) {
                count = read(one, 0, 1);
            }
            return count < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            reading.lock();
            try {
                if (closed) {
                    throw streamClosed();
                }
                if (len == 0) {
                    return 0;
                }
                if (ended) {
                    return -1;
                }
                if (broken != null) {
                    throw new IOException(broken.getMessage());
                }
                if (cut()) {
                    throw streamClosed();
                }
                int count;
                try {
                    used.readLimit(getReadTimeout());
                    count = body.read(b, off, len);
                } catch (SocketTimeoutException late) {
                    // A chunk's frame may have been read in part.
                    if (body.isChunked()) {
                        broken = late;
                        drop(used);
                    }
                    throw late;
                } catch (IOException failed) {
                    if (cut()) {
                        throw streamClosed();
                    }
                    broken = failed instanceof Malformed
                            ? failed : new IOException("Premature EOF", failed);
                    drop(used);
                    throw new IOException(broken.getMessage());
                }
                // A closed socket reads like the end of a body that has no stated length.
                if (count < 0 && cut()) {
                    throw streamClosed();
                }
                if (count < 0 || body.isEnded()) {
                    ended = true;
                    giveBack(used, keep);
                }
                return count;
            } finally {
                reading.unlock();
            }
        }

        @Override
        public int available() throws IOException {
            reading.lock();
            try {
                if (closed || ended || broken != null || cut() || body.isChunked()) {
                    return 0;
                }
                int ready = used.available();
                long left = body.remaining();
                return left < 0 ? ready : (int) Math.min(ready, left);
            } finally {
                reading.unlock();
            }
        }

        /**
         * Keeps the connection if the rest of the body can be read away: at once when it has
         * arrived, and else on a thread of its own.
         */
        @Override
        public void close() throws IOException {
            reading.lock();
            try {
                if (closed) {
                    return;
                }
                closed = true;
                if (ended || broken != null || cut()) {
                    return;
                }
                long left = body.remaining();
                if (!keep || left > MOST_DRAINED) {
                    drop(used);
                } else if (left >= 0 && left <= used.available()) {
                    drain();
                } else {
                    Thread.ofVirtual().start(this::drain);
                }
            } finally {
                reading.unlock();
            }
        }

        private void drain() {
            byte[] piece = new byte[4096];
            try {
                used.bound(DRAIN_LIMIT, MOST_DRAINED);
                while (!body.isEnded() && body.read(piece) >= 0) {
                    // Only the end matters.
                }
            } catch (IOException failed) {
                drop(used);
                return;
            }
            giveBack(used, body.isEnded());
        }
    }
}
