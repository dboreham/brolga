import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Which redirects an {@code http} URL follows, and what the next request keeps. */
public class UrlHttpRedirects {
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

    static void fill(HttpURLConnection c) {
        for (String field : new String[] {"X-K:v", "Authorization:secret", "Cookie:a=1",
                "Content-Type:t/t", "Accept:q", "User-Agent:me"}) {
            String[] pair = field.split(":");
            c.setRequestProperty(pair[0], pair[1]);
        }
    }

    public static void main(String[] args) throws Exception {
        serve();
        String port = base.substring(base.lastIndexOf(':') + 1);
        routes.put("/to", reply("200 OK", "there"));
        for (int code : new int[] {300, 301, 302, 303, 304, 306, 307, 308, 399}) {
            routes.put("/r" + code,
                    reply(code + " Moved", code == 304 ? "" : "moved", "Location: /to"));
        }
        for (int code : new int[] {300, 301, 302, 303, 304, 306, 307, 308, 399}) {
            for (String method : new String[] {"GET", "POST"}) {
                step(method + " " + code, () -> {
                    var c = open("/r" + code);
                    c.setRequestMethod(method);
                    if (method.equals("POST")) {
                        c.setDoOutput(true);
                        c.getOutputStream().write('b');
                    }
                    say("code", c::getResponseCode);
                    say("method", c::getRequestMethod);
                    say("url", c::getURL);
                    say("body", () -> text(c.getInputStream()));
                });
            }
        }
        for (int code : new int[] {302, 307}) {
            for (String method : new String[] {"GET", "POST", "PUT", "DELETE", "HEAD",
                    "OPTIONS"}) {
                step("fields " + method + " " + code, () -> {
                    var c = open("/r" + code);
                    c.setRequestMethod(method);
                    fill(c);
                    c.setUseCaches(false);
                    c.setIfModifiedSince(1000);
                    if (method.equals("POST") || method.equals("PUT") || method.equals("DELETE")) {
                        c.setDoOutput(true);
                        c.getOutputStream().write('b');
                    }
                    say("code", c::getResponseCode);
                    say("kept", () -> c.getRequestProperty("X-K") + " "
                            + c.getRequestProperty("Cookie") + " "
                            + c.getRequestProperty("Content-Type"));
                });
            }
        }
        unnumbered = true;
        for (String target : new String[] {"http://localhost:" + port + "/to",
                "https://localhost:" + port + "/x", "ftp://localhost/x", "file:/etc/hostname",
                "rel", "../to", "?q", "//localhost:" + port + "/to", "http://[zz", "foo:bar",
                "/to#f", ""}) {
            step("to " + target.replace(port, "P"), () -> {
                routes.put("/l/from", reply("302 Moved", "", "Location: " + target));
                var c = open("/l/from");
                fill(c);
                say("code", c::getResponseCode);
                say("url", () -> String.valueOf(c.getURL()).replace(port, "P"));
                say("kept", () -> c.getRequestProperty("X-K") + " "
                        + c.getRequestProperty("Cookie"));
                for (int i = 0; i < log.size(); i++) {
                    log.set(i, log.get(i).replace(port, "P"));
                }
            });
        }
        step("no location", () -> {
            routes.put("/noloc", reply("302 Moved", "nl"));
            say(get("/noloc"));
        });
        step("round and round", () -> {
            routes.put("/loop", reply("302 Moved", "", "Location: /loop"));
            var c = open("/loop");
            say("code", c::getResponseCode);
            say("requests " + log.size());
            log.clear();
        });
        step("not followed for this connection", () -> {
            var c = open("/r302");
            c.setInstanceFollowRedirects(false);
            say("code", c::getResponseCode);
            say("location", () -> c.getHeaderField("Location"));
            say("body", () -> text(c.getInputStream()));
        });
        step("not followed at all", () -> {
            HttpURLConnection.setFollowRedirects(false);
            var c = open("/r302");
            HttpURLConnection.setFollowRedirects(true);
            say("follows", c::getInstanceFollowRedirects);
            say("code", c::getResponseCode);
        });
    }
}
