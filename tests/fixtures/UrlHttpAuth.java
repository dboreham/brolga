import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Basic authentication of an {@code http} URL. */
public class UrlHttpAuth {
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

    static Authenticator asking(String name) {
        return new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                say(name + " asked " + getRequestingPrompt() + " " + getRequestingScheme() + " "
                        + getRequestingURL() + " " + getRequestorType() + " "
                        + getRequestingHost() + " " + getRequestingProtocol() + " "
                        + getRequestingSite() + " " + (getRequestingPort() > 0));
                return new PasswordAuthentication("u", "p".toCharArray());
            }
        };
    }

    public static void main(String[] args) throws Exception {
        serve();
        for (String path : new String[] {"/a/auth", "/a/auth2", "/a/b/deep", "/top", "/multi"}) {
            routes.put(path, "REALM R");
        }
        routes.put("/a/other", "REALM S");
        routes.put("/no", reply("401 Who", "no", "WWW-Authenticate: Basic realm=\"Z\""));
        routes.put("/bare", reply("401 Who", "no"));
        step("without an authenticator", () -> {
            var c = open("/a/auth");
            say("code", c::getResponseCode);
            say("in", c::getInputStream);
            say("error", () -> text(c.getErrorStream()));
        });
        Authenticator.setDefault(asking("default"));
        for (String path : new String[] {"/a/auth", "/a/auth", "/a/auth2", "/a/b/deep", "/top",
                "/a/other", "/a/auth?q#f"}) {
            step("sign in at " + path, () -> {
                var c = open(path);
                say("code", c::getResponseCode);
                say("read back", () -> c.getRequestProperty("Authorization"));
            });
        }
        step("the program's own field, refused", () -> {
            var c = open("/a/auth");
            c.setRequestProperty("Authorization", "Basic eDp5");
            say("code", c::getResponseCode);
        });
        step("no challenge", () -> {
            var c = open("/bare");
            say("code", c::getResponseCode);
            say("in", c::getInputStream);
        });
        step("with a body", () -> {
            routes.put("/post", "REALM P");
            var c = open("/post");
            c.setDoOutput(true);
            c.getOutputStream().write('b');
            say("code", c::getResponseCode);
        });
        unnumbered = true;
        step("a wrong password each time", () -> {
            var c = open("/no");
            say("code", c::getResponseCode);
            say("requests " + log.size());
            log.clear();
        });
        step("an authenticator of the connection's own", () -> {
            var c = open("/a/auth");
            c.setAuthenticator(new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    say("own asked");
                    return null;
                }
            });
            say("code", c::getResponseCode);
            say("error", () -> text(c.getErrorStream()));
        });
        step("none for a connection", () -> open("/a").setAuthenticator(null));
        step("an authenticator that throws", () -> {
            Authenticator.setDefault(new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    throw new IllegalStateException("thrown");
                }
            });
            say("code", open("/no")::getResponseCode);
        });
        step("accepted ones outlive the authenticator", () -> {
            Authenticator.setDefault(null);
            say(get("/a/auth"));
        });
        step("a proxy", () -> {
            Authenticator.setDefault(asking("proxy"));
            var server = new InetSocketAddress("127.0.0.1", listener.getLocalPort());
            var proxy = new Proxy(Proxy.Type.HTTP, server);
            routes.put("/pa", "PROXYREALM PX");
            for (int i = 0; i < 2; i++) {
                var c = (HttpURLConnection) URI.create("http://nohost.invalid/pa").toURL()
                        .openConnection(proxy);
                say("code", c::getResponseCode);
                say("read back", () -> c.getRequestProperty("Proxy-Authorization"));
            }
            // Where in the head credentials that are sent ahead stand does not matter.
            String proof = " | Proxy-authorization: Basic dTpw";
            for (int i = 0; i < log.size(); i++) {
                if (log.get(i).contains(proof)) {
                    log.set(i, log.get(i).replace(proof, "") + proof);
                }
            }
        });
        System.exit(0);
    }
}
