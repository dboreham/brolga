package a;
import java.lang.invoke.*;
import static java.lang.invoke.MethodType.methodType;
public class Same {
    public static void run() {
        var l = MethodHandles.lookup();
        b.B.p("same pkg", () -> l.findStatic(A.class, "pkg", methodType(String.class)));
        b.B.p("same pkg protected", () -> l.findStatic(A.class, "pro", methodType(String.class)));
        b.B.p("same pkg protected inst", () -> l.findVirtual(A.class, "proi", methodType(String.class)));
        b.B.p("same pkg private", () -> l.findStatic(A.class, "pri", methodType(String.class)));
        b.B.p("same pkg private inst missing", () -> l.findVirtual(A.class, "pri", methodType(String.class)));
    }
}
