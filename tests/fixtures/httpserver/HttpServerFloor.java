import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import brolga.internal.TestHooks;
import com.sun.net.httpserver.HttpServer;

/**
 * Limits of this server's own: what a fast start buys, what a kept connection carries over,
 * what trailers may hold, and which connections count as idle. The properties are read when a
 * server is made, so each case has a server with its own. It does not run on the JVM.
 */
public class HttpServerFloor {
    static final int MB = 1024 * 1024;
    /** Seconds to wait for what should happen, ample also with a collection at every allocation. */
    static final int PATIENCE = 60;

    static HttpServer make() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1000);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/ok", e -> {
            e.sendResponseHeaders(200, 2);
            e.getResponseBody().write("ok".getBytes());
            e.close();
        });
        server.start();
        return server;
    }

    static Socket open(HttpServer server, String text) throws IOException {
        Socket socket = new Socket("127.0.0.1", server.getAddress().getPort());
        socket.setSoTimeout(PATIENCE * 1000);
        write(socket, text);
        return socket;
    }

    static void write(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** One response head and as many bytes as it says, or "nothing". */
    static String answer(Socket socket) {
        try {
            InputStream in = socket.getInputStream();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int b = in.read();
                if (b < 0) {
                    return "nothing";
                }
                head.append((char) b);
            }
            int at = head.indexOf("-length: ");
            if (at >= 0) {
                in.readNBytes(Integer.parseInt(head.substring(at + 9, head.indexOf("\r", at))));
            }
            return head.substring(9, 12);
        } catch (IOException failed) {
            return "nothing";
        }
    }

    /** A body sent fast and then not at all is given up after the cap, however much came. */
    static void stalledRequest() throws Exception {
        HttpServer server = make();
        CountDownLatch failed = new CountDownLatch(1);
        server.createContext("/body", e -> {
            try {
                e.getRequestBody().transferTo(java.io.OutputStream.nullOutputStream());
            } catch (IOException slow) {
                failed.countDown();
                throw slow;
            }
        });
        try (Socket socket = open(server,
                "POST /body HTTP/1.1\r\nHost: x\r\nContent-Length: " + 64 * MB + "\r\n\r\n")) {
            byte[] bytes = new byte[MB];
            for (int i = 0; i < 16; i++) {
                socket.getOutputStream().write(bytes);
            }
            System.out.println("a request that stalls after 16 MB is given up "
                    + failed.await(PATIENCE, TimeUnit.SECONDS));
        }
        server.stop(0);
    }

    static void stalledResponse() throws Exception {
        HttpServer server = make();
        CountDownLatch failed = new CountDownLatch(1);
        server.createContext("/flood", e -> {
            e.sendResponseHeaders(200, 0);
            byte[] bytes = new byte[65536];
            try {
                for (int i = 0; i < 2048; i++) {
                    e.getResponseBody().write(bytes);
                }
            } catch (IOException slow) {
                failed.countDown();
                throw slow;
            }
        });
        try (Socket socket = open(server, "GET /flood HTTP/1.1\r\nHost: x\r\n\r\n")) {
            socket.getInputStream().readNBytes(16 * MB);
            System.out.println("a response that stalls after 16 MB is given up "
                    + failed.await(PATIENCE, TimeUnit.SECONDS));
        }
        server.stop(0);
    }

    /** What the server sends itself has its own time, long after the last response's. */
    static void keptConnection() throws Exception {
        System.setProperty("sun.net.httpserver.maxRspTime", "1");
        HttpServer server = make();
        System.clearProperty("sun.net.httpserver.maxRspTime");
        String first = "GET /ok HTTP/1.1\r\nHost: x\r\n\r\n";
        try (Socket expecting = open(server, first); Socket missing = open(server, first);
                Socket bad = open(server, first)) {
            answer(expecting);
            answer(missing);
            answer(bad);
            Thread.sleep(2000);
            write(expecting, "POST /ok HTTP/1.1\r\nHost: x\r\nExpect: 100-continue\r\n"
                    + "Content-Length: 2\r\n\r\n");
            String interim = answer(expecting);
            write(expecting, "hi");
            System.out.println("kept, later: " + interim + " then " + answer(expecting));
            write(missing, "GET /none HTTP/1.1\r\nHost: x\r\n\r\n");
            System.out.println("kept, later: " + answer(missing));
            write(bad, "bad\r\n\r\n");
            System.out.println("kept, later: " + answer(bad));
        }
        server.stop(0);
    }

    /** Sends trailers to a handler that reads them, and gives how the read ended. */
    static String trailers(String limit, String sent) throws Exception {
        if (limit != null) {
            System.setProperty("sun.net.httpserver.maxReqHeaderSize", limit);
        }
        HttpServer server = make();
        System.clearProperty("sun.net.httpserver.maxReqHeaderSize");
        String[] ended = {"the handler still reads"};
        CountDownLatch over = new CountDownLatch(1);
        server.createContext("/body", e -> {
            try {
                e.getRequestBody().readAllBytes();
                ended[0] = "read";
                e.sendResponseHeaders(200, -1);
            } catch (IOException failed) {
                ended[0] = "failed, " + failed.getMessage();
                e.close();
            }
            over.countDown();
        });
        try (Socket socket = open(server, "POST /body HTTP/1.1\r\nHost: x\r\n"
                + "Transfer-Encoding: chunked\r\n\r\n0\r\n")) {
            try {
                write(socket, sent);
            } catch (IOException closed) {
                // Given up while it was still sending.
            }
            over.await(PATIENCE, TimeUnit.SECONDS);
        }
        server.stop(0);
        return ended[0];
    }

    static void trailerLimits() throws Exception {
        String line = "T: " + "a".repeat(600) + "\r\n";
        System.out.println("one trailer line within the limit: " + trailers("1000", line + "\r\n"));
        System.out.println("two lines past it together: " + trailers("1000", line + line + "\r\n"));
        System.out.println("201 trailer fields: " + trailers(null, "T: 1\r\n".repeat(201) + "\r\n"));
    }

    static void largeTrailers() throws Exception {
        System.out.println("a line without end, no header limit: "
                + trailers("-1", "T: " + "a".repeat(40 * MB)));

        System.setProperty("sun.net.httpserver.maxReqHeaderSize", "-1");
        HttpServer server = make();
        System.clearProperty("sun.net.httpserver.maxReqHeaderSize");
        AtomicInteger refused = new AtomicInteger();
        server.createContext("/body", e -> {
            try {
                e.getRequestBody().readAllBytes();
            } catch (IOException failed) {
                if (failed.getMessage().contains("too many large request heads")) {
                    refused.incrementAndGet();
                }
                throw failed;
            }
        });
        // 300 unfinished trailers of 200 KiB are 60 MB, past what the connections may hold.
        List<Socket> open = new ArrayList<>();
        String head = "POST /body HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n0\r\nT: "
                + "a".repeat(200_000);
        for (int i = 0; i < 300; i++) {
            try {
                open.add(open(server, head));
            } catch (IOException closed) {
                // Given up while it was still sending.
            }
        }
        for (int i = 0; i < PATIENCE * 10 && refused.get() == 0; i++) {
            Thread.sleep(100);
        }
        System.out.println("trailers count against what all may hold: " + (refused.get() > 0));
        for (Socket socket : open) {
            socket.close();
        }
        server.stop(0);
    }

    /** A connection whose unread body is still coming is not one to give up for another. */
    static void draining(String property, String value) throws Exception {
        System.setProperty(property, value);
        HttpServer server = make();
        System.clearProperty(property);
        server.createContext("/unread", e -> e.sendResponseHeaders(204, -1));
        try (Socket slow = open(server,
                "POST /unread HTTP/1.1\r\nHost: x\r\nContent-Length: 4\r\n\r\nab")) {
            answer(slow);
            Thread.sleep(200);
            try (Socket other = open(server, "GET /ok HTTP/1.1\r\nHost: x\r\n\r\n")) {
                String answered = answer(other);
                if (property.endsWith("maxIdleConnections")) {
                    Thread.sleep(200);
                    write(other, "GET /ok HTTP/1.1\r\nHost: x\r\n\r\n");
                    answered += " then " + answer(other);
                }
                write(slow, "cdGET /ok HTTP/1.1\r\nHost: x\r\n\r\n");
                System.out.println(property + " " + value + " while one drains: it goes on with "
                        + answer(slow) + ", the other got " + answered);
            }
        }
        server.stop(0);
    }

    public static void main(String[] args) throws Exception {
        TestHooks.shortenHttpWaits(2_000_000_000L);
        stalledRequest();
        stalledResponse();
        // The cases below end at limits of their own. With a collection at every allocation the 300
        // connections take more than 20 s to open, so no wait may give the first ones up before.
        TestHooks.shortenHttpWaits(600_000_000_000L);
        keptConnection();
        trailerLimits();
        if (!"no".equals(System.getenv("HTTP_LARGE_HEADS"))) {
            largeTrailers();
        }
        draining("jdk.httpserver.maxConnections", "1");
        draining("sun.net.httpserver.maxIdleConnections", "1");
        System.exit(0);
    }
}
