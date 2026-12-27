import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/**
 * What URL connections keep for the authenticators they were given: nothing once the program has
 * dropped one, and nothing shared between two that call themselves equal.
 */
public class UrlHttpAuthenticators {
    static ServerSocket listener;
    static String base;

    /**
     * Asks for Basic credentials and answers with the connection's number. The connection is
     * kept only for paths under {@code /kept}.
     */
    static void serve() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + listener.getLocalPort();
        Thread.ofPlatform().daemon().start(() -> {
            int count = 0;
            try {
                while (true) {
                    var socket = listener.accept();
                    int number = ++count;
                    Thread.ofVirtual().start(() -> answer(socket, number));
                }
            } catch (IOException ignored) {
            }
        });
    }

    static void answer(Socket socket, int number) {
        try (socket) {
            var in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.ISO_8859_1));
            var out = socket.getOutputStream();
            for (String first; (first = in.readLine()) != null;) {
                boolean signed = false;
                for (String field; (field = in.readLine()) != null && !field.isEmpty();) {
                    signed |= field.startsWith("Authorization: Basic ");
                }
                boolean keep = first.startsWith("GET /kept");
                String body = Integer.toString(number);
                String head = signed ? "200 OK" : "401 Who\r\nWWW-Authenticate: Basic realm=\"R\"";
                out.write(("HTTP/1.1 " + head + "\r\nContent-Length: " + body.length()
                        + (keep ? "" : "\r\nConnection: close") + "\r\n\r\n" + body)
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                if (!keep) {
                    return;
                }
            }
        } catch (IOException ignored) {
        }
    }

    /** One that calls itself equal to every other one. */
    static final class Same extends Authenticator {
        /** Makes a retained authenticator show in the memory in use. */
        private final byte[] ballast = new byte[1024];
        int asked;

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            asked++;
            return new PasswordAuthentication("u", "p".repeat(ballast.length).toCharArray());
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Same;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    /** One whose own methods must not be what tells it apart. */
    static final class Touchy extends Authenticator {
        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            return new PasswordAuthentication("u", "p".toCharArray());
        }

        @Override
        public boolean equals(Object other) {
            throw new AssertionError("equals");
        }

        @Override
        public int hashCode() {
            throw new AssertionError("hashCode");
        }

        @Override
        public String toString() {
            throw new AssertionError("toString");
        }
    }

    static HttpURLConnection open(String path, Authenticator own) throws IOException {
        var connection = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        connection.setReadTimeout(60000);
        connection.setAuthenticator(own);
        return connection;
    }

    /** The number of the connection that answered. */
    static String answered(HttpURLConnection connection) throws IOException {
        if (connection.getResponseCode() != 200) {
            throw new AssertionError(connection.getResponseCode());
        }
        try (var in = connection.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    /** A connection used by an authenticator that nothing holds afterwards. */
    static String dropped() throws IOException {
        return answered(open("/kept/a", new Same()));
    }

    static void sharing() throws IOException {
        var one = new Same();
        var two = new Same();
        String first = answered(open("/kept/a", one));
        String again = answered(open("/kept/a", one));
        String other = answered(open("/kept/a", two));
        System.out.println("its own kept connection again: " + first.equals(again));
        System.out.println("an equal one has another: " + !first.equals(other));
        System.out.println("each asked once: " + (one.asked == 1 && two.asked == 1));

        var held = open("/kept/a", new Same());
        System.gc();
        System.out.println("a connection keeps its authenticator's: " + !answered(held).isEmpty());

        String gone = dropped();
        System.gc();
        var next = new Same();
        String fresh = answered(open("/kept/a", next));
        System.out.println("a later one does not get a dropped one's connection: "
                + (!fresh.equals(gone) && next.asked == 1));
    }

    static void rounds(int count) throws IOException {
        for (int i = 0; i < count; i++) {
            var own = new Same();
            answered(open("/a", own));
            if (own.asked != 1) {
                throw new AssertionError("asked " + own.asked + " times in round " + i);
            }
        }
    }

    static long used() throws IOException {
        System.gc();
        // What was kept for collected authenticators goes when the next one is given.
        rounds(1);
        System.gc();
        var runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    public static void main(String[] args) throws IOException {
        serve();
        sharing();
        var touchy = new Touchy();
        System.out.println("its own methods are left alone: "
                + answered(open("/kept/b", touchy)).equals(answered(open("/kept/b", touchy))));
        int count = System.getenv("JRT_GC_STRESS") == null ? 20_000 : 200;
        rounds(count / 10);
        long before = used();
        rounds(count);
        // Keeping them all would add more than 20,000 times 2 KiB.
        System.out.println("memory stays level: " + (used() - before < 8_000_000));
        System.exit(0);
    }
}
