import java.lang.invoke.MethodHandles;
import java.util.logging.Logger;

// A lookup, by a computed name or class, of public JDK fields that the library lacks: it ends the
// lookup with an Error that names the field, where a JVM finds the field.
public class LibraryLacksFieldLookup {
    private static void find(Class<?> owner, String name, Class<?> type) throws Exception {
        try {
            System.out.println(MethodHandles.lookup().findStaticVarHandle(owner, name, type));
        } catch (Error e) {
            System.out.println(e.getMessage());
        } catch (NoSuchFieldException e) {
            System.out.println("no such field");
        }
    }

    public static void main(String[] args) throws Exception {
        String global = "global".substring(args.length);
        try {
            System.out.println(MethodHandles.lookup()
                    .findStaticVarHandle(Logger.class, global, Logger.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
        try {
            System.out.println(MethodHandles.lookup().findStaticVarHandle(
                    MethodHandles.Lookup.class, "MODULE".substring(args.length), int.class));
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
        find(args.length == 0 ? Logger.class : Object.class, global, Logger.class);
    }
}
