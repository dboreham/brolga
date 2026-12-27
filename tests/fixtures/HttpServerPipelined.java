import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.sun.net.httpserver.HttpServer;

/**
 * Several requests on one connection, cut at every position and byte by byte. The bodies hold the
 * text of a request, so a request that ends at the wrong byte answers with "GET /evil". The
 * variable {@code HTTP_CUT_STEP} sets how far apart the cuts are.
 */
public class HttpServerPipelined {
    static int port;
    static final int STEP = Integer.parseInt(System.getenv().getOrDefault("HTTP_CUT_STEP", "1"));
    static final String EVIL = "GET /evil HTTP/1.1\r\nHost: x\r\n\r\n";
    static final String LAST = "GET /last HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n";
    static final String UNREAD = "POST /unread HTTP/1.1\r\nHost: x\r\nContent-Length: " + EVIL.length()
            + "\r\n\r\n" + EVIL;
    static final String CHUNKS = "Host: x\r\nTransfer-Encoding: chunked\r\n\r\n"
            + Integer.toHexString(EVIL.length()) + ";a=\"b\"\r\n" + EVIL + "\r\n0\r\nX-T: 1\r\nX-U: 2\r\n\r\n";
    static final String EXPECT = "POST /echo HTTP/1.1\r\nHost: x\r\nExpect: 100-continue\r\n"
            + "Content-Length: 3\r\n\r\nabc";

    static String answer(byte[] bytes, int... cuts) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(120_000);
            socket.setTcpNoDelay(true);
            try {
                OutputStream out = socket.getOutputStream();
                int from = 0;
                for (int cut : cuts) {
                    out.write(bytes, from, cut - from);
                    from = cut;
                    Thread.sleep(1);
                }
                out.write(bytes, from, bytes.length - from);
            } catch (IOException gaveUp) {
                // The server ended the connection first.
            }
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            String end = "";
            try {
                InputStream in = socket.getInputStream();
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) > 0;) {
                    all.write(buffer, 0, n);
                }
            } catch (IOException failed) {
                end = " | " + failed.getMessage();
            }
            StringBuilder kept = new StringBuilder();
            for (String line : all.toString(StandardCharsets.ISO_8859_1).split("\r?\n")) {
                if (line.startsWith("HTTP/") || line.startsWith("[") || line.startsWith("<")) {
                    kept.append(kept.length() == 0 ? "" : " | ").append(line);
                }
            }
            return kept + end;
        }
    }

    static void cut(String label, String request) throws Exception {
        byte[] bytes = request.getBytes(StandardCharsets.ISO_8859_1);
        String whole = answer(bytes);
        System.out.println(label + " -> " + whole);
        List<int[]> ways = new ArrayList<>();
        for (int i = 1; i < bytes.length; i += STEP) {
            ways.add(new int[] {i});
            if (i + 1 < bytes.length) {
                ways.add(new int[] {i, i + 1});
            }
        }
        int[] each = new int[bytes.length - 1];
        for (int i = 0; i < each.length; i++) {
            each[i] = i + 1;
        }
        ways.add(each);
        int differ = 0;
        for (int[] way : ways) {
            String got = answer(bytes, way);
            if (!got.equals(whole) && differ++ == 0) {
                System.out.println("  differs at " + way[0] + " of " + way.length + " cuts: " + got);
            }
        }
        System.out.println("  ways that differ: " + differ);
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", e -> {
            boolean reads = !e.getRequestURI().getPath().equals("/unread");
            String body = reads
                    ? new String(e.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1) : "";
            byte[] text = ("[" + e.getRequestMethod() + " " + e.getRequestURI() + " " + body.length()
                    + (body.equals(EVIL) ? " evil inside" : "") + "]\n")
                    .getBytes(StandardCharsets.ISO_8859_1);
            e.sendResponseHeaders(200, text.length);
            e.getResponseBody().write(text);
            e.close();
        });
        server.start();
        port = server.getAddress().getPort();

        cut("read and unread bodies", UNREAD + "POST /echo HTTP/1.1\r\n" + CHUNKS
                + "POST /unread HTTP/1.1\r\n" + CHUNKS + EXPECT + LAST);
        cut("a bad second head", UNREAD + "GET /two HTTP/1.1\nHost: x\r\n\r\n" + LAST);
        cut("a bad chunk line", "POST /echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "1\r\na\n0\r\n\r\n" + LAST);
        cut("a bad trailer", "POST /echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "0\r\nX T: 1\r\n\r\n" + LAST);
        server.stop(0);
        System.out.println("done");
    }
}
