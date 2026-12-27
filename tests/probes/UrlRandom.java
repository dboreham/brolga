import java.net.MalformedURLException;
import java.net.URL;
import java.util.Random;

/**
 * A random comparison of URL parsing and resolution with the JVM: run it on the JVM and as a native
 * binary and compare the output. {@code java UrlRandom [count] [seed]}. No host is resolved.
 */
public class UrlRandom {
    static final String[] PIECES = {
        "http", "https", "ftp", "file", "jar", "mailto", "jrt", "jmod", "HTTP", "zz", "url:", ":",
        ":", ":", "/", "/", "/", "/", "//", "?", "#", "@", ".", ".", "..", "!/", "!", "[", "]",
        "::", "1", "2", "80", "-", "+", "%", "a", "b", "h", "h.invalid", " ", "\t", "\n",
        "\u0001", "\u007f", "\\", "<", "\"", "{", "|", "^", "`", "\u00e9", "\u0663", "=", "&",
        ";", ",", "..!", "%41", "ffff", "1.2.3.4", "/./", "/../",
    };

    static String text(Random random) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(9); i > 0; i--) {
            out.append(PIECES[random.nextInt(PIECES.length)]);
        }
        return out.toString();
    }

    static String spec(Random random) {
        String[] starts = {
            "http://", "http:", "https://", "file:", "file://", "jar:file:/", "mailto:", "ftp://",
            "jrt:/", "http://[", "http://u@", "http://h.invalid/", "jar:file:/a!/", "",
        };
        return starts[random.nextInt(starts.length)] + text(random);
    }

    /** Whether a jar URL's refusal has a message that is the same on the JVM. */
    static boolean stated(String message) {
        return message.equals("no !/ in spec") || message.equals("invalid url:")
                || message.equals("Nested JAR URLs are not supported")
                || message.startsWith("malformed context url");
    }

    static String result(URL context, String spec, URL[] made) {
        try {
            URL u = new URL(context, spec);
            made[0] = u;
            return u.getProtocol() + "|" + u.getAuthority() + "|" + u.getUserInfo() + "|"
                    + u.getHost() + "|" + u.getPort() + "|" + u.getDefaultPort() + "|"
                    + u.getPath() + "|" + u.getQuery() + "|" + u.getRef() + "|" + u.getFile()
                    + "|" + u;
        } catch (MalformedURLException e) {
            // Where a null was run into, each runtime words it its own way: the class alone.
            Throwable cause = e.getCause();
            if (cause instanceof NullPointerException && !stated(cause.getMessage())) {
                return "! " + cause.getClass().getName();
            }
            return "! " + e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        int count = args.length > 0 ? Integer.parseInt(args[0]) : 5000;
        Random random = new Random(args.length > 1 ? Long.parseLong(args[1]) : 438);
        URL[] made = new URL[1];
        URL context = null;
        for (int i = 0; i < count; i++) {
            String spec = random.nextInt(3) == 0 || context == null ? spec(random) : text(random);
            URL base = random.nextInt(4) == 0 ? null : context;
            made[0] = null;
            System.out.println(i + " [" + base + "] [" + spec + "] " + result(base, spec, made));
            if (made[0] != null) {
                context = made[0];
                if (context.toString().length() > 120) {
                    context = null;
                }
            }
            String protocol = new String[] {"http", "file", "jar", "mailto"}[random.nextInt(4)];
            String host = random.nextBoolean() ? text(random) : "h.invalid";
            String file = text(random);
            int port = random.nextInt(5) - 2;
            try {
                URL u = new URL(protocol, host, port, file);
                System.out.println(" c " + u + "|" + u.getAuthority() + "|" + u.getHost() + "|"
                        + u.getPath() + "|" + u.getQuery() + "|" + u.getRef());
                if (context != null && host.equals("h.invalid")) {
                    URL again = new URL(u.toString());
                    System.out.println(" e " + u.equals(again) + " " + u.sameFile(again));
                }
            } catch (MalformedURLException e) {
                System.out.println(" c ! " + e.getMessage());
            }
        }
    }
}
