import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Prints what one member of a character class does. For each pattern: whether it compiles, the
 * error's description and index, which characters of a fixed list match, and where empty matches
 * start in a surrogate pair (a pattern with a wide class does not start between the halves).
 * With the argument "all" it prints every short class body over a token list instead.
 */
public class RegexClassItemProbe {
    static final int[] CHARS = {
        0, 1, 7, 8, 9, 10, 11, 12, 13, 27, ' ', '!', '"', '#', '$', '&', '\'', '(', ')', '*', '+', ',',
        '-', '.', '/', '0', '1', '5', '9', ':', '=', '?', '@', 'A', 'E', 'I', 'K', 'M', 'N', 'Q', 'R',
        'S', 'X', 'Z', '[', '\\', ']', '^', '_', '`', 'a', 'b', 'c', 'd', 'e', 'h', 'i', 'k', 'm', 'n',
        'p', 'q', 's', 't', 'u', 'v', 'x', 'y', 'z', '{', '|', '}', '~', 0x7f, 0x85, 0xa0, 0xb5, 0xc5, 0xdf,
        0xe0, 0xe5, 0xe9, 0xff, 0x100, 0x130, 0x131, 0x178, 0x17f, 0x1c4, 0x1c5, 0x1c6, 0x39c, 0x3a3,
        0x3a9, 0x3bc, 0x3c2, 0x3c3, 0x3c9, 0x1680, 0x1e9e, 0x2028, 0x2029, 0x2126, 0x212a, 0x212b,
        0x3000, 0xd7ff, 0xd800, 0xd83d, 0xdbff, 0xdc00, 0xde00, 0xdfff, 0xe000, 0xfffd, 0xffff,
        0x10000, 0x10400, 0x10428, 0x1f600, 0x1f601, 0x10ffff};

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 32 && c < 127) {
                b.append(c);
            } else {
                b.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return b.toString();
    }

    static String run(String regex, int flags) {
        StringBuilder out = new StringBuilder();
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex, flags);
        } catch (PatternSyntaxException e) {
            return "PSE " + e.getDescription() + " @" + e.getIndex();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
        out.append('{');
        int from = -1;
        int to = -1;
        for (int i = 0; i <= CHARS.length; i++) {
            boolean in = i < CHARS.length && pattern.matcher(new String(Character.toChars(CHARS[i]))).matches();
            if (in) {
                if (from < 0) {
                    from = CHARS[i];
                }
                to = CHARS[i];
            } else if (from >= 0) {
                out.append(Integer.toHexString(from));
                if (to != from) {
                    out.append("..").append(Integer.toHexString(to));
                }
                out.append(' ');
                from = -1;
            }
        }
        out.append('}');
        try {
            Matcher m = Pattern.compile("(?:" + regex + ((flags & Pattern.COMMENTS) != 0
                    || regex.startsWith("(?x)") ? "\n" : "") + ")??", flags).matcher("\ud83d\ude00");
            out.append(" starts");
            while (m.find()) {
                out.append(' ').append(m.start());
            }
        } catch (PatternSyntaxException e) {
            // The class ends inside a quotation, so nothing can be written after it.
        }
        return out.toString();
    }

    static void p(String regex) {
        f(regex, 0);
    }

    static void f(String regex, int flags) {
        System.out.println("/" + esc(regex) + "/" + flags + "  " + run(regex, flags));
    }

    /** Each body as a class of its own, and before an empty intersection after \x{100} and after q. */
    static void member(String x, int flags) {
        f("[" + x + "]", flags);
        f("[\\x{100}" + x + "&&]", flags);
        f("[q" + x + "&&]", flags);
    }

    static final String[] ENDS = {
        "0", "a", "z", "\\-", "\\+", "\\]", "\\[", "\\^", "\\&", "\\ ", "\\#", "\\\\", "\\.", "\\$",
        "\\x41", "\\x{41}", "\\x{1F600}", "\\x{d800}", "\\x{10FFFF}", "\\u0041", "\\ud800", "\\udc00",
        "\\ud83d\\ude00", "\\ud83d\\u0041", "\\ud83d\\u005d", "\\ud83d\\u002d", "\ud83d\ude00", "\ud800",
        "\\\ud83d\ude00", "\\00", "\\0101", "\\0377", "\\cA", "\\c-", "\\c]", "\\t", "\\n", "\\r",
        "\\f", "\\a", "\\e", "\\N{LATIN SMALL LETTER A}", "\\d", "\\D", "\\s", "\\S", "\\w", "\\W",
        "\\h", "\\H", "\\v", "\\V", "\\p{L}", "\\P{L}", "\\pL", "\\R", "\\b", "\\B", "\\X", "\\A",
        "\\z", "\\Z", "\\G", "\\k", "\\1", "\\9", "\\y", "\\E", "\\Q\\E", "\\Qa\\E", "\\Q-\\E",
        "\\Q]\\E", "\\Qab\\E", "+", ",", ".", "$", "*", "?", "(", ")", "|", "{", "}", "^", "&", "#", " ",
        "-", "[", "]", "&&", "[b]", "\u00e9", "\u00b5", "K", "k", "i", "\u00ff", "\u00c5"};

    static void brief() {
        for (String x : ENDS) {
            member(x, 0);
            member("!-" + x, 0);
            member(x + "-~", 0);
            member(x + "-\\x{10FFFF}", 0);
            member("\\x00-" + x, 0);
            member("\\x{10FFFF}-" + x, 0);
            member(x + "-\\x00", 0);
            member(x + "-" + x, 0);
            member("\\x{10FFFF}-" + x + "\\Q\\E", 0);
            p("[" + x);
            p("[a" + x);
            p("[a-" + x);
            p("[" + x + "-");
        }
        String[] bodies = {
            "-", "-a", "a-", "--", "---", "----", "a--", "--a", "+--", "--z", "a-c-e", "a-c-", "a-c--e",
            "\\d-z", "a-\\d", "\\d-", "\\d-]", "\\d--z", "\\d-\\d", "-\\d", "a-[b]", "a-[", "a-&&b",
            "a-&&[a]", "a-&b", "&-z", "&&-z", "a&&-z", "a-z&&-", "a-]", "a-]]", "-]", "]-_", "]-",
            "a\\Q-\\Ez", "a\\Q-z\\E", "\\Qa-\\Ez", "\\Qa\\E-z", "a-\\Qz\\E", "a-\\Q\\Ez",
            "a\\Q\\E-z", "a-\\Q]\\E", "a-\\Q\\E]", "a\\Q\\E-]", "a\\-z", "a\\-", "\\--z", "a-\\-",
            "\\v-z", "a-\\v", "\\v-", "\\v-]", "\\v-[b]", "\\v-&&", "\\v--", "\\v\\Q-\\Ez",
            "\\v\\Q\\E-z", "\\h-z", "a-\\h", "a-\\x{41}", "a-\\ud800\\u0041", "\\ud800\\u0061-z",
            "\\ud800\\u002d-z", "\\ud800\\u002dz", "a-\\ud800\\u005d", "a-\\ud800\\u007a",
            "z-\\ud800\\u005d", "\\ue000-\\ud800\\u005d", "\\ue000-\\ud800\\ud800",
            "\\ue000-\\ud800", "\\ue000-\\ud800x", "\\ue000-\\ud800\\Q\\E", "\\ue000-\\u0041\\Q\\E",
            "\\ue000-\\ud800\\u0041\\Q\\E", "z-a\\Q\\E", "z-a\\Q\\E\\Q\\E", "z-a\\Qb\\E",
            "\\ud83d-\\ude00", "\\ud83d\\ude00-\\ud83d\\ude01", "\ud83d\ude00-\ud83d\ude01",
            "\ud83d\ude01-\ud83d\ude00", "\\ud7ff-\\ue000", "\\x{d7ff}-\\x{d800}",
            "\\x{dfff}-\\x{e000}", "\\x{e000}-\\x{ffff}", "\\x{ffff}-\\x{10000}", "a-\\c",
            "\\c-z", "\\", "a-\\", "\\x", "a-\\x", "a-\\x{", "a-\\u12", "a-\\0", "a-\\N", "a-\\p",
            "a-\\p{", "a-\\c"};
        for (String body : bodies) {
            member(body, 0);
            p("[^" + body + "]");
            p("[" + body);
        }
        for (String regex : new String[] {"[\\", "[a-\\", "[a-", "[a", "[", "[-", "[\\Q", "[a\\Q", "[a-\\Q",
                "[\\Qa", "[a-\\Qz", "[a-z\\E", "([a-", "([\\", "([a-\\", "(?:[a-z", "[[a-", "[a&&\\",
                "x[z-a]", "[z-a", "\ud83d\ude00[z-a]", "[\ud83d\ude00-a]", "\\Qab\\E[z-a]"}) {
            p(regex);
        }
        int ci = Pattern.CASE_INSENSITIVE;
        int cu = ci | Pattern.UNICODE_CASE;
        int[] cased = {'a', 'z', 'A', 'Z', 'I', 'i', 'k', 'K', 's', 'S', 0xb5, 0xc5, 0xe5, 0xe9, 0xff,
            0xdf, 0x100, 0x130, 0x131, 0x178, 0x17f, 0x1c4, 0x1c5, 0x1c6, 0x39c, 0x3a3, 0x3a9, 0x3bc,
            0x3c2, 0x3c3, 0x3c9, 0x1e9e, 0x2126, 0x212a, 0x212b, 0x10400, 0x10428, '0', '-', 0x3000,
            0xd800, 0x1f600};
        for (int flags : new int[] {ci, cu, Pattern.UNICODE_CASE, ci | Pattern.UNICODE_CHARACTER_CLASS}) {
            for (int c : cased) {
                String one = "\\x{" + Integer.toHexString(c) + "}";
                member(one, flags);
                member(one + "-" + one, flags);
            }
            for (String body : new String[] {"a-z", "A-Z", "0-9", "!-/", "Z-a", "J-L", "j-l", "\\x{100}-\\x{17f}",
                    "\\x{3000}-\\x{3001}", "\\x{e000}-\\x{f000}", "-", "\\d", "\\v-z", "a-\\d", "z-a"}) {
                member(body, flags);
            }
        }
        int x = Pattern.COMMENTS;
        for (String body : new String[] {"a - z", "a- z", "a -z", "a-z ", " a-z", "a #c\n-z", "a-#c\nz",
                "a- #c\n z", "a - ]", "a- ]", "a -]", "a - ", "a- ", "a -", "a - [b]", "a- [b]", "a - &&b",
                "a- &&[a]", "a - -", "- - z", "a - c - e", "\\d - z", "a - \\d", "\\v - z", "\\v -z",
                "\\v- z", "\\v - ]", "\\v - [b]", "\\v #c\n - z", "a - \\v", "a - \\ ", "\\ - z", "a \\- z",
                "a - \\Q z\\E", "a - \\Q\\E z", "a \\Q-\\E z", "a \\Q \\E- z", "a -\\Q \\E z", "a - #",
                "a - #\n]", "z - a", "z - a \\Q\\E", "z - a ", "z - a #c\n", "a - \\ud800 \\u005d",
                "\\ud800 \\u0061 - z", "\\ue000 - \\ud800 x", "\\ue000 - \\ud800", "a - \\x { 4 1 }",
                "a - \\c ", "a - \\c z", "\\c - z", "a - \\", "a - \\ z", "& - z", "& -z", "&- z",
                "& a - z", "& [ - z", "& ] - z", "& \\v - z", "& - ", "a - z - ", "a-\u00a0z", "a-\u2028z"}) {
            member(body, x);
            f("[" + body, x);
            f("[" + body + "]", x | ci);
            p("(?x)[" + body + "]");
        }
        for (String body : new String[] {"a - z", "a- z", "a -z", "&-z", "& -z", "&a-z", "& a-z"}) {
            member(body, 0);
        }
        f("[a-#\nz]", x | Pattern.UNIX_LINES);
        f("[a-#\rz]", x | Pattern.UNIX_LINES);
    }

    /** Which members join the shared set, which widen the pattern, and where an end is reported. */
    static void sharedAndWide() {
        // After an intersection a later '&' brings the shared set back, U+000B with it if it is there.
        for (String regex : new String[] {"[\\v-[a]&&[a]&&&q]", "[\\v[a]&&[a]&&&q]", "[\\x0B[a]&&[a]&&&q]",
                "[\\x0B-\\x0B[a]&&[a]&&&q]", "[a-a[b]&&[b]&&&q]", "[\\v -[a]&&[a]&&&q]"}) {
            p(regex);
        }
        // A match may start between the halves of a pair only when the pattern has no wide class.
        String[] bodies = {"a", "a-z", "a-a", "k", "k-k", "0-1", "-z", "\\v", "\\v-", "\\v-z", "\\x{100}",
            "\\x{100}-\\x{100}", "\\x{3000}", "\\x{3000}-\\x{3001}", "\\x{b5}", "\\x{e9}", "\\x{e9}-\\x{e9}",
            "\\x{d7ff}-\\x{d7ff}", "\\x{d7ff}-\\x{d800}", "\\x{d800}", "\\x{dfff}-\\x{e000}", "\\x{e000}-\\x{ffff}",
            "\\x{d000}-\\x{f000}", "\\x{ffff}-\\x{10000}", "\\x{10000}"};
        for (String flags : new String[] {"", "(?i)", "(?u)", "(?iu)", "(?iU)"}) {
            StringBuilder out = new StringBuilder(flags + " wide:");
            for (String body : bodies) {
                if (!Pattern.compile(flags + "(?<!\\A)(?:[" + body + "]|.)").matcher("\ud83d\ude00").find()) {
                    out.append("  ").append(body);
                }
            }
            System.out.println(out);
        }
        // Filler after the end of a reversed range, by how the end is written.
        for (String end : new String[] {"a", "\\x41", "\\101", "\\0101", "\\-", "\\t", "\\v", "\\u0041", "\\cA",
                "\ud83d\ude00"}) {
            p("(?x)[\\x{10FFFF} - " + end + " ]");
            p("(?x)[\\x{10FFFF} - " + end + " #c\n]");
        }
        for (String regex : new String[] {"[\\00-", "[\\00-a", "[\\00-\\", "(?x)[a -#x", "(?x)[\\00- "}) {
            p(regex);
        }
    }

    static final String[] TOKENS = {
        "a", "c", "z", "-", "-", "[", "]", "^", "&", "&&", " ", "#", "\n", "\\", "\\d", "\\v", "\\h",
        "\\p{L}", "\\pL", "\\x41", "\\u0041", "\\ud800", "\\udc00", "\\u002d", "\\u005d", "\ud83d\ude00",
        "\\Q", "\\E", "\\Q\\E", "\\-", "\\0", "7", "\\c", "\\b", "\\R", "\\N{x}", "\\1", "\u00b5"};

    static void all() {
        int n = TOKENS.length;
        for (int flags : new int[] {0, Pattern.COMMENTS, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE}) {
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    for (int k = 0; k < n; k++) {
                        String body = TOKENS[i] + TOKENS[j] + TOKENS[k];
                        f("[" + body + "]", flags);
                        if (flags != Pattern.CASE_INSENSITIVE && i != 0) {
                            f("[" + body, flags);
                        }
                    }
                }
            }
        }
        long seed = 12345;
        for (int round = 0; round < 60000; round++) {
            StringBuilder body = new StringBuilder("[");
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            int length = 4 + (int) ((seed >>> 33) % 5);
            for (int i = 0; i < length; i++) {
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                body.append(TOKENS[(int) ((seed >>> 33) % n)]);
            }
            body.append(']');
            f(body.toString(), (seed & 0x100000) != 0 ? Pattern.COMMENTS : 0);
        }
    }

    public static void main(String[] args) {
        if (args.length > 0) {
            all();
        } else {
            brief();
            sharedAndWide();
        }
    }
}
