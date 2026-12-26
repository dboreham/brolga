// mapConcurrent: when tasks start, what a failure, an early end and an interrupt do.
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Gatherers;
import java.util.stream.Stream;

public class GatherConcurrent {
    static final StringBuffer LOG = new StringBuffer();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException("interrupted");
        }
    }

    /** Sleeps millis, logging start, end and interruption. */
    static int task(int v, long millis) {
        log("start" + v);
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            log("cancelled" + v);
            throw new IllegalStateException("interrupted " + v);
        }
        log("end" + v);
        return v;
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage() + " cause " + e.getCause()
                    + " interrupted " + Thread.interrupted());
        }
        sleep(400);
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static Stream<Integer> src(Integer... values) {
        return Stream.of(values).peek(v -> log("src" + v));
    }

    public static void main(String[] args) {
        run("slow head", () -> src(1, 2, 3, 4, 5).gather(Gatherers.mapConcurrent(2, v -> task(v, v == 1 ? 200 : 20)))
                .peek(v -> log("out" + v)).toList());
        run("fast head", () -> src(1, 2, 3, 4).gather(Gatherers.mapConcurrent(2, v -> task(v, v * 30)))
                .peek(v -> log("out" + v)).toList());
        run("wide", () -> src(1, 2, 3).gather(Gatherers.mapConcurrent(10, v -> task(v, (4 - v) * 40)))
                .peek(v -> log("out" + v)).toList());
        run("one", () -> src(1, 2, 3).gather(Gatherers.mapConcurrent(1, v -> {
            Thread t = Thread.currentThread();
            log("virtual=" + t.isVirtual() + " name='" + t.getName() + "'");
            return task(v, 10);
        })).peek(v -> log("out" + v)).toList());
        run("two thread", () -> src(1).gather(Gatherers.mapConcurrent(2, v -> {
            Thread t = Thread.currentThread();
            log("virtual=" + t.isVirtual() + " name='" + t.getName() + "' daemon=" + t.isDaemon());
            return v;
        })).toList());

        run("fail first", () -> src(1, 2, 3, 4, 5, 6).gather(Gatherers.mapConcurrent(3, v -> {
            if (v == 1) {
                sleep(30);
                throw new ArithmeticException("boom1");
            }
            return task(v, 300);
        })).peek(v -> log("out" + v)).toList());
        run("fail second", () -> src(1, 2, 3, 4).gather(Gatherers.mapConcurrent(3, v -> {
            if (v == 2) {
                throw new ArithmeticException("boom2");
            }
            return task(v, v == 1 ? 60 : 300);
        })).peek(v -> log("out" + v)).toList());
        run("fail error", () -> src(1).gather(Gatherers.<Integer, Integer>mapConcurrent(2, v -> {
            throw new AssertionError("bad");
        })).toList());
        run("fail checked", () -> src(1).gather(Gatherers.<Integer, Integer>mapConcurrent(2, v -> {
            throw GatherConcurrent.<RuntimeException>sneaky(new java.io.IOException("io"));
        })).toList());
        run("fail max1", () -> src(1, 2, 3).gather(Gatherers.<Integer, Integer>mapConcurrent(1, v -> {
            if (v == 2) {
                throw new ArithmeticException("boom");
            }
            return v;
        })).peek(v -> log("out" + v)).toList());

        run("limit", () -> Stream.iterate(1, i -> i + 1).peek(v -> log("src" + v))
                .gather(Gatherers.mapConcurrent(3, v -> task(v, v == 1 ? 30 : 300)))
                .peek(v -> log("out" + v)).limit(1).toList());
        run("findFirst", () -> Stream.iterate(1, i -> i + 1).peek(v -> log("src" + v))
                .gather(Gatherers.mapConcurrent(2, v -> task(v, v * 30)))
                .findFirst());
        run("limit0", () -> src(1, 2).gather(Gatherers.mapConcurrent(2, v -> task(v, 10))).limit(0).toList());
        run("downstream throws", () -> src(1, 2, 3, 4).gather(Gatherers.mapConcurrent(3, v -> task(v, v == 1 ? 30 : 300)))
                .map(v -> v / 0).toList());
        run("source throws", () -> src(1, 2, 3, 4).peek(v -> {
            if (v == 3) {
                throw new ArithmeticException("src");
            }
        }).gather(Gatherers.mapConcurrent(5, v -> task(v, 100))).toList());

        run("interrupted before", () -> {
            Thread.currentThread().interrupt();
            List<Integer> out = src(1, 2, 3).gather(Gatherers.mapConcurrent(2, v -> task(v, 30))).toList();
            return out + " " + Thread.interrupted();
        });
        run("interrupted during", () -> {
            Thread main = Thread.currentThread();
            Thread.ofVirtual().start(() -> {
                sleep(50);
                log("interrupting");
                main.interrupt();
            });
            List<Integer> out = src(1, 2, 3, 4).gather(Gatherers.mapConcurrent(2, v -> task(v, 100)))
                    .peek(v -> log("out" + v)).toList();
            return out + " " + Thread.interrupted();
        });
        run("concurrency", () -> {
            AtomicInteger running = new AtomicInteger();
            AtomicInteger most = new AtomicInteger();
            long count = Stream.iterate(1, i -> i + 1).limit(50).gather(Gatherers.mapConcurrent(7, v -> {
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                sleep(v % 5);
                running.decrementAndGet();
                return v;
            })).count();
            return count + " " + most;
        });
        run("iterator", () -> {
            var it = src(1, 2, 3).gather(Gatherers.mapConcurrent(2, v -> task(v, 20))).iterator();
            log("|made|");
            while (it.hasNext()) {
                log("got" + it.next());
            }
            return "done";
        });
        run("empty", () -> src().gather(Gatherers.mapConcurrent(2, v -> v)).toList());
        run("null result", () -> src(1, 2).gather(Gatherers.mapConcurrent(2, v -> null)).toList());
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> RuntimeException sneaky(Throwable e) throws E {
        throw (E) e;
    }
}
