import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.sun.net.httpserver.HttpServer;

/**
 * A request head and a chunked body give the same answer however they arrive: whole, cut in two at
 * a position, or byte by byte. With the argument {@code strict} it sends the heads with faults
 * and those around each limit, which this server refuses in its own way.
 *
 * <p>Faults in a request line, a header field and the final empty line are cut at every position,
 * the other cases at every third and on both sides of what they test. The variable
 * {@code HTTP_CUT_STEP} multiplies both steps.
 */
public class HttpServerPieces {
    static int port;
    static final int STEP = Integer.parseInt(System.getenv().getOrDefault("HTTP_CUT_STEP", "1"));
    static final ExecutorService CLIENTS = Executors.newFixedThreadPool(8);
    /** Prints one case each, in the order they were started. */
    static final List<Callable> PENDING = new ArrayList<>();

    interface Callable {
        void print() throws Exception;
    }

    static final String HEAD = "GET /echo?q=1 HTTP/1.1\r\nHost: example\r\nX-One: alpha beta gamma\r\n"
            + "X-Two:\t  spaced value \t\r\nX-High: caf\u00e9 \u0080\u00ff\r\nX-Empty:\r\n"
            + "X-Long: 0123456789012345678901234567890123456789\r\n\r\n";
    static final String CHUNKED = "POST /echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
            + "5;e=\"q r\"\r\nhello\r\n6\r\n world\r\n0;z\r\nX-T: 1\r\nX-U: two words\r\n\r\n";
    static final String FOLDED = "GET /echo HTTP/1.1\r\nHost: example\r\nX-Fold: one\r\n two\r\n"
            + "X-After: b\r\n\r\n";
    static final String PLAIN_CHUNKS = CHUNKED.replace("X-T: 1\r\nX-U: two words\r\n", "");

