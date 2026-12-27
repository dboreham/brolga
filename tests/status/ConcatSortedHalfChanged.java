import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** Differs: a sorted half over a set that grows after concat bound it. */
public class ConcatSortedHalfChanged {
    public static void main(String[] args) {
        Set<String> set = new HashSet<>(List.of("b", "a"));
        Stream<String> both = Stream.concat(set.stream().sorted(), Stream.of("z"));
        set.add("c");
        try {
            System.out.println(both.toList());
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName());
        }
    }
}
