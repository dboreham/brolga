import java.io.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * {@code HttpCookie}, the store, the policies, {@code CookieManager}, a program's handler and what a
 * client does with one, and a cookie that two hosts of a domain have set. With an argument, which
 * hosts a stored domain takes in and which addresses keep an entry; with {@code cost}, that long
 * headers and many cookies take time in proportion to their length.
 */
public class HttpClientCookies {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("cost")) {
            CookieCost.run();
            return;
        }
        if (args.length > 0) {
            CookieDomains.run();
            CookieEntries.run();
            CookieLabels.run();
            return;
        }
        // The JVM logs a header it cannot read on standard error; nothing else is compared there.
        System.setErr(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        CookieValues.main(args);
        CookieForms.main(args);
        CookieManagers.main(args);
        CookieEdges.main(args);
        CookieClients.main(args);
        CookieFields.main(args);
        CookieShared.run();
        CookieTaking.run();
        CookieCompleted.run();
        CookieVersioned.run();
        CookieSlow.run();
        CookiePorts.run();
        System.exit(0);
    }
}

/** Which cookies with a port list are sent and kept, by the scheme and port of the address. */
class CookiePorts {
    static void run() throws Exception {
        String[] addresses = {"http://example.com/", "http://example.com:80/",
                "http://example.com:443/", "http://example.com:8080/", "https://example.com/",
                "https://example.com:80/", "HTTP://example.com/", "HTTPS://example.com/",
                "ws://example.com/", "wss://example.com/", "ftp://example.com/",
                "ftp://example.com:8080/", "//example.com/", "//example.com:8080/",
                "foo://example.com/"};
        for (String list : new String[] {null, "", "80", "443", "8080", "80,8080", "-1", "x"}) {
            CookieManager manager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            HttpCookie cookie = new HttpCookie("p", "1");
            cookie.setDomain("example.com");
            cookie.setPath("/");
            cookie.setVersion(0);
            if (list != null) cookie.setPortlist(list);
            manager.getCookieStore().add(URI.create("http://example.com/"), cookie);
            StringBuilder line = new StringBuilder("port list " + list + " goes to");
            for (String address : addresses) {
                if (!manager.get(URI.create(address), Map.of()).get("Cookie").isEmpty()) {
                    line.append(' ').append(address);
                }
            }
            System.out.println(line);
        }
        for (String port : new String[] {"", "=\"\"", "=\"80\"", "=\"443\"", "=\"8080\""}) {
            StringBuilder line = new StringBuilder("Port" + port + " is kept from");
            for (String address : addresses) {
                CookieManager manager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
                manager.put(URI.create(address),
                        Map.of("Set-Cookie2", List.of("p=1; Version=1; Port" + port)));
                for (HttpCookie kept : manager.getCookieStore().getCookies()) {
                    line.append(' ').append(address).append(" as ").append(kept.getPortlist());
                }
            }
            System.out.println(line);
        }
    }
}

class CookieValues {
    static String d(HttpCookie c) {
        return c.getName() + "=" + c.getValue() + " dom=" + c.getDomain() + " path=" + c.getPath() + " age=" + (c.getMaxAge() > 100_000_000 && c.getMaxAge() < Long.MAX_VALUE ? "far" : "" + c.getMaxAge())
                + " v=" + c.getVersion() + (c.getSecure() ? " secure" : "") + (c.isHttpOnly() ? " httponly" : "") + (c.getDiscard() ? " discard" : "")
                + (c.getComment() != null ? " comment=" + c.getComment() : "") + (c.getCommentURL() != null ? " url=" + c.getCommentURL() : "")
                + (c.getPortlist() != null ? " port=" + c.getPortlist() : "") + " | " + c;
    }

    interface Body { Object run() throws Throwable; }

    static void show(String what, Body b) {
        String r;
        try { r = String.valueOf(b.run()); } catch (Throwable e) { r = "! " + e.getClass().getSimpleName() + (e instanceof NullPointerException ? "" : ": " + e.getMessage()); }
        System.out.println(esc(what) + " -> " + esc(r));
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= 32 && c < 127 ? "" + c : "<" + (int) c + ">");
        return b.toString();
    }

    static void parse(String h) {
        show("parse [" + h + "]", () -> { StringBuilder b = new StringBuilder(); for (HttpCookie c : HttpCookie.parse(h)) b.append("{").append(d(c)).append("}"); return b; });
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== constructor");
        StringBuilder bad = new StringBuilder(), badFirst = new StringBuilder();
        for (char c = 0; c < 200; c++) {
            try { new HttpCookie("a" + c + "b", "v"); } catch (IllegalArgumentException e) { bad.append(c == ' ' ? "<sp>" : esc("" + c)).append(' '); }
            try { new HttpCookie(c + "b", "v"); } catch (IllegalArgumentException e) { badFirst.append(c == ' ' ? "<sp>" : esc("" + c)).append(' '); }
        }
        System.out.println("rejected inside: " + bad);
        System.out.println("rejected first: " + badFirst);
        for (String n : new String[] {null, "", " a ", "\ta", "a ", "Domain", "path", "Max-Age", "expires", "Secure", "Version", "Comment", "$a", "a$", "\u00e9"}) {
            show("name [" + n + "]", () -> d(new HttpCookie(n, "v")));
        }
        for (String v : new String[] {null, "", " a ", "a;b", "\"q\"", "a,b", "a\"b", "a\r\nb"}) {
            show("value [" + v + "]", () -> d(new HttpCookie("n", v)));
        }
        System.out.println("== setters");
        HttpCookie c = new HttpCookie("Name", "val");
        show("default", () -> d(c) + " expired=" + c.hasExpired());
        c.setDomain("EXAMPLE.Com"); c.setPath("/P"); c.setPortlist("80,8080"); c.setComment("why"); c.setCommentURL("http://u"); c.setDiscard(true); c.setSecure(true); c.setHttpOnly(true);
        show("all v1", () -> d(c));
        c.setVersion(0);
        show("all v0", () -> d(c));
        show("version 2", () -> { c.setVersion(2); return ""; });
        show("version -1", () -> { c.setVersion(-1); return ""; });
        show("nulls", () -> { c.setDomain(null); c.setPath(null); c.setPortlist(null); c.setValue(null); return d(c); });
        c.setVersion(1);
        show("nulls v1", () -> d(c));
        c.setDomain(""); c.setPath(""); c.setPortlist("");
        show("empties v1", () -> d(c));
        c.setValue("a\"b\\c");
        show("quote v1", () -> d(c));
        for (long age : new long[] {-5, -1, 0, 1, Long.MAX_VALUE, Long.MIN_VALUE}) { c.setMaxAge(age); show("age " + age, () -> c.getMaxAge() + " " + c.hasExpired()); }
        c.setMaxAge(1);
        Thread.sleep(2100);
        show("age 1 later", () -> c.getMaxAge() + " " + c.hasExpired());
        System.out.println("== equals");
        HttpCookie a = new HttpCookie("n", "1"), b = new HttpCookie("N", "2");
        show("name case", () -> a.equals(b) + " " + (a.hashCode() == b.hashCode()));
        a.setDomain("A.b"); b.setDomain("a.B");
        show("domain case", () -> a.equals(b) + " " + (a.hashCode() == b.hashCode()) + " " + a.hashCode());
        a.setPath("/x"); b.setPath("/X");
        show("path case", () -> a.equals(b));
        b.setPath("/x"); b.setDomain(null);
        show("one domain null", () -> a.equals(b) + " " + b.equals(a));
        show("other types", () -> a.equals(null) + " " + a.equals("n") + " " + a.equals(a));
        show("hash nulls", () -> new HttpCookie("Ab", "1").hashCode());
        HttpCookie k = (HttpCookie) a.clone();
        k.setValue("changed"); k.setPath("/other");
        show("clone", () -> d(a) + " / " + d(k));
        System.out.println("== domainMatches");
        String[][] m = {{null, "a"}, {"a", null}, {".foo.com", "y.x.foo.com"}, {".foo.com", "x.foo.com"}, {".FOO.com", "x.Foo.COM"}, {"foo.com", "foo.com"}, {"foo.com", "x.foo.com"}, {".foo.com", "foo.com"}, {".com", "x.com"}, {".com.", "x.com."}, {".local", "example"}, {".local", "example.local"}, {".local", "a.b"}, {"example", "example"}, {".a.b", "1.a.b"}, {".0.1", "127.0.0.1"}, {"127.0.0.1", "127.0.0.1"}, {".foo.com", "a.b.foo.com"}, {"x.foo.com", "foo.com"}, {"", ""}, {".", "a"}, {"..com", "a..com"}, {".co.uk", "a.co.uk"}, {"[::1]", "[::1]"}};
        for (String[] p : m) show("match " + p[0] + " " + p[1], () -> HttpCookie.domainMatches(p[0], p[1]));
        System.out.println("== parse");
        String[] headers = {null, "", " ", "a", "a=", "=b", "a=b", "A=B; a=c", "  a = b  ; Path = /x ", "set-cookie: a=b", "Set-Cookie:a=b", "SET-COOKIE2: a=b", "set-cookie2: a=b; Version=1, c=d", "set-cookie: a=b, c=d", "a=b, c=d", "a=b; Version=1, c=d", "Cookie: a=b",
            "a=b=c", "a=\"b\"", "a=\"b;c\"", "a=\"b", "a='b'", "a=b; Secure; HttpOnly; Discard", "a=b; SECURE=yes; httponly=no; discard=x", "a=b; Domain=.Foo.COM; Path=/A", "a=b; domain=\"x.y\"; path=\"/q\"", "a=b; Comment=hi there; CommentURL=\"http://x\"; Port=\"80,81\"", "a=b; Port", "a=b; Port=80", "a=b; Max-Age=10", "a=b; Max-Age=0", "a=b; Max-Age=-10", "a=b; Max-Age=x", "a=b; Max-Age", "a=b; Max-Age=", "a=b; Max-Age=99999999999999999999", "a=b; Max-Age=+5", "a=b; Max-Age= 7 ",
            "a=b; Version=0", "a=b; Version=1", "a=b; Version=2", "a=b; Version=x", "a=b; Version=\"1\"", "a=b; foo=bar; baz", "a=b;;; Path=/;", "a=b; Path=/1; Path=/2", "a=b; Domain=x; Domain=y", "a=b; Max-Age=1; Max-Age=2", "a=b; Path", "a=b; Path=", "a=b; Domain", "a=b; Domain=", "$a=b", "a b=c", "a,b=c", "path=/", "Domain=x", ";a=b", ";", "a=b\r\nc=d", "a=b\u0000c", "a=\u00e9",
            "a=b; Expires=Wed, 09 Jun 2100 10:18:14 GMT", "a=b; expires=Thu, 01 Jan 1970 00:00:00 GMT", "a=b; Expires=Wed, 09-Jun-2100 10:18:14 GMT", "a=b; Expires=Wednesday, 09-Jun-00 10:18:14 GMT", "a=b; Expires=Wed Jun  9 10:18:14 2100", "a=b; Expires=09 Jun 2100 10:18:14 GMT", "a=b; Expires=junk", "a=b; Expires", "a=b; Expires=Mon, 09 Jun 2100 10:18:14 GMT", "a=b; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=100", "a=b; Max-Age=100; Expires=Thu, 01 Jan 1970 00:00:00 GMT", "a=b; Expires=Thu, 01 Jan 1970 00:00:00 GMT, c=d", "a=b; Expires=Thu, 01-Jan-70 00:00:00 GMT", "a=b; Expires=Wed, 09 Jun 2100 10:18:14 +0100", "a=b; Expires=wed, 09 jun 2100 10:18:14 gmt",
            "a=1, b=2; Path=/, c=3", "set-cookie2: a=\"x,y\"; Version=1, b=2", "a=b; Comment=\"x,y\", c=d", "set-cookie: ", "set-cookie:", "a=b; Secure, c=d", "set-cookie: a=b; Version=1", "set-cookie2: a=b"};
        for (String h : headers) parse(h);
    }
}

