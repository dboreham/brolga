import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicIntegerArray;

import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * Two threads on one exchange, for each pair of the things that write to the client or read from
 * it. The client takes nothing for a while, so the first thread stops inside its call and the
 * second one runs beside it. Then the program changes a context while requests read it.
 */
public class HttpServerThreads {
    /** More than the socket buffers of both ends hold. */
    static final int BIG = 16 * 1024 * 1024;
    static final String HUGE = "h".repeat(BIG);
    static HttpServer server;

    static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    interface Step {
        void run() throws IOException;
    }

    static String step(Step step) {
        try {
            step.run();
            return "done";
        } catch (IOException failed) {
            return "failed";
        }
    }

    interface Call {
        void run(HttpExchange exchange) throws IOException;
    }

    /**
     * One exchange with two threads. The second starts when the first is under way, and both
     * results are printed with what the client read.
     */
    static void pair(String label, Call before, Call first, Call second) throws Exception {
        String[] said = new String[2];
        CountDownLatch over = new CountDownLatch(2);
        CountDownLatch under = new CountDownLatch(1);
        HttpContext context = server.createContext("/pair", e -> {
            before.run(e);
            Thread one = new Thread(() -> {
                under.countDown();
                said[0] = step(() -> first.run(e));
                over.countDown();
            });
            Thread two = new Thread(() -> {
                try {
                    under.await();
                } catch (InterruptedException interrupted) {
                    return;
                }
                pause(150);
                said[1] = step(() -> second.run(e));
                over.countDown();
            });
            one.start();
            two.start();
            // Ends a response that neither thread was to end.
            new Thread(() -> {
                try {
                    over.await();
                } catch (InterruptedException interrupted) {
                    return;
                }
                e.close();
            }).start();
        });
        String got;
        try (Socket socket = open("GET /pair HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")) {
            pause(400);
            got = describe(socket.getInputStream());
        }
        over.await(20, TimeUnit.SECONDS);
        server.removeContext(context);
        System.out.println(label + ": " + said[0] + ", " + said[1] + "; " + got);
    }

    static Socket open(String request) throws IOException {
        Socket socket = new Socket("127.0.0.1", server.getAddress().getPort());
        socket.setSoTimeout(20_000);
        socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
        return socket;
    }

    /** The status, and the body's bytes by letter, once its framing has been followed. */
    static String describe(InputStream in) throws IOException {
        byte[] all = in.readAllBytes();
        String text = new String(all, StandardCharsets.ISO_8859_1);
        int end = text.indexOf("\r\n\r\n");
        if (end < 0) {
            return "no head";
        }
        String head = text.substring(0, end);
        int at = end + 4;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (head.contains("Transfer-encoding: chunked")) {
            while (true) {
                int line = text.indexOf("\r\n", at);
                if (line < 0) {
                    return "chunks cut";
                }
                int size;
                try {
                    size = Integer.parseInt(text.substring(at, line), 16);
                } catch (NumberFormatException broken) {
                    return "chunks broken";
                }
                at = line + 2;
                if (at + size + 2 > all.length || !text.startsWith("\r\n", at + size)) {
                    return "chunks broken";
                }
                body.write(all, at, size);
                at += size + 2;
                if (size == 0) {
                    break;
                }
            }
            if (at != all.length) {
                return "bytes after the body";
            }
        } else {
            body.write(all, at, all.length - at);
        }
        int a = 0;
        int b = 0;
        int other = 0;
        for (byte one : body.toByteArray()) {
            if (one == 'a') {
                a++;
            } else if (one == 'b') {
                b++;
            } else {
                other++;
            }
        }
        return head.substring(9, 12) + " a=" + a + " b=" + b + " other=" + other;
    }

    static byte[] letters(char letter, int count) {
        byte[] bytes = new byte[count];
        java.util.Arrays.fill(bytes, (byte) letter);
        return bytes;
    }

    static Call send(int code, long length) {
        return e -> e.sendResponseHeaders(code, length);
    }

    static Call write(char letter, int count) {
        return e -> e.getResponseBody().write(letters(letter, count));
    }

