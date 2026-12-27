import java.io.IOException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;

/**
 * The fields of a URL made against a context, seen with a handler whose parser changes nothing,
 * and which refusal of the constructor comes first.
 */
public class UrlContext {
    static String q(Object o) {
        return o == null ? "-" : "'" + o + "'";
    }

    static String parts(URL u) {
        return "p=" + q(u.getProtocol()) + " a=" + q(u.getAuthority()) + " u=" + q(u.getUserInfo())
                + " h=" + q(u.getHost()) + " o=" + u.getPort() + " P=" + q(u.getPath()) + " Q="
                + q(u.getQuery()) + " R=" + q(u.getRef()) + " F=" + q(u.getFile());
    }

    static class Silent extends URLStreamHandler {
        boolean silent;

        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return null;
        }

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            if (!silent) {
                super.parseURL(u, spec, start, limit);
                return;
            }
            System.out.println("  parses " + q(spec) + " " + start + " " + limit);
        }
    }

    interface Attempt {
        URL run() throws Exception;
    }

    static URL show(String label, Attempt a) {
        try {
            URL u = a.run();
            System.out.println(q(label) + ": " + parts(u));
            return u;
        } catch (Throwable e) {
            Throwable c = e.getCause();
            System.out.println(q(label) + ": " + e.getClass().getSimpleName() + " "
                    + q(e.getMessage()) + (c == null ? "" : " cause " + c.getClass().getSimpleName()));
            return null;
        }
    }

    public static void main(String[] args) throws Exception {
        for (String base : new String[] {
            "zz://u@h:5/a/b?q#f", "zz://h?q#f", "zz:a?q#f", "zz:/?q#f", "zz:#f",
        }) {
            Silent handler = new Silent();
            URL context = new URL(null, base, handler);
            handler.silent = true;
            for (String spec : new String[] {
                "", "#", "#s", "x", "x#s", "?y", "zz:", "ZZ:x#", "  url:  ", "url:zz:#t  ",
            }) {
                URL made = show(base + " + " + spec, () -> new URL(context, spec));
                if (made != null && spec.equals("x")) {
                    show(base + " + x + empty", () -> new URL(made, ""));
                    show(base + " + x + y", () -> new URL(made, "y"));
                }
            }
        }
        Silent silent = new Silent();
        silent.silent = true;
        show("alone", () -> new URL(null, "zz:a?b#c", silent));
        show("alone no fragment", () -> new URL(null, " url:ZZ:a ", silent));
        for (String spec : new String[] {
            " a b ", "url:x#f", "  ", "#f", "Foo:bar", " url:FOO:x ", "f\u0131le:x", "Z\u212a:x",
        }) {
            show("refused " + spec, () -> new URL(spec));
            show("refused handled " + spec, () -> new URL((URL) null, spec, silent));
            show("refused under " + spec, () -> new URL(new URL("http://h/a"), spec));
        }
        show("null everything", () -> new URL((URL) null, null, (URLStreamHandler) null));
        show("null with context", () -> new URL(new URL("http://h/"), null, silent));
        URL.setURLStreamHandlerFactory(protocol -> {
            System.out.println("  factory " + protocol);
            if (protocol.equals("iae")) {
                throw new IllegalArgumentException("i");
            }
            if (protocol.equals("npe")) {
                throw new NullPointerException();
            }
            return null;
        });
        for (String spec : new String[] {"iae:x", "npe:x", "IaE:x", "file:x", "nn:x"}) {
            show("factory " + spec, () -> new URL(spec));
            show("factory handled " + spec, () -> new URL((URL) null, spec, silent));
        }
    }
}
