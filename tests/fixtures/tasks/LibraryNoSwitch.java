import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Calls the library classes whose methods must not switch threads between a read and the write
 * that depends on it, in a program with threads. Every callback into this program yields, so the
 * compiler counts each call that can reach one as able to switch.
 */
public class LibraryNoSwitch {
    static final class Loud {
        final int n;

        Loud(int n) {
            this.n = n;
        }

        @Override
        public boolean equals(Object o) {
            Thread.yield();
            return o instanceof Loud l && l.n == n;
        }

        @Override
        public int hashCode() {
            Thread.yield();
            return n;
        }

        @Override
        public String toString() {
            Thread.yield();
            return "L" + n;
        }
    }

    static <T> T yielding(T value) {
        Thread.yield();
        return value;
    }

    static void map() {
        ConcurrentHashMap<Loud, Loud> map = new ConcurrentHashMap<>();
        Loud one = new Loud(1);
        Loud two = new Loud(2);
        System.out.println(map.put(one, one) + " " + map.putIfAbsent(one, two));
        System.out.println(map.get(new Loud(1)) + " " + map.containsKey(two));
        System.out.println(map.replace(one, two) + " " + map.replace(one, two, one));
        System.out.println(map.computeIfAbsent(two, k -> yielding(k)));
        System.out.println(map.computeIfPresent(two, (k, v) -> yielding(one)));
        System.out.println(map.compute(two, (k, v) -> yielding(k)));
        System.out.println(map.merge(two, one, (a, b) -> yielding(a)));
        System.out.println(map.remove(one, two) + " " + map.remove(one, one) + " " + map.remove(two));
        map.put(one, one);
        map.putAll(java.util.Map.of(two, two));
        System.out.println(map.get(two));
        map.clear();
        System.out.println(map.size() + " " + map.isEmpty());
    }

    static void atomics() {
        AtomicInteger i = new AtomicInteger();
        System.out.println(i.getAndSet(1) + " " + i.compareAndSet(1, 2) + " " + i.compareAndExchange(2, 3));
        System.out.println(i.getAndIncrement() + " " + i.getAndDecrement() + " " + i.getAndAdd(4));
        System.out.println(i.incrementAndGet() + " " + i.decrementAndGet() + " " + i.addAndGet(5));
        System.out.println(i.getAndUpdate(x -> yielding(x + 1)) + " " + i.updateAndGet(x -> yielding(x + 1)));
        System.out.println(i.getAndAccumulate(1, (a, b) -> yielding(a + b)) + " "
                + i.accumulateAndGet(1, (a, b) -> yielding(a + b)));

        AtomicLong l = new AtomicLong();
        System.out.println(l.getAndSet(1) + " " + l.compareAndSet(1, 2) + " " + l.compareAndExchange(2, 3));
        System.out.println(l.getAndIncrement() + " " + l.getAndDecrement() + " " + l.getAndAdd(4));
        System.out.println(l.incrementAndGet() + " " + l.decrementAndGet() + " " + l.addAndGet(5));
        System.out.println(l.getAndUpdate(x -> yielding(x + 1)) + " " + l.updateAndGet(x -> yielding(x + 1)));
        System.out.println(l.getAndAccumulate(1, (a, b) -> yielding(a + b)) + " "
                + l.accumulateAndGet(1, (a, b) -> yielding(a + b)));

        AtomicBoolean b = new AtomicBoolean();
        System.out.println(b.getAndSet(true) + " " + b.compareAndSet(true, false) + " "
                + b.compareAndExchange(false, true));

        Loud one = new Loud(1);
        Loud two = new Loud(2);
        AtomicReference<Loud> r = new AtomicReference<>(one);
        System.out.println(r.getAndSet(two) + " " + r.compareAndSet(two, one) + " " + r.compareAndExchange(one, two));
        System.out.println(r.getAndUpdate(x -> yielding(one)) + " " + r.updateAndGet(x -> yielding(two)));
        System.out.println(r.getAndAccumulate(one, (a, x) -> yielding(x)) + " "
                + r.accumulateAndGet(two, (a, x) -> yielding(x)));

        AtomicReferenceArray<Loud> a = new AtomicReferenceArray<>(1);
        System.out.println(a.getAndSet(0, one) + " " + a.compareAndSet(0, one, two) + " "
                + a.compareAndExchange(0, two, one));
        System.out.println(a.getAndUpdate(0, x -> yielding(two)) + " " + a.updateAndGet(0, x -> yielding(one)));
        System.out.println(a.getAndAccumulate(0, two, (p, q) -> yielding(q)) + " "
                + a.accumulateAndGet(0, one, (p, q) -> yielding(q)));

        LongAdder adder = new LongAdder();
        adder.add(5);
        adder.increment();
        adder.decrement();
        System.out.println(adder.sumThenReset() + " " + adder.sum());
        adder.reset();
    }