    static void writers() throws Exception {
        Call huge = e -> e.getResponseHeaders().set("X-huge", HUGE);
        Call nothing = e -> {};
        Call closeStream = e -> e.getResponseBody().close();
        Call closeExchange = HttpExchange::close;
        Call flush = e -> e.getResponseBody().flush();
        pair("send, send", huge, send(200, -1), send(201, -1));
        pair("send, write", huge, send(200, 3), write('a', 3));
        pair("send, close of the stream", huge, send(200, 0), closeStream);
        pair("send, close of the exchange", huge, send(200, 0), closeExchange);
        pair("send, flush", huge, send(200, 0), flush);
        pair("write, send", send(200, 0), write('a', BIG), send(201, -1));
        for (long length : new long[] {0, 2L * BIG}) {
            Call begun = e -> e.sendResponseHeaders(200, length);
            Call both = e -> {
                write('b', BIG).run(e);
                if (length == 0) {
                    e.getResponseBody().close();
                }
            };
            pair("length " + length + ": write, write", begun, write('a', BIG), both);
        }
        for (long length : new long[] {0, BIG}) {
            Call begun = e -> e.sendResponseHeaders(200, length);
            pair("length " + length + ": write, close of the stream", begun, write('a', BIG), closeStream);
            pair("length " + length + ": write, close of the exchange", begun, write('a', BIG),
                    closeExchange);
            pair("length " + length + ": write, flush", begun, e -> {
                write('a', BIG).run(e);
                e.getResponseBody().close();
            }, flush);
        }
        pair("close, close", send(200, 0), e -> {
            write('a', 100).run(e);
            e.getResponseBody().close();
        }, closeExchange);
        pair("nothing sent: close, send", nothing, closeExchange, send(200, -1));
    }

    /** Reads until the end or a failure, and counts the bytes. */
    static void drain(HttpExchange e, AtomicIntegerArray counted) {
        byte[] buffer = new byte[1000];
        try {
            for (int n; (n = e.getRequestBody().read(buffer)) >= 0;) {
                for (int i = 0; i < n; i++) {
                    counted.incrementAndGet(buffer[i] == 'a' ? 0 : 1);
                }
            }
        } catch (IOException closed) {
            // The exchange is over.
        }
    }

