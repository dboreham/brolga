import java.net.*;
import java.net.URI;
import java.io.*;
import java.nio.file.*;
/** {@code URI}, {@code URLEncoder}, {@code URLDecoder} and the conversions to files, over odd text. */
public class UriConversions {
    static String all(URI u) {
        return u + " | s=" + u.getScheme() + " ssp=" + u.getSchemeSpecificPart() + " rssp=" + u.getRawSchemeSpecificPart() + " a=" + u.getAuthority() + " ra=" + u.getRawAuthority() + " ui=" + u.getUserInfo() + " rui=" + u.getRawUserInfo() + " h=" + u.getHost() + " p=" + u.getPort() + " path=" + u.getPath() + " rp=" + u.getRawPath() + " q=" + u.getQuery() + " rq=" + u.getRawQuery() + " f=" + u.getFragment() + " rf=" + u.getRawFragment() + " abs=" + u.isAbsolute() + " op=" + u.isOpaque() + " ascii=" + u.toASCIIString();
    }
    static String[] IN = {
        "", "#", "?", "a", "/", "//", "///", "//a", "a:", "a:b", "a:/", "a://", "a:///p", "http://h", "http://h:", "http://h:0/", "http://h:99999/", "http://h:2147483647/", "http://h:2147483648/", "http://h:-1/",
        "http://u:p@h.com:80/a/b?x=1&y=2#frag", "http://[::1]:8080/", "http://[fe80::1%25eth0]/", "http://[fe80::1%eth0]/", "http://[::ffff:1.2.3.4]/", "http://[1:2:3:4:5:6:7:8]/", "http://[1:2:3:4:5:6:7]/", "http://[:::]/", "http://[::1", "http://1.2.3.4/", "http://256.1.1.1/", "http://1.2.3/", "http://a_b/", "http://a-.com/", "http://-a.com/", "http://a.1/", "http://a.b./", "http://h..com/",
        "mailto:x@y.com", "urn:isbn:1-2", "file:///tmp/x%20y", "a b", "a%", "a%2", "a%zz", "%41%c3%a9", "%ff%fe", "caf\u00e9", "http://caf\u00e9.com/\u20ac?\u00fc#\u4e2d", "\ud83d\ude00", "\ud800", "a\u0000b", "a\u00a0b", "a\u2028b", "1a:b", ":a", "a/b:c", "./a:b", "a:#f", "a?b?c#d/e?f", "a#b#c", "a[1]", "?a[1]", "#[", "http://h/[", "http://u@@h/", "http://h@/", "http://@h/", "http://:80/", "x://a:b:c/", "x://%41/", "HTTP://H.COM/%7e", "http://h/%E2%82%AC",
    };
    public static void main(String[] args) throws Exception {
        for (String s : IN) {
            String k = s.replace("\u0000", "\\0");
            t("new " + k, () -> all(new URI(s)));
            t("create " + k, () -> URI.create(s).toString());
            t("server " + k, () -> new URI(s).parseServerAuthority().getHost());
            t("uhe " + k, () -> { try { new URI(s); return "ok"; } catch (URISyntaxException e) { return e.getIndex() + " [" + e.getReason() + "] [" + e.getInput().replace("\u0000","\\0") + "]"; } });
        }
        t("new null", () -> new URI(null));
        t("create null", () -> URI.create(null));
        t("7", () -> all(new URI("http", "u i", "h", 80, "/p q", "q&=#", "f #")));
        t("7 rel path", () -> new URI("http", null, "h", -1, "p", null, null));
        t("7 v6", () -> all(new URI("http", null, "::1", 1, "/", null, null)));
        t("7 bad host", () -> new URI("http", null, "a b", -1, null, null, null));
        t("5", () -> all(new URI("s", "au th@h:1", "/\u00e9%", "?", null)));
        t("4", () -> all(new URI("s", "h", "/a:b", "f")));
        t("3", () -> all(new URI("mailto", "a b%@c", "f")));
        t("3 empty", () -> new URI("s", "", null));
        t("3 nulls", () -> all(new URI(null, null, null)));
        String[] bases = {"http://a/b/c/d;p?q", "http://a", "a/b", "/a/b/", "mailto:x", "file:///x/y", "http://a/b/#f", "", "s://h:1/p"};
        String[] refs = {"g", "./g", "g/", "/g", "//g", "?y", "g?y", "#s", "g#s", ";x", "", ".", "./", "..", "../", "../g", "../..", "../../g", "../../../g", "/./g", "/../g", "g.", ".g", "g..", "..g", "./../g", "g/./h", "g/../h", "http:g", "a//b", "a/./../../b", "x:y/../z"};
        for (String b : bases) for (String r : refs) {
            t("resolve " + b + " + " + r, () -> URI.create(b).resolve(r));
            t("relativize " + b + " / " + r, () -> URI.create(b).relativize(URI.create(b).resolve(r)) + " , " + URI.create(b).relativize(URI.create(r)));
        }
        for (String r : refs) t("normalize " + r, () -> URI.create(r).normalize() + " " + URI.create("s://h/" + r).normalize() + " " + URI.create("/a/" + r).normalize());
        t("resolve null", () -> URI.create("a").resolve((URI)null));
        t("relativize null", () -> URI.create("a").relativize(null));
        String[] cmp = {"a", "A", "a:b", "A:b", "a:B", "http://h", "HTTP://H", "http://h:80", "http://u@h", "http://h/%4a", "http://h/%4A", "http://h/J", "//x", "/x", "x#f", "x?q"};
        StringBuilder sb = new StringBuilder();
        for (String a : cmp) for (String b : cmp) { URI x = URI.create(a), y = URI.create(b); boolean e = x.equals(y); sb.append(Integer.signum(x.compareTo(y))).append(e ? "=" : " "); if (e && x.hashCode() != y.hashCode()) sb.append("HASH!"); }
        System.out.println(sb);
        t("eq other", () -> URI.create("a").equals("a"));
        t("cmp null", () -> URI.create("a").compareTo(null));

        String[] enc = {"", "a b+c", "*-._~!@#$%^&()=[]{};':\",/<>?\\|`", "\u00e9\u20ac\ud83d\ude00", "\ud800x", "x\udc00", "\u0000\u007f"};
        for (String s : enc) for (String cs : new String[]{"UTF-8","ISO-8859-1","US-ASCII","UTF-16"}) {
            t("enc " + cs + " " + s.length(), () -> URLEncoder.encode(s, cs));
            t("encdec " + cs + " " + s.length(), () -> URLDecoder.decode(URLEncoder.encode(s, java.nio.charset.Charset.forName(cs)), cs).chars().mapToObj(Integer::toHexString).toList());
        }
        for (String s : new String[]{"+", "%", "%1", "%zz", "%-1", "% 1", "%+1", "a%C3", "%C3%28", "%41%42", "\u00e9%41", "%\u0661\u0662", "%\uff11\uff11"})
            t("dec " + s, () -> URLDecoder.decode(s, "UTF-8").chars().mapToObj(Integer::toHexString).toList());
        t("enc bad cs", () -> URLEncoder.encode("a", "nope"));
        t("enc empty cs", () -> URLEncoder.encode("a", ""));
        t("dec empty cs", () -> URLDecoder.decode("a", ""));
        t("dec bad cs", () -> URLDecoder.decode("a", "nope"));
        t("enc null", () -> URLEncoder.encode(null, "UTF-8"));
        t("enc null cs", () -> URLEncoder.encode("a", (String)null));
        t("enc null charset", () -> URLEncoder.encode("a", (java.nio.charset.Charset)null));
        t("dec null", () -> URLDecoder.decode(null, "UTF-8"));

        for (String f : new String[]{"/a b/c#?%", "/", "", "rel", "/x/", "/tmp", "//a//b", "/\u00e9", "/a[1]{}|;,&=+$@:!'()*~"}) {
            t("toURI " + f, () -> new File(f).toURI().toString().replace(System.getProperty("user.dir"), "CWD"));
            t("path toUri " + f, () -> Path.of(f).toUri().toString().replace(System.getProperty("user.dir"), "CWD"));
        }
        for (String u : new String[]{"file:///a%20b", "file:/x", "file:x", "http://h/x", "x", "file://h/x",
                "file:///x?q", "file:///x#f", "file:///", "file:///a%2Fb", "file:/%ff", "FILE:///%ff",
                "file:///%ef%bf%bd", "file:///%e2%82%ac", "FILE:///A", "file:///%00", "file:/%00", "file:///caf\u00e9", "file:/caf\u00e9", "file:////\u00e9",
                "FILE:///\u00e9", "file:///x\ud800", "file:/x\ud800", "file:///\u00e9%00",
                "file:///%00\u00e9", "file:///\u00e9?q", "file:///\u00e9#f", "file://h/\u00e9",
                "file:///a+b", "file:///a%2Bb", "file:///a%2500", "file:/a+b%2B", "file:///%c3%a9+"}) {
            // toUri escapes the name's bytes, so a name read as other text shows.
            t("Paths.get " + u, () -> Paths.get(URI.create(u)).toUri());
            t("Path.of " + u, () -> { Path p = Path.of(URI.create(u)); return p + " " + p.toUri(); });
        }
        for (String u : new String[]{"file:///a%20b", "file:/x", "file:x", "http://h/x", "x", "file://h/x",
                "file:///x?q", "file:///x#f", "file:///", "file:///a%2Fb", "file:///%ff", "file:///%00",
                "FILE:///A", "file:///caf\u00e9", "jar:file:///x!/y", "file:/caf\u00e9", "file:////\u00e9",
                "file:/x\ud800", "file:/%00", "file:///\u00e9%00", "file:///\u00e9?q", "file:///\u00e9#f",
                "file://h/\u00e9", "file:///a%c3%a9", "file:///%c0%af", "file:///a%2F", "file:////a//b//",
                "file://localhost/x", "file://u@h:1/x", "file://%41/x", "file:", "file://", "file:?q",
                "file:#f", "//h/x", "", "#f", "jar:x"}) {
            t("File(uri) " + u, () -> new File(URI.create(u)));
        }
    }
    interface C { Object run() throws Throwable; }
    static void t(String l, C c) {
        try { System.out.println(l + " = " + c.run()); }
        catch (Throwable e) {
            String m = e instanceof NullPointerException ? "" : ": " + e.getMessage();
            System.out.println(l + " ! " + e.getClass().getName() + m);
        }
    }
}
