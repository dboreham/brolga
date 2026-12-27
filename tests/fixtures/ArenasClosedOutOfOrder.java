import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Closes arenas of large and small blocks in another order than it opened them, and opens new ones
 * in their place. Every block starts as zeros and keeps what was written until its arena closes.
 */
public class ArenasClosedOutOfOrder {
    static final int ARENAS = 12;

    static final Arena[] arenas = new Arena[ARENAS];
    static final MemorySegment[] large = new MemorySegment[ARENAS];
    static final MemorySegment[] small = new MemorySegment[ARENAS];

    static void open(int at, int round) {
        arenas[at] = Arena.ofConfined();
        // Sizes on both sides of 2 MiB, and none of them whole pages.
        large[at] = arenas[at].allocate((1L << 20) * (1 + (at + round) % 5) + 8 * at + 1);
        small[at] = arenas[at].allocate(16 + at);
        check(at, (byte) 0);
        large[at].fill((byte) (at + 1));
        small[at].fill((byte) (at + 1));
    }

    static void check(int at, byte expected) {
        for (MemorySegment segment : new MemorySegment[] {large[at], small[at]}) {
            long last = segment.byteSize() - 1;
            for (long i = 0; i <= last; i += 1021) {
                if (segment.get(ValueLayout.JAVA_BYTE, i) != expected) {
                    throw new AssertionError("arena " + at + " at " + i);
                }
            }
            if (segment.get(ValueLayout.JAVA_BYTE, last) != expected) {
                throw new AssertionError("arena " + at + " at its end");
            }
        }
    }

    public static void main(String[] args) {
        MemorySegment kept = Arena.global().allocate((3L << 20) + 5);
        kept.fill((byte) 7);
        for (int at = 0; at < ARENAS; at++) {
            open(at, 0);
        }
        for (int round = 1; round <= 5; round++) {
            for (int i = 0; i < ARENAS; i++) {
                // 5 and 12 have no common divisor, so this visits every arena once.
                int at = (i * 5 + round) % ARENAS;
                check(at, (byte) (at + 1));
                arenas[at].close();
                if (i % 2 == 0) {
                    open(at, round);
                } else {
                    arenas[at] = null;
                }
            }
            for (int at = 0; at < ARENAS; at++) {
                if (arenas[at] == null) {
                    open(at, round);
                }
                check(at, (byte) (at + 1));
            }
            System.out.println("round " + round);
        }
        for (Arena arena : arenas) {
            arena.close();
        }
        System.out.println(kept.get(ValueLayout.JAVA_BYTE, 0) + " "
                + kept.get(ValueLayout.JAVA_BYTE, kept.byteSize() - 1));
    }
}
