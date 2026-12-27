import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** How the client reads canned answers: status lines, fields, framing and bodies that end early. */
public class HttpClientAnswers {
    static int port;
    static volatile byte[] answer;
    static volatile boolean keepOpen;
    static final List<String> SEEN = new CopyOnWriteArrayList<>();

    static String escaped(Object value) {
        StringBuilder text = new StringBuilder();
        for (char c : String.valueOf(value).toCharArray()) {
            if (c == '\r') {
                text.append("\\r");
            } else if (c == '\n') {
                text.append("\\n");
            } else if (c < 32 || c > 126) {
                text.append('<').append((int) c).append('>');
            } else {
                text.append(c);
            }
        }
        return text.length() > 300 ? text.substring(0, 300) + "..." + text.length()
                : text.toString();
    }

    static boolean head(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            int c = in.read();
            if (c < 0) {
                return false;
            }
            head.append((char) c);
        }
        return true;
    }

    static void serve(Socket socket) {
        try (socket) {
            if (!head(socket.getInputStream())) {
                return;
            }
            SEEN.add("request");
            socket.getOutputStream().write(answer);
            socket.getOutputStream().flush();
            if (keepOpen) {
                head(socket.getInputStream());
            }
        } catch (IOException ignored) {
            SEEN.add("reset");
        }
    }

    static void heading(String text) {
        if (!strict) {
            System.out.println("-- " + text);
        }
    }

    static void ask(String what, String wire, String method) {
        ask(what, wire.getBytes(StandardCharsets.ISO_8859_1), method, false);
    }

    /** Cases run natively only, against the expected file: framing that could be read two ways. */
    static final Set<String> STRICT = Set.of("status HTTP/1.1 2000 OK", "status HTTP/1.1<9>200 OK",
            "bare CR field", "no colon", "empty name", "colon name", "cl neg", "cl plus",
            "cl junk", "cl empty", "cl huge", "cl twice differ", "cl list", "cl folded",
            "te folded", "chunked ext trailer", "chunked + cl", "te gzip", "te gzip, chunked",
            "te identity", "te 1.0", "chunk bad size", "chunk neg size", "chunk bare LF");
    static boolean strict;

    static void ask(String what, byte[] wire, String method, boolean open) {
        if (STRICT.contains(what) != strict) {
            return;
        }
        answer = wire;
        keepOpen = open;
        SEEN.clear();
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        String result;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                    .timeout(Duration.ofSeconds(120)) // GC stress on a busy machine needs long
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> response = client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.ISO_8859_1));
            result = "-> " + response.statusCode() + " " + response.version() + " "
                    + escaped(response.headers().map()) + " [" + escaped(response.body()) + "]";
        } catch (Exception failed) {
            // The kind of failure is compared; the messages name each library's own parts.
            result = "! " + failed.getClass().getSimpleName();
        }
        long sends = SEEN.stream().filter("request"::equals).count();
        System.out.println(what + " " + result + (sends > 1 ? " sends=" + sends : ""));
        client.shutdownNow();
    }

    public static void main(String[] args) throws Exception {
        strict = args.length > 0;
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
                SEEN.add("closed");
            }
        });
        accept.setDaemon(true);
        accept.start();
        String ok = "HTTP/1.1 200 OK\r\n", cl = "Content-Length: 2\r\n\r\nhi";
        heading("status line");
        for (String line : new String[] {"HTTP/1.1 200 OK", "HTTP/1.1 200 ", "HTTP/1.1 200", "HTTP/1.0 200 OK", "HTTP/1.2 200 OK", "HTTP/2.0 200 OK", "HTTP/0.9 200 OK", "http/1.1 200 OK", "HTTP/1.1  200 OK", "HTTP/1.1 20 OK", "HTTP/1.1 2000 OK", "HTTP/1.1 099 x", "HTTP/1.1 999 x", "HTTP/1.1 abc OK", "HTTP/1.1 +20 OK", "HTTP/1.1\t200 OK", " HTTP/1.1 200 OK", "ICY 200 OK", "HTTP/1.1 200 O\u0001K", "HTTP/11 200 OK", "HTTP/1.1 600 x"}) {
            ask("status " + escaped(line), line + "\r\n" + cl, "GET");
        }
        ask("leading empty line", "\r\n" + ok + cl, "GET");
        ask("bare LF all", "HTTP/1.1 200 OK\nContent-Length: 2\n\nhi", "GET");
        ask("bare LF field", ok + "A: 1\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("bare CR field", ok + "A: 1\rB: 2\r\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("nothing", "", "GET");
        ask("nothing POST", "", "POST");
        ask("half status", "HTTP/1.1 2", "GET");
        ask("half fields", ok + "A: 1\r\n", "GET");
        heading("fields");
        ask("repeated", ok + "X-A: 1\r\nx-a: 2\r\nX-a: 3, 4\r\n" + cl, "GET");
        ask("spaces", ok + "X-A:   v  w \t \r\nX-B:\r\n" + cl, "GET");
        ask("folded", ok + "X-A: 1\r\n  2\r\n\t3\r\n" + cl, "GET");
        ask("folded first", ok + " X-A: 1\r\n" + cl, "GET");
        ask("space before colon", ok + "X-A : 1\r\n" + cl, "GET");
        ask("space in name", ok + "X A: 1\r\n" + cl, "GET");
        ask("no colon", ok + "garbage\r\n" + cl, "GET");
        ask("empty name", ok + ": 1\r\n" + cl, "GET");
        ask("latin1 value", ok + "X-A: caf\u00e9\r\n" + cl, "GET");
        ask("control value", ok + "X-A: a\u0001b\r\n" + cl, "GET");
        ask("nul value", ok + "X-A: a\0b\r\n" + cl, "GET");
        ask("nonascii name", ok + "X-\u00e9: 1\r\n" + cl, "GET");
        ask("colon name", ok + ":status: 1\r\n" + cl, "GET");
        ask("huge 300k", ok + "X-A: " + "a".repeat(300_000) + "\r\n" + cl, "GET");
        ask("huge 400k", ok + "X-A: " + "a".repeat(400_000) + "\r\n" + cl, "GET");
        ask("many 5000", ok + "a: 1\r\n".repeat(5000) + cl, "GET");
        ask("many 20000", ok + "a: 1\r\n".repeat(20000) + cl, "GET");
        heading("framing");
        ask("cl short body", ok + "Content-Length: 10\r\n\r\nhi", "GET");
        ask("cl long body", ok + "Content-Length: 1\r\n\r\nhi", "GET");
        ask("cl none close", ok + "\r\nall of it", "GET");
        ask("cl 0", ok + "Content-Length: 0\r\n\r\n", "GET");
        ask("cl neg", ok + "Content-Length: -1\r\n\r\nhi", "GET");
        ask("cl plus", ok + "Content-Length: +2\r\n\r\nhi", "GET");
        ask("cl junk", ok + "Content-Length: 2x\r\n\r\nhi", "GET");
        ask("cl empty", ok + "Content-Length:\r\n\r\nhi", "GET");
        ask("cl huge", ok + "Content-Length: 99999999999999999999\r\n\r\nhi", "GET");
        ask("cl twice same", ok + "Content-Length: 2\r\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("cl twice differ", ok + "Content-Length: 2\r\nContent-Length: 1\r\n\r\nhi", "GET");
        ask("cl list", ok + "Content-Length: 2, 2\r\n\r\nhi", "GET");
        ask("cl folded", ok + "Content-Length:\r\n 2\r\n\r\nhi", "GET");
        ask("te folded", ok + "Transfer-Encoding:\r\n chunked\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("chunked", ok + "Transfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("chunked upper", ok + "Transfer-Encoding: CHUNKED\r\n\r\nA\r\n0123456789\r\n0\r\n\r\n", "GET");
        ask("chunked ext trailer", ok + "Transfer-Encoding: chunked\r\n\r\n2;a=b\r\nhi\r\n0;c\r\nX-T: 1\r\n\r\n", "GET");
        ask("chunked + cl", ok + "Transfer-Encoding: chunked\r\nContent-Length: 1\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("te gzip", ok + "Transfer-Encoding: gzip\r\n\r\nhi", "GET");
        ask("te gzip, chunked", ok + "Transfer-Encoding: gzip, chunked\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("te identity", ok + "Transfer-Encoding: identity\r\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("te 1.0", "HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("chunk eof size", ok + "Transfer-Encoding: chunked\r\n\r\n", "GET");
        ask("chunk eof data", ok + "Transfer-Encoding: chunked\r\n\r\n5\r\nhi", "GET");
        ask("chunk eof no last", ok + "Transfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n", "GET");
        ask("chunk eof after zero", ok + "Transfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n0\r\n", "GET");
        ask("chunk bad size", ok + "Transfer-Encoding: chunked\r\n\r\nzz\r\nhi\r\n0\r\n\r\n", "GET");
        ask("chunk neg size", ok + "Transfer-Encoding: chunked\r\n\r\n-2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("chunk bare LF", ok + "Transfer-Encoding: chunked\r\n\r\n2\nhi\n0\n\n", "GET");
        ask("chunk no crlf after data", ok + "Transfer-Encoding: chunked\r\n\r\n2\r\nhiXX0\r\n\r\n", "GET");
        ask("chunk huge size", ok + "Transfer-Encoding: chunked\r\n\r\n100000000000000002\r\nhi\r\n0\r\n\r\n", "GET");
        heading("no body");
        ask("204", "HTTP/1.1 204 No\r\n\r\n", "GET");
        ask("204 with cl", "HTTP/1.1 204 No\r\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("204 with te", "HTTP/1.1 204 No\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n0\r\n\r\n", "GET");
        ask("304 with cl", "HTTP/1.1 304 NM\r\nContent-Length: 2\r\n\r\n", "GET");
        ask("304 no cl open", "HTTP/1.1 304 NM\r\n\r\n".getBytes(), "GET", true);
        ask("205 with cl", "HTTP/1.1 205 R\r\nContent-Length: 2\r\n\r\nhi", "GET");
        ask("head with cl", ok + "Content-Length: 20\r\n\r\n", "HEAD");
        ask("head chunked", ok + "Transfer-Encoding: chunked\r\n\r\n", "HEAD");
        ask("head bare", (ok + "\r\n").getBytes(), "HEAD", true);
        heading("interim");
        ask("100 then 200", "HTTP/1.1 100 Continue\r\n\r\n" + ok + cl, "GET");
        ask("102 103 then 200", "HTTP/1.1 102 P\r\n\r\nHTTP/1.1 103 E\r\nLink: x\r\n\r\n" + ok + cl, "GET");
        ask("8 interims", "HTTP/1.1 100 C\r\n\r\n".repeat(8) + ok + cl, "GET");
        ask("9 interims", "HTTP/1.1 100 C\r\n\r\n".repeat(9) + ok + cl, "GET");
        ask("100 with cl", "HTTP/1.1 100 C\r\nContent-Length: 2\r\n\r\n" + ok + cl, "GET");
        ask("101 unasked", "HTTP/1.1 101 S\r\nUpgrade: x\r\nConnection: upgrade\r\n\r\nstuff", "GET");
        ask("101 open", "HTTP/1.1 101 S\r\nUpgrade: x\r\nConnection: upgrade\r\n\r\n".getBytes(), "GET", true);
        ask("interim then eof", "HTTP/1.1 100 C\r\n\r\n", "GET");
        ask("401 no challenge", "HTTP/1.1 401 U\r\n" + cl, "GET");
        ask("407", "HTTP/1.1 407 P\r\nProxy-Authenticate: Basic realm=\"x\"\r\n" + cl, "GET");
        ask("503 retry-after", "HTTP/1.1 503 U\r\nRetry-After: 0\r\n" + cl, "GET");
        heading("extra");
        ask("bytes after body kept", (ok + "Content-Length: 2\r\n\r\nhiEXTRA").getBytes(), "GET", true);
    }
}
