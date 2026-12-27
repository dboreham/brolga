/**
 * Paired performance-finding fixtures: for each kind, one method where the optimization applies
 * and one where it does not. A trailing "perf:" comment lists the findings its line must
 * produce; every other line must produce none.
 */
public class PerfPairs {
    interface Shape { int area(); }
    interface Valued { int value(); }

    static final class Sq implements Shape {
        final int s;
        Sq(int s) { this.s = s; }
        public int area() { return s * s; }
    }

    static final class Rect implements Shape {
        final int w;
        final int h;
        Rect(int w, int h) { this.w = w; this.h = h; }
        public int area() { return w * h; }
    }

    static final class Only implements Valued {
        final int v;
        Only(int v) { this.v = v; }
        public int value() { return v; }
    }

    static final class Pair {
        final int a;
        final int b;
        Pair(int a, int b) { this.a = a; this.b = b; }
    }

    static final class Box {
        int v;
        Box(int v) { this.v = v; }
    }

    // Initialized before main: its initializer only stores a constant.
    static final class Fixed {
        static int count = 1;
    }

    // Initialized at first use, by a guard that may run code.
    static final class Tally {
        static int count = Integer.parseInt("1");
    }

    static Pair sink;
    static java.util.function.IntUnaryOperator kept;

    // A class initializer runs once, so nothing in it is reported.
    static final Box ORIGIN = new Box(0);
    static final String LABEL = String.format("%d", 7);

