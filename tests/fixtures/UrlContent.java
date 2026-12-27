import java.io.*;
import java.net.*;
import java.util.*;

public class UrlContent {
    static final class Mine extends URLStreamHandler {
        protected URLConnection openConnection(URL u) {
            return new URLConnection(u) {
                public void connect() { System.out.println("  connect called"); connected = true; }
            };
        }
    }
    static final class Typed extends URLConnection {
        final String type;
        Typed(URL u, String type) { super(u); this.type = type; }
        public void connect() {}
        public String getContentType() { return type; }
        public InputStream getInputStream() { return new ByteArrayInputStream("abc".getBytes()); }
    }
    interface Step { void run() throws Exception; }
    static void step(String name, Step s) {
        System.out.print(name + ": ");
        try { s.run(); System.out.println("ok"); }
        catch (NullPointerException e) { System.out.println("NullPointerException"); }
        catch (Throwable t) { System.out.println(t); }
    }
    public static void main(String[] args) throws Exception {
        URL mine = URL.of(URI.create("mine:x"), new Mine());
        for (String type : new String[] {null, "text/plain", "text/plain; charset=x", "TEXT/PLAIN", "image/bmp", "image/tiff", "IMAGE/GIF", "audio/mpeg", "content/unknown", "unknown/unknown", "text/html", "text/xml", "application/json", "application/octet-stream", "bad", "", "multipart/mixed", "application/zip"}) {
            step("getContent " + type, () -> {
                Object o = new Typed(mine, type).getContent();
                System.out.println(o instanceof InputStream i ? "stream " + i.read() : o == null ? "null" : "other " + o.getClass().getName().replaceAll("^sun\\..*", "(internal)"));
            });
        }
        step("getContent classes stream", () -> System.out.println(new Typed(mine, "x/y").getContent(new Class<?>[] {String.class, InputStream.class}) instanceof InputStream));
        step("getContent classes null", () -> new Typed(mine, "x/y").getContent((Class[]) null));
        URLConnection.setContentHandlerFactory(type -> {
            System.out.println("  factory asked " + type);
            if (type.equals("q/throw")) throw new IllegalStateException("boom");
            return type.startsWith("x/") || type.startsWith("q/n") || type.startsWith("text/") || type.startsWith(" q") || type.startsWith("TEXT") ? new ContentHandler() {
                public Object getContent(URLConnection c) { return "made " + type; }
            } : null;
        });
        step("ch x/a", () -> System.out.println(new Typed(mine, "x/a").getContent()));
        step("ch x/a again", () -> System.out.println(new Typed(mine, "x/a").getContent()));
        step("ch X/A", () -> System.out.println(new Typed(mine, "X/A").getContent() instanceof InputStream));
        step("ch x/a;p", () -> System.out.println(new Typed(mine, "x/a; charset=1").getContent()));
        step("ch classes", () -> System.out.println(new Typed(mine, "x/a").getContent(new Class<?>[] {Integer.class})));
        step("ch classes s", () -> System.out.println(new Typed(mine, "x/a").getContent(new Class<?>[] {String.class})));
        step("ch none", () -> System.out.println(new Typed(mine, "y/a").getContent() instanceof InputStream));
        step("ch null type", () -> System.out.println(new Typed(mine, null).getContent() instanceof InputStream));
        step("content handler base", () -> {
            ContentHandler h = new ContentHandler() {
                public Object getContent(URLConnection x) { System.out.println("    one arg"); return "s"; }
            };
            System.out.println(h.getContent(new Typed(null, "a/b"), new Class<?>[] {Object.class, String.class}));
            System.out.println(h.getContent(new Typed(null, "a/b"), new Class<?>[] {Integer.class}));
            System.out.println(h.getContent(new Typed(null, "a/b"), new Class<?>[0]));
            try { h.getContent(new Typed(null, "a/b"), (Class[]) null); } catch (Exception e) { System.out.println(e.getClass().getName()); }
        });
        step("ch twice", () -> URLConnection.setContentHandlerFactory(t -> null));
        for (String type : new String[] {"text/plain", "q/none", "image/bmp", "q/new", "q/new",
                "q/throw", "TEXT/PLAIN", "text/plain ; x", " q/sp "}) {
            step("cached " + type, () -> {
                Object o = new Typed(mine, type).getContent();
                System.out.println(o instanceof InputStream ? "stream" : o);
            });
        }
    }
}
