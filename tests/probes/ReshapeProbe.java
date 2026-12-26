import java.lang.foreign.MemoryLayout;
import java.lang.foreign.SequenceLayout;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * What {@code SequenceLayout.reshape} does where its documentation is silent: what it leaves in the
 * caller's array, which error it reports when a call has several, and what it does with counts whose
 * product does not fit a long. Run with {@code java tests/probes/ReshapeProbe.java}.
 */
public class ReshapeProbe {
    static final long MAX = Long.MAX_VALUE;

    static void show(String what, SequenceLayout layout, long... counts) {
        String given = Arrays.toString(counts);
        String result;
        try {
            result = "returns " + layout.reshape(counts);
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(what + " " + given + " -> " + result + " ; array " + Arrays.toString(counts));
    }

    public static void main(String[] args) {
        MemoryLayout nothing = MemoryLayout.structLayout();
        SequenceLayout twelve = MemoryLayout.sequenceLayout(12, ValueLayout.JAVA_INT);
        SequenceLayout none = MemoryLayout.sequenceLayout(0, ValueLayout.JAVA_INT);
        SequenceLayout noBytes = MemoryLayout.sequenceLayout(0, ValueLayout.JAVA_BYTE);
        SequenceLayout most = MemoryLayout.sequenceLayout(MAX, nothing);
        SequenceLayout noneOfNothing = MemoryLayout.sequenceLayout(0, nothing);
        SequenceLayout beyond =
                MemoryLayout.sequenceLayout(4, MemoryLayout.sequenceLayout((1L << 62) + 1, nothing));
        SequenceLayout negative =
                MemoryLayout.sequenceLayout(3, MemoryLayout.sequenceLayout(1L << 62, nothing));

        System.out.println("== the caller's array");
        show("12", twelve, -1, 4);
        show("12", twelve, 2, -1, 3);
        show("12", twelve, -1);
        show("12", twelve, 2, -1, 5);
        show("12", twelve, -1, 5);
        show("12", twelve, -1, 13);
        show("12", twelve, 5, 7, -1);
        show("12", twelve, 8, 3, -1);
        show("12", twelve, -1, 0);
        show("12", twelve, -1, 4, -2);
        show("12", twelve, -1, -1);
        show("0", none, -1);
        show("0", none, -1, 2);
        show("0", none, 3, -1, 5);
        show("0", none, -1, MAX);

        System.out.println("== the order of errors");
        show("12", twelve);
        show("0", none);
        show("beyond", beyond);
        show("negative", negative);
        show("12", twelve, -1, 0, -1);
        show("12", twelve, -1, -1, 0);
        show("12", twelve, 0, -1, -1);
        show("12", twelve, -2, -1, -1);
        show("12", twelve, -1, -1, -2);
        show("12", twelve, 5, 0);
        show("12", twelve, 0, 5);
        show("12", twelve, 5, -3, 0);
        show("12", twelve, Long.MIN_VALUE);
        show("12", twelve, 5, 5);
        show("0", none, 1);
        show("0", none, 0);
        show("negative", negative, 0);
        show("negative", negative, -1, -1);
        show("negative", negative, -1);
        for (SequenceLayout layout : new SequenceLayout[] {twelve, beyond, negative}) {
            try {
                layout.reshape((long[]) null);
                System.out.println("null returns");
            } catch (RuntimeException e) {
                System.out.println("null -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }

        System.out.println("== the largest counts");
        show("0 ints", none, -1, 1L << 32, 1L << 32);
        show("0 bytes", noBytes, MAX, 2, -1);
        show("0 bytes", noBytes, MAX, MAX, -1);
        show("0 bytes", noBytes, -1, MAX, MAX);
        show("0 ints", none, -1, MAX);
        show("0 ints", none, MAX, -1);
        show("0 nothing", noneOfNothing, MAX, MAX, -1);
        show("0 nothing", noneOfNothing, 1L << 32, 1L << 32);
        show("0 nothing", noneOfNothing, MAX, 2);
        show("max", most, -1);
        show("max", most, MAX);
        show("max", most, 7, -1);
        show("max", most, MAX / 7, 7);
        show("max", most, -1, MAX);
        show("max", most, MAX, 2);
        show("max", most, -1, MAX, 2);
        show("4", MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_INT), (1L << 62) + 1, 4);
        show("12", twelve, -1, 1L << 32, 1L << 32);
        show("12", twelve, 1L << 32, 1L << 32);
        show("12", twelve, 1, (1L << 62) + 3, 4);
        show("12", twelve, -1, (1L << 62) + 1, 4);
        show("12", twelve, -1, MAX, 2);
        show("12", twelve, -1, MAX, MAX);
        show("12", twelve, MAX, MAX, -1);
        show("12", twelve, MAX, MAX);
    }
}
