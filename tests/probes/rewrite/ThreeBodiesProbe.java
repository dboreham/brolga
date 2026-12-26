import java.util.concurrent.*;

/** What a done FutureTask gives, what get consults, repeat's contents, and the time-out checks. */
public class ThreeBodiesProbe {
    interface Call {
        Object call() throws Throwable;
    }

    static Throwable last;

    static String of(Call call) {
        last = null;
        try {
            return "= " + call.call();
        } catch (Throwable e) {
            last = e;
            Throwable cause = e.getCause();
            return "threw " + e.getClass().getName() + " message " + e.getMessage() + " cause "
                    + (cause == null ? null : cause.getClass().getName() + " " + cause.getMessage())
                    + " suppressed " + e.getSuppressed().length;
        }
    }

    static void twice(String label, FutureTask<?> task) {
        System.out.println(label + " get " + of(task::get));
        Throwable first = last;
        System.out.println(label + " timed " + of(() -> task.get(1, TimeUnit.SECONDS)));
        System.out.println(label + " zero " + of(() -> task.get(0, TimeUnit.SECONDS)));
        System.out.println(label + " negative " + of(() -> task.get(-1, TimeUnit.SECONDS)));
        of(task::get);
        System.out.println(label + " same throwable again " + (first != null && first == last));
    }

    static class Open extends FutureTask<Object> {
        Open() {
            super(() -> "called");
        }

        void value(Object v) {
            set(v);
        }

        void fail(Throwable t) {
            setException(t);
        }
    }

    static void outcomes() throws Exception {
        Object value = new Object();
        Open done = new Open();
        done.value(value);
        System.out.println("same result " + (done.get() == value) + " " + (done.get(1, TimeUnit.SECONDS) == value));
        Open none = new Open();
        none.value(null);
        twice("null result", none);
        Exception failure = new Exception("why");
        Open failed = new Open();
        failed.fail(failure);
        twice("failed", failed);
        of(failed::get);
        System.out.println("cause is the failure " + (last.getCause() == failure));
        Open error = new Open();
        error.fail(new AssertionError("broke"));
        twice("error", error);
        Open cancellation = new Open();
        cancellation.fail(new CancellationException("thrown by the task"));
        twice("failed with cancellation", cancellation);
        Open nothing = new Open();
        nothing.fail(null);
        twice("null failure", nothing);
        Open cancelled = new Open();
        cancelled.cancel(false);
        twice("cancelled", cancelled);
    }

    static void overrides() throws Exception {
        FutureTask<String> claimsDone = new FutureTask<>(() -> "v") {
            @Override
            public boolean isDone() {
                return true;
            }
        };
        System.out.println("claims done, timed " + of(() -> claimsDone.get(20, TimeUnit.MILLISECONDS)));
        Thread waiter = new Thread(() -> System.out.println("claims done, get " + of(claimsDone::get)));
        waiter.start();
        waiter.join(200);
        System.out.println("claims done, waiter " + waiter.getState());
        claimsDone.run();
        waiter.join();

        FutureTask<String> deniesDone = new FutureTask<>(() -> "v") {
            @Override
            public boolean isDone() {
                return false;
            }
        };
        deniesDone.run();
        System.out.println("denies done, timed " + of(() -> deniesDone.get(20, TimeUnit.MILLISECONDS)));
        System.out.println("denies done, get " + of(deniesDone::get));

        FutureTask<String> lies = new FutureTask<>(() -> "v") {
            @Override
            public boolean isCancelled() {
                System.out.println("  isCancelled asked");
                return true;
            }

            @Override
            public Future.State state() {
                System.out.println("  state asked");
                return Future.State.FAILED;
            }
        };
        lies.run();
        System.out.println("lying state, get " + of(lies::get));
        System.out.println("lying state, timed " + of(() -> lies.get(1, TimeUnit.SECONDS)));
    }

    static void repeats() {
        for (String s : new String[] {"a", "\u00e9", "\u20ac", "ab", "\ud83d\ude00", "\udc00x\ud800", "a\0b"}) {
            for (int count : new int[] {2, 3, 9, 17}) {
                String r = s.repeat(count);
                boolean ok = r.length() == s.length() * count;
                for (int i = 0; ok && i < r.length(); i++) {
                    ok = r.charAt(i) == s.charAt(i % s.length());
                }
                System.out.println("repeat length " + s.length() + " count " + count + " periodic " + ok);
            }
        }
    }

    static void times() {
        ThreadPoolExecutor zero = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        System.out.println("zero, allow false " + of(() -> {
            zero.allowCoreThreadTimeOut(false);
            return zero.allowsCoreThreadTimeOut();
        }));
        System.out.println("zero, allow true " + of(() -> {
            zero.allowCoreThreadTimeOut(true);
            return "set";
        }) + "; allows " + zero.allowsCoreThreadTimeOut());
        zero.setKeepAliveTime(1, TimeUnit.NANOSECONDS);
        zero.allowCoreThreadTimeOut(true);
        System.out.println("one nanosecond " + zero.allowsCoreThreadTimeOut());
        System.out.println("then zero " + of(() -> {
            zero.setKeepAliveTime(0, TimeUnit.DAYS);
            return "set";
        }) + "; still " + zero.getKeepAliveTime(TimeUnit.NANOSECONDS));
        System.out.println("negative " + of(() -> {
            zero.setKeepAliveTime(Long.MIN_VALUE, TimeUnit.DAYS);
            return "set";
        }));
        System.out.println("constructor negative " + of(() ->
                new ThreadPoolExecutor(1, 1, Long.MIN_VALUE, TimeUnit.DAYS, new LinkedBlockingQueue<>())));
        zero.shutdown();
    }

    public static void main(String[] args) throws Exception {
        outcomes();
        overrides();
        repeats();
        times();
    }
}
