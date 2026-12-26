import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

/**
 * What the JVM says of a server-based authority that is one host name: the reason and the index in
 * the name of a refusal, or "host". First every name of up to {@code LENGTH} characters over one
 * character of each kind, then names of two and three labels of every sort, then other characters.
 */
public class HostnameFaults {
    static final char[] ALPHABET = {'a', '1', '-', '.', '_'};
    static final int LENGTH = 7;
    static final String[] LABELS = {"a", "1", "ab", "1a", "a1", "a-b", "a--b", "1-2", "-", "-a",
        "a-", "-1", "1-", "-a-", "_", "_a", "a_", "a_b", "-_", "_-", "a-_", "_-a", "", "A", "Z9",
        "xn--a"};
    static final String[] OTHERS = {"!", "~", "*", "'", "(", ")", ";", "$", "&", "=", "+", ",",
        "@", "%41", "\u00e9", "\uff41", "\uff11", "[", "]"};

    static void ask(String name) {
        if (name.isEmpty() || name.charAt(0) == '[') {
            return;
        }
        String result;
        try {
            URI u = new URI("//" + name).parseServerAuthority();
            result = name.equals(u.getHost()) ? "host" : "other host=" + u.getHost();
        } catch (URISyntaxException e) {
            result = e.getReason() + "\t" + (e.getIndex() - 2);
        }
        System.out.println(name + "\t" + result);
    }

    static void every(String prefix) {
        ask(prefix);
        if (prefix.length() < LENGTH) {
            for (char c : ALPHABET) {
                every(prefix + c);
            }
        }
    }

    public static void main(String[] args) {
        every("");
        List<String> names = new ArrayList<>();
        for (String a : LABELS) {
            for (String b : LABELS) {
                names.add(a + "." + b);
                for (String c : LABELS) {
                    names.add(a + "." + b + "." + c);
                }
            }
        }
        for (String other : OTHERS) {
            for (String pattern : new String[] {"X", "aX", "Xa", "aXb", "-X", "X-", "a-X", "X.a",
                "a.X", "a.1X", "a.X1", "1.aX", "-a.X", "a-.X", "X.-a", "X.1", "a..X", "X..a",
                ".X", "a.X.", "1.2.3.4X"}) {
                names.add(pattern.replace("X", other));
            }
        }
        for (String name : names) {
            ask(name);
            ask(name + ".");
        }
    }
}
