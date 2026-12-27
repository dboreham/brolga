import java.util.Properties;
import java.util.function.Function;

/** However a calculation of a `Properties` ends, its key can be written and removed afterwards. */
public class PropertiesGuardExits {
    static final String[] ENDS = {"value", "null", "exception", "error", "refused write"};

    static Object end(String how, Properties table, Object key) {
        table.computeIfAbsent("other", k -> "nested");
        switch (how) {
            case "exception" -> throw new IllegalArgumentException(how);
            case "error" -> throw new AssertionError(how);
            case "refused write" -> {
                try {
                    table.put(key, "recursive");
                } catch (IllegalStateException e) {
                    System.out.print("refused, ");
                }
            }
            default -> { }
        }
        return how.equals("null") ? null : "computed";
    }

    public static void main(String[] args) {
        for (String write : new String[] {"computeIfAbsent", "compute", "computeIfPresent", "merge"}) {
            for (String how : ENDS) {
                Properties table = new Properties();
                System.out.print(write + " " + how + ": ");
                try {
                    Function<Object, Object> calculation = key -> end(how, table, key);
                    System.out.print(switch (write) {
                        case "computeIfAbsent" -> table.computeIfAbsent("key", calculation);
                        case "compute" -> table.compute("key", (k, v) -> calculation.apply(k));
                        case "computeIfPresent" -> {
                            table.put("key", "old");
                            yield table.computeIfPresent("key", (k, v) -> calculation.apply(k));
                        }
                        default -> {
                            table.put("key", "old");
                            yield table.merge("key", "new", (a, b) -> calculation.apply("key"));
                        }
                    });
                } catch (IllegalArgumentException | AssertionError e) {
                    System.out.print(e);
                }
                table.put("key", "after");
                System.out.println(", then " + table.remove("key") + " " + table.containsKey("key") + " " + table);
            }
        }
    }
}
