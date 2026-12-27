import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

/**
 * A handler that still runs after its connection has closed, or has gone on to the next request,
 * holds a place under the connection limit, and its head stays counted in what all connections
 * share. It does not run on the JVM.
 */
public class HttpServerOutlived {
    /** Seconds to wait for what should happen, ample also with a collection at every allocation. */
    static final int PATIENCE = 60;

    static final class Held implements AutoCloseable {
        final HttpServer server;
        final CountDownLatch entered = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger blocked = new AtomicInteger();
        final ExecutorService pool;

        Held(String executor, String... properties) throws IOException {
            for (int i = 0; i < properties.length; i += 2) {
                System.setProperty(properties[i], properties[i + 1]);
            }
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1000);
            for (int i = 0; i < properties.length; i += 2) {
                System.clearProperty(properties[i]);
            }
            pool = executor.equals("pool of one") ? Executors.newSingleThreadExecutor()
                    : executor.equals("virtual") ? Executors.newVirtualThreadPerTaskExecutor()
                    : null;
            if (executor.equals("thrown")) {
                server.setExecutor(task -> {
                    new Thread(task).start();
                    try {
                        entered.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    throw new IllegalStateException("after starting it");
                });
            } else {
                server.setExecutor(pool);
            }
            server.createContext("/ok", e -> e.sendResponseHeaders(204, -1));
            // Does not answer until released.
            server.createContext("/block", e -> {
                block();
                e.sendResponseHeaders(204, -1);
            });
            // Answers, and returns only when released.
            server.createContext("/after", e -> {
                e.sendResponseHeaders(204, -1);
                e.close();
                block();
            });
            server.start();
        }

        void block() {
            blocked.incrementAndGet();
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
            if (pool != null) {
                pool.shutdown();
            }
        }

        /** Whether stop returns in time while things are as they are. */
        String stop() {
            long start = System.nanoTime();
            server.stop(0);
            return "stop returned in time " + (System.nanoTime() - start < 5_000_000_000L);
        }
    }

    static Socket open(Held held, String text) throws IOException {
        Socket socket = new Socket("127.0.0.1", held.server.getAddress().getPort());
        socket.setSoTimeout(PATIENCE * 1000);
        try {
            socket.getOutputStream().write(text.getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException closed) {
            // Refused while it was still sending.
        }
        return socket;
    }

    static String get(String path, String more) {
        return "GET " + path + " HTTP/1.1\r\nHost: x\r\n" + more + "\r\n";
    }

    /** The status of one response without a body, or "nothing". */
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
            return head.substring(9, 12);
        } catch (SocketTimeoutException slow) {
            return "still waiting";
        } catch (IOException failed) {
            return "nothing";
        }
    }

    /** Whether the server closes a new connection at once, which it does when it has no place. */
    static boolean refused(Held held) throws IOException {
        try (Socket socket = open(held, "")) {
            socket.setSoTimeout(2000);
            try {
                return socket.getInputStream().read() < 0;
            } catch (SocketTimeoutException admitted) {
                return false;
            } catch (IOException reset) {
                return true;
            }
        }
    }

    /** Asks until the server has a place again. */
    static boolean answersAgain(Held held) throws Exception {
        for (int i = 0; i < PATIENCE * 10; i++) {
            System.gc();
            try (Socket socket = open(held, get("/ok", "Connection: close\r\n"))) {
                if (answer(socket).equals("204")) {
                    return true;
                }
            }
            Thread.sleep(100);
        }
        return false;
    }

    /** Sends requests that their time limit ends. */
    static void expire(Held held, int count, String head) throws IOException {
        List<Socket> open = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            open.add(open(held, head));
        }
        for (Socket socket : open) {
            if (!answer(socket).equals("nothing")) {
                System.out.println("an expired request was answered");
            }
            socket.close();
        }
    }

    static void handlersWithoutConnections() throws Exception {
        try (Held held = new Held("virtual", "sun.net.httpserver.maxRspTime", "1",
                "jdk.httpserver.maxConnections", "2")) {
            expire(held, 2, get("/block", ""));
            Thread.sleep(300);
            System.out.println("two handlers outlive their connections, a new one is refused "
                    + refused(held));
            held.release.countDown();
            System.out.println("released, then answers " + answersAgain(held));
            held.release = new CountDownLatch(1);
            expire(held, 2, get("/block", ""));
            System.out.println("with handlers that outlive their connections, " + held.stop());
        }
    }

    /** An executor that starts the task and then throws: the run stays counted. */
    static void startedThenThrown() throws Exception {
        try (Held held = new Held("thrown", "jdk.httpserver.maxConnections", "1");
                Socket socket = open(held, get("/block", ""))) {
            String first = answer(socket);
            boolean full = refused(held);
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                held.release.countDown();
            });
            long start = System.nanoTime();
            releaser.start();
            held.server.stop(30);
            long took = System.nanoTime() - start;
            System.out.println("started, then thrown: " + first + ", a new one is refused " + full
                    + ", stop waited for it "
                    + (took > 900_000_000L && took < 25_000_000_000L));
        }
    }

    /** The next request on a kept connection waits while the handler before it holds the place. */
    static void handlersWithoutExchanges(boolean stop) throws Exception {
        try (Held held = new Held("virtual", "jdk.httpserver.maxConnections", "1");
                Socket socket = open(held, get("/after", ""))) {
            String first = answer(socket);
            held.entered.await();
            socket.getOutputStream().write(get("/ok", "").getBytes(StandardCharsets.ISO_8859_1));
            socket.setSoTimeout(500);
            String early = answer(socket);
            socket.setSoTimeout(PATIENCE * 1000);
            if (stop) {
                System.out.println("with a request waiting for a place, " + held.stop()
                        + ", it got " + answer(socket));
            } else {
                held.release.countDown();
                System.out.println("kept: " + first + ", then " + early + ", released "
                        + answer(socket));
            }
        }
    }

    /**
     * Handlers that outlive their connections keep their heads of 380 KB, which stay counted in
     * the 32 MB all connections share: not all of 100 such requests are read.
     */
    static void sharedHeads() throws Exception {
        try (Held held = new Held("virtual")) {
            String head = get("/after", "Connection: close\r\nX: " + "a".repeat(380_000) + "\r\n");
            int answered = 0;
            for (int i = 0; i < 100; i++) {
                try (Socket socket = open(held, head)) {
                    if (answer(socket).equals("204")) {
                        answered++;
                    }
                }
            }
            System.out.println("heads that handlers keep stay counted "
                    + (answered > 50 && answered < 100));
            held.release.countDown();
            boolean again = false;
            for (int i = 0; i < PATIENCE * 10 && !again; i++) {
                try (Socket socket = open(held, head)) {
                    again = answer(socket).equals("204");
                }
                Thread.sleep(100);
            }
            System.out.println("released, another is read " + again);
        }
    }

    public static void main(String[] args) throws Exception {
        handlersWithoutConnections();
        startedThenThrown();
        handlersWithoutExchanges(false);
        handlersWithoutExchanges(true);
        if (!"no".equals(System.getenv("HTTP_LARGE_HEADS"))) {
            sharedHeads();
        }
        System.exit(0);
    }
}
