import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Request bodies: kept, of a set length, in chunks and after 100. */
public class UrlHttpBodies {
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

    static HttpURLConnection post(String path, String method) throws IOException {
        var c = open(path);
        c.setDoOutput(true);
        if (method != null) {
            c.setRequestMethod(method);
        }
        return c;
    }

    public static void main(String[] args) throws Exception {
        serve();
        for (String method : new String[] {null, "GET", "POST", "PUT", "DELETE", "OPTIONS",
                "HEAD", "TRACE"}) {
            for (boolean write : new boolean[] {true, false}) {
                step("kept " + method + (write ? " written" : " empty"), () -> {
                    var c = post("/a", method);
                    say("out", () -> {
                        var out = c.getOutputStream();
                        if (write) {
                            out.write("hi".getBytes());
                        }
                        return "";
                    });
                    say("method", c::getRequestMethod);
                    say("code", c::getResponseCode);
                });
            }
        }
        step("no stream asked for", () -> say("code", post("/a", "POST")::getResponseCode));
        step("one kept stream", () -> {
            var c = post("/a", "POST");
            var out = c.getOutputStream();
            say("same", () -> c.getOutputStream() == out);
            out.write('a');
            out.flush();
            out.close();
            say("sent", () -> log.size());
            say("write closed", () -> { out.write('b'); return ""; });
            say("close again", () -> { out.close(); return ""; });
            say("still the same", () -> c.getOutputStream() == out);
            say("set", () -> { c.setRequestProperty("q", "r"); return ""; });
            say("code", c::getResponseCode);
            say("write after", () -> { out.write('c'); return ""; });
            say("out after", () -> c.getOutputStream());
        });
        step("fields with a body", () -> {
            var c = post("/a", "POST");
            c.setRequestProperty("content-type", "t/t");
            c.setRequestProperty("Content-Length", "99");
            c.setIfModifiedSince(1000);
            c.setUseCaches(false);
            c.getOutputStream().write('z');
            say("in", () -> text(c.getInputStream()));
        });
        for (int n : new int[] {0, 3}) {
            step("length " + n, () -> {
                var c = post("/a", "POST");
                c.setFixedLengthStreamingMode(n);
                var out = c.getOutputStream();
                say("same", () -> c.getOutputStream() == out);
                out.write("abc".getBytes(), 0, n);
                say("close", () -> { out.close(); return ""; });
                say("code", c::getResponseCode);
            });
        }
        step("length left open", () -> {
            var c = post("/a", "POST");
            c.setFixedLengthStreamingMode(1L);
            c.getOutputStream().write('a');
            say("code", c::getResponseCode);
        });
        step("too many", () -> {
            var c = post("/a", "POST");
            c.setFixedLengthStreamingMode(3);
            var out = c.getOutputStream();
            out.write("ab".getBytes());
            say("two more", () -> { out.write("cd".getBytes()); return ""; });
            say("one more", () -> { out.write('c'); return ""; });
            say("code", c::getResponseCode);
            Thread.sleep(100);
            log.clear();
        });
        step("too few at close", () -> {
            var c = post("/a", "POST");
            c.setFixedLengthStreamingMode(3);
            var out = c.getOutputStream();
            out.write('a');
            say("close", () -> { out.close(); return ""; });
            say("code", c::getResponseCode);
            say("in", c::getInputStream);
            Thread.sleep(100);
            log.clear();
        });
        step("too few when asked", () -> {
            var c = post("/a", "POST");
            c.setFixedLengthStreamingMode(3);
            var out = c.getOutputStream();
            out.write('a');
            say("code", c::getResponseCode);
            say("write", () -> { out.write("bc".getBytes()); return ""; });
            say("code", c::getResponseCode);
            Thread.sleep(100);
            log.clear();
        });
        step("a length and no stream asked for", () -> {
            var c = post("/a", "POST");
            c.setFixedLengthStreamingMode(1);
            say("code", c::getResponseCode);
            Thread.sleep(100);
            log.clear();
        });
        step("a length on a GET", () -> {
            var c = post("/a", "GET");
            c.setFixedLengthStreamingMode(1);
            c.getOutputStream().write('a');
            say("method", c::getRequestMethod);
            say("code", c::getResponseCode);
        });
        step("a length without output", () -> {
            var c = post("/a", "POST");
            c.setDoOutput(false);
            c.setFixedLengthStreamingMode(1);
            say("code", c::getResponseCode);
        });
        for (int size : new int[] {0, 1, 5, 6, 7, 16, 21, 22, 100, 261, 262}) {
            step("chunks of " + size, () -> {
                var c = post("/a", "POST");
                c.setChunkedStreamingMode(size);
                var out = c.getOutputStream();
                out.write("x".repeat(300).getBytes());
                out.close();
                say("code", c::getResponseCode);
            });
        }
        step("chunks by default, flushed", () -> {
            var c = post("/a", "PUT");
            c.setChunkedStreamingMode(-1);
            var out = c.getOutputStream();
            out.write("x".repeat(9000).getBytes());
            out.flush();
            out.flush();
            out.write('e');
            out.close();
            say("write closed", () -> { out.write('z'); return ""; });
            say("code", c::getResponseCode);
        });
        step("no chunk", () -> {
            var c = post("/a", "POST");
            c.setChunkedStreamingMode(100);
            c.getOutputStream().close();
            say("code", c::getResponseCode);
        });
        step("chunks left open", () -> {
            var c = post("/a", "POST");
            c.setChunkedStreamingMode(100);
            c.getOutputStream().write('a');
            say("code", c::getResponseCode);
        });
        routes.put("/nf", reply("404 NF", "page"));
        routes.put("/auth", reply("401 U", "no", "WWW-Authenticate: Basic realm=\"R\""));
        routes.put("/proxy", reply("407 P", "no", "Proxy-Authenticate: Basic realm=\"R\""));
        for (int code : new int[] {300, 301, 302, 303, 304, 305, 307, 308}) {
            routes.put("/r" + code, reply(code + " M", "", "Location: /to"));
        }
        for (String path : new String[] {"/nf", "/auth", "/proxy", "/r300", "/r301", "/r302",
                "/r303", "/r304", "/r305", "/r307", "/r308"}) {
            step("streamed to " + path, () -> {
                var c = post(path, "POST");
                c.setFixedLengthStreamingMode(1);
                var out = c.getOutputStream();
                out.write('a');
                out.close();
                say("code", c::getResponseCode);
                say("in", () -> {
                    try {
                        return text(c.getInputStream());
                    } catch (HttpRetryException e) {
                        return e.getReason() + " " + e.responseCode() + " " + e.getLocation();
                    }
                });
                say("message", c::getResponseMessage);
                say("error", () -> text(c.getErrorStream()));
                say("location", () -> c.getHeaderField("Location"));
            });
        }
        step("streamed, redirects not followed", () -> {
            var c = post("/r302", "POST");
            c.setInstanceFollowRedirects(false);
            c.setFixedLengthStreamingMode(0);
            c.getOutputStream().close();
            say("code", c::getResponseCode);
        });
        routes.put("/go", "HTTP/1.1 100 Continue\r\n\r\n" + reply("200 OK", "went"));
        step("expect, told to go on", () -> {
            for (boolean streamed : new boolean[] {false, true}) {
                var c = post("/go", "POST");
                c.setRequestProperty("Expect", "100-continue");
                if (streamed) {
                    c.setFixedLengthStreamingMode(1);
                }
                say("out", () -> { c.getOutputStream().write('a'); return ""; });
                say("in", () -> text(c.getInputStream()));
            }
            log.clear();
        });
        for (String status : new String[] {"417 No", "401 U", "200 OK"}) {
            step("expect, answered " + status, () -> {
                routes.put("/early", reply(status, "x", "Connection: close"));
                for (boolean streamed : new boolean[] {false, true}) {
                    var c = post("/early", "POST");
                    c.setRequestProperty("Expect", "100-continue");
                    if (streamed) {
                        c.setFixedLengthStreamingMode(1);
                    }
                    say("out", () -> { c.getOutputStream().write('a'); return ""; });
                    say("code", c::getResponseCode);
                    say("in", () -> text(c.getInputStream()));
                }
                for (int i = 0; i < log.size(); i++) {
                    log.set(i, log.get(i).replaceFirst("^c\\d+ ", ""));
                }
            });
        }
        System.exit(0);
    }
}
