import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** The cookie handler of an {@code http} URL. */
public class UrlHttpCookies {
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
        CookieHandler.setDefault(new CookieHandler() {
            @Override
            public Map<String, List<String>> get(URI uri, Map<String, List<String>> fields) {
                var sorted = new TreeMap<>(fields);
                sorted.remove("User-Agent");
                say("get " + uri.getPath() + " " + uri.getQuery() + " " + sorted);
                var answer = new LinkedHashMap<String, List<String>>();
                answer.put("Cookie2", List.of("$Version=1"));
                answer.put("X-Other", List.of("no"));
                answer.put("Cookie", List.of("k=1", "l=2"));
                return answer;
            }

            @Override
            public void put(URI uri, Map<String, List<String>> fields) {
                var sorted = new TreeMap<String, List<String>>();
                fields.forEach((k, v) -> sorted.put(String.valueOf(k), v));
                say("put " + uri.getPath() + " " + sorted);
            }
        });
        step("added", () -> {
            var c = open("/a?q#f");
            c.setRequestProperty("Cookie", "mine=0");
            c.setRequestProperty("X", "y");
            say("code", c::getResponseCode);
            say("own", () -> c.getRequestProperty("Cookie"));
        });
        step("across a redirect", () -> {
            routes.put("/r", reply("302 Moved", "", "Location: /a"));
            say(get("/r"));
        });
        step("order and spelling", () -> {
            String[][] answers = {
                    {}, {"Cookie2=b"}, {"Cookie=a", "Cookie2=b"}, {"cookie=a", "Cookie2=b", "COOKIE=c,d"},
                    {"Cookie2=b,e", "cookie2=f", "Cookie=a"}, {"Cookie=", "Cookie2="}, {"Cookie=a,,c"}};
            for (String[] entries : answers) {
                var answer = new LinkedHashMap<String, List<String>>();
                for (String entry : entries) {
                    var parts = entry.split("=", 2);
                    answer.put(parts[0], parts[1].isEmpty() ? List.of() : List.of(parts[1].split(",", -1)));
                }
                CookieHandler.setDefault(new CookieHandler() {
                    @Override
                    public Map<String, List<String>> get(URI uri, Map<String, List<String>> fields) {
                        say("shown " + new TreeSet<>(fields.keySet()));
                        return answer;
                    }

                    @Override
                    public void put(URI uri, Map<String, List<String>> fields) {
                    }
                });
                var c = open("/a");
                c.setRequestProperty("cookie2", "two");
                c.setRequestProperty("B", "3");
                c.addRequestProperty("Cookie", "p");
                c.addRequestProperty("cOOkie", "q");
                say("code", c::getResponseCode);
                say("code", open("/a")::getResponseCode);
            }
        });
        step("a handler that fails", () -> {
            CookieHandler.setDefault(new CookieHandler() {
                @Override
                public Map<String, List<String>> get(URI uri, Map<String, List<String>> fields)
                        throws IOException {
                    throw new IOException("get failed");
                }

                @Override
                public void put(URI uri, Map<String, List<String>> fields) {
                }
            });
            say("code", open("/a")::getResponseCode);
        });
        step("the library's manager", () -> {
            CookieHandler.setDefault(new CookieManager());
            routes.put("/set", reply("200 OK", "", "Set-Cookie: a=1; Path=/"));
            say(get("/set"));
            say(get("/a"));
        });
        System.exit(0);
    }
}
