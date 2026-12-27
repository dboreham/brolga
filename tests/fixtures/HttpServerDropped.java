import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

/**
 * Tasks the program's executor drops or keeps, and the collections the server causes to tell
 * them apart. Only the cases that say so collect by themselves. It does not run on the JVM.
 */
public class HttpServerDropped {
    /** Seconds to wait for what should happen, ample also with a collection at every allocation. */
    static final int PATIENCE = 60;

    enum Task { RUN, TWICE, DROP, KEEP }

    static final class Served implements AutoCloseable {
        final HttpServer server;
        /** What the executor does with the tasks to come. */
        volatile Task next = Task.RUN;
        final BlockingQueue<Runnable> kept = new LinkedBlockingQueue<>();
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch entered = new CountDownLatch(2);
        volatile Throwable reached;
        final AtomicInteger runs = new AtomicInteger();
        final Semaphore dropped = new Semaphore(0);

        Served(String... properties) throws IOException {
            for (int i = 0; i < properties.length; i += 2) {
                System.setProperty(properties[i], properties[i + 1]);
            }
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 100);
            for (int i = 0; i < properties.length; i += 2) {
                System.clearProperty(properties[i]);
            }
            server.setExecutor(task -> {
                if (next == Task.RUN) {
                    Thread thread = Thread.ofVirtual().unstarted(task);
                    thread.setUncaughtExceptionHandler((t, thrown) -> reached = thrown);
                    thread.start();
                } else if (next == Task.TWICE) {
                    Thread.ofVirtual().start(task);
                    Thread.ofVirtual().start(task);
                } else if (next == Task.KEEP) {
                    kept.add(task);
                } else {
                    dropped.release();
                }
            });
            server.createContext("/ok", e -> e.sendResponseHeaders(204, -1));
            server.createContext("/block", e -> {
                block();
                e.sendResponseHeaders(204, -1);
            });
            server.createContext("/after", e -> {
                e.sendResponseHeaders(204, -1);
                e.close();
                block();
            });
            server.createContext("/count", e -> {
                runs.incrementAndGet();
                e.sendResponseHeaders(204, -1);
            });
            server.createContext("/error", e -> {
                throw new Error("from the handler");
            });
            server.start();
        }

