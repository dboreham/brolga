import java.util.Map;
import java.util.Properties;

/** An entry of a Properties that is kept across the removal of its mapping. */
public class PropertiesEntryRemoved {
    public static void main(String[] args) {
        Properties table = new Properties();
        table.setProperty("a", "1");
        Map.Entry<Object, Object> entry = table.entrySet().iterator().next();
        table.remove("a");
        System.out.println(entry.getValue() + " " + entry.equals(Map.entry("a", "1")));
    }
}
