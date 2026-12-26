import java.lang.foreign.*;
import static java.lang.foreign.ValueLayout.*;

// A shared arena that one thread closes while another copies in it, over and over. Each copy is
// whole or does not happen.
public class ForeignBulkClose {
    static final int INTS = 1 << 18;

    static volatile int copies;

    public static void main(String[] args) throws InterruptedException {
        for (int kind = 0; kind < 5; kind++) {
            run(kind);
        }
    }

    static void run(int kind) throws InterruptedException {
        Arena arena = Arena.ofShared();
        MemorySegment a = arena.allocate(JAVA_INT, INTS);
        MemorySegment b = arena.allocate(JAVA_INT, INTS);
        int[] ones = new int[INTS];
        int[] read = new int[INTS];
        for (int i = 0; i < INTS; i++) {
            ones[i] = 1;
        }
        copies = 0;
        String[] ended = new String[1];
        boolean[] whole = {true};
        Thread copier = new Thread(() -> {
            try {
                while (true) {
                    switch (kind) {
                        case 0 -> {
                            MemorySegment.copy(ones, 0, a, JAVA_INT, 0, INTS);
                            MemorySegment.copy(a, JAVA_INT, 0, read, 0, INTS);
                            whole[0] &= read[0] == 1 && read[INTS - 1] == 1;
                        }
                        case 1 -> {
                            a.fill((byte) 1);
                            b.copyFrom(a);
                            whole[0] &= b.get(JAVA_INT, 4L * (INTS - 1)) == 0x01010101;
                        }
                        case 2 -> whole[0] &= a.mismatch(b) == -1;
                        case 3 -> whole[0] &= a.toArray(JAVA_INT).length == INTS;
                        default -> MemorySegment.copy(a, JAVA_INT, 0, b, JAVA_INT, 0, INTS);
                    }
                    copies++;
                    Thread.yield();
                }
            } catch (IllegalStateException e) {
                ended[0] = e.getMessage();
            }
        });
        copier.start();
        while (copies < 20) {
            Thread.yield();
        }
        while (true) {
            try {
                arena.close();
                break;
            } catch (IllegalStateException e) {
                // A JVM may refuse to close while another thread is in the middle of an access.
                Thread.yield();
            }
        }
        copier.join();
        System.out.println(kind + " whole " + whole[0] + ", then " + ended[0]);
    }
}
