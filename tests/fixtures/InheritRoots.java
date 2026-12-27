/**
 * Inherited values stay alive through collections inside {@code childValue}, after the parent
 * removes its own, and as the new thread stores them.
 */
public class InheritRoots {
    static final InheritableThreadLocal<int[]> LOCAL = new InheritableThreadLocal<>() {
        protected int[] childValue(int[] value) {
            int[] copy = {value[0] + 1};
            System.gc();
            return copy;
        }
    };
    static final InheritableThreadLocal<int[]> SECOND = new InheritableThreadLocal<>() {
        protected int[] childValue(int[] value) {
            System.gc();
            return new int[]{value[0] + 1};
        }
    };
    static Thread child;
    public static void main(String[] args) throws Exception {
        LOCAL.set(new int[]{41});
        SECOND.set(new int[]{83});
        child = new Thread(() -> {
            System.gc();
            System.out.println(LOCAL.get()[0] + " " + SECOND.get()[0]);
        });
        LOCAL.remove();
        SECOND.remove();
        System.gc();
        child.start();
        child.join();
    }
}
