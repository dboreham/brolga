import java.util.*;

// A TreeMap subclass whose size() answers something else: the tree's own work asks it only where
// the JVM does.
public class TreeMapOverriddenSize {
    public static void main(String[] args) {
        for (int claim : new int[] {0, 1, 3, 100}) {
            var m = new TreeMap<Integer, String>() {
                int asked;
                @Override public int size() { asked++; return claim; }
                String asked() { var s = " asked " + asked; asked = 0; return s; }
            };
            for (int i : new int[] {4, 2, 6, 1, 3, 5, 7}) m.put(i, "v" + i);
            System.out.println("put " + m.asked());
            System.out.println(m + m.asked());
            var keys = new ArrayList<Integer>();
            for (var k : m.headMap(5).keySet()) keys.add(k);
            for (var k : m.descendingMap().keySet()) keys.add(k);
            System.out.println(keys + "" + m.asked());
            System.out.println(m.pollLastEntry() + " " + m.pollFirstEntry() + m.asked());
            System.out.println(m.descendingMap().pollFirstEntry() + " " + m.headMap(9).pollLastEntry() + m.asked());
            System.out.println(m.higherKey(100) + " " + m.lowerKey(-1) + " " + m.ceilingKey(3) + m.asked());
            m.tailMap(4).clear();
            System.out.println(m + m.asked());
            System.out.println(m.entrySet().size() + " " + m.keySet().size() + " " + m.values().size() + m.asked());
        }
    }
}
