import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Error statuses, failures and the checks on an {@code http} connection. */
public class UrlHttpErrors {
    static final List<String> log = new CopyOnWriteArrayList<>();
    static final Map<String, String> routes = new ConcurrentHashMap<>();
    static ServerSocket listener;
    /** Set once which connection a request comes on depends on timing. */
    static boolean unnumbered;
    static String base;

    /** A raw server: it logs each request and answers with the route's bytes. */
    static void serve() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + listener.getLocalPort();
        var accepting = new Thread(() -> {
            int count = 0;
            try {
                while (true) {
                    var socket = listener.accept();
                    int number = ++count;
                    var one = new Thread(() -> answer(socket, number));
                    one.setDaemon(true);
                    one.start();
                }
            } catch (IOException ignored) {
            }
        });
        accepting.setDaemon(true);
        accepting.start();
    }

    static String line(InputStream in) throws IOException {
        var text = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0;) {
            if (c == '\n') {
                return text.toString(StandardCharsets.UTF_8).replace("\r", "");
            }
            text.write(c);
        }
        return null;
    }

    static void answer(Socket socket, int number) {
        try (socket) {
            var in = new BufferedInputStream(socket.getInputStream());
            var out = socket.getOutputStream();
            while (true) {
                String first = line(in);
                if (first == null) {
                    return;
                }
                var seen = new StringBuilder("c" + number + " " + first);
                int length = 0;
                boolean chunked = false;
                for (String field; (field = line(in)) != null && !field.isEmpty();) {
                    seen.append(" | ").append(field);
                    String lower = field.toLowerCase(Locale.ROOT);
                    if (lower.startsWith("content-length:")) {
                        length = Integer.parseInt(lower.substring(15).trim());
                    }
                    chunked |= lower.startsWith("transfer-encoding:");
                }
                String path = first.split(" ")[1];
                // These are answered before any body is read.
                if (path.startsWith("/early")) {
                    log.add(seen.toString());
                    out.write(routes.get(path).getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    Thread.sleep(300);
                    return;
                }
                if (chunked) {
                    seen.append(" BODY ");
                    for (int size = 1; size > 0;) {
                        String head = line(in);
                        if (head == null) {
                            break;
                        }
                        size = Integer.parseInt(head.trim(), 16);
                        String data = new String(in.readNBytes(size), StandardCharsets.UTF_8);
                        line(in);
                        seen.append('[').append(head).append(']').append(shorten(data));
                    }
                } else if (length > 0) {
                    String data = new String(in.readNBytes(length), StandardCharsets.UTF_8);
                    seen.append(" BODY ").append(shorten(data));
                }
                log.add(seen.toString());
                if (path.startsWith("http://")) {
                    path = URI.create(path).getPath();
                }
                String route = routes.getOrDefault(path, reply("200 OK", "ok"));
                // A realm to sign in to: of a server, or of a proxy.
                if (route.startsWith("REALM ") || route.startsWith("PROXYREALM ")) {
                    boolean proxy = route.startsWith("P");
                    String sent = seen.toString().toLowerCase(Locale.ROOT);
                    String field = proxy ? "| proxy-authorization: basic " : "| authorization: basic ";
                    route = sent.contains(field + "dtpw") ? reply("200 OK", "in")
                            : reply(proxy ? "407 Proxy" : "401 Who", "no",
                                    (proxy ? "Proxy" : "WWW") + "-Authenticate: Basic realm=\""
                                            + route.substring(route.indexOf(' ') + 1) + "\"");
                }
                if (route.startsWith("HANG")) {
                    out.write(route.substring(4).getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    Thread.sleep(3000);
                    return;
                }
                if (route.startsWith("SLOW")) {
                    for (byte b : route.substring(4).getBytes(StandardCharsets.ISO_8859_1)) {
                        out.write(b);
                        out.flush();
                        Thread.sleep(1);
                    }
                    continue;
                }
                if (first.startsWith("HEAD ") && route.startsWith("HTTP/")) {
                    route = route.substring(0, route.indexOf("\r\n\r\n") + 4);
                }
                boolean close = route.startsWith("CLOSE");
                out.write(route.substring(close ? 5 : 0).getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                if (close || seen.indexOf("| Connection: close") >= 0) {
                    return;
                }
            }
        } catch (IOException | InterruptedException ignored) {
        }
    }

    static String shorten(String data) {
        return data.length() > 40 ? data.substring(0, 8) + "... (" + data.length() + ")" : data;
    }

    static String reply(String status, String body, String... fields) {
        var text = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
        for (String field : fields) {
            text.append(field).append("\r\n");
        }
        return text.append("Content-Length: ").append(body.length()).append("\r\n\r\n")
                .append(body).toString();
    }

    static String clean(String text) {
        return text.replaceAll("127\\.0\\.0\\.1:\\d+", "H").replaceAll("Java/[\\d._]+", "Java/V");
    }

    static void say(Object text) {
        System.out.println("  " + clean(String.valueOf(text)));
    }

    interface Call {
        Object get() throws Exception;
    }

    static void say(String label, Call call) {
        try {
            say(label + ": " + call.get());
        } catch (Exception e) {
            Throwable cause = e.getCause();
            say(label + ": ! " + e + (cause == null ? "" : " / " + cause));
        }
    }

    interface Step {
        void run() throws Exception;
    }

    static void step(String name, Step step) {
        System.out.println("== " + name);
        try {
            step.run();
        } catch (Exception e) {
            say("! " + e);
        }
        for (String request : log) {
            say("> " + (unnumbered ? request.replaceFirst("^c\\d+ ", "") : request));
        }
        log.clear();
    }

    static HttpURLConnection open(String path) throws IOException {
        var connection = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        connection.setReadTimeout(60000);
        return connection;
    }

    static String text(InputStream in) throws IOException {
        return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    static String get(String path) throws IOException {
        var connection = open(path);
        return connection.getResponseCode() + " " + text(connection.getInputStream());
    }

    static final class Plain extends HttpURLConnection {
        String status;
        boolean broken;
        int asked;

        Plain(String status) throws IOException {
            super(URI.create("http://h/p").toURL());
            this.status = status;
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public String getHeaderField(int n) {
            return n == 0 ? status : null;
        }

        @Override
        public String getHeaderField(String name) {
            return status;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            asked++;
            if (broken) {
                throw new IOException("boom");
            }
            return InputStream.nullInputStream();
        }

        void up() {
            connected = true;
        }

        String state() {
            return chunkLength + " " + fixedContentLength + " " + fixedContentLengthLong;
        }
    }

    public static void main(String[] args) throws Exception {
        serve();
        routes.put("/nf", reply("404 Not Found", "page"));
        routes.put("/gone", reply("410 Gone", "gone"));
        routes.put("/nothing", "HTTP/1.1 404 NF\r\nContent-Length: 0\r\n\r\n");
        routes.put("/boom", reply("500 Boom", "trace"));
        for (String path : new String[] {"/nf", "/gone", "/nothing", "/boom"}) {
            step("stream first " + path, () -> {
                var c = open(path);
                say("error before", c::getErrorStream);
                say("in", c::getInputStream);
                say("in again", c::getInputStream);
                say("code", c::getResponseCode);
                say("message", c::getResponseMessage);
                var error = c.getErrorStream();
                say("same", () -> c.getErrorStream() == error);
                say("error", () -> text(error));
                say("length", c::getContentLength);
                say("status", () -> c.getHeaderField(0));
            });
            step("code first " + path, () -> {
                var c = open(path);
                say("code", c::getResponseCode);
                say("error", () -> c.getErrorStream() != null);
                say("content", c::getContent);
            });
            step("getter first " + path, () -> {
                var c = open(path);
                say("length", c::getContentLength);
                say("error", () -> c.getErrorStream() != null);
                say("code", c::getResponseCode);
            });
        }
        step("head", () -> {
            routes.put("/h", "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\n");
            routes.put("/hnf", "HTTP/1.1 404 NF\r\nContent-Length: 4\r\n\r\n");
            for (String path : new String[] {"/h", "/hnf"}) {
                var c = open(path);
                c.setRequestMethod("HEAD");
                say("code", c::getResponseCode);
                say("length", c::getContentLength);
                say("body", () -> text(c.getInputStream()));
                say("error", c::getErrorStream);
            }
        });
        step("state", () -> {
            var c = open("/a");
            say("method", c::getRequestMethod);
            say("lower case", () -> { c.setRequestMethod("get"); return ""; });
            say("none", () -> { c.setRequestMethod(null); return ""; });
            say("unknown", () -> { c.setRequestMethod("PATCH"); return ""; });
            say("using a proxy", c::usingProxy);
            say("error", c::getErrorStream);
            c.getResponseCode();
            say("set method", () -> { c.setRequestMethod("PUT"); return ""; });
            say("set unknown", () -> { c.setRequestMethod("x"); return ""; });
            say("set property", () -> { c.setRequestProperty("a", "b"); return ""; });
            say("add property", () -> { c.addRequestProperty("a", "b"); return ""; });
            say("set dropped", () -> { c.setRequestProperty("Host", "b"); return ""; });
            say("property", () -> c.getRequestProperty("a"));
            say("properties", c::getRequestProperties);
            say("follow", () -> { c.setInstanceFollowRedirects(false); return ""; });
            say("chunked", () -> { c.setChunkedStreamingMode(1); return ""; });
            say("fixed", () -> { c.setFixedLengthStreamingMode(1); return ""; });
            say("connect", () -> { c.connect(); return ""; });
        });
        step("state once connected", () -> {
            var c = open("/a");
            c.connect();
            say("set method", () -> { c.setRequestMethod("PUT"); return ""; });
            say("set property", () -> { c.setRequestProperty("a", "b"); return ""; });
            say("properties", c::getRequestProperties);
            say("connect", () -> { c.connect(); return ""; });
            say("code", c::getResponseCode);
        });
        step("no input", () -> {
            var c = open("/nf");
            c.setDoInput(false);
            say("code", c::getResponseCode);
            say("in", c::getInputStream);
            say("length", c::getContentLength);
            say("error", () -> c.getErrorStream() != null);
        });
        step("refused", () -> {
            var c = (HttpURLConnection) URI.create("http://127.0.0.1:1/").toURL().openConnection();
            say("connect", () -> { c.connect(); return ""; });
            say("code", c::getResponseCode);
            say("in", c::getInputStream);
            say("fields", c::getHeaderFields);
            say("length", c::getContentLength);
            say("error", c::getErrorStream);
            say("set", () -> { c.setRequestProperty("a", "b"); return ""; });
        });
        step("unknown host", () -> {
            var c = (HttpURLConnection) URI.create("http://nohost.invalid/").toURL().openConnection();
            try {
                c.getResponseCode();
            } catch (UnknownHostException e) {
                say("unknown");
            }
        });
        step("no answer", () -> {
            routes.put("/close", "CLOSE");
            var c = open("/close");
            say("in", c::getInputStream);
            say("in again", c::getInputStream);
            say("code", c::getResponseCode);
            say("message", c::getResponseMessage);
            say("fields", c::getHeaderFields);
            say("length", c::getContentLength);
        });
        step("no status line", () -> {
            routes.put("/junk", "CLOSEjunk\r\n\r\n");
            var c = open("/junk");
            say("in", c::getInputStream);
            say("code", c::getResponseCode);
        });
        step("never answers", () -> {
            routes.put("/hang", "HANG");
            var c = open("/hang");
            c.setReadTimeout(200);
            say("in", c::getInputStream);
            say("in again", c::getInputStream);
            say("code", c::getResponseCode);
            say("error", c::getErrorStream);
            say("fields", c::getHeaderFields);
        });
        step("switching protocols", () -> {
            routes.put("/101", "CLOSEHTTP/1.1 101 Switching\r\n\r\n");
            var c = open("/101");
            say("code", c::getResponseCode);
            Thread.sleep(100);
            log.clear();
        });
        step("another subclass", () -> {
            for (String status : new String[] {null, "HTTP/1.1 200 OK", "HTTP/1.0 404 Not Found",
                    "HTTP/1.1 201", "HTTP/1.1 x OK", "junk", "HTTP/1.1  302 Two", "200 OK",
                    "ICY 200 OK", "HTTP/1.1 -5 n", ""}) {
                var p = new Plain(status);
                say(status + " code", p::getResponseCode);
                say("message", p::getResponseMessage);
                say("asked", () -> p.asked);
            }
            var broken = new Plain(null);
            broken.broken = true;
            say("broken", broken::getResponseCode);
            broken.status = "HTTP/1.1 418 T";
            say("broken with a status", broken::getResponseCode);
        });
        step("another subclass's settings", () -> {
            var p = new Plain(null);
            say("bad method", () -> { p.setRequestMethod("get"); return ""; });
            say("fixed -1", () -> { p.setFixedLengthStreamingMode(-1); return ""; });
            say("fixed -1L", () -> { p.setFixedLengthStreamingMode(-1L); return ""; });
            say("chunk default", () -> { p.setChunkedStreamingMode(-1); return p.state(); });
            say("fixed after chunk", () -> { p.setFixedLengthStreamingMode(5); return ""; });
            say("authenticator", () -> { p.setAuthenticator(null); return ""; });
            var q = new Plain(null);
            say("fixed", () -> { q.setFixedLengthStreamingMode(3); q.setFixedLengthStreamingMode(4L); return q.state(); });
            say("chunk after fixed", () -> { q.setChunkedStreamingMode(1); return ""; });
            var r = new Plain(null);
            r.up();
            say("method", () -> { r.setRequestMethod("PUT"); return ""; });
            say("fixed", () -> { r.setFixedLengthStreamingMode(1); return ""; });
            say("chunked", () -> { r.setChunkedStreamingMode(1); return ""; });
            for (String date : new String[] {"Thu, 01 Jan 1970 00:00:10 GMT",
                    "Thu, 01 Jan 1970 00:00:10 +0100", "Thu, 01 Jan 1970 00:00:10",
                    "Thu, 01 Jan 1970 00:00:10 PST", "Thu, 01 Jan 1970 00:00:10 GMT+0100",
                    "Thursday, 01-Jan-70 00:00:10 GMT", "Thu Jan  1 00:00:10 1970",
                    "1 Jan 1970 00:00:10 -0500", "junk", "", "10"}) {
                var d = new Plain(date);
                say(date, () -> d.getHeaderFieldDate("x", -7));
            }
        });
    }
}
