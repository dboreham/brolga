import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.RejectedExecutionException;

/**
 * How a connection is kept or ended, and what a handler, a subscriber or an executor that does
 * not behave does to an exchange.
 */
public class HttpClientConnections {
    static int port;
    static final List<String> SEEN = new CopyOnWriteArrayList<>();
    static volatile Socket last;
    static int accepted;

    static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** The path says what the answer is. */
    static void serve(Socket socket, int number) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        return;
                    }
                    head.append((char) c);
                }
                String[] parts = head.toString().split("\r\n");
                String path = parts[0].split(" ")[1];
                SEEN.add(parts[0].split(" ")[0] + " " + path + " on " + number);
                for (String line : parts) {
                    if (line.startsWith("Content-Length:")) {
                        in.readNBytes(Integer.parseInt(line.substring(16)));
                    }
                }
                String ok = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
                switch (path) {
                    case "/old" -> write(out, "HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nok");
                    case "/drop" -> {
                        write(out, ok);
                        return;
                    }
                    case "/silent" -> {
                        return;
                    }
                    default -> write(out, ok);
                }
            }
        } catch (IOException ended) {
            SEEN.add("peer failed");
        }
    }

    static HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    static HttpClient.Builder builder() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
    }

    static String chain(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        for (Throwable at = thrown; at != null; at = at.getCause()) {
            text.append(at.getClass().getSimpleName()).append('(').append(at.getMessage())
                    .append(") ");
        }
        return text.toString();
    }

    static <T> void send(String what, HttpClient client, HttpRequest.Builder request,
            BodyHandler<T> handler) {
        String result;
        try {
            result = "= " + client.send(request.build(), handler).body();
        } catch (Exception failed) {
            result = "! " + chain(failed);
        }
        System.out.println(what + " " + result);
    }

    static void get(HttpClient client, String path) {
        send(path, client, request(path), BodyHandlers.ofString());
    }

    static void seen() throws InterruptedException {
        Thread.sleep(200);
        System.out.println("  peer " + SEEN);
        SEEN.clear();
    }

    static final class Subscriber implements BodySubscriber<String> {
        private final CompletableFuture<String> body = new CompletableFuture<>();
        private final boolean cancel;
        final List<String> calls = new CopyOnWriteArrayList<>();

        Subscriber(boolean cancel) {
            this.cancel = cancel;
        }

        @Override
        public CompletionStage<String> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            if (cancel) {
                subscription.cancel();
            } else {
                subscription.request(Long.MAX_VALUE);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            calls.add("onNext");
        }

        @Override
        public void onError(Throwable thrown) {
            calls.add("onError " + thrown.getMessage());
            body.completeExceptionally(thrown);
        }

        @Override
        public void onComplete() {
            calls.add("onComplete");
            body.complete("completed");
        }
    }

    static HttpResponse.BodySubscriber<String> text() {
        return HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
    }

    static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException stopped) {
            System.out.println("interrupted");
        }
    }

    public static void main(String[] args) throws Exception {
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

        System.out.println("-- kept or ended");
        HttpClient client = builder().build();
        for (String path : new String[] {"/a", "/old", "/b", "/drop"}) {
            get(client, path);
        }
        pause(200);
        get(client, "/e");
        seen();
        write(last.getOutputStream(), "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nstray");
        pause(200);
        send("post after stray", client,
                request("/f").POST(HttpRequest.BodyPublishers.ofString("x")), BodyHandlers.ofString());
        seen();
        get(client, "/silent");
        send("post silent", client,
                request("/silent").POST(HttpRequest.BodyPublishers.ofString("x")),
                BodyHandlers.ofString());
        seen();

        System.out.println("-- the handler");
        send("slow handler", client, request("/h").timeout(Duration.ofMillis(500)), info -> {
            pause(900);
            return text();
        });
        send("handler throws", client, request("/i"), info -> {
            throw new IllegalStateException("from the handler");
        });
        send("handler throws an error", client, request("/i"), info -> {
            throw new AssertionError("from the handler");
        });
        get(client, "/j");
        seen();

        System.out.println("-- the executor");
        Executor late = task -> Thread.ofVirtual().start(() -> {
            pause(100);
            task.run();
        });
        Executor inline = Runnable::run;
        for (Executor executor : new Executor[] {late, inline}) {
            HttpClient own = builder().executor(executor).build();
            Subscriber subscriber = new Subscriber(false);
            send("program's subscriber", own, request("/k"), info -> subscriber);
            pause(200);
            System.out.println("  " + subscriber.calls);
            send("library's", own, request("/l"), BodyHandlers.ofString());
        }
        HttpClient rejecting = builder().executor(task -> {
            throw new RejectedExecutionException("no more");
        }).build();
        // What began the failure is compared, not what is wrapped around it.
        try {
            rejecting.send(request("/m").build(), BodyHandlers.ofString());
            System.out.println("rejecting = answered");
        } catch (IOException refused) {
            Throwable first = refused;
            while (first.getCause() != null) {
                first = first.getCause();
            }
            System.out.println("rejecting ! " + chain(first));
        }
        SEEN.clear();

        System.out.println("-- a subscriber that cancels and never completes");
        HttpClient own = builder().build();
        Subscriber cancelling = new Subscriber(true);
        List<String> ended = new ArrayList<>();
        Thread sender = new Thread(() -> {
            try {
                own.send(request("/n").timeout(Duration.ofMillis(300)).build(), info -> cancelling);
                ended.add("returned");
            } catch (Exception failed) {
                ended.add(chain(failed));
            }
        });
        sender.start();
        pause(800);
        System.out.println("waiting: " + sender.isAlive() + " " + cancelling.calls);
        own.shutdown();
        System.out.println("terminated: " + own.awaitTermination(Duration.ofMillis(100)));
        own.shutdownNow();
        sender.join(5000);
        System.out.println(ended);
        pause(200);
        System.out.println("  " + cancelling.calls + " " + own.awaitTermination(Duration.ofSeconds(5)));
    }
}