class CookieForms {
    static void p(String h) {
        try {
            StringBuilder b = new StringBuilder();
            for (HttpCookie c : HttpCookie.parse(h)) {
                b.append("{").append(c.getName()).append("=").append(c.getValue()).append(" v=").append(c.getVersion()).append(" age=").append(c.getMaxAge() > 1000 ? "future" : "" + c.getMaxAge())
                        .append(c.getPortlist() == null ? "" : " port=[" + c.getPortlist() + "]").append(c.getPath() == null ? "" : " path=[" + c.getPath() + "]")
                        .append(c.getDomain() == null ? "" : " dom=[" + c.getDomain() + "]").append(c.getComment() == null ? "" : " comment=[" + c.getComment() + "]").append("}");
            }
            System.out.println("[" + h + "] " + b);
        } catch (Exception e) { System.out.println("[" + h + "] ! " + e.getMessage()); }
    }

    public static void main(String[] args) {
        for (String d : new String[] {"Sun, 09-Jun-30 10:18:14 GMT", "Sunday, 09-Jun-30 10:18:14 GMT", "Sunday, 09-Jun-2030 10:18:14 GMT", "Sun, 09-Jun-2030 10:18:14 GMT", "Sun, 09 Jun 2030 10:18:14 GMT", "Sun, 09 Jun 30 10:18:14 GMT", "Sun, 9-Jun-2030 10:18:14 GMT", "sun, 09-JUN-2030 10:18:14 gmt",
                "Sun Jun 09 10:18:14 GMT 2030", "Sun, 09 June 2030 10:18:14 GMT", " Sun, 09 Jun 2030 10:18:14 GMT ", "\"Sun, 09 Jun 2030 10:18:14 GMT\"", "Sun, 09 Jun 2030 10:18:14 GMT junk", "Sun, 09 Jun 2030 24:00:00 GMT", "Sun, 09 Jun 2030 10:60:14 GMT", "Sun,09 Jun 2030 10:18:14 GMT", "Sun,  09 Jun 2030 10:18:14 GMT", "Sun, 009 Jun 2030 10:18:14 GMT",
                "Tue, 09-Jun-70 10:18:14 GMT", "Wed, 09-Jun-99 10:18:14 GMT", "Fri, 09-Jun-70 10:18:14 GMT", "Sat, 09-Jun-69 10:18:14 GMT", "Sun, 09-Jun-69 10:18:14 GMT", "Tue, 09-Jun-20 10:18:14 GMT", "Sat, 09-Jun-40 10:18:14 GMT", "Thu, 09-Jun-50 10:18:14 GMT", "Sat, 09 Jun 90 10:18:14 GMT"}) {
            p("a=b; Expires=" + d);
        }
        String[] more = {"a=b; Port=\"\"", "a=b; Port=''", "a=b; Port= ", "a=b; Port=\" 80 \"", "a=b; Path=\"\"", "a=b; Path='/x", "a=b; Path= \"/x \" ", "a=\" b \"", "a=\"\"", "a=\"", "a=''", "\"a\"=b",
            "a=version=1", "a=b; x=version=1", "a=max-age", "a=b; Comment=max-age", "a=expires=1; Version=1", "a=b; max-age =5", "a=b; Version =1", "a=b; version", "a=b, c=d; Version=1", "a=b; Version=0, c=d", "a=b; Max-Age=5, c=d", "set-cookie2: a=b; Expires=Sun, 09 Jun 2030 10:18:14 GMT, c=d", "a=\"1,2\"; Version=1", "a=1\", c=2; Version=1", "a=b; Version=1,", ",a=b; Version=1", "a=b; Version=1,,c=d", "a=b; Version=1, c",
            "a=b; =x", "a=b; =", " set-cookie: a=b", "set-cookie : a=b", "set-cookie: set-cookie: a=b", "set-cookie2:a=b;Version=1", "a=b; Max-Age=\"5\"", "a=b; Max-Age='5'", "a=b; Version=' 1 '", "a=b; Domain= .X.Y ", "a=b; Comment=\"c\"; comment=d", "a=b; Secure=; Max-Age=-1; Max-Age=5", "a=b; Max-Age=-1; Expires=junk", "a=b; Expires=junk; Max-Age=x", "a=b; Max-Age=5; Max-Age=x", "NAME=v; DOMAIN=A.B; PATH=/P; MAX-AGE=3; VERSION=1"};
        for (String h : more) p(h);
    }
}

class CookieManagers {
    interface Body { Object run() throws Throwable; }

    static void show(String what, Body b) {
        String r;
        try { r = String.valueOf(b.run()); } catch (Throwable e) { r = "! " + e.getClass().getSimpleName() + (e instanceof NullPointerException ? "" : ": " + e.getMessage()); }
        System.out.println(what + " -> " + r);
    }

    static String d(HttpCookie c) {
        return c.getName() + "=" + c.getValue() + "[" + c.getDomain() + " " + c.getPath() + " v" + c.getVersion() + (c.getMaxAge() < 0 ? "" : " age") + (c.getSecure() ? " s" : "") + "]";
    }

    static String all(Collection<HttpCookie> l) {
        StringBuilder b = new StringBuilder();
        for (HttpCookie c : l) b.append(d(c)).append(' ');
        return b.toString();
    }

    static List<String> sorted(List<URI> uris) {
        return uris.stream().map(URI::toString).sorted().toList();
    }

    static URI u(String s) { return s == null ? null : URI.create(s); }

    static HttpCookie k(String name, String domain, String path) {
        HttpCookie c = new HttpCookie(name, "v");
        c.setDomain(domain);
        c.setPath(path);
        return c;
    }

    static String jar(CookieStore s) {
        return "cookies{" + all(s.getCookies()) + "} uris" + sorted(s.getURIs());
    }

    static String get(CookieHandler h, String uri) throws IOException {
        return String.valueOf(h.get(u(uri), new HashMap<>()));
    }

