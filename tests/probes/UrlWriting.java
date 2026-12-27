import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** What the JVM does where the documentation of URL and its handlers says nothing. */
public class UrlWriting {
    static String q(Object o) {
        if (o == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder("'");
        for (char c : o.toString().toCharArray()) {
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append("\\u").append(Integer.toHexString(c));
            }
        }
        return out.append('\'').toString();
    }

    static String parts(URL u) {
        return "a=" + q(u.getAuthority()) + " u=" + q(u.getUserInfo()) + " h=" + q(u.getHost())
                + " p=" + u.getPort() + " P=" + q(u.getPath()) + " Q=" + q(u.getQuery())
                + " R=" + q(u.getRef()) + " F=" + q(u.getFile()) + " s=" + q(u);
    }

    static String refusal(Throwable e) {
        Throwable c = e.getCause();
        return e.getClass().getSimpleName() + " " + q(e.getMessage())
                + (c == null ? "" : " cause " + c.getClass().getSimpleName() + " " + q(c.getMessage()));
    }

    interface Attempt {
        Object run() throws Throwable;
    }

    static String result(Attempt a) {
        try {
            Object o = a.run();
            return o instanceof URL u ? parts(u) : String.valueOf(o);
        } catch (Throwable e) {
            return refusal(e);
        }
    }

    static void show(String label, Attempt a) {
        System.out.println(q(label) + ": " + result(a));
    }

