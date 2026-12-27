import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Authentication, compared with the JVM: the {@code Authenticator} statics and getters,
 * {@code PasswordAuthentication}, and what a client with an authenticator sends to a server or a
 * proxy that asks: every shape of challenge, what goes ahead on later requests, the retry limit,
 * an authenticator with no answer or that throws, the request's own field, bodies, redirects and
 * cookies beside it. Also a body that waits for a {@code 100 Continue} that never comes.
 */
public class HttpClientAuthentication {
    static final List<String> SEEN = Collections.synchronizedList(new ArrayList<>());
    static String challenge = "WWW-Authenticate: Basic realm=\"r\"\r\n";
    static String want = "Basic dTpw";
    static int status = 401;

    static void serve(String name, Socket s) {
        try (s) {
            InputStream in = s.getInputStream();
            while (true) {
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) { int c = in.read(); if (c < 0) return; head.append((char) c); }
                String[] lines = head.toString().split("\r\n");
                String[] first = lines[0].split(" ");
                StringBuilder got = new StringBuilder(name + " " + first[0] + " " + first[1].replaceAll(":[0-9]{4,5}", ":P"));
                int length = 0;
                String sent = null;
                for (String l : lines) {
                    String low = l.toLowerCase();
                    if (low.startsWith("content-length:")) length = Integer.parseInt(l.substring(15).trim());
                    if (low.startsWith("authorization:") || low.startsWith("proxy-authorization:") || low.startsWith("cookie:")) { got.append(" {").append(l).append("}"); if (!low.startsWith("cookie")) sent = l.substring(l.indexOf(':') + 2); }
                }
                if (first[1].contains("refuse")) {
                    SEEN.add(got.toString());
                    s.getOutputStream().write("HTTP/1.1 401 No\r\nWWW-Authenticate: Basic\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    return;
                }
                String body = new String(in.readNBytes(length));
                if (length > 0) got.append(" [").append(body).append("]");
                // The client is done with sending before the answer comes.
                if (head.toString().toLowerCase().contains("\r\nexpect:")) Thread.sleep(1000);
                SEEN.add(got.toString());
                String path = first[1];
                String reply;
                if (path.contains("hop")) { int n = Integer.parseInt(path.substring(path.indexOf("hop") + 3)); if (want.equals(sent) && n > 0) reply = "HTTP/1.1 302 F\r\nLocation: /h" + n + "/hop" + (n - 1) + "\r\nContent-Length: 0\r\n\r\n"; else if (want.equals(sent)) reply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"; else reply = "HTTP/1.1 401 No\r\n" + challenge + "Content-Length: 0\r\n\r\n"; }
                else if (path.contains("forbid") && want.equals(sent)) reply = "HTTP/1.1 403 F\r\nContent-Length: 0\r\n\r\n";
                else if (path.contains("moved")) reply = "HTTP/1.1 302 F\r\nLocation: /open\r\nContent-Length: 0\r\n\r\n";
                else if (path.contains("open")) reply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
                else if (want.equals(sent)) reply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
                else reply = "HTTP/1.1 " + status + " No\r\nSet-Cookie: c=" + SEEN.size() + "\r\n" + challenge + "Content-Length: 2\r\n\r\nno";
                s.getOutputStream().write(reply.getBytes(StandardCharsets.ISO_8859_1));
            }
        } catch (IOException | InterruptedException e) { }
    }

    static final java.util.concurrent.atomic.AtomicInteger accepted = new java.util.concurrent.atomic.AtomicInteger();

    static int listen(String name) throws Exception {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> { while (true) { try { Socket c = server.accept(); accepted.incrementAndGet(); Thread h = new Thread(() -> serve(name, c)); h.setDaemon(true); h.start(); } catch (IOException e) { return; } } });
        t.setDaemon(true); t.start();
        return server.getLocalPort();
    }

    interface Body { Object run() throws Throwable; }

