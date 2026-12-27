import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Every body handler, subscriber and publisher of the first stage, a program's own ones, and
 * what each does when it fails.
 */
public class HttpClientBodies {
    static int port;

    static byte[] pattern(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i * 31 + i / 251);
        }
        return bytes;
    }

    static String line(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c < 0) {
                return null;
            }
            if (c == '\n') {
                return text.toString().trim();
            }
            text.append((char) c);
        }
    }

    static byte[] readBody(InputStream in, int length, boolean chunked) throws IOException {
        if (!chunked) {
            return in.readNBytes(length);
        }
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        while (true) {
            String size = line(in);
            if (size == null) {
                throw new IOException("cut");
            }
            int count = Integer.parseInt(size, 16);
            all.write(in.readNBytes(count));
            line(in);
            if (count == 0) {
                return all.toByteArray();
            }
        }
    }

    static void send(OutputStream out, String head, byte[] body) throws IOException {
        out.write(("HTTP/1.1 " + head + "\r\nContent-Length: " + body.length + "\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    /**
     * {@code /echo} answers with the request body, {@code /size/N} with N bytes, {@code /type/T}
     * with a text under that content type, {@code /chunks} in chunks, {@code /short} with less
     * than it promises.
     */
    static void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                String first = line(in);
                if (first == null) {
                    return;
                }
                int length = 0;
                boolean chunked = false;
                boolean expects = false;
                for (String field = line(in); !field.isEmpty(); field = line(in)) {
                    String lower = field.toLowerCase();
                    if (lower.startsWith("content-length:")) {
                        length = Integer.parseInt(field.substring(15).trim());
                    }
                    chunked |= lower.startsWith("transfer-encoding:");
                    expects |= lower.startsWith("expect:");
                }
                String path = first.split(" ")[1];
                if (path.equals("/refuse")) {
                    send(out, "417 No", new byte[0]);
                    return;
                }
                if (expects) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
                byte[] body = readBody(in, length, chunked);
                if (path.startsWith("/size/")) {
                    send(out, "200 OK", pattern(Integer.parseInt(path.substring(6))));
                } else if (path.startsWith("/type/")) {
                    String type = path.substring(6).replace("%20", " ").replace("%22", "\"");
                    send(out, "200 OK\r\nContent-Type: " + type,
                            "caf\u00e9".getBytes(type.contains("8859") ? StandardCharsets.ISO_8859_1
                                    : StandardCharsets.UTF_8));
                } else if (path.equals("/chunks")) {
                    out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                            .getBytes(StandardCharsets.ISO_8859_1));
                    for (String piece : new String[] {"one ", "two ", "three"}) {
                        out.write((Integer.toHexString(piece.length()) + "\r\n" + piece + "\r\n")
                                .getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                    out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                } else if (path.equals("/short")) {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabc"
                            .getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    return;
                } else {
                    send(out, "200 OK", body);
                }
            }
        } catch (IOException ended) {
            // The client closed the connection.
        }
    }

    static HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    static String summary(Object value) {
        if (value instanceof byte[] bytes) {
            return bytes.length + " bytes, hash " + Arrays.hashCode(bytes);
        }
        return String.valueOf(value);
    }

    static <T> void show(String what, HttpClient client, HttpRequest.Builder request,
            BodyHandler<T> handler) {
        String result;
        try {
            HttpResponse<T> response = client.send(request.build(), handler);
            result = response.statusCode() + " " + summary(response.body());
        } catch (Exception failed) {
            Throwable cause = failed.getCause();
            result = "! " + failed.getClass().getSimpleName()
                    + (cause == null ? "" : " of " + cause.getClass().getSimpleName());
        }
        System.out.println(what + ": " + result);
    }

    static String read(InputStream in) {
        try {
            StringBuilder text = new StringBuilder();
            text.append(in.read()).append(' ').append(in.read(new byte[0])).append(' ');
            byte[] some = new byte[100];
            in.readNBytes(some, 0, 100);
            text.append(Arrays.hashCode(some)).append(' ').append(in.skip(1000)).append(' ');
            ByteArrayOutputStream rest = new ByteArrayOutputStream();
            text.append(in.transferTo(rest)).append(' ').append(Arrays.hashCode(rest.toByteArray()));
            text.append(' ').append(in.read()).append(' ').append(in.available());
            in.close();
            in.close();
            try {
                in.read();
            } catch (IOException closed) {
                text.append(" then ").append(closed.getMessage());
            }
            return text.toString();
        } catch (IOException failed) {
            return "! " + failed.getMessage();
        }
    }

    /** A program's subscriber around a library one, asking for one item at a time. */
    static final class Slow<T> implements BodySubscriber<T> {
        private final BodySubscriber<T> to;
        private final String fault;
        private Flow.Subscription subscription;
        int items;

        Slow(BodySubscriber<T> to, String fault) {
            this.to = to;
            this.fault = fault;
        }

        private void fail(String where) {
            if (fault.equals(where)) {
                throw new IllegalStateException(where);
            }
        }

        @Override
        public CompletionStage<T> getBody() {
            fail("getBody");
            if (fault.equals("null body")) {
                return null;
            }
            if (fault.equals("failed body")) {
                return CompletableFuture.failedFuture(new ArithmeticException("body"));
            }
            return to.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription given) {
            fail("onSubscribe");
            subscription = given;
            to.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {
                }

                @Override
                public void cancel() {
                }
            });
            given.request(fault.equals("request 0") ? 0 : 1);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            fail("onNext");
            items++;
            to.onNext(item);
            subscription.request(1);
        }

        @Override
        public void onError(Throwable thrown) {
            to.onError(thrown);
        }

        @Override
        public void onComplete() {
            fail("onComplete");
            to.onComplete();
        }
    }

    /** A publisher of the program's own that hands {@code pieces} out on another thread. */
    static BodyPublisher publisher(long length, String fault, String... pieces) {
        return new BodyPublisher() {
            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                if (fault.equals("subscribe")) {
                    throw new IllegalStateException("subscribe");
                }
                subscriber.onSubscribe(new Flow.Subscription() {
                    private int at;

                    @Override
                    public void request(long n) {
                        int next = at++;
                        Thread.ofVirtual().start(() -> {
                            if (next < pieces.length) {
                                subscriber.onNext(ByteBuffer.wrap(
                                        pieces[next].getBytes(StandardCharsets.UTF_8)));
                            } else if (next == pieces.length && fault.equals("onError")) {
                                subscriber.onError(new ArithmeticException("publisher"));
                            } else if (next == pieces.length) {
                                subscriber.onComplete();
                            }
                        });
                    }

                    @Override
                    public void cancel() {
                    }
                });
            }
        };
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
                System.out.println("accept ended");
            }
        });
        accept.setDaemon(true);
        accept.start();
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

        System.out.println("-- handlers");
        for (int size : new int[] {0, 1, 16384, 16385, 100_000, 1_000_000}) {
            show("bytes " + size, client, request("/size/" + size), BodyHandlers.ofByteArray());
        }
        show("chunks", client, request("/chunks"), BodyHandlers.ofString());
        for (String type : new String[] {"text/plain", "a/b;charset=iso-8859-1",
                "a/b;%20charset=%22ISO-8859-1%22", "a/b;charset=nothing", "a/b;charset%20=%20iso-8859-1",
                "a/b;CHARSET=ISO-8859-1", "a/b;Charset=iso-8859-1",
                "a/b;charset=ISO-8859-1;x=y", "a/b;x=y;%20charset=iso-8859-1",
                "a/b;charset=ISO-8859-1;", "a/b;charset=%22ISO-8859-1%22;x=y"}) {
            show(type, client, request("/type/" + type), BodyHandlers.ofString());
        }
        show("given charset", client, request("/type/a"),
                BodyHandlers.ofString(StandardCharsets.ISO_8859_1));
        show("discarding", client, request("/size/5000"), BodyHandlers.discarding());
        show("replacing", client, request("/size/5000"), BodyHandlers.replacing("instead"));
        show("replacing null", client, request("/size/5"), BodyHandlers.replacing(null));
        for (int size : new int[] {0, 5, 100_000}) {
            try (InputStream in = client.send(request("/size/" + size).build(),
                    BodyHandlers.ofInputStream()).body()) {
                System.out.println("stream " + size + ": " + read(in));
            }
        }
        try (InputStream in = client.send(request("/size/100000").build(),
                BodyHandlers.ofInputStream()).body()) {
            System.out.println("closed early: " + in.read());
            in.close();
        }
        show("after it", client, request("/size/3"), BodyHandlers.ofByteArray());
        try (InputStream in = client.send(request("/short").build(),
                BodyHandlers.ofInputStream()).body()) {
            System.out.println("short stream: " + (read(in).startsWith("!") ? "failed" : "read"));
        }
        for (BodyHandler<?> handler : List.of(BodyHandlers.ofString(), BodyHandlers.ofByteArray(),
                BodyHandlers.discarding(), BodyHandlers.replacing(1))) {
            show("short", client, request("/short"), handler);
        }

        System.out.println("-- subscribers");
        List<Slow<byte[]>> used = new ArrayList<>();
        show("one at a time", client, request("/size/100000"), info -> {
            Slow<byte[]> slow = new Slow<>(BodySubscribers.ofByteArray(), "");
            used.add(slow);
            return slow;
        });
        System.out.println("items more than one: " + (used.get(0).items > 1));
        show("subscriber strings", client, request("/chunks"),
                info -> BodySubscribers.ofString(StandardCharsets.UTF_8));
        show("subscriber discarding", client, request("/chunks"), info -> BodySubscribers.discarding());
        show("subscriber replacing", client, request("/chunks"),
                info -> BodySubscribers.replacing("r"));
        show("of info", client, request("/chunks"), info -> BodySubscribers.replacing(
                info.statusCode() + " " + info.version() + " " + info.headers().map()));
        for (String fault : new String[] {"onSubscribe", "getBody", "onNext", "onComplete",
                "failed body", "request 0"}) {
            show(fault, client, request("/size/10"),
                    info -> new Slow<>(BodySubscribers.ofByteArray(), fault));
            show("after " + fault, client, request("/size/2"), BodyHandlers.ofByteArray());
        }

        System.out.println("-- publishers");
        show("own, known", client, request("/echo").POST(publisher(6, "", "one", "two")),
                BodyHandlers.ofString());
        show("own, unknown", client, request("/echo").POST(publisher(-1, "", "one", "", "two")),
                BodyHandlers.ofString());
        show("own, empty", client, request("/echo").POST(publisher(0, "")), BodyHandlers.ofString());
        show("too few", client, request("/echo").POST(publisher(7, "", "one", "two")),
                BodyHandlers.ofString());
        show("too many", client, request("/echo").POST(publisher(5, "", "one", "two")),
                BodyHandlers.ofString());
        show("publisher error", client, request("/echo").POST(publisher(-1, "onError", "one")),
                BodyHandlers.ofString());
        show("publisher throws", client, request("/echo").POST(publisher(-1, "subscribe")),
                BodyHandlers.ofString());
        show("stream", client, request("/echo").POST(
                BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(pattern(100_000)))),
                BodyHandlers.ofByteArray());
        show("null stream", client, request("/echo").POST(BodyPublishers.ofInputStream(() -> null)),
                BodyHandlers.ofString());
        show("stream fails", client, request("/echo").POST(BodyPublishers.ofInputStream(
                () -> new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("no bytes here");
                    }
                })), BodyHandlers.ofString());
        show("large", client, request("/echo").PUT(BodyPublishers.ofByteArray(pattern(1_000_000))),
                BodyHandlers.ofByteArray());
        show("arrays", client, request("/echo").POST(BodyPublishers.ofByteArrays(
                List.of(pattern(10), new byte[0], pattern(20000)))), BodyHandlers.ofByteArray());
        show("concat", client, request("/echo").POST(BodyPublishers.concat(
                BodyPublishers.ofString("a-"), publisher(1, "", "b"),
                BodyPublishers.ofString("-c"))), BodyHandlers.ofString());
        show("expect", client, request("/echo").expectContinue(true)
                .POST(BodyPublishers.ofString("expected")), BodyHandlers.ofString());
        show("expect refused", client, request("/refuse").expectContinue(true)
                .POST(BodyPublishers.ofString("expected")), BodyHandlers.ofString());
        show("after all", client, request("/size/4"), BodyHandlers.ofByteArray());
        client.close();
        System.out.println("closed " + client.isTerminated());
    }
}
