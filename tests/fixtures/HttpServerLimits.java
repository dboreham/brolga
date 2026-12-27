import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;

/**
 * What a client can't do to the server: hold it by staying silent, by sending or taking slowly, or
 * fill it with request heads. The times are set short by the properties of the JDK's server, and
 * the limits are this server's own where the JVM has none.
 */
public class HttpServerLimits {
    static int port;
    static final CountDownLatch bodyFailed = new CountDownLatch(1);
    static final CountDownLatch writeFailed = new CountDownLatch(1);

    static Socket open(String text) throws IOException {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(20_000);
        socket.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));
        return socket;
    }

    /** Whether the server ends the connection, after whatever it still sends. */
    static boolean ended(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            byte[] buffer = new byte[4096];
            while (in.read(buffer) >= 0) {
                // Only the end matters.
            }
            return true;
        } catch (java.net.SocketTimeoutException waiting) {
            return false;
        } catch (IOException reset) {
            return true;
        }
    }

    static boolean answers() throws IOException {
        try (Socket socket = open("GET /ok HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")) {
            return new String(socket.getInputStream().readAllBytes()).endsWith("ok");
        }
    }

    /** 300 heads of 200 KiB are 60 MB, past what the connections may hold together. */
    static void largeHeads() throws Exception {
        List<Socket> large = new ArrayList<>();
        String head = "GET /ok HTTP/1.1\r\nHost: x\r\nX: " + "a".repeat(200_000);
        for (int i = 0; i < 300; i++) {
            try {
                large.add(open(head));
            } catch (IOException refused) {
                // Closed while it was still sending.
            }
        }
        System.out.println("answers beside many large heads " + answers());
        for (Socket socket : large) {
            socket.close();
        }
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("sun.net.httpserver.idleInterval", "1");
        System.setProperty("sun.net.httpserver.maxReqTime", "2");
        System.setProperty("sun.net.httpserver.maxRspTime", "2");
        System.setProperty("jdk.httpserver.maxConnections", "600");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1000);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        port = server.getAddress().getPort();
        server.createContext("/ok", e -> {
            e.sendResponseHeaders(200, 2);
            e.getResponseBody().write("ok".getBytes());
            e.close();
        });
        server.createContext("/body", e -> {
            try {
                e.getRequestBody().readAllBytes();
            } catch (IOException slow) {
                bodyFailed.countDown();
                throw slow;
            }
        });
        server.createContext("/flood", e -> {
            e.sendResponseHeaders(200, 0);
            byte[] bytes = new byte[65536];
            try {
                for (int i = 0; i < 4096; i++) {
                    e.getResponseBody().write(bytes);
                }
            } catch (IOException slow) {
                writeFailed.countDown();
                throw slow;
            }
        });
        server.start();

        Socket idle = open("GET /ok HTTP/1.1\r\nHost: x\r\n\r\n");
        System.out.println("an idle connection ends " + ended(idle));
        System.out.println("an unfinished head ends " + ended(open("GET /ok HT")));
        System.out.println("an unfinished body ends "
                + ended(open("POST /body HTTP/1.1\r\nHost: x\r\nContent-Length: 9\r\n\r\nabc")));
        bodyFailed.await();
        System.out.println("its handler was told");

        Socket deaf = open("GET /flood HTTP/1.1\r\nHost: x\r\n\r\n");
        writeFailed.await();
        System.out.println("a client that reads nothing is given up");
        deaf.close();

        System.out.println("a head past the size limit ends "
                + ended(open("GET /ok HTTP/1.1\r\nHost: x\r\nX: " + "a".repeat(400_000))));
        System.out.println("a head line without end ends " + ended(open("a".repeat(400_000))));

        if (!"no".equals(System.getenv("HTTP_LARGE_HEADS"))) {
            largeHeads();
        }

        List<Socket> silent = new ArrayList<>();
        for (int i = 0; i < 700; i++) {
            silent.add(open(""));
        }
        System.out.println("answers beside more silent clients than it keeps " + answers());
        for (Socket socket : silent) {
            socket.close();
        }

        server.stop(0);
        System.out.println("stopped");
    }
}
