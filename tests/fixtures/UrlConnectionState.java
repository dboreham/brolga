import java.io.*;
import java.net.*;
import java.util.*;


public class UrlConnectionState {
    static Map<String, String> fields = new HashMap<>();
    static boolean trace = true;
    static class Traced extends URLConnection {
        Traced(URL u) { super(u); }
        static void t(String s) { if (trace) System.out.println("    . " + s); }
        public void connect() { t("connect"); connected = true; }
        void mark() { connected = true; }
        @Override public String getHeaderField(String n) { t("getHeaderField(" + n + ")"); return fields.get(n); }
        @Override public int getHeaderFieldInt(String n, int d) { t("getHeaderFieldInt(" + n + "," + d + ")"); return super.getHeaderFieldInt(n, d); }
        @Override public long getHeaderFieldLong(String n, long d) { t("getHeaderFieldLong(" + n + "," + d + ")"); return super.getHeaderFieldLong(n, d); }
        @Override public long getHeaderFieldDate(String n, long d) { t("getHeaderFieldDate(" + n + "," + d + ")"); return super.getHeaderFieldDate(n, d); }
        @Override public long getContentLengthLong() { t("getContentLengthLong"); return super.getContentLengthLong(); }
        @Override public int getContentLength() { t("getContentLength"); return super.getContentLength(); }
        @Override public String getContentType() { t("getContentType"); return super.getContentType(); }
        @Override public InputStream getInputStream() { t("getInputStream"); return new ByteArrayInputStream("abc".getBytes()); }
    }
    interface Step { void run() throws Exception; }
    static void step(String name, Step s) {
        System.out.println("== " + name);
        try { s.run(); } catch (Throwable e) { System.out.println("    ! " + e); }
    }
    static void states() throws Exception {
        java.io.File file = java.io.File.createTempFile("state", ".txt");
        file.deleteOnExit();
        URL u = file.toURI().toURL();
        defaults(u.openConnection());
        setters("unconnected", u.openConnection());
        URLConnection open = u.openConnection();
        open.connect();
        open.connect();
        setters("connected", open);
        step("getOutputStream", () -> u.openConnection().getOutputStream());
        step("openConnection null", () -> u.openConnection(null));
    }

