/**
 * A large method that returns a new object to each kind of use that a proof check can watch. A
 * build with the checks must take the same calls as a build without. A method named `*Host` has a
 * handler of its own, so it is never inlined and its calls can be read.
 */
public class SoleCallerChecks {
    interface Sum {
        int both();
    }

    record P(int a, int b) implements Sum {
        public int both() {
            return a ^ b;
        }

        private int hidden() {
            return a + b;
        }
    }

    static final class Held {
        final int sum;

        Held(P p) {
            sum = p.a + p.b;
        }
    }

    static int read(P p) {
        return p.a ^ p.b;
    }

    // The result goes to a small static method that reads it.
    static P forParam(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int paramHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forParam(i, s);
            s += read(r);
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to its own accessors.
    static P forAccessor(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int accessorHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forAccessor(i, s);
            s += r.a() ^ r.b();
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a small method called on it.
    static P forMethod(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int methodHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forMethod(i, s);
            s += r.both();
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a small private method called on it.
    static P forPrivate(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int privateHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forPrivate(i, s);
            s += r.hidden();
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a method called on it through its interface.
    static P forInterface(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int interfaceHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forInterface(i, s);
            Sum of = r;
            s += of.both();
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a small constructor that reads it.
    static P forConstructor(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int constructorHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forConstructor(i, s);
            s += new Held(r).sum;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a comparison with null.
    static P forCompare(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int compareHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forCompare(i, s);
            if (r != null) s += r.a;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a type test.
    static P forInstance(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int instanceHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forInstance(i, s);
            Object o = r;
            if (o instanceof P p) s += p.b;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result goes to a cast.
    static P forCast(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static int castHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = forCast(i, s);
            Object o = r;
            s += ((P) o).b;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    // The result comes out of a small wrapper.
    static P forWrapped(int a, int b) {
        int h = b;
        h = h * 31 + a; h ^= h >>> 3;
        h = h * 33 + a; h ^= h >>> 4;
        h = h * 35 + a; h ^= h >>> 5;
        h = h * 37 + a; h ^= h >>> 6;
        h = h * 39 + a; h ^= h >>> 7;
        h = h * 41 + a; h ^= h >>> 8;
        h = h * 43 + a; h ^= h >>> 9;
        h = h * 45 + a; h ^= h >>> 10;
        h = h * 47 + a; h ^= h >>> 11;
        h = h * 49 + a; h ^= h >>> 12;
        h = h * 51 + a; h ^= h >>> 13;
        h = h * 53 + a; h ^= h >>> 14;
        h = h * 55 + a; h ^= h >>> 15;
        return new P(h, a);
    }

    static P wrap(int a, int b) {
        return forWrapped(a, b);
    }

    static int wrappedHost(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) {
            P r = wrap(i, s);
            s += r.a ^ r.b;
        }
        try {
            return Math.addExact(s, 0);
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    public static void main(String[] args) {
        System.out.println("paramHost " + paramHost(50));
        System.out.println("accessorHost " + accessorHost(50));
        System.out.println("methodHost " + methodHost(50));
        System.out.println("privateHost " + privateHost(50));
        System.out.println("interfaceHost " + interfaceHost(50));
        System.out.println("constructorHost " + constructorHost(50));
        System.out.println("compareHost " + compareHost(50));
        System.out.println("instanceHost " + instanceHost(50));
        System.out.println("castHost " + castHost(50));
        System.out.println("wrappedHost " + wrappedHost(50));
    }
}
