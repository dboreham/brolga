import java.net.URI;
import java.net.URISyntaxException;
import java.util.Random;

/**
 * What a URI says about each string of a table: every component raw and decoded, the string forms,
 * the hash code, and the message, reason and index of a refusal. Then the same, with the
 * multi-argument constructors and the operations, for strings mutated from the table with a fixed
 * seed, as one digest for every thousand inputs. The argument {@code N} also prints every line that
 * the first {@code N} digests cover.
 */
public class UriParsing {
    /** The examples of the URI documentation and of RFC 2732. */
    static final String[] DOCUMENTED = {
        "mailto:java-net@www.example.com", "news:comp.lang.java", "urn:isbn:096139210x",
        "http://example.com/languages/java/", "sample/a/index.html#28", "../../demo/b/index.html",
        "file:///~/calendar", "file:///~calendar", "docs/guide/collections/designfaq.html#28",
        "../../../demo/jfc/SwingSet2/src/SwingSet2.java",
        "http://example.com/languages/java/sample/a/index.html#28",
        "http://example.com/languages/java/demo/b/index.html", "demo/b/index.html", "s://123",
        "file:/foo/bar", "file:///tmp/", "http://www.example.com:", "file:///foo/bar", "#foo",
        "http://[FEDC:BA98:7654:3210:FEDC:BA98:7654:3210]:80/index.html",
        "http://[1080:0:0:0:8:800:200C:417A]/index.html", "http://[3ffe:2a00:100:7031::1]",
        "http://[1080::8:800:200C:417A]/foo", "http://[::192.9.5.5]/ipng",
        "http://[::FFFF:129.144.52.38]:80/index.html", "http://[2010:836B:4179::836B:4179]",
        "http://[fe80::1%en0]/", "http://[::1%1]:8080/x",
    };