    static void put(String uri, CookiePolicy policy, String field, String... values) {
        CookieManager m = new CookieManager(null, policy);
        show("put " + uri + " " + field + " " + Arrays.toString(values), () -> {
            m.put(u(uri), Map.of(field, List.of(values)));
            return all(m.getCookieStore().getCookies()) + " uris" + sorted(m.getCookieStore().getURIs());
        });
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== store");
        CookieStore s = new CookieManager().getCookieStore();
        show("add null cookie", () -> { s.add(u("http://a/"), null); return ""; });
        show("add null uri", () -> { s.add(null, k("n", null, null)); return jar(s); });
        show("add host", () -> { s.add(u("http://u@Ho.example:81/p/q?x#f"), k("h", null, null)); return jar(s); });
        show("add same again", () -> { HttpCookie c = k("H", null, null); c.setValue("2"); s.add(u("http://ho.example/other"), c); return jar(s); });
        show("add domain", () -> { s.add(u("https://www.d.example/"), k("d", ".d.example", "/")); return jar(s); });
        show("add age0", () -> { HttpCookie c = k("z", null, null); c.setMaxAge(0); s.add(u("http://z/"), c); return jar(s); });
        show("add age0 replacing", () -> { HttpCookie c = k("n", null, null); c.setMaxAge(0); s.add(null, c); return jar(s); });
        for (String uri : new String[] {"http://ho.example/", "https://HO.EXAMPLE/zz", "http://ho.example:9999/", "ftp://ho.example/", "http://x.ho.example/", "http://d.example/", "http://www.d.example/", "http://a.b.d.example/", "https://other/", "/relative", "mailto:a@b"}) {
            show("get " + uri, () -> all(s.get(u(uri))));
        }
        show("get null", () -> s.get(null));
        show("immutable get", () -> { s.get(u("http://ho.example/")).clear(); return ""; });
        show("immutable cookies", () -> { s.getCookies().clear(); return ""; });
        show("immutable uris", () -> { s.getURIs().clear(); return ""; });
        show("remove null", () -> s.remove(u("http://a/"), null));
        show("remove other uri", () -> s.remove(u("http://nope/"), k("h", null, null)) + " " + all(s.getCookies()));
        show("remove null uri", () -> s.remove(null, k("h", null, null)) + " " + all(s.getCookies()));
        show("remove absent", () -> s.remove(null, k("h", null, null)));
        show("removeAll", () -> s.removeAll() + " " + s.removeAll() + " " + jar(s));
        CookieStore t = new CookieManager().getCookieStore();
        HttpCookie sec = k("sec", null, null); sec.setSecure(true);
        HttpCookie secd = k("secd", ".s.example", null); secd.setSecure(true);
        t.add(u("http://s.example/"), sec);
        t.add(null, secd);
        t.add(u("http://s.example/"), k("plain", ".s.example", "/deep"));
        for (String uri : new String[] {"http://s.example/", "https://s.example/", "HTTPS://s.example/", "http://w.s.example/", "https://w.s.example/"}) {
            show("secure get " + uri, () -> all(t.get(u(uri))));
        }
        CookieStore e = new CookieManager().getCookieStore();
        HttpCookie brief = k("brief", null, null); brief.setMaxAge(1);
        e.add(u("http://e/"), brief);
        e.add(u("http://e/"), k("stays", null, null));
        Thread.sleep(2100);
        show("expired get", () -> all(e.get(u("http://e/"))));
        show("expired jar", () -> jar(e));
        System.out.println("== policies");
        for (CookiePolicy p : new CookiePolicy[] {CookiePolicy.ACCEPT_ALL, CookiePolicy.ACCEPT_NONE, CookiePolicy.ACCEPT_ORIGINAL_SERVER}) {
            String[][] cases = {{"http://a.b/", null}, {"http://a.b/", "a.b"}, {"http://x.a.b/", ".a.b"}, {"http://y.x.a.b/", ".a.b"}, {"http://a.b/", "other.org"}, {"http://a.b/", ".b"}, {"http://host/", ".local"}, {"http://192.0.2.1/", "192.0.2.1"}, {null, "a.b"}};
            for (String[] c : cases) {
                show("policy " + (p == CookiePolicy.ACCEPT_ALL ? "all " : p == CookiePolicy.ACCEPT_NONE ? "none " : "orig ") + c[0] + " " + c[1], () -> p.shouldAccept(u(c[0]), k("n", c[1], null)));
            }
            show("policy nulls", () -> p.shouldAccept(null, null));
        }
        System.out.println("== put");
        show("put null uri", () -> { new CookieManager().put(null, Map.of()); return "returns"; });
        show("put null map", () -> { new CookieManager().put(u("http://a/"), null); return "returns"; });
        show("get null uri", () -> new CookieManager().get(null, Map.of()));
        show("get null map", () -> new CookieManager().get(u("http://a/"), null));
        for (String field : new String[] {"Set-Cookie", "set-cookie", "SET-COOKIE2", "Cookie", "X-Set-Cookie"}) {
            put("http://h.example/a/b", CookiePolicy.ACCEPT_ALL, field, "n=1");
        }
        show("put null key and empty", () -> { CookieManager m = new CookieManager(); Map<String, List<String>> h = new LinkedHashMap<>(); h.put(null, List.of("HTTP/1.1 200")); h.put("Set-Cookie", List.of("bad", "", "good=1", "$x=2", "after=3")); m.put(u("http://h/"), h); return all(m.getCookieStore().getCookies()); });
        show("both fields", () -> { CookieManager m = new CookieManager(); Map<String, List<String>> h = new LinkedHashMap<>(); h.put("Set-Cookie", List.of("n=old", "m=1")); h.put("Set-Cookie2", List.of("n=new; Version=1")); m.put(u("http://h/"), h); return all(m.getCookieStore().getCookies()); });
        for (String uri : new String[] {"http://h.example/", "http://h.example", "http://h.example/a", "http://h.example/a/", "http://h.example/a/b/c?d=/e", "http://H.Example:8080/x/y", "http://[::1]/p", "http://under_score/p", "/a/b", "mailto:a@b"}) {
            put(uri, CookiePolicy.ACCEPT_ALL, "Set-Cookie", "n=1");
        }
        for (CookiePolicy p : new CookiePolicy[] {CookiePolicy.ACCEPT_ALL, null}) {
            System.out.println(p == null ? "-- default policy" : "-- accept all");
            for (String v : new String[] {"n=1; Domain=other.org", "n=1; Domain=h.example", "n=1; Domain=.h.example", "n=1; Domain=example", "n=1; Domain=.example", "n=1; Domain=sub.h.example", "n=1; Domain=", "n=1; Path=/elsewhere", "n=1; Max-Age=0", "n=1; Secure", "n=1; Port", "n=1; Port=\"80\"", "n=1; Port=\"81,82\"", "n=1; Port=\"x\"", "n=1; Version=1", "n=1; Expires=Thu, 01 Jan 1970 00:00:00 GMT"}) {
                put("http://h.example/a/b", p, "Set-Cookie", v);
            }
        }
        for (String uri : new String[] {"http://h.example:81/", "https://h.example/", "http://h.example/"}) {
            put(uri, CookiePolicy.ACCEPT_ALL, "Set-Cookie", "n=1; Port=\"81,443\"");
            put(uri, CookiePolicy.ACCEPT_ALL, "Set-Cookie", "n=1; Port");
        }
        put("http://x.y.h.example/", null, "Set-Cookie", "n=1; Domain=.h.example");
        put("http://x.h.example/", null, "Set-Cookie", "n=1; Domain=h.example");
        put("http://x.h.example/", null, "Set-Cookie", "n=1; Domain=.example");
        put("http://192.0.2.3/", null, "Set-Cookie", "n=1; Domain=.2.3");
        show("policy sees", () -> { CookieManager m = new CookieManager(null, (uri, c) -> { System.out.println("  asked " + uri + " " + d(c) + " port=" + c.getPortlist()); return true; }); m.put(u("http://h:5/a/b?q"), Map.of("Set-Cookie", List.of("n=1", "m=2; Max-Age=0", "p=3; Port"))); return ""; });
        show("policy throws", () -> { CookieManager m = new CookieManager(null, (uri, c) -> { throw new IllegalStateException("no"); }); m.put(u("http://h/"), Map.of("Set-Cookie", List.of("n=1"))); return "returns"; });
        show("set policy null", () -> { CookieManager m = new CookieManager(null, CookiePolicy.ACCEPT_NONE); m.setCookiePolicy(null); m.put(u("http://h/"), Map.of("Set-Cookie", List.of("n=1"))); m.setCookiePolicy(CookiePolicy.ACCEPT_ALL); m.put(u("http://h/"), Map.of("Set-Cookie", List.of("m=1"))); return all(m.getCookieStore().getCookies()); });
        System.out.println("== get");
        CookieManager m = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        show("empty", () -> get(m, "http://h/"));
        String[][] adds = {{"root", "/", "0"}, {"a", "/a", "0"}, {"aslash", "/a/", "0"}, {"ab", "/a/b", "0"}, {"none", null, "0"}, {"v1", "/a", "1"}, {"later", "/", "0"}, {"empty", "", "0"}, {"q", "/a\"b", "1"}};
        for (String[] a : adds) { HttpCookie c = k(a[0], null, a[1]); c.setVersion(Integer.parseInt(a[2])); m.getCookieStore().add(u("http://h/"), c); }
        for (String uri : new String[] {"http://h/", "http://h", "http://h/a", "http://h/ab", "http://h/a/", "http://h/a/b", "http://h/a/bc", "http://h/a/b/c", "http://h/A", "http://h/%61", "http://h/a%2Fb", "ftp://h/a", "https://h/a", "mailto:x@h", "/a"}) {
            show("get " + uri, () -> get(m, uri));
        }
        show("immutable", () -> { m.get(u("http://h/"), Map.of()).clear(); return ""; });
        show("immutable list", () -> { m.get(u("http://h/"), Map.of()).values().iterator().next().clear(); return ""; });
        CookieManager v = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpCookie one = k("one", ".h.example", "/"); one.setPortlist("80");
        HttpCookie two = new HttpCookie("two", "a b"); two.setPath("/");
        HttpCookie ho = k("ho", null, "/"); ho.setHttpOnly(true); ho.setVersion(0);
        HttpCookie se = k("se", null, "/"); se.setSecure(true);
        HttpCookie nil = new HttpCookie("nil", null); nil.setPath("/"); nil.setVersion(0);
        v.getCookieStore().add(u("http://h.example/"), one);
        v.getCookieStore().add(u("http://h.example/"), two);
        v.getCookieStore().add(u("http://h.example/"), ho);
        v.getCookieStore().add(u("http://h.example/"), se);
        v.getCookieStore().add(u("http://h.example/"), nil);
        for (String uri : new String[] {"http://h.example/", "http://h.example:81/", "https://h.example/", "https://h.example:80/", "javascript://h.example/", "http://w.h.example/"}) {
            show("get mixed " + uri, () -> get(v, uri));
        }
        System.out.println("== default handler");
        show("getDefault", () -> CookieHandler.getDefault());
        show("set", () -> { CookieHandler.setDefault(m); return CookieHandler.getDefault() == m; });
        show("unset", () -> { CookieHandler.setDefault(null); return CookieHandler.getDefault(); });
        show("store kept", () -> new CookieManager(s, null).getCookieStore() == s);
        show("own store use", () -> {
            CookieStore mine = new CookieStore() {
                public void add(URI uri, HttpCookie c) { System.out.println("  add " + uri + " " + d(c)); }
                public List<HttpCookie> get(URI uri) { System.out.println("  get " + uri); HttpCookie x = k("x", "h", "/"); HttpCookie old = k("old", "h", "/"); old.setMaxAge(0); HttpCookie far = k("far", "other", "/zz"); return List.of(x, old, far, k("x", "h", "/")); }
                public List<HttpCookie> getCookies() { System.out.println("  getCookies"); return List.of(); }
                public List<URI> getURIs() { System.out.println("  getURIs"); return List.of(); }
                public boolean remove(URI uri, HttpCookie c) { System.out.println("  remove"); return false; }
                public boolean removeAll() { System.out.println("  removeAll"); return false; }
            };
            CookieManager own = new CookieManager(mine, null);
            own.put(u("http://h:5/a/b?q#f"), Map.of("Set-Cookie", List.of("n=1", "gone=2; Max-Age=0")));
            return get(own, "http://h/");
        });
    }
}