    static void show(String what, Body b) {
        String r;
        try { r = String.valueOf(b.run()); } catch (Throwable e) { r = "! " + e.getClass().getSimpleName() + (e instanceof NullPointerException ? "" : ": " + e.getMessage()); }
        System.out.println(what + " -> " + r.replaceAll(":[0-9]{4,5}", ":P") + (SEEN.isEmpty() ? "" : " " + SEEN));
        SEEN.clear();
    }

    static class Who extends Authenticator {
        String user = "u", pass = "p";
        boolean none;
        RuntimeException thrown;
        final String tag;
        Who(String tag) { this.tag = tag; }
        String state() {
            return "host=" + getRequestingHost() + " site=" + getRequestingSite() + " port=" + (getRequestingPort() > 1000 ? "P" : "" + getRequestingPort())
                    + " protocol=" + getRequestingProtocol() + " prompt=" + getRequestingPrompt() + " scheme=" + getRequestingScheme()
                    + " url=" + String.valueOf(getRequestingURL()).replaceAll(":[0-9]{4,5}", ":P") + " type=" + getRequestorType();
        }
        protected PasswordAuthentication getPasswordAuthentication() {
            SEEN.add("asked " + tag + " " + state());
            if (thrown != null) throw thrown;
            return none ? null : new PasswordAuthentication(user, pass == null ? null : pass.toCharArray());
        }
    }

