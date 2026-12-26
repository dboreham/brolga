import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * What the seven-argument constructor of URI writes and reports where its documentation is silent.
 * The text written is the URI's, or the input of the exception.
 */
public class UriFromServer {
    static String show(Object o) {
        if (o == null) {
            return "null";
        }
        if (!(o instanceof String s)) {
            return o.toString();
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            out.append(c >= 32 && c < 127 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        }
        return out.append('"').toString();
    }

    static void row(String scheme, String user, String host, int port, String path, String query,
            String fragment) {
        String result;
        try {
            URI u = new URI(scheme, user, host, port, path, query, fragment);
            result = "text " + show(u.toString()) + " host=" + show(u.getHost());
        } catch (URISyntaxException e) {
            result = "refused " + show(e.getInput()) + " " + e.getReason() + " @" + e.getIndex();
        }
        System.out.println(show(scheme) + " " + show(user) + " " + show(host) + " " + port + " "
                + show(path) + " " + show(query) + " " + show(fragment) + " -> " + result);
    }

    /** The text written for a host alone. */
    static String written(String host) {
        try {
            return new URI("s", null, host, -1, null, null, null).toString();
        } catch (URISyntaxException e) {
            return e.getInput();
        }
    }

    /** As an exception reports its input: runs of spaces as one, none at either end. */
    static String collapse(String s) {
        return s.replaceAll(" +", " ").replaceAll("^ | $", "");
    }

    static boolean colon(String h) {
        return h.indexOf(':') >= 0;
    }

    static void hosts() {
        List<String> hosts = new ArrayList<>();
        hosts.add("");
        String alphabet = "a1:[].% /@";
        for (int from = 0, length = 1; length <= 4; length++) {
            int to = hosts.size();
            for (int i = from; i < to; i++) {
                for (char c : alphabet.toCharArray()) {
                    hosts.add(hosts.get(i) + c);
                }
            }
            from = to;
        }
        for (String h : new String[] {"::1", "[::1]", "::1%eth0", "[::1%eth0]", "1:2:3:4:5:6:7:8",
            "::ffff:1.2.3.4", "host:8080", "not an address:", "[::1]:80", "::1]", "[::1", "a[::1]",
            "[::1]a", "\u00e9:\u00a0", "fe80::1%25"}) {
            hosts.add(h);
        }
        String[] names = {"a colon", "a colon, no [ first", "a colon, no ] last",
            "a colon, neither [ first nor ] last", "a colon, no [ or ] anywhere",
            "a colon, not both [ first and ] last", "two colons, neither [ first nor ] last",
            "a colon, no [ first; ] anywhere allowed"};
        List<Predicate<String>> rules = List.of(
                h -> colon(h),
                h -> colon(h) && !h.startsWith("["),
                h -> colon(h) && !h.endsWith("]"),
                h -> colon(h) && !h.startsWith("[") && !h.endsWith("]"),
                h -> colon(h) && h.indexOf('[') < 0 && h.indexOf(']') < 0,
                h -> colon(h) && !(h.startsWith("[") && h.endsWith("]")),
                h -> h.indexOf(':') != h.lastIndexOf(':') && !h.startsWith("[") && !h.endsWith("]"),
                h -> colon(h) && !h.startsWith("["));
        int[] misses = new int[rules.size()];
        String[] first = new String[rules.size()];
        int wrapped = 0;
        int plain = 0;
        int other = 0;
        for (String h : hosts) {
            String text = written(h);
            boolean isWrapped = text.equals(collapse("s://[" + h + "]"))
                    || text.equals("s://[" + h + "]");
            boolean isPlain = text.equals(collapse("s://" + h)) || text.equals("s://" + h);
            if (isWrapped) {
                wrapped++;
            } else if (isPlain) {
                plain++;
            } else {
                other++;
                System.out.println("neither: " + show(h) + " " + show(text));
            }
            for (int r = 0; r < rules.size(); r++) {
                if (rules.get(r).test(h) != isWrapped) {
                    misses[r]++;
                    if (first[r] == null) {
                        first[r] = h;
                    }
                }
            }
        }
        System.out.println(hosts.size() + " hosts: " + wrapped + " bracketed, " + plain
                + " as written, " + other + " otherwise");
        for (int r = 0; r < rules.size(); r++) {
            System.out.println("rule [" + names[r] + "] wrong for " + misses[r] + " first "
                    + show(first[r]));
        }
    }

    public static void main(String[] args) {
        hosts();
        System.out.println("-- hosts, one by one");
        for (String h : new String[] {"", "h", "::1", "[::1]", "a:b", "h:1", ":", "[a:b", "a:b]",
            "[a", "a]", "[", "]", "[]", "a[:]", "[:]a", "::1%x y", "[h]", "a b", "\u00e9", "a%41",
            "h/p", "h?q", "h#f", "u@h"}) {
            row("s", null, h, -1, null, null, null);
            row("s", "u", h, 1, "/p", null, null);
        }
        System.out.println("-- user information and port, with and without a host");
        for (String user : new String[] {null, "", "u"}) {
            for (String host : new String[] {null, "", "h"}) {
                for (int port : new int[] {Integer.MIN_VALUE, -2, -1, 0, 80}) {
                    for (String path : new String[] {null, "", "/p"}) {
                        row("s", user, host, port, path, null, null);
                        row(null, user, host, port, path, null, null);
                    }
                }
            }
        }
        System.out.println("-- quoting");
        String all = " \"#%25/:;<>?@[\\]^`{|}\u0001\u007f\u00a0\u2028\u00e9\ud83d\ude00";
        row("s", all, "h", -1, null, null, null);
        row("s", null, "h", -1, "/" + all, null, null);
        row("s", null, "h", -1, null, all, null);
        row("s", null, "h", -1, null, null, all);
        row("s", null, "h", -1, null, "", "");
        System.out.println("-- a relative path, alone and with another part wrong");
        for (String scheme : new String[] {null, "", "s", "1s", "a b", "a:b", "a/b"}) {
            for (String path : new String[] {null, "", "/", "a", "a b", "?", ":"}) {
                row(scheme, null, null, -1, path, null, null);
                row(scheme, null, "h", -1, path, null, null);
            }
            row(scheme, "u", null, -1, "a", null, null);
            row(scheme, null, "a_b", -1, "a", null, null);
            row(scheme, null, "[", -1, "a", null, null);
            row(scheme, null, "a:b", -1, "a", null, null);
            row(scheme, null, "h", -2, "a", null, null);
            row(scheme, null, null, 5, "a", null, null);
            row(scheme, "[", "h", -1, "a", "q ?", "f #");
        }
        System.out.println("-- no scheme: a path that runs into what precedes it");
        row(null, null, "h", -1, "a", null, null);
        row(null, null, "h", 8, "0", null, null);
        row(null, "u", null, -1, "h", null, null);
        row(null, null, null, -1, "//h", null, null);
        row(null, null, null, -1, "a:b", null, null);
    }
}
