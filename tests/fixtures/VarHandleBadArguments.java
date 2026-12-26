import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// Which refusal wins when an access is wrong in more than one way. A JVM's choice depends on
// what it has run before and on its options, so these are the cases where it agrees with this
// order: the values unboxed from the last to the first, then the object's null, then the class
// of a static field, then the values' casts from the first to the last.
public class VarHandleBadArguments {
    int number;
    String text;

    static class Lazy {
        static String text;

        static {
            System.out.println("initialized");
        }
    }

    private interface Access {
        void run() throws Throwable;
    }

    private static void show(String label, Access access) {
        try {
            access.run();
            System.out.println(label + " ran");
        } catch (NullPointerException e) {
            System.out.println(label + " NullPointerException");
        } catch (Throwable e) {
            System.out.println(label + " " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        MethodHandles.Lookup l = MethodHandles.lookup();
        VarHandle number = l.findVarHandle(VarHandleBadArguments.class, "number", int.class);
        VarHandle text = l.findVarHandle(VarHandleBadArguments.class, "text", String.class);
        VarHandle lazy = l.findStaticVarHandle(Lazy.class, "text", String.class);
        VarHandle fixed = number.withInvokeExactBehavior();
        VarHandleBadArguments o = new VarHandleBadArguments();

        show("last value first", () -> {
            boolean done = number.compareAndSet(o, (Object) "x", (Object) 5L);
        });
        show("values before a null object", () -> number.set((VarHandleBadArguments) null, (Object) 5L));
        show("a null object before a value's cast", () -> text.set((VarHandleBadArguments) null, (Object) 1));
        show("first cast first", () -> {
            boolean done = text.compareAndSet(o, (Object) 1, (Object) 2L);
        });
        show("a wrong type leaves the class alone", () -> lazy.set(1));
        show("the class before a value's cast", () -> lazy.set((Object) 1));
        show("exact type before a null object", () -> fixed.set((VarHandleBadArguments) null, 1L));
        show("support before a type", () -> text.getAndAdd((VarHandleBadArguments) null, 1L));
        show("exact type before support", () -> text.withInvokeExactBehavior().getAndAdd(o, 1L));
    }
}
