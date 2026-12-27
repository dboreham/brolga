import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

public class UrlFile {
    static String root;
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("uc");
        root = dir.toString();
        Files.writeString(dir.resolve("a.txt"), "hello\n");
        Files.writeString(dir.resolve("with space.html"), "<html></html>");
        dir.resolve("with space.html").toFile().setLastModified(1_000_000_000_000L);
        Files.writeString(dir.resolve("noext"), "%PDF-1");
        dir.resolve("noext").toFile().setLastModified(1_000_000_000_000L);
        Files.createDirectory(dir.resolve("sub"));
        Files.writeString(dir.resolve("sub/b"), "b");
        Files.writeString(dir.resolve("sub/C"), "C");
        dir.resolve("sub/b").toFile().setLastModified(1_000_000_000_000L);
        dir.resolve("a.txt").toFile().setLastModified(1_000_000_000_000L);
        dir.resolve("sub").toFile().setLastModified(1_000_000_000_000L);
        for (String name : new String[] {"a.txt", "with%20space.html", "with space.html", "noext", "sub", "sub/", "missing", "a.txt?q#r", "%zz", "a%2Etxt", "sub%2Fb"}) {
            look("file:" + root + "/" + name);
        }
        look("file://localhost" + root + "/a.txt");
        look("file://LOCALHOST" + root + "/a.txt");
        look("file://otherhost.invalid" + root + "/a.txt");
        look("file:a-relative-missing");
        URL u = new URL("file:" + root + "/a.txt");
        URLConnection c = u.openConnection();
        URLConnection c2 = u.openConnection();
        System.out.println("new each time " + (c != c2));
        step("working folder", () -> System.out.println(new URL("file:").openConnection().getContentType()));
        step("File.toURL", () -> System.out.println(clean(dir.resolve("a.txt").toFile().toURL().toString()) + " " + dir.resolve("a.txt").toFile().toURL().openStream().available()));
        step("File.toURL of a folder", () -> System.out.println(clean(dir.resolve("sub").toFile().toURL().toString())));
        c = u.openConnection();
        c.setDoInput(false);
        URLConnection c5 = c;
        step("getInputStream doInput=false", () -> System.out.println(new String(c5.getInputStream().readAllBytes())));
        c = u.openConnection();
        InputStream in1 = c.getInputStream();
        InputStream in2 = c.getInputStream();
        System.out.println("same stream " + (in1 == in2) + " mark " + in1.markSupported() + " avail " + in1.available());
        in1.close();
        URLConnection c6 = c;
        step("read after close", () -> System.out.println(c6.getInputStream().read()));
        step("openConnection NO_PROXY", () -> System.out.println(u.openConnection(Proxy.NO_PROXY).getContentLength()));
        step("openConnection proxy", () -> System.out.println(u.openConnection(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("localhost", 1))).getContentLength()));
        step("openConnection null", () -> u.openConnection(null));
        step("openStream", () -> System.out.println(new String(u.openStream().readAllBytes())));
        step("openStream missing", () -> new URL("file:" + root + "/nope").openStream());
        step("getContent txt", () -> show(u.getContent()));
        step("getContent html", () -> show(new URL("file:" + root + "/with%20space.html").getContent()));
        step("getContent noext", () -> show(new URL("file:" + root + "/noext").getContent()));
        step("getContent dir", () -> show(new URL("file:" + root + "/sub").getContent()));
        step("getContent classes", () -> show(u.getContent(new Class<?>[] {String.class, InputStream.class})));
        step("getContent classes2", () -> show(u.getContent(new Class<?>[] {InputStream.class})));
        step("getContent classes3", () -> show(u.getContent(new Class<?>[] {Integer.class})));
        step("more", UrlFile::more);
        step("unreadable", UrlFile::unreadable);
        step("delete before read", () -> {
            Path gone = Path.of(root, "gone");
            Files.writeString(gone, "xy");
            URLConnection g = gone.toUri().toURL().openConnection();
            g.connect();
            Files.delete(gone);
            System.out.println(g.getContentLength() + " " + new String(g.getInputStream().readAllBytes()));
        });
    }
    static void show(Object o) throws IOException {
        if (o == null) { System.out.println("null"); return; }
        System.out.println(o instanceof InputStream i ? "InputStream " + new String(i.readAllBytes()).replace("\n", "|") : o.getClass().getName() + " " + o);
    }
    interface Step { void run() throws Exception; }
    static void step(String name, Step s) {
        System.out.print(name + ": ");
        try { s.run(); System.out.println("ok"); }
        catch (Throwable t) { System.out.println(clean(t.toString()) + (t.getCause() == null ? "" : " cause " + clean(t.getCause().toString()))); }
    }
    static String clean(String s) { return root == null ? s : s.replace(root, "$D"); }
    static void look(String spec) {
        System.out.println("== " + clean(spec));
        try {
            URL u = new URL(spec);
            URLConnection c = u.openConnection();
            System.out.println("  http=" + (c instanceof HttpURLConnection) + " toStringEndsWithUrl=" + c.toString().endsWith(":" + u));
            step("  connect", c::connect);
            System.out.println("  type=" + c.getContentType() + " length=" + c.getContentLength() + " lenLong=" + c.getContentLengthLong() + " mod=" + c.getLastModified() + " date=" + c.getDate() + " exp=" + c.getExpiration() + " enc=" + c.getContentEncoding());
            System.out.println("  fields=" + c.getHeaderFields());
            for (int i = 0; i < 5; i++) {
                if (c.getHeaderFieldKey(i) == null && c.getHeaderField(i) == null) break;
                System.out.println("  [" + i + "] " + c.getHeaderFieldKey(i) + ": " + c.getHeaderField(i));
            }
            System.out.println("  CL=" + c.getHeaderField("CONTENT-LENGTH") + " int=" + c.getHeaderFieldInt("content-length", -7) + " date=" + c.getHeaderFieldDate("last-modified", -7));
            step("  read", () -> System.out.println(clean(new String(c.getInputStream().readAllBytes()).replace("\n", "|"))));
        } catch (Throwable t) {
            System.out.println("  " + clean(t.toString()));
        }
    }
    static void shape(URLConnection c) throws Exception {
        for (int i = 0; i < 4 && c.getHeaderFieldKey(i) != null; i++) System.out.print(" [" + c.getHeaderFieldKey(i) + "=" + (i == 0 || c.getHeaderFieldKey(i).equals("content-type") ? c.getHeaderField(i) : "..") + "]");
        System.out.print(" type=" + c.getContentType() + " len=" + c.getContentLength() + " map=" + c.getHeaderFields().keySet());
    }
    static void more() throws Exception {
        Path d = Files.createTempDirectory("uf");
        String before = root;
        root = d.toString();
        Files.writeString(d.resolve("noext"), "<html>");
        Files.writeString(d.resolve("x.txt"), "t");
        Files.writeString(d.resolve("e"), "");
        Files.createDirectory(d.resolve("empty"));
        Files.writeString(d.resolve("locked"), "no");
        d.resolve("locked").toFile().setReadable(false);
        for (String s : new String[] {"/noext", "/x.txt", "/e", "/empty", "/locked", "/x.txt/y", "/missing"}) {
            step(s, () -> shape(new URL("file:" + root + s).openConnection()));
            step(s + " connect", () -> new URL("file:" + root + s).openConnection().connect());
        }
        for (String s : new String[] {"file://other.invalid/x", "file://LocalHost" + root + "/x.txt", "file://127.0.0.1" + root + "/x.txt", "file://~" + root + "/x.txt", "file:%zz", "file:%2", "file:/%FF", "file:/%c3%a9", "file:/a%00b", "file:" + root + "/a+b", "file:" + root + "%2Fx.txt"}) {
            System.out.println("== " + s.replace(root, "$D"));
            step("  new", () -> new URL(s));
            step("  open", () -> new URL(s).openConnection());
            step("  stream", () -> new URL(s).openStream().close());
        }
        step("after failed connect", () -> {
            var c = new URL("file:" + root + "/missing").openConnection();
            try { c.connect(); } catch (IOException e) {}
            try { c.setDoOutput(true); System.out.print("still unconnected"); } catch (IllegalStateException e) { System.out.print("connected"); }
        });
        step("getter connects", () -> {
            var c = new URL("file:" + root + "/x.txt").openConnection();
            c.getDate();
            try { c.setDoOutput(true); System.out.print("unconnected by getDate"); } catch (IllegalStateException e) { System.out.print("connected"); }
            var f = new URL("file:" + root + "/x.txt").openConnection();
            f.getHeaderFieldKey(0);
            try { f.setDoOutput(true); System.out.print(" unconnected"); } catch (IllegalStateException e) { System.out.print(" connected"); }
        });
        step("grows", () -> {
            Files.writeString(Path.of(root, "later"), "hey");
            var c = new URL("file:" + root + "/later").openConnection();
            System.out.print(c.getContentLength() + " ");
            Files.writeString(Path.of(root, "later"), "heyhey");
            System.out.print(c.getContentLength() + " " + c.getHeaderField("content-length"));
        });
        step("closed then again", () -> {
            var c = new URL("file:" + root + "/x.txt").openConnection();
            c.getInputStream().close();
            var in = c.getInputStream();
            System.out.print(in.available());
        });
        URLConnection.setFileNameMap(n -> { System.out.print(" map(" + n.replace(root, "$D") + ")"); return n.endsWith("noext") ? "my/type" : null; });
        step("own map", () -> shape(new URL("file:" + root + "/noext").openConnection()));
        step("own map txt", () -> shape(new URL("file:" + root + "/x%2Etxt?q").openConnection()));
        step("own map dir", () -> shape(new URL("file:" + root + "/empty").openConnection()));
        URLConnection.setFileNameMap(null);
        root = before;
    }

    static void unreadable() throws Exception {
        Path ue = Files.createTempDirectory("ue");
        Path locked = Files.createDirectory(ue.resolve("locked.gif"));
        locked.toFile().setReadable(false);
        Files.writeString(ue.resolve("shut.html"), "x");
        ue.resolve("shut.html").toFile().setReadable(false);
        for (String s : new String[] {"/missing.txt", "/missing.txt?a.gif", "/shut.html", "/locked.gif", "/."}) {
            var c = new URL("file:" + ue + s).openConnection();
            try { c.connect(); System.out.println(s + " connected"); } catch (Exception e) { System.out.println(s + " " + e.toString().replace(ue.toString(), "$D")); }
            System.out.println("  type=" + c.getContentType() + " len=" + c.getContentLength() + " fields=" + c.getHeaderFields().keySet() + " again=" + c.getContentType() + " " + c.getHeaderField("content-type"));
        }
        var u = new URL("file:/dev/null").openConnection();
        System.out.println(u.getContentType() + " " + u.getContentLength() + " " + u.getInputStream().read());
    }
}
