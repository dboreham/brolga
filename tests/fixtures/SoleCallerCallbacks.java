import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import static java.lang.foreign.ValueLayout.*;

/**
 * Callers that C calls back into, which are on a cycle of calls through the callback. C's `qsort`
 * of two elements calls its comparator once.
 */
public class SoleCallerCallbacks {
    record P(int a, int b) {}

    static final Linker LINKER = Linker.nativeLinker();
    static final MethodHandle QSORT = LINKER.downcallHandle(
            LINKER.defaultLookup().find("qsort").orElseThrow(),
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS));
    static final FunctionDescriptor COMPARE =
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_LONG);

    static int seen;
    static int left;
    static Runnable next;

    static final MethodType TYPE = MethodType.methodType(int.class, long.class, long.class);

    static MemorySegment stub(MethodHandle target) {
        return LINKER.upcallStub(target, COMPARE, Arena.global());
    }

    static MemorySegment directStub(int depth) {
        left = depth - 1;
        try {
            return stub(MethodHandles.lookup()
                    .findStatic(SoleCallerCallbacks.class, "direct", TYPE));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static MemorySegment runStub(int depth) {
        left = depth - 1;
        try {
            return stub(MethodHandles.lookup()
                    .findStatic(SoleCallerCallbacks.class, "run", TYPE));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static MemorySegment itselfStub(int depth) {
        left = depth - 1;
        try {
            return stub(MethodHandles.lookup()
                    .findStatic(SoleCallerCallbacks.class, "itself", TYPE));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static MemorySegment apartStub(int depth) {
        left = depth - 1;
        try {
            return stub(MethodHandles.lookup()
                    .findStatic(SoleCallerCallbacks.class, "apart", TYPE));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static final class Down {
        final int depth;

        Down(int depth) {
            this.depth = depth;
        }

        int compare(long a, long b) {
            seen += boundHost(depth) & 7;
            return 0;
        }
    }

    static MemorySegment bound(int depth) {
        try {
            MethodHandle target = MethodHandles.lookup()
                    .findVirtual(Down.class, "compare", TYPE)
                    .bindTo(new Down(depth - 1));
            return LINKER.upcallStub(target, COMPARE, Arena.global());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static int direct(long a, long b) {
        seen += directHost(left) & 7;
        return 0;
    }

    static int run(long a, long b) {
        next.run();
        return 0;
    }

    static int itself(long a, long b) {
        seen += itselfHost(left) & 7;
        return 0;
    }

    static int apart(long a, long b) {
        seen++;
        return 0;
    }

    static void sort(MemorySegment by) {
        invoke(by);
    }

    static void invoke(MemorySegment by) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment items = arena.allocate(JAVA_LONG, 2);
            QSORT.invokeExact(items, 2L, 8L, by);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    // The callback is a static method that calls the host.
    static int forDirect(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3;
        h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5;
        h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7;
        h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9;
        h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11;
        h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13;
        h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15;
        return h;
    }

    static int directHost(int depth) {
        int s = 0;
        for (int i = 0; i < 40; i++) {
            s += forDirect(new P(i, s + depth));
        }
        try {
            if (depth > 0) {
                sort(directStub(depth));
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return s + seen;
    }

    // The callback is a method bound to an object.
    static int forBound(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3;
        h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5;
        h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7;
        h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9;
        h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11;
        h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13;
        h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15;
        return h;
    }

    static int boundHost(int depth) {
        int s = 0;
        for (int i = 0; i < 40; i++) {
            s += forBound(new P(i, s + depth));
        }
        try {
            if (depth > 0) {
                sort(bound(depth));
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return s + seen;
    }

    // The callback reaches the host through a lambda.
    static int forLambda(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3;
        h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5;
        h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7;
        h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9;
        h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11;
        h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13;
        h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15;
        return h;
    }

    static int lambdaHost(int depth) {
        int s = 0;
        for (int i = 0; i < 40; i++) {
            s += forLambda(new P(i, s + depth));
        }
        try {
            if (depth > 0) {
                next = () -> lambdaHost(depth - 1);
                sort(runStub(depth));
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return s + seen;
    }

    // The host calls C itself.
    static int forItself(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3;
        h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5;
        h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7;
        h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9;
        h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11;
        h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13;
        h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15;
        return h;
    }

    static int itselfHost(int depth) {
        int s = 0;
        for (int i = 0; i < 40; i++) {
            s += forItself(new P(i, s + depth));
        }
        try {
            if (depth > 0) {
                invoke(itselfStub(depth));
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return s + seen;
    }

    // C is called, and no callback comes back here.
    static int forApart(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3;
        h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5;
        h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7;
        h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9;
        h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11;
        h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13;
        h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15;
        return h;
    }

    static int apartHost(int depth) {
        int s = 0;
        for (int i = 0; i < 40; i++) {
            s += forApart(new P(i, s + depth));
        }
        try {
            if (depth > 0) {
                sort(apartStub(depth));
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return s + seen;
    }

    public static void main(String[] args) {
        System.out.println("directHost " + directHost(3));
        System.out.println("boundHost " + boundHost(3));
        System.out.println("lambdaHost " + lambdaHost(3));
        System.out.println("itselfHost " + itselfHost(3));
        System.out.println("apartHost " + apartHost(3));
    }
}
