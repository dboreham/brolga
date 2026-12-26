// A lookup by a constant name; a test asks which of the three methods the build holds.
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class LookupOneName {
    static class Many {
        static int first(int n) { return n + 1; }
        static int second(int n) { System.out.println("second"); return n * 2; }
        static int third(int n) { System.out.println("third"); return n * 3; }
    }

    public static void main(String[] args) throws Throwable {
        MethodHandle h = MethodHandles.lookup().findStatic(Many.class, "first", MethodType.methodType(int.class, int.class));
        System.out.println((int) h.invokeExact(args.length));
    }
}