    public static void main(String[] args) throws Exception {
        states();
        URL u = new URL("file:/x");
        var c = new Traced(u);
        step("len", () -> System.out.println(c.getContentLength()));
        step("lenLong", () -> System.out.println(c.getContentLengthLong()));
        step("type", () -> System.out.println(c.getContentType()));
        step("enc", () -> System.out.println(c.getContentEncoding()));
        step("date", () -> System.out.println(c.getDate()));
        step("exp", () -> System.out.println(c.getExpiration()));
        step("mod", () -> System.out.println(c.getLastModified()));
        step("mod again", () -> { fields.put("last-modified", "Sun, 06 Nov 1994 08:49:37 GMT"); System.out.println(c.getLastModified()); System.out.println(c.getLastModified()); });
        step("fields", () -> System.out.println(c.getHeaderFields() + " " + c.getHeaderField(0) + " " + c.getHeaderFieldKey(0)));
        step("content", () -> System.out.println(c.getContent() instanceof InputStream));
        step("content classes", () -> System.out.println(c.getContent(new Class<?>[] {InputStream.class}) != null));
        trace = false;
        step("content text", () -> { fields.put("content-type", "text/plain"); System.out.println(c.getContent() instanceof InputStream); });
        trace = true;
        trace = false;
        step("lengths", () -> {
            for (String v : new String[] {"5", "2147483647", "2147483648", "-5", "+5", " 5", "5 ", "x", "", "99999999999999999999"}) {
                fields.put("content-length", v);
                System.out.println("[" + v + "] " + c.getContentLength() + " " + c.getContentLengthLong() + " " + c.getHeaderFieldInt("content-length", -7) + " " + c.getHeaderFieldLong("content-length", -7));
            }
        });
        step("dates", () -> {
            for (String v : new String[] {"Sun, 06 Nov 1994 08:49:37 GMT", "Sunday, 06-Nov-94 08:49:37 GMT", "Sun Nov  6 08:49:37 1994", "Sun, 06 Nov 1994 08:49:37", "Sun, 06 Nov 1994 08:49:37 +0100", "Sun, 06 Nov 1994 08:49:37 UTC", "Sun, 06 Nov 1994 08:49:37 PST", "06 Nov 1994", "6 november 1994 1:2", "Nov 6 1994", "1994-11-06", "11/06/1994", "junk", "", "  ", "Sun, 06 Nov 1994 25:00:00 GMT", "Sun, 32 Nov 1994 00:00:00 GMT", "Sun, 06 Nov 94 08:49:37 GMT", "Thu, 01 Jan 1970 00:00:00 GMT", "Wed, 31 Dec 1969 23:59:59 GMT", "0", "123", " Sun, 06 Nov 1994 08:49:37 GMT "}) {
                fields.put("d", v);
                System.out.println("[" + v + "] " + c.getHeaderFieldDate("d", -1));
            }
            fields.remove("d");
            System.out.println("missing " + c.getHeaderFieldDate("d", -3));
        });
        trace = true;
        step("request props", () -> {
            var d = new Traced(u);
            d.addRequestProperty("b", "1"); d.addRequestProperty("a", "2"); d.addRequestProperty("b", "3"); d.addRequestProperty("B", "4"); d.addRequestProperty("n", null);
            System.out.println(d.getRequestProperties() + " " + d.getRequestProperty("b") + " " + d.getRequestProperty("B") + " " + d.getRequestProperty(null));
            d.setRequestProperty("b", "5");
            System.out.println(d.getRequestProperties());
            try { d.getRequestProperties().put("z", null); } catch (Exception e) { System.out.println(e.getClass().getSimpleName()); }
            try { d.getRequestProperties().get("a").add("z"); } catch (Exception e) { System.out.println(e.getClass().getSimpleName()); }
        });
        step("toString", () -> System.out.println(new Traced(u).toString().replace("UrlConnectionState$Traced", "T")));
        step("perDefaults", () -> {
            var d = new Traced(u);
            System.out.println(URLConnection.getDefaultUseCaches("none") + " " + d.getUseCaches());
            d.mark();
            d.setDefaultUseCaches(false);
            System.out.println("global set; new " + new Traced(u).getUseCaches() + " file " + new Traced(u).getDefaultUseCaches());
            URLConnection.setDefaultUseCaches("FILE", true);
            System.out.println("proto " + new Traced(u).getUseCaches() + " " + URLConnection.getDefaultUseCaches("File") + " " + d.getDefaultUseCaches());
            try { URLConnection.setDefaultUseCaches((String) null, true); } catch (Exception e) { System.out.println(e.getClass().getName()); }
            try { URLConnection.getDefaultUseCaches((String) null); } catch (Exception e) { System.out.println(e.getClass().getName()); }
            try { new Traced(null).getUseCaches(); System.out.println("null url ok"); } catch (Exception e) { System.out.println(e); }
        });
        trace = false;
        step("content handler base", () -> {
            ContentHandler h = new ContentHandler() {
                public Object getContent(URLConnection x) { System.out.println("    one arg"); return "s"; }
            };
            System.out.println(h.getContent(c, new Class<?>[] {Object.class, String.class}));
            System.out.println(h.getContent(c, new Class<?>[] {Integer.class}));
            System.out.println(h.getContent(c, new Class<?>[0]));
            try { h.getContent(c, (Class[]) null); } catch (Exception e) { System.out.println(e.getClass().getName()); }
        });
    }
    static void defaults(URLConnection c) {
        System.out.println("doInput=" + c.getDoInput() + " doOutput=" + c.getDoOutput() + " allow=" + c.getAllowUserInteraction() + " useCaches=" + c.getUseCaches() + " defUse=" + c.getDefaultUseCaches() + " ims=" + c.getIfModifiedSince() + " ct=" + c.getConnectTimeout() + " rt=" + c.getReadTimeout() + " props=" + c.getRequestProperties() + " defAllow=" + URLConnection.getDefaultAllowUserInteraction() + " defFile=" + URLConnection.getDefaultUseCaches("file") + " defHttp=" + URLConnection.getDefaultUseCaches("HTTP"));
    }
    static void setters(String when, URLConnection c) {
        System.out.println("-- " + when);
        step("setDoInput", () -> c.setDoInput(true));
        step("setDoOutput", () -> c.setDoOutput(false));
        step("setAllow", () -> c.setAllowUserInteraction(false));
        step("setUseCaches", () -> c.setUseCaches(true));
        step("setDefaultUseCaches", () -> c.setDefaultUseCaches(true));
        step("setIMS", () -> c.setIfModifiedSince(0));
        step("setCT", () -> c.setConnectTimeout(5));
        step("setCT neg", () -> c.setConnectTimeout(-1));
        step("setRT neg", () -> c.setReadTimeout(-1));
        step("setProp", () -> c.setRequestProperty("a", "b"));
        step("setProp null", () -> c.setRequestProperty(null, "b"));
        step("addProp", () -> c.addRequestProperty("a", "c"));
        step("addProp null", () -> c.addRequestProperty(null, "c"));
        step("getProp", () -> System.out.println(c.getRequestProperty("a")));
        step("getProps", () -> System.out.println(c.getRequestProperties()));
    }
}