    static int allocOptimized(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            Pair p = new Pair(i, i + 1);
            t += p.a + p.b;
        }
        return t;
    }

    static int allocMissed(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            Pair p = new Pair(i, i + 1); // perf: AllocationEscapes
            sink = p;
            t += p.a;
        }
        return t;
    }

    static int dispatchOptimized(Valued[] vs) {
        int t = 0;
        for (Valued v : vs) {
            t += v.value(); // perf: CallNotInlined
        }
        return t;
    }

    static int dispatchMissed(Shape[] shapes) {
        int t = 0;
        for (Shape s : shapes) {
            t += s.area(); // perf: CallNotDevirtualized InterfaceCall
        }
        return t;
    }

    static int small(int x) {
        return x + 1;
    }

    static int guarded(int x) {
        try {
            return 100 / x;
        } catch (ArithmeticException e) {
            return 0;
        }
    }

    static int inlineOptimized(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += small(i);
        }
        return t;
    }

    static int inlineMissed(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += guarded(i); // perf: CallNotInlined
        }
        return t;
    }

    // Small enough to inline, and large enough that fifteen copies do not fit in one caller's
    // budget.
    static int mix(int x) {
        int a = x * 31 + 7;
        a ^= a >>> 3;
        a = a * 17 + 5;
        a ^= a >>> 5;
        a = a * 13 + 3;
        a ^= a >>> 7;
        a = a * 11 + 1;
        return a ^ (a >>> 9);
    }

    // The calls in the outer loop come first in block order, but the call in the inner loop runs
    // most often, so it is inlined first. Once the outer copies fill the budget, the room left is
    // less than one more copy, whatever `mix`'s size, so the last outer calls are refused.
    static int inlineDeepestFirst(int n) {
        int t = 0;
        for (int r = 0; r < 2; r++) {
            t += mix(1) + mix(2) + mix(3) + mix(4) + mix(5);
            t += mix(6) + mix(7) + mix(8) + mix(9) + mix(10); // perf: CallNotInlined
            t += mix(11) + mix(12) + mix(13) + mix(14) + mix(15); // perf: CallNotInlined CallNotInlined CallNotInlined CallNotInlined CallNotInlined
            for (int i = 0; i < n; i++) {
                t += mix(i);
            }
        }
        return t;
    }

    static final class Negative extends RuntimeException {
        Negative(String message) {
            super(message);
        }
    }

    static int checkedOwn(int x) {
        if (x < 0) {
            throw new Negative("negative");
        }
        return x;
    }

    // The inlined exception allocation escapes into its superclass constructor before it is
    // thrown; a thrown allocation is not reported.
    static int throwOwnOptimized(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += checkedOwn(i);
        }
        return t;
    }

    static int checked(int x) {
        if (x < 0) {
            throw new IllegalArgumentException("negative");
        }
        return x * 2;
    }

    static int throwOptimized(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += checked(i);
        }
        return t;
    }

    static int throwMissed(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            try {
                t += checked(i); // perf: CallNotInlined
            } catch (IllegalArgumentException e) {
                t--;
            }
        }
        return t;
    }

    static int fail(int x) {
        throw new IllegalStateException("fail");
    }

    static int neverReturns(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += i > n ? fail(i) : i; // perf: CallNotInlined
        }
        return t;
    }

    static int nullOptimized(Box b, int n) {
        int t = b.v;
        for (int i = 0; i < n; i++) {
            t += b.v;
        }
        return t;
    }

    static int nullMissed(Box b, int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += b.v; // perf: NullCheckInLoop
        }
        return t;
    }

    static int loadOptimized(Box b, int n) {
        int t = b.v;
        for (int i = 0; i < n; i++) {
            b.v = i;
            t += b.v * b.v;
        }
        return t;
    }

    static int loadMissed(Box b, Box other, int n) {
        int t = b.v + other.v;
        for (int i = 0; i < n; i++) {
            other.v = i;
            t += b.v; // perf: RepeatedLoad
        }
        return t;
    }

    static int initOptimized(Box b, int n) {
        int t = b.v;
        for (int i = 0; i < n; i++) {
            t += Fixed.count;
            t -= b.v;
        }
        return t;
    }

    static int initMissed(Box b, int n) {
        int t = b.v;
        for (int i = 0; i < n; i++) {
            // Not in the first iteration, which therefore leaves the guard in the loop.
            if (i > 0) {
                t += Tally.count;
            }
            t -= b.v; // perf: RepeatedLoad
        }
        return t;
    }

    static int boundsOptimized(int[] a) {
        if (a.length == 0) {
            return 0;
        }
        int t = 0;
        for (int i = 0; i < a.length; i++) {
            t += a[i];
        }
        return t;
    }

    static int boundsMissed(int[] a, int n) {
        if (a.length == 0) {
            return 0;
        }
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += a[i]; // perf: BoundsCheckInLoop
            if (t < 0) {
                n--;
            }
        }
        return t;
    }

    /** The bound does not change, so it is held against the length once, before the loop. */
    static int boundsTestedBefore(int[] a, int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += a[i];
        }
        return t;
    }

    static Object[] storeOptimized(Object v, int n) {
        Object[] dst = new Object[n];
        for (int i = 0; i < dst.length; i++) {
            dst[i] = v;
        }
        return dst;
    }

    static void storeMissed(Object[] dst, Object v) {
        if (dst.length == 0) {
            return;
        }
        for (int i = 0; i < dst.length; i++) {
            dst[i] = v; // perf: StoreCheckInLoop
        }
    }

    static int castOptimized(Object[] xs) {
        int t = 0;
        for (Object o : xs) {
            if (o instanceof Box) {
                t += ((Box) o).v;
            }
        }
        return t;
    }

    static int castMissed(Object[] xs) {
        int t = 0;
        for (Object o : xs) {
            t += ((Box) o).v; // perf: CastInLoop
        }
        return t;
    }

    static int typeCheckOptimized(int n) {
        Sq q = new Sq(n);
        boolean shape = q instanceof Shape;
        return q.s + (shape ? 1 : 0);
    }

    static int typeCheckMissed(Object[] xs) {
        int t = 0;
        for (Object o : xs) {
            if (o instanceof Shape) { // perf: InterfaceTypeCheck
                t++;
            }
        }
        return t;
    }

    static int lambdaOptimized(int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            java.util.function.IntUnaryOperator f = x -> x + 1;
            t = f.applyAsInt(t);
        }
        return t;
    }

    // A lambda that captures nothing is one shared object, even when stored, so no finding.
    static void lambdaStored() {
        kept = x -> x * 2;
    }

    static int boxing(int n) {
        Integer boxed = n; // perf: Boxing
        return boxed + 1;
    }

    // A constant inside the box cache never allocates, so there is nothing to report. The
    // documented ranges are -128 to 127, and 0 to 127 for Character.
    static long cachedConstants() {
        Integer i = 127;
        Integer j = -128;
        Long l = 100L;
        Long m = -128L;
        Short s = (short) 5;
        Character c = 'a';
        Character d = '\u007f';
        return i + j + l + m + s + c + d;
    }

    // One past either end of the range, a constant is boxed like any other value.
    static long uncachedConstants() {
        Integer i = 128; // perf: Boxing
        Integer j = -129; // perf: Boxing
        Long l = 128L; // perf: Boxing
        Long m = -129L; // perf: Boxing
        Short s = (short) 128; // perf: Boxing
        Character c = '\u0080'; // perf: Boxing
        return i + j + l + m + s + c;
    }

    // Float and Double have no cache.
    static double floatingConstants() {
        Float f = 1.0f; // perf: Boxing
        Double d = 0.0; // perf: Boxing
        return f + d;
    }

    static boolean regex(String s, String pattern) {
        return s.matches(pattern); // perf: RegexCompiledPerCall
    }

    static boolean constantRegex(String s) {
        return s.matches("a+b");
    }

    static int splitOnChar(String s) {
        return s.split(",").length;
    }

    static int splitOnPattern(String s) {
        return s.split(", ").length;
    }

    static String format(int n) {
        return String.format("%d", n); // perf: FormatParsedPerCall Boxing
    }

    static int helper(int[] a, int n) {
        int t = 0;
        for (int i = 0; i < n; i++) {
            t += a[i]; // perf: BoundsCheckInLoop NullCheckInLoop
            if (t < 0) {
                n--;
            }
        }
        return t;
    }

    static int twoHelpers(int[] a) {
        return helper(a, 3) + helper(a, 4);
    }

    static Box made;

    // Returned from its own body and stored in a static where inlined: one finding.
    static Box make(int v) {
        return new Box(v); // perf: AllocationEscapes
    }

    static void keepMade(int n) {
        for (int i = 0; i < n; i++) {
            made = make(i);
        }
    }

    public static void main(String[] args) {
        int n = args.length + 4;
        Shape[] shapes = {new Sq(2), new Rect(2, 3)}; // perf: AllocationEscapes AllocationEscapes
        Valued[] vs = {new Only(5)}; // perf: AllocationEscapes
        Object[] objs = {new Box(1), new Box(2)}; // perf: AllocationEscapes AllocationEscapes
        Box box = new Box(3); // perf: AllocationEscapes
        int[] ints = {1, 2, 3, 4, 5};
        int t = allocOptimized(n) + allocMissed(n);
        t += dispatchOptimized(vs) + dispatchMissed(shapes);
        t += inlineOptimized(n) + inlineMissed(n);
        t += inlineDeepestFirst(n);
        t += throwOptimized(n) + throwMissed(n) + neverReturns(n) + throwOwnOptimized(n);
        t += nullOptimized(box, n) + nullMissed(args.length > 9 ? null : box, n);
        t += boundsOptimized(ints) + boundsMissed(ints, n) + boundsTestedBefore(ints, n);
        t += loadOptimized(box, n) + loadMissed(box, box, n);
        t += initOptimized(box, n) + initMissed(box, n);
        storeMissed(storeOptimized(box, n), box);
        t += castOptimized(objs) + castMissed(objs);
        t += typeCheckOptimized(n) + typeCheckMissed(objs);
        t += lambdaOptimized(n);
        lambdaStored();
        t += (int) (cachedConstants() + uncachedConstants() + (long) floatingConstants());
        t += boxing(n) + (regex("aab", "a+b") ? 1 : 0) + (constantRegex("aab") ? 1 : 0) + format(n).length();
        t += splitOnChar("a,b") + splitOnPattern("a, b");
        t += twoHelpers(ints);
        keepMade(n);
        t += made.v;
        t += ORIGIN.v + LABEL.length();
        System.out.println(t + kept.applyAsInt(1) + sink.b); // perf: InterfaceCall
    }
}
