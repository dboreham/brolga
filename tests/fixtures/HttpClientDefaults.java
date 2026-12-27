import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

/** The calls that {@code HttpClient.close()} makes, on a program's client and on the library's. */
public class HttpClientDefaults {
    /** A client of the program's that has only what it must have. */
    abstract static class Bare extends HttpClient {
        public Optional<Duration> connectTimeout() { return Optional.empty(); }
        public Redirect followRedirects() { return Redirect.NEVER; }
        public Optional<ProxySelector> proxy() { return Optional.empty(); }
        public SSLContext sslContext() { return null; }
        public SSLParameters sslParameters() { return null; }
        public Optional<java.net.Authenticator> authenticator() { return Optional.empty(); }
        public Optional<java.net.CookieHandler> cookieHandler() { return Optional.empty(); }
        public Version version() { return Version.HTTP_1_1; }
        public Optional<Executor> executor() { return Optional.empty(); }
        public <T> HttpResponse<T> send(HttpRequest r, HttpResponse.BodyHandler<T> h) {
            return null;
        }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r,
                HttpResponse.BodyHandler<T> h) {
            return null;
        }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r,
                HttpResponse.BodyHandler<T> h, HttpResponse.PushPromiseHandler<T> p) {
            return null;
        }
    }

    static <T extends Throwable> void sneak(Throwable thrown) throws T {
        @SuppressWarnings("unchecked")
        T as = (T) thrown;
        throw as;
    }

    /**
     * Each method takes the next word of its script, and the last word repeats. A word is
     * letters: {@code t} returns true, {@code f} false, {@code i} sets the interrupt status,
     * {@code c} clears it, {@code I} throws InterruptedException, {@code R} a
     * RuntimeException and {@code E} an Error.
     */
    static class Scripted extends Bare {
        final String[] ended;
        final String[] waits;
        final String[] orderly;
        final String[] now;
        final int[] at = new int[4];

        Scripted(String ended, String waits, String orderly, String now) {
            this.ended = ended.split(" ");
            this.waits = waits.split(" ");
            this.orderly = orderly.split(" ");
            this.now = now.split(" ");
        }

        private boolean step(String name, String[] script, int which) {
            String word = script[Math.min(at[which]++, script.length - 1)];
            System.out.println("  " + name + ", interrupted "
                    + Thread.currentThread().isInterrupted() + " -> " + word);
            boolean result = false;
            for (char c : word.toCharArray()) {
                switch (c) {
                    case 't' -> result = true;
                    case 'i' -> Thread.currentThread().interrupt();
                    case 'c' -> Thread.interrupted();
                    case 'I' -> HttpClientDefaults.<RuntimeException>sneak(
                            new InterruptedException(name));
                    case 'R' -> throw new IllegalStateException(name);
                    case 'E' -> throw new AssertionError(name);
                    default -> { }
                }
            }
            return result;
        }

        @Override
        public boolean isTerminated() {
            return step("isTerminated", ended, 0);
        }

        @Override
        public boolean awaitTermination(Duration duration) throws InterruptedException {
            return step("await " + duration, waits, 1);
        }

        @Override
        public void shutdown() {
            step("shutdown", orderly, 2);
        }

        @Override
        public void shutdownNow() {
            step("shutdownNow", now, 3);
        }
    }

    static void closes(String what, AutoCloseable client, boolean interrupted) {
        System.out.println("== " + what);
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        try {
            client.close();
            System.out.println("  returned");
        } catch (Throwable thrown) {
            System.out.println("  threw " + thrown.getClass().getSimpleName() + " "
                    + thrown.getMessage());
        }
        System.out.println("  interrupted after " + Thread.interrupted());
    }

    static void script(String what, String ended, String waits, String orderly, String now) {
        closes(what, new Scripted(ended, waits, orderly, now), false);
        closes(what + ", interrupted on entry", new Scripted(ended, waits, orderly, now), true);
    }

    static void scripts() {
        script("already terminated", "t", "R", "R", "R");
        script("ends at the first wait", "f", "t", "-", "-");
        script("ends at the third wait", "f", "f f t", "-", "-");
        script("ends before the first wait", "f t", "f t", "-", "-");
        script("says terminated while waits say no", "f t", "f f t", "-", "-");
        script("interrupt at the first wait", "f", "I f t", "-", "-");
        script("interrupt at the second wait", "f", "f I f t", "-", "-");
        script("interrupt at the fourth wait", "f", "f f f I f t", "-", "-");
        script("interrupt at two waits", "f", "f I f I t", "-", "-");
        script("interrupt at every wait", "f", "I I I I t", "-", "-");
        script("interrupt with the status left set", "f", "iI iI t", "-", "-");
        script("a wait sets the status and returns", "f", "if f t", "-", "-");
        script("a wait sets the status and ends it", "f", "it", "-", "-");
        script("a wait clears the status", "f", "cf t", "-", "-");
        script("shutdownNow ends it", "f t", "I R", "-", "-");
        script("shutdownNow ends it late", "f f t", "I f f t", "-", "-");
        script("shutdownNow sets the status", "f", "I f t", "-", "i");
        script("shutdownNow sets the status and ends it", "f t", "I R", "-", "i");
        script("shutdown sets the status", "f", "f t", "i", "-");
        script("isTerminated sets the status", "if", "t", "-", "-");
        script("isTerminated sets the status and says yes", "it", "R", "-", "-");
        script("isTerminated throws", "R", "t", "-", "-");
        script("isTerminated throws after an interrupt", "f R", "I t", "-", "-");
        script("shutdown throws", "f", "t", "R", "-");
        script("shutdown throws an Error", "f", "t", "E", "-");
        script("shutdown throws InterruptedException", "f", "t", "I", "-");
        script("await throws", "f", "R", "-", "-");
        script("await throws an Error", "f", "f E", "-", "-");
        script("await throws after an interrupt", "f", "I R", "-", "-");
        script("await throws an Error after an interrupt", "f", "I f E", "-", "-");
        script("shutdownNow throws", "f", "I t", "-", "R");
        script("shutdownNow throws InterruptedException", "f", "I t", "-", "I");
    }

    static void styles() {
        class Further extends Scripted {
            Further() {
                super("f", "I t", "-", "-");
            }
        }
        closes("a subclass of a subclass", new Further(), false);
        closes("an override that calls super", new Scripted("f", "t", "-", "-") {
            @Override
            public void close() {
                System.out.println("  own close");
                super.close();
            }
        }, false);
        closes("a client that keeps every default but awaitTermination", new Bare() {
            @Override
            public boolean awaitTermination(Duration duration) throws InterruptedException {
                System.out.println("  await " + duration);
                return super.awaitTermination(duration);
            }
        }, false);
        closes("a client that keeps every default", new Bare() { }, true);
        Scripted twice = new Scripted("f t", "t", "-", "-");
        closes("closed once", twice, false);
        closes("closed again", twice, false);
        System.out.println("== try-with-resources");
        try (Scripted resource = new Scripted("f", "t", "-", "-")) {
            System.out.println("  body");
        }
        System.out.println("== try-with-resources, the body and close throw");
        try (Scripted resource = new Scripted("f", "R", "-", "-")) {
            throw new UnsupportedOperationException("body");
        } catch (RuntimeException thrown) {
            System.out.println("  " + thrown.getMessage() + " suppressed "
                    + thrown.getSuppressed()[0].getMessage());
        }
    }

    /** Another thread interrupts a wait that really blocks. */
    static void blocked() throws InterruptedException {
        System.out.println("== interrupted while it blocks");
        CountDownLatch waiting = new CountDownLatch(1);
        CountDownLatch over = new CountDownLatch(1);
        Bare client = new Bare() {
            @Override
            public boolean awaitTermination(Duration duration) throws InterruptedException {
                waiting.countDown();
                return over.await(10, TimeUnit.SECONDS);
            }

            @Override
            public void shutdownNow() {
                System.out.println("  shutdownNow");
                over.countDown();
            }
        };
        Thread closer = new Thread(() -> {
            client.close();
            System.out.println("  interrupted after " + Thread.currentThread().isInterrupted());
        });
        closer.start();
        waiting.await();
        closer.interrupt();
        closer.join(20_000);
        System.out.println("  alive " + closer.isAlive());
    }

    static int port;

    /** {@code /silent} answers nothing and {@code /slow} answers after 600 ms. */
    static void serve(Socket socket, List<String> seen) {
        try (socket) {
            InputStream in = socket.getInputStream();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int c = in.read();
                if (c < 0) {
                    return;
                }
                head.append((char) c);
            }
            String target = head.toString().split(" ")[1];
            seen.add(target);
            if (target.equals("/silent")) {
                while (in.read() >= 0) {
                    seen.add("more");
                }
                return;
            }
            Thread.sleep(600);
            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                    .getBytes(StandardCharsets.US_ASCII));
        } catch (IOException | InterruptedException ended) {
            seen.add("ended");
        }
    }

    static HttpClient library() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    static CompletableFuture<HttpResponse<String>> get(HttpClient client, String path) {
        URI uri = URI.create("http://127.0.0.1:" + port + path);
        return client.sendAsync(HttpRequest.newBuilder(uri).build(), BodyHandlers.ofString());
    }

    static String outcome(CompletableFuture<HttpResponse<String>> answer) {
        return answer.orTimeout(10, TimeUnit.SECONDS)
                .handle((r, failed) -> failed == null ? r.body() : "failed")
                .join();
    }

    static void ownClient() throws Exception {
        System.out.println("== the library's client");
        List<String> seen = new CopyOnWriteArrayList<>();
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        Thread accept = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    Thread serving = new Thread(() -> serve(socket, seen));
                    serving.setDaemon(true);
                    serving.start();
                }
            } catch (IOException closed) {
                seen.add("closed");
            }
        });
        accept.setDaemon(true);
        accept.start();

        closes("unused", library(), false);
        closes("unused, interrupted on entry", library(), true);

        HttpClient waits = library();
        var slow = get(waits, "/slow");
        closes("a request under way", waits, false);
        System.out.println("  " + outcome(slow) + ", terminated " + waits.isTerminated());
        closes("closed again", waits, false);
        closes("closed again, interrupted on entry", waits, true);

        HttpClient entry = library();
        var cut = get(entry, "/silent");
        closes("a request under way, interrupted on entry", entry, true);
        System.out.println("  " + outcome(cut) + ", terminated " + entry.isTerminated());

        HttpClient during = library();
        var stuck = get(during, "/silent");
        List<String> ended = new ArrayList<>();
        Thread closer = new Thread(() -> {
            during.close();
            ended.add("interrupted after " + Thread.currentThread().isInterrupted());
        });
        closer.start();
        Thread.sleep(300);
        System.out.println("== a request under way, interrupted while it waits");
        System.out.println("  waiting " + closer.isAlive());
        closer.interrupt();
        closer.join(10_000);
        System.out.println("  " + ended);
        System.out.println("  " + outcome(stuck) + ", terminated " + during.isTerminated());
        server.close();
    }

    public static void main(String[] args) throws Exception {
        scripts();
        styles();
        blocked();
        ownClient();
    }
}
