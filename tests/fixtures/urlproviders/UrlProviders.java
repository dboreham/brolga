import java.io.*;
import java.net.*;
import java.net.spi.URLStreamHandlerProvider;
import java.util.*;

public class UrlProviders {
    public static class Ch implements ContentHandlerFactory {
        public Ch() { System.out.println("    . new Ch"); }
        public ContentHandler createContentHandler(String t) {
            System.out.println("    . Ch asked " + t);
            return t.equals("s/one") || t.equals("text/plain") ? new ContentHandler() { public Object getContent(URLConnection c) { return "from Ch " + t; } } : null;
        }
    }
    public static class Ch2 implements ContentHandlerFactory {
        public Ch2() { System.out.println("    . new Ch2"); }
        public ContentHandler createContentHandler(String t) {
            System.out.println("    . Ch2 asked " + t);
            return t.startsWith("s/") ? new ContentHandler() { public Object getContent(URLConnection c) { return "from Ch2 " + t; } } : null;
        }
    }
    public static class Sp extends URLStreamHandlerProvider {
        public Sp() { System.out.println("    . new Sp"); }
        public URLStreamHandler createURLStreamHandler(String p) {
            System.out.println("    . Sp asked " + p);
            return p.equals("svc") || p.equals("http") || p.equals("file") || p.equals("jar") || p.equals("mailto") ? new URLStreamHandler() {
                protected URLConnection openConnection(URL u) { return new Typed(u, p); }
            } : null;
        }
    }
    static class Typed extends URLConnection {
        final String type;
        Typed(URL u, String type) { super(u); this.type = type; }
        public void connect() {}
        public String getContentType() { return type; }
        public InputStream getInputStream() { return new ByteArrayInputStream("abc".getBytes()); }
    }
    /** Asks for a URL of its own kind while being asked, which is refused. */
    public static class Loop extends URLStreamHandlerProvider {
        @Override
        public URLStreamHandler createURLStreamHandler(String p) {
            if (p.equals("loop")) {
                try {
                    new URL("loop:inner");
                } catch (java.net.MalformedURLException e) {
                    System.out.println(e);
                }
            }
            return null;
        }
    }

    static void content(String t) {
        try { Object o = new Typed(null, t).getContent(); System.out.println(t + " -> " + (o instanceof String s ? s : "stream")); }
        catch (Throwable e) { System.out.println(t + " -> " + e); }
    }
    static void url(String s) {
        try { URL u = new URL(s); System.out.println(s + " -> " + (u.openConnection().getClass().getName().startsWith("UrlProviders") ? "provided" : "built-in")); }
        catch (Throwable e) { System.out.println(s + " -> " + e); }
    }
    public static void main(String[] args) {
        content("s/one"); content("s/one"); content("s/two"); content("t/x"); content("text/plain; a=b");
        url("svc:a"); url("svc:b"); url("http://h/"); url("http://h/2"); url("file:/x"); url("mailto:a@b"); url("nope:x"); url("nope:x");
        try { url("loop:x"); } catch (Error e) { System.out.println(e); }
        url("after:x");
        URLConnection.setContentHandlerFactory(t -> t.equals("s/one") ? new ContentHandler() { public Object getContent(URLConnection c) { return "from set"; } } : null);
        System.out.println("-- set factories");
        content("s/one"); content("s/two");
        URL.setURLStreamHandlerFactory(p -> { System.out.println("    . set asked " + p); return null; });
        url("svc:c"); url("http://h/3");
    }
}
