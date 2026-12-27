// Each lookup written with constants and again with arguments the compiler cannot read: the two
// answer alike, and each run of a lookup gives a handle of its own.
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.MethodType;

public class LookupConstantAndComputed {
    static final Lookup LOOKUP = MethodHandles.lookup();

    static class Base {
        static {
            System.out.println("Base initialized");
        }

        static String s(String a) {
            return "s " + a;
        }

        String v(String a, int b) {
            return "v " + a + b;
        }

        private static String p() {
            return "p";
        }

        protected String pr() {
            return "pr";
        }
    }

    static class Sub extends Base {
    }

    interface I {
        static String st() {
            return "st";
        }

        default String df() {
            return "df";
        }
    }

    /** What the compiler cannot read a constant from. */
    static <T> T any(T value) {
        return value;
    }

    interface Find {
        MethodHandle find() throws Throwable;
    }

    static String answer(Find find) {
        try {
            MethodHandle handle = find.find();
            return handle.type().toString();
        } catch (Throwable e) {
            // A JVM words the message of a null pointer from its bytecode.
            return e.getClass().getName() + (e instanceof NullPointerException ? "" : ": " + e.getMessage());
        }
    }

    static void both(String label, Find constant, Find computed) {
        String first = answer(constant);
        String second = answer(computed);
        System.out.println(label + ": " + first + (first.equals(second) ? "" : " | computed: " + second));
    }

    /** A lookup in a helper, whose name and type the compiler cannot read. */
    private static MethodHandle ofStatic(Class<?> owner, String name, MethodType type) throws Throwable {
        return LOOKUP.findStatic(owner, any(name), any(type));
    }

    private static MethodHandle ofVirtual(Class<?> owner, String name, MethodType type) throws Throwable {
        return LOOKUP.findVirtual(owner, any(name), any(type));
    }

    static MethodHandle same() throws Throwable {
        return LOOKUP.findStatic(Base.class, "s", MethodType.methodType(String.class, String.class));
    }

    public static void main(String[] args) throws Throwable {
        MethodType text = MethodType.methodType(String.class);
        MethodType ofText = MethodType.methodType(String.class, String.class);
        MethodType ofBoth = MethodType.methodType(String.class, String.class, int.class);

        both("static",
                () -> LOOKUP.findStatic(Base.class, "s", MethodType.methodType(String.class, String.class)),
                () -> ofStatic(Base.class, "s", ofText));
        both("virtual",
                () -> LOOKUP.findVirtual(Base.class, "v", MethodType.methodType(String.class, String.class, int.class)),
                () -> ofVirtual(Base.class, "v", ofBoth));
        both("inherited virtual",
                () -> LOOKUP.findVirtual(Sub.class, "v", MethodType.methodType(String.class, String.class, int.class)),
                () -> ofVirtual(Sub.class, "v", ofBoth));
        both("private static",
                () -> LOOKUP.findStatic(Base.class, "p", MethodType.methodType(String.class)),
                () -> ofStatic(Base.class, "p", text));
        both("protected",
                () -> LOOKUP.findVirtual(Sub.class, "pr", MethodType.methodType(String.class)),
                () -> ofVirtual(Sub.class, "pr", text));
        both("interface static",
                () -> LOOKUP.findStatic(I.class, "st", MethodType.methodType(String.class)),
                () -> ofStatic(I.class, "st", text));
        both("interface default",
                () -> LOOKUP.findVirtual(I.class, "df", MethodType.methodType(String.class)),
                () -> ofVirtual(I.class, "df", text));
        both("array clone",
                () -> LOOKUP.findVirtual(int[].class, "clone", MethodType.methodType(Object.class)),
                () -> ofVirtual(int[].class, "clone", MethodType.methodType(Object.class)));
        both("getClass",
                () -> LOOKUP.findVirtual(Base.class, "getClass", MethodType.methodType(Class.class)),
                () -> ofVirtual(Base.class, "getClass", MethodType.methodType(Class.class)));
        both("absent",
                () -> LOOKUP.findStatic(Base.class, "none", MethodType.methodType(String.class, String.class)),
                () -> ofStatic(Base.class, "none", ofText));
        both("absent type",
                () -> LOOKUP.findVirtual(Base.class, "v", MethodType.methodType(String.class, String.class)),
                () -> ofVirtual(Base.class, "v", ofText));
        both("absent in interface",
                () -> LOOKUP.findVirtual(I.class, "none", MethodType.methodType(String.class)),
                () -> ofVirtual(I.class, "none", text));
        both("virtual as static",
                () -> LOOKUP.findStatic(Base.class, "v", MethodType.methodType(String.class, String.class, int.class)),
                () -> ofStatic(Base.class, "v", ofBoth));
        both("static as virtual",
                () -> LOOKUP.findVirtual(Base.class, "s", MethodType.methodType(String.class, String.class)),
                () -> ofVirtual(Base.class, "s", ofText));
        both("interface static as virtual",
                () -> LOOKUP.findVirtual(I.class, "st", MethodType.methodType(String.class)),
                () -> ofVirtual(I.class, "st", text));
        both("initializer",
                () -> LOOKUP.findStatic(Base.class, "<clinit>", MethodType.methodType(void.class)),
                () -> ofStatic(Base.class, "<clinit>", MethodType.methodType(void.class)));
        both("constructor",
                () -> LOOKUP.findVirtual(Base.class, "<init>", MethodType.methodType(void.class)),
                () -> ofVirtual(Base.class, "<init>", MethodType.methodType(void.class)));
        Lookup none = any(null);
        both("null lookup",
                () -> none.findStatic(Base.class, "s", MethodType.methodType(String.class, String.class)),
                () -> none.findStatic(Base.class, any("s"), any(ofText)));
        both("null lookup, absent",
                () -> none.findStatic(Base.class, "<init>", MethodType.methodType(String.class)),
                () -> none.findStatic(Base.class, any("<init>"), any(text)));
        // A lookup of another class, which may not have the private method.
        Elsewhere.run();

        System.out.println("--- calls");
        System.out.println((String) same().invokeExact("x"));
        System.out.println(same() == same());
        System.out.println(same().equals(same()));
        MethodHandle v = LOOKUP.findVirtual(Base.class, "v", MethodType.methodType(String.class, String.class, int.class));
        MethodHandle bound = v.bindTo(new Sub());
        MethodHandle twice = bound.bindTo("b");
        System.out.println(v.type() + " " + bound.type() + " " + twice.type());
        System.out.println((String) bound.invokeExact("a", 1));
        System.out.println((String) twice.invokeExact(2));
    }
}

class Elsewhere {
    static void run() {
        Lookup lookup = MethodHandles.lookup();
        LookupConstantAndComputed.both("private elsewhere",
                () -> lookup.findStatic(LookupConstantAndComputed.Base.class, "p", MethodType.methodType(String.class)),
                () -> lookup.findStatic(LookupConstantAndComputed.Base.class,
                        LookupConstantAndComputed.any("p"),
                        LookupConstantAndComputed.any(MethodType.methodType(String.class))));
        LookupConstantAndComputed.both("package elsewhere",
                () -> lookup.findStatic(LookupConstantAndComputed.Base.class, "s",
                        MethodType.methodType(String.class, String.class)),
                () -> lookup.findStatic(LookupConstantAndComputed.Base.class,
                        LookupConstantAndComputed.any("s"),
                        LookupConstantAndComputed.any(MethodType.methodType(String.class, String.class))));
    }
}