    static void readers() throws Exception {
        CountDownLatch over = new CountDownLatch(2);
        AtomicIntegerArray counted = new AtomicIntegerArray(2);
        HttpContext two = server.createContext("/two", e -> {
            for (int i = 0; i < 2; i++) {
                new Thread(() -> {
                    drain(e, counted);
                    over.countDown();
                }).start();
            }
            try {
                over.await();
            } catch (InterruptedException interrupted) {
                return;
            }
            e.sendResponseHeaders(200, -1);
        });
        try (Socket socket = open("POST /two HTTP/1.1\r\nHost: x\r\nConnection: close\r\n"
                + "Content-Length: 40000\r\n\r\n")) {
            for (int i = 0; i < 40; i++) {
                socket.getOutputStream().write(letters('a', 1000));
                pause(5);
            }
            // The handler answers once both readers are done.
            String got = describe(socket.getInputStream());
            System.out.println("read, read: a=" + counted.get(0) + " other=" + counted.get(1) + "; "
                    + got);
        }
        server.removeContext(two);

        // A thread still reads while the response goes, and the connection ends or goes on.
        for (String connection : new String[] {"close", "keep-alive"}) {
            CountDownLatch done = new CountDownLatch(1);
            AtomicIntegerArray read = new AtomicIntegerArray(2);
            HttpContext late = server.createContext("/late", e -> {
                new Thread(() -> {
                    drain(e, read);
                    done.countDown();
                }).start();
                pause(150);
                e.sendResponseHeaders(200, -1);
                e.close();
            });
            try (Socket socket = open("POST /late HTTP/1.1\r\nHost: x\r\nConnection: " + connection
                    + "\r\nContent-Length: 4\r\n\r\naa")) {
                pause(400);
                socket.getOutputStream().write(("aaGET /none HTTP/1.1\r\nHost: x\r\n\r\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
                String text = new String(socket.getInputStream().readAllBytes(),
                        StandardCharsets.ISO_8859_1);
                done.await(20, TimeUnit.SECONDS);
                System.out.println("read, answer with " + connection + ": only the body's bytes "
                        + (read.get(1) == 0 && read.get(0) <= 4) + "; 200 " + text.startsWith("HTTP/1.1 200")
                        + ", then 404 " + text.contains("HTTP/1.1 404"));
            }
            server.removeContext(late);
        }

        // One thread meets a malformed chunk, which answers 400, while another answers.
        String[] said = new String[1];
        CountDownLatch answered = new CountDownLatch(1);
        HttpContext bad = server.createContext("/bad", e -> {
            CountDownLatch met = new CountDownLatch(1);
            new Thread(() -> {
                drain(e, new AtomicIntegerArray(2));
                met.countDown();
            }).start();
            try {
                met.await();
            } catch (InterruptedException interrupted) {
                return;
            }
            said[0] = step(() -> e.sendResponseHeaders(200, -1));
            answered.countDown();
        });
        try (Socket socket = open("POST /bad HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n"
                + "\r\n3;\r\nabc\r\n0\r\n\r\n")) {
            String text = new String(socket.getInputStream().readAllBytes(),
                    StandardCharsets.ISO_8859_1);
            answered.await(20, TimeUnit.SECONDS);
            System.out.println("refusal, send: " + said[0] + "; " + text.substring(9, 12) + " answers "
                    + (text.split("HTTP/1.1 ", -1).length - 1));
        }
        server.removeContext(bad);
    }

    /**
     * The client goes away, and a flush fails at some point. That ends the exchange, so a write
     * after it fails too and does not follow half a response.
     */
    static void failedFlush() throws Exception {
        for (long length : new long[] {0, BIG}) {
            String[] said = {"no flush failed"};
            CountDownLatch over = new CountDownLatch(1);
            HttpContext context = server.createContext("/flush", e -> {
                e.sendResponseHeaders(200, length);
                for (int i = 0; i < 500; i++) {
                    try {
                        e.getResponseBody().write(letters('a', 100));
                        e.getResponseBody().flush();
                    } catch (IOException failed) {
                        said[0] = "write after a failed flush "
                                + step(() -> e.getResponseBody().write('a'));
                        break;
                    }
                    pause(10);
                }
                over.countDown();
            });
            try (Socket socket = open("GET /flush HTTP/1.1\r\nHost: x\r\n\r\n")) {
                socket.getInputStream().read();
            }
            over.await(20, TimeUnit.SECONDS);
            server.removeContext(context);
            System.out.println("length " + length + ": " + said[0]);
        }
    }

    static Filter passing() {
        return Filter.beforeHandler("passes", e -> {});
    }

    /** Requests run while the handler, the authenticator and the filters are set. */
    static void context() throws Exception {
        HttpHandler ok = e -> e.sendResponseHeaders(200, -1);
        HttpContext context = server.createContext("/changing");
        int[] refused = new int[1];
        Thread[] setters = new Thread[4];
        for (int i = 0; i < setters.length; i++) {
            setters[i] = new Thread(() -> {
                try {
                    context.setHandler(e -> e.sendResponseHeaders(200, -1));
                } catch (IllegalArgumentException already) {
                    synchronized (refused) {
                        refused[0]++;
                    }
                }
            });
        }
        for (Thread setter : setters) {
            setter.start();
        }
        for (Thread setter : setters) {
            setter.join();
        }
        System.out.println("setHandler by four: " + refused[0] + " refused");
        AtomicBoolean going = new AtomicBoolean(true);
        Thread changer = new Thread(() -> {
            Authenticator yes = new Authenticator() {
                @Override
                public Result authenticate(HttpExchange exchange) {
                    return new Success(new com.sun.net.httpserver.HttpPrincipal("u", "r"));
                }
            };
            while (going.get()) {
                for (int i = 0; i < 20; i++) {
                    context.getFilters().add(passing());
                }
                context.setAuthenticator(yes);
                pause(1);
                context.getFilters().clear();
                context.setAuthenticator(null);
            }
        });
        changer.start();
        int good = 0;
        for (int i = 0; i < 300; i++) {
            try (Socket socket = open("GET /changing HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")) {
                if (new String(socket.getInputStream().readAllBytes()).startsWith("HTTP/1.1 200")) {
                    good++;
                }
            }
        }
        going.set(false);
        changer.join();
        System.out.println("requests beside changes: " + good + " of 300");
    }

    public static void main(String[] args) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        writers();
        readers();
        failedFlush();
        context();
        server.stop(0);
    }
}
