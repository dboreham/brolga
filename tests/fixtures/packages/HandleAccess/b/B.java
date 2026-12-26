package b;
import java.lang.invoke.*;
import java.lang.invoke.MethodHandles.Lookup;
import static java.lang.invoke.MethodType.methodType;
public class B extends a.A {
    public interface Try { Object get() throws Throwable; }
    public static void p(String label, Try t) {
        try { System.out.println(label + ": " + t.get()); }
        catch (Throwable e) { System.out.println(label + " threw " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    static class Kid extends B {}
    public static void main(String[] args) {
        a.Same.run();
        Lookup l = MethodHandles.lookup();
        MethodType S = methodType(String.class);
        p("pkg", () -> l.findStatic(a.A.class, "pkg", S));
        p("protected static", () -> l.findStatic(a.A.class, "pro", S));
        p("protected static sub", () -> l.findStatic(B.class, "pro", S));
        p("protected inst on A", () -> l.findVirtual(a.A.class, "proi", S));
        p("protected inst on B", () -> l.findVirtual(B.class, "proi", S));
        p("protected inst on Kid", () -> l.findVirtual(Kid.class, "proi", S));
        p("protected inst call", () -> (String) l.findVirtual(B.class, "proi", S).invokeExact(new B()));
        p("private", () -> l.findStatic(a.A.class, "pri", S));
        p("pub", () -> l.findStatic(a.A.class, "pub", S));
        p("pub via sub", () -> l.findStatic(B.class, "pub", S));
        p("pkg via sub", () -> l.findStatic(B.class, "pkg", S));
        p("private via sub", () -> l.findStatic(B.class, "pri", S));
        p("through public sub of hidden", () -> l.findStatic(a.A.Shows.class, "h", S));
        p("A's lookup private", () -> a.A.lookup().findStatic(a.A.class, "pri", S));
        p("A's lookup B", () -> a.A.lookup().findStatic(B.class, "p", methodType(void.class, String.class, Try.class)));
        p("missing on protected type", () -> l.findStatic(a.A.class, "pro", methodType(void.class)));
        p("Integer private", () -> l.findVirtual(Integer.class, "value", methodType(int.class)));
        p("Integer parse", () -> l.findStatic(Integer.class, "parseInt", methodType(int.class, String.class)));
        p("iface missing virtual", () -> l.findVirtual(Runnable.class, "nope", methodType(void.class)));
        p("iface missing static", () -> l.findStatic(Runnable.class, "nope", methodType(void.class)));
        p("iface virtual as static", () -> l.findStatic(Runnable.class, "run", methodType(void.class)));
        p("array missing", () -> l.findVirtual(String[].class, "nope", methodType(void.class)));
        p("nested arr", () -> l.findVirtual(a.A[][].class, "clone", methodType(Object.class)));
    }
}
