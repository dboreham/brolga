import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** When a URL connection takes an authenticator, and who then shares what was accepted. */
public class UrlHttpSetAuthenticator {
    static String base;

    interface Call {
        void run(HttpURLConnection connection) throws Exception;
    }

    /** Asks for Basic credentials. */
    static void serve() throws IOException {
        var listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + listener.getLocalPort();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                while (true) {
                    var socket = listener.accept();
                    Thread.ofVirtual().start(() -> answer(socket));
                }
            } catch (IOException ignored) {
            }
        });
    }

    static void answer(Socket socket) {
        try (socket) {
            var in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.ISO_8859_1));
            in.readLine();
            boolean signed = false;
            for (String field; (field = in.readLine()) != null && !field.isEmpty();) {
                signed |= field.startsWith("Authorization: Basic ");
            }
            String head = signed ? "200 OK" : "401 Who\r\nWWW-Authenticate: Basic realm=\"R\"";
            socket.getOutputStream().write(("HTTP/1.1 " + head
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException ignored) {
        }
    }

    static final class Counting extends Authenticator {
        final AtomicInteger asked = new AtomicInteger();

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            asked.incrementAndGet();
            return new PasswordAuthentication("u", "p".toCharArray());
        }
    }

    static HttpURLConnection open(String url) throws IOException {
        var connection = (HttpURLConnection) URI.create(url).toURL().openConnection(Proxy.NO_PROXY);
        connection.setReadTimeout(60000);
        return connection;
    }

    static String tried(Call call, HttpURLConnection connection) {
        try {
            call.run(connection);
            return "ok";
        } catch (Exception thrown) {
            return thrown.getClass().getName() + ": " + thrown.getMessage();
        }
    }

    /** Whether an authenticator, or none, is taken after {@code first}. */
    static void after(String name, String url, Call first) throws IOException {
        var connection = open(url);
        String done = tried(first, connection);
        System.out.println(name + " | " + done.split(":")[0]);
        System.out.println("  one: " + tried(c -> c.setAuthenticator(new Counting()), connection));
        System.out.println("  null: " + tried(c -> c.setAuthenticator(null), connection));
        System.out.println("  field: " + tried(c -> c.setRequestProperty("a", "b"), connection));
    }

    static void moments() throws IOException {
        var closed = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        String refused = "http://127.0.0.1:" + closed.getLocalPort() + "/";
        closed.close();
        after("nothing", base, c -> {});
        after("disconnect", base, c -> c.disconnect());
        after("error stream", base, c -> c.getErrorStream());
        after("fields read", base, c -> c.getRequestProperties());
        after("proxy use", base, c -> c.usingProxy());
        after("connect", base, c -> c.connect());
        after("disconnected", base, c -> {
            c.connect();
            c.disconnect();
        });
        after("answer", base, c -> c.getResponseCode());
        after("output", base, c -> {
            c.setDoOutput(true);
            c.getOutputStream();
        });
        after("refused connect", refused, c -> c.connect());
        after("refused answer", refused, c -> c.getResponseCode());
        after("refused header", refused, c -> c.getHeaderField("a"));
        after("bad port", "http://127.0.0.1:70000/", c -> c.connect());
        after("no input", base, c -> {
            c.setDoInput(false);
            c.getInputStream();
        });
        after("no output", base, c -> c.getOutputStream());
        after("streaming without output", base, c -> {
            c.setChunkedStreamingMode(8);
            c.getResponseCode();
        });
        after("trace output", base, c -> {
            c.setRequestMethod("TRACE");
            c.setDoOutput(true);
            c.getOutputStream();
        });
        System.out.println("https before: "
                + tried(c -> c.setAuthenticator(new Counting()), open("https://127.0.0.1:1/")));
        System.out.println("https null: "
                + tried(c -> c.setAuthenticator(null), open("https://127.0.0.1:1/")));
    }

    static void get(String path, Authenticator own) throws IOException {
        var connection = open(base + path);
        connection.setAuthenticator(own);
        if (connection.getResponseCode() != 200) {
            throw new AssertionError(connection.getResponseCode());
        }
        connection.getInputStream().close();
    }

    static void sharing() throws Exception {
        var one = new Counting();
        var two = new Counting();
        get("/a/x", one);
        get("/a/y", one);
        System.out.println("the same one asked: " + one.asked);
        get("/a/x", two);
        System.out.println("another asked: " + two.asked);

        var replaced = open(base + "/a/z");
        replaced.setAuthenticator(two);
        replaced.setAuthenticator(one);
        replaced.getResponseCode();
        System.out.println("the later one counts: " + one.asked + " " + two.asked);

        // Two threads give one authenticator its first connection at the same moment.
        int askedAgain = 0;
        for (int round = 0; round < 50; round++) {
            var shared = new Counting();
            var together = new CountDownLatch(2);
            var connections = new HttpURLConnection[2];
            var threads = new Thread[2];
            for (int i = 0; i < 2; i++) {
                int at = i;
                connections[at] = open(base + "/a/" + at);
                threads[at] = Thread.ofPlatform().start(() -> {
                    try {
                        together.countDown();
                        together.await();
                        connections[at].setAuthenticator(shared);
                    } catch (Exception thrown) {
                        throw new AssertionError(thrown);
                    }
                });
            }
            for (var thread : threads) {
                thread.join();
            }
            connections[0].getResponseCode();
            connections[1].getResponseCode();
            askedAgain += shared.asked.get() - 1;
        }
        System.out.println("asked again by the second thread's: " + askedAgain);
    }

    public static void main(String[] args) throws Exception {
        serve();
        moments();
        sharing();
        System.exit(0);
    }
}
