import java.util.*;
import java.util.function.*;
import java.util.regex.*;

/**
 * Where \G matches, and where the next find() starts, after each operation of a matcher and each
 * pair of them: successful and failed matches, find(int), reset, region, usePattern and the
 * replacements. The documentation says "the end of the previous match" and no more.
 */
public class GAnchor {
    static final String TEXT = "aab-aab";
    static final Map<String, Consumer<Matcher>> OPS = new LinkedHashMap<>();

    static void with(Matcher m, String regex) {
        m.usePattern(Pattern.compile(regex));
    }

    static {
        for (String p : new String[] {"a", "aa", "aab", "aab-aab", "b", "-", "z", "", "a*"}) {
            OPS.put("matches " + p, m -> { with(m, p); m.matches(); });
            OPS.put("lookingAt " + p, m -> { with(m, p); m.lookingAt(); });
            OPS.put("find " + p, m -> { with(m, p); m.find(); });
        }
        for (int at : new int[] {0, 2, 4, 7}) {
            OPS.put("find(" + at + ") a", m -> { with(m, "a"); m.find(at); });
            OPS.put("find(" + at + ") z", m -> { with(m, "z"); m.find(at); });
        }
        OPS.put("find(9)", m -> m.find(9));
        OPS.put("reset", m -> m.reset());
        OPS.put("reset text", m -> m.reset(TEXT));
        OPS.put("region 0", m -> m.region(0, 7));
        OPS.put("region 2", m -> m.region(2, 7));
        OPS.put("region 4", m -> m.region(4, 6));
        OPS.put("usePattern", m -> with(m, "q"));
        OPS.put("bounds", m -> m.useTransparentBounds(true).useAnchoringBounds(false));
        OPS.put("append", m -> m.appendReplacement(new StringBuilder(), "x"));
        OPS.put("appendTail", m -> m.appendTail(new StringBuilder()));
        for (String p : new String[] {"a", "z", "", "\\Ga", "\\G."}) {
            OPS.put("replaceAll " + p, m -> { with(m, p); m.replaceAll("x"); });
            OPS.put("replaceAll function " + p, m -> { with(m, p); m.replaceAll(r -> "x"); });
            OPS.put("replaceFirst " + p, m -> { with(m, p); m.replaceFirst("x"); });
            OPS.put("results " + p, m -> { with(m, p); m.results().count(); });
        }
        OPS.put("toMatchResult", m -> m.toMatchResult());
    }

    static final String[] PROBES = {"\\G", "\\Ga", "\\G.", "x|\\G-", "a\\G", "(?<=\\G..)", "(?<=\\G)", "(?=\\G)a*"};

    static String observe(List<String> history) {
        StringBuilder out = new StringBuilder();
        for (String probe : PROBES) {
            for (String how : new String[] {"m", "l", "f", "ff"}) {
                Matcher m = Pattern.compile("a").matcher(TEXT);
                for (String op : history) {
                    try {
                        OPS.get(op).accept(m);
                    } catch (IllegalStateException | IndexOutOfBoundsException e) {
                    }
                }
                with(m, probe);
                boolean found = switch (how) {
                    case "m" -> m.matches();
                    case "l" -> m.lookingAt();
                    case "f" -> m.find();
                    default -> { m.find(); yield m.find(); }
                };
                out.append(' ').append(found ? m.start() + "" + m.end() : "-");
            }
        }
        return out.toString();
    }

    public static void main(String[] args) {
        System.out.println("none:" + observe(List.of()));
        for (String first : OPS.keySet()) {
            System.out.println(first + ":" + observe(List.of(first)));
        }
        for (String first : OPS.keySet()) {
            Map<String, List<String>> same = new LinkedHashMap<>();
            for (String second : OPS.keySet()) {
                same.computeIfAbsent(observe(List.of(first, second)), k -> new ArrayList<>()).add(second);
            }
            same.forEach((seen, seconds) -> System.out.println(first + " then " + seconds + ":" + seen));
        }
        Matcher m = Pattern.compile("\\Ga").matcher("aaab aaa");
        StringBuilder out = new StringBuilder();
        while (m.find()) out.append(m.start());
        System.out.println(out + " " + m.find() + " " + m.find(5) + m.start() + " " + m.find() + m.start());
        System.out.println(Arrays.toString("aaba".split("\\Ga")) + " " + "aaba".replaceAll("\\Ga", "-"));
    }
}
