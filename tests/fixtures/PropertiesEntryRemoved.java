import java.util.*;
import java.util.function.BiConsumer;

/** Every method of an entry that a program still holds, after each way of removing its mapping. */
public class PropertiesEntryRemoved {
    static final Map<String, BiConsumer<Properties, Iterator<?>>> REMOVALS = new LinkedHashMap<>();

    static {
        REMOVALS.put("remove", (p, it) -> p.remove("k"));
        REMOVALS.put("remove value", (p, it) -> p.remove("k", "v"));
        REMOVALS.put("clear", (p, it) -> p.clear());
        REMOVALS.put("iterator remove", (p, it) -> it.remove());
        REMOVALS.put("keySet remove", (p, it) -> p.keySet().remove("k"));
        REMOVALS.put("values remove", (p, it) -> p.values().remove("v"));
        REMOVALS.put("entrySet remove", (p, it) -> p.entrySet().remove(Map.entry("k", "v")));
        REMOVALS.put("keySet removeIf", (p, it) -> p.keySet().removeIf(k -> k.equals("k")));
        REMOVALS.put("values removeIf", (p, it) -> p.values().removeIf(v -> v.equals("v")));
        REMOVALS.put("entrySet removeIf", (p, it) -> p.entrySet().removeIf(e -> e.getKey().equals("k")));
        REMOVALS.put("keySet removeAll", (p, it) -> p.keySet().removeAll(List.of("k")));
        REMOVALS.put("values removeAll", (p, it) -> p.values().removeAll(List.of("v")));
        REMOVALS.put("entrySet removeAll", (p, it) -> p.entrySet().removeAll(List.of(Map.entry("k", "v"))));
        REMOVALS.put("keySet retainAll", (p, it) -> p.keySet().retainAll(List.of("j")));
        REMOVALS.put("values retainAll", (p, it) -> p.values().retainAll(List.of("w")));
        REMOVALS.put("entrySet retainAll", (p, it) -> p.entrySet().retainAll(List.of(Map.entry("j", "w"))));
        REMOVALS.put("keySet clear", (p, it) -> p.keySet().clear());
        REMOVALS.put("values clear", (p, it) -> p.values().clear());
        REMOVALS.put("entrySet clear", (p, it) -> p.entrySet().clear());
        REMOVALS.put("compute", (p, it) -> p.compute("k", (a, b) -> null));
        REMOVALS.put("computeIfPresent", (p, it) -> p.computeIfPresent("k", (a, b) -> null));
        REMOVALS.put("merge", (p, it) -> p.merge("k", "x", (a, b) -> null));
    }

    public static void main(String[] args) {
        REMOVALS.forEach((name, removal) -> {
            Properties p = new Properties();
            p.put("k", "v");
            p.put("j", "w");
            var it = p.entrySet().iterator();
            var entry = it.next();
            while (!entry.getKey().equals("k")) {
                entry = it.next();
            }
            var fresh = p.entrySet().stream().filter(e -> e.getKey().equals("k")).findFirst().get();
            removal.accept(p, it);
            System.out.println(name + ": held " + p.containsKey("k") + ", " + entry + " " + entry.getKey() + " "
                    + entry.getValue() + " " + entry.hashCode() + " " + entry.equals(Map.entry("k", "v")) + " "
                    + Map.entry("k", "v").equals(entry) + " " + entry.equals(Map.entry("k", "x")) + " "
                    + entry.equals(entry) + " " + entry.equals(fresh) + " " + entry.equals(null));
            // The mapping that setValue puts back on the JVM is one of the differences in the report.
            System.out.println(name + " setValue: " + entry.setValue("n") + " " + entry + " " + entry.getValue());
        });
    }
}
