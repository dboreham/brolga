import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

/** Constant names and types that change on a loop or in a handler, and handles that two lookups share. */
public class LookupsSharedAndRepeated {
    static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
    static final MethodType INT_TO_INT = MethodType.methodType(int.class, int.class);

    static int a(int x) {
        return x + 1;
    }

    static int b(int x) {
        return x + 2;
    }

    static int length(String[] all) {
        return all.length;
    }

    static int count(String... all) {
        return all.length;
    }

    static class Base {
        static {
            System.out.println("base init");
        }

        static int inherited(int x) {
            return x + 10;
        }
    }

    static class Child extends Base {
        static {
            System.out.println("child init");
        }
    }

    static class Holder<T> {
        T get() {
            return null;
        }
    }

    static class TextHolder extends Holder<String> {
        @Override
        String get() {
            return "bridge";
        }
    }

    static class Other {
        static int a(int x) {
            return x + 100;
        }
    }

    static void call(String name, MethodType type) throws Throwable {
        System.out.println((int) LOOKUP.findStatic(LookupsSharedAndRepeated.class, name, type).invokeExact(8));
    }

    static void callA(Class<?> owner) throws Throwable {
        System.out.println((int) LOOKUP.findStatic(owner, "a", MethodType.methodType(int.class, int.class)).invokeExact(2));
    }

    public static void main(String[] args) throws Throwable {
        MethodHandle ofBase = LOOKUP.findStatic(Base.class, "inherited", MethodType.methodType(int.class, int.class));
        MethodHandle ofChild = LOOKUP.findStatic(Child.class, "inherited", MethodType.methodType(int.class, int.class));
        System.out.println((int) ofChild.invokeExact(4));
        System.out.println((int) ofBase.invokeExact(5));

        MethodHandle bridge = LOOKUP.findVirtual(TextHolder.class, "get", MethodType.methodType(Object.class));
        MethodHandle exact = LOOKUP.findVirtual(TextHolder.class, "get", MethodType.methodType(String.class));
        System.out.println((Object) bridge.invokeExact(new TextHolder()));
        System.out.println((String) exact.invokeExact(new TextHolder()));

        MethodHandle varargs = LOOKUP.findStatic(LookupsSharedAndRepeated.class, "count",
                MethodType.methodType(int.class, String[].class));
        System.out.println((int) varargs.invokeExact(new String[] {"a"}));

        String name = "a";
        for (int i = 0; i < 3; i++) {
            call(name, MethodType.methodType(int.class, List.of(int.class)));
            name = "b";
        }
        try {
            name = "b";
            throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            call(name, INT_TO_INT);
        }

        callA(LookupsSharedAndRepeated.class);
        callA(Other.class);
        MethodType fromArray = MethodType.methodType(int.class, new Class<?>[] {int.class});
        System.out.println((int) LOOKUP.findStatic(LookupsSharedAndRepeated.class, "a", fromArray).invokeExact(5));
        System.out.println((int) LOOKUP.findStatic(LookupsSharedAndRepeated.class, "length",
                MethodType.methodType(int.class, String[].class)).invokeExact(new String[] {"x", "y"}));

        try {
            MethodHandles.Lookup none = null;
            none.findStatic(LookupsSharedAndRepeated.class, "a", INT_TO_INT);
        } catch (NullPointerException e) {
            System.out.println("null lookup");
        }
        try {
            LOOKUP.findStatic(LookupsSharedAndRepeated.class, "a", null);
        } catch (NullPointerException e) {
            System.out.println("null type");
        }
    }
}
