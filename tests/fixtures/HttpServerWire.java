import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpHandlers;
import com.sun.net.httpserver.HttpServer;

/**
 * A client on a plain socket that sends exact bytes to a server and prints the exact answer. The
 * client ends its sending side after the request, so the server answers what it has and closes,
 * and a connection that is kept shows as a second answer. With the argument {@code strict} it
 * sends the requests that this server refuses.
 */
public class HttpServerWire {
    static int port;
    static final List<String> LOG = new ArrayList<>();

    static void log(String line) {
        synchronized (LOG) {
            LOG.add(line);
        }
    }

    static final Object HANDLERS = new Object();
    static int running;

    /** A context whose requests are counted while its filters and handler run. */
    static HttpContext context(HttpServer server, String path, HttpHandler handler) {
        HttpContext context = handler == null ? server.createContext(path)
                : server.createContext(path, handler);
        context.getFilters().add(new Filter() {
            public String description() {
                return "counts";
            }

            public void doFilter(HttpExchange e, Chain chain) throws IOException {
                synchronized (HANDLERS) {
                    running++;
                }
                try {
                    chain.doFilter(e);
                } finally {
                    synchronized (HANDLERS) {
                        running--;
                        HANDLERS.notifyAll();
                    }
                }
            }
        });
        return context;
    }

    /** Waits for the handlers, which may still be logging when the connection has ended. */
    static void settle() {
        synchronized (HANDLERS) {
            while (running > 0) {
                try {
                    HANDLERS.wait();
                } catch (InterruptedException interrupted) {
                    throw new IllegalStateException(interrupted);
                }
            }
        }
    }

    static String escaped(String text) {
        // A 100 is compared by its status line (fixture HttpServerMessages).
        return text.replace("100 Continue\r\nContent-Length: 0\r\n", "100 Continue\r\n")
                .replaceAll("Date: [^\r]*", "Date: D").replace("\r", "\\r").replace("\n", "\\n\n  ");
    }

