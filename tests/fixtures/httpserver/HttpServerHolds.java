import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import brolga.internal.TestHooks;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Each way an exchange ends, with its connection leaving before and after it where both can
 * happen: the server holds memory and a place while the exchange is under way, and nothing once it
 * is over. It does not run on the JVM.
 */
public class HttpServerHolds {
    static final String NOTHING = "connections=0 running=0 apart=0 borrowed=0 tasks=0 givenUp=0";
    /** Long enough for a connection to wake and leave, also with a collection at every step. */
    static final long PAUSE = 500;
    static final String LARGE = "a".repeat(100_000);
    /** A head past what a connection holds of its own. */
    static final String GET = "GET / HTTP/1.1\r\nHost: x\r\nX: " + LARGE + "\r\n\r\n";
    /** A trailer past it too, which the handler reads. */
    static final String POST = "POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
            + "1\r\nb\r\n0\r\nT: " + LARGE + "\r\n\r\n";

    /** What a handler does before it may be held back, and after. */
    interface Step {
        void run(HttpExchange exchange, Socket client) throws Exception;
    }

    static final class Case implements AutoCloseable {
        final String name;
        final HttpServer server;
        final LinkedBlockingQueue<Runnable> retained = new LinkedBlockingQueue<>();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch returned = new CountDownLatch(1);
        ExecutorService pool;
        Socket client;
        /** The first thing that went wrong, or null. */
        volatile String wrong;

        Case(String name, String executor, String... properties) throws IOException {
            this.name = name;
            for (int i = 0; i < properties.length; i += 2) {
                System.setProperty(properties[i], properties[i + 1]);
            }
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
            for (int i = 0; i < properties.length; i += 2) {
                System.clearProperty(properties[i]);
            }
            server.setExecutor(executor(executor));
        }

        private Executor executor(String kind) {
            switch (kind) {
                case "pool" -> pool = Executors.newSingleThreadExecutor();
                case "virtual" -> pool = Executors.newVirtualThreadPerTaskExecutor();
                case "retaining" -> {
                    return retained::add;
                }
                case "dropping" -> {
                    return task -> {};
                }
                case "refusing" -> {
                    return task -> {
                        throw new RejectedExecutionException();
                    };
                }
                case "running then refusing" -> {
                    return task -> {
                        new Thread(task).start();
                        await(entered);
                        throw new RejectedExecutionException();
                    };
                }
                default -> {
                    return null;
                }
            }
            return pool;
        }

        /** A handler that does {@code first}, waits to be released if held, then {@code last}. */
        Case handler(boolean held, Step first, Step last) {
            server.createContext("/", exchange -> {
                try {
                    first.run(exchange, client);
                    entered.countDown();
                    if (held) {
                        await(release);
                    }
                    last.run(exchange, client);
                } catch (IOException | RuntimeException thrown) {
                    entered.countDown();
                    throw thrown;
                } catch (Exception thrown) {
                    throw new IllegalStateException(thrown);
                } finally {
                    returned.countDown();
                }
            });
            return this;
        }

        Case send(String request) throws IOException {
            server.start();
            client = new Socket("127.0.0.1", server.getAddress().getPort());
            client.setSoTimeout(60_000);
            client.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            return this;
        }

        /** Waits for the server to say what {@code wanted} accepts, collecting as it goes. */
        void expect(String what, Predicate<String> wanted) throws InterruptedException {
            String holds = "";
            for (int i = 0; i < 1000; i++) {
                holds = TestHooks.httpServerHolds(server);
                if (wanted.test(holds)) {
                    return;
                }
                System.gc();
                Thread.sleep(20);
            }
            if (wrong == null) {
                wrong = "not " + what + ": " + holds;
            }
        }

        void expectMemory() throws InterruptedException {
            expect("holding memory", holds -> !holds.contains(" borrowed=0 "));
        }

        /** The connection has left, and the exchange it left still has a place and memory. */
        void expectApart() throws InterruptedException {
            expect("apart", holds -> holds.contains(" running=1 apart=1 ")
                    && !holds.contains(" borrowed=0 "));
        }

        /** Waits for the connection to close unanswered. A dropped task needs a collection. */
        void awaitClosed() throws IOException {
            client.setSoTimeout(100);
            InputStream in = client.getInputStream();
            for (int i = 0; i < 600; i++) {
                System.gc();
                // Looking at what it holds also forgets the tasks a collection found.
                TestHooks.httpServerHolds(server);
                try {
                    if (in.read() >= 0) {
                        wrong = "answered";
                    }
                    return;
                } catch (SocketTimeoutException open) {
                    // Not yet.
                } catch (IOException reset) {
                    return; // Closed with bytes unread.
                }
            }
            wrong = "not closed";
        }

