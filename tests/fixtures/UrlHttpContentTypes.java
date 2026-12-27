import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** What asking for the content of many different types keeps: nothing. */
public class UrlHttpContentTypes {
    /** Makes a retained type name show in the memory in use. */
    static final String PADDING = "x".repeat(1000);
    static ServerSocket listener;
    static String base;
    static int asked;

    /** Answers with the path as the content type, on a connection that is kept. */
    static void serve() throws IOException {
        listener = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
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
            var out = socket.getOutputStream();
            for (String first; (first = in.readLine()) != null;) {
                for (String field; (field = in.readLine()) != null && !field.isEmpty();) {
                }
                String type = first.split(" ")[1].substring(1);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type
                        + "\r\nContent-Length: 2\r\n\r\nok").getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }
        } catch (IOException ignored) {
        }
    }

    static void rounds(int count) throws IOException {
        for (int i = 0; i < count; i++) {
            var url = URI.create(base + "/t/" + asked++ + PADDING).toURL();
            try (var in = (InputStream) url.openConnection().getContent()) {
                if (in.readAllBytes().length != 2) {
                    throw new AssertionError("round " + i);
                }
            }
        }
    }

    static long used() {
        System.gc();
        var runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    public static void main(String[] args) throws IOException {
        serve();
        int count = System.getenv("JRT_GC_STRESS") == null ? 20_000 : 200;
        rounds(count / 10);
        long before = used();
        rounds(count);
        long grown = used() - before;
        System.err.println("grown by " + grown);
        // Keeping them all would add more than 20,000 times 1 KiB.
        System.out.println("memory stays level: " + (grown < 8_000_000));
        System.exit(0);
    }
}
