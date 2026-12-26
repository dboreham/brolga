import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// The test inserts a dup and a call of `mutate` before `methodType`, which the verifier takes:
// the call changes the Class[] while another reference to it stays on the operand stack.
public class HelperArrayMutation {
    static class A { static String value() { return "A"; } }
    static class B { static String value() { return "B"; } }

    static String helper(Class<?> owner) throws Throwable {
        return (String) MethodHandles.lookup()
                .findStatic(owner, "value", MethodType.methodType(String.class)).invokeExact();
    }

    static void mutate(Class<?>[] parameters) {
        parameters[0] = Class.class;
    }

    public static void main(String[] args) throws Throwable {
        // Gives the class file the reference that the inserted call uses.
        mutate(new Class<?>[1]);
        MethodHandle handle = MethodHandles.lookup().findStatic(HelperArrayMutation.class, "helper",
                MethodType.methodType(String.class, new Class<?>[] { int.class }));
        System.out.println(helper(A.class));
        System.out.println((String) handle.invokeExact((Class<?>) B.class));
    }
}
