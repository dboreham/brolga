import java.util.ArrayList;
import java.util.List;

/** Differs: a comparator that clears the ArrayList it sorts. The JVM sorts the array in place. */
public class ListSortClearedByCompare {
    public static void main(String[] args) {
        List<String> list = new ArrayList<>(List.of("c", "a", "b"));
        try {
            list.sort((a, b) -> {
                list.clear();
                return a.compareTo(b);
            });
            System.out.println("sorted " + list);
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName());
        }
    }
}