class CookieEdges {
    static URI u(String s) { return URI.create(s); }
    static HttpCookie k(String n, String val, int version, String domain, String path) { HttpCookie c = new HttpCookie(n, val); c.setVersion(version); c.setDomain(domain); c.setPath(path); return c; }
    static String names(List<HttpCookie> l) { StringBuilder b = new StringBuilder(); for (HttpCookie c : l) b.append(c.getName()).append('=').append(c.getValue()).append(' '); return b.toString(); }

    public static void main(String[] args) throws Exception {
        for (String[] p : new String[][] {{"host.local", "host"}, {"HOST.local", "host"}, {".host.local", "host"}, {"h.local", "h.local"}, {".local", "a"}, {"a.local", "b"}, {"foo.com.", "foo.com."}, {".foo.com", "XFOO.com"}, {"a.b", "A.B"}}) {
            System.out.println("match " + p[0] + " " + p[1] + " -> " + HttpCookie.domainMatches(p[0], p[1]));
        }
        for (String[] p : new String[][] {{"http://h/", "h.local"}, {"http://h/", "g.local"}, {"http://h.local/", "h"}}) {
            System.out.println("orig " + p[0] + " " + p[1] + " -> " + CookiePolicy.ACCEPT_ORIGINAL_SERVER.shouldAccept(u(p[0]), k("n", "v", 1, p[1], null)));
        }
        CookieStore s = new CookieManager().getCookieStore();
        s.add(u("http://one/"), k("same", "first", 0, null, "/"));
        s.add(u("http://two/"), k("same", "second", 0, null, "/"));
        System.out.println("replaced: " + names(s.get(u("http://one/"))) + "/ " + names(s.get(u("http://two/"))) + "/ " + names(s.getCookies()));
        HttpCookie a = k("age", "v", 0, null, "/"); a.setMaxAge(1);
        System.out.println("age at 0: " + a.hasExpired());
        Thread.sleep(1500);
        System.out.println("age at 1.5: " + a.hasExpired());
        HttpCookie z = k("zero", "v", 0, null, "/"); z.setMaxAge(-7);
        CookieStore n = new CookieManager().getCookieStore();
        n.add(u("http://h/"), z);
        System.out.println("negative stored: " + n.getCookies().size());
        for (String first : new String[] {"a", "b"}) {
            CookieManager m = new CookieManager(null, (uri, c) -> { if (c.getName().equals(first)) throw new IllegalStateException(); return true; });
            Map<String, List<String>> h = new LinkedHashMap<>();
            h.put("Set-Cookie", List.of("a=1", "b=2"));
            h.put("set-cookie2", List.of("c=3; Version=1"));
            m.put(u("http://h/"), h);
            System.out.println("policy throws at " + first + ": " + names(m.getCookieStore().getCookies()));
        }
        CookieManager m = new CookieManager();
        Map<String, List<String>> h = new LinkedHashMap<>();
        h.put("Set-Cookie2", List.of("n=two; Version=1"));
        h.put("Set-Cookie", List.of("n=one"));
        m.put(u("http://h/"), h);
        System.out.println("cookie2 first: " + names(m.getCookieStore().getCookies()));
        CookieStore bad = new CookieStore() {
            public void add(URI uri, HttpCookie c) { System.out.println("  add " + c.getName()); throw new IllegalStateException(); }
            public List<HttpCookie> get(URI uri) { throw new IllegalStateException("get"); }
            public List<HttpCookie> getCookies() { return null; }
            public List<URI> getURIs() { return null; }
            public boolean remove(URI uri, HttpCookie c) { return false; }
            public boolean removeAll() { return false; }
        };
        CookieManager b = new CookieManager(bad, CookiePolicy.ACCEPT_ALL);
        try { b.put(u("http://h/"), Map.of("Set-Cookie", List.of("a=1", "b=2"))); System.out.println("store add throws: returns"); } catch (Exception e) { System.out.println("store add throws: " + e); }
        try { b.get(u("http://h/"), Map.of()); } catch (Exception e) { System.out.println("store get throws: " + e); }
        for (String port : new String[] {"", "80", " 80 , 81 ", "x,80", "80,x", "080", ",", "+80"}) {
            CookieManager p = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            p.put(u("http://h/"), Map.of("Set-Cookie", List.of("n=1; Port=\"" + port + "\"")));
            System.out.println("port [" + port + "] -> " + p.getCookieStore().getCookies().size() + (p.getCookieStore().getCookies().isEmpty() ? "" : " [" + p.getCookieStore().getCookies().get(0).getPortlist() + "]"));
        }
        for (String d : new String[] {"Wed, 09-Jun-2100 10:18:14 GMT", "Wed, 09-Jun-70 10:18:14 GMT", "Wed, 09-Jun-30 10:18:14 GMT", "Wed, 09 Jun 2100 10:18:14", "09-Jun-2100 10:18:14 GMT", "Wed, 9 Jun 2100 1:8:4 GMT", "Wed, 09 Jun 2100 10:18:14 UTC", "Wed, 31 Feb 2100 10:18:14 GMT", "Fri, 01 Jan 2100 00:00:00 GMT"}) {
            try {
                long age = HttpCookie.parse("a=b; Expires=" + d).get(0).getMaxAge();
                System.out.println("expires [" + d + "] -> " + (age > 0 ? "future" : "" + age));
            } catch (Exception e) { System.out.println("expires [" + d + "] -> " + e); }
        }
    }
}

class CookieClients {
    interface Body { Object run() throws Throwable; }
    static void show(String what, Body b) {
        String r;
        try { r = String.valueOf(b.run()); } catch (Throwable e) { r = "! " + e.getClass().getSimpleName() + (e.getCause() instanceof NullPointerException ? "" : ": " + e.getMessage()) + (e.getCause() == null ? "" : " / " + e.getCause().getClass().getSimpleName()); }
        System.out.println(what + " -> " + r.replaceAll(":[0-9]{4,5}", ":P") + (SEEN.isEmpty() ? "" : " " + SEEN));
        SEEN.clear();
    }
    static HttpCookie k(String n, String domain, String path) { HttpCookie c = new HttpCookie(n, "v"); c.setVersion(0); c.setDomain(domain); c.setPath(path); return c; }
    static String names(List<HttpCookie> l) { StringBuilder b = new StringBuilder(); for (HttpCookie c : l) b.append(c.getName()).append(' '); return b.toString(); }
    static URI u(String s) { return URI.create(s); }
    static final List<String> SEEN = Collections.synchronizedList(new ArrayList<>());

