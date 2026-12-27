import java.util.function.BooleanSupplier;
import java.util.concurrent.ExecutionException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Time limits, interrupt, the close family, the client's settings and the proxy properties. */
public class HttpClientLifecycle {
    static int port;
    /**
     * The current section's log. A connection writes to the one of its last request, so that a
     * closing that comes late is not counted in a later section.
     */
    static volatile List<String> SEEN = new CopyOnWriteArrayList<>();
    static final Object LOGGED = new Object();

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** {@code /silent} answers nothing, {@code /head} no body, {@code /slow} after 3 s. */
    static void serve(Socket socket) {
        List<String> mine = SEEN;
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        note(mine, "end");
                        return;
                    }
                    head.append((char) c);
                }
                String target = head.toString().split(" ")[1];
                mine = SEEN;
                note(mine, target.replace(":" + port, ":PORT"));
                if (target.endsWith("/silent") || target.endsWith("/head")) {
                    if (target.endsWith("/head")) {
                        write(out, "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nab");
                    }
                    while (in.read() >= 0) {
                        note(mine, "more");
                    }
                    note(mine, "end");
                    return;
                }
                if (target.endsWith("/slow")) {
                    Thread.sleep(3000);
                }
                write(out, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
            }
        } catch (IOException | InterruptedException ended) {
            note(mine, "end");
        }
    }

    static URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    static HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).build();
    }

    static HttpRequest get(String path, int millis) {
        return HttpRequest.newBuilder(uri(path)).timeout(Duration.ofMillis(millis)).build();
    }

    static HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    static String chain(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        for (Throwable at = thrown; at != null; at = at.getCause()) {
            text.append(at.getClass().getSimpleName()).append('(')
                    .append(String.valueOf(at.getMessage()).replace("" + port, "PORT"))
                    .append(") ");
        }
        return text.toString();
    }

    static String send(HttpClient client, HttpRequest request) {
        try {
            return "= " + client.send(request, BodyHandlers.ofString()).body();
        } catch (IOException | InterruptedException failed) {
            return "! " + chain(failed)
                    + (Thread.currentThread().isInterrupted() ? " interrupted" : "");
        }
    }

    /** Logs into one section's list and wakes whoever waits for it. */
    static void note(List<String> in, String what) {
        in.add(what);
        synchronized (LOGGED) {
            LOGGED.notifyAll();
        }
    }

    /** Waits, for half a minute at most, until the log has what {@code done} looks for. */
    static void await(BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 30_000_000_000L;
        synchronized (LOGGED) {
            while (!done.getAsBoolean() && System.nanoTime() < end) {
                LOGGED.wait(100);
            }
        }
    }

    static void closings(int count) throws InterruptedException {
        await(() -> SEEN.stream().filter(s -> s.startsWith("end")).count() >= count);
    }

    /**
     * The log with the closings last: each is another connection's, and falls among the requests
     * as timing has it.
     */
    static List<String> log() {
        List<String> log = new ArrayList<>(SEEN);
        List<String> ends = log.stream().filter(s -> s.startsWith("end")).sorted().toList();
        log.removeIf(s -> s.startsWith("end"));
        log.addAll(ends);
        return log;
    }

    static void seen(int count) throws InterruptedException {
        closings(count);
        System.out.println("  peer " + log());
        SEEN = new CopyOnWriteArrayList<>();
    }

    /** A thread that sends and says how it ended. */
    static Thread sender(String what, HttpClient client, HttpRequest request, List<String> ended) {
        Thread thread = new Thread(() -> ended.add(what + " " + send(client, request)));
        thread.start();
        return thread;
    }

    static String causes(Throwable thrown) {
        StringBuilder chain = new StringBuilder();
        for (; thrown != null; thrown = thrown.getCause()) {
            chain.append(thrown.getClass().getSimpleName())
                    .append('(').append(thrown.getMessage()).append(") ");
        }
        return chain.toString();
    }

    public static void main(String[] args) throws Exception {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread accept = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    Thread serving = new Thread(() -> serve(socket));
                    serving.setDaemon(true);
                    serving.start();
                }
            } catch (IOException closed) {
                SEEN.add("closed");
            }
        });
        accept.setDaemon(true);
        accept.start();

        System.out.println("-- time limits");
        HttpClient client = client();
        System.out.println("no answer " + send(client, get("/silent", 3000)));
        seen(1);
        System.out.println("in time " + send(client, get("/a", 30_000)));
        System.out.println("kept, late " + send(client, get("/silent", 3000)));
        System.out.println("after " + send(client, get("/b")));
        seen(1);
        List<String> ended = new CopyOnWriteArrayList<>();
        Thread body = sender("body", client, get("/head", 3000), ended);
        // Longer than the limit, which is what is looked at.
        Thread.sleep(3800);
        System.out.println("a limit does not cover the body: " + body.isAlive());
        body.interrupt();
        body.join(5000);
        System.out.println(ended);
        seen(2);

        System.out.println("-- interrupt");
        ended.clear();
        Thread waiting = sender("waiting", client, get("/silent"), ended);
        await(() -> SEEN.contains("/silent"));
        waiting.interrupt();
        waiting.join(5000);
        System.out.println(ended);
        seen(1);
        Thread.currentThread().interrupt();
        System.out.println("before " + send(client, get("/a")));
        System.out.println("flag " + Thread.interrupted());
        seen(0);
        InputStream stream = client.send(get("/head"), BodyHandlers.ofInputStream()).body();
        System.out.println("read " + stream.read() + " " + stream.read());
        Thread reader = new Thread(() -> {
            try {
                stream.read();
            } catch (IOException failed) {
                System.out.println("reading ! " + failed.getCause().getClass().getSimpleName()
                        + " " + Thread.currentThread().isInterrupted());
            }
        });
        reader.start();
        while (reader.getState() != Thread.State.WAITING && reader.isAlive()) {
            Thread.onSpinWait();
        }
        reader.interrupt();
        reader.join(5000);
        seen(1);

        System.out.println("-- shutdown and close");
        HttpClient closing = client();
        ended.clear();
        Thread slow = sender("under way", closing, get("/slow"), ended);
        await(() -> SEEN.contains("/slow"));
        System.out.println("terminated " + closing.isTerminated());
        closing.shutdown();
        System.out.println("new " + send(closing, get("/a")));
        System.out.println("short wait " + closing.awaitTermination(Duration.ofMillis(10)));
        System.out.println("long wait " + closing.awaitTermination(Duration.ofSeconds(10))
                + " terminated " + closing.isTerminated());
        slow.join(5000);
        System.out.println(ended);
        seen(1);
        HttpClient now = client();
        ended.clear();
        Thread stuck = sender("stuck", now, get("/silent"), ended);
        await(() -> SEEN.contains("/silent"));
        now.shutdownNow();
        stuck.join(5000);
        // How many causes stand between the first and the last is timing on the JVM.
        ended.replaceAll(s -> s.replaceAll("(\\w+)\\(.*\\) (\\w+\\([^)]*\\) )$", "$1 because of $2"));
        System.out.println(ended + " " + now.awaitTermination(Duration.ofSeconds(5)));
        now.shutdown();
        now.shutdownNow();
        now.close();
        closings(1);
        System.out.println("  peer saw /silent " + SEEN.contains("/silent") + " and an end "
                + SEEN.contains("end"));
        SEEN = new CopyOnWriteArrayList<>();
        ended.clear();
        Thread closer;
        try (HttpClient closed = client()) {
            closer = sender("closing waits", closed, get("/slow"), ended);
            await(() -> SEEN.contains("/slow"));
        }
        closer.join(5000);
        System.out.println(ended);
        SEEN.clear();

        System.out.println("-- settings");
        HttpClient plain = HttpClient.newHttpClient();
        System.out.println(plain.connectTimeout() + " " + plain.version() + " "
                + plain.executor().isPresent());
        var executor = Executors.newFixedThreadPool(2);
        HttpClient set = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(9)).executor(executor).priority(3).build();
        System.out.println(set.connectTimeout() + " " + set.version() + " "
                + (set.executor().get() == executor) + " " + send(set, get("/e")));
        set.close();
        executor.shutdown();
        SEEN.clear();

        System.out.println("-- addresses that cannot be reached");
        ServerSocket gone = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        int closedPort = gone.getLocalPort();
        gone.close();
        for (String address : new String[] {"http://127.0.0.1:" + closedPort + "/",
                "http://nowhere.invalid/", "http://255.255.255.255/"}) {
            try {
                client.send(HttpRequest.newBuilder(URI.create(address)).build(),
                        BodyHandlers.ofString());
            } catch (IOException failed) {
                System.out.println("! " + failed.getClass().getSimpleName() + " of "
                        + failed.getCause().getClass().getSimpleName()
                        + (URI.create(address).getHost().equals("255.255.255.255")
                                ? " " + causes(failed) : ""));
            }
        }

        System.out.println("-- a connect past its time limit");
        // A full backlog takes no further connection, so the connect only waits.
        ServerSocket full = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        List<Socket> queued = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                Socket filling = new Socket();
                queued.add(filling);
                filling.connect(full.getLocalSocketAddress(), 500);
            }
        } catch (IOException expected) {
            System.out.println("the backlog is full");
        }
        URI unreachable = URI.create("http://127.0.0.1:" + full.getLocalPort() + "/");
        for (boolean ofClient : new boolean[] {true, false}) {
            var builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
            var request = HttpRequest.newBuilder(unreachable);
            if (ofClient) {
                builder.connectTimeout(Duration.ofMillis(500));
            } else {
                request.timeout(Duration.ofMillis(500));
            }
            HttpClient limited = builder.build();
            String limit = ofClient ? "connectTimeout" : "timeout";
            try {
                limited.send(request.build(), BodyHandlers.ofString());
            } catch (IOException failed) {
                System.out.println(limit + " send: " + causes(failed));
            }
            try {
                limited.sendAsync(request.build(), BodyHandlers.ofString()).get();
            } catch (ExecutionException failed) {
                System.out.println(limit + " sendAsync: " + causes(failed.getCause()));
            }
            limited.shutdownNow();
        }
        for (Socket filling : queued) {
            filling.close();
        }
        full.close();

        System.out.println("-- the proxy properties");
        System.setProperty("http.proxyHost", "127.0.0.1");
        System.setProperty("http.proxyPort", Integer.toString(port));
        for (String hosts : new String[] {null, "", "*.invalid|other", "nowhere*"}) {
            if (hosts != null) {
                System.setProperty("http.nonProxyHosts", hosts);
            }
            HttpClient through = client();
            String far = send(through,
                    HttpRequest.newBuilder(URI.create("http://nowhere.invalid/x?y=1")).build());
            String near = send(through, get("/near"));
            String named = send(through,
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/name")).build());
            System.out.println(hosts + ": by name " + named);
            System.out.println(hosts + ": far " + (far.startsWith("= ") ? far : "refused")
                    + ", near " + near);
            // A connection closed by now is not what is looked at.
            SEEN.removeIf("end"::equals);
            seen(0);
            through.shutdownNow();
        }
    }
}
