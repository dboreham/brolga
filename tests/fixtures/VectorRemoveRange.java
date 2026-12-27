import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Stack;
import java.util.Vector;

/**
 * removeRange of Vector, Stack, ArrayList and LinkedList, with every pair of bounds around the list
 * and the extremes: the exception, the change count and the elements.
 */
public class VectorRemoveRange {
    interface Open extends List<String> {
        int changes();

        void cut(int from, int to);
    }

    static final class OpenVector extends Vector<String> implements Open {
        public int changes() {
            return modCount;
        }

        public void cut(int from, int to) {
            removeRange(from, to);
        }
    }

    static final class OpenStack extends Stack<String> implements Open {
        public int changes() {
            return modCount;
        }

        public void cut(int from, int to) {
            removeRange(from, to);
        }
    }

    static final class OpenArrayList extends ArrayList<String> implements Open {
        public int changes() {
            return modCount;
        }

        public void cut(int from, int to) {
            removeRange(from, to);
        }
    }

    static final class OpenLinkedList extends LinkedList<String> implements Open {
        public int changes() {
            return modCount;
        }

        public void cut(int from, int to) {
            removeRange(from, to);
        }
    }

    static void run(String name, Open list, int from, int to) {
        list.addAll(List.of("a", "b", "c"));
        int before = list.changes();
        String result = "ok";
        try {
            list.cut(from, to);
        } catch (RuntimeException e) {
            result = e.getClass().getName();
        }
        // LinkedList counts each element it removes, so only whether it counted is compared there.
        int counted = list.changes() - before;
        System.out.println(name + " " + from + " " + to + ": " + result + " +" + counted + " " + list.size() + " " + list);
        list.add("d");
        System.out.println("  " + list);
    }

    public static void main(String[] args) {
        List<int[]> ranges = new ArrayList<>();
        for (int from = -2; from <= 5; from++) {
            for (int to = -2; to <= 5; to++) {
                ranges.add(new int[] {from, to});
            }
        }
        for (int[] range : new int[][] {{1, 9}, {9, 0}, {10, 3}, {11, 3}, {Integer.MIN_VALUE, 0},
                {0, Integer.MIN_VALUE}, {Integer.MAX_VALUE, 3}, {Integer.MIN_VALUE, Integer.MIN_VALUE},
                {Integer.MAX_VALUE, Integer.MAX_VALUE}}) {
            ranges.add(range);
        }
        for (int[] range : ranges) {
            run("Vector", new OpenVector(), range[0], range[1]);
            run("Stack", new OpenStack(), range[0], range[1]);
            run("ArrayList", new OpenArrayList(), range[0], range[1]);
            run("LinkedList", new OpenLinkedList(), range[0], range[1]);
        }
    }
}