    static void serve(Socket s) {
        try (s) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String line;
            while ((line = in.readLine()) != null) {
                String path = line.split(" ")[1];
                StringBuilder got = new StringBuilder(path);
                String f;
                while ((f = in.readLine()) != null && !f.isEmpty()) if (!f.startsWith("Host") && !f.startsWith("User-Agent") && !f.startsWith("Content-Length") && !f.startsWith("Connection") && !f.startsWith("Upgrade") && !f.startsWith("HTTP2")) got.append(" {").append(f).append("}");
                SEEN.add(got.toString());
                String reply = path.startsWith("/set") ? "HTTP/1.1 200 OK\r\nSet-Cookie: a=1; Path=/\r\nset-cookie: b=2; Path=/\r\nContent-Length: 2\r\n\r\nok"
                        : path.startsWith("/hop") ? "HTTP/1.1 302 F\r\nSet-Cookie: h=3; Path=/\r\nLocation: /after\r\nContent-Length: 0\r\n\r\n"
                        : path.startsWith("/early") ? "HTTP/1.1 103 E\r\nSet-Cookie: e=1\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                        : path.startsWith("/bad") ? "HTTP/1.1 200 OK\r\nSet-Cookie: =nope\r\nSet-Cookie: c=1; Path=/\r\nContent-Length: 2\r\n\r\nok"
                        : "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
                s.getOutputStream().write(reply.getBytes());
            }
        } catch (IOException e) { }
    }

    static class Handler extends CookieHandler {
        Map<String, List<String>> answer = Map.of();
        String failGet, failPut;
        boolean nothing;
        public Map<String, List<String>> get(URI uri, Map<String, List<String>> h) throws IOException {
            // The first lookup of a send is on the caller's thread; a redirect's can be anywhere.
            SEEN.add("get " + uri.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + h + " " + h.getClass().getSimpleName().isEmpty() + (SEEN.isEmpty() ? " main=" + Thread.currentThread().getName().equals("main") : ""));
            try { h.put("x", List.of("y")); SEEN.add("changed"); } catch (UnsupportedOperationException e) { SEEN.add("unmodifiable"); }
            if (failGet != null) { if (failGet.equals("io")) throw new IOException("gio"); throw new IllegalStateException("grt"); }
            return nothing ? null : answer;
        }
        public void put(URI uri, Map<String, List<String>> h) throws IOException {
            TreeMap<String, List<String>> t = new TreeMap<>(h); t.remove("content-length");
            SEEN.add("put " + uri.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + t);
            try { h.put("x", List.of("y")); SEEN.add("changed"); } catch (UnsupportedOperationException e) { SEEN.add("unmodifiable"); }
            if (failPut != null) { if (failPut.equals("io")) throw new IOException("pio"); throw new IllegalStateException("prt"); }
        }
    }

    static String base;
    static HttpRequest.Builder req(String p) { return HttpRequest.newBuilder(u(base + p)).timeout(Duration.ofSeconds(5)); }
    static String send(HttpClient c, HttpRequest r) throws Exception { var a = c.send(r, BodyHandlers.ofString()); return a.statusCode() + " " + a.request().headers().map(); }
    static HttpClient client(CookieHandler h) {
        var b = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NORMAL);
        if (h != null) b.cookieHandler(h);
        return b.build();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== store");
        CookieStore s = new CookieManager().getCookieStore();
        s.add(u("http://h.example/"), k("foreign", "other.org", "/"));
        s.add(u("http://h.example/"), k("sub", "sub.h.example", "/"));
        s.add(u("http://h.example/"), k("empty", "", "/"));
        for (String x : new String[] {"http://h.example/", "http://other.org/", "http://sub.h.example/", "http://x.other.org/"}) show("get " + x, () -> names(s.get(u(x))));
        show("remove by null uri", () -> s.remove(null, k("foreign", "other.org", "/")) + " " + names(s.getCookies()));
        show("remove other path", () -> s.remove(null, k("sub", "sub.h.example", "/x")));
        s.add(u("http://one/"), k("same", null, "/"));
        s.add(u("http://two/"), k("same", null, "/"));
        show("same name two hosts", () -> names(s.getCookies()) + s.getURIs().stream().map(URI::toString).sorted().toList() + " / " + names(s.get(u("http://one/"))) + "/ " + names(s.get(u("http://two/"))));
        show("uris", () -> { CookieStore t = new CookieManager().getCookieStore(); t.add(u("https://h:9/a?b"), k("x", null, null)); t.add(u("/rel"), k("y", null, null)); t.add(u("mailto:a@b"), k("z", null, null)); return t.getURIs().stream().map(URI::toString).sorted().toList() + names(t.get(u("/rel"))) + "|" + names(t.get(u("mailto:a@b"))); });
        show("changed after add", () -> { CookieStore t = new CookieManager().getCookieStore(); HttpCookie c = k("x", null, "/"); t.add(u("http://h/"), c); c.setValue("new"); return t.get(u("http://h/")).get(0).getValue() + " " + (t.get(u("http://h/")).get(0) == c); });
        show("age counts from creation", () -> { HttpCookie c = k("x", null, "/"); c.setMaxAge(1); Thread.sleep(2100); CookieStore t = new CookieManager().getCookieStore(); t.add(u("http://h/"), c); return names(t.getCookies()); });
        System.out.println("== manager with its own store's answers");
        List<HttpCookie> held = new ArrayList<>();
        CookieStore mine = new CookieStore() {
            public void add(URI uri, HttpCookie c) { held.add(c); }
            public List<HttpCookie> get(URI uri) { return held; }
            public List<HttpCookie> getCookies() { return held; }
            public List<URI> getURIs() { return List.of(); }
            public boolean remove(URI uri, HttpCookie c) { return false; }
            public boolean removeAll() { return false; }
        };
        CookieManager m = new CookieManager(mine, CookiePolicy.ACCEPT_ALL);
        HttpCookie far = k("far", "other.org", "/"), sec = k("sec", null, "/"), one = k("one", null, "/"), deep = k("deep", null, "/d/e"), old = k("old", null, "/"), ho = k("ho", null, "/");
        sec.setSecure(true); one.setVersion(1); deep.setVersion(1); old.setMaxAge(0); ho.setHttpOnly(true);
        // In the order they were made: how many milliseconds apart is timing.
        held.addAll(List.of(far, sec, one, deep, old, ho));
        show("v0 first", () -> m.get(u("http://h/d/e"), Map.of()));
        show("secure scheme case", () -> m.get(u("HTTPS://h/"), Map.of()));
        show("ws", () -> m.get(u("ws://h/"), Map.of()));
        System.out.println("== client");
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> { while (true) { try { Socket c = server.accept(); Thread h = new Thread(() -> serve(c)); h.setDaemon(true); h.start(); } catch (IOException e) { return; } } });
        t.setDaemon(true); t.start();
        base = "http://127.0.0.1:" + server.getLocalPort();
        show("builder null", () -> HttpClient.newBuilder().cookieHandler(null));
        show("accessor", () -> { Handler h = new Handler(); return client(h).cookieHandler().get() == h; });
        show("accessor none", () -> client(null).cookieHandler());
        CookieHandler.setDefault(new Handler());
        show("default not used", () -> send(client(null), req("/x").build()));
        show("default accessor", () -> client(null).cookieHandler());
        CookieHandler.setDefault(null);
        Handler h = new Handler();
        HttpClient c = client(h);
        show("plain", () -> send(c, req("/x").header("X-Mine", "1").header("x-mine", "2").build()));
        h.answer = Map.of("Cookie", List.of("p=1", "q=2"));
        show("two values", () -> send(c, req("/x").build()));
        show("with own", () -> send(c, req("/x").header("Cookie", "mine=1").header("cookie", "mine=2").build()));
        h.answer = Map.of("Cookie2", List.of("$V=1"), "Cookie", List.of("p=1"), "X-Other", List.of("o"));
        show("other names", () -> send(c, req("/x").build()));
        h.answer = Map.of("cookie", List.of("low=1"));
        show("lower case name", () -> send(c, req("/x").build()));
        h.answer = Map.of("COOKIE", List.of("up=1"));
        show("upper case name", () -> send(c, req("/x").build()));
        h.answer = Map.of("Cookie", List.of());
        show("empty list", () -> send(c, req("/x").build()));
        h.answer = Map.of("Cookie", List.of(""));
        show("empty value", () -> send(c, req("/x").build()));
        h.answer = Map.of("Cookie", List.of("a=1\r\nInjected: 1"));
        show("crlf", () -> send(c, req("/x").build()));
        h.answer = Map.of("Cookie", List.of("a=\u00e9\u0100"));
        show("non ascii", () -> send(c, req("/x").build()));
        h.answer = Map.of("Host", List.of("evil"), "Content-Length", List.of("5"));
        show("restricted names", () -> send(c, req("/x").build()));
        h.answer = Map.of("Bad Name", List.of("v"));
        show("bad name", () -> send(c, req("/x").build()));
        h.answer = Map.of();
        show("set", () -> send(c, req("/set").build()));
        show("redirect", () -> send(c, req("/hop").header("Cookie", "mine=1").build()));
        h.answer = Map.of("Cookie", List.of("p=1"));
        show("redirect with answer", () -> send(c, req("/hop").build()));
        h.answer = Map.of();
        show("interim", () -> send(c, req("/early").build()));
        h.nothing = true;
        show("null answer", () -> send(c, req("/x").build()));
        h.nothing = false;
        for (String fail : new String[] {"io", "rt"}) {
            h.failGet = fail;
            show("get throws " + fail, () -> send(c, req("/x").build()));
            show("get throws async " + fail, () -> c.sendAsync(req("/x").build(), BodyHandlers.ofString()).get().statusCode());
            h.failGet = null; h.failPut = fail;
            show("put throws " + fail, () -> send(c, req("/x").build()));
            show("put throws async " + fail, () -> c.sendAsync(req("/x").build(), BodyHandlers.ofString()).get().statusCode());
            h.failPut = null;
        }
        CookieManager jar = new CookieManager();
        HttpClient j = client(jar);
        show("manager set", () -> send(j, req("/set").build()));
        show("manager get", () -> send(j, req("/after").build()));
        show("manager with own", () -> send(j, req("/after").header("Cookie", "mine=1").build()));
        show("manager bad", () -> send(j, req("/bad").build()) + names(jar.getCookieStore().getCookies()));
        server.close();
    }
}

class CookieFields {
    interface Body { Object run() throws Throwable; }
    static void show(String what, Body b) {
        String r;
        try { r = String.valueOf(b.run()); } catch (Throwable e) { r = "! " + e.getClass().getSimpleName() + (e.getCause() instanceof NullPointerException ? "" : ": " + e.getMessage()) + (e.getCause() == null ? "" : " / " + e.getCause().getClass().getSimpleName()); }
        System.out.println(what + " -> " + r.replaceAll(":[0-9]{4,5}", ":P") + (SEEN.isEmpty() ? "" : " " + SEEN));
        SEEN.clear();
    }
    static HttpCookie k(String n, String domain, String path) { HttpCookie c = new HttpCookie(n, "v"); c.setVersion(0); c.setDomain(domain); c.setPath(path); return c; }
    static String names(List<HttpCookie> l) { StringBuilder b = new StringBuilder(); for (HttpCookie c : l) b.append(c.getName()).append(' '); return b.toString(); }
    static URI u(String s) { return URI.create(s); }
    static final List<String> SEEN = Collections.synchronizedList(new ArrayList<>());

