// Lookups of Java methods and calls through the handles: access, kinds, bindTo, wrong types,
// initialization order and traces.
import java.lang.invoke.*;
import java.lang.invoke.MethodHandles.Lookup;
import static java.lang.invoke.MethodType.methodType;

public class MethodHandleLookups {
    private static String secret() { return "secret"; }
    private String mine() { return "mine"; }
    interface I { static String st() { return "I.st"; } default String df() { return "df"; } private String pv() { return "pv"; } String ab(); }
    static class Impl implements I { public String ab() { return "ab"; } }
    static class Base { static String s() { return "s"; } String v() { return "v"; } private static String p() { return "p"; } private String pi() { return "pi"; } protected String pr() { return "pr"; } }
    static class Sub extends Base { String v() { return "Sub.v"; } }
    static class Init { static { System.out.println("Init initialized"); } static void f() { System.out.println("f"); } void g() {} }
    static class Var { static int n(int... a) { return a.length; } int m(String... a) { return a.length; } }
    static class Boom { static { if (true) throw new RuntimeException("boom"); } static void f() {} }
    static class Checked { static void f() throws java.io.IOException { throw new java.io.IOException("io"); } }

    interface Try { Object get() throws Throwable; }
    static void p(String label, Try t) {
        try { System.out.println(label + ": " + t.get()); }
        catch (Throwable e) { System.out.println(label + " threw " + e.getClass().getName() + ": " + e.getMessage()
           ); }
    }
    public static void main(String[] args) throws Throwable {
        System.out.println(Chooser.chosen(Any$0.class) + " " + Chooser.chosen(OtherChoice.class));
        Lookup l = MethodHandles.lookup();
        MethodType S = methodType(String.class);
        p("private static same", () -> l.findStatic(MethodHandleLookups.class, "secret", S));
        p("private instance same", () -> l.findVirtual(MethodHandleLookups.class, "mine", S));
        p("private static nest", () -> l.findStatic(Base.class, "p", S));
        p("private instance nest", () -> l.findVirtual(Base.class, "pi", S));
        p("private iface", () -> l.findVirtual(I.class, "pv", S));
        p("iface static", () -> l.findStatic(I.class, "st", S));
        p("iface static as virtual", () -> l.findVirtual(I.class, "st", S));
        p("iface static via impl", () -> l.findStatic(Impl.class, "st", S));
        p("iface default", () -> l.findVirtual(I.class, "df", S));
        p("iface default via impl", () -> l.findVirtual(Impl.class, "df", S));
        p("iface abstract", () -> l.findVirtual(I.class, "ab", S));
        p("iface Object method", () -> l.findVirtual(I.class, "hashCode", methodType(int.class)));
        p("inherited static", () -> l.findStatic(Sub.class, "s", S));
        p("inherited private static", () -> l.findStatic(Sub.class, "p", S));
        p("inherited private instance", () -> l.findVirtual(Sub.class, "pi", S));
        p("varargs static", () -> l.findStatic(Var.class, "n", methodType(int.class, int[].class)));
        p("varargs virtual", () -> l.findVirtual(Var.class, "m", methodType(int.class, String[].class)));
        p("array class clone", () -> l.findVirtual(int[].class, "clone", methodType(Object.class)));
        p("array length", () -> l.findVirtual(int[].class, "length", methodType(int.class)));
        p("array hashCode", () -> l.findVirtual(int[].class, "hashCode", methodType(int.class)));
        p("array static", () -> l.findStatic(int[].class, "x", S));
        p("clinit", () -> l.findStatic(MethodHandleLookups.class, "<clinit>", methodType(void.class)));
        p("init virtual", () -> l.findVirtual(MethodHandleLookups.class, "<init>", methodType(void.class)));
        p("null type", () -> l.findStatic(MethodHandleLookups.class, "x", null));
        p("null name virt", () -> l.findVirtual(MethodHandleLookups.class, null, S));
        p("missing", () -> l.findStatic(Base.class, "nope", methodType(int.class, String.class, int[].class, Sub.class)));
        p("missing virtual", () -> l.findVirtual(Base.class, "nope", S));
        p("virtual as static", () -> l.findStatic(Base.class, "v", S));
        p("static as virtual", () -> l.findVirtual(Base.class, "s", S));
        p("wrong return", () -> l.findStatic(Base.class, "s", methodType(Object.class)));
        System.out.println("--- init");
        MethodHandle f = l.findStatic(Init.class, "f", methodType(void.class));
        System.out.println("found static");
        MethodHandle g = l.findVirtual(Init.class, "g", methodType(void.class));
        System.out.println("found virtual");
        f.invokeExact();
        p("boom find", () -> l.findStatic(Boom.class, "f", methodType(void.class)));
        p("boom call", () -> { l.findStatic(Boom.class, "f", methodType(void.class)).invokeExact(); return "ok"; });
        p("boom call 2", () -> { l.findStatic(Boom.class, "f", methodType(void.class)).invokeExact(); return "ok"; });
        System.out.println("--- bindTo");
        MethodHandle v = l.findVirtual(Base.class, "v", S);
        System.out.println(v.type() + " " + v);
        p("bind", () -> v.bindTo(new Sub()));
        p("bind call", () -> (String) v.bindTo(new Sub()).invokeExact());
        p("unbound call sub", () -> (String) v.invokeExact((Base) new Sub()));
        p("unbound null", () -> (String) v.invokeExact((Base) null));
        p("bind null", () -> v.bindTo(null));
        p("bind null call", () -> (String) v.bindTo(null).invokeExact());
        p("bind twice", () -> v.bindTo(new Sub()).bindTo(new Sub()));
        p("bind wrong", () -> v.bindTo("x"));
        MethodHandle st2 = l.findStatic(MethodHandleLookups.class, "two", methodType(String.class, String.class, Object.class));
        p("bind static", () -> st2.bindTo("a"));
        p("bind static call", () -> (String) st2.bindTo("a").invokeExact((Object) 1));
        p("bind static twice call", () -> (String) st2.bindTo("a").bindTo(2).invokeExact());
        p("bind static null", () -> (String) st2.bindTo(null).invokeExact((Object) 1));
        p("bind prim", () -> l.findStatic(MethodHandleLookups.class, "prim", methodType(void.class, int.class)).bindTo(1));
        p("bind array", () -> l.findStatic(MethodHandleLookups.class, "arr", methodType(int.class, int[].class)).bindTo(new int[3]));
        p("bind array wrong", () -> l.findStatic(MethodHandleLookups.class, "arr", methodType(int.class, int[].class)).bindTo(new long[3]));
        p("bind iface param any", () -> (String) l.findStatic(MethodHandleLookups.class, "iface", methodType(String.class, I.class)).bindTo("str").invokeExact());
        p("bind iface receiver wrong", () -> l.findVirtual(I.class, "df", S).bindTo("str"));
        p("wmt", () -> { v.invokeExact(); return "x"; });
        p("wmt int", () -> { int x = (int) v.invokeExact((Base) null); return "x"; });
        System.out.println("--- throw");
        MethodHandle c = l.findStatic(Checked.class, "f", methodType(void.class));
        try { c.invokeExact(); }
        catch (java.io.IOException e) { System.out.println("caught " + e); e.printStackTrace(System.out); }
        MethodHandle npe = l.findVirtual(Base.class, "v", S);
        try { String s = (String) npe.invokeExact((Base) null); }
        catch (NullPointerException e) { System.out.println(e.getMessage()); e.printStackTrace(System.out); }
        System.out.println(l.findStatic(MethodHandleLookups.class, "secret", S) == l.findStatic(MethodHandleLookups.class, "secret", S));
        System.out.println(l.findStatic(MethodHandleLookups.class, "secret", S).equals(l.findStatic(MethodHandleLookups.class, "secret", S)));
        System.out.println(l);
        System.out.println(l.lookupClass());
    }
    static String two(String a, Object b) { return a + b; }
    static void prim(int a) {}
    static int arr(int[] a) { return a.length; }
    static String iface(I i) { return "got " + ((Object) i); }
}

// A helper that looks up in one of two classes, one of which has the name that a class
// generated for such a helper would be likely to take. It stands in a class that nothing looks
// up, so that no handle can call it.
class Chooser {
    static String chosen(Class<?> owner) throws Throwable {
        return (String) java.lang.invoke.MethodHandles.lookup()
                .findStatic(owner, "value", java.lang.invoke.MethodType.methodType(String.class))
                .invokeExact();
    }
}

class Any$0 {
    static String value() { return "first"; }
}

class OtherChoice {
    static String value() { return "second"; }
}
