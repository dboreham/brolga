import java.lang.ref.WeakReference;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;

/** What a program sees of a FutureTask's transitions. */
public class FutureTaskProbe {
    static void say(String s) {
        System.out.println(s);
    }

    static String res(Callable<?> c) {
        try {
            return "= " + c.call();
        } catch (Throwable t) {
            Throwable cause = t.getCause();
            return "threw " + t.getClass().getSimpleName() + " msg=" + t.getMessage() + (cause == null ? "" : " cause=" + cause);
        }
    }

    static void nap(long ms) {
        boolean was = Thread.interrupted();
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        if (was) {
            Thread.currentThread().interrupt();
        }
    }

    static final class Named implements Callable<String> {
        final Callable<String> body;

        Named(Callable<String> body) {
            this.body = body;
        }

        @Override
        public String call() throws Exception {
            return body.call();
        }

        @Override
        public String toString() {
            return "NAMED";
        }
    }

    static class Task extends FutureTask<String> {
        WeakReference<Object> callable;
        Thread waiter;

        Task(Callable<String> c) {
            super(c);
            callable = new WeakReference<>(c);
        }

        static Task of(Callable<String> body) {
            return new Task(new Named(body));
        }

        String text() {
            return toString().substring(toString().indexOf('['));
        }

        @Override
        protected void done() {
            nap(30);
            System.gc();
            say("    done(): state " + state() + " callableGone " + (callable.get() == null) + " waiter "
                    + (waiter == null ? "-" : waiter.getState()) + " " + text());
        }

        @Override
        protected void set(String v) {
            say("    set(" + v + ")");
            super.set(v);
        }

        @Override
        protected void setException(Throwable t) {
            say("    setException(" + t + ")");
            super.setException(t);
        }

        boolean again() {
            return runAndReset();
        }

        void give(String v) {
            set(v);
        }

        void fail(Throwable t) {
            setException(t);
        }

        void waitOn() {
            waiter = new Thread(() -> {
                String r = res(this::get);
                say("    waiter woke " + r);
            });
            waiter.start();
            while (waiter.getState() != Thread.State.WAITING) {
                nap(1);
            }
            say("    blocker is task " + (LockSupport.getBlocker(waiter) == this));
        }
    }

    static Thread spy(Task t, Runnable body) {
        return new Thread(body) {
            @Override
            public void interrupt() {
                say("    interrupt(): state " + t.state() + " callableGone " + gone(t) + " waiter "
                        + (t.waiter == null ? "-" : t.waiter.getState()));
                super.interrupt();
                nap(30);
                say("    interrupt() returns, waiter " + (t.waiter == null ? "-" : t.waiter.getState()));
            }
        };
    }

    static boolean gone(Task t) {
        System.gc();
        return t.callable.get() == null;
    }

