import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/** Stack traces of every kind of frame and every way a program reads one. */
public class StackTraces {
    static class AppException extends RuntimeException {
        AppException(String message) {
            super(message);
        }

        AppException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static class DeeperException extends AppException {
        DeeperException() {
            super("deeper");
        }
    }

    static class Unwritable extends Exception {
        Unwritable() {
            super("unwritable", null, false, false);
        }
    }

    /** An exception whose constructor builds another of its own class, as a cause. */
    static class Nested extends RuntimeException {
        final Nested inner;

        Nested(boolean nest) {
            super("nested");
            inner = nest ? new Nested(false) : null;
        }
    }

    /** An exception built inside the constructor of an unrelated class. */
    static class Holder {
        final RuntimeException made;

        Holder() {
            made = new IllegalStateException("made in Holder");
        }
    }

    static class Version implements Comparable<Version> {
        @Override
        public int compareTo(Version other) {
            throw new UnsupportedOperationException("compare");
        }
    }

    static int sink;

    static int third(int[] values) {
        return values[3];
    }

    static int viaThird(int[] values) {
        return third(values) + 1;
    }

    static int outerVia(int[] values) {
        return viaThird(values) * 2;
    }

    static AppException fresh(String message) {
        return new AppException(message);
    }

    static void throwFresh() {
        throw fresh("made by an inlined method");
    }

    static void recurse(int depth) {
        if (depth == 0) {
            throw new AppException("bottom");
        }
        recurse(depth - 1);
    }

    static void wrapAndRethrow() {
        try {
            recurse(3);
        } catch (AppException e) {
            throw new AppException("wrapped", e);
        }
    }

    static int countDepth(int depth) {
        if (depth == 0) {
            return new Throwable().getStackTrace().length;
        }
        return countDepth(depth - 1) + 0 * sink;
    }

    static IntUnaryOperator lambdaRecursion;

    static void show(String label, Throwable t) {
        System.out.println("== " + label);
        t.printStackTrace(System.out);
    }

    static void runtimeExceptions() {
        try {
            String s = sink > 100 ? "x" : null;
            sink += s.length();
        } catch (NullPointerException e) {
            System.out.println("== null pointer");
            for (StackTraceElement element : e.getStackTrace()) {
                System.out.println(element);
            }
        }
        try {
            sink += outerVia(new int[2]);
        } catch (ArrayIndexOutOfBoundsException e) {
            show("bounds through inlined callees", e);
        }
        try {
            throwFresh();
        } catch (AppException e) {
            show("constructed in an inlined method", e);
        }
        try {
            Object o = sink > 100 ? (Object) 1 : "text";
            sink += ((Integer) o);
        } catch (ClassCastException e) {
            show("cast", e);
        }
        try {
            sink += 10 / sink;
        } catch (ArithmeticException e) {
            show("division", e);
        }
        try {
            sink += new int[sink - 1].length;
        } catch (NegativeArraySizeException e) {
            show("negative size", e);
        }
        try {
            Object[] strings = new String[1];
            strings[0] = Integer.valueOf(sink);
        } catch (ArrayStoreException e) {
            show("array store", e);
        }
    }

    static void frames() {
        try {
            Runnable r = () -> {
                throw new AppException("in a lambda");
            };
            r.run();
        } catch (AppException e) {
            show("lambda", e);
        }
        try {
            List<Integer> list = new ArrayList<>(List.of(1, 2));
            list.forEach(x -> {
                throw new AppException("through the library");
            });
        } catch (AppException e) {
            show("lambda through the library", e);
        }
        try {
            Comparable<Version> c = new Version();
            c.compareTo(new Version());
        } catch (UnsupportedOperationException e) {
            show("bridge", e);
        }
        show("subclass constructors", new DeeperException());
        Nested nested = new Nested(true);
        show("nested construction, inner", nested.inner);
        show("nested construction, outer", nested);
        show("built in another constructor", new Holder().made);
        try {
            wrapAndRethrow();
        } catch (AppException e) {
            show("caused by", e);
        }
        System.out.println("== depth " + countDepth(1500));
        lambdaRecursion = n -> n == 0 ? new Throwable().getStackTrace().length
                : lambdaRecursion.applyAsInt(n - 1);
        System.out.println("== lambda depth " + lambdaRecursion.applyAsInt(1500));
    }

