// An arena that the collector closes.
import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;

public class ForeignMemory {
    public static void main(String[] args) {
        var segment = Arena.ofAuto().allocate(ValueLayout.JAVA_INT);
        segment.set(ValueLayout.JAVA_INT, 0, 7);
        System.out.println(segment.get(ValueLayout.JAVA_INT, 0));
    }
}
