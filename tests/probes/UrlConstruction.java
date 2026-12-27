import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;

/** What the constructor with a context, the authority and the jar hash do, where nothing says. */
public class UrlConstruction {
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
        return "p=" + q(u.getProtocol()) + " a=" + q(u.getAuthority()) + " u=" + q(u.getUserInfo())
                + " h=" + q(u.getHost()) + " o=" + u.getPort() + " P=" + q(u.getPath()) + " Q="
                + q(u.getQuery()) + " R=" + q(u.getRef()) + " F=" + q(u.getFile());
    }

    interface Attempt {
        Object run() throws Throwable;
    }

    static void show(String label, Attempt a) {
        try {
            Object o = a.run();
            System.out.println(q(label) + ": " + (o instanceof URL u ? parts(u) : String.valueOf(o)));
        } catch (Throwable e) {
            Throwable c = e.getCause();
            System.out.println(q(label) + ": " + e.getClass().getSimpleName() + " "
                    + (c instanceof NullPointerException ? "" : q(e.getMessage()))
                    + (c == null ? "" : " cause " + c.getClass().getSimpleName()));
        }
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable t) throws T {
        throw (T) t;
    }

    static class Plain extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL u) throws IOException {
            return null;
        }

        void set9(URL u, String path) {
            setURL(u, "x", "h", 5, "au", "ui", path, "qq", "rr");
        }
    }

    static class Seeing extends Plain {
        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            System.out.println("  sees " + parts(u) + " " + start + " " + limit);
            super.parseURL(u, spec, start, limit);
        }
    }

    static class Throwing extends Plain {
        Throwable thrown;

        @Override
        protected void parseURL(URL u, String spec, int start, int limit) {
            if (thrown != null) {
                UrlConstruction.<RuntimeException>sneak(thrown);
            }
            super.parseURL(u, spec, start, limit);
        }
    }

    public static void main(String[] args) throws Exception {
        for (String port : new String[] {"8a", " 80", "-", "99999999999"}) {
            show("parseInt " + port, () -> Integer.parseInt(port));
            show("range parseInt " + port, () -> Integer.parseInt(":" + port, 1, port.length() + 1, 10));
            show("refused port " + port, () -> new URL("http://h:" + port));
        }
        Seeing seeing = new Seeing();
        for (String path : new String[] {"/a/b", "a/b", "", null}) {
            URL context = new URL(null, "zz:", seeing);
            seeing.set9(context, path);
            for (String spec : new String[] {
                "", "#", "#s", "zz:", "zz:#", "ZZ:d", "zz:d", "d", "?y", "yy:d", "url:", " ",
            }) {
                show("path " + path + " spec " + spec, () -> new URL(context, spec));
                show("path " + path + " spec " + spec + " given", () -> new URL(context, spec, new Seeing()));
            }
        }
        show("null spec given", () -> new URL(null, null, seeing));
        show("null spec", () -> new URL((String) null));
        show("null spec context", () -> new URL(new URL("http://h/"), null));
        show("no protocol given", () -> new URL(null, "a", seeing));
        show("dotless i", () -> new URL(new URL("file:/a/b"), "f\u0131le:c"));
        show("dotless i opaque", () -> new URL(new URL("file:a/b"), "f\u0131le:c"));
        show("dotless i jrt", () -> new URL(new URL("jmod:/a/b"), "JMOD:c"));
        URL kelvin = new URL(null, "zk:/a/b", seeing);
        show("kelvin", () -> new URL(kelvin, "z\u212a:c"));
        show("dotted capital", () -> new URL(new URL("file:/a/b"), "f\u0130le:c"));

        Throwing throwing = new Throwing();
        for (Throwable thrown : new Throwable[] {
            new MalformedURLException("m"), new IOException("io"), new RuntimeException(),
            new Exception("e"), new Throwable("t"), new StackOverflowError("so"),
            new IllegalArgumentException((String) null),
        }) {
            throwing.thrown = thrown;
            try {
                new URL(null, "zz:a", throwing);
            } catch (Throwable e) {
                System.out.println("thrown " + thrown.getClass().getSimpleName() + ": "
                        + e.getClass().getSimpleName() + " same=" + (e == thrown) + " cause="
                        + (e.getCause() == thrown) + " " + q(e.getMessage()));
            }
        }

        Throwable[] fromFactory = new Throwable[1];
        URL.setURLStreamHandlerFactory(protocol -> {
            System.out.println("factory " + q(protocol));
            if (protocol.startsWith("bad")) {
                UrlConstruction.<RuntimeException>sneak(fromFactory[0]);
            }
            return protocol.equals("zz") ? seeing : null;
        });
        int n = 0;
        for (Throwable thrown : new Throwable[] {
            new MalformedURLException("m"), new IOException("io"), new RuntimeException("r"),
            new Exception("e"), new Throwable("t"), new Error("er"),
        }) {
            fromFactory[0] = thrown;
            String name = "bad" + n++;
            for (int way = 0; way < 2; way++) {
                try {
                    if (way == 0) {
                        new URL(name + ":a");
                    } else {
                        new URL(new URL("http://h/"), name + ":a");
                    }
                } catch (Throwable e) {
                    System.out.println("factory threw " + thrown.getClass().getSimpleName() + ": "
                            + e.getClass().getSimpleName() + " same=" + (e == thrown) + " cause="
                            + (e.getCause() == thrown) + " " + q(e.getMessage()));
                }
            }
        }
        show("factory, given", () -> new URL(null, "other:a", seeing));
        show("factory, context", () -> new URL(new URL(null, "yy:a", seeing), "yy:b"));
        show("factory, context rooted", () -> new URL(new URL(null, "ww:/a", seeing), "ww:b"));
        show("factory, context no scheme", () -> new URL(new URL(null, "vv:a", seeing), "b"));
        show("factory, upper", () -> new URL("QQ:a"));

        for (String a : new String[] {
            "[::1]:80", "u@[::1]", "u@h:", "[::1]:", "a@b@[", "a@[b@c", "@@[", "u@[zz]:99999999999",
            "[::1]:99999999999", "[zz]:99999999999", "h:99999999999 ", "a b:99999999999", "[::1%a]:b",
            "[::1]:8]", "[::1]:[", "h:8]", "[a]:]", "[zz]:]", "[]:5", "[x]y:5", "u@[x]y", "[::1]@h:1",
            "h]", "h]:1", "x[", "x[:1", "u@x[::1]", "[::1%]:1", "[::1%[]:99999999999",
            "[::1]:-99999999999", "u\u0001@h:99999999999", "u\u0001@[::1]:-2", "[fe80::1%]a]", ":::", "h::1",
            "[::1]::1",
        }) {
            show("auth " + a, () -> new URL("http://" + a + "/"));
        }

        for (String file : new String[] {
            "file:/a!/b", "file:/a!/b!/c", "file:/a!/", "x!/b", "!/b", "file:/a", "", "!", "!/",
            "file:/a!b", "http://h:1/x!/b", "HTTP://H/x!/b", "http://h/x!/B", "url:file:/a!/b",
            " file:/a !/b", "file:/a#r!/b", "file:/a!/b?q", "zz:a!/b", "bad9:a!/b", "file:/a?q!/b",
        }) {
            URL jar = new URL("jar", "", -1, file);
            fromFactory[0] = new Error("er");
            show("jar " + file, () -> {
                int hash = jar.hashCode();
                int bang = jar.getFile().indexOf("!/");
                String archive = bang < 0 ? null : jar.getFile().substring(0, bang);
                String found = "-";
                if (archive != null) {
                    try {
                        found = "url " + new URL(archive).hashCode();
                    } catch (MalformedURLException e) {
                        found = "text " + archive.hashCode();
                    }
                }
                return hash + " protocol " + "jar".hashCode() + " file " + jar.getFile().hashCode()
                        + " archive " + found + " entry "
                        + (bang < 0 ? 0 : jar.getFile().substring(bang + 2).hashCode())
                        + " ref " + q(jar.getRef());
            });
        }
        show("jar with ref", () -> new URL("jar:file:/a!/b#r").hashCode() + " "
                + new URL("jar:file:/a!/b").hashCode());
        show("jar no file", () -> new URL("url:jar:#r").hashCode());
        for (String name : new String[] {"bad10", "bad11"}) {
            fromFactory[0] = name.equals("bad10") ? new RuntimeException("r") : new MalformedURLException("m");
            URL jar = new URL("jar", "", -1, name + ":a!/b");
            show("jar factory " + name, () -> jar.hashCode());
        }
    }
}