        void block() {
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
        }
    }

    static Socket open(Served served) throws IOException {
        Socket socket = new Socket("127.0.0.1", served.server.getAddress().getPort());
        socket.setSoTimeout(PATIENCE * 1000);
        return socket;
    }

    static Socket send(Socket socket, String path) throws IOException {
        socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: x\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        return socket;
    }

    /** The status of one response without a body, "nothing", or "still waiting". */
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
    static boolean refused(Served served) throws IOException {
        try (Socket socket = open(served)) {
            socket.setSoTimeout(200);
            try {
                return socket.getInputStream().read() < 0;
            } catch (SocketTimeoutException admitted) {
                return false;
            } catch (IOException reset) {
                return true;
            }
        }
    }

    /** Asks, without collecting, until the server has a place again. */
    static boolean answersAgain(Served served) throws Exception {
        served.next = Task.RUN;
        // Few attempts: many would make the program collect by its own allocations.
        for (int i = 0; i < 20; i++) {
            try (Socket socket = open(served)) {
                try {
                    send(socket, "/ok");
                } catch (IOException refused) {
                    // Closed while it was still sending.
                }
                if (answer(socket).equals("204")) {
                    return true;
                }
            }
            Thread.sleep(500);
        }
        return false;
    }

    static WeakReference<Object> canary() {
        return new WeakReference<>(new Object());
    }

    /** Whether every allocation collects, so that a canary tells nothing. */
    static boolean stressed() {
        WeakReference<Object> canary = canary();
        byte[] allocated = new byte[64];
        return canary.get() == null && allocated.length == 64;
    }

    /** Tasks dropped under a time limit, whose exchanges are given up and keep places. */
    static void givenUp() throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "2",
                "sun.net.httpserver.maxRspTime", "1")) {
            served.next = Task.DROP;
            try (Socket a = send(open(served), "/ok"); Socket b = send(open(served), "/ok")) {
                System.out.println("dropped, expired: " + answer(a) + ", " + answer(b));
            }
            System.out.println("then answers " + answersAgain(served));
        }
    }

    /** With no time limit only a collection can tell that nobody will answer. */
    static void neverGivenUp() throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "2")) {
            served.next = Task.DROP;
            for (int i = 0; i < 2; i++) {
                try (Socket socket = send(open(served), "/ok")) {
                    socket.shutdownOutput();
                    served.dropped.acquire();
                }
            }
            System.out.println("dropped, clients gone: then answers " + answersAgain(served));
        }
        try (Served served = new Served("jdk.httpserver.maxConnections", "2")) {
            served.next = Task.DROP;
            try (Socket a = send(open(served), "/ok"); Socket b = send(open(served), "/ok")) {
                served.dropped.acquire(2);
                boolean again = answersAgain(served);
                System.out.println("dropped, clients waiting: then answers " + again
                        + ", they got " + answer(a) + ", " + answer(b));
            }
        }
        try (Served served = new Served()) {
            served.next = Task.DROP;
            try (Socket socket = send(open(served), "/ok")) {
                socket.setSoTimeout(100);
                String got = "still waiting";
                for (int i = 0; i < PATIENCE * 5 && got.equals("still waiting"); i++) {
                    System.gc();
                    got = answer(socket);
                }
                System.out.println("dropped, and the program collects: " + got);
            }
        }
    }

    /** A task the program still holds is not dropped, however long and however full. */
    static void held() throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "1")) {
            served.next = Task.KEEP;
            try (Socket socket = send(open(served), "/ok")) {
                Runnable task = served.kept.take();
                Thread.sleep(1500);
                System.gc();
                boolean full = refused(served);
                socket.setSoTimeout(1500);
                String early = answer(socket);
                socket.setSoTimeout(PATIENCE * 1000);
                task.run();
                System.out.println("kept: full " + full + ", " + early + ", run " + answer(socket));
            }
        }
    }

    /** A connection waiting for a place finds that a dropped task's place came back. */
    static void waiterFindsDropped(Task first) throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "2",
                "sun.net.httpserver.maxRspTime", "5", "sun.net.httpserver.maxReqTime", "20")) {
            served.next = first;
            try (Socket a = send(open(served), "/ok"); Socket b = open(served)) {
                Runnable task = first == Task.KEEP ? served.kept.take() : null;
                if (task == null) {
                    served.dropped.acquire();
                }
                served.next = Task.RUN;
                String after = answer(send(b, "/after"));
                String expired = answer(a);
                send(b, "/ok");
                if (task != null) {
                    // By now the request waits, and has had its one collection. Its
                    // response's time runs while it waits.
                    Thread.sleep(500);
                    task.run();
                }
                b.setSoTimeout(10_000);
                System.out.println((task == null ? "waiting, the other task dropped: "
                        : "waiting, the other task run late: ")
                        + after + ", " + expired + ", " + answer(b));
            }
        }
    }

    /** Handlers that run take every place, and all tasks have begun. */
    static void noDrop() throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "2")) {
            try (Socket a = send(open(served), "/block"); Socket b = send(open(served), "/block")) {
                served.entered.await();
                Thread.sleep(1500);
                boolean stressed = stressed();
                WeakReference<Object> canary = canary();
                boolean full = refused(served) && refused(served) && refused(served);
                System.out.println("all begun: full " + full + ", no collection "
                        + (stressed || canary.get() != null));
                served.release.countDown();
            }
        }
    }

    /** Full for three seconds with a task that waits: a collection a second at most. */
    static void seldom() throws Exception {
        try (Served served = new Served("jdk.httpserver.maxConnections", "1")) {
            served.next = Task.KEEP;
            try (Socket socket = send(open(served), "/ok")) {
                Runnable task = served.kept.take();
                Thread.sleep(1500);
                boolean stressed = stressed();
                int collections = 0;
                long end = System.nanoTime() + 3_000_000_000L;
                while (System.nanoTime() - end < 0) {
                    WeakReference<Object> canary = canary();
                    refused(served);
                    // Slowly, so that the program's own allocations do not collect.
                    Thread.sleep(100);
                    if (canary.get() == null) {
                        collections++;
                    }
                }
                System.out.println("full with a task waiting: collects, seldom "
                        + (stressed || collections >= 1 && collections <= 4));
                task.run();
            }
        }
    }

    /** A handler's Error reaches the program's executor, and the connection closes. */
    static void error() throws Exception {
        try (Served served = new Served()) {
            try (Socket socket = send(open(served), "/error")) {
                String got = answer(socket);
                while (served.reached == null) {
                    Thread.sleep(10);
                }
                System.out.println("an Error: " + got + ", the executor got "
                        + served.reached.getMessage());
            }
        }
    }

    /** A task run twice at once runs its handler once. The JVM does not always answer it. */
    static void twiceAtOnce() throws Exception {
        try (Served served = new Served()) {
            served.next = Task.TWICE;
            int answered = 0;
            for (int i = 0; i < 20; i++) {
                try (Socket socket = send(open(served), "/count")) {
                    if (answer(socket).equals("204")) {
                        answered++;
                    }
                }
            }
            Thread.sleep(200);
            System.out.println("run twice at once: " + answered + " answered, "
                    + served.runs.get() + " runs");
        }
    }

    public static void main(String[] args) throws Exception {
        // The dropped ones first, while the program has allocated too little to collect.
        givenUp();
        waiterFindsDropped(Task.DROP);
        neverGivenUp();
        waiterFindsDropped(Task.KEEP);
        held();
        noDrop();
        seldom();
        error();
        twiceAtOnce();
        System.exit(0);
    }
}
