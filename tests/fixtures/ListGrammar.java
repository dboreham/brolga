import java.text.ListFormat;

/**
 * The rest of getInstance(String[])'s grammar, each case in each of the five patterns: missing,
 * repeated, misplaced and unknown placeholders, blanks, quotes, lone braces and bad arrays.
 */
public class ListGrammar {
    static final String[] PLAIN = {"{0}, {1}", "{0}; {1}", "{0} and {1}", "{0} & {1}", "{0}, {1} + {2}"};

    static void p(int where, String pattern) {
        String[] a = PLAIN.clone();
        a[where] = pattern;
        StringBuilder out = new StringBuilder(where + " [" + pattern + "]");
        try {
            ListFormat f = ListFormat.getInstance(a);
            for (int n = 1; n <= 5; n++) {
                Object[] l = new Object[n];
                for (int i = 0; i < n; i++) l[i] = i + 1;
                try { out.append(" | ").append(f.format((Object) l)); }
                catch (IllegalArgumentException e) { out.append(" | IllegalArgumentException"); }
            }
        } catch (IllegalArgumentException e) {
            out.append(" | refused by getInstance");
        }
        System.out.println(out.toString().replace("\n", "\\n"));
    }

    /**
     * An index that one pattern hides in quotes and another pattern's apostrophe shows: each of the
     * start, middle and end patterns as the holder and as the one that opens the quote, with the
     * patterns for two and three given and left to be filled in.
     */
    static void hidden() {
        for (String index : new String[] {"{0}", "{1}", "{2}", "{3}", "{9}", "{10}", "{0,number}", "{x}"}) {
            for (int holder = 0; holder < 3; holder++) {
                for (int opener = 0; opener < 3; opener++) {
                    for (boolean filled : new boolean[] {false, true}) {
                        for (int tail = 0; tail < (holder == 2 ? 2 : 1); tail++) {
                            String[] a = PLAIN.clone();
                            if (filled) {
                                a[3] = "";
                                a[4] = "";
                            }
                            a[opener] = "{0} ' {1}";
                            a[holder] = tail == 0 ? "{0} ' " + index + " {1}" : "{0} {1} ' " + index;
                            all("hidden " + holder + " opened by " + opener + " " + filled + " " + tail + " " + index, a);
                        }
                    }
                }
            }
        }
    }

    static void all(String label, String[] a) {
        StringBuilder out = new StringBuilder(label);
        try {
            ListFormat f = ListFormat.getInstance(a);
            for (int n = 1; n <= 6; n++) {
                Object[] l = new Object[n];
                for (int i = 0; i < n; i++) l[i] = "e" + i;
                try { out.append(" | ").append(f.format((Object) l)); }
                catch (IllegalArgumentException e) { out.append(" | IllegalArgumentException"); }
            }
        } catch (IllegalArgumentException e) {
            out.append(" | refused by getInstance");
        }
        System.out.println(out);
    }

    public static void main(String[] args) {
        for (int w = 0; w < 5; w++) {
            String z = w == 4 ? " {2}" : "";
            for (String s : new String[] {"{1}", "{0}", "", "none", "{0} {0} {1}", "{0} {1} {1}", "{0} {1} {0}", "{1} {0} {1}",
                    "{1} {0}", "{0} {1} {2}", "{0} {2} {1}", "{0} {3} {1}", "{3} {0} {1}", "{0} {1} {3}", "{ 0} {1}", "{0 } {1}",
                    "{0} {1 }", "{0} { 0} {1}", "{00} {1}", "{0} ' {1}", "{0} '' {1}", "'{0}' {1}", "{0} '{1}'", "'{0} {1}'",
                    "{0} '{' {1}", "{0} '}' {1}", "{0} '{x}' {1}", "{0} { {1}", "{0} } {1}", "{ {0} {1}", "} {0} {1}",
                    "{0} {1} {", "{0} {1} }", "{0} {} {1}", "{0} {x} {1}", "{0} {1,number} {0} {1}", "{0}{1}", "{0} ${ {1}", "{0} {1}\n"}) {
                p(w, s.isEmpty() || s.equals("none") ? (s.equals("none") ? "abc" : "") : s + z);
            }
            if (w == 4) { p(4, "{0} {1}"); p(4, "{0} {2} {1}"); p(4, "{2} {0} {1}"); p(4, "{0} {1} {2} {2}"); }
        }
        // A quote in the start pattern unquotes what the middle one quotes.
        String[] quoted = PLAIN.clone();
        quoted[0] = "' {0}, {1}";
        quoted[1] = "{0} ' {0,number} {1}";
        try {
            System.out.println(ListFormat.getInstance(quoted).format((Object) new Object[] {1, 2, 3, 4}));
        } catch (IllegalArgumentException e) {
            System.out.println("quoted across patterns | refused by getInstance");
        }
        // The middle pattern's quote falls one way after one copy and the other way after two.
        all("hidden in the end, one middle", new String[] {"{0}s{1}", "{0}'m{1}", "{0}'{3}e{1}", "{0}t{1}",
            "{0}u{1}v{2}"});
        all("hidden in the middle, one middle", new String[] {"{0}s'{1}", "{0}{3}'m{1}", "{0}e{1}", "{0}t{1}",
            "{0}u{1}v{2}"});
        hidden();
        for (String[] a : new String[][] {null, {}, {"{0}{1}"}, {"a", "b", "c", "d"}, {"", "", "", "", "", ""},
                {null, "{0}{1}", "{0}{1}", "", ""}, {"{0}{1}", "{0}{1}", "{0}{1}", null, ""}, {"{0}{1}", "{0}{1}", "{0}{1}", "", null}}) {
            try { ListFormat.getInstance(a); System.out.println("array accepted"); }
            catch (Exception e) { System.out.println(java.util.Arrays.toString(a) + " " + e.getClass().getSimpleName() + " " + e.getMessage()); }
        }
    }
}
