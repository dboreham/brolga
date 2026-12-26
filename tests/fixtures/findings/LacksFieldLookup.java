import java.lang.invoke.MethodHandles;
import java.util.logging.Logger;

// A lookup, with constant arguments, of a public JDK field that the library lacks.
public class LacksFieldLookup {
    public static void main(String[] args) throws Exception {
        System.out.println(
                MethodHandles.lookup().findStaticVarHandle(Logger.class, "global", Logger.class));
    }
}
