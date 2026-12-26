import java.lang.foreign.MemoryLayout;
import java.lang.foreign.SequenceLayout;
import java.util.Arrays;

/**
 * Two calls of reshape where a JVM multiplies counts whose product passes a long, and so does not do
 * what the method's documentation says.
 */
public class ForeignReshape {
    public static void main(String[] args) {
        SequenceLayout none = MemoryLayout.sequenceLayout(0, MemoryLayout.structLayout());
        try {
            System.out.println("given: " + none.reshape(1L << 32, 1L << 32));
        } catch (IllegalArgumentException e) {
            System.out.println("given: " + e.getMessage());
        }
        long[] counts = {-1, 1L << 32, 1L << 32};
        System.out.println("inferred: " + none.reshape(counts));
        System.out.println("array: " + Arrays.toString(counts));
    }
}
