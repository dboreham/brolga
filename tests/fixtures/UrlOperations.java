import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The component constructors, equality and hashing, the conversions, a handler of the program's
 * own and the handler factory. Every host that is compared or hashed is one that no resolver knows,
 * or one only the JVM would resolve and never compared here.
 */
public class UrlOperations {
    static final String[] PROTOCOLS = {
        "http", "HTTP", "https", "file", "jar", "ftp", "mailto", "jrt", "jmod", "foo", "",
        "url:http",
    };
    static final String[] HOSTS = {
        null, "", "h", "::1", "[::1]", "a:b", "u@h", "h:1", "[x", "x]", "[x]", "[]", "[::1]x",
        "[::1]:5", "a b", "a b:c", "::1 ", "fe80::1%1", "::1%[", "::1%]", "::1%/", "[::1%x]",
        "1.2.3.4", ":", "a/b", "a?b", "a#b", "a\\b", "a\tb", "a\nb", "\u00e9",
    };
    static final String[] FILES = {
        "", "f", "/f", "/a b", "?q", "a?b?c", "a#b", "#", "a#b/c", "a/b#c?d", "a?b#c/d", "a#b#c",
        "a?x/y#z", "/./..", "//h2/x", "x?#", "file:/a!/",
    };
    static final int[] PORTS = {-1, 0, 80, 65536, -2, Integer.MIN_VALUE};

    /** Compared pair by pair, so every host is unresolvable. */
    static final String[] COMPARED = {
        "http://h.invalid/a", "HTTP://H.INVALID/a", "http://h.invalid:80/a",
        "http://h.invalid:81/a", "http://h.invalid:-1/a", "http://h.invalid/a#x",
        "http://h.invalid/a#y", "http://h.invalid/a#", "http://h.invalid/A",
        "http://h.invalid/a?q", "http://h.invalid/a?", "http://u@h.invalid/a",
        "http://v@h.invalid/a", "https://h.invalid/a", "ftp://h.invalid/a",
        "ftp://h.invalid:21/a", "file:/a", "file:///a", "file://h.invalid/a",
        "jar:file:/a!/b", "jar:file:/a!/B", "mailto:a@b", "mailto:A@B",
        "http://x.invalid/a", "http://X.INVALID/a", "http:/a", "http:a", "jrt:/a", "jmod:a",
        "http://a@b@h.invalid/a", "http://h.invalid", "http://h.invalid/", "http://", "http:",
        "jar:file:///a!/b", "jar:FILE:/a!/b", "jar:url:file:/a!/b", "jar:file:/a!/b#r",
        "jar:file:/a!/b?q", "jar:file:/a!/", "jar:file:/a!//b", "jar:file:/a!/x!/b",
        "jar:file://localhost/a!/b", "jar:http://h.invalid/x!/b", "jar:http://H.invalid:80/x!/b",
        "jar:http://u@h.invalid/x!/b", "jar:https://h.invalid/x!/b", "jar:http://h.invalid/x?q!/b",
    };

