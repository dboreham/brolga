import static java.lang.foreign.ValueLayout.JAVA_INT;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Loops whose first iteration the optimizer peels, with everything that could make a fact from
 * that iteration stale in a later one, and loops it leaves alone. A loop is peeled for the class
 * initialization guard it holds, which a read of {@code Lazy.zero} or of a layout gives it.
 */
public class PeeledLoops {
    static final class Box {
        int[] values;
        int step = 1;
        boolean stop;
    }

    static final class Lazy {
        static int zero = Integer.parseInt("0");
    }

    static volatile boolean go;
    static volatile boolean done;
    static int sum;
    static int rounds;

    /**
     * Yields until the thread waiting for {@code go} has done its part. A loop calls it through
     * the interface, so the waiting loop is not one of its own and it stays innermost.
     */
    static Runnable letTheOtherRun =
            () -> {
                go = true;
                while (!done) {
                    Thread.yield();
                }
            };

    // A segment closed while the loop reads it.

    static void closedByBody(Arena arena, MemorySegment s, int n, int at) {
        for (int i = 0; i < n; i++) {
            if (i == at) {
                arena.close();
            }
            sum += s.get(JAVA_INT, i * 4L);
            rounds++;
        }
    }

    static void maybeClose(Arena arena, int i, int at) {
        if (i == at) {
            arena.close();
        }
    }

    static void closedByCallee(Arena arena, MemorySegment s, int n, int at) {
        for (int i = 0; i < n; i++) {
            sum += s.get(JAVA_INT, i * 4L);
            maybeClose(arena, i, at);
            rounds++;
        }
    }

