package brolga.internal.httpclient;

import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Flow;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A subscriber of the body that hands items of another kind to a subscriber of the program's, as
 * far as that one asks, and asks for the body only while something is owed. One thread at a time
 * delivers; the program's code runs outside the lock.
 */
abstract class Relay<E, T> implements BodySubscriber<T>, Flow.Subscription {
    private final ReentrantLock lock = new ReentrantLock();
    private final Flow.Subscriber<? super E> down;
    private Flow.Subscription up;
    private long demand;
    private boolean asked;
    private boolean ended;
    private boolean finished;
    private boolean delivering;
    /** A failure the program's subscriber is still to be told of. */
    private Throwable failure;

    Relay(Flow.Subscriber<? super E> down) {
        this.down = down;
    }

    /** Takes what has arrived; runs under the lock. */
    abstract void add(ByteBuffer bytes);

    /** The next item, or null if none is whole; {@code last} once nothing more arrives. */
    abstract E poll(boolean last);

    /** Whether nothing is left to hand out, once nothing more arrives. */
    abstract boolean isDrained();

    /** Hands one item on. */
    void next(E item) {
        down.onNext(item);
    }

    /** Tells the subscriber that the body is complete. */
    void complete() {
        down.onComplete();
    }

    /** Tells the subscriber of a failure. */
    void error(Throwable thrown) {
        down.onError(thrown);
    }

    /** Cancels the body, whether or not the end was reached, and drops a failure not told yet. */
    final void abandon() {
        lock.lock();
        try {
            finished = true;
            failure = null;
        } finally {
            lock.unlock();
        }
        if (up != null) {
            up.cancel();
        }
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        Objects.requireNonNull(subscription);
        if (up != null) {
            subscription.cancel();
            return;
        }
        up = subscription;
        down.onSubscribe(this);
    }

    @Override
    public void onNext(List<ByteBuffer> item) {
        lock.lock();
        try {
            asked = false;
            if (!finished) {
                for (ByteBuffer bytes : item) {
                    add(bytes);
                }
            }
        } finally {
            lock.unlock();
        }
        deliver();
    }

    @Override
    public void onError(Throwable thrown) {
        Objects.requireNonNull(thrown);
        lock.lock();
        try {
            if (!finished) {
                finished = true;
                failure = thrown;
            }
        } finally {
            lock.unlock();
        }
        // While another call is under way, its thread tells the failure once that call returns.
        deliver();
    }

    @Override
    public void onComplete() {
        lock.lock();
        try {
            ended = true;
        } finally {
            lock.unlock();
        }
        deliver();
    }

    @Override
    public void request(long n) {
        if (n <= 0) {
            up.cancel();
            onError(new IllegalArgumentException("non-positive subscription request: " + n));
            return;
        }
        lock.lock();
        try {
            demand += Math.min(n, Long.MAX_VALUE - demand);
        } finally {
            lock.unlock();
        }
        try {
            deliver();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable thrown) {
            // Nothing above this call would end the body.
            up.cancel();
            onError(thrown);
        }
    }

    @Override
    public void cancel() {
        if (finish()) {
            up.cancel();
        }
    }

    /** True for the one call that ends it. */
    private boolean finish() {
        lock.lock();
        try {
            boolean first = !finished;
            finished = true;
            return first;
        } finally {
            lock.unlock();
        }
    }

    private void deliver() {
        lock.lock();
        try {
            if (delivering) {
                return;
            }
            delivering = true;
        } finally {
            lock.unlock();
        }
        boolean idle = false;
        try {
            while (!idle) {
                E item = null;
                Throwable thrown = null;
                boolean done = false;
                boolean ask = false;
                lock.lock();
                try {
                    if (failure != null) {
                        thrown = failure;
                        failure = null;
                    } else if (!finished) {
                        if (demand > 0) {
                            item = poll(ended);
                        }
                        if (item != null) {
                            demand--;
                        } else if (ended && isDrained()) {
                            finished = true;
                            done = true;
                        } else if (!ended && demand > 0 && !asked) {
                            asked = true;
                            ask = true;
                        }
                    }
                    if (item == null && thrown == null && !done && !ask) {
                        // Given up in the same hold that found nothing to do.
                        idle = true;
                        delivering = false;
                    }
                } finally {
                    lock.unlock();
                }
                if (item != null) {
                    next(item);
                } else if (thrown != null) {
                    error(thrown);
                } else if (done) {
                    complete();
                } else if (ask) {
                    up.request(1);
                }
            }
        } finally {
            // A call that threw gives the delivery up too.
            if (!idle) {
                lock.lock();
                try {
                    delivering = false;
                } finally {
                    lock.unlock();
                }
            }
        }
    }
}
