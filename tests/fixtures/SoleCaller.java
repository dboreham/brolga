import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/**
 * Methods over the size limits with one call, and each reason such a call is still left. A method
 * named `*Host` has a handler of its own, so it is never inlined and its calls can be read.
 */
public class SoleCaller {
    record P(int a, int b) {}

    static int failAt = -1;

    static int taken(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int takenHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += taken(new P(i, s));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static P made(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3; h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5; h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7; h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9; h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11; h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13; h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15; h = h * 57 + a; h ^= h >>> 3;
        return new P(h, a);
    }

    static int madeHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = made(i, s);
            s += r.a() ^ r.b();
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int twoSites(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int twoSitesHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += twoSites(new P(i, s));
            s ^= twoSites(new P(s, i));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int referenced(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int referencedHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += referenced(new P(i, s)) + apply(SoleCaller::referenced, new P(s, i));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int apply(ToIntFunction<P> f, P p) {
        return f.applyAsInt(p);
    }

    static int lookedUp(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int lookedUpHost(int n) throws Throwable {
        MethodHandle handle =
                MethodHandles.lookup()
                        .findStatic(
                                SoleCaller.class,
                                "lookedUp",
                                MethodType.methodType(int.class, P.class));
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += lookedUp(new P(i, s));
        }
        s += (int) handle.invokeExact(new P(n, s));
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int once(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int onceHost(int n) {
        int s = once(new P(n, n));
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int plain(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3; h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5; h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7; h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9; h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11; h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13; h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15; h = h * 57 + a; h ^= h >>> 3;
        return h;
    }

    static int plainHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += plain(i, s);
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int fromRecursive(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int recursiveHost(int n) {
        int s = 0;
        for (int i = 0; i < 2; i++) {
            s += fromRecursive(new P(i, n));
        }
        if (n > 0) {
            s += recursiveHost(n - 1);
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int fromLambdaRecursive(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static IntUnaryOperator[] steps = {m -> lambdaHost(m), m -> m + 1};

    static int lambdaHost(int n) {
        int s = 0;
        for (int i = 0; i < 2; i++) {
            s += fromLambdaRecursive(new P(i, n));
        }
        if (n > 0) {
            s += steps[n & 1].applyAsInt(n - 2);
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int fromVirtuallyRecursive(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static class Node {
        Node next;

        int visit(int n) {
            int s = 0;
            for (int i = 0; i < 2; i++) {
                s += fromVirtuallyRecursive(new P(i, n));
            }
            if (next != null) {
                s += next.visit(n + 1);
            }
            try {
                return Math.addExact(s, 0);
            } catch (ArithmeticException e) {
                return 0;
            }
        }
    }

    static class Leaf extends Node {
        @Override
        int visit(int n) {
            return n;
        }
    }

    static int recursive(P p) {
        int h = p.b;
        if (p.a > 0) {
            h += recursive(new P(p.a - 1, p.b));
        }
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int selfHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += recursive(new P(i & 3, s));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int beforeThrow(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static void check(int n) {
        if (n == failAt) {
            int code = beforeThrow(new P(n, n));
            throw new IllegalStateException("bad " + code);
        }
    }

    static int checkHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            check(i);
            s += i;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int initializedToo(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static final class Table {
        static final int FIRST = initializedToo(new P(1, 2));
    }

    static int initializedHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += initializedToo(new P(i, s)) + Table.FIRST;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static final class Dispatched {
         int inTable(P p) {
            int h = p.b;
            h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
            h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
            h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
            h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
            h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
            h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
            h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
            return h;
        }
    }

    static int tableHost(int n) {
        Dispatched d = new Dispatched();
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += d.inTable(new P(i, s));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static final class Built {
        final int value;

        Built(P p) {
            int h = p.b;
            h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
            h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
            h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
            h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
            h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
            h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
            h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
            value = h;
        }
    }

    static int builtHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += new Built(new P(i, s)).value;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int link0(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link1(new P(h, p.a));
        return h;
    }

    static int link1(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link2(new P(h, p.a));
        return h;
    }

    static int link2(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link3(new P(h, p.a));
        return h;
    }

    static int link3(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link4(new P(h, p.a));
        return h;
    }

    static int link4(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link5(new P(h, p.a));
        return h;
    }

    static int link5(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link6(new P(h, p.a));
        return h;
    }

    static int link6(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link7(new P(h, p.a));
        return h;
    }

    static int link7(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link8(new P(h, p.a));
        return h;
    }

    static int link8(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link9(new P(h, p.a));
        return h;
    }

    static int link9(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link10(new P(h, p.a));
        return h;
    }

    static int link10(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link11(new P(h, p.a));
        return h;
    }

    static int link11(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link12(new P(h, p.a));
        return h;
    }

    static int link12(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link13(new P(h, p.a));
        return h;
    }

    static int link13(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link14(new P(h, p.a));
        return h;
    }

    static int link14(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link15(new P(h, p.a));
        return h;
    }

    static int link15(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link16(new P(h, p.a));
        return h;
    }

    static int link16(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link17(new P(h, p.a));
        return h;
    }

    static int link17(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link18(new P(h, p.a));
        return h;
    }

    static int link18(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link19(new P(h, p.a));
        return h;
    }

    static int link19(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link20(new P(h, p.a));
        return h;
    }

    static int link20(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link21(new P(h, p.a));
        return h;
    }

    static int link21(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link22(new P(h, p.a));
        return h;
    }

    static int link22(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link23(new P(h, p.a));
        return h;
    }

    static int link23(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link24(new P(h, p.a));
        return h;
    }

    static int link24(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link25(new P(h, p.a));
        return h;
    }

    static int link25(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link26(new P(h, p.a));
        return h;
    }

    static int link26(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link27(new P(h, p.a));
        return h;
    }

    static int link27(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link28(new P(h, p.a));
        return h;
    }

    static int link28(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        h += link29(new P(h, p.a));
        return h;
    }

    static int link29(P p) {
        int h = p.b;
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int chainHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += link0(new P(i, s));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int throwing(P p) {
        int h = p.b;
        h += 100 / (p.a - failAt);
        h = h * 31 + p.a; h ^= h >>> 3; h = h * 33 + p.a; h ^= h >>> 4;
        h = h * 35 + p.a; h ^= h >>> 5; h = h * 37 + p.a; h ^= h >>> 6;
        h = h * 39 + p.a; h ^= h >>> 7; h = h * 41 + p.a; h ^= h >>> 8;
        h = h * 43 + p.a; h ^= h >>> 9; h = h * 45 + p.a; h ^= h >>> 10;
        h = h * 47 + p.a; h ^= h >>> 11; h = h * 49 + p.a; h ^= h >>> 12;
        h = h * 51 + p.a; h ^= h >>> 13; h = h * 53 + p.a; h ^= h >>> 14;
        h = h * 55 + p.a; h ^= h >>> 15; h = h * 57 + p.a; h ^= h >>> 3;
        return h;
    }

    static int throwingHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += throwing(new P(i, s));
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    public static void main(String[] args) throws Throwable {
        System.out.println("takenHost " + takenHost(50));
        System.out.println("madeHost " + madeHost(50));
        System.out.println("twoSitesHost " + twoSitesHost(50));
        System.out.println("referencedHost " + referencedHost(50));
        System.out.println("lookedUpHost " + lookedUpHost(50));
        System.out.println("onceHost " + onceHost(50));
        System.out.println("plainHost " + plainHost(50));
        System.out.println("recursiveHost " + recursiveHost(50));
        System.out.println("lambdaHost " + lambdaHost(50));
        System.out.println("selfHost " + selfHost(50));
        System.out.println("checkHost " + checkHost(50));
        System.out.println("initializedHost " + initializedHost(50));
        System.out.println("tableHost " + tableHost(50));
        System.out.println("builtHost " + builtHost(50));
        System.out.println("chainHost " + chainHost(50));
        System.out.println("throwingHost " + throwingHost(50));
        Node head = new Node();
        head.next = new Node();
        head.next.next = new Leaf();
        for (int i = 0; i < 3; i++) {
            System.out.println(head.visit(i));
        }
        failAt = 30;
        try {
            checkHost(50);
        } catch (IllegalStateException e) {
            e.printStackTrace();
        }
        try {
            throwingHost(50);
        } catch (ArithmeticException e) {
            e.printStackTrace();
        }
    }
}
