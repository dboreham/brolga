import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import static java.lang.foreign.ValueLayout.*;

// What upcallStub checks before it makes a stub, and in what order: above all the exceptions a
// target declares, which a handle keeps until bindTo makes another of it.
public class ForeignUpcallChecks {
    static class A extends Exception {}
    static class B extends Exception {}
    static class C extends B {}

    static void none() {}
    static void one() throws Exception {}
    static void many() throws B, A, C, java.io.IOException {}
    static void twice() throws A, A {}
    static void unchecked() throws RuntimeException {}
    static void errors() throws Error {}
    static void mixed() throws IllegalStateException, A, StackOverflowError, Throwable {}
    static int result(long x) throws A { return 0; }
    static void reference(Object o) throws A {}
    static void two(Object o, Object p) throws A {}
    static <E extends Exception> void generic() throws E {}
    void virtual() throws A {}
    void quiet() {}

    interface Shape {
        static void made() throws A {}
        default void drawn() throws B {}
    }

    static class Square implements Shape {}

    static class Base {
        static void inherited() throws A {}
        void changed() throws A {}
    }

    static class Derived extends Base {
        @Override
        void changed() {}
    }

    static final Linker LINKER = Linker.nativeLinker();
    static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
    static final MethodType ACTION = MethodType.methodType(void.class);
    static final FunctionDescriptor VOID = FunctionDescriptor.ofVoid();
    static final FunctionDescriptor INT = FunctionDescriptor.ofVoid(JAVA_INT);
    static final FunctionDescriptor UNALIGNED = FunctionDescriptor.ofVoid(JAVA_INT.withByteAlignment(1));

    interface Attempt {
        void run() throws Throwable;
    }

    static void say(String label, Attempt attempt) {
        try {
            attempt.run();
            System.out.println(label + ": ok");
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException");
        } catch (IllegalArgumentException e) {
            System.out.println(label + ": " + e.getMessage());
        } catch (Throwable e) {
            System.out.println(label + ": " + e.getClass().getName());
        }
    }

    static MethodHandle statics(Class<?> holder, String name) throws Exception {
        return LOOKUP.findStatic(holder, name, ACTION);
    }

    public static void main(String[] args) throws Throwable {
        Arena arena = Arena.ofConfined();
        Arena closed = Arena.ofConfined();
        closed.close();
        for (String name : new String[] {"none", "one", "many", "twice", "unchecked", "errors", "mixed", "generic"}) {
            say(name, () -> LINKER.upcallStub(statics(ForeignUpcallChecks.class, name), VOID, arena));
        }
        say("result", () -> LINKER.upcallStub(
                LOOKUP.findStatic(ForeignUpcallChecks.class, "result", MethodType.methodType(int.class, long.class)),
                FunctionDescriptor.of(JAVA_INT, JAVA_LONG), arena));
        // A name known only when the program runs.
        String computed = args.length > 0 ? args[0] : "o".concat("ne");
        say("computed", () -> LINKER.upcallStub(statics(ForeignUpcallChecks.class, computed), VOID, arena));
        say("interface static", () -> LINKER.upcallStub(statics(Shape.class, "made"), VOID, arena));
        say("inherited static", () -> LINKER.upcallStub(statics(Derived.class, "inherited"), VOID, arena));
        say("library", () -> LINKER.upcallStub(
                LOOKUP.findStatic(Thread.class, "sleep", MethodType.methodType(void.class, long.class)),
                FunctionDescriptor.ofVoid(JAVA_LONG), arena));

        MethodHandle virtual = LOOKUP.findVirtual(ForeignUpcallChecks.class, "virtual", ACTION);
        say("virtual", () -> LINKER.upcallStub(virtual, VOID, arena));
        say("bound virtual", () -> LINKER.upcallStub(virtual.bindTo(new ForeignUpcallChecks()), VOID, arena));
        say("quiet virtual", () -> LINKER.upcallStub(
                LOOKUP.findVirtual(ForeignUpcallChecks.class, "quiet", ACTION), VOID, arena));
        say("default", () -> LINKER.upcallStub(LOOKUP.findVirtual(Shape.class, "drawn", ACTION), VOID, arena));
        say("bound default", () -> LINKER.upcallStub(
                LOOKUP.findVirtual(Square.class, "drawn", ACTION).bindTo(new Square()), VOID, arena));
        say("override", () -> LINKER.upcallStub(LOOKUP.findVirtual(Derived.class, "changed", ACTION), VOID, arena));

        MethodHandle reference = LOOKUP.findStatic(
                ForeignUpcallChecks.class, "reference", MethodType.methodType(void.class, Object.class));
        say("reference", () -> LINKER.upcallStub(reference, VOID, arena));
        say("bound reference", () -> LINKER.upcallStub(reference.bindTo("a"), VOID, arena));
        MethodHandle two = LOOKUP.findStatic(ForeignUpcallChecks.class, "two",
                MethodType.methodType(void.class, Object.class, Object.class));
        say("bound once of two", () -> LINKER.upcallStub(two.bindTo("a"), VOID, arena));
        say("bound twice", () -> LINKER.upcallStub(two.bindTo("a").bindTo("b"), VOID, arena));

        MethodHandle one = statics(ForeignUpcallChecks.class, "one");
        MethodHandle none = statics(ForeignUpcallChecks.class, "none");
        say("null target", () -> LINKER.upcallStub(null, VOID, arena));
        say("null function", () -> LINKER.upcallStub(one, null, arena));
        say("null arena", () -> LINKER.upcallStub(one, VOID, null));
        say("null arena, bad layout", () -> LINKER.upcallStub(one, UNALIGNED, null));
        say("bad layout", () -> LINKER.upcallStub(one, UNALIGNED, arena));
        say("null options", () -> LINKER.upcallStub(one, VOID, arena, (Linker.Option[]) null));
        say("null option", () -> LINKER.upcallStub(one, VOID, arena, (Linker.Option) null));
        say("null option, bad layout", () -> LINKER.upcallStub(one, UNALIGNED, arena, (Linker.Option) null));
        say("null option, quiet", () -> LINKER.upcallStub(none, VOID, arena, (Linker.Option) null));
        say("null option, wrong type", () -> LINKER.upcallStub(none, INT, arena, (Linker.Option) null));
        say("wrong type", () -> LINKER.upcallStub(one, INT, arena));
        say("wrong type, quiet", () -> LINKER.upcallStub(none, INT, arena));
        say("closed arena", () -> LINKER.upcallStub(one, VOID, closed));
        say("closed arena, quiet", () -> LINKER.upcallStub(none, VOID, closed));
    }
}