    static final String[] TABLE = {
        // Empty parts.
        "", "#", "?", "?#", "/", "//", "///", "////a", "//?q", "//#f", "///?q#f", "a:", "a:/",
        "a://", "a:///", "a://?q", "a://#f", "a:#f", "a:b#", ":", ":a", "1:a", "-a:b", "a+-.1:b",
        "a_b:c", "a b:c", "http:", "http://", "http:///", "x://h", "x://h/", "x://h?", "x://h#",
        // Schemes and what a colon means.
        "A:b", "HTTP://H/P", "a:b:c", "./a:b", "/a:b", "?a:b", "#a:b", "a/b:c", "\u00e9:x",
        "a\u00e9:x",
        // Opaque and relative.
        "a:?q", "a:b?c#d", "a:[", "a:]", "a:b c", "a:b%20c", "a:b%2", "a:%zz", "a:b\\c", "a:<",
        "a:{}", "a:|", "a:^", "a:`", "a:\"", "mailto:a%40b@c", "urn:a:b:c:d", "a:\u00e9",
        "a:\ud83d\ude00", "a", "a/b", "a?b", "a[b", "a]b", "?[", "a;b=c,d$e&f+g",
        // Paths, queries and fragments.
        "/a b", "/a%20b", "/a|b", "/a<b>", "/a[1]", "/a?[1]#[2]", "/a#b#c", "/a??b", "/a?b?c/d",
        "/a@b", "/a:b@c", "/a;x/b;y", "http://h/a b", "http://h/?a b", "http://h/#a b",
        "http://h/?%41%5B%5d", "http://h/%41%42#%43", "/~user/!$&'()*+,;=-._:@",
        // Dot segments.
        ".", "..", "./", "../", "/.", "/..", "/./", "/../", "a/.", "a/..", "a/./b", "a/../b",
        "a/b/..", "a/b/../..", "a/b/../../..", "/a/../..", "a//b", "a///", "./a", "../a",
        "a/.../b", "a/.b/..c", "http://h/a/./b/../c/", "s:/a/../../b", "a/../b:c", "./b:c/d",
        "%2e%2e/a", "a/%2E/b",
        // Server-based authorities.
        "//h", "//h/", "//h.", "//h..", "//.h", "//h.example.com.", "//a-b.c-d", "//-a", "//a-",
        "//a-.b", "//a.-b", "//a..b", "//1abc", "//a.1", "//a.b1", "//1.2", "//a1.b2.c3",
        "//xn--nxasmq6b.example", "//UPPER.Case", "//localhost", "//u@h", "//u:p@h:1/p", "//@h",
        "//u@", "//@", "//:@h", "//u@v@h", "//u%40v@h", "//u%zz@h", "//a;b=c@h", "//u\u00e9@h",
        "//u@h_", "//u@_h:1", "//u[1]@h", "//]@h",
        // Host names with two faults, in one label and in two, in each order.
        "//-a_", "//_a-", "//a_b-", "//a-_", "//-_", "//_-", "//-a-", "//a_b_", "//a-.b_",
        "//a_.b-", "//-a.b_", "//_a.-b", "//a.-b_", "//a.b_-", "//a.b-_", "//-a..b", "//a..-b",
        "//_..a", "//a.._", "//a-.-b", "//a.1_", "//a.1-", "//a.1-_", "//a.-1", "//a._1",
        "//1_.a", "//a_.1", "//a-.1", "//-a.1", "//a..1", "//.a.1", "//a.1..", "//a.1._",
        "//a.1.-", "//a._.1", "//a.b_.1", "//1a.1.", "//a-_.", "//a.-1.", "//a.1_.", "//a..b-",
        "//a.1:x", "//a-.b:x", "//u@a.1_", "//u@a-_:1",
        // IPv4.
        "//1.2.3.4", "//255.255.255.255", "//256.1.1.1", "//1.2.3", "//1.2.3.4.5", "//1.2.3.4.",
        "//001.002.003.004", "//0000000001.0.0.0", "//1.2.3.04:5", "//99999999999.1.1.1",
        "//1..2.3", "//1.2.3.a",
        // Ports.
        "//h:", "//h:0", "//h:00080", "//h:80", "//h:65535", "//h:65536", "//h:2147483647",
        "//h:2147483648", "//h:99999999999999999999", "//h:-1", "//h:+1", "//h:1a", "//h::1",
        "//h: 1", "//h:%31", "//:80", "//h:80:90", "//1.2.3.4:", "//1.2.3.4:x",
        // Registry-based authorities.
        "//a_b", "//a_b:80", "//a_b/p?q#f", "//a$b", "//a,b;c=d", "//h%41", "//h%c3%a9",
        "//h\u00e9", "//\u00e9:1", "//a!b'c(d)", "//a:b:c", "//%", "//%4", "//%4g", "//a b",
        "//a<b", "//a\\b", "//a[b", "//a]b", "//[", "//]", "//[]", "//[x", "//x]", "//]%zz",
        "//a]%zz", "//a%zz[", "//a[%zz", "//h[]", "//u@h[1]",
        // IPv6.
        "//[::]", "//[::1]", "//[1::]", "//[1:2:3:4:5:6:7:8]", "//[1:2:3:4:5:6:7::]",
        "//[::2:3:4:5:6:7:8]", "//[1:2:3:4:5:6:7:8:9]", "//[1:2:3:4:5:6:7]", "//[1::2::3]",
        "//[:1]", "//[1:]", "//[1:::2]", "//[:::]", "//[::::]", "//[12345::]", "//[g::]",
        "//[::g]", "//[1:2]", "//[1]", "//[.]", "//[::.]", "//[1.2.3.4]", "//[::1.2.3.4]",
        "//[::1.2.3]", "//[::1.2.3.256]", "//[::1.2.3.4:5]", "//[::1.2.3.4a]", "//[1:1.2.3.4]",
        "//[1:2:3:4:5:6:1.2.3.4]", "//[1:2:3:4:5:1.2.3.4]", "//[1:2:3:4:5:6:7:1.2.3.4]",
        "//[::ffff:1.2.3.4]:5", "//[1.2::]", "//[::1]x", "//[::1]:", "//[::1]:x", "//[::1]/p",
        "//u@[::1]:2", "//[::1][", "//[::1]]", "//[[::1]", "//[::1",
        // IPv6 scopes.
        "//[::1%]", "//[::1%eth0]", "//[::1%eth_0.1]", "//[::1%25]", "//[::1%25eth0]",
        "//[::1%a-b]", "//[::1%a b]", "//[::1%%]", "//[%eth0]", "//[::g%x]", "//[::1%\u00e9]",
        "a://[fe80::1%eth0]:1/p%zz",
        // Escapes, well formed and not.
        "%", "%2", "%zz", "%2g", "%g2", "%20", "a%", "a%2", "/%C3%A9", "/%c3%a9", "/%C3", "/%A9",
        "/%C0%AF", "/%ED%A0%80", "/%F4%90%80%80", "/%F0%9F%98%80", "/%E2%82", "/%FF%FE",
        "/%00", "/%2F%3F%23%25", "?%zz", "#%zz", "a:b#%", "//%C3%A9@h", "/%\u00e9\u00e9",
        "/%\uff11\uff12",
        // Text outside US-ASCII, inside and outside the BMP.
        "/\u00e9", "/e\u0301", "/\u212b", "/\u2126", "/\u1100\u1161\u11a8", "/\uf900", "/\u0958",
        "http://h/\u65e5\u672c?\u8a9e#\u6587", "/\ud83d\ude00", "/\ud800", "/\udc00", "/a\ud83d",
        "\u00ad", "\u200b", "\ufeff", "\ufffd", "\ue000", "a:\ud800", "/q\u0307\u0323",
        "/\u03d3\u0301",
        // Spaces and controls, in US-ASCII and outside it.
        " ", " a", "a ", "  a:b  ", " a:b", "a:b c ", "a   b", "x  y:z", "a \t \t b", "a[  ]  ", "\ta", "a\n", "a\rb", "a\0b", "a\1b",
        "a\177b", "a\u0080b", "a\u0085b", "a\u00a0b", "a\u1680b", "a\u2003b", "a\u2028b",
        "a\u2029b", "a\u202fb", "a\u205fb", "a\u3000b", "//h\u00a0/", "/p?\u00a0", "#\u00a0",
        "s:\u00a0", "\u00a0:a", " http://h/ ", "http://h /", "\ta:b\t",
    };

