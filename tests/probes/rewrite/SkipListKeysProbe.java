import java.util.*;
import java.util.concurrent.*;

/** equals between maps that do not treat the same keys as one. */
public class SkipListKeysProbe {
    static ConcurrentSkipListMap<String, String> csl(boolean ignoreCase, String... k) {
        ConcurrentSkipListMap<String, String> m =
                new ConcurrentSkipListMap<>(ignoreCase ? String.CASE_INSENSITIVE_ORDER : null);
        for (String s : k) {
            m.put(s, "v");
        }
        return m;
    }

    static Map<String, String> tree(boolean ignoreCase, String... k) {
        TreeMap<String, String> m = new TreeMap<>(ignoreCase ? String.CASE_INSENSITIVE_ORDER : null);
        for (String s : k) {
            m.put(s, "v");
        }
        return m;
    }

    public static void main(String[] args) {
        for (boolean here : new boolean[] {false, true}) {
            ConcurrentSkipListMap<String, String> m = csl(here, "a");
            System.out.println("here ignores case " + here + ": whole " + m.equals(tree(!here, "A")) + " view "
                    + m.tailMap("").equals(tree(!here, "A")) + " descending "
                    + m.descendingMap().equals(tree(!here, "A")));
        }
    }
}