    static void serve(Socket s) {
        try (s) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String line;
            while ((line = in.readLine()) != null) {
                String path = line.split(" ")[1];
                StringBuilder got = new StringBuilder(path);
                String f;
                while ((f = in.readLine()) != null && !f.isEmpty()) if (!f.startsWith("Host") && !f.startsWith("User-Agent") && !f.startsWith("Content-Length") && !f.startsWith("Connection") && !f.startsWith("Upgrade") && !f.startsWith("HTTP2")) got.append(" {").append(f).append("}");
                SEEN.add(got.toString());
                String reply = path.startsWith("/set") ? "HTTP/1.1 200 OK\r\nSet-Cookie: a=1; Path=/\r\nset-cookie: b=2; Path=/\r\nContent-Length: 2\r\n\r\nok"
                        : path.startsWith("/hop") ? "HTTP/1.1 302 F\r\nSet-Cookie: h=3; Path=/\r\nLocation: /after\r\nContent-Length: 0\r\n\r\n"
                        : path.startsWith("/early") ? "HTTP/1.1 103 E\r\nSet-Cookie: e=1\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                        : path.startsWith("/bad") ? "HTTP/1.1 200 OK\r\nSet-Cookie: =nope\r\nSet-Cookie: c=1; Path=/\r\nContent-Length: 2\r\n\r\nok"
                        : "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok";
                s.getOutputStream().write(reply.getBytes());
            }
        } catch (IOException e) { }
    }

    static class Handler extends CookieHandler {
        Map<String, List<String>> answer = Map.of();
        String failGet, failPut;
        boolean nothing;
        public Map<String, List<String>> get(URI uri, Map<String, List<String>> h) throws IOException {
            SEEN.add("get " + uri.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + h + " " + h.getClass().getSimpleName().isEmpty() + " main=" + Thread.currentThread().getName().equals("main"));
            try { h.put("x", List.of("y")); SEEN.add("changed"); } catch (UnsupportedOperationException e) { SEEN.add("unmodifiable"); }
            if (failGet != null) { if (failGet.equals("iae")) throw new IllegalArgumentException("giae"); if (failGet.equals("io")) throw new IOException("gio"); throw new IllegalStateException("grt"); }
            return nothing ? null : answer;
        }
        public void put(URI uri, Map<String, List<String>> h) throws IOException {
            TreeMap<String, List<String>> t = new TreeMap<>(h); t.remove("content-length");
            SEEN.add("put " + uri.toString().replaceAll(":[0-9]{4,5}", ":P") + " " + t);
            try { h.put("x", List.of("y")); SEEN.add("changed"); } catch (UnsupportedOperationException e) { SEEN.add("unmodifiable"); }
            if (failPut != null) { if (failPut.equals("io")) throw new IOException("pio"); throw new IllegalStateException("prt"); }
        }
    }

    static String base;
    static HttpRequest.Builder req(String p) { return HttpRequest.newBuilder(u(base + p)).timeout(Duration.ofSeconds(5)); }
    static String send(HttpClient c, HttpRequest r) throws Exception { var a = c.send(r, BodyHandlers.ofString()); return a.statusCode() + " " + a.request().headers().map(); }
    static HttpClient client(CookieHandler h) {
        var b = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NORMAL);
        if (h != null) b.cookieHandler(h);
        return b.build();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== client");
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> { while (true) { try { Socket c = server.accept(); Thread h = new Thread(() -> serve(c)); h.setDaemon(true); h.start(); } catch (IOException e) { return; } } });
        t.setDaemon(true); t.start();
        base = "http://127.0.0.1:" + server.getLocalPort();
        Handler h = new Handler();
        HttpClient c = client(h);
        show("no handler, two own", () -> send(client(null), req("/x").header("Cookie", "mine=1").header("A", "1").header("cookie", "mine=2").header("Cookie2", "two").build()));
        show("empty map, two own", () -> send(c, req("/x").header("Cookie", "mine=1").header("cookie", "mine=2").header("Cookie2", "two").header("Cookie2", "three").build()));
        h.answer = Map.of("Cookie", List.of("good=1", "bad=\r\n"));
        show("one bad of two", () -> send(c, req("/x").build()));
        show("one bad of two, own", () -> send(c, req("/x").header("Cookie", "mine=1").build()));
        h.answer = Map.of("Cookie2", List.of("x", "y"), "Cookie", List.of("p=1"));
        show("cookie2 two", () -> send(c, req("/x").header("Cookie2", "own").build()));
        Map<String, List<String>> both = new LinkedHashMap<>();
        both.put("cookie", List.of("low=1")); both.put("Cookie", List.of("up=1"));
        h.answer = both;
        show("two spellings", () -> send(c, req("/x").build()));
        h.answer = Map.of("Cookie", List.of("p=1"));
        show("post", () -> send(c, req("/x").POST(HttpRequest.BodyPublishers.ofString("hi")).build()));
        h.answer = Map.of("Cookie", Arrays.asList("p=1", null));
        show("null value", () -> send(c, req("/x").build()));
        h.answer = new HashMap<>(); h.answer.put(null, List.of("v")); h.answer.put("Cookie", List.of("p=1"));
        show("null name", () -> send(c, req("/x").build()));
        h.answer = Map.of();
        h.failGet = "iae";
        show("get throws iae", () -> send(c, req("/x").build()));
        h.failGet = null;
        show("next works", () -> send(c, req("/x").build()));
        CookieHandler broken = new CookieHandler() {
            public Map<String, List<String>> get(URI u, Map<String, List<String>> x) { return Map.of(); }
            public void put(URI u, Map<String, List<String>> x) throws IOException { if (u.getPath().equals("/hop")) throw new IOException("on hop"); }
        };
        show("put throws on a redirect", () -> send(client(broken), req("/hop").build()));
        server.close();
    }
}

/** Run natively only: the hosts a domain in the store takes in. */
class CookieDomains {
    static void run() {
        String[] hosts = {"d.example", "www.d.example", "a.b.d.example", "xd.example", "D.EXAMPLE",
                "a.xd.example", "d.example.", "x.d.example.", "h", "h.local", "x.h.local", "1.2.3.4",
                "2.3.4", "[::1]", "[::a]"};
        for (int version = 0; version < 2; version++) {
            for (String domain : new String[] {".d.example", "d.example", ".example", "example",
                    "h.local", ".h.local", ".local", "d.example.", ".d.example.", ".2.3.4", "2.3.4",
                    "1.2.3.4", "[::1]", "[::A]"}) {
                CookieStore store = new CookieManager().getCookieStore();
                HttpCookie cookie = new HttpCookie("n", "v");
                cookie.setVersion(version);
                cookie.setDomain(domain);
                store.add(null, cookie);
                StringBuilder found = new StringBuilder();
                for (String host : hosts) {
                    if (!store.get(URI.create("http://" + host + "/")).isEmpty()) {
                        found.append(' ').append(host);
                    }
                }
                System.out.println("version " + version + " " + domain + " takes" + found);
            }
        }
    }
}

