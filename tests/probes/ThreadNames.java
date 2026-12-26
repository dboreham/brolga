import java.util.concurrent.ThreadFactory;

/** Which name each thread of a builder and of its factories takes on the JVM. */
public class ThreadNames {
    static String name(Thread t) { return "[" + t.getName() + "]"; }
    static final Runnable NOTHING = () -> { };

    static void both(String label, java.util.function.Supplier<Thread.Builder> make) {
        Thread.Builder b = make.get().name("p", 1);
        ThreadFactory f = b.factory();
        System.out.println(label + " factory after no thread: " + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(f.newThread(NOTHING)) + name(f.newThread(NOTHING)) + name(b.unstarted(NOTHING)));
        b = make.get().name("q", 5);
        String first = name(b.unstarted(NOTHING));
        ThreadFactory g = b.factory(), h = b.factory();
        System.out.println(label + " two factories after one thread: " + first + name(g.newThread(NOTHING)) + name(g.newThread(NOTHING)) + name(h.newThread(NOTHING)) + name(b.unstarted(NOTHING)));
        b = make.get().name("r", 1);
        f = b.factory();
        b.name("later");
        System.out.println(label + " builder renamed after factory: " + name(f.newThread(NOTHING)) + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)));
        b.name("again", 3);
        System.out.println(label + " prefix after a plain name: " + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(f.newThread(NOTHING)));
        b = make.get().name("top", Long.MAX_VALUE);
        f = b.factory();
        System.out.println(label + " counter at the top: " + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(f.newThread(NOTHING)) + name(f.newThread(NOTHING)));
        b = make.get().name("", 0);
        System.out.println(label + " empty prefix: " + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)));
        System.out.println(label + " no name: " + make.get().unstarted(NOTHING).getName().replaceAll("[0-9]+", "N") + " " + make.get().factory().newThread(NOTHING).getName().replaceAll("[0-9]+", "N"));
        for (int i = 0; i < 4; i++) {
            Thread.Builder c = make.get().name("kept", 7);
            try {
                switch (i) {
                    case 0 -> c.name(null);
                    case 1 -> c.name(null, 1);
                    case 2 -> c.name("x", -1);
                    default -> c.name(null, -1);
                }
                System.out.println("no exception");
            } catch (RuntimeException e) {
                System.out.println(label + " refused " + i + ": " + e.getClass().getName() + (e instanceof IllegalArgumentException ? " " + e.getMessage() : "") + ", then " + name(c.unstarted(NOTHING)));
            }
            c = make.get().name("kept", 7);
            try { c.unstarted(null); } catch (NullPointerException e) { System.out.println(label + " null task, then " + name(c.unstarted(NOTHING))); }
            ThreadFactory k = c.factory();
            try { k.newThread(null); } catch (NullPointerException e) { System.out.println(label + " null task for the factory, then " + name(k.newThread(NOTHING))); }
        }
    }

    public static void main(String[] args) {
        both("platform", Thread::ofPlatform);
        both("virtual", Thread::ofVirtual);
    }
}