    /** Sends the pieces that end at {@code cuts}, then the rest, and ends the sending side. */
    static String answer(String request, int... cuts) throws Exception {
        byte[] bytes = request.getBytes(StandardCharsets.ISO_8859_1);
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(60_000);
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
                socket.shutdownOutput();
            } catch (IOException gaveUp) {
                // The server ended the connection while it was still being sent to.
            }
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try {
                InputStream in = socket.getInputStream();
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) > 0;) {
                    all.write(buffer, 0, n);
                }
            } catch (SocketTimeoutException hang) {
                throw hang;
            } catch (IOException reset) {
                // As good as closed.
            }
            return summary(all.toString(StandardCharsets.ISO_8859_1));
        }
    }

    /** The status line and the body, which names what was refused or what the handler saw. */
    static String summary(String answer) {
        if (answer.isEmpty()) {
            return "closed without an answer";
        }
        int body = answer.indexOf("\r\n\r\n");
        return answer.substring(0, answer.indexOf('\r')) + " | "
                + answer.substring(body + 4).replace("\r", "\\r").replace("\n", "\\n");
    }

    static String shortened(String text) {
        return text.length() <= 400 ? text
                : text.substring(0, 200) + "...[" + text.length() + "]..." + text.substring(text.length() - 100);
    }

    /**
     * Starts a case: the answer to the whole request, and how many cuts get another. It cuts at
     * each {@code stride}th position and around {@code near}. Byte by byte goes up to
     * {@code single}, past which a refusal is already decided.
     */
    static void cuts(String label, String request, int single, int stride, int... near) {
        TreeSet<Integer> at = new TreeSet<>();
        for (int cut = 1; cut < request.length(); cut += stride) {
            at.add(cut);
        }
        for (int place : near) {
            for (int cut = place - 1; cut <= place + 1; cut++) {
                if (cut > 0 && cut < request.length()) {
                    at.add(cut);
                }
            }
        }
        // A slow run, which has a larger step, sends three bytes at a time to stay inside the time limit.
        int size = STEP == 1 ? 1 : 3;
        int[] each = new int[Math.min(single, request.length() - 1) / size];
        for (int i = 0; i < each.length; i++) {
            each[i] = (i + 1) * size;
        }
        Future<String> whole = CLIENTS.submit(() -> answer(request));
        Future<String> bytewise = CLIENTS.submit(() -> answer(request, each));
        List<Future<String>> answers = new ArrayList<>();
        for (int cut : at) {
            answers.add(CLIENTS.submit(() -> answer(request, cut)));
        }
        PENDING.add(() -> {
            String expected = whole.get();
            System.out.println(label + " -> " + shortened(expected));
            int differ = 0;
            int i = 0;
            for (int cut : at) {
                String got = answers.get(i++).get();
                if (!got.equals(expected) && differ++ == 0) {
                    System.out.println("  differs cut at " + cut + ": " + shortened(got));
                }
            }
            if (!bytewise.get().equals(expected)) {
                System.out.println("  differs byte by byte: " + shortened(bytewise.get()));
                differ++;
            }
            System.out.println("  cuts that differ: " + differ);
        });
    }

    /** A case cut at every position, or with a larger step still around {@code near}. */
    static void everyCut(String label, String request, int single, int... near) {
        cuts(label, request, single, STEP, near);
    }

    /** A case cut at every third position and around {@code near}. */
    static void someCuts(String label, String request, int single, int... near) {
        cuts(label, request, single, 3 * STEP, near);
    }

    /** Prints the cases started, which the server has to outlive. */
    static void finish(HttpServer server) throws Exception {
        for (Callable pending : PENDING) {
            pending.print();
        }
        PENDING.clear();
        server.stop(0);
    }

    static String with(String text, int at, char c) {
        return text.substring(0, at) + c + text.substring(at + 1);
    }

    static String named(char c) {
        return switch (c) {
            case '\n' -> "LF";
            case '\r' -> "CR";
            default -> "0x" + Integer.toHexString(c);
        };
    }

    /** The first, a middle and the last byte of the line that starts at {@code start}. */
    static int[] places(String text, int start) {
        int end = text.indexOf("\r\n", start);
        return new int[] {start, (start + end) / 2, end - 1};
    }

    static HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", e -> {
            byte[] body = e.getRequestBody().readAllBytes();
            byte[] text = (e.getRequestMethod() + " " + e.getRequestURI() + " "
                    + new TreeMap<>(e.getRequestHeaders()) + " body="
                    + new String(body, StandardCharsets.ISO_8859_1))
                    .getBytes(StandardCharsets.ISO_8859_1);
            e.sendResponseHeaders(200, text.length);
            e.getResponseBody().write(text);
            e.close();
        });
        server.createContext("/size", e -> {
            int size = 0;
            for (var values : e.getRequestHeaders().values()) {
                for (String value : values) {
                    size += value.length();
                }
            }
            byte[] text = ("values " + size).getBytes();
            e.sendResponseHeaders(200, text.length);
            e.getResponseBody().write(text);
            e.close();
        });
        server.start();
        port = server.getAddress().getPort();
        return server;
    }

    static void wellFormed() throws Exception {
        HttpServer server = server();
        everyCut("a head", HEAD, HEAD.length());
        everyCut("two empty lines first", "\r\n\r\n" + HEAD, HEAD.length() + 4);
        everyCut("a chunked body", PLAIN_CHUNKS, PLAIN_CHUNKS.length());
        String big = "GET /size HTTP/1.1\r\nHost: x\r\nX: " + "a".repeat(20_000) + "\r\nY: b\r\n\r\n";
        for (Callable pending : PENDING) {
            pending.print();
        }
        PENDING.clear();
        System.out.println("longer than one read -> " + answer(big));
        System.out.println("longer than one read, cut -> " + answer(big, 4095, 4096, 4097, 8192));
        server.stop(0);
    }

    static void faults() throws Exception {
        HttpServer server = server();
        int field = HEAD.indexOf("X-One");
        for (char c : new char[] {'\n', '\r', '\u0001'}) {
            for (int start : new int[] {0, field}) {
                for (int at : places(HEAD, start)) {
                    everyCut(named(c) + " at " + at, with(HEAD, at, c), at + 2, at);
                }
            }
        }
        // The final empty line is a carriage return and a line feed.
        int last = HEAD.length() - 2;
        everyCut("LF for the last CR", with(HEAD, last, '\n'), HEAD.length(), last);
        everyCut("0x1 for the last CR", with(HEAD, last, '\u0001'), HEAD.length(), last);
        everyCut("CR for the last LF", with(HEAD, last + 1, '\r'), HEAD.length(), last + 1);
        everyCut("0x1 for the last LF", with(HEAD, last + 1, '\u0001'), HEAD.length(), last + 1);
        int fold = FOLDED.indexOf(" two");
        someCuts("a folded line", FOLDED, FOLDED.length(), fold);
        for (char c : new char[] {'\n', '\r', '\u0001'}) {
            for (int at : places(FOLDED, fold)) {
                someCuts(named(c) + " at " + (at - fold) + " of a folded line", with(FOLDED, at, c),
                        at + 2, at);
            }
        }
        for (char c : new char[] {'\0', '\u007f', '\u001f'}) {
            someCuts(named(c) + " in a value", with(HEAD, field + 9, c), field + 11, field + 9);
        }
        // Two faults: the one that is met first is named.
        char[][] pairs = {{'\u0001', '\n'}, {'\n', '\u0001'}, {'\u0001', '\r'}, {'\r', '\u0001'},
                {'\r', '\n'}, {'\n', '\r'}};
        int next = HEAD.indexOf("X-Two");
        for (char[] pair : pairs) {
            String label = named(pair[0]) + " then " + named(pair[1]);
            someCuts(label + " in one line", with(with(HEAD, field + 2, pair[0]), field + 12, pair[1]),
                    field + 14, field + 2, field + 12);
            someCuts(label + " a line later", with(with(HEAD, field + 2, pair[0]), next + 8, pair[1]),
                    next + 10, field + 2, next + 8);
        }
        someCuts("a bad request line, then LF", with(with(HEAD, 3, '_'), field, '\n'), field + 1,
                field);
        // Closed: the head stops at each of these.
        for (int start : new int[] {0, field, HEAD.length() - 2}) {
            int end = HEAD.indexOf("\r\n", start);
            for (int length : new int[] {start + 1, (start + end) / 2 + 1, end + 1}) {
                someCuts("closed after " + length, HEAD.substring(0, length), length, length - 1);
            }
        }
        someCuts("closed after a control character", with(HEAD, 2, '\u0001').substring(0, 10), 10, 2);

        someCuts("a chunked body with trailers", CHUNKED, CHUNKED.length());
        int size = CHUNKED.indexOf("5;");
        int trailer = CHUNKED.indexOf("X-U");
        for (char c : new char[] {'\n', '\r', '\u0001'}) {
            for (int start : new int[] {size, trailer}) {
                for (int at : places(CHUNKED, start)) {
                    someCuts("chunked, " + named(c) + " at " + at, with(CHUNKED, at, c), at + 2, at);
                }
            }
            int after = CHUNKED.indexOf("hello") + 5;
            // In place of the CR, and for a CR in place of the LF.
            int at = c == '\r' ? after + 1 : after;
            someCuts("chunked, " + named(c) + " after the data", with(CHUNKED, at, c), at + 2, at);
        }
        for (int length : new int[] {size + 1, size + 6, trailer + 4, CHUNKED.length() - 1}) {
            someCuts("chunked, closed after " + length, CHUNKED.substring(0, length), length,
                    length - 1);
        }
        finish(server);
    }

    static final String START = "GET /size HTTP/1.1\r\nHost: x\r\n";

    /** A head whose lines count {@code total}: each its own length and 32, the empty one too. */
    static String counting(int total) {
        int fixed = "GET /size HTTP/1.1".length() + "Host: x".length() + "X: ".length() + 4 * 32;
        return START + "X: " + "a".repeat(total - fixed) + "\r\n\r\n";
    }

    static void limits() throws Exception {
        System.setProperty("sun.net.httpserver.maxReqHeaderSize", "220");
        HttpServer server = server();
        System.clearProperty("sun.net.httpserver.maxReqHeaderSize");

        for (int total = 218; total <= 221; total++) {
            String head = counting(total);
            someCuts("a head counting " + total, head, head.length(), head.length() - 4);
        }
        // How many characters of a third line the limit leaves room for.
        int room = 220 - 3 * 32 - "GET /size HTTP/1.1".length() - "Host: x".length();
        String line = "X: " + "a".repeat(room + 8);
        for (int at = room - 2; at <= room + 1; at++) {
            for (char c : new char[] {'\n', '\r', '\u0001', 'b'}) {
                String head = START + with(line, at, c) + "\r\n\r\n";
                someCuts(named(c) + " at " + (at - room) + " of the room", head, head.length(),
                        START.length() + at);
            }
        }
        someCuts("a line without end", START + "a".repeat(200), 200, START.length() + room);
        String chunked = "POST /echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n";
        // A trailer line counts for its length and 32, and the empty line must fit after it.
        for (int length = 187; length <= 189; length++) {
            String sent = chunked + "T: " + "a".repeat(length - 3) + "\r\n\r\n";
            someCuts("a trailer line of " + length, sent, 300, sent.length() - 4);
        }
        finish(server);

        System.setProperty("sun.net.httpserver.maxReqHeaders", "5");
        server = server();
        System.clearProperty("sun.net.httpserver.maxReqHeaders");
        for (int fields = 4; fields <= 6; fields++) {
            someCuts(fields + " fields", START + "a: b\r\n".repeat(fields - 1) + "\r\n", 100);
            someCuts(fields + " trailer fields", chunked + "a: b\r\n".repeat(fields) + "\r\n", 300);
        }
        finish(server);

        server = server();
        String body = "POST /echo HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n";
        for (int length = 4095; length <= 4097; length++) {
            String head = body + "1;" + "e".repeat(length - 2) + "\r\nz\r\n0\r\n\r\n";
            System.out.println("a chunk line of " + length + " -> " + shortened(answer(head)));
            System.out.println("  in pieces -> " + shortened(answer(head, body.length() + 1, body.length() + 4000)));
        }
        server.stop(0);
    }

    /** All connections together may hold 32 MiB beyond the 16 KiB each has of its own. */
    static void sharedAllowance() throws Exception {
        System.setProperty("sun.net.httpserver.maxReqHeaderSize", "100000000");
        HttpServer server = server();
        System.clearProperty("sun.net.httpserver.maxReqHeaderSize");
        int most = 16 * 1024 + 32 * 1024 * 1024;
        // The end of a line is not held, so these are the bytes of the three lines.
        int fixed = "GET /size HTTP/1.1".length() + "Host: x".length() + "X: ".length();
        for (int held = most - 1; held <= most + 1; held++) {
            System.out.println(held - most + " from the allowance -> "
                    + answer(START + "X: " + "a".repeat(held - fixed) + "\r\n\r\n"));
        }
        server.stop(0);
    }

    /** A head that keeps coming a byte at a time still has to be whole in time. */
    static void slow() throws Exception {
        System.setProperty("sun.net.httpserver.maxReqTime", "1");
        HttpServer server = server();
        System.clearProperty("sun.net.httpserver.maxReqTime");
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(60_000);
            long start = System.nanoTime();
            int sent = 0;
            try {
                while (sent < HEAD.length() - 1 && System.nanoTime() - start < 3_000_000_000L) {
                    socket.getOutputStream().write(HEAD.charAt(sent++));
                    Thread.sleep(50);
                }
            } catch (IOException gaveUp) {
                // Closed while it was still sending.
            }
            int got;
            try {
                got = socket.getInputStream().read();
            } catch (SocketTimeoutException hang) {
                throw hang;
            } catch (IOException reset) {
                got = -1;
            }
            System.out.println("a head still coming after its time ends " + (got < 0));
        }
        server.stop(0);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            wellFormed();
        } else {
            faults();
            limits();
            if (!"no".equals(System.getenv("HTTP_LARGE_HEADS"))) {
                sharedAllowance();
            }
            slow();
        }
        CLIENTS.shutdown();
        System.out.println("done");
    }
}
