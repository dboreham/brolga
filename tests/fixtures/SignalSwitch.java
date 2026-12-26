import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * A shutdown hook is registered and the program starts no thread. A signal arrives once the
 * program prints {@code ready}, and the program's {@code main} keeps running beside the hook, as
 * the {@code Runtime.addShutdownHook} documentation describes. {@code MODE} picks where
 * {@code main} is when the signal comes.
 */
public class SignalSwitch {
    static volatile Arena closing;

    /**
     * Reads a segment until the hook closes its arena, so the loop ends with the exception of the
     * first read after that. The loop's first iteration is peeled, and only a switch at the
     * loop's poll keeps what that iteration loaded from standing for the later ones.
     */
    static void readUntilClosed(MemorySegment segment) {
        ready();
        shared.inLoop = true;
        for (int i = 0; ; i++) {
            counter += segment.get(ValueLayout.JAVA_INT, (i & 7) * 4L);
        }
    }

    static final class Shared {
        int value;
        volatile boolean inLoop;
        volatile boolean done;
        volatile boolean ack;

        /**
         * Spins until the hook says it is done. Every load here reads `this`, which is never
         * null, so only a switch at the loop's poll keeps a load of `value` from being reused
         * or `done` from leaving the loop.
         */
        void spin() {
            ready();
            int before = value;
            inLoop = true;
            while (!done) {
            }
            int after = value;
            System.out.println("main " + before + " " + after);
            ack = true;
        }

        /**
         * Spins with an array that only this frame holds, live across the loop's poll, while the
         * hook allocates enough to collect many times over.
         */
        void keep() {
            int[] kept = new int[1000];
            for (int i = 0; i < kept.length; i++) {
                kept[i] = i;
            }
            ready();
            inLoop = true;
            while (!done) {
            }
            long sum = 0;
            for (int v : kept) {
                sum += v;
            }
            System.out.println("main " + sum);
            ack = true;
        }
    }

    /** Counts up for ever. A stream calls it from a library loop that holds no poll of its own. */
    static final class Gen implements java.util.function.IntSupplier {
        int n;

        @Override
        public int getAsInt() {
            return ++n;
        }
    }

    static volatile int counter;

    /** Program code that a stream's callback calls, inlined until the callback has no op left. */
    static int step() {
        return ++counter;
    }

    static int step(int x) {
        return x + 1;
    }

    static final Shared shared = new Shared();
    static final Object lock = new Object();
    static boolean woke;
    static boolean released;
    static volatile boolean hookStarted;

    public static void main(String[] args) throws InterruptedException {
        String mode = System.getenv("MODE");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> hook(mode)));
        switch (mode) {
            // `main` spins in a loop of its own when the signal comes. The hook writes a field
            // that `main` read before, and `main` must read the new value after the loop.
            case "hookWrite" -> shared.spin();
            // `main` reads a segment in a loop when the signal comes, and the hook closes the
            // arena.
            case "hookClose" -> {
                closing = Arena.ofShared();
                try {
                    readUntilClosed(closing.allocate(ValueLayout.JAVA_INT, 8));
                } catch (IllegalStateException e) {
                    System.out.println("main saw closed");
                }
                shared.ack = true;
            }
            // As `hookWrite`, with an array whose only root is `main`'s frame at the poll.
            case "rootAcrossPoll" -> shared.keep();
            // `main` spins inside a stream that never ends. The only program code in the cycle
            // is the supplier the library calls.
            case "generate" -> {
                ready();
                System.out.println(java.util.stream.IntStream.generate(new Gen()).sum());
            }
            // As `generate`, with callbacks that the optimizer inlines until nothing of the
            // callback's own frame is left: only the methods it calls, or only its return.
            case "generateStatic" -> {
                ready();
                System.out.println(java.util.stream.IntStream.generate(() -> step()).sum());
            }
            case "iterateStatic" -> {
                ready();
                java.util.stream.IntStream.iterate(0, x -> step()).forEach(x -> {});
            }
            case "iterateArgument" -> {
                ready();
                java.util.stream.IntStream.iterate(0, x -> step(x)).forEach(x -> {});
            }
            case "iterateIdentity" -> {
                ready();
                java.util.stream.IntStream.iterate(0, x -> x).forEach(x -> {});
            }
            // `main` sleeps when the signal comes, and wakes once the hook waits for it.
            case "sleeping" -> {
                ready();
                while (!hookStarted) {
                    Thread.sleep(50);
                }
                System.out.println("main woke");
                wake();
            }
            // `main` waits, with a time limit, for the hook to let it go on.
            case "waiting" -> {
                boolean was;
                synchronized (lock) {
                    ready();
                    long end = System.nanoTime() + 60_000_000_000L;
                    while (!released && System.nanoTime() < end) {
                        lock.wait(1000);
                    }
                    was = released;
                }
                System.out.println("main released " + was);
                wake();
            }
            default -> throw new IllegalArgumentException("mode");
        }
    }

    static void hook(String mode) {
        switch (mode) {
            case "hookWrite" -> {
                Shared s = shared;
                while (!s.inLoop) {
                    Thread.onSpinWait();
                }
                s.value = 42;
                // Printed before `done` lets `main` go on, so the order is the JVM's too.
                System.out.println("hook wrote");
                s.done = true;
                // `main` runs at each of this loop's polls, and sees `done` at its own next one.
                // A build that keeps the value `main` loaded before its loop never does.
                long giveUp = System.nanoTime() + 10_000_000_000L;
                while (!s.ack) {
                    if (System.nanoTime() > giveUp) {
                        System.out.println("main never saw done");
                        Runtime.getRuntime().halt(3);
                    }
                    Thread.onSpinWait();
                }
                System.out.println("hook end");
            }
            case "hookClose" -> {
                Shared s = shared;
                while (!s.inLoop) {
                    Thread.onSpinWait();
                }
                // Printed before the close lets `main` leave its loop, so the order is the JVM's.
                System.out.println("hook closes");
                closing.close();
                long giveUp = System.nanoTime() + 10_000_000_000L;
                while (!s.ack) {
                    if (System.nanoTime() > giveUp) {
                        System.out.println("main never saw closed");
                        Runtime.getRuntime().halt(3);
                    }
                    Thread.onSpinWait();
                }
                System.out.println("hook end");
            }
            case "rootAcrossPoll" -> {
                Shared s = shared;
                while (!s.inLoop) {
                    Thread.onSpinWait();
                }
                Object[] junk = new Object[256];
                for (int i = 0; i < 20_000; i++) {
                    junk[i & 255] = new int[64];
                }
                System.out.println("hook allocated");
                s.done = true;
                while (!s.ack) {
                    Thread.onSpinWait();
                }
                System.out.println("hook end");
            }
            case "generate", "generateStatic", "iterateStatic", "iterateArgument", "iterateIdentity" ->
                System.out.println("hook");
            case "sleeping" -> {
                System.out.println("hook start");
                hookStarted = true;
                awaitMain();
                System.out.println("hook end");
            }
            case "waiting" -> {
                System.out.println("hook start");
                synchronized (lock) {
                    released = true;
                    lock.notifyAll();
                }
                awaitMain();
                System.out.println("hook end");
            }
            default -> throw new IllegalArgumentException("mode");
        }
    }

    static void wake() {
        synchronized (lock) {
            woke = true;
            lock.notifyAll();
        }
    }

    static void awaitMain() {
        synchronized (lock) {
            while (!woke) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    static void ready() {
        System.out.println("ready");
        System.out.flush();
    }
}
