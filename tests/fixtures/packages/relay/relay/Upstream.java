package relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * The stub upstream. It writes its port and a port that refuses to a file, then serves one
 * connection on a thread until it is killed.
 */
public final class Upstream {
    static final String ITEMS = items(12);
    /** The benchmark's reply, about 9 KB. */
    static final String MANY = items(100);

    static String items(int count) {
        StringBuilder out = new StringBuilder("{ \"items\" : [");
        for (int i = 0; i < count; i++) {
            out.append(i == 0 ? "" : ",\n ")
                    .append("{\"id\":").append(i)
                    .append(",\"name\":\"item \\\"").append(i).append("\\\" \\u00e9\\t€\"")
                    .append(",\"price\":").append(i * 7 % 10).append(".1")
                    .append(",\"tags\":[\"").append(i % 2 == 0 ? "even" : "odd").append("\",\"all\"]")
                    .append(",\"active\":").append(i % 5 != 0).append(",\"note\":null}");
        }
        return out.append("]}").toString();
    }

    /** Set once a request for {@code /held} is here, and once it may be answered. */
    private static final CountDownLatch HELD = new CountDownLatch(1);
    private static final CountDownLatch RELEASED = new CountDownLatch(1);

    public static void main(String[] args) throws IOException, InterruptedException {
        boolean log = args.length < 2;
        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 1024, loopback);
                // The near port of an open connection stays taken and refuses. One that is only bound
                // refuses on Linux, but on macOS a connect to it waits about 8 seconds and gives up.
                ServerSocket other = new ServerSocket(0, 1, loopback);
                Socket refusing = new Socket(loopback, other.getLocalPort());
                // Listening and never accepting: it takes a connection and reads nothing.
                ServerSocket deaf = new ServerSocket()) {
            deaf.setReceiveBufferSize(4096);
            deaf.bind(new InetSocketAddress(loopback, 0));
            Files.writeString(Path.of(args[0]),
                    server.getLocalPort() + " "
                    + refusing.getLocalPort() + " " + deaf.getLocalPort() + "\n");
            for (int connection = 1; ; connection++) {
                Socket socket = server.accept();
                int number = connection;
                Thread.ofPlatform().start(() -> {
                    try (socket) {
                        socket.setTcpNoDelay(true);
                        serve(socket, number, log);
                    } catch (IOException | HttpError ignored) {
                        // The relay gave the connection up.
                    } catch (InterruptedException impossible) {
                        throw new AssertionError(impossible);
                    }
                });
            }
        }
    }

    private static void serve(Socket socket, int connection, boolean log)
            throws IOException, InterruptedException, HttpError {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        HttpReader reader = new HttpReader(false, 1 << 21);
        byte[] chunk = new byte[4096];
        while (true) {
            Message request = reader.next();
            if (request == null) {
                int got = in.read(chunk);
                if (got < 0) {
                    return;
                }
                reader.add(chunk, 0, got);
                continue;
            }
            if (log) {
                System.out.println("connection " + connection + ": " + request.first + " "
                        + request.second + " " + request.headers + " "
                        + new String(request.body, StandardCharsets.UTF_8));
                System.out.flush();
            }
            int query = request.second.indexOf('?');
            String path = query < 0 ? request.second : request.second.substring(0, query);
            switch (path) {
                case "/items" -> send(out, "200 OK", "application/json", ITEMS);
                case "/many" -> send(out, "200 OK", "application/json", MANY);
                case "/chunked" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                            + "Transfer-Encoding: chunked\r\n\r\n");
                    byte[] body = ITEMS.getBytes(StandardCharsets.UTF_8);
                    for (int at = 0; at < body.length; at += 97) {
                        int size = Math.min(97, body.length - at);
                        text(out, Integer.toHexString(size) + ";n=1\r\n");
                        out.write(body, at, size);
                        text(out, "\r\n");
                        Thread.sleep(1);
                    }
                    text(out, "0\r\nX-Trailer: t\r\n\r\n");
                }
                case "/pieces" -> {
                    String all = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                            + "Content-Length: " + ITEMS.getBytes(StandardCharsets.UTF_8).length
                            + "\r\n\r\n" + ITEMS;
                    byte[] bytes = all.getBytes(StandardCharsets.UTF_8);
                    for (int at = 0; at < bytes.length; at += 31) {
                        out.write(bytes, at, Math.min(31, bytes.length - at));
                        Thread.sleep(2);
                    }
                }
                case "/never" -> {
                    while (in.read(chunk) >= 0) {
                        // Silent until the relay gives up.
                    }
                    return;
                }
                case "/held" -> {
                    HELD.countDown();
                    RELEASED.await();
                    send(out, "200 OK", "text/plain", "released");
                }
                case "/arrived" -> {
                    HELD.await();
                    send(out, "200 OK", "text/plain", "one is held");
                }
                case "/release" -> {
                    RELEASED.countDown();
                    send(out, "200 OK", "text/plain", "releasing");
                }
                case "/empty" -> text(out, "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");
                case "/chunked-empty" -> text(out,
                        "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n");
                case "/none" -> text(out, "HTTP/1.1 204 No Content\r\n\r\n");
                case "/unchanged" -> text(out, "HTTP/1.1 304 Not Modified\r\n\r\n");
                case "/interim" -> {
                    text(out, "HTTP/1.1 100 Continue\r\n\r\n"
                            + "HTTP/1.1 103 Early Hints\r\nLink: </a>\r\n\r\n");
                    send(out, "200 OK", "text/plain", "after two interim ones");
                }
                case "/old" -> {
                    text(out, "HTTP/1.0 200 OK\r\n\r\nold and to the end");
                    return;
                }
                case "/extra" -> text(out,
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nokleft over");
                case "/both" -> text(out, "HTTP/1.1 200 OK\r\nContent-Length: 1\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n0\r\n\r\n");
                case "/bad-length" -> text(out,
                        "HTTP/1.1 200 OK\r\nContent-Length: x\r\n\r\n");
                case "/bad-chunk" -> text(out,
                        "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n");
                case "/too-large" -> text(out,
                        "HTTP/1.1 200 OK\r\nContent-Length: 999999999\r\n\r\n");
                case "/cut-head" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Le");
                    return;
                }
                case "/cut-chunk" -> {
                    text(out, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n9\r\nfour");
                    return;
                }
                case "/cut-trailer" -> {
                    text(out, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\nX: y");
                    return;
                }
                case "/reset" -> {
                    socket.setSoLinger(true, 0);
                    return;
                }
                case "/cut-reset" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nonly this");
                    socket.setSoLinger(true, 0);
                    return;
                }
                case "/stall" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nonly this");
                    while (in.read(chunk) >= 0) {
                        // Silent until the relay gives up.
                    }
                    return;
                }
                case "/short" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nonly this");
                    return;
                }
                case "/odd" -> out.write(Walk.oddReply(request.second.substring(query + 1))
                        .getBytes(StandardCharsets.ISO_8859_1));
                case "/no-reason" -> text(out, "HTTP/1.1 200 \r\nContent-Length: 0\r\n\r\n");
                case "/no-space" -> text(out, "HTTP/1.1 200\r\nContent-Length: 0\r\n\r\n");
                case "/old-chunked" -> text(out,
                        "HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n");
                case "/trickle-head" -> {
                    trickle(out, "HTTP/1.1 200 OK\r\nX: ");
                    return;
                }
                case "/trickle-body" -> {
                    trickle(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n");
                    return;
                }
                case "/drop" -> {
                    return;
                }
                case "/closing" -> {
                    send(out, "200 OK", "text/plain", "then closed");
                    return;
                }
                case "/until-close" -> {
                    text(out, "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                            + "Connection: close\r\n\r\nto the end");
                    return;
                }
                case "/big" -> send(out, "200 OK", "text/plain", "0123456789abcdef".repeat(1 << 20));
                case "/bad" -> send(out, "200 OK", "application/json", "{\"items\":[1,");
                case "/garbage" -> {
                    text(out, "HELLO\r\n\r\n");
                    return;
                }
                case "/echo" -> send(out, "200 OK", "application/octet-stream",
                        new String(request.body, StandardCharsets.UTF_8));
                default -> send(out, "404 Not Found", "text/plain", "no such thing");
            }
        }
    }

    /** Sends {@code start}, then a byte every 100 ms for six seconds. */
    private static void trickle(OutputStream out, String start)
            throws IOException, InterruptedException {
        text(out, start);
        for (int i = 0; i < 60; i++) {
            Thread.sleep(100);
            text(out, "a");
        }
    }

    private static void text(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(OutputStream out, String status, String type, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: "
                + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[head.length + bytes.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(bytes, 0, all, head.length, bytes.length);
        out.write(all);
    }
}
