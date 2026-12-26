import java.lang.ref.WeakReference;
import java.util.concurrent.*;

/** When a FutureTask stops holding its callable. */
public class CallableReleaseProbe {
    static WeakReference<Object> ref;

    static boolean gone() {
        for (int i = 0; i < 5 && ref.get() != null; i++) {
            System.gc();
        }
        return ref.get() == null;
    }

    static final class Task extends FutureTask<String> {
        Task(Callable<String> c) {
            super(c);
        }

        @Override
        protected void done() {
            System.out.println("  in done(): gone " + gone());
        }

        void give() {
            set("x");
        }
    }

    static Task make() {
        final class C implements Callable<String> {
            public String call() {
                return "r";
            }
        }
        C c = new C();
        ref = new WeakReference<>(c);
        return new Task(c);
    }

    public static void main(String[] args) {
        for (int how = 0; how < 3; how++) {
            Task t = make();
            System.out.println("pending: gone " + gone());
            if (how == 0) {
                t.run();
            } else if (how == 1) {
                t.cancel(false);
            } else {
                t.give();
            }
            System.out.println("after " + how + ": gone " + gone() + " " + t.isDone());
        }
    }
}
