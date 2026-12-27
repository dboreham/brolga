import java.io.*;
import java.net.*;
import java.util.*;

public class UrlOwnHandler {
    static final class Mine extends URLStreamHandler {
        protected URLConnection openConnection(URL u) {
            return new URLConnection(u) {
                public void connect() { System.out.println("  connect called"); connected = true; }
            };
        }
    }
    interface Step { void run() throws Exception; }
    static void step(String name, Step s) {
        System.out.print(name + ": ");
        try { s.run(); System.out.println("ok"); }
        catch (NullPointerException e) { System.out.println("NullPointerException"); }
        catch (Throwable t) { System.out.println(t + (t.getCause() == null ? "" : " cause " + t.getCause())); }
    }
    public static void main(String[] args) throws Exception {
        step("unknown", () -> new URL("foo:bar"));
        step("mailto conn", () -> new URL("mailto:a@b").openConnection().getInputStream());
        URL mine = URL.of(URI.create("mine:x"), new Mine());
        step("own", () -> {
            var c = mine.openConnection();
            System.out.println("toStringEnds=" + c.toString().endsWith(":mine:x") + " in=");
            step("  in", c::getInputStream);
            step("  out", c::getOutputStream);
            System.out.println("  type=" + c.getContentType() + " len=" + c.getContentLength() + " date=" + c.getDate() + " mod=" + c.getLastModified() + " fields=" + c.getHeaderFields() + " f0=" + c.getHeaderField(0) + " k0=" + c.getHeaderFieldKey(0));
            step("  content", () -> System.out.println(c.getContent()));
        });
        step("own proxy", () -> mine.openConnection(Proxy.NO_PROXY));
        step("own proxy null", () -> mine.openConnection(null));
        step("own openStream", () -> mine.openStream());
        step("own getContent", () -> mine.getContent());
        step("base defaults", () -> {
            class H extends URLStreamHandler {
                protected URLConnection openConnection(URL u) { return null; }
                void go(URL u) throws Exception {
                    step("  getHostAddress empty", () -> System.out.println(getHostAddress(u)));
                    step("  getHostAddress", () -> System.out.println(getHostAddress(new URL("http://localhost/")).getHostAddress().startsWith("127")));
                    step("  getHostAddress bad", () -> System.out.println(getHostAddress(new URL("http://no.such.invalid/"))));
                    step("  openConnection(u, null)", () -> openConnection(u, null));
                    step("  openConnection(null, p)", () -> openConnection(null, Proxy.NO_PROXY));
                    step("  openConnection(u, p)", () -> openConnection(u, Proxy.NO_PROXY));
                }
            }
            H h = new H();
            h.go(URL.of(URI.create("h:x"), h));
            step("  null conn", () -> System.out.println(URL.of(URI.create("h:x"), h).openConnection()));
            step("  null stream", () -> URL.of(URI.create("h:x"), h).openStream());
        });
        URL.setURLStreamHandlerFactory(p -> { System.out.println("  asked " + p); return p.equals("http") || p.equals("foo") || p.equals("jar") ? new Mine() : null; });
        step("factory http", () -> System.out.println(new URL("http://h/").openConnection() instanceof HttpURLConnection));
        step("factory foo", () -> new URL("foo:x").openConnection().connect());
        step("factory jar", () -> System.out.println(new URL("jar:file:/x!/y").openConnection() instanceof HttpURLConnection));
        step("factory file", () -> System.out.println(new URL("file:/x").openConnection().getContentLength()));
        step("factory twice", () -> URL.setURLStreamHandlerFactory(p -> null));
    }
}
