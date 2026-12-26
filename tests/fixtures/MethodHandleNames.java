import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;

import static java.lang.invoke.MethodType.methodType;

// Lookups by constant and by computed names side by side. A constant name gets a lookup that
// holds only that name, so every answer here is one that a wrong narrowing would change.
public class MethodHandleNames {
    static class Names {
        static final String FAR = "second";
        static final String COMPUTED = "sec".concat("ond");
    }

    static class Base {
        static int inherited(int n) {
            return n + 100;
        }

        String hello(int n) {
            return "base hello " + n;
        }
    }

    static class Target extends Base {
        static int first(int n) {
            return n + 1;
        }

        static int second(int n) {
            return n + 2;
        }

        static int over(int n) {
            return n + 3;
        }

        static String over(String s) {
            return "over " + s;
        }

        static long over(long n) {
            return n + 4;
        }

        int twice(int n) {
            return 2 * n;
        }

        static void nothing() {
            System.out.println("nothing");
        }

        static int[][] grid(String[] names) {
            return new int[names.length][1];
        }

        static int both(int n, String s) {
            return n + s.length();
        }

        static Object entry(Map.Entry<?, ?> e) {
            return e;
        }
    }

    static class Other {
        static int first(int n) {
            return n - 1;
        }

        static int second(int n) {
            return n - 2;
        }
    }

    private static final MethodType INT = methodType(int.class, int.class);

    interface Lookup {
        Object find() throws Throwable;
    }

    static void report(Lookup lookup) throws Throwable {
        try {
            Object found = lookup.find();
            System.out.println(found);
        } catch (NoSuchMethodException | IllegalAccessException | NullPointerException e) {
            System.out.println(e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void run(MethodHandle handle) throws Throwable {
        System.out.println((int) handle.invokeExact(10));
    }

    static void constant() throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, "first", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(Target.class, "second", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(Target.class, "inherited", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(Other.class, "first", methodType(int.class, int.class)));
    }

    // The same method as above, which the two sites share, and one by another class's constant.
    static void again() throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, "first", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(Target.class, Names.FAR, methodType(int.class, int.class)));
    }

    static void overloads() throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, "over", methodType(int.class, int.class)));
        MethodHandle text = MethodHandles.lookup().findStatic(Target.class, "over", methodType(String.class, String.class));
        System.out.println((String) text.invokeExact("s"));
        MethodHandle wide = MethodHandles.lookup().findStatic(Target.class, "over", methodType(long.class, long.class));
        System.out.println((long) wide.invokeExact(5L));
        MethodHandle twice = MethodHandles.lookup().findVirtual(Target.class, "twice", methodType(int.class, int.class));
        System.out.println((int) twice.invokeExact(new Target(), 21));
        MethodHandle hello = MethodHandles.lookup().findVirtual(Target.class, "hello", methodType(String.class, int.class));
        System.out.println((String) hello.invokeExact(new Target(), 7));
    }

    // Types whose descriptors the run-time check of a constant type compares.
    static void types() throws Throwable {
        report(() -> MethodHandles.lookup().findStatic(Target.class, "nothing", methodType(void.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "grid", methodType(int[][].class, String[].class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "both", methodType(int.class, int.class, String.class)));
        report(() -> MethodHandles.lookup().findStatic(
                Target.class, "both", methodType(int.class, List.of(int.class, String.class))));
        report(() -> MethodHandles.lookup().findStatic(
                Target.class, "both", methodType(int.class, new Class<?>[] {int.class, String.class})));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "entry", methodType(Object.class, Map.Entry.class)));
    }

    static void refusals() throws Throwable {
        report(() -> MethodHandles.lookup().findStatic(Target.class, "missing", methodType(int.class, int.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "first", methodType(long.class, int.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "over", methodType(void.class)));
        report(() -> MethodHandles.lookup().findVirtual(Target.class, "first", methodType(int.class, int.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "twice", methodType(int.class, int.class)));
        report(() -> MethodHandles.lookup().findStatic(Secret.class, "hidden", methodType(void.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "<init>", methodType(void.class)));
        // A lone surrogate is a name of its own, not the character that replaces it.
        report(() -> MethodHandles.lookup().findStatic(Target.class, "a\uD800", methodType(void.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "a\uFFFD", methodType(void.class)));
        report(() -> MethodHandles.lookup().findStatic(Target.class, "first", null));
        report(() -> MethodHandles.lookup().findStatic(Target.class, null, INT));
    }

    static void constantName(int i) throws Throwable {
        MethodType type = i == 0 ? methodType(int.class, int.class) : methodType(String.class, String.class);
        report(() -> MethodHandles.lookup().findStatic(Target.class, "over", type));
    }

    static void constantType(String name) throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, name, methodType(int.class, int.class)));
    }

    static void oneBranch(int i, String other) throws Throwable {
        String name = i == 0 ? "first" : other;
        run(MethodHandles.lookup().findStatic(Target.class, name, methodType(int.class, int.class)));
    }

    static void twoBranches(int i) throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, i == 0 ? "first" : "second", methodType(int.class, int.class)));
    }

    static void notInlined() throws Throwable {
        run(MethodHandles.lookup().findStatic(Target.class, Names.COMPUTED, methodType(int.class, int.class)));
    }

    static void sideBySide(String name) throws Throwable {
        run(MethodHandles.lookup().findStatic(Other.class, "second", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(Other.class, name, methodType(int.class, int.class)));
    }

    // A constant name in a helper, on the class that each caller names.
    private static void helper(Class<?> owner) throws Throwable {
        run(MethodHandles.lookup().findStatic(owner, "first", methodType(int.class, int.class)));
        run(MethodHandles.lookup().findStatic(owner, "second", methodType(int.class, int.class)));
    }

    private static void computedHelper(Class<?> owner, String name) throws Throwable {
        run(MethodHandles.lookup().findStatic(owner, name, methodType(int.class, int.class)));
    }

    public static void main(String[] args) throws Throwable {
        String first = "first".substring(args.length);
        String second = "second".substring(args.length);
        constant();
        again();
        overloads();
        types();
        refusals();
        for (int i = 0; i < 2; i++) {
            constantName(i);
            oneBranch(i, second);
            twoBranches(i);
        }
        constantType(first);
        constantType(second);
        notInlined();
        sideBySide(first);
        helper(Target.class);
        helper(Other.class);
        computedHelper(Target.class, second);
        computedHelper(Other.class, first);
    }
}

class Secret {
    private static void hidden() {
    }
}
