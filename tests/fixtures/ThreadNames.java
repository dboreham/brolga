import java.util.concurrent.ThreadFactory;

/** The names a builder and its factories give, and what a factory keeps of its builder. */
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
        System.out.println(label + " counter at the top: " + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(b.unstarted(NOTHING)) + name(f.newThread(NOTHING)));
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

    static void kept() {
        Thread.UncaughtExceptionHandler first = (t, e) -> { }, second = (t, e) -> { };
        for (boolean daemon : new boolean[] {true, false}) {
            Thread.Builder.OfPlatform b = Thread.ofPlatform().name("k", 0).daemon(daemon).priority(3).uncaughtExceptionHandler(first);
            ThreadFactory f = b.factory();
            b.name("changed").daemon(!daemon).priority(8).uncaughtExceptionHandler(second);
            Thread made = f.newThread(NOTHING), direct = b.unstarted(NOTHING);
            System.out.println("factory " + name(made) + made.isDaemon() + " " + made.getPriority() + " " + (made.getUncaughtExceptionHandler() == first));
            System.out.println("builder " + name(direct) + direct.isDaemon() + " " + direct.getPriority() + " " + (direct.getUncaughtExceptionHandler() == second));
        }
        ThreadLocal<String> local = new InheritableThreadLocal<>();
        local.set("parent");
        for (boolean inherit : new boolean[] {true, false}) {
            for (Thread.Builder b : new Thread.Builder[] {Thread.ofPlatform(), Thread.ofVirtual()}) {
                b.inheritInheritableThreadLocals(inherit);
                ThreadFactory f = b.factory();
                b.inheritInheritableThreadLocals(!inherit);
                Thread made = f.newThread(() -> System.out.println("inherited " + local.get()));
                made.start();
                try {
                    made.join();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
        }
        ThreadFactory shared = Thread.ofVirtual().name("shared-", 0).factory();
        java.util.List<Thread> makers = new java.util.ArrayList<>();
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (int i = 0; i < 4; i++) {
            makers.add(Thread.ofPlatform().start(() -> {
                for (int k = 0; k < 5; k++) {
                    String made = shared.newThread(NOTHING).getName();
                    synchronized (names) {
                        names.add(made);
                    }
                    Thread.yield();
                }
            }));
        }
        for (Thread maker : makers) {
            try {
                maker.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        System.out.println("shared " + names.size() + " " + names);
    }

    public static void main(String[] args) {
        both("platform", Thread::ofPlatform);
        both("virtual", Thread::ofVirtual);
        kept();
    }
}
