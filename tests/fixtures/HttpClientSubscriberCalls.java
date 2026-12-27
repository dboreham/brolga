import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * One call of a program's subscriber at a time, compared with the JVM, where the library holds
 * items back for it: {@code onNext} that runs on the program's thread and blocks while the
 * subscription or the client fails the body, and one that throws there.
 */
public class HttpClientSubscriberCalls {
    static final class Sub<T> implements Flow.Subscriber<T> {
        final List<String> log = new CopyOnWriteArrayList<>();
        final CountDownLatch first = new CountDownLatch(1);
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch over = new CountDownLatch(1);
        volatile Flow.Subscription from;
        volatile boolean inside;
        int items;
        final boolean fails;

        Sub(boolean fails) {
            this.fails = fails;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            from = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(T item) {
            inside = true;
            int number = ++items;
            log.add("next " + number);
            if (number == 2 && !fails) {
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    log.add("interrupted");
                }
                log.add("next " + number + " returns");
            }
            inside = false;
            first.countDown();
            if (number == 2 && fails) {
                throw new IllegalStateException("thrown by onNext");
            }
        }

        private void end(String what) {
            log.add(what + (inside ? " during onNext" : ""));
            over.countDown();
        }

        @Override
        public void onError(Throwable thrown) {
            end("error " + thrown.getClass().getSimpleName() + " " + thrown.getMessage());
        }

        @Override
        public void onComplete() {
            end("complete");
        }
    }

    static ServerSocket serve() throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread.ofPlatform().daemon().start(() -> {
            while (true) {
                try {
                    Socket socket = server.accept();
                    Thread.ofPlatform().daemon().start(() -> {
                        try (socket) {
                            InputStream in = socket.getInputStream();
                            int last = 0;
                            for (int c; (c = in.read()) >= 0; ) {
                                if (c == '\n' && last == '\n') break;
                                if (c != '\r') last = c;
                            }
                            socket.getOutputStream().write(
                                    "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\na\nb\nc\n"
                                            .getBytes(StandardCharsets.US_ASCII));
                            in.read();
                        } catch (IOException ended) {
                            // The client has left.
                        }
                    });
                } catch (IOException closed) {
                    return;
                }
            }
        });
        return server;
    }

    static void run(String kind, String action) throws Exception {
        try (ServerSocket server = serve()) {
            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            Sub<Object> sub = new Sub<>(action.equals("throws"));
            @SuppressWarnings("unchecked")
            Sub<List<ByteBuffer>> bytes = (Sub<List<ByteBuffer>>) (Sub<?>) sub;
            BodyHandler<?> handler = kind.equals("lines")
                    ? BodyHandlers.fromLineSubscriber(sub)
                    : BodyHandlers.buffering(BodyHandlers.fromSubscriber(bytes), 2);
            client.sendAsync(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + server.getLocalPort() + "/")).build(), handler);
            sub.first.await(20, TimeUnit.SECONDS);
            // The second item is held back by now, so this request hands it out on its own thread.
            Thread.sleep(300);
            String[] thrown = {""};
            Thread program = Thread.ofPlatform().daemon().start(() -> {
                try {
                    sub.from.request(1);
                } catch (RuntimeException out) {
                    thrown[0] = ", request threw " + out.getMessage();
                }
            });
            if (!action.equals("throws")) {
                sub.entered.await(20, TimeUnit.SECONDS);
                Thread other = Thread.ofPlatform().daemon().start(() -> {
                    if (action.equals("request(0)")) {
                        sub.from.request(0);
                    } else {
                        client.shutdownNow();
                    }
                });
                other.join(5000);
                Thread.sleep(300);
                sub.release.countDown();
            }
            program.join(5000);
            sub.over.await(5, TimeUnit.SECONDS);
            System.out.println(kind + ", " + action + ": " + sub.log + thrown[0]);
            client.shutdownNow();
        }
    }

    public static void main(String[] args) throws Exception {
        run("buffering", "request(0)");
        run("buffering", "shutdownNow");
        run("lines", "shutdownNow");
        run("buffering", "throws");
        System.exit(0);
    }
}
