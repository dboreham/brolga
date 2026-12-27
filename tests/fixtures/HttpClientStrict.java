import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Authenticator;
import java.net.InetAddress;
import java.net.PasswordAuthentication;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stray bytes before a request, an answer that does not wait for the request body, a handler the
 * executor drops, header values that never go out, escapes in a quoted realm, a short body that
 * does not come before the limit, a {@code Location} that cannot be used, and lines whose
 * {@code onNext} throws.
 */
public class HttpClientStrict {
    static int port;
    static final List<String> SEEN = new CopyOnWriteArrayList<>();
    static volatile Socket last;
    static int accepted;

    /**
     * Returns once what was written to a loopback connection before has arrived. On macOS it is
     * still under way when the write returns, but a later byte does not overtake it.
     */
    static void arrived() throws IOException {
        InetAddress here = InetAddress.getByName("127.0.0.1");
        try (ServerSocket listening = new ServerSocket(0, 1, here);
                Socket from = new Socket(here, listening.getLocalPort());
                Socket to = listening.accept()) {
            from.getOutputStream().write(1);
            to.getInputStream().read();
        }
    }

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    static void serve(Socket socket, int number) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        SEEN.add("end of " + number);
                        return;
                    }
                    head.append((char) c);
                }
                String[] parts = head.toString().split("\r\n");
                String path = parts[0].split(" ")[1];
                SEEN.add(path + " on " + number);
                for (String line : parts) {
                    if (line.startsWith("Host:") && !line.contains("127.0.0.1")) {
                        SEEN.add(line);
                    }
                    if (line.startsWith("Content-Length:") && !path.equals("/early")
                            && !path.startsWith("/late-")) {
                        in.readNBytes(Integer.parseInt(line.substring(16)));
                    }
                }
                if (path.startsWith("/late-")) {
                    // The body goes after five seconds; the answer to that comes later still.
                    try {
                        Thread.sleep(5400);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (path.equals("/late-continue")) {
                        write(out, "HTTP/1.1 100 Continue\r\n\r\n");
                    }
                    socket.setSoTimeout(1500);
                    StringBuilder body = new StringBuilder();
                    try {
                        for (int c; body.length() < 64 && (c = in.read()) >= 0;) {
                            body.append((char) c);
                        }
                    } catch (IOException quiet) {
                        // All that is coming has come.
                    }
                    SEEN.add("body " + body);
                    write(out, "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 2\r\n\r\nok");
                    return;
                }
                if (path.startsWith("/unfinished-")) {
                    // A short body that another request would follow, which does not come whole.
                    write(out, "HTTP/1.1 302 F\r\nLocation: /never\r\nContent-Length: 20\r\n\r\nabc");
                    try {
                        for (int i = 0; path.equals("/unfinished-slow") && i < 16; i++) {
                            Thread.sleep(200);
                            write(out, "x");
                        }
                    } catch (InterruptedException stopped) {
                        return;
                    }
                    continue;
                }
                if (path.startsWith("/to-")) {
                    String place = switch (path) {
                        case "/to-99999" -> "http://127.0.0.1:99999/";
                        case "/to-65536" -> "//127.0.0.1:65536/x";
                        case "/to--1" -> "http://127.0.0.1:-1/";
                        case "/to-a_b" -> "http://a_b.example:0/";
                        case "/to-nowhere" -> "http:///x";
                        default -> "mailto:a@b";
                    };
                    write(out, "HTTP/1.1 302 F\r\nLocation: " + place
                            + "\r\nContent-Length: 0\r\n\r\n");
                    continue;
                }
                String close = path.equals("/close-list") ? "Connection: close, x\r\n" : "";
                String extra = path.equals("/extra") ? "extra" : "";
                if (path.equals("/realm")) {
                    write(out, "HTTP/1.1 401 No\r\nWWW-Authenticate: Basic realm=\"a\\\"b\\\\c\"\r\n"
                            + "Content-Length: 0\r\n\r\n");
                    continue;
                }
                write(out, "HTTP/1.1 200 OK\r\n" + close + "Content-Length: 2\r\n\r\nok" + extra);
            }
        } catch (IOException ended) {
            SEEN.add("end of " + number);
        }
    }

    static HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    static String printable(String text) {
        return text.replace("\r", "<CR>").replace("\n", "<LF>");
    }

    /** A request of the program's own class, which no builder has checked. */
    static HttpRequest own(String method, String name, String value) {
        URI uri = URI.create("http://127.0.0.1:" + port + "/own");
        HttpHeaders headers = HttpHeaders.of(Map.of(name, List.of(value)), (a, b) -> true);
        return new HttpRequest() {
            @Override
            public Optional<BodyPublisher> bodyPublisher() {
                return Optional.empty();
            }

            @Override
            public String method() {
                return method;
            }

            @Override
            public Optional<Duration> timeout() {
                return Optional.empty();
            }

            @Override
            public boolean expectContinue() {
                return false;
            }

            @Override
            public URI uri() {
                return uri;
            }

            @Override
            public Optional<HttpClient.Version> version() {
                return Optional.empty();
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }
        };
    }

    static void send(String what, HttpClient client, HttpRequest request) {
        String result;
        try {
            result = client.send(request, BodyHandlers.ofString()).body();
        } catch (IOException | InterruptedException | IllegalArgumentException failed) {
            result = failed.getClass().getSimpleName() + ": " + printable(failed.getMessage());
        }
        System.out.println(what + ": " + result);
    }

    static HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    static void send(String what, HttpClient client, HttpRequest.Builder request) {
        send(what, client, request, BodyHandlers.ofString());
    }

    static void send(String what, HttpClient client, HttpRequest.Builder request,
            BodyHandler<String> handler) {
        String result;
        try {
            result = client.send(request.build(), handler).body();
        } catch (IOException | InterruptedException | IllegalArgumentException failed) {
            result = failed.getClass().getSimpleName() + ": " + failed.getMessage();
        }
        System.out.println(what + ": " + result);
    }

    /** Waits, for half a minute at most, until {@code count} closings are logged. */
    static void closings(int count) throws InterruptedException {
        for (int i = 0; i < 600 && SEEN.stream().filter(s -> s.startsWith("end")).count() < count; i++) {
            Thread.sleep(50);
        }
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
        Thread.sleep(200);
        System.out.println("  peer " + log());
        SEEN.clear();
    }

    /** A body of which one piece comes and then nothing. */
    static HttpRequest.BodyPublisher held(AtomicBoolean cancelled, long length) {
        return new HttpRequest.BodyPublisher() {
            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                subscriber.onSubscribe(new Flow.Subscription() {
                    private int given;

                    @Override
                    public void request(long n) {
                        if (given++ == 0) {
                            subscriber.onNext(ByteBuffer.wrap(new byte[3]));
                        }
                    }

                    @Override
                    public void cancel() {
                        cancelled.set(true);
                    }
                });
            }
        };
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("jdk.httpclient.allowRestrictedHeaders",
                "host,connection,content-length");
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread accept = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    last = socket;
                    int number = ++accepted;
                    Thread serving = new Thread(() -> serve(socket, number));
                    serving.setDaemon(true);
                    serving.start();
                }
            } catch (IOException closed) {
                SEEN.add("closed");
            }
        });
        accept.setDaemon(true);
        accept.start();

        HttpClient client = client();
        System.out.println("-- stray bytes on a pooled connection");
        String stray = "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nstray";
        send("first", client, request("/a"));
        write(last.getOutputStream(), stray);
        arrived();
        send("get", client, request("/b"));
        write(last.getOutputStream(), stray);
        arrived();
        send("post", client, request("/c").POST(HttpRequest.BodyPublishers.ofString("12345")));
        seen(2);

        System.out.println("-- an answer that ends its connection");
        for (String path : new String[] {"/close-list", "/h", "/extra", "/i"}) {
            send(path, client, request(path));
        }
        seen(2);

        System.out.println("-- an answer before the body is written");
        for (long length : new long[] {-1, 10}) {
            AtomicBoolean cancelled = new AtomicBoolean();
            AtomicBoolean late = new AtomicBoolean();
            Thread timer = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(700);
                    late.set(true);
                } catch (InterruptedException stopped) {
                    return;
                }
            });
            send("length " + length, client(), request("/early").POST(held(cancelled, length)));
            System.out.println("  waited: " + late.get());
            timer.interrupt();
            Thread.sleep(200);
            System.out.println("  cancelled: " + cancelled.get());
            seen(1);
        }

        System.out.println("-- an executor that drops the handler's task");
        HttpClient dropping = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .executor(task -> { }).build();
        send("get", dropping, request("/d").timeout(Duration.ofMillis(500)));
        seen(1);

        System.out.println("-- a handler that returns no subscriber");
        try {
            client().send(request("/k").build(), info -> null);
        } catch (IOException failed) {
            System.out.println("failed with " + failed.getCause().getClass().getSimpleName());
        }
        SEEN.clear();

        System.out.println("-- an executor that runs each task twice");
        HttpClient doubling = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .executor(task -> Thread.ofVirtual().start(() -> {
                    task.run();
                    task.run();
                })).build();
        AtomicInteger handled = new AtomicInteger();
        send("get", doubling, request("/j"), info -> {
            handled.incrementAndGet();
            return BodySubscribers.ofString(StandardCharsets.UTF_8);
        });
        Thread.sleep(200);
        System.out.println("  handled " + handled.get());
        SEEN.clear();

        System.out.println("-- what never goes out");
        HttpClient careful = client();
        send("https", careful,
                HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + port + "/s")));
        send("chunked alone", careful, request("/t").header("Transfer-Encoding", "Chunked"));
        send("another coding", careful,
                request("/t").header("Transfer-Encoding", "gzip, chunked"));
        try {
            request("/t").header("Content-Length", "3");
        } catch (IllegalArgumentException refused) {
            System.out.println("a length: " + refused.getMessage());
        }
        for (String[] made : new String[][] {
                {"GET", "X-A", "1\r\nX-B: 2"}, {"GET", "X A", "1"}, {"GET", "X-A:", "1"},
                {"GET / HTTP/1.1", "X-A", "1"}, {"GET", "Host", "a\r\nb"}}) {
            send("own class " + printable(made[0] + " " + made[1] + " " + made[2]), careful,
                    own(made[0], made[1], made[2]));
        }
        seen(0);

        System.out.println("-- Host and Connection from the program");
        HttpClient own = client();
        send("two hosts", own, request("/e").header("Host", "a").header("host", "b"));
        for (String host : new String[] {"a b", "a/b", "a:x", "a:", "a:70000", "u@h", "", "[::1", "%4"}) {
            send("host '" + host + "'", own, request("/e").header("Host", host));
        }
        seen(0);
        for (String host : new String[] {"example.test", "example.test:8080", "[::1]:80", "a%41.b"}) {
            send("host '" + host + "'", own, request("/e").header("Host", host));
        }
        seen(0);
        send("close in a list", own, request("/f").header("Connection", "x, Close"));
        send("after it", own, request("/g"));
        seen(1);

        System.out.println("-- a quoted realm with escapes");
        HttpClient asked = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .authenticator(new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        System.out.println("realm " + getRequestingPrompt());
                        return null;
                    }
                }).build();
        send("asks", asked, request("/realm"));

        System.out.println("-- an answer after the body has gone unasked");
        for (String path : new String[] {"/late-continue", "/late-answer"}) {
            SEEN.clear();
            send(path, client(), request(path).expectContinue(true)
                    .POST(HttpRequest.BodyPublishers.ofString("body")));
            // Earlier connections end when they end.
            SEEN.removeIf(line -> line.startsWith("end of"));
            seen(0);
        }

        System.out.println("-- a short body before another request, unfinished at the limit");
        HttpClient following = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.ALWAYS).build();
        for (String path : new String[] {"/unfinished-still", "/unfinished-slow"}) {
            send(path, following, request(path).timeout(Duration.ofSeconds(1)));
        }
        try {
            following.sendAsync(request("/unfinished-still").timeout(Duration.ofSeconds(1)).build(),
                    BodyHandlers.ofString()).get(10, TimeUnit.SECONDS);
        } catch (ExecutionException failed) {
            System.out.println("sendAsync: " + failed.getCause().getClass().getSimpleName());
        }

        System.out.println("-- a Location that cannot be used");
        for (String path : new String[] {"/to-99999", "/to-65536", "/to--1", "/to-a_b",
                "/to-nowhere", "/to-mail"}) {
            try {
                System.out.println(path + ": "
                        + following.send(request(path).build(), BodyHandlers.ofString()).statusCode());
            } catch (IOException failed) {
                System.out.println(path + ": IOException");
            } catch (RuntimeException unchecked) {
                System.out.println(path + ": " + unchecked.getClass().getSimpleName());
            }
        }

        System.out.println("-- onNext that throws from the program's own request, for lines");
        linesThrow();
    }

    static void linesThrow() throws Exception {
        List<String> log = new CopyOnWriteArrayList<>();
        AtomicInteger items = new AtomicInteger();
        Flow.Subscription[] from = new Flow.Subscription[1];
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread.ofPlatform().daemon().start(() -> {
                try (Socket socket = server.accept()) {
                    socket.getInputStream().read(new byte[4096]);
                    write(socket.getOutputStream(),
                            "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\na\nb\nc\n");
                    socket.getInputStream().read();
                } catch (IOException ended) {
                    // The client has left.
                }
            });
            var response = client().sendAsync(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + server.getLocalPort() + "/")).build(),
                    BodyHandlers.fromLineSubscriber(new Flow.Subscriber<String>() {
                        @Override
                        public void onSubscribe(Flow.Subscription subscription) {
                            from[0] = subscription;
                            subscription.request(1);
                        }

                        @Override
                        public void onNext(String line) {
                            log.add("next " + line);
                            if (items.incrementAndGet() == 2) {
                                throw new IllegalStateException("thrown by onNext");
                            }
                        }

                        @Override
                        public void onError(Throwable thrown) {
                            log.add("error " + thrown.getMessage());
                        }

                        @Override
                        public void onComplete() {
                            log.add("complete");
                        }
                    }));
            Thread.sleep(500);
            from[0].request(1);
            try {
                response.get(10, TimeUnit.SECONDS);
            } catch (ExecutionException failed) {
                log.add("response failed: " + failed.getCause().getMessage());
            } catch (TimeoutException pending) {
                log.add("response pending");
            }
            System.out.println("  " + log);
        }
    }
}
