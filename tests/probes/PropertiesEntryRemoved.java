import java.util.*;

/** equals of an entry that was copied out of a Properties and whose mapping was then removed. */
public class PropertiesEntryRemoved {
    public static void main(String[] args) {
        for (String how : new String[] {"remove", "remove pair", "compute", "entrySet remove", "clear"}) {
            Properties table = new Properties();
            table.setProperty("a", "1");
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) table.entrySet().toArray()[0];
            switch (how) {
                case "remove" -> table.remove("a");
                case "remove pair" -> table.remove("a", "1");
                case "compute" -> table.compute("a", (k, v) -> null);
                case "entrySet remove" -> table.entrySet().remove(Map.entry("a", "1"));
                default -> table.clear();
            }
            System.out.println(how + ": value " + entry.getValue());
            for (Object other : new Object[] {entry, Map.entry("a", "1"), new AbstractMap.SimpleEntry<>("a", null)}) {
                try {
                    System.out.println("  equals " + other + " = " + entry.equals(other));
                } catch (RuntimeException e) {
                    System.out.println("  equals " + other + " throws " + e.getClass().getSimpleName());
                }
            }
        }
    }
}
