import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * {@code Proxy}, {@code ProxySelector} and its default, and which way a client's requests go. With
 * an argument, what a plain socket does once a selector is set.
 */
public class HttpClientProxy {
    static final List<String> SEEN = Collections.synchronizedList(new ArrayList<>());

    static ServerSocket peer(String name) throws Exception {
        ServerSocket s = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Socket c = s.accept();
                    Thread h = new Thread(() -> serve(name, c));
                    h.setDaemon(true);
                    h.start();
                } catch (IOException e) { return; }
            }
        });
        t.setDaemon(true);
        t.start();
        return s;
    }

    static void serve(String name, Socket c) {
        try (c) {
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
            String line;
            while ((line = in.readLine()) != null) {
                SEEN.add(name + ": " + line.replaceAll(":[0-9]{4,5}", ":P"));
                String f, path = line;
                while ((f = in.readLine()) != null && !f.isEmpty()) {
                    if (f.toLowerCase().startsWith("host") || f.toLowerCase().startsWith("proxy")) {
                        SEEN.add("  " + f.replaceAll(":[0-9]{4,5}", ":P"));
                    }
                }
                String reply = path.contains("/moved")
                        ? "HTTP/1.1 302 F\r\nLocation: " + next + "\r\nContent-Length: 0\r\n\r\n"
                        : path.contains("/auth") ? "HTTP/1.1 407 A\r\nProxy-Authenticate: Basic realm=x\r\nContent-Length: 0\r\n\r\n"
                        : "HTTP/1.1 200 OK\r\nContent-Length: " + name.length() + "\r\n\r\n" + name;
                c.getOutputStream().write(reply.getBytes());
            }
        } catch (IOException e) { }
    }

    static volatile String next = "/there";

    interface Body { Object run() throws Throwable; }

    static void show(String what, Body body) {
        SEEN.clear();
        String r;
        try { r = String.valueOf(body.run()); } catch (Throwable e) {
            // The words of a null pointer or a failed connection are each library's own.
            boolean worded = !(e instanceof NullPointerException) && e.getMessage() != null;
            r = "! " + e.getClass().getSimpleName() + (worded ? ": " + e.getMessage() : "");
        }
        System.out.println(what + " -> " + r.replaceAll(":[0-9]{4,5}", ":P") + (SEEN.isEmpty() ? "" : " " + SEEN));
    }

    static Thread caller;

    static class Sel extends ProxySelector {
        List<Proxy> answer;
        RuntimeException thrown;
        Sel(List<Proxy> a) { answer = a; }
        public List<Proxy> select(URI u) {
            SEEN.add("select " + u.toString().replaceAll(":[0-9]{4,5}", ":P") + " on caller "
                    + (Thread.currentThread() == caller));
            if (thrown != null) throw thrown;
            return answer;
        }
        public void connectFailed(URI u, SocketAddress a, IOException e) {
            SEEN.add("connectFailed " + u.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + a.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + e.getClass().getName());
        }
    }

    static Proxy http(SocketAddress a) { return new Proxy(Proxy.Type.HTTP, a); }

    static String get(HttpClient c, String url) throws Exception {
        HttpResponse<String> r = c.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).build(), BodyHandlers.ofString());
        return r.statusCode() + " " + r.body();
    }


    static void set(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    static void defaults(String... uris) {
        ProxySelector d = ProxySelector.getDefault();
        for (String u : uris) {
            show("select " + u, () -> d.select(URI.create(u)));
        }
    }

    static void proxies(InetSocketAddress a1, InetSocketAddress a2) {
        System.out.println("== Proxy");
        show("NO_PROXY", () -> Proxy.NO_PROXY + " " + Proxy.NO_PROXY.type() + " " + Proxy.NO_PROXY.address());
        show("values", () -> Arrays.toString(Proxy.Type.values()) + " " + Proxy.Type.valueOf("SOCKS"));
        Proxy one = http(a1);
        show("parts", () -> one.type() + " " + (one.address() == a1));
        show("toString", () -> one + " | " + new Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("h", 1)));
        show("direct type", () -> new Proxy(Proxy.Type.DIRECT, a1));
        show("null address", () -> new Proxy(Proxy.Type.HTTP, null));
        show("null type", () -> new Proxy(null, a1));
        show("other address", () -> new Proxy(Proxy.Type.HTTP, new SocketAddress() {
            public String toString() { return "mine"; }
        }));
        show("equals", () -> one.equals(http(a1)) + " " + one.equals(http(a2)) + " " + one.equals(null)
                + " " + one.equals(new Proxy(Proxy.Type.SOCKS, a1)) + " " + Proxy.NO_PROXY.equals(Proxy.NO_PROXY)
                + " " + (one.hashCode() == http(a1).hashCode()));
    }

    static void of(InetSocketAddress a1) {
        System.out.println("== ProxySelector.of");
        ProxySelector of = ProxySelector.of(a1);
        for (String u : new String[] {"http://h/", "https://h/", "HTTP://h/", "ftp://h/", "socket://h:1", "ws://h/", "/relative", "mailto:a@b", "http:opaque", "//h/p"}) {
            show("of " + u, () -> of.select(URI.create(u)));
        }
        show("of null uri", () -> of.select(null));
        show("of null address", () -> ProxySelector.of(null).select(URI.create("http://h/")));
        show("of unresolved", () -> ProxySelector.of(InetSocketAddress.createUnresolved("h", 1)).select(URI.create("http://h/")));
        show("list add", () -> of.select(URI.create("http://h/")).add(Proxy.NO_PROXY));
        show("connectFailed", () -> { of.connectFailed(URI.create("http://h/"), a1, new IOException()); return "returns"; });
        show("connectFailed no uri", () -> { of.connectFailed(null, a1, new IOException()); return "returns"; });
        show("connectFailed no address", () -> { of.connectFailed(URI.create("http://h/"), null, new IOException()); return "returns"; });
        show("connectFailed no error", () -> { of.connectFailed(URI.create("http://h/"), a1, null); return "returns"; });
        show("builder's", () -> HttpClient.Builder.NO_PROXY.select(URI.create("http://h/")));
    }

    static void properties() {
        System.out.println("== default selector");
        ProxySelector d = ProxySelector.getDefault();
        show("same", () -> d == ProxySelector.getDefault());
        defaults("http://h/", "https://h/", "ftp://h/", "socket://h:1", "ws://h/", "/relative", "mailto:a@b", "http:opaque", "//h/p", "http:///p");
        show("select null", () -> d.select(null));
        show("connectFailed null", () -> { d.connectFailed(null, null, null); return "returns"; });
        for (String kind : new String[] {"http.proxyHost", "https.proxyHost", "ftp.proxyHost", "socksProxyHost", "proxyHost"}) {
            set(kind, "hp");
            System.out.println("-- " + kind);
            defaults("http://h/", "HTTPS://h/", "ftp://h/", "socket://h:1", "gopher://h/", "http://localhost/");
            set(kind, "");
            defaults("http://h/");
            set(kind, null);
        }
        System.out.println("-- ports");
        set("http.proxyHost", "hp");
        for (String port : new String[] {"", "8", "x", "0", "0x10", "010", "+8", "-1", "65536", " 9"}) {
            set("http.proxyPort", port);
            set("proxyPort", null);
            defaults("http://h/");
            set("proxyPort", "77");
            defaults("http://h/");
        }
        set("proxyPort", "y");
        set("http.proxyPort", null);
        defaults("http://h/");
        set("proxyPort", null);
        set("https.proxyHost", "sp");
        set("https.proxyPort", "7");
        set("ftp.proxyHost", "fp");
        set("ftp.proxyPort", "6");
        defaults("https://h/", "ftp://h/", "http://h/");
        set("https.proxyPort", null);
        set("ftp.proxyPort", null);
        System.out.println("-- who is excluded");
        defaults("http://under_score/", "http://u@under_score:81/p", "http://:80/", "HTTP://H/");
        String[] hosts = {"a", "A", "a.", "w.example.ORG", "bz", "ab", "de", "d*e", "zfz", "localhost", "LocalHost", "localhost.", "a.localhost", "127.0.0.1", "127.1", "127.foo.example", "0.0.0.0", "0.foo", "[::1]", "[::]", "[0:0:0:0:0:0:0:1]", "[::ffff:127.0.0.1]", "192.0.2.1"};
        for (String list : new String[] {null, "a", "", "|", "*.EXAMPLE.org", "*.a|b*|C|d*e|*f*", "**", "*.", " a |b", "a,b", "a:80", "10.*"}) {
            set("http.nonProxyHosts", list);
            StringBuilder direct = new StringBuilder();
            for (String h : hosts) {
                if (d.select(URI.create("http://" + h + "/")).get(0) == Proxy.NO_PROXY) {
                    direct.append(' ').append(h);
                }
            }
            System.out.println("list " + list + " keeps direct:" + direct);
        }
        set("http.nonProxyHosts", "a");
        defaults("https://a/", "https://b/", "ftp://a/");
        set("ftp.nonProxyHosts", "b");
        defaults("ftp://a/", "ftp://b/");
        set("socksProxyHost", "sk");
        set("socksProxyPort", "5");
        defaults("http://h/", "http://a/", "https://b/", "socket://a:1", "socket://localhost:1");
        set("https.proxyHost", null);
        defaults("https://a/", "https://b/");
        set("socksNonProxyHosts", "q");
        defaults("socket://q:1", "socket://a:1", "https://q/");
        for (String port : new String[] {"", "x", "0", "70000"}) {
            set("socksProxyPort", port);
            defaults("socket://a:1");
        }
        for (String name : new String[] {"http.proxyHost", "ftp.proxyHost", "http.nonProxyHosts", "ftp.nonProxyHosts", "socksProxyHost", "socksProxyPort", "socksNonProxyHosts"}) {
            set(name, null);
        }
    }

    static HttpClient client(ProxySelector selector) {
        HttpClient.Builder builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
        return (selector == null ? builder : builder.proxy(selector)).build();
    }

    static String async(HttpClient c, String url) throws Exception {
        return c.sendAsync(HttpRequest.newBuilder(URI.create(url)).build(), BodyHandlers.ofString()).get().body();
    }

    public static void main(String[] args) throws Exception {
        caller = Thread.currentThread();
        ServerSocket origin = peer("origin"), one = peer("one"), two = peer("two");
        String url = "http://127.0.0.1:" + origin.getLocalPort() + "/x";
        InetSocketAddress a1 = new InetSocketAddress("127.0.0.1", one.getLocalPort());
        InetSocketAddress a2 = new InetSocketAddress("127.0.0.1", two.getLocalPort());
        // Bound and never listening, so it refuses for as long as the program runs.
        Socket held = new Socket();
        held.bind(new InetSocketAddress("127.0.0.1", 0));
        InetSocketAddress dead = new InetSocketAddress("127.0.0.1", held.getLocalPort());
        if (args.length > 0) {
            sockets(url, a1, origin.getLocalPort());
            System.exit(0);
        }
        proxies(a1, a2);
        of(a1);
        properties();
        clients(url, origin.getLocalPort(), a1, a2, dead);
        System.exit(0);
    }

    static void clients(String url, int originPort, InetSocketAddress a1, InetSocketAddress a2,
            InetSocketAddress dead) throws Exception {
        System.out.println("== the default a client takes");
        ProxySelector d = ProxySelector.getDefault();
        HttpClient before = client(null);
        Sel mine = new Sel(List.of(http(a1)));
        ProxySelector.setDefault(mine);
        show("getDefault mine", () -> ProxySelector.getDefault() == mine);
        HttpClient after = client(null);
        show("built before", () -> get(before, url));
        show("built after", () -> get(after, url));
        show("proxy() of default", () -> after.proxy());
        ProxySelector.setDefault(new Sel(List.of(http(a2))));
        show("built after, changed", () -> get(after, url));
        ProxySelector.setDefault(null);
        show("getDefault null", () -> ProxySelector.getDefault());
        show("built with no default", () -> get(client(null), url));
        ProxySelector.setDefault(d);

        System.out.println("== builder");
        show("null", () -> HttpClient.newBuilder().proxy(null));
        show("twice", () -> get(HttpClient.newBuilder().proxy(ProxySelector.of(a1)).proxy(ProxySelector.of(a2)).build(), url));
        set("http.proxyHost", "127.0.0.1");
        set("http.proxyPort", "" + a1.getPort());
        set("http.nonProxyHosts", "");
        show("property and NO_PROXY", () -> get(client(HttpClient.Builder.NO_PROXY), url));
        HttpClient late = client(null);
        show("property", () -> get(late, url));
        set("http.proxyPort", "" + a2.getPort());
        show("property changed", () -> get(late, url));
        set("http.proxyHost", null);
        show("property cleared", () -> get(late, url));
        set("http.proxyPort", "-1");
        set("http.proxyHost", "127.0.0.1");
        show("property out of range", () -> get(late, url));
        show("property out of range, async", () -> async(late, url));
        set("http.proxyHost", null);
        set("http.proxyPort", null);
        set("http.nonProxyHosts", null);

        System.out.println("== what select answers");
        String[] names = {"one", "direct", "empty", "null", "null element", "socks", "socks then http", "direct then http", "dead then live", "dead then direct", "dead", "unresolved", "unknown"};
        List<List<Proxy>> answers = Arrays.asList(
                List.of(http(a1)), List.of(Proxy.NO_PROXY), List.of(), null, Collections.singletonList(null),
                List.of(new Proxy(Proxy.Type.SOCKS, a1)), List.of(new Proxy(Proxy.Type.SOCKS, a1), http(a2)),
                List.of(Proxy.NO_PROXY, http(a2)), List.of(http(dead), http(a2)), List.of(http(dead), Proxy.NO_PROXY),
                List.of(http(dead)), List.of(http(InetSocketAddress.createUnresolved("127.0.0.1", a1.getPort()))),
                List.of(http(InetSocketAddress.createUnresolved("nope.invalid", 80))));
        for (int i = 0; i < names.length; i++) {
            HttpClient c = client(new Sel(answers.get(i)));
            show(names[i], () -> get(c, url));
            show(names[i] + " again", () -> get(c, url));
        }

        System.out.println("== one client");
        Sel s = new Sel(List.of(http(a1))) {
            public List<Proxy> select(URI u) {
                super.select(u);
                return u.getHost().startsWith("two") ? List.of(http(a2))
                        : u.getHost().equals("127.0.0.1") ? List.of(Proxy.NO_PROXY) : answer;
            }
        };
        HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(s).followRedirects(HttpClient.Redirect.NORMAL).build();
        show("proxy()", () -> c.proxy().get() == s);
        show("redirect", () -> get(c, "http://h.invalid/moved"));
        next = "http://two.invalid/there";
        show("redirect keeps the proxy", () -> get(c, "http://h.invalid/moved"));
        next = url;
        show("redirect keeps the proxy to here", () -> get(c, "http://h.invalid/moved"));
        next = "http://two.invalid/there";
        String here = "http://127.0.0.1:" + originPort + "/moved";
        show("redirect stays direct", () -> get(c, here));
        show("407", () -> get(c, "http://h.invalid/auth"));
        show("async", () -> async(c, url));
        show("hosts share nothing they should not", () -> get(c, "http://two.invalid/x") + get(c, "http://two.invalid/x") + get(c, "http://h.invalid/x"));
        for (RuntimeException e : new RuntimeException[] {new IllegalStateException("boom"), new SecurityException("sec"), new IllegalArgumentException("ia")}) {
            s.thrown = e;
            show("select throws", () -> get(c, url));
            show("select throws, async", () -> async(c, url));
        }
        s.thrown = null;

        System.out.println("== connections and fields");
        Sel s2 = new Sel(List.of(http(a1)));
        HttpClient c2 = client(s2);
        show("by proxy", () -> {
            String r = get(c2, "http://h.invalid/x");
            s2.answer = List.of(http(a2));
            return r + get(c2, "http://h.invalid/x");
        });
        HttpRequest auth = HttpRequest.newBuilder(URI.create(url)).header("Proxy-Authorization", "Basic xx").build();
        show("proxy field through a proxy", () -> c2.send(auth, BodyHandlers.ofString()).body());
        s2.answer = List.of(Proxy.NO_PROXY);
        show("proxy field direct", () -> c2.send(auth, BodyHandlers.ofString()).body());
        Sel s3 = new Sel(List.of(http(a1)));
        HttpClient c3 = client(s3);
        c3.shutdown();
        show("closed client", () -> get(c3, url));
    }

    /** Run natively only: a socket under a selector the program has set. */
    static void sockets(String url, InetSocketAddress at, int originPort) throws Exception {
        Proxy socks = new Proxy(Proxy.Type.SOCKS, at), http = http(at);
        String[] names = {"socks", "socks then direct", "direct then socks", "http", "empty", "null", "throws"};
        List<List<Proxy>> lists = Arrays.asList(List.of(socks), List.of(socks, Proxy.NO_PROXY),
                List.of(Proxy.NO_PROXY, socks), List.of(http), List.of(), null, List.of());
        ProxySelector d = ProxySelector.getDefault();
        set("socksProxyHost", "sk");
        show("property alone", () -> connect(originPort));
        ProxySelector.setDefault(d);
        show("property, default set", () -> connect(originPort));
        set("socksProxyHost", null);
        show("no property, default set", () -> connect(originPort));
        for (int i = 0; i < names.length; i++) {
            Sel s = new Sel(lists.get(i));
            s.thrown = names[i].equals("throws") ? new IllegalStateException("boom") : null;
            ProxySelector.setDefault(s);
            show(names[i], () -> connect(originPort));
            show(names[i] + ", constructor", () -> {
                try (Socket made = new Socket("127.0.0.1", originPort)) {
                    return "connected";
                }
            });
            // The client has asked for its request and does not ask for its socket.
            show(names[i] + ", client", () -> get(client(HttpClient.Builder.NO_PROXY), url));
        }
        ProxySelector.setDefault(null);
        show("no default", () -> connect(originPort));
    }

    static String connect(int port) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            return "connected";
        }
    }
}
