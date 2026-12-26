import java.util.*;
import java.util.stream.*;

/**
 * Which calls mapConcurrent starts for values mapMulti gives after the end has enough. On OpenJDK 25
 * six runs gave six different outputs, as cancelling the calls is best effort.
 */
public class MapMultiConcurrent {
    static final List<String> log = Collections.synchronizedList(new ArrayList<>());
    static void out(String name, Object o) { System.out.println(name + ": " + o + " | " + String.join(" ", log)); log.clear(); }
    static Stream<Integer> multi() {
        return Stream.of(0, 10).<Integer>mapMulti((x, d) -> { log.add("m" + x); for (int i = 1; i <= 6; i++) d.accept(x + i); });
    }
    static Gatherer<Integer, ?, Integer> conc(int n) {
        return Gatherers.mapConcurrent(n, x -> { log.add("f" + x); return x; });
    }
    public static void main(String[] args) throws Exception {
        for (int n = 1; n <= 4; n++) {
            out("findFirst " + n, multi().gather(conc(n)).findFirst());
            out("limit2 " + n, multi().gather(conc(n)).limit(2).toList());
            out("takeWhile " + n, multi().gather(conc(n)).takeWhile(x -> x < 3).toList());
        }
    }
}
