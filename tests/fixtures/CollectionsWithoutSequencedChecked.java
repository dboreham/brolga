import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Uses Collections wrappers and sorted collections, but none of the four that wrap sequenced or navigable ones. */
public class CollectionsWithoutSequencedChecked {
    public static void main(String[] args) {
        Map<String, Integer> sequenced = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(Map.of("a", 1)));
        Map<String, Integer> checked = Collections.checkedMap(new TreeMap<>(sequenced), String.class, Integer.class);
        TreeSet<String> sorted = new TreeSet<>(Collections.checkedSet(Collections.unmodifiableSet(checked.keySet()), String.class));
        List<String> list = Collections.checkedList(Collections.unmodifiableList(List.of("b")), String.class);
        System.out.println(sequenced + " " + checked + " " + sorted + " " + list + " " + Collections.unmodifiableNavigableSet(sorted));
    }
}
