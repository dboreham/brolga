import java.util.Properties;
import java.util.function.Supplier;

/** Properties.remove(key, value) and merge with null arguments. */
public class PropertiesNullArguments {
    static void show(Properties properties, String label, Supplier<Object> action) {
        try {
            System.out.println(label + ": " + action.get() + " " + properties);
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException " + properties);
        }
    }

    public static void main(String[] args) {
        for (boolean full : new boolean[] {false, true}) {
            Properties p = new Properties();
            if (full) {
                p.setProperty("a", "b");
            }
            show(p, "remove(a, null)", () -> p.remove("a", null));
            show(p, "remove(q, null)", () -> p.remove("q", null));
            show(p, "remove(null, x)", () -> p.remove(null, "x"));
            show(p, "remove(null, null)", () -> p.remove(null, null));
            show(p, "merge(a, null)", () -> p.merge("a", null, (x, y) -> "m"));
            show(p, "merge(q, null)", () -> p.merge("q", null, (x, y) -> "m"));
            show(p, "merge(a, v, null)", () -> p.merge("a", "v", null));
            show(p, "merge(null, v)", () -> p.merge(null, "v", (x, y) -> "m"));
            show(p, "merge(a, v)", () -> p.merge("a", "v", (x, y) -> "m"));
            show(p, "remove(a, m)", () -> p.remove("a", "m"));
        }
    }
}
