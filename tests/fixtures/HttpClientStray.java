import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A peer that sends a second answer after the first, while requests take the connection again: no
 * request ever gets the second one. In the first part it arrives once the connection is back in the
 * pool, and the next request follows after a varying number of turns, none among them. In the
 * second, several threads check out at once, and the two writes have no wait between them.
 */
public class HttpClientStray {
    /** The serving end of the connection that took the last request. */
    static volatile OutputStream last;

    /** A connection beside the others, and its other end. */
    static Socket marker;
    static Socket marked;

    /**
     * Returns once what this thread wrote before has arrived, without giving up its turn. On macOS
     * it is still under way when the write returns, but a later byte does not overtake it.
     */
    static void arrived() throws IOException {
        marker.getOutputStream().write(1);
        InputStream in = marked.getInputStream();
        while (in.available() == 0) {
            Thread.onSpinWait();
        }
        in.read();
    }

    static byte[] answer(String body) {
        return ("HTTP/1.1 200 OK\r\nContent-Length: " + body.length() + "\r\n\r\n" + body)
                .getBytes(StandardCharsets.US_ASCII);
    }

    static void serve(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            // The client has closed when this end does. A reset frees the port at once, and macOS
            // has 16,384 of them for all programs.
            socket.setSoLinger(true, 0);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            byte[] head = new byte[4096];
            while (true) {
                int length = 0;
                while (length < 4 || head[length - 1] != '\n' || head[length - 3] != '\n') {
                    int count = in.read(head, length, head.length - length);
                    if (count < 0) {
                        return;
                    }
                    length += count;
                }
                String path = new String(head, 0, length, StandardCharsets.US_ASCII).split(" ")[1];
                byte[] own = answer(path);
                // The second answer is whole, or only its start.
                byte[] stray = path.hashCode() % 3 == 0
                        ? "HTTP/1.1 2".getBytes(StandardCharsets.US_ASCII) : answer("stray");
                last = out;
                out.write(own);
                if (path.startsWith("/many/")) {
                    out.write(stray);
                    arrived();
                }
            }
        } catch (IOException ended) {
            return;
        }
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket listening = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
                HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + listening.getLocalPort();
            marker = new Socket(listening.getInetAddress(), listening.getLocalPort());
            marker.setTcpNoDelay(true);
            marked = listening.accept();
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
            AtomicInteger wrong = new AtomicInteger();
            AtomicInteger asked = new AtomicInteger();
            // A virtual thread, whose write of a few bytes does not give up its turn.
            Thread.ofVirtual().start(() -> {
                for (int i = 0; i < 3000; i++) {
                    send(client, base, "/one/" + i, wrong, asked);
                    try {
                        // This thread writes it, so the next checkout follows at once.
                        last.write(i % 3 == 0
                                ? "HTTP/1.1 2".getBytes(StandardCharsets.US_ASCII)
                                : answer("stray"));
                        arrived();
                    } catch (IOException ended) {
                        // The client has ended the connection already.
                    }
                    for (int turn = 0; turn < i % 5; turn++) {
                        Thread.yield();
                    }
                }
            }).join();
            // Several checkouts at once.
            List<Thread> senders = new ArrayList<>();
            for (int s = 0; s < 8; s++) {
                int sender = s;
                senders.add(Thread.ofVirtual().start(() -> {
                    for (int i = 0; i < 250; i++) {
                        send(client, base, "/many/" + sender + "/" + i, wrong, asked);
                    }
                }));
            }
            for (Thread sender : senders) {
                sender.join();
            }
            System.out.println("wrong " + wrong.get() + " of " + asked.get());
        }
    }

    static void send(HttpClient client, String base, String path, AtomicInteger wrong,
            AtomicInteger asked) {
        asked.incrementAndGet();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + path)).build();
            String body = client.send(request, BodyHandlers.ofString()).body();
            if (!body.equals(path)) {
                wrong.incrementAndGet();
                System.out.println(path + " got " + body);
            }
        } catch (IOException | InterruptedException failed) {
            wrong.incrementAndGet();
            System.out.println(path + " failed: " + failed);
        }
    }
}
