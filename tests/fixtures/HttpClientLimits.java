import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Every limit on an answer counts what was received, a value from a property is checked, and a
 * stream behind a publisher is closed once however its upload ends.
 */
public class HttpClientLimits {
    static volatile String answer;

    static void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int c = in.read();
                if (c < 0) {
                    return;
                }
                head.append((char) c);
            }
            // The body first, so that an upload that fails does so before there is an answer.
            int length = head.indexOf("Content-Length: ");
            if (length >= 0) {
                in.readNBytes(Integer.parseInt(
                        head.substring(length + 16, head.indexOf("\r", length))));
            } else if (head.indexOf("Transfer-encoding: chunked") >= 0) {
                StringBuilder body = new StringBuilder();
                while (!body.toString().endsWith("\r\n0\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        return;
                    }
                    body.append((char) c);
                }
            }
            out.write(answer.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            // The rest of the request, until the client is done with the connection.
            while (in.read() >= 0) {
                continue;
            }
        } catch (IOException ended) {
            return;
        }
    }

    static int port;

    static HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"));
    }

    static void show(String label, HttpRequest.Builder request) throws InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            String body = client.send(request.build(), BodyHandlers.ofString()).body();
            System.out.println(label + ": " + body);
        } catch (IOException | IllegalArgumentException thrown) {
            System.out.println(label + ": " + thrown.getClass().getSimpleName() + ": "
                    + thrown.getMessage().replace("\r", "<CR>").replace("\n", "<LF>"));
        }
    }

    static void answered(String label, String text) throws InterruptedException {
        answer = text;
        show(label, request());
    }

    static final String OK = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
    static final String CHUNKED = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n";

    static final class Counted extends ByteArrayInputStream {
        final AtomicInteger closes = new AtomicInteger();

        Counted(int length) {
            super("x".repeat(length).getBytes(StandardCharsets.US_ASCII));
        }

        @Override
        public void close() {
            closes.incrementAndGet();
        }
    }

    static void upload(String label, int streamed, long declared) throws InterruptedException {
        Counted stream = new Counted(streamed);
        BodyPublisher publisher = BodyPublishers.ofInputStream(() -> stream);
        if (declared >= 0) {
            publisher = BodyPublishers.fromPublisher(publisher, declared);
        }
        show(label, request().POST(publisher));
        // The upload has a thread of its own, which may still be on its way out.
        for (int i = 0; i < 200 && stream.closes.get() == 0; i++) {
            Thread.sleep(10);
        }
        Thread.sleep(50);
        System.out.println(label + ": closes " + stream.closes.get());
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket listening = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            port = listening.getLocalPort();
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try {
                        Socket socket = listening.accept();
                        Thread.ofVirtual().start(() -> serve(socket));
                    } catch (IOException closed) {
                        return;
                    }
                }
            });

            System.setProperty("jdk.http.maxHeaderSize", "256");
            answered("short head", OK);
            String blanks = " ".repeat(300);
            answered("blanks before a value",
                    "HTTP/1.1 200 OK\r\nX:" + blanks + "v\r\nContent-Length: 2\r\n\r\nok");
            answered("blanks after a value",
                    "HTTP/1.1 200 OK\r\nX: v" + blanks + "\r\nContent-Length: 2\r\n\r\nok");
            answered("folded blanks", "HTTP/1.1 200 OK\r\nX: v\r\n" + "          \r\n".repeat(30)
                    + "Content-Length: 2\r\n\r\nok");
            answered("long reason", "HTTP/1.1 200 " + "r".repeat(300) + "\r\n\r\n");
            String interim = "HTTP/1.1 102 " + "r".repeat(60) + "\r\n\r\n";
            answered("two interim answers", interim.repeat(2) + OK);
            answered("four interim answers", interim.repeat(4) + OK);
            answered("short trailer", CHUNKED + "2\r\nok\r\n0\r\nX: v\r\n\r\n");
            answered("blanks in a trailer",
                    CHUNKED + "2\r\nok\r\n0\r\nX:" + blanks + "v\r\n\r\n");
            answered("chunk extension", CHUNKED + "2;a=" + "e".repeat(1000)
                    + "\r\nok\r\n0\r\n\r\n");
            answered("long chunk extension", CHUNKED + "2;a=" + "e".repeat(4096)
                    + "\r\nok\r\n0\r\n\r\n");
            answered("blanks in a chunk line", CHUNKED + "2" + " ".repeat(4096)
                    + ";a\r\nok\r\n0\r\n\r\n");
            answered("zeros in a chunk size", CHUNKED + "0".repeat(4096) + "2\r\nok\r\n0\r\n\r\n");
            System.clearProperty("jdk.http.maxHeaderSize");

            answer = OK;
            String version = System.getProperty("java.version");
            System.setProperty("java.version", "1\r\nX-Injected: 1");
            show("version with a line end", request());
            show("own User-Agent", request().header("User-Agent", "mine"));
            System.setProperty("java.version", version);

            upload("whole body", 8, -1);
            upload("declared length", 8, 8);
            upload("too many bytes", 20000, 4);
            upload("too few bytes", 8, 9);
        }
    }
}
