import java.util.*;
import java.util.regex.*;

/**
 * {@code start}, {@code end} and {@code group} by name: the {@code MatchResult} defaults that a
 * program's own result inherits, and {@code Matcher} and its {@code toMatchResult}. A null name is
 * refused before {@code namedGroups} is asked.
 */
public class MatchResultNames {
    static class Mr implements MatchResult {
        boolean matched; Map<String,Integer> names;
        public int start() { return 0; } public int end() { return 1; }
        public int start(int g) { System.out.println("  start(" + g + ")"); if (!matched) throw new IllegalStateException("none"); return 0; }
        public int end(int g) { System.out.println("  end(" + g + ")"); if (!matched) throw new IllegalStateException("none"); return 1; }
        public String group() { return "g"; }
        public String group(int g) { System.out.println("  group(" + g + ")"); if (!matched) throw new IllegalStateException("none"); return "g"; }
        public int groupCount() { return 1; }
        @Override public Map<String,Integer> namedGroups() { System.out.println("  namedGroups"); return names; }
    }
    static class Bare extends Mr { @Override public Map<String,Integer> namedGroups() { throw new UnsupportedOperationException("bare"); } }
    static class Has extends Mr { @Override public boolean hasMatch() { System.out.println("  hasMatch"); return matched; } }
    static class Def implements MatchResult {
        public int start() { return 0; } public int end() { return 1; } public int start(int g) { return 0; } public int end(int g) { return 1; }
        public String group() { return "g"; } public String group(int g) { return "g"; } public int groupCount() { return 1; }
    }
    interface C { Object get() throws Exception; }
    static void t(String l, C c) {
        System.out.println(l);
        try { System.out.println("  -> " + c.get()); }
        catch (Exception e) {
            // The JVM words the failure of a null map itself.
            String message = e.getMessage();
            boolean generated = e instanceof NullPointerException
                    && (message == null || message.startsWith("Cannot invoke"));
            System.out.println("  !! " + e.getClass().getName() + (generated ? "" : ": " + message));
        }
    }
    static void all(String l, MatchResult r) {
        for (String n : new String[] {"a", "zz", null}) {
            t(l + " start " + n, () -> r.start(n));
            t(l + " end " + n, () -> r.end(n));
            t(l + " group " + n, () -> r.group(n));
        }
    }
    public static void main(String[] args) {
        for (boolean m : new boolean[] {false, true}) {
            var a = new Mr(); a.matched = m; a.names = Map.of("a", 1); all("own Map.of " + m, a);
            var h = new HashMap<String,Integer>(); h.put("a", 1);
            var b = new Mr(); b.matched = m; b.names = h; all("own HashMap " + m, b);
            var hs = new Has(); hs.matched = m; hs.names = h; all("own hasMatch " + m, hs);
            var x = new Bare(); x.matched = m; all("bare " + m, x);
        }
        all("def", new Def());
        var nk = new HashMap<String,Integer>(); nk.put(null, 1); nk.put("n", null);
        var c = new Mr(); c.matched = true; c.names = nk; all("nullkey", c); t("nullvalue", () -> c.group("n"));
        var d = new Mr(); d.matched = true; d.names = null; all("nullmap", d);
        Pattern p = Pattern.compile("(?<a>x)?y");
        Matcher mm = p.matcher("y");
        all("matcher before", mm);
        all("result before", mm.toMatchResult());
        mm.find();
        all("matcher after", mm);
        all("result after", mm.toMatchResult());
        Matcher no = p.matcher("q"); no.find(); all("result failed", no.toMatchResult());
        Matcher none = Pattern.compile("y").matcher("y"); all("nonames result before", none.toMatchResult()); none.find(); all("nonames result after", none.toMatchResult());
        }
}