        /** Stops the server, which closes kept connections, and says whether it holds nothing. */
        void report() throws InterruptedException {
            server.stop(0);
            expect("empty", NOTHING::equals);
            System.out.println(name + ": " + (wrong == null ? "nothing held" : wrong));
        }

        @Override
        public void close() throws IOException {
            release.countDown();
            server.stop(0);
            if (pool != null) {
                pool.shutdown();
            }
            if (client != null) {
                client.close();
            }
        }
    }

    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("never counted down");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static final Step NOTHING_MORE = (exchange, client) -> {};
    static final Step READ = (exchange, client) -> exchange.getRequestBody().readAllBytes();
    static final Step ANSWER = (exchange, client) -> exchange.sendResponseHeaders(204, -1);
    static final Step READ_AND_ANSWER = (exchange, client) -> {
        READ.run(exchange, client);
        ANSWER.run(exchange, client);
    };
    static final Step THROW = (exchange, client) -> {
        throw new IOException("thrown on purpose");
    };
    /** The client goes away, and the handler writes until that fails. */
    static final Step LOSE_WRITING = (exchange, client) -> {
        exchange.sendResponseHeaders(200, 0);
        client.close();
        byte[] bytes = new byte[65536];
        try {
            while (true) {
                exchange.getResponseBody().write(bytes);
            }
        } catch (IOException expected) {
            // The exchange is given up.
        }
    };
    /** The client ends its side inside the body, and the handler's read fails. */
    static final Step LOSE_READING = (exchange, client) -> {
        client.shutdownOutput();
        try {
            exchange.getRequestBody().readAllBytes();
        } catch (IOException expected) {
            exchange.close();
        }
    };

    /** The handler ends the exchange, and returns before or after its connection has left. */
    static void byHandler(String way, String executor, boolean connectionFirst, String request,
            Step first, Step last) throws Exception {
        String order = connectionFirst ? "connection first" : "exchange first";
        try (Case one = new Case(way + ", " + executor + ", " + order, executor)) {
            one.handler(connectionFirst, first, last).send(request);
            await(one.entered);
            if (connectionFirst) {
                one.expectApart();
                one.release.countDown();
            }
            await(one.returned);
            one.report();
        }
    }

    static void answeredLater(String executor) throws Exception {
        HttpExchange[] kept = new HttpExchange[1];
        try (Case one = new Case("answered after the handler returned, " + executor, executor)) {
            one.handler(false, (exchange, client) -> kept[0] = exchange, NOTHING_MORE).send(GET);
            await(one.returned);
            one.expectMemory();
            kept[0].sendResponseHeaders(204, -1);
            one.report();
        }
    }

    /** The response's time passes while the handler is held. */
    static void expiredRunning(String executor) throws Exception {
        try (Case one = new Case("expired under its handler, " + executor, executor,
                "sun.net.httpserver.maxRspTime", "1")) {
            one.handler(true, READ, NOTHING_MORE).send(POST);
            await(one.entered);
            one.expectApart();
            one.release.countDown();
            one.report();
        }
    }

    /** The response's time passes while the task waits. The server's lock orders the two. */
    static void expiredWaiting() throws Exception {
        try (Case one = new Case("expired while the task waits", "retaining",
                "sun.net.httpserver.maxRspTime", "1")) {
            one.handler(false, NOTHING_MORE, NOTHING_MORE).send(GET);
            Runnable task = one.retained.poll(60, TimeUnit.SECONDS);
            one.expectMemory();
            one.expect("given up", "connections=0 running=0 apart=0 borrowed=0 tasks=0 givenUp=1"
                    ::equals);
            task.run();
            one.report();
        }
    }

    /** The executor lets the task go, or refuses it: the connection's side ends the exchange. */
    static void byExecutor(String executor, boolean held) throws Exception {
        try (Case one = new Case("executor " + executor, executor)) {
            one.handler(held, NOTHING_MORE, NOTHING_MORE).send(GET);
            one.awaitClosed();
            if (held) {
                one.expectApart();
                one.release.countDown();
                await(one.returned);
            }
            one.report();
        }
    }

    /** {@code stop} while the task waits, behind a busy thread or in the program's queue. */
    static void stopWaiting(String executor, int delay, long pause) throws Exception {
        String order = pause > 0 ? "connection first" : "exchange first";
        try (Case one = new Case("stop(" + delay + ") with a waiting task, " + executor + ", "
                + order, executor)) {
            Socket blocker = null;
            one.handler(!executor.equals("retaining"), NOTHING_MORE, NOTHING_MORE);
            Runnable task = null;
            if (executor.equals("retaining")) {
                one.send(GET);
                task = one.retained.poll(60, TimeUnit.SECONDS);
            } else {
                one.send("GET / HTTP/1.1\r\nHost: x\r\n\r\n");
                await(one.entered);
                blocker = one.client;
                one.client = new Socket("127.0.0.1", one.server.getAddress().getPort());
                one.client.getOutputStream().write(GET.getBytes(StandardCharsets.ISO_8859_1));
            }
            // Handed to the executor, not only read.
            int underWay = task != null ? 1 : 2;
            one.expect("under way", holds -> holds.contains(" running=" + underWay + " "));
            one.expectMemory();
            TestHooks.pauseHttpEnds(pause);
            one.server.stop(delay);
            TestHooks.pauseHttpEnds(0);
            one.release.countDown();
            if (task != null) {
                // The program's executor still has the task, which keeps a place and no more.
                one.expect("only the task's place",
                        "connections=0 running=0 apart=0 borrowed=0 tasks=0 givenUp=1"::equals);
                task.run();
            }
            one.report();
            if (blocker != null) {
                blocker.close();
            }
        }
    }

