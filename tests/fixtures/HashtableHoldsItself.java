import java.util.*;

/**
 * How a Hashtable shows itself inside itself, and that the set of stringPropertyNames can't be changed.
 */
public class HashtableHoldsItself {
    static void show(String label, Object shown) {
        String text;
        try {
            text = shown.toString();
        } catch (StackOverflowError e) {
            text = "overflows";
        }
        System.out.println(label + ": " + text);
    }

    static void texts() {
        Hashtable<Object, Object> table = new Hashtable<>();
        show("empty", table);
        table.put("k", table);
        show("itself as value", table);
        table = new Hashtable<>();
        table.put(table, "v");
        show("itself as key", table);
        table = new Hashtable<>();
        table.put(table, table);
        show("itself as both", table);
        table = new Hashtable<>();
        table.put("k", table.values());
        show("its values as value", table);
    }

    static void names(String label, Properties properties) {
        Set<String> names = properties.stringPropertyNames();
        System.out.println(label + ": " + new TreeSet<>(names) + " " + names.size());
        Map<String, Runnable> changes = new LinkedHashMap<>();
        changes.put("add", () -> names.add("z"));
        changes.put("add held", () -> names.add("a"));
        changes.put("addAll", () -> names.addAll(List.of("z")));
        changes.put("addAll none", () -> names.addAll(List.of()));
        changes.put("remove", () -> names.remove("a"));
        changes.put("remove absent", () -> names.remove("z"));
        changes.put("removeAll", () -> names.removeAll(List.of("a")));
        changes.put("removeAll none", () -> names.removeAll(List.of()));
        changes.put("removeIf", () -> names.removeIf(name -> true));
        changes.put("removeIf none", () -> names.removeIf(name -> false));
        changes.put("retainAll", () -> names.retainAll(List.of()));
        changes.put("clear", names::clear);
        changes.put("iterator remove", () -> {
            Iterator<String> walk = names.iterator();
            if (walk.hasNext()) {
                walk.next();
                walk.remove();
            }
        });
        changes.forEach((change, run) -> {
            String result = "done";
            try {
                run.run();
            } catch (UnsupportedOperationException e) {
                result = "refused";
            }
            System.out.println("  " + change + ": " + result + " " + names.size());
        });
        properties.setProperty("later", "x");
        System.out.println("  has a later one: " + names.contains("later"));
    }

    public static void main(String[] args) {
        texts();
        Properties defaults = new Properties();
        defaults.setProperty("b", "2");
        Properties properties = new Properties(defaults);
        properties.setProperty("a", "1");
        properties.put("c", 3);
        names("names", properties);
        names("no names", new Properties());
    }
}