    static String quoted(String s) {
        if (s == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append("\\u{").append(Integer.toHexString(c)).append('}');
            }
        }
        return out.append('\'').toString();
    }

    static String parts(URL u) {
        return "protocol=" + quoted(u.getProtocol()) + " authority=" + quoted(u.getAuthority())
                + " user=" + quoted(u.getUserInfo()) + " host=" + quoted(u.getHost())
                + " port=" + u.getPort() + "/" + u.getDefaultPort() + " path=" + quoted(u.getPath())
                + " query=" + quoted(u.getQuery()) + " ref=" + quoted(u.getRef())
                + " file=" + quoted(u.getFile()) + " string=" + quoted(u.toString());
    }

    /** Whether a jar URL's refusal has a message that is the same on the JVM. */
    static boolean stated(String message) {
        return message.equals("no !/ in spec") || message.equals("invalid url:")
                || message.equals("Nested JAR URLs are not supported")
                || message.startsWith("malformed context url");
    }

    static String refusal(Exception e) {
        Throwable cause = e.getCause();
        String text = e.getClass().getName();
        // The messages of the JVM's own NullPointerExceptions are not the library's.
        if (!(e instanceof NullPointerException)) {
            text += " " + quoted(e.getMessage());
        }
        // Where a jar URL ran into a null, each runtime words it its own way: the classes alone.
        if (cause instanceof NullPointerException && !stated(cause.getMessage())) {
            return e.getClass().getName() + " cause " + cause.getClass().getName();
        }
        if (cause != null) {
            text += " cause " + cause.getClass().getName() + " "
                    + quoted(cause.getMessage());
        }
        return text;
    }

    static void show(String label, Attempt attempt) {
        try {
            System.out.println(label + ": " + attempt.run());
        } catch (Exception e) {
            System.out.println(label + ": " + refusal(e));
        }
    }

    interface Attempt {
        Object run() throws Exception;
    }

    static void components() {
        for (String protocol : PROTOCOLS) {
            for (String host : HOSTS) {
                show(protocol + " " + quoted(host), () ->
                        parts(new URL(protocol, host, "/f")));
            }
        }
        for (String file : FILES) {
            for (String host : new String[] {null, "", "h"}) {
                for (String protocol : new String[] {"http", "jar", "mailto", "file"}) {
                    show(protocol + " " + host + " " + file, () ->
                            parts(new URL(protocol, host, -1, file)));
                }
            }
        }
        for (int port : PORTS) {
            for (String host : new String[] {null, "", "h", "a b"}) {
                show(host + " " + port, () ->
                        parts(new URL("http", host, port, "/")));
                show("foo " + host + " " + port, () -> new URL("foo", host, port, "/"));
            }
        }
        show("null protocol", () -> new URL(null, "h", "/"));
        show("null file", () -> new URL("http", "h", null));
        show("null file, unknown", () -> new URL("foo", "h", null));
    }

    static void comparisons() throws MalformedURLException {
        URL[] urls = new URL[COMPARED.length];
        for (int i = 0; i < urls.length; i++) {
            urls[i] = new URL(COMPARED[i]);
            // The JVM hashes the address of localhost; the status page lists the difference.
            if (!COMPARED[i].contains("//localhost")) {
                System.out.println("hash " + urls[i] + " " + urls[i].hashCode());
            }
        }
        for (int i = 0; i < urls.length; i++) {
            for (int j = i; j < urls.length; j++) {
                boolean equal = urls[i].equals(urls[j]);
                boolean same = urls[i].sameFile(urls[j]);
                if (equal || same) {
                    System.out.println(i + " " + j + " equals=" + equal + " sameFile=" + same
                            + " " + urls[j].equals(urls[i]));
                }
            }
        }
        // Contexts no text makes: a jar file with no "!/", and a path with no slash.
        URL[] bases = {
            new URL("jar", "", -1, "x"), new URL("jar", "", -1, "a/b"),
            new URL("http", "", -1, ";a"), new URL("http", null, -1, ";a"),
        };
        for (URL base : bases) {
            for (String part : new String[] {
                "g", "g/./h", "./", "/g", "..", "x!/y", "x!/..", "#f", "?q", "", "&/./",
            }) {
                show(base + " + " + part, () -> new URL(base, part));
            }
        }
        for (String file : new String[] {"x/y", "x!/y", "/y", "x!y/z", "a!/b/c"}) {
            URL base = new URL("jar", "", -1, file);
            for (String part : new String[] {
                "g", ".g", "g.", "..g", "g..", "...", ".", "..", "./g", "../g", "g/.", "g/..",
                "a/.b", "/g", "/..", "?.", "?/..",
            }) {
                show(file + " + " + part, () -> new URL(base, part));
            }
        }
        URL noFile = new URL("url:jar:#r");
        show("no file hash", () -> noFile.hashCode());
        show("no file itself", () -> noFile.sameFile(noFile));
        show("no file first", () -> noFile.sameFile(new URL("jar:file:/a!/b")));
        show("no file second", () -> new URL("jar:file:/a!/b").sameFile(noFile));
        URL noArchive = new URL("jar", "", -1, "x");
        System.out.println(noArchive.sameFile(noArchive) + " " + noArchive.equals(noArchive));
        for (String file : new String[] {"", "!/", "x!/", "a!b", "zz:a!/", "!/!/"}) {
            URL jar = new URL("jar", "", -1, file);
            System.out.println("jar " + file + " " + jar.hashCode() + " " + jar.sameFile(jar) + " "
                    + jar.sameFile(new URL("jar", "", -1, file)));
        }
        URL entry = new URL("jar:file:/a!/b");
        for (String protocol : new String[] {"jmod", "http", "jar"}) {
            URL other = new URL(protocol, "h.invalid", 7, "file:/a!/b");
            System.out.println(protocol + " " + entry.sameFile(other) + " " + other.sameFile(entry));
        }
        show("nested jar", () -> new URL("jar", "", -1, "jar:x"));
        show("nested jar, bad host", () -> new URL("jar", "a b", -1, "JAR:x"));
        for (String file : new String[] {"x", "file:/a", "file:/a!/b", "zz:a!/b", "!/b"}) {
            URL jar = new URL("jar", "", -1, file);
            URL elsewhere = new URL("jar", "h.invalid", 5, file);
            System.out.println("jar " + file + " " + jar.hashCode() + " " + elsewhere.hashCode()
                    + " " + jar.sameFile(elsewhere) + " "
                    + jar.equals(new URL("jar", null, -1, file)));
        }
        System.out.println(urls[0].equals(COMPARED[0]) + " " + urls[0].equals(null));
        show("sameFile null", () -> urls[0].sameFile(null));
        System.out.println(new URL("http", "h.invalid", "/a").equals(new URL("http", null, "/a")));
        System.out.println(new URL("http", "", "/a").equals(new URL("http", null, "/a")));
        System.out.println(new URL("file", null, "/a").equals(new URL("file", "", "/a")));
        System.out.println(new URL("file", null, "/a").hashCode());
        System.out.println(new URL("file:/a").equals(new URL("file", "localhost", "/a")));
        Set<URL> set = new HashSet<>(List.of(urls[0], urls[1], urls[2], urls[23]));
        set.add(new URL("http://H.invalid/a"));
        System.out.println(set.size() + " " + set.contains(urls[4]));
    }

    static void conversions() throws Exception {
        String[] texts = {
            "http://h/", "https://h:8/a?b#c", "file:/a", "file:///a", "jar:file:/a!/b",
            "ftp://h", "mailto:a", "jrt:/a", "jmod:a", "HTTP://H/%41", "http://h/a%20b",
            "http://h/\u00e9", "http://[::1%251]/", "http://u@v@h", "http:opaque", "http://h?",
            "foo:bar", "urn:x:y", "jar:x", "http://h:65536", "a/b", "//h/a", "jrt:a", "jrt://x/a",
            "jrt:///a", "jrt:/a?q#f", "jrt:/a%20b", "jrt://h", "jrt:/", "JRT:/a", "jmod:/a",
        };
        for (String text : texts) {
            URI uri = URI.create(text);
            show("toURL " + text, () -> parts(uri.toURL()));
            show("of " + text, () -> URL.of(uri, null));
            show("back " + text, () -> uri.toURL().toURI().equals(uri));
        }
        show("of null", () -> URL.of(null, null));
        for (String text : new String[] {
            "http://h/a b", "http://h/%zz", "http://h#a#b", "http://a_b/x", "http:",
            "mailto:a@b", "http://u@v@h", "http://[::1]/", "http:rel", "http://h/\u00e9",
            "jar:file:/a!/b c",
        }) {
            show("toURI " + text, () -> new URL(text).toURI());
        }
        for (String name : new String[] {
            "/nonexistent/b", "/a b/#?%", "/", "/tmp", "/\u00e9", "/a//b/",
        }) {
            show("File " + quoted(name), () ->
                    parts(new File(name).toURL()));
        }
        String here = new File("").getAbsolutePath();
        for (String name : new String[] {"rel", "", "a\\b"}) {
            show("File " + name, () ->
                    new File(name).toURL().toString().replace(here, "HERE"));
        }
    }

    /** Prints what each call of a handler is given. */
    static class Logging extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return null;
        }

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            System.out.println("  parseURL " + parts(u) + " "
                    + quoted(spec) + " " + start + " " + limit);
            super.parseURL(u, spec, start, limit);
        }

        @Override
        protected int getDefaultPort() {
            return 7;
        }

        String parse(URL u, String spec, int start, int limit) {
            setURL(u, "ignored", "h.invalid", 5, "au", "ui", "/pa/pb", "qq", "rr");
            parseURL(u, spec, start, limit);
            return parts(u);
        }

        @SuppressWarnings("deprecation")
        String set6(URL u, String host, int port, String file, String ref) {
            setURL(u, "ignored", host, port, file, ref);
            return parts(u);
        }

        @Override
        protected void setURL(URL u, String protocol, String host, int port, String authority,
                String userInfo, String path, String query, String ref) {
            System.out.println("  setURL " + quoted(protocol) + " " + quoted(host));
            super.setURL(u, protocol, host, port, authority, userInfo, path, query, ref);
        }

        String set9(URL u) {
            setURL(u, "ignored", "h.invalid", 5, "au", "ui", "/pa", "qq", "rr");
            return parts(u);
        }
    }

    static class Refusing extends URLStreamHandler {
        private final RuntimeException refusal;

        Refusing(RuntimeException refusal) {
            this.refusal = refusal;
        }

        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return null;
        }

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            throw refusal;
        }
    }

    static void handlers() throws Exception {
        Logging logging = new Logging();
        URL base = new URL(null, "  Zz://u@h.invalid:1/a/b?q#f  ", logging);
        System.out.println(parts(base) + " " + base.hashCode());
        for (String reference : new String[] {
            "#s", "", "?y", "//?z", "d", "/d", "zz:", "zz:#s", "zz:?y", "url:zz:a",
        }) {
            show("relative " + reference, () -> parts(new URL(base, reference)));
        }
        show("other protocol", () -> new URL(base, "other:d"));
        show("another scheme", () -> parts(new URL(base, "http:d")));
        show("handler for a context", () ->
                parts(new URL(new URL("http://h.invalid/a/b"), "c", logging)));
        show("components", () ->
                parts(new URL("zz", "h.invalid", -1, "/f?g#i", logging)));

        URL set = new URL(null, "zz:a", logging);
        int before = set.hashCode();
        show("set9", () -> logging.set9(set));
        System.out.println("hash computed again " + (before != set.hashCode()));
        show("set6", () -> logging.set6(set, "ho", 3, "/p?x?y", "r"));
        show("set6 user", () -> logging.set6(set, "u@ho", -1, "/p", "r#"));
        show("set6 nulls", () -> logging.set6(set, null, 9, null, null));
        show("set6 empty", () -> logging.set6(set, "", 80, "", null));
        show("set6 refused chars", () -> logging.set6(set, "a b", -7, "?", null));
        show("set6 of another's", () -> logging.set6(new URL("http://h"), "b", 1, "/c", "d"));

        for (String[] six : new String[][] {
            {"u@v@ho", "1", "/p"}, {"@ho", "-1", "/p"}, {"ho@", "0", "p#q"}, {"::1", "-1", "a?b"},
            {"[x", "-2", "x"}, {"", "-1", null}, {"a@b@c@d", "-1", "/"}, {"@", "3", "/"},
            {"[::1%a\\b]x", "-9", "?"},
        }) {
            show("six " + six[0], () ->
                    logging.set6(set, six[0], Integer.parseInt(six[1]), six[2], "r"));
        }
        for (String spec : new String[] {
            "", "d", "?z", "/x", "//h2", "//", "//h2?k", "./e", "a/..",
        }) {
            show("parse again " + spec, () -> logging.parse(set, spec, 0, spec.length()));
        }
        for (int[] range : new int[][] {{2, 9}, {9, 2}, {99, 99}}) {
            show("parse range " + range[0], () ->
                    logging.parse(set, "xx//h/p?q#f", range[0], range[1]));
        }
        show("parse null", () -> logging.parse(set, null, 0, 0));
        for (String text : new String[] {
            "jrt:/a?q", "jrt:/a#f", "jrt:/a?", "JRT:/a", "jrt:a", "jrt://x/a", "jrt:////a",
            "url:jrt:/a", "FILE:/a",
        }) {
            URI uri = URI.create(text);
            show("of " + text, () -> parts(URL.of(uri, null)));
            show("new " + text, () -> parts(new URL(text)));
            show("handled " + text, () -> URL.of(uri, logging));
        }
        show("same scheme, no root", () ->
                parts(new URL(new URL(null, "zz:a", logging), "zz:c")));

        show("state", () -> new URL(null, "zz:a", new Refusing(new IllegalStateException("s"))));
        show("argument", () ->
                new URL(null, "zz:a", new Refusing(new IllegalArgumentException("a"))));

        for (String text : new String[] {
            "http://h.invalid/", "file:/a", "jar:file:/a!/", "mailto:a", "jrt:/a", "jmod:a",
            "zz:a",
        }) {
            URI uri = URI.create(text);
            show("of " + text, () -> URL.of(uri, logging));
            show("constructed " + text, () -> new URL(null, text, logging));
        }
        System.out.println(new URL("http://h.invalid/a")
                .equals(new URL(null, "http://h.invalid/a", logging)));
    }

    static void factory() throws Exception {
        Logging logging = new Logging();
        URL.setURLStreamHandlerFactory(null);
        URL.setURLStreamHandlerFactory(protocol -> {
            System.out.println("factory " + protocol);
            if (protocol.equals("declared")) {
                UrlOperations.<RuntimeException>sneak(new MalformedURLException("of the factory"));
            }
            if (protocol.equals("boom")) {
                throw new IllegalStateException("boom");
            }
            return protocol.equals("zz") || protocol.equals("http") ? logging : null;
        });
        for (String text : new String[] {
            "zz:a", "ZZ:b", "http://h", "https://h", "https://h", "file:/a", "jar:file:/a!/",
            "jrt:/a", "yy:a", "yy:b", "mailto:a", "boom:a", "declared:a",
        }) {
            try {
                URL u = new URL(text);
                System.out.println(text + ": " + u + " " + u.getDefaultPort());
            } catch (Exception | Error e) {
                System.out.println(text + ": " + e.getClass().getName() + " " + e.getMessage());
            }
        }
        for (String file : new String[] {"boom:a!/b", "declared:a!/b", "file:/a!/b!/c",
            "file:/a#r!/b", "x!/b"}) {
            show("jar hash " + file, () -> new URL("jar", "", -1, file).hashCode());
        }
        show("boom parts", () -> new URL("boom", "h", "/"));
        show("boom of", () -> URL.of(URI.create("boom:a"), null));
        try {
            URL.setURLStreamHandlerFactory(protocol -> null);
        } catch (Error e) {
            System.out.println(e.getClass().getName() + " " + e.getMessage());
        }
    }

    /** Throws what a handler or a factory has not declared. */
    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable thrown) throws T {
        throw (T) thrown;
    }

    static void passed(Throwable thrown, Attempt attempt) {
        try {
            System.out.println(attempt.run());
        } catch (Throwable e) {
            System.out.println(e.getClass().getName() + " " + (e == thrown) + " "
                    + (e.getCause() == thrown) + " " + quoted(e.getMessage()));
        }
    }

    /** Changes nothing when told to, so that a URL shows what its constructor gave it. */
    static class Silent extends Logging {
        boolean silent;

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            if (!silent) {
                super.parseURL(u, spec, start, limit);
            }
        }
    }

    /** What the constructor with a context takes from it, and what it lets through. */
    static void construction() throws Exception {
        Logging logging = new Logging();
        for (String base : new String[] {"zz://u@h:5/a/b?q#f", "zz:a?q#f", "zz:/?q#f"}) {
            Silent silent = new Silent();
            URL context = new URL(null, base, silent);
            silent.silent = true;
            for (String reference : new String[] {"", "#s", "x", "x#s", "zz:", "ZZ:x#"}) {
                show("silent " + base + " + " + reference,
                        () -> parts(new URL(context, reference)));
            }
            // The query is gone and the file still names it, from one context to the next.
            show("silent twice " + base, () -> parts(new URL(new URL(context, "x"), "")));
        }
        show("no protocol, handled", () -> new URL(null, " url:x ", logging));
        show("unknown, in context", () -> new URL(new URL("http://h/"), " url:FOO:x "));
        try {
            new URL((URL) null, null, logging);
        } catch (MalformedURLException e) {
            System.out.println("null spec " + e.getCause().getClass().getName());
        }
        for (String base : new String[] {"zz://h/a/b?q#f", "zz:a/b?q#f", "zz://h?q#f", "zz:"}) {
            URL context = new URL(null, base, logging);
            for (String reference : new String[] {"", " ", "#", "#s", "zz:", "ZZ:d", "url:", "d"}) {
                show(base + " + " + reference, () -> parts(new URL(context, reference)));
            }
        }
        for (String base : new String[] {"file:/a/b", "file:a/b"}) {
            show("dotless i " + base, () ->
                    parts(new URL(new URL(base), "f\u0131le:c")).replace('\u0131', 'i')
                            + " " + new URL(new URL(base), "f\u0131le:c").getProtocol()
                                    .equals("file"));
        }
        for (Throwable thrown : new Throwable[] {
            new MalformedURLException("m"), new IOException("io"), new RuntimeException(),
            new Throwable("t"), new AssertionError("e"), new Exception("e"),
        }) {
            URLStreamHandler throwing = new Logging() {
                @Override
                protected void parseURL(URL u, String spec, int start, int limit) {
                    UrlOperations.<RuntimeException>sneak(thrown);
                }
            };
            passed(thrown, () -> new URL(null, "zz:a", throwing));
        }
    }

    /** Protocols and hosts fold case the same under every default locale. */
    static void turkish() throws Exception {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.of("tr", "TR"));
        for (String text : new String[] {"FILE:/a", "HTTP://HI.INVALID/I", "MAILTO:x"}) {
            show("tr " + text, () -> {
                URL u = new URL(text);
                return u + " " + u.hashCode();
            });
        }
        show("tr components", () -> new URL("FILE", "HI.INVALID", "/I"));
        show("tr of", () -> URL.of(URI.create("FILE:/I"), null));
        Locale.setDefault(before);
    }

    public static void main(String[] args) throws Exception {
        components();
        comparisons();
        conversions();
        handlers();
        construction();
        turkish();
        factory();
    }
}
