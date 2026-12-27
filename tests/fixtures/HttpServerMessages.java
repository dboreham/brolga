import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * One response for each request, and each request read as RFC 9110 and 9112 say. Every case
 * prints what came over the wire. A second request follows on the same connection, so its
 * answer shows whether the connection was kept.
 */
public class HttpServerMessages {
    static int port;
    static final StringBuilder LOG = new StringBuilder();

    static void log(String text) {
        synchronized (LOG) {
            LOG.append(' ').append(text);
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

    static final String NEXT = "GET /next HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n";

    static void send(String label, String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write((request + NEXT).getBytes(StandardCharsets.ISO_8859_1));
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try {
                socket.getInputStream().transferTo(all);
            } catch (IOException failed) {
                all.write("<reset>".getBytes());
            }
            String answer = all.toString(StandardCharsets.ISO_8859_1)
                    .replaceAll("Date: [^\r]*\r\n", "").replaceAll("<h1>.*?</h1>[^<]*?(?=HTTP|$)", "page")
                    .replace("\r\n", "|").replace("\t", "\\t");
            settle();
            synchronized (LOG) {
                System.out.println(label + " => " + answer + (LOG.length() > 0 ? " #" + LOG : ""));
                LOG.setLength(0);
            }
        }
    }

    static String get(String target) {
        return "GET " + target + " HTTP/1.1\r\nHost: x\r\n\r\n";
    }

    static String shown(String text) {
        return text.replace("\r\n", "|").replace("\t", "\\t").replace("\0", "\\0")
                .replace("\u007f", "\\x7f").replace("\1", "\\x01");
    }

    static void contexts(HttpServer server) {
        context(server, "/next", e -> {
            e.sendResponseHeaders(200, -1);
        });
        // ?code,length[,a Content-Length of the handler's]
        context(server, "/code", e -> {
            String[] query = e.getRequestURI().getQuery().split(",");
            if (query.length > 2) {
                e.getResponseHeaders().set("Content-Length", query[2]);
            }
            long length = Long.parseLong(query[1]);
            try {
                e.sendResponseHeaders(Integer.parseInt(query[0]), length);
            } catch (IOException refused) {
                log("refused, code " + e.getResponseCode());
                e.sendResponseHeaders(500, -1);
                return;
            }
            try {
                e.sendResponseHeaders(200, 3);
                log("second accepted");
            } catch (IOException second) {
                log("second refused");
            }
            if (length >= 0) {
                try {
                    e.getResponseBody().write("abc".getBytes());
                    e.getResponseBody().close();
                } catch (IOException bodiless) {
                    log("no body");
                }
            }
            e.close();
        });
        // Each part of the query is a Connection header line of the response.
        context(server, "/says", e -> {
            for (String line : e.getRequestURI().getQuery().split(";")) {
                e.getResponseHeaders().add("Connection", line);
            }
            e.sendResponseHeaders(200, -1);
        });
        context(server, "/echo", e -> {
            try {
                byte[] body = e.getRequestBody().readAllBytes();
                byte[] said = shown("x=" + e.getRequestHeaders().get("X") + " body="
                        + new String(body)).getBytes(StandardCharsets.ISO_8859_1);
                e.sendResponseHeaders(200, said.length);
                e.getResponseBody().write(said);
                e.close();
            } catch (IOException failed) {
                log("read failed");
                throw failed;
            }
        });
        // What a handler sees of the target: under "/", which an empty path reaches.
        HttpHandler shows = e -> {
            byte[] said = ("uri=" + e.getRequestURI() + " path=" + e.getRequestURI().getPath()
                    + " host=" + e.getRequestHeaders().get("Host")).getBytes(
                            StandardCharsets.ISO_8859_1);
            e.sendResponseHeaders(200, said.length);
            e.getResponseBody().write(said);
            e.close();
        };
        context(server, "/shown", shows);
        context(server, "/", shows);
        // Breaks lines behind the check the headers make, by a kept list and by an entry.
        context(server, "/behind", e -> {
            var headers = e.getResponseHeaders();
            headers.add("X-List", "a");
            headers.get("X-List").add("b\r\nEvil: 1");
            headers.get("X-List").add("c\nEvil: 2\rEvil: 3\r\n\r\nEvil");
            headers.add("X-Entry", "a");
            for (var entry : headers.entrySet()) {
                if (entry.getKey().equals("X-entry")) {
                    entry.setValue(java.util.List.of("d\r\nEvil: 4", "\u010d\u010a"));
                }
            }
            e.sendResponseHeaders(200, -1);
        });
        // Answers before anything reads the body.
        context(server, "/unread", e -> e.sendResponseHeaders(200, -1));
    }

    static void statusCodes() throws IOException {
        // Every class of code, and what no status line can hold.
        for (int code : new int[] {Integer.MIN_VALUE, -1, 0, 42, 99, 100, 101, 199, 200, 204, 205,
                299, 304, 399, 499, 599, 999, 1000, Integer.MAX_VALUE}) {
            for (int length : new int[] {-1, 3}) {
                send(code + " length " + length, get("/code?" + code + "," + length));
            }
        }
        for (int code : new int[] {100, 101, 200}) {
            send("1.0 " + code, "GET /code?" + code + ",-1 HTTP/1.0\r\nConnection: keep-alive\r\n\r\n");
        }
    }

    static void responseLengths() throws IOException {
        for (String method : new String[] {"GET", "HEAD", "CONNECT"}) {
            for (int code : new int[] {100, 200, 204, 205, 304, 404}) {
                send(method + " " + code + " with a length of the handler's",
                        method + " /code?" + code + ",-1,10 HTTP/1.1\r\nHost: x\r\n\r\n");
            }
        }
        send("HEAD with a length that is no number",
                "HEAD /code?200,-1,abc HTTP/1.1\r\nHost: x\r\n\r\n");
        send("304 with a length that is no number", get("/code?304,-1,abc"));
    }

    static void lists() throws IOException {
        for (String value : new String[] {"close", "keep-alive, close", "close, x", "x,close",
                "x , CLOSE ,", ",close", "closed", "x;close", "keep-alive"}) {
            send("Connection: " + value,
                    "GET /next HTTP/1.1\r\nHost: x\r\nConnection: " + value + "\r\n\r\n");
            send("1.0 Connection: " + value,
                    "GET /next HTTP/1.0\r\nConnection: " + value + "\r\n\r\n");
        }
        send("close on a second line",
                "GET /next HTTP/1.1\r\nHost: x\r\nConnection: x\r\nConnection: close\r\n\r\n");
        send("1.0 keep-alive on a second line",
                "GET /next HTTP/1.0\r\nConnection: x\r\nConnection: keep-alive\r\n\r\n");
        // The last four are judged by what goes out, where a fold or a control becomes a space.
        for (String lines : new String[] {"close", "x,%20close", "close,%20x", "x;close", "close;x",
                "x,%0D%0A%20close", "x,%0D%0A%09close", "close%00", "%01close"}) {
            send("response " + lines, get("/says?" + lines));
            send("response " + lines + " to 1.0 keep-alive",
                    "GET /says?" + lines + " HTTP/1.0\r\nConnection: keep-alive\r\n\r\n");
        }
        for (String expect : new String[] {"100-continue", "100-continue, x", "x, 100-Continue", "x",
                "x\r\nExpect: 100-continue"}) {
            send("Expect: " + shown(expect), "POST /echo HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\n"
                    + "Expect: " + expect + "\r\n\r\nhi");
        }
        send("1.0 Expect", "POST /echo HTTP/1.0\r\nContent-Length: 2\r\nExpect: 100-continue\r\n\r\nhi");
    }

    static void versions() throws IOException {
        for (String version : new String[] {"HTTP/0.0", "HTTP/0.9", "HTTP/1.1", "HTTP/1.9",
                "HTTP/2.0", "HTTP/3.0", "HTTP/9.9"}) {
            send(version, "GET /next " + version + "\r\nHost: x\r\nConnection: close\r\n\r\n");
        }
    }

    static String chunked(String path, String trailers) {
        return "POST " + path + " HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "2\r\nhi\r\n0\r\n" + trailers + "\r\n";
    }

    static void trailers() throws IOException {
        String[] trailers = {"T: 1\r\n", "T:\r\nU:\ta\tb\r\n", "Connection: close\r\n",
                "not-a-field\r\n", "T : 1\r\n", "T\t: 1\r\n", ": v\r\n", "a b: v\r\n", "a(b: v\r\n",
                " T: 1\r\n", "T: 1\r\n 2\r\n", "T: 1\r\n\t2\r\n", "Content-Length: 5\r\n",
                "content-length: 5\r\n", "Transfer-Encoding: chunked\r\n", "Host: y\r\n",
                "T: 1\r\nbad\r\n", "T: a\0b\r\n", "T: a\u007fb\r\n", "\1T: 1\r\n"};
        for (String trailer : trailers) {
            send("trailer " + shown(trailer), chunked("/echo", trailer));
        }
        // Nothing but the connection's end can tell of a trailer read after the answer.
        send("unread, a good trailer", chunked("/unread", "T: 1\r\n"));
        send("unread, a bad trailer", chunked("/unread", "not-a-field\r\n"));
    }

    /** Empty elements of the list mean nothing (RFC 9110, 5.6.1). */
    static void codings() throws IOException {
        for (String value : new String[] {", chunked", "chunked,", " ,chunked, ,",
                "chunked\r\nTransfer-Encoding:", "\r\nTransfer-Encoding: chunked",
                "", ",", "chunked, chunked", "gzip, , chunked", "chunked\r\nContent-Length: 2"}) {
            send("Transfer-Encoding: " + shown(value), "POST /echo HTTP/1.1\r\nHost: x\r\n"
                    + "Transfer-Encoding: " + value + "\r\n\r\n2\r\nhi\r\n0\r\n\r\n");
        }
    }

    static void folds() throws IOException {
        for (String field : new String[] {"X: a\r\n b", "X: a\r\n\tb", "X: a\r\n \t b",
                "X: a \t\r\n\t b\t", "X: a\tb\r\n\tc", "X:\r\n\tb", "X: a\r\n\t", "X: a\r\n\tb\r\n\tc",
                "X: a\tb"}) {
            send("field " + shown(field),
                    "GET /echo HTTP/1.1\r\nHost: x\r\n" + field + "\r\nConnection: close\r\n\r\n");
        }
    }

    /** Host = uri-host [ ":" port ] (RFC 9110, 7.2; RFC 3986, 3.2), one rule for 1.0 and 1.1. */
    static void hosts() throws IOException {
        for (String host : new String[] {
                // Names, and an empty value.
                "a", "A-1._~!$&'()*+;=z", "", "a%41", "%c3%a9", "a%", "a%4", "a%zz", "a%4g",
                // IPv4 addresses, and what is only a name.
                "1.2.3.4", "999.1.1.1", "01.2.3.4",
                // Ports.
                "a:", "a:80", "a:99999999999", ":80", "a:x", "a:-1", "a:8 0", "x:y:z", "a::1",
                // IPv6 addresses.
                "[::]", "[::1]", "[::1]:80", "[::1]:", "[1:2:3:4:5:6:7:8]", "[1:2:3:4:5:6:7::]",
                "[::2:3:4:5:6:7:8]", "[ABCD:ef01::]", "[::ffff:1.2.3.4]", "[1:2:3:4:5:6:1.2.3.4]",
                "[1:2:3:4:5::1.2.3.4]", "[]", "[:]", "[:::]", "[1]", "[1:2:3:4:5:6:7]",
                "[1:2:3:4:5:6:7:8:9]", "[1:2:3:4:5:6:7:8::]", "[1::2::3]", "[12345::]", "[g::]",
                "[:1::]", "[1::2:]", "[1.2.3.4]", "[1.2.3.4::]", "[::1.2.3.4:5]", "[::1.2.3]",
                "[::1.2.3.256]", "[::01.2.3.4]", "[::1.2.3.4.5]", "[1:2:3:4:5:6:7:1.2.3.4]",
                "[fe80::1%25eth0]",
                // IPvFuture.
                "[v1.a]", "[V1f.a:b;c]", "[v.a]", "[v1.]", "[v1]", "[vg.a]", "[v1.a/b]", "[v1.a,b]",
                // Brackets.
                "[::1", "::1]", "::1", "a]", "[::1]x", "[::1]]", "[[::1]]", "a[::1]",
                // What no name may hold.
                "a b", "a\tb", "a/b", "a?b", "a#b", "a@b", "a\\b", "a\"b", "a<b", "a>b", "a{b", "a}b",
                "a|b", "a^b", "a`b", "caf\u00e9", "a\u0080", "a,b", "a, b", "a,"}) {
            for (String version : new String[] {"1.1", "1.0"}) {
                String shown = shown(host).replace("\u00e9", "\\xe9").replace("\u0080", "\\x80");
                send(version + " Host [" + shown + "]",
                        "GET /next HTTP/" + version + "\r\nHost: " + host + "\r\n\r\n");
            }
        }
        send("1.0 without Host", "GET /next HTTP/1.0\r\n\r\n");
    }

    /** The authority of a target in absolute form is held to the same rule, without a comma. */
    static void targets() throws IOException {
        for (String target : new String[] {"http://h/next", "HTTPS://h:80/next", "ftp://h/next",
                "x:/next", "ftp:/next", "foo://:1/next", "http://[::1]:80/next", "http://a%41/next",
                "http://u@h/next", "http://u:p@h:1/next", "http://@h/next", "ftp://u@h/next",
                "http://h:bad/next", "http://h:1:2/next", "http://a,b/next", "http://caf\u00e9/next",
                "http://[fe80::1%25eth0]/next", "http://[broken/next", "http://a%zz/next",
                "http://a\\b/next", "http:/next", "https:/next", "http:///next", "http:////next",
                "http://:80/next", "http:next"}) {
            send("target " + target.replace("\u00e9", "\\xe9"),
                    "GET " + target + " HTTP/1.1\r\nHost: x\r\n\r\n");
        }
    }

    /** Every form a target can take (RFC 9112, 3.2), by the methods that have forms of their own. */
    static void forms() throws IOException {
        for (String target : new String[] {
                // Origin form.
                "/shown", "/shown?q=/x", "/shown#f", "/shown#", "/shown?q#f",
                // No leading slash.
                "shown", "shown/x", "?q", "#f", "a:", "urn:x", "http:shown", "mailto:a@b",
                // Absolute form: the path empty or not.
                "http://h", "http://h?q=1", "http://h:81", "http://h/shown", "http://h/shown#f",
                "http://h/shown#", "http://h#f", "HTTP://Other:90/shown", "ftp://h/shown",
                "x:/shown", "ftp:///shown", "foo://:1/shown", "http://[::1]/shown",
                // Asterisk and authority form.
                "*", "h:443", "1.2.3.4:443", "[::1]:443", "h:", ":443", "[::1]", "u@h:443",
                "h:443/x", "h:x"}) {
            for (String method : new String[] {"GET", "OPTIONS", "CONNECT"}) {
                send(method + " " + target,
                        method + " " + target + " HTTP/1.1\r\nHost: x\r\n\r\n");
            }
        }
        send("1.0 without Host, absolute", "GET http://h/shown HTTP/1.0\r\n\r\n");
        send("asterisk without Host", "OPTIONS * HTTP/1.1\r\n\r\n");
        send("authority without Host", "CONNECT h:443 HTTP/1.1\r\n\r\n");
        send("absolute without Host", "GET http://h/shown HTTP/1.1\r\n\r\n");
        send("absolute, two Hosts",
                "GET http://h/shown HTTP/1.1\r\nHost: h\r\nHost: h\r\n\r\n");
        send("absolute, bad Host", "GET http://h/shown HTTP/1.1\r\nHost: a b\r\n\r\n");
        send("origin keeps Host", "GET /shown HTTP/1.1\r\nhOsT: Some:1\r\n\r\n");
    }

    public static void main(String[] args) throws IOException {
        Logger.getLogger("com.sun.net.httpserver").setLevel(Level.OFF);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        contexts(server);
        server.start();
        statusCodes();
        responseLengths();
        lists();
        versions();
        trailers();
        folds();
        codings();
        hosts();
        targets();
        forms();
        send("lines broken behind the check", get("/behind"));
        server.stop(0);
    }
}
