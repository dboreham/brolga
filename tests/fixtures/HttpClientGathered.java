import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * The end of the subscribers that gather a whole body: {@code ofByteArray}, {@code ofString} and
 * {@code mapping} over them. With an argument, what the body holds after {@code onComplete} threw,
 * where OpenJDK leaves it pending.
 */
public class HttpClientGathered {
    static class Quiet implements Flow.Subscription {
        @Override
        public void request(long n) {}

        @Override
        public void cancel() {
            System.out.println("  cancel");
        }
    }

    /** UTF-8 that says when it is asked for a decoder, or throws then. */
    static class Odd extends Charset {
        final Throwable thrown;

        Odd(Throwable thrown) {
            super("x-odd", null);
            this.thrown = thrown;
        }

        @Override
        public boolean contains(Charset other) {
            return false;
        }

        @Override
        public CharsetEncoder newEncoder() {
            return null;
        }

        @Override
        public CharsetDecoder newDecoder() {
            System.out.println("  decoder");
            if (thrown instanceof Error error) {
                throw error;
            }
            if (thrown != null) {
                throw (RuntimeException) thrown;
            }
            return StandardCharsets.UTF_8.newDecoder();
        }
    }

    static String chain(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        for (Throwable at = thrown; at != null; at = at.getCause()) {
            text.append(at.getClass().getSimpleName()).append('(').append(at.getMessage())
                    .append(") ");
        }
        return text.toString();
    }

    static String state(BodySubscriber<?> subscriber) {
        var body = subscriber.getBody().toCompletableFuture();
        if (!body.isDone()) {
            return "not done";
        }
        if (body.isCancelled()) {
            return "cancelled";
        }
        try {
            Object value = body.join();
            return "value "
                    + (value instanceof byte[] bytes ? Arrays.toString(bytes) : "'" + value + "'");
        } catch (CompletionException failed) {
            return "failed " + chain(failed.getCause());
        }
    }

    static void complete(BodySubscriber<?> subscriber) {
        try {
            subscriber.onComplete();
            System.out.println("  returned, " + state(subscriber));
        } catch (Throwable thrown) {
            System.out.println("  threw " + chain(thrown));
        }
    }

    static void feed(BodySubscriber<?> subscriber, String... items) {
        subscriber.onSubscribe(new Quiet());
        for (String item : items) {
            byte[] bytes = item.getBytes(StandardCharsets.UTF_8);
            int half = bytes.length / 2;
            subscriber.onNext(List.of(ByteBuffer.wrap(bytes, 0, half),
                    ByteBuffer.allocate(0),
                    ByteBuffer.wrap(bytes, half, bytes.length - half).slice()));
        }
        subscriber.onNext(List.of());
    }

    /** Completed twice and failed late: the first outcome stays. */
    static void ends(String what, BodySubscriber<?> subscriber, String... items) {
        System.out.println("== " + what);
        feed(subscriber, items);
        System.out.println("  before, " + state(subscriber));
        complete(subscriber);
        complete(subscriber);
        subscriber.onError(new IllegalStateException("late"));
        System.out.println("  " + state(subscriber));
    }

    static void direct() {
        ends("bytes", BodySubscribers.ofByteArray(), "abc", "", "de");
        ends("bytes, empty", BodySubscribers.ofByteArray());
        ends("text", BodySubscribers.ofString(StandardCharsets.UTF_8), "gr\u00fc", "\u00df");
        ends("text, latin 1", BodySubscribers.ofString(StandardCharsets.ISO_8859_1), "\u00fc");
        ends("text, empty", BodySubscribers.ofString(StandardCharsets.UTF_16));
        ends("text, own charset", BodySubscribers.ofString(new Odd(null)), "abc");
        ends("mapped bytes", BodySubscribers.mapping(BodySubscribers.ofByteArray(),
                b -> b.length), "abc");
        ends("mapped twice", BodySubscribers.mapping(BodySubscribers.mapping(
                BodySubscribers.ofString(StandardCharsets.UTF_8), String::length), n -> n + 1),
                "abc");
        ends("mapper throws", BodySubscribers.mapping(BodySubscribers.ofByteArray(), b -> {
            throw new IllegalStateException("map");
        }), "abc");

        System.out.println("== cancelled first");
        var cancelled = BodySubscribers.ofString(new Odd(null));
        feed(cancelled, "abc");
        cancelled.getBody().toCompletableFuture().cancel(false);
        complete(cancelled);

        System.out.println("== failed first");
        var failed = BodySubscribers.ofString(new Odd(null));
        feed(failed, "abc");
        failed.onError(new IllegalStateException("first"));
        complete(failed);
    }

    static final Throwable[] THROWN = {new IllegalStateException("dec"), new AssertionError("dec")};

    static void throwing(boolean after) {
        for (Throwable thrown : THROWN) {
            System.out.println("== the decoder throws " + thrown.getClass().getSimpleName());
            var subscriber = BodySubscribers.ofString(new Odd(thrown));
            feed(subscriber, "abc");
            complete(subscriber);
            if (after) {
                System.out.println("  " + state(subscriber));
                        complete(subscriber);
                        System.out.println("  " + state(subscriber));
            }
        }
    }

    static void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) {
                        return;
                    }
                    head.append((char) c);
                }
                socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                        .getBytes(StandardCharsets.US_ASCII));
            }
        } catch (IOException ended) {
            // The client closed the connection.
        }
    }

    static <T> void send(HttpClient client, HttpRequest request, BodyHandler<T> handler)
            throws InterruptedException {
        try {
            System.out.println("  send = " + client.send(request, handler).body());
        } catch (IOException failed) {
            System.out.println("  send ! " + chain(failed));
        }
        try {
            var response = client.sendAsync(request, handler).get(10, TimeUnit.SECONDS);
            System.out.println("  async = " + response.body());
        } catch (Exception failed) {
            System.out.println("  async ! " + chain(failed.getCause()));
        }
    }

    static void sent() throws Exception {
        System.out.println("== through the client");
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread accept = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    Thread serving = new Thread(() -> serve(socket));
                    serving.setDaemon(true);
                    serving.start();
                }
            } catch (IOException closed) {
                // The server is done.
            }
        });
        accept.setDaemon(true);
        accept.start();
        try (HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).build()) {
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");
            HttpRequest request = HttpRequest.newBuilder(uri).build();
            for (Throwable thrown : THROWN) {
                send(client, request, info -> BodySubscribers.ofString(new Odd(thrown)));
                send(client, request, info -> BodySubscribers.mapping(
                        BodySubscribers.ofString(new Odd(thrown)), String::length));
            }
            send(client, request, info -> BodySubscribers.mapping(
                    BodySubscribers.ofByteArray(), b -> {
                        throw new IllegalStateException("map");
                    }));
            send(client, request, info -> BodySubscribers.ofString(StandardCharsets.UTF_8));
        }
        server.close();
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            throwing(true);
            return;
        }
        direct();
        throwing(false);
        sent();
    }
}