/** What the store and the manager do with every kind of domain, URI, port list and failure. */
class CookieTaking {
    static final String[] NAMES = {null, "", ".", "..", "..a", "a..", ".a.", ".a..", "a.b.", "a", "A", "a.", ".a",
            "b.com", "B.COM", ".b.com", ".B.com", "b.com.", ".b.com.", "x.b.com", "X.B.COM", "y.x.b.com", "xb.com",
            ".com", "com", ".local", ".LOCAL", "local", "a.local", ".a.local", "x.a.local", "1.2.3.4", ".3.4", "3.4",
            ".2.3.4", "[::1]", "::1", ".co.uk", "a..b", "..b.com", "x..b.com"};

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable thrown) throws T {
        throw (T) thrown;
    }

    /** A store that prints what it is given and throws {@code fromAdd} for the cookie named a. */
    static CookieStore printing(Throwable fromAdd) {
        return new CookieStore() {
            public void add(URI uri, HttpCookie c) {
                System.out.println("  add " + uri + " " + c.getName() + " dom=" + c.getDomain() + " path=" + c.getPath()
                        + " port=" + (c.getPortlist() == null ? null : "[" + c.getPortlist() + "]") + " v" + c.getVersion());
                if (fromAdd != null && c.getName().equals("a")) {
                    CookieTaking.<RuntimeException>sneak(fromAdd);
                }
            }
            public List<HttpCookie> get(URI uri) { return List.of(); }
            public List<HttpCookie> getCookies() { return List.of(); }
            public List<URI> getURIs() { return List.of(); }
            public boolean remove(URI uri, HttpCookie c) { return false; }
            public boolean removeAll() { return false; }
        };
    }

    static void put(CookieManager manager, String uri, String field, String... values) {
        System.out.println("put " + uri + " " + Arrays.toString(values));
        try {
            manager.put(URI.create(uri), Map.of(field, List.of(values)));
        } catch (Throwable thrown) {
            System.out.println("  ! " + thrown.getClass().getSimpleName());
        }
    }

    /** The store's domains beside hosts, without the pairs that {@code CookieDomains} holds. */
    static void stored() {
        String[] hosts = {"h", "H", "h.local", "x.h.local", "local", "d.example", "D.EXAMPLE", "www.d.example",
                "a.b.d.example", "xd.example", "d.example.", "x.d.example.", "example", "x.example"};
        String[] domains = {null, "", ".", "..", "..a", "a..", ".a.", "h", "H", ".h", "h.", "example", ".example",
                ".d.example", ".D.Example", "d.example.", ".d.example.", "www.d.example", ".local", "local",
                "h.local", ".h.local", "a..b", "d.example"};
        for (int version = 0; version < 2; version++) {
            for (String domain : domains) {
                CookieStore store = new CookieManager().getCookieStore();
                HttpCookie cookie = new HttpCookie("n", "v");
                cookie.setVersion(version);
                cookie.setDomain(domain);
                store.add(null, cookie);
                StringBuilder found = new StringBuilder();
                for (String host : hosts) {
                    if (domain != null && domain.equals("d.example") && host.equals("xd.example")) {
                        continue;
                    }
                    if (!store.get(URI.create("http://" + host + "/")).isEmpty()) {
                        found.append(' ').append(host);
                    }
                }
                System.out.println("stored v" + version + " [" + domain + "]" + found);
            }
            CookieStore store = new CookieManager().getCookieStore();
            HttpCookie cookie = new HttpCookie("n", "v");
            cookie.setVersion(version);
            cookie.setDomain("1.2.3.4");
            store.add(null, cookie);
            System.out.println("stored address " + store.get(URI.create("http://1.2.3.4/")).size());
        }
    }

    static void run() throws Exception {
        System.out.println("== matches");
        for (String domain : NAMES) {
            StringBuilder matched = new StringBuilder();
            for (String host : NAMES) {
                if (!CookieLabels.inside(domain, host) && HttpCookie.domainMatches(domain, host)) {
                    matched.append(" [").append(host).append(']');
                }
            }
            System.out.println("[" + domain + "] takes" + matched);
        }
        System.out.println("== stored");
        stored();
        System.out.println("== taking");
        CookieManager all = new CookieManager(printing(null), CookiePolicy.ACCEPT_ALL);
        for (String uri : new String[] {"http://h/", "http://h", "http://H.Example:8080/a/b", "http://h.example/a/b/",
                "http://h.example/a?x=/y", "http://h.example/a%2Fb/c%20d/e", "http://h.example//x", "http://[::1]:5/p",
                "http://1.2.3.4/p", "https://h.example/a/b", "HTTPS://h.example/", "ftp://h.example/a/b",
                "ws://h.example/", "wss://h.example/", "http://h.example:0/", "//h.example/a/b", "/a/b", "a/b", "rel",
                "", "file:/x/y", "mailto:a@b", "http://under_score/p", "http://h.local/", "http://u@h.example:81/p#f"}) {
            put(all, uri, "Set-Cookie", "n=1");
            put(all, uri, "Set-Cookie", "n=1; Port");
        }
        put(all, "mailto:a@b", "Set-Cookie", "n=1; Path=/x");
        put(all, "mailto:a@b", "Set-Cookie", "n=1; Path=/x; Domain=d.e; Port=\"80\"");
        for (String attributes : new String[] {"Path=", "Path", "Domain=", "Domain", "Domain=Other.ORG",
                "Domain=example", "Port=", "Port= ", "Port=\"\"", "Port=''", "Port=\" \"", "Version=1; Port",
                "Max-Age=0", "Secure"}) {
            put(all, "http://h.example:8080/a/b", "Set-Cookie", "n=1; " + attributes);
        }
        for (String ports : new String[] {"80", "81", "8080", "81,8080", " 8080 ", "x", "8080,x", "x,8080", ",", ",8080",
                ",,8080", "1,,8080", "8080,,1", "8080,", ",8080,", " ,8080", "a,b,8080", "1;8080", "1 ,8080", "1, 8080",
                "08080", "+8080", "-1", "8080.0", "0x50", "99999999999999999999,8080"}) {
            put(all, "http://h.example:8080/", "Set-Cookie", "n=1; Port=\"" + ports + "\"");
            CookieManager sending = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            HttpCookie cookie = new HttpCookie("n", "v");
            cookie.setVersion(0);
            cookie.setPath("/");
            cookie.setPortlist(ports);
            sending.getCookieStore().add(URI.create("http://h:8080/"), cookie);
            System.out.println("  sent " + sending.get(URI.create("http://h:8080/"), Map.of()).get("Cookie").size());
        }
        for (String uri : new String[] {"http://h.example/", "https://h.example/", "HTTPS://h.example/", "ftp://h.example/"}) {
            for (String ports : new String[] {"80", "443"}) {
                put(all, uri, "Set-Cookie", "n=1; Port=\"" + ports + "\"");
            }
        }
        System.out.println("== older first");
        for (int version = 0; version < 2; version++) {
            List<HttpCookie> made = new ArrayList<>();
            for (String name : new String[] {"c", "a", "b", "deeper"}) {
                HttpCookie cookie = new HttpCookie(name, "v");
                cookie.setVersion(version);
                cookie.setPath(name.equals("deeper") ? "/d/" : "/");
                made.add(cookie);
                Thread.sleep(20);
            }
            CookieStore store = printing(null);
            CookieStore held = new CookieStore() {
                public void add(URI uri, HttpCookie c) { store.add(uri, c); }
                public List<HttpCookie> get(URI uri) {
                    return List.of(made.get(1), (HttpCookie) made.get(0).clone(), made.get(3), made.get(2));
                }
                public List<HttpCookie> getCookies() { return made; }
                public List<URI> getURIs() { return List.of(); }
                public boolean remove(URI uri, HttpCookie c) { return false; }
                public boolean removeAll() { return false; }
            };
            System.out.println(new CookieManager(held, CookiePolicy.ACCEPT_ALL)
                    .get(URI.create("http://h/d/"), Map.of()).get("Cookie"));
        }
        System.out.println("== a policy or a store that throws");
        Throwable[] failures = {new IllegalStateException(), new IllegalArgumentException(), new NullPointerException(),
                new IOException(), new Exception(), new InterruptedException(), new Error(), new AssertionError(),
                new StackOverflowError(), new Throwable()};
        for (Throwable failure : failures) {
            System.out.println("-- " + failure.getClass().getSimpleName());
            CookieManager policy = new CookieManager(printing(null), (uri, cookie) -> {
                if (cookie.getName().equals("a")) {
                    CookieTaking.<RuntimeException>sneak(failure);
                }
                return true;
            });
            put(policy, "http://h/", "Set-Cookie2", "x=0;Version=1, a=1, y=2", "c=3");
            put(new CookieManager(printing(failure), CookiePolicy.ACCEPT_ALL), "http://h/", "Set-Cookie2",
                    "x=0;Version=1, a=1, y=2", "c=3");
        }
        System.out.println("== the original server");
        CookieManager original = new CookieManager(printing(null), CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        for (String uri : new String[] {"http://h/", "http://xb.com/", "http://y.x.b.com/", "http://x.b.com/",
                "http://[::1]/", "http://1.2.3.4/", "/rel"}) {
            for (String attributes : new String[] {"", "; Domain=b.com", "; Domain=.b.com", "; Domain=.local"}) {
                if (!(uri.equals("http://xb.com/") && attributes.equals("; Domain=b.com"))) {
                    put(original, uri, "Set-Cookie", "n=1" + attributes);
                }
            }
        }
        for (String uri : new String[] {"http://h/", "http://[::1]:5/p", "http://1.2.3.4/"}) {
            CookieManager there = new CookieManager();
            there.put(URI.create(uri), Map.of("Set-Cookie", List.of("n=1")));
            System.out.println("back to " + uri + " " + there.get(URI.create(uri), Map.of()).get("Cookie"));
        }
    }
}

/** What the policy is asked about and the store given, for each kind of address and attribute. */
class CookieCompleted {
    static void run() {
        System.out.println("== completed");
        for (boolean accept : new boolean[] {true, false}) {
            var manager = new CookieManager(CookieTaking.printing(null), (uri, c) -> {
                System.out.println("  ask " + uri + " dom=" + c.getDomain() + " path=" + c.getPath()
                        + " port=" + c.getPortlist() + " v" + c.getVersion());
                return accept;
            });
            for (String uri : new String[] {"http://H.Example:81/a/b?c=/d#/e", "http://h/a%20b/c", "http://[::1]", "a/b",
                    "//h", "http://under_score/a/", "mailto:a@b"}) {
                for (String attributes : new String[] {"", "; Path=/p", "; Path=\"\"", "; Domain=\"\"", "; Domain=d.e",
                        "; Port", "; Port=\"80\"", "; Port=\"81\"", "; Path=/p; Port", "; Path=/p; Port=\"80\"",
                        "; Path=/p; Port=\"81\""}) {
                    CookieTaking.put(manager, uri, "Set-Cookie", "n=1" + attributes);
                    CookieTaking.put(manager, uri, "Set-Cookie2", "n=1; Version=1" + attributes);
                }
            }
        }
    }
}

/** Which of a store's cookies get {@code $Version}: equal and unequal ones of both versions. */
class CookieVersioned {
    static HttpCookie cookie(String name, String value, int version, String path) {
        var cookie = new HttpCookie(name, value);
        cookie.setVersion(version);
        cookie.setDomain("a.example.com");
        cookie.setPath(path);
        return cookie;
    }

    static void ask(String label, HttpCookie... given) throws IOException {
        var store = new CookieStore() {
            public void add(URI uri, HttpCookie c) { }
            public List<HttpCookie> get(URI uri) { return List.of(given); }
            public List<HttpCookie> getCookies() { return List.of(given); }
            public List<URI> getURIs() { return List.of(); }
            public boolean remove(URI uri, HttpCookie c) { return false; }
            public boolean removeAll() { return false; }
        };
        var manager = new CookieManager(store, CookiePolicy.ACCEPT_ALL);
        System.out.println(label + ": " + manager.get(URI.create("http://a.example.com/p/q"), Map.of()));
    }

