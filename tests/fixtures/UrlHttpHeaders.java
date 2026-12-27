import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** What an {@code http} connection sends, and how an answer's head reads. */
public class UrlHttpHeaders {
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

    public static void main(String[] args) throws Exception {
        serve();
        String[][] sets = {
            {}, {"+A:1", "User-Agent:me", "+B:2"}, {"Accept:text/x", "A:1"},
            {"A:1", "Connection:close", "B:2"}, {"A:1", "Connection:Keep-Alive"},
            {"A:1", "Connection:upgrade"}, {"host:x", "accept:q", "user-agent:u"},
            {"A:1", "!cache", "!since", "B:2"}, {"Cache-Control:max-age=1", "!cache"},
            {"If-Modified-Since:x", "!since"}, {"+X:1", "+x:2", "+X:3"}, {"X:", "Y:  padded  "},
            {"Pragma:p", "!cache"}, {"Expect:probe", "TE:t", "Date:d", "Referer:r", "Cookie:c=1"},
            {"Authorization:secret", "Range:bytes=1-", "Content-Type:t/t", "Accept-Encoding:gzip"},
            {"Access-Control-Request-Headers:a", "Access-Control-Request-Method:b",
                "Content-Length:5", "Content-Transfer-Encoding:c", "Host:h", "Keep-Alive:1",
                "Origin:o", "Trailer:t", "Transfer-Encoding:chunked", "Upgrade:u", "Via:v",
                "Proxy-Authorization:p"},
            {"X-Latin:caf\u00e9"},
        };
        for (String[] set : sets) {
            step("request " + String.join(" ", set), () -> {
                var c = open("/a");
                for (String s : set) {
                    if (s.equals("!cache")) {
                        c.setUseCaches(false);
                    } else if (s.equals("!since")) {
                        c.setIfModifiedSince(1000);
                    } else {
                        boolean add = s.startsWith("+");
                        String[] pair = (add ? s.substring(1) : s).split(":", 2);
                        if (add) {
                            c.addRequestProperty(pair[0], pair[1]);
                        } else {
                            c.setRequestProperty(pair[0], pair[1]);
                        }
                    }
                }
                say(new TreeMap<>(c.getRequestProperties()));
                say("authorization", () -> c.getRequestProperty("Authorization"));
                say("code", c::getResponseCode);
            });
        }
        step("targets", () -> {
            for (String end : new String[] {"", "?q#f", "//x/../y", "/caf\u00e9?a=%20"}) {
                var c = (HttpURLConnection) new URL(base + end).openConnection();
                say("code", c::getResponseCode);
                say("url", c::getURL);
            }
            say("user info", () -> ((HttpURLConnection) new URL(base.replace("//", "//u:p@") + "/a")
                    .openConnection()).getResponseCode());
        });
        routes.put("/shape", "HTTP/1.1 200  two  spaces \r\nX-E:\r\nX-P:   padded   \r\n"
                + "X-F: a\r\n  folded\r\nX-A: 1\r\nx-a: 2\r\nX-A: 3\r\nLast-Modified: "
                + "Thu, 01 Jan 1970 00:00:10 +0100\r\nContent-Type: text/plain; charset=utf-8\r\n"
                + "Content-Encoding: identity\r\nDate: Thursday, 01-Jan-70 00:00:20 GMT\r\n"
                + "Expires: junk\r\nContent-Length: 2\r\n\r\nhi");
        routes.put("/no-reason", "HTTP/1.1 200\r\nContent-Length: 0\r\n\r\n");
        routes.put("/interim", "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 103 Hints\r\nA: 1\r\n\r\n"
                + reply("200 OK", "after"));
        routes.put("/slow", "SLOW" + reply("200 OK", "slow", "X-A: 1"));
        routes.put("/empty", "HTTP/1.1 204 No Content\r\n\r\n");
        routes.put("/chunked", "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "3\r\nabc\r\n2\r\nde\r\n0\r\nT: 1\r\n\r\n");
        routes.put("/to-end", "CLOSEHTTP/1.1 200 OK\r\n\r\nall of it");
        routes.put("/lf", "HTTP/1.1 200 OK\nContent-Length: 2\n\nlf");
        routes.put("/old", "HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nab");
        for (String path : new String[] {"/shape", "/no-reason", "/interim", "/slow", "/empty",
                "/chunked", "/to-end", "/lf", "/old"}) {
            step("answer " + path, () -> {
                var c = open(path);
                say("code", c::getResponseCode);
                say("message", () -> "[" + c.getResponseMessage() + "]");
                say("fields", () -> {
                    var sorted = new TreeMap<String, List<String>>();
                    c.getHeaderFields().forEach((k, v) -> sorted.put(String.valueOf(k), v));
                    return sorted;
                });
                for (int i = -1; i < 4; i++) {
                    int n = i;
                    say("field " + n, () -> c.getHeaderFieldKey(n) + " = " + c.getHeaderField(n));
                }
                say("by null", () -> c.getHeaderField((String) null));
                say("x-a", () -> c.getHeaderField("X-a"));
                say("type", c::getContentType);
                say("encoding", c::getContentEncoding);
                say("length", c::getContentLengthLong);
                say("modified", c::getLastModified);
                say("date", c::getDate);
                say("expires", c::getExpiration);
                say("body", () -> text(c.getInputStream()));
                say("error", c::getErrorStream);
            });
        }
        step("fields cannot be changed", () -> {
            var c = open("/shape");
            say("map", () -> c.getHeaderFields().put("a", null));
            say("list", () -> c.getHeaderFields().get("X-E").add("a"));
        });
    }
}