    static void accessors() {
        Throwable t = new Throwable();
        StackTraceElement top = t.getStackTrace()[0];
        System.out.println("== accessors");
        System.out.println(top.getClassName() + " " + top.getMethodName() + " " + top.getFileName()
                + " " + top.getLineNumber() + " " + top.isNativeMethod() + " "
                + top.getClassLoaderName() + " " + top.getModuleName() + " "
                + top.getModuleVersion());
        StackTraceElement[] first = t.getStackTrace();
        StackTraceElement[] second = t.getStackTrace();
        System.out.println((first == second) + " " + first[0].equals(second[0]) + " "
                + (first[0].hashCode() == second[0].hashCode()));
        System.out.println(new StackTraceElement("A", "b", null, -1) + " "
                + new StackTraceElement("A", "b", "A.java", -2) + " "
                + new StackTraceElement("A", "b", "A.java", 7) + " "
                + new StackTraceElement("app", null, null, "A", "b", "A.java", 1) + " "
                + new StackTraceElement("app", "m", "1.0", "A", "b", "A.java", 1));
        try {
            new StackTraceElement(null, "b", null, 1);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }

    static void settersAndFlags() {
        AppException e = new AppException("set");
        e.setStackTrace(new StackTraceElement[] {new StackTraceElement("X", "y", "X.java", 4)});
        show("after setStackTrace", e);
        try {
            e.setStackTrace(new StackTraceElement[] {null});
        } catch (NullPointerException npe) {
            System.out.println("== null element: " + npe.getMessage());
        }
        e.fillInStackTrace();
        show("after fillInStackTrace", e);
        Unwritable u = new Unwritable();
        u.setStackTrace(new StackTraceElement[] {new StackTraceElement("X", "y", "X.java", 4)});
        u.fillInStackTrace();
        System.out.println("== unwritable frames " + u.getStackTrace().length);
        show("unwritable", u);
    }

    static void printing() {
        AppException top = new AppException("top");
        top.addSuppressed(new AppException("first suppressed"));
        AppException inner = new AppException("inner");
        inner.addSuppressed(new AppException("nested suppressed"));
        top.addSuppressed(inner);
        StringWriter text = new StringWriter();
        top.printStackTrace(new PrintWriter(text));
        System.out.println("== print writer");
        System.out.print(text);
        AppException a = new AppException("a");
        AppException b = new AppException("b", a);
        a.initCause(b);
        show("circular", b);
        AppException shared = new AppException("shared");
        AppException both = new AppException("both", shared);
        both.addSuppressed(shared);
        show("suppressed and also the cause", both);
        AppException selfSuppressed = new AppException("self-suppressed cause");
        AppException holder = new AppException("holder", selfSuppressed);
        selfSuppressed.addSuppressed(holder);
        show("suppressed exception that is an enclosing one", holder);
        Throwable chain = new AppException("root of a long chain");
        for (int i = 0; i < 300; i++) {
            chain = new AppException("link " + i, chain);
        }
        AppException last = new AppException("closes the chain");
        chain.addSuppressed(last);
        last.initCause(chain);
        show("long chain", chain);
    }

    /** Traces assigned with setStackTrace printed next to captured ones. */
    static void assignedAndCaptured() {
        AppException[] made = new AppException[1];
        List<Integer> list = new ArrayList<>(List.of(1));
        list.forEach(x -> made[0] = new AppException("captured in the library"));
        AppException inner = made[0];
        AppException outer = new AppException("assigned outer", inner);
        outer.setStackTrace(inner.getStackTrace());
        show("assigned outer, captured cause", outer);
        AppException assignedInner = new AppException("assigned inner");
        AppException capturedOuter = new AppException("captured outer", assignedInner);
        assignedInner.setStackTrace(capturedOuter.getStackTrace());
        show("captured outer, assigned cause", capturedOuter);
        AppException programInner = new AppException("program frames, captured cause");
        AppException programOuter = new AppException("program frames, assigned outer", programInner);
        programOuter.setStackTrace(programInner.getStackTrace());
        show("assigned outer, captured cause, program frames", programOuter);
        StackTraceElement[] shared = {
            new StackTraceElement("S", "a", "S.java", 1), new StackTraceElement("S", "b", null, 2)
        };
        AppException bothInner = new AppException("both assigned, inner");
        AppException bothOuter = new AppException("both assigned, outer", bothInner);
        bothInner.setStackTrace(shared);
        bothOuter.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("T", "c", "T.java", 3), shared[0], shared[1]
        });
        show("both assigned", bothOuter);
        AppException userMade = new AppException("user-made elements", inner);
        StackTraceElement[] copied = inner.getStackTrace();
        StackTraceElement[] rebuilt = new StackTraceElement[copied.length];
        for (int i = 0; i < copied.length; i++) {
            StackTraceElement e = copied[i];
            rebuilt[i] = new StackTraceElement(e.getClassLoaderName(), e.getModuleName(),
                    e.getModuleVersion(), e.getClassName(), e.getMethodName(), e.getFileName(),
                    e.getLineNumber());
        }
        userMade.setStackTrace(rebuilt);
        show("rebuilt elements, captured cause", userMade);
    }

    public static void main(String[] args) {
        runtimeExceptions();
        frames();
        accessors();
        settersAndFlags();
        printing();
        assignedAndCaptured();
        throw new AppException("uncaught", new IllegalArgumentException("root"));
    }
}

// Ends with an uncaught exception.
