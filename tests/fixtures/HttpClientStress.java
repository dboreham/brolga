import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Many exchanges at once on a few pooled connections, against a server that closes, stalls,
 * answers before the body, sends bytes after an answer and answers in small pieces. What it does
 * depends on the request's number alone, and each answer carries that number.
 */
public class HttpClientStress {
    static final long SEED = 797;
    static final int THREADS = 24;
    static final int EACH = 25;

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    static void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        return;
                    }
                    head.append((char) c);
                }
                String[] lines = head.toString().split("\r\n");
                String number = lines[0].split(" ")[1].substring(1);
                int body = 0;
                for (String line : lines) {
                    if (line.startsWith("Content-Length:")) {
                        body = Integer.parseInt(line.substring(16));
                    }
                }
                Random random = new Random(SEED * 1000003 + Integer.parseInt(number));
                boolean early = body > 0 && random.nextInt(3) == 0;
                if (!early) {
                    in.readNBytes(body);
                }
                if (random.nextInt(6) == 0) {
                    Thread.sleep(1 + random.nextInt(10));
                }
                boolean close = random.nextInt(8) == 0;
                String answer = "HTTP/1.1 200 OK\r\n"
                        + (close && random.nextBoolean() ? "Connection: close\r\n" : "")
                        + "Content-Length: " + number.length() + "\r\n\r\n" + number;
                // Bytes nobody asked for go in the write that ends the answer. Sent after it, they
                // could arrive after the next request, which no client can tell from its answer.
                String stray = random.nextInt(8) == 0
                        ? "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n-1" : "";
                int at = 0;
                if (random.nextInt(4) == 0) {
                    while (answer.length() - at > 12) {
                        int to = at + 1 + random.nextInt(12);
                        write(out, answer.substring(at, to));
                        at = to;
                        Thread.sleep(1);
                    }
                }
                write(out, answer.substring(at) + stray);
                if (early) {
                    in.readNBytes(body);
                }
                if (close) {
                    return;
                }
            }
        } catch (IOException | InterruptedException ended) {
            // The client closed a connection it would not use again.
        }
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("jdk.httpclient.connectionPoolSize", "4");
        System.setProperty("jdk.httpclient.enableAllMethodRetry", "true");
        ServerSocket server = new ServerSocket(0, 100, InetAddress.getByName("127.0.0.1"));
        String base = "http://127.0.0.1:" + server.getLocalPort() + "/";
        Thread accept = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    Thread serving = new Thread(() -> serve(socket));
                    serving.setDaemon(true);
                    serving.start();
                }
            } catch (IOException closed) {
                System.out.println("accept ended");
            }
        });
        accept.setDaemon(true);
        accept.start();

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        AtomicInteger right = new AtomicInteger();
        AtomicInteger wrong = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            int first = t * EACH;
            threads.add(Thread.ofVirtual().start(() -> {
                for (int number = first; number < first + EACH; number++) {
                    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + number));
                    Random random = new Random(SEED + number);
                    if (random.nextInt(3) == 0) {
                        request.POST(HttpRequest.BodyPublishers.ofByteArray(
                                new byte[1 + random.nextInt(2000)]));
                    }
                    try {
                        String body = client.send(request.build(),
                                HttpResponse.BodyHandlers.ofString()).body();
                        if (body.equals(Integer.toString(number))) {
                            right.incrementAndGet();
                        } else {
                            wrong.incrementAndGet();
                            System.out.println(number + " got " + body);
                        }
                    } catch (IOException | InterruptedException broken) {
                        failed.incrementAndGet();
                        System.out.println(number + " " + broken);
                    }
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        System.out.println("right " + right + " wrong " + wrong + " failed " + failed);
        client.close();
        System.out.println("terminated " + client.isTerminated());
    }
}
