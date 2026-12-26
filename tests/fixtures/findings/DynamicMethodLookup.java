import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Lookups whose class the program does not name, and a method reference to a lookup.
public class DynamicMethodLookup {
    interface Find {
        Object find(Class<?> owner, String name, MethodType type) throws Exception;
    }

    static void run() {
    }

    // Not every call passes a class literal.
    private static void find(Class<?> owner) throws Exception {
        MethodHandles.lookup().findStatic(owner, "run", MethodType.methodType(void.class));
    }

    public static void main(String[] args) throws Exception {
        find(DynamicMethodLookup.class);
        find(args.getClass());
        MethodHandles.lookup().findVirtual(
                args.length > 0 ? String.class : Object.class, "toString", MethodType.methodType(String.class));
        reference();
    }

    private static void reference() throws Exception {
        Find reference = MethodHandles.lookup()::findStatic;
        reference.find(DynamicMethodLookup.class, "run", MethodType.methodType(void.class));
    }
}
