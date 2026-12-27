import java.util.*;

/** Clones of a Properties and of a Hashtable, for each kind of key and of shared place. */
public class PropertiesClone {
    static final class Key {
        final int name;
        final int hash;

        Key(int name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.name == name;
        }

        @Override
        public String toString() {
            return "K" + name;
        }
    }

    // Strings of one hash code, made of the pairs "Aa" and "BB".
    static String colliding(int n) {
        StringBuilder s = new StringBuilder();
        for (int bit = 0; bit < 11; bit++) {
            s.append((n & 1 << bit) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    static Object key(String kind, int i) {
        return switch (kind) {
            case "string" -> "s" + i;
            case "string, one hash" -> colliding(i);
            case "object" -> new Key(i, i);
            case "object, one hash" -> new Key(i, 1);
            default -> i % 2 == 0 ? colliding(i) : new Key(i, colliding(0).hashCode());
        };
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        for (boolean properties : new boolean[] {true, false}) {
            for (String kind : new String[] {"string", "string, one hash", "object", "object, one hash", "mixed"}) {
                for (int size : new int[] {0, 1, 7, 2000}) {
                    Properties defaults = new Properties();
                    defaults.setProperty("d", "default");
                    Hashtable<Object, Object> table = properties ? new Properties(defaults) : new Hashtable<>();
                    Object[] keys = new Object[size];
                    for (int i = 0; i < size; i++) {
                        keys[i] = key(kind, i);
                        table.put(keys[i], i);
                    }
                    var copy = (Hashtable<Object, Object>) table.clone();
                    int same = 0;
                    for (int i = 0; i < size; i++) {
                        same += Integer.valueOf(i).equals(copy.get(keys[i])) ? 1 : 0;
                    }
                    boolean equal = copy.equals(table) && table.equals(copy);
                    var held = copy.entrySet().iterator();
                    if (held.hasNext()) {
                        held.next().setValue("set");
                    }
                    boolean apart = size == 0 || !table.containsValue("set");
                    table.clear();
                    int kept = copy.size();
                    for (int i = 0; i < size; i += 2) {
                        copy.remove(keys[i]);
                    }
                    copy.put("new", "n");
                    System.out.println((properties ? "Properties " : "Hashtable ") + kind + " " + size + ": "
                            + copy.getClass().getSimpleName() + " " + same + " " + equal + " " + apart + " " + kept
                            + " " + copy.size() + " " + table.size()
                            + (copy instanceof Properties c ? " " + c.getProperty("d") : ""));
                }
            }
        }
        Properties p = new Properties();
        p.computeIfAbsent("q", k -> {
            Properties copy = (Properties) p.clone();
            System.out.println("copy made while computing " + copy.put("q", "mine") + " " + copy);
            return "R";
        });
        System.out.println(p);
    }
}
