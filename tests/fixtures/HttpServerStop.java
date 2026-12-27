import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;

/**
 * {@code stop} returns when the handlers have finished or after the delay, whichever is first:
 * with each kind of executor, for a handler that waits on a latch, sleeps, reads or writes. With
 * {@code strict} it also runs what the JVM does differently: a handler that does not finish on
 * the server with no executor, a second call while the first waits, and a server never started.
 * With {@code race} it calls {@code start} and {@code stop} at once, many times.
 */
public class HttpServerStop {
    static final String[] KINDS = {"latch", "sleep", "read", "write"};

    static HttpServer make(String executor) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        if (executor.equals("own")) {
            server.setExecutor(Executors.newFixedThreadPool(2, task -> {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                return thread;
            }));
        } else if (executor.equals("virtual")) {
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        }
        return server;
    }

    static Socket get(HttpServer server, String head) throws IOException {
        Socket socket = new Socket("127.0.0.1", server.getAddress().getPort());
        socket.getOutputStream().write((head + "\r\n\r\n").getBytes());
        return socket;
    }

    /** Stops on a thread of its own and says when it returned. */
    static String stop(HttpServer server, int delay) throws InterruptedException {
        long start = System.nanoTime();
        Thread thread = new Thread(() -> server.stop(delay));
        thread.setDaemon(true);
        thread.start();
        if (!thread.join(java.time.Duration.ofSeconds(delay + 8))) {
            return "still waiting";
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        return millis < delay * 1000 - 100 ? "early" : millis < delay * 1000 + 4000 ? "at the delay" : "late";
    }

    static void unfinished(String executor, String kind, int delay) throws Exception {
        HttpServer server = make(executor);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch over = new CountDownLatch(1);
        String[] ended = {"returned"};
        server.createContext("/", e -> {
            try {
                if (kind.equals("write")) {
                    e.sendResponseHeaders(200, 0);
                }
                entered.countDown();
                if (kind.equals("latch")) {
                    release.await();
                } else if (kind.equals("sleep")) {
                    Thread.sleep(600_000);
                } else if (kind.equals("read")) {
                    e.getRequestBody().readAllBytes();
                } else {
                    byte[] bytes = new byte[65536];
                    while (true) {
                        e.getResponseBody().write(bytes);
                    }
                }
            } catch (InterruptedException interrupted) {
                ended[0] = "interrupted";
            } catch (IOException failed) {
                ended[0] = "got an IOException";
            } finally {
                over.countDown();
            }
        });
        server.start();
        Socket socket = get(server, "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 9");
        entered.await();
        String when = stop(server, delay);
        String then = "";
        if (kind.equals("read") || kind.equals("write")) {
            then = over.await(8, TimeUnit.SECONDS) ? ", the handler " + ended[0] : ", the handler hangs";
        }
        System.out.println(executor + " " + kind + " stop(" + delay + ") " + when + then);
        release.countDown();
        socket.close();
    }

    /** A handler that finishes, long before the delay is up. */
    static void finishing(String executor) throws Exception {
        HttpServer server = make(executor);
        CountDownLatch entered = new CountDownLatch(1);
        server.createContext("/", e -> {
            entered.countDown();
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                return;
            }
            e.sendResponseHeaders(200, 2);
            e.getResponseBody().write("ok".getBytes());
            e.close();
        });
        server.start();
        Socket socket = get(server, "GET / HTTP/1.1\r\nHost: x\r\nConnection: close");
        entered.await();
        long start = System.nanoTime();
        server.stop(30);
        boolean soon = System.nanoTime() - start < 10_000_000_000L;
        String answer = new String(socket.getInputStream().readAllBytes());
        System.out.println(executor + " stop(30) after the handler " + soon + " " + answer.endsWith("ok"));
        server.stop(30);
        System.out.println(executor + " and again");
        socket.close();
    }

    /** The handler that calls it has not answered, so it waits out the delay. */
    static void fromHandler(String executor, boolean answered) throws Exception {
        HttpServer server = make(executor);
        CountDownLatch over = new CountDownLatch(1);
        server.createContext("/", e -> {
            if (answered) {
                e.sendResponseHeaders(204, -1);
                e.close();
            }
            long start = System.nanoTime();
            server.stop(1);
            boolean waited = System.nanoTime() - start > 900_000_000L;
            System.out.println(executor + " stop(1) from a handler " + (answered ? "that" : "that has not")
                    + " answered waited " + waited);
            over.countDown();
        });
        server.start();
        Socket socket = get(server, "GET / HTTP/1.1\r\nHost: x");
        System.out.println("returned " + over.await(10, TimeUnit.SECONDS));
        socket.close();
    }

    /** A second call does what it says while the first still waits. */
    static void concurrent(String executor) throws Exception {
        HttpServer server = make(executor);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch answered = new CountDownLatch(1);
        server.createContext("/", e -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException ignored) {
                return;
            }
            try {
                e.sendResponseHeaders(200, -1);
            } catch (IOException late) {
                System.out.println("a late answer fails");
            }
            answered.countDown();
        });
        server.start();
        Socket socket = get(server, "GET / HTTP/1.1\r\nHost: x");
        socket.setSoTimeout(8000);
        entered.await();
        Thread first = new Thread(() -> server.stop(4));
        first.start();
        Thread.sleep(200);
        System.out.println(executor + " second stop(0) " + stop(server, 0));
        System.out.println("its connection is closed " + (socket.getInputStream().read() < 0));
        System.out.println("the first still waits " + first.isAlive());
        release.countDown();
        first.join();
        answered.await(10, TimeUnit.SECONDS);
        System.out.println(executor + " third stop(3) " + (stop(server, 3).equals("early")));
        socket.close();
    }

    /** The second request can't start while its thread is in stop, so there is none to wait for. */
    static void queuedBehindCaller() throws Exception {
        HttpServer server = make("default");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch queued = new CountDownLatch(1);
        CountDownLatch over = new CountDownLatch(1);
        server.createContext("/", e -> {
            e.sendResponseHeaders(204, -1);
            entered.countDown();
            try {
                queued.await();
            } catch (InterruptedException ignored) {
                return;
            }
            long start = System.nanoTime();
            server.stop(20);
            System.out.println("stop(20) with a request queued behind it, early "
                    + (System.nanoTime() - start < 10_000_000_000L));
            over.countDown();
        });
        server.start();
        Socket first = get(server, "GET / HTTP/1.1\r\nHost: x");
        entered.await();
        Socket second = get(server, "GET / HTTP/1.1\r\nHost: x");
        Thread.sleep(300);
        queued.countDown();
        over.await(30, TimeUnit.SECONDS);
        first.close();
        second.close();
    }

    /** An interrupted stop returns at once, and leaves the interrupt set. */
    static void interrupted(String executor, boolean before) throws Exception {
        HttpServer server = make(executor);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/", e -> {
            entered.countDown();
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                    // It stays.
                }
            }
        });
        server.start();
        Socket socket = get(server, "GET / HTTP/1.1\r\nHost: x");
        entered.await();
        String[] said = {"still waiting"};
        Thread stopper = new Thread(() -> {
            if (before) {
                Thread.currentThread().interrupt();
            }
            long start = System.nanoTime();
            server.stop(20);
            said[0] = "early " + (System.nanoTime() - start < 10_000_000_000L) + ", interrupted "
                    + Thread.currentThread().isInterrupted();
        });
        stopper.setDaemon(true);
        stopper.start();
        if (!before) {
            Thread.sleep(300);
            stopper.interrupt();
        }
        stopper.join(java.time.Duration.ofSeconds(30));
        System.out.println(executor + " stop(20) interrupted " + (before ? "before" : "while waiting")
                + ": " + said[0]);
        release.countDown();
        socket.close();
    }

    /** start() and stop() at once: start wins or throws, and no thread is left behind. */
    static void startAgainstStop() throws Exception {
        int started = 0;
        int refused = 0;
        String other = "";
        for (int i = 0; i < 200; i++) {
            HttpServer server = make("default");
            Throwable[] failed = new Throwable[2];
            Thread start = new Thread(server::start);
            Thread stop = new Thread(() -> server.stop(0));
            start.setUncaughtExceptionHandler((thread, thrown) -> failed[0] = thrown);
            stop.setUncaughtExceptionHandler((thread, thrown) -> failed[1] = thrown);
            boolean startFirst = i % 2 == 0;
            (startFirst ? start : stop).start();
            (startFirst ? stop : start).start();
            start.join();
            stop.join();
            if (failed[0] == null) {
                started++;
            } else if (failed[0] instanceof IllegalStateException) {
                refused++;
            } else {
                other += " start " + failed[0];
            }
            if (failed[1] != null) {
                other += " stop " + failed[1];
            }
        }
        System.out.println("start against stop: " + (started + refused) + " of 200" + other);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("race")) {
            // Returns instead of exiting: a thread start() left behind would keep the program alive.
            startAgainstStop();
            return;
        }
        boolean strict = args.length > 0;
        for (String executor : new String[] {"default", "own", "virtual"}) {
            boolean jvmAgrees = !executor.equals("default");
            for (String kind : KINDS) {
                // The JVM's sleeping handler on an executor behaves as ours, its reading one not.
                if (strict || jvmAgrees && (kind.equals("latch") || kind.equals("sleep"))) {
                    unfinished(executor, kind, 0);
                    unfinished(executor, kind, 1);
                }
            }
            finishing(executor);
            fromHandler(executor, false);
            // With no executor the JVM waits out the delay for the caller's own answered exchange.
            if (strict || jvmAgrees) {
                fromHandler(executor, true);
            }
            if (strict) {
                concurrent(executor);
            }
        }
        if (strict) {
            queuedBehindCaller();
            for (String executor : new String[] {"default", "own", "virtual"}) {
                interrupted(executor, false);
                interrupted(executor, true);
            }
            HttpServer never = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            System.out.println("never started stop(5) " + stop(never, 5));
            System.out.println("never started again " + stop(never, 5));
            System.out.println("unbound stop(5) " + stop(HttpServer.create(), 5));
        }
        System.exit(0);
    }
}
