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
 * A request that is given up while it waits for its handler's run, with no executor or in the
 * program's, lets go of its memory, and what stays of it holds a place under
 * the connection limit. It does not run on the JVM.
 */
public class HttpServerHeld {
    /** Seconds to wait for what should happen, ample also with a collection at every allocation. */
    static final int PATIENCE = 60;

    /** A server that reads the properties as it is made, one server at a time. */
    static synchronized HttpServer make(String[] properties) throws IOException {
        for (int i = 0; i < properties.length; i += 2) {
            System.setProperty(properties[i], properties[i + 1]);
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1000);
        for (int i = 0; i < properties.length; i += 2) {
            System.clearProperty(properties[i]);
        }
        return server;
    }

    static final class Held implements AutoCloseable {
        final HttpServer server;
        final CountDownLatch entered = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger blocked = new AtomicInteger();
        final ExecutorService pool;

        Held(String executor, String... properties) throws IOException {
            server = make(properties);
            pool = executor.equals("pool of one") ? Executors.newSingleThreadExecutor()
                    : executor.equals("virtual") ? Executors.newVirtualThreadPerTaskExecutor()
                    : null;
            server.setExecutor(pool);
            server.createContext("/ok", e -> e.sendResponseHeaders(204, -1));
            // Does not answer until released.
            server.createContext("/block", e -> {
                block();
                e.sendResponseHeaders(204, -1);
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

    static void say(StringBuilder out, String line) {
        out.append(line).append('\n');
    }

    interface Case {
        void run(StringBuilder out) throws Exception;
    }

    /** Runs the cases, which wait out time limits, side by side, and prints them in order. */
    static void together(Case... cases) throws InterruptedException {
        StringBuilder[] said = new StringBuilder[cases.length];
        Thread[] threads = new Thread[cases.length];
        for (int i = 0; i < cases.length; i++) {
            Case one = cases[i];
            StringBuilder out = said[i] = new StringBuilder();
            threads[i] = new Thread(() -> {
                try {
                    one.run(out);
                } catch (Exception failed) {
                    say(out, "failed: " + failed);
                }
            });
            threads[i].start();
        }
        for (int i = 0; i < cases.length; i++) {
            threads[i].join();
            System.out.print(said[i]);
        }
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

    /** Sends requests that expire before their handler's run can begin. */
    static void expire(List<Held> servers, int count, String head) throws IOException {
        List<Socket> open = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            for (Held held : servers) {
                open.add(open(held, head));
            }
        }
        for (Socket socket : open) {
            if (!answer(socket).equals("nothing")) {
                System.out.println("a queued request was answered");
            }
            socket.close();
        }
    }

    static void expire(Held held, int count, String head) throws IOException {
        expire(List.of(held), count, head);
    }

    static long used() {
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /**
     * Behind handlers that do not return, ten heads of a megabyte expire in each queue. Once
     * they have, the program holds much less than them.
     */
    static void queuedHeads() throws Exception {
        String[] properties = {"sun.net.httpserver.maxRspTime", "1",
                "sun.net.httpserver.maxReqHeaderSize", "2000000"};
        try (Held direct = new Held("no executor", properties);
                Held pool = new Held("pool of one", properties);
                Socket first = open(direct, get("/block", ""));
                Socket second = open(pool, get("/block", ""))) {
            direct.entered.await();
            pool.entered.await();
            long before = used();
            expire(List.of(direct, pool), 10, get("/ok", "X: " + "a".repeat(1_000_000) + "\r\n"));
            // For the connections' threads to end.
            Thread.sleep(500);
            System.out.println("20 MB of heads expired in two queues, and are let go "
                    + (used() - before < 10_000_000));
            direct.release.countDown();
            pool.release.countDown();
            System.out.println("then both answer " + (answersAgain(direct) && answersAgain(pool)));
        }
    }

    /** With no executor an expired request leaves the queue, and holds no place. */
    static void leftQueue(StringBuilder out) throws Exception {
        try (Held held = new Held("no executor", "sun.net.httpserver.maxRspTime", "1",
                "jdk.httpserver.maxConnections", "3");
                Socket blocker = open(held, get("/block", ""))) {
            held.entered.await();
            expire(held, 2, get("/ok", ""));
            Thread.sleep(300);
            say(out, "no executor: two expired in the queue, a new connection is refused "
                    + refused(held));
            say(out, "no executor: with a handler running, " + held.stop());
        }
    }

    /** At the limit: the handler's run that outlived its connection, and two queued requests. */
    static void queuedPlaces(String executor, StringBuilder out) throws Exception {
        try (Held held = new Held(executor, "sun.net.httpserver.maxRspTime", "1",
                "jdk.httpserver.maxConnections", "3");
                Socket blocker = open(held, get("/block", ""))) {
            held.entered.await();
            expire(held, 2, get("/ok", ""));
            Thread.sleep(300);
            say(out, executor + ": two expired in the queue, a new connection is refused "
                    + refused(held));
            held.release.countDown();
            say(out, executor + ": released, then answers " + answersAgain(held));
        }
        try (Held held = new Held(executor, "sun.net.httpserver.maxRspTime", "1");
                Socket blocker = open(held, get("/block", ""))) {
            held.entered.await();
            expire(held, 2, get("/ok", ""));
            say(out, executor + ": with requests expired in the queue, " + held.stop());
        }
    }

    public static void main(String[] args) throws Exception {
        queuedHeads();
        together(HttpServerHeld::leftQueue, out -> queuedPlaces("pool of one", out));
        System.exit(0);
    }
}
