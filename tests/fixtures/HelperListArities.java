import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

public class HelperListArities {
    static class A { static String value() { return "A"; } }
    static String helper(Class<?> owner) throws Throwable {
        return (String) MethodHandles.lookup().findStatic(owner, "value",
                MethodType.methodType(String.class)).invokeExact();
    }
    static String echo(Class<?> owner) { return "echo"; }
    static int helper() { return 0; }
    static int helper(int x0) { return 1; }
    static int helper(int x0, int x1) { return 2; }
    static int helper(int x0, int x1, int x2) { return 3; }
    static int helper(int x0, int x1, int x2, int x3) { return 4; }
    static int helper(int x0, int x1, int x2, int x3, int x4) { return 5; }
    static int helper(int x0, int x1, int x2, int x3, int x4, int x5) { return 6; }
    static int helper(int x0, int x1, int x2, int x3, int x4, int x5, int x6) { return 7; }
    static int helper(int x0, int x1, int x2, int x3, int x4, int x5, int x6, int x7) { return 8; }
    static int helper(int x0, int x1, int x2, int x3, int x4, int x5, int x6, int x7, int x8) { return 9; }
    static int helper(int x0, int x1, int x2, int x3, int x4, int x5, int x6, int x7, int x8, int x9) { return 10; }
    public static void main(String[] args) throws Throwable {
        MethodHandle h0 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of()));
        System.out.println((int) h0.invokeExact());
        MethodHandle h1 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class)));
        System.out.println((int) h1.invokeExact(1));
        MethodHandle h2 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class)));
        System.out.println((int) h2.invokeExact(1, 1));
        MethodHandle h3 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class)));
        System.out.println((int) h3.invokeExact(1, 1, 1));
        MethodHandle h4 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class)));
        System.out.println((int) h4.invokeExact(1, 1, 1, 1));
        MethodHandle h5 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h5.invokeExact(1, 1, 1, 1, 1));
        MethodHandle h6 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h6.invokeExact(1, 1, 1, 1, 1, 1));
        MethodHandle h7 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h7.invokeExact(1, 1, 1, 1, 1, 1, 1));
        MethodHandle h8 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h8.invokeExact(1, 1, 1, 1, 1, 1, 1, 1));
        MethodHandle h9 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h9.invokeExact(1, 1, 1, 1, 1, 1, 1, 1, 1));
        MethodHandle h10 = MethodHandles.lookup().findStatic(HelperListArities.class, "helper", MethodType.methodType(int.class, List.of(int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class)));
        System.out.println((int) h10.invokeExact(1, 1, 1, 1, 1, 1, 1, 1, 1, 1));
        MethodHandle e = MethodHandles.lookup().findStatic(HelperListArities.class, "echo",
                MethodType.methodType(String.class, Class.class));
        System.out.println((String) e.invokeExact((Class<?>) A.class));
        System.out.println(helper(A.class));
        Class<?>[] parameters = { int.class };
        List<Class<?>> copied = List.of(parameters);
        parameters[0] = String.class;
        System.out.println(MethodType.methodType(void.class, copied));
        try {
            List.of((Class<?>) null);
        } catch (NullPointerException expected) {
            System.out.println("null rejected");
        }
    }
}
