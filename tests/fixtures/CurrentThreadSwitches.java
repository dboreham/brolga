import java.util.concurrent.locks.ReentrantLock;

/**
 * Who the running thread is, asked from frames that stay live while other threads run: after a
 * yield, a sleep and a join, after other threads ended, on platform and
 * virtual threads, in class initialization and in two shutdown hooks that take turns. Each
 * worker checks its own lock ownership and {@code ThreadLocal} values. Threads run one at a
 * time on a turn, so the output is the same on a JVM.
 */
public class CurrentThreadSwitches {
    static final Object turns = new Object();
    static int turn;
    static final ReentrantLock lock = new ReentrantLock();
    static final ThreadLocal<String> name = ThreadLocal.withInitial(() -> Thread.currentThread().getName());
    static final InheritableThreadLocal<String> parent = new InheritableThreadLocal<>();

    static final class Lazy {
        static final String BY = Thread.currentThread().getName();

        static String by() {
            return BY;
        }
    }

    /** Waits for turn {@code mine} of {@code of}, then runs {@code body} and passes the turn on. */
    static void inTurn(int mine, int of, Runnable body) {
        synchronized (turns) {
            while (turn % of != mine) {
                try {
                    turns.wait();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            body.run();
            turn++;
            turns.notifyAll();
        }
    }

    static void work(int id, int of, StringBuilder out) {
        Thread self = Thread.currentThread();
        out.append(self.getName()).append(" inherited ").append(parent.get());
        name.set("value of " + id);
        for (int round = 0; round < 4; round++) {
            int now = round;
            inTurn(id, of, () -> {
                lock.lock();
                Thread.yield();
                out.append(' ').append(now)
                        .append(' ').append(Thread.currentThread() == self)
                        .append(' ').append(lock.isHeldByCurrentThread())
                        .append(' ').append(name.get());
                lock.unlock();
            });
            Thread.yield();
            out.append(' ').append(Thread.currentThread() == self)
                    .append(' ').append(lock.isHeldByCurrentThread())
                    .append(' ').append(name.get());
        }
        out.append(" initialized by some thread ").append(Lazy.by() != null);
    }

    static void hook(int id, StringBuilder out) {
        Thread self = Thread.currentThread();
        for (int round = 0; round < 3; round++) {
            int now = round;
            inTurn(id, 2, () -> {
                out.setLength(0);
                out.append(self.getName()).append(' ').append(now)
                        .append(' ').append(Thread.currentThread().getName())
                        .append(' ').append(name.get());
                System.out.println(out);
            });
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] hooks = new Thread[2];
        for (int i = 0; i < 2; i++) {
            int id = i;
            hooks[i] = new Thread(() -> hook(id, new StringBuilder()), "hook-" + i);
        }
        parent.set("from main");
        StringBuilder[] out = new StringBuilder[4];
        Thread[] workers = new Thread[4];
        for (int i = 0; i < workers.length; i++) {
            int id = i;
            out[i] = new StringBuilder();
            Runnable body = () -> work(id, workers.length, out[id]);
            workers[i] = i % 2 == 0
                    ? Thread.ofPlatform().name("platform-" + i).unstarted(body)
                    : Thread.ofVirtual().name("virtual-" + i).unstarted(body);
        }
        for (Thread worker : workers) {
            worker.start();
        }
        Thread.sleep(1);
        Thread main = Thread.currentThread();
        for (Thread worker : workers) {
            worker.join();
            System.out.println(Thread.currentThread() == main);
        }
        for (StringBuilder line : out) {
            System.out.println(line);
        }
        System.out.println(main.getName() + " " + name.get() + " " + Lazy.by().isEmpty());

        // Threads started after the others ended reuse their tasks' places.
        for (int i = 0; i < 3; i++) {
            Thread late = new Thread(() -> System.out.println(
                    Thread.currentThread().getName() + " " + name.get()), "late-" + i);
            late.start();
            late.join();
            System.out.println(Thread.currentThread().getName());
        }

        synchronized (turns) {
            turn = 0;
        }
        Runtime.getRuntime().addShutdownHook(hooks[0]);
        Runtime.getRuntime().addShutdownHook(hooks[1]);
        Thread exiting = new Thread(() -> System.exit(0), "exiting");
        exiting.start();
        exiting.join();
    }
}
