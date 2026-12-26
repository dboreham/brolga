import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;

// Downcall handles bound to their function, beside handles of Java methods of the same type.
public class MethodHandleForeign {
    static int negate(int a) {
        return -a;
    }

    static void call(String label, MethodHandle handle) {
        try {
            System.out.println(label + " " + (int) handle.invokeExact(-3));
        } catch (Throwable e) {
            System.out.println(label + " " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Throwable {
        Linker linker = Linker.nativeLinker();
        MemorySegment abs = linker.defaultLookup().find("abs").orElseThrow();
        FunctionDescriptor descriptor = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
        MethodHandle free = linker.downcallHandle(descriptor);
        MethodHandle held = linker.downcallHandle(abs, descriptor);
        System.out.println(free);
        System.out.println(free.bindTo(abs));
        call("bound", free.bindTo(abs));
        call("held", held);
        call("java", MethodHandles.lookup().findStatic(
                MethodHandleForeign.class, "negate", MethodType.methodType(int.class, int.class)));
        call("null", free.bindTo(null));
        call("NULL", free.bindTo(MemorySegment.NULL));
        call("unbound", free);
        try {
            free.bindTo("x");
        } catch (ClassCastException e) {
            System.out.println(e.getMessage());
        }
        try {
            held.bindTo(1);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
        try {
            System.out.println((long) held.invokeExact(1L));
        } catch (WrongMethodTypeException e) {
            System.out.println(e.getMessage());
        }
    }
}