    /** {@code stop} while the handler runs, which returns after it. */
    static void stopRunning(String executor, int delay, long pause) throws Exception {
        String order = pause > 0 ? "connection first" : "exchange first";
        try (Case one = new Case("stop(" + delay + ") under a handler, " + executor + ", " + order,
                executor)) {
            one.handler(true, READ, NOTHING_MORE).send(POST);
            await(one.entered);
            one.expectMemory();
            TestHooks.pauseHttpEnds(pause);
            one.server.stop(delay);
            TestHooks.pauseHttpEnds(0);
            one.expectApart();
            one.release.countDown();
            one.report();
        }
    }

    /** The handler answers while {@code stop} waits for it. */
    static void stopAnswered(String executor) throws Exception {
        try (Case one = new Case("stop(30) and an answer within it, " + executor, executor)) {
            one.handler(false, (exchange, client) -> {
                exchange.getRequestBody().readAllBytes();
            }, (exchange, client) -> {
                Thread.sleep(200);
                exchange.sendResponseHeaders(204, -1);
            }).send(POST);
            await(one.entered);
            one.server.stop(30);
            one.report();
        }
    }

    /** A program that ends with a handler running and a request waiting just ends. */
    static void programEnds() throws Exception {
        Case one = new Case("program ends", "no executor");
        one.handler(true, NOTHING_MORE, NOTHING_MORE).send(GET);
        await(one.entered);
        Socket second = new Socket("127.0.0.1", one.server.getAddress().getPort());
        second.getOutputStream().write(GET.getBytes(StandardCharsets.ISO_8859_1));
        System.out.println("ends with a handler running and a request waiting");
        System.exit(0);
    }

    public static void main(String[] args) throws Exception {
        for (String executor : new String[] {"no executor", "pool", "virtual"}) {
            for (boolean connectionFirst : new boolean[] {false, true}) {
                byHandler("answered", executor, connectionFirst, POST, READ_AND_ANSWER,
                        NOTHING_MORE);
                byHandler("answered and closing", executor, connectionFirst,
                        "GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\nX: " + LARGE
                                + "\r\n\r\n",
                        ANSWER, NOTHING_MORE);
                byHandler("handler closed unanswered, then threw", executor, connectionFirst, POST,
                        (exchange, client) -> {
                            exchange.getRequestBody().readAllBytes();
                            exchange.close();
                        }, THROW);
                byHandler("connection lost writing", executor, connectionFirst, GET, LOSE_WRITING,
                        NOTHING_MORE);
                byHandler("connection lost reading", executor, connectionFirst,
                        "POST / HTTP/1.1\r\nHost: x\r\nContent-Length: 9\r\nX: " + LARGE
                                + "\r\n\r\n",
                        LOSE_READING, NOTHING_MORE);
            }
            // The server refuses a body that is not well formed, as the handler reads it.
            for (boolean connectionFirst : new boolean[] {false, true}) {
                byHandler("body refused", executor, connectionFirst,
                        "POST / HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\nX: " + LARGE
                                + "\r\n\r\n1\n",
                        (exchange, client) -> {
                            try {
                                exchange.getRequestBody().readAllBytes();
                                throw new IllegalStateException("accepted");
                            } catch (IOException expected) {
                                // Answered 400 in the handler's place.
                            }
                        }, NOTHING_MORE);
            }
            byHandler("handler threw", executor, false, POST, READ, THROW);
            answeredLater(executor);
            expiredRunning(executor);
            stopAnswered(executor);
            for (int delay = 0; delay <= 1; delay++) {
                for (long pause : new long[] {0, PAUSE}) {
                    stopRunning(executor, delay, pause);
                }
            }
        }
        expiredWaiting();
        byExecutor("dropping", false);
        byExecutor("refusing", false);
        byExecutor("running then refusing", true);
        for (String executor : new String[] {"no executor", "pool", "retaining"}) {
            for (int delay = 0; delay <= 1; delay++) {
                for (long pause : new long[] {0, PAUSE}) {
                    stopWaiting(executor, delay, pause);
                }
            }
        }
        programEnds();
    }
}
