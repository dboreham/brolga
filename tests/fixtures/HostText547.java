import java.util.Map;
import java.util.TreeMap;

/**
 * Text that the host gives a program: the environment and a property set in
 * {@code JAVA_TOOL_OPTIONS}. Everything outside ASCII is printed as a number, whatever the locale.
 */
public class HostText547 {
    private static String escaped(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c < 128) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }

    public static void main(String[] args) {
        System.out.println("getenv " + escaped(System.getenv("HOST_TEXT")));
        System.out.println("property " + escaped(System.getProperty("host.text")));
        Map<String, String> named = new TreeMap<>();
        for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
            if (entry.getKey().startsWith("HOST_")) {
                named.put(escaped(entry.getKey()), escaped(entry.getValue()));
            }
        }
        System.out.println(named);
        System.out.println(System.out.charset() + " " + System.getProperty("stdout.encoding"));
    }
}
