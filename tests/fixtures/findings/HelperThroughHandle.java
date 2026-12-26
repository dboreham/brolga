import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Helpers that take the class to look up and have callers that no invoke instruction of the
// helper's own class name shows: a handle, a method reference through a subclass, a lambda.
public class HelperThroughHandle {
    static class A { static String value() { return "A"; } }
    static class B { static String value() { return "B"; } }

    interface Find {
        String find(Class<?> type) throws Throwable;
    }

    static class Base {
        static String referred(Class<?> type) throws Throwable {
            MethodHandle found = MethodHandles.lookup().findStatic(
                    type, "value", MethodType.methodType(String.class));
            return (String) found.invokeExact();
        }
    }

    static class Sub extends Base {
    }

    static String handled(Class<?> type) throws Throwable {
        MethodHandle found = MethodHandles.lookup().findStatic(
                type, "value", MethodType.methodType(String.class));
        return (String) found.invokeExact();
    }

    static String captured(Class<?> type) throws Throwable {
        MethodHandle found = MethodHandles.lookup().findStatic(
                type, "value", MethodType.methodType(String.class));
        return (String) found.invokeExact();
    }

    public static void main(String[] args) throws Throwable {
        System.out.println(handled(A.class));
        MethodHandle call = MethodHandles.lookup().findStatic(
                HelperThroughHandle.class, "handled", MethodType.methodType(String.class, Class.class));
        System.out.println((String) call.invokeExact((Class<?>) B.class));

        System.out.println(Base.referred(A.class));
        Find reference = Sub::referred;
        System.out.println(reference.find(B.class));

        System.out.println(captured(A.class));
        Class<?> other = args.length > 0 ? A.class : B.class;
        Find lambda = ignored -> captured(other);
        System.out.println(lambda.find(A.class));
    }
}
