import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * ExecutorService.close: which methods of a program's executor it calls, with which arguments and
 * how often, and the interrupt status around it. Each script word answers one call:
 * T/F answer true/false, I throws InterruptedException, X throws a runtime exception, E throws
 * an Error, K answers false and sets the interrupt flag, k answers true and sets it.
 */
public class ExecutorClose {
    static final class Scripted implements ExecutorService {
        final ArrayDeque<String> terminated, await;
        String shutdown = "T", shutdownNow = "T";
        int calls;

        Scripted(String terminated, String await) {
            this.terminated = words(terminated);
            this.await = words(await);
        }

        static ArrayDeque<String> words(String s) {
            return new ArrayDeque<>(Arrays.asList(s.split(" ")));
        }

        void log(String s) {
            System.out.println("    " + s + (Thread.currentThread().isInterrupted() ? " [flag]" : ""));
            if (++calls > 14) {
                throw new AssertionError("too many calls");
            }
        }

        boolean answer(String word) throws InterruptedException {
            switch (word) {
                case "T": return true;
                case "F": return false;
                case "I": throw new InterruptedException("from await");
                case "X": throw new IllegalStateException("boom");
                case "E": throw new LinkageError("error");
                case "K": Thread.currentThread().interrupt(); return false;
                case "k": Thread.currentThread().interrupt(); return true;
                default: throw new AssertionError(word);
            }
        }

        boolean quiet(String word) {
            try {
                return answer(word);
            } catch (InterruptedException e) {
                throw sneaky(e);
            }
        }

        @SuppressWarnings("unchecked")
        static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T {
            throw (T) t;
        }

        public void shutdown() {
            log("shutdown");
            quiet(shutdown);
        }

        public List<Runnable> shutdownNow() {
            log("shutdownNow");
            quiet(shutdownNow);
            return List.of();
        }

        public boolean isShutdown() {
            log("isShutdown");
            return false;
        }

        public boolean isTerminated() {
            log("isTerminated");
            return quiet(terminated.size() > 1 ? terminated.poll() : terminated.peek());
        }

        public boolean awaitTermination(long t, TimeUnit u) throws InterruptedException {
            log("awaitTermination " + t + " " + u);
            return answer(await.size() > 1 ? await.poll() : await.peek());
        }

        public <T> Future<T> submit(Callable<T> c) { return null; }
        public <T> Future<T> submit(Runnable r, T t) { return null; }
        public Future<?> submit(Runnable r) { return null; }
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> t) { return null; }
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> t, long a, TimeUnit u) { return null; }
        public <T> T invokeAny(Collection<? extends Callable<T>> t) { return null; }
        public <T> T invokeAny(Collection<? extends Callable<T>> t, long a, TimeUnit u) { return null; }
        public void execute(Runnable r) { }
    }

    static void run(String label, boolean flag, Scripted s) {
        System.out.println(label + (flag ? " (interrupted before)" : ""));
        if (flag) {
            Thread.currentThread().interrupt();
        }
        try {
            s.close();
            System.out.println("  returned, flag " + Thread.interrupted());
        } catch (Throwable t) {
            System.out.println("  threw " + t.getClass().getName() + " " + t.getMessage() + ", flag " + Thread.interrupted()
                    + " suppressed " + Arrays.toString(t.getSuppressed()));
        }
    }

    static Scripted s(String terminated, String await) {
        return new Scripted(terminated, await);
    }

    public static void main(String[] args) {
        run("already terminated", false, s("T", "T"));
        run("already terminated", true, s("T", "T"));
        run("first wait", false, s("F T", "T"));
        run("several waits", false, s("F F F T", "F F T"));
        run("await true, isTerminated stays false", false, s("F F F F T", "T"));
        run("await false, isTerminated turns true", false, s("F T", "F F F T"));
        run("terminated by shutdown", false, s("F T", "F T"));
        run("flag before, await ignores it", true, s("F F F T", "F F T"));
        run("flag before, await throws", true, s("F F F T", "I F T"));
        run("interrupt in a wait", false, s("F F F F T", "I F T"));
        run("interrupt in the second wait", false, s("F F F F T", "F I F T"));
        run("two interrupts", false, s("F F F F F T", "I I F T"));
        run("interrupt, then terminated", false, s("F T", "I T"));
        run("interrupt, isTerminated already true", false, s("F T", "I I T"));
        run("await sets the flag, answers false", false, s("F F F T", "K F T"));
        run("await sets the flag, answers true", false, s("F T", "k"));
        Scripted x = s("X", "T");
        run("isTerminated throws", false, x);
        run("isTerminated throws later", false, s("F X", "F T"));
        run("isTerminated throws after interrupt", false, s("F F X", "I F T"));
        x = s("F T", "T");
        x.shutdown = "X";
        run("shutdown throws", false, x);
        x = s("F T", "T");
        x.shutdown = "I";
        run("shutdown throws InterruptedException", false, x);
        run("await throws", false, s("F", "X"));
        run("await throws", true, s("F", "X"));
        run("await throws after interrupt", false, s("F", "I X"));
        run("await Error after interrupt", false, s("F", "I E"));
        x = s("F F F T", "I F T");
        x.shutdownNow = "X";
        run("shutdownNow throws", false, x);
        x = s("F F F T", "I I F T");
        x.shutdownNow = "X";
        run("shutdownNow throws once, second interrupt", false, x);
    }
}
