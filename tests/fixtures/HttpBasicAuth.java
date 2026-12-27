import com.sun.net.httpserver.*;
import com.sun.net.httpserver.Authenticator;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.*;
import java.util.*;

/**
 * What {@code BasicAuthenticator} answers for each shape of {@code Authorization} field: called
 * directly, so that the field arrives as written, and through a server.
 */
public class HttpBasicAuth {
    static String esc(Object o) {
        StringBuilder b = new StringBuilder();
        for (char c : String.valueOf(o).toCharArray()) { if (c < 32 || c > 126) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
        return b.toString();
    }
    static class Stub extends HttpExchange {
        final Headers in = new Headers(), out = new Headers();
        public Headers getRequestHeaders() { return in; }
        public Headers getResponseHeaders() { return out; }
        public URI getRequestURI() { return URI.create("/"); }
        public String getRequestMethod() { return "GET"; }
        public HttpContext getHttpContext() { return null; }
        public void close() {}
        public InputStream getRequestBody() { return null; }
        public OutputStream getResponseBody() { return null; }
        public void sendResponseHeaders(int a, long b) { System.out.println("  SENT " + a); }
        public InetSocketAddress getRemoteAddress() { return null; }
        public int getResponseCode() { return -1; }
        public InetSocketAddress getLocalAddress() { return null; }
        public String getProtocol() { return "HTTP/1.1"; }
        public Object getAttribute(String n) { return null; }
        public void setAttribute(String n, Object v) {}
        public void setStreams(InputStream i, OutputStream o) {}
        public HttpPrincipal getPrincipal() { return null; }
    }
    static class Auth extends BasicAuthenticator {
        Auth(String realm) { super(realm); }
        Auth(String realm, Charset c) { super(realm, c); }
        public boolean checkCredentials(String u, String p) {
            System.out.println("  check [" + esc(u) + "] [" + esc(p) + "]");
            if (u.equals("throw")) throw new IllegalStateException("boom");
            return !u.startsWith("no");
        }
        @Override public Result authenticate(HttpExchange t) {
            if (t.getRequestURI().getPath().endsWith("/preset")) t.getResponseHeaders().add("WWW-Authenticate", "Other x");
            Result r = super.authenticate(t);
            String d = r.getClass().getSimpleName();
            if (r instanceof Retry x) d += " " + x.getResponseCode();
            if (r instanceof Failure x) d += " " + x.getResponseCode();
            if (r instanceof Success x) d += " " + esc(x.getPrincipal().getUsername()) + " @ " + esc(x.getPrincipal().getRealm());
            System.out.println("  result " + d + " headers " + esc(t.getResponseHeaders()));
            return r;
        }
    }
    static String b64(String s, Charset c) { return Base64.getEncoder().encodeToString(s.getBytes(c)); }
    static String b64(String s) { return b64(s, StandardCharsets.UTF_8); }
    static void run(Charset c, Stub t, String what) {
        System.out.println(what);
        BasicAuthenticator a = new BasicAuthenticator("r", c) {
            public boolean checkCredentials(String u, String p) {
                System.out.println("  check [" + esc(u) + "] [" + esc(p) + "] out " + esc(t.out));
                if (u.equals("throw")) throw new IllegalStateException("boom");
                return !u.startsWith("no");
            }
        };
        try {
            Authenticator.Result r = a.authenticate(t);
            String d = r.getClass().getSimpleName();
            if (r instanceof Authenticator.Retry x) d += " " + x.getResponseCode();
            if (r instanceof Authenticator.Failure x) d += " " + x.getResponseCode();
            System.out.println("  " + d + " " + esc(t.out));
        } catch (Exception e) {
            System.out.println("  ! " + e.getClass().getName() + " " + esc(t.out));
        }
    }

    static void direct() {
        String g = "dXNlcjpwdw==";
        String[] values = {"", " ", "Basic", "Basic ", "Basic  ", "Basic\t", "Basic\t" + g, "Basic \t" + g, "Basic  " + g, " Basic " + g, "\tBasic " + g, "Basic " + g + " ", "Basic " + g + "\t", "Basic " + g + "  ", "Basic " + g + " x", "Basic " + g + "\r\n x", "Basic\r\n " + g,
            "Basic " + g, "BASIC " + g, "Bas\u00efc " + g, "Basic\u00a0" + g, "Basicx " + g, " ", "Basic !", "Basic a", "Basic dXNlcjpwdw=", "Basic dXNlcnB3", "Basic caf\u00e9", "Basic =", "Basic " + g + "=", "Basic =x", "Bearer !", "Bearer", "x"};
        for (String cs : new String[] {"UTF-8", "ISO-8859-1"}) {
            Charset c = Charset.forName(cs);
            for (String v : values) {
                Stub t = new Stub();
                t.in.set("authorization", v);
                run(c, t, esc(cs + " [" + v + "]"));
            }
        }
        Charset u = StandardCharsets.UTF_8;
        Stub t = new Stub();
        run(u, t, "none");
        t = new Stub(); t.in.put("Authorization", new ArrayList<>()); run(u, t, "empty list");
        for (String name : new String[] {"throw", "no", "yes"}) {
            t = new Stub(); t.out.add("WWW-Authenticate", "A"); t.out.add("WWW-Authenticate", "B");
            t.in.set("Authorization", "Basic " + Base64.getEncoder().encodeToString((name + ":p").getBytes()));
            run(u, t, "preset " + name);
        }
        t = new Stub(); t.out.add("WWW-Authenticate", "A"); run(u, t, "preset none");
        t = new Stub(); t.out.add("WWW-Authenticate", "A"); t.in.set("Authorization", "Bearer x"); run(u, t, "preset bearer");
        t = new Stub(); t.out.add("WWW-Authenticate", "A"); t.in.set("Authorization", "Basic !"); run(u, t, "preset broken");
        for (Charset c : new Charset[] {Charset.forName("utf8"), StandardCharsets.UTF_16, StandardCharsets.US_ASCII}) run(c, new Stub(), "challenge " + c);
        }

    /** A tab between words is left to {@code direct}: the JVM's server hands it on as a space. */
    static void wire() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        HttpHandler h = e -> { System.out.println("  handler " + e.getPrincipal()); e.sendResponseHeaders(200, -1); e.close(); };
        s.createContext("/utf", h).setAuthenticator(new Auth("r", StandardCharsets.UTF_8));
        s.createContext("/latin", h).setAuthenticator(new Auth("r", StandardCharsets.ISO_8859_1));
        s.createContext("/default", h).setAuthenticator(new Auth("a\\\"b c"));
        s.createContext("/ascii", h).setAuthenticator(new Auth("r", StandardCharsets.US_ASCII));
        s.createContext("/u16", h).setAuthenticator(new Auth("r", StandardCharsets.UTF_16BE));
        s.start();
        String good = b64("user:pw");
        List<String> cases = new ArrayList<>(Arrays.asList(
            null, "", "Bearer abc", "Bearer", "Digest x=y", "Basic " + good, "basic " + good, "BASIC " + good, "bAsIc " + good,
            "Basic", "Basic ", "Basic    ", "Basic  " + good, "Basic   " + good, "Basic \t" + good, "Basic " + good + " ", "Basic " + good + "\t", " Basic " + good,
            "Basic " + good + " x", "Basic x " + good, "Basic " + good + ", Bearer x", "Bearer x, Basic " + good, "Basic" + good, "Basicx " + good, "Basi " + good, "B " + good,
            "Basic !!!!", "Basic a", "Basic ab", "Basic abc", "Basic =", "Basic ====", "Basic " + b64("ab:c") + "=", "Basic dXNlcjpwdw", "Basic dXNlcjpwdw=", "Basic dXNlcjpwdw==", "Basic dXNl cjpwdw==",
            "Basic " + Base64.getUrlEncoder().encodeToString("u:\u00fb\u00ff\u00fe".getBytes(StandardCharsets.ISO_8859_1)), "Basic " + b64("u:\u00fb\u00ff\u00fe", StandardCharsets.ISO_8859_1),
            "Basic " + b64("userpw"), "Basic " + b64(""), "Basic " + b64(":"), "Basic " + b64(":pw"), "Basic " + b64("user:"), "Basic " + b64("user:a:b:"), "Basic " + b64("::"),
            "Basic " + b64("\u00e9l\u20ac:p\u00e4", StandardCharsets.UTF_8), "Basic " + b64("\u00e9l:p\u00e4", StandardCharsets.ISO_8859_1),
            "Basic " + b64("\u0000u:p", StandardCharsets.UTF_16BE), "Basic " + b64("u:p\r\n"), "Basic " + b64(" u : p "), "Basic " + b64("\ufeffu:p"),
            "Basic " + b64("no:pw"), "Basic " + b64("throw:pw"), "Basic caf\u00e9"));
        for (String path : new String[] {"utf", "latin"}) for (String c : cases) go(s, "/" + path, c == null ? new String[0] : new String[] {c});
        for (String path : new String[] {"default", "ascii", "u16", "utf/preset"}) for (String c : Arrays.asList(null, "Basic " + good, "Basic " + b64("no:pw"), "Basic " + b64("u:\u00e9"), "Basic " + b64("\u0000u\u0000:\u0000p"), "Basic zz")) go(s, "/" + path, c == null ? new String[0] : new String[] {c});
        String bad = "Basic " + b64("no:pw"), ok = "Basic " + good;
        for (String[] two : new String[][] {{ok, bad}, {bad, ok}, {"Bearer x", ok}, {ok, "Bearer x"}, {"", ok}, {"Basic !", ok}}) go(s, "/utf", two);
        s.stop(0);
        }

    static void go(HttpServer s, String path, String[] auth) throws IOException {
        StringBuilder q = new StringBuilder("GET " + path + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n");
        for (String a : auth) q.append("Authorization: ").append(a).append("\r\n");
        q.append("\r\n");
        System.out.println(path + " " + esc(Arrays.toString(auth)));
        try (Socket k = new Socket("127.0.0.1", s.getAddress().getPort())) {
            k.setSoTimeout(5000);
            k.getOutputStream().write(q.toString().getBytes(StandardCharsets.ISO_8859_1));
            String a = new String(k.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            System.out.println("  -> " + esc(a.replaceAll("Date: [^\r]*\r\n", "")));
        } catch (IOException e) { System.out.println("  -> " + e.getClass().getSimpleName()); }
    }

    public static void main(String[] args) throws Exception {
        direct();
        wire();
    }
}
