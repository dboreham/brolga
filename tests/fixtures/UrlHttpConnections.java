import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Streams, reuse, {@code disconnect}, time limits and threads. */
public class UrlHttpConnections {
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
        routes.put("/a", reply("200 OK", "abc"));
        routes.put("/big", reply("200 OK", "x".repeat(1000)));
        routes.put("/nf", reply("404 NF", "page"));
        routes.put("/bye", reply("200 OK", "c", "Connection: close"));
        routes.put("/drop", "CLOSE" + reply("200 OK", "d"));
        step("one stream", () -> {
            var c = open("/a");
            var in = c.getInputStream();
            say("same", () -> c.getInputStream() == in);
            say("available", in::available);
            say("read", () -> text(in));
            say("after", () -> in.read());
            say("available", in::available);
            say("mark", in::markSupported);
            say("close", () -> { in.close(); in.close(); return ""; });
            say("read closed", () -> in.read());
            say("available closed", in::available);
            say("same", () -> c.getInputStream() == in);
        });
        step("closed unread", () -> {
            var in = open("/a").getInputStream();
            in.close();
            say("read", () -> in.read());
            say(get("/a"));
        });
        step("read twice", () -> {
            say(get("/a"));
            say(get("/a"));
        });
        step("left open", () -> {
            say("code", open("/a")::getResponseCode);
            say(get("/a"));
        });
        step("large body closed", () -> {
            open("/big").getInputStream().close();
            Thread.sleep(500);
            say(get("/a"));
        });
        step("error page", () -> {
            var c = open("/nf");
            say("code", c::getResponseCode);
            say(get("/a"));
            say("page", () -> text(c.getErrorStream()));
            say(get("/a"));
        });
        step("the server says close", () -> {
            say(get("/bye"));
            say(get("/a"));
        });
        step("the program says close", () -> {
            var c = open("/a");
            c.setRequestProperty("Connection", "close");
            say(text(c.getInputStream()));
            say(get("/a"));
        });
        step("the server drops an idle connection", () -> {
            say(get("/drop"));
            Thread.sleep(100);
            say(get("/a"));
        });
        step("disconnect after reading", () -> {
            var c = open("/a");
            say(text(c.getInputStream()));
            c.disconnect();
            c.disconnect();
            say(get("/a"));
        });
        step("disconnect before reading", () -> {
            var c = open("/big");
            var in = c.getInputStream();
            c.disconnect();
            say("read", () -> in.readAllBytes().length);
            say("code", c::getResponseCode);
        });
        unnumbered = true;
        step("disconnect before anything", () -> {
            var c = open("/a");
            c.disconnect();
            say("code", c::getResponseCode);
            say("body", () -> text(c.getInputStream()));
        });
        for (String path : new String[] {"/short", "/short-chunked"}) {
            routes.put("/short", "CLOSEHTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabc");
            routes.put("/short-chunked",
                    "CLOSEHTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nab");
            step("closed inside the body " + path, () -> {
                var c = open(path);
                say("code", c::getResponseCode);
                var in = c.getInputStream();
                for (int i = 0; i < 3; i++) {
                    say("read", () -> in.read(new byte[100]));
                }
                say("close", () -> { in.close(); return ""; });
                say("code", c::getResponseCode);
            });
        }
        step("stalled body", () -> {
            routes.put("/stall", "HANGHTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabc");
            var c = open("/stall");
            c.setReadTimeout(200);
            say("code", c::getResponseCode);
            var in = c.getInputStream();
            say("first", () -> in.read(new byte[3]));
            say("then", () -> in.read(new byte[3]));
            say("code", c::getResponseCode);
        });
        step("disconnect while a thread reads", () -> {
            var c = open("/stall");
            c.setReadTimeout(1500);
            var in = c.getInputStream();
            var reader = new Thread(() -> {
                try {
                    in.readAllBytes();
                    say("the body seemed whole");
                } catch (IOException e) {
                    say("the read failed");
                }
            });
            reader.start();
            Thread.sleep(200);
            c.disconnect();
            reader.join();
        });
        step("disconnect while a thread reads to the end", () -> {
            routes.put("/open", "HANGHTTP/1.1 200 OK\r\n\r\nabc");
            var c = open("/open");
            c.setReadTimeout(1500);
            var in = c.getInputStream();
            var reader = new Thread(() -> {
                try {
                    in.readAllBytes();
                    say("the body seemed whole");
                } catch (IOException e) {
                    say("the read failed");
                }
            });
            reader.start();
            Thread.sleep(200);
            c.disconnect();
            reader.join();
        });
        step("disconnect while a thread waits", () -> {
            routes.put("/hang", "HANG");
            var c = open("/hang");
            var waiting = new Thread(() -> say("code", c::getResponseCode));
            waiting.start();
            Thread.sleep(200);
            c.disconnect();
            waiting.join();
        });
        step("two threads, one connection", () -> {
            var c = open("/a");
            var codes = new CopyOnWriteArrayList<String>();
            var threads = new ArrayList<Thread>();
            for (int i = 0; i < 4; i++) {
                var thread = new Thread(() -> {
                    try {
                        codes.add(c.getResponseCode() + " " + c.getHeaderField("content-length"));
                    } catch (IOException e) {
                        codes.add(e.toString());
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (var thread : threads) {
                thread.join();
            }
            say(codes);
        });
        step("many threads, many connections", () -> {
            var bodies = new CopyOnWriteArrayList<String>();
            var threads = new ArrayList<Thread>();
            for (int i = 0; i < 12; i++) {
                var thread = new Thread(() -> {
                    try {
                        for (int n = 0; n < 5; n++) {
                            bodies.add(get("/a"));
                        }
                    } catch (IOException e) {
                        bodies.add(e.toString());
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (var thread : threads) {
                thread.join();
            }
            say(bodies.size() + " " + new TreeSet<>(bodies));
            log.clear();
        });
        step("the URL's shortcuts", () -> {
            var url = URI.create(base + "/a").toURL();
            say("stream", () -> text(url.openStream()));
            say("content", () -> url.getContent() instanceof InputStream);
            log.clear();
        });
        System.exit(0);
    }
}
