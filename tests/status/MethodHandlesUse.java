import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Missing: handles of constructors, and {@code VarHandle}. */
public class MethodHandlesUse {
    public static void main(String[] args) throws Exception {
        System.out.println(
                MethodHandles.lookup().findConstructor(StringBuilder.class, MethodType.methodType(void.class)));
    }
}