    static class Plain extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return null;
        }

        void set6(URL u, String host, int port, String file, String ref) {
            setURL(u, "x", host, port, file, ref);
        }

        void parse(URL u, String spec, int start, int limit) {
            parseURL(u, spec, start, limit);
        }

        void set9(URL u, String authority, String path, String query) {
            setURL(u, "x", "h", 5, authority, "ui", path, query, "rr");
        }
    }

    static final Plain PLAIN = new Plain();

    static URL made() throws Exception {
        return new URL(null, "zz:", PLAIN);
    }

    static void authorities() {
        String[] list = {
            "[::1%a\\b]x", "[::1%a\\b]:x", "[::1%a\\b]:-2", "[::zz%[]", "[zz%[]", "[::1%[]x",
            "[::1%[]:x", "[::1%[]:-2", "u\u0001@[::1%[]", "u\u0001@[::1]x", "u\u0001@[zz]",
            "u\u0001@[::1", "u\u0001@[1]", "u\u0001@h:x", "u\u0001@h:-2", "u\u0001@a b",
            "u\u0001@h:5", "u[@[::1]", "[zz]x", "[zz]:-2", "[zz", "[z]x", "[1]:x", "[::1]x:-2",
            "[::1]:-2", "[::1]:x", "u@[1]", "u@[zz]", "u@[::1]x", "[:]", "[1:]", "[ab]", "[a]x",
            "[%ab]", "[::%[]", "[zz%a]", "[::1%]x", "[::1%]:x", "h:-2x", "a b:-2", "a b:5",
            "a@b@h", "a@b@h x", "a@b@[::1]", "a@b@[zz", "a@b@c:-2", "a@b@c\\", "a@b@[::1%a\\b]",
            "a@b@ [", "x[a@b@c", "a@b@c]", "[x /", "[x\t", "[::1]x  ", "a@b]@h", "@[::1]", "u@:x",
            "u@[", "[", "]", "[]x", "[::1]]x", "h]:5", "h]:x", "h[:x", "u@v", "@",
            "[::1%a/b]", "[::1%a?b]", "a\\@[zz]", "[::1]@", "u:[@h:x",
        };
        for (String a : list) {
            show("auth " + a, () -> new URL("http://" + a + "/"));
        }
        String[] templates = {"a@b@h%sx", "u%sv@h", "h%sx", "[::1%%a%sb]", "h:8%s"};
        for (String template : templates) {
            StringBuilder out = new StringBuilder();
            for (int c = 0; c < 200; c++) {
                if (c == '/' || c == '?' || c == '#' || c == '@' && !template.startsWith("u")) {
                    continue;
                }
                String a = String.format(template, String.valueOf((char) c));
                try {
                    new URL("http://" + a + "/");
                } catch (Exception e) {
                    out.append(c).append(' ');
                }
            }
            System.out.println("refused in " + template + ": " + out);
        }
    }

    static void schemes() {
        IntPredicate first = c -> Character.isLetter(c);
        IntPredicate rest = c -> Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.';
        for (int place = 0; place < 2; place++) {
            StringBuilder odd = new StringBuilder();
            int count = 0;
            for (int c = 0; c < 0x30000; c++) {
                if (c == ':' || c == '/') {
                    continue;
                }
                String scheme = (place == 0 ? "" : "a") + Character.toString(c) + "q";
                String got = result(() -> new URL(scheme + ":x"));
                boolean taken = got.contains("unknown protocol");
                boolean expected = (place == 0 ? first : rest).test(c);
                if (taken != expected && !(place == 0 && c <= ' ')) {
                    if (count++ < 20) {
                        odd.append(Integer.toHexString(c)).append(' ');
                    }
                }
            }
            System.out.println("scheme place " + place + " differs " + count + ": " + odd);
        }
        show("dotted I", () -> new URL("\u0130:x"));
        show("null", () -> new URL((String) null));
        show("null in context", () -> new URL(new URL("http://h/a"), null));
        show("null handler given", () -> new URL(null, null, PLAIN));
        for (String s : new String[] {
            "url: http:x", "url:url:x", "uRl:HTTP:x", "url:/x", "url:#x", ":", "a:", "#http:x",
            "a/b:c", "a?b:c",
        }) {
            show("alone " + s, () -> new URL(s));
            show("under " + s, () -> new URL(new URL("http://h/a/b?q#f"), s));
        }
    }

    static void handlers() throws Exception {
        Plain other = new Plain();
        URL base = new URL(null, "zz://h/a/b", PLAIN);
        URL opaque = new URL(null, "zz:a", PLAIN);
        show("zz hier", () -> new URL(base, "zz:c"));
        show("zz opaque same", () -> new URL(opaque, "zz:c"));
        show("zz opaque relative", () -> new URL(opaque, "c"));
        show("explicit relative", () -> new URL(new URL("http://h/a/b"), "c", other));
        show("explicit other scheme", () -> new URL(base, "yy:c", other));
        URL nulls = made();
        PLAIN.set9(nulls, "au", null, null);
        show("context null path", () -> new URL(nulls, "c"));
        show("context null path dot", () -> new URL(nulls, "./c"));
        show("context null path empty", () -> new URL(nulls, ""));
        show("context null path query", () -> new URL(nulls, "?y"));
        show("context null path other", () -> new URL(nulls, "zz:c"));
        for (String spec : new String[] {
            "", "d", "?z", "/x", "//h2", "//", "#n", "./e", "//h2?k", "d#n", "u@h:3/x",
        }) {
            show("reparse " + spec, () -> {
                URL u = made();
                PLAIN.set9(u, "au", "/pa/pb", "qq");
                PLAIN.parse(u, spec, 0, spec.length());
                return u;
            });
        }
        int[][] bounds = {
            {0, 0}, {2, 9}, {9, 2}, {3, 3}, {0, 99}, {-1, 3}, {99, 99}, {0, -1}, {11, 11}, {12, 12},
            {8, 6},
        };
        for (int[] b : bounds) {
            show("bounds " + b[0] + " " + b[1], () -> {
                URL u = made();
                PLAIN.set9(u, "au", "/pa/pb", "qq");
                PLAIN.parse(u, "xx//h/p?q#f", b[0], b[1]);
                return u;
            });
        }
        show("null spec empty", () -> {
            URL u = made();
            PLAIN.parse(u, null, 0, 0);
            return u;
        });
        show("null spec", () -> {
            URL u = made();
            PLAIN.parse(u, null, 0, 2);
            return u;
        });
        show("null url", () -> {
            PLAIN.parse(null, "a", 0, 1);
            return "done";
        });
        show("parse of another's", () -> {
            URL u = new URL("http://h/a");
            PLAIN.parse(u, "b", 0, 1);
            return u;
        });
        show("parse of another's nothing", () -> {
            URL u = new URL("http://h/a");
            PLAIN.parse(u, "", 0, 0);
            return u;
        });
        for (String[] six : new String[][] {
            {"u@v@ho", "1", "/p"}, {"@ho", "-1", "/p"}, {"ho@", "0", "p#q"}, {"[::1]", "8", "?"},
            {"::1", "-1", "a?b"}, {"[x", "-2", "x"}, {"h", "-2", null}, {null, "-1", "/f?g"},
            {"", "-1", null}, {"a b@c d", "65536", ""}, {"[::1%a\\b]x", "-9", "/"},
            {"a@b@c@d", "-1", "/"}, {"u@", "-1", "/"}, {"@", "3", "/"},
        }) {
            show("six " + six[0] + " " + six[1] + " " + six[2], () -> {
                URL u = made();
                PLAIN.set6(u, six[0], Integer.parseInt(six[1]), six[2], "r");
                return u;
            });
        }
        for (RuntimeException thrown : new RuntimeException[] {
            new IllegalStateException(), new NullPointerException("n"),
        }) {
            URLStreamHandler refusing = new Plain() {
                @Override
                protected void parseURL(URL u, String spec, int start, int limit) {
                    throw thrown;
                }
            };
            show("refusing", () -> new URL(null, "zz:a", refusing));
            show("refusing of", () -> URL.of(URI.create("zz:a"), refusing));
        }
        URLStreamHandler error = new Plain() {
            @Override
            protected void parseURL(URL u, String spec, int start, int limit) {
                throw new AssertionError("e");
            }
        };
        show("error", () -> new URL(null, "zz:a", error));
        show("error of", () -> URL.of(URI.create("zz:a"), error));
    }

    static void of() {
        String[] texts = {
            "jrt:/a?q", "jrt:/a#f", "jrt:/a?", "jrt:/a#", "JRT:/a", "Jrt:/a", "jrt:a", "jrt://x/a",
            "jrt:/a", "jrt:/", "jrt:", "jrt:a?q", "jrt://@/a", "jrt:////a", "jrt:///", "jrt:%2Fa",
            "jrt:#f", "jrt:?q", "jmod:/a", "url:http://h/x", "url:jrt:/a", "URL:/x", "url:x",
            "FILE:/a", "file:a", "file://h/a", "jar:file:/a!/b#c", "HTTP://h", "xx:/a", "a/b",
            "mailto:?",
        };
        for (String text : texts) {
            show("of " + text, () -> URL.of(URI.create(text), null));
            show("toURL " + text, () -> URI.create(text).toURL());
            show("new " + text, () -> new URL(text));
            show("handled " + text, () -> URL.of(URI.create(text), PLAIN));
        }
        show("null uri with handler", () -> URL.of(null, PLAIN));
        show("jrt context", () -> new URL(URI.create("jrt:/a").toURL(), "b"));
        show("jrt context rel", () -> new URL(URI.create("jrt:/a/b").toURL(), "../c"));
    }

    static void jars() throws Exception {
        for (String spec : new String[] {
            "jar:file:/a!/ #", "jar:file:/a?!/b", "jar:file:/a!/http://[!/", "jar:http://[x!/]!/",
            "jar:mailto:!/x!/", "jar:!/!/", " jar: jar:x", "url:jar:", "url:jar:a", "url:jar:/a",
            " jar:", " jar:file:/a!/", "url:jar:#r ", "jar:#", "jar:  ", "jar:?q", "jar:file:/a!/?",
        }) {
            show("jar " + spec, () -> new URL(spec));
        }
        URL base = new URL("jar:file:/x!/d/f?q");
        for (String spec : new String[] {
            "", "   ", "url:", "g   ", "#  ", "jar:g", "jar:/g", "jar:", "jar:#z", "jar", "JAR:g",
            "?a/b", "g?a/b", "a?!/b", "/a!/b", "x!/y/../z", "/x!/y/..",
        }) {
            show("on jar " + spec, () -> new URL(base, spec));
        }
        URL component = new URL("jar", "", -1, "/x!/a");
        show("hier same scheme", () -> new URL(component, "jar:g"));
        show("hier relative", () -> new URL(component, "g"));
        for (String file : new String[] {"x/y", "x!/y", "/y", "y", "x!y/z", "x/", "a!/b/c"}) {
            URL b = new URL("jar", "", -1, file);
            for (String spec : new String[] {
                "g", ".g", "g.", "..g", "g..", "...", ".", "..", "./g", "../g", "g/.", "g/..",
                "a/.b", "/g", "/..", "?.", "?/..", "a//b",
            }) {
                show(file + " + " + spec, () -> new URL(b, spec));
            }
        }
        URL noFile = new URL("jar", "", -1, "x");
        PLAIN.getClass();
        String[] urls = {
            "jar:file:/a!/b", "jar:file:/a!/b#r", "jar:file:/a!/", "jar:ftp://h:21/x!/b",
            "jar:ftp://h/x!/b",
        };
        for (String one : urls) {
            URL u = new URL(one);
            for (String two : urls) {
                URL v = new URL(two);
                System.out.println("same " + one + " " + two + " " + u.sameFile(v) + " "
                        + u.equals(v));
            }
        }
        URL jar = new URL("jar:file:/a!/b");
        for (URL v : new URL[] {
            new URL("jmod", "", -1, "file:/a!/b"), new URL("http", "", -1, "file:/a!/b"),
            new URL("jar", "", 7, "file:/a!/b"), new URL("jar", "", -1, "x"),
            new URL("jar", "", -1, "file:/a!/b?"), new URL("jar", "", -1, "file:/a"),
        }) {
            System.out.println("cross " + v + " " + jar.sameFile(v) + " " + v.sameFile(jar));
        }
        System.out.println("self " + noFile.sameFile(noFile) + " " + noFile.equals(noFile));
        for (String file : new String[] {"", "!/", "x!/", "file:/a!/", "a!b", "zz:a!/", "!/!/"}) {
            URL u = new URL("jar", "", -1, file);
            System.out.println("hash " + q(file) + " " + u.hashCode() + " " + u.sameFile(u));
        }
    }

    /** Paths of up to {@code most} segments over {@code alphabet}. */
    static List<String> paths(String[] alphabet, int most) {
        List<String> all = new ArrayList<>();
        List<String> last = List.of(alphabet);
        all.addAll(last);
        for (int n = 2; n <= most; n++) {
            List<String> next = new ArrayList<>();
            for (String p : last) {
                for (String s : alphabet) {
                    next.add(p + "/" + s);
                }
            }
            all.addAll(next);
            last = next;
        }
        return all;
    }

    static void merge(String kind, String protocol, String host, String base, String ref) {
        String got;
        try {
            URL u = new URL(new URL(protocol, host, -1, base), ref);
            got = u.getPath() + (u.getQuery() == null ? "" : "?" + u.getQuery());
        } catch (Exception e) {
            got = "!" + e.getClass().getSimpleName();
        }
        System.out.println("M\t" + kind + "\t" + base + "\t" + ref + "\t" + got);
    }

    static void merges() {
        String[] alphabet = {"a", "b", "..", ".", ""};
        for (String ref : paths(alphabet, 5)) {
            if (!ref.isEmpty() && !ref.startsWith("/")) {
                merge("plain", "http", "h", "/f", ref);
                merge("jar", "jar", "", "x!/f", ref);
                merge("bare", "http", null, "f", ref);
            }
        }
        for (String base : paths(alphabet, 3)) {
            for (String ref : paths(new String[] {"c", "..", "."}, 2)) {
                merge("plain", "http", "h", "/" + base, ref);
                merge("jar", "jar", "", "x!/" + base, ref);
                merge("bare", "http", null, base, ref);
                merge("auth", "http", "", base, ref);
                merge("jarpre", "jar", "", base + "!/d/f", ref);
            }
        }
    }

    static void more() throws Exception {
        StringBuilder odd = new StringBuilder();
        for (int c = 0; c < 0x10000; c++) {
            if (c == ':' || c == '/' || c == '#') {
                continue;
            }
            String s = "a" + (char) c + "q";
            String low = s.toLowerCase(java.util.Locale.ROOT);
            boolean expected = true;
            for (int i = 1; i < low.length(); i++) {
                char d = low.charAt(i);
                expected &= Character.isLetterOrDigit(d) || d == '+' || d == '-' || d == '.';
            }
            String first = (char) c + "q";
            boolean expectedFirst = c <= ' '
                    || Character.isLetter(first.toLowerCase(java.util.Locale.ROOT).charAt(0))
                            && first.toLowerCase(java.util.Locale.ROOT).length() == 2;
            if (result(() -> new URL(s + ":x")).contains("unknown protocol") != expected
                    || c > ' ' && result(() -> new URL(first + ":x")).contains("unknown protocol")
                            != expectedFirst) {
                odd.append(Integer.toHexString(c)).append(' ');
            }
        }
        System.out.println("scheme differs: " + odd);
        for (String text : new String[] {
            "jrt://h:x/a", "jrt://a_b/x", "jrt://h:-2/", "jrt://[::1]/a", "jrt:////a#f",
            "jrt://a b", "jrt://u@v@h/",
        }) {
            show("of " + text, () -> URL.of(URI.create(text), null));
        }
        show("nothing", () -> new URL("url:jar:#r"));
        URL none = new URL("url:jar:#r");
        URL jar = new URL("jar:file:/a!/b");
        show("none hash", () -> none.hashCode());
        show("none self", () -> none.sameFile(none));
        show("none jar", () -> none.sameFile(jar));
        show("jar none", () -> jar.sameFile(none));
        show("on none g", () -> new URL(none, "g"));
        show("on none #", () -> new URL(none, "#s"));
        Plain nine = new Plain() {
            @Override
            protected void setURL(URL u, String protocol, String host, int port, String authority,
                    String userInfo, String path, String query, String ref) {
                System.out.println("nine " + protocol + " " + q(host) + " " + q(authority));
                super.setURL(u, protocol, host, port, authority, userInfo, path, query, ref);
            }
        };
        show("six through nine", () -> {
            URL u = new URL(null, "zz:a", nine);
            nine.set6(u, "h", 1, "/f", null);
            return u;
        });
        URL.setURLStreamHandlerFactory(protocol -> {
            if (protocol.equals("iae")) {
                throw new IllegalArgumentException("i");
            }
            if (protocol.equals("err")) {
                throw new AssertionError("e");
            }
            return null;
        });
        for (String text : new String[] {"iae:a", "err:a"}) {
            show("factory new " + text, () -> new URL(text));
            show("factory of " + text, () -> URL.of(URI.create(text), null));
        }
    }

    /** Segments that are dots and more, which the other merges have none of. */
    static void dotted() {
        String[] alphabet = {"a", "..", ".", "", "...", "a.", ".a", "..a", "a.."};
        for (String ref : paths(alphabet, 4)) {
            if (!ref.isEmpty() && !ref.startsWith("/")) {
                merge("plain", "http", "h", "/f", ref);
                merge("jar", "jar", "", "x!/f", ref);
                merge("bare", "http", null, "f", ref);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("dotted")) {
            dotted();
            return;
        }
        if (args.length > 0 && args[0].equals("more")) {
            more();
            return;
        }
        if (args.length > 0) {
            merges();
            return;
        }
        authorities();
        schemes();
        handlers();
        of();
        jars();
    }
}
