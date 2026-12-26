import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** A lookup by a computed name gives a handle of a helper, which then takes any class. */
public class HelperThroughLookup {
    static class Direct {
        static int value() { return 1; }
    }

    static class Handled {
        static int value() { return 2; }
    }

    static int call(Class<?> type) throws Throwable {
        MethodHandle h = MethodHandles.lookup().findStatic(type, "value", MethodType.methodType(int.class));
        return (int) h.invokeExact();
    }

    public static void main(String[] args) throws Throwable {
        System.out.println(call(Direct.class));
        String name = args.length == 0 ? "ca".concat("ll") : args[0];
        MethodHandle helper = MethodHandles.lookup()
                .findStatic(HelperThroughLookup.class, name, MethodType.methodType(int.class, Class.class));
        System.out.println((int) helper.invokeExact((Class<?>) Handled.class));
    }
}
