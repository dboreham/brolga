import java.util.Map;
import java.util.WeakHashMap;

/** Prints a weak map's keys in the order it iterates them. The keys are constants, so none dies. */
public class WeakHashMapOrder {
    public static void main(String[] args) {
        Map<String, Integer> map = new WeakHashMap<>();
        for (String key : new String[] {
            "alder", "birch", "cedar", "elm", "fir", "hazel", "larch", "maple", "oak", "pine", "rowan", "willow"
        }) {
            map.put(key, key.length());
        }
        System.out.println(map.keySet());
    }
}
