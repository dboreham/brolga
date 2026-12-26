import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.security.PrivilegedAction;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** Constant names of JDK methods: one the library lacks, and an overload it has beside one it lacks. */
public class LookupBesideMissingOverload {
    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try {
            lookup.findStatic(System.class, "runFinalization", MethodType.methodType(void.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
        MethodHandle callable = lookup.findStatic(Executors.class, "callable",
                MethodType.methodType(Callable.class, Runnable.class));
        Callable<?> adapted = (Callable) callable.invokeExact((Runnable) () -> {});
        System.out.println(adapted != null);
        try {
            lookup.findStatic(Executors.class, "callable",
                    MethodType.methodType(Callable.class, PrivilegedAction.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
    }
}
