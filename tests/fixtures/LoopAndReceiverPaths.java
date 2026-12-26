/** Checks and initializers on paths that a loop's first iteration, or one branch, does not take. */
public class LoopAndReceiverPaths {
    static class Box { int one() { return 1; } }
    static class Lazy {
        static int value = announce();
        static int announce() { System.out.println("initialized"); return 7; }
    }
    static class Broken {
        static int value = fail();
        static int fail() { throw new IllegalStateException(); }
    }
    static int receiver(Box b, boolean first) {
        int sum = 0;
        try { if (first) sum += b.one(); }
        catch (NullPointerException e) { sum += 10; }
        try { sum += b.one(); }
        catch (NullPointerException e) { sum += 100; }
        return sum;
    }
    static int loop(Box b, int n) {
        int sum = 0;
        synchronized (LoopAndReceiverPaths.class) {
            for (int i = 0; i < n; i++) {
                try {
                    if (i == 0) continue;
                    if (i == 3) break;
                    sum += b.one() + Lazy.value;
                } catch (NullPointerException e) { sum += 100; b = new Box(); }
            }
        }
        return sum;
    }
    static void broken() {
        for (int i = 0; i < 3; i++) {
            try { if (i != 0) System.out.println(Broken.value); }
            catch (Throwable e) { System.out.println(e.getClass().getSimpleName()); }
        }
    }
    public static void main(String[] args) {
        for (Box b : new Box[] {null, new Box()}) {
            System.out.println(receiver(b, false));
            System.out.println(receiver(b, true));
            for (int n : new int[] {0, 1, 2, 5}) System.out.println(loop(b, n));
        }
        broken();
    }
}
