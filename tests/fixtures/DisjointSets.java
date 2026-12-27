import java.util.*;

/**
 * Collections.disjoint of two sets, and the calls each one sees: the smaller is walked and the
 * larger is asked, and at equal sizes the second is walked. The JVM walks the second at any size.
 */
public class DisjointSets {
    static final class Logged extends HashSet<Integer> {
        int iterators;
        int asked;

        Logged(int from, int count) {
            for (int i = 0; i < count; i++) {
                add(from + i);
            }
        }

        @Override public Iterator<Integer> iterator() {
            iterators++;
            return super.iterator();
        }

        @Override public boolean contains(Object o) {
            asked++;
            return super.contains(o);
        }

        String calls() {
            return "iterator " + iterators + " contains " + asked;
        }
    }

    static String outcome(Set<Integer> first, Set<Integer> second) {
        try {
            return String.valueOf(Collections.disjoint(first, second));
        } catch (NullPointerException e) {
            return "NullPointerException";
        }
    }

    static void two(String label, Logged first, Logged second) {
        var result = outcome(first, second);
        System.out.println(label + ": " + result + " | " + first.calls() + " | " + second.calls());
    }

    public static void main(String[] args) {
        two("0,0", new Logged(0, 0), new Logged(0, 0));
        two("0,3", new Logged(0, 0), new Logged(0, 3));
        two("3,0", new Logged(0, 3), new Logged(0, 0));
        two("3,3 apart", new Logged(0, 3), new Logged(100, 3));
        two("3,3 common", new Logged(0, 3), new Logged(0, 3));
        two("3,1000 apart", new Logged(0, 3), new Logged(100, 1000));
        two("1000,3 apart", new Logged(100, 1000), new Logged(0, 3));
        two("3,1000 common", new Logged(0, 3), new Logged(0, 1000));
        two("1000,3 common", new Logged(0, 1000), new Logged(0, 3));

        for (int count : new int[] {0, 3}) {
            var same = new Logged(0, count);
            var result = outcome(same, same);
            System.out.println("same " + count + ": " + result + " | " + same.calls());
        }
        var first = new Logged(0, 3);
        var result = outcome(first, null);
        System.out.println("set,null: " + result + " | " + first.calls());
        var second = new Logged(0, 3);
        result = outcome(null, second);
        System.out.println("null,set: " + result + " | " + second.calls());
    }
}
