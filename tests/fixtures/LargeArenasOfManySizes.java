import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** Closes 399 arenas of up to 40 MiB, each larger than the one before, and writes to every page. */
public class LargeArenasOfManySizes {
    public static void main(String[] args) {
        long sum = 0;
        for (int i = 1; i < 400; i++) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment segment = arena.allocate((40L << 20) / 400 * i + 100);
                for (long at = 0; at < segment.byteSize(); at += 4096) {
                    segment.set(ValueLayout.JAVA_BYTE, at, (byte) 1);
                }
                sum += segment.byteSize();
            }
        }
        System.out.println(sum);
    }
}
