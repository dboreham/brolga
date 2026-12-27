import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** What an {@code http} URL refuses or does differently on purpose. */
public class UrlHttpStrict {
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
                if (route.startsWith("TRICKLE ") || route.startsWith("FLOOD ")) {
                    endless(in, out, route);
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

    /** Whether the client closed the connection of the last endless answer. */
    static CountDownLatch closed;

    /**
     * Sends {@code TRICKLE head|piece} with a piece each second, or {@code FLOOD head|piece} as
     * fast as it goes, until the client closes.
     */
    static void endless(InputStream in, OutputStream out, String route)
            throws IOException, InterruptedException {
        String[] parts = route.substring(route.indexOf(' ') + 1).split("[|]");
        var latch = closed;
        var writer = new Thread(() -> {
            try {
                out.write(parts[0].getBytes(StandardCharsets.ISO_8859_1));
                byte[] piece = parts[1].getBytes(StandardCharsets.ISO_8859_1);
                while (latch.getCount() > 0) {
                    out.write(piece);
                    out.flush();
                    if (route.startsWith("TRICKLE")) {
                        Thread.sleep(1000);
                    }
                }
            } catch (IOException | InterruptedException ended) {
                latch.countDown();
            }
        });
        writer.setDaemon(true);
        writer.start();
        try {
            in.read();
        } finally {
            latch.countDown();
        }
    }

    /** Signs in with a password of its own, and calls itself equal to every other. */
    static final class Login extends Authenticator {
        private final String password;

        Login(String password) {
            this.password = password;
        }

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            say("asked " + password);
            return new PasswordAuthentication("u", password.toCharArray());
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Login;
        }

        @Override
        public int hashCode() {
            return 1;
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
        System.out.println("  " + clean(String.valueOf(text)).replace("\r", "\\r"));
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
        String[][] answers = {
            {"two lengths", "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\nabc"},
            {"the same length twice", "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 2\r\n\r\nab"},
            {"a listed length", "HTTP/1.1 200 OK\r\nContent-Length: 2, 2\r\n\r\nab"},
            {"a negative length", "HTTP/1.1 200 OK\r\nContent-Length: -1\r\n\r\nab"},
            {"a signed length", "HTTP/1.1 200 OK\r\nContent-Length: +1\r\n\r\nab"},
            {"length and chunks", "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Length: 2\r\n\r\n0\r\n\r\n"},
            {"two codings", "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip, chunked\r\n\r\n0\r\n\r\n"},
            {"another coding", "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip\r\n\r\nraw"},
            {"chunks in HTTP/1.0", "HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"},
            {"a blank before the colon", "HTTP/1.1 200 OK\r\nContent-Length : 2\r\n\r\nab"},
            {"a line without a colon", "HTTP/1.1 200 OK\r\njunk\r\nContent-Length: 2\r\n\r\nab"},
            {"a bare CR", "HTTP/1.1 200 OK\r\nA: x\ry\r\nContent-Length: 2\r\n\r\nab"},
            {"a head cut short", "HTTP/1.1 200 OK\r\nContent-Le"},
            {"a bad chunk size", "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n"},
        };
        for (String[] one : answers) {
            routes.put("/x", "CLOSE" + one[1]);
            step(one[0], () -> say("body", () -> text(open("/x").getInputStream())));
        }
        step("a head that stalls", () -> {
            routes.put("/half", "HANGHTTP/1.1 200 OK\r\nContent-Le");
            var c = open("/half");
            c.setReadTimeout(200);
            say("code", c::getResponseCode);
        });
        step("field names", () -> {
            var c = open("/a");
            for (String name : new String[] {"A B", "", "A:b", "A\n"}) {
                say("set", () -> { c.setRequestProperty(name, "1"); return ""; });
                say("add", () -> { c.addRequestProperty(name, "1"); return ""; });
            }
            for (String value : new String[] {"1\r\nB: 2", "1\n", "1\n 2", "\u0001"}) {
                say("set", () -> { c.setRequestProperty("A", value); return ""; });
            }
            say("properties", c::getRequestProperties);
        });
        step("a POST that gets no answer is not sent again", () -> {
            routes.put("/die", "CLOSE");
            var c = open("/die");
            c.setDoOutput(true);
            c.getOutputStream().write('p');
            say("code", c::getResponseCode);
        });
        step("305 is not followed", () -> {
            routes.put("/r305", reply("305 Use Proxy", "moved", "Location: /a"));
            var c = open("/r305");
            say("code", c::getResponseCode);
            say("body", () -> text(c.getInputStream()));
        });
        step("user information through a proxy", () -> {
            var proxy = new Proxy(Proxy.Type.HTTP,
                    new InetSocketAddress("127.0.0.1", listener.getLocalPort()));
            var c = (HttpURLConnection) new URL("http://u:secret@nohost.invalid/x?y")
                    .openConnection(proxy);
            say("code", c::getResponseCode);
        });
        step("a SOCKS proxy", () -> {
            var proxy = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", 1));
            var c = (HttpURLConnection) new URL(base + "/a").openConnection(proxy);
            say("code", c::getResponseCode);
        });
        step("a Digest challenge", () -> {
            Authenticator.setDefault(new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    say("asked");
                    return new PasswordAuthentication("u", "p".toCharArray());
                }
            });
            routes.put("/dg", reply("401 Who", "no",
                    "WWW-Authenticate: Digest realm=\"D\", nonce=\"n\", qop=\"auth\""));
            var c = open("/dg");
            say("code", c::getResponseCode);
        });
        step("a blank in the address", () -> {
            var c = (HttpURLConnection) new URL(base + "/a b").openConnection();
            say("code", c::getResponseCode);
        });
        step("a request that says close is the connection's last", () -> {
            var c = open("/keeps");
            c.setRequestProperty("Connection", "close");
            say(text(c.getInputStream()));
            say(get("/keeps"));
        });
        step("disconnect ends a read at once", () -> {
            routes.put("/stall", "HANGHTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabc");
            var c = open("/stall");
            c.setReadTimeout(0);
            var in = c.getInputStream();
            var reader = new Thread(() -> say("read", () -> in.readAllBytes().length));
            reader.start();
            Thread.sleep(200);
            long from = System.nanoTime();
            c.disconnect();
            reader.join();
            say("within two seconds " + (System.nanoTime() - from < 2_000_000_000L));
        });
        step("authenticators that are equal share nothing", () -> {
            routes.put("/own/x", "REALM own");
            var first = new Login("pA");
            var second = new Login("pB");
            for (Login login : new Login[] {first, first, second, second, first}) {
                var c = open("/own/x");
                c.setAuthenticator(login);
                say("body", () -> text(c.getInputStream()));
            }
            // Nor a connection, where no password is asked for.
            for (Login login : new Login[] {first, second, first}) {
                var c = open("/plain");
                c.setAuthenticator(login);
                say("body", () -> text(c.getInputStream()));
            }
        });
        for (String field : new String[] {"Content-Length: 5", "Transfer-Encoding: chunked"}) {
            step("204 with " + field, () -> {
                routes.put("/204", "HTTP/1.1 204 No Content\r\n" + field + "\r\n\r\n");
                say("code", () -> open("/204").getResponseCode());
                say(get("/after204"));
            });
        }
        step("a long rest is not read away", () -> {
            routes.put("/long", reply("200 OK", "x".repeat(100_000)));
            open("/long").getInputStream().close();
            Thread.sleep(500);
            say(get("/after-long"));
        });
        step("an idle connection is kept for more than five seconds", () -> {
            say(get("/idle"));
            Thread.sleep(7000);
            say(get("/idle"));
        });
        String chunked = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n";
        String[][] endless = {
            {"a body that trickles", "TRICKLE HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n|x"},
            {"a chunk extension that trickles", "TRICKLE " + chunked + "1;a=|b"},
            {"trailers that trickle", "TRICKLE " + chunked + "0\r\nT: |t"},
            {"chunks that are mostly extension",
                "FLOOD " + chunked + "|1;a=" + "b".repeat(4000) + "\r\nx\r\n"},
        };
        for (String[] one : endless) {
            step("closing " + one[0], () -> {
                closed = new CountDownLatch(1);
                routes.put("/endless", one[1]);
                open("/endless").getInputStream().close();
                say("the server saw its socket close: " + closed.await(9, TimeUnit.SECONDS));
                // Ends the server's side if the client did not.
                closed.countDown();
            });
        }
        System.exit(0);
    }
}
