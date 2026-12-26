import java.lang.foreign.*;
import static java.lang.foreign.ValueLayout.*;

/** A struct passed by value, which a JVM links and this compiler does not yet. */
public class ForeignCallRefused {
    public static void main(String[] args) {
        MemoryLayout pair = MemoryLayout.structLayout(JAVA_INT, JAVA_INT);
        Linker linker = Linker.nativeLinker();
        for (FunctionDescriptor descriptor : new FunctionDescriptor[] {
            FunctionDescriptor.ofVoid(pair),
            FunctionDescriptor.of(pair),
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, MemoryLayout.unionLayout(JAVA_INT, JAVA_FLOAT)),
        }) {
            try {
                linker.downcallHandle(descriptor);
                System.out.println("linked");
            } catch (UnsupportedOperationException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
