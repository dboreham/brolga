import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.Charset;

/** Two answers that a JVM's documentation leaves open and that it gives from memory it no longer owns. */
public class ForeignOwnAnswers {
    public static void main(String[] args) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment block = arena.allocate(16);
            block.set(ValueLayout.JAVA_INT, 0, 42);
            block.reinterpret(arena, segment ->
                    System.out.println("a cleanup reads " + segment.get(ValueLayout.JAVA_INT, 0)));
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment odd = arena.allocate(8, 4);
            odd.set(ValueLayout.JAVA_BYTE, 1, (byte) 65);
            System.out.println("an unterminated string: " + odd.getString(1, Charset.forName("UTF-32LE")));
        } catch (IndexOutOfBoundsException e) {
            System.out.println("an unterminated string: IndexOutOfBoundsException");
        }
    }
}