    static String exchange(String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.shutdownOutput();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            InputStream in = socket.getInputStream();
            byte[] buffer = new byte[4096];
            String end = "<closed>";
            try {
                for (int n; (n = in.read(buffer)) > 0;) {
                    all.write(buffer, 0, n);
                }
            } catch (IOException failed) {
                end = "<" + failed.getMessage() + ">";
            }
            return all.toString(StandardCharsets.ISO_8859_1) + end;
        }
    }

    static void send(String label, String request) throws IOException {
        System.out.println("== " + label);
        String answer = exchange(request);
        if (answer.length() > 1200) {
            answer = answer.substring(0, 300) + "...[" + answer.length() + "]..."
                    + answer.substring(answer.length() - 120);
        }
        System.out.println("  " + escaped(answer));
        settle();
        synchronized (LOG) {
            LOG.forEach(line -> System.out.println("  handler: " + line));
            LOG.clear();
        }
    }

    static final String H = "Host: x\r\n";
    static final String NEXT = "GET /ok HTTP/1.1\r\nHost: x\r\n\r\n";

    static void get(String path) throws IOException {
        send("GET " + path, "GET " + path + " HTTP/1.1\r\n" + H + "\r\n" + NEXT);
    }

    static void post(String label, String path, String headers, String body) throws IOException {
        send(label, "POST " + path + " HTTP/1.1\r\n" + H + headers + "\r\n" + body + NEXT);
    }

    static String query(HttpExchange e, String key, String fallback) {
        String query = e.getRequestURI().getRawQuery();
        if (query != null) {
            for (String part : query.split("&")) {
                if (part.startsWith(key + "=")) {
                    return part.substring(key.length() + 1);
                }
            }
        }
        return fallback;
    }

    static void text(HttpExchange e, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        e.sendResponseHeaders(200, bytes.length);
        e.getResponseBody().write(bytes);
        e.close();
    }

    static String failure(IOException failed) {
        return "IOException " + failed.getMessage();
    }

    static void contexts(HttpServer server) {
        context(server, "/ok", e -> text(e, "ok"));
        context(server, "/echo", e -> {
            byte[] body = e.getRequestBody().readAllBytes();
            text(e, e.getRequestMethod() + " " + e.getRequestURI() + " " + e.getProtocol() + " "
                    + e.getHttpContext().getPath() + "\n" + new TreeMap<>(e.getRequestHeaders())
                    + "\npath=" + e.getRequestURI().getPath() + " body="
                    + new String(body, StandardCharsets.ISO_8859_1));
        });
        context(server, "/echo/deeper/", e -> text(e, "deeper"));
        context(server, "/len", e -> {
            int declared = Integer.parseInt(query(e, "d", "5"));
            int written = Integer.parseInt(query(e, "w", "5"));
            int code = Integer.parseInt(query(e, "c", "200"));
            if (query(e, "h", null) != null) {
                e.getResponseHeaders().set(query(e, "h", ""), query(e, "v", ""));
            }
            e.sendResponseHeaders(code, declared);
            var out = e.getResponseBody();
            try {
                for (int i = 0; i < written; i++) {
                    out.write('a' + i % 26);
                }
                out.close();
            } catch (IOException failed) {
                log(failure(failed));
            }
            e.close();
        });
        context(server, "/short", e -> {
            e.sendResponseHeaders(200, 5);
            e.getResponseBody().write('a');
            try {
                e.getResponseBody().close();
            } catch (IOException failed) {
                log(failure(failed));
            }
        });
        context(server, "/throw", e -> {
            throw new RuntimeException("boom");
        });
        context(server, "/throwio", e -> {
            throw new IOException("boom");
        });
        context(server, "/throwerror", e -> {
            throw new AssertionError("boom");
        });
        context(server, "/throwafter", e -> {
            e.sendResponseHeaders(200, 10);
            e.getResponseBody().write("abc".getBytes());
            e.getResponseBody().flush();
            throw new RuntimeException("boom");
        });
        context(server, "/throwchunk", e -> {
            e.sendResponseHeaders(200, 0);
            e.getResponseBody().write("abc".getBytes());
            e.getResponseBody().flush();
            throw new RuntimeException("boom");
        });
        context(server, "/closeonly", HttpExchange::close);
        context(server, "/twice", e -> {
            e.sendResponseHeaders(200, -1);
            try {
                e.sendResponseHeaders(200, -1);
            } catch (IOException failed) {
                log(failure(failed));
            }
            e.close();
        });
        context(server, "/early", e -> {
            try {
                e.getResponseBody().write(1);
            } catch (IOException failed) {
                log(failure(failed));
            }
            try {
                e.getResponseBody().close();
            } catch (IOException failed) {
                log(failure(failed));
            }
            e.sendResponseHeaders(200, -1);
            try {
                e.getRequestBody().read();
            } catch (IOException failed) {
                log(failure(failed));
            }
            e.close();
        });
        context(server, "/chunk", e -> {
            e.sendResponseHeaders(200, 0);
            var out = e.getResponseBody();
            out.write("Hello, ".getBytes());
            out.flush();
            out.write('w');
            out.write("orld".getBytes());
            out.close();
            out.close();
            e.close();
        });
        context(server, "/big", e -> {
            int length = Integer.parseInt(query(e, "n", "9000"));
            boolean chunked = query(e, "c", "0").equals("1");
            e.sendResponseHeaders(200, chunked ? 0 : length);
            try (var out = e.getResponseBody()) {
                byte[] bytes = new byte[length];
                for (int i = 0; i < length; i++) {
                    bytes[i] = (byte) ('a' + i % 26);
                }
                out.write(bytes);
            }
        });
        context(server, "/ignore", e -> text(e, "ig"));
        context(server, "/part", e -> {
            InputStream in = e.getRequestBody();
            byte[] first = new byte[3];
            int n = in.readNBytes(first, 0, 3);
            in.close();
            try {
                in.read();
            } catch (IOException failed) {
                log(failure(failed));
            }
            text(e, new String(first, 0, n));
        });
        context(server, "/reads", e -> {
            InputStream in = e.getRequestBody();
            log("same " + (in == e.getRequestBody()));
            log("first " + in.read() + " skip " + in.skip(2) + " rest " + new String(in.readAllBytes())
                    + " end " + in.read() + " " + in.available());
            text(e, "read");
        });
        context(server, "/badbody", e -> {
            try {
                e.getRequestBody().readAllBytes();
                log("read it all");
            } catch (IOException failed) {
                log("failed");
            }
            e.close();
        });
        context(server, "/headers", e -> {
            Headers headers = e.getResponseHeaders();
            headers.add("X-b", "1");
            headers.add("x-B", "2");
            headers.add("Set-Cookie", "a");
            headers.add("content-type", "t");
            headers.add("Server", "s");
            headers.add("Cache-control", "no");
            headers.add("Location", "l");
            headers.add("ETag", "e");
            headers.add("empty", "");
            headers.add("latin", "\u00e9");
            headers.add("date", "never");
            text(e, "h");
        });
        context(server, "/streams", e -> {
            e.setStreams(new FilterInputStream(e.getRequestBody()) {
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = super.read(b, off, len);
                    for (int i = 0; i < n; i++) {
                        b[off + i] = (byte) Character.toUpperCase(b[off + i]);
                    }
                    return n;
                }
            }, null);
            e.setStreams(null, new FilterOutputStream(e.getResponseBody()) {
                public void write(int b) throws IOException {
                    super.write(b == 'A' ? '@' : b);
                }
            });
            byte[] in = e.getRequestBody().readAllBytes();
            e.sendResponseHeaders(200, in.length);
            e.getResponseBody().write(in);
            e.close();
        });

        var filtered = context(server, "/filtered", e -> {
            log("handler " + e.getAttribute("k") + " " + e.getRequestHeaders().get("added"));
            text(e, "f");
        });
        filtered.getFilters().add(new Filter() {
            public String description() {
                return "one";
            }

            public void doFilter(HttpExchange e, Chain chain) throws IOException {
                log("one before");
                e.setAttribute("k", "v");
                chain.doFilter(e);
                log("one after " + e.getResponseCode());
            }
        });
        filtered.getFilters().add(Filter.beforeHandler("b1", e -> log("b1")));
        filtered.getFilters().add(Filter.afterHandler("a1", e -> log("a1")));
        filtered.getFilters().add(Filter.afterHandler("a2", e -> log("a2")));
        filtered.getFilters().add(Filter.adaptRequest("ad", r -> r.with("added", List.of("yes"))));
        filtered.getFilters().add(Filter.beforeHandler("b2",
                e -> log("b2 " + e.getRequestMethod() + " " + e.getRequestURI() + " "
                        + e.getRequestHeaders().get("Added"))));
        context(server, "/stopped", e -> text(e, "no")).getFilters()
                .add(Filter.beforeHandler("s", e -> {
                    try {
                        e.sendResponseHeaders(403, -1);
                    } catch (IOException failed) {
                        log(failure(failed));
                    }
                    e.close();
                }));

        var secret = context(server, "/auth", e -> {
            var principal = e.getPrincipal();
            text(e, principal.getUsername() + " of " + principal.getRealm());
        });
        secret.setAuthenticator(new BasicAuthenticator("my \\\"realm\\\"", StandardCharsets.UTF_8) {
            public boolean checkCredentials(String user, String password) {
                log("check [" + user + "] [" + password + "]");
                return password.equals("secret") || password.equals("s:e");
            }
        });
        secret.getFilters().add(Filter.beforeHandler("before auth", e -> log("filter " + e.getPrincipal())));

        context(server, "/static/", HttpHandlers.of(201,
                Headers.of("Content-type", "text/x", "x-a", "1", "x-a", "2"), "h\u00e9llo"));
        context(server, "/empty", HttpHandlers.of(200, Headers.of(), ""));
        context(server, "/getonly", HttpHandlers.handleOrElse(
                r -> r.getRequestMethod().equals("GET"), e -> text(e, "got"),
                HttpHandlers.of(405, Headers.of("Allow", "GET"), "")));
    }

    static void requestLines() throws IOException {
        send("get", "GET /echo HTTP/1.1\r\n" + H + "\r\n");
        send("leading empty lines", "\r\n\r\nGET /ok HTTP/1.1\r\n" + H + "\r\n");
        for (String path : new String[] {"/echoes", "/echo/deeper/x", "/echo/deeper", "/echo/../ok",
                "/%65cho", "/echo%2Fx?a=%20", "http://x/echo?q=1", "/ok//x"}) {
            send(path, "GET " + path + " HTTP/1.1\r\n" + H + "\r\n");
        }
        send("two requests in one packet", "GET /ok HTTP/1.1\r\n" + H + "\r\n" + NEXT + NEXT);
        send("close", "GET /ok HTTP/1.1\r\n" + H + "Connection: close\r\n\r\n" + NEXT);
        send("Close", "GET /ok HTTP/1.1\r\n" + H + "Connection: Close\r\n\r\n" + NEXT);
        send("1.0", "GET /ok HTTP/1.0\r\n\r\n" + NEXT);
        send("1.0 keep-alive", "GET /ok HTTP/1.0\r\nConnection: Keep-Alive\r\n\r\n" + NEXT);
        send("1.0 of unknown length", "GET /chunk HTTP/1.0\r\nConnection: keep-alive\r\n\r\n" + NEXT);
        send("1.2", "GET /ok HTTP/1.2\r\n" + H + "\r\n");
        for (String request : new String[] {
                "GET /ok HTTP/1.1\r\n\r\n",
                "GET /ok HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n",
                "hello\r\n\r\n",
                "GET /ok\r\n\r\n",
                "GET\t/ok\tHTTP/1.1\r\n\r\n",
                "GET /o\u0001k HTTP/1.1\r\n" + H + "\r\n",
                "GET /%zz HTTP/1.1\r\n" + H + "\r\n",
                "GET /a{b HTTP/1.1\r\n" + H + "\r\n",
                "GET //other/ok HTTP/1.1\r\n" + H + "\r\n",
                "OPTIONS * HTTP/1.1\r\n" + H + "\r\n",
                "GET / HTTP/1.1\r\n" + H + "\r\n",
                "HEAD /none HTTP/1.1\r\n" + H + "\r\n",
                "GET /nohandler HTTP/1.1\r\n" + H + "\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "novalue\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + ": v\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "a b: v\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "a(b: v\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "a\tb: v\r\n\r\n",
                "GET /ok HTTP/1.1\r\n " + H + "\r\n",
                "POST /ok HTTP/1.1\r\n" + H + "Content-Length : 5\r\n\r\nhello",
                "GET /ok HTTP/1.1\r\n" + H + "X: a\rb\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "X: a\0b\r\n\r\n",
        }) {
            send(request, request + NEXT);
        }
        send("unfinished head", "GET /ok HT");
    }

    static void requestHeaders() throws IOException {
        send("header forms", "GET /echo HTTP/1.1\r\n" + H
                + "X-A:  b  \r\nx-a: c\r\nx-EMPTY:\r\nX-Tab:\t v\t\r\nX-hi: \u00e9\r\n\r\n");
        send("folded", "GET /echo HTTP/1.1\r\n" + H + "X-A: b\r\n  c\r\n\r\n");
        send("empty host", "GET /ok HTTP/1.1\r\nHost:\r\n\r\n");
        for (int fields : new int[] {200, 201}) {
            StringBuilder request = new StringBuilder("GET /ok HTTP/1.1\r\n" + H);
            for (int i = 1; i < fields; i++) {
                request.append("h").append(i).append(": v\r\n");
            }
            send(fields + " fields", request.append("\r\n").toString());
        }
        send("a long header", "GET /ok HTTP/1.1\r\n" + H + "X: " + "a".repeat(100_000) + "\r\n\r\n");
        send("a long name", "GET /ok HTTP/1.1\r\n" + H + "a".repeat(20_000) + ": v\r\n\r\n");
        send("a long target", "GET /ok?" + "a".repeat(100_000) + " HTTP/1.1\r\n" + H + "\r\n");
    }

    static void requestBodies() throws IOException {
        post("fixed body", "/echo", "Content-Length: 5\r\n", "hello");
        post("chunked body", "/echo", "Transfer-Encoding: chunked\r\n",
                "5\r\nhello\r\n6;ext=1\r\n world\r\n0\r\n\r\n");
        post("Chunked", "/echo", "Transfer-Encoding: Chunked\r\n", "A\r\n0123456789\r\n0\r\n\r\n");
        post("chunk extensions", "/echo", "Transfer-Encoding: chunked\r\n",
                "1;a\r\nh\r\n1;a=b;c=\"d;\\\"e\\\\\"\r\ne\r\n1;x=\"\"\r\nl\r\n2;a=b\r\nlo\r\n0;z=1\r\n\r\n");
        post("reads of a fixed body", "/reads", "Content-Length: 8\r\n", "abcdefgh");
        post("reads of chunks", "/reads", "Transfer-Encoding: chunked\r\n",
                "4\r\nabcd\r\n4\r\nefgh\r\n0\r\n\r\n");
        for (String body : new String[] {"zz\r\nhello\r\n0\r\n\r\n",
                "fffffffffffffffff\r\nhello\r\n0\r\n\r\n", "5\r\nhelloXX0\r\n\r\n", "5\r\nhel"}) {
            send("chunks " + escaped(body), "POST /badbody HTTP/1.1\r\n" + H
                    + "Transfer-Encoding: chunked\r\n\r\n" + body);
        }
        send("a body cut short", "POST /badbody HTTP/1.1\r\n" + H + "Content-Length: 50\r\n\r\nabc");
        for (String framing : new String[] {
                "Transfer-Encoding: gzip\r\n",
                "Transfer-Encoding: gzip, chunked\r\n",
                "Transfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n",
                "Content-Length: 3\r\nTransfer-Encoding: chunked\r\n",
                "Content-Length: 5\r\nContent-Length: 3\r\n",
                "Content-Length: 5\r\nContent-Length: 5\r\n",
                "Content-Length: 5, 5\r\n",
                "Content-Length: -1\r\n",
                "Content-Length: abc\r\n",
                "Content-Length: 99999999999999999999\r\n",
        }) {
            post(escaped(framing), "/echo", framing, "0\r\n\r\n");
        }
        post("unread body", "/ignore", "Content-Length: 5\r\n", "hello");
        post("unread chunks", "/ignore", "Transfer-Encoding: chunked\r\n", "5\r\nhello\r\n0\r\n\r\n");
        post("unread, just short of the drain limit", "/ignore", "Content-Length: 65535\r\n",
                "a".repeat(65535));
        post("unread, at the drain limit", "/ignore", "Content-Length: 65536\r\n", "a".repeat(65536));
        post("partly read", "/part", "Content-Length: 8\r\n", "abcdefgh");
        post("expect", "/echo", "Expect: 100-continue\r\nContent-Length: 5\r\n", "hello");
        post("Expect, unread", "/ignore", "Expect: 100-Continue\r\nContent-Length: 5\r\n", "hello");
        post("expect without a context", "/none", "Expect: 100-continue\r\nContent-Length: 5\r\n",
                "hello");
        post("another expectation", "/echo", "Expect: something\r\nContent-Length: 5\r\n", "hello");
        post("streams", "/streams", "Content-Length: 4\r\n", "aabb");
    }

    static void responses() throws IOException {
        for (String path : new String[] {"/len", "/len?d=0&w=2", "/len?d=-1&w=0", "/len?d=-1&w=1",
                "/len?d=5&w=5&h=Connection&v=close", "/len?h=content-length&v=99",
                "/len?d=-1&w=0&h=content-length&v=99", "/len?h=date&v=never",
                "/len?c=299", "/len?c=999", "/throw", "/throwio",
                "/throwerror", "/throwafter", "/throwchunk", "/closeonly", "/twice", "/early",
                "/chunk", "/headers", "/big?c=1", "/big", "/big?n=4096&c=1", "/big?n=20000"}) {
            get(path);
        }
        for (int code : new int[] {204, 304}) {
            for (String lengths : new String[] {"d=-1&w=0", "d=0&w=1", "d=5&w=1"}) {
                get("/len?c=" + code + "&" + lengths);
            }
        }
        for (String path : new String[] {"/ok", "/len?d=-1&w=0", "/len?d=0&w=0", "/len", "/chunk",
                "/len?d=-1&w=0&h=Content-length&v=42", "/static/", "/empty"}) {
            send("HEAD " + path, "HEAD " + path + " HTTP/1.1\r\n" + H + "\r\n" + NEXT);
        }
        int[] codes = {200, 201, 202, 203, 204, 205, 206, 207, 300, 301, 302, 303,
                304, 305, 307, 308, 400, 401, 402, 403, 404, 405, 406, 407, 408, 409, 410, 411, 412,
                413, 414, 415, 416, 418, 422, 429, 500, 501, 502, 503, 504, 505, 511, 599};
        System.out.println("== status lines");
        for (int code : codes) {
            String answer = exchange("GET /len?d=-1&w=0&c=" + code + " HTTP/1.0\r\n\r\n");
            System.out.println("  " + answer.substring(0, answer.indexOf('\r')));
        }
    }

    static void filtersAndAuthentication() throws IOException {
        get("/filtered");
        get("/stopped");
        String[] credentials = {null, "Basic dTpzZWNyZXQ=", "basic dTpzZWNyZXQ=", "Basic dTpiYWQ=",
                "Basic dTpzOmU=", "Basic dQ==", "Basic !!!", "Basic", "Basic ", "Bearer x",
                "Basic  dTpzZWNyZXQ=", "Basic dTpzZWNyZXQ", "Basic w6k6c2VjcmV0", "Basic OnNlY3JldA=="};
        for (String credential : credentials) {
            String header = credential == null ? "" : "Authorization: " + credential + "\r\n";
            send("auth " + credential, "GET /auth HTTP/1.1\r\n" + H + header + "\r\n" + NEXT);
        }
        post("auth with a body", "/auth", "Content-Length: 3\r\n", "abc");
        // A context matches the decoded path, so the authenticator of /auth applies.
        get("/%61uth");
        get("/static/x");
        get("/empty");
        get("/getonly");
        post("handleOrElse", "/getonly", "Content-Length: 3\r\n", "abc");
    }

    static String shown(String text) {
        return text.replace("\r", "\\r").replace("\n", "\\n");
    }

    /** Prints the status a request got and how many answers came. */
    static void refused(String label, String request) throws IOException {
        String answer = exchange(request);
        System.out.println(label + " -> " + answer.substring(0, answer.indexOf('\r')) + " answers "
                + (answer.split("HTTP/1.1 ", -1).length - 1));
        settle();
        synchronized (LOG) {
            LOG.clear();
        }
    }

    /** What RFC 9112 says to refuse, or warns about. */
    static void strict() throws IOException {
        String[] requests = {
                "GET /ok FOO\r\n" + H + "\r\n",
                "GET /ok http/1.1\r\n" + H + "\r\n",
                "GET /ok HTTP/1.0 x\r\n" + H + "\r\n",
                "GET /ok \r\n" + H + "\r\n",
                "GET /ok HTTP/1.1 \r\n" + H + "\r\n",
                " /ok HTTP/1.1\r\n" + H + "\r\n",
                "G(T /ok HTTP/1.1\r\n" + H + "\r\n",
                "POST /ok HTTP/1.1\r\n" + H + "Content-Length: +5\r\n\r\nhello",
                "POST /ok HTTP/1.1\r\n" + H + "Content-Length: 0\r\n 5\r\n\r\n",
                "POST /ok HTTP/1.1\r\n" + H + "Transfer-Encoding:\r\n chunked\r\n\r\n0\r\n\r\n",
                "GET /ok HTTP/1.1\r\nHost: a\r\n b\r\n\r\n",
                "POST /ok HTTP/1.0\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
        };
        for (String request : requests) {
            refused(escaped(request.substring(0, request.indexOf('\n') + 1)).trim(), request + NEXT);
        }
        // A line feed or a carriage return alone, wherever a line ends.
        for (String request : new String[] {
                "\nGET /ok HTTP/1.1\r\n" + H + "\r\n",
                "GET /ok HTTP/1.1\n" + H + "\r\n",
                "GET /ok HTTP/1.1\r\nHost: x\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "\n",
                "GET /ok HTTP/1.1\n\n",
                "GET /ok HTTP/1.1\r" + H + "\r\n",
                "GET /ok HTTP/1.1\r\nHost: x\rX: y\r\n\r\n",
                "GET /ok HTTP/1.1\r\n" + H + "\rX",
                "\rGET /ok HTTP/1.1\r\n" + H + "\r\n",
        }) {
            refused(shown(request), request);
        }
        for (String body : new String[] {
                "3\nabc\r\n0\r\n\r\n", "3\rabc\r\n0\r\n\r\n", "3\r\nabc\n0\r\n\r\n",
                "3\r\nabc\r0\r\n\r\n", "3\r\nabc\r\n0\n\r\n", "3\r\nabc\r\n0\r\n\n",
                "3\r\nabc\r\n0\r\nX: y\n\r\n", "3\r\nabc\r\n0\r\nX: y\rz\r\n\r\n",
                "3;a\nabc\r\n0\r\n\r\n",
        }) {
            refused(shown(body), "POST /badbody HTTP/1.1\r\n" + H
                    + "Transfer-Encoding: chunked\r\n\r\n" + body);
        }
        // What is no chunk extension by RFC 9112, 7.1.1.
        for (String size : new String[] {
                "3;", "3;=invalid", "3;a=", "3;a b", "3;a=b c", "3;a=\"x", "3;a=\"x\"y", "3;a=\"x\\",
                "3;a;", "3;a(b", "3;a=(", "3;;a", "3 ", "3 x", "3;a=b ", "3;\"a\"",
        }) {
            refused(shown(size), "POST /badbody HTTP/1.1\r\n" + H + "Transfer-Encoding: chunked\r\n\r\n"
                    + size + "\r\nabc\r\n0\r\n\r\n");
        }
        // Blanks around an extension's parts are part of the grammar.
        post("blanks in chunk extensions", "/echo", "Transfer-Encoding: chunked\r\n",
                "2 ; a = b ;c\t=\t\"d\"\r\nhi\r\n0 ;z\r\n\r\n");
        post("a handler that answers a malformed body", "/badreply", "Transfer-Encoding: chunked\r\n",
                "3;\r\nabc\r\n0\r\n\r\n");
        post("a malformed body nobody reads", "/ignore", "Transfer-Encoding: chunked\r\n",
                "3;\r\nabc\r\n0\r\n\r\n");
        for (String body : new String[] {"3\nabc\n0\n\n", "3\r\nabc\n0\r\n\r\n", "3 x\r\nabc\r\n0\r\n\r\n"}) {
            send("chunks " + escaped(body), "POST /badbody HTTP/1.1\r\n" + H
                    + "Transfer-Encoding: chunked\r\n\r\n" + body);
        }
        post("chunks with trailers", "/echo", "Transfer-Encoding: chunked\r\n",
                "5\r\nhello\r\n0\r\nX-T: 1\r\nX-U: 2\r\n\r\n");
        get("/split");
        get("/splitname");
        // The documentation closes the connection here, and the JVM leaves it open.
        get("/short");
    }

    public static void main(String[] args) throws IOException {
        // The JDK logs a warning for a length it ignores.
        Logger logger = Logger.getLogger("com.sun.net.httpserver");
        logger.setLevel(Level.OFF);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        contexts(server);
        context(server, "/nohandler", null);
        context(server, "/badreply", e -> {
            try {
                e.getRequestBody().readAllBytes();
            } catch (IOException failed) {
                log("read failed, code " + e.getResponseCode());
            }
            try {
                text(e, "handled");
            } catch (IOException failed) {
                log(failure(failed));
            }
        });
        context(server, "/split", e -> {
            e.getResponseHeaders().add("X-Fold", "a\r\n b");
            e.getResponseHeaders().add("X-Nul", "a\0b\u007fc");
            List<String> later = new ArrayList<>(List.of("ok"));
            e.getResponseHeaders().put("X-Later", later);
            later.add("1\r\nInjected: yes");
            later.add("\u010d\u010a2");
            e.getResponseHeaders().set("Transfer-Encoding", "gzip");
            text(e, "split");
        });
        context(server, "/splitname", e -> {
            e.getResponseHeaders().add("Content-Length: 99\u0020x", "v");
            try {
                text(e, "no");
            } catch (IOException failed) {
                log(failure(failed));
                e.close();
            }
        });
        server.start();
        if (args.length > 0) {
            strict();
        } else {
            requestLines();
            requestHeaders();
            requestBodies();
            responses();
            filtersAndAuthentication();
        }
        server.stop(0);
        System.out.println("stopped");
    }
}
