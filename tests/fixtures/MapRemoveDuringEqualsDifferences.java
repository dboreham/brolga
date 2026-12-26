import java.util.*;

/**
 * Where removal during a changing equals() parts from OpenJDK 25: the entry that matched leaves the
 * map if it is still there, no other does, and the size stays the number of entries.
 */
public class MapRemoveDuringEqualsDifferences {
    static Runnable during;

    record Key(String name) {
        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object other) {
            boolean same = other instanceof Key key && key.name.equals(name);
            if (same && during != null) {
                Runnable action = during;
                during = null;
                action.run();
            }
            return same;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static void show(String name, HashMap<Key, String> map, Object result) {
        System.out.println(name + ": " + result + " size " + map.size() + " " + map);
    }

    static HashMap<Key, String> fresh(boolean linked) {
        HashMap<Key, String> map = linked ? new LinkedHashMap<>() : new HashMap<>();
        for (String name : new String[] {"a", "b", "c"}) {
            map.put(new Key(name), name.toUpperCase());
        }
        return map;
    }

    public static void main(String[] args) {
        for (boolean linked : new boolean[] {false, true}) {
            String kind = linked ? "linked" : "hash";

            HashMap<Key, String> cleared = fresh(linked);
            during = cleared::clear;
            show(kind + " clear, remove", cleared, cleared.remove(new Key("b")));
            cleared.put(new Key("x"), "X");
            show(kind + " then put", cleared, "");

            HashMap<Key, String> pair = fresh(linked);
            during = pair::clear;
            show(kind + " clear, remove pair", pair, pair.remove(new Key("b"), "B"));

            HashMap<Key, String> twice = fresh(linked);
            during = () -> twice.remove(new Key("b"));
            show(kind + " remove it, keySet", twice, twice.keySet().remove(new Key("b")));

            HashMap<Key, String> ahead = fresh(linked);
            during = () -> ahead.remove(new Key("a"));
            show(kind + " remove the one ahead, remove", ahead, ahead.remove(new Key("b")));

            HashMap<Key, String> replaced = fresh(linked);
            during = () -> {
                replaced.remove(new Key("c"));
                replaced.put(new Key("c"), "new");
            };
            show(kind + " replace it, remove", replaced, replaced.remove(new Key("c")));

            // The table doubles during the comparison, and the entry still leaves the map.
            HashMap<Key, String> grown = fresh(linked);
            during = () -> {
                for (int i = 0; i < 20; i++) {
                    grown.put(new Key("m" + i), "m");
                }
                grown.keySet().removeIf(k -> k.name.startsWith("m"));
            };
            show(kind + " grow, remove", grown, grown.remove(new Key("b")));
        }
    }
}
