import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/**
 * What {@code sun.net.httpserver.maxReqTime} and {@code maxRspTime}, in seconds, cover. The
 * request: its head and body, until the handler has read them. The response: from the request
 * being read, or the handler answering, until it is finished.
 *
 * <p>The JVM reads the properties once, so each run sets one value: {@code request},
 * {@code response}, or {@code both VALUE}, a value that sets no limit. The cases of a run go at the
 * same time. What the client got goes to standard output, which is compared with the JVM's, and what
 * the handler's steps did to standard error. {@code unread} is the case the JVM does not share.
 */
public class HttpServerTimes {
    /** Well past a limit of one second, which the JVM applies after one to two. */
    static final int PAST = 4000;

    /** What the client does: its head, and a rest it sends after a wait. */
    record Client(String head, int after, String rest) {}

    static final Client GET = new Client("GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n", 0, "");

    static Client post(String sent, int after, String rest) {
        return new Client("POST / HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Length: 2\r\n\r\n"
                + sent, after, rest);
    }

    static void sleep(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    interface Step {
        void run() throws IOException;
    }

    /** Notes whether a step of a handler worked. */
    static void step(StringBuffer said, String name, Step step) {
        try {
            step.run();
            said.append(' ').append(name);
        } catch (IOException failed) {
            said.append(' ').append(name).append(" failed");
        }
    }

    interface Script {
        HttpHandler handler(StringBuffer said);
    }

    static final class Case {
        final String label;
        final boolean virtual;
        final Client client;
        final Script script;
        final StringBuffer said = new StringBuffer();
        String got;
        Thread thread;

        Case(String label, boolean virtual, Client client, Script script) {
            this.label = label;
            this.virtual = virtual;
            this.client = client;
            this.script = script;
        }

        void run() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                ExecutorService executor = virtual ? Executors.newVirtualThreadPerTaskExecutor() : null;
                server.setExecutor(executor);
                CountDownLatch entered = new CountDownLatch(1);
                CountDownLatch over = new CountDownLatch(1);
                HttpHandler handler = script.handler(said);
                server.createContext("/", e -> {
                    entered.countDown();
                    try {
                        handler.handle(e);
                    } finally {
                        over.countDown();
                    }
                });
                server.start();
                try (Socket socket = new Socket("127.0.0.1", server.getAddress().getPort())) {
                    got = talk(socket);
                }
                if (entered.getCount() == 0) {
                    over.await(20, TimeUnit.SECONDS);
                }
                server.stop(0);
            } catch (IOException | InterruptedException failed) {
                got = failed.toString();
            }
        }

