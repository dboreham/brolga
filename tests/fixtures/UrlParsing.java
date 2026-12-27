import java.net.MalformedURLException;
import java.net.URL;

/**
 * What a URL says about each string of a table, alone and against contexts: every part, the string
 * form, the default port, and the message and cause of a refusal.
 */
public class UrlParsing {
    static final String[] ABSOLUTE = {
        // The protocols, and what else reads as one.
        "http://example.com/docs/resource1.html", "http://www.example.com:1080/docs/x.html",
        "https://h/", "ftp://u:p@h/f;type=a", "file:///a/b", "jar:file:/a.jar!/b",
        "mailto:a@b.c", "jrt:/java.base/java/lang", "jmod:x/y", "HTTP://Host/P", "MailTo:X",
        "JAR:FILE:/a.jar!/x", "gopher://h/", "data:,x", "ws://h", "foo:bar", "C:\\x", "\u00e9:x",
        "\u00aa:x", "a\u0661:x", "x\u00e9\u0661+-.:y", "a1+-.:x", "1http://h", "-x:y", "h_t:y",
        ":x", "", " ", "/abs", "#frag", "a b", "ht tp://h", "a#b:c", "a?b:c", "[::]:x",
        "http\u0000:x",
        // Trimming and the url: prefix.
        "  http://h/a  ", "\u0001\u0002 http://h/a \u001f", "\u000bhttp://h\u000b",
        "\u2003http://h", "url:http://h/x", "URL:http://h/x", " url: http://h", "url:url:http://h",
        "url:url", "url:", "url: ", "urlhttp://h",
        // Empty parts.
        "http:", "http:/", "http://", "http:///", "http:////a", "http://///a", "http:foo",
        "http:#x", "http:?q", "http://h", "http://h/", "http://h?q", "http://h?q/x",
        "http://h#f?g", "http://h#f/g", "http://h?a#b#c", "http://h/a?b?c", "http://h/?",
        "http://h/#", "http://h?#", "http://@h", "http://@", "http://:80", "http://u@:80",
        "http://:", "http://a:b@",
        // Ports.
        "http://h:", "http://h:80", "http://h:0", "http://h:65535", "http://h:65536",
        "http://h:99999999999", "http://h:-1", "http://h:-2", "http://h:abc", "http://h:+8",
        "http://h:08", "http://h:8a", "http://h: 80", "http://h:1:2", "http://h:65536x",
        "http://h:-0", "http://h:-", "http://h:+", "http://h:+-1", "http://h:-0001",
        "http://h:2147483647", "http://h:2147483648", "http://h:-2147483648",
        "http://h:000000000000000000080", "http://h:\u0663", "http://:x", "http://::",
        // User parts.
        "http://u@h", "http://u:p@h:1/x", "http://a@b@c", "http://a:1@b:2", "http://a@b@c:99/p",
        "http://a@b@[zz]", "http://a@b@c:x", "http://a@b@c d", "http://@@", "http://u v@h",
        "http://u\u0001@h", "http://u[@h", "http://u]@h", "http://u\\@h", "http://u<>@h",
        "http://[::1]@h", "http://a@b c", "http://u\u0001@[zz]",
        // IPv6.
        "http://[::1]", "http://[::1]:8", "http://[::1]:", "http://[::1]x", "http://[::1]:x",
        "http://[::1]x:y", "http://[::1", "http://u@[::1", "http://::1", "http://[zz]",
        "http://[zz]:x", "http://[z]", "http://[1]", "http://[]", "http://[ ]", "http://[%]",
        "http://[1.2.3.4]", "http://[::ffff:1.2.3.4]", "http://[v1.a]", "http://u@[::1]:9/p",
        "http://h[::1]", "http://[::]", "http://[:::]", "http://[1::]", "http://[::1.2.3.4]",
        "http://[::256.1.1.1]", "http://[1:2:3:4:5:6:7:8]", "http://[1:2:3:4:5:6:7]",
        "http://[1:2:3:4:5:6:7:8:9]", "http://[1:2:3:4:5:6::8]", "http://[1:2:3:4:5:6:7::]",
        "http://[1:2:3:4:5:1.2.3.4]", "http://[1:2:3:4:5:6:1.2.3.4]", "http://[12345::]",
        "http://[::000001]", "http://[::00ffff]", "http://[::g]", "http://[::\u0663]",
        "http://[1::2::3]", "http://[::1.2.3]", "http://[::1.2.3.0004]", "http://[::1.2.3.1000]",
        "http://[1.2.3.4::]", "http://[::1.2.3.4:1]", "http://[:1:2:3:4:5:6:7]",
        "http://[::1]]", "http://[[::1]", "http://[a[b]", "http://[::1]:80:2", "http://[::1]?q",
        "http://[::1]#f", "http://[::1]/[x]",
        // Zones.
        "http://[fe80::1%eth0]/", "http://[::1%]", "http://[::1% a]", "http://[%1]",
        "http://[::1%%25]", "http://[::%1]", "http://[::1%/]", "http://[::1%]]",
        "http://[::1%a]b]", "http://[::1%x]y/",
        // Chars in the host and the rest.
        "http://a b/", "http://a\u0001b/", "http://a\tb/", "http://a\nb/", "http://a\rb/",
        "http://a\u007fb/", "http://a\"b/", "http://a<b/", "http://a>b/", "http://a\\b/",
        "http://a^b/", "http://a`b/", "http://a{b/", "http://a|b/", "http://a}b/",
        "http://a[b", "http://a]b", "http://a:b:c", "http://h.", "http://.", "http://a..b",
        "http://-", "http://_", "http://%", "http://h%zz", "http://h%41/", "http://!$&'()*+,;=",
        "http://\u00a0x", "http://\u00e9.com/\u00e9", "http:// x", "http://x ", "http://h/a b",
        "http://h/%zz", "http:\\\\h\\x", "http://h\\x", "http://a b:x/", "http://a b:-2/",
        // Dot segments stay as written without a context.
        "http://h/a/./b/../c", "http://h/../a", "http://h/a/..", "http://h/a/.", "http:a/../b",
        "http:/a/../b", "file:a/./b", "file:///a/../b",
        // file:
        "file:", "file:/", "file://", "file:///", "file://localhost/a", "file://host/a",
        "file://host:5/a", "file://u@host/a", "file:a/b", "file:///a b#r?q", "file:?q",
        "file://h?q", "file:C:\\x", "file:#", "file:??",
        // jar:
        "jar:file:/a.jar!/", "jar:file:/a.jar!/b/c", "jar:file:/a.jar", "jar:", "jar:!/",
        "jar:x!/", "jar:x:y!/", "jar:foo:bar!/x", "jar:http://h/a.jar!/x#f",
        "jar:jar:file:/a!/b!/c", "jar:JAR:file:/a!/!/", "jar:file:/a.jar!/b/../c",
        "jar:file:/a.jar!/..", "jar:file:/a.jar!x", "jar:file:/a.jar!/x!/y",
        "jar:file:/a.jar!/?q", "jar:http:!/", "jar:http://[!/", "jar: file:/a!/", "jar:/a!/",
        "jar:file!/", "jar:file:!/", "jar:ftp://h!/", "jar:mailto:x!/", "jar:mailto:!/",
        "jar:jrt:/a!/", "jar:https://h:x!/", "jar:url:file:/a!/", "jar:file:/a!/b#c!/d",
        "jar:file:/a#!/", "jar:!/x", "jar:file:/a!/../../x", "jar:http://h /a!/",
        "jar:file:/a!/ ", "jar:file:/a!/a?b?c", "jar:file:/a!b!/c",
        // mailto:
        "mailto:", "mailto://h/x", "mailto:a?subject=x#y", "mailto:?q", "mailto:?",
        "mailto: ", "mailto:#x", "mailto:a#b#c", "mailto:a?b#c", "mailto:a?b?c", "mailto://",
        // Others.
        "ftp://h:21", "ftp:", "jrt:", "jrt://x", "jrt:?", "jmod:", "jmod:a?b#c",
        "https://h:443/", "http://h/p??a", "ftp://h/?a", "http://?q", "https://?#f", "ftp://?",
        "jar:file:/a!/x#r  ", " jar:x", "url:jar:file:/a!/", "JAR:file:/a!/", "Jar:x", "\tjar:",
        " jar:jar:x", " jar:/x", "url:jar:#r", "url:jar:a!/b", "jar:file:/a!/ ", "http://[x /", "http://[::1 /",
        "http://[::1] /", "http://u @[x  /", "http://[::1%a\nb]/", "http://[::1%a[b]/",
        "http://[::1%a\\b]/", "http://[::1%a b]/", "http://[::1%a\u007f]/", "mailto:\n#", "mailto: #", "mailto:\t?#", "mailto:\u2003#",
        "mailto:\u00a0", "mailto:\u0001#", "mailto:a\n#", "http://a@b@h x/", "http://a@b@h<x/",
        "http://a@b@h\nx/", "http://a\r@b@h/", "http://a@b@h\u007f/", "http://a\\@b@h/",
        "http://a@@h:x/", "http:x", "jar:file:/a!/x  #r  ", "http://h/x#r  ", "mailto:a#r  ",
        // Which of two faults in an authority is reported.
        "http://[::1%a\\b]x", "http://[::1%a\\b]:x", "http://[::1%a\\b]:-2", "http://[zz]x",
        "http://[zz]:-2", "http://[z]x", "http://[::1%[]x", "http://[::1%[]:-2", "http://[::1%]x",
        "http://[::zz%[]", "http://u\u0001@[::1%[]", "http://u\u0001@[::1]x",
        "http://u\u0001@h:x", "http://u\u0001@h:-2", "http://u\u0001@a b", "http://u\u0001@h:5",
        "http://[::1]:-2", "http://[::1]x:-2", "http://[:]", "http://[1:]", "http://[ab]",
        "http://u@[1]", "http://a@b@[::1%a\\b]", "http://x[a@b@c", "http://[::1]@",
        "http://h[:x", "http://[x\t",
        "http://[::1]:[", "http://[a]:]", "http://[zz]:]", "http://u@x[::1]", "http://[]:5",
        "http://[::1%[]:99999999999", "http://a b:99999999999",
        // The spaces a message keeps.
        "http://[a   b/", "http://  u@[a/", "http://[zz  ]/", "http://[a  ]x/", "http://[  a/",
        "http://[a \t b/", "http://u@h:  8  x/",
        // What else ends or starts a scheme, an archive or an empty part.
        "\u0130:x", "url: http:x", "url:/x", "jar:file:/a?!/b", "jar:mailto:!/x!/",
        "jar:http://[x!/]!/", "jar:!/!/", "jar:file:/a!/ #", "url:jar:", "url:jar:/a",
        " jar:file:/a!/", "url:jar:#r ", "jar:#", "jar:file:/a!/?", "jrt:////a",
    };