    static String base, other;
    static HttpRequest.Builder req(String url) { return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)); }
    static String send(HttpClient c, HttpRequest r) throws Exception {
        HttpResponse<String> a = c.send(r, BodyHandlers.ofString());
        String chain = "";
        for (var p = a.previousResponse(); p.isPresent(); p = p.get().previousResponse()) chain += " after " + p.get().statusCode() + " " + p.get().body() + " " + p.get().request().headers().map();
        return a.statusCode() + " " + a.body() + " " + a.request().headers().map() + chain;
    }
    static String get(HttpClient c, String path) throws Exception { return send(c, req(base + path).build()); }
    static HttpClient client(Authenticator a) {
        var b = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NORMAL);
        if (a != null) b.authenticator(a);
        return b.build();
    }

    public static void main(String[] args) throws Exception {
        base = "http://127.0.0.1:" + listen("one");
        other = "http://127.0.0.1:" + listen("two");
        System.out.println("== statics");
        show("default", () -> Authenticator.getDefault());
        InetAddress lo = InetAddress.getByAddress("h.example", new byte[] {127, 0, 0, 1});
        show("request without one", () -> Authenticator.requestPasswordAuthentication(lo, 1, "p", "q", "s"));
        Who w = new Who("set");
        show("fresh state", () -> w.state());
        Authenticator.setDefault(w);
        show("get", () -> Authenticator.getDefault() == w);
        show("five", () -> { var a = Authenticator.requestPasswordAuthentication(lo, 1, "p", "q", "s"); return a.getUserName() + " " + new String(a.getPassword()); });
        show("six", () -> Authenticator.requestPasswordAuthentication("name", lo, 2, "p", "q", "s").getUserName());
        show("eight", () -> Authenticator.requestPasswordAuthentication("name", null, 3, "p", "q", "s", URI.create("http://x/y").toURL(), Authenticator.RequestorType.PROXY).getUserName());
        show("eight nulls", () -> Authenticator.requestPasswordAuthentication(null, null, 0, null, null, null, null, null).getUserName());
        Who given = new Who("given");
        show("nine", () -> Authenticator.requestPasswordAuthentication(given, "n", null, 4, "p", "q", "s", null, Authenticator.RequestorType.SERVER).getUserName());
        show("nine null", () -> Authenticator.requestPasswordAuthentication((Authenticator) null, "n", null, 4, "p", "q", "s", null, Authenticator.RequestorType.SERVER).getUserName());
        show("instance", () -> given.requestPasswordAuthenticationInstance("n", lo, 5, "p", "q", "s", null, null).getUserName());
        show("after", () -> given.state());
        Authenticator.setDefault(null);
        show("unset", () -> Authenticator.getDefault() + " " + Authenticator.requestPasswordAuthentication(lo, 1, "p", "q", "s"));
        show("base answer", () -> new Authenticator() { }.requestPasswordAuthenticationInstance("n", null, 1, "p", "q", "s", null, null));
        show("types", () -> Arrays.toString(Authenticator.RequestorType.values()) + Authenticator.RequestorType.valueOf("PROXY"));
        System.out.println("== PasswordAuthentication");
        char[] secret = {'a', 'b'};
        PasswordAuthentication pa = new PasswordAuthentication("u", secret);
        secret[0] = 'z';
        show("copied", () -> new String(pa.getPassword()) + " " + (pa.getPassword() == pa.getPassword()));
        show("null user", () -> new PasswordAuthentication(null, new char[0]).getUserName());
        show("null password", () -> new PasswordAuthentication("u", null));
        System.out.println("== client");
        show("builder null", () -> HttpClient.newBuilder().authenticator(null));
        show("accessor", () -> client(w).authenticator().get() == w);
        show("accessor none", () -> client(null).authenticator());
        Authenticator.setDefault(w);
        show("default not used", () -> get(client(null), "/a"));
        show("default accessor", () -> client(null).authenticator());
        Authenticator.setDefault(null);
        Who a = new Who("a");
        HttpClient c = client(a);
        show("first", () -> get(c, "/dir/a"));
        show("again", () -> get(c, "/dir/a"));
        show("below", () -> get(c, "/dir/sub/b"));
        show("sibling", () -> get(c, "/dir/c?q=1"));
        show("above", () -> get(c, "/"));
        show("elsewhere", () -> get(c, "/zzz/d"));
        show("other port", () -> send(c, req(other + "/dir/a").build()));
        show("other host name", () -> send(c, req(base.replace("127.0.0.1", "localhost") + "/dir/a").build()));
        show("open path", () -> get(c, "/open"));
        HttpClient deep = client(new Who("deep"));
        show("deep first", () -> get(deep, "/x/y/z"));
        show("deep parent", () -> get(deep, "/x/w"));
        show("deep same", () -> get(deep, "/x/y/q"));
        want = "Basic dTpx";
        show("password changed", () -> get(c, "/dir/a"));
        a.pass = "q";
        show("after change", () -> get(c, "/dir/a"));
        show("after change again", () -> get(c, "/dir/a"));
        want = "Basic dTpw";
        a.pass = "p";
        for (String[] form : new String[][] {
                {"lower", "www-authenticate: basic realm=r\r\n"}, {"upper", "WWW-AUTHENTICATE: BASIC REALM=\"R x\"\r\n"}, {"no realm", "WWW-Authenticate: Basic\r\n"}, {"empty realm", "WWW-Authenticate: Basic realm=\"\"\r\n"},
                {"extra params", "WWW-Authenticate: Basic charset=\"UTF-8\", realm=\"r2\"\r\n"}, {"other scheme", "WWW-Authenticate: Digest realm=r, nonce=n\r\n"}, {"two fields", "WWW-Authenticate: Digest realm=d\r\nWWW-Authenticate: Basic realm=b\r\n"},
                {"basic then other", "WWW-Authenticate: Basic realm=b\r\nWWW-Authenticate: Digest realm=d\r\n"}, {"two in one", "WWW-Authenticate: Digest realm=d, Basic realm=b\r\n"}, {"basic first in one", "WWW-Authenticate: Basic realm=b, Digest realm=d\r\n"}, {"two basic", "WWW-Authenticate: Basic realm=one\r\nWWW-Authenticate: Basic realm=two\r\n"},
                {"none", ""}, {"empty", "WWW-Authenticate: \r\n"}, {"junk", "WWW-Authenticate: ,,=\"\r\n"}, {"prefix", "WWW-Authenticate: Basicx realm=r\r\n"}, {"token68", "WWW-Authenticate: Basic abc=\r\n"}, {"unclosed", "WWW-Authenticate: Basic realm=\"r\r\n"}, {"proxy field on 401", "Proxy-Authenticate: Basic realm=p\r\n"}}) {
            challenge = form[1];
            HttpClient f = client(new Who("f"));
            show(form[0], () -> get(f, "/c/x"));
        }
        challenge = "WWW-Authenticate: Basic realm=\"r\"\r\n";
        for (int code : new int[] {403, 200, 407}) {
            status = code;
            show("status " + code, () -> get(client(new Who("s")), "/s/x"));
        }
        status = 401;
        Who bad = new Who("bad");
        bad.pass = "wrong";
        HttpClient b = client(bad);
        show("wrong", () -> get(b, "/w/x"));
        show("wrong again", () -> get(b, "/w/x"));
        for (String limit : new String[] {"1", "0", "x"}) {
            System.setProperty("jdk.httpclient.auth.retrylimit", limit);
            show("limit " + limit, () -> get(client(bad), "/w/x"));
        }
        System.clearProperty("jdk.httpclient.auth.retrylimit");
        bad.none = true;
        show("null answer", () -> get(client(bad), "/n/x"));
        bad.none = false;
        for (RuntimeException e : new RuntimeException[] {new IllegalStateException("boom"), new IllegalArgumentException("ia")}) {
            bad.thrown = e;
            show("throws", () -> get(client(bad), "/t/x"));
            show("throws async", () -> client(bad).sendAsync(req(base + "/t/x").build(), BodyHandlers.ofString()).get().statusCode());
        }
        bad.thrown = null;
        for (String[] cred : new String[][] {{"u:x", "p"}, {"\u00e9", "\u0100"}, {"", ""}, {null, "p"}}) {
            Who odd = new Who("odd");
            odd.user = cred[0];
            odd.pass = cred[1];
            show("credentials " + (cred[0] == null ? "null" : cred[0].length() + "/" + cred[1].length()), () -> get(client(odd), "/o/x"));
        }
        show("own field right", () -> send(client(new Who("own")), req(base + "/own/x").header("Authorization", "Basic dTpw").build()));
        show("own field wrong", () -> send(client(new Who("own")), req(base + "/own/x").header("authorization", "Bearer t").build()));
        show("own proxy field", () -> send(client(new Who("own")), req(base + "/own/x").header("Proxy-Authorization", "Basic zz").build()));
        show("post", () -> send(client(new Who("post")), req(base + "/p/x").POST(HttpRequest.BodyPublishers.ofString("body")).build()));
        show("redirect to open", () -> get(client(new Who("r")), "/moved/x"));
        show("async", () -> client(new Who("as")).sendAsync(req(base + "/as/x").build(), BodyHandlers.ofString()).get().statusCode());
        CookieManager jar = new CookieManager();
        HttpClient withCookies = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).cookieHandler(jar).authenticator(new Who("ck")).build();
        show("with cookies", () -> get(withCookies, "/ck/x"));
        System.out.println("== proxy");
        status = 407;
        challenge = "Proxy-Authenticate: Basic realm=\"px\"\r\n";
        HttpClient p = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).authenticator(new Who("px")).proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", Integer.parseInt(base.substring(base.lastIndexOf(':') + 1))))).build();
        show("proxy first", () -> send(p, req("http://h.invalid/a/b").build()));
        show("proxy again", () -> send(p, req("http://h.invalid/a/b").build()));
        show("proxy other target", () -> send(p, req("http://other.invalid/z").build()));
        show("proxy own field", () -> send(HttpClient.newBuilder().authenticator(new Who("po")).version(HttpClient.Version.HTTP_1_1).proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", Integer.parseInt(base.substring(base.lastIndexOf(':') + 1))))).build(), req("http://h.invalid/a").header("Proxy-Authorization", "Basic zz").build()));
        show("407 direct", () -> get(client(new Who("d")), "/d/x"));
        System.out.println("== more");
        status = 401;
        challenge = "WWW-Authenticate: Basic realm=\"r\"\r\n";
        want = "Basic dTpw";
        Who slow = new Who("slow") {
            private int inside;
            protected PasswordAuthentication getPasswordAuthentication() {
                SEEN.add("in " + ++inside);
                try { Thread.sleep(300); } catch (InterruptedException e) { SEEN.add("interrupted"); }
                inside--;
                return new PasswordAuthentication("u", "p".toCharArray());
            }
        };
        show("two at once, one authenticator", () -> {
            var x = client(slow).sendAsync(req(base + "/x/a").build(), BodyHandlers.ofString());
            var y = client(slow).sendAsync(req(base + "/y/a").build(), BodyHandlers.ofString());
            String r = x.get().statusCode() + " " + y.get().statusCode();
            SEEN.removeIf(line -> !line.startsWith("in "));
            return r;
        });
        show("slower than the limit", () -> {
            try {
                return send(client(slow), req(base + "/t/a").timeout(Duration.ofMillis(100)).build());
            } catch (java.net.http.HttpTimeoutException late) {
                Thread.sleep(600);
                SEEN.clear();
                return "timed out";
            }
        });
        show("own executor", () -> {
            var ex = java.util.concurrent.Executors.newFixedThreadPool(1, r -> { Thread t = new Thread(r, "mine"); t.setDaemon(true); return t; });
            Who where = new Who("where") {
                protected PasswordAuthentication getPasswordAuthentication() {
                    SEEN.add("on " + Thread.currentThread().getName());
                    return new PasswordAuthentication("u", "p".toCharArray());
                }
            };
            return send(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(ex).authenticator(where).build(), req(base + "/ex/a").build());
        });
        show("forbidden after credentials", () -> { HttpClient cl = client(new Who("f")); return get(cl, "/f/forbid") + " | " + get(cl, "/f/x"); });
        show("redirects after credentials", () -> get(client(new Who("h")), "/h/hop3"));
        show("redirects four", () -> get(client(new Who("h")), "/h/hop4"));
        show("redirects five", () -> get(client(new Who("h")), "/h/hop5"));
        challenge = "";
        show("own field no challenge", () -> send(client(new Who("o")), req(base + "/o/a").header("Authorization", "Basic zz").build()));
        challenge = "WWW-Authenticate: Basic realm=\"r\"\r\n";
        show("head", () -> send(client(new Who("hd")), req(base + "/hd/a").method("HEAD", HttpRequest.BodyPublishers.noBody()).build()));
        show("query and dirs", () -> { HttpClient cl = client(new Who("q")); get(cl, "/q/r?x=/y/z"); SEEN.clear(); return get(cl, "/q/s") + " | " + get(cl, "/q"); });
        show("trailing slash", () -> { HttpClient cl = client(new Who("ts")); get(cl, "/a/b/"); SEEN.clear(); return get(cl, "/a/b/c") + " | " + get(cl, "/a/c"); });
        show("case of host", () -> { HttpClient cl = client(new Who("cs")); send(cl, req(base.replace("127.0.0.1", "localhost") + "/a").build()); SEEN.clear(); return send(cl, req(base.replace("127.0.0.1", "LOCALHOST") + "/a").build()); });
        show("error thrown", () -> { Who er = new Who("er") { protected PasswordAuthentication getPasswordAuthentication() { throw new AssertionError("x"); } }; return get(client(er), "/e/a"); });
        show("answered before the body is asked for", () -> {
            Who w2 = new Who("rf");
            w2.none = true;
            return send(client(w2), req(base + "/refuse").expectContinue(true).POST(HttpRequest.BodyPublishers.ofString("body")).build());
        });
        status = 200;
        want = "none";
        show("no 100 comes", () -> send(client(null), req(base + "/open").expectContinue(true).POST(HttpRequest.BodyPublishers.ofString("body")).build()));
        System.out.println("== what the credentials are encoded with");
        for (String charset : new String[] {"", ", charset=\"UTF-8\"", ", charset=utf-8", ", charset=\"latin1\""}) {
            challenge = "WWW-Authenticate: Basic realm=\"r\"" + charset + "\r\n";
            for (String[] pair : new String[][] {{"a:b", "c"}, {"a", "b:c"}, {"u\u0001\r\n", "p\t\u007f"}, {"\u00e9", "\u00fc"},
                    {"\u0100\u20ac", "\ud83d\ude00"}, {"\ud800", "x"}}) {
                Who odd = new Who("enc");
                odd.user = pair[0];
                odd.pass = pair[1];
                HttpClient encoding = client(odd);
                try {
                    get(encoding, "/enc/a");
                } catch (IOException refused) {
                    // The server takes one credential only; what was sent is what is shown.
                }
                String sent = SEEN.stream().filter(line -> line.contains("{Authorization")).findFirst().orElse("none");
                System.out.println("charset" + charset + " " + sent);
                SEEN.clear();
            }
        }
        challenge = "WWW-Authenticate: Basic realm=\"r\"\r\n";
        System.out.println("== asked again from inside");
        new Authenticator() {
            private int depth;
            protected PasswordAuthentication getPasswordAuthentication() {
                if (++depth == 1) {
                    requestPasswordAuthenticationInstance("in", null, 2, "p", "inner", "s", null, null);
                }
                System.out.println("level " + depth-- + " sees " + getRequestingHost() + " " + getRequestingPrompt());
                return null;
            }
        }.requestPasswordAuthenticationInstance("out", null, 1, "p", "outer", "s", null, null);
        System.out.println("== two clients of one builder");
        status = 401;
        want = "Basic dTpw";
        Who both = new Who("both");
        CookieManager shared = new CookieManager();
        var builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL).cookieHandler(shared).authenticator(both);
        HttpClient first = builder.build();
        HttpClient second = builder.build();
        int before = accepted.get();
        show("the first", () -> get(first, "/two/a"));
        show("the first again", () -> get(first, "/two/a"));
        show("the second asks for itself", () -> get(second, "/two/a"));
        show("the second again", () -> get(second, "/two/a"));
        show("the second follows", () -> get(second, "/two/moved"));
        System.out.println("connections " + (accepted.get() - before) + ", one authenticator "
                + (first.authenticator().get() == second.authenticator().get()) + ", one handler "
                + (first.cookieHandler().get() == second.cookieHandler().get()));
        System.out.println("== which paths get a login ahead");
        ahead();
        System.exit(0);
    }

    /** After a login at one path, whether the first request for another carries it. */
    static void ahead() throws Exception {
        String[] targets = {"/secret/b", "/secret/../public/b", "/secret/./b", "/secret/x/../b",
                "/public/../secret/b", "/./secret/b", "/../secret/b", "/secret/..", "/secret/.",
                "/secret/%2e%2e/b", "/secret/%2E./b", "/%73ecret/b", "//secret/b", "/secret//b",
                "/secret/..%2fpublic", "/secret/b?x=/../..", "/public?x=/secret/a", "/secret",
                "/secret/", "/secretx/b", "/secret/..;/b", "/secret/.../b", "/secret/x/b", "/b"};
        for (String login : new String[] {"/secret/a", "/secret/x/../a", "/./secret//a",
                "/x/%2e%2e/secret/a", "/secret/a?q=/z/../", "/secret/x/..", "/secret/.",
                "/x/../../secret/a"}) {
            StringBuilder line = new StringBuilder("after " + login + ":");
            for (String target : targets) {
                HttpClient client = client(new Who("ahead"));
                get(client, login);
                SEEN.clear();
                get(client, target);
                String first = SEEN.stream().filter(seen -> seen.startsWith("one ")).findFirst()
                        .orElse("");
                if (first.contains("{Authorization")) line.append(' ').append(target);
                SEEN.clear();
                client.shutdownNow();
            }
            System.out.println(line);
        }
    }
    static java.net.URL u(String p) { try { return URI.create("http://h" + p).toURL(); } catch (Exception e) { throw new RuntimeException(e); } }
}
