import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Names, types and lookups that look constant at the site of a lookup, and some that are not. */
public class LookupConstantFlow {
    static final MethodHandles.Lookup L = MethodHandles.lookup();
    static final MethodType VOID = MethodType.methodType(void.class);
    static final String EARLY = init();

    static String init() {
        String seen = EARLY;
        try { L.findStatic(LookupConstantFlow.class, seen, VOID); System.out.println("early found"); }
        catch (Throwable e) { System.out.println("early " + e.getClass().getName()); }
        return "a";
    }

    public static void a() { System.out.println("a"); }
    public static void b() { System.out.println("b"); }
    public static long wide(long x) { return x + 1; }
    public static int wide(int x) { return x * 2; }
    public long virtual(long x) { return x + 2; }
    public void nothing(double d, long l) { System.out.println("nothing " + d + " " + l); }

    static class Sub extends LookupConstantFlow {
        @Override public long virtual(long x) { return x + 100; }
    }

    static void branches(int i) throws Throwable {
        String n = "a";
        if (i == 1) n = "b";
        L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact();
        n = "a";
        for (int k = 0; k < i; k++) {
            L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact();
            n = "b";
        }
        L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact();
        n = "a";
        try { if (i == 1) throw new Exception(); n = "b"; if (i == 2) throw new Exception(); }
        catch (Exception e) { L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact(); }
        L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact();
        L.findStatic(LookupConstantFlow.class, i == 0 ? "a" : "b", MethodType.methodType(void.class)).invokeExact();
        String s = switch (i) { case 0 -> "a"; case 1 -> "b"; default -> "missing"; };
        try { L.findStatic(LookupConstantFlow.class, s, MethodType.methodType(void.class)).invokeExact(); }
        catch (NoSuchMethodException e) { System.out.println(e.getMessage()); }
    }

    static void types(int i) throws Throwable {
        MethodType t = MethodType.methodType(long.class, long.class);
        if (i == 1) t = MethodType.methodType(int.class, int.class);
        MethodHandle h = L.findStatic(LookupConstantFlow.class, "wide", t);
        System.out.println(h.type() + " " + (i == 1 ? (long) (int) h.invokeExact(21) : (long) h.invokeExact(21L)));
        Class<?>[] parameters = {long.class};
        parameters[0] = i == 1 ? int.class : long.class;
        System.out.println(L.findStatic(LookupConstantFlow.class, "wide", MethodType.methodType(i == 1 ? int.class : long.class, parameters)).type());
    }

    static void named(String n) throws Throwable {
        L.findStatic(LookupConstantFlow.class, n, MethodType.methodType(void.class)).invokeExact();
    }

    static void fails(String what, MethodHandles.Lookup lookup, int i) {
        try {
            switch (i) {
                case 0 -> lookup.findStatic(LookupConstantFlow.class, "a", MethodType.methodType(void.class));
                case 1 -> lookup.findStatic(LookupConstantFlow.class, "missing", MethodType.methodType(void.class));
                case 2 -> lookup.findStatic(LookupConstantFlow.class, "<init>", MethodType.methodType(void.class));
                case 3 -> lookup.findVirtual(LookupConstantFlow.class, "a", MethodType.methodType(void.class));
                case 4 -> lookup.findStatic(LookupConstantFlow.class, "virtual", MethodType.methodType(long.class, long.class));
                case 5 -> lookup.findStatic(LookupConstantFlow.class, null, MethodType.methodType(void.class));
                case 6 -> lookup.findStatic(LookupConstantFlow.class, "a", null);
                default -> lookup.findStatic(LookupConstantFlow.class, "a", MethodType.methodType(int.class));
            }
            System.out.println(what + " " + i + " found");
        } catch (Throwable e) {
            System.out.println(what + " " + i + " " + e.getClass().getName());
        }
    }

    public static void main(String[] args) throws Throwable {
        for (int i = 0; i < 3; i++) { branches(i); types(i); }
        named("a");
        named("b");
        String part = "a";
        try { L.findStatic(LookupConstantFlow.class, part + "x", MethodType.methodType(void.class)); }
        catch (NoSuchMethodException e) { System.out.println(e.getMessage()); }
        for (int i = 0; i < 8; i++) { fails("own", L, i); fails("null", null, i); }
        MethodHandle h = L.findVirtual(LookupConstantFlow.class, "virtual", MethodType.methodType(long.class, long.class));
        System.out.println(h.type() + " " + (long) h.invokeExact((LookupConstantFlow) new Sub(), 5L));
        h = h.bindTo(new Sub());
        System.out.println(h.type() + " " + (long) h.invokeExact(5L));
        h = L.findVirtual(LookupConstantFlow.class, "nothing", MethodType.methodType(void.class, double.class, long.class)).bindTo(new LookupConstantFlow());
        System.out.println(h.type());
        h.invokeExact(1.5, 7L);
        try { L.findVirtual(LookupConstantFlow.class, "virtual", MethodType.methodType(long.class, long.class)).bindTo("text"); }
        catch (ClassCastException e) { System.out.println("cast"); }
    }
}
