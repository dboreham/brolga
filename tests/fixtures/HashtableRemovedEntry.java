import java.util.AbstractMap;
import java.util.Hashtable;
import java.util.Map;
import java.util.function.Consumer;

/** What an entry of a Hashtable answers once it has left the table. */
public class HashtableRemovedEntry {
    static final class Key {
        final String name;

        Key(String name) {
            this.name = name;
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object o) {
            System.out.println("  " + name + ".equals(" + o + ")");
            return o instanceof Key other && other.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Nameless {
        @Override
        public String toString() {
            return null;
        }
    }

    static void equalsTo(Map.Entry<Object, Object> entry, Object other) {
        System.out.println(entry.equals(other));
    }

    static void after(String how, Consumer<Hashtable<Object, Object>> remove) {
        Hashtable<Object, Object> table = new Hashtable<>();
        table.put(new Key("k"), new Key("v"));
        Map.Entry<Object, Object> entry = table.entrySet().iterator().next();
        remove.accept(table);
        System.out.println("-- " + how + " " + table.size() + " " + entry.getKey() + " " + entry.getValue());
        equalsTo(entry, entry);
        equalsTo(entry, new AbstractMap.SimpleEntry<>(new Key("k"), new Key("v")));
        equalsTo(entry, new AbstractMap.SimpleEntry<>(new Key("k"), null));
        equalsTo(entry, new AbstractMap.SimpleEntry<>(new Key("z"), new Key("v")));
        equalsTo(entry, null);
        System.out.println(entry.hashCode());
        try {
            System.out.println(entry.toString());
        } catch (NullPointerException e) {
            System.out.println("NPE");
        }
        System.out.println(entry.setValue("z") + " " + entry.getValue());
    }

    public static void main(String[] args) {
        after("kept", table -> {});
        after("remove", table -> table.remove(new Key("k")));
        after("removeBoth", table -> table.remove(new Key("k"), new Key("v")));
        after("keySet", table -> table.keySet().remove(new Key("k")));
        after("entrySet", table -> table.entrySet().remove(new AbstractMap.SimpleEntry<>(new Key("k"), new Key("v"))));
        after("values", table -> table.values().remove(new Key("v")));
        after("iterator", table -> {
            var it = table.entrySet().iterator();
            it.next();
            it.remove();
        });
        after("clear", table -> table.clear());
        after("compute", table -> table.compute(new Key("k"), (k, v) -> null));
        after("computeIfPresent", table -> table.computeIfPresent(new Key("k"), (k, v) -> null));
        after("merge", table -> table.merge(new Key("k"), "w", (a, b) -> null));

        Hashtable<Object, Object> table = new Hashtable<>();
        table.put(new Nameless(), new Nameless());
        System.out.println(table.entrySet().iterator().next().toString());
    }
}
