import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

/**
 * 1,000 requests over 64 connections that are kept, to handlers on virtual threads. Each client
 * checks every answer against its own request.
 */
public class HttpServerLoad {
    static final int CONNECTIONS = 64;
    static final int REQUESTS = 1000;

    static String line(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int b; (b = in.read()) != '\n';) {
            if (b < 0) {
                throw new IOException("closed");
            }
            if (b != '\r') {
                text.append((char) b);
            }
        }
        return text.toString();
    }

    static void client(int port, int first, AtomicInteger right) {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            for (int i = first; i < REQUESTS; i += CONNECTIONS) {
                String sent = "request " + i;
                out.write(("POST /echo?" + i + " HTTP/1.1\r\nHost: x\r\nContent-Length: " + sent.length()
                        + "\r\n\r\n" + sent).getBytes(StandardCharsets.ISO_8859_1));
                int length = -1;
                for (String header = line(in); !header.isEmpty(); header = line(in)) {
                    if (header.startsWith("Content-length: ")) {
                        length = Integer.parseInt(header.substring(16));
                    }
                }
                String answer = new String(in.readNBytes(length), StandardCharsets.ISO_8859_1);
                if (answer.equals(i + " " + sent)) {
                    right.incrementAndGet();
                }
            }
        } catch (IOException failed) {
            System.out.println("client " + first + ": " + failed.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        // A slow machine can take longer than the usual 30 seconds between two requests.
        System.setProperty("sun.net.httpserver.idleInterval", "600");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), CONNECTIONS);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/echo", e -> {
            String sent = new String(e.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            byte[] answer = (e.getRequestURI().getQuery() + " " + sent)
                    .getBytes(StandardCharsets.ISO_8859_1);
            e.sendResponseHeaders(200, answer.length);
            try (OutputStream out = e.getResponseBody()) {
                out.write(answer);
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        AtomicInteger right = new AtomicInteger();
        Thread[] clients = new Thread[CONNECTIONS];
        for (int c = 0; c < CONNECTIONS; c++) {
            int first = c;
            clients[c] = Thread.ofVirtual().start(() -> client(port, first, right));
        }
        for (Thread client : clients) {
            client.join();
        }
        System.out.println(right.get() + " of " + REQUESTS + " answered over " + CONNECTIONS);
        server.stop(0);
    }
}
