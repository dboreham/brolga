import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Answers that another request follows (a redirect, a 401, a 407), compared with the JVM: which of
 * their bodies are read, by framing and size, with and without a time limit, by {@code send} and
 * {@code sendAsync}, and that the limit starts again for each request. Also that a request body
 * waiting for {@code 100 Continue} is not started once its exchange has ended.
 */
public class HttpClientDrain {
    static void head(InputStream in) throws IOException {
        int last = 0;
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n' && last == '\n') return;
            if (c != '\r') last = c;
        }
        throw new EOFException();
    }

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    interface Peer {
        /** Answers request {@code number}; false to close the connection. */
        boolean answer(int number, OutputStream out) throws IOException, InterruptedException;
    }

    static ServerSocket serve(List<String> seen, Peer peer) throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        AtomicInteger requests = new AtomicInteger();
        Thread.ofPlatform().daemon().start(() -> {
            for (int n = 1; ; n++) {
                Socket socket;
                try {
                    socket = server.accept();
                } catch (IOException closed) {
                    return;
                }
                int connection = n;
                Thread.ofPlatform().daemon().start(() -> {
                    try (socket) {
                        while (true) {
                            head(socket.getInputStream());
                            int number = requests.incrementAndGet();
                            seen.add("r" + number + "@" + connection);
                            if (!peer.answer(number, socket.getOutputStream())) return;
                        }
                    } catch (IOException | InterruptedException ended) {
                        // The client has left this connection.
                    }
                });
            }
        });
        return server;
    }

    static final String OK = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";

    static String first(int status) {
        return switch (status) {
            case 302 -> "HTTP/1.1 302 F\r\nLocation: /next\r\n";
            case 401 -> "HTTP/1.1 401 U\r\nWWW-Authenticate: Basic realm=r\r\n";
            default -> "HTTP/1.1 407 P\r\nProxy-Authenticate: Basic realm=r\r\n";
        };
    }

    static HttpClient client(int status, ServerSocket server) {
        HttpClient.Builder builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (status != 302) {
            builder.authenticator(new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication("u", "p".toCharArray());
                }
            });
        }
        if (status == 407) {
            builder.proxy(ProxySelector.of((InetSocketAddress) server.getLocalSocketAddress()));
        }
        return builder.build();
    }

    static HttpRequest.Builder request(int status, ServerSocket server) {
        return HttpRequest.newBuilder(URI.create(status == 407 ? "http://origin.invalid/a"
                : "http://127.0.0.1:" + server.getLocalPort() + "/a"));
    }

    static String send(HttpClient client, HttpRequest request, boolean async) {
        try {
            HttpResponse<String> response = async
                    ? client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                            .get(30, TimeUnit.SECONDS)
                    : client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() + " " + response.body();
        } catch (Exception failed) {
            Throwable cause = failed instanceof ExecutionException ? failed.getCause() : failed;
            return cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
    }

    /** The fields and body of the answer that is followed; {@code held} keeps the connection. */
    static void follow(String what, int status, String rest, boolean held, long limit,
            boolean async) throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = serve(seen, (number, out) -> {
            if (number > 1) {
                write(out, OK);
                return true;
            }
            write(out, first(status) + rest);
            if (held) done.await(20, TimeUnit.SECONDS);
            return !rest.contains("Connection: close");
        })) {
            HttpClient client = client(status, server);
            HttpRequest.Builder builder = request(status, server);
            if (limit > 0) builder.timeout(Duration.ofMillis(limit));
            String result = send(client, builder.build(), async);
            done.countDown();
            System.out.println(status + " " + what + (limit > 0 ? ", limit" : "")
                    + (async ? ", async" : "") + ": " + result + " " + seen);
            client.shutdownNow();
        }
    }

    static String length(int declared, int sent) {
        return "Content-Length: " + declared + "\r\n\r\n" + "x".repeat(sent);
    }

    /** Each of three answers comes after 1.2 s, so that only the limit of one request holds. */
    static void hops(int status, boolean async) throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        try (ServerSocket server = serve(seen, (number, out) -> {
            Thread.sleep(1200);
            write(out, number < 3 ? first(302) + length(0, 0) : OK);
            return true;
        })) {
            HttpClient client = client(302, server);
            HttpRequest request = request(302, server).timeout(Duration.ofSeconds(3)).build();
            System.out.println("a limit of 3 s for each of three" + (async ? ", async" : "") + ": "
                    + send(client, request, async) + " " + seen);
            client.shutdownNow();
        }
    }

    /** An executor that counts what it is given once {@code over} is set. */
    static final class Counting implements Executor {
        final AtomicBoolean over = new AtomicBoolean();
        final AtomicInteger late = new AtomicInteger();

        @Override
        public void execute(Runnable task) {
            if (over.get()) late.incrementAndGet();
            Thread.ofVirtual().start(task);
        }
    }

    /** {@code how} the exchange ends while its body waits for the {@code 100 Continue}. */
    static String continueNever(String how) throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = serve(seen, (number, out) -> {
            if (!how.equals("closed")) done.await(30, TimeUnit.SECONDS);
            return false;
        })) {
            Counting executor = new Counting();
            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .executor(executor).build();
            HttpRequest.Builder builder = HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + server.getLocalPort() + "/a"))
                    .expectContinue(true)
                    .POST(HttpRequest.BodyPublishers.fromPublisher(subscriber -> { }));
            if (how.equals("timed out")) builder.timeout(Duration.ofMillis(500));
            var future = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (how.equals("cancelled")) {
                Thread.sleep(500);
                future.cancel(true);
            }
            String result;
            try {
                result = "" + future.get(30, TimeUnit.SECONDS).statusCode();
            } catch (Exception failed) {
                Throwable cause = failed instanceof ExecutionException ? failed.getCause() : failed;
                result = cause.getClass().getSimpleName();
            }
            Thread.sleep(1000);
            executor.over.set(true);
            Thread.sleep(5500);
            done.countDown();
            client.shutdownNow();
            return "100 Continue never, " + how + ": " + result + ", tasks afterwards "
                    + executor.late.get();
        }
    }

    public static void main(String[] args) throws Exception {
        for (int status : new int[] {302, 401, 407}) {
            follow("length 0", status, length(0, 0), false, 0, false);
            follow("length 1024", status, length(1024, 1024), false, 0, false);
            follow("length 1025", status, length(1025, 1025), false, 0, false);
            follow("length 100000 that stalls", status, length(100000, 3), true, 0, false);
            follow("length 100000 that stalls", status, length(100000, 3), true, 5000, true);
            follow("chunks that stall", status, "Transfer-Encoding: chunked\r\n\r\n1\r\nx\r\n",
                    true, 0, false);
            follow("chunks that stall", status, "Transfer-Encoding: chunked\r\n\r\n1\r\nx\r\n",
                    true, 5000, false);
            follow("whole chunks", status, "Transfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
                    false, 0, false);
            follow("no framing, open", status, "\r\nxx", true, 0, true);
            follow("no framing, open", status, "\r\nxx", true, 5000, false);
            follow("short and cut off", status, "Connection: close\r\n" + length(10, 3),
                    false, 0, false);
            follow("short and cut off", status, "Connection: close\r\n" + length(10, 3),
                    false, 5000, true);
            follow("short, then close", status, "Connection: close\r\n" + length(3, 3),
                    false, 0, false);
        }
        hops(302, false);
        hops(302, true);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<String>> ended = new ArrayList<>();
        for (String how : new String[] {"closed", "timed out", "cancelled"}) {
            ended.add(pool.submit(() -> continueNever(how)));
        }
        for (Future<String> line : ended) {
            System.out.println(line.get());
        }
        System.exit(0);
    }
}
