import java.util.Properties;

/** A function given to computeIfAbsent that adds a mapping for another key. */
public class PropertiesOtherKeys {
    public static void main(String[] args) {
        Properties table = new Properties();
        // The two keys have one hash code.
        try {
            table.computeIfAbsent("Aa", key -> {
                table.put("BB", "added inside");
                return "computed";
            });
            System.out.println("completes with " + table.getProperty("Aa") + ", " + table.getProperty("BB"));
        } catch (IllegalStateException refused) {
            System.out.println("refused");
        }
    }
}