    /** A weak compare-and-set may fail for no reason, so each is retried. */
    static void variants() {
        AtomicInteger i = new AtomicInteger();
        i.set(1);
        while (!i.weakCompareAndSet(1, 2)) {}
        while (!i.weakCompareAndSetPlain(2, 1)) {}
        while (!i.weakCompareAndSetVolatile(1, 2)) {}
        while (!i.weakCompareAndSetAcquire(2, 1)) {}
        while (!i.weakCompareAndSetRelease(1, 2)) {}
        System.out.println(i.compareAndExchangeAcquire(2, 1) + " "
                + i.compareAndExchangeRelease(1, 2) + " " + i.get());

        AtomicLong l = new AtomicLong();
        l.set(1L);
        while (!l.weakCompareAndSet(1L, 2L)) {}
        while (!l.weakCompareAndSetPlain(2L, 1L)) {}
        while (!l.weakCompareAndSetVolatile(1L, 2L)) {}
        while (!l.weakCompareAndSetAcquire(2L, 1L)) {}
        while (!l.weakCompareAndSetRelease(1L, 2L)) {}
        System.out.println(l.compareAndExchangeAcquire(2L, 1L) + " "
                + l.compareAndExchangeRelease(1L, 2L) + " " + l.get());

        AtomicBoolean b = new AtomicBoolean();
        b.set(true);
        while (!b.weakCompareAndSet(true, false)) {}
        while (!b.weakCompareAndSetPlain(false, true)) {}
        while (!b.weakCompareAndSetVolatile(true, false)) {}
        while (!b.weakCompareAndSetAcquire(false, true)) {}
        while (!b.weakCompareAndSetRelease(true, false)) {}
        System.out.println(b.compareAndExchangeAcquire(false, true) + " "
                + b.compareAndExchangeRelease(true, false) + " " + b.get());

        Loud one = new Loud(1);
        Loud two = new Loud(2);
        AtomicReference<Loud> r = new AtomicReference<>();
        r.set(one);
        while (!r.weakCompareAndSet(one, two)) {}
        while (!r.weakCompareAndSetPlain(two, one)) {}
        while (!r.weakCompareAndSetVolatile(one, two)) {}
        while (!r.weakCompareAndSetAcquire(two, one)) {}
        while (!r.weakCompareAndSetRelease(one, two)) {}
        System.out.println(r.compareAndExchangeAcquire(two, one) + " "
                + r.compareAndExchangeRelease(one, two) + " " + r.get());

        AtomicReferenceArray<Loud> a = new AtomicReferenceArray<>(1);
        a.set(0, one);
        while (!a.weakCompareAndSet(0, one, two)) {}
        while (!a.weakCompareAndSetPlain(0, two, one)) {}
        while (!a.weakCompareAndSetVolatile(0, one, two)) {}
        while (!a.weakCompareAndSetAcquire(0, two, one)) {}
        while (!a.weakCompareAndSetRelease(0, one, two)) {}
        System.out.println(a.compareAndExchangeAcquire(0, two, one) + " "
                + a.compareAndExchangeRelease(0, one, two) + " " + a.get(0));
    }