    static final String[] CONTEXTS = {
        "http://u@h:8/b/c/d;p?q#f", "http://h", "http://h?q", "http://h/a//b/",
        "http://h/../x/y", "http://h/a/../b/./c", "http://", "http:", "http:/x/y", "http:x/y/z",
        "http:rel/path", "https://h/a/b", "ftp://h/a/", "file:/a/b/c", "file:", "file://h",
        "http://[::1]/a/b", "jrt:/m/a/b", "jmod:x/y", "jar:file:/x.jar!/", "jar:file:/x.jar!/a/b",
        "jar:file:/x.jar!/a/b?q#f", "jar:file:/x.jar!/a!/b/c", "jar:http://h/x.jar!/a/b",
        "jar:file:/a!/b?c!/d", "mailto:x@y",
    };

    static final String[] REFERENCES = {
        "g", "./g", "g/", "/g", "//g", "//g:2/x", "?y", "g?y", "#s", "g#s", "g?y#s", ";x",
        "g;x", "", ".", "./", "..", "../", "../g", "../..", "../../", "../../g", "../../../g",
        "/./g", "/../g", "g.", ".g", "g..", "..g", "./../g", "./g/.", "g/./h", "g/../h",
        "g/..", "g/../..", "a/./../", "a/.../..", "a/.../b/..", "..//g", ".//g", "g//..//h",
        "....", "../.../x", "./..", "/.", "..?x", "..#x", ";/../x", "g/../../h/./i/..",
        "http:g", "http:", "http:/g", "http:?q", "http:#s", "HTTP:g", "https:g", "file:g",
        "jar:g", "jar:file:/y.jar!/", "mailto:g", "a:b", "./a:b", "a#b:c", "a?b:c", "a/b:c",
        "url:g", "url:", "uRl:?q", "y/z?a/../b", "g#s/../x", "////g", "//", "///g", "//?y",
        "//#s", "//:80", "//@", "//:", "//u@", "//[::1]", "//g/", "//?", "//#", "//x/a/../b",
        "/a/../b", "  g  ", "!/g", "/!/g", "!/..", "a!/../x", "/a!/../x", "x!/..", "a?b/../c",
        "g/..?a", "../a!/../../g", "x/./y", "x!/./y", "&/./", "././g/.", "./aa/../a", "./a/..", "./.", "./",
        "./g/.", "g/./h", "a/./../", "#", "?", "g#r  ", "#r  ", "  g#  ", "/g#r ", "http://h#r ",
        "jar:file:/a!/#r ", "//?q#f",
        // Which ".." finds a segment to remove.
        "../a/..", "../../../a", "../../../../a", "../a/b/../..", "a/../../b", "./a/..", "././.",
        ".//..", "a/./..", "a/..b/..", "a./.../..", ".a/..a/..", "a//.../..", ".../a/..",
        "./..a/..", "a/b/a../..", "?a/b", "g?!/b", "   ", "jar:g", "url:#x",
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
        // Where a null was run into, each runtime words it its own way: the classes alone.
        if (cause instanceof NullPointerException && !stated(cause.getMessage())) {
            return e.getClass().getName() + " cause " + cause.getClass().getName();
        }
        return e.getClass().getName() + " " + quoted(e.getMessage())
                + (cause == null ? ""
                        : " cause " + cause.getClass().getName() + " " + quoted(cause.getMessage()));
    }

    public static void main(String[] args) throws MalformedURLException {
        for (String spec : ABSOLUTE) {
            try {
                System.out.println(quoted(spec) + ": " + parts(new URL(spec)));
            } catch (MalformedURLException e) {
                System.out.println(quoted(spec) + ": " + refusal(e));
            }
        }
        try {
            new URL((String) null);
        } catch (MalformedURLException e) {
            System.out.println("null: " + refusal(e));
        }
        for (String base : CONTEXTS) {
            URL context = new URL(base);
            System.out.println("context " + base);
            for (String reference : REFERENCES) {
                try {
                    System.out.println("  " + quoted(reference) + ": "
                            + parts(new URL(context, reference)));
                } catch (MalformedURLException e) {
                    System.out.println("  " + quoted(reference) + ": " + refusal(e));
                }
            }
        }
    }
}
