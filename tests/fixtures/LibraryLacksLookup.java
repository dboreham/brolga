import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// A lookup, by a computed name, of public JDK methods that the library lacks: it ends the lookup
// with an Error that names the method, where a JVM finds the method.
public class LibraryLacksLookup {
    // May have the protected methods of ClassLoader, which the program's main class may not.
    static class Loader extends ClassLoader {
        static void find() throws Exception {
            try {
                System.out.println(MethodHandles.lookup().findVirtual(
                        ClassLoader.class, "findClass", MethodType.methodType(Class.class, String.class)));
            } catch (Error e) {
                System.out.println(e.getMessage());
            }
        }
    }

    private static void find(MethodType type, String name) throws Exception {
        try {
            System.out.println(MethodHandles.lookup().findStatic(System.class, name, type));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        find(MethodType.methodType(void.class), "runFinalization".substring(args.length));
        try {
            MethodHandles.lookup().findStatic(
                    MethodHandles.class, "lookup", MethodType.methodType(MethodHandles.Lookup.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
        try {
            MethodHandles.lookup().findVirtual(
                    Object.class, "clone", MethodType.methodType(Object.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
        Loader.find();
        try {
            MethodHandles.lookup().findVirtual(
                    ClassLoader.class, "findClass", MethodType.methodType(Class.class, String.class));
        } catch (IllegalAccessException e) {
            System.out.println("refused");
        }
    }
}
