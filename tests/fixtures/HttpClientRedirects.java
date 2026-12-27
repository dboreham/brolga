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
 * Which answers are followed under each policy, with what method, body and fields, how a
 * {@code Location} is read, and where following ends.
 */
public class HttpClientRedirects {
    static int port, other;
    static final List<String> SEEN = Collections.synchronizedList(new ArrayList<>());
    static volatile String status = "302";
    static volatile String[] location = {"/t"};
    static boolean full;

    static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') b.append((char) c);
        return c < 0 && b.length() == 0 ? null : b.toString().trim();
    }

    static void serve(Socket s, String name) {
        try (s) {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            while (true) {
                String first = line(in);
                if (first == null) return;
                List<String> fields = new ArrayList<>();
                int length = 0;
                boolean chunked = false;
                for (String f = line(in); !f.isEmpty(); f = line(in)) {
                    String l = f.toLowerCase();
                    if (l.startsWith("content-length:")) length = Integer.parseInt(f.substring(15).trim());
                    if (l.startsWith("transfer-encoding:")) chunked = true;
                    if (!l.startsWith("user-agent")) fields.add(f);
                }
                String body = "";
                if (chunked) { StringBuilder b = new StringBuilder(); for (String x = line(in); x != null && !x.equals("0"); x = line(in)) b.append(line(in)); line(in); body = b.toString(); }
                else body = new String(in.readNBytes(length));
                String path = first.split(" ")[1];
                SEEN.add((name.isEmpty() ? "" : name + ":") + first.replace(" HTTP/1.1", "") + (body.isEmpty() ? "" : " [" + body + "]") + (full ? " " + fields : ""));
                if (path.startsWith("/r")) {
                    StringBuilder a = new StringBuilder("HTTP/1.1 " + status + " X\r\nContent-Length: 4\r\n");
                    for (String l : location) a.append("Location: ").append(l.replace("PORT", "" + port).replace("OTHER", "" + other)).append("\r\n");
                    out.write(a.append("\r\ngone").toString().getBytes(StandardCharsets.UTF_8));
                } else out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes());
                out.flush();
            }
        } catch (IOException e) { }
    }

    static int listen(String name) throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread accept = new Thread(() -> { try { while (true) { Socket s = server.accept(); Thread t = new Thread(() -> serve(s, name)); t.setDaemon(true); t.start(); } } catch (IOException e) { } });
        accept.setDaemon(true); accept.start();
        return server.getLocalPort();
    }

    static String clean(Object o) { return String.valueOf(o).replace("" + port, "PORT").replace("" + other, "OTHER"); }

    static String chain(Throwable e) {
        StringBuilder b = new StringBuilder();
        for (; e != null; e = e.getCause()) b.append(e.getClass().getSimpleName()).append('(').append(e.getMessage()).append(") ");
        return clean(b);
    }

    static URI uri(String p) { return URI.create("http://127.0.0.1:" + port + p); }

    static HttpClient client(HttpClient.Redirect r) { return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(r).build(); }

    static void ask(String what, HttpClient c, HttpRequest r) {
        SEEN.clear();
        String result;
        try {
            var a = c.send(r, BodyHandlers.ofString());
            StringBuilder prev = new StringBuilder();
            for (var p = a.previousResponse(); p.isPresent(); p = p.get().previousResponse()) prev.append(" <- ").append(p.get().statusCode()).append(" ").append(p.get().uri().getPath()).append(" body=").append(p.get().body()).append(" ").append(p.get().request().method());
            result = a.statusCode() + " " + a.body() + " uri=" + clean(a.uri()) + " req=" + a.request().method() + " " + clean(a.request().uri()) + prev;
        } catch (Throwable e) { result = "! " + chain(e); }
        System.out.println(what + " = " + result + " | " + clean(SEEN));
    }

    /** Where this client differs: TLS, no {@code Location}, and a URI with no host. */
    static void strict() {
        for (var policy : new HttpClient.Redirect[] {HttpClient.Redirect.NORMAL, HttpClient.Redirect.ALWAYS}) {
            status = "302";
            location = new String[] {"https://127.0.0.1:" + other + "/t"};
            ask(policy + " to https", client(policy), HttpRequest.newBuilder(uri("/r")).build());
            for (String l : new String[] {"http:/t", "http:t", "http:///t"}) {
                location = new String[] {l};
                ask(policy + " loc '" + l + "'", client(policy), HttpRequest.newBuilder(uri("/r")).build());
            }
            location = new String[0];
            ask(policy + " no location", client(policy), HttpRequest.newBuilder(uri("/r")).build());
        }
    }

    public static void main(String[] args) throws Exception {
        port = listen(""); other = listen("other");
        if (args.length > 0) {
            strict();
            return;
        }
        System.out.println("-- policy x status x method");
        for (var policy : HttpClient.Redirect.values()) {
            HttpClient c = client(policy);
            for (String s : new String[] {"300", "301", "302", "303", "304", "305", "306", "307", "308", "309", "399", "201"}) {
                status = s;
                for (String m : policy == HttpClient.Redirect.NORMAL ? new String[] {"GET", "POST", "PUT", "DELETE", "HEAD", "PATCH", "get", "post", "OPTIONS"} : new String[] {"GET", "POST"}) {
                    boolean body = m.equalsIgnoreCase("POST") || m.equals("PUT") || m.equals("PATCH");
                    ask(policy + " " + s + " " + m, c, HttpRequest.newBuilder(uri("/r")).method(m, body ? BodyPublishers.ofString("B") : BodyPublishers.noBody()).build());
                }
            }
        }
        status = "302";
        HttpClient c = client(HttpClient.Redirect.NORMAL);
        System.out.println("-- location");
        for (String l : new String[] {"t", "/t", "../t", "./t", "?q=2", "#f", "", "//127.0.0.1:OTHER/t", "http://127.0.0.1:OTHER/t", "HTTP://127.0.0.1:OTHER/t", "http://localhost:PORT/t", "/t#g", "/t a", "/t%20a", "/t\u00e9", "http://[bad", "ftp://x/t", "mailto:a@b", "http://u:p@127.0.0.1:PORT/t", "http://127.0.0.1:OTHER",
                "//", "/t?x=#"}) {
            location = new String[] {l};
            ask("loc '" + l + "'", c, HttpRequest.newBuilder(uri("/r/a/b?z=1#frag")).build());
        }
        location = new String[] {"/t", "/u"}; ask("two locations", c, HttpRequest.newBuilder(uri("/r")).build());
        status = "200"; location = new String[] {"/t"}; ask("200 with location", c, HttpRequest.newBuilder(uri("/r")).build()); status = "302";

        System.out.println("-- fields");
        full = true;
        System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
        for (String l : new String[] {"/t", "http://127.0.0.1:OTHER/t", "http://localhost:PORT/t", "http://127.0.0.1:PORT/t"}) {
            for (String s : new String[] {"302", "307"}) {
                status = s;
                location = new String[] {l};
                var b = HttpRequest.newBuilder(uri("/r")).POST(BodyPublishers.ofString("B"));
                for (String h : new String[] {"Authorization", "authorization", "Cookie", "Cookie2", "Proxy-Authorization", "Origin", "Referer", "X-Api-Key", "Content-Type", "Content-Encoding", "If-Match", "Accept", "WWW-Authenticate"}) b.header(h, "v");
                ask(s + " to " + l, c, b.build());
            }
        }
        full = false;
        System.out.println("-- limits");
        status = "302"; location = new String[] {"/r"};
        ask("loop", c, HttpRequest.newBuilder(uri("/r")).build());
        System.setProperty("jdk.httpclient.redirects.retrylimit", "2");
        ask("loop limit 2, same client", c, HttpRequest.newBuilder(uri("/r")).build());
        ask("loop limit 2, new client", client(HttpClient.Redirect.NORMAL), HttpRequest.newBuilder(uri("/r")).build());
        System.setProperty("jdk.httpclient.redirects.retrylimit", "0");
        ask("loop limit 0", client(HttpClient.Redirect.NORMAL), HttpRequest.newBuilder(uri("/r")).build());
        System.clearProperty("jdk.httpclient.redirects.retrylimit");

        System.out.println("-- bodies sent again, handlers");
        status = "307"; location = new String[] {"/t"};
        int[] subscribed = {0};
        var inner = BodyPublishers.ofString("own");
        HttpRequest.BodyPublisher own = new HttpRequest.BodyPublisher() {
            public long contentLength() { return 3; }
            public void subscribe(Flow.Subscriber<? super ByteBuffer> s) { if (subscribed[0]++ == 0) inner.subscribe(s); else { s.onSubscribe(new Flow.Subscription() { public void request(long n) { s.onError(new IllegalStateException("once")); } public void cancel() { } }); } }
        };
        // Whether the peer sees the second request before the body fails is timing.
        try {
            c.send(HttpRequest.newBuilder(uri("/r")).POST(own).build(), BodyHandlers.ofString());
            System.out.println("publisher once = answered");
        } catch (IOException e) {
            System.out.println("publisher once = ! " + chain(e));
        }
        Thread.sleep(300);
        int[] supplied = {0};
        ask("stream supplier", c, HttpRequest.newBuilder(uri("/r")).POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(("s" + ++supplied[0]).getBytes()))).build());
        ask("expect", c, HttpRequest.newBuilder(uri("/t")).expectContinue(false).build());
        int[] handled = {0};
        SEEN.clear();
        var a = c.send(HttpRequest.newBuilder(uri("/r")).build(), i -> { handled[0]++; return HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8); });
        System.out.println("handler calls " + handled[0] + " one connection " + a.connectionLabel().equals(a.previousResponse().get().connectionLabel()) + " " + clean(a.previousResponse().get()) + " | " + a.previousResponse().get().headers().map().keySet() + " " + clean(a));
        status = "302"; location = new String[] {"/t"};
        SEEN.clear();
        var never = client(HttpClient.Redirect.NEVER).send(HttpRequest.newBuilder(uri("/r")).build(), BodyHandlers.ofString());
        System.out.println("never " + never.statusCode() + " " + never.body() + " " + never.previousResponse().isPresent());
        System.out.println("accessor " + c.followRedirects() + " " + HttpClient.newHttpClient().followRedirects());
        try { HttpClient.newBuilder().followRedirects(null); } catch (NullPointerException e) { System.out.println("null policy NPE"); }
    }
}