    /** Of what the loop's later iterations load, only the close writes anything. */
    static int closedBetweenReads(Arena arena, MemorySegment s, int n, int at) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += s.get(JAVA_INT, i * 4L);
            maybeClose(arena, i, at);
        }
        return total;
    }

    static void readers(int n) {
        for (int at : new int[] {0, 1, n - 1, n}) {
            Arena arena = Arena.ofConfined();
            MemorySegment s = arena.allocate(JAVA_INT, 8);
            for (int i = 0; i < 8; i++) {
                s.setAtIndex(JAVA_INT, i, 10 + i);
            }
            try {
                System.out.println("read " + n + " " + closedBetweenReads(arena, s, n, at));
                if (arena.scope().isAlive()) {
                    arena.close();
                }
            } catch (IllegalStateException e) {
                System.out.println("read " + n + " closed at " + at);
            }
        }
    }

    static void closedAtYield(MemorySegment s, int n, int at) {
        for (int i = 0; i < n; i++) {
            if (i == at) {
                letTheOtherRun.run();
            }
            s.set(JAVA_INT, i * 4L, i);
            sum += s.get(JAVA_INT, i * 4L);
            rounds++;
        }
    }

    static void closers(int n, int at) throws InterruptedException {
        for (int closer = 0; closer < 3; closer++) {
            Arena arena = closer == 2 ? Arena.ofShared() : Arena.ofConfined();
            MemorySegment s = arena.allocate(JAVA_INT, 8);
            for (int i = 0; i < 8; i++) {
                s.setAtIndex(JAVA_INT, i, 10 + i);
            }
            sum = 0;
            rounds = 0;
            String outcome = "open";
            Thread thread = null;
            if (closer == 2) {
                go = false;
                done = false;
                thread =
                        new Thread(
                                () -> {
                                    while (!go) {
                                        Thread.yield();
                                    }
                                    arena.close();
                                    done = true;
                                });
                thread.start();
            }
            try {
                switch (closer) {
                    case 0 -> closedByBody(arena, s, n, at);
                    case 1 -> closedByCallee(arena, s, n, at);
                    default -> closedAtYield(s, n, at);
                }
            } catch (IllegalStateException e) {
                outcome = "closed";
            }
            if (thread != null) {
                go = true;
                thread.join();
            } else if (arena.scope().isAlive()) {
                arena.close();
            }
            System.out.println(
                    "closer " + closer + " n " + n + " at " + at + ": " + outcome + " after "
                            + rounds + " sum " + sum);
        }
    }

    // A field replaced or written while the loop reads it.

    static void replace(Box box, int i, int at) {
        if (i == at) {
            box.values = new int[] {100, 200, 300, 400, 500, 600, 700, 800};
            box.step = 3;
        }
    }

    static int replacedByCallee(Box box, int n, int at) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += box.values[i] * box.step + Lazy.zero;
            replace(box, i, at);
        }
        return total;
    }

    static int replacedByBody(Box box, int n, int at) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += box.values[i] * box.step + Lazy.zero;
            if (i == at) {
                box.step = 5;
                box.values = new int[] {9, 8, 7, 6, 5, 4, 3, 2};
            }
        }
        return total;
    }

    static int stopped(Box box, int at) throws InterruptedException {
        go = false;
        done = false;
        Thread thread =
                new Thread(
                        () -> {
                            while (!go) {
                                Thread.yield();
                            }
                            box.stop = true;
                            done = true;
                        });
        thread.start();
        int i = 0;
        while (!box.stop && i < 8 + Lazy.zero) {
            if (i == at) {
                letTheOtherRun.run();
            }
            i++;
        }
        go = true;
        thread.join();
        return i;
    }

    // Exceptions, in the peeled iteration and after it.

    static void throwing(Box box, int n) {
        int last = -1;
        int i = 0;
        try {
            for (i = 0; i < n; i++) {
                last = i;
                box.values[i * 3] += box.step;
                sum += box.values[i * 3] / box.step + Lazy.zero;
            }
            System.out.println("ran " + i);
        } catch (RuntimeException e) {
            System.out.println(
                    e.getClass().getSimpleName() + " at line " + e.getStackTrace()[0].getLineNumber()
                            + " with i " + i + " last " + last);
        }
    }

    static int uncaught(Box box, int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += box.values[i] / box.step + Lazy.zero;
        }
        return total;
    }

    // Class initialization inside a loop.

    static final class Loud {
        static int value;

        static {
            System.out.println("Loud starts");
            value = 7;
        }
    }

    static final class Broken {
        static int value = 1;

        static {
            if (value == 1) {
                throw new UnsupportedOperationException("broken");
            }
        }
    }

    static int loud(int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += Loud.value;
        }
        return total;
    }

    static int broken(int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += Broken.value;
        }
        return total;
    }

    // Loop shapes.

    static int nested(Box box, int outer, int inner) {
        int total = 0;
        for (int r = 0; r < outer; r++) {
            for (int i = 0; i < inner; i++) {
                total += box.values[i] + r * box.step + Lazy.zero;
            }
        }
        return total;
    }

    static int twoLatches(Box box, int n) {
        int total = 0;
        int i = 0;
        while (i < n) {
            if (box.values[i] % 2 == 0) {
                i++;
                continue;
            }
            total += box.values[i] + Lazy.zero;
            i++;
        }
        return total;
    }

    static int locked(Box box, int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            synchronized (box) {
                total += box.values[i] + Lazy.zero;
            }
        }
        return total;
    }

    static int lastSeen(Box box, int n) {
        int last;
        int i = 0;
        do {
            last = box.values[i] + Lazy.zero;
            i++;
        } while (i < n);
        return last;
    }

    /** A counted loop over an array, whose index stays proven in bounds when it is peeled. */
    static int counted(int[] values) {
        int total = 0;
        for (int i = 0; i < values.length; i++) {
            total += values[i] + Lazy.zero;
        }
        return total;
    }

    /** Nothing to gain: no guard. */
    static int unguarded(int[] values) {
        int total = 0;
        for (int i = 0; i < values.length; i++) {
            total += values[i];
        }
        return total;
    }

    static int arithmetic(int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += i * i;
        }
        return total;
    }

    static Box box() {
        Box box = new Box();
        box.values = new int[] {1, 2, 3, 4, 5, 6, 7, 8};
        return box;
    }

    public static void main(String[] args) throws InterruptedException {
        int[] counts = {0, 1, 2, 5};
        for (int n : counts) {
            for (int at : new int[] {0, 1, n - 1}) {
                closers(n, at);
            }
        }
        closers(8, 7);
        readers(5);

        for (int n : counts) {
            for (int at : new int[] {0, 1, n - 1}) {
                System.out.println(
                        "replaced " + n + " at " + at + ": " + replacedByCallee(box(), n, at) + " "
                                + replacedByBody(box(), n, at));
            }
        }
        for (int at : new int[] {0, 1, 7}) {
            System.out.println("stopped at " + at + " after " + stopped(box(), at));
        }

        sum = 0;
        for (int n : new int[] {0, 1, 2, 3, 4}) {
            throwing(box(), n);
        }
        throwing(null, 0);
        throwing(null, 2);
        throwing(new Box(), 1);
        Box divides = box();
        divides.step = 0;
        throwing(divides, 2);
        System.out.println("sum " + sum);
        try {
            uncaught(divides, 3);
        } catch (ArithmeticException e) {
            System.out.println("divided at line " + e.getStackTrace()[0].getLineNumber());
        }

        System.out.println("loud " + loud(0));
        System.out.println("between");
        System.out.println("loud " + loud(1) + " " + loud(3));
        System.out.println("broken " + broken(0));
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                broken(2);
            } catch (Throwable e) {
                System.out.println(e.getClass().getSimpleName());
            }
        }

        for (int n : counts) {
            Box box = box();
            System.out.println(
                    "shapes " + n + ": " + nested(box, n, 8) + " " + nested(box, 3, n) + " "
                            + twoLatches(box, n) + " " + locked(box, n) + " " + arithmetic(n));
        }
        System.out.println("last " + lastSeen(box(), 1) + " " + lastSeen(box(), 5));
        System.out.println("counted " + counted(box().values) + " " + unguarded(box().values));
        System.exit(uncaught(box(), 2) == 3 ? 0 : 1);
    }
}
