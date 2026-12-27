import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * The bytes a request is sent as, for every method, body publisher and header rule, what the
 * builders refuse, and what the objects built give and print.
 */
public class HttpClientRequests {
    static int port;
    static final BlockingQueue<String> SEEN = new LinkedBlockingQueue<>();

    static String esc(Object o) {
        StringBuilder b = new StringBuilder();
        for (char c : String.valueOf(o).toCharArray()) {
            if (c == '\r') b.append("\\r"); else if (c == '\n') b.append("\\n");
            else if (c < 32 || c > 126) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
        }
        return b.toString().replace(":" + port, ":PORT");
    }

    static void show(String what, Callable<Object> c) {
        try { System.out.println(what + " = " + esc(c.call())); }
        catch (Throwable e) { System.out.println(what + " ! " + e.getClass().getSimpleName() + (e instanceof NullPointerException ? "" : ": " + esc(e.getMessage()))); }
    }

    /** Reads one head and its body, answers 200, and keeps the connection. */
    static void serve(Socket s) {
        try (s) {
            s.setSoTimeout(120_000);
            InputStream in = s.getInputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) { int c = in.read(); if (c < 0) return; head.append((char) c); }
                String h = head.toString().toLowerCase();
                StringBuilder body = new StringBuilder();
                if (h.contains("transfer-encoding: chunked")) {
                    while (!body.toString().endsWith("0\r\n\r\n")) { int c = in.read(); if (c < 0) break; body.append((char) c); }
                } else if (h.contains("content-length: ")) {
                    int at = h.indexOf("content-length: ") + 16;
                    int n = Integer.parseInt(h.substring(at, h.indexOf('\r', at)));
                    body.append(new String(in.readNBytes(n), StandardCharsets.ISO_8859_1));
                }
                SEEN.add(head.toString() + body);
                s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes());
            }
        } catch (IOException broken) { SEEN.add("(peer: " + broken.getMessage() + ")"); }
    }

    static HttpClient client;
    static URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }
    static HttpRequest.Builder to(String path) { return HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(60)); }

    /** Waits until what a failed request sent has arrived, and drops it. */
    static void quiet() {
        try { while (SEEN.poll(300, TimeUnit.MILLISECONDS) != null) { } } catch (InterruptedException e) { throw new IllegalStateException(e); }
    }

    static void sent(String what, Callable<HttpRequest> r) {
        try {
            HttpResponse<String> a = client.send(r.call(), BodyHandlers.ofString());
            System.out.println(what + " -> " + esc(SEEN.poll(30, TimeUnit.SECONDS)));
        } catch (Throwable e) { System.out.println(what + " ! " + e.getClass().getName() + ": " + esc(e.getMessage()).replaceAll("SocketTube\\(\\d+\\) \\[[^]]*\\] ", "")); quiet(); }
    }

    public static void main(String[] args) throws Exception {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        port = server.getLocalPort();
        Thread accept = new Thread(() -> { try { while (true) { Socket s = server.accept(); Thread t = new Thread(() -> serve(s)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        accept.setDaemon(true); accept.start();

        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        String v = args.length > 0 ? args[0] : "";
        sent("get", () -> to("/p").build());
        sent("empty path", () -> HttpRequest.newBuilder(uri("")).build());
        sent("query", () -> to("/a%20b?q=1&r=%2F#frag").build());
        sent("empty query", () -> to("/a?").build());
        sent("non-ascii path", () -> to("/\u00e9?\u00fc=\u20ac").build());
        sent("userinfo", () -> HttpRequest.newBuilder(URI.create("http://u:p@127.0.0.1:" + port + "/x")).build());
        sent("localhost name", () -> HttpRequest.newBuilder(URI.create("http://LocalHost:" + port + "/x")).build());
        sent("upper scheme", () -> HttpRequest.newBuilder(URI.create("HTTP://127.0.0.1:" + port + "/x")).build());
        sent("post string", () -> to("/p").POST(BodyPublishers.ofString("h\u00e9llo")).build());
        sent("post empty string", () -> to("/p").POST(BodyPublishers.ofString("")).build());
        sent("post noBody", () -> to("/p").POST(BodyPublishers.noBody()).build());
        sent("put noBody", () -> to("/p").PUT(BodyPublishers.noBody()).build());
        sent("delete", () -> to("/p").DELETE().build());
        sent("head", () -> to("/p").HEAD().build());
        sent("method PATCH bytes", () -> to("/p").method("PATCH", BodyPublishers.ofByteArray(new byte[] {65, 66, 67}, 1, 2)).build());
        sent("method GET with body", () -> to("/p").method("GET", BodyPublishers.ofString("x")).build());
        sent("method get lower", () -> to("/p").method("get", BodyPublishers.noBody()).build());
        sent("method OPTIONS", () -> to("/p").method("OPTIONS", BodyPublishers.noBody()).build());
        sent("stream body", () -> to("/p").POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream("streamed".getBytes()))).build());
        sent("empty stream body", () -> to("/p").POST(BodyPublishers.ofInputStream(() -> InputStream.nullInputStream())).build());
        sent("byte arrays", () -> to("/p").POST(BodyPublishers.ofByteArrays(List.of("ab".getBytes(), new byte[0], "cde".getBytes()))).build());
        sent("publisher with length", () -> to("/p").POST(BodyPublishers.fromPublisher(BodyPublishers.ofString("abc"), 3)).build());
        sent("publisher no length", () -> to("/p").POST(BodyPublishers.fromPublisher(BodyPublishers.ofString("abc"))).build());
        sent("publisher too short", () -> to("/p").POST(BodyPublishers.fromPublisher(BodyPublishers.ofString("abc"), 5)).build());
        sent("publisher too long", () -> to("/p").POST(BodyPublishers.fromPublisher(BodyPublishers.ofString("abc"), 2)).build());
        sent("stream supplier null", () -> to("/p").POST(BodyPublishers.ofInputStream(() -> null)).build());
        sent("stream throws", () -> to("/p").POST(BodyPublishers.ofInputStream(() -> new InputStream() { public int read() throws IOException { throw new IOException("boom"); } })).build());
        sent("supplier throws", () -> to("/p").POST(BodyPublishers.ofInputStream(() -> { throw new IllegalStateException("sup"); })).build());
        sent("headers order", () -> to("/p").header("Zeta", "1").header("alpha", "2").header("Zeta", "3").header("zeta", "4").header("Beta", "  spaced  ").header("Empty", "").build());
        sent("user agent", () -> to("/p").header("user-agent", "mine").header("Accept", "a/b").build());
        sent("setHeader", () -> to("/p").header("a", "1").header("A", "2").setHeader("a", "3").build());
        sent("latin1 value", () -> to("/p").header("x", "caf\u00e9").build());
        sent("tab value", () -> to("/p").header("x", "a\tb").build());
        sent("authorization", () -> to("/p").header("Authorization", "Basic zzz").header("Cookie", "a=b").header("Proxy-Authorization", "Basic cHc=").header("Proxy-Other", "o").build());
        sent("trailer etc", () -> to("/p").header("TE", "trailers").header("Keep-Alive", "300").header("Proxy-Connection", "x").header("HTTP2-Settings", "AA").build());


        System.out.println("-- refused");
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        for (String n : new String[] {"connection", "Content-Length", "EXPECT", "host", "upgrade", "date", "from", "via", "warning", "origin", "referer", "transfer-encoding", "", " a", "a b", "a:b", "a\r\n", "\u00e9", ":path"}) {
            show("header name " + esc(n), () -> { to("/").header(n, "v"); return "ok"; });
        }
        for (String x : new String[] {"", " ", "a\rb", "a\nb", "a\r\n b", "a\0b", "a\u0001b", "a\u007fb", "a\tb", "\u00e9", "\u0100", "\u20ac", " lead", "trail "}) {
            show("header value " + esc(x), () -> { to("/").header("n", x); return "ok"; });
        }
        show("header null name", () -> to("/").header(null, "v"));
        show("header null value", () -> to("/").header("a", null));
        show("headers odd", () -> to("/").headers("a"));
        show("headers none", () -> to("/").headers());
        show("headers null", () -> to("/").headers((String[]) null));
        show("headers restricted second", () -> { var b = to("/"); try { b.headers("a", "1", "host", "x"); } catch (Exception e) { return e.getMessage() + " then " + b.build().headers().map(); } return "ok"; });
        show("setHeader restricted", () -> to("/").setHeader("Host", "x"));
        for (String m : new String[] {"", "G T", "G\r", "CONNECT", "connect", "\u00e9", "a(b", "TRACE", "PRI"}) {
            show("method " + esc(m), () -> to("/").method(m, BodyPublishers.noBody()).build().method());
        }
        show("method null", () -> to("/").method(null, BodyPublishers.noBody()));
        show("method null publisher", () -> to("/").method("GET", null));
        show("POST null", () -> to("/").POST(null));
        for (String u : new String[] {"ftp://h/", "/relative", "http:opaque", "http:///nohost", "http://", "https://h/", "HtTp://h/", "ws://h/", "http://h:99999/", "http://h:0/", "http://[::1]/", "http://under_score/", "http://h:/"}) {
            show("uri " + u, () -> HttpRequest.newBuilder(URI.create(u)).build().uri());
            show("uri() " + u, () -> HttpRequest.newBuilder().uri(URI.create(u)).build().uri());
        }
        show("newBuilder null", () -> HttpRequest.newBuilder((URI) null));
        show("build no uri", () -> HttpRequest.newBuilder().build());
        show("timeout zero", () -> to("/").timeout(Duration.ZERO));
        show("timeout neg", () -> to("/").timeout(Duration.ofNanos(-1)));
        show("timeout null", () -> to("/").timeout(null));
        show("version null", () -> to("/").version(null));
        show("connectTimeout zero", () -> HttpClient.newBuilder().connectTimeout(Duration.ZERO));
        show("connectTimeout null", () -> HttpClient.newBuilder().connectTimeout(null));
        show("priority 0", () -> HttpClient.newBuilder().priority(0));
        show("priority 257", () -> HttpClient.newBuilder().priority(257));
        for (String b : new String[] {"executor", "version"}) {
            show("builder null " + b, () -> { var x = HttpClient.newBuilder(); switch (b) {
                case "executor" -> x.executor(null); default -> x.version(null); } return "ok"; });
        }
        show("send null", () -> client.send(null, BodyHandlers.ofString()));
        show("send null handler", () -> client.send(to("/").build(), null));

        System.out.println("-- objects");
        HttpRequest r = to("/o").header("B", "1").header("a", "2").header("b", "3").build(), same = to("/o").header("b", "1").header("A", "2").header("B", "3").build();
        show("toString", () -> r.toString());
        show("toString post", () -> to("/o").POST(BodyPublishers.noBody()).build().toString());
        show("headers map", () -> r.headers().map());
        show("headers toString tail", () -> r.headers().toString().replaceAll("@[0-9a-f]+", "@H"));
        show("equals", () -> r.equals(same) + " " + (r.hashCode() == same.hashCode()) + " " + r.equals(null) + r.equals("x"));
        show("unequal order", () -> r.equals(to("/o").header("b", "3").header("a", "2").header("b", "1").build()));
        show("unequal version", () -> to("/o").build().equals(to("/o").version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(1)).expectContinue(true).build()));
        show("method default", () -> HttpRequest.newBuilder(uri("/")).build().method() + HttpRequest.newBuilder(uri("/")).build().bodyPublisher() + HttpRequest.newBuilder(uri("/")).build().timeout() + HttpRequest.newBuilder(uri("/")).build().version() + HttpRequest.newBuilder(uri("/")).build().expectContinue());
        show("GET after POST", () -> { var x = to("/").POST(BodyPublishers.ofString("a")).GET().build(); return x.method() + x.bodyPublisher().isPresent(); });
        show("copy", () -> { var x = to("/c").header("a", "1"); var y = x.copy().header("a", "2"); return x.build().headers().map() + " " + y.build().headers().map(); });
        show("copy no uri", () -> HttpRequest.newBuilder().copy().uri(uri("/")).build().method());
        show("filter", () -> HttpRequest.newBuilder(r, (n, val) -> !n.equalsIgnoreCase("b")).build().headers().map());
        show("filter sees", () -> { var seen = new ArrayList<String>(); HttpRequest.newBuilder(r, (n, val) -> seen.add(n + "=" + val)); return seen; });
        show("filter null", () -> HttpRequest.newBuilder(r, null));
        show("seed all", () -> { var s = to("/s").method("PATCH", BodyPublishers.ofString("z")).timeout(Duration.ofSeconds(3)).expectContinue(true).version(HttpClient.Version.HTTP_1_1).build(); var x = HttpRequest.newBuilder(s, (a, b) -> true).build(); return x.method() + x.bodyPublisher().map(p -> p.contentLength()) + x.timeout() + x.version() + x.expectContinue(); });
        show("headers list immutable", () -> { r.headers().map().get("a").add("x"); return "ok"; });
        show("headers map immutable", () -> { r.headers().map().put("z", List.of()); return "ok"; });
        show("allValues missing", () -> r.headers().allValues("zz"));
        show("allValues immutable", () -> { r.headers().allValues("zz").add("1"); return "ok"; });
        show("firstValue", () -> r.headers().firstValue("B") + " " + r.headers().firstValue("zz"));
        show("firstValue null", () -> r.headers().firstValue(null));
        show("allValues null", () -> r.headers().allValues(null));
        show("asLong", () -> r.headers().firstValueAsLong("B") + " " + r.headers().firstValueAsLong("zz"));
        for (String s : new String[] {"x", "", "+5", "-5", " 5", "9223372036854775808"}) {
            show("asLong " + s, () -> HttpHeaders.of(Map.of("a", List.of(s)), (a, b) -> true).firstValueAsLong("a"));
        }
        LinkedHashMap<String, List<String>> m = new LinkedHashMap<>();
        m.put(" Zed ", List.of(" v ", "\tw\t", "")); m.put("abc", List.of()); m.put("Mid", new ArrayList<>(List.of("1")));
        show("of", () -> HttpHeaders.of(m, (a, b) -> true).map());
        show("of toString", () -> HttpHeaders.of(m, (a, b) -> true).toString().replaceAll("@[0-9a-f]+", "@H"));
        show("of filter args", () -> { var seen = new ArrayList<String>(); HttpHeaders.of(m, (a, b) -> seen.add("[" + a + "]=[" + b + "]")); return seen; });
        show("of filtered", () -> HttpHeaders.of(m, (a, b) -> b.equals("w")).map());
        show("of equals", () -> HttpHeaders.of(Map.of("A", List.of("1")), (a, b) -> true).equals(HttpHeaders.of(Map.of("a", List.of("1")), (a, b) -> true)));
        show("of hash", () -> HttpHeaders.of(Map.of("A", List.of("1")), (a, b) -> true).hashCode() == HttpHeaders.of(Map.of("a", List.of("1")), (a, b) -> true).hashCode());
        show("of hash value", () -> HttpHeaders.of(Map.of("Ab", List.of("1", "2")), (a, b) -> true).hashCode());
        show("of dup", () -> {
            Map<String, List<String>> twice = new LinkedHashMap<>();
            twice.put("a", List.of("1"));
            twice.put("A", List.of("2"));
            return HttpHeaders.of(twice, (a, b) -> true).map();
        });
        show("of blank key", () -> HttpHeaders.of(Map.of(" ", List.of("1")), (a, b) -> true).map());
        show("of crlf", () -> HttpHeaders.of(Map.of("a\r\n", List.of("1\r\n2")), (a, b) -> true).map());
        show("of null map", () -> HttpHeaders.of(null, (a, b) -> true));
        show("of null filter", () -> HttpHeaders.of(Map.of(), null));
        System.out.println("-- publishers");
        show("length string", () -> BodyPublishers.ofString("h\u00e9").contentLength() + " " + BodyPublishers.ofString("h\u00e9", StandardCharsets.UTF_16).contentLength());
        show("length noBody", () -> BodyPublishers.noBody().contentLength());
        show("length stream", () -> BodyPublishers.ofInputStream(() -> null).contentLength());
        show("length arrays", () -> BodyPublishers.ofByteArrays(List.of(new byte[1])).contentLength());
        show("length from", () -> BodyPublishers.fromPublisher(BodyPublishers.ofString("abc")).contentLength());
        show("from zero", () -> BodyPublishers.fromPublisher(BodyPublishers.noBody(), 0));
        show("from null", () -> BodyPublishers.fromPublisher(null));
        show("range bad", () -> BodyPublishers.ofByteArray(new byte[2], 1, 2));
        show("string null", () -> BodyPublishers.ofString(null));
        show("charset null", () -> BodyPublishers.ofString("a", null));
        show("bytes null", () -> BodyPublishers.ofByteArray(null));
        show("supplier null", () -> BodyPublishers.ofInputStream(null));
        show("iterable null", () -> BodyPublishers.ofByteArrays(null));
        show("file missing", () -> BodyPublishers.ofFile(java.nio.file.Path.of("/no/such")));
        show("file dir", () -> BodyPublishers.ofFile(java.nio.file.Path.of("/tmp")).contentLength() > 0);
        show("concat empty", () -> BodyPublishers.concat().contentLength());
        var one = BodyPublishers.ofString("a");
        show("concat one same", () -> BodyPublishers.concat(one) == one);
        show("concat known", () -> BodyPublishers.concat(one, BodyPublishers.ofString("bc"), BodyPublishers.noBody()).contentLength());
        show("concat unknown", () -> BodyPublishers.concat(one, BodyPublishers.fromPublisher(one)).contentLength());
        show("concat overflow", () -> BodyPublishers.concat(BodyPublishers.fromPublisher(one, Long.MAX_VALUE), one).contentLength());
        show("concat null", () -> BodyPublishers.concat(one, null));
        show("concat null array", () -> BodyPublishers.concat((HttpRequest.BodyPublisher[]) null));
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        sent("concat sent", () -> to("/p").POST(BodyPublishers.concat(BodyPublishers.ofString("ab"), BodyPublishers.ofString("cd"))).build());
        System.out.println("-- client");
        HttpClient d = HttpClient.newHttpClient();
        show("defaults", () -> d.connectTimeout() + " " + d.version() + " " + d.executor());
        System.exit(0);
    }
}
