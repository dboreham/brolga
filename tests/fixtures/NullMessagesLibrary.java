import java.util.*;

/** Null arguments that fail inside the class library. */
public class NullMessagesLibrary {
    static void p(String label, Runnable r) {
        try {
            r.run();
            System.out.println(label + ": no exception");
        } catch (NullPointerException e) {
            System.out.println(label + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        p("builder", () -> new StringBuilder((String) null));
        p("compareTo", () -> "a".compareTo(null));
        p("contains", () -> "a".contains(null));
        p("treeMap", () -> new TreeMap<String, String>().put(null, ""));
        p("addAll", () -> new ArrayList<String>().addAll(null));
        p("sort", () -> Arrays.sort((int[]) null));
    }
}