    static void run() throws Exception {
        System.out.println("== versions");
        ask("equal, 0 then 1", cookie("n", "zero", 0, "/p"), cookie("n", "one", 1, "/p"));
        ask("equal, 1 then 0", cookie("n", "one", 1, "/p"), cookie("n", "zero", 0, "/p"));
        ask("equal, 0 1 0", cookie("n", "a", 0, "/p"), cookie("n", "b", 1, "/p"), cookie("n", "c", 0, "/p"));
        ask("other names, 0 then 1", cookie("m", "zero", 0, "/p"), cookie("n", "one", 1, "/p"));
        ask("other names, 1 then 0", cookie("m", "one", 1, "/p"), cookie("n", "zero", 0, "/p"));
        ask("longer path second, 0 then 1", cookie("m", "zero", 0, "/"), cookie("n", "one", 1, "/p"));
        ask("longer path second, 1 then 0", cookie("m", "one", 1, "/"), cookie("n", "zero", 0, "/p"));
        var twice = cookie("n", "one", 1, "/p");
        ask("same object twice", twice, twice);
        // Every order of versions for two and three cookies, which differ in one way each.
        for (String difference : new String[] {"value", "port list", "age", "name case", "name", "path",
                "no domain", "first not sent"}) {
            for (int length = 2; length <= 3; length++) {
                for (int versions = 0; versions < 1 << length; versions++) {
                    var given = new HttpCookie[length];
                    var label = new StringBuilder(difference).append(' ');
                    for (int i = 0; i < length; i++) {
                        int version = versions >> i & 1;
                        label.append(version);
                        given[i] = cookie(difference.equals("name") && i == 1 ? "m" : difference.equals("name case")
                                && i == 1 ? "N" : "n", difference.equals("port list") ? "v" : "v" + i, version,
                                difference.equals("path") && i == 0 ? "/" : "/p");
                        switch (difference) {
                            case "port list" -> given[i].setPortlist(i == 0 ? null : i == 1 ? "80" : "80,81");
                            case "no domain" -> given[i].setDomain(i == 1 ? null : "a.example.com");
                            case "first not sent" -> given[i].setSecure(i == 0);
                            // Made apart, so that the one given last is the oldest.
                            case "age" -> Thread.sleep(5);
                            default -> { }
                        }
                    }
                    if (difference.equals("age")) {
                        Collections.reverse(Arrays.asList(given));
                    }
                    ask(label.toString(), given);
                }
            }
        }
    }
}

/** A domain without a leading dot beside a host that ends with it inside a label. */
class CookieLabels {
    static boolean inside(String domain, String host) {
        return domain != null && domain.equalsIgnoreCase("b.com") && host != null && host.equalsIgnoreCase("xb.com");
    }

    static void serve(Socket socket) {
        try (socket) {
            var in = socket.getInputStream();
            var head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int c = in.read();
                if (c < 0) return;
                head.append((char) c);
            }
            String set = head.toString().startsWith("GET http://xb.com/")
                    ? "Set-Cookie: old=1; Domain=b.com\r\nSet-Cookie2: new=1; Domain=b.com; Version=1\r\n" : "";
            String body = head.toString().lines().filter(line -> line.startsWith("Cookie:")).toList().toString();
            socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\n" + set + "Content-Length: "
                    + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            System.out.println("server " + e);
        }
    }

    static void run() throws Exception {
        System.out.println("== inside a label");
        for (String domain : CookieTaking.NAMES) {
            for (String host : CookieTaking.NAMES) {
                if (inside(domain, host)) {
                    System.out.println(domain + " takes " + host + " " + HttpCookie.domainMatches(domain, host));
                }
            }
        }
        // The server is reached as a proxy, which gives it any host's name.
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread accepting = new Thread(() -> {
            try {
                while (true) serve(server.accept());
            } catch (IOException e) {
                // Closed at the end.
            }
        });
        accepting.setDaemon(true);
        accepting.start();
        CookieManager manager = new CookieManager();
        try (server; var client = HttpClient.newBuilder().cookieHandler(manager)
                .proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", server.getLocalPort()))).build()) {
            for (String uri : new String[] {"http://xb.com/", "http://b.com/"}) {
                var answer = client.send(HttpRequest.newBuilder(URI.create(uri)).build(), BodyHandlers.ofString());
                System.out.println(uri + " received " + answer.body() + ", stored " + manager.getCookieStore().getCookies().size());
            }
        }
    }
}

/** A cookie that a second host of its domain sets again, and each way it can end. */
class CookieShared {
    static final URI A = URI.create("http://a.example.test/");
    static final URI B = URI.create("http://b.example.test/");

    static void set(CookieManager manager, URI from, String value, String attributes) throws IOException {
        manager.put(from, Map.of("Set-Cookie",
                List.of("sid=" + value + "; Domain=.example.test; Path=/; Version=1" + attributes)));
    }

    static void say(String what, CookieManager manager) throws IOException {
        System.out.println(what + ": a " + manager.get(A, Map.of()).get("Cookie") + ", b "
                + manager.get(B, Map.of()).get("Cookie") + ", stored "
                + manager.getCookieStore().getCookies().size());
    }

    static void run() throws Exception {
        System.out.println("== a cookie of two hosts");
        for (String end : new String[] {"replaced", "expired", "max-age 0", "max-age 0 from the first",
                "removed", "removed all"}) {
            CookieManager manager = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            set(manager, A, "old", "");
            set(manager, B, "new", end.equals("expired") ? "; Max-Age=1" : "");
            say(end + " set", manager);
            CookieStore store = manager.getCookieStore();
            switch (end) {
                case "expired" -> Thread.sleep(2200);
                case "max-age 0" -> set(manager, B, "x", "; Max-Age=0");
                case "max-age 0 from the first" -> set(manager, A, "x", "; Max-Age=0");
                case "removed" -> System.out.println(store.remove(B, store.getCookies().get(0)));
                case "removed all" -> System.out.println(store.removeAll());
                default -> { }
            }
            say(end, manager);
            say(end + " again", manager);
        }
    }
}

/** An address is listed only while it has a cookie (natively: the JVM goes on listing it). */
class CookieEntries {
    static void run() throws Exception {
        CookieStore store = new CookieManager().getCookieStore();
        URI one = URI.create("http://one.example/");
        URI two = URI.create("http://two.example/");
        HttpCookie kept = new HttpCookie("kept", "1");
        HttpCookie brief = new HttpCookie("brief", "1");
        brief.setMaxAge(1);
        store.add(one, kept);
        store.add(two, brief);
        System.out.println("entries " + store.getURIs());
        Thread.sleep(2200);
        System.out.println("expired " + store.getURIs());
        store.remove(null, kept);
        System.out.println("removed " + store.getURIs() + " " + store.removeAll());
    }
}

/** Each of these takes minutes if its time grows with the square of the length. */
class CookieCost {
    static void timed(String what, long from) {
        long took = (System.nanoTime() - from) / 1_000_000;
        System.out.println(what + (took < 45_000 ? " in proportion" : " took " + took + " ms"));
    }

    static void run() throws Exception {
        long from = System.nanoTime();
        HttpCookie parsed = HttpCookie.parse("a=b" + ";x".repeat(3_000_000)).get(0);
        timed("a header of attributes without values, " + parsed, from);

        from = System.nanoTime();
        CookieStore store = new CookieManager().getCookieStore();
        URI uri = URI.create("http://many.example/");
        int many = 100_000;
        for (int i = 0; i < many; i++) {
            store.add(uri, new HttpCookie("c" + i, "v"));
        }
        System.out.println("stored " + store.getCookies().size() + " " + store.get(uri).size());
        for (int i = 0; i < many; i += 2) {
            store.remove(uri, new HttpCookie("c" + i, "v"));
        }
        System.out.println("left " + store.get(uri).size());
        timed("adding and removing cookies", from);

        ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        Thread serving = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = server.accept();
                    InputStream in = socket.getInputStream();
                    byte[] piece = new byte[65536];
                    int ending = 0;
                    long bytes = 0;
                    for (int n; ending < 4 && (n = in.read(piece)) >= 0;) {
                        for (int i = 0; i < n && ending < 4; i++, bytes++) {
                            ending = piece[i] == "\r\n\r\n".charAt(ending) ? ending + 1
                                    : piece[i] == '\r' ? 1 : 0;
                        }
                    }
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\n"
                            + "Content-Length: " + Long.toString(bytes).length() + "\r\n\r\n" + bytes)
                            .getBytes(StandardCharsets.US_ASCII));
                    socket.close();
                }
            } catch (IOException ended) {
                // The program is over.
            }
        });
        serving.setDaemon(true);
        serving.start();
        URI local = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");

        from = System.nanoTime();
        List<String> values = Collections.nCopies(200_000, "n=1");
        CookieHandler handler = new CookieHandler() {
            public Map<String, List<String>> get(URI at, Map<String, List<String>> headers) {
                return Map.of("Cookie", values);
            }

            public void put(URI at, Map<String, List<String>> headers) {}
        };
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(handler).build();
        String sent = client.send(HttpRequest.newBuilder(local).build(),
                BodyHandlers.ofString()).body();
        System.out.println("head over a million " + (Long.parseLong(sent) > 1_000_000));
        timed("joining a handler's values", from);

        from = System.nanoTime();
        Authenticator none = new Authenticator() {};
        HttpClient asking = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .authenticator(none).build();
        URI deep = URI.create(local + "a/".repeat(150_000));
        System.out.println(asking.send(HttpRequest.newBuilder(deep).build(),
                BodyHandlers.ofString()).statusCode());
        timed("looking up a password for a deep path", from);
        System.exit(0);
    }
}

/** A handler that takes longer to answer than the request may take. */
class CookieSlow {
    static void run() throws Exception {
        System.out.println("== a handler slower than the time limit");
        ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(500);
        CookieHandler slow = new CookieHandler() {
            public Map<String, List<String>> get(URI uri, Map<String, List<String>> headers) {
                try {
                    Thread.sleep(900);
                } catch (InterruptedException e) {
                    System.out.println("interrupted");
                }
                return Map.of();
            }

            public void put(URI uri, Map<String, List<String>> headers) {}
        };
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(slow).build();
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + server.getLocalPort() + "/"))
                .timeout(Duration.ofMillis(300)).build();
        try {
            client.send(request, BodyHandlers.ofString());
        } catch (IOException late) {
            System.out.println("send " + late.getClass().getSimpleName() + " " + late.getMessage());
        }
        try {
            client.sendAsync(request, BodyHandlers.ofString()).get();
        } catch (java.util.concurrent.ExecutionException late) {
            System.out.println("sendAsync " + (late.getCause() instanceof HttpTimeoutException));
        }
        try (Socket reached = server.accept()) {
            System.out.println("something connected");
        } catch (SocketTimeoutException none) {
            System.out.println("nothing was sent");
        }
    }
}