    static String show(String s) {
        if (s == null) {
            return "~";
        }
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 32 && c < 127) {
                out.append(c);
            } else {
                out.append("\\x").append(Integer.toHexString(c)).append(';');
            }
        }
        return out.append('"').toString();
    }

    static String refusal(URISyntaxException e) {
        return "reason=" + show(e.getReason()) + " index=" + e.getIndex() + " input="
                + show(e.getInput()) + " message=" + show(e.getMessage());
    }

    static String describe(URI u) {
        StringBuilder out = new StringBuilder();
        out.append("s=").append(show(u.getScheme()))
                .append(" ssp=").append(show(u.getRawSchemeSpecificPart()))
                .append('/').append(show(u.getSchemeSpecificPart()))
                .append(" auth=").append(show(u.getRawAuthority()))
                .append('/').append(show(u.getAuthority()))
                .append(" ui=").append(show(u.getRawUserInfo()))
                .append('/').append(show(u.getUserInfo()))
                .append(" h=").append(show(u.getHost()))
                .append(" port=").append(u.getPort())
                .append(" p=").append(show(u.getRawPath()))
                .append('/').append(show(u.getPath()))
                .append(" q=").append(show(u.getRawQuery()))
                .append('/').append(show(u.getQuery()))
                .append(" f=").append(show(u.getRawFragment()))
                .append('/').append(show(u.getFragment()))
                .append(u.isAbsolute() ? " absolute" : "")
                .append(u.isOpaque() ? " opaque" : "")
                .append(" text=").append(show(u.toString()))
                .append(" hash=").append(u.hashCode());
        try {
            out.append(" ascii=").append(show(u.toASCIIString()));
        } catch (NullPointerException e) {
            out.append(" ascii=NPE");
        }
        return out.toString();
    }

    static void parse(String s) {
        System.out.println(show(s));
        try {
            URI u = new URI(s);
            System.out.println("  " + describe(u));
            try {
                System.out.println("  server same=" + (u.parseServerAuthority() == u));
            } catch (URISyntaxException e) {
                System.out.println("  server " + refusal(e));
            }
            URI normal = u.normalize();
            System.out.println("  normal " + (normal == u ? "same" : describe(normal)));
        } catch (URISyntaxException e) {
            System.out.println("  " + refusal(e));
            try {
                URI.create(s);
            } catch (IllegalArgumentException again) {
                System.out.println("  create " + show(again.getMessage()) + " cause="
                        + again.getCause().getClass().getName());
            }
        }
    }

    static final int INPUTS = 120_000;
    static final int BLOCK = 1000;

    static final String[] PIECES = {
        ":", "/", "//", "?", "#", "@", "[", "]", "%", "%4", "%41", "%2f", "%C3%A9", "%c3", "%ff",
        "%25", ".", "..", "/.", "/..", "./", "../", "-", "_", "+", "&", "=", ";", ",", "$", "!",
        "~", "*", "'", "(", ")", "\\", "{", "}", "|", "<", ">", "\"", "^", "`", " ", "0", "1",
        "9", "256", "2147483648", "a", "f", "g", "z", "A", "h.", "a-", "::", "::1", "1.2.3.4",
        "fe80", "ffff:", "http:", "s://", "%eth0", "\u00e9", "e\u0301", "\u212b", "\u0301",
        "\u00a0", "\u0085", "\u2028", "\u200b", "\ufeff", "\ud83d\ude00", "\ud800", "\udc00",
        "\0", "\1", "\t", "\n", "\177", "\u0100", "\u65e5",
    };

    static final String[] SCHEMES = {null, "http", "file", "s", "A1+-.", ""};

    static final URI[] BASES = {
        URI.create("http://a/b/c/d;p?q"), URI.create("s://u@h:1"), URI.create("a/b/c"),
        URI.create("/x/y/"), URI.create("//reg_name/p"), URI.create("mailto:a@b"),
    };

    static final long EMPTY_DIGEST = 0xcbf29ce484222325L;

    static long digest;
    static boolean print;

    static void add(String line) {
        for (int i = 0; i < line.length(); i++) {
            digest = (digest ^ line.charAt(i)) * 0x100000001b3L;
        }
        digest = (digest ^ '\n') * 0x100000001b3L;
        if (print) {
            System.out.println(line);
        }
    }

    /** 1, or larger where the test thins the generated cases: a collection per allocation. */
    static int step() {
        String step = System.getenv("URI_STEP");
        return step == null ? 1 : Integer.parseInt(step);
    }

    static String mutate(Random random, String[] seeds) {
        StringBuilder s = new StringBuilder(seeds[random.nextInt(seeds.length)]);
        int changes = 1 + random.nextInt(4);
        for (int c = 0; c < changes; c++) {
            int at = random.nextInt(s.length() + 1);
            int end = at + random.nextInt(s.length() - at + 1);
            switch (random.nextInt(7)) {
                case 0, 1 -> s.insert(at, PIECES[random.nextInt(PIECES.length)]);
                case 2 -> s.replace(at, Math.min(end, at + 2), PIECES[random.nextInt(PIECES.length)]);
                case 3 -> s.delete(at, Math.min(end, at + 3));
                case 4 -> s.insert(random.nextInt(s.length() + 1), s.substring(at, end));
                case 5 -> {
                    String other = seeds[random.nextInt(seeds.length)];
                    s.setLength(at);
                    s.append(other.substring(random.nextInt(other.length() + 1)));
                }
                default -> {
                    if (at < s.length()) {
                        s.setCharAt(at, (char) random.nextInt(random.nextBoolean() ? 128 : 0x3100));
                    }
                }
            }
            if (s.length() > 200) {
                s.setLength(200);
            }
        }
        return s.toString();
    }

    interface Construction {
        URI make() throws URISyntaxException;
    }

    static void construct(Construction construction) {
        try {
            URI u = construction.make();
            add(describe(u));
        } catch (URISyntaxException e) {
            add(refusal(e));
        }
    }

    static void operate(URI u, URI other) {
        URI normal = u.normalize();
        add(normal == u ? "same" : describe(normal));
        try {
            add("server " + (u.parseServerAuthority() == u));
        } catch (URISyntaxException e) {
            add(refusal(e));
        }
        for (URI base : BASES) {
            URI resolved = base.resolve(u);
            add(resolved + " " + resolved.getHost() + " " + resolved.getRawPath());
            add(u.resolve(base).toString());
        }
        pair(u, other);
        pair(u, normal);
        pair(u, u.resolve("x/../y"));
        pair(other, u.resolve("/z"));
    }

    static void pair(URI a, URI b) {
        add(a.equals(b) + " " + a.compareTo(b) + " " + b.compareTo(a) + " " + a.relativize(b)
                + " " + b.relativize(a) + " " + a.resolve(b));
    }

    static void mutations(int wanted) {
        String[] seeds = new String[TABLE.length + DOCUMENTED.length];
        System.arraycopy(TABLE, 0, seeds, 0, TABLE.length);
        System.arraycopy(DOCUMENTED, 0, seeds, TABLE.length, DOCUMENTED.length);
        Random random = new Random(438);
        URI previous = URI.create("http://h/p");
        int parsed = 0;
        int inputs = INPUTS / step();
        for (int n = 0; n < inputs; n++) {
            print = n / BLOCK < wanted;
            if (n % BLOCK == 0) {
                digest = EMPTY_DIGEST;
            }
            String s = mutate(random, seeds);
            add(show(s));
            try {
                URI u = new URI(s);
                parsed++;
                add(describe(u));
                operate(u, previous);
                previous = u;
                if (n % 4 == 0) {
                    String scheme = u.getScheme();
                    String fragment = u.getFragment();
                    construct(() -> new URI(scheme, u.getSchemeSpecificPart(), fragment));
                    construct(() -> new URI(scheme, u.getAuthority(), u.getPath(), u.getQuery(),
                            fragment));
                    construct(() -> new URI(scheme, u.getUserInfo(), u.getHost(), u.getPort(),
                            u.getPath(), u.getQuery(), fragment));
                }
            } catch (URISyntaxException e) {
                add(refusal(e));
            }
            if (n % 4 == 1) {
                String scheme = SCHEMES[random.nextInt(SCHEMES.length)];
                String part = random.nextBoolean() ? s : null;
                String path = random.nextBoolean() ? "/" + s : s;
                int port = random.nextInt(4) - 2;
                construct(() -> new URI(scheme, s, part));
                construct(() -> new URI(scheme, "//" + s, part));
                construct(() -> new URI(scheme, s, path, part, part));
                construct(() -> new URI(scheme, part, "h", port, "/p", s, null));
                construct(() -> new URI(scheme, null, s, port, path, part, part));
                construct(() -> new URI(scheme, s, path, part));
            }
            if (n % BLOCK == BLOCK - 1) {
                System.out.println("block " + n / BLOCK + " " + Long.toHexString(digest));
            }
        }
        System.out.println("inputs " + inputs + " parsed " + parsed);
    }

    public static void main(String[] args) {
        for (String s : DOCUMENTED) {
            parse(s);
        }
        for (String s : TABLE) {
            parse(s);
        }
        System.out.println("parsed " + (DOCUMENTED.length + TABLE.length));
        mutations(args.length == 0 ? 0 : Integer.parseInt(args[0]));
    }
}
