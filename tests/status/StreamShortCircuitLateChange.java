import java.util.*;

/** A list that changes while a short-circuiting stream operation is on its last element. */
public class StreamShortCircuitLateChange {
    static void changed(String label, List<String> list) {
        list.addAll(Arrays.asList("a", "b", "c"));
        String end = "ran through";
        try {
            list.stream().anyMatch(element -> {
                if (element.equals("c")) {
                    list.add("z");
                }
                return false;
            });
        } catch (ConcurrentModificationException e) {
            end = "threw";
        }
        System.out.println(label + " " + end);
    }

    public static void main(String[] args) {
        changed("LinkedList", new LinkedList<>());
        changed("Vector", new Vector<>());
    }
}
