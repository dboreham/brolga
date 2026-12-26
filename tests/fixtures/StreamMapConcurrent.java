import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Gatherers;
import java.util.stream.Stream;

/**
 * Gatherers.mapConcurrent. A JVM runs the calls in parallel, so nothing printed here depends on
 * which call runs first: latches fix what must happen, and the output is sorted or counted.
 */
public class StreamMapConcurrent {
    static final StringBuffer LOG = new StringBuffer();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage()
                    + (e.getCause() == null ? "" : " cause " + e.getCause().getClass().getName()));
        }
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException("interrupted");
        }
    }

    static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException("interrupted");
        }
    }

    /** Calls that wait until interrupted, then take a while to end. */
    static final class Waiting {
        final CountDownLatch started;
        final CountDownLatch never = new CountDownLatch(1);
        final List<Integer> ended = Collections.synchronizedList(new ArrayList<>());

        Waiting(int calls) {
            started = new CountDownLatch(calls);
        }

        int call(int v) {
            started.countDown();
            try {
                never.await();
            } catch (InterruptedException e) {
                sleep(20);
                ended.add(v);
            }
            return -v;
        }

        String report() {
            List<Integer> sorted = new ArrayList<>(ended);
            Collections.sort(sorted);
            return "ended " + sorted;
        }
    }

    static void results() {
        run("order", () -> Stream.of(1, 2, 3, 4, 5).gather(Gatherers.mapConcurrent(2, v -> {
            sleep((6 - v) * 8);
            return "r" + v;
        })).toList());
        run("width 1", () -> Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(1, v -> v * 10)).toList());
        run("unbounded", () -> Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(Integer.MAX_VALUE, v -> v)).toList());
        run("empty", () -> Stream.of().gather(Gatherers.mapConcurrent(2, v -> v)).toList());
        run("null results", () -> Stream.of(1, 2).gather(Gatherers.mapConcurrent(2, v -> null)).toList());
        run("threads", () -> Stream.of(1, 2).gather(Gatherers.mapConcurrent(2, v -> {
            Thread t = Thread.currentThread();
            return t.isVirtual() + " '" + t.getName() + "' " + t.isDaemon();
        })).toList());
        run("three at once", () -> {
            CountDownLatch all = new CountDownLatch(3);
            return Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
                all.countDown();
                await(all);
                return v;
            })).toList();
        });
        run("never more", () -> {
            AtomicInteger running = new AtomicInteger();
            AtomicInteger most = new AtomicInteger();
            long count = Stream.iterate(1, i -> i + 1).limit(30).gather(Gatherers.mapConcurrent(4, v -> {
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                sleep(v % 4);
                running.decrementAndGet();
                return v;
            })).count();
            return count + " " + (most.get() <= 4);
        });
        run("after and before", () -> Stream.of(3, 1, 2).sorted().gather(Gatherers.mapConcurrent(2, v -> v + 1))
                .gather(Gatherers.mapConcurrent(2, v -> v * 2)).gather(Gatherers.windowFixed(2)).toList());
        run("iterator", () -> {
            Iterator<Integer> it = Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(2, v -> v * 3)).iterator();
            List<Integer> out = new ArrayList<>();
            it.forEachRemaining(out::add);
            return out;
        });
    }

    static void endless() {
        run("limit", () -> Stream.iterate(1, i -> i + 1).gather(Gatherers.mapConcurrent(3, v -> v)).limit(3).toList());
        run("limit, huge width", () -> Stream.iterate(1, i -> i + 1)
                .gather(Gatherers.mapConcurrent(1_000_000, v -> v)).limit(3).toList());
        run("findFirst", () -> Stream.generate(() -> 5).gather(Gatherers.mapConcurrent(2, v -> v)).findFirst());
        run("takeWhile", () -> Stream.iterate(1, i -> i + 1).gather(Gatherers.mapConcurrent(4, v -> v))
                .takeWhile(v -> v < 4).toList());
        run("limit 0", () -> Stream.iterate(1, i -> i + 1).gather(Gatherers.mapConcurrent(2, v -> {
            log("called");
            return v;
        })).limit(0).toList());
    }

    static void ending() {
        // A downstream that wants no more, and each kind of failure, wait for the calls they cancel.
        run("limit cancels", () -> {
            Waiting w = new Waiting(2);
            List<Integer> out = Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
                if (v == 1) {
                    await(w.started);
                    return 1;
                }
                return w.call(v);
            })).limit(1).toList();
            return out + " " + w.report();
        });
        run("failure cancels", () -> {
            Waiting w = new Waiting(2);
            try {
                return Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
                    if (v == 1) {
                        await(w.started);
                        throw new ArithmeticException("boom");
                    }
                    return w.call(v);
                })).toList();
            } finally {
                log(w.report());
            }
        });
        run("downstream failure cancels", () -> {
            Waiting w = new Waiting(2);
            try {
                return Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
                    if (v == 1) {
                        await(w.started);
                        return 1;
                    }
                    return w.call(v);
                })).map(v -> v / 0).toList();
            } finally {
                log(w.report());
            }
        });
        run("a later failure waits its turn", () -> Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
            if (v == 2) {
                throw new ArithmeticException("boom2");
            }
            if (v == 1) {
                sleep(30);
            }
            return v;
        })).peek(v -> log("out" + v)).toList());
        run("error", () -> Stream.of(1).gather(Gatherers.mapConcurrent(2, v -> {
            throw new AssertionError("bad");
        })).toList());
        run("checked", () -> Stream.of(1).gather(Gatherers.mapConcurrent(2, v -> {
            throw StreamMapConcurrent.<RuntimeException>sneaky(new java.io.IOException("io"));
        })).toList());
        run("stack overflow", () -> Stream.of(1).gather(Gatherers.mapConcurrent(2, v -> {
            throw new StackOverflowError("deep");
        })).toList());
        run("same instance", () -> {
            IllegalStateException boom = new IllegalStateException("x");
            try {
                Stream.of(1).gather(Gatherers.mapConcurrent(2, v -> {
                    throw boom;
                })).toList();
            } catch (IllegalStateException e) {
                return e == boom;
            }
            return "none";
        });
        run("source fails", () -> Stream.of(1, 2, 3).peek(v -> {
            if (v == 3) {
                throw new ArithmeticException("source");
            }
        }).gather(Gatherers.mapConcurrent(5, v -> v)).toList());
    }

    static String flag() {
        return Thread.currentThread().isInterrupted() ? "!" : "";
    }

    static void interrupts() {
        run("interrupted before", () -> {
            Thread.currentThread().interrupt();
            List<String> out = Stream.of(1, 2, 3, 4).peek(v -> log("src" + v + flag()))
                    .gather(Gatherers.mapConcurrent(1, v -> {
                        // Long enough that the call is still running when its result is waited for.
                        sleep(200);
                        return "r" + v + flag();
                    })).peek(v -> log("out " + v + flag())).toList();
            return out + " " + Thread.interrupted();
        });
        run("interrupted during", () -> {
            Thread main = Thread.currentThread();
            CountDownLatch sent = new CountDownLatch(1);
            List<Integer> out = Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(2, v -> {
                if (v == 1) {
                    main.interrupt();
                    sent.countDown();
                }
                await(sent);
                sleep(10);
                return v;
            })).toList();
            return out + " " + Thread.interrupted();
        });
        run("interrupted while cancelling", () -> {
            Waiting w = new Waiting(1);
            Thread main = Thread.currentThread();
            List<Integer> out = Stream.of(1, 2).gather(Gatherers.mapConcurrent(2, v -> {
                if (v == 1) {
                    await(w.started);
                    main.interrupt();
                    return 1;
                }
                return w.call(v);
            })).limit(1).toList();
            return out + " " + w.report() + " " + Thread.interrupted();
        });
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> RuntimeException sneaky(Throwable e) throws E {
        throw (E) e;
    }

    /** A source failure cancels nothing, and the calls left waiting do not keep the program alive. */
    static void abandoned() {
        run("source fails, calls left waiting", () -> Stream.of(1, 2, 3).peek(v -> {
            if (v == 3) {
                throw new ArithmeticException("source");
            }
        }).gather(Gatherers.mapConcurrent(5, v -> {
            await(new CountDownLatch(1));
            return v;
        })).toList());
    }

    public static void main(String[] args) {
        results();
        endless();
        ending();
        interrupts();
        abandoned();
    }
}
