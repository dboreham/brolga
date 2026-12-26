import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// A helper that takes its class from its callers, beside lookups of its overloads: a lookup of
// another type is no handle of it.
public class HelperOtherOverload {
    static class A { static String value() { return "A"; } }
    static String helper(Class<?> type) throws Throwable {
        MethodHandle value = MethodHandles.lookup().findStatic(type, "value", MethodType.methodType(String.class));
        return (String) value.invokeExact();
    }
    static int helper(int value) { return value; }
    static String echo(Class<?> value) { return "echo"; }
    static String helper(Class<?> type, int a, long[] b, String c) { return c + a + b.length; }
    static void helper(long value, String text) { System.out.println(text + value); }
    public static void main(String[] args) throws Throwable {
        MethodHandle other = MethodHandles.lookup().findStatic(HelperOtherOverload.class, "helper", MethodType.methodType(int.class, int.class));
        System.out.println((int) other.invokeExact(3));
        MethodHandle echo = MethodHandles.lookup().findStatic(HelperOtherOverload.class, "echo", MethodType.methodType(String.class, Class.class));
        System.out.println((String) echo.invokeExact((Class<?>) A.class));
        MethodHandle four = MethodHandles.lookup().findStatic(HelperOtherOverload.class, "helper",
                MethodType.methodType(String.class, Class.class, int.class, long[].class, String.class));
        System.out.println((String) four.invokeExact((Class<?>) A.class, 1, new long[2], "four "));
        MethodType later = MethodType.methodType(void.class, long.class, String.class);
        MethodHandle two = MethodHandles.lookup().findStatic(HelperOtherOverload.class, "helper", later);
        two.invokeExact(5L, "two ");
        System.out.println(helper(A.class));
    }
}
