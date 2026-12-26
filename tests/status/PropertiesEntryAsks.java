import java.util.AbstractMap;
import java.util.Map;
import java.util.Properties;

/** Which side of a comparison an entry of a Properties asks. */
public class PropertiesEntryAsks {
    record Text(String name, boolean answer) {
        @Override
        public boolean equals(Object other) {
            return answer;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    public static void main(String[] args) {
        Properties table = new Properties();
        table.put(new Text("mine", true), "1");
        Map.Entry<Object, Object> mine = table.entrySet().iterator().next();
        System.out.println(mine.equals(new AbstractMap.SimpleEntry<>(new Text("yours", false), "1")));
    }
}
