import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

// The list overload constructs a known, unrelated method type at run time.
public class HelperListOverload {
    static class A { static String value() { return "A"; } }

    static String helper(Class<?> owner) throws Throwable {
        return (String) MethodHandles.lookup()
                .findStatic(owner, "value", MethodType.methodType(String.class)).invokeExact();
    }

    static int helper(int value) { return value; }
    static String echo(Class<?> value) { return "echo"; }

    public static void main(String[] args) throws Throwable {
        MethodHandle other = MethodHandles.lookup().findStatic(HelperListOverload.class, "helper",
                MethodType.methodType(int.class, List.of(int.class)));
        System.out.println((int) other.invokeExact(3));
        MethodHandle echo = MethodHandles.lookup().findStatic(HelperListOverload.class, "echo",
                MethodType.methodType(String.class, Class.class));
        System.out.println((String) echo.invokeExact((Class<?>) A.class));
        System.out.println(helper(A.class));
    }
}