    static void lock(boolean fair) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(fair);
        lock.lock();
        lock.lockInterruptibly();
        System.out.println(lock.tryLock() + " " + lock.tryLock(1, TimeUnit.MILLISECONDS));
        System.out.println(lock.getHoldCount() + " " + lock.isHeldByCurrentThread() + " " + lock.isLocked());
        System.out.println(lock.getQueueLength() + " " + lock.hasQueuedThread(Thread.currentThread()));
        Condition condition = lock.newCondition();
        System.out.println(condition.awaitNanos(1) <= 0);
        System.out.println(condition.await(1, TimeUnit.MILLISECONDS));
        for (int i = 0; i < 4; i++) {
            lock.unlock();
        }
        Thread waiter = Thread.ofVirtual().start(() -> {
            lock.lock();
            try {
                condition.await();
                condition.awaitUninterruptibly();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            } finally {
                lock.unlock();
            }
        });
        while (waiter.isAlive()) {
            lock.lock();
            condition.signal();
            condition.signalAll();
            lock.unlock();
            Thread.sleep(1);
        }
        System.out.println("waiter done");
    }

    static void readWrite(boolean fair) throws InterruptedException {
        ReentrantReadWriteLock lock = new ReentrantReadWriteLock(fair);
        ReentrantReadWriteLock.ReadLock read = lock.readLock();
        ReentrantReadWriteLock.WriteLock write = lock.writeLock();
        read.lock();
        read.lockInterruptibly();
        System.out.println(read.tryLock() + " " + read.tryLock(1, TimeUnit.MILLISECONDS));
        for (int i = 0; i < 4; i++) {
            read.unlock();
        }
        write.lock();
        write.lockInterruptibly();
        System.out.println(write.tryLock() + " " + write.tryLock(1, TimeUnit.MILLISECONDS));
        Condition condition = write.newCondition();
        System.out.println(condition.awaitNanos(1) <= 0);
        condition.signal();
        for (int i = 0; i < 4; i++) {
            write.unlock();
        }
        System.out.println(lock.getReadLockCount() + " " + lock.isWriteLocked());
    }

    static void latchAndSemaphore(boolean fair) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Semaphore permits = new Semaphore(0, fair);
        Thread waiter = Thread.ofVirtual().start(() -> {
            try {
                latch.await();
                System.out.println(latch.await(1, TimeUnit.DAYS));
                permits.acquire(2);
                permits.acquireUninterruptibly();
                System.out.println(permits.tryAcquire(1, TimeUnit.DAYS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        latch.countDown();
        permits.release(4);
        waiter.join();
        System.out.println(permits.tryAcquire() + " " + permits.tryAcquire(0) + " " + permits.drainPermits()
                + " " + permits.getQueueLength() + " " + latch.getCount());
    }

    static void blockingQueue(BlockingQueue<Loud> q) throws InterruptedException {
        Thread taker = Thread.ofVirtual().start(() -> {
            try {
                System.out.println(q.take() + " " + q.poll(1, TimeUnit.DAYS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        q.put(new Loud(1));
        q.put(new Loud(2));
        taker.join();
        q.put(new Loud(3));
        Thread adder = Thread.ofVirtual().start(() -> {
            try {
                q.put(new Loud(4));
                System.out.println(q.offer(new Loud(5), 1, TimeUnit.DAYS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        while (adder.getState() != Thread.State.WAITING) {
            Thread.yield();
        }
        System.out.println(q.take() + " " + q.take());
        adder.join();
        System.out.println(q.offer(new Loud(6)) + " " + q.contains(new Loud(5)) + " " + q.remove(new Loud(7))
                + " " + q.removeIf(e -> yielding(e.n == 7)) + " " + q.removeAll(List.of(new Loud(7))) + " "
                + q.retainAll(List.of(new Loud(5))) + " " + q.containsAll(List.of(new Loud(5))));
        q.forEach(e -> System.out.println(yielding(e)));
        List<Loud> kept = new ArrayList<>();
        Collection<Loud> drained = new AbstractCollection<>() {
            @Override
            public boolean add(Loud e) {
                return kept.add(yielding(e));
            }

            @Override
            public Iterator<Loud> iterator() {
                return kept.iterator();
            }

            @Override
            public int size() {
                return kept.size();
            }
        };
        System.out.println(q.drainTo(drained) + " " + kept + " " + q.addAll(kept) + " " + q + " " + q.peek()
                + " " + q.poll() + " " + q.size());
        q.clear();
    }

    static void blockingQueues() throws InterruptedException {
        blockingQueue(new ArrayBlockingQueue<>(1));
        blockingQueue(new LinkedBlockingQueue<>(1));
        blockingQueue(new LinkedBlockingDeque<>(1));
        SynchronousQueue<Loud> s = new SynchronousQueue<>();
        Thread taker = Thread.ofVirtual().start(() -> {
            try {
                System.out.println(s.take());
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        s.put(new Loud(8));
        taker.join();
    }

    /** Runs without a result, as a repeating task does. */
    static final class Repeating extends FutureTask<String> {
        Repeating() {
            super(() -> yielding("repeating"));
        }

        boolean once() {
            return runAndReset();
        }
    }

    static void futures() throws Exception {
        System.out.println(new Repeating().once());
        FutureTask<String> task = new FutureTask<>(() -> yielding("task")) {
            @Override
            protected void done() {
                Thread.yield();
            }

            @Override
            protected void set(String value) {
                super.set(yielding(value));
            }
        };
        Thread runner = Thread.ofVirtual().start(task);
        System.out.println(task.get(1, TimeUnit.DAYS) + " " + task.get() + " " + task.cancel(true));
        runner.join();

        ThreadFactory factory = work -> {
            Thread.yield();
            return new Thread(work);
        };
        ExecutorService fixed = Executors.newFixedThreadPool(2, factory);
        ExecutorService cached = Executors.newCachedThreadPool(factory);
        ExecutorService perTask = Executors.newThreadPerTaskExecutor(factory);
        for (ExecutorService executor : new ExecutorService[] {fixed, cached, perTask}) {
            Future<String> first = executor.submit(() -> yielding("first"));
            Future<String> second = executor.submit(() -> yielding("second"));
            System.out.println(first.get() + " " + second.get());
            executor.shutdown();
            System.out.println(executor.awaitTermination(1, TimeUnit.DAYS));
            executor.close();
        }
        ExecutorService stopped = Executors.newFixedThreadPool(1, factory);
        stopped.execute(() -> Thread.yield());
        System.out.println(stopped.shutdownNow().size() <= 1);
        stopped.close();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 2, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), factory);
        System.out.println(pool.prestartAllCoreThreads() + " " + pool.submit(() -> yielding("pooled")).get());
        pool.setCorePoolSize(2);
        pool.setCorePoolSize(1);
        System.out.println(pool.remove(() -> {}));
        pool.purge();
        pool.close();
        ExecutorService stoppedPerTask = Executors.newVirtualThreadPerTaskExecutor();
        stoppedPerTask.execute(() -> Thread.yield());
        System.out.println(stoppedPerTask.shutdownNow().size());
        stoppedPerTask.close();

        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<String> stage = source.thenApply(v -> yielding(v + " applied"));
        CompletableFuture<String> async = source.thenApplyAsync(v -> yielding(v + " async"));
        CompletableFuture<Void> all = CompletableFuture.allOf(stage, async);
        CompletableFuture<Object> any = CompletableFuture.anyOf(stage, async);
        Thread completer = Thread.ofVirtual().start(() -> source.complete("source"));
        all.orTimeout(1, TimeUnit.DAYS).join();
        completer.join();
        // `any` is completed by whichever thread completes its first source, which on the JVM can
        // be a pool thread still running when `all` is done, so this waits for it.
        System.out.println(stage.get() + " " + async.get(1, TimeUnit.DAYS) + " "
                + any.get(1, TimeUnit.DAYS).toString().startsWith("source"));
        CompletableFuture<String> other = CompletableFuture.supplyAsync(() -> yielding("supplied"));
        System.out.println(other.completeOnTimeout("late", 1, TimeUnit.DAYS).join());
        System.out.println(new CompletableFuture<String>().completeExceptionally(new Error("e"))
                + " " + new CompletableFuture<String>().cancel(false));
        other.obtrudeValue("obtruded");
        System.out.println(other.join());
        System.out.println(new CompletableFuture<String>().completeOnTimeout("timed out", 1, TimeUnit.MILLISECONDS).join());
    }

    public static void main(String[] args) throws Exception {
        Thread other = Thread.ofVirtual().start(() -> {});
        other.join();
        map();
        atomics();
        variants();
        for (boolean fair : new boolean[] {false, true}) {
            lock(fair);
            readWrite(fair);
            latchAndSemaphore(fair);
        }
        futures();
        blockingQueues();
    }
}
