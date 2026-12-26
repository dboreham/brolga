import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import static java.lang.invoke.MethodType.methodType;

// Each section is a method that only a handle calls, or that a handle calls differently from
// every other caller, so that an analysis which does not see the handle call changes the output.
public class MethodHandleAnalyses {
    static int flag;
    static volatile boolean release;
    static volatile int turns;

    // Reachability and uncalled: no caller but the handle.
    static int onlyByHandle(int a) {
        return a * 31;
    }

    private String onlyByHandleToo(String s) {
        return s + "!";
    }

    // Field facts: every direct caller passes a string.
    private static int length(String s) {
        return s == null ? -1 : s.length();
    }

    // Field facts: the only store besides the initial value is behind the handle.
    static void raise() {
        flag += 7;
    }

    static class Box {
        private Object held = "first";

        void clear() {
            held = null;
        }

        String describe() {
            return held == null ? "empty" : held.toString();
        }
    }

    // Devirtualization: only the handle's caller creates the subclass.
    static class Shape {
        String name() {
            return "shape";
        }
    }

    static class Circle extends Shape {
        @Override
        String name() {
            return "circle";
        }
    }

    static class Loud {
        static {
            System.out.println("Loud is initialized");
        }

        static void speak() {
            System.out.println("speak");
        }
    }

    static void boom(int a) {
        if (a > 1) {
            throw new IllegalStateException("boom " + a);
        }
    }

    static void checked() throws java.io.IOException {
        throw new java.io.IOException("checked");
    }

    static MethodHandle self;

    static int down(int depth) throws Throwable {
        return (int) self.invokeExact(depth + 1) + 1;
    }

    static void giveWay() {
        turns++;
        Thread.yield();
    }

    static String churn(String kept) {
        for (int i = 0; i < 2000; i++) {
            new StringBuilder("garbage").append(i).toString();
        }
        return kept;
    }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        MethodType noArguments = methodType(void.class);

        MethodHandle only = lookup.findStatic(MethodHandleAnalyses.class, "onlyByHandle", methodType(int.class, int.class));
        System.out.println((int) only.invokeExact(2));
        MethodHandle too = lookup.findVirtual(
                MethodHandleAnalyses.class, "onlyByHandleToo", methodType(String.class, String.class));
        System.out.println((String) too.invokeExact(new MethodHandleAnalyses(), "private"));

        System.out.println(length("abc"));
        MethodHandle length = lookup.findStatic(MethodHandleAnalyses.class, "length", methodType(int.class, String.class));
        System.out.println((int) length.invokeExact((String) null));

        System.out.println(flag);
        lookup.findStatic(MethodHandleAnalyses.class, "raise", noArguments).invokeExact();
        System.out.println(flag);

        Box box = new Box();
        System.out.println(box.describe());
        lookup.findVirtual(Box.class, "clear", noArguments).bindTo(box).invokeExact();
        System.out.println(box.describe());

        MethodHandle name = lookup.findVirtual(Shape.class, "name", methodType(String.class));
        Shape shape = new Shape();
        System.out.println((String) name.invokeExact(shape));
        System.out.println((String) name.invokeExact((Shape) new Circle()));

        MethodHandle speak = lookup.findStatic(Loud.class, "speak", noArguments);
        System.out.println("found");
        speak.invokeExact();

        MethodHandle boom = lookup.findStatic(MethodHandleAnalyses.class, "boom", methodType(void.class, int.class));
        for (int i = 0; i < 4; i++) {
            try {
                boom.invokeExact(i);
                System.out.println("returned " + i);
            } catch (IllegalStateException e) {
                System.out.println("caught " + e.getMessage());
            } finally {
                System.out.println("finally " + i);
            }
        }
        try {
            lookup.findStatic(MethodHandleAnalyses.class, "checked", noArguments).invokeExact();
        } catch (java.io.IOException e) {
            System.out.println("caught " + e.getMessage());
        }

        self = lookup.findStatic(MethodHandleAnalyses.class, "down", methodType(int.class, int.class));
        try {
            System.out.println((int) self.invokeExact(0));
        } catch (StackOverflowError e) {
            System.out.println("overflowed");
        }

        MethodHandle giveWay = lookup.findStatic(MethodHandleAnalyses.class, "giveWay", noArguments);
        // The other thread waits for the target to have run, which it sees only if the call
        // lets it run.
        Thread other = new Thread(() -> {
            while (turns == 0) {
                Thread.yield();
            }
            release = true;
        });
        other.start();
        while (!release) {
            giveWay.invokeExact();
        }
        other.join();
        System.out.println("gave way " + (turns > 0));

        MethodHandle churn = lookup.findStatic(MethodHandleAnalyses.class, "churn", methodType(String.class, String.class));
        MethodHandle holding = churn.bindTo("held".repeat(3));
        System.out.println((String) holding.invokeExact());
        System.out.println((String) holding.invokeExact());

        MethodHandle plain = lookup.findStatic(MethodHandleAnalyses.class, "onlyByHandle", methodType(int.class, int.class));
        try {
            plain.invokeExact("wrong");
        } catch (java.lang.invoke.WrongMethodTypeException e) {
            System.out.println(e.getMessage());
        }

        through(Box.class, "describe");
        through(Shape.class, "name");
        try {
            through(Circle.class, "missing" + args.length);
        } catch (NoSuchMethodException e) {
            System.out.println(e.getMessage());
        }
    }

    // A helper whose every caller names the class.
    private static void through(Class<?> owner, String name) throws Throwable {
        MethodHandle found = MethodHandles.lookup().findVirtual(owner, name, methodType(String.class));
        System.out.println(found);
    }
}