    public static void main(String[] args) throws Exception {
        say("order: set by run");
        Task t = Task.of(() -> "r");
        t.waitOn();
        t.run();
        t.waiter.join();
        say("order: failure by run");
        t = Task.of(() -> {
            throw new Exception("boom");
        });
        t.waitOn();
        t.run();
        t.waiter.join();
        say("  " + res(t::get) + " " + t.text());
        say("order: cancel not started");
        t = Task.of(() -> "r");
        t.waitOn();
        say("  " + t.cancel(true) + " " + res(t::get));
        t.waiter.join();
        say("  toString " + t.text());

        for (boolean interrupt : new boolean[] {true, false}) {
            say("cancel(" + interrupt + ") running");
            CountDownLatch in = new CountDownLatch(1), out = new CountDownLatch(1);
            Task[] box = new Task[1];
            box[0] = Task.of(() -> {
                say("  running toString " + box[0].text());
                in.countDown();
                while (out.getCount() > 0) {
                    Thread.onSpinWait();
                }
                say("  body ends, interrupted " + Thread.currentThread().isInterrupted() + " callableGone "
                        + gone(box[0]));
                return "late";
            });
            Task task = box[0];
            Thread r = spy(task, () -> {
                task.run();
                say("  after run interrupted " + Thread.currentThread().isInterrupted());
            });
            r.start();
            in.await();
            task.waitOn();
            say("  cancel " + task.cancel(interrupt));
            out.countDown();
            r.join();
            task.waiter.join();
        }

        say("self cancel");
        Task[] self = new Task[1];
        self[0] = Task.of(() -> {
            say("  cancel " + self[0].cancel(true) + " interrupted " + Thread.currentThread().isInterrupted());
            return "v";
        });
        self[0].run();
        say("  after run interrupted " + Thread.interrupted());
        say("self cancel in runAndReset");
        self[0] = Task.of(() -> {
            self[0].cancel(true);
            return "v";
        });
        say("  runAndReset " + self[0].again() + " after interrupted " + Thread.interrupted());
        say("self cancel then throw");
        self[0] = Task.of(() -> {
            self[0].cancel(true);
            throw new Exception("x");
        });
        self[0].run();
        say("  after run interrupted " + Thread.interrupted() + " " + self[0].state());
        say("interrupt before run");
        Thread.currentThread().interrupt();
        Task.of(() -> "v").run();
        say("  after run interrupted " + Thread.interrupted());

        say("set inside running, then cancel");
        self[0] = Task.of(() -> {
            self[0].give("early");
            say("  cancel " + self[0].cancel(true) + " state " + self[0].state() + " interrupted "
                    + Thread.currentThread().isInterrupted());
            return "v";
        });
        self[0].run();
        say("  " + res(self[0]::get));
        say("runAndReset with set inside");
        self[0] = Task.of(() -> {
            self[0].give("early");
            return "v";
        });
        say("  runAndReset " + self[0].again() + " " + self[0].state());
        say("runAndReset success");
        t = Task.of(() -> "v");
        say("  runAndReset " + t.again() + " " + t.again() + " " + t.state() + " gone " + gone(t));
        say("runAndReset failure");
        t = Task.of(() -> {
            throw new Exception("bad");
        });
        say("  runAndReset " + t.again() + " " + t.state() + " " + res(t::get));
        say("  again " + t.again());
        say("runAndReset after cancel");
        t = Task.of(() -> {
            say("  called");
            return "v";
        });
        t.cancel(false);
        say("  runAndReset " + t.again());
        say("runAndReset after set");
        t.give("x");
        t = Task.of(() -> {
            say("  called");
            return "v";
        });
        t.give("x");
        say("  runAndReset " + t.again());
        t.run();
        say("reentrant run / runAndReset");
        self[0] = Task.of(() -> {
            say("  in body");
            self[0].run();
            say("  nested runAndReset " + self[0].again());
            return "v";
        });
        self[0].run();
        self[0] = Task.of(() -> {
            say("  in body");
            self[0].run();
            return "v";
        });
        say("  runAndReset " + self[0].again());
        say("set / setException from outside");
        t = Task.of(() -> {
            say("  called");
            return "v";
        });
        t.waitOn();
        t.give(null);
        t.waiter.join();
        say("  " + res(t::get) + " " + t.state() + " cancel " + t.cancel(true));
        t.give("again");
        t.fail(new Exception("again"));
        t.run();
        say("  " + res(t::get));
        t = Task.of(() -> "v");
        t.fail(null);
        say("  setException(null) " + t.state() + " " + res(t::get) + " " + res(t::exceptionNow) + " " + t.text());
        t = Task.of(() -> "v");
        t.fail(new Error("err"));
        say("  " + res(t::get) + " " + t.text());

        say("overrides that drop the outcome");
        FutureTask<String> dropped = new FutureTask<>(() -> {
            say("  called");
            return "v";
        }) {
            @Override
            protected void set(String v) {
            }
        };
        dropped.run();
        dropped.run();
        say("  " + dropped.state() + " cancel " + dropped.cancel(true) + " interrupted " + Thread.interrupted());
        say("set that throws");
        FutureTask<String> throwing = new FutureTask<>(() -> {
            say("  called");
            return "v";
        }) {
            @Override
            protected void set(String v) {
                throw new IllegalStateException("set threw");
            }

            @Override
            protected void setException(Throwable x) {
                say("  setException " + x);
            }
        };
        say("  " + res(() -> {
            throwing.run();
            return "ran";
        }));
        say("  " + res(() -> {
            throwing.run();
            return "ran";
        }) + " " + throwing.state());
        say("done that throws");
        FutureTask<String> hostile = new FutureTask<>(() -> "v") {
            @Override
            protected void done() {
                throw new IllegalStateException("done threw");
            }

            @Override
            protected void setException(Throwable x) {
                say("  setException " + x);
                super.setException(x);
            }
        };
        say("  " + res(() -> {
            hostile.run();
            return "ran";
        }) + " " + hostile.state());

        say("interrupt that throws");
        CountDownLatch in = new CountDownLatch(1), out = new CountDownLatch(1);
        Task armed = Task.of(() -> {
            in.countDown();
            while (out.getCount() > 0) {
                Thread.onSpinWait();
            }
            return "v";
        });
        Thread r = new Thread(armed) {
            @Override
            public void interrupt() {
                throw new Error("no");
            }
        };
        r.start();
        in.await();
        say("  cancel " + res(() -> armed.cancel(true)) + " " + armed.state());
        out.countDown();
        r.join();

        say("get");
        Task pending = Task.of(() -> "v");
        say("  zero " + res(() -> pending.get(0, TimeUnit.SECONDS)));
        Thread.currentThread().interrupt();
        say("  zero interrupted " + res(() -> pending.get(0, TimeUnit.SECONDS)) + " still " + Thread.interrupted());
        say("  negative " + res(() -> pending.get(-1, TimeUnit.SECONDS)));
        say("  null unit pending " + res(() -> pending.get(1, null)));
        pending.run();
        say("  null unit done " + res(() -> pending.get(1, null)));
        Thread.currentThread().interrupt();
        say("  done timed interrupted " + res(() -> pending.get(0, TimeUnit.SECONDS)) + " still " + Thread.interrupted());
        say("  null callable " + res(() -> new FutureTask<String>((Callable<String>) null)));
        say("  null runnable " + res(() -> new FutureTask<String>((Runnable) null, "v")));
    }
}
