import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.SynchronousQueue;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Writes past the stated length, by each {@code write}, and on responses without a body: what the
 * handler is told and what the client gets, also for a second request on the connection. With the
 * argument {@code waits} it runs the cases in which the JVM leaves the client waiting.
 */
public class HttpServerTooMany {
    enum How { ONE, ARRAY, RANGE }

    enum End { CAUGHT, CLOSED_EXCHANGE, UNCAUGHT }

    static final SynchronousQueue<String> TOLD = new SynchronousQueue<>();
    static volatile Case current;

    /** A response of status {@code code} and {@code length}, and writes of these sizes. */
    record Case(String method, int code, long length, How how, End end, int... sizes) {}

    static void write(OutputStream body, How how, int size) throws IOException {
        byte[] bytes = "abcdefghijkl".getBytes(StandardCharsets.US_ASCII);
        switch (how) {
            case ONE -> {
                for (int i = 0; i < size; i++) {
                    body.write(bytes[i]);
                }
            }
            case ARRAY -> body.write(java.util.Arrays.copyOf(bytes, size));
            case RANGE -> body.write(bytes, 1, size);
        }
    }

    static void handle(HttpExchange exchange) throws IOException {
        if (exchange.getRequestURI().getPath().equals("/next")) {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            return;
        }
        Case one = current;
        StringBuilder line = new StringBuilder();
        try {
            exchange.sendResponseHeaders(one.code, one.length);
            OutputStream body = exchange.getResponseBody();
            for (int size : one.sizes) {
                line.append(' ').append(size).append('=');
                try {
                    write(body, one.how, size);
                    line.append("ok");
                } catch (IOException refused) {
                    line.append(refused.getMessage());
                    if (one.end == End.UNCAUGHT) {
                        throw refused;
                    }
                }
            }
            if (one.end == End.CAUGHT) {
                try {
                    body.close();
                    line.append(" close=ok");
                } catch (IOException missing) {
                    line.append(" close=").append(missing.getMessage());
                }
            }
            exchange.close();
        } finally {
            try {
                TOLD.put(line.toString());
            } catch (InterruptedException interrupted) {
                throw new IOException(interrupted);
            }
        }
    }

    /** The next request is sent once the handler is done, on the connection if it is open. */
    static void run(int port, Case one) throws IOException, InterruptedException {
        current = one;
        String label = one.method + " " + one.code + " length " + one.length + " " + one.how + " "
                + one.end;
        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(3000);
            client.getOutputStream().write((one.method + " / HTTP/1.1\r\nHost: a\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            System.out.println(label + ":" + TOLD.take());
            StringBuilder all = new StringBuilder();
            try {
                client.getOutputStream().write(
                        "GET /next HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n"
                                .getBytes(StandardCharsets.US_ASCII));
            } catch (IOException gone) {
                // The connection ended with the first exchange.
            }
            try {
                for (int b; (b = client.getInputStream().read()) >= 0;) {
                    all.append((char) b);
                }
                all.append("<closed>");
            } catch (SocketTimeoutException waiting) {
                all.append("<waiting>");
            } catch (IOException reset) {
                all.append("<closed>");
            }
            System.out.println("  " + all.toString().replaceAll("Date: [^\r]*\r\n", "")
                    .replace("\r\n", "|"));
        }
    }

    public static void main(String[] args) throws Exception {
        Logger.getLogger("com.sun.net.httpserver").setLevel(Level.OFF);
        boolean waits = args.length > 0;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", HttpServerTooMany::handle);
        server.start();
        int port = server.getAddress().getPort();
        // One too many and many: at the start, in the middle, after the whole body of 5.
        int[][] complete = {{6, 5}, {10, 5}, {3, 3, 2}, {3, 7, 2}, {5, 1}, {5, 5}, {5, 0}};
        // What leaves bytes missing. One byte at a time, a long write fills the body first.
        int[][] missing = {{3}, {6}, {10}, {3, 3}, {3, 7}, {3, 3, 1}};
        int[][] bytewise = {{3}, {1, 1}};
        for (How how : How.values()) {
            for (End end : End.values()) {
                // The JVM leaves the client waiting when the handler catches close's failure.
                if (!waits) {
                    for (int[] sizes : complete) {
                        run(port, new Case("GET", 200, 5, how, end, sizes));
                    }
                }
                if (waits == (end == End.CAUGHT)) {
                    for (int[] sizes : how == How.ONE ? bytewise : missing) {
                        run(port, new Case("GET", 200, 5, how, end, sizes));
                    }
                }
            }
        }
        if (!waits) {
            for (How how : How.values()) {
                for (End end : End.values()) {
                    for (long length : new long[] {-1, 5}) {
                        run(port, new Case("HEAD", 200, length, how, end, 1, 6));
                        run(port, new Case("GET", 204, length, how, end, 1, 6));
                        run(port, new Case("GET", 304, length, how, end, 1, 6));
                    }
                    run(port, new Case("GET", 200, -1, how, end, 1, 6));
                }
            }
        }
        server.stop(0);
        System.exit(0);
    }
}
