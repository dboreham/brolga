import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Resolution, normalization, relativization, equality, ordering, hashing and every
 * multi-argument constructor of URI. Large products print one digest per group; with an argument,
 * also every line the digests cover.
 */
public class UriOperations {
    /** RFC 2396 appendix C, normal and abnormal examples, resolved against its base. */
    static final String APPENDIX_C_BASE = "http://a/b/c/d;p?q";

    static final String[] APPENDIX_C = {
        "g:h", "g", "./g", "g/", "/g", "//g", "?y", "g?y", "#s", "g#s", "g?y#s", ";x", "g;x",
        "g;x?y#s", ".", "./", "..", "../", "../g", "../..", "../../", "../../g",
        "", "../../../g", "../../../../g", "/./g", "/../g", "g.", ".g", "g..", "..g", "./../g",
        "./g/.", "g/./h", "g/../h", "g;x=1/./y", "g;x=1/../y", "g?y/./x", "g?y/../x", "g#s/./x",
        "g#s/../x", "http:g",
    };

    static final String[] POOL = {
        APPENDIX_C_BASE, "http://example.com/languages/java/", "sample/a/index.html#28",
        "../../demo/b/index.html", "http://example.com/languages/java/sample/a/index.html#28",
        "file:///~calendar", "file:/x", "file:///", "HTTP://A/b/c/d;p?q", "http://A/b/c/",
        "http://a/b/c", "http://a/b/c/", "http://a/b", "http://a", "http://a/", "http://a?q",
        "http://a#f", "//a", "//a/b", "//u@a", "//U@a", "//a:1", "//a:01", "//a:", "//:", "//@a",
        "//a_b", "//a_b/c", "//A_B/c", "//a%2a", "//a%2A", "//h%c3%a9/p", "//h%C3%A9/p",
        "//[::1]", "//[::1%eth0]/p", "//[::1%ETH0]/p", "//[::1%ab]/p", "//[::1%AB]/p",
        "mailto:a@b", "mailto:A@b", "MAILTO:a@b", "s:a#f", "s:a#g", "s:a%2f", "s:a%2F", "s:a%2e",
        "s:%a0", "s:%90", "s:%A0", "a", "a/", "a/b", "a/b/", "./a:b", "a/../b:c", "..", "../a",
        "/", "/a/b", "/a/b/", "/a/./b", "/a/../b", "/a/%2E%2e/b", "/a%2fb", "", "#f", "#F",
        "#%c3", "#%C3", "?q", "?Q", "x/y?q#f", "s://h/p?%aa", "s://h/p?%AA", "s://h/p?%ab",
        "s://h/p#%ab", "/\u00e9", "/e\u0301", "a:\u00e9", "s:/x", "s:/x/y", "s:x/y",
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

    static long digest = 0xcbf29ce484222325L;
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

    static void group(String label) {
        System.out.println(label + " " + Long.toHexString(digest));
    }

    static void appendixC() {
        URI base = URI.create(APPENDIX_C_BASE);
        for (String reference : APPENDIX_C) {
            URI resolved = base.resolve(reference);
            System.out.println(reference + " -> " + describe(resolved));
            URI back = base.relativize(resolved);
            System.out.println("  back " + back + " again " + base.resolve(back));
        }
    }

    static void pairs() {
        URI[] uris = new URI[POOL.length];
        for (int i = 0; i < POOL.length; i++) {
            uris[i] = URI.create(POOL[i]);
            System.out.println(show(POOL[i]) + " hash=" + uris[i].hashCode() + " normal="
                    + show(uris[i].normalize().toString()));
        }
        for (URI a : uris) {
            StringBuilder equal = new StringBuilder();
            StringBuilder order = new StringBuilder();
            for (URI b : uris) {
                equal.append(a.equals(b) ? '=' : '.');
                order.append(a.compareTo(b)).append(' ');
                URI resolved = a.resolve(b);
                URI relative = a.relativize(b);
                add(describe(resolved));
                add(describe(relative));
                add(a.relativize(resolved) + " " + a.resolve(relative));
                add(resolved.normalize() + " " + resolved.equals(a) + " " + resolved.compareTo(b));
                try {
                    add("server " + (resolved.parseServerAuthority() == resolved));
                } catch (URISyntaxException e) {
                    add(refusal(e));
                }
            }
            System.out.println(equal);
            System.out.println(order);
            group("resolve and relativize " + a);
        }
        Map<URI, Integer> map = new HashMap<>();
        TreeSet<URI> sorted = new TreeSet<>();
        for (URI u : uris) {
            map.merge(u, 1, Integer::sum);
            sorted.add(u);
        }
        System.out.println(map.size() + " distinct, sorted " + sorted);
        System.out.println(uris[0].equals(null) + " " + uris[0].equals("x"));
        Object o = uris[0];
        System.out.println(o.equals(URI.create(APPENDIX_C_BASE)) + " " + o.hashCode() + " " + o);
    }

    /** Strings that normalization changes, with escapes a constructor would not write. */
    static final String[] REWRITTEN = {
        "a/%41/./b", "http://h/a/./%41?%42#%43", "http://a_%41/./%42", "a%2Fb/./%3f%23%5b%25?%23%3F%26%5b",
        "//u%40%3a%2f@h:05/./%3b", "//a_%40%2f%3a%5b/./x", "//a_%3f%23%5d/./x", "//%5ba%3a%5d%2f_/./x",
        "//a_%c3%a9%00%c2%a0/./x", "a/./%C3%A9%c2%a0%e2%80%a8%00%20", "./a%3Ab", "./%3A",
        "s:/./%3A?%c3", "//[::1%251]/./%41", "//@h:/./%41", "///./%41?", "%c3//h", "%2f//h%41",
    };

    static URI rewritten(String s) {
        return URI.create(s).normalize();
    }

    /** The raw scheme-specific part after each way of asking a normalized URI for something. */
    static void schemeSpecificParts() {
        for (String s : REWRITTEN) {
            URI first = rewritten(s);
            System.out.println(show(first.getRawSchemeSpecificPart()) + " "
                    + show(first.toString()) + " " + show(first.getRawSchemeSpecificPart()));
            URI written = rewritten(s);
            written.toString();
            System.out.println("  string " + show(written.getRawSchemeSpecificPart()) + " "
                    + show(written.getSchemeSpecificPart()));
            URI decoded = rewritten(s);
            System.out.println("  decoded " + show(decoded.getSchemeSpecificPart()) + " "
                    + show(decoded.toString()) + " " + show(decoded.getRawSchemeSpecificPart()));
            URI other = rewritten(s);
            other.hashCode();
            other.equals(URI.create("x"));
            other.compareTo(URI.create("x"));
            other.getPath();
            other.resolve("z");
            other.relativize(URI.create("z"));
            System.out.println("  others " + show(other.getRawSchemeSpecificPart()));
            URI ascii = rewritten(s);
            ascii.toASCIIString();
            System.out.println("  ascii " + show(ascii.getRawSchemeSpecificPart()));
            URI server = rewritten(s);
            try {
                server.parseServerAuthority();
            } catch (URISyntaxException e) {
                System.out.println("  " + e.getReason());
            }
            System.out.println("  server " + show(server.getRawSchemeSpecificPart()));
        }
    }

    static final String[] SCHEMES = {null, "http", "s", "1x", "", "a b"};
    static final String[] USERS = {null, "", "u", "u:p w", "a@b", "[x]", "\u00e9%\u00a0"};
    static final String[] HOSTS = {
        null, "", "h", "::1", "[::1]", "[::1%eth0]", "::1%x y", "a_b", "h:1", "\u00e9", "[::1",
        "a b", "1.2.3.4", "x]",
    };
    static final int[] PORTS = {-1, 0, 80, -2};
    static final String[] PATHS = {
        null, "", "/", "/a b%", "a", "//x", "/\u00e9\u00a0?#[]", "./a:b", "/a/./..",
    };
    static final String[] QUERIES = {null, "", "q r?#[]%/\u00e9\u00a0"};
    static final String[] FRAGMENTS = {null, "f #[]%\u0001\u00e9\u2028"};
    static final String[] AUTHORITIES = {
        null, "", "h", "u@h:1", "[::1]", "[::1]:80", "[::1%eth0]", "[x]", "[::1", "a b", "\u00e9",
        "a_b", "h:x", "[::1]/[?]", "h/p?q", "[a:]]", "u:p@[::1]", "[]", "[:]x y", "h]:",
    };
    static final String[] PARTS = {
        null, "", "a b", "//[::1]/p q", "//[%]", "//[::1", "//[a b]", "//h/p?q", "/p", "x:y",
        "\u00e9 \u00a0%", "[::1]", "//[a]b:", "//", "//[::1%25]?[x]", "#", "?", "//[:]",
    };

    interface Construction {
        URI make() throws URISyntaxException;
    }

    static int asked;
    static int made;
    static int refused;

    /** 1, or larger where the test thins the generated cases: a collection per allocation. */
    static int step() {
        String step = System.getenv("URI_STEP");
        return step == null ? 1 : Integer.parseInt(step);
    }

    static final int STEP = step();

    static void construct(Construction construction) {
        if (asked++ % STEP != 0) {
            return;
        }
        try {
            add(describe(construction.make()));
            made++;
        } catch (URISyntaxException e) {
            add(refusal(e));
            refused++;
        }
    }

    static void constructors() {
        for (String scheme : SCHEMES) {
            for (String user : USERS) {
                for (String host : HOSTS) {
                    for (int port : PORTS) {
                        for (String path : PATHS) {
                            for (String query : QUERIES) {
                                for (String fragment : FRAGMENTS) {
                                    construct(() -> new URI(scheme, user, host, port, path, query,
                                            fragment));
                                }
                            }
                        }
                    }
                }
                group("server " + scheme + " " + show(user));
            }
            for (String path : PATHS) {
                for (String fragment : FRAGMENTS) {
                    for (String host : HOSTS) {
                        construct(() -> new URI(scheme, host, path, fragment));
                    }
                    for (String authority : AUTHORITIES) {
                        for (String query : QUERIES) {
                            construct(() -> new URI(scheme, authority, path, query, fragment));
                        }
                    }
                }
            }
            group("authority " + scheme);
            for (String part : PARTS) {
                for (String fragment : FRAGMENTS) {
                    construct(() -> new URI(scheme, part, fragment));
                    try {
                        System.out.println(new URI(scheme, part, fragment));
                    } catch (URISyntaxException e) {
                        System.out.println(e.getReason() + " " + e.getIndex());
                    }
                }
            }
            group("part " + scheme);
        }
        System.out.println("made " + made + " refused " + refused);
    }

    /** A part of the seven-argument constructor's arguments; the others are absent. */
    static void server(String scheme, String user, String host, int port, String path) {
        try {
            System.out.println(describe(new URI(scheme, user, host, port, path, null, null)));
        } catch (URISyntaxException e) {
            System.out.println(refusal(e));
        }
    }

    /**
     * What the documentation of the seven-argument constructor leaves open (probe
     * {@code UriFromServer}): hosts that are not quite addresses, parts without a host, empty
     * parts, ports below -1, and a relative path beside another fault.
     */
    static void serverEdges() {
        String[] hosts = {
            "", "h", "::1", "[::1]", "a:b", "h:1", ":", "::1%eth0", "[a:b", "a:b]", "[a", "a]",
            "[", "]", "[]", "a[:]", "[:]a", "::1%x y", "a  b ", "u@h", "h/p",
        };
        for (String host : hosts) {
            server("s", null, host, -1, null);
            server(null, "u@ %[]", host, 1, "/p");
            server("s", null, host, -2, "a");
        }
        for (String user : new String[] {null, "", "u"}) {
            for (String host : new String[] {null, "", "h"}) {
                for (int port : new int[] {Integer.MIN_VALUE, -2, -1, 0}) {
                    for (String path : new String[] {null, "", "/p", "a"}) {
                        server(null, user, host, port, path);
                        server("s", user, host, port, path);
                    }
                }
            }
        }
        for (String scheme : new String[] {"", "1s", "a b", "a:b", "a/b"}) {
            server(scheme, null, "h", -1, "a");
            server(scheme, null, "h", -1, "/a");
            server(scheme, "[", "a:b", -2, ":");
        }
        // Every short text of the characters that decide whether a host is bracketed.
        List<String> generated = new ArrayList<>();
        generated.add("");
        for (int i = 0; generated.get(i).length() < 4; i++) {
            for (char c : "a:[]".toCharArray()) {
                generated.add(generated.get(i) + c);
            }
        }
        for (String host : generated) {
            construct(() -> new URI("s", null, host, -1, null, null, null));
        }
        group("bracketed hosts");
    }

    static void nulls() {
        try {
            new URI(null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        } catch (URISyntaxException e) {
            System.out.println(e.getMessage());
        }
        try {
            URI.create(null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
        URI u = URI.create("a/b");
        try {
            u.resolve((URI) null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
        try {
            u.relativize(null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
        try {
            u.compareTo(null);
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
    }

    static void exceptions() {
        System.out.println(new URISyntaxException("in", "why").getMessage());
        System.out.println(new URISyntaxException("in", "why", 0).getMessage());
        URISyntaxException e = new URISyntaxException("in", "why", -1);
        System.out.println(e.getMessage() + " " + e.getIndex() + " " + e.getReason() + " "
                + e.getInput() + " " + e);
        String[][] bad = {{null, "why", "0"}, {"in", null, "0"}, {null, "why", "-2"},
            {"in", "why", "-2"}};
        for (String[] row : bad) {
            try {
                new URISyntaxException(row[0], row[1], Integer.parseInt(row[2]));
                System.out.println("made");
            } catch (NullPointerException | IllegalArgumentException thrown) {
                System.out.println(thrown.getClass().getName());
            }
        }
        try {
            new URISyntaxException("in", null);
        } catch (NullPointerException thrown) {
            System.out.println("NPE");
        }
    }

    public static void main(String[] args) {
        print = args.length > 0;
        appendixC();
        schemeSpecificParts();
        pairs();
        constructors();
        serverEdges();
        nulls();
        exceptions();
    }
}