        String talk(Socket socket) throws IOException, InterruptedException {
            socket.setSoTimeout(20_000);
            long start = System.nanoTime();
            socket.getOutputStream().write(client.head().getBytes());
            Thread sender = new Thread(() -> {
                if (client.after() > 0) {
                    sleep(client.after());
                    try {
                        socket.getOutputStream().write(client.rest().getBytes());
                    } catch (IOException closed) {
                        // The server has given the request up.
                    }
                }
            });
            sender.start();
            String answer;
            try {
                String text = new String(socket.getInputStream().readAllBytes());
                answer = text.isEmpty() ? "nothing"
                        : text.substring(9, 12) + (text.endsWith("ok") ? " ok" : "");
            } catch (java.net.SocketTimeoutException waiting) {
                answer = "no end";
            } catch (IOException reset) {
                answer = "nothing";
            }
            // A connection given up ends before what was slow does.
            if (answer.equals("nothing") && (System.nanoTime() - start) / 1_000_000 < PAST) {
                answer += " early";
            }
            sender.join();
            return answer;
        }
    }

    static Script steps(int beforeRead, int beforeHead, int beforeBody) {
        return said -> e -> {
            sleep(beforeRead);
            step(said, "read", () -> e.getRequestBody().readAllBytes());
            sleep(beforeHead);
            step(said, "head", () -> e.sendResponseHeaders(200, 2));
            sleep(beforeBody);
            step(said, "write", () -> e.getResponseBody().write("ok".getBytes()));
            step(said, "close", () -> e.getResponseBody().close());
        };
    }

    static List<Case> requests() {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("unfinished head", true,
                new Client("GET / HT", PAST, "TP/1.1\r\nHost: x\r\n\r\n"), steps(0, 0, 0)));
        cases.add(new Case("late body", true, post("a", PAST, "b"), steps(0, 0, 0)));
        cases.add(new Case("body read late", true, post("ab", 0, ""), steps(PAST, 0, 0)));
        cases.add(new Case("body read late, no executor", false, post("ab", 0, ""),
                steps(PAST, 0, 0)));
        cases.add(new Case("body never read", true, post("a", 0, ""), said -> e -> {
            sleep(PAST);
            step(said, "head", () -> e.sendResponseHeaders(200, -1));
        }));
        cases.add(new Case("body never sent, answered unread", true, post("a", 0, ""),
                said -> e -> step(said, "head", () -> e.sendResponseHeaders(200, -1))));
        cases.add(new Case("late trailer", true, new Client("POST / HTTP/1.1\r\nHost: x\r\n"
                + "Connection: close\r\nTransfer-Encoding: chunked\r\n\r\n1\r\na\r\n0\r\n", PAST,
                "\r\n"), steps(0, 0, 0)));
        cases.add(new Case("slow after reading", true, post("ab", 0, ""), steps(0, PAST, 0)));
        cases.add(new Case("slow with no body", true, GET, steps(PAST, 0, 0)));
        return cases;
    }

    static List<Case> responses() {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("slow before the head", true, GET, steps(0, PAST, 0)));
        cases.add(new Case("slow before the head, no executor", false, GET, steps(0, PAST, 0)));
        cases.add(new Case("slow before the body", true, GET, steps(0, 0, PAST)));
        cases.add(new Case("slow before reading a bodyless request", true, GET, steps(PAST, 0, 0)));
        cases.add(new Case("slow after reading", true, post("ab", 0, ""), steps(0, PAST, 0)));
        cases.add(new Case("late body is not the response", true, post("a", PAST, "b"),
                steps(0, 0, 0)));
        cases.add(new Case("slow before reading", true, post("ab", 0, ""), steps(PAST, 0, 0)));
        return cases;
    }

    /** The JVM leaves this connection open. */
    static List<Case> unreadResponses() {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("answered unread, then slow", true, post("ab", 0, ""), said -> e -> {
            step(said, "head", () -> e.sendResponseHeaders(200, 0));
            sleep(PAST);
            step(said, "write", () -> e.getResponseBody().write("ok".getBytes()));
            step(said, "flush", () -> e.getResponseBody().flush());
        }));
        return cases;
    }

    /** Each thing that is slow, under a value that limits nothing. */
    static List<Case> unlimited() {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("late body", true, post("a", PAST, "b"), steps(0, 0, 0)));
        cases.add(new Case("body read late", true, post("ab", 0, ""), steps(PAST, 0, 0)));
        cases.add(new Case("slow before the head", true, GET, steps(0, PAST, 0)));
        cases.add(new Case("slow before the body", true, GET, steps(0, 0, PAST)));
        return cases;
    }

    public static void main(String[] args) throws Exception {
        List<Case> cases;
        if (args[0].equals("request")) {
            System.setProperty("sun.net.httpserver.maxReqTime", "1");
            cases = requests();
        } else if (args[0].equals("response")) {
            System.setProperty("sun.net.httpserver.maxRspTime", "1");
            cases = responses();
        } else if (args[0].equals("unread")) {
            System.setProperty("sun.net.httpserver.maxRspTime", "1");
            cases = unreadResponses();
        } else {
            System.setProperty("sun.net.httpserver.maxReqTime", args[1]);
            System.setProperty("sun.net.httpserver.maxRspTime", args[1]);
            cases = unlimited();
        }
        for (Case one : cases) {
            one.thread = new Thread(one::run);
            one.thread.start();
        }
        for (Case one : cases) {
            one.thread.join();
            System.out.println(one.label + ": " + one.got);
            System.err.println(one.label + ":" + one.said);
        }
        System.exit(0);
    }
}
